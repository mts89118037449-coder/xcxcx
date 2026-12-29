package com.zagruzchik.app

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.isVisible
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.imageview.ShapeableImageView
import com.google.android.material.shape.ShapeAppearanceModel
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/**
 * Студия тегов и обложек SoundAura 11.0:
 * - Позволяет переименовать трек, сменить исполнителя и обложку (с хранением в track_overrides.json)
 * - Подбор HD-обложек через Deezer Search API (4 кликабельные миниатюры)
 * - Возможность в любой момент сбросить теги к исходным
 */
object TagEditor {

    data class Override(
        val title: String,
        val artist: String,
        val cover: String?,
    )

    private const val FILE_NAME = "track_overrides.json"
    private val cache = ConcurrentHashMap<String, Override>()
    @Volatile private var loaded = false

    private fun storeFile(ctx: Context): File = File(ctx.applicationContext.filesDir, FILE_NAME)

    @Synchronized
    fun ensure(ctx: Context) {
        if (loaded) return
        val file = storeFile(ctx)
        if (file.exists()) {
            val raw = runCatching { file.readText() }.getOrNull()
            if (!raw.isNullOrBlank()) {
                cache.clear()
                cache.putAll(parseJson(raw))
            }
        }
        loaded = true
    }

    @Synchronized
    private fun persist(ctx: Context) {
        runCatching {
            val file = storeFile(ctx)
            val tmp = File(file.path + ".tmp")
            tmp.writeText(toJson(cache))
            if (!tmp.renameTo(file)) {
                file.writeText(toJson(cache))
                tmp.delete()
            }
        }
    }

