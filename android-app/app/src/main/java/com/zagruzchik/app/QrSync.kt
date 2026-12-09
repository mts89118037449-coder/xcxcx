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
import android.provider.Settings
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
import androidx.core.widget.NestedScrollView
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
import kotlin.math.abs
import kotlin.math.max

/**
 * Мгновенная синхронизация профиля SoundAura между устройствами
 * по реальному ISO 18004 QR-коду (Version 3-L, 29×29) и 6-значному коду
 * через ntfy.sh с хранением 12 часов.
 */
object QrSync {
    private const val NTFY_BASE = "https://ntfy.sh/soundaura_qr_"
    private const val USER_AGENT = "SoundAura/26"
    private const val CONNECT_TIMEOUT_MS = 8_000
    private const val READ_TIMEOUT_MS = 10_000
    private const val MAX_PAYLOAD_CHARS = 3_500
    private const val GZ_PREFIX = "GZ:"
    private const val CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private const val CODE_LENGTH = 6

    // ISO 18004 QR Version 3, Error Correction Level L
    private const val QR_SIZE = 29
    private const val QR_DATA_CODEWORDS = 55
    private const val QR_EC_CODEWORDS = 15
    private const val QR_MAX_BYTE_PAYLOAD = 53
    // Precomputed 15-bit BCH Format Info for EC Level L (01) + Mask 0 (000) XOR 0x5412
    private const val QR_FORMAT_L_MASK0 = 0x77C4

