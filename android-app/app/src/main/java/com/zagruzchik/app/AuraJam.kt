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
import android.text.InputType
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import kotlin.math.abs

/**
 * «Aura Jam» — совместная комната прослушивания без регистрации и ключей.
 * Хост транслирует текущий трек, паузу и позицию через jsonblob.com,
 * а гости автоматически синхронизируют воспроизведение каждые 3.5 секунды.
 */
object AuraJam {
    private const val BLOB_ENDPOINT = "https://jsonblob.com/api/jsonBlob"
    private const val TIMEOUT_MS = 10_000
    private const val HOST_PUSH_MS = 2_500L
    private const val GUEST_POLL_MS = 3_500L
    private const val SEEK_DRIFT_MS = 4_500L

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
        main.removeCallbacks(hostTick)
        main.removeCallbacks(guestTick)
    }

    /** Извлекает ID комнаты из заголовка `Location` или пользовательского ввода. */
    internal fun extractBlobId(raw: String?): String? {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty()) return null
        val tail = s.substringBefore('?').substringBefore('#').trimEnd('/').substringAfterLast('/')
        val clean = tail.filter { it.isLetterOrDigit() || it == '-' || it == '_' }
        return clean.takeIf { it.length >= 4 }
    }

    private val hostTick = object : Runnable {
        override fun run() {
            val ctx = appCtx ?: return
            val id = currentCode ?: return
            val gen = generation
            if (role != Role.HOST) return

            snapshotPlayback(ctx) { state ->
                if (generation != gen || role != Role.HOST) return@snapshotPlayback
                lastKnownState = state
                val sig = "${state.title}|${state.artist}|${state.isPlaying}|${state.positionMs / 2500L}"
                if (sig != lastPushedSignature) {
                    lastPushedSignature = sig
                    io.execute {
                        if (generation == gen && role == Role.HOST) {
                            putBlob(id, state.toJson())
                        }
                    }
                }
                main.postDelayed(this, HOST_PUSH_MS)
            }
        }
    }

    private val guestTick = object : Runnable {
        override fun run() {
            val ctx = appCtx ?: return
            val id = currentCode ?: return
            val gen = generation
            if (role != Role.GUEST) return

            io.execute {
                val raw = getBlob(id)
                val state = raw?.let { JamState.fromJson(it) }
                main.post {
                    if (generation != gen || role != Role.GUEST) return@post
                    if (state != null) {
                        lastKnownState = state
                        applyGuestState(ctx, state)
                    }
                    main.postDelayed(this, GUEST_POLL_MS)
                }
            }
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
            Playback.playQueue(ctx, listOf(Playback.QItem(t)), 0, openScreen = false)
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
            if (s.positionMs > 0L) {
                val elapsed = if (s.isPlaying && s.updatedAt > 0L) {
                    (System.currentTimeMillis() - s.updatedAt).coerceIn(0L, 15_000L)
                } else 0L
                val targetPos = s.positionMs + elapsed
                if (abs(c.currentPosition - targetPos) > SEEK_DRIFT_MS) {
                    c.seekTo(targetPos)
                }
            }
        }
    }

    private fun snapshotPlayback(ctx: Context, onReady: (JamState) -> Unit) {
        val hostName = Build.MODEL?.takeIf { it.isNotBlank() } ?: "SoundAura"
        val cur = Playback.currentItem()?.track
        Playback.controller(ctx) { c ->
            val meta = c.mediaMetadata
            val title = cur?.title?.takeIf { it.isNotBlank() }
                ?: meta.title?.toString()?.trim().orEmpty()
            val artist = cur?.artist?.takeIf { it.isNotBlank() }
                ?: meta.artist?.toString()?.trim().orEmpty()
            val cover = cur?.cover ?: meta.artworkUri?.toString()?.takeIf { it.startsWith("http") }
            onReady(
                JamState(
                    host = hostName,
                    title = title,
                    artist = artist,
                    cover = cover,
                    url = cur?.url,
                    positionMs = c.currentPosition.coerceAtLeast(0L),
                    isPlaying = c.isPlaying,
                    updatedAt = System.currentTimeMillis(),
                ),
            )
        }
    }

    private fun createBlob(json: String): String? {
        val conn = (URL(BLOB_ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            doOutput = true
            doInput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "SoundAura")
        }
        return try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(json) }
            if (conn.responseCode !in 200..299) return null
            val loc = conn.getHeaderField("Location") ?: conn.getHeaderField("X-jsonblob")
            extractBlobId(loc)
        } catch (_: Throwable) {
            null
        } finally {
            conn.disconnect()
        }
    }

    private fun putBlob(id: String, json: String): Boolean {
        val conn = (URL("$BLOB_ENDPOINT/$id").openConnection() as HttpURLConnection).apply {
            requestMethod = "PUT"
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "SoundAura")
        }
        return try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(json) }
            conn.responseCode in 200..299
        } catch (_: Throwable) {
            false
        } finally {
            conn.disconnect()
        }
    }

    private fun getBlob(id: String): String? {
        val conn = (URL("$BLOB_ENDPOINT/$id").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "SoundAura")
        }
        return try {
            if (conn.responseCode !in 200..299) return null
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (_: Throwable) {
            null
        } finally {
            conn.disconnect()
        }
    }

    /** Открывает стеклянную панель управления комнатой «Aura Jam». */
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
            text = "Aura Jam"
            textSize = 21f
            setTextColor(Color.WHITE)
            typeface = fontSemi
        })
        root.addView(TextView(a).apply {
            text = "Слушайте музыку вместе в реальном времени"
            textSize = 13f
            setTextColor(muted)
            typeface = fontReg
            setPadding(0, a.dp(3), 0, a.dp(16))
        })

        val contentBox = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        root.addView(contentBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        fun primaryBtn(label: String, onClick: () -> Unit): TextView = TextView(a).apply {
            text = label
            textSize = 15f
            typeface = fontSemi
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(a.dp(18), a.dp(13), a.dp(18), a.dp(13))
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Aura.VIOLET, Aura.PINK),
            ).apply { cornerRadius = a.dp(16).toFloat() }
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                onClick()
            }
        }

        fun secondaryBtn(label: String, danger: Boolean = false, onClick: () -> Unit): TextView = TextView(a).apply {
            text = label
            textSize = 14f
            typeface = fontMed
            setTextColor(if (danger) 0xFFFF6B8A.toInt() else 0xFFE4E2EE.toInt())
            gravity = Gravity.CENTER
            setPadding(a.dp(18), a.dp(11), a.dp(18), a.dp(11))
            background = GradientDrawable().apply {
                cornerRadius = a.dp(15).toFloat()
                setColor(if (danger) 0x22FF4D79 else 0x18FFFFFF)
                setStroke(a.dp(1), if (danger) 0x44FF4D79 else 0x28FFFFFF)
            }
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                onClick()
            }
        }

        lateinit var render: () -> Unit
        render = {
            contentBox.removeAllViews()
            if (isActive()) {
                val code = currentCode.orEmpty()
                val hostMode = isHost()
                val statusCard = LinearLayout(a).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(a.dp(16), a.dp(14), a.dp(16), a.dp(14))
                    background = GradientDrawable().apply {
                        cornerRadius = a.dp(18).toFloat()
                        setColor(0x208B5CF6)
                        setStroke(a.dp(1), 0x669D7AFF)
                    }
                }
                statusCard.addView(TextView(a).apply {
                    text = if (hostMode) "Вы ведёте комнату" else "Подключено к комнате"
                    textSize = 13f
                    typeface = fontMed
                    setTextColor(Aura.PINK)
                })
                statusCard.addView(TextView(a).apply {
                    text = code
                    textSize = 18f
                    typeface = fontBold
                    setTextColor(Color.WHITE)
                    setPadding(0, a.dp(4), 0, a.dp(4))
                })
                val nowInfo = lastKnownState?.takeIf { it.title.isNotBlank() }
                    ?.let { "Сейчас: ${it.title} — ${it.artist}" }
                    ?: if (hostMode) "Включите любой трек — друзья услышат его автоматически" else "Ожидание трека от ведущего…"
                statusCard.addView(TextView(a).apply {
                    text = nowInfo
                    textSize = 13f
                    typeface = fontReg
                    setTextColor(muted)
                })
                contentBox.addView(
                    statusCard,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = a.dp(14)
                    },
                )

                contentBox.addView(
                    primaryBtn("Скопировать код") {
                        val cm = a.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("Aura Jam", code))
                        snack("Код комнаты скопирован")
                    },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = a.dp(10)
                    },
                )

                contentBox.addView(
                    secondaryBtn("Поделиться приглашением") {
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, "Заходи в мою комнату Aura Jam в SoundAura! Код: $code")
                        }
                        runCatching { a.startActivity(Intent.createChooser(intent, "Пригласить в Aura Jam")) }
                    },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = a.dp(10)
                    },
                )

                contentBox.addView(
                    secondaryBtn(if (hostMode) "Закрыть комнату" else "Выйти из комнаты", danger = true) {
                        leave()
                        snack("Комната Aura Jam закрыта")
                        render()
                    },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
                )
            } else {
                lateinit var createBtn: TextView
                createBtn = primaryBtn("Создать комнату") {
                    createBtn.isEnabled = false
                    createBtn.alpha = 0.6f
                    createBtn.text = "Создаю комнату…"
                    val ctx = a.applicationContext
                    appCtx = ctx
                    snapshotPlayback(ctx) { initialState ->
                        io.execute {
                            val id = createBlob(initialState.toJson())
                            main.post {
                                if (a.isDestroyed || !dlg.isShowing) return@post
                                if (id != null) {
                                    leave()
                                    appCtx = ctx
                                    role = Role.HOST
                                    currentCode = id
                                    lastKnownState = initialState
                                    lastPushedSignature = null
                                    main.postDelayed(hostTick, HOST_PUSH_MS)
                                    snack("Комната создана")
                                    render()
                                } else {
                                    createBtn.isEnabled = true
                                    createBtn.alpha = 1f
                                    createBtn.text = "Создать комнату"
                                    snack("Не удалось создать комнату — проверьте сеть")
                                }
                            }
                        }
                    }
                }
                contentBox.addView(
                    createBtn,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = a.dp(18)
                    },
                )

                contentBox.addView(TextView(a).apply {
                    text = "Или присоединитесь по коду друга"
                    textSize = 13f
                    typeface = fontMed
                    setTextColor(muted)
                    setPadding(a.dp(2), 0, 0, a.dp(8))
                })

                val codeInput = EditText(a).apply {
                    hint = "Вставьте код комнаты"
                    setHintTextColor(0x88A8A4B8.toInt())
                    setTextColor(Color.WHITE)
                    textSize = 15f
                    typeface = fontMed
                    isSingleLine = true
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                    setPadding(a.dp(16), a.dp(13), a.dp(16), a.dp(13))
                    background = GradientDrawable().apply {
                        cornerRadius = a.dp(15).toFloat()
                        setColor(0x1CFFFFFF)
                        setStroke(a.dp(1), 0x36FFFFFF)
                    }
                }
                contentBox.addView(
                    codeInput,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = a.dp(12)
                    },
                )

                lateinit var joinBtn: TextView
                joinBtn = secondaryBtn("Присоединиться") {
                    val id = extractBlobId(codeInput.text?.toString())
                    if (id == null) {
                        snack("Введите корректный код комнаты")
                        return@secondaryBtn
                    }
                    joinBtn.isEnabled = false
                    joinBtn.alpha = 0.6f
                    joinBtn.text = "Подключаюсь…"
                    val ctx = a.applicationContext
                    io.execute {
                        val raw = getBlob(id)
                        val state = raw?.let { JamState.fromJson(it) }
                        main.post {
                            if (a.isDestroyed || !dlg.isShowing) return@post
                            if (state != null) {
                                leave()
                                appCtx = ctx
                                role = Role.GUEST
                                currentCode = id
                                lastKnownState = state
                                applyGuestState(ctx, state)
                                main.postDelayed(guestTick, GUEST_POLL_MS)
                                snack("Подключено к комнате ${state.host}")
                                render()
                            } else {
                                joinBtn.isEnabled = true
                                joinBtn.alpha = 1f
                                joinBtn.text = "Присоединиться"
                                snack("Комната не найдена")
                            }
                        }
                    }
                }
                contentBox.addView(
                    joinBtn,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
                )
            }
        }

        render()
        dlg.makeGlassSheet(root) {
            dlg.behavior.state = BottomSheetBehavior.STATE_EXPANDED
            dlg.behavior.skipCollapsed = true
        }
        dlg.show()
    }
}
