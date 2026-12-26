package com.questhorror.voice

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Стабильная студийная DSP-обработка голоса рассказчика Muse.
 *
 * Что делает:
 *  1) Убирает DC-смещение и низкочастотный гул (2nd-order Butterworth HPF 110 Гц) — динамик телефона не хрипит.
 *  2) Для режима шёпота мягко сужает спектр (320 Гц – 4200 Гц) и снижает уровень, БЕЗ белого шума.
 *  3) Пропускает через ОТДЕЛЬНЫЙ буфер реверберации (4 comb-фильтра с feedback <= 0.40 + 2 all-pass).
 *  4) Мягко ограничивает пики soft-knee tanh лимитером под volumeLimitPercent.
 */
object MuseVoiceDsp {

    data class WavPcm(val samples: FloatArray, val sampleRate: Int)

    /** Динамический парсер WAV без предположения о фиксированном 44-байтовом заголовке. */
    fun decodeWav(bytes: ByteArray): WavPcm? {
        if (bytes.size < 44) return null
        val riff = String(bytes, 0, 4, Charsets.US_ASCII)
        val wave = String(bytes, 8, 4, Charsets.US_ASCII)
        if (riff != "RIFF" || wave != "WAVE") return null

        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var offset = 12
        var channels = 1
        var sampleRate = 22050
        var bitsPerSample = 16
        var audioFormat = 1
        var dataOffset = -1
        var dataSize = 0

        while (offset + 8 <= bytes.size) {
            val id = String(bytes, offset, 4, Charsets.US_ASCII)
            val chunkSize = buf.getInt(offset + 4)
            val payloadStart = offset + 8
            if (chunkSize < 0 || payloadStart > bytes.size) break

            when (id) {
                "fmt " -> if (chunkSize >= 16 && payloadStart + 16 <= bytes.size) {
                    audioFormat = buf.getShort(payloadStart).toInt() and 0xFFFF
                    channels = (buf.getShort(payloadStart + 2).toInt() and 0xFFFF).coerceAtLeast(1)
                    sampleRate = buf.getInt(payloadStart + 4).coerceAtLeast(8000)
                    bitsPerSample = buf.getShort(payloadStart + 14).toInt() and 0xFFFF
                }
                "data" -> {
                    dataOffset = payloadStart
                    dataSize = chunkSize.coerceAtMost(bytes.size - payloadStart)
                    break
                }
            }
            val paddedSize = chunkSize + (chunkSize and 1)
            offset = payloadStart + paddedSize
        }

        if (dataOffset < 0 || dataSize <= 0 || audioFormat != 1 || bitsPerSample != 16) {
            return null
        }

        val totalShorts = dataSize / 2
        val frames = totalShorts / channels
        val mono = FloatArray(frames)
        for (f in 0 until frames) {
            var sum = 0f
            for (ch in 0 until channels) {
                val pos = dataOffset + (f * channels + ch) * 2
                sum += buf.getShort(pos) / 32768f
            }
            mono[f] = (sum / channels).coerceIn(-1f, 1f)
        }
        return WavPcm(mono, sampleRate)
    }

    /** Применить чистый атмосферный тембр Muse к моно-PCM (без двойного понижения питча и без шума). */
    fun processMuse(
        input: FloatArray,
        sampleRate: Int,
        whisper: Boolean,
        fearLevel: Int,
        volumeLimitPercent: Int
    ): FloatArray {
        if (input.isEmpty()) return input

        // 1. Удаление DC-смещения.
        var mean = 0.0
        for (v in input) mean += v
        mean /= input.size
        var working = FloatArray(input.size) { i -> (input[i] - mean).toFloat() }

        // 2. 2nd-order Butterworth HPF: убирает бубнёж и «пердёж» маленького динамика.
        working = biquadHighPass(working, sampleRate, if (whisper) 320.0 else 110.0)

        // 3. В режиме шёпота мягко прибираем резкий верх (> 4200 Гц) без генерации белого шума.
        if (whisper) {
            working = biquadLowPass(working, sampleRate, 4200.0)
        }

        // 4. Добавляем короткий хвост и прогоняем через ОТДЕЛЬНЫЙ буфер реверберации.
        val tailSamples = (sampleRate * 0.50f).toInt()
        val dry = FloatArray(working.size + tailSamples)
        working.copyInto(dry)

        val wetAmount = when {
            whisper -> 0.28f
            fearLevel >= 5 -> 0.24f
            else -> 0.20f
        }
        val wet = roomReverb(dry, sampleRate)
        val mixed = FloatArray(dry.size) { i ->
            dry[i] * (1f - wetAmount * 0.30f) + wet[i] * wetAmount
        }

        // 5. Soft-knee tanh лимитер строго под volumeLimitPercent.
        val limit = (volumeLimitPercent.coerceIn(30, 100) / 100f) * (if (whisper) 0.72f else 0.88f)
        var peak = 1e-4f
        for (v in mixed) {
            val a = abs(v)
            if (a > peak) peak = a
        }
        val drive = 1.25
        val normTanh = tanh(drive).toFloat()
        val preScale = (0.95f / peak).coerceAtMost(2.0f)

        val out = FloatArray(mixed.size) { i ->
            val driven = (mixed[i] * preScale * drive).coerceIn(-6.0, 6.0)
            ((tanh(driven).toFloat() / normTanh) * limit).coerceIn(-limit, limit)
        }

        // Короткие fade-in/fade-out от щелчков.
        val fadeIn = (sampleRate * 0.005f).toInt().coerceAtMost(out.size / 4)
        val fadeOut = (sampleRate * 0.030f).toInt().coerceAtMost(out.size / 3)
        for (i in 0 until fadeIn) out[i] *= i.toFloat() / fadeIn
        for (i in 0 until fadeOut) out[out.lastIndex - i] *= i.toFloat() / fadeOut

        return out
    }

