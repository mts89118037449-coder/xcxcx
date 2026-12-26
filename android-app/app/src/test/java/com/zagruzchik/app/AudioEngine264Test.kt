package com.zagruzchik.app

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessingPipeline
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import com.google.common.collect.ImmutableList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

/**
 * Акустические и спектральные тесты build 264 (Audiophile Audio Engine):
 * - MasteringLimiter: 0% THD ниже -0.3 dBFS, ограничение межотсчётных пиков, стерео-баланс;
 * - полный конвейер Media3 с EMPTY_BUFFER на PCM_16BIT и PCM_FLOAT;
 * - LavaDsp: doubledPhaseUnit (2φ), detectSpectralCutoffHz, стерео-связанный merge, bass-mono и чистый float;
 * - DspEqProcessor: 64-битные биквады, bass-mono > 150 Гц;
 * - SoundRestore Bluetooth 17.5 кГц и более живой AUTO;
 * - Streams.effectiveGraceMs, WAV 1411 kbps, студийные пресеты AudioFx.
 */
class AudioEngine264Test {

    private fun rms(x: FloatArray, from: Int = 0, to: Int = x.size): Double {
        var s = 0.0
        for (i in from until to) s += x[i].toDouble() * x[i]
        return sqrt(s / maxOf(1, to - from))
    }

    private fun peak(x: FloatArray): Float {
        var m = 0f
        for (v in x) if (abs(v) > m) m = abs(v)
        return m
    }

    @Test
    fun masteringLimiterIsTransparentBelowCeilingAndCatchesInterSamplePeaks() {
        val sr = 48000
        val limiter = MasteringLimiter(sr)
        val n = 4096
        val quietL = FloatArray(n) { (0.85 * sin(2.0 * PI * 1000.0 * it / sr)).toFloat() }
        val quietR = FloatArray(n) { (0.85 * sin(2.0 * PI * 1000.0 * it / sr)).toFloat() }
        val origL = quietL.copyOf()
        limiter.process(quietL, quietR)
        assertEquals("Ниже порога -0.3 dBFS гейн должен оставаться 1.0", 1.0f, limiter.currentGain(), 1e-6f)
        val d = limiter.lookaheadFrames
        var maxErr = 0f
        for (i in d until n) {
            val e = abs(quietL[i] - origL[i - d])
            if (e > maxErr) maxErr = e
        }
        assertEquals("Ожидалась бит-в-бит прозрачность ниже ceiling", 0f, maxErr, 1e-6f)

        // Громкий асимметричный стерео-сигнал с амплитудой 2.0: проверяем потолок и сохранение баланса L/R.
        limiter.reset()
        val loudL = FloatArray(n) { (2.0 * sin(2.0 * PI * 440.0 * it / sr)).toFloat() }
        val loudR = FloatArray(n) { (1.0 * sin(2.0 * PI * 440.0 * it / sr)).toFloat() }
        limiter.process(loudL, loudR)
        assertTrue(loudL.all { it.isFinite() } && loudR.all { it.isFinite() })
        assertTrue("Пик L должен быть строго < 0.995: ${peak(loudL)}", peak(loudL) < MasteringLimiter.SAFETY_CEILING)
        assertTrue("Пик R должен быть строго < 0.995: ${peak(loudR)}", peak(loudR) < MasteringLimiter.SAFETY_CEILING)
        val stablePeak = loudL.copyOfRange(n / 2, n).maxOf { abs(it) }
        assertTrue("Установившийся пик должен быть около 0.966 (-0.3 dBFS): $stablePeak", stablePeak in 0.90f..0.975f)
        val ratio = rms(loudL, n / 2, n) / rms(loudR, n / 2, n)
        assertEquals("Стерео-баланс L/R должен сохраняться 2:1", 2.0, ratio, 0.02)

        // Inter-sample пик: синус fs/4 с отсчётами ±0.7071; 4-точечный Catmull-Rom даёт ровно 1.25× (0.884 > 0.7071).
        val isp = MasteringLimiter.truePeak4x(-0.7071f, 0.7071f, 0.7071f, -0.7071f)
        assertTrue("truePeak4x должен детектировать inter-sample пик > 0.85, got=$isp", isp > 0.85f)
    }

