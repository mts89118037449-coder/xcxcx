package com.zagruzchik.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Сборка 246, звуковой блок: офлайн-замеры на синтетике цифрами до/после.
 * Каждый тест печатает замер (видно в выводе JUnitCore) и проверяет порог.
 */
class Build246Test {
    private val sr = 44100

    private fun rms(x: FloatArray, from: Int, to: Int): Double {
        var s = 0.0
        for (i in from until to) s += x[i].toDouble() * x[i]
        return sqrt(s / (to - from))
    }

    private fun db(ratio: Double) = 20 * log10(ratio)

    /** Прогнать моно-сигнал через DSP в оба канала, вернуть левый выход с учётом задержки. */
    private fun runMono(input: FloatArray, params: SoundRestoreDsp.Params,
                        portrait: FloatArray? = null): Pair<FloatArray, SoundRestoreDsp> {
        val dsp = SoundRestoreDsp(sr)
        dsp.params = params
        dsp.portrait = portrait
        val l = input.copyOf(); val r = input.copyOf()
        // Блоками по 4096, как плеер, а не одним куском.
        var pos = 0
        while (pos < l.size) {
            val end = minOf(l.size, pos + 4096)
            val bl = l.copyOfRange(pos, end); val br = r.copyOfRange(pos, end)
            dsp.process(bl, br)
            bl.copyInto(l, pos); br.copyInto(r, pos)
            pos = end
        }
        val (tailL, _) = dsp.flushTail()
        // Сдвигаем выход назад на задержку: out[i] соответствует input[i].
        val out = FloatArray(input.size)
        val full = l + tailL
        for (i in out.indices) out[i] = full[i + SoundRestoreDsp.DELAY]
        return out to dsp
    }

    @Test
    fun declipRestoresPeakShape() {
        // Синус 200 Гц амплитудой 1.25, срезанный на 0.98 — классический клиппинг.
        val n = sr * 2
        val original = FloatArray(n) { (1.25 * sin(2 * PI * 200 * it / sr)).toFloat() }
        val clipped = FloatArray(n) { original[it].coerceIn(-0.98f, 0.98f) }
        val (out, dsp) = runMono(clipped, SoundRestoreDsp.Params(expander = 0f, crossfeed = 0f))
        // Ошибка формы против исходного синуса с оптимальным масштабом:
        // запас громкости под достроенный пик — не искажение, мерим именно форму.
        fun err(x: FloatArray): Double {
            var xy = 0.0; var yy = 0.0
            for (i in sr / 2 until n) { xy += x[i].toDouble() * original[i]; yy += original[i].toDouble() * original[i] }
            val scale = xy / yy
            var s = 0.0
            for (i in sr / 2 until n) { val d = x[i] - scale * original[i]; s += d * d }
            return sqrt(s / (n - sr / 2))
        }
        val errClipped = err(clipped); val errOut = err(out)
        val peakOut = out.maxOf { abs(it) }
        println("246 declip: RMS-ошибка формы клип=${"%.4f".format(errClipped)} " +
            "после=${"%.4f".format(errOut)}, пик выхода=${"%.3f".format(peakOut)}, " +
            "достроено сэмплов=${dsp.declippedSamples}")
        assertTrue("деклиппинг должен уменьшать ошибку формы", errOut < errClipped * 0.75)
        assertTrue(dsp.declippedSamples > 1000)
        // Неклипленный сигнал деклиппинг не трогает (build 259: без запаса, makeup=1.0).
        val clean = FloatArray(n) { (0.5 * sin(2 * PI * 200 * it / sr)).toFloat() }
        val (outClean, dspClean) = runMono(clean, SoundRestoreDsp.Params(expander = 0f, crossfeed = 0f))
        println("246 declip clean: достроено=${dspClean.declippedSamples}")
        assertEquals(0L, dspClean.declippedSamples)
        assertTrue(abs(rms(outClean, sr / 2, n) / rms(clean, sr / 2, n) - 1.0) < 0.01)
    }

