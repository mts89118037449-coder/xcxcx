package com.zagruzchik.app

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.imageview.ShapeableImageView
import com.google.android.material.shape.ShapeAppearanceModel
import kotlin.concurrent.thread

internal fun BottomSheetDialog.makeGlassSheet(root: View, extraOnShow: (() -> Unit)? = null) {
    root.setBackgroundResource(R.drawable.bg_glass_sheet)
    setOnShowListener {
        findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)?.setBackgroundColor(Color.TRANSPARENT)
        extraOnShow?.invoke()
    }
}

internal fun glassDragHandle(a: Activity): View = View(a).apply {
    background = GradientDrawable().apply {
        cornerRadius = a.dp(2).toFloat()
        setColor(0x48FFFFFF)
    }
    layoutParams = LinearLayout.LayoutParams(a.dp(38), a.dp(4)).apply {
        gravity = Gravity.CENTER_HORIZONTAL
        topMargin = a.dp(10)
        bottomMargin = a.dp(12)
    }
}

internal fun glassDivider(a: Activity): View = View(a).apply {
    setBackgroundColor(0x18FFFFFF)
    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, a.dp(1)).apply {
        topMargin = a.dp(4)
        bottomMargin = a.dp(6)
    }
}

/** Действия с песней («…» в строке): в любимое, скачать, исполнитель, радио, поделиться. */
object TrackActions {
    fun favoriteMessage(saved: Boolean) = if (saved) "В избранном" else "Убрано из избранного"

    fun show(a: Activity, t: Track, snack: (String) -> Unit, pageUrl: String? = null, directUrl: String? = null, local: SavedFile? = null,
             onLikeChanged: (Boolean) -> Unit = {}) {
        val dlg = BottomSheetDialog(a)
        val onSurface = 0xFFF4F4F5.toInt()
        val muted = 0xFFA8A4B8.toInt()
        val root = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(a.dp(20), 0, a.dp(20), a.dp(24)) }
        root.addView(glassDragHandle(a))

