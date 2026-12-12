package com.zagruzchik.app

import androidx.activity.ComponentActivity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.SweepGradient
import android.os.SystemClock
import android.view.Gravity
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat

/**
 * Заставка, пока собирается «Аура дня»: на весь экран — клубящийся дым в цветах ауры и по шагам, что происходит
 * («беру ваших исполнителей…», «ищу новое по тегам…»). Уходит плавно, когда включается первая песня.
 */
class AuraOverlay private constructor(private val a: ComponentActivity, mixTitle: String) {
    private val root = FrameLayout(a).apply {
        setBackgroundColor(0xC0000000.toInt())
        isClickable = true // экран под заставкой не нажимается
        alpha = 0f
    }
    private val flow = CosmicAuroraHeaderView(a).apply { playerMode = true }
    private val title = TextView(a).apply {
        text = mixTitle; textSize = 34f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
        typeface = ResourcesCompat.getFont(a, R.font.onest_bold); letterSpacing = -0.02f
        setShadowLayer(a.dp(18).toFloat(), 0f, 0f, 0xAA000000.toInt())
    }
    private val step = TextView(a).apply {
        textSize = 16f; setTextColor(0xEEFFFFFF.toInt()); gravity = Gravity.CENTER
        typeface = ResourcesCompat.getFont(a, R.font.onest_medium)
        setShadowLayer(a.dp(10).toFloat(), 0f, 0f, 0xCC000000.toInt())
        minLines = 2
    }
    private val shownAt = SystemClock.uptimeMillis()
    private var gone = false

    var cancelled = false
        private set
    private val back = object : androidx.activity.OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            cancelled = true
            dismiss(0, now = true)
        }
    }

    init {
        CosmicAuroraHeaderView.sharedCoverColors?.let { flow.setCoverPalette(it[0],it[1],it[2]) }
        flow.setPlaybackIntensity(true)
        root.addView(flow, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setPadding(a.dp(28), 0, a.dp(28), 0)
            addView(title)
            addView(step, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = a.dp(14) })
        }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        (a.findViewById<ViewGroup>(android.R.id.content)).addView(root, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.animate().alpha(1f).setDuration(260).start()
        step.text = "Собираю подборку…"
        // Назад отменяет переход в новую подборку (случайный тап по экрану анимацию не прерывает).
        a.onBackPressedDispatcher.addCallback(a, back)
        title.translationY = a.dp(16).toFloat(); title.alpha = 0f
        title.animate().translationY(0f).alpha(1f).setDuration(900).setInterpolator(DecelerateInterpolator()).start()
    }

    /** Новый шаг: старый текст тает, новый проявляется. */
    fun say(text: String) {
        if (gone || cancelled || a.isFinishing || a.isDestroyed) return
        step.animate().cancel()
        step.animate().alpha(0f).setDuration(120).withEndAction {
            if (gone || cancelled || a.isFinishing || a.isDestroyed) return@withEndAction
            flow.nudgeCamera(0.35f)
            step.text = text
            step.translationY = a.dp(6).toFloat()
            step.animate().alpha(1f).translationY(0f).setDuration(220).start()
        }.start()
    }

    /** Убрать — не раньше чем через 1,2 с после появления, чтобы заставка не мелькала ([now] — сразу, по отмене). */
    fun dismiss(extraMs: Long = 0, now: Boolean = false) {
        if (gone) return
        val wait = if (now) 0L else maxOf(0L, 650 - (SystemClock.uptimeMillis() - shownAt)) + extraMs
        root.postDelayed({
            if (gone) return@postDelayed
            runCatching { back.remove() }
            gone = true
            if (a.isFinishing || a.isDestroyed) {
                flow.setPlaybackIntensity(false)
                (root.parent as? ViewGroup)?.removeView(root)
                return@postDelayed
            }
            root.animate().alpha(0f).setDuration(420).withEndAction {
                flow.setPlaybackIntensity(false)
                (root.parent as? ViewGroup)?.removeView(root)
            }.start()
        }, wait)
    }

    companion object {
        fun show(a: ComponentActivity, title: String = "Аура дня"): AuraOverlay = AuraOverlay(a, title)
    }
}

