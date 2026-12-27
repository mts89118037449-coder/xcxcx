package com.questhorror.engine

/**
 * Таймер сцены на монотонном дедлайне (пакет 2.1.0).
 *
 * Остаток считается от дедлайна, а не вычитанием тиков: сворачивание,
 * поворот и блокировка экрана не сдвигают время. UI, голос и эмбиент
 * читают одно и то же состояние — рассинхрона с реальностью нет.
 * Часы инжектятся (SystemClock.elapsedRealtime на устройстве), логика
 * тестируется на JVM.
 */
class QuestTimer(
    val title: String,
    val totalSec: Int,
    private val nowMs: () -> Long
) {
    enum class Phase { CALM, TENSION, FINAL_30, EXPIRED }

    private var deadlineMs: Long = 0L
    private var pausedRemainingMs: Long = -1L

    val isRunning: Boolean get() = deadlineMs > 0L && pausedRemainingMs < 0L
    val isPaused: Boolean get() = pausedRemainingMs >= 0L

    fun start() {
        deadlineMs = nowMs() + totalSec * 1000L
        pausedRemainingMs = -1L
    }

    fun pause() {
        if (isRunning) pausedRemainingMs = remainingMs()
    }

    fun resume() {
        if (isPaused) {
            deadlineMs = nowMs() + pausedRemainingMs
            pausedRemainingMs = -1L
        }
    }

    fun remainingMs(): Long = when {
        isPaused -> pausedRemainingMs
        deadlineMs == 0L -> totalSec * 1000L
        else -> (deadlineMs - nowMs()).coerceAtLeast(0L)
    }

    fun remainingSec(): Int = ((remainingMs() + 999L) / 1000L).toInt()

    fun fractionLeft(): Float =
        if (totalSec <= 0) 0f else (remainingMs().toFloat() / (totalSec * 1000f)).coerceIn(0f, 1f)

    fun phase(): Phase = when {
        remainingMs() <= 0L && deadlineMs > 0L -> Phase.EXPIRED
        remainingSec() <= 30 -> Phase.FINAL_30
        fractionLeft() <= 0.4f -> Phase.TENSION
        else -> Phase.CALM
    }

    /**
     * Накал жуткого эмбиента 0..1: тихо в начале, растёт к концу,
     * в последние 30 секунд — максимум с пульсом сердца.
     */
    fun ambientIntensity(): Float = when (phase()) {
        Phase.CALM -> 0.25f + 0.2f * (1f - fractionLeft())
        Phase.TENSION -> 0.55f + 0.25f * (1f - fractionLeft() / 0.4f).coerceIn(0f, 1f)
        Phase.FINAL_30 -> 0.9f
        Phase.EXPIRED -> 1f
    }

    fun formatRemaining(): String {
        val sec = remainingSec()
        return "%d:%02d".format(sec / 60, sec % 60)
    }

    companion object {
        /** Снимок для UI: один объект правды для экрана, голоса и звука. */
        data class Snapshot(
            val title: String,
            val totalSec: Int,
            val remainingSec: Int,
            val fractionLeft: Float,
            val phase: Phase,
            val ambientIntensity: Float,
            val formatted: String
        )

        fun QuestTimer.snapshot(): Snapshot = Snapshot(
            title = title,
            totalSec = totalSec,
            remainingSec = remainingSec(),
            fractionLeft = fractionLeft(),
            phase = phase(),
            ambientIntensity = ambientIntensity(),
            formatted = formatRemaining()
        )
    }
}
