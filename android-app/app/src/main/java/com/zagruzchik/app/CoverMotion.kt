package com.zagruzchik.app

import android.app.Activity
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.core.view.doOnPreDraw

/**
 * Плавный переход между экранами вокруг обложки.
 * Сам экран мягко проявляется/растворяется, а обложка «перелетает»
 * из мини-плеера (или карточки) на своё место и обратно — без резких срезов.
 */
internal object CoverMotion {
    fun origin(v: View): IntArray {
        val xy = IntArray(2)
        v.getLocationOnScreen(xy)
        return intArrayOf(xy[0] + v.width / 2, xy[1] + v.height / 2, v.width)
    }

    private fun animatorsOn() =
        Build.VERSION.SDK_INT < 26 || android.animation.ValueAnimator.areAnimatorsEnabled()

    private fun content(a: Activity): View? = a.findViewById(android.R.id.content)

    /** Вход на экран без обложки (эквалайзер, импорт): то же мягкое проявление, что у коллекции. */
    fun enterContent(a: Activity) {
        if (!animatorsOn()) return
        content(a)?.let { c ->
            c.animate().cancel()
            c.alpha = 0f
            c.translationY = a.dp(10).toFloat()
            c.animate().alpha(1f).translationY(0f).setDuration(Ui.SLOW)
                .setInterpolator(Ui.curve())
                .withEndAction { c.alpha = 1f; c.translationY = 0f }.start()
        }
    }

    /** Вход на экран: содержимое проявляется снизу вверх, обложка прилетает из исходной точки. */
    fun enter(a: Activity, v: ImageView) {
        if (!animatorsOn()) return
        // Раньше появлялась только обложка, а фон и кнопки возникали рывком.
        content(a)?.let { c ->
            c.animate().cancel()
            c.alpha = 0f
            c.translationY = a.dp(10).toFloat()
            c.animate().alpha(1f).translationY(0f).setDuration(Ui.SLOW)
                .setInterpolator(Ui.curve())
                .withEndAction { c.alpha = 1f; c.translationY = 0f }.start()
        }
        if (!a.intent.hasExtra("discOrigin")) return
        // Цель скрыта (например, hero артиста без фото): полёту некуда лететь, экран уже проявился мягко.
        if (v.visibility == View.GONE) return
        // Картинка обложки часто ещё не загрузилась к первому кадру, и полёт просто не стартовал.
        // Прячем обложку и ждём картинку до ~300 мс; не дождались — показываем как есть.
        v.visibility = View.INVISIBLE
        var tries = 0
        fun attempt() {
            if (a.isFinishing || a.isDestroyed) { v.visibility = View.VISIBLE; return }
            if (fly(a, v, false) {}) return
            if (++tries >= 6) { v.visibility = View.VISIBLE; return }
            v.postDelayed({ attempt() }, 50L)
        }
        a.window.decorView.doOnPreDraw { attempt() }
    }

    /**
     * Уход с экрана тем же движением, что вход: обложка улетает обратно в карточку,
     * из которой открыли; нет исходной точки или обложка уехала за экран — мягкое растворение.
     * Раньше возврат из коллекции был срезом finish() + overridePendingTransition(0,0).
     */
    fun exit(a: Activity, v: ImageView?, end: () -> Unit): Boolean {
        if (v != null && v.isShown && onScreen(a, v) && fly(a, v, true, end)) return true
        return fadeOut(a, end)
    }

    /** Обложка реально в кадре: если пользователь ушёл скроллом вниз, полёт через весь экран выглядит как глюк. */
    private fun onScreen(a: Activity, v: View): Boolean {
        val r = android.graphics.Rect()
        if (!v.getGlobalVisibleRect(r)) return false
        val decor = a.window.decorView
        return r.intersect(0, 0, decor.width, decor.height) && r.height() > v.height / 2
    }

    /** Уход с экрана без полёта обложки (открывали не из мини-плеера): мягкое растворение. */
    fun fadeOut(a: Activity, end: () -> Unit): Boolean {
        if (!animatorsOn()) return false
        val c = content(a) ?: return false
        c.animate().cancel()
        c.animate().alpha(0f).translationY(a.dp(10).toFloat()).setDuration(Ui.NORMAL)
            .setInterpolator(Ui.curve())
            .withEndAction { if (!a.isDestroyed) end() }.start()
        return true
    }

    fun fly(a: Activity, v: ImageView, reverse: Boolean, end: () -> Unit): Boolean {
        val from = a.intent.getIntArrayExtra("discOrigin")?.takeIf { it.size == 3 && it[2] > 0 } ?: return false
        if (!animatorsOn()) return false
        // isShown не проверяем: при входе обложка специально спрятана, пока ждёт картинку.
        if (!v.isAttachedToWindow || v.width <= 0 || v.height <= 0 || v.drawable == null || v.alpha < 0.1f) return false
        val root = a.window.decorView as? ViewGroup ?: return false
        val pos = IntArray(2)
        val frame = IntArray(2)
        root.getLocationOnScreen(pos)
        val host = v.parent as? View ?: return false
        host.getLocationOnScreen(frame)
        frame[0] += v.left - host.scrollX
        frame[1] += v.top - host.scrollY
        val image = v.drawable.constantState?.newDrawable(a.resources)?.mutate() ?: return false
        val ghost = ImageView(a).apply {
            scaleType = v.scaleType
            setImageDrawable(image)
            rotation = v.rotation
            alpha = v.alpha // призрак не ярче самой обложки — без вспышки в начале полёта
            clipToOutline = v.clipToOutline
            outlineProvider = v.outlineProvider
            layout(frame[0] - pos[0], frame[1] - pos[1], frame[0] - pos[0] + v.width, frame[1] - pos[1] + v.height)
        }
        val dx = from[0] - frame[0] - v.width / 2f
        val dy = from[1] - frame[1] - v.height / 2f
        val scale = (from[2].toFloat() / v.width).coerceIn(0.08f, 1f)
        if (!reverse) {
            ghost.translationX = dx; ghost.translationY = dy
            ghost.scaleX = scale; ghost.scaleY = scale
        }
        root.overlay.add(ghost)
        v.visibility = View.INVISIBLE
        // При уходе экран растворяется синхронно с полётом, а не срезается в конце.
        // Прозрачность обратно не возвращаем: следом end() закрывает экран.
        if (reverse) content(a)?.let { c ->
            c.animate().cancel()
            c.animate().alpha(0f).setDuration(Ui.NORMAL)
                .setInterpolator(Ui.curve()).start()
        }
        var finished = false
        fun finishFlight() {
            if (finished) return
            finished = true
            root.overlay.remove(ghost)
            v.visibility = View.VISIBLE
            if (!a.isDestroyed) end()
        }
        ghost.animate().translationX(if (reverse) dx else 0f).translationY(if (reverse) dy else 0f)
            .scaleX(if (reverse) scale else 1f).scaleY(if (reverse) scale else 1f)
            .alpha(if (reverse) ghost.alpha else 1f)
            .setDuration(if (reverse) Ui.NORMAL else Ui.SLOW)
            .setInterpolator(Ui.curve())
            .setListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) = finishFlight()
                override fun onAnimationCancel(animation: android.animation.Animator) = finishFlight()
            }).start()
        return true
    }
}
