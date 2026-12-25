package com.zagruzchik.app

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.session.MediaController

/**
 * Умный таймер сна:
 * - За последние 15 секунд плавно уводит громкость до нуля (без резкого обрыва)
 * - Поддерживает режим «До конца текущей песни»
 * - После паузы аккуратно возвращает громкость обратно на 1.0
 */
object SleepTimer {
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var endElapsedMs: Long = 0L
    @Volatile var endOfTrack: Boolean = false
        private set
    private var appCtx: Context? = null

    private const val FADE_WINDOW_MS = 15_000L

    private val tick = object : Runnable {
        override fun run() {
            val end = endElapsedMs
            val ctx = appCtx
            if (end <= 0L || ctx == null) return
            val left = end - SystemClock.elapsedRealtime()
            if (left <= 0L) {
                endElapsedMs = 0L
                Playback.controller(ctx) { c ->
                    c.pause()
                    c.volume = 1f
                }
                return
            }
            if (left <= FADE_WINDOW_MS) {
                val vol = (left.toFloat() / FADE_WINDOW_MS.toFloat()).coerceIn(0.05f, 1f)
                Playback.controller(ctx) { c -> if (c.isPlaying) c.volume = vol }
            }
            main.postDelayed(this, if (left <= FADE_WINDOW_MS) 250L else 1000L)
        }
    }

    fun isActive(): Boolean = endOfTrack || endElapsedMs > SystemClock.elapsedRealtime()

    fun remainingLabel(): String? {
        if (endOfTrack) return "до конца трека"
        val left = endElapsedMs - SystemClock.elapsedRealtime()
        if (left <= 0L) return null
        val mins = ((left + 59_999L) / 60_000L).toInt().coerceAtLeast(1)
        return "$mins мин"
    }

    fun startMinutes(ctx: Context, minutes: Int) {
        appCtx = ctx.applicationContext
        endOfTrack = false
        endElapsedMs = SystemClock.elapsedRealtime() + minutes * 60_000L
        Playback.controller(ctx.applicationContext) { c -> c.volume = 1f }
        main.removeCallbacks(tick)
        main.post(tick)
    }

    fun startEndOfTrack(ctx: Context) {
        appCtx = ctx.applicationContext
        endElapsedMs = 0L
        main.removeCallbacks(tick)
        endOfTrack = true
        Playback.controller(ctx.applicationContext) { c -> c.volume = 1f }
    }

    fun cancel(ctx: Context) {
        endElapsedMs = 0L
        endOfTrack = false
        main.removeCallbacks(tick)
        Playback.controller(ctx.applicationContext) { c -> c.volume = 1f }
    }

    /** Вызывается из Playback при естественной смене трека. */
    internal fun onTrackTransition(c: MediaController) {
        if (!endOfTrack) return
        endOfTrack = false
        c.pause()
        c.volume = 1f
    }

    fun showSheet(a: Activity, snack: (String) -> Unit) {
        val active = remainingLabel()
        val choices = mutableListOf(
            "15 минут" to "Плавное затухание за 15 с",
            "30 минут" to "Плавное затухание за 15 с",
            "45 минут" to "Плавное затухание за 15 с",
            "60 минут" to "Плавное затухание за 15 с",
            "До конца трека" to "Остановится после текущей песни",
            "Своё время…" to "Колесом: от 5 до 180 минут",
        )
        if (active != null) choices.add(0, "Выключить таймер" to "Сейчас: $active")
        showChoiceSheet(a, "Таймер сна", choices) { idx ->
            val offset = if (active != null) 1 else 0
            if (active != null && idx == 0) {
                cancel(a)
                snack("Таймер сна выключен")
                return@showChoiceSheet
            }
            when (idx - offset) {
                0 -> { startMinutes(a, 15); snack("Таймер сна: 15 минут") }
                1 -> { startMinutes(a, 30); snack("Таймер сна: 30 минут") }
                2 -> { startMinutes(a, 45); snack("Таймер сна: 45 минут") }
                3 -> { startMinutes(a, 60); snack("Таймер сна: 60 минут") }
                4 -> { startEndOfTrack(a); snack("Остановится после этого трека") }
                5 -> showWheel(a, snack)
            }
        }
    }

    /** Колесо минут: точное время, а не только готовые 15/30/45/60. */
    private fun showWheel(a: Activity, snack: (String) -> Unit) {
        val wheel = android.widget.NumberPicker(a).apply {
            minValue = 5
            maxValue = 180
            value = 30
            wrapSelectorWheel = false
        }
        com.google.android.material.dialog.MaterialAlertDialogBuilder(a)
            .setTitle("Таймер сна, минут")
            .setView(wheel)
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Включить") { _, _ ->
                startMinutes(a, wheel.value)
                snack("Таймер сна: ${wheel.value} минут")
            }
            .show()
    }
}
