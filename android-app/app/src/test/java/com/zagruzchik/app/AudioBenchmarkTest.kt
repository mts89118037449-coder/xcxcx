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
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Автоматизированный JVM-бенчмарк качества звука (Этап 4):
 * - FFT-измерение уровня тона и THD+N через `LavaDsp.fft` с окном Ханна;
 * - точный комплекс-DFT на заданной частоте для измерения фазового сдвига;
 * - ITU-R BS.1770-4 K-weighted LUFS (48 кГц);
 * - 4× oversampled True-Peak (dBTP) через `MasteringLimiter.truePeak4x`.
 */
class AudioBenchmarkTest {

    internal object AudioDspMetrics {
        /** Комплексная амплитуда и фаза сигнала на произвольной частоте [freqHz] с окном Ханна. */
        fun dftAt(signal: FloatArray, from: Int, len: Int, sampleRate: Int, freqHz: Double): Pair<Double, Double> {
            var re = 0.0
            var im = 0.0
            var wSum = 0.0
            val omega = 2.0 * PI * freqHz / sampleRate
            for (i in 0 until len) {
                val w = 0.5 - 0.5 * cos(2.0 * PI * i / len)
                val s = signal[from + i].toDouble() * w
                re += s * cos(omega * i)
                im -= s * sin(omega * i)
                wSum += w
            }
            val scale = 2.0 / wSum.coerceAtLeast(1e-12)
            val amp = hypot(re, im) * scale
            val phase = atan2(im, re)
            return amp to phase
        }

        /** Уровень тона [freqHz] в dBFS по окну `[from, from+len)`. */
        fun measureToneDb(signal: FloatArray, from: Int, len: Int, sampleRate: Int, freqHz: Double): Double {
            val (amp, _) = dftAt(signal, from, len, sampleRate, freqHz)
            return 20.0 * log10(maxOf(amp, 1e-12))
        }

        /** Итеративное 64-битное FFT radix-2 на месте для точного измерения THD+N (пол < -130 дБ). */
        private fun fft64(re: DoubleArray, im: DoubleArray) {
            val n = re.size
            var j = 0
            for (i in 1 until n) {
                var bit = n shr 1
                while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
                j = j or bit
                if (i < j) {
                    val tr = re[i]; re[i] = re[j]; re[j] = tr
                    val ti = im[i]; im[i] = im[j]; im[j] = ti
                }
            }
            var len = 2
            while (len <= n) {
                val ang = -2.0 * PI / len
                val wr = cos(ang); val wi = sin(ang)
                var i = 0
                while (i < n) {
                    var cwr = 1.0; var cwi = 0.0
                    for (k in 0 until len / 2) {
                        val ur = re[i + k]; val ui = im[i + k]
                        val vr = re[i + k + len / 2] * cwr - im[i + k + len / 2] * cwi
                        val vi = re[i + k + len / 2] * cwi + im[i + k + len / 2] * cwr
                        re[i + k] = ur + vr; im[i + k] = ui + vi
                        re[i + k + len / 2] = ur - vr; im[i + k + len / 2] = ui - vi
                        val nwr = cwr * wr - cwi * wi; cwi = cwr * wi + cwi * wr; cwr = nwr
                    }
                    i += len
                }
                len = len shl 1
            }
        }

        /** THD+N (дБ) в 64-битной арифметике на когерентной частоте (целое число периодов, без утечки). */
        fun measureThdPlusNoiseDb(signal: FloatArray, from: Int, nFft: Int, sampleRate: Int, fundamentalHz: Double): Double {
            val re = DoubleArray(nFft) { signal[from + it].toDouble() }
            val im = DoubleArray(nFft)
            fft64(re, im)
            val fundBin = kotlin.math.round(fundamentalHz * nFft / sampleRate).toInt().coerceIn(0, nFft / 2)
            var fundPower = 0.0
            var restPower = 0.0
            for (b in 1 until nFft / 2) {
                val p = re[b] * re[b] + im[b] * im[b]
                if (abs(b - fundBin) <= 1) fundPower += p else restPower += p
            }
            return 10.0 * log10(maxOf(restPower, 1e-24) / maxOf(fundPower, 1e-24))
        }

        /** Ближайшая когерентная частота (целое число периодов на [nFft] отсчётов) — без спектральной утечки. */
        fun coherentFreq(targetHz: Double, sampleRate: Int, nFft: Int): Double =
            kotlin.math.round(targetHz * nFft / sampleRate) * sampleRate / nFft

