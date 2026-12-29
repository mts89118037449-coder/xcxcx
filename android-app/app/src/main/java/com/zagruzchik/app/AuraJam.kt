package com.zagruzchik.app

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.math.abs

/**
 * «Aura Jam 2.0» — совместная комната прослушивания в реальном времени через ntfy.sh.
 * Поддерживает синхронизацию трека/позиции/паузы, живые эмодзи-реакции и предложения треков от гостей.
 */
object AuraJam {
    private const val TOPIC_PREFIX = "soundaura-jam-"
    private const val NTFY_BASE = "https://ntfy.sh/"
    private const val CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private const val CODE_LENGTH = 6
    private const val TIMEOUT_MS = 8_000
    private const val HOST_PUSH_MS = 2_500L
    private const val POLL_INTERVAL_MS = 2_500L
    private const val SEEK_DRIFT_MS = 4_500L
    private const val MAX_SEEN_IDS = 200

    private val REACTIONS = listOf(
        "🔥" to 0xFFF59E0B.toInt(),
        "❤️" to Ui.PINK,
        "🤯" to AuraDesign.ACCENT_LAVENDER,
        "🕺" to 0xFF00F5D4.toInt(),
    )

    data class JamState(
        val host: String,
        val title: String,
        val artist: String,
        val cover: String?,
        val url: String?,
        val positionMs: Long,
        val isPlaying: Boolean,
        val updatedAt: Long,
    ) {
        fun toJson(): String = JSONObject().apply {
            put("type", "state")
            put("host", host)
            put("title", title)
            put("artist", artist)
            if (cover != null) put("cover", cover) else put("cover", JSONObject.NULL)
            if (url != null) put("url", url) else put("url", JSONObject.NULL)
            put("positionMs", positionMs)
            put("isPlaying", isPlaying)
            put("updatedAt", updatedAt)
        }.toString()

        companion object {
            fun fromJson(raw: String): JamState? {
                if (raw.isBlank()) return null
                return runCatching {
                    val o = JSONObject(raw)
                    val title = o.optString("title", "").trim()
                    val artist = o.optString("artist", "").trim()
                    if (title.isEmpty() && artist.isEmpty() && !o.has("host")) return null
                    JamState(
                        host = o.optString("host", "SoundAura"),
                        title = title,
                        artist = artist,
                        cover = o.optString("cover", "").takeIf { it.isNotBlank() && it != "null" },
                        url = o.optString("url", "").takeIf { it.isNotBlank() && it != "null" },
                        positionMs = o.optLong("positionMs", 0L).coerceAtLeast(0L),
                        isPlaying = o.optBoolean("isPlaying", false),
                        updatedAt = o.optLong("updatedAt", 0L),
                    )
                }.getOrNull()
            }
        }
    }

