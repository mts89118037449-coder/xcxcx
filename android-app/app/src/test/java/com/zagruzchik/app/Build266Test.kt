package com.zagruzchik.app

import android.media.AudioManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Юнит-тесты Build 266:
 * - регистронезависимая дедупликация исполнителей (Library, LibraryPage, Pulse, TasteMapSheet);
 * - правильное склонение «исполнитель / исполнителя / исполнителей»;
 * - машина состояний аудиофокуса и защита от зависшего приглушения (AudioFocusPolicy).
 */
class Build266Test {

    @Test
    fun groupTracksByArtistMergesCaseAndPicksCleanDisplayName() {
        val tracks = listOf(
            Track("Иди за мной", "playingtheangel"),
            Track("Другой трек", "Playingtheangel"),
            Track("Фитовый трек", "playingtheangel feat. Гость"),
            Track("Хит", "instasamka"),
            Track("Хит 2", "INSTASAMKA"),
        )
        val groups = Library.groupTracksByArtist(tracks)
        assertEquals(2, groups.size)

        val first = groups[0]
        assertEquals("Playingtheangel", first.first)
        assertEquals(3, first.second.size)

        val second = groups[1]
        assertEquals("INSTASAMKA", second.first)
        assertEquals(2, second.second.size)
    }

    @Test
    fun pickArtistDisplayNamePrefersMixedThenUpperThenLower() {
        assertEquals("Playingtheangel", Library.pickArtistDisplayName(listOf("playingtheangel", "Playingtheangel")))
        assertEquals("INSTASAMKA", Library.pickArtistDisplayName(listOf("instasamka", "INSTASAMKA")))
        assertEquals("Miyagi", Library.pickArtistDisplayName(listOf("MIYAGI", "Miyagi", "miyagi")))
        assertEquals("ёжик", Library.pickArtistDisplayName(listOf("ёжик")))
        assertEquals("", Library.pickArtistDisplayName(listOf("   ", "")))
    }

    @Test
    fun groupTracksByArtistMergesYoAndE() {
        val tracks = listOf(
            Track("Трек 1", "Ёлка"),
            Track("Трек 2", "елка"),
        )
        val groups = Library.groupTracksByArtist(tracks)
        assertEquals(1, groups.size)
        assertEquals("Ёлка", groups[0].first)
        assertEquals(2, groups[0].second.size)
    }

    @Test
    fun artistsWordFormatsRussianPluralsCorrectly() {
        assertEquals("1 исполнитель", LibraryPage.artistsWord(1))
        assertEquals("2 исполнителя", LibraryPage.artistsWord(2))
        assertEquals("4 исполнителя", LibraryPage.artistsWord(4))
        assertEquals("5 исполнителей", LibraryPage.artistsWord(5))
        assertEquals("11 исполнителей", LibraryPage.artistsWord(11))
        assertEquals("14 исполнителей", LibraryPage.artistsWord(14))
        assertEquals("21 исполнитель", LibraryPage.artistsWord(21))
        assertEquals("22 исполнителя", LibraryPage.artistsWord(22))
    }

    @Test
    fun pulsePeriodArtistsMergesCaseAndSumsDuration() {
        val period = Pulse.Period(
            name = "2026-12-26",
            tracks = listOf(
                Pulse.Play(Track("Трек 1", "playingtheangel"), ms = 120_000L, plays = 1),
                Pulse.Play(Track("Трек 2", "Playingtheangel"), ms = 180_000L, plays = 1),
                Pulse.Play(Track("Трек 3", "Другой"), ms = 90_000L, plays = 1),
            ),
        )
        assertEquals(2, period.artists.size)
        assertEquals("Playingtheangel", period.artists[0].key)
        assertEquals(300_000L, period.artists[0].value)
        assertEquals("Другой", period.artists[1].key)
        assertEquals(90_000L, period.artists[1].value)
    }

    @Test
    fun tasteMapAnalyzeDnaMergesArtistCaseAndPrefersCapitalizedName() {
        val dna = TasteMapSheet.analyzeDna(
            favorites = listOf(
                Track("Трек 1", "playingtheangel", durationSec = 180),
                Track("Трек 2", "Playingtheangel", durationSec = 200),
            ),
            history = emptyList(),
        )
        assertEquals(1, dna.uniqueArtists)
        assertEquals(1, dna.topArtists.size)
        assertEquals("Playingtheangel", dna.topArtists[0].name)
        assertEquals(2, dna.topArtists[0].count)
    }

