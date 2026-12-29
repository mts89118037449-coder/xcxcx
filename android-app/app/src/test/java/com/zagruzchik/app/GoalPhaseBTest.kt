package com.zagruzchik.app

import android.media.AudioAttributes as SysAudioAttributes
import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Тесты Фазы B (Этапы 3–4):
 * - явный конечный автомат `PlaybackFsm` и защита от устаревших поколений/повторного старта конечного плейлиста;
 * - политика удержания Foreground Service (`ForegroundPlaybackPolicy`) для HyperOS/Android 17;
 * - фильтр блокирующих аудио-потоков `AudioFocusPolicy.isBlockingAudioUsage`;
 * - интерполяция кривой `AudioFx.resampleGains` (5 ↔ 10 полос) и `AutoEqImport.parse10`.
 */
class GoalPhaseBTest {

    @Test
    fun playbackFsmTransitionsDiscardStaleEventsAndRespectMaxSkips() {
        var s = PlaybackFsm.onNewQueue(gen = 1, trackKey = "a", ready = false)
        assertEquals(PlaybackFsm.Phase.RESOLVING, s.phase)
        assertTrue(PlaybackFsm.isStale(s, 0))
        assertFalse(PlaybackFsm.isStale(s, 1))

        // Устаревшее событие другого поколения игнорируется.
        assertEquals(s, PlaybackFsm.onResolved(s, eventGen = 0, trackKey = "old"))
        assertEquals(s, PlaybackFsm.onPlaying(s, eventGen = 0, trackKey = "old"))

        s = PlaybackFsm.onResolved(s, eventGen = 1, trackKey = "a")
        assertEquals(PlaybackFsm.Phase.BUFFERING, s.phase)

        s = PlaybackFsm.onPlaying(s, eventGen = 1, trackKey = "a")
        assertEquals(PlaybackFsm.Phase.PLAYING, s.phase)

        s = PlaybackFsm.onPaused(s, eventGen = 1)
        assertEquals(PlaybackFsm.Phase.PAUSED, s.phase)

        s = PlaybackFsm.onSkipQueued(s, targetIndex = 3, trackKey = "d")
        assertEquals(PlaybackFsm.Phase.COALESCING_SKIP, s.phase)
        assertEquals(3, s.targetIndex)

        s = PlaybackFsm.onRecoveryStarted(s, eventGen = 1, attempt = 1)
        assertEquals(PlaybackFsm.Phase.RECOVERING, s.phase)
        assertEquals(1, s.recoveryAttempt)

        // Лимит автоскипов останавливает бесконечную карусель ошибок.
        val (s1, adv1) = PlaybackFsm.onFailure(s.copy(autoSkips = 1), eventGen = 1, maxAutoSkips = 2, hasMoreOrInfinite = true, reason = "err1")
        assertTrue(adv1)
        assertEquals(PlaybackFsm.Phase.RESOLVING, s1.phase)
        assertEquals(2, s1.autoSkips)

        val (s2, adv2) = PlaybackFsm.onFailure(s1, eventGen = 1, maxAutoSkips = 2, hasMoreOrInfinite = true, reason = "err2")
        assertFalse(adv2)
        assertEquals(PlaybackFsm.Phase.ERROR, s2.phase)
        assertEquals("err2", s2.errorMessage)

        val ended = PlaybackFsm.onEnded(s, eventGen = 1)
        assertEquals(PlaybackFsm.Phase.ENDED, ended.phase)
    }

