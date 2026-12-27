package com.zagruzchik.app

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.transition.TransitionManager
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.imageview.ShapeableImageView
import com.google.android.material.shape.ShapeAppearanceModel
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** Элемент быстрой сетки 2×2 на главном экране (Spotify / Apple Music style). */
data class QuickTile(
    val title: String,
    val subtitle: String,
    val coverUrl: String?,
    val accentColor: Int,
    val coverTracks: List<Track> = emptyList(),
    val onClick: () -> Unit,
)

/**
 * Фирменный живой неоновый фон «Моя аура» (SoundAura):
 * глубокий космический космос (#0B0915), 4 многослойных морфирующих облака неонового дыма
 * (глубокий фиолет #6D28D9, мистический индиго #4338CA, неоновая маджента #C026D3,
 * светящаяся лаванда #C084FC), 2 текучие шёлковые неоновые ленты-потоки и 10 парящих искр.
 * Рисуется напрямую на Canvas при 30 fps без битмапов и без фоновой нагрузки на батарею.
 */
class AuraRingBannerView(ctx: Context) : View(ctx) {

    private data class SmokeLobeSpec(
        val anchorX: Float,
        val anchorY: Float,
        val radiusScale: Float,
        val driftX: Float,
        val driftY: Float,
        val freqX: Float,
        val freqY: Float,
        val phaseX: Float,
        val phaseY: Float,
        val rotSpeed: Float,
        val stretchX: Float,
        val stretchY: Float,
        val seed: Int,
        val colors: IntArray,
        val stops: FloatArray,
    )

    private data class AuraMoteSpec(
        val baseX: Float,
        val baseY: Float,
        val speedY: Float,
        val swayAmp: Float,
        val swayFreq: Float,
        val radiusDp: Float,
        val phase: Float,
        val color: Int,
    )

    private val density = ctx.resources.displayMetrics.density

    private val basePaint = Paint().apply {
        style = Paint.Style.FILL
        color = COSMIC_BASE
    }
    private val ambientWashPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val leftScrimPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val lobeSpecs = arrayOf(
        // 1. Deep violet primary spirit cloud
        SmokeLobeSpec(
            anchorX = 0.72f,
            anchorY = 0.48f,
            radiusScale = 0.74f,
            driftX = 0.055f,
            driftY = 0.085f,
            freqX = 0.48f,
            freqY = 0.37f,
            phaseX = 0.2f,
            phaseY = 1.1f,
            rotSpeed = 0.18f,
            stretchX = 1.24f,
            stretchY = 0.88f,
            seed = 0,
            colors = intArrayOf(0xB86D28D9.toInt(), 0x6E6D28D9, 0x246D28D9, 0x000B0915),
            stops = floatArrayOf(0f, 0.42f, 0.74f, 1f),
        ),
        // 2. Mystical indigo outer veil
        SmokeLobeSpec(
            anchorX = 0.86f,
            anchorY = 0.66f,
            radiusScale = 0.68f,
            driftX = 0.060f,
            driftY = 0.075f,
            freqX = 0.34f,
            freqY = 0.52f,
            phaseX = 2.1f,
            phaseY = 0.4f,
            rotSpeed = -0.14f,
            stretchX = 1.18f,
            stretchY = 0.94f,
            seed = 1,
            colors = intArrayOf(0xA64338CA.toInt(), 0x5C4338CA, 0x1E4338CA, 0x000B0915),
            stops = floatArrayOf(0f, 0.45f, 0.76f, 1f),
        ),
        // 3. Neon magenta flowing spirit heart
        SmokeLobeSpec(
            anchorX = 0.79f,
            anchorY = 0.36f,
            radiusScale = 0.56f,
            driftX = 0.070f,
            driftY = 0.095f,
            freqX = 0.56f,
            freqY = 0.44f,
            phaseX = 3.6f,
            phaseY = 2.4f,
            rotSpeed = 0.24f,
            stretchX = 1.16f,
            stretchY = 0.84f,
            seed = 2,
            colors = intArrayOf(0xB0C026D3.toInt(), 0x62C026D3, 0x1CC026D3, 0x000B0915),
            stops = floatArrayOf(0f, 0.40f, 0.74f, 1f),
        ),
        // 4. Luminous lavender ethereal crest
        SmokeLobeSpec(
            anchorX = 0.66f,
            anchorY = 0.58f,
            radiusScale = 0.46f,
            driftX = 0.065f,
            driftY = 0.090f,
            freqX = 0.62f,
            freqY = 0.49f,
            phaseX = 4.8f,
            phaseY = 3.9f,
            rotSpeed = -0.22f,
            stretchX = 1.22f,
            stretchY = 0.80f,
            seed = 3,
            colors = intArrayOf(0x9EC084FC.toInt(), 0x52C084FC, 0x18C084FC, 0x000B0915),
            stops = floatArrayOf(0f, 0.38f, 0.72f, 1f),
        ),
    )

    private val lobePaints = Array(lobeSpecs.size) { Paint(Paint.ANTI_ALIAS_FLAG) }
    private val lobeRadii = FloatArray(lobeSpecs.size)
    private val lobePath = Path()
    private val lobePx = FloatArray(LOBE_POINTS)
    private val lobePy = FloatArray(LOBE_POINTS)

