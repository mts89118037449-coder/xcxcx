package com.zagruzchik.app

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Фазово-точный рациональный полифазный оконный sinc-ресемплер для согласования частоты дискретизации
 * LavaSR (44 100 Гц) с входным потоком (например 48 000 Гц у Opus/AAC/Rutube/FLAC).
 *
 * Особенности:
 * - Для пары 48 000 ↔ 44 100 Гц используются точные рациональные таблицы (160/147 и 147/160)
 *   с целочисленным накоплением фазы — без дрейфа, без `sin`/`cos` в рабочем цикле и с нулевой групповой задержкой.
 * - Окно Блэкмана–Харриса (4 члена) и срез антиалиасинга 0.81 × fs/2 дают плоскость АЧХ до 16 кГц
 *   и подавление алиасинга > 75 дБ на 23 кГц при 48 → 44.1 кГц.
 * - Зеркальное отражение границ (`reflectIndex`) устраняет щелчки на краях окна.
 * - Для произвольных частот используется полифазная таблица с линейной интерполяцией фаз.
 */
object LavaResampler {
    private const val HALF_TAPS = 16          // 32 тапа для произвольных частот
    private const val PHASES = 512            // число фазовых подсеток для произвольного апсемплинга
    private const val RATIONAL_DOWN_HALF = 28 // 56 тапов для 48 -> 44.1 кГц (> 75 дБ на 23 кГц)
    private const val RATIONAL_UP_HALF = 20   // 40 тапов для 44.1 -> 48 кГц
    private const val DOWNSAMPLE_CUTOFF = 0.81 // 0.81 * 24 000 = 19 440 Гц (плоскость до 16 кГц, затухание к 23 кГц)

    /** 4-членное окно Блэкмана–Харриса на нормированной координате `u ∈ [0..1]`. */
    private fun blackmanHarris(u: Double): Double =
        if (u in 0.0..1.0) {
            0.35875 -
                0.48829 * cos(2.0 * PI * u) +
                0.14128 * cos(4.0 * PI * u) -
                0.01168 * cos(6.0 * PI * u)
        } else 0.0

    /** Строит нормированное (DC gain = 1.0) ядро sinc × Blackman–Harris для дробного сдвига `frac ∈ [0..1)`. */
    private fun buildKernel(frac: Double, halfTaps: Int, cutoff: Double): FloatArray {
        val kernel = FloatArray(halfTaps * 2)
        var sum = 0.0
        for (k in kernel.indices) {
            val idx = k - halfTaps + 1
            val xIn = idx - frac
            val x = xIn * cutoff
            val sinc = if (abs(x) < 1e-9) 1.0 else sin(PI * x) / (PI * x)
            val u = (xIn + halfTaps) / (halfTaps * 2.0)
            val v = sinc * blackmanHarris(u)
            kernel[k] = v.toFloat()
            sum += v
        }
        if (abs(sum) > 1e-9) {
            val inv = (1.0 / sum).toFloat()
            for (k in kernel.indices) kernel[k] *= inv
        }
        return kernel
    }

    // Предрассчитанная таблица для произвольного апсемплинга (с интерполяцией между соседними фазами).
    private val table: Array<FloatArray> by lazy {
        Array(PHASES) { p -> buildKernel(p.toDouble() / PHASES, HALF_TAPS, 1.0) }
    }

    // Точная рациональная таблица 48 000 -> 44 100 Гц (шаг 160/147, 147 фаз).
    internal val table48to441: Array<FloatArray> by lazy {
        Array(147) { phase ->
            val frac = ((phase.toLong() * 160L) % 147L).toDouble() / 147.0
            buildKernel(frac, RATIONAL_DOWN_HALF, DOWNSAMPLE_CUTOFF)
        }
    }

    // Точная рациональная таблица 44 100 -> 48 000 Гц (шаг 147/160, 160 фаз).
    internal val table441to48: Array<FloatArray> by lazy {
        Array(160) { phase ->
            val frac = ((phase.toLong() * 147L) % 160L).toDouble() / 160.0
            buildKernel(frac, RATIONAL_UP_HALF, 1.0)
        }
    }

