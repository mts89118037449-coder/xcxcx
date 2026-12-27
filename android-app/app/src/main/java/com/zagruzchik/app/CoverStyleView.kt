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
import android.graphics.SweepGradient
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * SoundAura 15.0 — Стили оформления обложки трека в плеере.
 */
enum class CoverStyle(
    val key: String,
    val label: String,
    val rotatesDisc: Boolean,
) {
    VINYL("vinyl", "Винил", true),
    CD("cd", "CD-диск", true),
    CASSETTE("cassette", "Кассета", false),
    CLEAN("clean", "Чистая", true);

    companion object {
        private const val PREFS = "soundaura_cover_style"
        private const val KEY_STYLE = "style"

        internal fun fromKey(key: String?): CoverStyle {
            val k = key?.trim()?.lowercase() ?: return CLEAN
            return entries.firstOrNull { it.key == k } ?: CLEAN
        }

        fun current(ctx: Context): CoverStyle {
            val saved = runCatching {
                ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getString(KEY_STYLE, null)
            }.getOrNull()
            return fromKey(saved)
        }

        fun set(ctx: Context, style: CoverStyle) {
            runCatching {
                ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_STYLE, style.key)
                    .apply()
            }
        }

        fun next(style: CoverStyle): CoverStyle {
            val all = entries
            return all[(style.ordinal + 1) % all.size]
        }
    }
}

/**
 * Прозрачный некликабельный оверлей поверх обложки (`npCoverFrame`),
 * отрисовывающий выбранный стиль: винил, CD-диск, ретро-кассета или чистая обложка.
 *
 * Анимация катушек кассеты работает строго на 30 fps ([MIN_FRAME_MS] = 32 мс)
 * только при `playing && style == CASSETTE && visible` и полностью останавливается
 * в [onWindowVisibilityChanged] / [onDetachedFromWindow].
 */
