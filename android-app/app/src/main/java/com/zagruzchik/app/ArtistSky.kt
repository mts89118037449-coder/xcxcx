package com.zagruzchik.app

import android.app.Activity
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.text.TextUtils
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import kotlin.math.*

/**
 * Карта связей исполнителей за неделю (AuraDesign, build 260).
 * Соединяет артистов с общими тегами; крупные контрастные подписи и мягкое свечение без каши.
 */
internal class ArtistSky(private val host: Activity, week: List<Track>) : FrameLayout(host) {
    private val groups = week.filter { it.artist.isNotBlank() }
        .groupBy { Library.mainArtist(it.artist) }
        .entries.sortedByDescending { it.value.size }.take(7)
    private val tags = groups.map { entry ->
        entry.value.flatMap(Tags::of).filterNot {
            it in setOf("иностранный", "русский", "русская", "explicit")
        }.toSet()
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = host.dp(1).coerceAtLeast(1) * 1.4f
        strokeCap = Paint.Cap.ROUND
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val accent = AuraDesign.accent(host)
    private val accent2 = AuraDesign.accent2(host)

    init {
        setWillNotDraw(false)
        groups.forEachIndexed { index, group ->
            val primary = index == 0
            val node = TextView(host).apply {
                text = group.key
                contentDescription = "${group.key}, песен за неделю: ${group.value.size}"
                textSize = if (primary) 14.5f else 13f
                typeface = ResourcesCompat.getFont(host, if (primary) R.font.onest_bold else R.font.onest_semibold)
                setTextColor(AuraDesign.TEXT_PRIMARY)
                gravity = Gravity.CENTER
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setPadding(host.dp(10), host.dp(4), host.dp(10), host.dp(4))
                background = AuraDesign.rippleCard(
                    host,
                    radiusDp = 18,
                    fill = if (primary) ColorUtils.setAlphaComponent(accent, 0x7A) else AuraDesign.SURFACE_ELEVATED,
                    stroke = if (primary) ColorUtils.blendARGB(accent, Color.WHITE, 0.50f) else ColorUtils.setAlphaComponent(AuraDesign.ACCENT_LAVENDER, 0x66),
                )
                setOnClickListener {
                    showChoiceSheet(host, group.key, group.value.map { it.title to it.artist }) { selected ->
                        Playback.playQueue(host, group.value.map { Playback.QItem(it, Library.localFor(it), it.url) }, selected)
                    }
                }
            }
            addView(node, LayoutParams(1, host.dp(56)))
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        for (i in groups.indices) getChildAt(i).layoutParams.width = (w * .33f).toInt().coerceAtLeast(host.dp(92))
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        groups.indices.forEach { i ->
            val v = getChildAt(i)
            val angle = (i - 1) * 2 * PI / maxOf(1, groups.size - 1) - PI / 2
            val x = width * (.5 + if (i == 0) 0.0 else .34 * cos(angle))
            val y = height * (.5 + if (i == 0) 0.0 else .36 * sin(angle))
            val left = (x - v.measuredWidth / 2).toInt().coerceIn(host.dp(4), (width - v.measuredWidth - host.dp(4)).coerceAtLeast(host.dp(4)))
            val top = (y - v.measuredHeight / 2).toInt().coerceIn(host.dp(4), (height - v.measuredHeight - host.dp(4)).coerceAtLeast(host.dp(4)))
            v.layout(left, top, left + v.measuredWidth, top + v.measuredHeight)
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (groups.isNotEmpty()) {
            val center = getChildAt(0)
            glowPaint.shader = android.graphics.RadialGradient(
                center.x + center.width / 2f,
                center.y + center.height / 2f,
                maxOf(width, height) * 0.40f,
                intArrayOf(
                    ColorUtils.setAlphaComponent(accent, 0x45),
                    ColorUtils.setAlphaComponent(accent2, 0x1A),
                    Color.TRANSPARENT,
                ),
                floatArrayOf(0f, 0.55f, 1f),
                android.graphics.Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(center.x + center.width / 2f, center.y + center.height / 2f, maxOf(width, height) * 0.40f, glowPaint)
        }
        for (i in groups.indices) for (j in 0 until i) {
            val shared = tags[i].count { it in tags[j] }
            if (shared == 0) continue
            linePaint.color = ColorUtils.setAlphaComponent(
                ColorUtils.blendARGB(accent, AuraDesign.ACCENT_LAVENDER, 0.55f),
                minOf(210, 75 + 40 * shared),
            )
            val a = getChildAt(i); val b = getChildAt(j)
            canvas.drawLine(a.x + a.width / 2f, a.y + a.height / 2f, b.x + b.width / 2f, b.y + b.height / 2f, linePaint)
        }
    }
}
