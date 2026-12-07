package com.zagruzchik.app

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.TextUtils
import android.util.Base64
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.concurrent.thread
import kotlin.math.roundToInt

/**
 * Aura Blend (SoundAura 21.0):
 * Совместимость музыкальных вкусов с другом по короткому 6-значному коду (через ntfy.sh на 12 часов)
 * и генерация общего 50/50 микса.
 */
object AuraBlend {

    data class BlendResult(
        val percent: Int,
        val commonArtists: List<String>,
        val mixedTracks: List<Track>,
    )

    private const val NTFY_BASE = "https://ntfy.sh/soundaura_blend_"
    private const val USER_AGENT = "SoundAura/21"
    private const val CONNECT_TIMEOUT_MS = 8_000
    private const val READ_TIMEOUT_MS = 10_000
    private const val GZ_PREFIX = "GZ:"
    private const val CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private const val CODE_LENGTH = 6
    private const val MAX_TASTE_TRACKS = 40
    private const val MAX_MIX_TRACKS = 40
    private const val MAX_COMMON_ARTISTS = 6

    private val secureRandom = SecureRandom()
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val artistSplitRegex = Regex("""\s*(?:,|&|\bx\b|\band\b|\bи\b|\bfeat\.?\b|\bft\.?\b)\s*""", RegexOption.IGNORE_CASE)
    private val normStripRegex = Regex("""[^\p{L}\p{N}\s]+""")

    private fun generateCode(length: Int = CODE_LENGTH): String {
        val sb = StringBuilder(length)
        repeat(length) {
            sb.append(CODE_ALPHABET[secureRandom.nextInt(CODE_ALPHABET.length)])
        }
        return sb.toString()
    }

    private fun compressPayload(text: String): String {
        val baos = ByteArrayOutputStream()
        GZIPOutputStream(baos).use { gz ->
            gz.write(text.toByteArray(Charsets.UTF_8))
        }
        return GZ_PREFIX + Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
    }

