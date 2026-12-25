package com.zagruzchik.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

/** DSP живого апскейла LavaSR: FFT, mel и подмешивание верха без Android. */
class LavaDspTest {

    @Test
    fun fftRoundTripRestoresSignal() {
        val n = 2048
        val re = FloatArray(n) { sin(2 * PI * 440 * it / 44100).toFloat() }
        val original = re.copyOf()
        val im = FloatArray(n)
        LavaDsp.fft(re, im, inverse = false)
        LavaDsp.fft(re, im, inverse = true)
        for (i in 0 until n) assertEquals(original[i].toDouble(), re[i].toDouble(), 1e-4)
    }

    @Test
    fun logMelShapeAndFinite() {
        val wave = FloatArray(44100) { (0.3 * sin(2 * PI * 440 * it / 44100)).toFloat() }
        val mel = LavaDsp.logMel(wave)
        assertEquals(80, mel.size)
        assertEquals(LavaDsp.framesFor(wave.size), mel[0].size)
        assertTrue(mel.all { row -> row.all { it.isFinite() } })
    }

    @Test
    fun istftOfSilenceIsSilence() {
        val frames = 20
        val real = Array(1025) { FloatArray(frames) }
        val imag = Array(1025) { FloatArray(frames) }
        val out = LavaDsp.istft(real, imag, 8192)
        assertEquals(8192, out.size)
        assertTrue(out.all { it == 0f })
    }

    @Test
    fun generatedTopDoesNotTouchLowFrequencies() {
        // Оригинал — чистый бас 100 Гц, сгенерированное — тон 15 кГц.
        // После подмешивания бас должен остаться тем же, а верх — появиться.
        val n = 44100
        val original = FloatArray(n) { (0.5 * sin(2 * PI * 100 * it / 44100)).toFloat() }
        val generated = FloatArray(n) { (0.2 * sin(2 * PI * 15000 * it / 44100)).toFloat() }
        val mixed = LavaDsp.addGeneratedTop(original, generated, 44100, gain = 1f)

        fun rms(x: FloatArray) = sqrt(x.sumOf { (it * it).toDouble() } / x.size)
        // RMS вырос за счёт верха, но не больше чем на сам верх.
        assertTrue(rms(mixed) > rms(original))
        assertTrue(rms(mixed) < rms(original) + rms(generated))
        // Корреляция с оригиналом высокая: низ и середина не тронуты.
        var dot = 0.0
        for (i in 0 until n) dot += original[i] * mixed[i]
        val corr = dot / (rms(original) * rms(mixed) * n)
        // Ожидаемо ~0.93: бас RMS 0.35, добавленный верх RMS 0.14.
        assertTrue("corr=$corr", corr > 0.90)
    }

    @Test
    fun resonantPeakInGeneratedIsCapped() {
        // «Металл»: в generated узкий звонкий пик 12 кГц намного громче
        // остального верха. Добавка не должна принести его в полный рост:
        // потолок пиков + ограничение относительно верха оригинала.
        val n = 44100
        val original = FloatArray(n) {
            (0.4 * sin(2 * PI * 200 * it / 44100) + 0.05 * sin(2 * PI * 12000 * it / 44100)).toFloat()
        }
        val generated = FloatArray(n) { (0.9 * sin(2 * PI * 12000 * it / 44100)).toFloat() }
        val mixed = LavaDsp.addGeneratedTop(original, generated, 44100, cutoffHz = 10000.0, gain = 2f)
        fun rms(x: FloatArray) = sqrt(x.sumOf { (it * it).toDouble() } / x.size)
        val added = FloatArray(n) { mixed[it] - original[it] }
        // Без подавления добавка была бы RMS ~1.27 (0.9*2/√2), с ним — в разы тише.
        assertTrue("added rms=${rms(added)}", rms(added) < 0.35)
        assertTrue(mixed.all { it.isFinite() })
    }

    @Test
    fun fillOnlyDoesNotDoubleExistingTop() {
        // Сборка 233: если верх в оригинале уже есть, добавка не удваивает его.
        val n = 44100
        val original = FloatArray(n) { (0.3 * sin(2 * PI * 12000 * it / 44100)).toFloat() }
        val generated = FloatArray(n) { (0.3 * sin(2 * PI * 12000 * it / 44100)).toFloat() }
        val mixed = LavaDsp.addGeneratedTop(original, generated, 44100, gain = 1.1f)
        fun rms(x: FloatArray) = sqrt(x.sumOf { (it * it).toDouble() } / x.size)
        assertTrue("rms=${rms(mixed)} orig=${rms(original)}", rms(mixed) < rms(original) * 1.35)
    }

    @Test
    fun widenKeepsMonoCenteredAndFinite() {
        val n = 44100
        val mono = FloatArray(n) { (0.4 * sin(2 * PI * 100 * it / 44100)).toFloat() }
        val (l, r) = LavaDsp.widenAndBassHarmonics(mono, mono.copyOf(), 44100, 100)
        assertTrue(l.all { it.isFinite() } && r.all { it.isFinite() })
        // Моно остаётся моно: ширина не уводит центр.
        for (i in 0 until n) assertEquals(l[i].toDouble(), r[i].toDouble(), 1e-6)
    }

    @Test
    fun artifactBirdieSuppressedCleanHarmonicKept() {
        // Гитарная нота 220 Гц с обертонами + мерцающая «птичка» артефакта сжатия на 9 кГц:
        // амплитуда прыгает каждые ~12 мс. Спектральный динамический апскейл должен
        // приглушить птичку и не тронуть чистые обертоны.
        val n = 44100
        val original = FloatArray(n) { i ->
            val t = i / 44100.0
            val birdieAmp = if ((i / 512) % 2 == 0) 0.20 else 0.01
            (0.45 * sin(2 * PI * 220 * t) + 0.22 * sin(2 * PI * 440 * t) +
                0.10 * sin(2 * PI * 660 * t) + birdieAmp * sin(2 * PI * 9000 * t)).toFloat()
        }
        val mixed = LavaDsp.addGeneratedTop(original, original.copyOf(), 44100, gain = 1f)
        // Энергия на частоте: корреляция с синусом/косинусом (Гёрцель по сути).
        fun energyAt(x: FloatArray, freq: Double): Double {
            var re = 0.0; var im = 0.0
            for (i in x.indices) { val ph = 2 * PI * freq * i / 44100; re += x[i] * kotlin.math.cos(ph); im += x[i] * sin(ph) }
            return sqrt(re * re + im * im) / x.size
        }
        val birdieBefore = energyAt(original, 9000.0)
        val birdieAfter = energyAt(mixed, 9000.0)
        val harmonicBefore = energyAt(original, 660.0)
        val harmonicAfter = energyAt(mixed, 660.0)
        assertTrue("birdie $birdieBefore -> $birdieAfter", birdieAfter < birdieBefore * 0.92)
        assertTrue("harmonic $harmonicBefore -> $harmonicAfter", harmonicAfter > harmonicBefore * 0.9)
    }
}