    private class DelayPass(private val frames: Int) : BaseAudioProcessor() {
        private var bpf = 4
        private var held = ByteArray(0)
        private var heldLen = 0
        override fun onConfigure(f: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
            bpf = f.bytesPerFrame; held = ByteArray(frames * bpf); heldLen = 0; return f
        }
        override fun queueInput(inputBuffer: ByteBuffer) {
            val rem = inputBuffer.remaining(); if (rem == 0) return
            val inArr = ByteArray(rem); inputBuffer.get(inArr)
            val comb = ByteArray(heldLen + inArr.size)
            System.arraycopy(held, 0, comb, 0, heldLen)
            System.arraycopy(inArr, 0, comb, heldLen, inArr.size)
            val hold = frames * bpf
            val emit = (comb.size - hold).coerceAtLeast(0)
            if (emit > 0) {
                val out = replaceOutputBuffer(emit)
                out.put(comb, 0, emit); out.flip()
            }
            heldLen = comb.size - emit
            held = ByteArray(maxOf(hold, heldLen))
            System.arraycopy(comb, emit, held, 0, heldLen)
        }
        override fun onQueueEndOfStream() {
            if (heldLen > 0) {
                val out = replaceOutputBuffer(heldLen)
                out.put(held, 0, heldLen); out.flip(); heldLen = 0
            }
        }
    }

    @Test
    fun fullMedia3PipelineWithMasteringLimiterSurvivesEmptyBuffer() {
        val sr = 48000
        try {
            Exciter.level = 1
            DspEqProcessor.configure(
                enabled = true,
                gainsDb = floatArrayOf(3f, 0f, 0f, 1f, 3f),
                bass = 300,
                virt = 400,
                protectPeaks = true,
                leveling = false,
                quietBoostDb = 0,
            )
            for (enc in listOf(C.ENCODING_PCM_16BIT, C.ENCODING_PCM_FLOAT)) {
                val pipeline = AudioProcessingPipeline(
                    ImmutableList.of<AudioProcessor>(
                        DelayPass(sr / 10),
                        Exciter(),
                        DspEqProcessor(),
                        MasteringLimiterProcessor(null),
                    )
                )
                pipeline.configure(AudioProcessor.AudioFormat(sr, 2, enc))
                pipeline.flush()
                val bps = if (enc == C.ENCODING_PCM_FLOAT) 4 else 2
                fun makeBuf(frames: Int): ByteBuffer {
                    val b = ByteBuffer.allocateDirect(frames * 2 * bps).order(ByteOrder.nativeOrder())
                    repeat(frames) { i ->
                        val s = (0.7 * sin(2.0 * PI * 440.0 * i / sr)).toFloat()
                        if (enc == C.ENCODING_PCM_FLOAT) { b.putFloat(s); b.putFloat(s) }
                        else { val v = (s * 32767f).toInt().toShort(); b.putShort(v); b.putShort(v) }
                    }
                    b.flip(); return b
                }
                pipeline.queueInput(makeBuf(512)) // порождает EMPTY_BUFFER внутри pipeline
                var bytes = pipeline.output.let { val r = it.remaining(); it.position(it.limit()); r }
                pipeline.queueInput(makeBuf(sr / 2))
                var guard = 0
                while (guard++ < 32) {
                    val out = pipeline.output
                    if (!out.hasRemaining()) break
                    if (enc == C.ENCODING_PCM_FLOAT) {
                        while (out.remaining() >= 4) {
                            val v = out.float
                            assertTrue(v.isFinite() && abs(v) <= 1.0f)
                            bytes += 4
                        }
                    } else {
                        bytes += out.remaining(); out.position(out.limit())
                    }
                }
                pipeline.queueEndOfStream()
                while (!pipeline.isEnded && guard++ < 64) {
                    val out = pipeline.output
                    if (!out.hasRemaining()) break
                    bytes += out.remaining(); out.position(out.limit())
                }
                assertTrue("Ожидался непустой звук для enc=$enc, bytes=$bytes", bytes > 0)
            }
        } finally {
            Exciter.level = 0
            DspEqProcessor.configure(false, FloatArray(5), 0, 0, true, false, 0)
        }
    }