    private enum class Role { NONE, HOST, GUEST }

    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "sa-jam-io") }
    private val rng = SecureRandom()
    private val clientId = UUID.randomUUID().toString().take(8)
    private val seenIds = LinkedHashSet<String>()

    @Volatile var onReaction: ((emoji: String, sender: String) -> Unit)? = null

    @Volatile private var role: Role = Role.NONE
    @Volatile private var currentCode: String? = null
    @Volatile private var appCtx: Context? = null
    @Volatile private var lastPushedSignature: String? = null
    @Volatile private var lastSyncedTrackKey: String? = null
    @Volatile private var lastSyncedPlaying: Boolean? = null
    @Volatile private var lastKnownState: JamState? = null
    @Volatile private var generation: Int = 0

    fun isActive(): Boolean = role != Role.NONE && !currentCode.isNullOrBlank()

    fun isHost(): Boolean = role == Role.HOST && !currentCode.isNullOrBlank()

    fun roomCode(): String? = currentCode

    fun leave() {
        generation++
        role = Role.NONE
        currentCode = null
        lastPushedSignature = null
        lastSyncedTrackKey = null
        lastSyncedPlaying = null
        lastKnownState = null
        synchronized(seenIds) { seenIds.clear() }
        runCatching {
            main.removeCallbacks(hostTick)
            main.removeCallbacks(pollTick)
        }
    }

    fun sendReaction(emoji: String) {
        val code = currentCode ?: return
        if (!isActive() || emoji.isBlank()) return
        val payload = JSONObject().apply {
            put("type", "react")
            put("emoji", emoji)
            put("sender", deviceLabel())
            put("senderId", clientId)
            put("ts", System.currentTimeMillis())
        }.toString()
        io.execute { postNtfy(code, payload) }
    }

    fun suggestTrack(t: Track) {
        val code = currentCode ?: return
        if (!isActive()) return
        val payload = JSONObject().apply {
            put("type", "enqueue")
            put("title", t.title)
            put("artist", t.artist)
            if (!t.cover.isNullOrBlank()) put("cover", t.cover)
            if (!t.url.isNullOrBlank()) put("url", t.url)
            put("sender", deviceLabel())
            put("senderId", clientId)
            put("ts", System.currentTimeMillis())
        }.toString()
        io.execute { postNtfy(code, payload) }
    }

    /** Извлекает полезную нагрузку всех событий `event == "message"` из NDJSON-ответа ntfy.sh. */
    internal fun parseNtfyNdjson(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        val out = ArrayList<String>()
        raw.lineSequence().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty()) return@forEach
            runCatching {
                val obj = JSONObject(trimmed)
                if (obj.optString("event") == "message") {
                    val msg = obj.optString("message", "").trim()
                    if (msg.isNotEmpty()) out += msg
                }
            }
        }
        return out
    }

    /** Нормализует 6-символьный код комнаты из ручного ввода или ссылки ntfy.sh. */
    internal fun normalizeRoomCode(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val afterPrefix = when {
            trimmed.contains(TOPIC_PREFIX, ignoreCase = true) -> {
                val idx = trimmed.lowercase().indexOf(TOPIC_PREFIX)
                trimmed.substring(idx + TOPIC_PREFIX.length)
            }
            trimmed.contains('/') -> trimmed.substringBefore('?').substringBefore('#').trimEnd('/').substringAfterLast('/')
            else -> trimmed
        }
        return afterPrefix
            .uppercase()
            .filter { it in 'A'..'Z' || it in '0'..'9' }
            .take(CODE_LENGTH)
    }

    internal fun generateRoomCode(): String {
        val sb = StringBuilder(CODE_LENGTH)
        repeat(CODE_LENGTH) {
            sb.append(CODE_ALPHABET[rng.nextInt(CODE_ALPHABET.length)])
        }
        return sb.toString()
    }

    private fun topicUrl(code: String): String = "$NTFY_BASE$TOPIC_PREFIX${code.lowercase()}"

    private val hostTick = object : Runnable {
        override fun run() {
            val ctx = appCtx ?: return
            val code = currentCode ?: return
            val gen = generation
            if (role != Role.HOST) return

            snapshotPlayback(ctx) { state ->
                if (generation != gen || role != Role.HOST) return@snapshotPlayback
                lastKnownState = state
                val sig = "${state.title}|${state.artist}|${state.isPlaying}|${state.positionMs / 2500L}"
                if (sig != lastPushedSignature) {
                    lastPushedSignature = sig
                    val body = JSONObject(state.toJson()).apply {
                        put("senderId", clientId)
                    }.toString()
                    io.execute {
                        if (generation == gen && role == Role.HOST) {
                            postNtfy(code, body)
                        }
                    }
                }
                main.postDelayed(this, HOST_PUSH_MS)
            }
        }
    }

    private val pollTick = object : Runnable {
        override fun run() {
            val ctx = appCtx ?: return
            val code = currentCode ?: return
            val gen = generation
            val activeRole = role
            if (activeRole == Role.NONE) return

            io.execute {
                val raw = pollNtfy(code)
                val events = parseNtfyEvents(raw)
                main.post {
                    if (generation != gen || role == Role.NONE) return@post
                    var latestGuestState: JamState? = null
                    events.forEach { (id, message) ->
                        if (!markSeen(id)) return@forEach
                        val obj = runCatching { JSONObject(message) }.getOrNull() ?: return@forEach
                        val senderId = obj.optString("senderId", "")
                        if (senderId.isNotEmpty() && senderId == clientId) return@forEach

                        when (obj.optString("type", "state")) {
                            "state" -> {
                                if (role == Role.GUEST) {
                                    JamState.fromJson(message)?.let { latestGuestState = it }
                                }
                            }
                            "react" -> {
                                val emoji = obj.optString("emoji", "").trim()
                                val sender = obj.optString("sender", "Участник").ifBlank { "Участник" }
                                if (emoji.isNotEmpty()) {
                                    handleReaction(ctx, emoji, sender)
                                }
                            }
                            "enqueue" -> {
                                if (role == Role.HOST) {
                                    handleGuestEnqueue(ctx, obj)
                                }
                            }
                        }
                    }
                    latestGuestState?.let { state ->
                        lastKnownState = state
                        applyGuestState(ctx, state)
                    }
                    main.postDelayed(this, POLL_INTERVAL_MS)
                }
            }
        }
    }

    private fun parseNtfyEvents(raw: String?): List<Pair<String, String>> {
        if (raw.isNullOrBlank()) return emptyList()
        val out = ArrayList<Pair<String, String>>()
        raw.lineSequence().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty()) return@forEach
            runCatching {
                val obj = JSONObject(trimmed)
                if (obj.optString("event") == "message") {
                    val msg = obj.optString("message", "").trim()
                    if (msg.isNotEmpty()) {
                        val id = obj.optString("id", "").ifBlank { "${obj.optLong("time", 0L)}:${msg.hashCode()}" }
                        out += id to msg
                    }
                }
            }
        }
        return out
    }

    private fun markSeen(id: String): Boolean = synchronized(seenIds) {
        if (seenIds.contains(id)) return false
        seenIds.add(id)
        while (seenIds.size > MAX_SEEN_IDS) {
            val it = seenIds.iterator()
            if (it.hasNext()) {
                it.next()
                it.remove()
            } else {
                break
            }
        }
        true
    }

    private fun handleReaction(ctx: Context, emoji: String, sender: String) {
        val cb = onReaction
        if (cb != null) {
            runCatching { cb(emoji, sender) }
        } else {
            runCatching {
                val msg = "$emoji $sender"
                if (ctx is Activity && !ctx.isFinishing && !ctx.isDestroyed) ctx.auraSnack(msg)
                else Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun handleGuestEnqueue(ctx: Context, obj: JSONObject) {
        val title = obj.optString("title", "").trim()
        val artist = obj.optString("artist", "").trim()
        if (title.isEmpty()) return
        val cover = obj.optString("cover", "").takeIf { it.isNotBlank() && it != "null" }
        val url = obj.optString("url", "").takeIf { it.isNotBlank() && it != "null" }
        val sender = obj.optString("sender", "Гость").ifBlank { "Гость" }
        val track = Track(
            title = title,
            artist = artist.ifBlank { "Неизвестный исполнитель" },
            cover = cover,
            url = url,
        )
        runCatching {
            Playback.playNext(ctx, Playback.QItem(track, Library.localFor(track), track.url))
            val msg = "➕ $sender добавил(а): $title"
            if (ctx is Activity && !ctx.isFinishing && !ctx.isDestroyed) ctx.auraSnack(msg)
            else Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
        }
    }

    private fun applyGuestState(ctx: Context, s: JamState) {
        if (s.title.isBlank()) return
        val trackKey = "${s.title.lowercase()}|${s.artist.lowercase()}"
        val trackChanged = trackKey != lastSyncedTrackKey
        if (trackChanged) {
            lastSyncedTrackKey = trackKey
            lastSyncedPlaying = s.isPlaying
            val t = Track(
                title = s.title,
                artist = s.artist.ifBlank { "Неизвестный исполнитель" },
                cover = s.cover,
                url = s.url,
            )
            Playback.playQueue(ctx, listOf(Playback.QItem(t, Library.localFor(t), t.url)), 0, openScreen = false)
            if (!s.isPlaying) {
                main.postDelayed({
                    if (role == Role.GUEST && lastSyncedTrackKey == trackKey && lastSyncedPlaying == false) {
                        Playback.controller(ctx) { c -> if (c.isPlaying) c.pause() }
                    }
                }, 900L)
            }
            return
        }

        Playback.controller(ctx) { c ->
            if (role != Role.GUEST) return@controller
            if (lastSyncedPlaying != s.isPlaying || c.isPlaying != s.isPlaying) {
                lastSyncedPlaying = s.isPlaying
                if (s.isPlaying) c.play() else c.pause()
            }
            val now = System.currentTimeMillis()
            val expectedPos = if (s.isPlaying && s.updatedAt > 0L) {
                s.positionMs + (now - s.updatedAt).coerceIn(0L, 12_000L)
            } else {
                s.positionMs
            }
            val drift = abs(c.currentPosition - expectedPos)
            if (drift > SEEK_DRIFT_MS && expectedPos >= 0L) {
                val dur = c.duration
                if (dur <= 0L || expectedPos < dur - 1_500L) {
                    runCatching { c.seekTo(expectedPos) }
                }
            }
        }
    }

    private fun snapshotPlayback(ctx: Context, onReady: (JamState) -> Unit) {
        val item = Playback.currentItem()
        val hostName = deviceLabel()
        Playback.controller(ctx) { c ->
            val track = item?.track
            val title = track?.title ?: c.mediaMetadata.title?.toString().orEmpty()
            val artist = track?.artist ?: c.mediaMetadata.artist?.toString().orEmpty()
            val cover = track?.cover ?: c.mediaMetadata.artworkUri?.toString()
            val url = item?.sourceUrl ?: track?.url
            onReady(
                JamState(
                    host = hostName,
                    title = title,
                    artist = artist,
                    cover = cover,
                    url = url,
                    positionMs = c.currentPosition.coerceAtLeast(0L),
                    isPlaying = c.isPlaying,
                    updatedAt = System.currentTimeMillis(),
                )
            )
        }
    }

    private fun deviceLabel(): String =
        Build.MODEL?.trim()?.takeIf { it.isNotEmpty() } ?: "SoundAura"

    private fun postNtfy(code: String, jsonBody: String): Boolean = runCatching {
        val conn = (URL(topicUrl(code)).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "SoundAura/12.0")
        }
        try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(jsonBody) }
            conn.responseCode in 200..299
        } finally {
            conn.disconnect()
        }
    }.getOrDefault(false)

    private fun pollNtfy(code: String): String? = runCatching {
        val url = "${topicUrl(code)}/json?poll=1&since=5m"
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            setRequestProperty("Accept", "application/x-ndjson, application/json")
            setRequestProperty("User-Agent", "SoundAura/12.0")
        }
        try {
            if (conn.responseCode !in 200..299) return@runCatching null
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    fun showSheet(a: Activity, snack: (String) -> Unit) {
        val app = a.applicationContext
        appCtx = app
        val dlg = BottomSheetDialog(a)
        val onSurface = Ui.TEXT
        val muted = Ui.MUTED
        val fontBold = ResourcesCompat.getFont(a, R.font.onest_bold)
        val fontSemi = ResourcesCompat.getFont(a, R.font.onest_semibold)
        val fontMed = ResourcesCompat.getFont(a, R.font.onest_medium)

        val root = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(20), 0, a.dp(20), a.dp(24))
        }
        root.addView(glassDragHandle(a))
        root.addView(TextView(a).apply {
            text = "Aura Jam 2.0"
            textSize = 21f
            setTextColor(onSurface)
            typeface = fontBold
        })
        root.addView(TextView(a).apply {
            text = "Слушайте вместе в реальном времени — синхронизация, реакции и очередь"
            textSize = 13f
            setTextColor(muted)
            setPadding(0, a.dp(4), 0, a.dp(16))
        })

        val bodyHost = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        root.addView(bodyHost)

        fun pillBg(fill: Int, stroke: Int = 0x2EFFFFFF, radiusDp: Int = 20) = GradientDrawable().apply {
            cornerRadius = a.dp(radiusDp).toFloat()
            setColor(fill)
            setStroke(a.dp(1).coerceAtLeast(1), stroke)
        }

        fun gradientBg(radiusDp: Int = 20) = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(AuraDesign.accent(a), AuraDesign.accent2(a)),
        ).apply { cornerRadius = a.dp(radiusDp).toFloat() }

        fun makeButton(label: String, primary: Boolean, onClick: () -> Unit): TextView = TextView(a).apply {
            text = label
            textSize = 15f
            setTextColor(if (primary) Color.WHITE else onSurface)
            gravity = Gravity.CENTER
            typeface = fontSemi
            setPadding(a.dp(14), a.dp(13), a.dp(14), a.dp(13))
            background = if (primary) gradientBg(20) else pillBg(0x1AFFFFFF, 0x2EFFFFFF, 20)
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                onClick()
            }
        }

        fun buildReactionRow(): LinearLayout = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            REACTIONS.forEach { (emoji, neonColor) ->
                val haloCell = FrameLayout(a).apply {
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        sendReaction(emoji)
                        snack("Реакция $emoji отправлена")
                    }
                }
                val glowView = View(a).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        gradientType = GradientDrawable.RADIAL_GRADIENT
                        gradientRadius = a.dp(34).toFloat()
                        colors = intArrayOf(
                            ColorUtils.setAlphaComponent(neonColor, 0x62),
                            ColorUtils.setAlphaComponent(neonColor, 0x22),
                            Color.TRANSPARENT,
                        )
                    }
                }
                haloCell.addView(
                    glowView,
                    FrameLayout.LayoutParams(a.dp(68), a.dp(68), Gravity.CENTER),
                )
                val circleBtn = TextView(a).apply {
                    text = emoji
                    textSize = 22f
                    gravity = Gravity.CENTER
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(ColorUtils.setAlphaComponent(neonColor, 0x24))
                        setStroke(a.dp(1).coerceAtLeast(1), ColorUtils.setAlphaComponent(neonColor, 0x8A))
                    }
                }
                haloCell.addView(
                    circleBtn,
                    FrameLayout.LayoutParams(a.dp(54), a.dp(54), Gravity.CENTER),
                )
                addView(
                    haloCell,
                    LinearLayout.LayoutParams(0, a.dp(68), 1f),
                )
            }
        }

        lateinit var render: () -> Unit
        render = {
            bodyHost.removeAllViews()
            if (isActive()) {
                val code = roomCode().orEmpty()
                val roleLabel = if (isHost()) "Вы ведущий (Хост)" else "Вы слушаете в комнате (Гость)"
                val statusCard = LinearLayout(a).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(a.dp(18), a.dp(16), a.dp(18), a.dp(16))
                    background = GradientDrawable(
                        GradientDrawable.Orientation.TL_BR,
                        intArrayOf(
                            ColorUtils.setAlphaComponent(AuraDesign.accent(a), 0x30),
                            ColorUtils.setAlphaComponent(AuraDesign.accent2(a), 0x18),
                        ),
                    ).apply {
                        cornerRadius = a.dp(Ui.RADIUS_L).toFloat()
                        setStroke(a.dp(1).coerceAtLeast(1), 0x38C4B5FD)
                    }
                }
                statusCard.addView(TextView(a).apply {
                    text = roleLabel
                    textSize = 13.5f
                    setTextColor(0xFFE9D5FF.toInt())
                    typeface = fontSemi
                })
                statusCard.addView(TextView(a).apply {
                    text = code
                    textSize = 30f
                    letterSpacing = 0.22f
                    setTextColor(onSurface)
                    typeface = fontBold
                    setPadding(0, a.dp(6), 0, a.dp(4))
                })
                val nowPlaying = lastKnownState?.takeIf { it.title.isNotBlank() }?.let {
                    "${it.title} — ${it.artist}"
                } ?: Playback.currentItem()?.track?.let { "${it.title} — ${it.artist}" }
                    ?: "Ожидание трека…"
                statusCard.addView(TextView(a).apply {
                    text = "Сейчас: $nowPlaying"
                    textSize = 13f
                    setTextColor(muted)
                    typeface = fontMed
                    maxLines = 2
                })
                bodyHost.addView(statusCard)

                val actionRow = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
                val copyBtn = makeButton("Скопировать", primary = false) {
                    runCatching {
                        val cm = a.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("Aura Jam", code))
                    }
                    snack("Код $code скопирован")
                }
                val shareBtn = makeButton("Поделиться", primary = true) {
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(
                            Intent.EXTRA_TEXT,
                            "Подключайся к моей комнате Aura Jam в SoundAura! Код: $code",
                        )
                    }
                    runCatching { a.startActivity(Intent.createChooser(shareIntent, "Пригласить в Aura Jam")) }
                }
                actionRow.addView(copyBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                actionRow.addView(shareBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = a.dp(10)
                })
                bodyHost.addView(actionRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = a.dp(12)
                })

                bodyHost.addView(TextView(a).apply {
                    text = "Реакции в комнату"
                    textSize = 13f
                    setTextColor(muted)
                    setPadding(a.dp(2), a.dp(16), 0, a.dp(8))
                })
                bodyHost.addView(buildReactionRow())

                if (!isHost()) {
                    val suggestBtn = makeButton("Предложить мой текущий трек в очередь", primary = false) {
                        val cur = Playback.currentItem()?.track
                        if (cur == null) {
                            snack("Сначала включите любой трек")
                        } else {
                            suggestTrack(cur)
                            snack("Трек «${cur.title}» предложен ведущему")
                        }
                    }
                    bodyHost.addView(suggestBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = a.dp(12)
                    })
                }

                val leaveBtn = makeButton("Покинуть комнату", primary = false) {
                    leave()
                    snack("Вы покинули Aura Jam")
                    render()
                }.apply {
                    background = pillBg(0x26EF4444, 0x44FF4D7A, 20)
                    setTextColor(0xFFFCA5A5.toInt())
                }
                bodyHost.addView(leaveBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = a.dp(14)
                })
            } else {
                val createBtn = makeButton("Создать комнату", primary = true) {
                    startHostRoom(app, snack) { render() }
                }
                bodyHost.addView(createBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

                bodyHost.addView(TextView(a).apply {
                    text = "Или присоединитесь по 6-значному коду"
                    textSize = 13f
                    setTextColor(muted)
                    setPadding(a.dp(2), a.dp(18), 0, a.dp(8))
                })

                val codeInput = EditText(a).apply {
                    hint = "Например: A7K9P2"
                    setHintTextColor(0x70B8B3C8)
                    setTextColor(onSurface)
                    textSize = 16f
                    typeface = fontSemi
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                    filters = arrayOf(InputFilter.AllCaps(), InputFilter.LengthFilter(48))
                    setPadding(a.dp(14), a.dp(12), a.dp(14), a.dp(12))
                    background = pillBg(0x14FFFFFF, 0x2EFFFFFF, 16)
                }.also { it.auraField() }
                bodyHost.addView(codeInput, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

                val joinBtn = makeButton("Присоединиться", primary = false) {
                    val normalized = normalizeRoomCode(codeInput.text?.toString().orEmpty())
                    if (normalized.length < 4) {
                        snack("Введите 6-значный код комнаты")
                        return@makeButton
                    }
                    joinGuestRoom(app, normalized, snack) { render() }
                }
                bodyHost.addView(joinBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = a.dp(10)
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

    private fun startHostRoom(app: Context, snack: (String) -> Unit, onStarted: () -> Unit) {
        leave()
        val code = generateRoomCode()
        val gen = ++generation
        appCtx = app
        role = Role.HOST
        currentCode = code

        snapshotPlayback(app) { initial ->
            if (generation != gen || role != Role.HOST) return@snapshotPlayback
            lastKnownState = initial
            val body = JSONObject(initial.toJson()).apply { put("senderId", clientId) }.toString()
            io.execute {
                val ok = postNtfy(code, body)
                main.post {
                    if (generation != gen) return@post
                    if (!ok) {
                        leave()
                        snack("Не удалось создать комнату — проверьте интернет")
                        onStarted()
                        return@post
                    }
                    main.postDelayed(hostTick, HOST_PUSH_MS)
                    main.postDelayed(pollTick, POLL_INTERVAL_MS)
                    snack("Комната $code создана!")
                    onStarted()
                }
            }
        }
    }

    private fun joinGuestRoom(app: Context, code: String, snack: (String) -> Unit, onJoined: () -> Unit) {
        leave()
        ++generation
        appCtx = app
        role = Role.GUEST
        currentCode = code

        snack("Подключение к $code…")
        main.post(pollTick)
        onJoined()
    }
}
