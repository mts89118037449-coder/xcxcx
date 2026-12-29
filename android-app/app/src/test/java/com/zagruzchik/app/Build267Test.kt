package com.zagruzchik.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Юнит-тесты Build 267:
 * - отключение скрытого системного приглушения VolumeShaper и мягкий ducking (0.55f);
 * - быстрое событийное восстановление громкости после ухода конкурирующего аудиопотока;
 * - условия открытия контрольной сессии аудиоэффектов (MiSound / Dolby Atmos);
 * - форматирование и diff снимков состояния фонового аудио для AppLog.
 */
class Build267Test {

    @Test
    fun audioFocusPolicyUsesAppManagedDuckingAndSofterDuckVolume() {
        assertTrue(AudioFocusPolicy.USE_APP_MANAGED_DUCKING)
        assertEquals(0.78f, AudioFocusPolicy.DUCK_VOLUME, 0.0001f)
    }

    @Test
    fun shouldAutoRestoreOnPlaybackIdleChecksDuckedOthersAndElapsed() {
        val ducked = AudioFocusPolicy.State(hasFocus = true, ducked = true)
        val notDucked = AudioFocusPolicy.State(hasFocus = true, ducked = false)

        assertTrue(
            AudioFocusPolicy.shouldAutoRestoreOnPlaybackIdle(
                state = ducked,
                otherActiveAudioCount = 0,
                elapsedSinceDuckMs = AudioFocusPolicy.IDLE_DUCK_RESTORE_MS,
            )
        )
        assertTrue(
            AudioFocusPolicy.shouldAutoRestoreOnPlaybackIdle(
                state = ducked,
                otherActiveAudioCount = 0,
                elapsedSinceDuckMs = 1_200L,
            )
        )
        assertFalse(
            AudioFocusPolicy.shouldAutoRestoreOnPlaybackIdle(
                state = ducked,
                otherActiveAudioCount = 0,
                elapsedSinceDuckMs = AudioFocusPolicy.IDLE_DUCK_RESTORE_MS - 1L,
            )
        )
        assertFalse(
            AudioFocusPolicy.shouldAutoRestoreOnPlaybackIdle(
                state = ducked,
                otherActiveAudioCount = 1,
                elapsedSinceDuckMs = 2_000L,
            )
        )
        assertFalse(
            AudioFocusPolicy.shouldAutoRestoreOnPlaybackIdle(
                state = notDucked,
                otherActiveAudioCount = 0,
                elapsedSinceDuckMs = 2_000L,
            )
        )
    }

    @Test
    fun shouldOpenControlSessionRequiresPositiveSessionNoBypassAndExplicitOptIn() {
        assertFalse(AudioFx.shouldOpenControlSession(audioSessionId = 42, bypass = false))
        assertTrue(AudioFx.shouldOpenControlSession(audioSessionId = 42, bypass = false, systemEffectsEnabled = true))
        assertFalse(AudioFx.shouldOpenControlSession(audioSessionId = 0, bypass = false, systemEffectsEnabled = true))
        assertFalse(AudioFx.shouldOpenControlSession(audioSessionId = -1, bypass = false, systemEffectsEnabled = true))
        assertFalse(AudioFx.shouldOpenControlSession(audioSessionId = 42, bypass = true, systemEffectsEnabled = true))
    }

    @Test
    fun backgroundAudioAuditDiffSummaryDetectsMeaningfulChangesOnly() {
        val base = BackgroundAudioAudit.Snapshot(
            fgsRunning = true,
            playbackOngoing = true,
            playerVolume = 1.0f,
            streamVolume = 10,
            streamMax = 15,
            hasFocus = true,
            ducked = false,
            audioSessionId = 77,
            effectSessionOpen = true,
            activeConfigs = 1,
            audioMode = 0,
            spatializerActive = false,
        )

        assertNull(BackgroundAudioAudit.diffSummary(base, base))
        assertNull(BackgroundAudioAudit.diffSummary(base, base.copy(playerVolume = 0.995f)))

        val changed = base.copy(
            fgsRunning = false,
            playerVolume = 0.35f,
            streamVolume = 7,
            hasFocus = false,
            ducked = true,
            audioSessionId = 88,
            activeConfigs = 2,
            spatializerActive = true,
        )
        val diff = BackgroundAudioAudit.diffSummary(base, changed)
        assertNotNull(diff)
        assertTrue(diff!!.contains("fgs:true->false"))
        assertTrue(diff.contains("vol:1.00->0.35"))
        assertTrue(diff.contains("stream:10/15->7/15"))
        assertTrue(diff.contains("focus:true->false"))
        assertTrue(diff.contains("duck:false->true"))
        assertTrue(diff.contains("sid:77->88"))
        assertTrue(diff.contains("cfgs:1->2"))
        assertTrue(diff.contains("spat:false->true"))
    }

    @Test
    fun backgroundAudioAuditFormatProducesCleanSingleLineSummary() {
        val snap = BackgroundAudioAudit.Snapshot(
            fgsRunning = true,
            playbackOngoing = true,
            playerVolume = 1.0f,
            streamVolume = 12,
            streamMax = 15,
            hasFocus = true,
            ducked = false,
            audioSessionId = 51,
            effectSessionOpen = true,
            activeConfigs = 1,
            audioMode = 0,
            spatializerActive = false,
        )
        val line = BackgroundAudioAudit.format(snap)
        assertEquals(
            "fgs=true ongoing=true vol=1.00 stream=12/15 focus=true duck=false sid=51 fxSess=true cfgs=1 mode=0 spat=false",
            line,
        )
    }
}