class CoverStyleOverlayView @JvmOverloads constructor(
    ctx: Context,
    attrs: AttributeSet? = null,
) : View(ctx, attrs) {

    private var style: CoverStyle = CoverStyle.CLEAN
    private var playing: Boolean = false
    private var reelAngleDeg: Float = 0f
    private var lastFrameMs: Long = 0L
    private var frameScheduled: Boolean = false
    private var shadersDirty: Boolean = true
    private var cachedW: Int = 0
    private var cachedH: Int = 0

    // --- Vinyl paints ---
    private val vinylRimPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val vinylGrooveDark = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.style = Paint.Style.STROKE
        color = 0x36000000
    }
    private val vinylGrooveLight = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.style = Paint.Style.STROKE
        color = 0x1AFFFFFF
    }
    private val vinylGlossPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val vinylSpindleOuter = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.style = Paint.Style.STROKE
        color = 0xCC12121A.toInt()
    }
    private val vinylSpindleRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.style = Paint.Style.STROKE
        color = 0x99FFFFFF.toInt()
    }
    private val vinylSpindleHole = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.style = Paint.Style.FILL
        color = 0xE60B0B10.toInt()
    }

    // --- CD paints ---
    private var glint = 0f
    fun reflect(angle: Float) {
        val next = kotlin.math.sin(angle * 0.034906585).toFloat() * 8f
        if (kotlin.math.abs(glint - next) > 0.18f) { glint = next; invalidate() }
    }
    private val reflection = Paint(Paint.ANTI_ALIAS_FLAG).apply { style=Paint.Style.STROKE }
    private val cdRainbowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val cdClearRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.style = Paint.Style.STROKE
        color = 0x4DFFFFFF
    }
    private val cdMirrorRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.style = Paint.Style.STROKE
        color = 0xB8E6EEFF.toInt()
    }
    private val cdOuterBevelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.style = Paint.Style.STROKE
        color = 0x55FFFFFF
    }
    private val cdHolePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.style = Paint.Style.FILL
        color = 0xD90A0A0F.toInt()
    }

    // --- Cassette paints & geometry ---
    private val shellPath = Path()
    private val windowPath = Path()
    private val bridgePath = Path()
    private val outerRect = RectF()
    private val windowRect = RectF()
    private val labelStripRect = RectF()

    private val cassetteShellPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.style = Paint.Style.FILL
        color = 0xB8101018.toInt()
    }
    private val cassetteBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.style = Paint.Style.STROKE
        color = 0x55FFFFFF
    }
    private val cassetteWindowRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.style = Paint.Style.STROKE
        color = 0x70FFFFFF
    }
    private val cassetteBridgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.style = Paint.Style.FILL
        color = 0xCC1A1A26.toInt()
    }
    private val cassetteAccentStrip = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.style = Paint.Style.FILL
        color = 0x38FFFFFF
    }
    private val cassetteScrewPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.style = Paint.Style.FILL
        color = 0x66C8C8D8
    }
    private val reelTapePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.style = Paint.Style.STROKE
        color = 0xB012121A.toInt()
    }
    private val reelHubPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.style = Paint.Style.STROKE
        color = 0xDDE8E8F2.toInt()
    }
    private val reelSpokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = 0xCCF2F2FA.toInt()
    }
    private val reelCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.style = Paint.Style.FILL
        color = 0xE60B0B12.toInt()
    }

    private val frameRunnable = Runnable {
        frameScheduled = false
        invalidate()
    }

    init {
        isClickable = false
        isFocusable = false
    }

    fun setStyle(style: CoverStyle) {
        if (this.style == style) return
        this.style = style
        lastFrameMs = 0L
        if (shouldAnimate()) {
            scheduleNextFrame()
        } else {
            stopLoop()
        }
        invalidate()
    }

    fun setPlaying(playing: Boolean) {
        if (this.playing == playing) return
        this.playing = playing
        lastFrameMs = SystemClock.uptimeMillis()
        if (shouldAnimate()) {
            scheduleNextFrame()
        } else {
            stopLoop()
            invalidate()
        }
    }

    private fun shouldAnimate(): Boolean =
        playing && style == CoverStyle.CASSETTE && isAttachedToWindow && isShown && windowVisibility == VISIBLE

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
        if (shouldAnimate()) scheduleNextFrame()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        lastFrameMs = 0L
        if (visibility == VISIBLE) {
            if (shouldAnimate()) scheduleNextFrame() else invalidate()
        } else {
            stopLoop()
        }
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        lastFrameMs = 0L
        if (isVisible) {
            if (shouldAnimate()) scheduleNextFrame() else invalidate()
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
        if (!frameScheduled && shouldAnimate()) {
            frameScheduled = true
            postDelayed(frameRunnable, MIN_FRAME_MS)
        }
    }

    private fun rebuildGeometryAndShaders(w: Float, h: Float) {
        shadersDirty = false
        val cx = w * 0.5f
        val cy = h * 0.5f
        val radius = (min(w, h) * 0.5f).coerceAtLeast(1f)
        val dp = resources.displayMetrics.density

        // Vinyl shaders
        vinylRimPaint.shader = RadialGradient(
            cx, cy, radius,
            intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, 0x4A000000, 0x99000000.toInt()),
            floatArrayOf(0f, 0.72f, 0.90f, 1f),
            Shader.TileMode.CLAMP,
        )
        vinylGlossPaint.shader = LinearGradient(
            0f, 0f, w, h,
            intArrayOf(
                Color.TRANSPARENT,
                0x24FFFFFF,
                0x08FFFFFF,
                Color.TRANSPARENT,
                0x1EFFFFFF,
                Color.TRANSPARENT,
            ),
            floatArrayOf(0f, 0.28f, 0.42f, 0.55f, 0.72f, 1f),
            Shader.TileMode.CLAMP,
        )
        vinylGrooveDark.strokeWidth = dp * 0.8f
        vinylGrooveLight.strokeWidth = dp * 0.6f
        vinylSpindleOuter.strokeWidth = dp * 3.0f
        vinylSpindleRing.strokeWidth = dp * 1.2f

        // CD holographic sweep sheen
        cdRainbowPaint.shader = SweepGradient(
            cx, cy,
            intArrayOf(
                // build 257: блик нейтрально-белый. Радужная голография
                // (розовый/жёлтый/голубой) красила восприятие анимации —
                // цвета спирали должны быть только из исходной обложки.
                0x00FFFFFF,
                0x18FFFFFF,
                0x4DFFFFFF,
                0x14FFFFFF,
                0x0AFFFFFF,
                0x00FFFFFF,
                0x16FFFFFF,
                0x40FFFFFF,
                0x12FFFFFF,
                0x0AFFFFFF,
                0x00FFFFFF,
            ),
            floatArrayOf(0f, 0.125f, 0.16f, 0.195f, 0.32f, 0.46f, 0.625f, 0.66f, 0.695f, 0.88f, 1f),
        )
        cdClearRingPaint.strokeWidth = radius * 0.12f
        cdMirrorRimPaint.strokeWidth = dp * 0.85f
        cdOuterBevelPaint.strokeWidth = dp * 1.5f

        // Cassette geometry (outer frame with a central clear window via EVEN_ODD fill)
        val pad = dp * 2f
        val corner = min(w, h) * 0.075f
        outerRect.set(pad, pad, w - pad, h - pad)
        windowRect.set(
            w * 0.14f,
            h * 0.27f,
            w * 0.86f,
            h * 0.68f,
        )
        val winCorner = min(w, h) * 0.055f

        shellPath.reset()
        shellPath.fillType = Path.FillType.EVEN_ODD
        shellPath.addRoundRect(outerRect, corner, corner, Path.Direction.CW)
        shellPath.addRoundRect(windowRect, winCorner, winCorner, Path.Direction.CW)

        windowPath.reset()
        windowPath.addRoundRect(windowRect, winCorner, winCorner, Path.Direction.CW)

        // Bottom trapezoid capstan bridge
        bridgePath.reset()
        bridgePath.moveTo(w * 0.22f, h - pad)
        bridgePath.lineTo(w * 0.27f, h * 0.80f)
        bridgePath.lineTo(w * 0.73f, h * 0.80f)
        bridgePath.lineTo(w * 0.78f, h - pad)
        bridgePath.close()

        labelStripRect.set(w * 0.14f, h * 0.11f, w * 0.86f, h * 0.18f)

        cassetteBorderPaint.strokeWidth = dp * 1.2f
        cassetteWindowRimPaint.strokeWidth = dp * 1.2f
        reelTapePaint.strokeWidth = radius * 0.09f
        reelHubPaint.strokeWidth = dp * 2.0f
        reelSpokePaint.strokeWidth = dp * 1.8f
    }

    override fun onDraw(canvas: Canvas) {
        if (style == CoverStyle.CLEAN) return
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f || !isShown || windowVisibility != VISIBLE) return

        if (shadersDirty) rebuildGeometryAndShaders(w, h)

        when (style) {
            CoverStyle.VINYL -> drawVinyl(canvas, w, h)
            CoverStyle.CD -> drawCd(canvas, w, h)
            CoverStyle.CASSETTE -> drawCassette(canvas, w, h)
            CoverStyle.CLEAN -> Unit
        }
    }

    private fun drawVinyl(canvas: Canvas, w: Float, h: Float) {
        val cx = w * 0.5f
        val cy = h * 0.5f
        val radius = min(w, h) * 0.5f

        // Outer vinyl rim vignette
        canvas.drawCircle(cx, cy, radius, vinylRimPaint)

        // Concentric micro-grooves
        val startR = radius * 0.40f
        val endR = radius * 0.94f
        val rings = 14
        val step = (endR - startR) / rings
        for (i in 0..rings) {
            val r = startR + i * step
            canvas.drawCircle(cx, cy, r, if (i % 2 == 0) vinylGrooveDark else vinylGrooveLight)
        }

        // Diagonal gloss highlight clipped to disc
        canvas.drawCircle(cx, cy, radius, vinylGlossPaint)

        // Center spindle ring & hole
        val spindleR = radius * 0.11f
        canvas.drawCircle(cx, cy, spindleR * 1.45f, vinylSpindleOuter)
        canvas.drawCircle(cx, cy, spindleR, vinylSpindleRing)
        canvas.drawCircle(cx, cy, spindleR * 0.56f, vinylSpindleHole)
    }

    private fun drawCd(canvas: Canvas, w: Float, h: Float) {
        val cx = w * 0.5f
        val cy = h * 0.5f
        val radius = min(w, h) * 0.5f

        // build 257: блик диска не влияет на цвет анимации. Палитра
        // спирали берётся только из исходной обложки (Images.auroraPalette
        // по исходному bitmap, не по отрисованному диску). Сам блик
        // нейтральный и слабый; сильнее — только если гамма обложки
        // совсем плохая (нет насыщенных цветов), тогда диску нужен свет.
        val paletteSat = CosmicAuroraHeaderView.sharedCoverColors?.maxOfOrNull { c ->
            val r = (c ushr 16) and 0xFF; val g = (c ushr 8) and 0xFF; val b = c and 0xFF
            val mx = maxOf(r, g, b); if (mx == 0) 0f else (mx - minOf(r, g, b)).toFloat() / mx
        } ?: 0f
        cdRainbowPaint.alpha = if (paletteSat < 0.25f) 255 else 90
        canvas.save()
        canvas.rotate(glint, cx, cy)
        canvas.drawCircle(cx, cy, radius * 0.98f, cdRainbowPaint)
        canvas.restore()
        // Outer specular bevel
        canvas.drawCircle(cx, cy, radius - cdOuterBevelPaint.strokeWidth, cdOuterBevelPaint)

        // Translucent polycarbonate center ring
        val clearRingR = radius * 0.25f
        canvas.drawCircle(cx, cy, clearRingR, cdClearRingPaint)

        // Inner mirror rim + center hole
        canvas.drawCircle(cx, cy, radius * 0.292f, cdMirrorRimPaint)
        canvas.drawCircle(cx, cy, radius * 0.965f, cdMirrorRimPaint)
        canvas.drawCircle(cx, cy, radius * 0.16f, cdMirrorRimPaint)
        canvas.drawCircle(cx, cy, radius * 0.12f, cdHolePaint)
    }

    private fun drawCassette(canvas: Canvas, w: Float, h: Float) {
        val now = SystemClock.uptimeMillis()
        if (playing) {
            val dt = if (lastFrameMs == 0L) 0.032f else minOf(80L, now - lastFrameMs) / 1000f
            lastFrameMs = now
            reelAngleDeg = (reelAngleDeg + dt * REEL_DEG_PER_SEC) % 360f
        } else {
            lastFrameMs = 0L
        }

        val dp = resources.displayMetrics.density
        val corner = min(w, h) * 0.075f

        // Dark translucent retro shell with central window cutout
        canvas.drawPath(shellPath, cassetteShellPaint)
        canvas.drawRoundRect(outerRect, corner, corner, cassetteBorderPaint)
        canvas.drawPath(windowPath, cassetteWindowRimPaint)

        // Top subtle label strip
        canvas.drawRoundRect(labelStripRect, dp * 4f, dp * 4f, cassetteAccentStrip)

        // Bottom trapezoid bridge
        canvas.drawPath(bridgePath, cassetteBridgePaint)

        // Corner screws
        val screwR = dp * 2.4f
        val screwInset = dp * 11f
        canvas.drawCircle(screwInset, screwInset, screwR, cassetteScrewPaint)
        canvas.drawCircle(w - screwInset, screwInset, screwR, cassetteScrewPaint)
        canvas.drawCircle(screwInset, h - screwInset, screwR, cassetteScrewPaint)
        canvas.drawCircle(w - screwInset, h - screwInset, screwR, cassetteScrewPaint)

        // Two rotating spoked tape reels inside the window
        val reelY = (windowRect.top + windowRect.bottom) * 0.5f
        val leftReelX = w * 0.33f
        val rightReelX = w * 0.67f
        val reelRadius = min(windowRect.width() * 0.16f, windowRect.height() * 0.36f)

        drawReel(canvas, leftReelX, reelY, reelRadius, reelAngleDeg)
        drawReel(canvas, rightReelX, reelY, reelRadius, reelAngleDeg * 1.15f + 22f)

        if (shouldAnimate()) {
            scheduleNextFrame()
        }
    }

    private fun drawReel(canvas: Canvas, cx: Float, cy: Float, r: Float, angleDeg: Float) {
        // Outer tape spool ring
        canvas.drawCircle(cx, cy, r * 1.16f, reelTapePaint)
        // Hub ring
        canvas.drawCircle(cx, cy, r * 0.74f, reelHubPaint)
        // 6 rotating spokes
        val spokes = 6
        val innerR = r * 0.34f
        val outerR = r * 0.70f
        for (i in 0 until spokes) {
            val rad = Math.toRadians((angleDeg + i * (360f / spokes)).toDouble())
            val cosA = cos(rad).toFloat()
            val sinA = sin(rad).toFloat()
            canvas.drawLine(
                cx + innerR * cosA,
                cy + innerR * sinA,
                cx + outerR * cosA,
                cy + outerR * sinA,
                reelSpokePaint,
            )
        }
        // Center drive hole
        canvas.drawCircle(cx, cy, r * 0.30f, reelCorePaint)
    }

    companion object {
        private const val MIN_FRAME_MS = 32L
        private const val REEL_DEG_PER_SEC = 72f
    }
}
