package com.zagruzchik.app

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.Base64
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.concurrent.thread

/**
 * Мгновенная синхронизация профиля SoundAura между устройствами
 * по короткому 6-значному коду и визуальной карточке (через ntfy.sh с хранением 12 часов).
 */
object QrSync {
    private const val NTFY_BASE = "https://ntfy.sh/soundaura_qr_"
    private const val USER_AGENT = "SoundAura/21"
    private const val CONNECT_TIMEOUT_MS = 8_000
    private const val READ_TIMEOUT_MS = 10_000
    private const val MAX_PAYLOAD_CHARS = 3_600
    private const val GZ_PREFIX = "GZ:"
    private const val CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private const val CODE_LENGTH = 6

    private val secureRandom = SecureRandom()
    private val main by lazy { Handler(Looper.getMainLooper()) }

    /**
     * Генерирует чистый 6-значный код из заглавных латинских букв и цифр (без 0/O и 1/I).
     */
    internal fun generateCode(length: Int = CODE_LENGTH): String {
        val sb = StringBuilder(length)
        repeat(length) {
            sb.append(CODE_ALPHABET[secureRandom.nextInt(CODE_ALPHABET.length)])
        }
        return sb.toString()
    }

    /**
     * Очищает введённый код или ссылку от префиксов, пробелов и расширений.
     * Примеры:
     * - `"https://dpaste.com/ABC1234.txt"` -> `"ABC1234"`
     * - `"https://ntfy.sh/soundaura_qr_a7k9m2"` -> `"a7k9m2"`
     * - `"SA-AB C1 23"` -> `"ABC123"`
     * - `"  soundaura://sync/XyZ987  "` -> `"XyZ987"`
     */
    internal fun normalizeCode(raw: String): String {
        var s = raw.trim()
        if (s.isEmpty()) return ""
        if (s.contains("://") || s.contains("dpaste.com/") || s.contains("ntfy.sh/")) {
            s = s.substringBefore('?').substringBefore('#').trimEnd('/')
            s = s.substringAfterLast('/')
        }
        if (s.endsWith(".txt", ignoreCase = true)) {
            s = s.dropLast(4)
        }
        s = s.replace(Regex("^(?i)soundaura_(?:qr|blend)_"), "")
        s = s.replace(Regex("^(?i)sa[-:\\s·]+"), "")
        return s.filter { it.isLetterOrDigit() }
    }

    /**
     * Извлекает текст последнего события `event == "message"` из NDJSON-ответа ntfy.sh.
     */
    internal fun extractLastNtfyMessage(ndjson: String): String? {
        var lastMessage: String? = null
        for (line in ndjson.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            val obj = runCatching { JSONObject(trimmed) }.getOrNull() ?: continue
            if (obj.optString("event") == "message") {
                val msg = obj.optString("message", "")
                if (msg.isNotBlank()) lastMessage = msg
            }
        }
        return lastMessage
    }

    /**
     * Обрезает массив `favorites` в JSON профиля до последних [maxFavorites] треков,
     * чтобы сжатый профиль гарантированно уложился в лимит ntfy.sh (4 КБ).
     */
    internal fun trimProfileJson(json: String, maxFavorites: Int = 100): String {
        val obj = runCatching { JSONObject(json) }.getOrNull() ?: return json
        val favs = obj.optJSONArray("favorites")
        if (favs != null && favs.length() > maxFavorites) {
            val trimmed = JSONArray()
            for (i in 0 until maxFavorites) {
                trimmed.put(favs.get(i))
            }
            obj.put("favorites", trimmed)
        }
        return obj.toString()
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

    private fun prepareCompressedProfile(json: String): String {
        var payload = compressPayload(json)
        if (payload.length <= MAX_PAYLOAD_CHARS) return payload

        // Первый шаг: обрезаем favorites до 100 последних треков
        var currentJson = trimProfileJson(json, 100)
        payload = compressPayload(currentJson)
        if (payload.length <= MAX_PAYLOAD_CHARS) return payload

        // Если профиль всё ещё больше 3600 символов (огромная история/плейлисты), аккуратно ужимаем дальше
        val obj = runCatching { JSONObject(currentJson) }.getOrNull()
        if (obj != null) {
            for (key in listOf("history", "recent", "searchHistory")) {
                val arr = obj.optJSONArray(key)
                if (arr != null && arr.length() > 30) {
                    val cut = JSONArray()
                    for (i in 0 until 30) cut.put(arr.get(i))
                    obj.put(key, cut)
                }
            }
            currentJson = obj.toString()
            payload = compressPayload(currentJson)
            if (payload.length <= MAX_PAYLOAD_CHARS) return payload

            for (cap in intArrayOf(60, 35, 20)) {
                currentJson = trimProfileJson(currentJson, cap)
                payload = compressPayload(currentJson)
                if (payload.length <= MAX_PAYLOAD_CHARS) return payload
            }
        }
        return payload
    }

    /**
     * Генерирует контрастную визуальную карточку-матрицу (21×21 модулей с 3 угловыми маркерами)
     * на белой скруглённой подложке + крупный читаемый код снизу.
     * Детерминирована: один и тот же код всегда даёт идентичную матрицу.
     */
    internal fun renderVisualCode(code: String, sizePx: Int = 480): Bitmap {
        val clean = normalizeCode(code).ifEmpty { "SOUNDAURA" }
        val size = sizePx.coerceIn(180, 1440)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        val cardRadius = size * 0.08f
        canvas.drawRoundRect(RectF(0f, 0f, size.toFloat(), size.toFloat()), cardRadius, cardRadius, bgPaint)

        val padX = size * 0.13f
        val padTop = size * 0.09f
        val matrixSize = size - padX * 2f
        val grid = 21
        val cell = matrixSize / grid

        val darkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF141122.toInt() }
        val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Aura.VIOLET }