    // 2 ethereal flowing neon smoke ribbons / wisps (wide soft glow + mid veil + crisp lavender core)
    private val wispPathA = Path()
    private val wispPathB = Path()
    private val wispGlowPaintA = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 20f * density
    }
    private val wispMidPaintA = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 7.5f * density
    }
    private val wispCorePaintA = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 2.0f * density
    }
    private val wispGlowPaintB = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 16f * density
    }
    private val wispMidPaintB = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 6.0f * density
    }
    private val wispCorePaintB = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 1.6f * density
    }

    // 10 soft floating aura motes / sparks
    private val motes = arrayOf(
        AuraMoteSpec(0.54f, 0.24f, 0.055f, 0.022f, 0.9f, 2.2f, 0.3f, 0xFFC084FC.toInt()),
        AuraMoteSpec(0.61f, 0.72f, 0.048f, 0.028f, 0.7f, 1.8f, 1.4f, 0xFFF3E8FF.toInt()),
        AuraMoteSpec(0.67f, 0.42f, 0.062f, 0.018f, 1.1f, 2.5f, 2.6f, 0xFFE879F9.toInt()),
        AuraMoteSpec(0.73f, 0.85f, 0.052f, 0.025f, 0.8f, 1.6f, 3.8f, 0xFFC084FC.toInt()),
        AuraMoteSpec(0.78f, 0.19f, 0.045f, 0.020f, 1.0f, 2.1f, 4.9f, 0xFFFFFFFF.toInt()),
        AuraMoteSpec(0.83f, 0.56f, 0.066f, 0.030f, 0.6f, 2.8f, 0.9f, 0xFFF0ABFC.toInt()),
        AuraMoteSpec(0.88f, 0.34f, 0.050f, 0.019f, 1.2f, 1.7f, 2.1f, 0xFFA78BFA.toInt()),
        AuraMoteSpec(0.92f, 0.76f, 0.058f, 0.024f, 0.85f, 2.3f, 3.3f, 0xFFF3E8FF.toInt()),
        AuraMoteSpec(0.64f, 0.14f, 0.042f, 0.026f, 0.75f, 1.5f, 5.2f, 0xFFC084FC.toInt()),
        AuraMoteSpec(0.81f, 0.68f, 0.060f, 0.021f, 1.05f, 2.0f, 1.8f, 0xFFE879F9.toInt()),
    )
    private val moteHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val moteCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    private var animPhase = 0f
    private var animRunning = false
    private var lastFrameMs = 0L
    private val visibleRect = android.graphics.Rect()
    private var ecoCached = false
    private var ecoCheckedAtMs = 0L

    private val frameTick = object : Runnable {
        override fun run() {
            if (!animRunning || !isAttachedToWindow || windowVisibility != VISIBLE || !isShown || !hasWindowFocus()) {
                animRunning = false
                return
            }
            val onScreen = getLocalVisibleRect(visibleRect) && visibleRect.height() > 0
            if (!onScreen) {
                lastFrameMs = 0L
                postDelayed(this, 250L)
                return
            }
            val now = android.os.SystemClock.uptimeMillis()
            if (ecoCheckedAtMs == 0L || now - ecoCheckedAtMs >= 3_000L) {
                ecoCheckedAtMs = now
                ecoCached = runCatching { BatteryEcoMode.isEcoActive(context) }.getOrDefault(false)
            }
            val dt = if (lastFrameMs == 0L) 0.033f else ((now - lastFrameMs).coerceIn(1L, 80L) / 1000f)
            lastFrameMs = now
            animPhase = (animPhase + dt * 0.95f) % (2f * PI.toFloat() * 1000f)
            invalidate()
            postDelayed(this, if (ecoCached) 50L else 33L)
        }
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun syncAnim() {
        val shouldRun = isAttachedToWindow && windowVisibility == VISIBLE && isShown && hasWindowFocus()
        if (shouldRun && !animRunning) {
            animRunning = true
            lastFrameMs = android.os.SystemClock.uptimeMillis()
            removeCallbacks(frameTick)
            post(frameTick)
        } else if (!shouldRun && animRunning) {
            animRunning = false
            removeCallbacks(frameTick)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncAnim()
    }

    override fun onDetachedFromWindow() {
        animRunning = false
        removeCallbacks(frameTick)
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        syncAnim()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        syncAnim()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        syncAnim()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        syncAnim()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return

        val wf = w.toFloat()
        val hf = h.toFloat()
        val minDim = min(wf, hf)

        // Subtle deep-violet atmospheric backdrop wash centered on the right half
        ambientWashPaint.shader = RadialGradient(
            wf * 0.78f,
            hf * 0.50f,
            wf * 0.72f,
            intArrayOf(0x526D28D9, 0x264338CA, 0x000B0915),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP,
        )

        // Pre-build RadialGradient shaders for each of the 4 morphing smoke lobes centered at (0, 0)
        for (i in lobeSpecs.indices) {
            val spec = lobeSpecs[i]
            val r = minDim * spec.radiusScale
            lobeRadii[i] = r
            lobePaints[i].shader = RadialGradient(
                0f,
                0f,
                (r * 1.38f).coerceAtLeast(1f),
                spec.colors,
                spec.stops,
                Shader.TileMode.CLAMP,
            )
        }

        // Pre-build ribbon gradients fading smoothly at both ends
        wispGlowPaintA.shader = LinearGradient(
            wf * 0.30f,
            0f,
            wf * 1.02f,
            hf,
            intArrayOf(0x006D28D9, 0x3C6D28D9, 0x4CC026D3, 0x38C084FC, 0x004338CA),
            floatArrayOf(0f, 0.26f, 0.54f, 0.80f, 1f),
            Shader.TileMode.CLAMP,
        )
        wispMidPaintA.shader = LinearGradient(
            wf * 0.30f,
            0f,
            wf * 1.02f,
            hf,
            intArrayOf(0x00C084FC, 0x62C026D3, 0x86C084FC.toInt(), 0x566D28D9, 0x000B0915),
            floatArrayOf(0f, 0.28f, 0.58f, 0.84f, 1f),
            Shader.TileMode.CLAMP,
        )
        wispCorePaintA.shader = LinearGradient(
            wf * 0.34f,
            0f,
            wf * 1.00f,
            hf,
            intArrayOf(0x00F3E8FF, 0x88E9D5FF.toInt(), 0xDCF5E1FF.toInt(), 0x70C084FC, 0x00C084FC),
            floatArrayOf(0f, 0.32f, 0.58f, 0.82f, 1f),
            Shader.TileMode.CLAMP,
        )

        wispGlowPaintB.shader = LinearGradient(
            wf * 0.36f,
            hf,
            wf * 1.04f,
            0f,
            intArrayOf(0x004338CA, 0x384338CA, 0x46C026D3, 0x30C084FC, 0x006D28D9),
            floatArrayOf(0f, 0.25f, 0.55f, 0.82f, 1f),
            Shader.TileMode.CLAMP,
        )
        wispMidPaintB.shader = LinearGradient(
            wf * 0.36f,
            hf,
            wf * 1.04f,
            0f,
            intArrayOf(0x006D28D9, 0x564338CA, 0x76C084FC, 0x4EC026D3, 0x000B0915),
            floatArrayOf(0f, 0.28f, 0.56f, 0.84f, 1f),
            Shader.TileMode.CLAMP,
        )
        wispCorePaintB.shader = LinearGradient(
            wf * 0.40f,
            hf,
            wf * 1.02f,
            0f,
            intArrayOf(0x00C084FC, 0x78C084FC, 0xC8F3E8FF.toInt(), 0x62E879F9, 0x00C084FC),
            floatArrayOf(0f, 0.30f, 0.58f, 0.82f, 1f),
            Shader.TileMode.CLAMP,
        )

        // Left readability scrim so «Моя аура» and buttons have crisp contrast
        leftScrimPaint.shader = LinearGradient(
            0f,
            0f,
            wf * 0.60f,
            0f,
            intArrayOf(0xEC0B0915.toInt(), 0xA80B0915.toInt(), 0x000B0915),
            floatArrayOf(0f, 0.56f, 1f),
            Shader.TileMode.CLAMP,
        )
    }

    private fun buildOrganicLobePath(
        radius: Float,
        phase: Float,
        rotAngle: Float,
        stretchX: Float,
        stretchY: Float,
        seed: Int,
    ) {
        val n = LOBE_POINTS
        val step = (2f * PI.toFloat()) / n
        val breath = 1f + 0.08f * sin(phase * 0.85f + seed * 1.4f)
        val dynStretchX = stretchX + 0.14f * sin(phase * 0.63f + seed * 1.9f)
        val dynStretchY = stretchY + 0.14f * cos(phase * 0.57f + seed * 1.1f)
        val cosR = cos(rotAngle)
        val sinR = sin(rotAngle)

        for (i in 0 until n) {
            val theta = i * step
            val r = radius * breath * sampleOrganicRadius(theta, phase, seed)
            val lx = cos(theta) * r * dynStretchX
            val ly = sin(theta) * r * dynStretchY
            lobePx[i] = lx * cosR - ly * sinR
            lobePy[i] = lx * sinR + ly * cosR
        }

        // Convert closed anchor loop into C1-smooth Catmull-Rom cubic Beziers
        lobePath.rewind()
        lobePath.moveTo(lobePx[0], lobePy[0])
        for (i in 0 until n) {
            val pPrev = (i - 1 + n) % n
            val pCur = i
            val pNext = (i + 1) % n
            val pNext2 = (i + 2) % n

            val c1x = lobePx[pCur] + (lobePx[pNext] - lobePx[pPrev]) / 6f
            val c1y = lobePy[pCur] + (lobePy[pNext] - lobePy[pPrev]) / 6f
            val c2x = lobePx[pNext] - (lobePx[pNext2] - lobePx[pCur]) / 6f
            val c2y = lobePy[pNext] - (lobePy[pNext2] - lobePy[pCur]) / 6f

            lobePath.cubicTo(c1x, c1y, c2x, c2y, lobePx[pNext], lobePy[pNext])
        }
        lobePath.close()
    }

    private fun drawFlowingWisps(canvas: Canvas, w: Float, h: Float, t: Float) {
        // Wisp A: sweeping S-curve rising from lower-center through the right spirit core
        wispPathA.rewind()
        val aStartX = w * 0.32f
        val aStartY = h * (0.86f + 0.08f * sin(t * 0.72f))
        val aC1x = w * (0.50f + 0.05f * cos(t * 0.58f))
        val aC1y = h * (0.30f + 0.16f * sin(t * 0.92f + 0.8f))
        val aC2x = w * (0.72f + 0.06f * sin(t * 0.64f + 1.5f))
        val aC2y = h * (0.78f + 0.15f * cos(t * 0.84f + 0.4f))
        val aEndX = w * 1.04f
        val aEndY = h * (0.24f + 0.12f * sin(t * 0.68f + 2.3f))
        wispPathA.moveTo(aStartX, aStartY)
        wispPathA.cubicTo(aC1x, aC1y, aC2x, aC2y, aEndX, aEndY)

        val pulseA = (210 + 45 * sin(t * 1.15f)).toInt().coerceIn(150, 255)
        wispGlowPaintA.alpha = pulseA
        wispMidPaintA.alpha = pulseA
        wispCorePaintA.alpha = pulseA
        canvas.drawPath(wispPathA, wispGlowPaintA)
        canvas.drawPath(wispPathA, wispMidPaintA)
        canvas.drawPath(wispPathA, wispCorePaintA)

        // Wisp B: counter-flowing silk ribbon weaving through the upper-right crest
        wispPathB.rewind()
        val bStartX = w * 0.38f
        val bStartY = h * (0.20f + 0.10f * cos(t * 0.66f + 1.1f))
        val bC1x = w * (0.58f + 0.06f * sin(t * 0.54f + 2.0f))
        val bC1y = h * (0.74f + 0.14f * cos(t * 0.88f + 1.7f))
        val bC2x = w * (0.80f + 0.05f * cos(t * 0.70f + 0.6f))
        val bC2y = h * (0.22f + 0.16f * sin(t * 0.96f + 2.8f))
        val bEndX = w * 1.05f
        val bEndY = h * (0.72f + 0.11f * cos(t * 0.62f + 3.4f))
        wispPathB.moveTo(bStartX, bStartY)
        wispPathB.cubicTo(bC1x, bC1y, bC2x, bC2y, bEndX, bEndY)

        val pulseB = (195 + 50 * cos(t * 1.02f + 0.9f)).toInt().coerceIn(140, 255)
        wispGlowPaintB.alpha = pulseB
        wispMidPaintB.alpha = pulseB
        wispCorePaintB.alpha = pulseB
        canvas.drawPath(wispPathB, wispGlowPaintB)
        canvas.drawPath(wispPathB, wispMidPaintB)
        canvas.drawPath(wispPathB, wispCorePaintB)
    }

    private fun drawAuraMotes(canvas: Canvas, w: Float, h: Float, t: Float) {
        for (m in motes) {
            // Smooth upward wrap in [0..1)
            val rawY = (m.baseY - t * m.speedY) % 1f
            val normY = if (rawY < 0f) rawY + 1f else rawY
            val mx = w * (m.baseX + m.swayAmp * sin(t * m.swayFreq + m.phase))
            val my = h * normY

            // Fade smoothly near top/bottom edges + gentle twinkle
            val edgeFade = (min(normY, 1f - normY) * 5.5f).coerceIn(0f, 1f)
            val twinkle = 0.42f + 0.58f * (0.5f + 0.5f * sin(t * 1.85f + m.phase * 2.1f))
            val alpha = edgeFade * twinkle
            if (alpha <= 0.04f) continue

            val coreR = m.radiusDp * density * (0.85f + 0.25f * twinkle)
            val rgb = m.color and 0x00FFFFFF

            moteHaloPaint.color = (((alpha * 72f).toInt().coerceIn(0, 255)) shl 24) or rgb
            canvas.drawCircle(mx, my, coreR * 3.1f, moteHaloPaint)

            moteCorePaint.color = (((alpha * 235f).toInt().coerceIn(0, 255)) shl 24) or rgb
            canvas.drawCircle(mx, my, coreR, moteCorePaint)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val t = animPhase

        // 1. Deep cosmic base + subtle atmospheric violet wash
        canvas.drawRect(0f, 0f, w, h, basePaint)
        canvas.drawRect(0f, 0f, w, h, ambientWashPaint)

        // 2. 4 layered morphing neon smoke clouds / spirit lobes
        for (i in lobeSpecs.indices) {
            val spec = lobeSpecs[i]
            val r = lobeRadii[i]
            if (r <= 0f) continue

            val cx = w * (spec.anchorX + spec.driftX * sin(t * spec.freqX + spec.phaseX))
            val cy = h * (spec.anchorY + spec.driftY * cos(t * spec.freqY + spec.phaseY))
            val rot = t * spec.rotSpeed + spec.seed * 0.8f

            buildOrganicLobePath(
                radius = r,
                phase = t,
                rotAngle = rot,
                stretchX = spec.stretchX,
                stretchY = spec.stretchY,
                seed = spec.seed,
            )

            canvas.save()
            canvas.translate(cx, cy)
            canvas.drawPath(lobePath, lobePaints[i])
            canvas.restore()
        }

        // 3. 2 ethereal flowing neon smoke ribbons / wisps
        drawFlowingWisps(canvas, w, h, t)

        // 4. 10 soft floating aura motes / sparks
        drawAuraMotes(canvas, w, h, t)

        // 5. Left readability scrim for «Моя аура» title and action pills
        canvas.drawRect(0f, 0f, w * 0.60f, h, leftScrimPaint)
    }

    companion object {
        private const val COSMIC_BASE = 0xFF0B0915.toInt()
        private const val LOBE_POINTS = 10

        internal const val BAR_COUNT = 48

        internal fun computeRingBarHeights(count: Int = BAR_COUNT): FloatArray = FloatArray(count) { i ->
            val t = i.toDouble() / count.coerceAtLeast(1) * 2.0 * PI
            val raw = 0.50 +
                0.26 * sin(t * 3.0 + 0.4) +
                0.15 * cos(t * 7.0 - 0.8) +
                0.09 * sin(t * 11.0 + 1.3)
            raw.toFloat().coerceIn(0.12f, 1.0f)
        }

        /** Чистая JVM-тестируемая многочастотная деформация контура облака ауры. */
        internal fun sampleOrganicRadius(angleRad: Float, phase: Float, seed: Int): Float {
            val s = seed * 1.37f
            val raw = 1.0f +
                0.20f * sin(2f * angleRad + phase * 1.15f + s) +
                0.14f * cos(3f * angleRad - phase * 0.88f + s * 1.7f) +
                0.08f * sin(5f * angleRad + phase * 1.42f - s * 0.9f)
            return raw.coerceIn(0.58f, 1.45f)
        }
    }
}

/** Главная SoundAura: 2×2 быстрый доступ, «Моя аура», вертикальные раскрывающиеся списки и миксы. */
object HomeViews {

    private fun font(a: Activity, resId: Int) =
        androidx.core.content.res.ResourcesCompat.getFont(a, resId)

    private fun text(a: Activity, s: String, sizeSp: Float, bold: Boolean, color: Int) = TextView(a).apply {
        text = s
        textSize = sizeSp
        setTextColor(color)
        includeFontPadding = false
        typeface = font(a, if (bold) R.font.onest_semibold else R.font.onest_medium)
    }

    private fun regularText(a: Activity, s: String, sizeSp: Float, color: Int) = TextView(a).apply {
        text = s
        textSize = sizeSp
        setTextColor(color)
        includeFontPadding = false
        typeface = font(a, R.font.onest_regular)
    }

    private fun boldText(a: Activity, s: String, sizeSp: Float, color: Int) = TextView(a).apply {
        text = s
        textSize = sizeSp
        setTextColor(color)
        includeFontPadding = false
        typeface = font(a, R.font.onest_bold)
    }

    private fun applyRippleForeground(a: Activity, view: View) {
        runCatching {
            val tv = TypedValue()
            if (a.theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true) && tv.resourceId != 0) {
                view.foreground = a.getDrawable(tv.resourceId)
            }
        }
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        (alpha.coerceIn(0, 255) shl 24) or (color and 0x00FFFFFF)

    private fun darken(color: Int, factor: Float): Int {
        val r = (Color.red(color) * factor).toInt().coerceIn(0, 255)
        val g = (Color.green(color) * factor).toInt().coerceIn(0, 255)
        val b = (Color.blue(color) * factor).toInt().coerceIn(0, 255)
        return Color.argb(255, r, g, b)
    }

    /** Чистая JVM-тестируемая подпись для плитки быстрого доступа («12 треков» или [fallback]). */
    internal fun formatQuickSubtitle(count: Int, fallback: String): String {
        if (count <= 0) return fallback
        val mod100 = count % 100
        val mod10 = count % 10
        val word = when {
            mod100 in 11..14 -> "треков"
            mod10 == 1 -> "трек"
            mod10 in 2..4 -> "трека"
            else -> "треков"
        }
        return "$count $word"
    }

    /** Чистая JVM-тестируемая подпись для кнопки раскрытия списка. */
    internal fun formatListExpandLabel(expandWord: String, remainingCount: Int, expanded: Boolean): String =
        if (expanded) "Свернуть ↑" else "$expandWord (ещё $remainingCount) ↓"

    /** Чистая JVM-тестируемая подпись для кнопки раскрытия сетки. */
    internal fun formatGridExpandLabel(expandWord: String, totalCount: Int, expanded: Boolean): String =
        if (expanded) "Свернуть ↑" else "$expandWord ($totalCount) ↓"

    /** Горизонтальная полка с мягким затуханием краёв (сохранена для обратной совместимости). */
    fun shelf(a: Activity): Pair<HorizontalScrollView, LinearLayout> {
        val scroll = HorizontalScrollView(a).apply {
            isHorizontalScrollBarEnabled = false
            isHorizontalFadingEdgeEnabled = true
            setFadingEdgeLength(a.dp(32))
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val inner = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        scroll.addView(inner)
        return scroll to inner
    }

    private fun buildExpandPill(a: Activity, initialLabel: String, onClick: (TextView) -> Unit): TextView {
        return text(a, initialLabel, 13.5f, true, AuraDesign.TEXT_PRIMARY).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = a.dp(Ui.RADIUS_M).toFloat()
                setColor(0x14FFFFFF)
                setStroke(a.dp(1), 0x22FFFFFF)
            }
            clipToOutline = true
            isClickable = true
            isFocusable = true
            applyRippleForeground(a, this)
            setPadding(a.dp(14), a.dp(10), a.dp(14), a.dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                a.dp(44),
            ).apply {
                topMargin = a.dp(8)
            }
            setOnClickListener { onClick(this) }
        }
    }

    /**
     * Вертикальный раскрывающийся список без горизонтальной прокрутки:
     * сразу показывает [initialCount] элементов, а остальные плавно раскрывает по нажатию стеклянной кнопки.
     */
    fun expandableList(
        a: Activity,
        initialCount: Int,
        items: List<View>,
        expandWord: String = "Показать ещё",
    ): LinearLayout {
        val container = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        if (items.isEmpty()) return container

        val visibleCount = initialCount.coerceAtLeast(1)
        items.take(visibleCount).forEach { container.addView(it) }

        val remaining = items.drop(visibleCount)
        if (remaining.isNotEmpty()) {
            val extra = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                visibility = View.GONE
            }
            remaining.forEach { extra.addView(it) }
            container.addView(
                extra,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
            var expanded = false
            val toggleBtn = buildExpandPill(
                a,
                formatListExpandLabel(expandWord, remaining.size, expanded = false),
            ) { btn ->
                expanded = !expanded
                runCatching { TransitionManager.beginDelayedTransition(container) }
                extra.visibility = if (expanded) View.VISIBLE else View.GONE
                btn.text = formatListExpandLabel(expandWord, remaining.size, expanded)
            }
            container.addView(toggleBtn)
        }
        return container
    }

    internal const val ARTIST_AVATAR_DP = 68
    internal const val GRID_COL_GAP_DP = 8

    /**
     * Карточка исполнителя для сетки на Главной:
     * аватар 68dp той же формы, что обложки (скругление 16dp, без блика), без обрезки и наложения.
     */
    fun artistCard(
        a: Activity,
        name: String,
        pictureUrl: String? = null,
        onClick: () -> Unit,
    ): View {
        val density = a.resources.displayMetrics.density
        val avatarPx = a.dp(ARTIST_AVATAR_DP)
        val cell = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            clipChildren = false
            clipToPadding = false
            setPadding(a.dp(2), a.dp(8), a.dp(2), a.dp(8))
            isClickable = true
            isFocusable = true
            contentDescription = name
            applyRippleForeground(a, this)
            setOnClickListener { onClick() }
        }
        val avatar = ShapeableImageView(a).apply {
            id = R.id.cardImage
            scaleType = ImageView.ScaleType.CENTER_CROP
            // Та же форма, что у обложек альбомов: скруглённый квадрат 16dp.
            // Раньше был полуовал с белым бликом по контуру — выглядел инородно (Danil).
            shapeAppearanceModel = ShapeAppearanceModel.builder()
                .setAllCornerSizes(a.dp(16).toFloat())
                .build()
            strokeWidth = 0f
            if (!pictureUrl.isNullOrBlank()) {
                Images.into(this, pictureUrl, R.drawable.ph_artist)
            } else {
                setImageResource(R.drawable.ph_artist)
            }
        }
        cell.addView(
            avatar,
            LinearLayout.LayoutParams(avatarPx, avatarPx).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            },
        )
        cell.addView(
            text(a, name, 13f, true, Color.WHITE).apply {
                id = R.id.cardTitle
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.CENTER_HORIZONTAL
                textAlignment = View.TEXT_ALIGNMENT_CENTER
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = a.dp(8)
            },
        )
        return cell
    }

    /** Псевдоним [artistCard] для совместимости вызовов. */
    fun artistItem(
        a: Activity,
        name: String,
        pictureUrl: String? = null,
        onClick: () -> Unit,
    ): View = artistCard(a, name, pictureUrl, onClick)

    /**
     * Нормализует ячейку сетки (в том числе карточки из `Rows.card` / `item_card.xml`),
     * чтобы в 3-колоночной сетке артистов аватары были ровно 68dp единой формы
     * и подписями по центру без обрезки и наложения.
     */
    private fun normalizeGridCell(a: Activity, item: View, cols: Int) {
        if (item is ViewGroup) {
            item.clipChildren = false
            item.clipToPadding = false
        }
        val img = item.findViewById<ShapeableImageView?>(R.id.cardImage)
        val title = item.findViewById<TextView?>(R.id.cardTitle)
        val sub = item.findViewById<TextView?>(R.id.cardSub)
        if (cols >= 3) {
            val density = a.resources.displayMetrics.density
            val cellWidth = (a.resources.configuration.screenWidthDp - 44) / cols
            val avatarPx = a.dp(cellWidth.coerceIn(56, 88))
            (item as? LinearLayout)?.apply {
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(a.dp(2), a.dp(3), a.dp(2), a.dp(3))
            }
            img?.apply {
                layoutParams = LinearLayout.LayoutParams(avatarPx, avatarPx).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                }
                scaleType = ImageView.ScaleType.CENTER_CROP
                // Единая форма с обложками, без белого блика по контуру.
                shapeAppearanceModel = ShapeAppearanceModel.builder()
                    .setAllCornerSizes(a.dp(16).toFloat())
                    .build()
                strokeWidth = 0f
            }
            title?.apply {
                maxLines = if (sub == null || sub.visibility == View.GONE) 2 else 1
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.CENTER_HORIZONTAL
                textAlignment = View.TEXT_ALIGNMENT_CENTER
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    topMargin = a.dp(4)
                }
            }
            sub?.apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.CENTER_HORIZONTAL
                textAlignment = View.TEXT_ALIGNMENT_CENTER
            }
        } else if (cols == 2) {
            (item as? LinearLayout)?.setPadding(0, a.dp(4), 0, a.dp(6))
            img?.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    a.dp(152),
                )
            }
            title?.apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            sub?.apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
        }
    }

    /**
     * Вертикальная раскрывающаяся сетка [columns]×N с равными колонками и отступом 8dp:
     * сразу показывает [initialRows] рядов, а остальные плавно раскрывает по нажатию стеклянной кнопки.
     */
    fun expandableGrid(
        a: Activity,
        columns: Int,
        initialRows: Int,
        items: List<View>,
        expandWord: String = "Показать всех",
    ): LinearLayout {
        val container = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(0, a.dp(4), 0, a.dp(4))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        if (items.isEmpty()) return container

        val cols = columns.coerceAtLeast(1)
        val initRows = initialRows.coerceAtLeast(1)
        val colGap = a.dp(if (cols == 3) 4 else GRID_COL_GAP_DP)
        val rowGap = a.dp(if (cols == 3) 3 else 8)
        val rows = items.chunked(cols)

        fun buildRow(rowItems: List<View>, addBottomGap: Boolean): LinearLayout {
            val row = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                clipChildren = false
                clipToPadding = false
                setPadding(0, a.dp(4), 0, a.dp(4))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    if (addBottomGap) bottomMargin = rowGap
                }
            }
            rowItems.forEachIndexed { colIndex, item ->
                normalizeGridCell(a, item, cols)
                val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (colIndex > 0) marginStart = colGap
                }
                row.addView(item, lp)
            }
            for (pad in rowItems.size until cols) {
                val spacerLp = LinearLayout.LayoutParams(0, 1, 1f).apply {
                    if (pad > 0) marginStart = colGap
                }
                row.addView(View(a).apply { visibility = View.INVISIBLE }, spacerLp)
            }
            return row
        }

        val initialPart = rows.take(initRows)
        val hiddenPart = rows.drop(initRows)

        initialPart.forEachIndexed { idx, rowItems ->
            val hasNext = idx < initialPart.lastIndex
            container.addView(buildRow(rowItems, addBottomGap = hasNext))
        }

        if (hiddenPart.isNotEmpty()) {
            val extra = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                visibility = View.GONE
                clipChildren = false
                clipToPadding = false
                setPadding(0, rowGap, 0, 0)
            }
            hiddenPart.forEachIndexed { idx, rowItems ->
                extra.addView(buildRow(rowItems, addBottomGap = idx < hiddenPart.lastIndex))
            }
            container.addView(
                extra,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
            var expanded = false
            val toggleBtn = buildExpandPill(
                a,
                formatGridExpandLabel(expandWord, items.size, expanded = false),
            ) { btn ->
                expanded = !expanded
                runCatching { TransitionManager.beginDelayedTransition(container) }
                extra.visibility = if (expanded) View.VISIBLE else View.GONE
                btn.text = formatGridExpandLabel(expandWord, items.size, expanded)
            }
            container.addView(toggleBtn)
        }
        return container
    }

    /** Чистая JVM-тестируемая функция подписи для пилюли потока в баннере «Моя AURA». */
    internal fun flowPillLabel(tunerSummary: String?, hourOfDay: Int): String {
        val custom = tunerSummary?.trim().orEmpty()
        if (custom.isNotEmpty()) return "● $custom"
        val flow = when (hourOfDay) {
            in 5..11 -> "Утренний поток"
            in 12..17 -> "Дневной поток"
            in 18..22 -> "Вечерний поток"
            else -> "Ночной поток"
        }
        return "● $flow"
    }

    /** Единая палитра быстрых плиток 2×2 от цвета активной обложки (без случайного «светофора»). */
    internal fun neonQuickColor(title: String, fallback: Int): Int {
        val cover = CosmicAuroraHeaderView.primaryCoverColor()
        val cover2 = CosmicAuroraHeaderView.secondaryCoverColor()
        val t = title.trim().lowercase()
        val c1 = if (cover != 0) cover else fallback
        val c2 = if (cover2 != 0) cover2 else fallback
        return when {
            "любим" in t -> c1
            "недавн" in t -> androidx.core.graphics.ColorUtils.blendARGB(c1, Color.WHITE, 0.28f)
            "чарт" in t -> c2
            "новинк" in t -> androidx.core.graphics.ColorUtils.blendARGB(c1, c2, 0.52f)
            else -> fallback
        }
    }

    private fun neonQuickIcon(title: String): Int {
        val t = title.trim().lowercase()
        return when {
            "любим" in t -> R.drawable.ic_favorite
            "недавн" in t -> R.drawable.ic_schedule
            "чарт" in t -> R.drawable.ic_equalizer
            "новинк" in t -> R.drawable.ic_ringtone
            else -> R.drawable.ic_play_arrow
        }
    }

    private fun mixNeonColor(mode: PersonalMixes.Mode): Int {
        val c1 = CosmicAuroraHeaderView.primaryCoverColor().takeIf { it != 0 } ?: AuraDesign.FALLBACK_ACCENT
        val c2 = CosmicAuroraHeaderView.secondaryCoverColor().takeIf { it != 0 } ?: AuraDesign.FALLBACK_ACCENT_2
        return when (mode) {
            PersonalMixes.Mode.MOOD -> c1
            PersonalMixes.Mode.REDISCOVER -> androidx.core.graphics.ColorUtils.blendARGB(c1, Color.WHITE, 0.30f)
            PersonalMixes.Mode.DISCOVER -> androidx.core.graphics.ColorUtils.blendARGB(c1, c2, 0.50f)
            PersonalMixes.Mode.LIKES -> c2
        }
    }

    private fun mixNeonIcon(mode: PersonalMixes.Mode): Int = when (mode) {
        PersonalMixes.Mode.MOOD -> R.drawable.ic_music_note
        PersonalMixes.Mode.REDISCOVER -> R.drawable.ic_refresh
        PersonalMixes.Mode.DISCOVER -> R.drawable.ic_headphones
        PersonalMixes.Mode.LIKES -> R.drawable.ic_favorite
    }

    /** Светящийся радиальный неоновый бейдж без рамки (Cosmic Neon Aura). */
    private fun buildNeonIconBadge(
        a: Activity,
        iconRes: Int,
        neonColor: Int,
        sizeDp: Int = 44,
        iconDp: Int = 20,
    ): FrameLayout {
        val sizePx = a.dp(sizeDp)
        val badge = FrameLayout(a).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                gradientType = GradientDrawable.RADIAL_GRADIENT
                gradientRadius = sizePx * 0.56f
                colors = intArrayOf(
                    withAlpha(neonColor, 0xA8),
                    withAlpha(neonColor, 0x3A),
                    Color.TRANSPARENT,
                )
            }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val iconTint = androidx.core.graphics.ColorUtils.blendARGB(neonColor, Color.WHITE, 0.52f)
        badge.addView(
            ImageView(a).apply {
                setImageResource(iconRes)
                setColorFilter(iconTint)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            },
            FrameLayout.LayoutParams(a.dp(iconDp), a.dp(iconDp), Gravity.CENTER),
        )
        return badge
    }

    /**
     * Чистая безрамочная строка персонального микса («Подборки дня»):
     * слева живая обложка/мозаика 2×2 (или неоновый бейдж, если треков нет), по центру заголовок и подпись,
     * справа матовая стеклянная круглая кнопка ▶.
     */
    fun mixRow(a: Activity, mode: PersonalMixes.Mode, onClick: () -> Unit): View =
        mixRow(a, mode, emptyList(), onClick)

    fun mixRow(a: Activity, mode: PersonalMixes.Mode, previewTracks: List<Track>, onClick: () -> Unit): View {
        val row = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = a.dp(62)
            background = AuraDesign.rowRipple(a, AuraDesign.RADIUS_ROW)
            setPadding(a.dp(2), a.dp(7), a.dp(2), a.dp(7))
            isClickable = true
            isFocusable = true
            contentDescription = "${mode.title}. ${mode.description}"
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                a.dp(62),
            )
        }

        val badgeSize = a.dp(48)
        val badge = if (previewTracks.isNotEmpty()) {
            FrameLayout(a).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                Images.intoMosaic(
                    host = this,
                    tracks = previewTracks,
                    sizeDp = 48,
                    cornerDp = 12,
                    fallbackIcon = mixNeonIcon(mode),
                    accentColor = mixNeonColor(mode),
                )
            }
        } else {
            buildNeonIconBadge(a, mixNeonIcon(mode), mixNeonColor(mode), sizeDp = 46, iconDp = 21)
        }
        row.addView(badge, LinearLayout.LayoutParams(badgeSize, badgeSize))

        val labels = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        labels.addView(
            text(a, mode.title, 15.5f, true, AuraDesign.TEXT_PRIMARY).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            },
        )
        labels.addView(
            regularText(a, mode.description, 13f, AuraDesign.TEXT_SECONDARY).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, a.dp(2), 0, 0)
            },
        )
        row.addView(
            labels,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = a.dp(12)
                marginEnd = a.dp(10)
            },
        )

        val playCircleSize = a.dp(36)
        val playCircle = FrameLayout(a).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0x20FFFFFF)
                setStroke(a.dp(1), 0x32FFFFFF)
            }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        playCircle.addView(
            ImageView(a).apply {
                setImageResource(R.drawable.ic_play_arrow)
                setColorFilter(0xF2FFFFFF.toInt())
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            },
            FrameLayout.LayoutParams(a.dp(16), a.dp(16), Gravity.CENTER),
        )
        row.addView(playCircle, LinearLayout.LayoutParams(playCircleSize, playCircleSize))

        return row
    }

    /**
     * Безрамочная 2×2 сетка быстрого доступа (Cosmic Neon Aura):
     * прозрачный фон, светящиеся радиальные неоновые иконки, белый заголовок и подпись #9895A8.
     */
    fun compactQuickPills(a: Activity, items: List<QuickTile>): View {
        val visible = items.take(4)
        if (visible.isEmpty()) {
            return LinearLayout(a).apply { visibility = View.GONE }
        }
        val col = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = a.dp(14)
            }
        }
        val gapHalf = a.dp(6)
        val pillHeight = a.dp(58)
        val rows = visible.chunked(2)
        rows.forEachIndexed { rowIndex, pair ->
            val row = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            pair.forEachIndexed { colIndex, item ->
                val pill = buildCompactQuickPill(a, item)
                val lp = LinearLayout.LayoutParams(0, pillHeight, 1f).apply {
                    if (colIndex == 0) marginEnd = gapHalf else marginStart = gapHalf
                }
                row.addView(pill, lp)
            }
            if (pair.size == 1) {
                row.addView(
                    View(a),
                    LinearLayout.LayoutParams(0, pillHeight, 1f).apply { marginStart = gapHalf },
                )
            }
            col.addView(
                row,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    if (rowIndex < rows.lastIndex) bottomMargin = a.dp(8)
                },
            )
        }
        return col
    }

    private fun buildCompactQuickPill(a: Activity, item: QuickTile): View {
        val pill = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = AuraDesign.rowRipple(a, AuraDesign.RADIUS_ROW)
            setPadding(a.dp(2), a.dp(6), a.dp(4), a.dp(6))
            isClickable = true
            isFocusable = true
            contentDescription = if (item.subtitle.isNotBlank()) "${item.title}, ${item.subtitle}" else item.title
            setOnClickListener { item.onClick() }
        }

        val neon = neonQuickColor(item.title, item.accentColor)
        val badgeSize = a.dp(46)
        val hasArtwork = item.coverTracks.isNotEmpty() || !item.coverUrl.isNullOrBlank()
        val badge: View = if (hasArtwork) {
            FrameLayout(a).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                val artHost = FrameLayout(a)
                if (item.coverTracks.isNotEmpty()) {
                    Images.intoMosaic(
                        host = artHost,
                        tracks = item.coverTracks,
                        sizeDp = 46,
                        cornerDp = 12,
                        fallbackIcon = neonQuickIcon(item.title),
                        accentColor = neon,
                    )
                } else {
                    val img = ShapeableImageView(a).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        shapeAppearanceModel = ShapeAppearanceModel.builder()
                            .setAllCornerSizes(a.dp(12).toFloat()).build()
                    }
                    Images.into(img, item.coverUrl, R.drawable.ph_cover)
                    artHost.addView(img, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                }
                addView(artHost, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                // Маленький акцентный значок-индикатор в углу обложки.
                addView(
                    ImageView(a).apply {
                        setImageResource(neonQuickIcon(item.title))
                        setColorFilter(Color.WHITE)
                        setPadding(a.dp(3), a.dp(3), a.dp(3), a.dp(3))
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(androidx.core.graphics.ColorUtils.setAlphaComponent(neon, 0xE6))
                        }
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    },
                    FrameLayout.LayoutParams(a.dp(18), a.dp(18), Gravity.BOTTOM or Gravity.END).apply {
                        marginEnd = -a.dp(1)
                        bottomMargin = -a.dp(1)
                    },
                )
            }
        } else {
            buildNeonIconBadge(a, neonQuickIcon(item.title), neon, sizeDp = 44, iconDp = 20)
        }
        pill.addView(badge, LinearLayout.LayoutParams(badgeSize, badgeSize))

        val labels = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        labels.addView(
            boldText(a, item.title, 14.5f, AuraDesign.TEXT_PRIMARY).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            },
        )
        if (item.subtitle.isNotBlank()) {
            labels.addView(
                regularText(a, item.subtitle, 12.5f, AuraDesign.TEXT_SECONDARY).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, a.dp(2), 0, 0)
                },
            )
        }
        pill.addView(
            labels,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = a.dp(10)
            },
        )
        return pill
    }

    /**
     * Компактная сетка 2×2 быстрого доступа (сохранена для обратной совместимости).
     */
    fun quickAccessGrid(a: Activity, items: List<QuickTile>): View =
        compactQuickPills(a, items)

    /** Флагманская безрамочная секция «Моя AURA»: бесконечный адаптивный поток по вашему вкусу. */
    fun hero(a: Activity, subtitle: String, onPlay: () -> Unit): View =
        hero(a, subtitle, null, onPlay)

    /** Флагманский безрамочный баннер «Моя AURA», парящий над шёлковыми лентами Cosmic Aurora. */
    fun hero(
        a: Activity,
        subtitle: String,
        onCreateStation: (() -> Unit)?,
        onPlay: () -> Unit,
    ): View {
        val container = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.TRANSPARENT)
            setPadding(a.dp(4), a.dp(14), a.dp(4), a.dp(18))
            isClickable = true
            isFocusable = true
            contentDescription = if (subtitle.isNotBlank()) "Моя AURA. $subtitle" else "Моя AURA"
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = a.dp(10)
            }
        }

        container.addView(
            boldText(a, "Моя AURA", 28f, Color.WHITE).apply {
                letterSpacing = -0.025f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )

        fun buildFlowText(): CharSequence {
            val summary = if (AuraTuner.current.isDefault()) null else AuraTuner.current.summary()
            val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
            val raw = flowPillLabel(summary, hour)
            return android.text.SpannableString(raw).apply {
                setSpan(
                    android.text.style.ForegroundColorSpan(AuraDesign.readableAccent(a)),
                    0,
                    1,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
            }
        }

        // Матовая стеклянная пилюля текущего потока без лишней жёсткой обводки
        val flowPill = text(a, "", 13f, false, AuraDesign.TEXT_PRIMARY).apply {
            text = buildFlowText()
            background = GradientDrawable().apply {
                cornerRadius = a.dp(Ui.RADIUS_M).toFloat()
                setColor(0x22FFFFFF)
            }
            setPadding(a.dp(13), a.dp(7), a.dp(14), a.dp(7))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        container.addView(
            flowPill,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = a.dp(10)
            },
        )

        val actionsRow = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val pillHeight = a.dp(48)
        val pillRadius = a.dp(24).toFloat()

        // 1) Контрастная белая пилюля «▶ Слушать» (#FFFFFF fill, #120E1E dark text)
        val cta = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = pillRadius
                setColor(0xFFFFFFFF.toInt())
            }
            clipToOutline = true
            elevation = a.dp(4).toFloat()
            setPadding(a.dp(18), 0, a.dp(20), 0)
            isClickable = true
            isFocusable = true
            contentDescription = "Слушать «Мою AURA»"
            applyRippleForeground(a, this)
            addView(
                ImageView(a).apply {
                    setImageResource(R.drawable.ic_play_arrow)
                    setColorFilter(0xFF120E1E.toInt())
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                LinearLayout.LayoutParams(a.dp(18), a.dp(18)),
            )
            addView(
                boldText(a, "Слушать", 14.5f, 0xFF120E1E.toInt()).apply {
                    setPadding(a.dp(7), 0, 0, 0)
                },
            )
            setOnClickListener { onPlay() }
        }

        // 2) Матовая стеклянная круглая кнопка ⚙ для настройки потока
        val tuneBtn = FrameLayout(a).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0x26FFFFFF)
                setStroke(a.dp(1), 0x42FFFFFF)
            }
            clipToOutline = true
            isClickable = true
            isFocusable = true
            contentDescription = "Настройки Ауры"
            applyRippleForeground(a, this)
            addView(
                ImageView(a).apply {
                    setImageResource(R.drawable.ic_settings)
                    setColorFilter(Color.WHITE)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                FrameLayout.LayoutParams(a.dp(20), a.dp(20), Gravity.CENTER),
            )
            setOnClickListener {
                // Шестерёнка ведёт в Настройки Ауры — единственный дом этих параметров.
                AuraSettings.show(a) { flowPill.text = buildFlowText() }
            }
            if (onCreateStation != null) {
                setOnLongClickListener {
                    onCreateStation()
                    true
                }
            }
        }

        actionsRow.addView(
            cta,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                pillHeight,
            ),
        )
        actionsRow.addView(
            tuneBtn,
            LinearLayout.LayoutParams(pillHeight, pillHeight).apply {
                marginStart = a.dp(12)
            },
        )

        container.addView(
            actionsRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = a.dp(16)
            },
        )
        container.setOnClickListener { onPlay() }
        return container
    }

    /** Плитка раздела: заголовок, подпись, обложки-превью, необязательная плашка («3 новых»). */
    fun tile(
        a: Activity,
        title: String,
        sub: String,
        covers: List<String?>,
        badge: String?,
        foot: String?,
        tall: Boolean,
        accentColor: Int = 0x247C3AED,
        onClick: () -> Unit,
    ): View {
        val onSurface = com.google.android.material.color.MaterialColors.getColor(
            a, com.google.android.material.R.attr.colorOnSurface, Color.WHITE,
        )
        val muted = com.google.android.material.color.MaterialColors.getColor(
            a, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY,
        )
        val v = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(accentColor, 0xE0131320.toInt(), 0xEE0E0E17.toInt()),
            ).apply {
                cornerRadius = a.dp(Ui.RADIUS_L).toFloat()
                setStroke(a.dp(1), 0x1DFFFFFF)
            }
            clipToOutline = true
            setPadding(a.dp(15), a.dp(13), a.dp(15), a.dp(13))
            isClickable = true
            isFocusable = true
            applyRippleForeground(a, this)
            setOnClickListener { onClick() }
        }
        val head = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(
            boldText(a, title, if (tall) 16f else 15f, onSurface).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                letterSpacing = -0.015f
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        if (badge != null) {
            head.addView(
                text(a, badge, 10.5f, true, Color.WHITE).apply {
                    background = AuraColors.drawable(a, a.dp(10).toFloat(), GradientDrawable.Orientation.LEFT_RIGHT)
                    setPadding(a.dp(8), a.dp(3), a.dp(8), a.dp(3))
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = a.dp(6)
                },
            )
        }
        v.addView(head)
        v.addView(
            text(a, sub, 12.5f, false, muted).apply {
                setPadding(0, a.dp(4), 0, 0)
                maxLines = if (tall) 1 else 2
                ellipsize = TextUtils.TruncateAt.END
            },
        )
        if (tall) {
            v.addView(View(a), LinearLayout.LayoutParams(1, 0, 1f))
            val strip = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
            covers.take(3).forEachIndexed { i, url ->
                val img = ShapeableImageView(a).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    shapeAppearanceModel = ShapeAppearanceModel.builder()
                        .setAllCornerSizes(a.dp(10).toFloat())
                        .build()
                    strokeColor = android.content.res.ColorStateList.valueOf(0xFF12121C.toInt())
                    strokeWidth = a.dp(2).toFloat()
                    setPadding(a.dp(1), a.dp(1), a.dp(1), a.dp(1))
                    elevation = (3 - i).toFloat()
                }
                Images.into(img, url, R.drawable.ph_cover)
                strip.addView(
                    img,
                    LinearLayout.LayoutParams(a.dp(50), a.dp(50)).apply {
                        if (i > 0) leftMargin = -a.dp(14)
                    },
                )
            }
            v.addView(strip)
            if (foot != null) {
                v.addView(
                    text(a, foot, 12.5f, true, onSurface).apply {
                        setPadding(0, a.dp(8), 0, 0)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    },
                )
            }
        } else {
            v.addView(View(a), LinearLayout.LayoutParams(1, 0, 1f))
        }
        return v
    }

    fun mixCover(a: Activity, mode: PersonalMixes.Mode, onClick: () -> Unit): View {
        val radius = a.dp(18).toFloat()
        val card = FrameLayout(a).apply {
            minimumHeight = a.dp(132)
            background = GradientDrawable().apply {
                cornerRadius = radius
                setColor(0xFF1E192D.toInt())
            }
            clipToOutline = true
            foreground = a.getDrawable(R.drawable.bg_mix_focus)
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
        card.addView(
            ImageView(a).apply {
                setImageResource(mode.artwork)
                scaleType = ImageView.ScaleType.CENTER_CROP
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            },
            FrameLayout.LayoutParams(-1, -1),
        )
        // Smooth bottom-heavy editorial contrast scrim so typography is always legible over any artwork.
        card.addView(
            View(a).apply {
                background = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(0x14080710, 0x6E080710, 0xEB080710.toInt()),
                ).apply {
                    cornerRadius = radius
                    setStroke(a.dp(1), 0x16FFFFFF)
                }
            },
            FrameLayout.LayoutParams(-1, -1),
        )
        val labels = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(14), a.dp(10), a.dp(14), a.dp(12))
            addView(
                boldText(a, mode.title, 15f, Color.WHITE).apply {
                    letterSpacing = -0.015f
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    setLineSpacing(0f, 1.05f)
                },
            )
            addView(
                text(a, mode.description, 11.5f, false, 0xD0FFFFFF.toInt()).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, a.dp(4), 0, 0)
                },
            )
        }
        card.addView(labels, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        return card
    }

    /** Сетка 2×N плиток. */
    fun grid(a: Activity, rows: List<Pair<View, View>>, heightsDp: List<Int>): View {
        val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        rows.forEachIndexed { i, (l, r) ->
            val row = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
            val h = maxOf(a.dp(heightsDp[i]), l.minimumHeight, r.minimumHeight)
            row.addView(l, LinearLayout.LayoutParams(0, h, 1f).apply { rightMargin = a.dp(6) })
            row.addView(r, LinearLayout.LayoutParams(0, h, 1f).apply { leftMargin = a.dp(6) })
            col.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = a.dp(12) })
        }
        return col
    }

    /**
     * «Аура дня»: каждое нажатие — новая подборка (радио любимых исполнителей + новые песни по вашим тегам), а не перемешанная
     * прошлая. Следующая готовится заранее, сразу после нажатия, — поэтому играет мгновенно.
     */
    @Volatile private var auraLaunching = false

    fun playAura(a: androidx.activity.ComponentActivity) {
        if (auraLaunching) return
        // Build 260: мгновенный старт — если горячая колода (или офлайн-треки) уже готовы,
        // играем СРАЗУ (<150 мс) без блокирующего оверлея и обновляем следующую колоду в фоне.
        val hotDeck = AuraDay.takeReadyDeck(a.applicationContext)
        if (hotDeck.size >= 2) {
            val session = AuraSession(Taste.favoriteArtists(4)).also { it.registerFeatures(hotDeck) }
            thread { AuraDay.played(a.applicationContext, hotDeck); AuraDay.prepare(a.applicationContext, delayMs = 500L) }
            Playback.playAura(a, hotDeck.map { Playback.QItem(it, Library.localFor(it), it.url) }, session)
            return
        }
        val instantLocal = (Library.downloaded().map { it.first } + Library.favorites.filter { MediaCache.has(it) })
            .distinctBy { Library.key(it) }.shuffled()
        if (instantLocal.isNotEmpty()) {
            val session = AuraSession(Taste.favoriteArtists(4)).also { it.registerFeatures(instantLocal.take(20)) }
            Playback.playAura(a, instantLocal.take(6).map { Playback.QItem(it, Library.localFor(it), it.url) }, session)
            thread {
                val tail = runCatching { AuraDay.build(a.applicationContext) {} }.getOrDefault(emptyList())
                if (tail.isNotEmpty()) {
                    AuraDay.played(a.applicationContext, instantLocal.take(6) + tail)
                    a.runOnUiThread {
                        if (!a.isFinishing && !a.isDestroyed) {
                            Playback.appendQueue(a, tail.map { Playback.QItem(it, Library.localFor(it), it.url) })
                        }
                    }
                }
            }
            return
        }
        auraLaunching = true
        val overlay = AuraOverlay.show(a)
        thread {
            try {
                val proposed = runCatching {
                    AuraDay.build(a.applicationContext) { msg ->
                        a.runOnUiThread { if (!overlay.cancelled && !a.isFinishing && !a.isDestroyed) overlay.say(msg) }
                    }
                }.getOrDefault(emptyList())
                val mixed = if (proposed.size >= 2) proposed else {
                    (proposed + Library.downloaded().map { it.first }.shuffled() + Library.favorites.shuffled())
                        .distinctBy { Library.key(it) }.take(30)
                }
                val session = AuraSession(Taste.favoriteArtists(4))
                if (mixed.isNotEmpty()) session.registerFeatures(mixed)
                a.runOnUiThread {
                    auraLaunching = false
                    if (overlay.cancelled || a.isFinishing || a.isDestroyed) return@runOnUiThread
                    if (!a.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
                        overlay.dismiss(0, now = true)
                        return@runOnUiThread
                    }
                    if (mixed.isEmpty()) {
                        overlay.say("Нет связи — попробуйте ещё раз")
                        overlay.dismiss(1500)
                    } else {
                        thread { AuraDay.played(a.applicationContext, mixed) }
                        Playback.playAura(a, mixed.map { Playback.QItem(it, Library.localFor(it), it.url) }, session)
                        overlay.dismiss(extraMs = 450, now = false)
                    }
                }
            } catch (t: Throwable) {
                auraLaunching = false
                a.runOnUiThread {
                    if (!a.isFinishing && !a.isDestroyed) overlay.dismiss(0, now = true)
                }
            }
        }
    }

    /** Радио от последней песни (или любимого исполнителя): мгновенный старт из локальных/кэш треков + добор сети в хвост. */
    fun playRadio(a: Activity, snack: (String) -> Unit) {
        val seed = History.all.firstOrNull { it.kind == Kind.MUSIC && it.track.artist.isNotBlank() }?.track
            ?: Taste.favoriteArtists(1).firstOrNull()?.let { Track(it, it) }
            ?: return snack("Включите любую песню — радио подберёт похожее")
        snack("Радио: похоже на «${seed.artist}»")
        val quickLocal = (Library.favorites + Library.downloaded().map { it.first })
            .distinctBy { Library.key(it) }
            .filter { !Taste.disliked(it) && (it.artist.equals(seed.artist, true) || MediaCache.has(it) || Library.localFor(it) != null) }
            .shuffled()
            .take(4)
        if (quickLocal.isNotEmpty()) {
            Playback.playQueue(a, quickLocal.map { Playback.QItem(it, Library.localFor(it), it.url) }, 0)
        }
        thread {
            val fromSeed = runCatching { Catalog.radio(seed, emptyList()) }.getOrDefault(emptyList())
            val fav = Taste.favoriteArtists(6).firstOrNull { !it.equals(seed.artist, true) }
            val fromFav = fav?.let { runCatching { Catalog.radio(Track(it, it), emptyList()) }.getOrDefault(emptyList()) }.orEmpty()
            val discoveries = runCatching { Recs.today(a.applicationContext, 30) }.getOrDefault(emptyList()).shuffled()
            val list = Reco.spacedCap(
                Reco.blend(listOf(fromSeed to 9, fromFav to 4, discoveries to 2), limit = 15, maxPerArtist = 2),
                maxPerArtist = 2, minGap = 3,
            ).filter { !Taste.disliked(it) }
            a.runOnUiThread {
                if (a.isFinishing || a.isDestroyed) return@runOnUiThread
                if (quickLocal.isNotEmpty()) {
                    if (list.isNotEmpty()) Playback.appendQueue(a, list.map { Playback.QItem(it, Library.localFor(it), it.url) })
                } else if (list.isEmpty()) snack("Радио сейчас недоступно")
                else Playback.playQueue(a, list.map { Playback.QItem(it, Library.localFor(it), it.url) }, 0)
            }
        }
    }
}


