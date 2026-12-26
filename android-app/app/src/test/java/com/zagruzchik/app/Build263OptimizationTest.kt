package com.zagruzchik.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Регрессионные тесты build 263:
 * - 120 Гц frame-pacing с допуском VSync джиттера и плавными переходами;
 * - двуволной поиск Streams (Wave 1 РФ-источники не вытесняются медленной Wave 2 на 0 мс);
 * - пропуск IIR-анализа BeatSink при выключенном экране после сбора портрета трека;
 * - кэш BatteryEcoMode и байпас LiveUpscale в эко-режиме;
 * - SeekableStreamDataSource proxy-фильтр и мгновенный null для неизвестного URL.
 */
class Build263OptimizationTest {

    @Test
    fun framePacingHandles120HzJitterAndActiveTransitions() {
        val play60 = FramePacing.PLAYING_INTERVAL_NS
        val eco30 = FramePacing.ECO_INTERVAL_NS

        assertFalse(FramePacing.shouldDraw(8_333_333L, play60, animatingTransition = false, eco = false))
        assertTrue(FramePacing.shouldDraw(16_550_000L, play60, animatingTransition = false, eco = false))
        assertTrue(FramePacing.shouldDraw(16_500_000L, play60, animatingTransition = false, eco = false))

        assertFalse(FramePacing.shouldDraw(25_000_000L, eco30, animatingTransition = false, eco = true))
        assertTrue(FramePacing.shouldDraw(33_100_000L, eco30, animatingTransition = false, eco = true))

        assertTrue(FramePacing.shouldDraw(8_333_333L, play60, animatingTransition = true, eco = false))
        assertFalse(FramePacing.shouldDraw(8_333_333L, eco30, animatingTransition = true, eco = true))
    }

    @Test
    fun wave1AndWave2SearchTieringWorksWithoutEmptyFastPriorityBug() {
        assertFalse(
            Streams.shouldStartSlowWave(
                slowStarted = false,
                hasWinner = false,
                elapsedMs = 0L,
                slowDelayMs = 1600L,
                wave1AllDone = false,
            )
        )
        assertTrue(
            Streams.shouldStartSlowWave(
                slowStarted = false,
                hasWinner = false,
                elapsedMs = 400L,
                slowDelayMs = 1600L,
                wave1AllDone = true,
            )
        )
        assertTrue(
            Streams.shouldStartSlowWave(
                slowStarted = false,
                hasWinner = false,
                elapsedMs = 1600L,
                slowDelayMs = 1600L,
                wave1AllDone = false,
            )
        )
        assertFalse(
            Streams.shouldStartSlowWave(
                slowStarted = false,
                hasWinner = true,
                elapsedMs = 2500L,
                slowDelayMs = 1600L,
                wave1AllDone = true,
            )
        )
        assertFalse(
            Streams.shouldStartSlowWave(
                slowStarted = true,
                hasWinner = false,
                elapsedMs = 2500L,
                slowDelayMs = 1600L,
                wave1AllDone = true,
            )
        )

        for (src in listOf("Hitmotop", "Lmusic", "Muzmo", "Muzofond", "Muzsky", "Hitplayer", "Muzok", "Zaycev", "LightAudio")) {
            assertTrue("Ожидался Wave 1 для $src", Streams.isWave1Source(src))
        }
        for (src in listOf(
            "Europeana", "Newgrounds", "Library of Congress", "PixabayMusic", "NTS",
            "Incompetech", "PeerTube", "OC ReMix", "RadioBrowser", "SomaFM",
            "Mp3uk", "Mp3krol", "Muzrecord", "Audius", "Jamendo",
        )) {
            assertFalse("Ожидалась Wave 2 для $src", Streams.isWave1Source(src))
        }
    }

    @Test
    fun beatSinkSkipsBackgroundAnalysisAfterTrackProfileCollected() {
        assertTrue(BeatSink.shouldAnalyze(visualActive = true, windows = 5000L, beatsCount = 100))
        assertTrue(BeatSink.shouldAnalyze(visualActive = false, windows = 1599L, beatsCount = 40))
        assertFalse(BeatSink.shouldAnalyze(visualActive = false, windows = 1600L, beatsCount = 32))
        assertTrue(BeatSink.shouldAnalyze(visualActive = false, windows = 1600L, beatsCount = 10))
        assertFalse(BeatSink.shouldAnalyze(visualActive = false, windows = 2400L, beatsCount = 10))
    }