        /** 4× oversampled True-Peak (dBTP) по стереосигналу. */
        fun measureTruePeakDbtp(left: FloatArray, right: FloatArray, from: Int = 0): Double {
            var peak = 0f
            val end = minOf(left.size, right.size)
            for (i in (from + 3) until end) {
                val tpL = MasteringLimiter.truePeak4x(left[i - 3], left[i - 2], left[i - 1], left[i])
                val tpR = MasteringLimiter.truePeak4x(right[i - 3], right[i - 2], right[i - 1], right[i])
                peak = maxOf(peak, tpL, tpR)
            }
            return 20.0 * log10(maxOf(peak.toDouble(), 1e-12))
        }

        private fun applyBiquad(x: FloatArray, b0: Double, b1: Double, b2: Double, a1: Double, a2: Double): DoubleArray {
            val y = DoubleArray(x.size)
            var z1 = 0.0
            var z2 = 0.0
            for (i in x.indices) {
                val s = x[i].toDouble()
                val out = b0 * s + z1
                z1 = b1 * s - a1 * out + z2
                z2 = b2 * s - a2 * out
                y[i] = out
            }
            return y
        }

        private fun applyBiquad(x: DoubleArray, b0: Double, b1: Double, b2: Double, a1: Double, a2: Double): DoubleArray {
            val y = DoubleArray(x.size)
            var z1 = 0.0
            var z2 = 0.0
            for (i in x.indices) {
                val s = x[i]
                val out = b0 * s + z1
                z1 = b1 * s - a1 * out + z2
                z2 = b2 * s - a2 * out
                y[i] = out
            }
            return y
        }

        /** Интегрированная громкость ITU-R BS.1770-4 K-weighted LUFS для 48 кГц стереосигнала. */
        fun measureKWeightedLufs48k(left: FloatArray, right: FloatArray, from: Int = 0): Double {
            fun kWeight(ch: FloatArray): DoubleArray {
                val shelf = applyBiquad(
                    ch,
                    1.53512485958697, -2.69169618940638, 1.19839281085285,
                    -1.69065929318241, 0.73248077421585,
                )
                return applyBiquad(
                    shelf,
                    1.0, -2.0, 1.0,
                    -1.99004745483398, 0.99007225036621,
                )
            }
            val kl = kWeight(left)
            val kr = kWeight(right)
            val end = minOf(kl.size, kr.size)
            var sumL = 0.0
            var sumR = 0.0
            val count = (end - from).coerceAtLeast(1)
            for (i in from until end) {
                sumL += kl[i] * kl[i]
                sumR += kr[i] * kr[i]
            }
            val energy = (sumL + sumR) / count
            return -0.691 + 10.0 * log10(maxOf(energy, 1e-18))
        }

        /** Кратчайшая разность фаз в радианах `[-π, π]`. */
        fun phaseDiffRad(a: Double, b: Double): Double {
            var d = a - b
            while (d > PI) d -= 2.0 * PI
            while (d < -PI) d += 2.0 * PI
            return abs(d)
        }
    }

    @Test
    fun lavaResampler48To441RoundTripPhaseFlatnessAndAntiAliasing() {
        val sr48 = 48000
        val n = 16384
        val midStart = 4096
        val midLen = 4096

        val freqs = listOf(440.0, 1000.0, 8000.0, 15000.0).map { AudioDspMetrics.coherentFreq(it, sr48, midLen) }
        val summary = StringBuilder("BENCHMARK LavaResampler 48↔44.1: ")
        for (f in freqs) {
            val orig = FloatArray(n) { (0.5 * sin(2.0 * PI * f * it / sr48)).toFloat() }
            val down = LavaResampler.resample(orig, 48000, 44100)
            val back = LavaResampler.resample(down, 44100, 48000, n)

            val (origAmp, origPhase) = AudioDspMetrics.dftAt(orig, midStart, midLen, sr48, f)
            val (backAmp, backPhase) = AudioDspMetrics.dftAt(back, midStart, midLen, sr48, f)
            val gainDb = 20.0 * log10(maxOf(backAmp, 1e-12) / maxOf(origAmp, 1e-12))
            val phaseErr = AudioDspMetrics.phaseDiffRad(backPhase, origPhase)
            val thdN = AudioDspMetrics.measureThdPlusNoiseDb(back, midStart, midLen, sr48, f)
            summary.append("${f.toInt()}Hz(gain=${"%.3f".format(gainDb)}dB, dφ=${"%.4f".format(phaseErr)}rad, THD+N=${"%.1f".format(thdN)}dB) ")

            assertTrue("АЧХ на ${f} Гц вне ±0.25 дБ: $gainDb dB", abs(gainDb) <= 0.25)
            assertTrue("Сдвиг фазы на ${f} Гц >= 0.05 rad: $phaseErr", phaseErr < 0.05)
            assertTrue("THD+N на ${f} Гц >= -70 дБ: $thdN dB", thdN < -70.0)
        }

        // Проверка подавления алиасинга на 23 кГц при 48 000 -> 44 100 Гц (алиасится в 21 100 Гц).
        val hi23 = FloatArray(n) { (0.8 * sin(2.0 * PI * 23000.0 * it / sr48)).toFloat() }
        val inDb = AudioDspMetrics.measureToneDb(hi23, midStart, midLen, sr48, 23000.0)
        val down23 = LavaResampler.resample(hi23, 48000, 44100)
        val aliasDb = AudioDspMetrics.measureToneDb(down23, 4096, 4096, 44100, 21100.0)
        val attenDb = inDb - aliasDb
        summary.append("alias23kHzAtten=${"%.1f".format(attenDb)}dB")
        println(summary)
        assertTrue("Подавление алиасинга на 23 кГц должно быть > 60 дБ, got=$attenDb дБ", attenDb > 60.0)
    }