    @Test
    fun playbackFsmDecideOnEndedStopsFinitePlaylistAndExtendsInfinite() {
        assertEquals(
            PlaybackFsm.EndAction.STOP_AT_PLAYLIST_END,
            PlaybackFsm.decideOnEnded(
                manualPause = false, casting = false, skipPending = false,
                hasNextMediaItem = false, hasUnpreparedInQueue = false, canExtendInfinite = false,
            ),
        )
        assertEquals(
            PlaybackFsm.EndAction.SEEK_NEXT_READY,
            PlaybackFsm.decideOnEnded(
                manualPause = false, casting = false, skipPending = false,
                hasNextMediaItem = true, hasUnpreparedInQueue = true, canExtendInfinite = true,
            ),
        )
        assertEquals(
            PlaybackFsm.EndAction.ADVANCE_UNPREPARED,
            PlaybackFsm.decideOnEnded(
                manualPause = false, casting = false, skipPending = false,
                hasNextMediaItem = false, hasUnpreparedInQueue = true, canExtendInfinite = true,
            ),
        )
        assertEquals(
            PlaybackFsm.EndAction.REFILL_QUEUE,
            PlaybackFsm.decideOnEnded(
                manualPause = false, casting = false, skipPending = false,
                hasNextMediaItem = false, hasUnpreparedInQueue = false, canExtendInfinite = true,
            ),
        )
        assertEquals(
            PlaybackFsm.EndAction.STOP_AT_PLAYLIST_END,
            PlaybackFsm.decideOnEnded(
                manualPause = true, casting = false, skipPending = false,
                hasNextMediaItem = true, hasUnpreparedInQueue = true, canExtendInfinite = true,
            ),
        )
    }

    @Test
    fun foregroundPolicyAndAudioUsageFilterMatchHyperOsRules() {
        // В фоне во время буферизации смены трека при уже поднятом FGS — НЕ снимаем foreground.
        assertTrue(
            ForegroundPlaybackPolicy.shouldKeepForeground(
                isForegroundRunning = true,
                isAppForeground = false,
                playWhenReady = true,
                playbackState = Player.STATE_BUFFERING,
                mediaItemCount = 1,
            ),
        )
        assertFalse(
            ForegroundPlaybackPolicy.shouldKeepForeground(
                isForegroundRunning = true,
                isAppForeground = true,
                playWhenReady = true,
                playbackState = Player.STATE_ENDED,
                mediaItemCount = 1,
            ),
        )
        assertFalse(
            ForegroundPlaybackPolicy.shouldKeepForeground(
                isForegroundRunning = true,
                isAppForeground = true,
                playWhenReady = false,
                playbackState = Player.STATE_READY,
                mediaItemCount = 1,
            ),
        )

        // Системные UI-клики и неизвестные звуки не считаются блокирующими.
        assertFalse(AudioFocusPolicy.isBlockingAudioUsage(SysAudioAttributes.USAGE_ASSISTANCE_SONIFICATION))
        assertFalse(AudioFocusPolicy.isBlockingAudioUsage(SysAudioAttributes.USAGE_UNKNOWN))
        assertTrue(AudioFocusPolicy.isBlockingAudioUsage(SysAudioAttributes.USAGE_MEDIA))
        assertTrue(AudioFocusPolicy.isBlockingAudioUsage(SysAudioAttributes.USAGE_VOICE_COMMUNICATION))
        assertTrue(AudioFocusPolicy.isBlockingAudioUsage(SysAudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE))
    }

    @Test
    fun eqResampleGainsAndAutoEq10BandWorkAndClamp() {
        val g5 = floatArrayOf(6f, 0f, -3f, 3f, 6f)
        val g10 = AudioFx.resampleGains(g5, AudioFx.FREQS, AudioFx.FREQS_10)
        assertEquals(10, g10.size)
        assertEquals(6f, g10[0], 0.01f) // 31 Гц <= 60 Гц
        assertEquals(6f, g10[9], 0.01f) // 16 кГц >= 14 кГц
        assertTrue(g10.all { it in -AudioFx.MAX_DB..AudioFx.MAX_DB })

        val back5 = AudioFx.resampleGains(g10, AudioFx.FREQS_10, AudioFx.FREQS)
        assertEquals(5, back5.size)
        assertEquals(6f, back5[0], 0.5f)
        assertEquals(6f, back5[4], 0.5f)

        val auto10 = AutoEqImport.parse10("GraphicEQ: 20 -20; 1000 4; 20000 18")
        assertEquals(10, auto10.size)
        assertEquals(-12f, auto10[0], 0.01f)
        assertEquals(4f, auto10[5], 0.05f) // 1000 Гц
        assertEquals(12f, auto10[9], 0.01f)
    }
}
