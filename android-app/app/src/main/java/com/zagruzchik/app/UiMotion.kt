package com.zagruzchik.app

import android.animation.ValueAnimator
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import androidx.core.view.isVisible

/**
 * Единый ритм и токены интерфейса (блок «швы», сборка 247).
 * Раньше длительности, кривые, радиусы и цвета были разбросаны числами по файлам:
 * вкладки 200/220, шиты 200, полёт 260/200, строки 80/100/120, один розовый в трёх вариантах.
 * Теперь: три длительности, одна кривая, цвета и радиусы из одного места.
 * Overshoot остаётся только сердцу/лайку — там он к месту.
 */
internal object Ui {
    // Длительности: быстрое (нажатия, строки), обычное (шиты, мини-плеер, поиск), медленное (экраны, полёт обложки).
    const val FAST = 140L
    const val NORMAL = 210L
    const val SLOW = 260L

    // Цвета текста и акцента — раньше захардкожены в десятках мест.
    const val TEXT = 0xFFF8F7FC.toInt()
    const val MUTED = 0xFFB8B3C8.toInt()
    const val PINK = 0xFFFF4F9A.toInt() // тот же розовый, что Aura.PINK; варианты FF4D94/EC4899 сведены сюда
    // Build 257: единый фирменный фиолетовый. Кислотные C084FC/8B5CF6/8B5CF6
    // в разных меню не сочетались (Danil) — сведены к этим трём токенам.
    const val VIOLET = 0xFF8B5CF6.toInt()
    const val VIOLET_DEEP = 0xFF7C3AED.toInt()
    const val LAVENDER = 0xFFC4B5FD.toInt()
    const val VIOLET_SOFT = 0xFFC084FC.toInt()

    // Радиусы и базовый отступ страницы.
    const val RADIUS_S = 12
    const val RADIUS_M = 16
    const val RADIUS_L = 22
    const val RADIUS_XL = 28
    const val PAD = 16

    /** Одна кривая на весь интерфейс. */
    fun curve() = DecelerateInterpolator(1.6f)

    private fun animatorsOn() =
        android.os.Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled()

    /** Появление снизу со сдвигом и проявлением (мини-плеер, поиск). Контент под view не прыгает: место резервирует вызывающий. */
    fun slideIn(v: View, shiftDp: Int = 16) {
        v.animate().cancel()
        if (!animatorsOn()) { v.isVisible = true; v.alpha = 1f; v.translationY = 0f; return }
        if (!v.isVisible) {
            v.isVisible = true
            v.alpha = 0f
            v.translationY = v.context.dp(shiftDp).toFloat()
        }
        v.animate().alpha(1f).translationY(0f).setDuration(NORMAL).setInterpolator(curve())
            .withEndAction { v.alpha = 1f; v.translationY = 0f }.start()
    }

    /** Исчезновение сдвигом вниз; [end] вызывается после анимации (там прячем view и отпускаем резерв места). */
    fun slideOut(v: View, shiftDp: Int = 16, end: () -> Unit) {
        v.animate().cancel()
        if (!animatorsOn() || !v.isVisible) { end(); return }
        v.animate().alpha(0f).translationY(v.context.dp(shiftDp).toFloat())
            .setDuration(NORMAL).setInterpolator(curve())
            .withEndAction { v.alpha = 1f; v.translationY = 0f; end() }.start()
    }

    /**
     * Плавное раскрытие по высоте (поиск вырастает из шапки, а не срезается).
     * Высоту меряем один раз, анимируем layoutParams; в конце возвращаем WRAP_CONTENT.
     */
    fun expand(v: View) {
        v.animate().cancel()
        if (v.isVisible && v.height > 0) return
        v.isVisible = true
        if (!animatorsOn()) return
        val parent = v.parent as? ViewGroup
        val widthSpec = if (parent != null && parent.width > 0)
            View.MeasureSpec.makeMeasureSpec(parent.width - parent.paddingLeft - parent.paddingRight, View.MeasureSpec.EXACTLY)
        else View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        v.measure(widthSpec, View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        val target = v.measuredHeight
        if (target <= 0) return
        val lp = v.layoutParams
        lp.height = 0
        v.layoutParams = lp
        v.alpha = 0f
        ValueAnimator.ofInt(0, target).apply {
            duration = NORMAL
            interpolator = curve()
            addUpdateListener {
                lp.height = it.animatedValue as Int
                v.layoutParams = lp
                v.alpha = it.animatedFraction
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: android.animation.Animator) {
                    lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                    v.layoutParams = lp
                    v.alpha = 1f
                }
            })
            start()
        }
    }

    private val heightAnims = java.util.WeakHashMap<View, ValueAnimator>()

    /**
     * Мини-плеер в колонке главного экрана: высота растёт/сжимается плавно,
     * страницы над ним не прыгают рывком, а сдвигаются вместе с анимацией.
     */
    fun expandTo(v: View, heightDp: Int) {
        val target = v.context.dp(heightDp)
        if (v.isVisible && v.layoutParams.height == target && heightAnims[v]?.isRunning != true) return
        heightAnims.remove(v)?.cancel()
        v.isVisible = true
        if (!animatorsOn()) { v.layoutParams.height = target; v.alpha = 1f; v.requestLayout(); return }
        val from = v.height
        if (v.alpha >= 0.99f && from == 0) v.alpha = 0f
        val startAlpha = v.alpha
        val anim = ValueAnimator.ofInt(from, target).apply {
            duration = NORMAL
            interpolator = curve()
            addUpdateListener {
                v.layoutParams.height = it.animatedValue as Int
                v.requestLayout()
                v.alpha = startAlpha + (1f - startAlpha) * it.animatedFraction
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: android.animation.Animator) {
                    if (heightAnims[v] === a) heightAnims.remove(v)
                    v.alpha = 1f
                }
            })
            start()
        }
        heightAnims[v] = anim
    }

    fun collapseToGone(v: View) {
        if (!v.isVisible) return
        heightAnims.remove(v)?.cancel()
        if (!animatorsOn()) { v.isVisible = false; v.layoutParams.height = 0; v.alpha = 1f; return }
        val from = v.height
        val startAlpha = v.alpha
        val anim = ValueAnimator.ofInt(from, 0).apply {
            duration = NORMAL
            interpolator = curve()
            addUpdateListener {
                v.layoutParams.height = it.animatedValue as Int
                v.requestLayout()
                v.alpha = startAlpha * (1f - it.animatedFraction)
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: android.animation.Animator) {
                    if (heightAnims[v] === a) heightAnims.remove(v)
                    v.isVisible = false
                    v.alpha = 1f
                }
            })
            start()
        }
        heightAnims[v] = anim
    }

    /** Плавное сворачивание по высоте; [end] — после анимации (там прячем и чистим). */
    fun collapse(v: View, end: () -> Unit) {
        if (!v.isVisible || !animatorsOn()) { end(); return }
        val start = v.height
        if (start <= 0) { end(); return }
        val lp = v.layoutParams
        ValueAnimator.ofInt(start, 0).apply {
            duration = NORMAL
            interpolator = curve()
            addUpdateListener {
                lp.height = it.animatedValue as Int
                v.layoutParams = lp
                v.alpha = 1f - it.animatedFraction
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: android.animation.Animator) {
                    lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                    v.layoutParams = lp
                    v.alpha = 1f
                    end()
                }
            })
            start()
        }
    }
}