    @Test
    fun dspEq10BandAccuracyAndZeroDistortionOnFlat() {
        val sr = 48000
        val n = 16384
        val midStart = 8192
        val midLen = 4096

        fun runTone(freqHz: Double, gains10: FloatArray): FloatArray {
            DspEqProcessor.configure(
                enabled = true,
                gainsDb = gains10,
                bass = 0,
                virt = 0,
                protectPeaks = false,
                leveling = false,
                quietBoostDb = 0,
            )
            val proc = DspEqProcessor()
            proc.configure(AudioProcessor.AudioFormat(sr, 2, C.ENCODING_PCM_FLOAT))
            proc.flush()
            val buf = ByteBuffer.allocateDirect(n * 8).order(ByteOrder.nativeOrder())
            for (i in 0 until n) {
                val s = (0.25 * sin(2.0 * PI * freqHz * i / sr)).toFloat()
                buf.putFloat(s)
                buf.putFloat(s)
            }
            buf.flip()
            proc.queueInput(buf)
            val out = proc.output
            val res = FloatArray(n)
            for (i in 0 until n) {
                res[i] = out.float
                out.float // skip R
            }
            return res
        }

        try {
            val f1k = AudioDspMetrics.coherentFreq(1000.0, sr, midLen)
            val flatOut = runTone(f1k, FloatArray(10))
            val flatThd = AudioDspMetrics.measureThdPlusNoiseDb(flatOut, midStart, midLen, sr, f1k)
            assertTrue("Плоский 10-полосный EQ должен давать THD+N < -100 дБ, got=$flatThd дБ", flatThd < -100.0)

            val boost1k = FloatArray(10).apply { this[5] = 6f } // индекс 5 = 1000 Гц
            val inDb = 20.0 * log10(0.25)
            val g1k = AudioDspMetrics.measureToneDb(runTone(1000.0, boost1k), midStart, midLen, sr, 1000.0) - inDb
            val g250 = AudioDspMetrics.measureToneDb(runTone(250.0, boost1k), midStart, midLen, sr, 250.0) - inDb
            val g4k = AudioDspMetrics.measureToneDb(runTone(4000.0, boost1k), midStart, midLen, sr, 4000.0) - inDb
            println("BENCHMARK 10-band EQ: flatTHD+N=${"%.1f".format(flatThd)}dB, 1k=${"%.2f".format(g1k)}dB, 250=${"%.2f".format(g250)}dB, 4k=${"%.2f".format(g4k)}dB")
            assertEquals("1000 Гц должно усилиться на +6.0 ± 0.5 дБ", 6.0, g1k, 0.5)
            assertTrue("250 Гц должно быть < 1.0 дБ, got=$g250", abs(g250) < 1.0)
            assertTrue("4000 Гц должно быть < 1.0 дБ, got=$g4k", abs(g4k) < 1.0)
        } finally {
            DspEqProcessor.configure(false, FloatArray(5), 0, 0, true, false, 0)
        }
    }

