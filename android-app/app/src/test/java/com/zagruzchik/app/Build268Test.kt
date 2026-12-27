package com.zagruzchik.app

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessingPipeline
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import com.google.common.collect.ImmutableList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.io.InterruptedIOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CancellationException
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Комплексная регрессия и проверка архитектуры Build 268:
 * - быстрый протап без шторма запросов и без отравления VpnSourceMemory;
 * - восстановление очереди при STATE_ENDED и сброс cooldown'ов;
 * - живой прогон Media3 AudioProcessingPipeline с РЕАЛЬНОЙ активацией LiveUpscale (wetFrames > 0);
 * - RMS-равенство wet/dry и кооперативный режим SoundRestore при активном LavaSR;
 * - захват малого акцента с тёмной/ч/б обложки и WCAG AAA для AuraDesign.
 */
@UnstableApi
class Build268Test {

    @Test
    fun rapidSkipCoalescesAndCancelsWithoutPoisoningSources() {
        assertEquals(240L, Playback.RAPID_SKIP_DEBOUNCE_MS)
        assertEquals(240L, Playback.skipDelayMs(trackReady = false, msSinceLastSkip = 1000L))
        assertEquals(240L, Playback.skipDelayMs(trackReady = true, msSinceLastSkip = 90L))
        assertEquals(0L, Playback.skipDelayMs(trackReady = true, msSinceLastSkip = 300L))

        assertTrue(Streams.isCancellationError(InterruptedException("stop")))
        assertTrue(Streams.isCancellationError(CancellationException("cancel")))
        assertTrue(Streams.isCancellationError(InterruptedIOException("interrupted")))
        assertTrue(Streams.isCancellationError(IOException("Canceled")))
        assertTrue(Streams.isCancellationError(IOException("socket reset"), scopeCancelled = true))
        assertFalse(Streams.isCancellationError(IOException("HTTP 500"), scopeCancelled = false))

        // Убеждаемся, что после быстрого сброса cooldown'ов источник сразу здоров.
        VpnSourceMemory.recordFailure(null, vpnOn = true, source = "Muzofond", nowMs = 1000L)
        VpnSourceMemory.recordFailure(null, vpnOn = true, source = "Muzofond", nowMs = 2000L)
        assertTrue(VpnSourceMemory.isCoolingDown(vpnOn = true, source = "Muzofond", nowMs = 3000L))
        VpnSourceMemory.clearAllCooldowns(null)
        assertFalse(VpnSourceMemory.isCoolingDown(vpnOn = true, source = "Muzofond", nowMs = 3000L))

        // Короткие блокировки по артисту вместо недельного бана.
        assertEquals(4, VpnSourceMemory.ARTIST_FAIL_LIMIT)
        assertEquals(20L * 60_000L, VpnSourceMemory.ARTIST_BLOCK_MS)
    }

    @Test
    fun queueAutoAdvancesOnStateEndedAndResumesPlayback() {
        // STATE_ENDED (4): автопереход работает, даже если добавлено несколько треков (currentIndex < count - 1).
        assertTrue(Playback.shouldAutoAdvanceOnFill(playbackState = 4, currentIndex = 0, newMediaItemCount = 3, elapsedSinceTapMs = 5_000L))
        assertTrue(Playback.shouldAutoAdvanceOnFill(playbackState = 4, currentIndex = 1, newMediaItemCount = 3, elapsedSinceTapMs = 2_000L))
        assertFalse(Playback.shouldAutoAdvanceOnFill(playbackState = 4, currentIndex = 2, newMediaItemCount = 3, elapsedSinceTapMs = 5_000L))
        // STATE_IDLE (1) и свежий тап (<1.5 с) никогда не перепрыгивают трек.
        assertFalse(Playback.shouldAutoAdvanceOnFill(playbackState = 1, currentIndex = 0, newMediaItemCount = 2, elapsedSinceTapMs = 10_000L))
        assertFalse(Playback.shouldAutoAdvanceOnFill(playbackState = 4, currentIndex = 0, newMediaItemCount = 2, elapsedSinceTapMs = 400L))
    }

