package com.zagruzchik.app

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.imageview.ShapeableImageView
import com.google.android.material.shape.ShapeAppearanceModel
import kotlin.concurrent.thread

private fun Context.sheetDp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

private fun cosmicGlassSheetBackground(ctx: Context): LayerDrawable {
    val radius = ctx.sheetDp(28).toFloat()
    val topRadii = floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f)
    val strokePx = ctx.sheetDp(1).coerceAtLeast(1)

    val base = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(0xF50B0917.toInt(), 0xFA07050F.toInt()),
    ).apply {
        cornerRadii = topRadii
        setStroke(strokePx, 0x388B5CF6)
    }

    val topGlow = GradientDrawable().apply {
        gradientType = GradientDrawable.RADIAL_GRADIENT
        setGradientCenter(0.5f, 0.0f)
        gradientRadius = ctx.sheetDp(260).toFloat()
        colors = intArrayOf(0x288B5CF6, 0x10FF4D94, Color.TRANSPARENT)
        cornerRadii = topRadii
    }

    return LayerDrawable(arrayOf(base, topGlow)).apply {
        setLayerInset(1, strokePx, strokePx, strokePx, 0)
    }
}

internal fun BottomSheetDialog.makeGlassSheet(root: View, extraOnShow: (() -> Unit)? = null) {
    root.background = cosmicGlassSheetBackground(root.context)
    setOnShowListener {
        window?.setDimAmount(0.68f)
        findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)?.setBackgroundColor(Color.TRANSPARENT)
        root.animate().cancel()
        root.translationY = root.context.sheetDp(14).toFloat()
        root.alpha = 0.85f
        root.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(Ui.NORMAL)
            .setInterpolator(Ui.curve())
            .start()
        extraOnShow?.invoke()
    }
}

internal fun glassDragHandle(a: Activity): View = View(a).apply {
    background = GradientDrawable().apply {
        cornerRadius = a.dp(2).toFloat()
        setColor(0x58C4B5FD)
    }
    layoutParams = LinearLayout.LayoutParams(a.dp(40), a.dp(4)).apply {
        gravity = Gravity.CENTER_HORIZONTAL
        topMargin = a.dp(10)
        bottomMargin = a.dp(12)
    }
}

internal fun glassDivider(a: Activity): View = View(a).apply {
    setBackgroundColor(0x1CFFFFFF)
    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, a.dp(1).coerceAtLeast(1)).apply {
        topMargin = a.dp(4)
        bottomMargin = a.dp(6)
    }
}

/** Действия с песней («…» в строке): в любимое, скачать, исполнитель, радио, поделиться. */
object TrackActions {
    fun favoriteMessage(saved: Boolean) = if (saved) "В избранном" else "Убрано из избранного"

    private fun neonBadge(a: Activity, neonColor: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        gradientType = GradientDrawable.RADIAL_GRADIENT
        gradientRadius = a.dp(36) * 0.56f
        colors = intArrayOf(
            ColorUtils.setAlphaComponent(neonColor, 0x8C),
            ColorUtils.setAlphaComponent(neonColor, 0x2E),
            Color.TRANSPARENT,
        )
    }

    /**
     * Быстрые действия по долгому нажатию на песню: Играть следующим / В очередь / Лайк.
     * Полное меню по-прежнему по трём точкам; исполнитель тут четвёртым, чтобы не терялся.
     */
    fun showQuick(a: Activity, t: Track, snack: (String) -> Unit, pageUrl: String? = null,
                  directUrl: String? = null, local: SavedFile? = null, onLikeChanged: (Boolean) -> Unit = {}) {
        val saved = Library.isSaved(t)
        val options = listOf(
            "Играть следующим" to "Сразу после текущей песни",
            "В очередь" to "В конец текущей очереди",
            (if (saved) "Убрать из любимого" else "В любимое") to t.label,
            "Исполнитель: ${t.artist}" to "Страница исполнителя",
            "Все действия…" to "Полное меню песни",
        )
        showChoiceSheet(a, t.title, options) { i ->
            when (i) {
                0 -> {
                    Playback.playNext(a, Playback.QItem(t, local ?: Library.localFor(t), t.url, pageUrl, directUrl))
                    snack("Следующей сыграет «${t.title}»")
                }
                1 -> {
                    Playback.addToQueue(a, Playback.QItem(t, local ?: Library.localFor(t), t.url, pageUrl, directUrl))
                    snack("«${t.title}» добавлена в очередь")
                }
                2 -> {
                    val now = Library.like(a, t, pageUrl ?: directUrl, t.url)
                    onLikeChanged(now)
                    snack(favoriteMessage(now))
                }
                3 -> if (t.artist.isNotBlank()) Rows.openArtist(a, t.artist)
                else -> show(a, t, snack, pageUrl, directUrl, local, onLikeChanged)
            }
        }
    }

