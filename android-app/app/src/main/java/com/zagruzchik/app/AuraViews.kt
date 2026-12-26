package com.zagruzchik.app

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** Фирменные цвета ауры и общие кисти. */
object AuraColors {
    fun c1(ctx: Context) = ContextCompat.getColor(ctx, R.color.aura1)
    fun c2(ctx: Context) = ContextCompat.getColor(ctx, R.color.aura2)
    fun c3(ctx: Context) = ContextCompat.getColor(ctx, R.color.aura3)

    /** Градиент ауры для фона кнопок/плашек (скругление [radius] px). */
    fun drawable(ctx: Context, radius: Float, angle: GradientDrawable.Orientation = GradientDrawable.Orientation.TL_BR) =
        GradientDrawable(angle, intArrayOf(c1(ctx), c2(ctx), c3(ctx))).apply { cornerRadius = radius }

    fun mix(a: Int, b: Int, t: Float) = androidx.core.graphics.ColorUtils.blendARGB(a, b, t.coerceIn(0f, 1f))

    /** Цвет ауры в точке [t] от 0 до 1. */
    fun at(ctx: Context, t: Float) = if (t < 0.5f) mix(c1(ctx), c2(ctx), t * 2) else mix(c2(ctx), c3(ctx), (t - 0.5f) * 2)
}

/** Перемотка, общая для «кольца» и «волны». Доли от 0 до 1. */
interface AuraSeek {
    var progress: Float
    var onScrub: ((Float) -> Unit)?
    var onSeek: ((Float) -> Unit)?
    val isScrubbing: Boolean
    /** Цвет бегунка — основной акцент обложки. null — фирменные цвета приложения. */
    var accent: Int?
}

/** Три оттенка одного цвета (темнее → сам → светлее) — вместо фирменного градиента. */
private fun shades(c: Int) = intArrayOf(AuraColors.mix(c, Color.BLACK, 0.22f), c, AuraColors.mix(c, Color.WHITE, 0.28f))

/**
 * Кольцо прогресса ауры: дорожка + градиентная дуга, с ручкой и перемоткой пальцем по кругу
 * (вариант плеера «Кольцо»), или тонкое кольцо вокруг кнопки мини-плеера.
 */
class RingProgressView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs), AuraSeek {
    var stroke = 3.5f * ctx.resources.displayMetrics.density
    var knob = true
    var seekable = true
    override var progress = 0f
        set(v) { val next=v.coerceIn(0f,1f); if (field!=next) {field=next; invalidate()} }
    override var onScrub: ((Float) -> Unit)? = null
    override var onSeek: ((Float) -> Unit)? = null
    override var isScrubbing = false; private set