    private fun decompressPayload(payload: String): String {
        if (!payload.startsWith(GZ_PREFIX)) return payload
        val rawBytes = Base64.decode(payload.removePrefix(GZ_PREFIX), Base64.DEFAULT)
        return GZIPInputStream(ByteArrayInputStream(rawBytes)).bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    private fun normalizeToken(raw: String): String = raw
        .lowercase()
        .replace('ё', 'е')
        .replace(normStripRegex, " ")
        .replace(Regex("""\s+"""), " ")
        .trim()

    private fun splitArtists(artistField: String): List<Pair<String, String>> {
        if (artistField.isBlank()) return emptyList()
        return artistSplitRegex.split(artistField)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull { display ->
                val norm = normalizeToken(display)
                if (norm.isEmpty()) null else norm to display
            }
    }

    private fun trackKey(t: Track): String {
        val a = normalizeToken(t.artist)
        val ti = normalizeToken(t.title)
        return "$a|$ti"
    }

    /**
     * Чистая JVM-тестируемая функция вычисления совместимости вкусов и сборки 50/50 микса.
     */
    internal fun computeBlend(myTracks: List<Track>, friendTracks: List<Track>): BlendResult {
        val mine = myTracks.filter { it.title.isNotBlank() }
        val theirs = friendTracks.filter { it.title.isNotBlank() }

        val myArtistCounts = LinkedHashMap<String, Int>()
        val friendArtistCounts = LinkedHashMap<String, Int>()
        val displayArtist = LinkedHashMap<String, String>()

        for (t in mine) {
            for ((norm, display) in splitArtists(t.artist)) {
                myArtistCounts[norm] = (myArtistCounts[norm] ?: 0) + 1
                displayArtist.putIfAbsent(norm, display)
            }
        }
        for (t in theirs) {
            for ((norm, display) in splitArtists(t.artist)) {
                friendArtistCounts[norm] = (friendArtistCounts[norm] ?: 0) + 1
                displayArtist.putIfAbsent(norm, display)
            }
        }

        val myArtists = myArtistCounts.keys
        val friendArtists = friendArtistCounts.keys
        val commonArtistKeys = myArtists.intersect(friendArtists)

        val commonArtists = commonArtistKeys
            .sortedWith(
                compareByDescending<String> {
                    (myArtistCounts[it] ?: 0) + (friendArtistCounts[it] ?: 0)
                }.thenBy { it },
            )
            .take(MAX_COMMON_ARTISTS)
            .mapNotNull { displayArtist[it] }

        val myTrackKeys = mine.mapTo(HashSet()) { trackKey(it) }
        val friendTrackKeys = theirs.mapTo(HashSet()) { trackKey(it) }
        val commonTrackCount = myTrackKeys.intersect(friendTrackKeys).size

        val artistScore = if (myArtists.isEmpty() || friendArtists.isEmpty()) {
            0.0
        } else {
            (2.0 * commonArtistKeys.size) / (myArtists.size + friendArtists.size).toDouble()
        }
        val trackScore = if (myTrackKeys.isEmpty() || friendTrackKeys.isEmpty()) {
            0.0
        } else {
            (2.0 * commonTrackCount) / (myTrackKeys.size + friendTrackKeys.size).toDouble()
        }

        val rawScore = (artistScore * 0.65 + trackScore * 0.35).coerceIn(0.0, 1.0)
        val percent = (15.0 + rawScore * 84.0).roundToInt().coerceIn(15, 99)

        // 50/50 чередование треков обоих пользователей без дубликатов (до 40 треков)
        val seen = HashSet<String>()
        val mixed = ArrayList<Track>(MAX_MIX_TRACKS)
        var i = 0
        var j = 0
        var turnMine = true
        while (mixed.size < MAX_MIX_TRACKS && (i < mine.size || j < theirs.size)) {
            if (turnMine) {
                while (i < mine.size) {
                    val t = mine[i++]
                    val k = trackKey(t)
                    if (seen.add(k)) {
                        mixed += t
                        break
                    }
                }
            } else {
                while (j < theirs.size) {
                    val t = theirs[j++]
                    val k = trackKey(t)
                    if (seen.add(k)) {
                        mixed += t
                        break
                    }
                }
            }
            turnMine = !turnMine
        }

        return BlendResult(
            percent = percent,
            commonArtists = commonArtists,
            mixedTracks = mixed,
        )
    }

    /**
     * Собирает до 40 характерных треков текущего пользователя (избранное + недавняя история).
     */
    private fun collectMyTracks(): List<Track> {
        val seen = HashSet<String>()
        val out = ArrayList<Track>(MAX_TASTE_TRACKS)
        fun addAll(src: Iterable<Track>) {
            for (t in src) {
                if (out.size >= MAX_TASTE_TRACKS) break
                if (t.title.isBlank()) continue
                if (seen.add(trackKey(t))) out += t
            }
        }
        addAll(Library.favorites)
        addAll(
            History.all
                .filter { it.kind == Kind.MUSIC }
                .sortedByDescending { it.time }
                .map { it.track },
        )
        return out
    }

    /**
     * Компактный JSON-массив вкуса `[{t, a, c, d}, ...]` для передачи другу.
     */
    internal fun exportTasteJson(tracks: List<Track>): String {
        val arr = JSONArray()
        val seen = HashSet<String>()
        for (t in tracks) {
            if (arr.length() >= MAX_TASTE_TRACKS) break
            if (t.title.isBlank()) continue
            if (!seen.add(trackKey(t))) continue
            val o = JSONObject().apply {
                put("t", t.title)
                put("a", t.artist)
                if (!t.cover.isNullOrBlank()) put("c", t.cover)
                if (t.durationSec > 0) put("d", t.durationSec)
            }
            arr.put(o)
        }
        return arr.toString()
    }

    fun exportMyTasteJson(): String = exportTasteJson(collectMyTracks())

    /**
     * Разбирает компактный JSON вкуса `[{t, a, c, d}, ...]`.
     */
    internal fun parseTasteJson(raw: String): List<Track> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return emptyList()
        val arr = runCatching { JSONArray(trimmed) }.getOrNull() ?: return emptyList()
        val out = ArrayList<Track>(arr.length().coerceAtMost(MAX_TASTE_TRACKS))
        val seen = HashSet<String>()
        for (i in 0 until arr.length()) {
            if (out.size >= MAX_TASTE_TRACKS) break
            val o = arr.optJSONObject(i) ?: continue
            val title = o.optString("t", "").trim()
            if (title.isEmpty()) continue
            val artist = o.optString("a", "").trim()
            val cover = o.optString("c", "").trim().takeIf { it.isNotEmpty() }
            val dur = o.optInt("d", 0).coerceAtLeast(0)
            val track = Track(title = title, artist = artist, durationSec = dur, cover = cover)
            if (seen.add(trackKey(track))) out += track
        }
        return out
    }

