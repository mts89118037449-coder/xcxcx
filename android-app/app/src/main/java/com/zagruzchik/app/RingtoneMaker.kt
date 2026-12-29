package com.zagruzchik.app

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings as AndroidSettings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.imageview.ShapeableImageView
import com.google.android.material.shape.ShapeAppearanceModel
import java.io.File
import java.util.Locale
import java.util.Random
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Студия рингтонов, будильников и уведомлений прямо в приложении:
 * интерактивная звуковая волна с перетаскиваемыми границами и окном выбора,
 * живое прослушивание фрагмента с реальным fade-in/fade-out, точная подстройка ±1 с и экспорт в MediaStore.
 */
object RingtoneMaker {

    enum class Kind(
        val chipLabel: String,
        val hintLabel: String,
        val genitive: String,
        val doneText: String,
        val rmType: Int,
        val folderName: String,
    ) {
        RINGTONE(
            chipLabel = "Звонок",
            hintLabel = "до 30 с",
            genitive = "мелодию звонка",
            doneText = "Установлено на звонок",
            rmType = RingtoneManager.TYPE_RINGTONE,
            folderName = "Ringtones",
        ),
        ALARM(
            chipLabel = "Будильник",
            hintLabel = "до 40 с",
            genitive = "мелодию будильника",
            doneText = "Установлено на будильник",
            rmType = RingtoneManager.TYPE_ALARM,
            folderName = "Alarms",
        ),
        NOTIFICATION(
            chipLabel = "Уведомление",
            hintLabel = "5–8 с",
            genitive = "звук уведомления",
            doneText = "Установлено на уведомление",
            rmType = RingtoneManager.TYPE_NOTIFICATION,
            folderName = "Notifications",
        );

        val dir: String
            get() = when (this) {
                RINGTONE -> Environment.DIRECTORY_RINGTONES ?: "Ringtones"
                ALARM -> Environment.DIRECTORY_ALARMS ?: "Alarms"
                NOTIFICATION -> Environment.DIRECTORY_NOTIFICATIONS ?: "Notifications"
            }
    }

    @Volatile private var busy = false

    internal fun safeName(t: Track): String =
        t.label.replace('—', '-').replace('–', '-')
            .filter { it.isLetterOrDigit() || it in " -_()" }
            .replace(Regex("\\s+"), " ")
            .take(52).trim().ifEmpty { "SoundAura_Tone" }

    internal fun formatSec(sec: Int): String {
        val s = sec.coerceAtLeast(0)
        return String.format(Locale.US, "%d:%02d", s / 60, s % 60)
    }

    internal fun defaultRange(totalSec: Int, currentPosSec: Int, kind: Kind): Pair<Int, Int> {
        val maxSec = totalSec.coerceAtLeast(10)
        val clipLen = when (kind) {
            Kind.NOTIFICATION -> 8
            Kind.ALARM -> 40
            Kind.RINGTONE -> 30
        }
        val start = if (currentPosSec in 1 until (maxSec - 4)) currentPosSec else 0
        val end = (start + clipLen).coerceAtMost(maxSec)
        val adjStart = if (end - start < 4) (end - 4).coerceAtLeast(0) else start
        return adjStart to end
    }