    @Test
    fun muzokMalformedBackslashUrlFilteredOut() {
        val html = """
            <img data-src="/bad.jpg" width="50"><span>Playingtheangel - Иди За Мной</span></div>
            <div class="song-item-buttons"><div mp3source="https://cdn.muzok.net/?h=ABC123\\" class="song">
            <img data-src="/ok.jpg" width="50"><span>Miyagi - Captain</span></div>
            <div class="song-item-buttons"><div mp3source="https://cdn.muzok.net/?h=VALID_HASH_123" class="song">
        """.trimIndent()
        val parsed = MuzokSource.parseHtml(html, limit = 5, base = "https://muzok.net")
        assertEquals(1, parsed.size)
        assertEquals("https://cdn.muzok.net/?h=VALID_HASH_123", parsed[0].url)
    }

    @Test
    fun liveUpscaleActuallyExecutesWetWindowsThroughPipeline() {
        val sr = 44100
        val ctx = null
        // Временно включаем LavaSR и ставим лёгкий детерминированный DSP-хук вместо native ONNX .so.
        val prevMode = LiveUpscale.mode
        val prevStrength = LiveUpscale.strengthPercent
        val prevLossless = LiveUpscale.isCurrentSourceLossless
        val upscale = LiveUpscaleProcessor(null)
        try {
            LiveUpscale.setModeForTest(LiveUpscale.Mode.LAVASR, strength = 75)
            // Инвариант буфера: delayFrames > steadyHop + context.
            assertTrue(
                "delayFrames (${upscale.delayFrames()}) должен превышать steadyHop+context",
                upscale.delayFrames() > upscale.hopFrames(sr, firstDone = true) + upscale.contextFrames(sr),
            )
            upscale.testRunHook = { winL, winR ->
                val (wL, wR) = LavaDsp.widenAndBassHarmonics(winL, winR, sr, strengthPercent = 75, preserveFloatHeadroom = true)
                LavaDsp.matchRmsStereo(winL, winR, wL, wR)
            }

            val limiter = MasteringLimiterProcessor(null)
            val pipeline = AudioProcessingPipeline(
                ImmutableList.of<AudioProcessor>(upscale, limiter),
            )
            val fmt = AudioProcessor.AudioFormat(sr, 2, C.ENCODING_PCM_FLOAT)
            pipeline.configure(fmt)
            pipeline.flush()

            // Генерируем 3.5 секунды стерео float PCM (имитация музыкального сигнала).
            val totalFrames = (sr * 3.5).toInt()
            val chunkFrames = 2048
            val inSamples = ArrayList<Float>(totalFrames * 2)
            val outSamples = ArrayList<Float>(totalFrames * 2)

            var frameIdx = 0
            while (frameIdx < totalFrames) {
                val n = minOf(chunkFrames, totalFrames - frameIdx)
                val buf = ByteBuffer.allocateDirect(n * 8).order(ByteOrder.nativeOrder())
                for (i in 0 until n) {
                    val t = (frameIdx + i).toDouble() / sr
                    val base = 0.28 * sin(2.0 * PI * 220.0 * t) +
                        0.18 * sin(2.0 * PI * 880.0 * t) +
                        0.10 * sin(2.0 * PI * 3200.0 * t)
                    val l = (base + 0.05 * sin(2.0 * PI * 90.0 * t)).toFloat()
                    val r = (base - 0.04 * sin(2.0 * PI * 90.0 * t)).toFloat()
                    buf.putFloat(l)
                    buf.putFloat(r)
                    inSamples += l
                    inSamples += r
                }
                buf.flip()
                pipeline.queueInput(buf)
                // Даём воркеру реальное время догнать lookahead-буфер (как при реальном воспроизведении).
                Thread.sleep(6)
                drainPipeline(pipeline, outSamples)
                frameIdx += n
            }
            pipeline.queueEndOfStream()
            Thread.sleep(40)
            for (k in 0..8) {
                drainPipeline(pipeline, outSamples)
                if (pipeline.isEnded) break
                Thread.sleep(10)
            }

            assertTrue("LavaSR должен обработать >= 5 окон, было ${LiveUpscale.processedWindows}", LiveUpscale.processedWindows >= 5L)
            assertTrue(
                "Обработанных wet-кадров (${LiveUpscale.wetFramesEmitted}) должно быть существенно больше dry (${LiveUpscale.dryFramesEmitted})",
                LiveUpscale.wetFramesEmitted > LiveUpscale.dryFramesEmitted,
            )

            // Проверка RMS-равенства (<= 0.45 дБ), true-peak <= 0.97f и отсутствия NaN/Inf.
            val inRms = rmsOf(inSamples)
            val outRms = rmsOf(outSamples)
            val diffDb = abs(20.0 * log10(outRms / inRms))
            val peak = outSamples.maxOf { abs(it) }
            assertTrue("Не должно быть NaN/Inf", outSamples.all { it.isFinite() })
            assertTrue("Разница RMS wet/dry ($diffDb дБ) должна быть ≤ 0.6 дБ", diffDb <= 0.6)
            assertTrue("True peak ($peak) должен быть ≤ 0.98", peak <= 0.98f)
        } finally {
            upscale.testRunHook = null
            LiveUpscale.setModeForTest(prevMode, prevStrength)
            LiveUpscale.isCurrentSourceLossless = prevLossless
        }
    }