        val head = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, 0, 0, a.dp(12)) }
        head.addView(ShapeableImageView(a).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            shapeAppearanceModel = ShapeAppearanceModel.builder().setAllCornerSizes(a.dp(12).toFloat()).build()
            Images.into(this, t.cover, R.drawable.ph_cover)
        }, LinearLayout.LayoutParams(a.dp(56), a.dp(56)))
        val names = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(a.dp(14), 0, 0, 0) }
        names.addView(TextView(a).apply { text = t.title; textSize = 17f; setTextColor(onSurface); typeface = ResourcesCompat.getFont(a, R.font.onest_semibold); maxLines = 1 })
        names.addView(TextView(a).apply { text = t.artist; textSize = 14f; setTextColor(muted); maxLines = 1 })
        head.addView(names)
        root.addView(head)
        root.addView(glassDivider(a))

        fun item(icon: Int, label: String, iconTint: Int = onSurface, action: () -> Unit) {
            root.addView(LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                minimumHeight = a.dp(52)
                isFocusable = true
                background = a.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground)).let { ta -> ta.getDrawable(0).also { ta.recycle() } }
                addView(ImageView(a).apply { setImageResource(icon); setColorFilter(iconTint) }, LinearLayout.LayoutParams(a.dp(24), a.dp(24)))
                addView(TextView(a).apply { text = label; textSize = 16f; setTextColor(onSurface); setPadding(a.dp(16), 0, 0, 0) })
                setOnClickListener { dlg.dismiss(); action() }
            })
        }
        val saved = Library.isSaved(t)
        item(
            if (saved) R.drawable.ic_favorite else R.drawable.ic_favorite_border,
            if (saved) "Убрать из любимого" else "В любимое",
            iconTint = if (saved) Aura.PINK else onSurface,
        ) {
            val now = Library.like(a, t, pageUrl ?: directUrl, t.url)
            onLikeChanged(now)
            snack(favoriteMessage(now))
        }
        item(R.drawable.ic_queue_music, "Играть следующим") {
            Playback.playNext(a, Playback.QItem(t, local ?: Library.localFor(t), t.url, pageUrl, directUrl))
            snack("Следующей сыграет «${t.title}»")
        }
        if (local == null) item(R.drawable.ic_download, "Скачать") {
            val u = directUrl ?: pageUrl ?: t.url ?: return@item snack("Эту песню можно только послушать")
            DownloadService.enqueue(a, u, Format.MP3, t.label)
            snack("Скачиваю «${t.title}»")
        }
        item(R.drawable.ic_ringtone, "Поставить на звонок / будильник") {
            RingtoneMaker.show(a, t, snack, local = local, directUrl = directUrl ?: pageUrl)
        }
        item(R.drawable.ic_lyrics, "Редактировать теги и обложку") {
            TagEditor.showSheet(a, t, snack)
        }
        item(R.drawable.ic_favorite_border, "Цветные теги (Машина / Спорт / Ночь)") {
            TrackTags.showPickerSheet(a, t, snack)
        }
        if (t.artist.isNotBlank()) {
            item(R.drawable.ic_person_outline, "Исполнитель: ${t.artist}") { Rows.openArtist(a, t.artist) }
            val blocked = Taste.isArtistBlocked(t.artist)
            item(
                R.drawable.ic_close,
                if (blocked) "Снова предлагать: ${t.artist}" else "Не предлагать: ${t.artist}",
            ) {
                if (blocked) {
                    Taste.unblockArtist(t.artist)
                    snack("«${t.artist}» снова может появляться в подборках")
                } else {
                    Taste.blockArtist(a.applicationContext, t.artist)
                    snack("«${t.artist}» скрыт из подборок и радио")
                }
            }
            item(R.drawable.ic_queue_music, "Радио по этой песне") {
                snack("Радио: похоже на «${t.title}»")
                thread {
                    val list = runCatching { Catalog.radio(t, listOf(t)) }.getOrDefault(emptyList())
                    a.runOnUiThread { Playback.playQueue(a, (listOf(t) + list).map { Playback.QItem(it, Library.localFor(it), it.url) }, 0) }
                }
            }
        }
        item(R.drawable.ic_link, "Где ещё послушать") { TransferActivity.openTrack(a, t, t.url) }
        // Песня есть на нескольких площадках — выбрать, откуда играть; выбор запоминается за песней.
        item(R.drawable.ic_headphones, "Источник песни" + if (Streams.chosen(t) != null) ": выбран" else "") { SourcePicker.show(a, t) }
        // Поиск не находит или включает не ту версию — человек сам даёт страницу песни, запоминаем.
        item(R.drawable.ic_link, if (Streams.pinned(t) != null) "Своя ссылка: изменить" else "Указать свою ссылку на песню") {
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
        dlg.makeGlassSheet(root)
        dlg.setContentView(root)
        dlg.show()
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
    val root = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(activity.dp(20), 0, activity.dp(20), activity.dp(16))
    }
    root.addView(glassDragHandle(activity))
    root.addView(TextView(activity).apply {
        text = title
        textSize = 22f
        setTextColor(Color.WHITE)
        typeface = ResourcesCompat.getFont(activity, R.font.onest_semibold)
        setPadding(activity.dp(12), 0, 0, activity.dp(10))
    })
    val list = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    choices.forEachIndexed { index, (label, detail) ->
        list.addView(LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            minimumHeight = activity.dp(48)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(activity.dp(12), activity.dp(8), activity.dp(12), activity.dp(8))
            isFocusable = true
            background = activity.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground)).let {
                it.getDrawable(0).also { _ -> it.recycle() }
            }
            addView(TextView(activity).apply {
                text = if (index == selected) "✓  $label" else label
                textSize = 16f
                typeface = ResourcesCompat.getFont(activity, R.font.onest_medium)
                setTextColor(if (index == selected) 0xFFD7BFFF.toInt() else Color.WHITE)
            })
            if (detail.isNotEmpty()) addView(TextView(activity).apply {
                text = detail
                textSize = 13f
                setTextColor(0xFFB9B2C7.toInt())
            })
            setOnClickListener { dialog.dismiss(); action(index) }
        })
    }
    root.addView(android.widget.ScrollView(activity).apply { addView(list) })
    dialog.setContentView(root)
    dialog.makeGlassSheet(root) {
        val sheet = dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
        if (sheet != null) com.google.android.material.bottomsheet.BottomSheetBehavior.from(sheet).state =
            com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
        if (!root.isInTouchMode) list.getChildAt(selected.coerceAtLeast(0))?.requestFocus()
    }
    dialog.show()
}