/**
 * «Аура дня»: при каждом нажатии — новый набор. Готовый следующий набор лежит в файле (нажатие играет сразу);
 * песни двух прошлых наборов избегаются (повторов не больше четверти), исполнители и рекомендации каждый раз другие.
 */
object AuraDay {
    internal fun discoveryCount(mode:AuraTuner.Novelty)=when(mode) {
        AuraTuner.Novelty.FAMILIAR -> 4
        AuraTuner.Novelty.BALANCED -> 12
        AuraTuner.Novelty.DISCOVERY -> 24
    }
    private fun file(ctx: android.content.Context) = java.io.File(ctx.filesDir, "aura_next.json")
    @Volatile private var building = false
    @Volatile private var readyDeck: List<Track> = emptyList()

    /** Забрать заранее подготовленную горячую колоду для мгновенного старта «Моя AURA». */
    fun takeReadyDeck(ctx: android.content.Context): List<Track> {
        val mem = readyDeck
        if (mem.isNotEmpty()) {
            readyDeck = emptyList()
            return mem
        }
        val arr = read(ctx).optJSONArray("deck") ?: return emptyList()
        val disk = (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val title = o.optString("title").trim()
            if (title.isEmpty()) return@mapNotNull null
            Track(
                title = title,
                artist = o.optString("artist"),
                durationSec = o.optInt("dur"),
                cover = o.optString("cover").ifEmpty { null },
                url = o.optString("url").ifEmpty { null },
            )
        }
        return disk
    }