    @Test
    fun lavaDspDoubledPhaseCutoffStereoAndBassMono() {
        for (phi in listOf(0.0, PI / 4, PI / 3, PI / 2)) {
            val (ux, uy) = LavaDsp.doubledPhaseUnit(cos(phi).toFloat(), sin(phi).toFloat())
            assertEquals("cos(2φ) for $phi", cos(2 * phi), ux.toDouble(), 1e-4)
            assertEquals("sin(2φ) for $phi", sin(2 * phi), uy.toDouble(), 1e-4)
        }

        val sr = 44100
        val binHz = sr.toDouble() / LavaDsp.N_FFT
        val bins = LavaDsp.N_FFT / 2 + 1
        val mp3128 = FloatArray(bins) { b -> if (b * binHz <= 14000.0) 1.0f else 1e-5f }
        assertEquals(14500.0, LavaDsp.detectSpectralCutoffHz(mp3128, binHz), 1.0)
        val full = FloatArray(bins) { 1.0f }
        assertEquals(19500.0, LavaDsp.detectSpectralCutoffHz(full, binHz), 1.0)

        val n = 4096
        val monoSig = FloatArray(n) { (0.3 * sin(2.0 * PI * 1200.0 * it / sr) + 0.1 * sin(2.0 * PI * 12000.0 * it / sr)).toFloat() }
        val genSig = FloatArray(n) { (0.2 * sin(2.0 * PI * 15000.0 * it / sr)).toFloat() }
        val (outL, outR) = LavaDsp.addGeneratedTopStereo(monoSig, monoSig.copyOf(), genSig, genSig.copyOf(), sr, strengthPercent = 75)
        var maxDiff = 0f
        for (i in outL.indices) maxDiff = maxOf(maxDiff, abs(outL[i] - outR[i]))
        assertEquals("Симметричный L/R вход должен давать симметричный выход", 0f, maxDiff, 1e-5f)

        // preserveFloatHeadroom = true не обрезает чистый сигнал выше 0.95f.
        val hotL = FloatArray(1024) { 1.05f }
        val hotR = FloatArray(1024) { 1.05f }
        val (hwL, _) = LavaDsp.widenAndBassHarmonics(hotL, hotR, sr, 75, preserveFloatHeadroom = true)
        assertTrue("Чистый float headroom должен сохраняться > 1.0f, max=${peak(hwL)}", peak(hwL) > 1.0f)

        // Bass-Mono: 60 Гц side ослабляется, 2 кГц side усиливается.
        val subL = FloatArray(4096) { (0.4 * sin(2.0 * PI * 60.0 * it / sr)).toFloat() }
        val subR = FloatArray(4096) { -subL[it] }
        val (bmL, bmR) = LavaDsp.widenAndBassHarmonics(subL, subR, sr, 100, preserveFloatHeadroom = true)
        val inSubSide = rms(FloatArray(2048) { (subL[2048 + it] - subR[2048 + it]) * 0.5f })
        val outSubSide = rms(FloatArray(2048) { (bmL[2048 + it] - bmR[2048 + it]) * 0.5f })
        // Однополюсный фильтр 100 Гц с коэффициентом 0.65 даёт на 60 Гц |1 - 0.65·H(60)| ≈ 0.60 (−4.3 дБ).
        assertTrue("60 Гц side должен стягиваться к моно: in=$inSubSide out=$outSubSide", outSubSide < inSubSide * 0.65)

        val hiL = FloatArray(4096) { (0.3 * sin(2.0 * PI * 2000.0 * it / sr)).toFloat() }
        val hiR = FloatArray(4096) { -hiL[it] }
        val (whL, whR) = LavaDsp.widenAndBassHarmonics(hiL, hiR, sr, 100, preserveFloatHeadroom = true)
        val inHiSide = rms(FloatArray(2048) { (hiL[2048 + it] - hiR[2048 + it]) * 0.5f })
        val outHiSide = rms(FloatArray(2048) { (whL[2048 + it] - whR[2048 + it]) * 0.5f })
        assertTrue("2 кГц side должен расширяться: in=$inHiSide out=$outHiSide", outHiSide > inHiSide * 1.05)
    }

