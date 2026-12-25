package com.zagruzchik.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.util.AttributeSet
import android.widget.ImageView

/**
 * build 257: картинка, которая книзу растворяется в прозрачность —
 * под ней видна живая аврора, а не твёрдый цвет.
 *
 * Раньше страница исполнителя заканчивалась градиентом fade_to_surface
 * в colorSurface: прямая линия снизу кадра, анимация торчала из-под него
 * (отзыв Danil). Градиент в твёрдый цвет не может совпасть с живой
 * анимацией в принципе. Здесь альфа самой картинки сходит на нет
 * длинным плавным переходом, границы не существует.
 */
class FadeBottomImageView @JvmOverloads constructor(
    ctx: Context,
    attrs: AttributeSet? = null,
) : ImageView(ctx, attrs) {

    /** Доля высоты сверху, где картинка ещё полностью непрозрачна. */
    var fadeStart: Float = 0.45f

    private val maskPaint = Paint().apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    }
    private var maskShader: Shader? = null
    private var maskHeight: Int = 0

    override fun onDraw(canvas: Canvas) {
        if (drawable == null || width == 0 || height == 0) {
            super.onDraw(canvas)
            return
        }
        if (maskShader == null || maskHeight != height) {
            maskHeight = height
            maskShader = LinearGradient(
                0f, height * fadeStart, 0f, height.toFloat(),
                intArrayOf(0xFFFFFFFF.toInt(), 0xB3FFFFFF.toInt(), 0x4DFFFFFF, 0x00FFFFFF),
                floatArrayOf(0f, 0.45f, 0.8f, 1f),
                Shader.TileMode.CLAMP,
            )
            maskPaint.shader = maskShader
        }
        val save = canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
        super.onDraw(canvas)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), maskPaint)
        canvas.restoreToCount(save)
    }
}