    @Test
    fun fullAudiophileChainLufsInvarianceAndTruePeakSafety() {
        val sr = 48000
        val n = 16384
        try {
            // 1. Проверка инвариантности LUFS в LavaDsp.matchRmsStereo.
            val origL = FloatArray(n) { (0.28 * sin(2.0 * PI * 440.0 * it / sr) + 0.12 * sin(2.0 * PI * 3200.0 * it / sr)).toFloat() }
            val origR = FloatArray(n) { (0.28 * sin(2.0 * PI * 440.0 * it / sr) + 0.12 * sin(2.0 * PI * 3200.0 * it / sr + 0.4)).toFloat() }
            val genL = FloatArray(n) { (0.18 * sin(2.0 * PI * 14500.0 * it / sr)).toFloat() }
            val genR = FloatArray(n) { (0.18 * sin(2.0 * PI * 14500.0 * it / sr + 0.2)).toFloat() }
            val (addedL, addedR) = LavaDsp.addGeneratedTopStereo(origL, origR, genL, genR, sr, strengthPercent = 80)
            val (widL, widR) = LavaDsp.widenAndBassHarmonics(addedL, addedR, sr, 80, preserveFloatHeadroom = true)
            val (matchedL, matchedR) = LavaDsp.matchRmsStereo(origL, origR, widL, widR)

            val dryLufs = AudioDspMetrics.measureKWeightedLufs48k(origL, origR, from = 4096)
            val wetLufs = AudioDspMetrics.measureKWeightedLufs48k(matchedL, matchedR, from = 4096)
            assertTrue("Отклонение LUFS dry vs wet должно быть <= 0.5 LU: dry=$dryLufs wet=$wetLufs", abs(wetLufs - dryLufs) <= 0.5)

            // 2. Перегруженный вход +6 dBFS (амплитуда 2.0) через SoundRestoreDsp -> DspEq -> MasteringLimiter.
            val hotL = FloatArray(n) { (2.0 * sin(2.0 * PI * 1000.0 * it / sr)).toFloat() }
            val hotR = FloatArray(n) { (2.0 * sin(2.0 * PI * 1000.0 * it / sr)).toFloat() }
            val srDsp = SoundRestoreDsp(sr).apply {
                params = SoundRestoreDsp.Params(strength = 0.85f, bypassSoftCeil = true)
            }
            srDsp.process(hotL, hotR)
            val limiter = MasteringLimiter(sr)
            limiter.process(hotL, hotR)
            val hotDbtp = AudioDspMetrics.measureTruePeakDbtp(hotL, hotR, from = 4096)
            assertTrue("True-Peak на перегрузке +6 dBFS должен быть <= -0.15 dBTP, got=$hotDbtp", hotDbtp <= -0.15)

            // 3. Чистый сигнал -6 dBFS (амплитуда 0.5) без усиления: THD+N < -80 дБ.
            val cleanFreq = AudioDspMetrics.coherentFreq(1000.0, sr, 4096)
            val cleanL = FloatArray(n) { (0.5 * sin(2.0 * PI * cleanFreq * it / sr)).toFloat() }
            val cleanR = FloatArray(n) { (0.5 * sin(2.0 * PI * cleanFreq * it / sr)).toFloat() }
            DspEqProcessor.configure(false, FloatArray(10), 0, 0, true, false, 0)
            val eq = DspEqProcessor().apply { configure(AudioProcessor.AudioFormat(sr, 2, C.ENCODING_PCM_FLOAT)); flush() }
            val buf = ByteBuffer.allocateDirect(n * 8).order(ByteOrder.nativeOrder())
            for (i in 0 until n) { buf.putFloat(cleanL[i]); buf.putFloat(cleanR[i]) }
            buf.flip()
            eq.queueInput(buf)
            val out = eq.output
            for (i in 0 until n) { cleanL[i] = out.float; cleanR[i] = out.float }
            val cleanLim = MasteringLimiter(sr)
            cleanLim.process(cleanL, cleanR)
            val cleanThd = AudioDspMetrics.measureThdPlusNoiseDb(cleanL, 8192, 4096, sr, cleanFreq)
            println("BENCHMARK FullChain: ΔLUFS=${"%.3f".format(wetLufs - dryLufs)}LU, hotTP=${"%.2f".format(hotDbtp)}dBTP, cleanTHD+N=${"%.1f".format(cleanThd)}dB")
            assertTrue("THD+N чистого сигнала -6 dBFS должен быть < -80 дБ, got=$cleanThd дБ", cleanThd < -80.0)
        } finally {
            DspEqProcessor.configure(false, FloatArray(5), 0, 0, true, false, 0)
        }
    }
}