    @Test
    fun dspEq64BitLowShelfAndBassMonoWidth() {
        val sr = 48000
        try {
            DspEqProcessor.configure(
                enabled = true,
                gainsDb = FloatArray(5),
                bass = 1000, // +6 дБ low-shelf @ 95 Гц
                virt = 1000, // расширение > 150 Гц
                protectPeaks = false,
                leveling = false,
                quietBoostDb = 0,
            )
            val eq = DspEqProcessor()
            eq.configure(AudioProcessor.AudioFormat(sr, 2, C.ENCODING_PCM_FLOAT))
            eq.flush()

            fun measure(freqHz: Double, opposite: Boolean): Pair<Double, Double> {
                eq.flush()
                val n = 16384
                val b = ByteBuffer.allocateDirect(n * 8).order(ByteOrder.nativeOrder())
                for (i in 0 until n) {
                    val s = (0.15 * sin(2.0 * PI * freqHz * i / sr)).toFloat()
                    b.putFloat(s); b.putFloat(if (opposite) -s else s)
                }
                b.flip()
                eq.queueInput(b)
                val out = eq.output
                val lArr = FloatArray(n)
                val rArr = FloatArray(n)
                for (i in 0 until n) {
                    lArr[i] = out.float
                    rArr[i] = out.float
                }
                val start = n / 2
                val side = FloatArray(n - start) { (lArr[start + it] - rArr[start + it]) * 0.5f }
                return rms(lArr, start, n) to rms(side)
            }

            val inRms = 0.15 / sqrt(2.0)
            val (bassRms, _) = measure(50.0, opposite = false)
            val bassGainDb = 20.0 * log10(bassRms / inRms)
            assertEquals("Low-shelf +6 дБ @ 50 Гц", 5.6, bassGainDb, 0.8)

            val (hiRms, _) = measure(10000.0, opposite = false)
            val hiGainDb = 20.0 * log10(hiRms / inRms)
            assertEquals("10 кГц не должен смещаться от bass shelf", 0.0, hiGainDb, 0.25)

            val (_, subSide) = measure(50.0, opposite = true)
            val (_, airSide) = measure(2000.0, opposite = true)
            assertTrue("2 кГц side ($airSide) должен быть заметно шире 1.0× ($inRms)", airSide > inRms * 1.3)
            assertTrue("50 Гц side должен оставаться сдержанным (Bass-Mono)", subSide < airSide * 1.5)
        } finally {
            DspEqProcessor.configure(false, FloatArray(5), 0, 0, true, false, 0)
        }
    }

    @Test
    fun soundRestoreStreamsHttpAndPresetsUpgraded() {
        val bt = SoundRestore.paramsFor(SoundRestore.Mode.AUTO, SoundRestore.Output.BLUETOOTH, btSpeaker = false, eco = false)
        assertTrue("Потолок BT должен быть >= 17.5 кГц, got=${bt.topCeilingHz}", bt.topCeilingHz >= 17500.0)
        assertTrue("Сила AUTO должна быть >= 0.8, got=${bt.strength}", bt.strength >= 0.8f)

        val s320 = StreamInfo("https://ru.hitmos.site/1.mp3", "https://ru.hitmos.site/1.mp3", "Hitmotop · MP3 320", null, "T")
        val sFlac = StreamInfo("https://example.com/1.flac", "https://example.com/1.flac", "Archive · FLAC", null, "T", confirmedFlac = true)
        val s192 = StreamInfo("https://example.com/1.mp3", "https://example.com/1.mp3", "Muzsky · MP3 192", null, "T")
        val s128 = StreamInfo("https://example.com/1.mp3", "https://example.com/1.mp3", "Muzok · MP3 128", null, "T")
        assertEquals(0L, Streams.effectiveGraceMs(600L, s320))
        assertEquals(0L, Streams.effectiveGraceMs(600L, sFlac))
        assertEquals(600L, Streams.effectiveGraceMs(600L, s192))
        assertEquals(1150L, Streams.effectiveGraceMs(600L, s128))
        assertEquals(600L, Streams.effectiveGraceMs(600L, null))

        val wavHeader = "RIFF\u0024\u0000\u0000\u0000WAVEfmt ".toByteArray(Charsets.ISO_8859_1)
        assertEquals(1411, Http.detectAudioBitrate(wavHeader, 20_000_000L, 180))

        val names = AudioFx.PRESETS.map { it.name }
        assertTrue(names.contains("Hi-Fi Студия"))
        assertTrue(names.contains("Глубокий бас"))
        assertTrue(names.contains("Чистый воздух"))
    }
}