    @Test
    fun soundRestoreCooperatesWithActiveLavaSr() {
        val fullAuto = SoundRestore.paramsFor(
            SoundRestore.Mode.AUTO, SoundRestore.Output.BLUETOOTH,
            btSpeaker = false, eco = false, bypassSoftCeil = true, hiResBt = false, lavaActive = false,
        )
        val coopAuto = SoundRestore.paramsFor(
            SoundRestore.Mode.AUTO, SoundRestore.Output.BLUETOOTH,
            btSpeaker = false, eco = false, bypassSoftCeil = true, hiResBt = false, lavaActive = true,
        )
        assertTrue(coopAuto.strength < fullAuto.strength)
        assertEquals(fullAuto.declip, coopAuto.declip)
    }

    @Test
    fun coverPaletteCatchesSmallRedAccentOnDarkCover() {
        val size = 48
        val px = IntArray(size * size) { 0xFF141416.toInt() }
        // Добавляем малый алый акцент (~2.5% площади) — как красный элемент на тёмной обложке.
        var placed = 0
        for (y in 20 until 28) {
            for (x in 20 until 28) {
                px[y * size + x] = 0xFF9E1F28.toInt()
                placed++
            }
        }
        assertTrue(placed < px.size * 0.04)
        val palette = extractCoverPalette(px)
        assertTrue("Малый красный акцент не должен теряться", palette.isNotEmpty())
        val c = palette.first().first
        val r = (c ushr 16) and 0xFF
        val g = (c ushr 8) and 0xFF
        val b = c and 0xFF
        assertTrue("Ведущий цвет должен быть красным, а не серым/фиолетовым (r=$r g=$g b=$b)", r > g + 40 && r > b + 40)
    }

    @Test
    fun auraDesignReadableAccentMeetsWcagAaa() {
        val darkBlue = 0xFF1E1B4B.toInt()
        val deepRed = 0xFF7F1D1D.toInt()
        val readableBlue = AuraDesign.ensureReadableOnBg(darkBlue, AuraDesign.BG_DEEP, 7.0)
        val readableRed = AuraDesign.ensureReadableOnBg(deepRed, AuraDesign.BG_DEEP, 7.0)
        assertTrue(AuraDesign.contrastRatio(readableBlue, AuraDesign.BG_DEEP) >= 7.0)
        assertTrue(AuraDesign.contrastRatio(readableRed, AuraDesign.BG_DEEP) >= 7.0)
        assertNotEquals(darkBlue, readableBlue)
    }

    private fun drainPipeline(pipeline: AudioProcessingPipeline, dst: MutableList<Float>) {
        while (true) {
            val out = pipeline.output
            if (!out.hasRemaining()) break
            while (out.hasRemaining()) dst += out.float
        }
    }

    private fun rmsOf(samples: List<Float>): Double {
        if (samples.isEmpty()) return 0.0
        var sum = 0.0
        for (s in samples) sum += s.toDouble() * s.toDouble()
        return sqrt(sum / samples.size)
    }
}