    private fun saveReadyDeck(ctx: android.content.Context, list: List<Track>) {
        readyDeck = list
        val o = read(ctx)
        val arr = org.json.JSONArray()
        list.take(30).forEach { t ->
            arr.put(
                org.json.JSONObject()
                    .put("title", t.title)
                    .put("artist", t.artist)
                    .put("dur", t.durationSec)
                    .put("cover", t.cover.orEmpty())
                    .put("url", t.url.orEmpty())
            )
        }
        o.put("deck", arr)
        write(ctx, o)
    }
    // Радио исполнителей — помним 30 минут (прогревается при запуске): сборка по нажатию идёт из готового.
    private val radios = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<Track>>>()
    private val net = java.util.concurrent.Executors.newFixedThreadPool(4)
    private fun radioOf(name: String): List<Track> =
        radios[name]?.takeIf { System.currentTimeMillis() - it.first < 30 * 60_000L }?.second
            ?: runCatching { Catalog.radio(Track(name, name), emptyList()) }.getOrDefault(emptyList())
                .also { if (it.isNotEmpty()) { if (radios.size > 64) radios.clear(); radios[name] = System.currentTimeMillis() to it } }


    @Synchronized private fun read(ctx: android.content.Context): org.json.JSONObject =
        runCatching { org.json.JSONObject(file(ctx).readText()) }.getOrDefault(org.json.JSONObject())
    @Synchronized private fun write(ctx: android.content.Context, o: org.json.JSONObject) { runCatching { file(ctx).writeText(o.toString()) } }

