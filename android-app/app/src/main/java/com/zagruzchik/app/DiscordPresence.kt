package com.zagruzchik.app

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.materialswitch.MaterialSwitch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * SoundAura — Native Android Discord Rich Presence через Discord Gateway v10 WebSocket (OkHttp).
 *
 * Поддерживает:
 * - автоматический handshake (OP 10 HELLO → heartbeat + OP 2 IDENTIFY);
 * - поддержание сессии (OP 11 HEARTBEAT_ACK, OP 1 HEARTBEAT, OP 7 RECONNECT, OP 9 INVALID_SESSION);
 * - отправку активности «Listening to SoundAura» (OP 3 PRESENCE_UPDATE, type = 2);
 * - скрытие статуса на паузе и отображение текущей строки текста песни;
 * - троттлинг обновлений (минимум 3 с между отправками, если трек и статус не изменились).
 */
object DiscordPresence {

    private const val PREFS_NAME = "app"
    private const val KEY_ENABLED = "discord_enabled"
    private const val KEY_TOKEN = "discord_token"
    private const val KEY_HIDE_PAUSED = "discord_hide_paused"
    private const val KEY_SHOW_LYRICS = "discord_show_lyrics"

    private const val GATEWAY_URL = "wss://gateway.discord.gg/?v=10&encoding=json"
    internal const val THROTTLE_MS = 3_000L
    private const val RECONNECT_BASE_MS = 3_000L
    private const val RECONNECT_MAX_MS = 30_000L

    private const val OP_DISPATCH = 0
    private const val OP_HEARTBEAT = 1
    private const val OP_IDENTIFY = 2
    private const val OP_PRESENCE_UPDATE = 3
    private const val OP_RECONNECT = 7
    private const val OP_INVALID_SESSION = 9
    private const val OP_HELLO = 10
    private const val OP_HEARTBEAT_ACK = 11

    private const val CARD_BG = 0xCC131120.toInt()
    private const val CARD_STROKE = 0x388B5CF6
    private const val ACCENT_LAVENDER = 0xFFA78BFA.toInt()
    private const val TEXT_PRIMARY = 0xFFF4F4F5.toInt()
    private const val TEXT_MUTED = 0xFF9B97AC.toInt()
    private const val STATUS_GREEN = 0xFF4ADE80.toInt()
    private const val STATUS_AMBER = 0xFFFBBF24.toInt()
    private const val STATUS_RED = 0xFFF87171.toInt()

    internal enum class ConnState {
        DISCONNECTED,
        CONNECTING,
        CONNECTED,
    }

    private data class PendingPresence(
        val title: String,
        val artist: String,
        val playing: Boolean,
        val positionMs: Long,
        val durationMs: Long,
        val hidePaused: Boolean,
        val showLyrics: Boolean,
        val lyricLine: String?,
    )

    private val lock = Any()
    private val main: Handler by lazy { Handler(Looper.getMainLooper()) }
    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .pingInterval(25, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .build()
    }

    @Volatile private var state: ConnState = ConnState.DISCONNECTED
    private var socket: WebSocket? = null
    private var heartbeatExec: ScheduledExecutorService? = null
    private var heartbeatFuture: ScheduledFuture<*>? = null
    private var reconnectFuture: ScheduledFuture<*>? = null

    @Volatile private var lastSeq: Int? = null
    @Volatile private var lastAckAtMs: Long = 0L
    @Volatile private var activeToken: String = ""
    @Volatile private var reconnectAttempt: Int = 0
    @Volatile private var manuallyDisconnected: Boolean = false

    @Volatile private var pendingPresence: PendingPresence? = null
    @Volatile private var lastSentTitle: String? = null
    @Volatile private var lastSentPlaying: Boolean? = null
    @Volatile private var lastSentLyric: String? = null
    @Volatile private var lastSentAtMs: Long = 0L

    @Volatile private var onStatusChanged: (() -> Unit)? = null

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // ---------------- Настройки ----------------