    override var accent: Int? = null
        set(v) { if (field != v) { field = v; invalidate() } }
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0x1AFFFFFF }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val knobHalo = Paint(Paint.ANTI_ALIAS_FLAG)
    private val knobPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val box = RectF()
    private val arcMatrix = android.graphics.Matrix()
    private var shaderW = -1
    private var shaderH = -1
    private var shaderAccent: Int? = null

    private var wave:FloatArray?=null
    private val wavePaint=Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap=Paint.Cap.ROUND }
    private val waveX=FloatArray(120) { kotlin.math.sin(it*2*PI/120).toFloat() }
    private val waveY=FloatArray(120) { -kotlin.math.cos(it*2*PI/120).toFloat() }
    fun setWave(values:FloatArray?) {
        wave=values?.takeIf { it.isNotEmpty() }?.let { samples ->
            FloatArray(120) { samples[it*samples.size/120].coerceIn(0f,1f) }
        }
        invalidate()
    }
    fun trackColor(c: Int) { track.color = c; invalidate() }

    override fun onDraw(canvas: Canvas) {
        val knobR = if (knob) (if (isScrubbing) stroke * 2.1f else stroke * 1.45f) else 0f
        val pad = maxOf(stroke * 1.6f, knobR * 1.55f)
        box.set(pad, pad, width - pad, height - pad)
        track.strokeWidth = (stroke * 0.55f).coerceAtLeast(1.5f)
        arc.strokeWidth = stroke
        glow.strokeWidth = stroke * 2.8f
        canvas.drawOval(box, track)
        val cx = width / 2f; val cy = height / 2f
        val baseAccent = accent ?: AuraColors.c2(context)
        wave?.let { samples ->
            val edge=box.width()/2 - stroke*1.7f
            wavePaint.strokeWidth=stroke*0.52f
            val lit=androidx.core.graphics.ColorUtils.setAlphaComponent(baseAccent,215)
            for(i in samples.indices) {
                val inside=edge-stroke*(0.6f+samples[i]*2.7f)
                wavePaint.color=if(i<progress*samples.size) lit else 0x55ffffff
                canvas.drawLine(cx+waveX[i]*inside,cy+waveY[i]*inside,cx+waveX[i]*edge,cy+waveY[i]*edge,wavePaint)
            }
        }
        if (shaderW != width || shaderH != height || shaderAccent != accent) {
            shaderW = width; shaderH = height; shaderAccent = accent
            val g = accent?.let { shades(it) } ?: intArrayOf(AuraColors.c1(context), AuraColors.c2(context), AuraColors.c3(context))
            arcMatrix.setRotate(-90f, cx, cy)
            val sweep = SweepGradient(cx, cy, intArrayOf(g[0], g[1], g[2], g[0]), null)
                .apply { setLocalMatrix(arcMatrix) }
            arc.shader = sweep
            glow.shader = sweep
        }
        if (progress > 0f) {
            glow.alpha = 52
            canvas.drawArc(box, -90f, 360f * progress, false, glow)
            canvas.drawArc(box, -90f, 360f * progress, false, arc)
        }
        if (knob) {
            val a = (progress * 2 * PI - PI / 2).toFloat()
            val r = box.width() / 2
            val kx = cx + r * cos(a)
            val ky = cy + r * sin(a)
            knobHalo.color = androidx.core.graphics.ColorUtils.setAlphaComponent(baseAccent, if (isScrubbing) 115 else 75)
            canvas.drawCircle(kx, ky, knobR * 1.65f, knobHalo)
            canvas.drawCircle(kx, ky, knobR, knobPaint)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!seekable) return false
        val cx = width / 2f; val cy = height / 2f
        val dx = e.x - cx; val dy = e.y - cy
        val r = kotlin.math.sqrt(dx * dx + dy * dy)
        val outer = width / 2f
        fun fraction(): Float {
            var a = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat() + 90f
            if (a < 0) a += 360f
            return a / 360f
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // Только по самому кольцу, а не по обложке в середине.
                if (r < outer * 0.68f) return false
                isScrubbing = true; parent?.requestDisallowInterceptTouchEvent(true)
                progress = fraction(); onScrub?.invoke(progress)
            }
            MotionEvent.ACTION_MOVE -> if (isScrubbing) { progress = fraction(); onScrub?.invoke(progress) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (isScrubbing) {
                isScrubbing = false; progress = fraction(); onSeek?.invoke(progress); invalidate()
            }
        }
        return true
    }
}

/**
 * Перемотка «волной»: столбики звука, сыгранная часть — градиентом ауры, текущее место — белым.
 * Рисунок волны свой у каждой песни ([seed]).
 */
class WaveSeekView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs), AuraSeek {
    override var progress = 0f
        set(v) { val next=v.coerceIn(0f,1f); if (field!=next) {field=next; invalidate()} }
    override var onScrub: ((Float) -> Unit)? = null
    override var onSeek: ((Float) -> Unit)? = null
    override var isScrubbing = false; private set
    var seed: Int = 0
        set(v) { field = v; heights = makeHeights(); invalidate() }
    var idleColor = 0x2EFFFFFF
    private var tones: IntArray? = null
    override var accent: Int? = null
        set(v) {
            if (field != v) {
                field = v
                tones = v?.let(::shades)
                invalidate()
            }
        }