    fun show(a: Activity, t: Track, snack: (String) -> Unit, pageUrl: String? = null, directUrl: String? = null, local: SavedFile? = null,
             onLikeChanged: (Boolean) -> Unit = {}) {
        val dlg = BottomSheetDialog(a)
        val onSurface = Ui.TEXT
        val muted = Ui.MUTED
        val fontSemi = ResourcesCompat.getFont(a, R.font.onest_semibold)
        val fontMed = ResourcesCompat.getFont(a, R.font.onest_medium)
        val fontReg = ResourcesCompat.getFont(a, R.font.onest_regular)
        val root = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(a.dp(20), 0, a.dp(20), a.dp(24)) }
        root.addView(glassDragHandle(a))

        val head = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, 0, 0, a.dp(12)) }
        head.addView(ShapeableImageView(a).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            shapeAppearanceModel = ShapeAppearanceModel.builder().setAllCornerSizes(a.dp(12).toFloat()).build()
            Images.into(this, t.cover, R.drawable.ph_cover)
        }, LinearLayout.LayoutParams(a.dp(56), a.dp(56)))
        val names = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(a.dp(14), 0, 0, 0) }
        names.addView(TextView(a).apply {
            text = t.title
            textSize = 17f
            setTextColor(onSurface)
            if (fontSemi != null) typeface = fontSemi
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        names.addView(TextView(a).apply {
            text = t.artist
            textSize = 14f
            setTextColor(muted)
            if (fontReg != null) typeface = fontReg
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        head.addView(names, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(head)
        root.addView(glassDivider(a))

        fun item(icon: Int, label: String, neonColor: Int = 0xFFC4B5FD.toInt(), action: () -> Unit) {
            root.addView(LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = a.dp(52)
                setPadding(a.dp(4), a.dp(6), a.dp(4), a.dp(6))
                isFocusable = true
                background = a.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground)).let { ta -> ta.getDrawable(0).also { ta.recycle() } }

                val badge = LinearLayout(a).apply {
                    gravity = Gravity.CENTER
                    background = neonBadge(a, neonColor)
                    addView(ImageView(a).apply {
                        setImageResource(icon)
                        imageTintList = ColorStateList.valueOf(ColorUtils.blendARGB(neonColor, Color.WHITE, 0.42f))
                    }, LinearLayout.LayoutParams(a.dp(20), a.dp(20)))
                }
                addView(badge, LinearLayout.LayoutParams(a.dp(36), a.dp(36)))

                addView(TextView(a).apply {
                    text = label
                    textSize = 15.5f
                    setTextColor(onSurface)
                    if (fontMed != null) typeface = fontMed
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(a.dp(14), 0, 0, 0)
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

                setOnClickListener { dlg.dismiss(); action() }
            })
        }
        fun group(name:String) {
            root.addView(TextView(a).apply {
                text = name
                textSize = 13f
                setTextColor(0xFFBDB0E1.toInt())
                setPadding(a.dp(6),a.dp(15),0,a.dp(5))
            })
        }
        group("Медиатека")
        val saved = Library.isSaved(t)
        item(
            if (saved) R.drawable.ic_favorite else R.drawable.ic_favorite_border,
            if (saved) "Убрать из любимого" else "В любимое",
            neonColor = if (saved) Ui.PINK else 0xFFE879F9.toInt(),
        ) {
            val now = Library.like(a, t, pageUrl ?: directUrl, t.url)
            onLikeChanged(now)
            a.window.decorView.announceForAccessibility(favoriteMessage(now))
        }
        item(R.drawable.ic_queue_music, "Играть следующим", neonColor = 0xFF8B5CF6.toInt()) {
            Playback.playNext(a, Playback.QItem(t, local ?: Library.localFor(t), t.url, pageUrl, directUrl))
            snack("Следующей сыграет «${t.title}»")
        }
        if (local == null) item(R.drawable.ic_download, "Скачать", neonColor = 0xFF38BDF8.toInt()) {
            val u = directUrl ?: pageUrl ?: t.url ?: return@item snack("Эту песню можно только послушать")
            DownloadService.enqueue(a, u, Format.MP3, t.label)
            snack("Скачиваю «${t.title}»")
        }
        group("Файлы и оформление")
        item(R.drawable.ic_ringtone, "Поставить на звонок / будильник", neonColor = 0xFFF59E0B.toInt()) {
            RingtoneMaker.show(a, t, snack, local = local, directUrl = directUrl ?: pageUrl)
        }
        item(R.drawable.ic_lyrics, "Редактировать теги и обложку", neonColor = 0xFFC084FC.toInt()) {
            TagEditor.showSheet(a, t, snack)
        }
        item(R.drawable.ic_favorite_border, "Цветные теги (Машина / Спорт / Ночь)", neonColor = Ui.PINK) {
            TrackTags.showPickerSheet(a, t, snack)
        }
        group("Исполнитель и рекомендации")
        if (t.artist.isNotBlank()) {
            item(R.drawable.ic_person_outline, "Исполнитель: ${t.artist}", neonColor = 0xFF818CF8.toInt()) { Rows.openArtist(a, t.artist) }
            item(R.drawable.ic_queue_music, "Радио по этой песне", neonColor = 0xFFC084FC.toInt()) {
                snack("Радио: похоже на «${t.title}»")
                thread {
                    val list = runCatching { Catalog.radio(t, listOf(t)) }.getOrDefault(emptyList())
                    a.runOnUiThread { Playback.playQueue(a, (listOf(t) + list).map { Playback.QItem(it, Library.localFor(it), it.url) }, 0) }
                }
            }
        }
        item(R.drawable.ic_settings, "Настроить рекомендации", neonColor = 0xFFC4B5FD.toInt()) {
            val artistOff = Taste.isArtistBlocked(t.artist)
            val choices = listOf(
                (if (Taste.hidden(t, false)) "Вернуть песню" else "Не предлагать песню") to t.title,
                (if (Taste.hidden(t, true)) "Вернуть версию" else "Скрыть только эту версию") to t.label,
                (if (artistOff) "Вернуть исполнителя" else "Скрыть исполнителя") to t.artist
            )
            val extra = listOf("Больше такого" to "Песня и исполнитель", "Меньше такого" to "Понизить приоритет",
                "Сегодня не хочу" to "До полуночи", "Слишком часто" to "Убрать на неделю","Сбросить оценку" to "Отменить временные ограничения")
            showChoiceSheet(a, "Рекомендации", extra + (if (t.artist.isBlank()) choices.take(2) else choices)) { pos ->
                if (pos < extra.size) { FlowTools.feedback(a,t,pos); return@showChoiceSheet }
                val i = pos - extra.size
                if (i == 2) {
                    if (artistOff) Taste.unblockArtist(t.artist) else Taste.blockArtist(a, t.artist)
                } else Taste.toggleHidden(a, t, i == 1)
            }
        }
        group("Об этой записи")
        item(R.drawable.ic_link, "Где ещё послушать", neonColor = 0xFF2DD4BF.toInt()) { TransferActivity.openTrack(a, t, t.url) }
        // Песня есть на нескольких площадках — выбрать, откуда играть; выбор запоминается за песней.
        item(R.drawable.ic_music_note_white, "Почему этот трек?", neonColor = 0xFFAD9AFF.toInt()) {
            val reasons = mutableListOf<Pair<String,String>>()
            Recs.reason(t)?.let { reasons.add("Почему в «Может понравиться»" to it) }
            val n = Taste.repeats(t)
            if (n > 0) reasons.add("В вашей истории" to "Прослушиваний · $n")
            if (Library.isSaved(t)) reasons.add("В любимых" to "Вы сохранили эту песню")
            val matches = Tags.of(t).intersect(Tags.topCached.toSet())
            if (matches.isNotEmpty()) reasons.add("Близко к вашему вкусу" to matches.joinToString(" · "))
            if (reasons.isEmpty()) reasons.add("Мало данных" to "Совпадений с историей пока нет")
            showChoiceSheet(a,"Сигналы вкуса", reasons) {}
        }
        item(R.drawable.ic_headphones, "Источник песни" + if (Streams.chosen(t) != null) ": выбран" else "", neonColor = 0xFF22D3EE.toInt()) { SourcePicker.show(a, t) }
        // Поиск не находит или включает не ту версию — человек сам даёт страницу песни, запоминаем.
        item(R.drawable.ic_link, if (Streams.pinned(t) != null) "Своя ссылка: изменить" else "Указать свою ссылку на песню", neonColor = 0xFF60A5FA.toInt()) {
            val input = android.widget.EditText(a).apply { hint = "YouTube, SoundCloud, VK Видео…"; setSingleLine(); setText(Streams.pinned(t).orEmpty()) }
            val box = android.widget.FrameLayout(a).apply { setPadding(a.dp(22), a.dp(8), a.dp(22), 0); addView(input) }
            com.google.android.material.dialog.MaterialAlertDialogBuilder(a)
                .setTitle("Откуда играть «${t.title}»")
                .setMessage("Вставьте ссылку на страницу песни — дальше она всегда будет играть оттуда. Пусто — снова обычный поиск.")
                .setView(box)
                .setPositiveButton("Сохранить") { _, _ ->
                    val raw = input.text.toString().trim()
                    val url = Links.extract(raw) ?: raw
                    if (raw.isEmpty()) { Streams.pin(t, null); snack("Ссылка убрана — буду искать сам") }
                    else if (url.startsWith("http")) { MediaCache.forget(t); Streams.pin(t, url); snack("Запомнил — «${t.title}» играет по вашей ссылке") }
                    else snack("Это не ссылка")
                }
                .setNegativeButton("Отмена", null).show()
        }
        val pane = androidx.core.widget.NestedScrollView(a).apply { addView(root) }
        dlg.makeGlassSheet(pane)
        dlg.setContentView(pane)
        dlg.show()
    }
}

internal class ChoiceCards(private val activity: Activity) {
    private val onSurface = Ui.TEXT
    private val muted = Ui.MUTED
    private val valueAccent = 0xFFD8B4FE.toInt()
    private val fontSemi = ResourcesCompat.getFont(activity, R.font.onest_semibold)
    private val fontMed = ResourcesCompat.getFont(activity, R.font.onest_medium)
    private val fontReg = ResourcesCompat.getFont(activity, R.font.onest_regular)

    fun row(label: String, detail: String, chosen: Boolean, click: () -> Unit): View {
        return LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            minimumHeight = activity.dp(50)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(activity.dp(14), activity.dp(11), activity.dp(14), activity.dp(11))
            isFocusable = true
            isClickable = true
            isSelected = chosen
            background = GradientDrawable().apply {
                cornerRadius = activity.dp(Ui.RADIUS_M).toFloat()
                setColor(if (chosen) 0x765328AA else 0xCF171524.toInt())
                setStroke(
                    activity.dp(1).coerceAtLeast(1),
                    if (chosen) 0xB8C4B5FD.toInt() else 0x20FFFFFF,
                )
            }
            addView(TextView(activity).apply {
                text = if (chosen) "✓  $label" else label
                textSize = 15.5f
                if (chosen && fontSemi != null) typeface = fontSemi
                else if (fontMed != null) typeface = fontMed
                setTextColor(if (chosen) valueAccent else onSurface)
            })
            if (detail.isNotEmpty()) addView(TextView(activity).apply {
                text = detail
                textSize = 13f
                if (fontReg != null) typeface = fontReg
                setTextColor(muted)
                setPadding(0, activity.dp(3), 0, 0)
            })
            foreground = android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(0x33C4B5FD), null,
                GradientDrawable().apply { cornerRadius = activity.dp(Ui.RADIUS_M).toFloat(); setColor(Color.WHITE) })
            setOnClickListener { click() }
        }
    }
}

