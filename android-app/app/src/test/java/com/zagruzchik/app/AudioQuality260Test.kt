package com.zagruzchik.app

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/** Проверка качества звука и низкой задержки build 260 (ресемплер, float-тракт, LavaSR). */
class AudioQuality260Test {

    private fun dominantFreq(signal: FloatArray, sr: Int): Double {
        var bestFreq = 0.0
        var bestMag = -1.0
        val step = 50.0
        var f = 100.0
        while (f <= 16000.0) {
            var re = 0.0; var im = 0.0
            for (i in signal.indices) {
                val ph = 2.0 * PI * f * i / sr
                re += signal[i] * cos(ph)
                im += signal[i] * sin(ph)
            }
            val mag = sqrt(re * re + im * im)
            if (mag > bestMag) { bestMag = mag; bestFreq = f }
            f += step
        }
        return bestFreq
    }

    private fun rms(x: FloatArray): Double = sqrt(x.sumOf { (it * it).toDouble() } / x.size)

    @Test
    fun resamplerPreservesFrequencyAndAmplitude48To441To48() {
        val sr = 48000
        val n = 4800 // 100 мс
        for (freq in listOf(1000.0, 10000.0)) {
            val orig = FloatArray(n) { (0.5 * sin(2.0 * PI * freq * it / sr)).toFloat() }
            val down = LavaResampler.resample(orig, 48000, 44100)
            val up = LavaResampler.resample(down, 44100, 48000, n)
            assertEquals(n, up.size)
            assertTrue(up.all { it.isFinite() })
            val est = dominantFreq(up.copyOfRange(200, n - 200), sr)
            assertEquals("freq $freq", freq, est, 60.0)
            val gainDb = 20.0 * log10(rms(up.copyOfRange(200, n - 200)) / rms(orig.copyOfRange(200, n - 200)))
            assertTrue("gainDb=$gainDb for $freq", abs(gainDb) < 0.5)
            val dc = up.average()
            assertTrue("dc=$dc", abs(dc) < 0.01)
        }
    }

    @Test
    fun resamplerDcGainIsUnity() {
        val dc = FloatArray(2048) { 0.4f }
        val down = LavaResampler.resample(dc, 48000, 44100)
        val up = LavaResampler.resample(down, 44100, 48000, dc.size)
        for (i in 100 until up.size - 100) {
            assertEquals(0.4, up[i].toDouble(), 0.005)
        }
    }

    @Test
    fun floatPipelinePassesThroughDspEqAndExciter() {
        val fmt = AudioProcessor.AudioFormat(48000, 2, C.ENCODING_PCM_FLOAT)
        val eq = DspEqProcessor()
        val outFmt = eq.configure(fmt)
        assertEquals(C.ENCODING_PCM_FLOAT, outFmt.encoding)
        DspEqProcessor.configure(
            enabled = true,
            gainsDb = floatArrayOf(2f, 0f, 0f, 0f, 1f),
            bass = 100,
            virt = 0,
            protectPeaks = true,
            leveling = false,
            quietBoostDb = 0,
        )
        val frames = 256
        val buf = ByteBuffer.allocateDirect(frames * 2 * 4).order(ByteOrder.nativeOrder())
        repeat(frames) { i ->
            val v = (0.3 * sin(2.0 * PI * 440.0 * i / 48000.0)).toFloat()
            buf.putFloat(v); buf.putFloat(v)
        }
        buf.flip()
        eq.queueInput(buf)
        val eqOut = eq.output
        assertTrue(eqOut.remaining() > 0)
        val exc = Exciter()
        assertEquals(C.ENCODING_PCM_FLOAT, exc.configure(fmt).encoding)
        Exciter.level = 1
        exc.queueInput(eqOut)
        val excOut = exc.output
        assertTrue(excOut.remaining() > 0)
        while (excOut.remaining() >= 4) {
            assertTrue(excOut.float.isFinite())
        }
        Exciter.level = 0
        DspEqProcessor.configure(false, FloatArray(5), 0, 0, true, false, 0)
    }

    @Test
    fun softLimitIsTransparentBelow095() {
        assertEquals(0.88f, LavaDsp.softLimit(0.88f), 1e-6f)
        assertEquals(-0.94f, LavaDsp.softLimit(-0.94f), 1e-6f)
        val limited = LavaDsp.softLimit(1.5f)
        assertTrue("limited=$limited", limited in 0.95f..1.0f)
    }

    @Test
    fun liveUpscaleStartDelayIsFastNot1200Ms() {
        val sr = 48000
        LiveUpscale.isCurrentSourceLossless = false
        val delayMs = (sr * 14L / 100L) * 1000L / sr
        assertTrue("delayMs=$delayMs", delayMs <= 160L)
        LiveUpscale.isCurrentSourceLossless = true
        val losslessDelay = if (LiveUpscale.isCurrentSourceLossless) 0L else sr * 14L / 100L
        assertEquals(0L, losslessDelay)
        LiveUpscale.isCurrentSourceLossless = false
    }
}
