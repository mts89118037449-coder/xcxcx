package com.zagruzchik.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import androidx.core.graphics.ColorUtils
import kotlin.math.cos
import kotlin.math.sin

/**
 * SoundAura 14.0 — Ambient Edge Glow.
 *
 * Рисует мягкое дышащее свечение по 4 краям и углам экрана плеера в цветах палитры обложки.
 * Работает на 30 fps ([MIN_FRAME_MS] = 32 мс) через [postDelayed] только во время воспроизведения
 * и видимости экрана; полностью останавливается в [onWindowVisibilityChanged] и [onDetachedFromWindow]
 * для нулевого расхода батареи в фоне и на паузе.
 */
class EdgeGlowView @JvmOverloads constructor(
    ctx: Context,
    attrs: AttributeSet? = null,
) : View(ctx, attrs) {

    private var palette: IntArray = intArrayOf(Aura.VIOLET, Aura.ORCHID, Aura.PINK)
    private var playing = false
    private var animClock = 0f
    private var lastFrameMs = 0L
    private var energy = 0f
    private var frameScheduled = false
    private var shadersDirty = true
    private var cachedW = 0
    private var cachedH = 0

    private val topPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bottomPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val leftPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rightPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val orbPaintA = Paint(Paint.ANTI_ALIAS_FLAG)
    private val orbPaintB = Paint(Paint.ANTI_ALIAS_FLAG)

    private var orbShaderA: RadialGradient? = null
    private var orbShaderB: RadialGradient? = null
    private val orbMatrixA = Matrix()
    private val orbMatrixB = Matrix()

    private var edgeThickness = 0f
    private var orbRadius = 0f

    private val frameRunnable = Runnable {
        frameScheduled = false
        invalidate()
    }

    init {
        isClickable = false
        isFocusable = false
    }

    /** Обновляет цвета свечения (например, из палитры обложки трека или темы ауры). */
    fun setPalette(colors: IntArray) {
        if (colors.isEmpty()) return
        palette = colors.copyOf()
        shadersDirty = true
        invalidate()
    }

    /** Включает или плавно гасит дыхание свечения по краям экрана. */
    fun setPlaying(playing: Boolean) {
        if (this.playing == playing) return
        this.playing = playing
        lastFrameMs = SystemClock.uptimeMillis()
        if (playing) {
            scheduleNextFrame()
        } else {
            invalidate()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w != cachedW || h != cachedH) {
            cachedW = w
            cachedH = h
            shadersDirty = true
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (playing && isShown && windowVisibility == VISIBLE) {
            scheduleNextFrame()
        }
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        lastFrameMs = 0L
        if (visibility == VISIBLE) {
            if (playing && isShown) scheduleNextFrame() else invalidate()
        } else {
            stopLoop()
        }
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        lastFrameMs = 0L
        if (isVisible) {
            if (playing) scheduleNextFrame() else invalidate()
        } else {
            stopLoop()
        }
    }

    override fun onDetachedFromWindow() {
        stopLoop()
        super.onDetachedFromWindow()
    }

    private fun stopLoop() {
        removeCallbacks(frameRunnable)
        frameScheduled = false
    }

    private fun scheduleNextFrame() {
        if (!frameScheduled && isAttachedToWindow && isShown && windowVisibility == VISIBLE) {
            frameScheduled = true
            postDelayed(frameRunnable, MIN_FRAME_MS)
        }
    }

    private fun rebuildShaders(w: Float, h: Float) {
        shadersDirty = false
        val c0 = palette[0]
        val c1 = palette[palette.size / 2]
        val c2 = palette[palette.lastIndex]
        val c3 = ColorUtils.blendARGB(c0, c2, 0.5f)

        edgeThickness = (minOf(w, h) * 0.24f).coerceAtLeast(resources.displayMetrics.density * 44f)
        val t = edgeThickness

        fun edgeColors(base: Int): IntArray = intArrayOf(
            ColorUtils.setAlphaComponent(base, 0xCC),
            ColorUtils.setAlphaComponent(base, 0x48),
            Color.TRANSPARENT,
        )
        val stops = floatArrayOf(0f, 0.42f, 1f)

        topPaint.shader = LinearGradient(0f, 0f, 0f, t, edgeColors(c0), stops, Shader.TileMode.CLAMP)
        bottomPaint.shader = LinearGradient(0f, h, 0f, h - t, edgeColors(c2), stops, Shader.TileMode.CLAMP)
        leftPaint.shader = LinearGradient(0f, 0f, t, 0f, edgeColors(c1), stops, Shader.TileMode.CLAMP)
        rightPaint.shader = LinearGradient(w, 0f, w - t, 0f, edgeColors(c3), stops, Shader.TileMode.CLAMP)

        orbRadius = (minOf(w, h) * 0.52f).coerceAtLeast(1f)
        orbShaderA = RadialGradient(
            0f, 0f, orbRadius,
            intArrayOf(
                ColorUtils.setAlphaComponent(c0, 0xAA),
                ColorUtils.setAlphaComponent(c1, 0x3A),
                Color.TRANSPARENT,
            ),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP,
        )
        orbShaderB = RadialGradient(
            0f, 0f, orbRadius,
            intArrayOf(
                ColorUtils.setAlphaComponent(c2, 0xAA),
                ColorUtils.setAlphaComponent(c3, 0x3A),
                Color.TRANSPARENT,
            ),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP,
        )
        orbPaintA.shader = orbShaderA
        orbPaintB.shader = orbShaderB
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f || !isShown || windowVisibility != VISIBLE) return

        if (shadersDirty) rebuildShaders(w, h)

        val now = SystemClock.uptimeMillis()
        val dt = if (lastFrameMs == 0L) 0.032f else minOf(80L, now - lastFrameMs) / 1000f
        lastFrameMs = now

        val targetEnergy = if (playing) 1f else 0f
        energy += (targetEnergy - energy) * minOf(1f, dt * if (playing) 3.8f else 3.2f)
        if (playing) animClock += dt

        val baseIntensity = (0.18f + 0.82f * energy).coerceIn(0f, 1f)
        if (baseIntensity <= 0.01f) return

        val pTop = edgePulse(animClock, 0.0f)
        val pRight = edgePulse(animClock, 1.57f)
        val pBottom = edgePulse(animClock, 3.14f)
        val pLeft = edgePulse(animClock, 4.71f)

        val t = edgeThickness

        topPaint.alpha = (baseIntensity * pTop * 195f).toInt().coerceIn(0, 255)
        canvas.drawRect(0f, 0f, w, t, topPaint)

        bottomPaint.alpha = (baseIntensity * pBottom * 195f).toInt().coerceIn(0, 255)
        canvas.drawRect(0f, h - t, w, h, bottomPaint)

        leftPaint.alpha = (baseIntensity * pLeft * 175f).toInt().coerceIn(0, 255)
        canvas.drawRect(0f, 0f, t, h, leftPaint)

        rightPaint.alpha = (baseIntensity * pRight * 175f).toInt().coerceIn(0, 255)
        canvas.drawRect(w - t, 0f, w, h, rightPaint)

        // Два плавающих световых пятна вдоль противоположных краёв для живого дыхания
        val ax = w * (0.5f + 0.46f * cos(animClock * 0.55f))
        val ay = h * (0.04f + 0.14f * (0.5f + 0.5f * sin(animClock * 0.72f)))
        orbMatrixA.setTranslate(ax, ay)
        orbShaderA?.setLocalMatrix(orbMatrixA)
        orbPaintA.alpha = (baseIntensity * (0.45f + 0.55f * pTop) * 165f).toInt().coerceIn(0, 255)
        canvas.drawCircle(ax, ay, orbRadius, orbPaintA)

        val bx = w * (0.5f - 0.46f * cos(animClock * 0.48f + 1.2f))
        val by = h * (0.96f - 0.14f * (0.5f + 0.5f * sin(animClock * 0.65f + 2.1f)))
        orbMatrixB.setTranslate(bx, by)
        orbShaderB?.setLocalMatrix(orbMatrixB)
        orbPaintB.alpha = (baseIntensity * (0.45f + 0.55f * pBottom) * 165f).toInt().coerceIn(0, 255)
        canvas.drawCircle(bx, by, orbRadius, orbPaintB)

        val stillSettling = energy > 0.01f
        if (playing || stillSettling) {
            scheduleNextFrame()
        }
    }

    companion object {
        internal const val MIN_FRAME_MS = 32L

        /** Плавная волна дыхания в диапазоне 0.42..1.0 для каждой из 4 граней. */
        internal fun edgePulse(timeSec: Float, phaseOffset: Float): Float {
            val wave = 0.5f + 0.5f * sin(timeSec * 1.35f + phaseOffset)
            val secondary = 0.5f + 0.5f * sin(timeSec * 0.62f - phaseOffset * 0.7f)
            return (0.42f + 0.58f * (wave * 0.72f + secondary * 0.28f)).coerceIn(0f, 1f)
        }
    }
}