    fun show(
        a: Activity,
        t: Track,
        snack: (String) -> Unit,
        local: SavedFile? = null,
        directUrl: String? = null,
        currentPosSec: Int = 0,
        durationSec: Int = 0,
    ) {
        if (busy) {
            snack("Уже готовлю мелодию, подождите пару секунд…")
            return
        }
        val appCtx = a.applicationContext
        var totalSec = maxOf(durationSec, t.durationSec)
        val canTrim = totalSec >= 10
        var selectedKind = Kind.RINGTONE
        var trimMode = canTrim
        var smoothFade = true
        var (startSec, endSec) = if (canTrim) defaultRange(totalSec, currentPosSec, selectedKind) else (0 to totalSec)

        // Состояние живого предпрослушивания фрагмента
        val uiHandler = Handler(Looper.getMainLooper())
        var previewPlayer: ExoPlayer? = null
        var previewPreparing = false
        var previewPlaying = false
        var previewFile: File? = null
        var tempPreviewFile: File? = null
        var dismissed = false

        val dlg = BottomSheetDialog(a)
        val onSurface = 0xFFF4F4F5.toInt()
        val muted = 0xFFA8A4B8.toInt()
        val scroll = android.widget.ScrollView(a).apply { isVerticalScrollBarEnabled = false }
        val root = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(20), 0, a.dp(20), a.dp(24))
        }
        root.addView(glassDragHandle(a))

        // Заголовок с обложкой и длительностью
        val head = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, a.dp(14))
        }
        head.addView(ShapeableImageView(a).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            shapeAppearanceModel = ShapeAppearanceModel.builder().setAllCornerSizes(a.dp(Ui.RADIUS_M).toFloat()).build()
            Images.intoTrack(this, t, R.drawable.ph_cover)
        }, LinearLayout.LayoutParams(a.dp(54), a.dp(54)))
        val names = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(a.dp(14), 0, 0, 0) }
        names.addView(TextView(a).apply {
            text = t.title.ifBlank { "Мелодия" }
            textSize = 17f
            setTextColor(onSurface)
            typeface = ResourcesCompat.getFont(a, R.font.onest_semibold)
            maxLines = 1
        })
        names.addView(TextView(a).apply {
            val durLabel = if (totalSec > 0) " · ${formatSec(totalSec)}" else ""
            text = "${t.artist.ifBlank { "SoundAura" }}$durLabel"
            textSize = 13f
            setTextColor(muted)
            maxLines = 1
        })
        head.addView(names, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(head)
        root.addView(glassDivider(a))

        fun styleCard(view: View, active: Boolean, radiusDp: Int = 16) {
            view.background = GradientDrawable().apply {
                cornerRadius = a.dp(radiusDp).toFloat()
                if (active) {
                    val acc = AuraDesign.accent(a)
                    setColor(androidx.core.graphics.ColorUtils.setAlphaComponent(acc, 0x3C))
                    setStroke(a.dp(1), androidx.core.graphics.ColorUtils.setAlphaComponent(AuraDesign.readableAccent(a), 0xCC))
                } else {
                    setColor(0x14FFFFFF)
                    setStroke(a.dp(1), 0x20FFFFFF)
                }
            }
        }

        // 1. Карточки выбора типа (Звонок / Будильник / Уведомление)
        val kindRow = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, a.dp(6), 0, a.dp(12))
        }
        val kindCards = mutableListOf<Triple<Kind, LinearLayout, TextView>>()
        var syncAllUi: (() -> Unit)? = null

        Kind.values().forEachIndexed { i, kind ->
            val titleTv = TextView(a).apply {
                text = kind.chipLabel
                textSize = 14f
                gravity = Gravity.CENTER
                typeface = ResourcesCompat.getFont(a, R.font.onest_semibold)
            }
            val subTv = TextView(a).apply {
                text = kind.hintLabel
                textSize = 11f
                gravity = Gravity.CENTER
                setTextColor(muted)
                setPadding(0, a.dp(2), 0, 0)
            }
            val card = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(a.dp(8), a.dp(11), a.dp(8), a.dp(10))
                addView(titleTv)
                addView(subTv)
            }
            kindRow.addView(card, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (i > 0) marginStart = a.dp(8)
            })
            kindCards += Triple(kind, card, titleTv)
            card.setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                selectedKind = kind
                if (canTrim && trimMode) {
                    val (ns, ne) = defaultRange(totalSec, startSec, selectedKind)
                    startSec = ns
                    endSec = ne
                }
                syncAllUi?.invoke()
            }
        }
        root.addView(kindRow)

        // 2. Интерактивный редактор волны + живое прослушивание фрагмента
        val waveCard = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(14), a.dp(14), a.dp(14), a.dp(14))
            background = GradientDrawable().apply {
                cornerRadius = a.dp(Ui.RADIUS_L).toFloat()
                setColor(0x16FFFFFF)
                setStroke(a.dp(1), 0x22FFFFFF)
            }
        }

        // Верхняя строка редактора: статус диапазона + кнопка прослушивания
        val previewRow = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, a.dp(10))
        }
        val rangeTitle = TextView(a).apply {
            textSize = 14f
            setTextColor(Color.WHITE)
            typeface = ResourcesCompat.getFont(a, R.font.onest_semibold)
        }
        val rangeSub = TextView(a).apply {
            textSize = 12f
            setTextColor(0xFFD7BFFF.toInt())
        }
        val rangeTexts = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            addView(rangeTitle)
            addView(rangeSub)
        }
        val previewBtn = TextView(a).apply {
            text = "▶  Слушать"
            textSize = 13f
            setTextColor(Color.WHITE)
            typeface = ResourcesCompat.getFont(a, R.font.onest_semibold)
            gravity = Gravity.CENTER
            setPadding(a.dp(16), a.dp(9), a.dp(16), a.dp(9))
            background = GradientDrawable().apply {
                val acc = AuraDesign.accent(a)
                cornerRadius = a.dp(Ui.RADIUS_L).toFloat()
                setColor(androidx.core.graphics.ColorUtils.setAlphaComponent(acc, 0x4C))
                setStroke(a.dp(1), androidx.core.graphics.ColorUtils.setAlphaComponent(AuraDesign.readableAccent(a), 0xCC))
            }
        }
        previewRow.addView(rangeTexts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        previewRow.addView(previewBtn)
        waveCard.addView(previewRow)

        // Сама интерактивная волна
        val waveView = RingtoneWaveView(a, Library.key(t).hashCode()).apply {
            totalSeconds = totalSec.coerceAtLeast(10)
            startSeconds = startSec
            endSeconds = endSec
            fullTrackMode = !trimMode
        }
        if (canTrim) {
            waveCard.addView(waveView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, a.dp(74)))
        }

        // Кнопки точной подстройки ±1с (под волной)
        val nudgeRow = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, a.dp(10), 0, 0)
        }
        fun smallBtn(label: String, onClick: () -> Unit): TextView = TextView(a).apply {
            text = label
            textSize = 12f
            setTextColor(Color.WHITE)
            typeface = ResourcesCompat.getFont(a, R.font.onest_medium)
            gravity = Gravity.CENTER
            setPadding(a.dp(10), a.dp(6), a.dp(10), a.dp(6))
            background = GradientDrawable().apply {
                cornerRadius = a.dp(10).toFloat()
                setColor(0x1CFFFFFF)
            }
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onClick()
            }
        }
        val startBadge = TextView(a).apply {
            textSize = 13f
            setTextColor(0xFFD7BFFF.toInt())
            typeface = ResourcesCompat.getFont(a, R.font.onest_semibold)
            setPadding(a.dp(8), 0, a.dp(8), 0)
        }
        val endBadge = TextView(a).apply {
            textSize = 13f
            setTextColor(0xFFD7BFFF.toInt())
            typeface = ResourcesCompat.getFont(a, R.font.onest_semibold)
            setPadding(a.dp(8), 0, a.dp(8), 0)
        }
        if (canTrim) {
            nudgeRow.addView(smallBtn("−1с") {
                trimMode = true
                startSec = (startSec - 1).coerceAtLeast(0)
                syncAllUi?.invoke()
            })
            nudgeRow.addView(startBadge)
            nudgeRow.addView(smallBtn("+1с") {
                trimMode = true
                startSec = (startSec + 1).coerceAtMost((endSec - 3).coerceAtLeast(0))
                syncAllUi?.invoke()
            })
            nudgeRow.addView(View(a), LinearLayout.LayoutParams(0, 1, 1f))
            nudgeRow.addView(smallBtn("−1с") {
                trimMode = true
                endSec = (endSec - 1).coerceAtLeast(startSec + 3)
                syncAllUi?.invoke()
            })
            nudgeRow.addView(endBadge)
            nudgeRow.addView(smallBtn("+1с") {
                trimMode = true
                endSec = (endSec + 1).coerceAtMost(totalSec)
                syncAllUi?.invoke()
            })
            waveCard.addView(nudgeRow)
        }
        root.addView(waveCard)

        // 3. Быстрые пресеты + переключатель плавного входа/выхода
        val presetsRow = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, a.dp(12), 0, 0)
        }
        fun presetPill(label: String): TextView = TextView(a).apply {
            text = label
            textSize = 12f
            gravity = Gravity.CENTER
            typeface = ResourcesCompat.getFont(a, R.font.onest_medium)
            setPadding(a.dp(10), a.dp(8), a.dp(10), a.dp(8))
        }
        val fullPill = presetPill("Весь трек")
        val p15Pill = presetPill("15 с")
        val p30Pill = presetPill("30 с")
        val curPill = if (currentPosSec > 0 && canTrim) presetPill("С ${formatSec(currentPosSec)}") else null
        val fadePill = presetPill("Плавный вход/выход ✓")

        if (canTrim) {
            val pills = listOfNotNull(fullPill, p15Pill, p30Pill, curPill)
            pills.forEachIndexed { idx, tv ->
                presetsRow.addView(tv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx > 0) marginStart = a.dp(6)
                })
            }
            root.addView(presetsRow)
            root.addView(fadePill, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = a.dp(8)
            })
        }

        // Логика живого предпрослушивания фрагмента через ExoPlayer
        fun stopPreview() {
            previewPlaying = false
            previewPreparing = false
            runCatching { previewPlayer?.pause() }
            waveView.playheadFraction = -1f
            previewBtn.text = "▶  Слушать"
        }

        val previewTicker = object : Runnable {
            override fun run() {
                if (dismissed || !previewPlaying) return
                val p = previewPlayer ?: return
                val sMs = if (trimMode && canTrim) startSec * 1000L else 0L
                val eMs = if (trimMode && canTrim) endSec * 1000L else maxOf(p.duration, totalSec * 1000L)
                val pos = p.currentPosition
                if (eMs > sMs + 500L) {
                    if (pos >= eMs || pos < sMs - 400L) {
                        p.seekTo(sMs)
                    } else {
                        val elapsed = (pos - sMs).coerceAtLeast(0L)
                        val remain = (eMs - pos).coerceAtLeast(0L)
                        // Живая симуляция fade-in (0.5с) и fade-out (1.2с) прямо во время прослушивания!
                        val vol = if (smoothFade && trimMode && canTrim && (eMs - sMs) >= 4000L) {
                            when {
                                elapsed < 500L -> (elapsed / 500f).coerceIn(0.08f, 1f)
                                remain < 1200L -> (remain / 1200f).coerceIn(0.08f, 1f)
                                else -> 1f
                            }
                        } else 1f
                        p.volume = vol
                        val totalMs = maxOf(p.duration, totalSec * 1000L).coerceAtLeast(1000L)
                        waveView.playheadFraction = (pos.toFloat() / totalMs).coerceIn(0f, 1f)
                        val secIn = (elapsed / 1000L).toInt()
                        val clipLen = ((eMs - sMs) / 1000L).toInt().coerceAtLeast(1)
                        previewBtn.text = "■  ${formatSec(secIn)} / ${formatSec(clipLen)}"
                    }
                }
                uiHandler.postDelayed(this, 50L)
            }
        }

        fun seekPreviewToStart() {
            val p = previewPlayer ?: return
            if (previewPlaying) {
                val sMs = if (trimMode && canTrim) startSec * 1000L else 0L
                p.seekTo(sMs)
            }
        }

        fun startPreview() {
            if (previewPlaying) { stopPreview(); return }
            if (previewPreparing) return
            previewPreparing = true
            previewBtn.text = "Загрузка…"
            // Ставим основной плеер на паузу, чтобы трек не играл в два голоса
            Playback.controller(appCtx) { c -> if (c.isPlaying) c.pause() }

            fun launchWithUri(uri: Uri) {
                if (dismissed) return
                val player = previewPlayer ?: ExoPlayer.Builder(appCtx).build().also { ep ->
                    ep.setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(C.USAGE_MEDIA)
                            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                            .build(),
                        true,
                    )
                    ep.addListener(object : Player.Listener {
                        override fun onPlaybackStateChanged(state: Int) {
                            if (state == Player.STATE_ENDED && previewPlaying) {
                                val sMs = if (trimMode && canTrim) startSec * 1000L else 0L
                                ep.seekTo(sMs)
                                ep.play()
                            }
                        }
                    })
                    previewPlayer = ep
                }
                if (player.currentMediaItem == null) {
                    player.setMediaItem(MediaItem.fromUri(uri))
                    player.prepare()
                }
                val sMs = if (trimMode && canTrim) startSec * 1000L else 0L
                player.volume = 1f
                player.seekTo(sMs)
                player.play()
                previewPreparing = false
                previewPlaying = true
                previewBtn.text = "■  Стоп"
                uiHandler.removeCallbacks(previewTicker)
                uiHandler.post(previewTicker)
            }

            // Мгновенно, если файл уже локальный/в кеше
            val instantUri = previewFile?.takeIf { it.exists() }?.let { Uri.fromFile(it) }
                ?: local?.uri?.let { Uri.parse(it) }
                ?: Library.localFor(t)?.uri?.let { Uri.parse(it) }
                ?: MediaCache.fileFor(t)?.let { previewFile = it; Uri.fromFile(it) }
            if (instantUri != null) {
                launchWithUri(instantUri)
                return
            }

            // Иначе качаем аудио один раз в кэш предпрослушивания (потом переиспользуем при установке!)
            Thread({
                val resolved = runCatching {
                    val url = directUrl?.takeIf { it.startsWith("http") && !it.contains(".m3u8") }
                        ?: Streams.resolve(t).url
                    val dir = File(appCtx.cacheDir, "ringtone_preview").apply { mkdirs() }
                    val dst = File(dir, "${Library.key(t).hashCode().toUInt().toString(16)}.tmp")
                    val downloaded = downloadHttpToFile(url, dst)
                    if (downloaded != null) {
                        tempPreviewFile = downloaded
                        previewFile = downloaded
                        Uri.fromFile(downloaded)
                    } else {
                        Uri.parse(url)
                    }
                }.getOrNull()
                a.runOnUiThread {
                    if (dismissed || a.isDestroyed || a.isFinishing) return@runOnUiThread
                    if (resolved != null) {
                        launchWithUri(resolved)
                    } else {
                        previewPreparing = false
                        previewBtn.text = "▶  Слушать"
                        snack("Не удалось загрузить звук для предпрослушивания")
                    }
                }
            }, "ringtone-preview-prep").start()
        }

        previewBtn.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
            startPreview()
        }

        // Главная кнопка «Установить»
        val applyBtn = TextView(a).apply {
            textSize = 16f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            typeface = ResourcesCompat.getFont(a, R.font.onest_semibold)
            setPadding(a.dp(16), a.dp(15), a.dp(16), a.dp(15))
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Aura.VIOLET, Aura.PINK),
            ).apply { cornerRadius = a.dp(Ui.RADIUS_L).toFloat() }
        }
        root.addView(applyBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = a.dp(16)
        })

        if (!AndroidSettings.System.canWrite(a)) {
            root.addView(TextView(a).apply {
                text = "Потребуется разрешение «Изменение системных настроек»"
                textSize = 12f
                setTextColor(muted)
                gravity = Gravity.CENTER
                setPadding(a.dp(8), a.dp(10), a.dp(8), 0)
            })
        }

        // Синхронизация всего UI
        val sync = {
            kindCards.forEach { (k, card, titleTv) ->
                val active = k == selectedKind
                styleCard(card, active, 14)
                titleTv.setTextColor(if (active) Color.WHITE else 0xFFD4D0E0.toInt())
            }
            if (canTrim) {
                startSec = startSec.coerceIn(0, (totalSec - 3).coerceAtLeast(0))
                endSec = endSec.coerceIn(startSec + 3, totalSec)
                waveView.fullTrackMode = !trimMode
                waveView.startSeconds = startSec
                waveView.endSeconds = endSec
                waveView.invalidate()

                val clipSec = (endSec - startSec).coerceAtLeast(1)
                rangeTitle.text = if (trimMode) "${formatSec(startSec)} — ${formatSec(endSec)}" else "Весь трек"
                rangeSub.text = if (trimMode) "Фрагмент · $clipSec с" else "Полная длительность · ${formatSec(totalSec)}"
                startBadge.text = formatSec(startSec)
                endBadge.text = formatSec(endSec)
                nudgeRow.visibility = if (trimMode) View.VISIBLE else View.GONE

                styleCard(fullPill, !trimMode, 12)
                fullPill.setTextColor(if (!trimMode) Color.WHITE else muted)
                styleCard(p15Pill, trimMode && clipSec == 15, 12)
                p15Pill.setTextColor(if (trimMode && clipSec == 15) Color.WHITE else muted)
                styleCard(p30Pill, trimMode && clipSec == 30, 12)
                p30Pill.setTextColor(if (trimMode && clipSec == 30) Color.WHITE else muted)
                curPill?.let {
                    val activeCur = trimMode && startSec == currentPosSec
                    styleCard(it, activeCur, 12)
                    it.setTextColor(if (activeCur) Color.WHITE else muted)
                }
                fadePill.visibility = if (trimMode) View.VISIBLE else View.GONE
                fadePill.text = if (smoothFade) "Плавный вход и выход  ✓" else "Без плавного входа/выхода"
                styleCard(fadePill, smoothFade, 12)
                fadePill.setTextColor(if (smoothFade) Color.WHITE else muted)

                applyBtn.text = if (trimMode) {
                    "Установить на ${selectedKind.chipLabel.lowercase(Locale.getDefault())} · $clipSec с"
                } else {
                    "Установить на ${selectedKind.chipLabel.lowercase(Locale.getDefault())} · весь трек"
                }
            } else {
                rangeTitle.text = "Весь трек"
                rangeSub.text = "Нажмите «Слушать» для проверки"
                applyBtn.text = "Установить на ${selectedKind.chipLabel.lowercase(Locale.getDefault())}"
            }
        }
        syncAllUi = sync

        // Обработчики волны и пресетов
        waveView.onRangeChanged = { ns, ne, finished ->
            trimMode = true
            startSec = ns
            endSec = ne
            sync()
            if (finished) seekPreviewToStart()
        }
        fullPill.setOnClickListener { trimMode = false; sync(); seekPreviewToStart() }
        p15Pill.setOnClickListener {
            trimMode = true
            endSec = (startSec + 15).coerceAtMost(totalSec)
            if (endSec - startSec < 15) startSec = (endSec - 15).coerceAtLeast(0)
            sync(); seekPreviewToStart()
        }
        p30Pill.setOnClickListener {
            trimMode = true
            endSec = (startSec + 30).coerceAtMost(totalSec)
            if (endSec - startSec < 30) startSec = (endSec - 30).coerceAtLeast(0)
            sync(); seekPreviewToStart()
        }
        curPill?.setOnClickListener {
            trimMode = true
            val (ns, ne) = defaultRange(totalSec, currentPosSec, selectedKind)
            startSec = ns; endSec = ne
            sync(); seekPreviewToStart()
        }
        fadePill.setOnClickListener { smoothFade = !smoothFade; sync() }

        applyBtn.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
            stopPreview()
            val cachedForInstall = previewFile?.takeIf { f -> f.exists() && f.length() > 16_384 }
            val trimRange = if (canTrim && trimMode && endSec - startSec >= 3) (startSec to endSec) else null
            dlg.dismiss()
            runInstall(a, t, selectedKind, trimRange, smoothFade, local, directUrl, cachedForInstall, snack)
        }

        dlg.setOnDismissListener {
            dismissed = true
            uiHandler.removeCallbacks(previewTicker)
            runCatching { previewPlayer?.release() }
            previewPlayer = null
        }

        sync()
        scroll.addView(root)
        dlg.setContentView(scroll)
        dlg.makeGlassSheet(scroll) {
            val sheet = dlg.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            if (sheet != null) BottomSheetBehavior.from(sheet).state = BottomSheetBehavior.STATE_EXPANDED
        }
        dlg.show()
    }

    private fun runInstall(
        a: Activity,
        t: Track,
        kind: Kind,
        trimRange: Pair<Int, Int>?,
        smoothFade: Boolean,
        local: SavedFile?,
        directUrl: String?,
        preloadedFile: File?,
        snack: (String) -> Unit,
    ) {
        busy = true
        snack("Готовлю ${kind.genitive} · ${t.title}…")
        val appCtx = a.applicationContext
        Thread({
            try {
                val uri = buildAndPublish(appCtx, t, kind, trimRange, smoothFade, local, directUrl, preloadedFile)
                val canWrite = AndroidSettings.System.canWrite(appCtx)
                val applied = canWrite && runCatching {
                    RingtoneManager.setActualDefaultRingtoneUri(appCtx, kind.rmType, uri)
                    true
                }.getOrDefault(false)
                a.runOnUiThread {
                    if (a.isDestroyed || a.isFinishing) return@runOnUiThread
                    when {
                        applied -> snack("${kind.doneText}: «${t.title}»")
                        !canWrite -> askWriteSettings(a, t, kind)
                        else -> snack("Сохранено в ${kind.folderName}: «${t.title}» — выберите в настройках звука")
                    }
                }
            } catch (e: Throwable) {
                AppLog.error("Рингтон «${t.title}»", e)
                a.runOnUiThread {
                    if (a.isDestroyed || a.isFinishing) return@runOnUiThread
                    snack("Не удалось подготовить мелодию: ${e.message ?: "ошибка"}")
                }
            } finally {
                busy = false
            }
        }, "ringtone-maker").start()
    }

    private fun askWriteSettings(a: Activity, t: Track, kind: Kind) {
        MaterialAlertDialogBuilder(a)
            .setTitle("Сохранено в ${kind.folderName}")
            .setMessage("«${t.title}» уже сохранён в папке ${kind.folderName}. Чтобы SoundAura ставил мелодию сам, разрешите «Изменение системных настроек» и повторите нажатие.")
            .setPositiveButton("Разрешить") { _, _ ->
                runCatching {
                    a.startActivity(
                        Intent(AndroidSettings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${a.packageName}"))
                    )
                }
            }
            .setNegativeButton("Готово", null)
            .show()
    }

    private fun buildAndPublish(
        ctx: Context,
        t: Track,
        kind: Kind,
        trimRange: Pair<Int, Int>?,
        smoothFade: Boolean,
        local: SavedFile?,
        directUrl: String?,
        preloadedFile: File?,
    ): Uri {
        val workDir = File(ctx.cacheDir, "ringtone/${UUID.randomUUID()}").apply { mkdirs() }
        val tempIn = File(workDir, "input.tmp")
        try {
            val localInputFile: File?
            val resolvedSource: String
            if (preloadedFile != null && preloadedFile.exists() && preloadedFile.length() > 16_384) {
                localInputFile = preloadedFile
                resolvedSource = preloadedFile.absolutePath
            } else {
                resolvedSource = local?.uri
                    ?: Library.localFor(t)?.uri
                    ?: MediaCache.fileFor(t)?.absolutePath
                    ?: directUrl?.takeIf { it.startsWith("http") && !it.contains(".m3u8") }
                    ?: Streams.resolve(t).url
                localInputFile = when {
                    resolvedSource.startsWith("content://") -> {
                        requireNotNull(ctx.contentResolver.openInputStream(Uri.parse(resolvedSource))).use { inp ->
                            tempIn.outputStream().use { inp.copyTo(it) }
                        }
                        tempIn
                    }
                    resolvedSource.startsWith("file://") -> File(requireNotNull(Uri.parse(resolvedSource).path))
                    resolvedSource.startsWith("http") -> downloadHttpToFile(resolvedSource, tempIn)
                    else -> File(resolvedSource)
                }
            }

            val baseName = safeName(t)
            val suffix = trimRange?.let { (s, e) -> "_${s}-${e}s" }.orEmpty()
            val fileName = "$baseName$suffix"

            val directExt = localInputFile?.extension?.lowercase(Locale.US)
            val readyFile: File
            val mime: String
            val outExt: String
            if (trimRange == null && localInputFile != null && localInputFile.exists() && localInputFile.length() > 16_384 &&
                (directExt == "mp3" || directExt == "m4a")
            ) {
                readyFile = localInputFile
                outExt = directExt
                mime = if (directExt == "m4a") "audio/mp4" else "audio/mpeg"
            } else {
                val inputArg = localInputFile?.takeIf { it.exists() && it.length() > 0 }?.absolutePath ?: resolvedSource
                val outMp3 = File(workDir, "$fileName.mp3")
                transcodeWithFfmpeg(ctx, inputArg, outMp3, trimRange, smoothFade)
                readyFile = outMp3
                outExt = "mp3"
                mime = "audio/mpeg"
            }

            return insertIntoMediaStore(ctx, readyFile, "$fileName.$outExt", t, kind, mime, trimRange != null)
        } finally {
            workDir.deleteRecursively()
        }
    }

    /** Скачиваем прямой HTTP-поток через OkHttp (с Split-Routing и правильными заголовками) для быстрой локальной обработки. */
    private fun downloadHttpToFile(url: String, dst: File): File? {
        if (url.contains(".m3u8", ignoreCase = true)) return null
        return runCatching {
            val req = okhttp3.Request.Builder()
                .url(url)
                .header("User-Agent", Http.DESKTOP_UA)
                .header("Accept-Language", "ru,en;q=0.8")
                .apply { Http.refererFor(url)?.let { header("Referer", it) } }
                .build()
            Http.directOrDefaultCallFactory().newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val body = resp.body ?: return@runCatching null
                body.byteStream().use { inp -> dst.outputStream().use { inp.copyTo(it) } }
            }
            dst.takeIf { it.exists() && it.length() > 16_384 }
        }.getOrNull()
    }

    private fun transcodeWithFfmpeg(
        ctx: Context,
        input: String,
        output: File,
        trimRange: Pair<Int, Int>?,
        smoothFade: Boolean,
    ) {
        App.awaitReady()
        val pkgs = File(ctx.noBackupFilesDir, "youtubedl-android/packages")
        val args = mutableListOf(
            File(ctx.applicationInfo.nativeLibraryDir, "libffmpeg.so").absolutePath,
            "-nostdin",
            "-loglevel", "error",
            "-y",
        )
        if (input.startsWith("http")) {
            args.addAll(listOf("-rw_timeout", "20000000", "-user_agent", Http.DESKTOP_UA))
            Http.refererFor(input)?.let { args.addAll(listOf("-headers", "Referer: $it\r\n")) }
        }
        if (trimRange != null) {
            args.addAll(listOf("-ss", trimRange.first.toString()))
        }
        args.addAll(listOf("-i", input))
        if (trimRange != null) {
            val clipSec = (trimRange.second - trimRange.first).coerceAtLeast(3)
            args.addAll(listOf("-t", clipSec.toString()))
            if (smoothFade && clipSec >= 4) {
                val fadeOutStart = (clipSec - 1.2).coerceAtLeast(0.5)
                args.addAll(listOf("-af", String.format(Locale.US, "afade=t=in:st=0:d=0.5,afade=t=out:st=%.2f:d=1.2", fadeOutStart)))
            }
        }
        args.addAll(listOf("-map", "0:a:0", "-c:a", "libmp3lame", "-q:a", "2", output.absolutePath))

        val process = ProcessBuilder(args).apply {
            environment()["LD_LIBRARY_PATH"] = "$pkgs/ffmpeg/usr/lib:$pkgs/python/usr/lib"
            environment()["SSL_CERT_FILE"] = "$pkgs/python/usr/etc/tls/cert.pem"
        }.startWithSilentStderr()
        try {
            if (!process.waitFor(120, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                error("превышено время обработки")
            }
            check(process.exitValue() == 0 && output.length() > 0) { "ffmpeg код ${process.exitValue()}" }
        } finally {
            process.destroy()
        }
    }

    private fun insertIntoMediaStore(
        ctx: Context,
        src: File,
        displayName: String,
        t: Track,
        kind: Kind,
        mime: String,
        trimmed: Boolean,
    ): Uri {
        val resolver = ctx.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Audio.Media.TITLE, if (trimmed) "${t.title} (${kind.chipLabel})" else t.title)
            put(MediaStore.Audio.Media.ARTIST, t.artist.ifBlank { "SoundAura" })
            put(MediaStore.Audio.Media.MIME_TYPE, mime)
            put(MediaStore.Audio.Media.IS_RINGTONE, if (kind == Kind.RINGTONE) 1 else 0)
            put(MediaStore.Audio.Media.IS_ALARM, if (kind == Kind.ALARM) 1 else 0)
            put(MediaStore.Audio.Media.IS_NOTIFICATION, if (kind == Kind.NOTIFICATION) 1 else 0)
            put(MediaStore.Audio.Media.IS_MUSIC, 0)
            if (Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.Audio.Media.RELATIVE_PATH, kind.dir)
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
        }
        val uri = requireNotNull(resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)) {
            "не удалось создать запись в MediaStore"
        }
        try {
            requireNotNull(resolver.openOutputStream(uri)).use { out ->
                src.inputStream().use { inp -> inp.copyTo(out) }
            }
            if (Build.VERSION.SDK_INT >= 29) {
                resolver.update(uri, ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
            }
            return uri
        } catch (e: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
    }
}