    /** Набор начал играть: запоминаем его, чтобы следующий был другим. */
    fun played(ctx: android.content.Context, list: List<Track>) {
        val o = read(ctx)
        o.put("prev2", o.optJSONArray("prev1") ?: org.json.JSONArray()); o.put("prev2At", o.optLong("prev1At"))
        o.put("prev1", org.json.JSONArray(list.map { Library.key(it) })); o.put("prev1At", System.currentTimeMillis())
        write(ctx, o)
    }

    /**
     * Песни прошлых наборов, которые вы уже услышали (дослушали или пропустили после того, как набор включился), — их
     * в новый набор не берём. Не дошедшие до вас песни прошлого набора могут попасть снова — это не повтор для вас.
     */
    private fun heard(o: org.json.JSONObject): Set<String> {
        val out = HashSet<String>()
        for (k in listOf("prev1", "prev2")) {
            val at = o.optLong(k + "At")
            o.optJSONArray(k)?.let { a -> for (i in 0 until a.length()) a.optString(i).let { key -> if (at > 0 && Taste.heardSince(key, at)) out += key } }
        }
        return out
    }
    private fun previous(o: org.json.JSONObject): Set<String> {
        val out = HashSet<String>()
        for (k in listOf("prev1", "prev2")) o.optJSONArray(k)?.let { a -> for (i in 0 until a.length()) out += a.optString(i) }
        return out
    }

