package com.zagruzchik.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * «Что играет рядом?» — распознавание музыки вокруг (Shazam-стиль).
 * Записывает 6 секунд 16 kHz mono PCM в память, нормализует уровень сигнала,
 * сначала распознаёт через встроенный Shazam v3 фингерпринтинг ([ShazamSignature]),
 * а при отсутствии совпадения пробует AudD API и при неудаче мягко предлагает
 * перейти к голосовому поиску / напеванию строчки.
 */
object MusicRecognizer {
    const val REQ_RECORD_AUDIO = 4411
    private const val SAMPLE_RATE = 16_000
    private const val RECORD_SECONDS = 6
    private const val AUDD_ENDPOINT = "https://api.audd.io/"
    private const val TIMEOUT_MS = 12_000

    private val main by lazy { Handler(Looper.getMainLooper()) }

    /**
     * Нормализует 16-bit little-endian PCM для оптимальной амплитуды Shazam/AudD.
     * Если пиковый уровень в диапазоне 150..22000 (тихий звук с колонок/в комнате),
     * масштабирует все сэмплы с коэффициентом `(24000.0 / maxAbs).coerceAtMost(14.0)`.
     * Чистая функция без зависимостей от Android — легко тестируется на JVM.
     */
    internal fun normalizePcm16(pcm: ByteArray): ByteArray {
        if (pcm.size < 2) return pcm
        var maxAbs = 0
        var i = 0
        while (i + 1 < pcm.size) {
            val lo = pcm[i].toInt() and 0xFF
            val hi = pcm[i + 1].toInt()
            val sample = (hi shl 8) or lo
            val amp = abs(sample)
            if (amp > maxAbs) maxAbs = amp
            i += 2
        }
        if (maxAbs !in 150..22000) return pcm

        val gain = (24000.0 / maxAbs).coerceAtMost(14.0)
        val out = ByteArray(pcm.size)
        var j = 0
        while (j + 1 < pcm.size) {
            val lo = pcm[j].toInt() and 0xFF
            val hi = pcm[j + 1].toInt()
            val sample = (hi shl 8) or lo
            val scaled = (sample * gain).roundToInt().coerceIn(-32768, 32767)
            out[j] = (scaled and 0xFF).toByte()
            out[j + 1] = ((scaled shr 8) and 0xFF).toByte()
            j += 2
        }
        if (pcm.size % 2 == 1) {
            out[pcm.size - 1] = pcm[pcm.size - 1]
        }
        return out
    }

    /**
     * Кодирует сырые 16-bit mono PCM-байты в стандартный WAV-контейнер (44-байтовый RIFF/WAVE заголовок).
     * Чистая функция без зависимостей от Android — легко тестируется на JVM.
     */
    internal fun encodeWav(pcm: ByteArray, sampleRate: Int = SAMPLE_RATE): ByteArray {
        val channels = 1
        val bitsPerSample = 16
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = channels * bitsPerSample / 8
        val dataSize = pcm.size
        val chunkSize = 36 + dataSize

        val out = ByteArray(44 + dataSize)
        // "RIFF"
        out[0] = 'R'.code.toByte()
        out[1] = 'I'.code.toByte()
        out[2] = 'F'.code.toByte()
        out[3] = 'F'.code.toByte()
        writeIntLE(out, 4, chunkSize)
        // "WAVE"
        out[8] = 'W'.code.toByte()
        out[9] = 'A'.code.toByte()
        out[10] = 'V'.code.toByte()
        out[11] = 'E'.code.toByte()
        // "fmt "
        out[12] = 'f'.code.toByte()
        out[13] = 'm'.code.toByte()
        out[14] = 't'.code.toByte()
        out[15] = ' '.code.toByte()
        writeIntLE(out, 16, 16) // PCM fmt chunk length
        writeShortLE(out, 20, 1) // AudioFormat = 1 (PCM)
        writeShortLE(out, 22, channels)
        writeIntLE(out, 24, sampleRate)
        writeIntLE(out, 28, byteRate)
        writeShortLE(out, 32, blockAlign)
        writeShortLE(out, 34, bitsPerSample)
        // "data"
        out[36] = 'd'.code.toByte()
        out[37] = 'a'.code.toByte()
        out[38] = 't'.code.toByte()
        out[39] = 'a'.code.toByte()
        writeIntLE(out, 40, dataSize)
        System.arraycopy(pcm, 0, out, 44, dataSize)
        return out
    }

