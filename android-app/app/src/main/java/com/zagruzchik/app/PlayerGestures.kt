package com.zagruzchik.app

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.GestureDetector
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import kotlin.math.abs

/**
 * Про-жесты плеера и авто-продолжение при подключении Bluetooth/проводных наушников:
 * - Двойной тап по левым 35% обложки → −10 с + полупрозрачная капсула «−10 с»
 * - Двойной тап по правым 35% обложки → +10 с + полупрозрачная капсула «+10 с»
 * - Двойной тап по центру 30% → лайк + всплывающее сердце ♥
 * - Свайп вниз (dy > 110dp, |dy| > |dx| * 1.5) → свернуть экран плеера
 * - Bluetooth / проводные наушники подключены → мягкое авто-продолжение, если включено в настройках
 */
object PlayerGestures {

    private const val PREFS = "soundaura_gestures"
    private const val KEY_AUTO_RESUME = "headset_auto_resume"
    private const val SEEK_STEP_MS = 10_000L
    private const val SWIPE_DOWN_DP = 110
    private const val INITIAL_CALLBACK_GRACE_MS = 1_500L

    internal enum class TapZone { LEFT, CENTER, RIGHT }

    @Volatile private var headsetInstalled = false
    @Volatile private var installedAtMs = 0L

    /**
     * Подключает жесты двойного тапа и свайпа вниз к [target],
     * отображая анимированные подсказки поверх [overlayHost].
     */
    fun attach(
        overlayHost: FrameLayout,
        target: View,
        onSeekDelta: (Long) -> Unit,
        onDoubleLike: () -> Unit,
        onSwipeDown: () -> Unit,
        onHorizontal: (Boolean) -> Unit = {},
        // Сворачивание за пальцем: доля пути 0..1 во время движения и итог при отпускании.
        onCollapseDrag: (Float) -> Unit = {},
        onCollapseRelease: (Boolean) -> Unit = {},
        // Непрерывная карусель 1:1 по горизонтали и свайп вверх (очередь).
        onHorizontalDrag: ((Float) -> Unit)? = null,
        onHorizontalRelease: ((dx: Float, velocityX: Float) -> Unit)? = null,
        onSwipeUp: (() -> Unit)? = null,
    ) {
        val ctx = target.context
        val slop = android.view.ViewConfiguration.get(ctx).scaledTouchSlop
        val swipeThresholdPx = ctx.dp(SWIPE_DOWN_DP).toFloat()
        var downX = 0f
        var downY = 0f
        var downAt = 0L
        var axis = 0 // 0=none, 1=collapse, 2=horizontal, 3=up
        var swipeTriggered = false
        var vt: android.view.VelocityTracker? = null

        val detector = GestureDetector(
            ctx,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: MotionEvent): Boolean = true

                override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                    if (!swipeTriggered && axis == 0) {
                        target.performClick()
                    }
                    return true
                }