    internal fun sequenceWithSpacing(
        tracks: List<Track>,
        minGap: Int = 4,
        artistOf: (Track) -> String = { Library.mainArtist(it.artist) },
    ): List<Track> {
        if (tracks.size <= 1 || minGap <= 0) return tracks.toList()
        val remaining = tracks.toMutableList()
        val out = ArrayList<Track>(tracks.size)
        val lastSeen = HashMap<String, Int>()
        while (remaining.isNotEmpty()) {
            val pos = out.size
            var pickIdx = -1
            for (i in remaining.indices) {
                val ak = Match.norm(artistOf(remaining[i]))
                val prev = lastSeen[ak]
                if (ak.isEmpty() || prev == null || pos - prev >= minGap) {
                    pickIdx = i
                    break
                }
            }
            if (pickIdx == -1) {
                var bestPrev = Int.MAX_VALUE
                for (i in remaining.indices) {
                    val ak = Match.norm(artistOf(remaining[i]))
                    val prev = lastSeen[ak] ?: -1
                    if (prev < bestPrev) {
                        bestPrev = prev
                        pickIdx = i
                    }
                }
            }
            val chosen = remaining.removeAt(pickIdx)
            val ak = Match.norm(artistOf(chosen))
            if (ak.isNotEmpty()) lastSeen[ak] = pos
            out += chosen
        }
        return out
    }

