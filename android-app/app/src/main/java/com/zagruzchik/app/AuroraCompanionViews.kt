package com.zagruzchik.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.core.graphics.ColorUtils

/**
 * Build 254: мягкий цветной градиент палитры обложки на весь экран под
 * контентом. Раньше ниже зоны спирали оставался просто чёрный экран
 * (отзыв Danil). Градиент статичный: шейдер пересобирается только при
 * смене палитры/размера, на кадр скролла не стоит ничего.
 */
class AuraBackdropView @JvmOverloads constructor(
    ctx: Context,
    attrs: AttributeSet? = null
) : View(ctx, attrs) {

    /** Вкладка, чью палитру несёт подложка (0 музыка … 4 настройки). */
    var tabIndex: Int = 0
        set(value) {
            if (field != value) {
                field = value
                refreshPalette()
            }
        }

    private val paint = Paint()
    private var palette: IntArray = CosmicAuroraHeaderView.backdropPalette(0)

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun refreshPalette() {
        palette = CosmicAuroraHeaderView.backdropPalette(tabIndex)
        rebuildShader(width, height)
        invalidate()
    }

    private fun rebuildShader(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        // Build 255: глубокий тёмный фон, палитра только лёгким тоном
        // (AuraTone), без розово-голубой заливки на яркой обложке.
        // Тон берётся от среднего цвета палитры, а не от одного яркого:
        // хвост спирали в шейдере тоже смешанный, иначе на границе слоя
        // подложка розовее хвоста и видна полоса (поймано рендером 255).
        val avg = CosmicAuroraHeaderView.blendArgb(
            CosmicAuroraHeaderView.blendArgb(palette[0], palette[1], 0.5f), palette[2], 0.67f
        )
        paint.shader = LinearGradient(
            0f, 0f, 0f, h.toFloat(),
            intArrayOf(
                AuraTone.tone(avg, AuraTone.STRENGTHS[0]),
                AuraTone.tone(avg, AuraTone.STRENGTHS[1]),
                AuraTone.tone(avg, AuraTone.STRENGTHS[2]),
                AuraTone.tone(avg, AuraTone.STRENGTHS[3])
            ),
            AuraTone.STOPS,
            Shader.TileMode.CLAMP
        )
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildShader(w, h)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        CosmicAuroraHeaderView.registerBackdrop(this)
        refreshPalette()
    }

    override fun onDetachedFromWindow() {
        CosmicAuroraHeaderView.unregisterBackdrop(this)
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        if (paint.shader == null) rebuildShader(width, height)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
    }
}

/**
 * Безрамочная светящаяся радиальная аура-подложка для неоновых иконок в XML и коде.
 * Цвет свечения можно задать через `glowColor` или в XML через `android:tag="#C084FC"`.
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

    private var shaderW = -1
    private var shaderAccent = 0

    private fun ensureShader(w: Int, h: Int) {
        val c1 = AuraDesign.accent(context)
        if (w <= 0 || h <= 0 || (shaderW == w && shaderAccent == c1)) return
        shaderW = w
        shaderAccent = c1
        val c2 = AuraDesign.accent2(context)
        fillPaint.shader = LinearGradient(
            0f, 0f, w.toFloat(), h * 0.4f,
            intArrayOf(c1, ColorUtils.blendARGB(c1, c2, 0.55f), c2),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        ensureShader(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        ensureShader(width, height)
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