    private val bar = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val count = 48
    private var heights = makeHeights()

    /** Устанавливает реальную волну трека (нормализованные амплитуды 0..1) поверх заглушки. */
    fun setSamples(samples: FloatArray?) {
        if (samples == null || samples.isEmpty()) return
        val n = samples.size
        heights = FloatArray(count) { i ->
            val raw = if (n == count) samples[i] else {
                val pos = i.toFloat() * (n - 1) / (count - 1).coerceAtLeast(1)
                val lo = pos.toInt().coerceIn(0, n - 1)
                val hi = (lo + 1).coerceAtMost(n - 1)
                val frac = pos - lo
                samples[lo] * (1f - frac) + samples[hi] * frac
            }
            (0.16f + raw.coerceIn(0f, 1f) * 0.84f).coerceIn(0.16f, 1f)
        }
        invalidate()
    }

    private fun makeHeights(): FloatArray {
        val r = java.util.Random(seed.toLong())
        var prev = 0.5f
        return FloatArray(count) {
            // Плавная «музыкальная» волна: соседние столбики похожи, местами пики.
            prev = (prev * 0.55f + r.nextFloat() * 0.45f + (if (r.nextInt(7) == 0) 0.25f else 0f)).coerceIn(0.18f, 1f)
            prev
        }
    }

    override fun onDraw(canvas: Canvas) {
        val gap = context.dp(3).toFloat()
        val w = (width - gap * (count - 1)) / count
        val position = progress * count
        val played = position.toInt()
        val fraction = position - played
        for (i in 0 until count) {
            val h = height * heights[i]
            val x = i * (w + gap)
            rect.set(x, (height - h) / 2, x + w, (height + h) / 2)
            bar.color = when {
                i <= played -> {
                    val t = (i / maxOf(1f, position - 1f)).coerceAtMost(1f)
                    val filled = tones?.let { g ->
                        if (t < 0.5f) AuraColors.mix(g[0], g[1], t * 2) else AuraColors.mix(g[1], g[2], (t - 0.5f) * 2)
                    } ?: AuraColors.at(context, t)
                    if (i == played) AuraColors.mix(Color.WHITE, filled, fraction) else filled
                }
                i == played + 1 -> AuraColors.mix(idleColor, Color.WHITE, fraction)
                else -> idleColor
            }
            canvas.drawRoundRect(rect, w / 2, w / 2, bar)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val f = (e.x / width).coerceIn(0f, 1f)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { isScrubbing = true; parent?.requestDisallowInterceptTouchEvent(true); progress = f; onScrub?.invoke(f) }
            MotionEvent.ACTION_MOVE -> { progress = f; onScrub?.invoke(f) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { isScrubbing = false; progress = f; onSeek?.invoke(f) }
        }
        return true
    }
}

/** «Играет сейчас»: три столбика из иконки, пляшут, пока играет музыка. */
class EqBarsView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    private var t = 0f
    private var dancing = false
    // Батарея: столбикам хватает 20 fps, ValueAnimator крутил их с частотой экрана.
    private val tick = object : Runnable {
        override fun run() {
            if (!dancing || !isShown) return
            t = (t + 0.29f) % (2 * PI).toFloat()
            invalidate()
            postDelayed(this, 50L)
        }
    }

    fun playing(on: Boolean) {
        if (on == dancing) return
        dancing = on
        removeCallbacks(tick)
        if (on) post(tick) else { t = 0.6f; invalidate() }
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        removeCallbacks(tick)
        if (isVisible && dancing && isAttachedToWindow) post(tick)
    }

    override fun onDetachedFromWindow() { dancing = false; removeCallbacks(tick); super.onDetachedFromWindow() }

    override fun onDraw(canvas: Canvas) {
        val n = 3
        val gap = width * 0.18f
        val w = (width - gap * (n - 1)) / n
        for (i in 0 until n) {
            val k = 0.35f + 0.65f * abs(sin(t + i * 1.3f))
            val h = height * k
            val x = i * (w + gap)
            r.set(x, height - h, x + w, height.toFloat())
            p.color = AuraColors.at(context, i / (n - 1f))
            canvas.drawRoundRect(r, w / 2, w / 2, p)
        }
    }
}