internal fun showChoiceSheet(
    activity: Activity,
    title: String,
    choices: List<Pair<String, String>>,
    selected: Int = -1,
    action: (Int) -> Unit,
) {
    val dialog = BottomSheetDialog(activity)
    val cards = ChoiceCards(activity)
    val fontSemi = ResourcesCompat.getFont(activity, R.font.onest_semibold)
    val onSurface = Ui.TEXT
    val root = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(activity.dp(18), 0, activity.dp(18), activity.dp(20))
    }
    root.addView(glassDragHandle(activity))
    root.addView(TextView(activity).apply {
        text = title
        textSize = 21f
        setTextColor(onSurface)
        if (fontSemi != null) typeface = fontSemi
        setPadding(activity.dp(6), 0, activity.dp(6), activity.dp(12))
    })
    val list = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    choices.forEachIndexed { index, (label, detail) ->
        val chosen = index == selected
        val card = cards.row(label, detail, chosen) { dialog.dismiss(); action(index) }
        list.addView(card, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply {
            if (index > 0) topMargin = activity.dp(8)
        })
    }
    root.addView(android.widget.ScrollView(activity).apply {
        isVerticalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        addView(list)
    })
    dialog.setContentView(root)
    dialog.makeGlassSheet(root) {
        val sheet = dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
        if (sheet != null) com.google.android.material.bottomsheet.BottomSheetBehavior.from(sheet).state =
            com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
        if (!root.isInTouchMode) list.getChildAt(selected.coerceAtLeast(0))?.requestFocus()
    }
    dialog.show()
}