    /** Собрать новый набор (сеть). Звать не из главного потока. */
    fun build(ctx: android.content.Context, progress: (String) -> Unit = {}): List<Track> {
        val state = read(ctx)
        val avoid = heard(state)           // услышанное из прошлых наборов — не берём
        val before = previous(state)       // остальное из прошлых наборов — можно, но не больше четверти
        val rnd = java.util.Random()
        val slotName = Taste.daySlotName(Taste.currentDaySlot())
        // Каждый раз — другие любимые исполнители (из двенадцати самых любимых).
        val artists = Taste.favoriteArtists(12).shuffled(rnd).take(4)
        progress("Собираю Ауру дня…")
        val pool = if (artists.isEmpty()) runCatching { Catalog.chartRu() }.getOrDefault(emptyList()).shuffled(rnd)
        else {
            val lists = artists.map { name -> net.submit<List<Track>> { radioOf(name) } }   // все четыре — одновременно
                .map { f -> runCatching { f.get() }.getOrDefault(emptyList()).shuffled(rnd) }
            val out = mutableListOf<Track>()
            val seen = HashSet<String>()
            for (i in 0 until (lists.maxOfOrNull { it.size } ?: 0)) for (l in lists) l.getOrNull(i)?.let { if (seen.add(Library.key(it))) out += it }
            out
        }

        // 50% ядро под текущий вкус/слот дня (до 20 из 40), с ограничением повторов из прошлых наборов.
        val (oldPool, freshPool) = pool.filter { Library.key(it) !in avoid && !Taste.disliked(it) }.partition { Library.key(it) in before }
        val rankedFresh = Taste.smart(freshPool) { it }
        val rankedOld = Taste.smart(oldPool) { it }
        val baseAll = rankedFresh + rankedOld.take(8)
        val discoveries = discoveryCount(AuraTuner.current.novelty)
        val base = baseAll.take(32-discoveries)
        val usedKeys = base.map { Library.key(it) }.toHashSet()

        progress("Подбираю треки…")
        // Доля открытий задаётся в настройках Ауры.
        val allRecs = runCatching { Recs.today(ctx, 60) }.getOrDefault(emptyList())
            .filter { Library.key(it) !in avoid && Library.key(it) !in usedKeys && !Taste.disliked(it) }
        val newRecs = allRecs.filter { Library.key(it) !in before }.shuffled(rnd)
        val oldBudget = maxOf(0, 10 - base.count { Library.key(it) in before })
        val recs = (newRecs + allRecs.filter { Library.key(it) in before }.shuffled(rnd).take(oldBudget)).distinctBy(Match::streamKey).take(discoveries)
        recs.forEach { usedKeys += Library.key(it) }

        // 20% забытые любимые (до 8 из 40).
        val forgotten = Taste.forgottenFavorites(10)
            .filter { Library.key(it) !in avoid && Library.key(it) !in usedKeys }
            .take(8)
        forgotten.forEach { usedKeys += Library.key(it) }

        // Если открытий или забытых не хватило до полного микса, добираем из запаса ядра.
        val targetSize = 40
        val extraBase = if (base.size + recs.size + forgotten.size < targetSize) {
            baseAll.drop(base.size).filter { Library.key(it) !in usedKeys }.take(targetSize - (base.size + recs.size + forgotten.size))
        } else emptyList()
        val baseFull = base + extraBase

        // Wave Flow: плавное чередование 50/30/20 (ядро / открытия / забытые любимые) + Anti-Repeat spacing.
        val interleaved = ArrayList<Track>(baseFull.size + recs.size + forgotten.size)
        val bi = baseFull.iterator()
        val ri = recs.iterator()
        val fi = forgotten.iterator()
        while (bi.hasNext() || ri.hasNext() || fi.hasNext()) {
            if (bi.hasNext()) interleaved += bi.next()
            if (bi.hasNext()) interleaved += bi.next()
            if (ri.hasNext()) interleaved += ri.next()
            if (fi.hasNext()) interleaved += fi.next()
        }
        val mixed = sequenceWithSpacing(interleaved.distinctBy(Match::streamKey), minGap = 4)

        if (mixed.isNotEmpty()) AppLog.add("АУРА ДНЯ ($slotName): собрана — ${mixed.size} песен (исполнители: ${artists.joinToString(", ")}), " +
            "ядро ${baseFull.size}, открытий ${recs.size}, забытых ${forgotten.size}, из прошлых наборов ${mixed.count { Library.key(it) in before }} (услышанных исключено ${avoid.size})")
        return mixed
    }

