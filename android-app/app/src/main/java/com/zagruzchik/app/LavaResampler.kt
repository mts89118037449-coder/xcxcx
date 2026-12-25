package com.zagruzchik.app

import kotlin.math.PI
import kotlin.math.sin

/**
 * Полифазный оконный sinc-ресемплер для согласования частоты дискретизации LavaSR (44 100 Гц)
 * с входным потоком (например 48 000 Гц у Opus/AAC/Rutube/FLAC).
 *
 * Простой чистый Kotlin без Android-зависимостей — проверяется юнит-тестами.
 * Окно Блэкмана–Харриса (4 члена) даёт подавление боковых лепестков > 90 дБ,
 * нормировка коэффициентов на каждом субшаге гарантирует DC gain = 0 дБ.
 */
object LavaResampler {
    private const val HALF_TAPS = 10 // всего 20 тапов на выходной отсчёт
    private const val PHASES = 512   // число фазовых подсеток для точной дробной задержки

    // Предрассчитанная таблица sinc × Blackman-Harris для быстрой работы без sin/cos в цикле.
    private val table = Array(PHASES) { p ->
        val frac = p.toDouble() / PHASES
        val kernel = FloatArray(HALF_TAPS * 2)
        var sum = 0.0
        for (k in kernel.indices) {
            val idx = k - HALF_TAPS + 1
            val x = idx - frac
            val s = if (kotlin.math.abs(x) < 1e-9) 1.0 else sin(PI * x) / (PI * x)
            // Нормированная координата окна [0..1]
            val u = (x + HALF_TAPS) / (HALF_TAPS * 2.0)
            val w = if (u in 0.0..1.0) {
                0.35875 -
                    0.48829 * kotlin.math.cos(2.0 * PI * u) +
                    0.14128 * kotlin.math.cos(4.0 * PI * u) -
                    0.01168 * kotlin.math.cos(6.0 * PI * u)
            } else 0.0
            val v = s * w
            kernel[k] = v.toFloat()
            sum += v
        }
        // Нормировка: усиление на постоянном токе строго 1.0 (0 дБ).
        if (sum > 1e-9) {
            val inv = (1.0 / sum).toFloat()
            for (k in kernel.indices) kernel[k] *= inv
        }
        kernel
    }

    /**
     * Передискретизирует [input] с [fromRate] Гц на [toRate] Гц в заранее заданную длину [targetLen].
     * При совпадении частот и длины возвращает копию без искажений.
     */
    fun resample(
        input: FloatArray,
        fromRate: Int,
        toRate: Int,
        targetLen: Int = ((input.size.toLong() * toRate + fromRate / 2) / fromRate).toInt().coerceAtLeast(0),
    ): FloatArray {
        if (input.isEmpty() || targetLen <= 0 || fromRate <= 0 || toRate <= 0) return FloatArray(0)
        if (fromRate == toRate && targetLen == input.size) return input.copyOf()
        val out = FloatArray(targetLen)
        val step = fromRate.toDouble() / toRate.toDouble()
        val last = input.lastIndex
        // Антиалиасинг при понижении частоты (например 48 → 44.1):
        // растягиваем шаг ядра на cutoffScale = fromRate / toRate.
        if (fromRate > toRate) {
            val cutoff = toRate.toDouble() / fromRate.toDouble()
            val radius = (HALF_TAPS / cutoff).toInt() + 1
            for (i in 0 until targetLen) {
                val center = i * step
                val iStart = (center - radius).toInt()
                val iEnd = (center + radius).toInt()
                var acc = 0.0
                var norm = 0.0
                for (j in iStart..iEnd) {
                    val x = (j - center) * cutoff
                    val u = (x + HALF_TAPS) / (HALF_TAPS * 2.0)
                    if (u <= 0.0 || u >= 1.0) continue
                    val sinc = if (kotlin.math.abs(x) < 1e-9) 1.0 else sin(PI * x) / (PI * x)
                    val w = 0.35875 -
                        0.48829 * kotlin.math.cos(2.0 * PI * u) +
                        0.14128 * kotlin.math.cos(4.0 * PI * u) -
                        0.01168 * kotlin.math.cos(6.0 * PI * u)
                    val coeff = sinc * w
                    // Зеркальное отражение границ вместо обнуления предотвращает щелчки.
                    val src = j.coerceIn(0, last)
                    acc += input[src] * coeff
                    norm += coeff
                }
                val y = if (kotlin.math.abs(norm) > 1e-9) (acc / norm).toFloat() else 0f
                out[i] = if (y.isFinite()) y else 0f
            }
            return out
        }

        // Повышение частоты (например 44.1 → 48): быстрый табличный полифазный путь без sin/cos.
        for (i in 0 until targetLen) {
            val pos = i * step
            val base = pos.toInt()
            val frac = pos - base
            val phase = (frac * PHASES).toInt().coerceIn(0, PHASES - 1)
            val kernel = table[phase]
            var acc = 0f
            for (k in kernel.indices) {
                val src = (base + k - HALF_TAPS + 1).coerceIn(0, last)
                acc += input[src] * kernel[k]
            }
            out[i] = if (acc.isFinite()) acc else 0f
        }
        return out
    }
}
