package com.zagruzchik.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.core.graphics.ColorUtils
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Космическая неоновая аврора для верхней части экранов SoundAura:
 * плавные полупрозрачные шёлковые ленты (magenta #E040FB, violet #8B5CF6, cyan #22D3EE)
 * и ~22 медленно дрейфующие звёздные искры с мягким затуханием к нижней границе.
 *
 * Работает на плавных 30fps, автоматически останавливается при скрытии/отсоединении
 * и уважает [BatteryEcoMode.isEcoActive] (рисует статичный кадр без пробуждений).
 */
class CosmicAuroraHeaderView @JvmOverloads constructor(
    ctx: Context,
    attrs: AttributeSet? = null
) : View(ctx, attrs) {

    private data class Star(
        val xFrac: Float,
        val yFrac: Float,
        val radiusDp: Float,
        val phase: Float,
        val speed: Float,
        val driftX: Float,
        val driftY: Float,
        val color: Int
    )

    private val density = resources.displayMetrics.density
    private val ribbonPath = Path()
    private val glowPoolPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ribbonOuterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val ribbonMidPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val ribbonCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val starPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val starHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val bottomFadePaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private var poolVioletShader: Shader? = null
    private var poolMagentaShader: Shader? = null
    private var poolCyanShader: Shader? = null
    private var ribbonShader1: Shader? = null
    private var ribbonShader2: Shader? = null
    private var ribbonShader3: Shader? = null
    private var bottomFadeShader: Shader? = null

    private var phase = 0f
    private var running = false
    private var lastFrameMs = 0L

    private val stars: Array<Star> = Array(22) { i ->
        val seed = (i + 1) * 7919
        fun frac(k: Int): Float {
            val v = sin((seed * 0.137 + k * 3.17)).toFloat()
            return (v - kotlin.math.floor(v.toDouble()).toFloat()).coerceIn(0f, 1f)
        }
        val palette = intArrayOf(
            Color.WHITE,
            0xFFF0ABFC.toInt(),
            0xFFC4B5FD.toInt(),
            0xFF67E8F9.toInt()
        )
        Star(
            xFrac = 0.08f + frac(1) * 0.88f,
            yFrac = 0.05f + frac(2) * 0.68f,
            radiusDp = 0.8f + frac(3) * 1.45f,
            phase = frac(4) * (2f * PI.toFloat()),
            speed = 0.7f + frac(5) * 1.1f,
            driftX = (frac(6) - 0.5f) * 10f,
            driftY = (frac(7) - 0.5f) * 8f,
            color = palette[i % palette.size]
        )
    }

    private val frameTick = object : Runnable {
        override fun run() {
            if (!running) return
            if (BatteryEcoMode.isEcoActive(context)) {
                stopAnim()
                invalidate()
                return
            }
            val now = android.os.SystemClock.uptimeMillis()
            val dt = if (lastFrameMs == 0L) 0.033f else ((now - lastFrameMs).coerceIn(16L, 80L) / 1000f)
            lastFrameMs = now
            phase = (phase + dt * 0.55f) % (200f * PI.toFloat())
            invalidate()
            postDelayed(this, 33L)
        }
    }

    init {
        isClickable = false
        isFocusable = false
    }

    private fun startAnim() {
        if (running || !isAttachedToWindow || visibility != VISIBLE) return
        if (BatteryEcoMode.isEcoActive(context)) return
        running = true
        lastFrameMs = 0L
        removeCallbacks(frameTick)
        postDelayed(frameTick, 33L)
    }

    private fun stopAnim() {
        running = false
        removeCallbacks(frameTick)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startAnim()
    }

    override fun onDetachedFromWindow() {
        stopAnim()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE && isAttachedToWindow) startAnim() else stopAnim()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE && this.visibility == VISIBLE && isAttachedToWindow) {
            startAnim()
        } else {
            stopAnim()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        val wf = w.toFloat()
        val hf = h.toFloat()

        poolVioletShader = RadialGradient(
            wf * 0.78f, hf * 0.14f, maxOf(wf * 0.62f, hf * 0.85f),
            intArrayOf(0x528B5CF6, 0x228B5CF6, 0x008B5CF6),
            floatArrayOf(0f, 0.48f, 1f),
            Shader.TileMode.CLAMP
        )
        poolMagentaShader = RadialGradient(
            wf * 0.92f, hf * 0.24f, maxOf(wf * 0.50f, hf * 0.72f),
            intArrayOf(0x4AE040FB, 0x1AE040FB, 0x00E040FB),
            floatArrayOf(0f, 0.50f, 1f),
            Shader.TileMode.CLAMP
        )
        poolCyanShader = RadialGradient(
            wf * 0.48f, hf * 0.06f, maxOf(wf * 0.42f, hf * 0.62f),
            intArrayOf(0x3622D3EE, 0x1222D3EE, 0x0022D3EE),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )

        ribbonShader1 = LinearGradient(
            wf * 0.08f, hf * 0.48f, wf * 1.05f, hf * 0.02f,
            intArrayOf(0x0022D3EE, 0xAA22D3EE.toInt(), 0xCC8B5CF6.toInt(), 0xCCE040FB.toInt(), 0x00E040FB),
            floatArrayOf(0f, 0.24f, 0.55f, 0.84f, 1f),
            Shader.TileMode.CLAMP
        )
        ribbonShader2 = LinearGradient(
            wf * 0.22f, hf * 0.62f, wf * 1.08f, hf * 0.12f,
            intArrayOf(0x008B5CF6, 0x998B5CF6.toInt(), 0xDCE040FB.toInt(), 0xBB22D3EE.toInt(), 0x0022D3EE),
            floatArrayOf(0f, 0.28f, 0.60f, 0.85f, 1f),
            Shader.TileMode.CLAMP
        )
        ribbonShader3 = LinearGradient(
            wf * 0.34f, hf * 0.34f, wf * 1.02f, hf * 0.04f,
            intArrayOf(0x00E040FB, 0x88E040FB.toInt(), 0xB822D3EE.toInt(), 0x008B5CF6),
            floatArrayOf(0f, 0.35f, 0.72f, 1f),
            Shader.TileMode.CLAMP
        )

        bottomFadeShader = LinearGradient(
            0f, hf * 0.56f, 0f, hf,
            intArrayOf(0x0006040D, 0x9906040D.toInt(), 0xFF06040D.toInt()),
            floatArrayOf(0f, 0.62f, 1f),
            Shader.TileMode.CLAMP
        )
        bottomFadePaint.shader = bottomFadeShader
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // 1. Soft atmospheric radial aura pools in the top-right cosmic sky
        glowPoolPaint.shader = poolVioletShader
        canvas.drawRect(0f, 0f, w, h, glowPoolPaint)

        glowPoolPaint.shader = poolMagentaShader
        canvas.drawRect(0f, 0f, w, h, glowPoolPaint)

        glowPoolPaint.shader = poolCyanShader
        canvas.drawRect(0f, 0f, w, h, glowPoolPaint)

        // 2. Flowing translucent multi-layered neon silk ribbons
        drawSilkRibbon(
            canvas = canvas,
            w = w,
            h = h,
            shader = ribbonShader1,
            yStart = 0.44f,
            yCtrl1 = 0.20f,
            yCtrl2 = 0.52f,
            yEnd = 0.08f,
            phaseOffset = 0f,
            ampDp = 12f,
            baseWidthDp = 15f
        )
        drawSilkRibbon(
            canvas = canvas,
            w = w,
            h = h,
            shader = ribbonShader2,
            yStart = 0.58f,
            yCtrl1 = 0.36f,
            yCtrl2 = 0.14f,
            yEnd = 0.24f,
            phaseOffset = 1.9f,
            ampDp = 14f,
            baseWidthDp = 18f
        )
        drawSilkRibbon(
            canvas = canvas,
            w = w,
            h = h,
            shader = ribbonShader3,
            yStart = 0.30f,
            yCtrl1 = 0.48f,
            yCtrl2 = 0.08f,
            yEnd = 0.14f,
            phaseOffset = 3.6f,
            ampDp = 9f,
            baseWidthDp = 10f
        )

        // 3. Gentle drifting stardust sparkles
        for (s in stars) {
            val t = phase * s.speed + s.phase
            val sx = w * s.xFrac + sin(t.toDouble()).toFloat() * s.driftX * density
            val sy = h * s.yFrac + cos((t * 0.85f).toDouble()).toFloat() * s.driftY * density
            val vFade = verticalFade(sy / h)
            if (vFade <= 0.01f) continue
            val twinkle = 0.35f + 0.65f * (0.5f + 0.5f * sin((t * 1.7f).toDouble()).toFloat())
            val alpha = (255f * twinkle * vFade).toInt().coerceIn(0, 255)
            val r = s.radiusDp * density

            starHaloPaint.color = ColorUtils.setAlphaComponent(s.color, (alpha * 0.28f).toInt())
            canvas.drawCircle(sx, sy, r * 3.1f, starHaloPaint)

            starPaint.color = ColorUtils.setAlphaComponent(s.color, alpha)
            canvas.drawCircle(sx, sy, r, starPaint)
        }

        // 4. Smooth dissolve into cosmic obsidian #06040D at bottom edge
        canvas.drawRect(0f, h * 0.55f, w, h, bottomFadePaint)
    }

    private fun drawSilkRibbon(
        canvas: Canvas,
        w: Float,
        h: Float,
        shader: Shader?,
        yStart: Float,
        yCtrl1: Float,
        yCtrl2: Float,
        yEnd: Float,
        phaseOffset: Float,
        ampDp: Float,
        baseWidthDp: Float
    ) {
        if (shader == null) return
        val amp = ampDp * density
        val p1 = phase + phaseOffset
        val dy1 = sin(p1.toDouble()).toFloat() * amp
        val dy2 = cos((p1 * 0.8f + 1.1f).toDouble()).toFloat() * amp
        val dy3 = sin((p1 * 0.65f + 2.3f).toDouble()).toFloat() * amp * 0.7f

        ribbonPath.reset()
        ribbonPath.moveTo(w * 0.04f, h * yStart + dy1 * 0.45f)
        ribbonPath.cubicTo(
            w * 0.36f, h * yCtrl1 + dy1,
            w * 0.68f, h * yCtrl2 + dy2,
            w * 1.06f, h * yEnd + dy3
        )

        ribbonOuterPaint.shader = shader
        ribbonOuterPaint.strokeWidth = baseWidthDp * 2.5f * density
        ribbonOuterPaint.alpha = 46
        canvas.drawPath(ribbonPath, ribbonOuterPaint)

        ribbonMidPaint.shader = shader
        ribbonMidPaint.strokeWidth = baseWidthDp * 1.05f * density
        ribbonMidPaint.alpha = 115
        canvas.drawPath(ribbonPath, ribbonMidPaint)

        ribbonCorePaint.shader = shader
        ribbonCorePaint.strokeWidth = (baseWidthDp * 0.28f).coerceAtLeast(1.8f) * density
        ribbonCorePaint.alpha = 190
        canvas.drawPath(ribbonPath, ribbonCorePaint)
    }

    internal companion object {
        /** Плавный коэффициент затухания по вертикали (1 вверху, 0 внизу). */
        internal fun verticalFade(yFraction: Float): Float {
            if (yFraction <= 0.52f) return 1f
            if (yFraction >= 0.94f) return 0f
            val t = (yFraction - 0.52f) / (0.94f - 0.52f)
            return (1f - t * t).coerceIn(0f, 1f)
        }
    }
}