/**
 * Полноширинная космическая нижняя панель навигации SoundAura:
 * обсидиановый фон (#EB080612), тонкая верхняя линия (#1FFFFFFF),
 * мягкое радиальное лавандовое свечение за активной иконкой,
 * активная вкладка — #C4B5FD, неактивная — #7C748F.
 */
class PillNav @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : LinearLayout(ctx, attrs) {
    class Item(val id: Int, val label: String, val icon: Int)

    private val items = mutableListOf<Item>()
    private val views = mutableMapOf<Int, LinearLayout>()
    private val badges = mutableMapOf<Int, TextView>()
    private val hairlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x1FFFFFFF
        strokeWidth = (ctx.resources.displayMetrics.density * 0.75f).coerceAtLeast(1f)
    }
    private val activeGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val activeAccentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xAAC4B5FD.toInt()
    }
    private var glowTint = 0
    private var glowCy = -1f
    private var glowR = -1f

    var selectedItemId: Int = 0
        set(v) {
            if(field==v) { onReselect?.invoke(v); return }
            val old = items.indexOfFirst { it.id==field }
            field=v
            val next=items.indexOfFirst { it.id==v }
            glide?.cancel()
            if(isLaidOut && old>=0 && next>=0 && isShown) {
                val flowDur = FlowTransition.durationMs(old, next)
                val flowInterp = android.view.animation.PathInterpolator(0.65f, 0f, 0.35f, 1f)
                glide=android.animation.ValueAnimator.ofFloat(if(marker>=0f) marker else old.toFloat(),next.toFloat()).apply {
                    duration=flowDur
                    interpolator=flowInterp
                    addUpdateListener { marker=it.animatedValue as Float; invalidate() }
                    start()
                }
            } else marker=next.toFloat()
            paint()
            listener?.invoke(v)
        }
    private var marker = -1f
    private var glide: android.animation.ValueAnimator? = null
    override fun onDetachedFromWindow() {
        glide?.end()
        glide=null
        super.onDetachedFromWindow()
    }
    var listener: ((Int) -> Unit)? = null
    /** Нажали уже выбранную вкладку. */
    var onReselect: ((Int) -> Unit)? = null

    private var navBottomInsetPx = 0

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setWillNotDraw(false)
        setPadding(0, ctx.dp(6), 0, ctx.dp(6))
        setBackgroundColor(AuraDesign.BG_DOCK)
        elevation = ctx.dp(10).toFloat()
        // Страховка: если родительский экран работает в edge-to-edge, сам фон PillNav
        // уходит за жестовую полосу, без обреза и чёрного зазора снизу.
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            val b = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars()).bottom
            applyBottomInset(b)
            insets
        }
    }

    /** Добавляет нижний системный отступ жестовой полосы, сохраняя фон на всю ширину и высоту до низа экрана. */
    fun applyBottomInset(bottomPx: Int) {
        val clamped = bottomPx.coerceAtLeast(0)
        val baseH = context.resources.getDimensionPixelSize(R.dimen.section_nav_height)
        val targetMinH = baseH + clamped
        if (clamped == navBottomInsetPx && paddingBottom == context.dp(6) + clamped && minimumHeight == targetMinH) return
        navBottomInsetPx = clamped
        minimumHeight = targetMinH
        setPadding(0, context.dp(6), 0, context.dp(6) + clamped)
        requestLayout()
    }

    fun setItems(list: List<Item>,initial:Int=selectedItemId) {
        items.clear(); items += list; removeAllViews(); views.clear(); badges.clear()
        for ((index, it) in list.withIndex()) {
            val box = FrameLayout(context)
            val cell = LinearLayout(context).apply {
                id = it.id
                orientation = VERTICAL; gravity = Gravity.CENTER
                list.getOrNull(index - 1)?.let { item -> nextFocusLeftId = item.id }
                list.getOrNull(index + 1)?.let { item -> nextFocusRightId = item.id }
                setPadding(0, context.dp(4), 0, context.dp(4))
                setOnFocusChangeListener { v, focused ->
                    v.foreground = if (focused) GradientDrawable().apply {
                        cornerRadius = context.dp(Ui.RADIUS_M).toFloat()
                        setColor(Color.TRANSPARENT)
                        setStroke(context.dp(2), Color.WHITE)
                    } else null
                }
                contentDescription = it.label
                isClickable = true; isFocusable = true
                setOnClickListener { v ->
                    v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                    selectedItemId = it.id
                }
                addView(ImageView(context).apply {
                    setImageResource(it.icon)
                    layoutParams = LayoutParams(context.dp(22), context.dp(22))
                })
                addView(TextView(context).apply {
                    text = if(resources.configuration.screenWidthDp < 380 || resources.configuration.fontScale > 1.1f)
                        when(it.id) {
                            R.id.nav_download -> "Сервисы"
                            R.id.nav_library -> "Моё"
                            R.id.nav_jobs -> "Файлы"
                            R.id.nav_settings -> "Опции"
                            else -> it.label
                        } else it.label
                    setTextColor(AuraDesign.TEXT_SECONDARY)
                    maxLines = 1
                    textSize = 11.5f
                    includeFontPadding = false
                    letterSpacing = -0.01f
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    gravity = Gravity.CENTER
                    typeface = androidx.core.content.res.ResourcesCompat.getFont(context,R.font.onest_semibold)
                    setPadding(0, context.dp(3), 0, 0)
                })
            }
            box.addView(cell, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER))
            val badge = TextView(context).apply {
                textSize = 10f; setTextColor(Color.WHITE); gravity = Gravity.CENTER; visibility = GONE
                background = AuraColors.drawable(context, context.dp(9).toFloat())
                setPadding(context.dp(4), 0, context.dp(4), 0)
            }
            box.addView(badge, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, context.dp(18), Gravity.TOP or Gravity.END).apply {
                marginEnd = context.dp(10); topMargin = context.dp(3)
            })
            addView(box, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
            views[it.id] = cell; badges[it.id] = badge
        }
        val id=list.firstOrNull { it.id==initial }?.id ?: list.firstOrNull()?.id ?: 0
        if(selectedItemId!=id) selectedItemId=id else paint()
    }

    fun setBadge(id: Int, count: Int) {
        badges[id]?.apply {
            val next = if (count > 0) VISIBLE else GONE
            if(visibility != next) visibility=next
            if(count>0 && text.toString()!=count.toString()) text=count.toString()
        }
    }

    fun linkToPlayer(playId: Int) {
        views.values.forEach { it.nextFocusUpId = playId }
    }

    fun focusSelected() { views[selectedItemId]?.requestFocus() }

    private fun paint() {
        val active = AuraDesign.readableAccent(context)
        val idle = 0xFFB8B2C8.toInt()
        val animate = isLaidOut && isShown && (android.os.Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled())
        for (it in items) {
            val cell = views[it.id] ?: continue
            val on = it.id == selectedItemId
            val icon = cell.getChildAt(0) as ImageView
            val label = cell.getChildAt(1) as TextView
            cell.isSelected = on
            // Подпись только у активной вкладки (INVISIBLE не меняет высоту панели).
            label.animate().withEndAction(null).cancel()
            icon.animate().cancel()
            if (animate) {
                if (on) {
                    if (label.visibility != VISIBLE) {
                        label.alpha = 0f
                        label.visibility = VISIBLE
                    }
                    label.animate().alpha(1f).setDuration(Ui.FAST).setInterpolator(Ui.curve()).start()
                    icon.animate().scaleX(1.06f).scaleY(1.06f).setDuration(Ui.FAST).setInterpolator(Ui.curve()).start()
                } else {
                    if (label.visibility == VISIBLE) {
                        label.animate().alpha(0f).setDuration(Ui.FAST).setInterpolator(Ui.curve())
                            .withEndAction { label.visibility = INVISIBLE; label.alpha = 1f }.start()
                    }
                    icon.animate().scaleX(1f).scaleY(1f).setDuration(Ui.FAST).setInterpolator(Ui.curve()).start()
                }
            } else {
                label.visibility = if (on) VISIBLE else INVISIBLE
                label.alpha = 1f
                icon.scaleX = if (on) 1.06f else 1f
                icon.scaleY = if (on) 1.06f else 1f
            }
            label.setTextColor(if (on) active else idle)
            icon.setColorFilter(if (on) active else idle)
            cell.background = null
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // Subtle top hairline
        canvas.drawLine(0f, hairlinePaint.strokeWidth / 2f, w, hairlinePaint.strokeWidth / 2f, hairlinePaint)

        // Soft radial lavender top-glow behind the active tab icon
        val activeIndex = items.indexOfFirst { it.id == selectedItemId }
        if (activeIndex >= 0 && items.isNotEmpty()) {
            val slotW = w / items.size
            val cx = slotW * ((if(marker>=0f) marker else activeIndex.toFloat()) + 0.5f)
            val contentH = (h - navBottomInsetPx).coerceAtLeast(context.dp(48).toFloat())
            val cy = contentH * 0.38f
            val r = maxOf(slotW * 0.56f, context.dp(34).toFloat())
            val tint=CosmicAuroraHeaderView.sharedCoverColors?.firstOrNull() ?: 0xff8b5cf6.toInt()
            if (cy != glowCy || r != glowR || glowTint!=tint) {
                glowTint=tint
                val glow=androidx.core.graphics.ColorUtils.blendARGB(0xff8b5cf6.toInt(),tint,0.46f)
                activeAccentPaint.color=androidx.core.graphics.ColorUtils.blendARGB(glow,Color.WHITE,0.48f)
                glowCy = cy; glowR = r
                activeGlowPaint.shader = RadialGradient(
                    0f, cy, r,
                    intArrayOf(androidx.core.graphics.ColorUtils.setAlphaComponent(glow,82),androidx.core.graphics.ColorUtils.setAlphaComponent(glow,36),androidx.core.graphics.ColorUtils.setAlphaComponent(glow,0)),
                    floatArrayOf(0f, 0.48f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.save()
            canvas.translate(cx,0f)
            canvas.drawCircle(0f,cy,r,activeGlowPaint)
            canvas.restore()

            // Crisp soft top indicator shimmer centered over active tab
            val barHalf = (slotW * 0.22f).coerceAtMost(context.dp(18).toFloat())
            val barH = context.dp(2).toFloat()
            canvas.drawRoundRect(cx - barHalf, 0f, cx + barHalf, barH, barH, barH, activeAccentPaint)
        }
    }
}

/** Тонкая полоска прогресса (2dp) в градиенте ауры для мини-плеера. */
class AuraProgressLine @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x1AFFFFFF }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    var progress: Float = 0f
        set(v) {
            val clamped = v.coerceIn(0f, 1f)
            if (field != clamped) {
                field = clamped
                invalidate()
            }
        }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        if (w > 0) {
            fillPaint.shader = LinearGradient(
                0f, 0f, w.toFloat(), 0f,
                intArrayOf(AuraColors.c1(context), AuraColors.c2(context), AuraColors.c3(context)),
                null,
                Shader.TileMode.CLAMP
            )
        }
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        c.drawRect(0f, 0f, w, h, trackPaint)
        if (progress > 0f) {
            c.drawRect(0f, 0f, w * progress, h, fillPaint)
        }
    }
}

