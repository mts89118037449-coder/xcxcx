package com.zagruzchik.app

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors

/**
 * Конструктор личных радиостанций («Свои волны»).
 * Пользователь задаёт артистов, настроение и язык, а SoundAura собирает живую волну.
 */
object CustomStations {
    private const val FILE_NAME = "custom_stations.json"

    data class Station(
        val id: String,
        val name: String,
        val artists: List<String>,
        val mood: AuraTuner.Mood,
        val lang: AuraTuner.Lang,
    )

    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "sa-stations-io") }

    @Volatile private var cache: List<Station>? = null
    private val lock = Any()

    internal fun parseJson(raw: String): List<Station> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            val out = ArrayList<Station>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id", "").trim()
                val name = o.optString("name", "").trim()
                if (id.isEmpty() || name.isEmpty()) continue
                val artistsArr = o.optJSONArray("artists")
                val artists = mutableListOf<String>()
                if (artistsArr != null) {
                    for (j in 0 until artistsArr.length()) {
                        val a = artistsArr.optString(j, "").trim()
                        if (a.isNotEmpty()) artists += a
                    }
                }
                val moodName = o.optString("mood", AuraTuner.Mood.ANY.name)
                val langName = o.optString("lang", AuraTuner.Lang.ANY.name)
                val mood = runCatching { AuraTuner.Mood.valueOf(moodName) }.getOrDefault(AuraTuner.Mood.ANY)
                val lang = runCatching { AuraTuner.Lang.valueOf(langName) }.getOrDefault(AuraTuner.Lang.ANY)
                out += Station(
                    id = id,
                    name = name,
                    artists = artists.distinct(),
                    mood = mood,
                    lang = lang,
                )
            }
            out
        }.getOrDefault(emptyList())
    }

    internal fun toJson(list: List<Station>): String {
        val arr = JSONArray()
        list.forEach { s ->
            val o = JSONObject().apply {
                put("id", s.id)
                put("name", s.name)
                put("artists", JSONArray(s.artists))
                put("mood", s.mood.name)
                put("lang", s.lang.name)
            }
            arr.put(o)
        }
        return arr.toString()
    }

    private fun storeFile(ctx: Context): File = File(ctx.applicationContext.filesDir, FILE_NAME)

    fun all(ctx: Context): List<Station> = synchronized(lock) {
        cache?.let { return it }
        val loaded = runCatching {
            val f = storeFile(ctx)
            if (f.exists()) parseJson(f.readText(Charsets.UTF_8)) else emptyList()
        }.getOrDefault(emptyList())
        cache = loaded
        loaded
    }

    fun save(ctx: Context, s: Station) = synchronized(lock) {
        val current = all(ctx).toMutableList()
        val idx = current.indexOfFirst { it.id == s.id }
        if (idx >= 0) current[idx] = s else current.add(0, s)
        val snapshot = current.toList()
        cache = snapshot
        runCatching { storeFile(ctx).writeText(toJson(snapshot), Charsets.UTF_8) }
    }

    fun delete(ctx: Context, id: String) = synchronized(lock) {
        val snapshot = all(ctx).filterNot { it.id == id }
        cache = snapshot
        runCatching { storeFile(ctx).writeText(toJson(snapshot), Charsets.UTF_8) }
    }

    fun play(a: Activity, s: Station, snack: (String) -> Unit) {
        snack("Собираем волну «${s.name}»…")
        io.execute {
            val tracks = mutableListOf<Track>()
            val favs = Library.favorites
            val artistKeys = s.artists.map { it.lowercase() }.filter { it.isNotBlank() }

            if (artistKeys.isNotEmpty()) {
                favs.filter { t ->
                    val ta = t.artist.lowercase()
                    artistKeys.any { k -> ta.contains(k) || k.contains(ta) }
                }.shuffled().take(12).let { tracks.addAll(it) }
            }

            s.artists.take(5).forEach { artist ->
                runCatching {
                    val found = MusicSearch.search(artist, 8)
                    tracks.addAll(found)
                }
            }

            if (tracks.isEmpty() && favs.isNotEmpty()) {
                tracks.addAll(favs.shuffled().take(20))
            }

            val deduped = tracks
                .distinctBy { Library.key(it) }
                .shuffled()
                .take(35)

            val session = AuraSession(s.artists.take(4)).apply {
                if (deduped.isNotEmpty()) registerFeatures(deduped)
                setTuning(AuraTuner.Config(mood = s.mood, lang = s.lang))
            }

            main.post {
                if (a.isFinishing || a.isDestroyed) return@post
                if (deduped.isEmpty()) {
                    snack("Не удалось найти треки для «${s.name}»")
                    return@post
                }
                val items = deduped.map { Playback.QItem(it, Library.localFor(it), it.url) }
                Playback.playAura(a, items, session)
                snack("Станция «${s.name}» запущена")
            }
        }
    }

    fun showBuilderSheet(a: Activity, snack: (String) -> Unit, onSaved: () -> Unit = {}) {
        var mood = AuraTuner.Mood.ANY
        var lang = AuraTuner.Lang.ANY

        val dlg = BottomSheetDialog(a)
        val muted = 0xFFA8A4B8.toInt()
        val fontBold = ResourcesCompat.getFont(a, R.font.onest_bold)
        val fontSemi = ResourcesCompat.getFont(a, R.font.onest_semibold)
        val fontMed = ResourcesCompat.getFont(a, R.font.onest_medium)

        val root = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(20), 0, a.dp(20), a.dp(24))
        }
        root.addView(glassDragHandle(a))
        root.addView(TextView(a).apply {
            text = "Новая станция"
            textSize = 21f
            setTextColor(Color.WHITE)
            typeface = fontBold
        })
        root.addView(TextView(a).apply {
            text = "Выберите артистов, настроение и язык для своей бесконечной волны"
            textSize = 13f
            setTextColor(muted)
            setPadding(0, a.dp(3), 0, a.dp(14))
        })

        fun inputBg() = GradientDrawable().apply {
            cornerRadius = a.dp(Ui.RADIUS_M).toFloat()
            setColor(0x14FFFFFF)
            setStroke(a.dp(1), 0x24FFFFFF)
        }

        val form = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, a.dp(8))
        }
        val formScroll = object : androidx.core.widget.NestedScrollView(a) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val maxH = (a.resources.displayMetrics.heightPixels * 0.54f).toInt()
                val capped = MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST)
                super.onMeasure(widthMeasureSpec, capped)
            }
        }.apply {
            overScrollMode = View.OVER_SCROLL_NEVER
            isVerticalScrollBarEnabled = true
            addView(form, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        val nameInput = EditText(a).apply {
            hint = "Название станции (например: Ночной драйв)"
            setHintTextColor(0x70A8A4B8)
            setTextColor(Color.WHITE)
            textSize = 15f
            typeface = fontMed
            setSingleLine(true)
            setPadding(a.dp(14), a.dp(12), a.dp(14), a.dp(12))
            background = inputBg()
        }.also { it.auraField() }
        form.addView(nameInput, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val artistsInput = EditText(a).apply {
            hint = "Артисты через запятую (например: Miyagi, Скриптонит)"
            setHintTextColor(0x70A8A4B8)
            setTextColor(Color.WHITE)
            textSize = 14.5f
            typeface = fontMed
            maxLines = 2
            setPadding(a.dp(14), a.dp(12), a.dp(14), a.dp(12))
            background = inputBg()
        }.also { it.auraField() }
        form.addView(artistsInput, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = a.dp(10)
        })

        val topArtists = Library.favorites
            .map { it.artist.trim() }
            .filter { it.isNotEmpty() }
            .groupingBy { it }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .map { it.key }
            .take(10)

        if (topArtists.isNotEmpty()) {
            form.addView(TextView(a).apply {
                text = "Быстрый выбор из любимых"
                textSize = 12.5f
                setTextColor(muted)
                setPadding(a.dp(2), a.dp(10), 0, a.dp(6))
            })
            val pickGroup = com.google.android.material.chip.ChipGroup(a).apply {
                isSingleLine = false
                chipSpacingHorizontal = a.dp(8)
                chipSpacingVertical = a.dp(8)
            }
            topArtists.forEach { artist ->
                val chip = TextView(a).apply {
                    text = "+ $artist"
                    textSize = 12.5f
                    setTextColor(0xFFE4E4F0.toInt())
                    typeface = fontMed
                    setPadding(a.dp(12), a.dp(7), a.dp(12), a.dp(7))
                    background = GradientDrawable().apply {
                        cornerRadius = a.dp(12).toFloat()
                        setColor(0x18FFFFFF)
                        setStroke(a.dp(1), 0x26FFFFFF)
                    }
                    setOnClickListener {
                        it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        val existing = artistsInput.text?.toString().orEmpty()
                            .split(",")
                            .map { s -> s.trim() }
                            .filter { s -> s.isNotEmpty() }
                            .toMutableList()
                        if (existing.none { e -> e.equals(artist, ignoreCase = true) }) {
                            existing += artist
                            artistsInput.setText(existing.joinToString(", "))
                            artistsInput.setSelection(artistsInput.text.length)
                        }
                    }
                }
                pickGroup.addView(chip, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            form.addView(pickGroup, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        fun styleChip(tv: TextView, active: Boolean) {
            tv.background = GradientDrawable().apply {
                cornerRadius = a.dp(Ui.RADIUS_M).toFloat()
                if (active) {
                    val acc = AuraDesign.accent(a)
                    setColor(androidx.core.graphics.ColorUtils.setAlphaComponent(acc, 0x42))
                    setStroke(a.dp(1), androidx.core.graphics.ColorUtils.setAlphaComponent(AuraDesign.readableAccent(a), 0xCC))
                } else {
                    setColor(0x14FFFFFF)
                    setStroke(a.dp(1), 0x1EFFFFFF)
                }
            }
            tv.setTextColor(if (active) Color.WHITE else muted)
        }

        fun <T> addChips(title: String, items: Array<T>, labelOf: (T) -> String, get: () -> T, set: (T) -> Unit) {
            form.addView(TextView(a).apply {
                text = title
                textSize = 13f
                setTextColor(muted)
                setPadding(a.dp(2), a.dp(12), 0, a.dp(7))
            })
            val chipGroup = com.google.android.material.chip.ChipGroup(a).apply {
                isSingleLine = false
                chipSpacingHorizontal = a.dp(8)
                chipSpacingVertical = a.dp(8)
            }
            val views = mutableListOf<Pair<T, TextView>>()
            items.forEach { item ->
                val chip = TextView(a).apply {
                    text = labelOf(item)
                    textSize = 13.5f
                    typeface = fontMed
                    setPadding(a.dp(14), a.dp(9), a.dp(14), a.dp(9))
                }
                chipGroup.addView(chip, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                views += item to chip
                chip.setOnClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    set(item)
                    views.forEach { (k, v) -> styleChip(v, k == get()) }
                }
            }
            views.forEach { (k, v) -> styleChip(v, k == get()) }
            form.addView(chipGroup, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        addChips("Настроение", AuraTuner.Mood.values(), { it.label }, { mood }, { mood = it })
        addChips("Язык", AuraTuner.Lang.values(), { it.label }, { lang }, { lang = it })

        val createBtn = TextView(a).apply {
            text = "Создать станцию"
            textSize = 15.5f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            typeface = fontSemi
            setPadding(a.dp(16), a.dp(14), a.dp(16), a.dp(14))
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Aura.VIOLET, Aura.PINK),
            ).apply { cornerRadius = a.dp(Ui.RADIUS_L).toFloat() }
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                val artists = artistsInput.text?.toString().orEmpty()
                    .split(",")
                    .map { s -> s.trim() }
                    .filter { s -> s.isNotEmpty() }
                    .distinct()
                val rawName = nameInput.text?.toString().orEmpty().trim()
                val finalName = when {
                    rawName.isNotEmpty() -> rawName
                    artists.isNotEmpty() -> artists.take(2).joinToString(" & ")
                    else -> "Моя волна"
                }
                if (artists.isEmpty() && mood == AuraTuner.Mood.ANY && lang == AuraTuner.Lang.ANY) {
                    snack("Укажите хотя бы одного артиста или настроение")
                    return@setOnClickListener
                }
                val station = Station(
                    id = UUID.randomUUID().toString().take(8),
                    name = finalName,
                    artists = artists,
                    mood = mood,
                    lang = lang,
                )
                save(a, station)
                dlg.dismiss()
                snack("Станция «$finalName» сохранена")
                onSaved()
            }
        }
        root.addView(formScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(createBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = a.dp(14)
        })

        dlg.setContentView(root)
        dlg.makeGlassSheet(root) {
            val sheet = dlg.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            if (sheet != null) {
                BottomSheetBehavior.from(sheet).apply {
                    skipCollapsed = true
                    state = BottomSheetBehavior.STATE_EXPANDED
                }
            }
        }
        dlg.show()
    }

    fun buildHomeStrip(a: Activity, snack: (String) -> Unit, onRefresh: () -> Unit = {}): View {
        val fontSemi = ResourcesCompat.getFont(a, R.font.onest_semibold)
        val fontMed = ResourcesCompat.getFont(a, R.font.onest_medium)
        val muted = 0xFFA8A4B8.toInt()

        val chipGroup = com.google.android.material.chip.ChipGroup(a).apply {
            isSingleLine = false
            chipSpacingHorizontal = a.dp(8)
            chipSpacingVertical = a.dp(8)
            clipToPadding = false
            setPadding(a.dp(16), a.dp(4), a.dp(16), a.dp(4))
        }

        val stations = all(a)
        val palettes = arrayOf(
            intArrayOf(
                androidx.core.graphics.ColorUtils.setAlphaComponent(AuraDesign.coverTone(a, 0), 0x38),
                androidx.core.graphics.ColorUtils.setAlphaComponent(AuraDesign.coverTone(a, 1), 0x26),
            ),
            intArrayOf(0x383B82F6, 0x2606B6D4),
            intArrayOf(0x38F59E0B, 0x26EF4444),
            intArrayOf(
                0x3810B981,
                androidx.core.graphics.ColorUtils.setAlphaComponent(AuraDesign.coverTone(a, 0), 0x26),
            ),
        )

        stations.forEachIndexed { idx, s ->
            val card = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(a.dp(14), a.dp(12), a.dp(14), a.dp(12))
                background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    palettes[idx % palettes.size],
                ).apply {
                    cornerRadius = a.dp(Ui.RADIUS_L).toFloat()
                    setStroke(a.dp(1), 0x33FFFFFF)
                }
                setOnClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                    play(a, s, snack)
                }
                setOnLongClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    delete(a, s.id)
                    snack("Станция «${s.name}» удалена")
                    onRefresh()
                    true
                }
            }
            card.addView(TextView(a).apply {
                text = "▶ ${s.name}"
                textSize = 14f
                setTextColor(Color.WHITE)
                typeface = fontSemi
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            val sub = buildList {
                if (s.artists.isNotEmpty()) add(s.artists.take(2).joinToString(", "))
                if (s.mood != AuraTuner.Mood.ANY) add(s.mood.label)
                if (s.lang != AuraTuner.Lang.ANY) add(s.lang.label)
            }.joinToString(" · ").ifEmpty { "Персональная волна" }
            card.addView(TextView(a).apply {
                text = sub
                textSize = 11.5f
                setTextColor(muted)
                typeface = fontMed
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, a.dp(3), 0, 0)
            })
            chipGroup.addView(card, ViewGroup.LayoutParams(a.dp(168), ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        val addCard = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(a.dp(16), a.dp(12), a.dp(16), a.dp(12))
            background = GradientDrawable().apply {
                cornerRadius = a.dp(Ui.RADIUS_L).toFloat()
                setColor(0x16FFFFFF)
                setStroke(a.dp(1), 0x33FFFFFF)
            }
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                showBuilderSheet(a, snack, onRefresh)
            }
        }
        addCard.addView(TextView(a).apply {
            text = "+ Своя волна"
            textSize = 14f
            setTextColor(Color.WHITE)
            typeface = fontSemi
        })
        addCard.addView(TextView(a).apply {
            text = "Создать радио"
            textSize = 11.5f
            setTextColor(muted)
            typeface = fontMed
            setPadding(0, a.dp(3), 0, 0)
        })
        chipGroup.addView(addCard, ViewGroup.LayoutParams(a.dp(142), ViewGroup.LayoutParams.WRAP_CONTENT))

        return chipGroup
    }
}
