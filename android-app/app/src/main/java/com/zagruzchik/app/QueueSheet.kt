package com.zagruzchik.app

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.imageview.ShapeableImageView
import com.google.android.material.shape.ShapeAppearanceModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Живая очередь воспроизведения (Up Next):
 * - Переход к любому треку очереди в 1 тап
 * - Быстрое перемещение треков вверх/вниз и удаление из очереди
 * - Сохранение текущей волны/очереди в плейлист в Медиатеке
 */
object QueueSheet {

    fun show(a: Activity, snack: (String) -> Unit) {
        val dlg = BottomSheetDialog(a)
        val accent = AuraDesign.accent(a)
        val accent2 = AuraDesign.accent2(a)
        val readableAccent = AuraDesign.readableAccent(a)
        val fontBold = ResourcesCompat.getFont(a, R.font.onest_bold)
        val fontSemi = ResourcesCompat.getFont(a, R.font.onest_semibold)
        val fontReg = ResourcesCompat.getFont(a, R.font.onest_regular)

        val root = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(AuraDesign.PAD_SCREEN), 0, a.dp(AuraDesign.PAD_SCREEN), a.dp(20))
        }
        root.addView(glassDragHandle(a))

        val header = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(a.dp(4), 0, a.dp(2), a.dp(12))
        }
        val titleCol = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        val titleTv = TextView(a).apply {
            text = "Очередь"
            textSize = 22f
            setTextColor(AuraDesign.TEXT_PRIMARY)
            if (fontBold != null) typeface = fontBold
            letterSpacing = -0.02f
        }
        val countTv = TextView(a).apply {
            textSize = 13f
            setTextColor(AuraDesign.TEXT_SECONDARY)
            if (fontReg != null) typeface = fontReg
        }
        titleCol.addView(titleTv)
        titleCol.addView(countTv)
        header.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val saveBtn = AuraDesign.pillButton(a, "В плейлист", active = true) {
            val (_, items) = Playback.queueSnapshot()
            val tracks = items.map { it.track }.distinctBy { Library.key(it) }
            if (tracks.isEmpty()) return@pillButton
            val stamp = SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date())
            Library.addPlaylist("Волна $stamp", "SoundAura", tracks)
            snack("Сохранено в плейлисты (${tracks.size} треков)")
        }.apply {
            minimumHeight = a.dp(44)
            setPadding(a.dp(14), a.dp(8), a.dp(14), a.dp(8))
        }
        header.addView(saveBtn)
        root.addView(header)

        // История очередей — чистая строка в стеклянном контейнере AuraDesign.
        val historyGroup = AuraDesign.groupContainer(a)
        historyGroup.addView(
            AuraDesign.settingRow(
                ctx = a,
                iconRes = R.drawable.ic_schedule,
                title = "История очередей",
                value = "Открыть недавние подборки и волны",
                accentTint = accent,
                onClick = { dlg.dismiss(); SoundDesk.queues(a) },
            )
        )
        root.addView(historyGroup, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = a.dp(12) })

        val list = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(a).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(list)
        }
        val maxH = (a.resources.displayMetrics.heightPixels * 0.58f).toInt()
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxH))

        fun render() {
            list.removeAllViews()
            val (curIdx, items) = Playback.queueSnapshot()
            countTv.text = if (items.isEmpty()) "Очередь пуста" else "${items.size} треков"
            saveBtn.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
            if (items.isEmpty()) {
                list.addView(TextView(a).apply {
                    text = "Включите любую песню или «Ауру дня»"
                    textSize = 14.5f
                    setTextColor(AuraDesign.TEXT_SECONDARY)
                    if (fontReg != null) typeface = fontReg
                    gravity = Gravity.CENTER
                    setPadding(a.dp(16), a.dp(32), a.dp(16), a.dp(32))
                })
                return
            }
            val startShow = (curIdx).coerceIn(0, items.lastIndex)
            val endShow = minOf(items.size, startShow + 50)
            for (idx in startShow until endShow) {
                val item = items[idx]
                val t = item.track
                val isCurrent = idx == curIdx
                val row = LinearLayout(a).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = a.dp(60)
                    setPadding(a.dp(10), a.dp(8), a.dp(6), a.dp(8))
                    isClickable = true
                    isFocusable = true
                    background = if (isCurrent) {
                        GradientDrawable(
                            GradientDrawable.Orientation.LEFT_RIGHT,
                            intArrayOf(
                                ColorUtils.setAlphaComponent(accent, 0x42),
                                ColorUtils.setAlphaComponent(accent2, 0x26),
                            ),
                        ).apply {
                            cornerRadius = a.dp(AuraDesign.RADIUS_ROW).toFloat()
                            setStroke(a.dp(1).coerceAtLeast(1), ColorUtils.setAlphaComponent(AuraDesign.ACCENT_LAVENDER, 0x80))
                        }
                    } else {
                        AuraDesign.rippleCard(a, AuraDesign.RADIUS_ROW, AuraDesign.SURFACE_GLASS, AuraDesign.STROKE_SUBTLE)
                    }
                    setOnClickListener {
                        if (!isCurrent) {
                            Playback.jumpToQueueIndex(a, idx)
                            dlg.dismiss()
                        }
                    }
                }
                val cover = ShapeableImageView(a).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    shapeAppearanceModel = ShapeAppearanceModel.builder().setAllCornerSizes(a.dp(10).toFloat()).build()
                    Images.intoTrack(this, t, R.drawable.ph_cover)
                }
                row.addView(cover, LinearLayout.LayoutParams(a.dp(46), a.dp(46)))

                val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(a.dp(12), 0, a.dp(6), 0) }
                col.addView(TextView(a).apply {
                    text = t.title
                    textSize = 15f
                    setTextColor(if (isCurrent) Color.WHITE else AuraDesign.TEXT_PRIMARY)
                    if (fontSemi != null) typeface = fontSemi
                    maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                })
                col.addView(TextView(a).apply {
                    text = if (isCurrent) "Сейчас играет · ${t.artist}" else t.artist
                    textSize = 13f
                    setTextColor(if (isCurrent) readableAccent else AuraDesign.TEXT_SECONDARY)
                    if (fontReg != null) typeface = fontReg
                    maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, a.dp(1), 0, 0)
                })
                row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

                if (!isCurrent) {
                    fun miniBtn(label: String, desc: String, tint: Int = readableAccent, onClick: () -> Unit) = TextView(a).apply {
                        text = label
                        textSize = 16f
                        setTextColor(tint)
                        gravity = Gravity.CENTER
                        contentDescription = desc
                        setBackgroundResource(R.drawable.bg_icon_ghost)
                        isClickable = true
                        isFocusable = true
                        layoutParams = LinearLayout.LayoutParams(a.dp(44), a.dp(44))
                        setOnClickListener {
                            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            onClick()
                        }
                    }
                    if (idx > curIdx + 1) {
                        row.addView(miniBtn("↑", "Поднять выше") { Playback.moveInQueue(idx, idx - 1); render() })
                    }
                    if (idx < items.lastIndex) {
                        row.addView(miniBtn("↓", "Опустить ниже") { Playback.moveInQueue(idx, idx + 1); render() })
                    }
                    row.addView(miniBtn("✕", "Удалить из очереди", ColorUtils.blendARGB(accent2, Color.WHITE, 0.25f)) {
                        Playback.removeFromQueue(idx); render()
                    })
                }
                list.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = a.dp(8)
                })
            }
        }

        render()
        dlg.setContentView(root)
        dlg.makeGlassSheet(root) {
            val sheet = dlg.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            if (sheet != null) BottomSheetBehavior.from(sheet).apply {
                skipCollapsed = true
                state = BottomSheetBehavior.STATE_EXPANDED
            }
        }
        dlg.show()
    }
}