    fun isEnabled(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_ENABLED, false)

    fun setEnabled(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_ENABLED, on).apply()
        if (!on) disconnect()
        notifyStatus()
    }

    fun token(ctx: Context): String = SecureStore.get(ctx, PREFS_NAME, KEY_TOKEN)

    fun setToken(ctx: Context, raw: String) {
        val clean = sanitizeToken(raw)
        val prev = token(ctx)
        if (clean.isEmpty()) {
            SecureStore.remove(ctx, PREFS_NAME, KEY_TOKEN)
        } else {
            SecureStore.put(ctx, PREFS_NAME, KEY_TOKEN, clean)
        }
        if (clean.isEmpty() || clean != prev) {
            disconnect()
        }
        notifyStatus()
    }

    fun hidePaused(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_HIDE_PAUSED, true)

    fun setHidePaused(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_HIDE_PAUSED, on).apply()
    }

    fun showLyrics(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_SHOW_LYRICS, false)

    fun setShowLyrics(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_SHOW_LYRICS, on).apply()
    }

    fun statusLabel(ctx: Context): String =
        resolveStatusLabel(
            enabled = isEnabled(ctx),
            hasToken = token(ctx).isNotBlank(),
            state = state,
        )

    internal fun sanitizeToken(raw: String): String =
        raw.trim().removeSurrounding("\"").removeSurrounding("'").trim()

    internal fun resolveStatusLabel(enabled: Boolean, hasToken: Boolean, state: ConnState): String {
        if (!enabled) return "Выключено"
        if (!hasToken) return "Нужен токен"
        return when (state) {
            ConnState.CONNECTED -> "Подключено"
            ConnState.CONNECTING -> "Подключение…"
            ConnState.DISCONNECTED -> "Выключено"
        }
    }

    // ---------------- Чистые конструкторы JSON (для юнит-тестов) ----------------

    internal fun buildIdentifyPayload(token: String): String {
        val props = JSONObject()
            .put("\$os", "Android")
            .put("\$browser", "Discord Android")
            .put("\$device", "SoundAura")
        val data = JSONObject()
            .put("token", token)
            .put("properties", props)
            .put("compress", false)
        return JSONObject()
            .put("op", OP_IDENTIFY)
            .put("d", data)
            .toString()
    }

    internal fun buildHeartbeatPayload(seq: Int?): String =
        JSONObject()
            .put("op", OP_HEARTBEAT)
            .put("d", seq ?: JSONObject.NULL)
            .toString()

    internal fun buildPresencePayload(
        title: String,
        artist: String,
        playing: Boolean,
        positionMs: Long,
        durationMs: Long,
        hidePaused: Boolean,
        showLyrics: Boolean,
        lyricLine: String?,
        nowMs: Long = System.currentTimeMillis(),
    ): String {
        val activities = JSONArray()
        if (playing || !hidePaused) {
            val cleanTitle = title.trim().ifEmpty { "SoundAura" }.take(128)
            val stateText = if (showLyrics && !lyricLine.isNullOrBlank()) {
                "♪ ${lyricLine.trim()}".take(128)
            } else {
                artist.trim().ifEmpty { "SoundAura" }.take(128)
            }
            val act = JSONObject()
                .put("name", "SoundAura")
                .put("type", 2)
                .put("details", cleanTitle)
                .put("state", stateText)

            if (playing && durationMs > 0L) {
                val safePos = positionMs.coerceIn(0L, durationMs)
                val start = (nowMs - safePos).coerceAtLeast(0L)
                val end = start + durationMs
                act.put(
                    "timestamps",
                    JSONObject()
                        .put("start", start)
                        .put("end", end),
                )
            }
            activities.put(act)
        }

        val data = JSONObject()
            .put("since", JSONObject.NULL)
            .put("activities", activities)
            .put("status", "online")
            .put("afk", false)

        return JSONObject()
            .put("op", OP_PRESENCE_UPDATE)
            .put("d", data)
            .toString()
    }

    internal fun shouldThrottle(
        lastTitle: String?,
        lastPlaying: Boolean?,
        lastLyric: String?,
        lastSentAtMs: Long,
        title: String,
        playing: Boolean,
        lyricLine: String?,
        showLyrics: Boolean,
        nowMs: Long,
    ): Boolean {
        if (lastTitle != title || lastPlaying != playing) return false
        val elapsed = nowMs - lastSentAtMs
        if (elapsed < THROTTLE_MS) return true
        if (showLyrics && lastLyric != lyricLine) return false
        return false
    }

    // ---------------- Публичное управление подключением ----------------

    fun updateTrack(
        ctx: Context,
        title: String,
        artist: String,
        playing: Boolean,
        positionMs: Long,
        durationMs: Long,
        lyricLine: String? = null,
    ) {
        val appCtx = ctx.applicationContext ?: ctx
        val tok = token(appCtx)
        if (!isEnabled(appCtx) || tok.isBlank()) {
            disconnect()
            return
        }

        val hideOnPause = hidePaused(appCtx)
        val lyricsOn = showLyrics(appCtx)
        val now = System.currentTimeMillis()

        val next = PendingPresence(
            title = title,
            artist = artist,
            playing = playing,
            positionMs = positionMs,
            durationMs = durationMs,
            hidePaused = hideOnPause,
            showLyrics = lyricsOn,
            lyricLine = lyricLine,
        )

        synchronized(lock) {
            pendingPresence = next
            manuallyDisconnected = false

            val tokenChanged = activeToken != tok
            if (tokenChanged) {
                activeToken = tok
                closeSocketLocked(1000, "token changed")
            }

            if (state == ConnState.DISCONNECTED) {
                connectLocked(tok)
                return
            }

            if (state != ConnState.CONNECTED) {
                // Отправится автоматически после READY
                return
            }

            if (shouldThrottle(
                    lastTitle = lastSentTitle,
                    lastPlaying = lastSentPlaying,
                    lastLyric = lastSentLyric,
                    lastSentAtMs = lastSentAtMs,
                    title = title,
                    playing = playing,
                    lyricLine = lyricLine,
                    showLyrics = lyricsOn,
                    nowMs = now,
                )
            ) {
                return
            }

            sendPresenceLocked(next, now)
        }
    }

    fun disconnect() {
        synchronized(lock) {
            manuallyDisconnected = true
            pendingPresence = null
            lastSeq = null
            lastSentTitle = null
            lastSentPlaying = null
            lastSentLyric = null
            lastSentAtMs = 0L
            reconnectAttempt = 0
            cancelReconnectLocked()
            stopHeartbeatLocked()
            closeSocketLocked(1000, "disconnect")
            state = ConnState.DISCONNECTED
        }
        notifyStatus()
    }

    // ---------------- WebSocket Gateway v10 ----------------

    private fun ensureExecutorLocked(): ScheduledExecutorService {
        val existing = heartbeatExec
        if (existing != null && !existing.isShutdown && !existing.isTerminated) {
            return existing
        }
        val exec = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "SoundAura-DiscordRPC").apply { isDaemon = true }
        }
        heartbeatExec = exec
        return exec
    }

    private fun connectLocked(token: String) {
        if (token.isBlank()) return
        cancelReconnectLocked()
        stopHeartbeatLocked()
        closeSocketLocked(1000, "reconnect")

        state = ConnState.CONNECTING
        notifyStatus()

        val req = Request.Builder().url(GATEWAY_URL).build()
        val ws = client.newWebSocket(
            req,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    AppLog.add("DISCORD RPC: WebSocket открыт")
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    handleGatewayMessage(webSocket, text)
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    runCatching { webSocket.close(1000, null) }
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    handleSocketDropped(webSocket, code, reason)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    AppLog.add("DISCORD RPC: ошибка соединения (${t.javaClass.simpleName})")
                    handleSocketDropped(webSocket, -1, t.message ?: "failure")
                }
            },
        )
        socket = ws
    }

    private fun handleGatewayMessage(ws: WebSocket, text: String) {
        val msg = runCatching { JSONObject(text) }.getOrNull() ?: return
        val op = msg.optInt("op", -1)
        if (!msg.isNull("s")) {
            val s = msg.optInt("s", -1)
            if (s >= 0) lastSeq = s
        }

        when (op) {
            OP_HELLO -> {
                val intervalMs = msg.optJSONObject("d")
                    ?.optLong("heartbeat_interval", 41_250L)
                    ?.coerceIn(5_000L, 120_000L)
                    ?: 41_250L

                synchronized(lock) {
                    if (socket !== ws) return
                    startHeartbeatLocked(ws, intervalMs)
                    val tok = activeToken
                    if (tok.isNotBlank()) {
                        ws.send(buildIdentifyPayload(tok))
                    }
                }
            }

            OP_HEARTBEAT -> {
                synchronized(lock) {
                    if (socket === ws) {
                        ws.send(buildHeartbeatPayload(lastSeq))
                    }
                }
            }

            OP_HEARTBEAT_ACK -> {
                lastAckAtMs = System.currentTimeMillis()
            }

            OP_DISPATCH -> {
                val eventType = msg.optString("t", "")
                if (eventType == "READY") {
                    synchronized(lock) {
                        if (socket !== ws) return
                        reconnectAttempt = 0
                        state = ConnState.CONNECTED
                        pendingPresence?.let { sendPresenceLocked(it, System.currentTimeMillis()) }
                    }
                    AppLog.add("DISCORD RPC: подключено")
                    notifyStatus()
                }
            }

            OP_RECONNECT -> {
                AppLog.add("DISCORD RPC: сервер запросил переподключение (OP 7)")
                synchronized(lock) {
                    if (socket !== ws) return
                    closeSocketLocked(4000, "server reconnect")
                    scheduleReconnectLocked()
                }
            }

            OP_INVALID_SESSION -> {
                AppLog.add("DISCORD RPC: сессия сброшена (OP 9)")
                synchronized(lock) {
                    if (socket !== ws) return
                    lastSeq = null
                    closeSocketLocked(4000, "invalid session")
                    scheduleReconnectLocked()
                }
            }
        }
    }

    private fun handleSocketDropped(ws: WebSocket, code: Int, reason: String) {
        synchronized(lock) {
            if (socket !== ws) return
            socket = null
            stopHeartbeatLocked()
            state = ConnState.DISCONNECTED

            // 4004 = Authentication failed — не переподключаемся бесконечно с неверным токеном
            if (code == 4004) {
                AppLog.add("DISCORD RPC: неверный токен (4004)")
                manuallyDisconnected = true
            } else if (!manuallyDisconnected && activeToken.isNotBlank()) {
                scheduleReconnectLocked()
            }
        }
        notifyStatus()
    }

    private fun startHeartbeatLocked(ws: WebSocket, intervalMs: Long) {
        stopHeartbeatLocked()
        val exec = ensureExecutorLocked()
        heartbeatFuture = exec.scheduleWithFixedDelay(
            {
                runCatching {
                    synchronized(lock) {
                        if (socket === ws) {
                            ws.send(buildHeartbeatPayload(lastSeq))
                        }
                    }
                }
            },
            intervalMs / 2L,
            intervalMs,
            TimeUnit.MILLISECONDS,
        )
    }

    private fun stopHeartbeatLocked() {
        runCatching { heartbeatFuture?.cancel(false) }
        heartbeatFuture = null
        if (manuallyDisconnected) {
            runCatching { heartbeatExec?.shutdownNow() }
            heartbeatExec = null
        }
    }

    private fun scheduleReconnectLocked() {
        if (manuallyDisconnected || activeToken.isBlank()) return
        cancelReconnectLocked()
        val delayMs = (RECONNECT_BASE_MS * (1L shl reconnectAttempt.coerceAtMost(3)))
            .coerceAtMost(RECONNECT_MAX_MS)
        reconnectAttempt++
        state = ConnState.CONNECTING
        val exec = ensureExecutorLocked()
        reconnectFuture = exec.schedule(
            {
                synchronized(lock) {
                    if (!manuallyDisconnected && activeToken.isNotBlank() && state != ConnState.CONNECTED) {
                        connectLocked(activeToken)
                    }
                }
            },
            delayMs,
            TimeUnit.MILLISECONDS,
        )
    }

    private fun cancelReconnectLocked() {
        runCatching { reconnectFuture?.cancel(false) }
        reconnectFuture = null
    }

    private fun closeSocketLocked(code: Int, reason: String) {
        val ws = socket
        socket = null
        if (ws != null) {
            runCatching { ws.close(code, reason) }
        }
    }

    private fun sendPresenceLocked(p: PendingPresence, nowMs: Long) {
        val ws = socket ?: return
        val payload = buildPresencePayload(
            title = p.title,
            artist = p.artist,
            playing = p.playing,
            positionMs = p.positionMs,
            durationMs = p.durationMs,
            hidePaused = p.hidePaused,
            showLyrics = p.showLyrics,
            lyricLine = p.lyricLine,
            nowMs = nowMs,
        )
        if (ws.send(payload)) {
            lastSentTitle = p.title
            lastSentPlaying = p.playing
            lastSentLyric = p.lyricLine
            lastSentAtMs = nowMs
        }
    }

    private fun notifyStatus() {
        val cb = onStatusChanged ?: return
        runCatching { main.post { cb() } }
    }

    // ---------------- Lavender-Glass BottomSheet UI ----------------

    fun showSheet(a: Activity, snack: (String) -> Unit) {
        if (a.isFinishing || a.isDestroyed) return

        val dlg = BottomSheetDialog(a)
        val accent = runCatching { AuraColors.c1(a) }.getOrDefault(Aura.VIOLET)
        val fontBold = ResourcesCompat.getFont(a, R.font.onest_bold)
        val fontSemi = ResourcesCompat.getFont(a, R.font.onest_semibold)
        val fontMed = ResourcesCompat.getFont(a, R.font.onest_medium)
        val fontReg = ResourcesCompat.getFont(a, R.font.onest_regular)

        val root = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(16), 0, a.dp(16), a.dp(20))
        }
        root.addView(glassDragHandle(a))

        // Заголовок + живая капсула статуса
        val headerRow = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(a.dp(4), a.dp(2), a.dp(4), a.dp(4))
        }
        headerRow.addView(TextView(a).apply {
            text = "Discord Rich Presence"
            textSize = 20f
            setTextColor(TEXT_PRIMARY)
            if (fontBold != null) typeface = fontBold
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val statusPill = TextView(a).apply {
            textSize = 12f
            if (fontSemi != null) typeface = fontSemi
            setPadding(a.dp(10), a.dp(4), a.dp(10), a.dp(4))
        }
        headerRow.addView(
            statusPill,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                leftMargin = a.dp(8)
            },
        )
        root.addView(headerRow)

        root.addView(TextView(a).apply {
            text = "Показывает текущий трек «Слушает SoundAura» в вашем профиле Discord"
            textSize = 13f
            setTextColor(TEXT_MUTED)
            if (fontReg != null) typeface = fontReg
            setPadding(a.dp(4), 0, a.dp(4), a.dp(14))
        })

        fun refreshStatusPill() {
            val label = statusLabel(a)
            statusPill.text = label
            val color = when (label) {
                "Подключено" -> STATUS_GREEN
                "Подключение…" -> STATUS_AMBER
                "Нужен токен" -> STATUS_RED
                else -> TEXT_MUTED
            }
            statusPill.setTextColor(color)
            statusPill.background = GradientDrawable().apply {
                cornerRadius = a.dp(12).toFloat()
                setColor(ColorUtils.setAlphaComponent(color, 34))
                setStroke(a.dp(1).coerceAtLeast(1), ColorUtils.setAlphaComponent(color, 96))
            }
        }
        refreshStatusPill()

        onStatusChanged = {
            if (!a.isFinishing && !a.isDestroyed && dlg.isShowing) {
                refreshStatusPill()
            }
        }
        dlg.setOnDismissListener { onStatusChanged = null }

        val scrollContent = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
        }

        // Карточка переключателей
        val togglesCard = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(14), a.dp(6), a.dp(14), a.dp(6))
            background = glassCardBg(a)
        }

        fun addToggle(title: String, hint: String, initial: Boolean, onChanged: (Boolean) -> Unit) {
            if (togglesCard.childCount > 0) {
                togglesCard.addView(
                    View(a).apply { setBackgroundColor(0x16FFFFFF) },
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        a.dp(1).coerceAtLeast(1),
                    ),
                )
            }
            val row = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, a.dp(10), 0, a.dp(10))
            }
            val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
            col.addView(TextView(a).apply {
                text = title
                textSize = 14.5f
                setTextColor(TEXT_PRIMARY)
                if (fontSemi != null) typeface = fontSemi
            })
            col.addView(TextView(a).apply {
                text = hint
                textSize = 12f
                setTextColor(TEXT_MUTED)
                if (fontReg != null) typeface = fontReg
                setPadding(0, a.dp(2), 0, 0)
            })
            row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

            val sw = MaterialSwitch(a).apply {
                isChecked = initial
                trackTintList = ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(ColorUtils.setAlphaComponent(accent, 190), 0x33FFFFFF),
                )
                thumbTintList = ColorStateList.valueOf(Color.WHITE)
                setOnCheckedChangeListener { _, checked ->
                    onChanged(checked)
                    refreshStatusPill()
                }
            }
            row.setOnClickListener { sw.toggle() }
            row.addView(
                sw,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    leftMargin = a.dp(10)
                },
            )
            togglesCard.addView(row)
        }

        addToggle(
            title = "Включить Discord Rich Presence",
            hint = "Транслировать играющий трек напрямую через Discord Gateway",
            initial = isEnabled(a),
        ) { on ->
            setEnabled(a, on)
            if (on && token(a).isBlank()) {
                snack("Добавьте токен Discord ниже, чтобы подключиться")
            } else {
                snack(if (on) "Discord Rich Presence включён" else "Discord Rich Presence выключен")
            }
        }

        addToggle(
            title = "Скрывать статус на паузе",
            hint = "Очищать активность в профиле, когда музыка поставлена на паузу",
            initial = hidePaused(a),
        ) { setHidePaused(a, it) }

        addToggle(
            title = "Показывать строку текста песни",
            hint = "Подставлять текущую строку синхронного текста вместо имени артиста",
            initial = showLyrics(a),
        ) { setShowLyrics(a, it) }

        scrollContent.addView(
            togglesCard,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = a.dp(12)
            },
        )

        // Карточка токена Discord
        val tokenCard = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(14), a.dp(14), a.dp(14), a.dp(14))
            background = glassCardBg(a)
        }
        tokenCard.addView(TextView(a).apply {
            text = "ТОКЕН DISCORD"
            textSize = 11.5f
            letterSpacing = 0.06f
            setTextColor(ACCENT_LAVENDER)
            if (fontSemi != null) typeface = fontSemi
            setPadding(0, 0, 0, a.dp(8))
        })

        var tokenVisible = false
        val tokenInput = EditText(a).apply {
            setText(token(a))
            hint = "Вставьте токен аккаунта Discord…"
            setHintTextColor(0x669B97AC)
            setTextColor(TEXT_PRIMARY)
            textSize = 14f
            if (fontReg != null) typeface = fontReg
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setPadding(a.dp(12), a.dp(11), a.dp(12), a.dp(11))
            background = GradientDrawable().apply {
                cornerRadius = a.dp(12).toFloat()
                setColor(0x22000000)
                setStroke(a.dp(1).coerceAtLeast(1), 0x33A78BFA)
            }
        }.also { it.auraField() }
        tokenCard.addView(
            tokenInput,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )

        val btnRow = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, a.dp(10), 0, a.dp(10))
        }

        val toggleVisBtn = TextView(a).apply {
            text = "Показать"
            textSize = 13f
            setTextColor(0xFFD4D0E2.toInt())
            if (fontMed != null) typeface = fontMed
            gravity = Gravity.CENTER
            setPadding(a.dp(12), a.dp(9), a.dp(12), a.dp(9))
            background = GradientDrawable().apply {
                cornerRadius = a.dp(12).toFloat()
                setColor(0x1AFFFFFF)
                setStroke(a.dp(1).coerceAtLeast(1), 0x26FFFFFF)
            }
            setOnClickListener {
                tokenVisible = !tokenVisible
                tokenInput.inputType = if (tokenVisible) {
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                } else {
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                }
                tokenInput.setSelection(tokenInput.text?.length ?: 0)
                text = if (tokenVisible) "Скрыть" else "Показать"
            }
        }
        btnRow.addView(
            toggleVisBtn,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                rightMargin = a.dp(8)
            },
        )

        val clearBtn = TextView(a).apply {
            text = "Очистить"
            textSize = 13f
            setTextColor(STATUS_RED)
            if (fontMed != null) typeface = fontMed
            gravity = Gravity.CENTER
            setPadding(a.dp(12), a.dp(9), a.dp(12), a.dp(9))
            background = GradientDrawable().apply {
                cornerRadius = a.dp(12).toFloat()
                setColor(0x18F87171)
                setStroke(a.dp(1).coerceAtLeast(1), 0x3DF87171)
            }
            setOnClickListener {
                tokenInput.setText("")
                setToken(a, "")
                refreshStatusPill()
                snack("Токен Discord очищен")
            }
        }
        btnRow.addView(
            clearBtn,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                rightMargin = a.dp(8)
            },
        )

        val saveBtn = TextView(a).apply {
            text = "Сохранить"
            textSize = 13.5f
            setTextColor(Color.WHITE)
            if (fontSemi != null) typeface = fontSemi
            gravity = Gravity.CENTER
            setPadding(a.dp(14), a.dp(9), a.dp(14), a.dp(9))
            background = GradientDrawable().apply {
                cornerRadius = a.dp(12).toFloat()
                setColor(ColorUtils.setAlphaComponent(accent, 220))
                setStroke(a.dp(1).coerceAtLeast(1), ColorUtils.setAlphaComponent(ACCENT_LAVENDER, 150))
            }
            setOnClickListener {
                val raw = tokenInput.text?.toString().orEmpty()
                setToken(a, raw)
                refreshStatusPill()
                if (token(a).isBlank()) {
                    snack("Токен удалён")
                } else {
                    snack("Токен Discord сохранён")
                }
            }
        }
        btnRow.addView(
            saveBtn,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        tokenCard.addView(btnRow)

        tokenCard.addView(TextView(a).apply {
            text = "Как получить токен: откройте discord.com в браузере → DevTools (F12) → Network → любой запрос к /api → заголовок Authorization. Токен хранится только на вашем телефоне — никому его не передавайте."
            textSize = 12f
            setTextColor(TEXT_MUTED)
            if (fontReg != null) typeface = fontReg
            setLineSpacing(a.dp(2).toFloat(), 1f)
        })

        scrollContent.addView(tokenCard)

        val scroll = ScrollView(a).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(scrollContent)
        }
        root.addView(
            scroll,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )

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

    private fun glassCardBg(a: Activity): GradientDrawable =
        GradientDrawable().apply {
            cornerRadius = a.dp(Ui.RADIUS_L).toFloat()
            setColor(CARD_BG)
            setStroke(a.dp(1).coerceAtLeast(1), CARD_STROKE)
        }
}