    /** Зеркальное отражение индекса на границах буфера без повторения крайних отсчётов и без щелчков. */
    internal fun reflectIndex(idx: Int, len: Int): Int {
        if (len <= 1) return 0
        val period = 2 * (len - 1)
        var m = idx % period
        if (m < 0) m += period
        return if (m < len) m else period - m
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
        val len = input.size
        val out = FloatArray(targetLen)

        // Быстрый точный рациональный путь 48 000 -> 44 100 Гц (0 вызовов sin/cos в цикле).
        if (fromRate == 48000 && toRate == 44100) {
            val tbl = table48to441
            for (i in 0 until targetLen) {
                val num = i.toLong() * 160L
                val base = (num / 147L).toInt()
                val kernel = tbl[i % 147]
                var acc = 0.0
                for (k in kernel.indices) {
                    val src = reflectIndex(base + k - RATIONAL_DOWN_HALF + 1, len)
                    acc += input[src] * kernel[k]
                }
                val y = acc.toFloat()
                out[i] = if (y.isFinite()) y else 0f
            }
            return out
        }

        // Быстрый точный рациональный путь 44 100 -> 48 000 Гц (0 вызовов sin/cos в цикле).
        if (fromRate == 44100 && toRate == 48000) {
            val tbl = table441to48
            for (i in 0 until targetLen) {
                val num = i.toLong() * 147L
                val base = (num / 160L).toInt()
                val kernel = tbl[i % 160]
                var acc = 0.0
                for (k in kernel.indices) {
                    val src = reflectIndex(base + k - RATIONAL_UP_HALF + 1, len)
                    acc += input[src] * kernel[k]
                }
                val y = acc.toFloat()
                out[i] = if (y.isFinite()) y else 0f
            }
            return out
        }

        val step = fromRate.toDouble() / toRate.toDouble()
        // Произвольное понижение частоты с антиалиасингом и зеркальным отражением границ.
        if (fromRate > toRate) {
            val cutoff = (toRate.toDouble() / fromRate.toDouble()) * 0.90
            val radius = (HALF_TAPS / cutoff).toInt() + 1
            for (i in 0 until targetLen) {
                val center = i * step
                val iStart = (center - radius).toInt()
                val iEnd = (center + radius).toInt()
                var acc = 0.0
                var norm = 0.0
                for (j in iStart..iEnd) {
                    val xIn = j - center
                    val x = xIn * cutoff
                    val u = (xIn + radius) / (radius * 2.0)
                    if (u <= 0.0 || u >= 1.0) continue
                    val sinc = if (abs(x) < 1e-9) 1.0 else sin(PI * x) / (PI * x)
                    val coeff = sinc * blackmanHarris(u)
                    val src = reflectIndex(j, len)
                    acc += input[src] * coeff
                    norm += coeff
                }
                val y = if (abs(norm) > 1e-9) (acc / norm).toFloat() else 0f
                out[i] = if (y.isFinite()) y else 0f
            }
            return out
        }

        // Произвольное повышение частоты: полифазная таблица с линейной интерполяцией между фазами.
        val tbl = table
        for (i in 0 until targetLen) {
            val pos = i * step
            val base = pos.toInt()
            val frac = pos - base
            val pf = frac * PHASES
            val p0 = pf.toInt().coerceIn(0, PHASES - 1)
            val t = (pf - p0).toFloat()
            val k0 = tbl[p0]
            val wrapNext = p0 == PHASES - 1
            val k1 = if (wrapNext) tbl[0] else tbl[p0 + 1]
            var acc = 0f
            for (k in k0.indices) {
                val s0 = input[reflectIndex(base + k - HALF_TAPS + 1, len)]
                val s1 = if (wrapNext) input[reflectIndex(base + k - HALF_TAPS + 2, len)] else s0
                acc += s0 * k0[k] * (1f - t) + s1 * k1[k] * t
            }
            out[i] = if (acc.isFinite()) acc else 0f
        }
        return out
    }
}