                override fun onDoubleTap(e: MotionEvent): Boolean {
                    val zone = tapZone(e.x, target.width)
                    when (zone) {
                        TapZone.LEFT -> {
                            target.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            onSeekDelta(-SEEK_STEP_MS)
                            showSeekPill(overlayHost, "−10 с", Gravity.START or Gravity.CENTER_VERTICAL)
                        }
                        TapZone.RIGHT -> {
                            target.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            onSeekDelta(SEEK_STEP_MS)
                            showSeekPill(overlayHost, "+10 с", Gravity.END or Gravity.CENTER_VERTICAL)
                        }
                        TapZone.CENTER -> {
                            target.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                            onDoubleLike()
                            showHeartPop(overlayHost)
                        }
                    }
                    return true
                }
            },
        )

        target.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                vt?.recycle()
                vt = android.view.VelocityTracker.obtain()
            }
            vt?.addMovement(event)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    downAt = event.eventTime
                    axis = 0
                    swipeTriggered = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (axis == 0) {
                        when {
                            onHorizontalDrag != null && abs(dx) > slop && abs(dx) > abs(dy) * 1.25f -> {
                                axis = 2
                                target.parent?.requestDisallowInterceptTouchEvent(true)
                            }
                            dy > ctx.dp(18) && dy > abs(dx) * 1.4f -> {
                                axis = 1
                                target.parent?.requestDisallowInterceptTouchEvent(true)
                            }
                            onSwipeUp != null && -dy > ctx.dp(24) && -dy > abs(dx) * 1.4f -> {
                                axis = 3
                                target.parent?.requestDisallowInterceptTouchEvent(true)
                            }
                        }
                    }
                    when (axis) {
                        1 -> {
                            onCollapseDrag(GestureMath.collapseFraction(dy.coerceAtLeast(0f), ctx.dp(220).toFloat()))
                            return@setOnTouchListener true
                        }
                        2 -> {
                            onHorizontalDrag?.invoke(dx)
                            return@setOnTouchListener true
                        }
                        3 -> return@setOnTouchListener true
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    val prevAxis = axis
                    axis = 0
                    vt?.recycle(); vt = null
                    when (prevAxis) {
                        1 -> { onCollapseRelease(false); return@setOnTouchListener true }
                        2 -> { onHorizontalRelease?.invoke(0f, 0f); return@setOnTouchListener true }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    vt?.computeCurrentVelocity(1000)
                    val vx = vt?.xVelocity ?: 0f
                    val vy = vt?.yVelocity ?: 0f
                    vt?.recycle(); vt = null
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    val curAxis = axis
                    axis = 0
                    when (curAxis) {
                        1 -> {
                            swipeTriggered = true
                            val dt = (event.eventTime - downAt).coerceAtLeast(1)
                            val vel = if (vy != 0f) vy else dy * 1000f / dt
                            val fraction = GestureMath.collapseFraction(dy.coerceAtLeast(0f), ctx.dp(220).toFloat())
                            target.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            onCollapseRelease(GestureMath.shouldCollapse(fraction, vel))
                            return@setOnTouchListener true
                        }
                        2 -> {
                            swipeTriggered = true
                            onHorizontalRelease?.invoke(dx, vx)
                            return@setOnTouchListener true
                        }
                        3 -> {
                            if (-dy >= ctx.dp(64) || vy < -850f) {
                                swipeTriggered = true
                                target.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                onSwipeUp?.invoke()
                                return@setOnTouchListener true
                            }
                        }
                    }
                    if (!swipeTriggered && abs(dx) >= ctx.dp(52) && abs(dx) > abs(dy) * 1.5f) {
                        swipeTriggered = true
                        target.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        if (onHorizontalRelease != null) onHorizontalRelease(dx, vx) else onHorizontal(dx > 0)
                        return@setOnTouchListener true
                    }
                    if (!swipeTriggered && isSwipeDown(dx, dy, swipeThresholdPx)) {
                        swipeTriggered = true
                        target.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        onSwipeDown()
                        return@setOnTouchListener true
                    }
                }
            }
            detector.onTouchEvent(event)
            true
        }
    }

    private fun showSeekPill(host: FrameLayout, label: String, gravity: Int) {
        val ctx = host.context
        val pill = TextView(ctx).apply {
            text = label
            textSize = 15f
            setTextColor(Color.WHITE)
            typeface = ResourcesCompat.getFont(ctx, R.font.onest_semibold)
            setPadding(ctx.dp(16), ctx.dp(9), ctx.dp(16), ctx.dp(9))
            background = GradientDrawable().apply {
                cornerRadius = ctx.dp(Ui.RADIUS_L).toFloat()
                setColor(0xB8161626.toInt())
                setStroke(ctx.dp(1), 0x44FFFFFF)
            }
            alpha = 0f
            scaleX = 0.82f
            scaleY = 0.82f
            elevation = ctx.dp(12).toFloat()
        }
        val lp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            gravity,
        ).apply {
            val side = ctx.dp(24)
            marginStart = side
            marginEnd = side
        }
        host.addView(pill, lp)
        pill.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(140L)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction {
                pill.animate()
                    .alpha(0f)
                    .scaleX(1.08f)
                    .scaleY(1.08f)
                    .setStartDelay(320L)
                    .setDuration(220L)
                    .withEndAction { host.removeView(pill) }
                    .start()
            }
            .start()
    }

    private fun showHeartPop(host: FrameLayout) {
        val ctx = host.context
        val heart = TextView(ctx).apply {
            text = "♥"
            textSize = 54f
            setTextColor(Aura.PINK)
            gravity = Gravity.CENTER
            alpha = 0f
            scaleX = 0.4f
            scaleY = 0.4f
            elevation = ctx.dp(14).toFloat()
            setShadowLayer(ctx.dp(14).toFloat(), 0f, 0f, 0xAAFF4F9A.toInt())
        }
        val lp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER,
        )
        host.addView(heart, lp)
        heart.animate()
            .alpha(1f)
            .scaleX(1.12f)
            .scaleY(1.12f)
            .setDuration(190L)
            .setInterpolator(OvershootInterpolator(2.2f))
            .withEndAction {
                heart.animate()
                    .alpha(0f)
                    .translationY(-ctx.dp(34).toFloat())
                    .scaleX(1.25f)
                    .scaleY(1.25f)
                    .setStartDelay(220L)
                    .setDuration(260L)
                    .withEndAction { host.removeView(heart) }
                    .start()
            }
            .start()
    }

    /** Включено ли авто-продолжение при подключении Bluetooth / проводных наушников. */
    fun autoResumeEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_AUTO_RESUME, false)

    fun setAutoResumeEnabled(ctx: Context, on: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_AUTO_RESUME, on)
            .apply()
    }

    /**
     * Регистрирует AudioManager.AudioDeviceCallback (API 23+):
     * при подключении Bluetooth A2DP или проводных наушников автоматически продолжает
     * воспроизведение, если включена настройка и в плеере уже есть активный трек.
     */
    fun installHeadsetAutoResume(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        if (headsetInstalled) return
        val appCtx = ctx.applicationContext
        val am = appCtx.getSystemService(AudioManager::class.java) ?: return

        headsetInstalled = true
        installedAtMs = SystemClock.elapsedRealtime()
        runCatching {
            am.registerAudioDeviceCallback(
                object : AudioDeviceCallback() {
                    override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                        // Пропускаем первичный системный коллбек при самой регистрации.
                        if (SystemClock.elapsedRealtime() - installedAtMs < INITIAL_CALLBACK_GRACE_MS) return
                        if (!autoResumeEnabled(appCtx)) return
                        val hasHeadset = addedDevices?.any { it.isSink && isHeadsetDeviceType(it.type) } == true
                        if (!hasHeadset) return
                        if (Playback.currentItem() == null) return
                        Playback.controller(appCtx) { c ->
                            if (!c.isPlaying) c.play()
                        }
                    }
                },
                Handler(Looper.getMainLooper()),
            )
        }.onFailure {
            headsetInstalled = false
        }
    }

    /** Классификация зоны двойного тапа (левые 35%, центр 30%, правые 35%) для юнит-тестов. */
    internal fun tapZone(x: Float, width: Int): TapZone {
        if (width <= 0) return TapZone.CENTER
        val ratio = x / width.toFloat()
        return when {
            ratio < 0.35f -> TapZone.LEFT
            ratio > 0.65f -> TapZone.RIGHT
            else -> TapZone.CENTER
        }
    }

    /** Проверка вертикального свайпа вниз для юнит-тестов. */
    internal fun isSwipeDown(dx: Float, dy: Float, thresholdPx: Float): Boolean =
        dy > thresholdPx && abs(dy) > abs(dx) * 1.5f

    /** Является ли тип аудиоустройства Bluetooth или проводной гарнитурой/наушниками. */
    internal fun isHeadsetDeviceType(type: Int): Boolean = when (type) {
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
        AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_BLE_HEADSET,
        AudioDeviceInfo.TYPE_HEARING_AID -> true
        else -> false
    }
}
