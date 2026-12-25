package com.zagruzchik.app

/**
 * Build 257: поток (flow) — главное правило интерфейса.
 * Переход между разделами — одно направленное перемещение: нажал раздел,
 * и анимация с контентом плавно едут к нему одной кривой за одно время.
 * Никаких резких изменений: резкое изменение — не флоу.
 */
internal object FlowTransition {
    /** Базовая длительность перехода между соседними разделами, мс. */
    const val BASE_MS = 420L
    /** Добавка за каждый раздел дальше соседнего, мс. */
    const val PER_TAB_MS = 60L
    const val MAX_MS = 600L
    /** Сдвиг контента в сторону раздела, dp: движение должно чувствоваться. */
    const val CONTENT_SHIFT_DP = 56

    fun durationMs(fromTab: Int, toTab: Int): Long {
        val distance = kotlin.math.abs(toTab - fromTab).coerceAtLeast(1)
        return (BASE_MS + PER_TAB_MS * (distance - 1)).coerceAtMost(MAX_MS)
    }

    /** Мягкий старт и мягкая посадка; середина — самое быстрое движение. */
    fun easeInOutCubic(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        return if (x < 0.5f) 4f * x * x * x
        else 1f - ((-2f * x + 2f).let { it * it * it }) / 2f
    }
}
