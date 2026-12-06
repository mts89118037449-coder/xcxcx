package com.zagruzchik.app

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextPaint
import android.text.TextUtils
import android.view.HapticFeedbackConstants
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.FileProvider
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import java.io.File
import java.io.FileOutputStream
import kotlin.concurrent.thread

/**
 * Экспорт плейлистов SoundAura 15.0:
 * 1) Текстовый список для Telegram и мессенджеров
 * 2) Стандартный файл `.m3u`
 * 3) Красивая карточка-постер 1080×1350 PNG
 */
object PlaylistExporter {

    private const val POSTER_W = 1080
    private const val POSTER_H = 1350
    private const val POSTER_MAX_TRACKS = 12

    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val safeFileRegex = Regex("""[^\p{L}\p{N}_-]+""")

    /**
     * Чистая JVM-тестируемая генерация текстового списка плейлиста.
     * Формат: заголовок, нумерованные строки `1. Artist — Title`, подпись `SoundAura`.
     */
    internal fun toTextList(name: String, tracks: List<Track>): String {
        val title = name.trim().ifEmpty { "Плейлист" }
        val sb = StringBuilder()
        sb.append(title).append('\n')
        if (tracks.isNotEmpty()) {
            sb.append('\n')
            tracks.forEachIndexed { idx, t ->
                val line = if (t.artist.isNotBlank()) "${t.artist.trim()} — ${t.title.trim()}" else t.title.trim()
                sb.append(idx + 1).append(". ").append(line).append('\n')
            }
        }
        sb.append('\n').append("SoundAura")
        return sb.toString()
    }

    /**
     * Чистая JVM-тестируемая генерация файла M3U.
     * Формат: `#EXTM3U`, `#PLAYLIST:...`, `#EXTINF:dur,Artist - Title`, URL/placeholder.
     */
    internal fun toM3u(name: String, tracks: List<Track>): String {
        val cleanName = name.replace('\n', ' ').replace('\r', ' ').trim().ifEmpty { "SoundAura Playlist" }
        val sb = StringBuilder()
        sb.append("#EXTM3U\n")
        sb.append("#PLAYLIST:").append(cleanName).append('\n')
        tracks.forEachIndexed { idx, t ->
            val dur = if (t.durationSec > 0) t.durationSec else -1
            val cleanArtist = t.artist.replace('\n', ' ').replace('\r', ' ').trim()
            val cleanTitle = t.title.replace('\n', ' ').replace('\r', ' ').trim()
            val label = if (cleanArtist.isNotEmpty()) "$cleanArtist - $cleanTitle" else cleanTitle
            sb.append("#EXTINF:").append(dur).append(',').append(label).append('\n')
            val url = t.url?.trim()?.takeIf { it.isNotEmpty() }
                ?: "soundaura://track/${idx + 1}/${safeSlug(label)}"
            sb.append(url).append('\n')
        }
        return sb.toString()
    }

    private fun safeSlug(raw: String): String = raw
        .lowercase()
        .replace(safeFileRegex, "_")
        .trim('_')
        .take(48)
        .ifEmpty { "track" }

    private fun tracksWord(count: Int): String {
        val mod100 = count % 100
        val mod10 = count % 10
        val word = when {
            mod100 in 11..14 -> "треков"
            mod10 == 1 -> "трек"
            mod10 in 2..4 -> "трека"
            else -> "треков"
        }
        return "$count $word"
    }

    /**
     * Рендерит тёмную градиентную карточку-постер 1080×1350 PNG с названием,
     * количеством треков и топ-12 треками в `cacheDir/share/cards/playlist_poster.png`.
     */
    fun renderPosterCard(a: Activity, name: String, tracks: List<Track>): File {
        val dir = File(a.cacheDir, "share/cards").apply { mkdirs() }
        val outFile = File(dir, "playlist_poster.png")

        val fontBold = ResourcesCompat.getFont(a, R.font.onest_bold) ?: Typeface.DEFAULT_BOLD
        val fontSemi = ResourcesCompat.getFont(a, R.font.onest_semibold) ?: Typeface.DEFAULT_BOLD
        val fontMed = ResourcesCompat.getFont(a, R.font.onest_medium) ?: Typeface.SANS_SERIF
        val fontReg = ResourcesCompat.getFont(a, R.font.onest_regular) ?: Typeface.SANS_SERIF

        val bmp = Bitmap.createBitmap(POSTER_W, POSTER_H, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bmp)

            // 1. Тёмный градиентный фон
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 0f, POSTER_W.toFloat(), POSTER_H.toFloat(),
                    intArrayOf(0xFF0E0B1D.toInt(), 0xFF1A1133.toInt(), 0xFF0A0A14.toInt()),
                    floatArrayOf(0f, 0.52f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRect(0f, 0f, POSTER_W.toFloat(), POSTER_H.toFloat(), bgPaint)

            // 2. Мягкие аура-свечения по углам
            val glowTopLeft = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    180f, 200f, 560f,
                    intArrayOf(ColorUtils.setAlphaComponent(Aura.VIOLET, 115), Color.TRANSPARENT),
                    null,
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawCircle(180f, 200f, 560f, glowTopLeft)

            val glowBottomRight = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    920f, 1160f, 540f,
                    intArrayOf(ColorUtils.setAlphaComponent(Aura.PINK, 105), Color.TRANSPARENT),
                    null,
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawCircle(920f, 1160f, 540f, glowBottomRight)

            // 3. Стеклянная карточка внутри постера
            val cardRect = RectF(64f, 64f, POSTER_W - 64f, POSTER_H - 64f)
            val cardBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x16FFFFFF }
            val cardStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2.5f
                color = 0x28FFFFFF
            }
            canvas.drawRoundRect(cardRect, 48f, 48f, cardBg)
            canvas.drawRoundRect(cardRect, 48f, 48f, cardStroke)

