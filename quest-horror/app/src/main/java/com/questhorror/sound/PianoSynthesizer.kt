package com.questhorror.sound

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.tanh
import kotlin.random.Random

/**
 * Резервный процедурный синтезатор пианино (44.1 кГц, моно PCM).
 * В приложении по умолчанию используются реальные студийные записи рояля
 * из assets/sounds/piano_*.wav. Этот класс остаётся как запасной и для unit-тестов.
 */
object PianoSynthesizer {

    const val SAMPLE_RATE = 44100

    fun dissonantCluster(random: Random = Random.Default): FloatArray {
        val durationSec = 2.6
        val out = FloatArray((SAMPLE_RATE * durationSec).toInt())
        val baseMidi = 45 + random.nextInt(5)
        val notes = listOf(baseMidi - 12, baseMidi, baseMidi + 1, baseMidi + 6)
        notes.forEachIndexed { i, midi ->
            val freq = midiToFreq(midi) * (1.0 + random.nextDouble(-0.015, 0.018))
            val delay = (i * 0.018 * SAMPLE_RATE).toInt()
            addPianoNote(out, freq, delay, durationSec - 0.15, gain = 0.24f, detuneCents = 12.0 + i * 2.0)
        }
        return finishClean(out)
    }

    fun wrongArpeggio(random: Random = Random.Default): FloatArray {
        val durationSec = 3.0
        val out = FloatArray((SAMPLE_RATE * durationSec).toInt())
        val intervals = listOf(0, 3, 6, 11, 13)
        val root = 55 + random.nextInt(4)
        intervals.forEachIndexed { idx, semi ->
            val freq = midiToFreq(root + semi) * (1.0 + random.nextDouble(-0.012, 0.015))
            val start = (idx * 0.22 * SAMPLE_RATE).toInt()
            addPianoNote(out, freq, start, 1.5, gain = 0.24f, detuneCents = if (idx % 2 == 0) 14.0 else -22.0)
        }
        return finishClean(out)
    }

    fun loneFalseNote(random: Random = Random.Default): FloatArray {
        val durationSec = 2.6
        val out = FloatArray((SAMPLE_RATE * durationSec).toInt())
        val midi = listOf(61, 66, 73, 74).random(random)
        addPianoNote(out, midiToFreq(midi) * 1.022, (0.04 * SAMPLE_RATE).toInt(), 2.3, gain = 0.34f, detuneCents = 18.0)
        return finishClean(out)
    }

    private fun addPianoNote(
        out: FloatArray,
        baseFreq: Double,
        startSample: Int,
        noteSec: Double,
        gain: Float,
        detuneCents: Double
    ) {
        val noteLen = (noteSec * SAMPLE_RATE).toInt()
        val detuneRatio = Math.pow(2.0, detuneCents / 1200.0)
        val twoPi = 2.0 * PI
        val harmonics = doubleArrayOf(1.0, 2.002, 3.006, 4.014, 5.025)
        val hGains = doubleArrayOf(1.0, 0.44, 0.22, 0.11, 0.05)

        for (i in 0 until noteLen) {
            val idx = startSample + i
            if (idx >= out.size) break
            val t = i.toDouble() / SAMPLE_RATE
            val attack = (i / (0.008 * SAMPLE_RATE)).coerceAtMost(1.0)
            val env = attack * exp(-t * (1.7 + baseFreq / 1000.0))
            var sample = 0.0
            for (h in harmonics.indices) {
                val f1 = baseFreq * harmonics[h]
                val f2 = baseFreq * detuneRatio * harmonics[h]
                if (f1 > SAMPLE_RATE * 0.45) break
                val hDecay = exp(-t * h * 1.55)
                sample += (sin(twoPi * f1 * t) * 0.65 + sin(twoPi * f2 * t) * 0.35) * hGains[h] * hDecay
            }
            out[idx] += (sample * env * gain).toFloat()
        }
    }

    /** Чистый отдельный буфер реверберации + мягкий tanh-лимитер (никакого взрывающегося фидбэка). */
    private fun finishClean(dry: FloatArray): FloatArray {
        val wet = FloatArray(dry.size)
        val delays = intArrayOf((SAMPLE_RATE * 0.071).toInt(), (SAMPLE_RATE * 0.127).toInt())
        val fbs = floatArrayOf(0.32f, 0.35f)
        for (k in delays.indices) {
            val d = delays[k]
            val fb = fbs[k]
            val buf = FloatArray(d)
            var pos = 0
            var lp = 0f
            for (i in dry.indices) {
                val delayed = buf[pos]
                lp = lp * 0.55f + delayed * 0.45f
                buf[pos] = dry[i] + lp * fb
                pos++
                if (pos == d) pos = 0
                wet[i] += lp * 0.35f
            }
        }
        val normTanh = tanh(1.3).toFloat()
        return FloatArray(dry.size) { i ->
            val v = dry[i] * 0.85f + wet[i] * 0.25f
            ((tanh(v * 1.3).toFloat() / normTanh) * 0.86f).coerceIn(-0.88f, 0.88f)
        }
    }

    private fun midiToFreq(midi: Int): Double = 440.0 * Math.pow(2.0, (midi - 69) / 12.0)
}