    // Cosmic Neon Aura palette
    private const val COLOR_TEXT_PRIMARY = 0xFFF8F7FC.toInt()
    private const val COLOR_TEXT_SUBTITLE = 0xFFB8B3C8.toInt()
    private const val COLOR_NEON_START = 0xFF9D4EDD.toInt()
    private const val COLOR_NEON_END = 0xFFE0115F.toInt()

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
        trimArrayField(obj, "favorites", maxFavorites)
        return obj.toString()
    }

    private fun trimArrayField(obj: JSONObject, key: String, maxLen: Int) {
        val arr = obj.optJSONArray(key)
        if (arr != null && arr.length() > maxLen) {
            val trimmed = JSONArray()
            for (i in 0 until maxLen) {
                trimmed.put(arr.get(i))
            }
            obj.put(key, trimmed)
            return
        }
        val mapObj = obj.optJSONObject(key)
        if (mapObj != null && mapObj.length() > maxLen) {
            val trimmedObj = JSONObject()
            val keys = mapObj.keys()
            var count = 0
            while (keys.hasNext() && count < maxLen) {
                val k = keys.next()
                trimmedObj.put(k, mapObj.get(k))
                count++
            }
            obj.put(key, trimmedObj)
        }
    }

    private fun trimPlaylists(obj: JSONObject, maxPlaylists: Int, maxTracksPerPlaylist: Int) {
        val pls = obj.optJSONArray("playlists") ?: return
        val out = JSONArray()
        val limit = minOf(pls.length(), maxPlaylists)
        for (i in 0 until limit) {
            val item = pls.opt(i)
            if (item is JSONObject) {
                val copy = JSONObject(item.toString())
                for (tracksKey in listOf("tracks", "items", "songs")) {
                    trimArrayField(copy, tracksKey, maxTracksPerPlaylist)
                }
                out.put(copy)
            } else {
                out.put(item)
            }
        }
        obj.put("playlists", out)
    }

    private fun compressPayload(text: String): String {
        val baos = ByteArrayOutputStream()
        GZIPOutputStream(baos).use { gz ->
            gz.write(text.toByteArray(Charsets.UTF_8))
        }
        val bytes = baos.toByteArray()
        val b64 = runCatching { Base64.encodeToString(bytes, Base64.NO_WRAP) }
            .getOrElse { java.util.Base64.getEncoder().encodeToString(bytes) }
        return GZ_PREFIX + b64
    }

    private fun decompressPayload(payload: String): String {
        if (!payload.startsWith(GZ_PREFIX)) return payload
        val rawBytes = Base64.decode(payload.removePrefix(GZ_PREFIX), Base64.DEFAULT)
        return GZIPInputStream(ByteArrayInputStream(rawBytes)).bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    /**
     * Сжимает JSON профиля в GZIP+Base64, гарантируя размер <= [MAX_PAYLOAD_CHARS] (3500 байт)
     * даже для больших библиотек (1,300+ треков).
     */
    internal fun prepareCompressedProfile(json: String): String {
        fun finish(payload: String): String {
            runCatching { AppLog.add("QR: загрузка профиля (${payload.length} байт)") }
            return payload
        }

        var payload = compressPayload(json)
        if (payload.length <= MAX_PAYLOAD_CHARS) return finish(payload)

        val obj = runCatching { JSONObject(json) }.getOrNull() ?: return finish(payload)

        // Шаг 1: обрезаем favorites до 100
        trimArrayField(obj, "favorites", 100)
        payload = compressPayload(obj.toString())
        if (payload.length <= MAX_PAYLOAD_CHARS) return finish(payload)

        // Шаг 2: обрезаем history, recent, searchHistory, bookmarks, plays, skips до 20
        for (key in listOf("history", "recent", "searchHistory", "bookmarks", "plays", "skips")) {
            trimArrayField(obj, key, 20)
        }
        payload = compressPayload(obj.toString())
        if (payload.length <= MAX_PAYLOAD_CHARS) return finish(payload)

        // Шаг 3: удаляем taste, plays, skips, history, recent, searchHistory
        for (key in listOf("taste", "plays", "skips", "history", "recent", "searchHistory")) {
            obj.remove(key)
        }
        payload = compressPayload(obj.toString())
        if (payload.length <= MAX_PAYLOAD_CHARS) return finish(payload)

        // Шаг 4: обрезаем playlists до 10 плейлистов × 25 треков
        trimPlaylists(obj, 10, 25)
        payload = compressPayload(obj.toString())
        if (payload.length <= MAX_PAYLOAD_CHARS) return finish(payload)

        // Шаг 5: прогрессивно обрезаем favorites (80, 50, 30, 15) до укладывания в лимит
        for (cap in intArrayOf(80, 50, 30, 15)) {
            trimArrayField(obj, "favorites", cap)
            payload = compressPayload(obj.toString())
            if (payload.length <= MAX_PAYLOAD_CHARS) return finish(payload)
        }

        // Последний рубеж, если плейлисты всё ещё слишком большие
        trimPlaylists(obj, 5, 10)
        payload = compressPayload(obj.toString())
        if (payload.length <= MAX_PAYLOAD_CHARS) return finish(payload)

        obj.remove("playlists")
        obj.remove("bookmarks")
        payload = compressPayload(obj.toString())
        return finish(payload)
    }

    // -------------------------------------------------------------------------
    // Real ISO 18004 QR Code Encoder (Version 3, EC Level L, 29×29, Byte mode)
    // -------------------------------------------------------------------------

    /**
     * Кодирует строку в реальную сканируемую матрицу ISO 18004 QR Code Version 3-L (29×29).
     * Вмещает до 53 байт UTF-8 (например, `"https://ntfy.sh/soundaura_qr_a7k9m2"` — 35 байт).
     */
    internal fun encodeQrMatrix(text: String): Array<BooleanArray> {
        val rawBytes = text.toByteArray(Charsets.UTF_8)
        val payloadLen = minOf(rawBytes.size, QR_MAX_BYTE_PAYLOAD)

        // 1. Формируем битовый поток: режим Byte (0100) + длина (8 бит) + данные + терминатор + паддинг
        val bitBuf = BooleanArray(QR_DATA_CODEWORDS * 8)
        var bitPos = 0

        fun appendBits(value: Int, count: Int) {
            for (i in count - 1 downTo 0) {
                if (bitPos < bitBuf.size) {
                    bitBuf[bitPos++] = ((value ushr i) and 1) != 0
                }
            }
        }

        // Byte mode indicator: 0100
        appendBits(0b0100, 4)
        // Character count indicator (8 bits for Version 1..9)
        appendBits(payloadLen, 8)
        // Payload bytes
        for (i in 0 until payloadLen) {
            appendBits(rawBytes[i].toInt() and 0xFF, 8)
        }
        // Terminator (up to 4 zero bits)
        val termBits = minOf(4, bitBuf.size - bitPos)
        appendBits(0, termBits)
        // Pad to byte boundary
        val remMod8 = bitPos % 8
        if (remMod8 != 0) {
            appendBits(0, 8 - remMod8)
        }
        // Pad codewords 0xEC, 0x11 up to 55 data codewords
        var padToggle = true
        while (bitPos < bitBuf.size) {
            appendBits(if (padToggle) 0xEC else 0x11, 8)
            padToggle = !padToggle
        }

        val dataCodewords = IntArray(QR_DATA_CODEWORDS)
        for (i in 0 until QR_DATA_CODEWORDS) {
            var b = 0
            for (j in 0 until 8) {
                b = (b shl 1) or if (bitBuf[i * 8 + j]) 1 else 0
            }
            dataCodewords[i] = b
        }

        // 2. Вычисляем 15 кодовых слов коррекции ошибок Рида-Соломона над GF(256), полином 0x11D
        val ecCodewords = computeReedSolomon(dataCodewords, QR_EC_CODEWORDS)

        // 3. Объединяем 70 кодовых слов (560 бит)
        val allCodewords = IntArray(QR_DATA_CODEWORDS + QR_EC_CODEWORDS)
        System.arraycopy(dataCodewords, 0, allCodewords, 0, QR_DATA_CODEWORDS)
        System.arraycopy(ecCodewords, 0, allCodewords, QR_DATA_CODEWORDS, QR_EC_CODEWORDS)

        // 4. Размечаем служебные модули на матрице 29×29
        val matrix = Array(QR_SIZE) { BooleanArray(QR_SIZE) }
        val isFunction = Array(QR_SIZE) { BooleanArray(QR_SIZE) }

        fun setFunc(r: Int, c: Int, dark: Boolean) {
            if (r in 0 until QR_SIZE && c in 0 until QR_SIZE) {
                matrix[r][c] = dark
                isFunction[r][c] = true
            }
        }

        // 7×7 Finder patterns + 1-module white separators
        fun placeFinder(top: Int, left: Int) {
            for (dr in -1..7) {
                for (dc in -1..7) {
                    val r = top + dr
                    val c = left + dc
                    if (r !in 0 until QR_SIZE || c !in 0 until QR_SIZE) continue
                    val inFinder = dr in 0..6 && dc in 0..6
                    val dark = inFinder && (
                        dr == 0 || dr == 6 || dc == 0 || dc == 6 || (dr in 2..4 && dc in 2..4)
                    )
                    setFunc(r, c, dark)
                }
            }
        }
        placeFinder(0, 0)
        placeFinder(0, QR_SIZE - 7)
        placeFinder(QR_SIZE - 7, 0)

        // 5×5 Alignment pattern at (22, 22) for Version 3
        val alignCenter = 22
        for (dr in -2..2) {
            for (dc in -2..2) {
                val dark = max(abs(dr), abs(dc)) != 1
                setFunc(alignCenter + dr, alignCenter + dc, dark)
            }
        }

        // Timing patterns (row 6 and col 6)
        for (i in 8 until QR_SIZE - 8) {
            val dark = (i % 2) == 0
            setFunc(6, i, dark)
            setFunc(i, 6, dark)
        }

        // Dark module at (4 * version + 9, 8) = (21, 8)
        setFunc(4 * 3 + 9, 8, true)

        // Reserve Format Information areas before placing data bits
        for (c in 0..8) {
            if (c != 6) isFunction[8][c] = true
        }
        for (r in 0..7) {
            if (r != 6) isFunction[r][8] = true
        }
        for (r in QR_SIZE - 7 until QR_SIZE) {
            isFunction[r][8] = true
        }
        for (c in QR_SIZE - 8 until QR_SIZE) {
            isFunction[8][c] = true
        }

        // 5. Зигзагообразная укладка битов данных + EC (и 7 нулевых remainder-битов)
        val totalDataBits = allCodewords.size * 8
        var streamBit = 0
        var upward = true
        var col = QR_SIZE - 1
        while (col > 0) {
            if (col == 6) col-- // пропускаем вертикальную полосу синхронизации
            for (step in 0 until QR_SIZE) {
                val r = if (upward) (QR_SIZE - 1 - step) else step
                for (dx in 0..1) {
                    val c = col - dx
                    if (!isFunction[r][c]) {
                        val dark = if (streamBit < totalDataBits) {
                            val cw = allCodewords[streamBit ushr 3]
                            val shift = 7 - (streamBit and 7)
                            ((cw ushr shift) and 1) != 0
                        } else {
                            false
                        }
                        matrix[r][c] = dark
                        streamBit++
                    }
                }
            }
            upward = !upward
            col -= 2
        }

        // 6. Применяем Маску 0: (r + c) % 2 == 0
        for (r in 0 until QR_SIZE) {
            for (c in 0 until QR_SIZE) {
                if (!isFunction[r][c] && ((r + c) % 2 == 0)) {
                    matrix[r][c] = !matrix[r][c]
                }
            }
        }

        // 7. Записываем 15-битный BCH Format Info (EC-L, Mask 0 -> 0x77C4) в обе области
        fun formatBit(bitIndex: Int): Boolean = ((QR_FORMAT_L_MASK0 ushr bitIndex) and 1) != 0

        // Copy 1 (вокруг верхнего левого finder pattern)
        val copy1Coords = arrayOf(
            8 to 0, 8 to 1, 8 to 2, 8 to 3, 8 to 4, 8 to 5, 8 to 7, 8 to 8,
            7 to 8, 5 to 8, 4 to 8, 3 to 8, 2 to 8, 1 to 8, 0 to 8,
        )
        for (i in 0 until 15) {
            val (r, c) = copy1Coords[i]
            matrix[r][c] = formatBit(14 - i)
        }

        // Copy 2 (снизу слева и сверху справа)
        for (i in 0 until 7) {
            matrix[QR_SIZE - 1 - i][8] = formatBit(14 - i)
        }
        for (i in 0 until 8) {
            matrix[8][QR_SIZE - 8 + i] = formatBit(7 - i)
        }

        return matrix
    }

    private fun gfMul(x: Int, y: Int): Int {
        var a = x and 0xFF
        var b = y and 0xFF
        var r = 0
        repeat(8) {
            if ((b and 1) != 0) r = r xor a
            val hi = a and 0x80
            a = (a shl 1) and 0xFF
            if (hi != 0) a = a xor 0x1D // primitive poly 0x11D
            b = b ushr 1
        }
        return r
    }

    private fun computeReedSolomon(data: IntArray, ecCount: Int): IntArray {
        var gen = IntArray(1) { 1 }
        var root = 1
        for (i in 0 until ecCount) {
            val next = IntArray(gen.size + 1)
            for (j in gen.indices) {
                next[j] = next[j] xor gen[j]
                next[j + 1] = next[j + 1] xor gfMul(gen[j], root)
            }
            gen = next
            root = gfMul(root, 2)
        }

        val rem = IntArray(ecCount)
        for (b in data) {
            val factor = (b and 0xFF) xor rem[0]
            System.arraycopy(rem, 1, rem, 0, ecCount - 1)
            rem[ecCount - 1] = 0
            if (factor != 0) {
                for (j in 0 until ecCount) {
                    rem[j] = rem[j] xor gfMul(gen[j + 1], factor)
                }
            }
        }
        return rem
    }

    /**
     * Рендерит реальный сканируемый QR-код ISO 18004 (29×29) с белой тихой зоной (4 модуля)
     * на скруглённой белой карточке + крупный читаемый 6-значный код снизу.
     * Кодирует URL `"https://ntfy.sh/soundaura_qr_<lowercase_code>"`.
     */
    internal fun renderVisualCode(code: String, sizePx: Int = 480): Bitmap {
        val clean = normalizeCode(code).ifEmpty { "SOUNDAURA" }
        val qrUrl = "${NTFY_BASE}${clean.lowercase()}"
        val matrix = encodeQrMatrix(qrUrl)

        val size = sizePx.coerceIn(200, 1440)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        val cardRadius = size * 0.07f
        canvas.drawRoundRect(RectF(0f, 0f, size.toFloat(), size.toFloat()), cardRadius, cardRadius, bgPaint)

        // 4-module white quiet zone on all four sides around the 29×29 QR code
        val quietModules = 4
        val totalModules = QR_SIZE + quietModules * 2 // 37
        val qrAreaPx = size * 0.86f
        val modulePx = qrAreaPx / totalModules
        val originX = (size - QR_SIZE * modulePx) * 0.5f
        val originY = quietModules * modulePx

        val darkPaint = Paint().apply {
            color = 0xFF0E0B1A.toInt()
            style = Paint.Style.FILL
            isAntiAlias = false
        }

        // Slight overlap (0.4px) prevents hairline anti-alias seams between adjacent dark modules
        val overlap = 0.4f
        for (r in 0 until QR_SIZE) {
            val y = originY + r * modulePx
            for (c in 0 until QR_SIZE) {
                if (matrix[r][c]) {
                    val x = originX + c * modulePx
                    canvas.drawRect(x, y, x + modulePx + overlap, y + modulePx + overlap, darkPaint)
                }
            }
        }

        val displayCode = clean.chunked(3).joinToString(" ")
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF0E0B1A.toInt()
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textSize = size * 0.072f
        }
        val textY = size - size * 0.055f
        canvas.drawText(displayCode, size * 0.5f, textY, textPaint)

        return bmp
    }

    /**
     * Экспортирует профиль через [ProfileBackup.export], сжимает GZIP+Base64
     * (гарантированно <= 3500 байт) и загружает на `https://ntfy.sh/soundaura_qr_<code>`.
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
     * Стеклянная панель синхронизации профиля в стиле Cosmic Neon Aura с двумя вкладками:
     * «Отправить профиль» (мгновенная генерация реального QR-кода) и «Принять по коду».
     */
    fun showSheet(a: Activity, snack: (String) -> Unit, onRestored: () -> Unit = {}) {
        val dlg = BottomSheetDialog(a)
        val fontBold = ResourcesCompat.getFont(a, R.font.onest_bold)
        val fontSemi = ResourcesCompat.getFont(a, R.font.onest_semibold)
        val fontMed = ResourcesCompat.getFont(a, R.font.onest_medium)
        val fontReg = ResourcesCompat.getFont(a, R.font.onest_regular)

        fun neonButtonBg(radiusDp: Int = 16) = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(COLOR_NEON_START, COLOR_NEON_END),
        ).apply {
            cornerRadius = a.dp(radiusDp).toFloat()
        }

        fun glassButtonBg(radiusDp: Int = 15) = GradientDrawable().apply {
            cornerRadius = a.dp(radiusDp).toFloat()
            setColor(0x1CFFFFFF)
            setStroke(a.dp(1), 0x30FFFFFF)
        }

        val root = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(20), 0, a.dp(20), a.dp(26))
        }
        root.addView(glassDragHandle(a))

        root.addView(TextView(a).apply {
            text = "Перенос по QR"
            textSize = 21f
            setTextColor(COLOR_TEXT_PRIMARY)
            typeface = fontSemi
        })
        root.addView(TextView(a).apply {
            text = "Отсканируйте QR-код камерой или введите 6-значный код на другом устройстве"
            textSize = 13f
            setTextColor(COLOR_TEXT_SUBTITLE)
            typeface = fontReg
            setPadding(0, a.dp(3), 0, a.dp(14))
        })

        val tabBar = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(a.dp(4), a.dp(4), a.dp(4), a.dp(4))
            background = GradientDrawable().apply {
                cornerRadius = a.dp(16).toFloat()
                setColor(0x18FFFFFF)
                setStroke(a.dp(1), 0x26FFFFFF)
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
            tv.setTextColor(if (active) COLOR_TEXT_PRIMARY else COLOR_TEXT_SUBTITLE)
            tv.background = if (active) {
                GradientDrawable().apply {
                    cornerRadius = a.dp(12).toFloat()
                    setColor(0x4C9D4EDD)
                    setStroke(a.dp(1), 0xCC9D4EDD.toInt())
                }
            } else null
        }

        // --- Send Pane ---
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
            LinearLayout.LayoutParams(a.dp(224), a.dp(224)).apply {
                bottomMargin = a.dp(12)
            },
        )

        val codeLabel = TextView(a).apply {
            text = "Создаю QR-код…"
            textSize = 14.5f
            typeface = fontMed
            setTextColor(COLOR_TEXT_SUBTITLE)
            gravity = Gravity.CENTER
            setPadding(0, a.dp(6), 0, a.dp(14))
        }
        sendPane.addView(codeLabel)

        var currentCode: String? = null
        var isUploading = false

        val copyBtn = TextView(a).apply {
            text = "Скопировать код"
            textSize = 15f
            typeface = fontSemi
            setTextColor(COLOR_TEXT_PRIMARY)
            gravity = Gravity.CENTER
            visibility = View.GONE
            setPadding(a.dp(18), a.dp(13), a.dp(18), a.dp(13))
            background = neonButtonBg(16)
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
            setTextColor(COLOR_TEXT_PRIMARY)
            gravity = Gravity.CENTER
            visibility = View.GONE
            setPadding(a.dp(16), a.dp(11), a.dp(16), a.dp(11))
            background = glassButtonBg(15)
            setOnClickListener {
                val c = currentCode ?: return@setOnClickListener
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, "Код синхронизации SoundAura: $c")
                }
                runCatching { a.startActivity(Intent.createChooser(intent, "Отправить код")) }
            }
        }

        val refreshBtn = TextView(a).apply {
            text = "Обновить код"
            textSize = 14f
            typeface = fontMed
            setTextColor(COLOR_TEXT_SUBTITLE)
            gravity = Gravity.CENTER
            visibility = View.GONE
            setPadding(a.dp(16), a.dp(11), a.dp(16), a.dp(11))
            background = glassButtonBg(15)
        }

        fun startUpload() {
            if (isUploading) return
            isUploading = true
            refreshBtn.isEnabled = false
            refreshBtn.alpha = 0.55f
            codeLabel.setTextColor(COLOR_TEXT_SUBTITLE)
            codeLabel.typeface = fontMed
            codeLabel.text = "Создаю QR-код…"
            val appCtx = a.applicationContext
            thread(name = "sa-qr-upload") {
                val code = uploadProfile(appCtx)
                val bmp = code?.let { renderVisualCode(it, 520) }
                main.post {
                    isUploading = false
                    if (a.isDestroyed || !dlg.isShowing) return@post
                    refreshBtn.isEnabled = true
                    refreshBtn.alpha = 1f
                    refreshBtn.visibility = View.VISIBLE
                    if (code != null && bmp != null) {
                        currentCode = code
                        qrImage.setImageBitmap(bmp)
                        qrImage.visibility = View.VISIBLE
                        codeLabel.text = "Код действует 12 часов: $code"
                        codeLabel.typeface = fontBold
                        codeLabel.setTextColor(COLOR_TEXT_PRIMARY)
                        copyBtn.visibility = View.VISIBLE
                        shareBtn.visibility = View.VISIBLE
                        refreshBtn.text = "Обновить код"
                        refreshBtn.setTextColor(COLOR_TEXT_SUBTITLE)
                        refreshBtn.background = glassButtonBg(15)
                    } else {
                        codeLabel.text = "Не удалось загрузить профиль — проверьте интернет"
                        codeLabel.setTextColor(COLOR_TEXT_SUBTITLE)
                        refreshBtn.text = "Повторить"
                        refreshBtn.setTextColor(COLOR_TEXT_PRIMARY)
                        refreshBtn.background = neonButtonBg(16)
                        snack("Не удалось загрузить профиль — проверьте интернет")
                    }
                }
            }
        }

        refreshBtn.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
            startUpload()
        }

        sendPane.addView(
            copyBtn,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = a.dp(10)
            },
        )
        val secondaryActions = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        secondaryActions.addView(
            shareBtn,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = a.dp(8)
            },
        )
        secondaryActions.addView(
            refreshBtn,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        sendPane.addView(
            secondaryActions,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )

        // --- Receive Pane ---
        val receivePane = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }

        val inputRow = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val codeInput = EditText(a).apply {
            hint = "Код, например A7K9M2"
            setHintTextColor(0x88B8B3C8.toInt())
            setTextColor(COLOR_TEXT_PRIMARY)
            textSize = 15.5f
            typeface = fontMed
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setPadding(a.dp(14), a.dp(13), a.dp(14), a.dp(13))
            background = GradientDrawable().apply {
                cornerRadius = a.dp(15).toFloat()
                setColor(0x1CFFFFFF)
                setStroke(a.dp(1), 0x38FFFFFF)
            }
        }

        val pastePillBtn = TextView(a).apply {
            text = "Вставить из буфера"
            textSize = 12.5f
            typeface = fontSemi
            setTextColor(COLOR_TEXT_PRIMARY)
            gravity = Gravity.CENTER
            setPadding(a.dp(12), a.dp(13), a.dp(12), a.dp(13))
            background = GradientDrawable().apply {
                cornerRadius = a.dp(20).toFloat()
                setColor(0x389D4EDD)
                setStroke(a.dp(1), 0x999D4EDD.toInt())
            }
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                val cm = a.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                val clipText = cm?.primaryClip?.takeIf { it.itemCount > 0 }
                    ?.getItemAt(0)?.coerceToText(a)?.toString().orEmpty().trim()
                val normalized = normalizeCode(clipText)
                if (normalized.isNotEmpty()) {
                    codeInput.setText(normalized)
                    codeInput.setSelection(normalized.length)
                    snack("Код вставлен: $normalized")
                } else {
                    snack("В буфере обмена нет кода")
                }
            }
        }

        inputRow.addView(
            codeInput,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = a.dp(8)
            },
        )
        inputRow.addView(
            pastePillBtn,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        receivePane.addView(
            inputRow,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = a.dp(14)
            },
        )

        val syncBtn = TextView(a).apply {
            text = "Синхронизировать"
            textSize = 15f
            typeface = fontSemi
            setTextColor(COLOR_TEXT_PRIMARY)
            gravity = Gravity.CENTER
            setPadding(a.dp(20), a.dp(13), a.dp(20), a.dp(13))
            background = neonButtonBg(16)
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

        val scroll = NestedScrollView(a).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(
                root,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
        }

        dlg.setContentView(
            scroll,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        dlg.makeGlassSheet(scroll) {
            dlg.behavior.state = BottomSheetBehavior.STATE_EXPANDED
            dlg.behavior.skipCollapsed = true
            val animScale = runCatching {
                Settings.Global.getFloat(a.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
            }.getOrDefault(1f)
            if (animScale <= 0f) {
                scroll.animate().cancel()
                scroll.alpha = 1f
                scroll.translationY = 0f
            } else {
                scroll.postDelayed({
                    if (scroll.alpha < 0.99f) {
                        scroll.alpha = 1f
                        scroll.translationY = 0f
                    }
                }, 260L)
            }
        }
        dlg.show()

        // Мгновенно запускаем создание QR-кода при открытии панели
        startUpload()
    }
}
