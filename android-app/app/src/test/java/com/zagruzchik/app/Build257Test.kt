package com.zagruzchik.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Build 257: поток при переходе между разделами не рвётся, а едет направленно. */
class Build257Test {
    @Test fun flowDurationByDistance() {
        assertEquals(420L, FlowTransition.durationMs(0, 1))
        assertEquals(480L, FlowTransition.durationMs(0, 2))
        assertEquals(600L, FlowTransition.durationMs(0, 4))
        assertEquals(420L, FlowTransition.durationMs(1, 0))
    }

    @Test fun flowCurveContinuousNoJump() {
        assertEquals(0f, FlowTransition.easeInOutCubic(0f), 0.0001f)
        assertEquals(0.5f, FlowTransition.easeInOutCubic(0.5f), 0.0001f)
        assertEquals(1f, FlowTransition.easeInOutCubic(1f), 0.0001f)
        // Соседние кадры 60 fps: шаг кривой малый, всплеска нет.
        var prev = 0f
        var maxStep = 0f
        for (i in 1..25) {
            val v = FlowTransition.easeInOutCubic(i / 25f)
            maxStep = maxOf(maxStep, v - prev)
            assertTrue(v >= prev)
            prev = v
        }
        // У easeInOutCubic в центре (t = 0.5) производная равна 3.0, поэтому при 25 шагах (dt = 0.04) точный максимум 0.1153 < 0.13.
        assertTrue("maxStep=$maxStep", maxStep < 0.13f)
    }
    @Test fun losslessBeatsMp3_320() {
        val flac = Streams.streamScore(StreamInfo("https://x/a.flac", "https://x/a.flac", "Звук · FLAC", null, "t"))
        val mp3 = Streams.streamScore(StreamInfo("https://x/a.mp3", "https://x/a.mp3", "LightAudio · MP3 320", null, "t"))
        assertTrue(flac > mp3)
        assertTrue(Streams.isLossless("https://x/a", "Яндекс Музыка · FLAC"))
        assertTrue(!Streams.isLossless("https://x/a.mp3", "VK · MP3 320"))
    }

    @Test fun twoArtistsFromTitleFeat() {
        // Кейс Danil: Аймори и Алекс Террибл, второй только в названии.
        assertEquals(
            listOf("Аймори", "Алекс Террибл"),
            ArtistUtils.allArtists("Аймори", "Rumbling (feat. Алекс Террибл)"),
        )
        assertEquals(
            listOf("Аймори", "Алекс Террибл"),
            ArtistUtils.allArtists("Аймори", "Rumbling — Аймори, Алекс Террибл"),
        )
        assertEquals("Аймори, Алекс Террибл",
            ArtistUtils.displayArtists("Аймори, Алекс Террибл", "Rumbling"))
    }

    @Test fun seekProxyForRussianCatalogs() {
        // LightAudio и соседи ломают Range: перемотка только через прокси.
        assertTrue(SeekableStreamDataSource.needsSeekableProxy("https://lightaudio.ru/x.mp3"))
        assertTrue(SeekableStreamDataSource.needsSeekableProxy("https://hitmcdn.com/x.mp3"))
        assertTrue(SeekableStreamDataSource.needsSeekableProxy("https://muzofond.fm/x.mp3"))
        assertFalse(SeekableStreamDataSource.needsSeekableProxy("https://example.com/x.mp3"))
        assertFalse(SeekableStreamDataSource.needsSeekableProxy(null))
    }

    @Test fun paletteKeepsWhiteSpotlightAndFillsSix() {
        // Чёрный чувак, красное вокруг, белый прожектор снизу.
        val pal = CosmicAuroraHeaderView.visibleCoverPalette(
            intArrayOf(0xFFD81F26.toInt(), 0xFFF5F5F5.toInt(), 0xFF0A0A0A.toInt()))
        assertEquals(6, pal.size)
        // Белый остался мягким белым, а не превратился в фиолетовый.
        assertEquals(0xFFE8E6F2.toInt(), pal[1])
        // Чёрный стал сероватым лучом, а не дырой.
        assertEquals(0xFF9B97AC.toInt(), pal[2])
    }

    @Test fun liveNotFixedForStudioTrack() {
        assertTrue(Streams.liveMismatch("Song", "Song (Live)", "Internet Archive · FLAC"))
        assertTrue(Streams.liveMismatch("Song", "Song", "Live Music Archive · FLAC"))
        assertFalse(Streams.liveMismatch("Song (Live)", "Song (Live)", "Internet Archive · FLAC"))
        assertFalse(Streams.liveMismatch("Song", "Song", "Hitmotop · MP3 320"))
    }
}
