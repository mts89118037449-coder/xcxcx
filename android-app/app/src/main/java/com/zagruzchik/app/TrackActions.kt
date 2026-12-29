package com.zagruzchik.app

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Build
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.imageview.ShapeableImageView
import com.google.android.material.shape.ShapeAppearanceModel
import kotlin.concurrent.thread

private fun Context.sheetDp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

internal fun BottomSheetDialog.makeGlassSheet(root: View, extraOnShow: (() -> Unit)? = null) {
    root.background = AuraDesign.sheetBackground(root.context)
    val baseL = root.paddingLeft
    val baseT = root.paddingTop
    val baseR = root.paddingRight
    val baseB = root.paddingBottom
    ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
        val navBottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
        v.setPadding(baseL, baseT, baseR, baseB + navBottom)
        insets
    }
    setOnShowListener {
        window?.let { w ->
            w.setDimAmount(0.68f)
            w.navigationBarColor = Color.TRANSPARENT
            if (Build.VERSION.SDK_INT >= 29) {
                w.isNavigationBarContrastEnforced = false
            }
        }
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

internal fun glassDragHandle(a: Activity): View = AuraDesign.dragHandle(a)

internal fun glassDivider(a: Activity): View = View(a).apply {
    setBackgroundColor(AuraDesign.DIVIDER)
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
        val fontBold = ResourcesCompat.getFont(a, R.font.onest_bold)
        val fontMed = ResourcesCompat.getFont(a, R.font.onest_medium)
        val fontReg = ResourcesCompat.getFont(a, R.font.onest_regular)
        val root = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(AuraDesign.PAD_SCREEN), 0, a.dp(AuraDesign.PAD_SCREEN), a.dp(24))
        }
        root.addView(glassDragHandle(a))

        // Приподнятая карточка шапки с обложкой и названием трека.
        val head = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(a.dp(12), a.dp(12), a.dp(12), a.dp(12))
            background = AuraDesign.glassCard(a, AuraDesign.RADIUS_CARD, AuraDesign.SURFACE_ELEVATED, AuraDesign.STROKE_SUBTLE, 1f)
        }
        head.addView(ShapeableImageView(a).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            shapeAppearanceModel = ShapeAppearanceModel.builder().setAllCornerSizes(a.dp(12).toFloat()).build()
            Images.intoTrack(this, t, R.drawable.ph_cover)
        }, LinearLayout.LayoutParams(a.dp(54), a.dp(54)))
        val names = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(a.dp(14), 0, 0, 0) }
        names.addView(TextView(a).apply {
            text = t.title
            textSize = 17f
            setTextColor(AuraDesign.TEXT_PRIMARY)
            if (fontBold != null) typeface = fontBold
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        names.addView(TextView(a).apply {
            text = t.artist
            textSize = 13.5f
            setTextColor(AuraDesign.TEXT_SECONDARY)
            if (fontReg != null) typeface = fontReg
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, a.dp(2), 0, 0)
        })
        head.addView(names, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(head, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = a.dp(4) })

        var currentGroup: LinearLayout? = null
        fun group(name: String) {
            root.addView(AuraDesign.groupLabel(a, name))
            val box = AuraDesign.groupContainer(a)
            root.addView(box, LinearLayout.LayoutParams(-1, -2))
            currentGroup = box
        }
        fun item(icon: Int, label: String, neonColor: Int = AuraDesign.accent(a), action: () -> Unit) {
            val box = currentGroup ?: return
            if (box.childCount > 0) box.addView(AuraDesign.divider(a, 66))
            box.addView(LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = a.dp(56)
                setPadding(a.dp(AuraDesign.PAD_CARD), a.dp(9), a.dp(AuraDesign.PAD_CARD), a.dp(9))
                isClickable = true
                isFocusable = true
                background = AuraDesign.rowRipple(a, AuraDesign.RADIUS_ROW)

                addView(AuraDesign.iconBadge(a, icon, neonColor, 38, 20))

                addView(TextView(a).apply {
                    text = label
                    textSize = 15.5f
                    setTextColor(AuraDesign.TEXT_PRIMARY)
                    if (fontMed != null) typeface = fontMed
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(a.dp(14), 0, a.dp(8), 0)
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

                addView(TextView(a).apply {
                    text = "›"
                    textSize = 21f
                    setTextColor(AuraDesign.TEXT_TERTIARY)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                })

                setOnClickListener { dlg.dismiss(); action() }
            })
        }
        group("Медиатека")
        val saved = Library.isSaved(t)
        item(
            if (saved) R.drawable.ic_favorite else R.drawable.ic_favorite_border,
            if (saved) "Убрать из любимого" else "В любимое",
            neonColor = if (saved) AuraDesign.accent2(a) else AuraDesign.accent(a),
        ) {
            val now = Library.like(a, t, pageUrl ?: directUrl, t.url)
            onLikeChanged(now)
            a.window.decorView.announceForAccessibility(favoriteMessage(now))
        }
        item(R.drawable.ic_queue_music, "Играть следующим", neonColor = AuraDesign.coverTone(a, 1)) {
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
    private val accent = AuraDesign.accent(activity)
    private val readableAccent = AuraDesign.readableAccent(activity)
    private val fontBold = ResourcesCompat.getFont(activity, R.font.onest_bold)
    private val fontSemi = ResourcesCompat.getFont(activity, R.font.onest_semibold)
    private val fontMed = ResourcesCompat.getFont(activity, R.font.onest_medium)
    private val fontReg = ResourcesCompat.getFont(activity, R.font.onest_regular)

    fun row(label: String, detail: String, chosen: Boolean, click: () -> Unit): View {
        return LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            minimumHeight = activity.dp(56)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(activity.dp(16), activity.dp(11), activity.dp(14), activity.dp(11))
            isFocusable = true
            isClickable = true
            isSelected = chosen
            background = AuraDesign.rippleCard(
                ctx = activity,
                radiusDp = AuraDesign.RADIUS_ROW,
                fill = if (chosen) ColorUtils.setAlphaComponent(accent, 0x45) else AuraDesign.SURFACE_GLASS,
                stroke = if (chosen) ColorUtils.setAlphaComponent(AuraDesign.ACCENT_LAVENDER, 0xB8) else AuraDesign.STROKE_SUBTLE,
            )
            val col = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
            }
            col.addView(TextView(activity).apply {
                text = label
                textSize = 15.5f
                if (chosen && fontSemi != null) typeface = fontSemi
                else if (fontMed != null) typeface = fontMed
                setTextColor(if (chosen) Color.WHITE else AuraDesign.TEXT_PRIMARY)
            })
            if (detail.isNotEmpty()) col.addView(TextView(activity).apply {
                text = detail
                textSize = 13f
                if (fontReg != null) typeface = fontReg
                setTextColor(AuraDesign.TEXT_SECONDARY)
                setPadding(0, activity.dp(3), 0, 0)
            })
            addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (chosen) {
                addView(TextView(activity).apply {
                    text = "✓"
                    textSize = 19f
                    if (fontBold != null) typeface = fontBold
                    setTextColor(readableAccent)
                    setPadding(activity.dp(10), 0, activity.dp(2), 0)
                })
            }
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
    val fontBold = ResourcesCompat.getFont(activity, R.font.onest_bold)
    val root = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(activity.dp(AuraDesign.PAD_SCREEN), 0, activity.dp(AuraDesign.PAD_SCREEN), activity.dp(20))
    }
    root.addView(glassDragHandle(activity))
    root.addView(TextView(activity).apply {
        text = title
        textSize = 22f
        setTextColor(AuraDesign.TEXT_PRIMARY)
        if (fontBold != null) typeface = fontBold
        letterSpacing = -0.02f
        setPadding(activity.dp(4), 0, activity.dp(4), activity.dp(14))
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
        if (sheet != null) BottomSheetBehavior.from(sheet).apply {
            skipCollapsed = true
            state = BottomSheetBehavior.STATE_EXPANDED
        }
        if (!root.isInTouchMode) list.getChildAt(selected.coerceAtLeast(0))?.requestFocus()
    }
    dialog.show()
}