/** Полноразмерная стеклянная заливка прогресса по всей высоте мини-плеера (усиливается при перемотке пальцем). */
class AuraMiniFillView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var shaderW = -1
    private var shaderScrub = false

    var progress: Float = 0f
        set(v) {
            val clamped = v.coerceIn(0f, 1f)
            if (field != clamped) {
                field = clamped
                invalidate()
            }
        }

    var scrubbing: Boolean = false
        set(v) {
            if (field != v) {
                field = v
                shaderW = -1
                invalidate()
            }
        }

    private fun ensureShader(w: Int) {
        if (w <= 0 || (shaderW == w && shaderScrub == scrubbing)) return
        shaderW = w
        shaderScrub = scrubbing
        val a1 = if (scrubbing) 0x52 else 0x24
        val a2 = if (scrubbing) 0x48 else 0x1E
        val a3 = if (scrubbing) 0x58 else 0x28
        val c1 = androidx.core.graphics.ColorUtils.setAlphaComponent(AuraColors.c1(context), a1)
        val c2 = androidx.core.graphics.ColorUtils.setAlphaComponent(AuraColors.c2(context), a2)
        val c3 = androidx.core.graphics.ColorUtils.setAlphaComponent(AuraColors.c3(context), a3)
        fillPaint.shader = LinearGradient(0f, 0f, w.toFloat(), 0f, intArrayOf(c1, c2, c3), null, Shader.TileMode.CLAMP)
        edgePaint.color = if (scrubbing) 0xCCFFFFFF.toInt() else 0x48C084FC
    }

    override fun onDraw(c: Canvas) {
        val w = width
        val h = height.toFloat()
        if (w <= 0 || h <= 0f || progress <= 0f) return
        ensureShader(w)
        val x = w * progress
        c.drawRect(0f, 0f, x, h, fillPaint)
        val edgeW = context.dp(if (scrubbing) 2 else 1).toFloat()
        c.drawRect((x - edgeW).coerceAtLeast(0f), 0f, x, h, edgePaint)
    }
}

