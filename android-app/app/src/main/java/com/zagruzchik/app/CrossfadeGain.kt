package com.zagruzchik.app

import kotlin.math.PI
import kotlin.math.sin

enum class CrossfadeCurve(val key: String, val label: String, val hint: String) {
    EQUAL_POWER(
        "equal_power",
        "Equal-Power (плавная)",
        "Постоянная громкость без провала в середине перехода",
    ),
    SMOOTH(
        "smooth",
        "Мягкая S-кривая",
        "Плавное замедление у краёв перехода",
    ),
    LINEAR(
        "linear",
        "Линейная",
        "Равномерное изменение громкости",
    );

    companion object {
        fun fromKey(key: String?): CrossfadeCurve =
            entries.firstOrNull { it.key == key } ?: EQUAL_POWER
    }
}

object CrossfadeGain {

    fun gain(fraction: Float, curve: CrossfadeCurve = CrossfadeCurve.EQUAL_POWER): Float {
        val x = fraction.coerceIn(0f, 1f)
        return when (curve) {
            CrossfadeCurve.LINEAR -> x
            CrossfadeCurve.SMOOTH -> x * x * (3f - 2f * x)
            CrossfadeCurve.EQUAL_POWER -> sin(x * PI / 2.0).toFloat()
        }
    }

    fun fadeIn(
        fraction: Float,
        curve: CrossfadeCurve = CrossfadeCurve.EQUAL_POWER,
        minVol: Float = 0.12f,
    ): Float {
        val floor = minVol.coerceIn(0f, 1f)
        return floor + (1f - floor) * gain(fraction, curve)
    }

    fun fadeOut(
        fractionRemaining: Float,
        curve: CrossfadeCurve = CrossfadeCurve.EQUAL_POWER,
        minVol: Float = 0.12f,
    ): Float {
        val floor = minVol.coerceIn(0f, 1f)
        return floor + (1f - floor) * gain(fractionRemaining, curve)
    }
}