/**
 * Безрамочная светящаяся радиальная аура-подложка для неоновых иконок в XML и коде.
 * Цвет свечения можно задать через `glowColor` или в XML через `android:tag="#E040FB"`.
 */
class NeonHaloView @JvmOverloads constructor(
    ctx: Context,
    attrs: AttributeSet? = null
) : View(ctx, attrs) {

    var glowColor: Int = 0xFF8B5CF6.toInt()
        set(value) {
            if (field != value) {
                field = value
                shaderW = -1
                invalidate()
            }
        }

    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var shaderW = -1
    private var shaderH = -1

    init {
        val tagStr = tag as? String
        if (!tagStr.isNullOrBlank()) {
            runCatching { glowColor = Color.parseColor(tagStr) }
        }
        isClickable = false
        isFocusable = false
    }

    override fun onDraw(canvas: Canvas) {
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return
        val cx = w / 2f
        val cy = h / 2f
        val radius = minOf(cx, cy)
        if (shaderW != w || shaderH != h) {
            shaderW = w
            shaderH = h
            haloPaint.shader = RadialGradient(
                cx, cy, radius,
                intArrayOf(
                    ColorUtils.setAlphaComponent(glowColor, 145),
                    ColorUtils.setAlphaComponent(glowColor, 68),
                    ColorUtils.setAlphaComponent(glowColor, 18),
                    ColorUtils.setAlphaComponent(glowColor, 0)
                ),
                floatArrayOf(0f, 0.42f, 0.74f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx, cy, radius, haloPaint)
    }
}

/**
 * Полноширинная яркая фиолетово-пурпурная градиентная подложка для главной CTA-кнопки
 * («Скачать» на вкладке «Инструменты»: #7C3AED → #C026D3).
 */
class CosmicGradientPillView @JvmOverloads constructor(
    ctx: Context,
    attrs: AttributeSet? = null
) : View(ctx, attrs) {

    private val density = resources.displayMetrics.density
    private val rect = RectF()
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        color = 0x38FFFFFF
    }

    init {
        isClickable = false
        isFocusable = false
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        fillPaint.shader = LinearGradient(
            0f, 0f, w.toFloat(), h * 0.4f,
            intArrayOf(0xFF7C3AED.toInt(), 0xFFA21CAF.toInt(), 0xFFC026D3.toInt()),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val r = (h / 2f).coerceAtMost(24f * density)
        rect.set(0f, 0f, w, h)
        canvas.drawRoundRect(rect, r, r, fillPaint)
        val inset = rimPaint.strokeWidth / 2f
        rect.set(inset, inset, w - inset, h - inset)
        canvas.drawRoundRect(rect, r, r, rimPaint)
    }
}

/**
 * Фабрика безрамочных неоновых иконок с радиальным свечением для Главной, Настроек и Инструментов.
 */
object NeonIcon {
    fun makeGlowBadge(
        ctx: Context,
        iconRes: Int,
        glowColor: Int,
        iconTint: Int = Color.WHITE,
        sizeDp: Int = 46,
        iconDp: Int = 24
    ): FrameLayout {
        val sizePx = ctx.dp(sizeDp)
        val iconPx = ctx.dp(iconDp)
        return FrameLayout(ctx).apply {
            layoutParams = FrameLayout.LayoutParams(sizePx, sizePx)
            clipChildren = false
            clipToPadding = false
            addView(
                NeonHaloView(ctx).apply {
                    this.glowColor = glowColor
                },
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    Gravity.CENTER
                )
            )
            addView(
                ImageView(ctx).apply {
                    setImageResource(iconRes)
                    setColorFilter(iconTint)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                FrameLayout.LayoutParams(iconPx, iconPx, Gravity.CENTER)
            )
        }
    }
}
