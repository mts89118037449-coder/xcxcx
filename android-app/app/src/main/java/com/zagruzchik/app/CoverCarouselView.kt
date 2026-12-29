package com.zagruzchik.app

import android.animation.ValueAnimator
import android.content.Context
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import com.google.android.material.imageview.ShapeableImageView
import com.google.android.material.shape.ShapeAppearanceModel
import kotlin.math.abs

/**
 * Чистая JVM-математика физической карусели обложек (стиль Poweramp):
 * плавное масштабирование/прозрачность соседних карточек, резиновый край (rubber-band)
 * при отсутствии трека и порог фиксации свайпа по дистанции или скорости флинга.
 */
object CoverCarouselMath {
    const val PEEK_SCALE = 0.86f
    const val PEEK_ALPHA = 0.44f
    const val COMMIT_FRACTION = 0.28f
    const val FLING_VELOCITY_PX_S = 750f
    const val RUBBER_BAND_FACTOR = 0.24f

    fun sideScale(progress: Float): Float {
        val p = abs(progress).coerceIn(0f, 1f)
        return PEEK_SCALE + (1f - PEEK_SCALE) * p
    }

    fun centerScale(progress: Float): Float {
        val p = abs(progress).coerceIn(0f, 1f)
        return 1f - (1f - PEEK_SCALE) * p
    }

    fun sideAlpha(progress: Float): Float {
        val p = abs(progress).coerceIn(0f, 1f)
        return PEEK_ALPHA + (1f - PEEK_ALPHA) * p
    }

    fun centerAlpha(progress: Float): Float {
        val p = abs(progress).coerceIn(0f, 1f)
        return 1f - (1f - PEEK_ALPHA) * p
    }

    fun dampedDrag(rawDx: Float, hasPrev: Boolean, hasNext: Boolean): Float = when {
        rawDx > 0f && !hasPrev -> rawDx * RUBBER_BAND_FACTOR
        rawDx < 0f && !hasNext -> rawDx * RUBBER_BAND_FACTOR
        else -> rawDx
    }

    fun shouldCommit(dragX: Float, stridePx: Float, velocityX: Float, hasTarget: Boolean): Boolean {
        if (!hasTarget || stridePx <= 1f) return false
        if (abs(dragX) >= stridePx * COMMIT_FRACTION) return true
        // Флинг засчитываем, если скорость направлена в ту же сторону (или свайп едва начался).
        val fastEnough = abs(velocityX) >= FLING_VELOCITY_PX_S
        val aligned = dragX == 0f || (dragX * velocityX > 0f)
        return fastEnough && aligned
    }
}

/**
 * Физическая карусель обложек (prev | current | next) в духе Poweramp:
 * края соседних обложек аккуратно выглядывают по бокам экрана, все три карточки
 * синхронно едут 1:1 за пальцем с масштабированием и затуханием, а при переключении
 * плавно перетекают без вспышек и серых заглушек.
 */