    @Test
    fun expanderWidensSquashedDynamicsOnly() {
        // Задавленная запись: тон 1 кГц, громкость качается всего на 6 дБ (0.9/0.45).
        val n = sr * 24
        fun amSignal(loud: Double, quiet: Double) = FloatArray(n) { i ->
            val section = (i / (sr / 2)) % 2 == 0
            ((if (section) loud else quiet) * sin(2 * PI * 1000 * i / sr)).toFloat()
        }
        fun swingDb(x: FloatArray): Double {
            // RMS громких и тихих полусекунд в установившемся режиме (вторая половина).
            var loud = 0.0; var quiet = 0.0; var nl = 0; var nq = 0
            for (s in 24 until 48) {
                val v = rms(x, s * sr / 2 + sr / 10, (s + 1) * sr / 2 - sr / 10)
                if (s % 2 == 0) { loud += v; nl++ } else { quiet += v; nq++ }
            }
            return db((loud / nl) / (quiet / nq))
        }
        val squashedIn = amSignal(0.9, 0.45)
        val (squashedOut, dsp) = runMono(squashedIn, SoundRestoreDsp.Params(crossfeed = 0f))
        println("246 expander squashed: размах вход=${"%.2f".format(swingDb(squashedIn))} дБ " +
            "выход=${"%.2f".format(swingDb(squashedOut))} дБ, squashed=${"%.2f".format(dsp.squashedNow())}")
        assertTrue("размах задавленного должен вырасти минимум на 0.8 дБ",
            swingDb(squashedOut) > swingDb(squashedIn) + 0.8)

        // Живая динамика: размах 20 дБ — экспандер почти не вмешивается.
        val dynamicIn = amSignal(0.9, 0.09)
        val (dynamicOut, dsp2) = runMono(dynamicIn, SoundRestoreDsp.Params(crossfeed = 0f))
        println("246 expander dynamic: размах вход=${"%.2f".format(swingDb(dynamicIn))} дБ " +
            "выход=${"%.2f".format(swingDb(dynamicOut))} дБ, squashed=${"%.2f".format(dsp2.squashedNow())}")
        assertTrue("живую динамику не раздуваем",
            swingDb(dynamicOut) < swingDb(dynamicIn) + 1.2)
    }

    @Test
    fun crossfeedOnlyWhereEnabled() {
        val n = sr * 2
        val leftOnly = FloatArray(n) { (0.6 * sin(2 * PI * 200 * it / sr)).toFloat() }
        fun runStereo(cf: Float): Pair<FloatArray, FloatArray> {
            val dsp = SoundRestoreDsp(sr)
            dsp.params = SoundRestoreDsp.Params(expander = 0f, declip = false, crossfeed = cf)
            val l = leftOnly.copyOf(); val r = FloatArray(n)
            dsp.process(l, r)
            val (tl, tr) = dsp.flushTail()
            val outL = FloatArray(n) { (l + tl)[it + SoundRestoreDsp.DELAY] }
            val outR = FloatArray(n) { (r + tr)[it + SoundRestoreDsp.DELAY] }
            return outL to outR
        }
        val (lCf, rCf) = runStereo(0.18f)
        val ratioDb = db(rms(rCf, sr / 2, n) / rms(lCf, sr / 2, n))
        println("246 crossfeed: правый канал от левого 200 Гц = ${"%.1f".format(ratioDb)} дБ")
        assertTrue("кроссфид слышен, но умеренный (-20..-10 дБ)", ratioDb in -20.0..-10.0)
        val (_, rOff) = runStereo(0f)
        println("246 crossfeed off: правый RMS=${rms(rOff, sr / 2, n)}")
        assertTrue("без кроссфида правый канал молчит", rms(rOff, sr / 2, n) < 1e-6)
    }

    @Test
    fun bluetoothCeilingLeavesAirAlone() {
        // Тон 16 кГц с качанием громкости: под потолком Bluetooth 14 кГц его
        // размах не расширяем (кодек срежет), без потолка — расширяем.
        val n = sr * 24
        val input = FloatArray(n) { i ->
            val section = (i / (sr / 2)) % 2 == 0
            ((if (section) 0.8 else 0.4) * sin(2 * PI * 16000 * i / sr)).toFloat()
        }
        fun swingDb(x: FloatArray): Double {
            var loud = 0.0; var quiet = 0.0; var nl = 0; var nq = 0
            for (s in 24 until 48) {
                val v = rms(x, s * sr / 2 + sr / 10, (s + 1) * sr / 2 - sr / 10)
                if (s % 2 == 0) { loud += v; nl++ } else { quiet += v; nq++ }
            }
            return db((loud / nl) / (quiet / nq))
        }
        val (btOut, _) = runMono(input, SoundRestoreDsp.Params(crossfeed = 0f, topCeilingHz = 13000.0))
        val (wiredOut, _) = runMono(input, SoundRestoreDsp.Params(crossfeed = 0f, topCeilingHz = 20000.0))
        println("246 bt ceiling: 16 кГц размах вход=${"%.2f".format(swingDb(input))} " +
            "BT=${"%.2f".format(swingDb(btOut))} провод=${"%.2f".format(swingDb(wiredOut))} дБ")
        // Склон фильтра конечный, поэтому честный критерий: расширение воздуха
        // под BT-потолком не больше половины проводного, а не ноль.
        assertTrue("под BT-потолком воздух почти не усиливаем",
            swingDb(btOut) - swingDb(input) < 0.55 * (swingDb(wiredOut) - swingDb(input)))
        assertTrue("без потолка верх расширяется",
            swingDb(wiredOut) > swingDb(btOut) + 0.3)
    }