            val leftX = 122f
            val contentW = POSTER_W - leftX * 2f

            // Бейдж сверху
            val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = ColorUtils.setAlphaComponent(Aura.PINK, 230)
                typeface = fontSemi
                textSize = 24f
                letterSpacing = 0.14f
            }
            canvas.drawText("SOUNDAURA PLAYLIST", leftX, 152f, badgePaint)

            // Название плейлиста
            val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                typeface = fontBold
                textSize = 58f
            }
            val cleanTitle = name.trim().ifEmpty { "Мой плейлист" }
            val ellipsizedTitle = TextUtils.ellipsize(cleanTitle, titlePaint, contentW, TextUtils.TruncateAt.END).toString()
            canvas.drawText(ellipsizedTitle, leftX, 232f, titlePaint)

            // Количество треков
            val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFA8A4B8.toInt()
                typeface = fontMed
                textSize = 28f
            }
            canvas.drawText(tracksWord(tracks.size), leftX, 282f, subPaint)

            // Градиентная линия-разделитель
            val divPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    leftX, 316f, POSTER_W - leftX, 316f,
                    intArrayOf(Aura.VIOLET, Aura.PINK, Color.TRANSPARENT),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRoundRect(RectF(leftX, 316f, POSTER_W - leftX, 321f), 3f, 3f, divPaint)

            // Топ-12 треков
            val indexPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = ColorUtils.setAlphaComponent(Aura.PINK, 210)
                typeface = fontSemi
                textSize = 26f
            }
            val trackTitlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                typeface = fontSemi
                textSize = 29f
            }
            val trackArtistPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xB8FFFFFF.toInt()
                typeface = fontReg
                textSize = 23f
            }

            val topTracks = tracks.take(POSTER_MAX_TRACKS)
            val startY = 382f
            val rowH = 68f
            val textStartX = leftX + 58f
            val maxTextW = POSTER_W - leftX - textStartX

            topTracks.forEachIndexed { idx, t ->
                val y = startY + idx * rowH
                val num = (idx + 1).toString().padStart(2, '0')
                canvas.drawText(num, leftX, y, indexPaint)

                val tTitle = TextUtils.ellipsize(t.title.trim(), trackTitlePaint, maxTextW, TextUtils.TruncateAt.END).toString()
                canvas.drawText(tTitle, textStartX, y, trackTitlePaint)

                if (t.artist.isNotBlank()) {
                    val tArtist = TextUtils.ellipsize(t.artist.trim(), trackArtistPaint, maxTextW, TextUtils.TruncateAt.END).toString()
                    canvas.drawText(tArtist, textStartX, y + 28f, trackArtistPaint)
                }
            }

            if (tracks.size > POSTER_MAX_TRACKS) {
                val morePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = 0xFFA8A4B8.toInt()
                    typeface = fontMed
                    textSize = 24f
                }
                val moreCount = tracks.size - POSTER_MAX_TRACKS
                canvas.drawText("+ ещё ${tracksWord(moreCount)}", textStartX, startY + POSTER_MAX_TRACKS * rowH + 6f, morePaint)
            }

            // Подвал SoundAura
            val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    leftX, 0f, leftX + 240f, 0f,
                    intArrayOf(Aura.VIOLET, Aura.ORCHID, Aura.PINK),
                    null,
                    Shader.TileMode.CLAMP,
                )
                typeface = fontBold
                textSize = 32f
            }
            canvas.drawText("SoundAura", leftX, POSTER_H - 110f, footerPaint)

            FileOutputStream(outFile).use { fos ->
                bmp.compress(Bitmap.CompressFormat.PNG, 95, fos)
            }
        } finally {
            bmp.recycle()
        }
        return outFile
    }

    /**
     * Стеклянная панель экспорта плейлиста с 3 форматами:
     * «Текст (Telegram)», «Файл .m3u», «Карточка-постер (PNG)».
     */
    fun showSheet(a: Activity, name: String, tracks: List<Track>, snack: (String) -> Unit) {
        if (tracks.isEmpty()) {
            snack("Плейлист пуст")
            return
        }

        val dlg = BottomSheetDialog(a)
        val muted = 0xFFA8A4B8.toInt()
        val fontSemi = ResourcesCompat.getFont(a, R.font.onest_semibold)
        val fontMed = ResourcesCompat.getFont(a, R.font.onest_medium)
        val fontReg = ResourcesCompat.getFont(a, R.font.onest_regular)

        val root = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(20), 0, a.dp(20), a.dp(26))
        }
        root.addView(glassDragHandle(a))

        root.addView(TextView(a).apply {
            text = "Экспорт плейлиста"
            textSize = 20f
            setTextColor(Color.WHITE)
            typeface = fontSemi
        })
        root.addView(TextView(a).apply {
            text = "${name.trim().ifEmpty { "Плейлист" }} · ${tracksWord(tracks.size)}"
            textSize = 13f
            setTextColor(muted)
            typeface = fontReg
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, a.dp(3), 0, a.dp(16))
        })

        fun actionButton(title: String, subtitle: String, accent: Boolean = false, onClick: (TextView) -> Unit): LinearLayout {
            val box = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(a.dp(16), a.dp(14), a.dp(16), a.dp(14))
                background = if (accent) {
                    GradientDrawable(
                        GradientDrawable.Orientation.LEFT_RIGHT,
                        intArrayOf(Aura.VIOLET, Aura.PINK),
                    ).apply { cornerRadius = a.dp(16).toFloat() }
                } else {
                    GradientDrawable().apply {
                        cornerRadius = a.dp(16).toFloat()
                        setColor(0x16FFFFFF)
                        setStroke(a.dp(1), 0x24FFFFFF)
                    }
                }
            }
            val tvTitle = TextView(a).apply {
                text = title
                textSize = 15.5f
                setTextColor(Color.WHITE)
                typeface = fontSemi
            }
            val tvSub = TextView(a).apply {
                text = subtitle
                textSize = 12.5f
                setTextColor(if (accent) 0xE0FFFFFF.toInt() else muted)
                typeface = fontMed
                setPadding(0, a.dp(2), 0, 0)
            }
            box.addView(tvTitle)
            box.addView(tvSub)
            box.setOnClickListener { v ->
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                onClick(tvTitle)
            }
            return box
        }

        // 1. Текст (Telegram)
        val textBtn = actionButton(
            title = "Текст (Telegram)",
            subtitle = "Нумерованный список треков для чатов и заметок",
        ) {
            val content = toTextList(name, tracks)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, name.trim().ifEmpty { "Плейлист SoundAura" })
                putExtra(Intent.EXTRA_TEXT, content)
            }
            runCatching {
                a.startActivity(Intent.createChooser(intent, "Поделиться списком"))
                dlg.dismiss()
            }.onFailure {
                snack("Не удалось открыть меню отправки")
            }
        }

        // 2. Файл .m3u
        val m3uBtn = actionButton(
            title = "Файл .m3u",
            subtitle = "Универсальный плейлист для плееров и компьютеров",
        ) {
            runCatching {
                val dir = File(a.cacheDir, "share/playlists").apply { mkdirs() }
                val fileName = safeSlug(name.ifBlank { "soundaura_playlist" }) + ".m3u"
                val file = File(dir, fileName)
                file.writeText(toM3u(name, tracks), Charsets.UTF_8)
                val uri = FileProvider.getUriForFile(a, a.packageName + ".files", file)
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "audio/x-mpegurl"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, fileName)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                a.startActivity(Intent.createChooser(intent, "Отправить .m3u"))
                dlg.dismiss()
            }.onFailure {
                snack("Не удалось создать файл .m3u")
            }
        }

        // 3. Карточка-постер (PNG)
        val posterBtn = actionButton(
            title = "Карточка-постер (PNG)",
            subtitle = "Красивый постер 1080×1350 для сторис и каналов",
            accent = true,
        ) { titleView ->
            titleView.text = "Рисую постер…"
            thread(name = "sa-poster-render") {
                val file = runCatching { renderPosterCard(a, name, tracks) }.getOrNull()
                main.post {
                    if (a.isDestroyed) return@post
                    titleView.text = "Карточка-постер (PNG)"
                    if (file == null || !file.exists()) {
                        snack("Не удалось создать постер")
                        return@post
                    }
                    runCatching {
                        val uri = FileProvider.getUriForFile(a, a.packageName + ".files", file)
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "image/png"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        a.startActivity(Intent.createChooser(intent, "Поделиться постером"))
                        if (dlg.isShowing) dlg.dismiss()
                    }.onFailure {
                        snack("Не удалось отправить постер")
                    }
                }
            }
        }

        val lp = {
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = a.dp(10)
            }
        }
        root.addView(textBtn, lp())
        root.addView(m3uBtn, lp())
        root.addView(posterBtn, lp())

        dlg.makeGlassSheet(root) {
            dlg.behavior.state = BottomSheetBehavior.STATE_EXPANDED
            dlg.behavior.skipCollapsed = true
        }
        dlg.show()
    }
}