    internal fun parseJson(raw: String): Map<String, Override> {
        val out = LinkedHashMap<String, Override>()
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return out
        val keys = root.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val o = root.optJSONObject(k) ?: continue
            val title = o.optString("title").trim()
            val artist = o.optString("artist").trim()
            val cover = o.optString("cover").trim().ifEmpty { null }
            if (title.isNotEmpty()) {
                out[k] = Override(title = title, artist = artist, cover = cover)
            }
        }
        return out
    }

    internal fun toJson(map: Map<String, Override>): String {
        val root = JSONObject()
        for ((k, v) in map) {
            root.put(
                k,
                JSONObject()
                    .put("title", v.title)
                    .put("artist", v.artist)
                    .put("cover", v.cover.orEmpty()),
            )
        }
        return root.toString()
    }

    internal fun applyOverride(t: Track, o: Override?): Track {
        if (o == null) return t
        return t.copy(
            title = o.title.ifBlank { t.title },
            artist = o.artist,
            cover = o.cover ?: t.cover,
        )
    }

    fun apply(ctx: Context, t: Track): Track {
        ensure(ctx)
        return applyOverride(t, cache[Library.key(t)])
    }

    fun hasOverride(ctx: Context, t: Track): Boolean {
        ensure(ctx)
        return cache.containsKey(Library.key(t))
    }

    fun save(ctx: Context, original: Track, title: String, artist: String, cover: String?): Track {
        ensure(ctx)
        val cleanTitle = title.trim().ifBlank { original.title }
        val cleanArtist = artist.trim()
        val cleanCover = cover?.trim()?.ifBlank { null }
        val ov = Override(cleanTitle, cleanArtist, cleanCover)
        val key = Library.key(original)
        cache[key] = ov
        if (cleanCover != null) {
            runCatching { Images.rememberArtwork(key, cleanCover) }
        }
        persist(ctx)
        return applyOverride(original, ov)
    }

    fun reset(ctx: Context, original: Track): Track {
        ensure(ctx)
        cache.remove(Library.key(original))
        persist(ctx)
        return original
    }

    internal fun parseDeezerCovers(rawJson: String, limit: Int = 4): List<String> {
        val arr = runCatching { JSONObject(rawJson).optJSONArray("data") }.getOrNull() ?: return emptyList()
        val seen = LinkedHashSet<String>()
        for (i in 0 until arr.length()) {
            if (seen.size >= limit) break
            val item = arr.optJSONObject(i) ?: continue
            val album = item.optJSONObject("album") ?: continue
            val url = album.optString("cover_xl").ifBlank { null }
                ?: album.optString("cover_big").ifBlank { null }
                ?: album.optString("cover_medium").ifBlank { null }
                ?: continue
            seen += url
        }
        return seen.toList()
    }

    private fun searchHdCovers(query: String): List<String> = runCatching {
        if (query.isBlank()) return@runCatching emptyList()
        val url = "https://api.deezer.com/search?limit=10&q=${Http.enc(query)}"
        parseDeezerCovers(Http.get(url, timeoutMs = 5_000), limit = 4)
    }.getOrDefault(emptyList())

    fun showSheet(
        a: Activity,
        track: Track,
        snack: (String) -> Unit,
        onSaved: (Track) -> Unit = {},
    ) {
        ensure(a)
        val current = apply(a, track)
        val dlg = BottomSheetDialog(a)
        val onSurface = 0xFFF4F4F5.toInt()
        val muted = 0xFFA8A4B8.toInt()
        val fontBold = ResourcesCompat.getFont(a, R.font.onest_bold)
        val fontSemi = ResourcesCompat.getFont(a, R.font.onest_semibold)
        val fontMedium = ResourcesCompat.getFont(a, R.font.onest_medium)

        val root = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(20), 0, a.dp(20), a.dp(24))
        }
        root.addView(glassDragHandle(a))

        // Заголовок + живое превью обложки
        val header = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, a.dp(2), 0, a.dp(14))
        }
        val previewImg = ShapeableImageView(a).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            shapeAppearanceModel = ShapeAppearanceModel.builder()
                .setAllCornerSizes(a.dp(Ui.RADIUS_M).toFloat())
                .build()
            Images.intoTrack(this, current, R.drawable.ph_cover)
        }
        header.addView(previewImg, LinearLayout.LayoutParams(a.dp(54), a.dp(54)))

        val headCol = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(12), 0, 0, 0)
        }
        headCol.addView(TextView(a).apply {
            text = "Редактор тегов"
            textSize = 20f
            setTextColor(Color.WHITE)
            typeface = fontBold
        })
        headCol.addView(TextView(a).apply {
            text = if (hasOverride(a, track)) "Изменено вручную" else "Название, артист и HD-обложка"
            textSize = 12.5f
            setTextColor(muted)
            typeface = fontMedium
        })
        header.addView(headCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(header)

        fun labeledInput(label: String, initial: String, hint: String, inputType: Int): EditText {
            root.addView(TextView(a).apply {
                text = label
                textSize = 12f
                setTextColor(muted)
                typeface = fontSemi
                setPadding(a.dp(4), a.dp(6), 0, a.dp(4))
            })
            return EditText(a).apply {
                setText(initial)
                this.hint = hint
                setHintTextColor(0x66FFFFFF)
                setTextColor(onSurface)
                textSize = 14.5f
                typeface = fontMedium
                this.inputType = inputType
                isSingleLine = true
                setPadding(a.dp(14), a.dp(12), a.dp(14), a.dp(12))
                background = GradientDrawable().apply {
                    cornerRadius = a.dp(Ui.RADIUS_M).toFloat()
                    setColor(0x18FFFFFF)
                    setStroke(a.dp(1), 0x28FFFFFF)
                }
            }.also {
                root.addView(
                    it,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = a.dp(4)
                    },
                )
            }.also { it.auraField() }
        }

        val titleInput = labeledInput("Название", current.title, "Название трека", InputType.TYPE_CLASS_TEXT)
        val artistInput = labeledInput("Исполнитель", current.artist, "Имя артиста", InputType.TYPE_CLASS_TEXT)
        val coverInput = labeledInput("URL обложки", current.cover.orEmpty(), "https://...", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)

        // Блок подбора HD-обложек
        val thumbsRow = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_HORIZONTAL
            isVisible = false
            setPadding(0, a.dp(10), 0, a.dp(4))
        }

        val findCoverBtn = TextView(a).apply {
            text = "Подобрать HD-обложку"
            textSize = 14f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            typeface = fontSemi
            setPadding(a.dp(14), a.dp(11), a.dp(14), a.dp(11))
            background = GradientDrawable().apply {
                val acc = AuraDesign.accent(a)
                cornerRadius = a.dp(Ui.RADIUS_M).toFloat()
                setColor(androidx.core.graphics.ColorUtils.setAlphaComponent(acc, 0x24))
                setStroke(a.dp(1), androidx.core.graphics.ColorUtils.setAlphaComponent(acc, 0x66))
            }
        }
        findCoverBtn.setOnClickListener {
            val q = "${artistInput.text} ${titleInput.text}".trim().ifBlank { track.query }
            findCoverBtn.isEnabled = false
            findCoverBtn.text = "Ищу HD-обложки…"
            thread(name = "tag-cover-search") {
                val covers = searchHdCovers(q)
                a.runOnUiThread {
                    if (a.isFinishing || a.isDestroyed) return@runOnUiThread
                    findCoverBtn.isEnabled = true
                    findCoverBtn.text = "Подобрать HD-обложку"
                    thumbsRow.removeAllViews()
                    if (covers.isEmpty()) {
                        thumbsRow.isVisible = false
                        snack("Обложки по запросу не найдены")
                        return@runOnUiThread
                    }
                    thumbsRow.isVisible = true
                    val frames = ArrayList<FrameLayout>(covers.size)
                    fun highlight(selectedIdx: Int) {
                        frames.forEachIndexed { i, frame ->
                            frame.background = GradientDrawable().apply {
                                cornerRadius = a.dp(Ui.RADIUS_M).toFloat()
                                setColor(0x16FFFFFF)
                                setStroke(
                                    a.dp(if (i == selectedIdx) 2 else 1),
                                    if (i == selectedIdx) Aura.PINK else 0x26FFFFFF,
                                )
                            }
                        }
                    }
                    covers.forEachIndexed { idx, url ->
                        val holder = FrameLayout(a).apply {
                            setPadding(a.dp(3), a.dp(3), a.dp(3), a.dp(3))
                        }
                        val iv = ShapeableImageView(a).apply {
                            scaleType = ImageView.ScaleType.CENTER_CROP
                            shapeAppearanceModel = ShapeAppearanceModel.builder()
                                .setAllCornerSizes(a.dp(11).toFloat())
                                .build()
                            Images.into(this, url, R.drawable.ph_cover)
                        }
                        holder.addView(iv, FrameLayout.LayoutParams(a.dp(66), a.dp(66)))
                        holder.setOnClickListener {
                            coverInput.setText(url)
                            Images.into(previewImg, url, R.drawable.ph_cover)
                            highlight(idx)
                        }
                        frames += holder
                        thumbsRow.addView(
                            holder,
                            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                                if (idx > 0) marginStart = a.dp(8)
                            },
                        )
                    }
                    highlight(-1)
                }
            }
        }
        root.addView(
            findCoverBtn,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = a.dp(10)
            },
        )
        root.addView(thumbsRow)

        // Нижний ряд кнопок: «Сбросить» и «Сохранить»
        val actions = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, a.dp(16), 0, 0)
        }

        val resetBtn = TextView(a).apply {
            text = "Сбросить"
            textSize = 14.5f
            setTextColor(0xFFFF7A9A.toInt())
            gravity = Gravity.CENTER
            typeface = fontSemi
            setPadding(a.dp(14), a.dp(13), a.dp(14), a.dp(13))
            background = GradientDrawable().apply {
                cornerRadius = a.dp(Ui.RADIUS_M).toFloat()
                setColor(0x18FFFFFF)
                setStroke(a.dp(1), 0x33FF4D7A)
            }
            setOnClickListener {
                val restored = reset(a, track)
                onSaved(restored)
                snack("Исходные теги восстановлены")
                dlg.dismiss()
            }
        }
        actions.addView(resetBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val saveBtn = TextView(a).apply {
            text = "Сохранить"
            textSize = 14.5f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            typeface = fontSemi
            setPadding(a.dp(14), a.dp(13), a.dp(14), a.dp(13))
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Aura.VIOLET, Aura.PINK),
            ).apply { cornerRadius = a.dp(Ui.RADIUS_M).toFloat() }
            setOnClickListener {
                val newTitle = titleInput.text.toString().trim()
                if (newTitle.isEmpty()) {
                    snack("Введите название трека")
                    return@setOnClickListener
                }
                val newArtist = artistInput.text.toString().trim()
                val newCover = coverInput.text.toString().trim().ifEmpty { null }
                val updated = save(a, track, newTitle, newArtist, newCover)
                onSaved(updated)
                snack("Теги сохранены")
                dlg.dismiss()
            }
        }
        actions.addView(
            saveBtn,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.4f).apply {
                marginStart = a.dp(10)
            },
        )
        root.addView(actions)

        val scroll = ScrollView(a).apply {
            isVerticalScrollBarEnabled = false
            addView(root)
        }
        dlg.setContentView(scroll)
        dlg.makeGlassSheet(scroll) {
            dlg.behavior.state = BottomSheetBehavior.STATE_EXPANDED
            dlg.behavior.skipCollapsed = true
        }
        dlg.show()
    }
}