    private fun writeIntLE(buf: ByteArray, offset: Int, v: Int) {
        buf[offset] = (v and 0xFF).toByte()
        buf[offset + 1] = ((v ushr 8) and 0xFF).toByte()
        buf[offset + 2] = ((v ushr 16) and 0xFF).toByte()
        buf[offset + 3] = ((v ushr 24) and 0xFF).toByte()
    }

    private fun writeShortLE(buf: ByteArray, offset: Int, v: Int) {
        buf[offset] = (v and 0xFF).toByte()
        buf[offset + 1] = ((v ushr 8) and 0xFF).toByte()
    }

    /**
     * Разбирает JSON-ответ AudD API в [Track].
     * Извлекает `result.title`, `result.artist` и обложку из `deezer.album.cover_xl`
     * (с запасом на `cover_big`/`cover_medium`) или `apple_music.artwork.url`.
     */
    internal fun parseRecognitionJson(raw: String): Track? {
        if (raw.isBlank()) return null
        return runCatching {
            val root = JSONObject(raw)
            val status = root.optString("status", "")
            if (status.isNotEmpty() && !status.equals("success", ignoreCase = true)) return null
            val res = root.optJSONObject("result") ?: return null
            val title = res.optString("title", "").trim()
            val artist = res.optString("artist", "").trim()
            if (title.isEmpty()) return null

            val deezer = res.optJSONObject("deezer")
            val dzAlbum = deezer?.optJSONObject("album")
            val apple = res.optJSONObject("apple_music")
            val appleArt = apple?.optJSONObject("artwork")

            val cover = listOf(
                dzAlbum?.optString("cover_xl", ""),
                dzAlbum?.optString("cover_big", ""),
                dzAlbum?.optString("cover_medium", ""),
                appleArt?.optString("url", "")
                    ?.takeIf { it.isNotBlank() }
                    ?.replace("{w}", "600")
                    ?.replace("{h}", "600"),
            ).firstOrNull { !it.isNullOrBlank() }?.trim()

            val durationSec = when {
                deezer != null && deezer.optInt("duration", 0) > 0 -> deezer.optInt("duration")
                apple != null && apple.optLong("durationInMillis", 0L) > 0L ->
                    (apple.optLong("durationInMillis") / 1000L).toInt()
                else -> 0
            }

            val url = res.optString("song_link", "").trim().takeIf { it.isNotEmpty() }
                ?: deezer?.optString("link", "")?.trim()?.takeIf { it.isNotEmpty() }
                ?: apple?.optString("url", "")?.trim()?.takeIf { it.isNotEmpty() }

            Track(
                title = title,
                artist = artist.ifEmpty { "Неизвестный исполнитель" },
                durationSec = durationSec,
                cover = cover,
                url = url,
            )
        }.getOrNull()
    }

    internal fun isRateLimitedJson(raw: String): Boolean {
        if (raw.isBlank()) return false
        return runCatching {
            val root = JSONObject(raw)
            if (!root.optString("status", "").equals("error", ignoreCase = true)) return false
            val err = root.optJSONObject("error") ?: return false
            val code = err.optInt("error_code", 0)
            val msg = err.optString("error_message", "").lowercase()
            code == 900 || code == 901 || msg.contains("limit") || msg.contains("quota")
        }.getOrDefault(false)
    }

    private fun hasRecordPermission(a: Activity): Boolean =
        ContextCompat.checkSelfPermission(a, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /**
     * Открывает стеклянную панель распознавания музыки вокруг.
     * Всегда открывает лист: если разрешение `RECORD_AUDIO` не выдано —
     * показывает дружелюбное объяснение, кнопку запроса микрофона и голосовой поиск.
     */
    fun showSheet(
        a: Activity,
        onFound: (Track) -> Unit,
        onFallbackVoice: () -> Unit,
        snack: (String) -> Unit,
    ) {
        if (a.isFinishing || a.isDestroyed) return

        val dlg = BottomSheetDialog(a)
        val cancelled = AtomicBoolean(false)
        val onSurface = Ui.TEXT
        val muted = Ui.MUTED
        val fontBold = ResourcesCompat.getFont(a, R.font.onest_bold)
        val fontSemi = ResourcesCompat.getFont(a, R.font.onest_semibold)
        val fontMed = ResourcesCompat.getFont(a, R.font.onest_medium)
        val fontReg = ResourcesCompat.getFont(a, R.font.onest_regular)

        val root = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(a.dp(20), 0, a.dp(20), a.dp(26))
        }
        root.addView(glassDragHandle(a))

        val header = TextView(a).apply {
            text = "Что играет рядом?"
            textSize = 21f
            setTextColor(onSurface)
            typeface = fontSemi
            gravity = Gravity.CENTER
            setPadding(0, a.dp(2), 0, a.dp(4))
        }
        root.addView(header)

        val statusView = TextView(a).apply {
            text = "Слушаю (Shazam)... ($RECORD_SECONDS с)"
            textSize = 14f
            setTextColor(muted)
            typeface = fontReg
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, a.dp(14))
        }
        root.addView(statusView)

