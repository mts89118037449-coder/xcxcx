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
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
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
import org.json.JSONObject
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.max

object QrSync {
    // ISO 18004 QR Version 3, Error Correction Level L
    private const val QR_SIZE = 29
    private const val QR_DATA_CODEWORDS = 55
    private const val QR_EC_CODEWORDS = 15
    private const val QR_MAX_BYTE_PAYLOAD = 53
    // Precomputed 15-bit BCH Format Info for EC Level L (01) + Mask 0 (000) XOR 0x5412
    private const val QR_FORMAT_L_MASK0 = 0x77C4

    // Палитра (акценты берутся динамически из обложки через AuraDesign)
    private const val COLOR_TEXT_PRIMARY = Ui.TEXT
    private const val COLOR_TEXT_SUBTITLE = Ui.MUTED

    private val main by lazy { Handler(Looper.getMainLooper()) }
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

    internal fun renderVisualCode(code: String, sizePx: Int = 480): Bitmap {
        require(ProfileLink.valid(code))
        val matrix = encodeQrMatrix(code)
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

        return bmp
    }

    private fun wifi(ctx: Context): Pair<android.net.Network, java.net.Inet4Address> {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        for (network in cm.allNetworks) {
            if (cm.getNetworkCapabilities(network)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) != true) continue
            val ip = cm.getLinkProperties(network)?.linkAddresses?.map { it.address }
                ?.filterIsInstance<java.net.Inet4Address>()?.firstOrNull { it.isSiteLocalAddress } ?: continue
            return network to ip
        }
        error("Подключитесь к общей сети Wi-Fi с локальным IPv4 или используйте JSON")
    }

    fun showSheet(a: Activity, snack: (String) -> Unit, playlist: Library.Playlist? = null, onRestored: () -> Unit = {}) {
        val dlg = BottomSheetDialog(a)
        val fontBold = ResourcesCompat.getFont(a, R.font.onest_bold)
        val fontSemi = ResourcesCompat.getFont(a, R.font.onest_semibold)
        val fontMed = ResourcesCompat.getFont(a, R.font.onest_medium)
        val fontReg = ResourcesCompat.getFont(a, R.font.onest_regular)

        fun neonButtonBg(radiusDp: Int = 16) = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(AuraDesign.accent(a), AuraDesign.accent2(a)),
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
            text = playlist?.let { "Плейлист · ${it.name}" } ?: "Перенос по QR"
            textSize = 21f
            setTextColor(COLOR_TEXT_PRIMARY)
            typeface = fontSemi
        })
        root.addView(TextView(a).apply {
            text = "Оба телефона должны быть в одной сети Wi-Fi и с версией 11.0 или новее. На втором телефоне выберите «Принять по коду» и откройте сканер. Доступ к профилю есть у каждого, кто видит код."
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
            text = if (playlist==null) "Отправить профиль" else "Отправить список"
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
                val acc = AuraDesign.accent(a)
                GradientDrawable().apply {
                    cornerRadius = a.dp(12).toFloat()
                    setColor(androidx.core.graphics.ColorUtils.setAlphaComponent(acc, 0x4C))
                    setStroke(a.dp(1), androidx.core.graphics.ColorUtils.setAlphaComponent(acc, 0xCC))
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
            text = "Нажмите «Создать QR» на исходном телефоне"
            textSize = 14.5f
            typeface = fontMed
            setTextColor(COLOR_TEXT_SUBTITLE)
            gravity = Gravity.CENTER
            setPadding(0, a.dp(6), 0, a.dp(14))
        }
        sendPane.addView(codeLabel)

        var currentCode: String? = null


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
                snack("Код скопирован")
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
                    putExtra(Intent.EXTRA_TEXT, c)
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

        var session: ProfileLink.Session? = null
        var generation = 0
        fun stopSending() {
            generation++
            session?.close()
            session = null
            currentCode = null
            listOf(qrImage, copyBtn, shareBtn).forEach { it.visibility = View.GONE }
            refreshBtn.isEnabled = true
            refreshBtn.text = "Создать QR"
            codeLabel.text = "Чтобы передать профиль, создайте новый QR"
        }

        refreshBtn.visibility = View.VISIBLE
        refreshBtn.text = "Создать QR"
        fun startUpload() {
            stopSending()
            val id = generation
            refreshBtn.isEnabled = false
            codeLabel.text = if(playlist==null) "Готовлю профиль…" else "Готовлю плейлист…"
            thread(name = "sa-profile") {
                val result = runCatching {
                    ProfileLink.serve(wifi(a).second, playlist?.let(ProfileBackup::playlistOnly) ?: ProfileBackup.export(a.applicationContext)) {
                        main.post {
                            if (id == generation && dlg.isShowing && !a.isDestroyed) {
                                stopSending()
                                codeLabel.text = "Копия получена и проверена. Подтвердите импорт на втором устройстве."
                            }
                        }
                    }
                }
                main.post {
                    if (id != generation || !dlg.isShowing || a.isDestroyed) {
                        result.getOrNull()?.close()
                        return@post
                    }
                    refreshBtn.isEnabled = true
                    result.onSuccess { active ->
                        session = active
                        currentCode = active.code
                        qrImage.setImageBitmap(renderVisualCode(active.code, 520))
                        listOf(qrImage, copyBtn, shareBtn).forEach { it.visibility = View.VISIBLE }
                        codeLabel.text = "Оставьте окно открытым. Код действует до 5 минут."
                        refreshBtn.text = "Обновить код"
                        main.postDelayed({ if (id == generation) stopSending() }, 300000)
                    }.onFailure {
                        codeLabel.text = if (it is IllegalStateException || it is IllegalArgumentException) it.message
                            else "Не удалось создать передачу. Используйте резервную копию JSON."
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
            hint = "Код SA2…"
            setHintTextColor(0x88B8B3C8.toInt())
            setTextColor(COLOR_TEXT_PRIMARY)
            textSize = 15.5f
            typeface = fontMed
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setPadding(a.dp(14), a.dp(13), a.dp(14), a.dp(13))
            background = GradientDrawable().apply {
                cornerRadius = a.dp(Ui.RADIUS_M).toFloat()
                setColor(0x1CFFFFFF)
                setStroke(a.dp(1), 0x38FFFFFF)
            }
        }.also { it.auraField() }

        val pastePillBtn = TextView(a).apply {
            text = "Вставить из буфера"
            textSize = 12.5f
            typeface = fontSemi
            setTextColor(COLOR_TEXT_PRIMARY)
            gravity = Gravity.CENTER
            setPadding(a.dp(12), a.dp(13), a.dp(12), a.dp(13))
            background = GradientDrawable().apply {
                val acc = AuraDesign.accent(a)
                cornerRadius = a.dp(Ui.RADIUS_L).toFloat()
                setColor(androidx.core.graphics.ColorUtils.setAlphaComponent(acc, 0x38))
                setStroke(a.dp(1), androidx.core.graphics.ColorUtils.setAlphaComponent(acc, 0x99))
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
                    snack("Код вставлен")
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

        val scanner = (a as? androidx.activity.ComponentActivity)?.activityResultRegistry?.register(
            "profile-" + java.util.UUID.randomUUID(), androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
        ) { result ->
            val code = result.data?.getStringExtra("profile")
            if (dlg.isShowing && code != null && ProfileLink.valid(code)) {
                codeInput.setText(code)
                syncBtn.performClick()
            }
        }
        dlg.setOnDismissListener { scanner?.unregister(); stopSending() }
        if (scanner != null) receivePane.addView(TextView(a).apply {
            text = "Сканировать QR камерой"
            typeface = fontSemi
            textSize = 16f
            setTextColor(COLOR_TEXT_PRIMARY)
            gravity = Gravity.CENTER
            setPadding(0,a.dp(15),0,a.dp(15))
            background = glassButtonBg()
            setOnClickListener { scanner.launch(Intent(a,ProfileScanner::class.java)) }
        },0,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin = a.dp(12) })
        syncBtn.setOnClickListener {
            val entered = normalizeCode(codeInput.text?.toString().orEmpty())
            if (!ProfileLink.valid(entered.uppercase())) {
                syncBtn.text = "Нужен новый код SA2 с исходного телефона"
                return@setOnClickListener
            }
            syncBtn.isEnabled = false
            syncBtn.alpha = 0.6f
            syncBtn.text = "Загружаю профиль…"
            val appCtx = a.applicationContext
            thread(name = "sa-qr-download") {
                val result = runCatching {
                    var preview = ""
                    val bytes = ProfileLink.receive(entered.uppercase(), wifi(appCtx).first.socketFactory.createSocket(),
                        validate = { preview = ProfileBackup.preview(it) }) { percent ->
                        main.post {
                            if (dlg.isShowing && !a.isDestroyed) syncBtn.text = "Получено · $percent%"
                        }
                    }
                    bytes to preview
                }
                main.post {
                    if (a.isDestroyed || !dlg.isShowing) return@post
                    syncBtn.isEnabled = true
                    syncBtn.alpha = 1f
                    syncBtn.text = "Получить профиль"
                    result.onSuccess { (bytes, summary) ->
                        com.google.android.material.dialog.MaterialAlertDialogBuilder(a)
                            .setTitle("Объединить медиатеки?")
                            .setMessage(summary + "\n\nВаши записи останутся. Настройки из копии заменят текущие. Перед импортом сохраним локальную копию.")
                            .setNegativeButton("Отмена",null)
                            .setPositiveButton("Объединить") { _,_ ->
                                syncBtn.isEnabled = false
                                syncBtn.text = "Сохраняю…"
                                dlg.setCancelable(false)
                                thread {
                                    val imported = runCatching { ProfileBackup.restore(appCtx,bytes.inputStream()) }
                                    main.post applyResult@{
                                        if (a.isDestroyed) return@applyResult
                                        dlg.setCancelable(true)
                                        syncBtn.isEnabled = true
                                        imported.onSuccess {
                                            dlg.dismiss()
                                            onRestored()
                                            snack(if (summary.startsWith("Плейлист ·")) "Плейлист перенесён" else "Новых лайков: ${it.added} · Настроек: ${it.settings}")
                                        }.onFailure { syncBtn.text = "Ошибка записи. Проверьте свободное место" }
                                    }
                                }
                            }.show()
                    }.onFailure {
                        syncBtn.text = when (it) {
                            is java.io.IOException -> "Проверьте Wi-Fi и окно отправителя. Повторить"
                            is java.security.GeneralSecurityException -> "Код неверный. Создайте новый QR"
                            is IllegalStateException -> it.message
                            else -> "Ошибка профиля. Попробуйте копию JSON"
                        }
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
            if (!send) stopSending()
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


    }
}
