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
        val onSurface = 0xFFF4F4F5.toInt()
        val muted = 0xFFA8A4B8.toInt()
        val root = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(18), 0, a.dp(18), a.dp(20))
        }
        root.addView(glassDragHandle(a))

        val header = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(a.dp(4), 0, a.dp(4), a.dp(12))
        }
        val titleCol = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        val titleTv = TextView(a).apply {
            text = "Очередь"
            textSize = 21f
            setTextColor(Color.WHITE)
            typeface = ResourcesCompat.getFont(a, R.font.onest_semibold)
        }
        val countTv = TextView(a).apply {
            textSize = 12.5f
            setTextColor(muted)
        }
        titleCol.addView(titleTv)
        titleCol.addView(countTv)
        header.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val saveBtn = TextView(a).apply {
            text = "В плейлист"
            textSize = 13f
            setTextColor(Color.WHITE)
            typeface = ResourcesCompat.getFont(a, R.font.onest_medium)
            setPadding(a.dp(12), a.dp(7), a.dp(12), a.dp(7))
            background = GradientDrawable().apply {
                cornerRadius = a.dp(14).toFloat()
                setColor(0x308B5CF6)
                setStroke(a.dp(1), 0x80A78BFA.toInt())
            }
            setOnClickListener {
                val (_, items) = Playback.queueSnapshot()
                val tracks = items.map { it.track }.distinctBy { Library.key(it) }
                if (tracks.isEmpty()) return@setOnClickListener
                val stamp = SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date())
                Library.addPlaylist("Волна $stamp", "SoundAura", tracks)
                snack("Сохранено в плейлисты (${tracks.size} треков)")
            }
        }
        header.addView(saveBtn)
        root.addView(header)
        root.addView(glassDivider(a))

        val list = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(a).apply {
            isVerticalScrollBarEnabled = false
            addView(list)
        }
        val maxH = (a.resources.displayMetrics.heightPixels * 0.62f).toInt()
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxH))

        fun render() {
            list.removeAllViews()
            val (curIdx, items) = Playback.queueSnapshot()
            countTv.text = if (items.isEmpty()) "Очередь пуста" else "${items.size} треков"
            saveBtn.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
            if (items.isEmpty()) {
                list.addView(TextView(a).apply {
                    text = "Включите любую песню или «Ауру дня»"
                    textSize = 14f
                    setTextColor(muted)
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
                    setPadding(a.dp(8), a.dp(7), a.dp(4), a.dp(7))
                    if (isCurrent) {
                        background = GradientDrawable(
                            GradientDrawable.Orientation.LEFT_RIGHT,
                            intArrayOf(0x306A3DF0, 0x20FF4F9A),
                        ).apply {
                            cornerRadius = a.dp(14).toFloat()
                            setStroke(a.dp(1), 0x48A843C8)
                        }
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
                row.addView(cover, LinearLayout.LayoutParams(a.dp(44), a.dp(44)))

                val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(a.dp(12), 0, a.dp(6), 0) }
                col.addView(TextView(a).apply {
                    text = t.title
                    textSize = 14.5f
                    setTextColor(if (isCurrent) 0xFFE9DDFF.toInt() else onSurface)
                    typeface = ResourcesCompat.getFont(a, R.font.onest_semibold)
                    maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                })
                col.addView(TextView(a).apply {
                    text = if (isCurrent) "Сейчас играет · ${t.artist}" else t.artist
                    textSize = 12.5f
                    setTextColor(if (isCurrent) 0xFFD7BFFF.toInt() else muted)
                    maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                })
                row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

                if (!isCurrent) {
                    fun miniBtn(label: String, onClick: () -> Unit) = TextView(a).apply {
                        text = label
                        textSize = 15f
                        setTextColor(muted)
                        gravity = Gravity.CENTER
                        setPadding(a.dp(8), a.dp(6), a.dp(8), a.dp(6))
                        setOnClickListener {
                            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            onClick()
                        }
                    }
                    if (idx > curIdx + 1) {
                        row.addView(miniBtn("↑") { Playback.moveInQueue(idx, idx - 1); render() })
                    }
                    if (idx < items.lastIndex) {
                        row.addView(miniBtn("↓") { Playback.moveInQueue(idx, idx + 1); render() })
                    }
                    row.addView(miniBtn("✕") { Playback.removeFromQueue(idx); render() })
                }
                list.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = a.dp(4)
                })
            }
        }

        render()
        dlg.setContentView(root)
        dlg.makeGlassSheet(root) {
            val sheet = dlg.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            if (sheet != null) BottomSheetBehavior.from(sheet).state = BottomSheetBehavior.STATE_EXPANDED
        }
        dlg.show()
    }
}
