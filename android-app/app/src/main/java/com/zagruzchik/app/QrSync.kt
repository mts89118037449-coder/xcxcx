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
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import kotlin.concurrent.thread

/**
 * Мгновенная синхронизация профиля SoundAura между устройствами
 * по короткому коду и визуальной карточке (через временное хранилище dpaste.com на 24 часа).
 */
object QrSync {
    private const val DPASTE_API = "https://dpaste.com/api/v2/"
    private const val TIMEOUT_MS = 15_000
    private val main by lazy { Handler(Looper.getMainLooper()) }

    /**
     * Очищает введённый код или ссылку dpaste от префиксов, пробелов и расширений.
     * Примеры:
     * - `"https://dpaste.com/ABC1234.txt"` -> `"ABC1234"`
     * - `"SA-AB C1 23"` -> `"ABC123"`
     * - `"  soundaura://sync/XyZ987  "` -> `"XyZ987"`
     */
    internal fun normalizeCode(raw: String): String {
        var s = raw.trim()
        if (s.isEmpty()) return ""
        if (s.contains("://") || s.contains("dpaste.com/")) {
            s = s.substringBefore('?').substringBefore('#').trimEnd('/')
            s = s.substringAfterLast('/')
        }
        if (s.endsWith(".txt", ignoreCase = true)) {
            s = s.dropLast(4)
        }
        s = s.replace(Regex("^(?i)sa[-:\\s·]+"), "")
        return s.filter { it.isLetterOrDigit() }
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

        val displayCode = clean.chunked(4).joinToString(" ")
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
     * Экспортирует профиль через [ProfileBackup.export] и загружает на dpaste.com на 1 день.
     * Возвращает короткий код (например, `ABC1234`) или `null` при ошибке сети.
     */
    fun uploadProfile(ctx: Context): String? {
        val json = runCatching { ProfileBackup.export(ctx) }.getOrNull() ?: return null
        val body = "content=" + URLEncoder.encode(json, "UTF-8") + "&expiry_days=1"
        val conn = (URL(DPASTE_API).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            doOutput = true
            doInput = true
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
            setRequestProperty("User-Agent", "SoundAura")
        }
        return try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body) }
            if (conn.responseCode !in 200..299) return null
            val location = conn.getHeaderField("Location")
            val responseText = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }.trim()
            val candidate = responseText.ifEmpty { location.orEmpty() }
            normalizeCode(candidate).takeIf { it.isNotEmpty() }
        } catch (_: Throwable) {
            null
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Скачивает профиль по короткому коду с `https://dpaste.com/<code>.txt`
     * и восстанавливает его через [ProfileBackup.restore].
     */
    fun downloadProfile(ctx: Context, code: String): Boolean {
        val id = normalizeCode(code)
        if (id.isEmpty()) return false
        val conn = (URL("https://dpaste.com/$id.txt").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            setRequestProperty("User-Agent", "SoundAura")
        }
        return try {
            if (conn.responseCode !in 200..299) return false
            val bytes = conn.inputStream.use { it.readBytes() }
            if (bytes.isEmpty()) return false
            ProfileBackup.restore(ctx, bytes.inputStream())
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
            text = "Нажмите, чтобы создать одноразовый код на 24 часа"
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
            codeLabel.text = "Загружаю копию профиля…"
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
                        codeLabel.text = "Код действует 24 часа: $code"
                        codeLabel.typeface = fontBold
                        codeLabel.setTextColor(Color.WHITE)
                        generateBtn.visibility = View.GONE
                        copyBtn.visibility = View.VISIBLE
                        shareBtn.visibility = View.VISIBLE
                    } else {
                        codeLabel.text = "Не удалось создать код — проверьте интернет"
                        snack("Ошибка загрузки профиля")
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
            hint = "Введите код, например ABC1234"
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
                snack("Введите корректный код синхронизации")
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
                        snack("Профиль синхронизирован")
                        dlg.dismiss()
                    } else {
                        snack("Код не найден или устарел")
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
