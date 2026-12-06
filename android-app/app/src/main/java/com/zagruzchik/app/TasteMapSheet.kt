package com.zagruzchik.app

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.FileProvider
import androidx.core.content.res.ResourcesCompat
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import java.io.File
import java.util.Locale

/**
 * «Карта вкуса» (SoundAura Wrapped в реальном времени):
 * - Часы прослушивания, число треков и любимых
 * - Топ-5 исполнителей с визуальными шкалами
 * - Музыкальная ДНК (главные теги и настроение)
 * - Экспорт красивой карточки-итога для Telegram / Stories
 */
object TasteMapSheet {

    fun show(a: Activity, snack: (String) -> Unit) {
        val dlg = BottomSheetDialog(a)
        val onSurface = 0xFFF4F4F5.toInt()
        val muted = 0xFFA8A4B8.toInt()

        val history = History.all.filter { it.kind == Kind.MUSIC }
        val favs = Library.favorites
        val totalSec = history.sumOf { if (it.track.durationSec > 0) it.track.durationSec.toLong() else 200L }
        val totalHours = (totalSec / 3600.0)
        val topArtists = (favs + history.map { it.track })
            .filter { it.artist.isNotBlank() && it.artist != "Скачано" }
            .groupingBy { Library.mainArtist(it.artist).ifBlank { it.artist } }
            .eachCount()
            .entries.sortedByDescending { it.value }
            .take(5)
        val topTags = Tags.profile().entries
            .filter { it.key !in setOf("русский", "иностранный", "без цензуры") }
            .sortedByDescending { it.value }
            .take(6)
            .map { it.key }

        val root = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(20), 0, a.dp(20), a.dp(24))
        }
        root.addView(glassDragHandle(a))

        val head = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, a.dp(12))
        }
        val titleCol = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(TextView(a).apply {
            text = "Карта вкуса"
            textSize = 23f
            setTextColor(Color.WHITE)
            typeface = ResourcesCompat.getFont(a, R.font.onest_bold)
        })
        titleCol.addView(TextView(a).apply {
            text = "Ваша музыкальная статистика"
            textSize = 13f
            setTextColor(muted)
        })
        head.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val shareBtn = TextView(a).apply {
            text = "Поделиться"
            textSize = 13f
            setTextColor(Color.WHITE)
            typeface = ResourcesCompat.getFont(a, R.font.onest_semibold)
            setPadding(a.dp(14), a.dp(8), a.dp(14), a.dp(8))
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Aura.VIOLET, Aura.PINK),
            ).apply { cornerRadius = a.dp(16).toFloat() }
            setOnClickListener {
                runCatching {
                    val file = renderShareCard(a, totalHours, favs.size, history.size, topArtists, topTags)
                    val uri = FileProvider.getUriForFile(a, a.packageName + ".files", file)
                    val intent = Intent(Intent.ACTION_SEND)
                        .setType("image/png")
                        .putExtra(Intent.EXTRA_STREAM, uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    a.startActivity(Intent.createChooser(intent, "Поделиться картой вкуса"))
                }.onFailure { snack("Не удалось создать карточку") }
            }
        }
        head.addView(shareBtn)
        root.addView(head)

        val content = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(a).apply {
            isVerticalScrollBarEnabled = false
            addView(content)
        }

        // 1. Блок цифр (3 стеклянные карточки в ряд)
        val statsRow = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
        fun statCard(value: String, label: String, marginStartDp: Int = 0) {
            val card = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(a.dp(10), a.dp(14), a.dp(10), a.dp(14))
                background = GradientDrawable().apply {
                    cornerRadius = a.dp(18).toFloat()
                    setColor(0x18FFFFFF)
                    setStroke(a.dp(1), 0x1EFFFFFF)
                }
                addView(TextView(a).apply {
                    text = value; textSize = 21f; setTextColor(Color.WHITE)
                    typeface = ResourcesCompat.getFont(a, R.font.onest_bold)
                })
                addView(TextView(a).apply {
                    text = label; textSize = 11.5f; setTextColor(muted)
                    setPadding(0, a.dp(3), 0, 0)
                })
            }
            statsRow.addView(card, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (marginStartDp > 0) marginStart = a.dp(marginStartDp)
            })
        }
        statCard(String.format(Locale.US, "%.1f ч", totalHours), "Прослушано")
        statCard(favs.size.toString(), "В любимом", 8)
        statCard(history.size.toString(), "В истории", 8)
        content.addView(statsRow)

        // 2. Топ исполнителей
        if (topArtists.isNotEmpty()) {
            content.addView(TextView(a).apply {
                text = "Топ исполнителей"
                textSize = 16f
                setTextColor(Color.WHITE)
                typeface = ResourcesCompat.getFont(a, R.font.onest_semibold)
                setPadding(a.dp(2), a.dp(18), 0, a.dp(10))
            })
            val maxCnt = topArtists.first().value.coerceAtLeast(1)
            topArtists.forEachIndexed { idx, (name, cnt) ->
                val row = LinearLayout(a).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(a.dp(12), a.dp(10), a.dp(12), a.dp(10))
                    background = GradientDrawable().apply {
                        cornerRadius = a.dp(14).toFloat()
                        setColor(0x12FFFFFF)
                    }
                    setOnClickListener { dlg.dismiss(); Rows.openArtist(a, name) }
                }
                val topLine = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                topLine.addView(TextView(a).apply {
                    text = "${idx + 1}.  $name"
                    textSize = 14.5f; setTextColor(onSurface)
                    typeface = ResourcesCompat.getFont(a, R.font.onest_semibold)
                    maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                topLine.addView(TextView(a).apply {
                    text = "$cnt треков"
                    textSize = 12f; setTextColor(0xFFD7BFFF.toInt())
                })
                row.addView(topLine)

                val barWrap = LinearLayout(a).apply {
                    orientation = LinearLayout.HORIZONTAL
                    background = GradientDrawable().apply { cornerRadius = a.dp(4).toFloat(); setColor(0x1AFFFFFF) }
                }
                val fill = View(a).apply {
                    background = GradientDrawable(
                        GradientDrawable.Orientation.LEFT_RIGHT,
                        intArrayOf(Aura.VIOLET, Aura.PINK),
                    ).apply { cornerRadius = a.dp(4).toFloat() }
                }
                val frac = (cnt.toFloat() / maxCnt).coerceIn(0.12f, 1f)
                barWrap.addView(fill, LinearLayout.LayoutParams(0, a.dp(5), frac))
                if (frac < 1f) barWrap.addView(View(a), LinearLayout.LayoutParams(0, a.dp(5), 1f - frac))
                row.addView(barWrap, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, a.dp(5)).apply {
                    topMargin = a.dp(8)
                })
                content.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = a.dp(8)
                })
            }
        }

        // 3. Музыкальная ДНК (главные жанры и теги)
        if (topTags.isNotEmpty()) {
            content.addView(TextView(a).apply {
                text = "Музыкальная ДНК"
                textSize = 16f
                setTextColor(Color.WHITE)
                typeface = ResourcesCompat.getFont(a, R.font.onest_semibold)
                setPadding(a.dp(2), a.dp(14), 0, a.dp(10))
            })
            val tagRow = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
            val tagScroll = android.widget.HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(tagRow) }
            topTags.forEachIndexed { idx, tag ->
                tagRow.addView(TextView(a).apply {
                    text = "#$tag"
                    textSize = 13f
                    setTextColor(0xFFE9DDFF.toInt())
                    typeface = ResourcesCompat.getFont(a, R.font.onest_medium)
                    setPadding(a.dp(12), a.dp(7), a.dp(12), a.dp(7))
                    background = GradientDrawable().apply {
                        cornerRadius = a.dp(14).toFloat()
                        setColor(0x2E8B5CF6)
                        setStroke(a.dp(1), 0x66A78BFA)
                    }
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    if (idx > 0) marginStart = a.dp(8)
                })
            }
            content.addView(tagScroll)
        }

        val maxH = (a.resources.displayMetrics.heightPixels * 0.68f).toInt()
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxH))

        dlg.setContentView(root)
        dlg.makeGlassSheet(root) {
            val sheet = dlg.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            if (sheet != null) BottomSheetBehavior.from(sheet).state = BottomSheetBehavior.STATE_EXPANDED
        }
        dlg.show()
    }

    private fun renderShareCard(
        a: Activity,
        hours: Double,
        favCount: Int,
        histCount: Int,
        topArtists: List<Map.Entry<String, Int>>,
        topTags: List<String>,
    ): File {
        val w = 1080
        val h = 1350
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(),
                intArrayOf(0xFF0E0B1A.toInt(), 0xFF1F1238.toInt(), 0xFF2E1030.toInt()), null, Shader.TileMode.CLAMP)
        }
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bg)

        val pTitle = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 72f; typeface = Typeface.DEFAULT_BOLD }
        val pSub = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xB8FFFFFF.toInt(); textSize = 36f }
        val pNum = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFD9B8FF.toInt(); textSize = 54f; typeface = Typeface.DEFAULT_BOLD }
        val pItem = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 44f; typeface = Typeface.DEFAULT_BOLD }
        val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x20FFFFFF }

        c.drawText("SOUNDAURA", 80f, 130f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFB896FF.toInt(); textSize = 30f; letterSpacing = 0.2f; typeface = Typeface.DEFAULT_BOLD })
        c.drawText("Моя карта вкуса", 80f, 220f, pTitle)
        c.drawText(String.format(Locale.US, "%.1f часов  ·  %d в любимом  ·  %d треков", hours, favCount, histCount), 80f, 290f, pSub)

        c.drawRoundRect(RectF(72f, 360f, w - 72f, 980f), 40f, 40f, cardPaint)
        c.drawText("Топ исполнителей", 120f, 445f, pNum)
        topArtists.forEachIndexed { idx, (name, cnt) ->
            val y = 540f + idx * 86f
            c.drawText("${idx + 1}. $name", 120f, y, pItem)
            c.drawText("$cnt", w - 180f, y, pSub)
        }

        if (topTags.isNotEmpty()) {
            c.drawText(topTags.joinToString("  ") { "#$it" }, 80f, 1110f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFE9DDFF.toInt(); textSize = 38f; typeface = Typeface.DEFAULT_BOLD
            })
        }
        c.drawText("SoundAura 10 · Бесконечная музыка", 80f, 1260f, pSub)

        val dir = File(a.cacheDir, "share/cards").apply { mkdirs() }
        val out = File(dir, "taste_map.png")
        out.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 95, it) }
        bmp.recycle()
        return out
    }
}