    /** 4 параллельных damped comb-фильтра + 2 all-pass в отдельных буферах (feedback строго <= 0.40). */
    private fun roomReverb(dry: FloatArray, sampleRate: Int): FloatArray {
        val combMs = doubleArrayOf(53.0, 79.0, 113.0, 151.0)
        val combFb = floatArrayOf(0.34f, 0.37f, 0.39f, 0.35f)
        val n = dry.size
        val sum = FloatArray(n)

        for (k in combMs.indices) {
            val delay = (sampleRate * combMs[k] / 1000.0).toInt().coerceAtLeast(1)
            val fb = combFb[k]
            val buf = FloatArray(delay)
            var pos = 0
            var lp = 0f
            for (i in 0 until n) {
                val delayed = buf[pos]
                lp = lp * 0.55f + delayed * 0.45f
                buf[pos] = dry[i] + lp * fb
                pos++
                if (pos == delay) pos = 0
                sum[i] += lp * 0.25f
            }
        }

        // Два коротких all-pass фильтра для сглаживания «металлических» отражений.
        return allPass(allPass(sum, sampleRate, 13.7, 0.35f), sampleRate, 23.1, 0.30f)
    }

    private fun allPass(input: FloatArray, sampleRate: Int, delayMs: Double, g: Float): FloatArray {
        val delay = (sampleRate * delayMs / 1000.0).toInt().coerceAtLeast(1)
        val buf = FloatArray(delay)
        val out = FloatArray(input.size)
        var pos = 0
        for (i in input.indices) {
            val delayed = buf[pos]
            val v = input[i] - g * delayed
            buf[pos] = v
            out[i] = delayed + g * v
            pos++
            if (pos == delay) pos = 0
        }
        return out
    }

    private fun biquadHighPass(input: FloatArray, sampleRate: Int, cutoffHz: Double): FloatArray {
        val w0 = 2.0 * PI * cutoffHz.coerceIn(20.0, sampleRate * 0.45) / sampleRate
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0 * 0.70710678)
        val a0 = 1.0 + alpha
        val b0 = ((1.0 + cosW0) / 2.0) / a0
        val b1 = (-(1.0 + cosW0)) / a0
        val b2 = b0
        val a1 = (-2.0 * cosW0) / a0
        val a2 = (1.0 - alpha) / a0
        return runBiquad(input, b0, b1, b2, a1, a2)
    }

    private fun biquadLowPass(input: FloatArray, sampleRate: Int, cutoffHz: Double): FloatArray {
        val w0 = 2.0 * PI * cutoffHz.coerceIn(200.0, sampleRate * 0.45) / sampleRate
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0 * 0.70710678)
        val a0 = 1.0 + alpha
        val b0 = ((1.0 - cosW0) / 2.0) / a0
        val b1 = (1.0 - cosW0) / a0
        val b2 = b0
        val a1 = (-2.0 * cosW0) / a0
        val a2 = (1.0 - alpha) / a0
        return runBiquad(input, b0, b1, b2, a1, a2)
    }

    private fun runBiquad(
        input: FloatArray,
        b0: Double,
        b1: Double,
        b2: Double,
        a1: Double,
        a2: Double
    ): FloatArray {
        val out = FloatArray(input.size)
        var x1 = 0.0; var x2 = 0.0
        var y1 = 0.0; var y2 = 0.0
        for (i in input.indices) {
            val x0 = input[i].toDouble()
            val y0 = b0 * x0 + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1; x1 = x0
            y2 = y1; y1 = y0
            out[i] = y0.toFloat()
        }
        return out
    }
}