        val radar = RadarPulseView(a).apply {
            layoutParams = LinearLayout.LayoutParams(a.dp(188), a.dp(188)).apply {
                topMargin = a.dp(4)
                bottomMargin = a.dp(16)
            }
        }
        root.addView(radar)

        // Контейнер результата (карточка найденного трека, запрос микрофона или кнопки фолбэка)
        val resultBox = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            visibility = View.GONE
        }
        root.addView(
            resultBox,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )

        fun makePrimaryButton(label: String, onClick: () -> Unit): TextView = TextView(a).apply {
            text = label
            textSize = 15.5f
            typeface = fontSemi
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(a.dp(20), a.dp(14), a.dp(20), a.dp(14))
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(AuraDesign.accent(a), AuraDesign.accent2(a)),
            ).apply {
                cornerRadius = a.dp(22).toFloat()
            }
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                onClick()
            }
        }

        fun makeSecondaryButton(label: String, onClick: () -> Unit): TextView = TextView(a).apply {
            text = label
            textSize = 14.5f
            typeface = fontMed
            setTextColor(onSurface)
            gravity = Gravity.CENTER
            setPadding(a.dp(18), a.dp(13), a.dp(18), a.dp(13))
            background = GradientDrawable().apply {
                cornerRadius = a.dp(22).toFloat()
                setColor(0x1AFFFFFF)
                setStroke(a.dp(1).coerceAtLeast(1), 0x33FFFFFF)
            }
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                onClick()
            }
        }

        fun launchFallbackVoice() {
            dlg.dismiss()
            val decor = a.window?.decorView
            if (decor != null) {
                decor.postDelayed({
                    if (!a.isFinishing && !a.isDestroyed) onFallbackVoice()
                }, 140L)
            } else if (!a.isFinishing && !a.isDestroyed) {
                onFallbackVoice()
            }
        }

        lateinit var startListening: () -> Unit

        fun showPermissionNeededState() {
            radar.visibility = View.VISIBLE
            radar.setActive(false)
            radar.level = 0f
            statusView.text = "Чтобы распознавать музыку вокруг, нужен доступ к микрофону"
            resultBox.removeAllViews()
            resultBox.visibility = View.VISIBLE

            resultBox.addView(
                makePrimaryButton("Разрешить микрофон") {
                    if (hasRecordPermission(a)) {
                        startListening()
                    } else {
                        dlg.dismiss()
                        ActivityCompat.requestPermissions(
                            a,
                            arrayOf(Manifest.permission.RECORD_AUDIO),
                            REQ_RECORD_AUDIO,
                        )
                        snack("Разрешите доступ к микрофону и откройте распознавание ещё раз")
                    }
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = a.dp(10)
                },
            )

            resultBox.addView(
                makeSecondaryButton("Найти голосом / по строчке") {
                    launchFallbackVoice()
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
        }

        fun showFoundState(track: Track) {
            radar.setActive(false)
            radar.visibility = View.GONE
            statusView.text = "Трек распознан"
            resultBox.removeAllViews()
            resultBox.visibility = View.VISIBLE

            val card = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(a.dp(12), a.dp(12), a.dp(16), a.dp(12))
                background = GradientDrawable().apply {
                    cornerRadius = a.dp(Ui.RADIUS_L).toFloat()
                    setColor(AuraDesign.SURFACE_GLASS)
                    setStroke(a.dp(1).coerceAtLeast(1), androidx.core.graphics.ColorUtils.setAlphaComponent(AuraDesign.accent(a), 0x40))
                }
            }

            // Светящийся неоновый magenta-violet радиальный ореол за обложкой распознанного трека
            val coverHalo = FrameLayout(a).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    gradientType = GradientDrawable.RADIAL_GRADIENT
                    gradientRadius = a.dp(44).toFloat()
                    colors = intArrayOf(
                        androidx.core.graphics.ColorUtils.setAlphaComponent(AuraDesign.accent(a), 0x66),
                        androidx.core.graphics.ColorUtils.setAlphaComponent(AuraDesign.accent2(a), 0x33),
                        Color.TRANSPARENT,
                    )
                }
            }
            val coverView = ImageView(a).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = GradientDrawable().apply {
                    cornerRadius = a.dp(Ui.RADIUS_M).toFloat()
                    setColor(androidx.core.graphics.ColorUtils.setAlphaComponent(AuraDesign.accent(a), 0x28))
                }
                clipToOutline = true
                outlineProvider = object : android.view.ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: android.graphics.Outline) {
                        outline.setRoundRect(0, 0, view.width, view.height, a.dp(14).toFloat())
                    }
                }
            }
            coverHalo.addView(
                coverView,
                FrameLayout.LayoutParams(a.dp(64), a.dp(64), Gravity.CENTER),
            )
            card.addView(coverHalo, LinearLayout.LayoutParams(a.dp(86), a.dp(86)))
            track.cover?.let { url ->
                Images.load(url) { bmp ->
                    if (!a.isDestroyed && dlg.isShowing) coverView.setImageBitmap(bmp)
                }
            }

            val textCol = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(a.dp(10), 0, 0, 0)
            }
            textCol.addView(TextView(a).apply {
                text = track.title
                textSize = 16.5f
                typeface = fontBold
                setTextColor(onSurface)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            })
            textCol.addView(TextView(a).apply {
                text = track.artist
                textSize = 13.5f
                typeface = fontReg
                setTextColor(muted)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, a.dp(3), 0, 0)
            })
            card.addView(textCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            resultBox.addView(
                card,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = a.dp(16)
                },
            )

            resultBox.addView(
                makePrimaryButton("▶ Слушать") {
                    dlg.dismiss()
                    onFound(track)
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = a.dp(10)
                },
            )

            resultBox.addView(
                makeSecondaryButton("Распознать ещё раз") { startListening() },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
        }

        fun showNotFoundState(reason: String) {
            radar.setActive(false)
            statusView.text = reason
            resultBox.removeAllViews()
            resultBox.visibility = View.VISIBLE

            resultBox.addView(
                makePrimaryButton("Напеть / сказать строчку") {
                    launchFallbackVoice()
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = a.dp(10)
                },
            )

            resultBox.addView(
                makeSecondaryButton("Попробовать ещё раз") { startListening() },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
        }

        startListening = {
            if (!hasRecordPermission(a)) {
                showPermissionNeededState()
            } else {
                cancelled.set(false)
                radar.visibility = View.VISIBLE
                radar.setActive(true)
                radar.level = 0f
                resultBox.visibility = View.GONE
                statusView.text = "Слушаю (Shazam)... ($RECORD_SECONDS с)"

                thread(name = "sa-recognizer") {
                    val pcm = recordPcm(
                        durationSec = RECORD_SECONDS,
                        cancelled = cancelled,
                        onProgress = { remainingSec, amp ->
                            radar.level = amp
                            main.post {
                                if (!cancelled.get() && !a.isDestroyed && dlg.isShowing) {
                                    statusView.text = if (remainingSec > 0) {
                                        "Слушаю (Shazam)... ($remainingSec с)"
                                    } else {
                                        "Ищу совпадение…"
                                    }
                                }
                            }
                        },
                    )
                    if (cancelled.get()) return@thread
                    if (pcm == null || pcm.isEmpty()) {
                        main.post {
                            if (!cancelled.get() && !a.isDestroyed && dlg.isShowing) {
                                showNotFoundState("Микрофон сейчас занят другим приложением")
                            }
                        }
                        return@thread
                    }

                    main.post {
                        if (!cancelled.get() && !a.isDestroyed && dlg.isShowing) {
                            radar.level = 0.25f
                            statusView.text = "Ищу совпадение…"
                        }
                    }

                    val normalized = normalizePcm16(pcm)

                    // 1. Primary engine: native pure-Kotlin Shazam v3 fingerprinting (unlimited & free)
                    val shazamTrack = runCatching { ShazamSignature.recognize(normalized) }.getOrNull()
                    if (cancelled.get()) return@thread
                    if (shazamTrack != null) {
                        main.post {
                            if (!cancelled.get() && !a.isDestroyed && dlg.isShowing) {
                                showFoundState(shazamTrack)
                            }
                        }
                        return@thread
                    }

                    // 2. Fallback: AudD API
                    val wav = encodeWav(normalized, SAMPLE_RATE)
                    val raw = runCatching { uploadToAudd(wav) }.getOrNull()
                    if (cancelled.get()) return@thread

                    val track = raw?.let { parseRecognitionJson(it) }
                    val limited = raw != null && isRateLimitedJson(raw)
                    main.post {
                        if (cancelled.get() || a.isDestroyed || !dlg.isShowing) return@post
                        when {
                            track != null -> showFoundState(track)
                            limited -> showNotFoundState("Сервис распознавания временно перегружен")
                            raw == null -> showNotFoundState("Не удалось связаться с сервером распознавания")
                            else -> showNotFoundState("Не удалось узнать трек — попробуйте спеть строчку")
                        }
                    }
                }
            }
        }

        dlg.setOnDismissListener {
            cancelled.set(true)
            radar.setActive(false)
        }
        dlg.setContentView(root)
        dlg.makeGlassSheet(root) {
            dlg.behavior.state = BottomSheetBehavior.STATE_EXPANDED
            dlg.behavior.skipCollapsed = true
        }
        dlg.show()

        if (hasRecordPermission(a)) {
            startListening()
        } else {
            showPermissionNeededState()
        }
    }

    private fun createAudioRecord(bufSize: Int): AudioRecord? {
        val sources = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            intArrayOf(
                MediaRecorder.AudioSource.MIC,
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                MediaRecorder.AudioSource.UNPROCESSED,
            )
        } else {
            intArrayOf(
                MediaRecorder.AudioSource.MIC,
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
            )
        }
        for (src in sources) {
            val rec = runCatching {
                AudioRecord(
                    src,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufSize,
                )
            }.getOrNull()
            if (rec != null) {
                if (rec.state == AudioRecord.STATE_INITIALIZED) return rec
                runCatching { rec.release() }
            }
        }
        return null
    }

    private fun recordPcm(
        durationSec: Int,
        cancelled: AtomicBoolean,
        onProgress: (remainingSec: Int, level: Float) -> Unit,
    ): ByteArray? {
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuf <= 0) return null
        val bufSize = maxOf(minBuf * 2, SAMPLE_RATE / 2)
        val recorder = createAudioRecord(bufSize) ?: return null

        val targetBytes = SAMPLE_RATE * 2 * durationSec
        val out = ByteArrayOutputStream(targetBytes)
        val chunk = ByteArray(min(bufSize, 3200))
        val startedAt = SystemClock.elapsedRealtime()
        var lastShownSec = durationSec

        return try {
            recorder.startRecording()
            while (!cancelled.get() && out.size() < targetBytes) {
                val read = recorder.read(chunk, 0, min(chunk.size, targetBytes - out.size()))
                if (read > 0) {
                    out.write(chunk, 0, read)
                    val amp = computeRmsLevel(chunk, read)
                    val elapsedSec = ((SystemClock.elapsedRealtime() - startedAt) / 1000L).toInt()
                    val remaining = (durationSec - elapsedSec).coerceIn(0, durationSec)
                    if (remaining != lastShownSec) {
                        lastShownSec = remaining
                        onProgress(remaining, amp)
                    } else {
                        onProgress(lastShownSec, amp)
                    }
                } else if (read < 0) {
                    break
                }
            }
            if (cancelled.get()) null else out.toByteArray()
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { recorder.stop() }
            runCatching { recorder.release() }
        }
    }

    private fun computeRmsLevel(pcm: ByteArray, length: Int): Float {
        if (length < 2) return 0f
        var sumSq = 0.0
        val samples = length / 2
        var i = 0
        while (i + 1 < length) {
            val lo = pcm[i].toInt() and 0xFF
            val hi = pcm[i + 1].toInt()
            val sample = (hi shl 8) or lo
            val norm = sample / 32768.0
            sumSq += norm * norm
            i += 2
        }
        val rms = sqrt(sumSq / samples.coerceAtLeast(1))
        return (rms * 3.5).toFloat().coerceIn(0f, 1f)
    }

    private fun uploadToAudd(wav: ByteArray): String? {
        val boundary = "----SoundAuraBoundary${System.currentTimeMillis()}"
        val conn = (URL(AUDD_ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            doOutput = true
            doInput = true
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            setRequestProperty("User-Agent", "SoundAura")
        }
        return try {
            DataOutputStream(conn.outputStream).use { dos ->
                writeFormField(dos, boundary, "api_token", "test")
                writeFormField(dos, boundary, "return", "apple_music,deezer")
                dos.writeBytes("--$boundary\r\n")
                dos.writeBytes("Content-Disposition: form-data; name=\"file\"; filename=\"sample.wav\"\r\n")
                dos.writeBytes("Content-Type: audio/wav\r\n\r\n")
                dos.write(wav)
                dos.writeBytes("\r\n--$boundary--\r\n")
                dos.flush()
            }
            val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
            stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun writeFormField(dos: DataOutputStream, boundary: String, name: String, value: String) {
        dos.writeBytes("--$boundary\r\n")
        dos.writeBytes("Content-Disposition: form-data; name=\"$name\"\r\n\r\n")
        dos.writeBytes("$value\r\n")
    }

    /**
     * VSync-радар с пульсирующими концентрическими кольцами (только `postOnAnimation`, без `ObjectAnimator`).
     */
    private class RadarPulseView(ctx: Context) : View(ctx) {
        @Volatile var level: Float = 0f
        private var active = false
        private var startMs = 0L
        private var smoothLevel = 0f

        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = ctx.dp(2).toFloat()
        }
        private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = ctx.dp(2).toFloat()
        }

        private val frameTicker = object : Runnable {
            override fun run() {
                if (!active || !isAttachedToWindow) return
                smoothLevel += (level - smoothLevel) * 0.18f
                invalidate()
                postOnAnimation(this)
            }
        }

        fun setActive(on: Boolean) {
            if (active == on) return
            active = on
            removeCallbacks(frameTicker)
            if (on) {
                startMs = SystemClock.uptimeMillis()
                if (isAttachedToWindow) postOnAnimation(frameTicker)
            }
            invalidate()
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if (active) {
                removeCallbacks(frameTicker)
                postOnAnimation(frameTicker)
            }
        }

        override fun onDetachedFromWindow() {
            removeCallbacks(frameTicker)
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width * 0.5f
            val cy = height * 0.5f
            val maxR = min(width, height) * 0.47f
            val baseCoreR = maxR * 0.30f
            val t = ((SystemClock.uptimeMillis() - startMs) % 2400L) / 2400f

            // 3 концентрических пульсирующих кольца
            val ringCount = 3
            for (i in 0 until ringCount) {
                val phase = (t + i.toFloat() / ringCount) % 1f
                val r = baseCoreR + (maxR - baseCoreR) * phase
                val alpha = ((1f - phase) * (if (active) 0.72f else 0.25f) * 255).toInt().coerceIn(0, 255)
                ringPaint.color = if (i % 2 == 0) {
                    (alpha shl 24) or (Aura.VIOLET and 0x00FFFFFF)
                } else {
                    (alpha shl 24) or (Aura.PINK and 0x00FFFFFF)
                }
                ringPaint.strokeWidth = context.dp(2).toFloat() * (1.25f - phase * 0.6f)
                canvas.drawCircle(cx, cy, r, ringPaint)
            }

            // Светящееся ядро, реагирующее на громкость звука вокруг
            val coreR = baseCoreR * (1f + smoothLevel * 0.18f)
            corePaint.shader = RadialGradient(
                cx, cy, coreR,
                intArrayOf(Aura.PINK, Aura.VIOLET, 0xCC2A1B4E.toInt()),
                floatArrayOf(0f, 0.65f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(cx, cy, coreR, corePaint)

            // Минималистичная иконка звуковой волны в центре
            val barSpacing = context.dp(5).toFloat()
            val heights = floatArrayOf(0.32f, 0.62f, 0.92f, 0.58f, 0.32f)
            val maxBarHalf = coreR * 0.44f
            for (idx in heights.indices) {
                val x = cx + (idx - 2) * barSpacing
                val pulse = if (active) 0.75f + 0.35f * abs(kotlin.math.sin((t * 6.283f + idx * 0.9f).toDouble())).toFloat() else 0.7f
                val half = maxBarHalf * heights[idx] * pulse * (0.85f + smoothLevel * 0.3f)
                canvas.drawLine(x, cy - half, x, cy + half, iconPaint)
            }
        }
    }
}