    @Test
    fun adaptivePortraitMovesBandScales() {
        val dsp = SoundRestoreDsp(sr)
        // Тёмный ровный трек без вокала против яркого динамичного с вокалом в центре.
        val darkFlat = dsp.portraitBandScale(floatArrayOf(0.4f, 0.03f, 0.1f, 0.1f, 0.05f, 0.2f))
        val brightDyn = dsp.portraitBandScale(floatArrayOf(0.3f, 0.3f, 0.7f, 0.2f, 0.25f, 1.0f))
        val unknown = dsp.portraitBandScale(null)
        println("246 portrait: darkFlat=${darkFlat.joinToString()} brightDyn=${brightDyn.joinToString()}")
        assertTrue(darkFlat[2] > brightDyn[2])   // тёмному верху можно больше
        assertTrue(darkFlat[1] > brightDyn[1])   // вокал в центре — середина бережнее
        assertTrue(darkFlat[0] > brightDyn[0])   // динамичную запись не давим экспандером
        assertTrue(unknown.all { it == 1f })
    }

    @Test
    fun outputParamsLogic() {
        val speaker = SoundRestore.paramsFor(SoundRestore.Mode.AUTO, SoundRestore.Output.SPEAKER, false, false)
        val wired = SoundRestore.paramsFor(SoundRestore.Mode.AUTO, SoundRestore.Output.WIRED_HEADPHONES, false, false)
        val wiredMax = SoundRestore.paramsFor(SoundRestore.Mode.MAX, SoundRestore.Output.WIRED_HEADPHONES, false, false)
        val btPhones = SoundRestore.paramsFor(SoundRestore.Mode.AUTO, SoundRestore.Output.BLUETOOTH, false, false)
        val btSpeaker = SoundRestore.paramsFor(SoundRestore.Mode.AUTO, SoundRestore.Output.BLUETOOTH, true, false)
        val eco = SoundRestore.paramsFor(SoundRestore.Mode.MAX, SoundRestore.Output.WIRED_HEADPHONES, false, true)
        println("246 params: speaker cf=${speaker.crossfeed} wired cf=${wired.crossfeed} " +
            "bt ceil=${btPhones.topCeilingHz} btSpeaker cf=${btSpeaker.crossfeed} eco strength=${eco.strength}")
        assertEquals(0f, speaker.crossfeed)
        assertTrue(wired.crossfeed == 0f && wired.topCeilingHz == 20000.0)
        assertTrue(wiredMax.crossfeed > 0f)
        assertTrue(btPhones.crossfeed == 0f && btPhones.topCeilingHz == 17500.0)
        assertEquals(0f, btSpeaker.crossfeed)
        assertEquals(0.75f, eco.strength)  // Максимум 1.5, эко урезает вдвое
        assertTrue(SoundRestore.looksLikeSpeaker("JBL Flip 6"))
        assertTrue(!SoundRestore.looksLikeSpeaker("Sony WH-1000XM5"))
    }

    @Test
    fun processedSignalReachesOutput() {
        // Доказательство сигналом, а не статусом: выход отличается от входа,
        // задержка ровно DELAY, тишина на входе — тишина на выходе.
        val n = sr
        val input = FloatArray(n) { (0.99 * sin(2 * PI * 300 * it / sr)).toFloat() }
        val (out, dsp) = runMono(input, SoundRestoreDsp.Params(crossfeed = 0.18f))
        var diff = 0.0
        for (i in sr / 2 until n) diff += abs(out[i] - input[i])
        println("246 output: средняя разница с входом=${"%.4f".format(diff / (n - sr / 2))}, " +
            "кадров обработано=${dsp.processedFrames}")
        assertTrue(diff > 0.001 * n)
        val (silence, _) = runMono(FloatArray(n), SoundRestoreDsp.Params(crossfeed = 0.18f))
        assertTrue(silence.all { it == 0f })
    }
}