    /**
     * Сжимает компактный слепок вкуса (GZIP+Base64) и загружает на `https://ntfy.sh/soundaura_blend_<code>`.
     * Возвращает короткий 6-значный код (например, `B4X8Q2`) или `null` при ошибке.
     */
    fun uploadMyTaste(): String? {
        val json = runCatching { exportMyTasteJson() }.getOrNull() ?: return null
        if (json == "[]") return null
        val payload = runCatching { compressPayload(json) }.getOrNull() ?: return null
        val code = generateCode()
        val conn = (URL("${NTFY_BASE}${code.lowercase()}").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            doOutput = true
            doInput = true
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Cache", "yes")
            setRequestProperty("Content-Type", "text/plain; charset=UTF-8")
        }
        return try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(payload) }
            if (conn.responseCode !in 200..299) return null
            runCatching { conn.inputStream.use { it.readBytes() } }
            code
        } catch (_: Throwable) {
            null
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Скачивает слепок вкуса друга по короткому коду с
     * `https://ntfy.sh/soundaura_blend_<code>/json?poll=1&since=12h`.
     */
    fun downloadFriendTaste(code: String): List<Track>? {
        val cleanCode = QrSync.normalizeCode(code)
        if (cleanCode.isEmpty()) return null
        val url = "${NTFY_BASE}${cleanCode.lowercase()}/json?poll=1&since=12h"
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            setRequestProperty("User-Agent", USER_AGENT)
        }
        return try {
            if (conn.responseCode !in 200..299) return null
            val ndjson = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val message = QrSync.extractLastNtfyMessage(ndjson) ?: return null
            val raw = decompressPayload(message.trim())
            parseTasteJson(raw).takeIf { it.isNotEmpty() }
        } catch (_: Throwable) {
            null
        } finally {
            conn.disconnect()
        }
    }

    private fun compatibilityCaption(percent: Int): String = when {
        percent >= 85 -> "Идеальная музыкальная волна"
        percent >= 65 -> "Очень близкие вкусы"
        percent >= 45 -> "Хорошее совпадение"
        percent >= 30 -> "Интересный контраст"
        else -> "Два разных музыкальных мира"
    }

    /**
     * Стеклянная панель Aura Blend:
     * 1) Создать мой код Blend (генерация и автокопирование)
     * 2) Сравнить по коду друга (бейдж %, общие артисты и запуск общего 50/50 микса)
     */
    fun showSheet(a: Activity, snack: (String) -> Unit) {
        val dlg = BottomSheetDialog(a)
        val muted = 0xFFA8A4B8.toInt()
        val fontBold = ResourcesCompat.getFont(a, R.font.onest_bold)
        val fontSemi = ResourcesCompat.getFont(a, R.font.onest_semibold)
        val fontMed = ResourcesCompat.getFont(a, R.font.onest_medium)
        val fontReg = ResourcesCompat.getFont(a, R.font.onest_regular)

        val root = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(20), 0, a.dp(20), a.dp(26))
        }
        root.addView(glassDragHandle(a))

        root.addView(TextView(a).apply {
            text = "Aura Blend"
            textSize = 22f
            setTextColor(Color.WHITE)
            typeface = fontBold ?: fontSemi
        })
        root.addView(TextView(a).apply {
            text = "Сравните музыкальные вкусы с другом и включите общий микс 50/50"
            textSize = 13f
            setTextColor(muted)
            typeface = fontReg
            setPadding(0, a.dp(3), 0, a.dp(16))
        })

        // Блок 1: Мой код Blend
        val myCodeCard = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(14), a.dp(14), a.dp(14), a.dp(14))
            background = GradientDrawable().apply {
                cornerRadius = a.dp(18).toFloat()
                setColor(0x14FFFFFF)
                setStroke(a.dp(1), 0x22FFFFFF)
            }
        }

        val generatedCodeBox = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding(a.dp(12), a.dp(10), a.dp(12), a.dp(10))
            background = GradientDrawable().apply {
                cornerRadius = a.dp(14).toFloat()
                setColor(ColorUtils.setAlphaComponent(Aura.VIOLET, 48))
                setStroke(a.dp(1), ColorUtils.setAlphaComponent(Aura.PINK, 90))
            }
        }
        val codeLabel = TextView(a).apply {
            textSize = 18f
            setTextColor(Color.WHITE)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            letterSpacing = 0.12f
        }
        val shareCodeBtn = TextView(a).apply {
            text = "Поделиться"
            textSize = 12.5f
            setTextColor(Color.WHITE)
            typeface = fontSemi
            setPadding(a.dp(12), a.dp(7), a.dp(12), a.dp(7))
            background = GradientDrawable().apply {
                cornerRadius = a.dp(12).toFloat()
                setColor(0x28FFFFFF)
            }
        }
        generatedCodeBox.addView(codeLabel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        generatedCodeBox.addView(shareCodeBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val createBtn = TextView(a).apply {
            text = "Создать мой код Blend"
            textSize = 15f
            typeface = fontSemi
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(a.dp(18), a.dp(13), a.dp(18), a.dp(13))
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Aura.VIOLET, Aura.PINK),
            ).apply {
                cornerRadius = a.dp(16).toFloat()
            }
        }

        var lastCode: String? = null
        shareCodeBtn.setOnClickListener {
            val code = lastCode ?: return@setOnClickListener
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, "Давай проверим совместимость вкусов в SoundAura! Мой код Blend: $code")
            }
            runCatching { a.startActivity(Intent.createChooser(shareIntent, "Отправить код Blend")) }
        }

        createBtn.setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            if (collectMyTracks().isEmpty()) {
                snack("Сначала послушайте или добавьте в избранное пару треков")
                return@setOnClickListener
            }
            createBtn.isEnabled = false
            createBtn.alpha = 0.65f
            createBtn.text = "Создаю код…"
            thread(name = "sa-blend-upload") {
                val code = uploadMyTaste()
                main.post {
                    if (a.isDestroyed || !dlg.isShowing) return@post
                    createBtn.isEnabled = true
                    createBtn.alpha = 1f
                    createBtn.text = "Создать мой код Blend"
                    if (code != null) {
                        lastCode = code
                        codeLabel.text = code
                        generatedCodeBox.visibility = View.VISIBLE
                        val cm = a.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("SoundAura Blend", code))
                        snack("Код Blend скопирован (действует 12 ч): $code")
                    } else {
                        snack("Не удалось создать код — проверьте интернет")
                    }
                }
            }
        }

        myCodeCard.addView(createBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        myCodeCard.addView(generatedCodeBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = a.dp(10)
        })
        root.addView(myCodeCard, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = a.dp(14)
        })

        // Блок 2: Сравнить по коду друга
        val compareCard = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(14), a.dp(14), a.dp(14), a.dp(14))
            background = GradientDrawable().apply {
                cornerRadius = a.dp(18).toFloat()
                setColor(0x14FFFFFF)
                setStroke(a.dp(1), 0x22FFFFFF)
            }
        }
        compareCard.addView(TextView(a).apply {
            text = "Сравнить по коду друга"
            textSize = 15f
            setTextColor(Color.WHITE)
            typeface = fontSemi
            setPadding(0, 0, 0, a.dp(10))
        })

        val inputRow = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val codeInput = EditText(a).apply {
            hint = "Код друга (например, B4X8Q2)"
            setHintTextColor(0x70FFFFFF)
            setTextColor(Color.WHITE)
            textSize = 14.5f
            typeface = fontMed
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setPadding(a.dp(14), a.dp(11), a.dp(14), a.dp(11))
            background = GradientDrawable().apply {
                cornerRadius = a.dp(14).toFloat()
                setColor(0x18FFFFFF)
                setStroke(a.dp(1), 0x28FFFFFF)
            }
        }
        val compareBtn = TextView(a).apply {
            text = "Сравнить"
            textSize = 14f
            typeface = fontSemi
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(a.dp(16), a.dp(12), a.dp(16), a.dp(12))
            background = GradientDrawable().apply {
                cornerRadius = a.dp(14).toFloat()
                setColor(Aura.VIOLET)
            }
        }
        inputRow.addView(codeInput, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = a.dp(8)
        })
        inputRow.addView(compareBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        compareCard.addView(inputRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // Контейнер результата сравнения
        val resultBox = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, a.dp(16), 0, 0)
        }
        val percentBadge = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(a.dp(16), a.dp(18), a.dp(16), a.dp(18))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(
                    ColorUtils.setAlphaComponent(Aura.VIOLET, 95),
                    ColorUtils.setAlphaComponent(Aura.PINK, 95),
                ),
            ).apply {
                cornerRadius = a.dp(20).toFloat()
                setStroke(a.dp(1), 0x44FFFFFF)
            }
        }
        val percentValue = TextView(a).apply {
            textSize = 44f
            setTextColor(Color.WHITE)
            typeface = fontBold ?: fontSemi
            gravity = Gravity.CENTER
        }
        val percentDesc = TextView(a).apply {
            textSize = 13.5f
            setTextColor(0xE6FFFFFF.toInt())
            typeface = fontMed
            gravity = Gravity.CENTER
        }
        percentBadge.addView(percentValue)
        percentBadge.addView(percentDesc)
        resultBox.addView(percentBadge, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val commonTitle = TextView(a).apply {
            text = "Общие исполнители"
            textSize = 12.5f
            setTextColor(muted)
            typeface = fontMed
            setPadding(0, a.dp(12), 0, a.dp(6))
            visibility = View.GONE
        }
        val artistsScroll = HorizontalScrollView(a).apply {
            isHorizontalScrollBarEnabled = false
            visibility = View.GONE
        }
        val artistsRow = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        artistsScroll.addView(artistsRow)
        resultBox.addView(commonTitle)
        resultBox.addView(artistsScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val playMixBtn = TextView(a).apply {
            text = "▶ Слушать Общий микс"
            textSize = 15f
            typeface = fontSemi
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(a.dp(18), a.dp(13), a.dp(18), a.dp(13))
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Aura.VIOLET, Aura.PINK),
            ).apply {
                cornerRadius = a.dp(16).toFloat()
            }
        }
        resultBox.addView(playMixBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = a.dp(14)
        })

        var currentBlend: BlendResult? = null
        playMixBtn.setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            val tracks = currentBlend?.mixedTracks.orEmpty()
            if (tracks.isEmpty()) {
                snack("Общий микс пока пуст")
                return@setOnClickListener
            }
            val qItems = tracks.map { Playback.QItem(it, Library.localFor(it)) }
            Playback.playQueue(a, qItems, 0, openScreen = true)
            dlg.dismiss()
        }

        compareBtn.setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            val entered = QrSync.normalizeCode(codeInput.text?.toString().orEmpty())
            if (entered.length < 4) {
                snack("Введите корректный 6-значный код друга")
                return@setOnClickListener
            }
            compareBtn.isEnabled = false
            compareBtn.alpha = 0.65f
            compareBtn.text = "…"
            val myTracks = collectMyTracks()
            thread(name = "sa-blend-download") {
                val friendTracks = downloadFriendTaste(entered)
                val result = friendTracks?.let { computeBlend(myTracks, it) }
                main.post {
                    if (a.isDestroyed || !dlg.isShowing) return@post
                    compareBtn.isEnabled = true
                    compareBtn.alpha = 1f
                    compareBtn.text = "Сравнить"
                    if (result == null) {
                        snack("Код не найден, устарел (действует 12 ч) или нет сети")
                        return@post
                    }
                    currentBlend = result
                    percentValue.text = "${result.percent}%"
                    percentDesc.text = "${compatibilityCaption(result.percent)} · ${result.mixedTracks.size} треков"

                    artistsRow.removeAllViews()
                    if (result.commonArtists.isNotEmpty()) {
                        commonTitle.visibility = View.VISIBLE
                        artistsScroll.visibility = View.VISIBLE
                        for (artist in result.commonArtists) {
                            val pill = TextView(a).apply {
                                text = artist
                                textSize = 12.5f
                                setTextColor(Color.WHITE)
                                typeface = fontMed
                                maxLines = 1
                                ellipsize = TextUtils.TruncateAt.END
                                setPadding(a.dp(12), a.dp(6), a.dp(12), a.dp(6))
                                background = GradientDrawable().apply {
                                    cornerRadius = a.dp(999).toFloat()
                                    setColor(0x22FFFFFF)
                                    setStroke(a.dp(1), 0x33FFFFFF)
                                }
                            }
                            artistsRow.addView(
                                pill,
                                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                                    marginEnd = a.dp(8)
                                },
                            )
                        }
                    } else {
                        commonTitle.visibility = View.GONE
                        artistsScroll.visibility = View.GONE
                    }
                    resultBox.visibility = View.VISIBLE
                }
            }
        }

        compareCard.addView(resultBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(compareCard, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val scroll = ScrollView(a).apply {
            isFillViewport = true
            addView(root, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        dlg.makeGlassSheet(scroll) {
            dlg.behavior.state = BottomSheetBehavior.STATE_EXPANDED
            dlg.behavior.skipCollapsed = true
        }
        dlg.show()
    }
}