/** Стеклянные строки-скелетоны для подгрузки списков (аниматор отменяется при detach). */
object AuraSkeleton {
    private class Row(ctx: Context) : LinearLayout(ctx) {
        private var pulse: ValueAnimator? = null

        init {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = ctx.dp(68)
            setPadding(ctx.dp(10), ctx.dp(8), ctx.dp(10), ctx.dp(8))
            addView(View(ctx).apply {
                background = GradientDrawable().apply {
                    cornerRadius = ctx.dp(12).toFloat()
                    setColor(0x24FFFFFF)
                    setStroke(ctx.dp(1), 0x18FFFFFF)
                }
            }, LayoutParams(ctx.dp(52), ctx.dp(52)))
            addView(LinearLayout(ctx).apply {
                orientation = VERTICAL
                addView(View(ctx).apply {
                    background = GradientDrawable().apply {
                        cornerRadius = ctx.dp(7).toFloat()
                        setColor(0x28FFFFFF)
                    }
                }, LayoutParams(ctx.dp(168), ctx.dp(14)))
                addView(View(ctx).apply {
                    background = GradientDrawable().apply {
                        cornerRadius = ctx.dp(5).toFloat()
                        setColor(0x18FFFFFF)
                    }
                }, LayoutParams(ctx.dp(108), ctx.dp(10)).apply { topMargin = ctx.dp(8) })
            }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = ctx.dp(14) })
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            pulse?.cancel()
            pulse = ValueAnimator.ofFloat(0.35f, 0.75f).apply {
                duration = 850L
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
                interpolator = android.view.animation.AccelerateDecelerateInterpolator()
                addUpdateListener { alpha = it.animatedValue as Float }
                start()
            }
        }

        override fun onVisibilityAggregated(isVisible: Boolean) {
            super.onVisibilityAggregated(isVisible)
            if (isVisible) pulse?.resume() else pulse?.pause()
        }

        override fun onDetachedFromWindow() {
            pulse?.cancel()
            pulse = null
            super.onDetachedFromWindow()
        }
    }

    fun fill(container: android.view.ViewGroup, count: Int = 6) {
        container.removeAllViews()
        repeat(count) { container.addView(Row(container.context)) }
    }
}