/**
 * Интерактивная звуковая волна для выбора фрагмента рингтона:
 * - Левый/правый маркер меняют начало и конец
 * - Свайп за середину выделенной зоны двигает всё окно целиком
 * - Живой белый курсор показывает текущую позицию предпрослушивания
 */
private class RingtoneWaveView(ctx: Context, seed: Int) : View(ctx) {
    var totalSeconds: Int = 180
    var startSeconds: Int = 0
    var endSeconds: Int = 30
    var fullTrackMode: Boolean = false
    var playheadFraction: Float = -1f
        set(v) { if (field != v) { field = v; invalidate() } }
    var onRangeChanged: ((start: Int, end: Int, finished: Boolean) -> Unit)? = null

    private val barCount = 56
    private val heights: FloatArray = run {
        val r = Random(seed.toLong())
        var prev = 0.45f
        FloatArray(barCount) {
            prev = (prev * 0.52f + r.nextFloat() * 0.48f + if (r.nextInt(6) == 0) 0.24f else 0f).coerceIn(0.18f, 1f)
            prev
        }
    }

    private val dimBarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x2EFFFFFF }
    private val activeBarPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val windowFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = androidx.core.graphics.ColorUtils.setAlphaComponent(AuraDesign.accent(ctx), 0x24)
    }
    private val windowBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = androidx.core.graphics.ColorUtils.setAlphaComponent(AuraDesign.readableAccent(ctx), 0xAA)
        strokeWidth = 1.5f * ctx.resources.displayMetrics.density
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val handleGripPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = AuraDesign.accent(ctx) }
    private val playheadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        strokeWidth = 2.2f * ctx.resources.displayMetrics.density
        strokeCap = Paint.Cap.ROUND
    }
    private val rect = RectF()
    private val handleW = 10f * ctx.resources.displayMetrics.density
    private var shaderW = -1

    private enum class DragMode { NONE, LEFT, RIGHT, MOVE }
    private var dragMode = DragMode.NONE
    private var dragAnchorSec = 0
    private var dragOrigStart = 0
    private var dragOrigEnd = 0

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val padX = handleW * 0.8f
        val innerW = (w - padX * 2).coerceAtLeast(1f)
        val total = totalSeconds.coerceAtLeast(1).toFloat()
        val fStart = if (fullTrackMode) 0f else (startSeconds / total).coerceIn(0f, 1f)
        val fEnd = if (fullTrackMode) 1f else (endSeconds / total).coerceIn(fStart, 1f)
        val xStart = padX + innerW * fStart
        val xEnd = padX + innerW * fEnd

        if (shaderW != width) {
            shaderW = width
            activeBarPaint.shader = LinearGradient(
                0f, 0f, w, 0f,
                intArrayOf(Aura.VIOLET, Aura.PINK, 0xFFF472B6.toInt()),
                null,
                Shader.TileMode.CLAMP,
            )
        }

        // Выделенное стеклянное окно
        val winTop = h * 0.08f
        val winBot = h * 0.92f
        val corner = 10f * resources.displayMetrics.density
        rect.set(xStart, winTop, xEnd, winBot)
        canvas.drawRoundRect(rect, corner, corner, windowFillPaint)
        canvas.drawRoundRect(rect, corner, corner, windowBorderPaint)

        // Столбики волны
        val gap = 2.2f * resources.displayMetrics.density
        val bw = ((innerW - gap * (barCount - 1)) / barCount).coerceAtLeast(2f)
        val maxBarH = h * 0.68f
        for (i in 0 until barCount) {
            val bx = padX + i * (bw + gap)
            val bh = maxBarH * heights[i]
            val by = (h - bh) / 2f
            val center = bx + bw / 2f
            val inside = center in xStart..xEnd
            rect.set(bx, by, bx + bw, by + bh)
            canvas.drawRoundRect(rect, bw / 2f, bw / 2f, if (inside) activeBarPaint else dimBarPaint)
        }

        // Живой курсор предпрослушивания
        if (playheadFraction in 0f..1f) {
            val px = padX + innerW * playheadFraction
            canvas.drawLine(px, winTop, px, winBot, playheadPaint)
        }

        // Боковые ручки (если режим обрезки)
        if (!fullTrackMode) {
            drawHandle(canvas, xStart, winTop, winBot)
            drawHandle(canvas, xEnd, winTop, winBot)
        }
    }

    private fun drawHandle(canvas: Canvas, cx: Float, top: Float, bot: Float) {
        val hw = handleW * 0.45f
        val cy = (top + bot) / 2f
        val hh = (bot - top) * 0.42f
        rect.set(cx - hw, cy - hh, cx + hw, cy + hh)
        canvas.drawRoundRect(rect, hw, hw, handlePaint)
        val gw = hw * 0.32f
        rect.set(cx - gw, cy - hh * 0.4f, cx + gw, cy + hh * 0.4f)
        canvas.drawRoundRect(rect, gw, gw, handleGripPaint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val w = width.toFloat().coerceAtLeast(1f)
        val padX = handleW * 0.8f
        val innerW = (w - padX * 2).coerceAtLeast(1f)
        val total = totalSeconds.coerceAtLeast(1)
        val xStart = padX + innerW * (startSeconds.toFloat() / total)
        val xEnd = padX + innerW * (endSeconds.toFloat() / total)
        val touchSlop = 26f * resources.displayMetrics.density

        fun xToSec(x: Float): Int = (((x - padX) / innerW).coerceIn(0f, 1f) * total).toInt()

        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val dLeft = abs(e.x - xStart)
                val dRight = abs(e.x - xEnd)
                dragMode = when {
                    fullTrackMode -> DragMode.LEFT
                    dLeft <= touchSlop && dLeft <= dRight -> DragMode.LEFT
                    dRight <= touchSlop -> DragMode.RIGHT
                    e.x in xStart..xEnd -> DragMode.MOVE
                    dLeft < dRight -> DragMode.LEFT
                    else -> DragMode.RIGHT
                }
                dragAnchorSec = xToSec(e.x)
                dragOrigStart = startSeconds
                dragOrigEnd = endSeconds
                if (dragMode == DragMode.LEFT || dragMode == DragMode.RIGHT) {
                    applyDrag(e.x, xToSec(e.x), finished = false)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragMode != DragMode.NONE) applyDrag(e.x, xToSec(e.x), finished = false)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragMode != DragMode.NONE) {
                    applyDrag(e.x, xToSec(e.x), finished = true)
                    dragMode = DragMode.NONE
                }
            }
        }
        return true
    }

    private fun applyDrag(x: Float, sec: Int, finished: Boolean) {
        val total = totalSeconds.coerceAtLeast(10)
        var ns = startSeconds
        var ne = endSeconds
        when (dragMode) {
            DragMode.LEFT -> {
                ns = sec.coerceIn(0, (endSeconds - 3).coerceAtLeast(0))
            }
            DragMode.RIGHT -> {
                ne = sec.coerceIn(startSeconds + 3, total)
            }
            DragMode.MOVE -> {
                val delta = sec - dragAnchorSec
                val span = (dragOrigEnd - dragOrigStart).coerceAtLeast(3)
                ns = (dragOrigStart + delta).coerceIn(0, (total - span).coerceAtLeast(0))
                ne = ns + span
            }
            DragMode.NONE -> return
        }
        if (ns != startSeconds || ne != endSeconds || finished) {
            if (ns != startSeconds || ne != endSeconds) {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
            startSeconds = ns
            endSeconds = ne
            fullTrackMode = false
            invalidate()
            onRangeChanged?.invoke(ns, ne, finished)
        }
    }
}