    @Test
    fun batteryEcoCacheAndThresholdRules() {
        assertFalse(BatteryEcoMode.isCacheFresh(nowMs = 1000L, cachedAtMs = -30_000L))
        assertTrue(BatteryEcoMode.isCacheFresh(nowMs = 15_000L, cachedAtMs = 10_000L))
        assertFalse(BatteryEcoMode.isCacheFresh(nowMs = 40_000L, cachedAtMs = 10_000L))
        assertTrue(BatteryEcoMode.shouldActivateEco(autoEnabled = true, levelPct = 15, isCharging = false))
        assertFalse(BatteryEcoMode.shouldActivateEco(autoEnabled = true, levelPct = 15, isCharging = true))
        assertFalse(BatteryEcoMode.shouldActivateEco(autoEnabled = false, levelPct = 10, isCharging = false))
    }

    @Test
    fun seekableProxyMatchesRuCatalogsAndUnknownFileReturnsNullFast() {
        assertTrue(SeekableStreamDataSource.needsSeekableProxy("https://ru.hitmos.site/get/music/1.mp3"))
        assertTrue(SeekableStreamDataSource.needsSeekableProxy("https://muzofond.fm/track.mp3"))
        assertTrue(SeekableStreamDataSource.needsSeekableProxy("https://lmusic.kz/api/download/1"))
        assertFalse(SeekableStreamDataSource.needsSeekableProxy("https://example.com/song.mp3"))

        val t0 = System.currentTimeMillis()
        val found = SeekableStreamDataSource.awaitCompletedFile("https://example.com/unknown-263.mp3", timeoutMs = 5_000L)
        val dt = System.currentTimeMillis() - t0
        assertNull(found)
        assertTrue("Ожидался мгновенный возврат null, dt=$dt", dt < 50L)
    }

    @Test
    fun awaitStreamDoesNotLaunchWave2WhenWave1WinsFastAndLaunchesOnMiss() {
        val exec = java.util.concurrent.Executors.newCachedThreadPool()
        try {
            var slowCalled = false
            val fastHit = exec.submit<StreamInfo?> {
                Thread.sleep(100L)
                StreamInfo("https://ru.hitmos.site/1.mp3", "https://ru.hitmos.site/1.mp3", "Hitmotop · MP3 320", null, "Test")
            }
            val slowPending = exec.submit<StreamInfo?> {
                Thread.sleep(3_000L)
                null
            }
            val winner = Streams.awaitStream(
                started = System.currentTimeMillis(),
                graceMs = 600L,
                fastPriority = emptyList(),
                fallback = listOf(fastHit, slowPending),
                startSlow = {
                    slowCalled = true
                    emptyList()
                },
                wanted = Track("Test", "Artist"),
                slowDelayMs = 1_600L,
                hasWave1FlacSource = false,
            )
            assertEquals("Hitmotop · MP3 320", winner?.source)
            assertFalse("Волна 2 не должна запускаться, когда Волна 1 быстро нашла 320 kbps", slowCalled)

            var slowCalledOnMiss = false
            val miss = exec.submit<StreamInfo?> { null }
            val fallbackWinner = Streams.awaitStream(
                started = System.currentTimeMillis(),
                graceMs = 600L,
                fastPriority = emptyList(),
                fallback = listOf(miss),
                startSlow = {
                    slowCalledOnMiss = true
                    listOf(java.util.concurrent.CompletableFuture.completedFuture(
                        StreamInfo("https://example.com/2.mp3", "https://example.com/2.mp3", "Audius · MP3 320", null, "Test")
                    ))
                },
                wanted = Track("Test", "Artist"),
                slowDelayMs = 1_600L,
                hasWave1FlacSource = false,
            )
            assertTrue("Волна 2 должна запускаться, когда Волна 1 завершилась пустой", slowCalledOnMiss)
            assertEquals("Audius · MP3 320", fallbackWinner?.source)
        } finally {
            exec.shutdownNow()
        }
    }

    @Test
    fun liveUpscaleEcoBypassMethodExists() {
        val m = LiveUpscaleProcessor::class.java.declaredMethods.firstOrNull { it.name.startsWith("shouldBypassForEco") }
        assertTrue("Ожидался метод shouldBypassForEco в LiveUpscaleProcessor", m != null)
    }
}