    /**
     * При запуске — прогреть то, из чего собирается набор (радио двенадцати любимых исполнителей и подборку по тегам):
     * тогда сборка по нажатию идёт из готового, за доли секунды.
     */
    fun prepare(ctx: android.content.Context, delayMs: Long = 8_000) {
        if (building) return
        building = true
        thread(name = "aura-warm") {
            try {
                if (delayMs > 0) Thread.sleep(delayMs)
                Streams.waitForeground()
                Taste.favoriteArtists(12).forEach { name -> radioOf(name); Streams.waitForeground() }
                runCatching { Recs.today(ctx, 60) }
                // Build 260: заранее собираем горячую колоду и прогреваем URL + HeadCache для #0 и #1.
                val deck = runCatching { build(ctx) {} }.getOrDefault(emptyList())
                if (deck.isNotEmpty()) {
                    saveReadyDeck(ctx, deck)
                    Streams.prefetchAhead(deck.take(3), warm = 2)
                }
            } finally { building = false }
        }
    }

    /**
     * Бесконечная следующая волна Ауры дня (вызывается в фоне, когда впереди <= 8 треков или после смены настроения).
     * Строится от живого вектора [session]: зашедшие артисты + свежие любимые + открытия + забытые + оффлайн-страховка.
     */
    fun nextWave(ctx: android.content.Context, session: AuraSession, count: Int = 25): List<Track> {
        val rnd = java.util.Random()
        val seen = session.seenSnapshot().toMutableSet()
        val sessionSeeds = session.topSessionArtists(2)
        val favSeeds = Taste.favoriteArtists(18).shuffled(rnd).filter { a ->
            sessionSeeds.none { it.equals(a, ignoreCase = true) }
        }.take(if (session.pivotCount > 0) 4 else 3)
        val seeds = (sessionSeeds + favSeeds).distinctBy { Match.norm(it) }.take(4)

        val candidates = ArrayList<Track>(64)
        val localSeen = HashSet<String>(seen)
        fun addTrack(t: Track) {
            val k = Library.key(t)
            if (t.title.isNotBlank() && !Taste.disliked(t) && !session.isMuted(t) && localSeen.add(k)) {
                candidates += t
            }
        }

        // 1) Радио семян (параллельно в AuraDay.net) с квотами: семена сессии дают меньше кандидатов,
        // чем любимые артисты, иначе волна строится от хвоста сессии.
        val futures = seeds.map { name -> net.submit<List<Track>> { radioOf(name) } }
        futures.forEachIndexed { i, f ->
            val cap = if (i < sessionSeeds.size) 7 else 12
            runCatching { f.get(10, java.util.concurrent.TimeUnit.SECONDS) }.getOrDefault(emptyList())
                .shuffled(rnd).take(cap).forEach(::addTrack)
        }
        // 2) Открытия по тегам + забытые любимые.
        runCatching { Recs.today(ctx, 60) }.getOrDefault(emptyList()).shuffled(rnd).take(15).forEach(::addTrack)
        runCatching { Taste.forgottenFavorites(10) }.getOrDefault(emptyList()).forEach(::addTrack)

        // 3) Оффлайн / мало кандидатов: подстраховка из чарта, любимых и скачанных — поток никогда не обрывается.
        if (candidates.size < 8) {
            runCatching { Catalog.chartRu() }.getOrDefault(emptyList()).shuffled(rnd).take(20).forEach(::addTrack)
        }
        if (candidates.size < 8) {
            (Library.downloaded().map { it.first } + Library.favorites).shuffled(rnd).take(25).forEach(::addTrack)
        }
        if (candidates.isEmpty()) return emptyList()

        session.registerFeatures(candidates)
        val ordered = session.rebalance(candidates) { it }.take(count)
        AppLog.add("АУРА ВОЛНА: +${ordered.size} песен (${session.moodSummary()})")
        return ordered
    }
}