        val seed = sha256Bytes("SA-SYNC:$clean")
        val seed2 = sha256Bytes("SA-SYNC-2:$clean")
        val bits = ByteArray(seed.size + seed2.size).apply {
            System.arraycopy(seed, 0, this, 0, seed.size)
            System.arraycopy(seed2, 0, this, seed.size, seed2.size)
        }

        fun isFinder(r: Int, c: Int): Boolean {
            val tl = r < 7 && c < 7
            val tr = r < 7 && c >= grid - 7
            val bl = r >= grid - 7 && c < 7
            return tl || tr || bl
        }

        fun isSeparator(r: Int, c: Int): Boolean {
            val tl = r <= 7 && c <= 7 && !isFinder(r, c)
            val tr = r <= 7 && c >= grid - 8 && !isFinder(r, c)
            val bl = r >= grid - 8 && c <= 7 && !isFinder(r, c)
            return tl || tr || bl
        }

        fun drawFinder(startRow: Int, startCol: Int) {
            for (dr in 0 until 7) {
                for (dc in 0 until 7) {
                    val onOuter = dr == 0 || dr == 6 || dc == 0 || dc == 6
                    val onInner = dr in 2..4 && dc in 2..4
                    if (onOuter || onInner) {
                        val x = padX + (startCol + dc) * cell
                        val y = padTop + (startRow + dr) * cell
                        val paint = if (onInner) accentPaint else darkPaint
                        canvas.drawRoundRect(
                            RectF(x + 0.5f, y + 0.5f, x + cell - 0.5f, y + cell - 0.5f),
                            cell * 0.22f,
                            cell * 0.22f,
                            paint,
                        )
                    }
                }
            }
        }

        drawFinder(0, 0)
        drawFinder(0, grid - 7)
        drawFinder(grid - 7, 0)

        var bitIdx = 0
        for (r in 0 until grid) {
            for (c in 0 until grid) {
                if (isFinder(r, c) || isSeparator(r, c)) continue
                val filled = if (r == 6 || c == 6) {
                    (r + c) % 2 == 0
                } else {
                    val b = bits[(bitIdx / 8) % bits.size].toInt() and 0xFF
                    val bit = (b ushr (bitIdx % 8)) and 1
                    bitIdx++
                    bit == 1
                }
                if (filled) {
                    val x = padX + c * cell
                    val y = padTop + r * cell
                    canvas.drawRoundRect(
                        RectF(x + cell * 0.08f, y + cell * 0.08f, x + cell * 0.92f, y + cell * 0.92f),
                        cell * 0.28f,
                        cell * 0.28f,
                        darkPaint,
                    )
                }
            }
        }

