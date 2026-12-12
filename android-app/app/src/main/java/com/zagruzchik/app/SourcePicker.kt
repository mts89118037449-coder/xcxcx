package com.zagruzchik.app

import android.app.Activity
import android.graphics.Color
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import com.google.android.material.bottomsheet.BottomSheetDialog

/**
 * Выбор источника песни. Окно открывается сразу и музыку не останавливает: первым стоит источник, откуда песня играет
 * сейчас, остальные добавляются в список по мере ответа площадок. Выбранное запоминается за песней.
 */
object SourcePicker {
    fun show(a: Activity, t: Track, onChosen: () -> Unit = {}, fresh: Boolean = false) {
        val live = Streams.live(t, urgent = true, fresh = fresh)
        val onSurface = 0xFFF4F4F5.toInt()
        val muted = 0xFFA8A4B8.toInt()
        val root = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(a.dp(20), 0, a.dp(20), a.dp(20)) }
        root.addView(glassDragHandle(a))
        root.addView(TextView(a).apply {
            text = t.title
            textSize = 18f
            setTextColor(onSurface)
            typeface = ResourcesCompat.getFont(a, R.font.onest_semibold)
            setPadding(0, 0, 0, a.dp(8))
        })
        root.addView(TextView(a).apply {
            text = listOfNotNull(t.artist.takeIf { it.isNotBlank() },

                t.durationSec.takeIf { it > 0 }?.let { "%d:%02d".format(it / 60, it % 60) }
            ).joinToString("  ·  ")
            textSize = 14f
            setTextColor(muted)
            setPadding(0, 0, 0, a.dp(14))
        })
        val album = News.releases.firstOrNull { r -> r.tracks.any { Library.key(it) == Library.key(t) } }?.album
        val details = LinearLayout(a).apply { gravity = android.view.Gravity.CENTER_VERTICAL }
        details.addView(android.widget.ImageView(a).apply {
            scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
            Images.intoTrack(this, t, R.drawable.ph_cover)
        }, LinearLayout.LayoutParams(a.dp(58), a.dp(58)))
        details.addView(TextView(a).apply {
            text = listOfNotNull(album?.title, album?.year, Tags.of(t).take(3).joinToString(" · ").ifBlank { null })
                .joinToString("  ·  ").ifBlank { "Выберите запись ниже" }
            setPadding(a.dp(12), 0, 0, 0)
            textSize = 14f
            setTextColor(onSurface)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(details, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = a.dp(14) })
        if (SoundDesk.playingKey == Library.key(t)) {
            root.addView(TextView(a).apply {
                val source = SoundDesk.activeSource.takeIf { it.isNotBlank() }
                text = listOfNotNull(source, SoundDesk.quality.ifBlank { "Формат пока неизвестен" }).joinToString("  ·  ")
                typeface = ResourcesCompat.getFont(a,R.font.onest_medium)
                setTextColor(0xFF92EEE2.toInt())
                textSize = 14f
                setPadding(a.dp(12),a.dp(12),a.dp(12),a.dp(12))
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(0x1431CBB0)
                    cornerRadius = a.dp(14).toFloat()
                }
            },LinearLayout.LayoutParams(-1,-2).apply { bottomMargin = a.dp(12) })
        }
        root.addView(glassDivider(a))
        val rows = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(0, a.dp(4), 0, 0) }
        val foot = TextView(a).apply { textSize = 13f; setTextColor(muted); setPadding(a.dp(4), a.dp(10), a.dp(4), a.dp(4)) }
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; addView(rows); addView(foot) }
        root.addView(ScrollView(a).apply { addView(box) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val dialog = BottomSheetDialog(a)
        dialog.makeGlassSheet(root)
        dialog.setContentView(root)

        fun choose(where: String?, label: String, option: Streams.Option? = null) {
            dialog.dismiss()
            if (where == Streams.chosen(t) && where != null) return
            Playback.changeSource(a, t, where, option) {
                if (!a.isDestroyed) android.widget.Toast.makeText(a, "Источник сейчас недоступен", android.widget.Toast.LENGTH_SHORT).show()
            }
            onChosen()
        }
        fun row(text: String, sub: String?, selected: Boolean, click: () -> Unit) {
            rows.addView(LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(a.dp(14), a.dp(11), a.dp(14), a.dp(11)); isClickable = true; isFocusable = true
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = a.dp(16).toFloat()
                    setColor(if (selected) 0x383D9AFD else 0x0DFFFFFF)
                    if (selected) setStroke(a.dp(1), 0x808BC6FF.toInt())
                }
                addView(TextView(a).apply { this.text = if (selected) "✓  $text" else text; typeface = ResourcesCompat.getFont(a, R.font.onest_medium); textSize = 16f; setTextColor(if (selected) Color.WHITE else onSurface) })
                if (!sub.isNullOrBlank()) addView(TextView(a).apply { this.text = sub; textSize = 12f; setTextColor(if (selected) 0xDDFFFFFF.toInt() else muted) })
                setOnClickListener { click() }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = a.dp(6) })
        }
        if (SoundDesk.playingKey == Library.key(t)) row("Текст песни", "Открыть с переводом или в оригинале", false) {
            dialog.dismiss()
            Playback.controller(a) { c ->
                if (!a.isDestroyed && !a.isFinishing) LyricsSheet.show(a, t, { Playback.position(c) }, { Playback.seek(c, it) }, {})
            }
        }
        val fixedRows = rows.childCount
        val displayed = mutableSetOf<String>()
        var finalized = false
        row("Автоматически", null, Streams.chosen(t) == null) { choose(null, "автоматически") }
        fun render() {
            if (a.isFinishing || a.isDestroyed) return
            val done = live.done
            if (done && !finalized) {
                rows.removeViews(fixedRows,rows.childCount - fixedRows)
                displayed.clear()
                row("Автоматически", null, Streams.chosen(t) == null) { choose(null, "автоматически") }
            }
            val current = Streams.chosen(t)
            live.list.sortedByDescending { option ->
                option.ready?.let { Streams.qualityScore(it.url, it.source) + if (it.confirmedFlac) 100 else 0 } ?: 0
            }.forEach { o ->
                if (!displayed.add(o.where)) return@forEach
                val sub = listOfNotNull(
                    o.title.takeIf { it.isNotBlank() && !it.equals(t.title, true) }?.take(60),
                    "FLAC · проверен".takeIf { o.ready?.confirmedFlac == true },
                    "Выше по оценке качества".takeIf {
                        val ready = o.ready
                        val currentStream = Streams.cachedFor(t)
                        ready != null && currentStream != null && SoundDesk.playingKey == Library.key(t) &&
                            Streams.qualityScore(ready.url, ready.source) > Streams.qualityScore(currentStream.url, currentStream.source) + 20
                    }
                ).joinToString(" · ")
                row(o.label, sub, o.where == current) {
                    val latest = live.list.firstOrNull { it.where == o.where } ?: o
                    choose(latest.where, latest.label, latest)
                }
            }
            foot.text = when {
                !live.done && live.list.isEmpty() -> "Ищу источники…"
                !live.done -> "Можно выбрать найденный источник. Ищу остальные…"
                live.list.isEmpty() -> "Площадки сейчас ничего не отдали"
                else -> "Найдено вариантов: ${live.list.size}"
            }
            if (done && !finalized) {
                finalized = true
                row("Найти лучшее качество", null, false) { dialog.dismiss(); show(a, t, onChosen, fresh = true) }
            }
        }
        val listener: () -> Unit = { a.runOnUiThread { render() } }
        live.listeners += listener
        dialog.setOnDismissListener { live.listeners -= listener }
        render()
        dialog.show()
    }
}