    @Test
    fun audioFocusPolicyHandlesGrantDelayedAndFail() {
        val granted = AudioFocusPolicy.onRequestResult(
            AudioFocusPolicy.State(),
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
            isPlayingOrReady = true,
        )
        assertTrue(granted.state.hasFocus)
        assertFalse(granted.state.ducked)
        assertEquals(AudioFocusPolicy.Action.SET_VOLUME, granted.action)
        assertEquals(1f, granted.targetVolume)

        val delayed = AudioFocusPolicy.onRequestResult(
            AudioFocusPolicy.State(),
            AudioManager.AUDIOFOCUS_REQUEST_DELAYED,
            isPlayingOrReady = true,
        )
        assertFalse(delayed.state.hasFocus)
        assertTrue(delayed.state.resumeOnGain)
        assertTrue(delayed.state.pausedByFocus)
        assertEquals(AudioFocusPolicy.Action.PAUSE_FOR_FOCUS, delayed.action)

        val gainedAfterDelay = AudioFocusPolicy.onFocusChange(
            delayed.state,
            AudioManager.AUDIOFOCUS_GAIN,
            isPlayWhenReady = false,
            manualPause = false,
        )
        assertTrue(gainedAfterDelay.state.hasFocus)
        assertFalse(gainedAfterDelay.state.resumeOnGain)
        assertEquals(AudioFocusPolicy.Action.RESUME_FROM_FOCUS, gainedAfterDelay.action)
        assertEquals(1f, gainedAfterDelay.targetVolume)

        val failed = AudioFocusPolicy.onRequestResult(
            AudioFocusPolicy.State(hasFocus = true),
            AudioManager.AUDIOFOCUS_REQUEST_FAILED,
            isPlayingOrReady = true,
        )
        assertFalse(failed.state.hasFocus)
        assertEquals(AudioFocusPolicy.Action.NONE, failed.action)
    }

    @Test
    fun audioFocusPolicyHandlesDuckAndStuckDuckAutoRestore() {
        val duck = AudioFocusPolicy.onFocusChange(
            AudioFocusPolicy.State(hasFocus = true),
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK,
            isPlayWhenReady = true,
            manualPause = false,
        )
        assertTrue(duck.state.ducked)
        assertEquals(AudioFocusPolicy.Action.SET_VOLUME, duck.action)
        assertEquals(AudioFocusPolicy.DUCK_VOLUME, duck.targetVolume)
        assertTrue(duck.scheduleDuckWatchdog)

        assertTrue(AudioFocusPolicy.shouldAutoRestoreDuck(duck.state, otherActiveAudioCount = 0, elapsedSinceDuckMs = AudioFocusPolicy.STUCK_DUCK_CHECK_MS))
        assertFalse(AudioFocusPolicy.shouldAutoRestoreDuck(duck.state, otherActiveAudioCount = 1, elapsedSinceDuckMs = AudioFocusPolicy.MAX_DUCK_DURATION_MS - 1L))
        // Жёсткий потолок MAX_DUCK_DURATION_MS снимает зависший ducking даже при paused-плеерах в activePlaybackConfigurations.
        assertTrue(AudioFocusPolicy.shouldAutoRestoreDuck(duck.state, otherActiveAudioCount = 1, elapsedSinceDuckMs = AudioFocusPolicy.MAX_DUCK_DURATION_MS))
        assertFalse(AudioFocusPolicy.shouldAutoRestoreDuck(duck.state, otherActiveAudioCount = 0, elapsedSinceDuckMs = AudioFocusPolicy.STUCK_DUCK_CHECK_MS - 1L))
        assertFalse(AudioFocusPolicy.shouldAutoRestoreDuck(AudioFocusPolicy.State(ducked = false), otherActiveAudioCount = 0, elapsedSinceDuckMs = 10_000L))
    }

    @Test
    fun audioFocusPolicyHandlesTransientAndPermanentLossRespectingManualPause() {
        val transientLoss = AudioFocusPolicy.onFocusChange(
            AudioFocusPolicy.State(hasFocus = true, ducked = true),
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            isPlayWhenReady = true,
            manualPause = false,
        )
        assertFalse(transientLoss.state.ducked)
        assertTrue(transientLoss.state.resumeOnGain)
        assertTrue(transientLoss.state.pausedByFocus)
        assertEquals(AudioFocusPolicy.Action.PAUSE_FOR_FOCUS, transientLoss.action)
        assertEquals(1f, transientLoss.targetVolume)

        val gainAuto = AudioFocusPolicy.onFocusChange(
            transientLoss.state,
            AudioManager.AUDIOFOCUS_GAIN,
            isPlayWhenReady = false,
            manualPause = false,
        )
        assertEquals(AudioFocusPolicy.Action.RESUME_FROM_FOCUS, gainAuto.action)
        assertEquals(1f, gainAuto.targetVolume)

        val gainManual = AudioFocusPolicy.onFocusChange(
            transientLoss.state,
            AudioManager.AUDIOFOCUS_GAIN,
            isPlayWhenReady = false,
            manualPause = true,
        )
        assertEquals(AudioFocusPolicy.Action.SET_VOLUME, gainManual.action)
        assertEquals(1f, gainManual.targetVolume)

        val permLoss = AudioFocusPolicy.onFocusChange(
            AudioFocusPolicy.State(hasFocus = true, ducked = true),
            AudioManager.AUDIOFOCUS_LOSS,
            isPlayWhenReady = true,
            manualPause = false,
        )
        assertFalse(permLoss.state.hasFocus)
        assertFalse(permLoss.state.ducked)
        assertFalse(permLoss.state.resumeOnGain)
        assertTrue(permLoss.state.pausedByFocus)
        assertEquals(AudioFocusPolicy.Action.PAUSE_PERMANENT, permLoss.action)
        assertEquals(1f, permLoss.targetVolume)
    }
}