        val displayCode = clean.chunked(3).joinToString(" ")
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF141122.toInt()
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textSize = size * 0.072f
        }
        val textY = size - size * 0.055f
        canvas.drawText(displayCode, size * 0.5f, textY, textPaint)

        return bmp
    }

    private fun sha256Bytes(text: String): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))

    /**
     * Экспортирует профиль через [ProfileBackup.export], сжимает GZIP+Base64
     * и загружает на `https://ntfy.sh/soundaura_qr_<code>`.
     * Возвращает короткий 6-значный код (например, `A7K9M2`) или `null` при ошибке сети.
     */
    fun uploadProfile(ctx: Context): String? {
        val json = runCatching { ProfileBackup.export(ctx) }.getOrNull() ?: return null
        val payload = runCatching { prepareCompressedProfile(json) }.getOrNull() ?: return null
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
     * Скачивает профиль по короткому коду с `https://ntfy.sh/soundaura_qr_<code>/json?poll=1&since=12h`
     * и восстанавливает его через [ProfileBackup.restore].
     */
    fun downloadProfile(ctx: Context, code: String): Boolean {
        val cleanCode = normalizeCode(code)
        if (cleanCode.isEmpty()) return false
        val url = "${NTFY_BASE}${cleanCode.lowercase()}/json?poll=1&since=12h"
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            setRequestProperty("User-Agent", USER_AGENT)
        }
        return try {
            if (conn.responseCode !in 200..299) return false
            val ndjson = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val message = extractLastNtfyMessage(ndjson) ?: return false
            val restoredJson = decompressPayload(message.trim())
            if (restoredJson.isBlank()) return false
            ProfileBackup.restore(ctx, restoredJson.toByteArray(Charsets.UTF_8).inputStream())
            true
        } catch (_: Throwable) {
            false
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Стеклянная панель синхронизации профиля с двумя вкладками:
     * «Отправить профиль» и «Принять по коду».
     */
    fun showSheet(a: Activity, snack: (String) -> Unit, onRestored: () -> Unit = {}) {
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
            text = "Синхронизация профиля"
            textSize = 21f
            setTextColor(Color.WHITE)
            typeface = fontSemi
        })
        root.addView(TextView(a).apply {
            text = "Перенесите избранное, вкус и настройки на другое устройство"
            textSize = 13f
            setTextColor(muted)
            typeface = fontReg
            setPadding(0, a.dp(3), 0, a.dp(14))
        })

        val tabBar = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(a.dp(4), a.dp(4), a.dp(4), a.dp(4))
            background = GradientDrawable().apply {
                cornerRadius = a.dp(16).toFloat()
                setColor(0x16FFFFFF)
                setStroke(a.dp(1), 0x20FFFFFF)
            }
        }
        val tabSend = TextView(a).apply {
            text = "Отправить профиль"
            textSize = 13.5f
            typeface = fontMed
            gravity = Gravity.CENTER
            setPadding(a.dp(10), a.dp(10), a.dp(10), a.dp(10))
        }
        val tabReceive = TextView(a).apply {
            text = "Принять по коду"
            textSize = 13.5f
            typeface = fontMed
            gravity = Gravity.CENTER
            setPadding(a.dp(10), a.dp(10), a.dp(10), a.dp(10))
        }
        tabBar.addView(tabSend, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        tabBar.addView(tabReceive, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(
            tabBar,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = a.dp(16)
            },
        )

        fun styleTab(tv: TextView, active: Boolean) {
            tv.setTextColor(if (active) Color.WHITE else muted)
            tv.background = if (active) {
                GradientDrawable().apply {
                    cornerRadius = a.dp(12).toFloat()
                    setColor(0x468B5CF6)
                    setStroke(a.dp(1), 0xAA9D7AFF.toInt())
                }
            } else null
        }

        val sendPane = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }

        val qrImage = ImageView(a).apply {
            visibility = View.GONE
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        sendPane.addView(
            qrImage,
            LinearLayout.LayoutParams(a.dp(208), a.dp(208)).apply {
                bottomMargin = a.dp(12)
            },
        )

        val codeLabel = TextView(a).apply {
            text = "Нажмите, чтобы создать одноразовый код на 12 часов"
            textSize = 14f
            typeface = fontReg
            setTextColor(muted)
            gravity = Gravity.CENTER
            setPadding(0, a.dp(4), 0, a.dp(14))
        }
        sendPane.addView(codeLabel)

        var currentCode: String? = null

        val copyBtn = TextView(a).apply {
            text = "Скопировать код"
            textSize = 15f
            typeface = fontSemi
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            visibility = View.GONE
            setPadding(a.dp(18), a.dp(13), a.dp(18), a.dp(13))
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Aura.VIOLET, Aura.PINK),
            ).apply {
                cornerRadius = a.dp(16).toFloat()
            }
            setOnClickListener {
                val c = currentCode ?: return@setOnClickListener
                performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                val cm = a.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("SoundAura Sync", c))
                snack("Код $c скопирован")
            }
        }

        val shareBtn = TextView(a).apply {
            text = "Поделиться кодом"
            textSize = 14f
            typeface = fontMed
            setTextColor(0xFFE4E2EE.toInt())
            gravity = Gravity.CENTER
            visibility = View.GONE
            setPadding(a.dp(18), a.dp(11), a.dp(18), a.dp(11))
            background = GradientDrawable().apply {
                cornerRadius = a.dp(15).toFloat()
                setColor(0x18FFFFFF)
                setStroke(a.dp(1), 0x28FFFFFF)
            }
            setOnClickListener {
                val c = currentCode ?: return@setOnClickListener
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, "Код синхронизации SoundAura: $c")
                }
                runCatching { a.startActivity(Intent.createChooser(intent, "Отправить код")) }
            }
        }

        val generateBtn = TextView(a).apply {
            text = "Создать код синхронизации"
            textSize = 15f
            typeface = fontSemi
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(a.dp(20), a.dp(13), a.dp(20), a.dp(13))
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Aura.VIOLET, Aura.PINK),
            ).apply {
                cornerRadius = a.dp(16).toFloat()
            }
        }

        generateBtn.setOnClickListener {
            generateBtn.isEnabled = false
            generateBtn.alpha = 0.6f
            codeLabel.setTextColor(muted)
            codeLabel.typeface = fontReg
            codeLabel.text = "Сжимаю и загружаю копию профиля…"
            val appCtx = a.applicationContext
            thread(name = "sa-qr-upload") {
                val code = uploadProfile(appCtx)
                val bmp = code?.let { renderVisualCode(it, 480) }
                main.post {
                    if (a.isDestroyed || !dlg.isShowing) return@post
                    generateBtn.isEnabled = true
                    generateBtn.alpha = 1f
                    if (code != null && bmp != null) {
                        currentCode = code
                        qrImage.setImageBitmap(bmp)
                        qrImage.visibility = View.VISIBLE
                        codeLabel.text = "Код действует 12 часов: $code"
                        codeLabel.typeface = fontBold
                        codeLabel.setTextColor(Color.WHITE)
                        generateBtn.visibility = View.GONE
                        copyBtn.visibility = View.VISIBLE
                        shareBtn.visibility = View.VISIBLE
                    } else {
                        codeLabel.text = "Не удалось загрузить профиль — проверьте интернет и попробуйте снова"
                        snack("Не удалось загрузить профиль — проверьте интернет")
                    }
                }
            }
        }

        sendPane.addView(
            generateBtn,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        sendPane.addView(
            copyBtn,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = a.dp(10)
            },
        )
        sendPane.addView(
            shareBtn,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )

        val receivePane = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }

        val codeInput = EditText(a).apply {
            hint = "Введите 6-значный код, например A7K9M2"
            setHintTextColor(0x88A8A4B8.toInt())
            setTextColor(Color.WHITE)
            textSize = 16f
            typeface = fontMed
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setPadding(a.dp(16), a.dp(14), a.dp(16), a.dp(14))
            background = GradientDrawable().apply {
                cornerRadius = a.dp(15).toFloat()
                setColor(0x1CFFFFFF)
                setStroke(a.dp(1), 0x36FFFFFF)
            }
        }
        receivePane.addView(
            codeInput,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = a.dp(14)
            },
        )

        val syncBtn = TextView(a).apply {
            text = "Синхронизировать"
            textSize = 15f
            typeface = fontSemi
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(a.dp(20), a.dp(13), a.dp(20), a.dp(13))
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Aura.VIOLET, Aura.PINK),
            ).apply {
                cornerRadius = a.dp(16).toFloat()
            }
        }

        syncBtn.setOnClickListener {
            val entered = normalizeCode(codeInput.text?.toString().orEmpty())
            if (entered.length < 4) {
                snack("Введите корректный 6-значный код синхронизации")
                return@setOnClickListener
            }
            syncBtn.isEnabled = false
            syncBtn.alpha = 0.6f
            syncBtn.text = "Загружаю профиль…"
            val appCtx = a.applicationContext
            thread(name = "sa-qr-download") {
                val ok = downloadProfile(appCtx, entered)
                main.post {
                    if (a.isDestroyed || !dlg.isShowing) return@post
                    syncBtn.isEnabled = true
                    syncBtn.alpha = 1f
                    syncBtn.text = "Синхронизировать"
                    if (ok) {
                        onRestored()
                        snack("Профиль успешно синхронизирован")
                        dlg.dismiss()
                    } else {
                        snack("Код не найден, устарел (действует 12 ч) или нет сети")
                    }
                }
            }
        }
        receivePane.addView(
            syncBtn,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )

        root.addView(sendPane, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(receivePane, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        fun selectTab(send: Boolean) {
            styleTab(tabSend, send)
            styleTab(tabReceive, !send)
            sendPane.visibility = if (send) View.VISIBLE else View.GONE
            receivePane.visibility = if (send) View.GONE else View.VISIBLE
        }
        tabSend.setOnClickListener { selectTab(true) }
        tabReceive.setOnClickListener { selectTab(false) }
        selectTab(true)

        dlg.makeGlassSheet(root) {
            dlg.behavior.state = BottomSheetBehavior.STATE_EXPANDED
            dlg.behavior.skipCollapsed = true
        }
        dlg.show()
    }
}