class CoverCarouselView @JvmOverloads constructor(
    ctx: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(ctx, attrs) {

    private val gapPx = ctx.dp(18).toFloat()
    private val cornerPx = ctx.dp(24).toFloat()
    private val easeOut = PathInterpolator(0.22f, 1f, 0.36f, 1f)

    private var centerView: View? = null
    private var prevTrackKey: String? = null
    private var nextTrackKey: String? = null
    var hasPrev: Boolean = false
        private set
    var hasNext: Boolean = false
        private set

    private var sidePx: Int = 0
    private var stridePx: Float = 1f
    private var dragX: Float = 0f
    private var activeAnim: ValueAnimator? = null
    private var prevPalette: IntArray? = null
    private var nextPalette: IntArray? = null
    private val palettePool = java.util.concurrent.Executors.newSingleThreadExecutor()

    /** Колбэк прогресса перетаскивания (-1..+1): двигает камеру авроры и слегка приглушает заголовок. */
    var onDragProgress: ((Float) -> Unit)? = null

    /** Колбэк живой интерполяции палитры спирали при свайпе к соседней обложке. */
    var onSwipePalette: ((neighborPalette: IntArray, fraction: Float) -> Unit)? = null

    private fun makeSideCard(): ShapeableImageView = ShapeableImageView(ctx).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        shapeAppearanceModel = ShapeAppearanceModel.builder()
            .setAllCornerSizes(cornerPx)
            .build()
        elevation = ctx.dp(4).toFloat()
        visibility = View.GONE
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private val prevCard = makeSideCard()
    private val nextCard = makeSideCard()

    init {
        clipChildren = false
        clipToPadding = false
        addView(prevCard, LayoutParams(0, 0, Gravity.CENTER))
        addView(nextCard, LayoutParams(0, 0, Gravity.CENTER))
    }

    /** Привязывает центральную рамку (`npCoverFrame`), не ломая существующие View/CoverStyleOverlay. */
    fun attachCenter(frame: View) {
        if (centerView === frame) return
        centerView?.let { removeView(it) }
        (frame.parent as? ViewGroup)?.removeView(frame)
        centerView = frame
        addView(frame, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        updateGeometry(width, height)
    }

    /** Обновляет геометрию квадратов по меньшей стороне контейнера. */
    fun updateGeometry(w: Int, h: Int) {
        val maxW = if (w > ctx.dp(240)) w - ctx.dp(48) else w
        val side = minOf(maxW, h).coerceAtLeast(0)
        if (side <= 0) return
        if (side != sidePx) {
            sidePx = side
            stridePx = side + gapPx
            listOf(prevCard, nextCard).forEach { card ->
                card.layoutParams = (card.layoutParams as LayoutParams).apply {
                    width = side
                    height = side
                    gravity = Gravity.CENTER
                }
            }
            centerView?.let { c ->
                c.layoutParams = (c.layoutParams as LayoutParams).apply {
                    width = side
                    height = side
                    gravity = Gravity.CENTER
                }
            }
        }
        applyPositions()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateGeometry(w, h)
    }

    /** Обновляет соседние обложки (только при смене ключа трека, без лишнего мигания). */
    fun bindAdjacent(prev: Track?, next: Track?) {
        hasPrev = prev != null
        hasNext = next != null

        val pKey = prev?.let { Library.key(it) + "|" + it.cover.orEmpty() }
        if (pKey != prevTrackKey) {
            prevTrackKey = pKey
            prevPalette = null
            if (prev != null) {
                prevCard.visibility = View.VISIBLE
                Images.intoTrack(prevCard, prev, R.drawable.ph_cover) { bmp ->
                    val cached = Images.cachedAuroraPalette(bmp)
                    if (cached != null) {
                        if (prevTrackKey == pKey) prevPalette = cached
                    } else palettePool.execute {
                        val pal = runCatching { Images.auroraPalette(bmp) }.getOrNull() ?: return@execute
                        post { if (prevTrackKey == pKey) prevPalette = pal }
                    }
                }
            } else {
                prevCard.visibility = View.GONE
            }
        }

        val nKey = next?.let { Library.key(it) + "|" + it.cover.orEmpty() }
        if (nKey != nextTrackKey) {
            nextTrackKey = nKey
            nextPalette = null
            if (next != null) {
                nextCard.visibility = View.VISIBLE
                Images.intoTrack(nextCard, next, R.drawable.ph_cover) { bmp ->
                    val cached = Images.cachedAuroraPalette(bmp)
                    if (cached != null) {
                        if (nextTrackKey == nKey) nextPalette = cached
                    } else palettePool.execute {
                        val pal = runCatching { Images.auroraPalette(bmp) }.getOrNull() ?: return@execute
                        post { if (nextTrackKey == nKey) nextPalette = pal }
                    }
                }
            } else {
                nextCard.visibility = View.GONE
            }
        }

        prevCard.visibility = if (hasPrev) View.VISIBLE else View.GONE
        nextCard.visibility = if (hasNext) View.VISIBLE else View.GONE
        applyPositions()
    }

    fun currentStridePx(): Float = stridePx.coerceAtLeast(1f)

    /** Непрерывный сдвиг 1:1 за пальцем (с резиновым краем при отсутствии соседнего трека). */
    fun setRawDragX(rawDx: Float) {
        activeAnim?.cancel()
        activeAnim = null
        dragX = CoverCarouselMath.dampedDrag(rawDx, hasPrev, hasNext)
        applyPositions()
    }

    /** Плавный довод переключения на соседний трек (210 мс), затем сброс в центр без вспышки. */
    fun animateCommit(toNext: Boolean, onCommitted: () -> Unit) {
        activeAnim?.cancel()
        val target = if (toNext) -currentStridePx() else currentStridePx()
        val start = dragX
        activeAnim = ValueAnimator.ofFloat(start, target).apply {
            duration = 210L
            interpolator = easeOut
            addUpdateListener {
                dragX = it.animatedValue as Float
                applyPositions()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: android.animation.Animator) { cancelled = true }
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    activeAnim = null
                    if (cancelled) return
                    onCommitted()
                    dragX = 0f
                    applyPositions()
                }
            })
            start()
        }
    }

    /** Упругий возврат в центр при отменённом свайпе. */
    fun animateSnapBack() {
        activeAnim?.cancel()
        val start = dragX
        if (abs(start) < 0.5f) {
            dragX = 0f
            applyPositions()
            return
        }
        activeAnim = ValueAnimator.ofFloat(start, 0f).apply {
            duration = 200L
            interpolator = easeOut
            addUpdateListener {
                dragX = it.animatedValue as Float
                applyPositions()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    activeAnim = null
                    dragX = 0f
                    applyPositions()
                }
            })
            start()
        }
    }

    /** Короткий направленный перелёт при нажатии кнопок ⏮ / ⏭. */
    fun animateProgrammaticStep(toNext: Boolean) {
        activeAnim?.cancel()
        val startOffset = (if (toNext) 1f else -1f) * ctx.dp(42).toFloat()
        dragX = startOffset
        applyPositions()
        animateSnapBack()
    }

    /** Сбрасывает текущее смещение карусели в центр без анимации. */
    fun resetSwipeState() {
        activeAnim?.cancel()
        activeAnim = null
        dragX = 0f
        applyPositions()
    }

    private fun applyPositions() {
        val stride = currentStridePx()
        val frac = (dragX / stride).coerceIn(-1f, 1f)
        val c = centerView

        c?.apply {
            translationX = dragX
            val s = CoverCarouselMath.centerScale(frac)
            scaleX = s
            scaleY = s
            alpha = CoverCarouselMath.centerAlpha(frac)
        }

        if (hasPrev) {
            prevCard.translationX = -stride + dragX
            val pFrac = if (frac > 0f) frac else 0f
            val s = CoverCarouselMath.sideScale(pFrac)
            prevCard.scaleX = s
            prevCard.scaleY = s
            prevCard.alpha = CoverCarouselMath.sideAlpha(pFrac)
        }

        if (hasNext) {
            nextCard.translationX = stride + dragX
            val nFrac = if (frac < 0f) -frac else 0f
            val s = CoverCarouselMath.sideScale(nFrac)
            nextCard.scaleX = s
            nextCard.scaleY = s
            nextCard.alpha = CoverCarouselMath.sideAlpha(nFrac)
        }

        onDragProgress?.invoke(frac)
        when {
            frac < -0.02f && nextPalette != null -> onSwipePalette?.invoke(nextPalette!!, (-frac).coerceIn(0f, 1f))
            frac > 0.02f && prevPalette != null -> onSwipePalette?.invoke(prevPalette!!, frac.coerceIn(0f, 1f))
        }
    }

    override fun onDetachedFromWindow() {
        activeAnim?.cancel()
        activeAnim = null
        palettePool.shutdownNow()
        super.onDetachedFromWindow()
    }

    private val ctx: Context get() = context
}
