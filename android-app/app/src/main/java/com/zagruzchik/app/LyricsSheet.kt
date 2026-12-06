package com.zagruzchik.app

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.SystemClock
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.content.FileProvider
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.isVisible
import androidx.media3.session.MediaController
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.progressindicator.CircularProgressIndicator
import java.io.File
import kotlin.concurrent.thread

/**
 * SoundAura 18.0 — Полноэкранный экран текста песни в эстетике Apple Music.
 *
 * Возможности:
 * - Полноэкранный атмосферный вертикальный градиент на основе обложки и палитры Aura.
 * - Верхняя шапка: скруглённая обложка, трек/артист, избранное и закрытие.
 * - Крупные выровненные по левому краю строки караоке с плавным автоскроллом и переводом снизу.
 * - Тап по строке — перемотка; долгое нажатие — создание карточки-цитаты.
 * - Плавающие кнопки «文A» (синхронный перевод на русский) и «Минус» (приглушение вокала).
 * - Нижний мини-транспорт: прогресс-бар, время, бейдж синхронизации, ⏮ ▶/⏸ ⏭ и быстрые утилиты
 *   («−0.5с», «+0.5с», «Цитата», «Копировать»).
 * - Авто-синхронизация обычных текстов через [LyricsSyncEngine.estimateSyncedLines].
 */
object LyricsSheet {

    private const val DEEP_BASE_COLOR = 0xFF100E18.toInt()
    private const val DEEP_BOTTOM_COLOR = 0xFF0A0912.toInt()
    private const val USER_SCROLL_PAUSE_MS = 3800L
    private const val TICK_INTERVAL_MS = 220L

    fun show(
        act: Activity,
        initialTrack: Track,
        position: () -> Long,
        seek: (Long) -> Unit,
        onVisibilityChanged: () -> Unit,
    ) {
        var t = initialTrack
        var trackKey = Library.key(t)
        var loadGen = 0
        val dlg = BottomSheetDialog(act)
        val screenH = act.resources.displayMetrics.heightPixels
        val sheetHeight = (screenH * 0.94f).toInt().coerceAtLeast(act.dp(480))

        val fontBold = ResourcesCompat.getFont(act, R.font.onest_bold) ?: Typeface.DEFAULT_BOLD
        val fontMedium = ResourcesCompat.getFont(act, R.font.onest_medium) ?: Typeface.DEFAULT
        val fontRegular = ResourcesCompat.getFont(act, R.font.onest_regular) ?: Typeface.DEFAULT

        val topCornerRadius = act.dp(26).toFloat()
        fun makeAtmosphericBg(topAccent: Int, bottomAccent: Int): GradientDrawable {
            val colors = buildAtmosphericColors(topAccent, bottomAccent)
            return GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, colors).apply {
                cornerRadii = floatArrayOf(
                    topCornerRadius, topCornerRadius,
                    topCornerRadius, topCornerRadius,
                    0f, 0f,
                    0f, 0f,
                )
            }
        }

        val initialC1 = AuraColors.c1(act)
        val initialC2 = AuraColors.c2(act)

        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = makeAtmosphericBg(initialC1, initialC2)
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, sheetHeight)
        }

        // 1. Subtle centered drag pill (36dp × 4dp, #44FFFFFF)
        root.addView(View(act).apply {
            background = GradientDrawable().apply {
                cornerRadius = act.dp(2).toFloat()
                setColor(0x44FFFFFF)
            }
            layoutParams = LinearLayout.LayoutParams(act.dp(36), act.dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = act.dp(10)
                bottomMargin = act.dp(10)
            }
        })

        // 2. Apple Music Top Header
        val header = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(act.dp(20), act.dp(2), act.dp(20), act.dp(10))
        }

        val coverRadiusPx = act.dp(10).toFloat()
        val coverIv = ImageView(act).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, coverRadiusPx)
                }
            }
            clipToOutline = true
        }
        Images.intoTrack(coverIv, t, R.drawable.ph_cover) { bmp ->
            if (act.isFinishing || act.isDestroyed || !dlg.isShowing) return@intoTrack
            val dom = Images.dominant(bmp)
            root.background = makeAtmosphericBg(dom, initialC2)
        }
        header.addView(coverIv, LinearLayout.LayoutParams(act.dp(46), act.dp(46)))

        val titleCol = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
        }
        val titleTv = TextView(act).apply {
            text = t.title
            textSize = 15f
            typeface = fontBold
            setTextColor(Color.WHITE)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val artistTv = TextView(act).apply {
            text = t.artist
            textSize = 13f
            typeface = fontRegular
            setTextColor(0xB8FFFFFF.toInt())
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        titleCol.addView(titleTv)
        titleCol.addView(artistTv)
        header.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = act.dp(12)
            marginEnd = act.dp(10)
        })

        fun circleGlassBg(color: Int): GradientDrawable = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
        }

        val favBtn = ImageView(act).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(act.dp(8), act.dp(8), act.dp(8), act.dp(8))
            background = circleGlassBg(0x24FFFFFF)
            contentDescription = "Избранное"
        }
        fun paintFavorite(saved: Boolean) {
            favBtn.setImageResource(if (saved) R.drawable.ic_favorite else R.drawable.ic_favorite_border)
            favBtn.imageTintList = ColorStateList.valueOf(if (saved) Aura.PINK else 0xEEFFFFFF.toInt())
        }
        paintFavorite(Library.isSaved(t))
        favBtn.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            val saved = Library.like(act, t)
            paintFavorite(saved)
            favBtn.animate().scaleX(1.16f).scaleY(1.16f).setDuration(110L).withEndAction {
                favBtn.animate().scaleX(1f).scaleY(1f).setDuration(110L).start()
            }.start()
            onVisibilityChanged()
        }
        header.addView(favBtn, LinearLayout.LayoutParams(act.dp(36), act.dp(36)))

        val closeBtn = ImageView(act).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(act.dp(8), act.dp(8), act.dp(8), act.dp(8))
            setImageResource(R.drawable.ic_close)
            imageTintList = ColorStateList.valueOf(0xEEFFFFFF.toInt())
            background = circleGlassBg(0x24FFFFFF)
            contentDescription = "Закрыть"
            setOnClickListener { dlg.dismiss() }
        }
        header.addView(closeBtn, LinearLayout.LayoutParams(act.dp(36), act.dp(36)).apply {
            marginStart = act.dp(8)
        })

        root.addView(header)

        // 3. Bold Left-Aligned Apple Music Lyrics Body (weight = 1)
        val bodyContainer = FrameLayout(act)
        val progressIndicator = CircularProgressIndicator(act).apply {
            isIndeterminate = true
            setIndicatorColor(Color.WHITE)
            trackColor = 0x26FFFFFF
        }
        val scroll = ScrollView(act).apply {
            isVerticalScrollBarEnabled = false
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(act.dp(40))
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val lyricsList = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.START
            setPadding(act.dp(24), act.dp(28), act.dp(24), act.dp(120))
        }
        scroll.addView(lyricsList, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        bodyContainer.addView(scroll, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        bodyContainer.addView(progressIndicator, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.CENTER
        })
        root.addView(bodyContainer, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // 4. Floating Action Pills above Progress Bar (文A on left · Karaoke Vocal Reducer on right)
        val floatingRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(act.dp(24), act.dp(6), act.dp(24), act.dp(10))
        }

        val translateBtn = TextView(act).apply {
            text = "文A"
            textSize = 14f
            typeface = fontBold
            gravity = Gravity.CENTER
            contentDescription = "Перевод текста"
        }
        fun styleTranslateBtn(active: Boolean, loading: Boolean = false) {
            translateBtn.text = if (loading) "…" else "文A"
            translateBtn.alpha = if (loading) 0.7f else 1f
            translateBtn.background = circleGlassBg(if (active) 0xEEFFFFFF.toInt() else 0x24FFFFFF)
            translateBtn.setTextColor(if (active) 0xFF14141C.toInt() else 0xE6FFFFFF.toInt())
        }
        styleTranslateBtn(active = false)
        floatingRow.addView(translateBtn, LinearLayout.LayoutParams(act.dp(42), act.dp(42)))

        floatingRow.addView(View(act), LinearLayout.LayoutParams(0, 1, 1f))

        val vocalBtn = ImageView(act).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(act.dp(10), act.dp(10), act.dp(10), act.dp(10))
            setImageResource(R.drawable.ic_equalizer)
            contentDescription = "Минус (приглушение вокала)"
        }
        fun styleVocalBtn(active: Boolean) {
            vocalBtn.background = circleGlassBg(if (active) 0xEEFFFFFF.toInt() else 0x24FFFFFF)
            vocalBtn.imageTintList = ColorStateList.valueOf(if (active) 0xFF14141C.toInt() else 0xE6FFFFFF.toInt())
        }
        styleVocalBtn(SoundModes.isVocalReduce())
        vocalBtn.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            val next = !SoundModes.isVocalReduce()
            SoundModes.setVocalReduce(act, next)
            styleVocalBtn(next)
            act.auraSnack(if (next) "Минус включён — вокал приглушён" else "Оригинальный звук")
        }
        floatingRow.addView(vocalBtn, LinearLayout.LayoutParams(act.dp(42), act.dp(42)))

        root.addView(floatingRow)

        // 5. Bottom Mini-Transport (Apple Music layout)
        val seekBar = SeekBar(act).apply {
            max = 1000
            splitTrack = false
            val trackH = act.dp(4)
            val trackBg = GradientDrawable().apply {
                setColor(0x38FFFFFF)
                cornerRadius = trackH / 2f
                setSize(-1, trackH)
            }
            val trackFill = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = trackH / 2f
                setSize(-1, trackH)
            }
            progressDrawable = LayerDrawable(arrayOf(
                trackBg,
                ClipDrawable(trackFill, Gravity.START, ClipDrawable.HORIZONTAL),
            )).apply {
                setId(0, android.R.id.background)
                setId(1, android.R.id.progress)
            }
            thumb = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.WHITE)
                setSize(act.dp(12), act.dp(12))
            }
            setPadding(act.dp(24), act.dp(6), act.dp(24), act.dp(4))
        }
        root.addView(seekBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // Time row: elapsed left · quality/sync pill center · remaining right
        val timeRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(act.dp(24), 0, act.dp(24), act.dp(4))
        }
        val elapsedTv = TextView(act).apply {
            text = "0:00"
            textSize = 11.5f
            typeface = fontMedium
            setTextColor(0x99FFFFFF.toInt())
        }
        val syncBadgeTv = TextView(act).apply {
            text = "HQ · Sync"
            textSize = 10.5f
            typeface = fontMedium
            setTextColor(0xB8FFFFFF.toInt())
            gravity = Gravity.CENTER
            setPadding(act.dp(8), act.dp(2), act.dp(8), act.dp(2))
            background = GradientDrawable().apply {
                cornerRadius = act.dp(8).toFloat()
                setColor(0x1AFFFFFF)
            }
        }
        val remainingTv = TextView(act).apply {
            text = formatRemaining(0L, t.durationSec * 1000L)
            textSize = 11.5f
            typeface = fontMedium
            setTextColor(0x99FFFFFF.toInt())
            gravity = Gravity.END
        }
        timeRow.addView(elapsedTv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        timeRow.addView(syncBadgeTv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        timeRow.addView(remainingTv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(timeRow)

        // Transport row: ⏮ (44dp) · ▶/⏸ (56dp) · ⏭ (44dp)
        val transportRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(act.dp(24), act.dp(6), act.dp(24), act.dp(6))
        }
        val prevBtn = ImageView(act).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(act.dp(8), act.dp(8), act.dp(8), act.dp(8))
            setImageResource(R.drawable.ic_skip_previous)
            imageTintList = ColorStateList.valueOf(0xEEFFFFFF.toInt())
            contentDescription = "Предыдущий трек"
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                Playback.previous(act)
            }
        }
        val playPauseBtn = ImageView(act).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(act.dp(10), act.dp(10), act.dp(10), act.dp(10))
            setImageResource(R.drawable.ic_pause)
            imageTintList = ColorStateList.valueOf(Color.WHITE)
            contentDescription = "Воспроизведение / Пауза"
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                Playback.controller(act) { c ->
                    if (c.isPlaying) c.pause() else c.play()
                }
            }
        }
        val nextBtn = ImageView(act).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(act.dp(8), act.dp(8), act.dp(8), act.dp(8))
            setImageResource(R.drawable.ic_skip_next)
            imageTintList = ColorStateList.valueOf(0xEEFFFFFF.toInt())
            contentDescription = "Следующий трек"
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                Playback.next(act)
            }
        }
        transportRow.addView(prevBtn, LinearLayout.LayoutParams(act.dp(44), act.dp(44)))
        transportRow.addView(playPauseBtn, LinearLayout.LayoutParams(act.dp(56), act.dp(56)).apply {
            marginStart = act.dp(28)
            marginEnd = act.dp(28)
        })
        transportRow.addView(nextBtn, LinearLayout.LayoutParams(act.dp(44), act.dp(44)))
        root.addView(transportRow)

        // Bottom utility row: −0.5с · +0.5с · Цитата · Копировать
        val utilRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(act.dp(16), act.dp(4), act.dp(16), act.dp(14))
        }
        fun styleUtilPill(tv: TextView, active: Boolean) {
            tv.background = GradientDrawable().apply {
                cornerRadius = act.dp(14).toFloat()
                if (active) {
                    setColor(0x3DFFFFFF)
                    setStroke(act.dp(1), 0x80FFFFFF.toInt())
                } else {
                    setColor(0x1CFFFFFF)
                    setStroke(act.dp(1), 0x22FFFFFF)
                }
            }
        }
        fun utilPill(label: String, active: Boolean = false): TextView = TextView(act).apply {
            text = label
            textSize = 12f
            typeface = fontMedium
            setTextColor(0xEBFFFFFF.toInt())
            gravity = Gravity.CENTER
            setPadding(act.dp(12), act.dp(6), act.dp(12), act.dp(6))
            styleUtilPill(this, active)
        }

        val initialOffset = LyricsSyncEngine.offsetMs(act, t)
        val offsetMinusBtn = utilPill("−0.5с", active = initialOffset < 0L)
        val offsetPlusBtn = utilPill("+0.5с", active = initialOffset > 0L)
        val quoteBtn = utilPill("Цитата")
        val copyBtn = utilPill("Копировать")

        fun utilLp(first: Boolean) = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply {
            if (!first) marginStart = act.dp(8)
        }
        utilRow.addView(offsetMinusBtn, utilLp(true))
        utilRow.addView(offsetPlusBtn, utilLp(false))
        utilRow.addView(quoteBtn, utilLp(false))
        utilRow.addView(copyBtn, utilLp(false))
        root.addView(utilRow)

        // State
        var lineRows: List<View> = emptyList()
        var linePrimary: List<TextView> = emptyList()
        var lineSub: List<TextView?> = emptyList()
        var synced: List<Lyrics.Line> = emptyList()
        var translatedSynced: List<Lyrics.Line>? = null
        var plainText = ""
        var translatedText: String? = null
        var showingTranslated = false
        var isAutoSynced = false
        var lastActive = -1
        var userScrollUntilMs = 0L
        var isScrubbing = false
        var controller: MediaController? = null

        fun durationMs(): Long {
            val ctrlDur = controller?.duration?.takeIf { it > 0L }
            return ctrlDur ?: (t.durationSec * 1000L).takeIf { it > 0L } ?: 0L
        }

        fun updateSyncBadge(offsetMs: Long = LyricsSyncEngine.offsetMs(act, t)) {
            val base = when {
                synced.isEmpty() -> "Текст"
                isAutoSynced -> "Авто-синхр"
                else -> "HQ · Sync"
            }
            syncBadgeTv.text = if (offsetMs != 0L) "$base · ${LyricsSyncEngine.formatOffset(offsetMs)}" else base
        }

        fun shareQuote(snippet: String) {
            if (snippet.isBlank()) return
            runCatching {
                val file = renderQuoteCard(act, t, snippet)
                val uri = FileProvider.getUriForFile(act, act.packageName + ".files", file)
                val intent = Intent(Intent.ACTION_SEND)
                    .setType("image/png")
                    .putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                act.startActivity(Intent.createChooser(intent, "Поделиться цитатой"))
            }.onFailure { act.auraSnack("Не удалось создать карточку") }
        }

        scroll.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                    userScrollUntilMs = SystemClock.elapsedRealtime() + USER_SCROLL_PAUSE_MS
                }
            }
            false
        }

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val dur = durationMs()
                if (dur > 0L) {
                    val target = (dur * progress / 1000L).coerceIn(0L, dur)
                    elapsedTv.text = formatTime(target)
                    remainingTv.text = formatRemaining(target, dur)
                }
            }

            override fun onStartTrackingTouch(sb: SeekBar?) {
                isScrubbing = true
            }

            override fun onStopTrackingTouch(sb: SeekBar?) {
                isScrubbing = false
                val dur = durationMs()
                if (dur > 0L && sb != null) {
                    val target = (dur * sb.progress / 1000L).coerceIn(0L, dur)
                    userScrollUntilMs = 0L
                    seek(target)
                }
            }
        })

        fun applyLineStyle(index: Int, active: Boolean, animate: Boolean) {
            val prim = linePrimary.getOrNull(index) ?: return
            val sub = lineSub.getOrNull(index)
            val targetAlpha = if (active) 1f else 0.28f
            val targetSize = if (active) 27f else 23f
            prim.setTextSize(TypedValue.COMPLEX_UNIT_SP, targetSize)
            if (animate) {
                prim.animate().alpha(targetAlpha).setDuration(220L).start()
            } else {
                prim.animate().cancel()
                prim.alpha = targetAlpha
            }
            if (sub != null) {
                val subAlpha = if (active) 1f else 0.24f
                val subSize = if (active) 16f else 14f
                sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, subSize)
                sub.setTextColor(if (active) 0xCCFFFFFF.toInt() else Color.WHITE)
                if (animate) {
                    sub.animate().alpha(subAlpha).setDuration(220L).start()
                } else {
                    sub.animate().cancel()
                    sub.alpha = subAlpha
                }
            }
        }

        val ticker = object : Runnable {
            override fun run() {
                if (!dlg.isShowing) return
                val posMs = position().coerceAtLeast(0L)
                val durMs = durationMs()

                controller?.let { c ->
                    playPauseBtn.setImageResource(if (c.isPlaying) R.drawable.ic_pause else R.drawable.ic_play_arrow)
                }

                if (!isScrubbing) {
                    elapsedTv.text = formatTime(posMs)
                    remainingTv.text = formatRemaining(posMs, durMs)
                    if (durMs > 0L) {
                        seekBar.progress = ((posMs * 1000L) / durMs).toInt().coerceIn(0, 1000)
                    }
                }

                if (synced.isNotEmpty() && lineRows.isNotEmpty()) {
                    val effectivePos = posMs + 300L + LyricsSyncEngine.offsetMs(act, t)
                    val idx = synced.indexOfLast { it.timeMs <= effectivePos }
                    if (idx != lastActive) {
                        if (lastActive >= 0) applyLineStyle(lastActive, active = false, animate = true)
                        if (idx >= 0) {
                            applyLineStyle(idx, active = true, animate = true)
                            val row = lineRows.getOrNull(idx)
                            if (row != null && SystemClock.elapsedRealtime() >= userScrollUntilMs) {
                                val targetY = (row.top - (scroll.height - row.height) / 2).coerceAtLeast(0)
                                scroll.smoothScrollTo(0, targetY)
                            }
                        }
                        lastActive = idx
                    }
                }
                scroll.postDelayed(this, TICK_INTERVAL_MS)
            }
        }

        fun showPlain(text: String) {
            lyricsList.removeAllViews()
            lineRows = emptyList()
            linePrimary = emptyList()
            lineSub = emptyList()
            lastActive = -1
            lyricsList.addView(TextView(act).apply {
                this.text = text
                setTextIsSelectable(true)
                typeface = fontBold
                textSize = 21f
                setTextColor(0xE6FFFFFF.toInt())
                setLineSpacing(act.dp(4).toFloat(), 1.28f)
                gravity = Gravity.START
            })
        }

        fun renderSyncedLines() {
            lyricsList.removeAllViews()
            lastActive = -1
            val rows = ArrayList<View>(synced.size)
            val prims = ArrayList<TextView>(synced.size)
            val subs = ArrayList<TextView?>(synced.size)
            val trList = if (showingTranslated) translatedSynced else null

            synced.forEachIndexed { idx, line ->
                val origText = line.text.ifEmpty { "♪" }
                val trText = trList?.getOrNull(idx)?.text?.trim().orEmpty()
                val container = LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.START
                    setPadding(0, act.dp(10), 0, act.dp(10))
                    setOnClickListener {
                        it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        userScrollUntilMs = 0L
                        seek((line.timeMs - LyricsSyncEngine.offsetMs(act, t)).coerceAtLeast(0L))
                    }
                    setOnLongClickListener {
                        it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        val quoteText = if (showingTranslated && trText.isNotBlank()) trText else origText
                        shareQuote(quoteText)
                        true
                    }
                }
                val hasTranslation = trText.isNotBlank() && !trText.equals(origText.trim(), ignoreCase = true)
                val prim = TextView(act).apply {
                    text = if (hasTranslation) trText else origText
                    textSize = 23f
                    typeface = fontBold
                    setTextColor(Color.WHITE)
                    alpha = 0.28f
                    gravity = Gravity.START
                    setLineSpacing(0f, 1.14f)
                }
                container.addView(prim)

                val subView = if (hasTranslation) {
                    TextView(act).apply {
                        text = origText
                        textSize = 14f
                        typeface = fontMedium
                        setTextColor(Color.WHITE)
                        alpha = 0.24f
                        gravity = Gravity.START
                        setPadding(0, act.dp(4), 0, 0)
                        setLineSpacing(0f, 1.18f)
                    }.also { container.addView(it) }
                } else {
                    null
                }

                lyricsList.addView(container, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ))
                rows += container
                prims += prim
                subs += subView
            }

            lineRows = rows
            linePrimary = prims
            lineSub = subs
        }

        fun renderCurrentView() {
            if (synced.isNotEmpty()) {
                renderSyncedLines()
                scroll.removeCallbacks(ticker)
                scroll.post(ticker)
            } else {
                val text = if (showingTranslated && !translatedText.isNullOrBlank()) translatedText!! else plainText
                showPlain(text.ifBlank { "Текст не нашёлся." })
            }
        }

        // Translation button (文A): tap toggles Russian translation; long-press toggles in-player translation
        translateBtn.setOnClickListener {
            if (plainText.isBlank() && synced.isEmpty()) return@setOnClickListener
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            if (showingTranslated) {
                showingTranslated = false
                styleTranslateBtn(active = false)
                renderCurrentView()
                return@setOnClickListener
            }

            if (synced.isNotEmpty()) {
                val cached = translatedSynced ?: LyricsTranslator.cached(t)?.takeIf { it.size == synced.size }
                if (cached != null) {
                    translatedSynced = cached
                    showingTranslated = true
                    styleTranslateBtn(active = true)
                    renderCurrentView()
                    return@setOnClickListener
                }
                styleTranslateBtn(active = false, loading = true)
                thread {
                    val tr = LyricsTranslator.translateSynced(t, synced)
                    act.runOnUiThread {
                        if (act.isFinishing || act.isDestroyed || !dlg.isShowing) return@runOnUiThread
                        if (!tr.isNullOrEmpty()) {
                            translatedSynced = tr
                            showingTranslated = true
                            styleTranslateBtn(active = true)
                            renderCurrentView()
                            if (LyricsTranslator.isEnabledInPlayer(act)) onVisibilityChanged()
                        } else {
                            styleTranslateBtn(active = false)
                            act.auraSnack("Не удалось перевести текст")
                        }
                    }
                }
                return@setOnClickListener
            }

            translatedText?.let {
                showingTranslated = true
                styleTranslateBtn(active = true)
                renderCurrentView()
                return@setOnClickListener
            }
            styleTranslateBtn(active = false, loading = true)
            thread {
                val tr = LyricsTranslator.translatePlain(plainText)
                act.runOnUiThread {
                    if (act.isFinishing || act.isDestroyed || !dlg.isShowing) return@runOnUiThread
                    if (!tr.isNullOrBlank()) {
                        translatedText = tr
                        showingTranslated = true
                        styleTranslateBtn(active = true)
                        renderCurrentView()
                    } else {
                        styleTranslateBtn(active = false)
                        act.auraSnack("Не удалось перевести текст")
                    }
                }
            }
        }

        translateBtn.setOnLongClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            val next = !LyricsTranslator.isEnabledInPlayer(act)
            LyricsTranslator.setEnabledInPlayer(act, next)
            act.auraSnack(if (next) "Перевод в плеере: вкл" else "Перевод в плеере: выкл")
            onVisibilityChanged()
            true
        }

        // Timing offset controls
        fun applyOffsetChange(nextOffset: Long) {
            styleUtilPill(offsetMinusBtn, nextOffset < 0L)
            styleUtilPill(offsetPlusBtn, nextOffset > 0L)
            updateSyncBadge(nextOffset)
            act.auraSnack("Синхронизация: ${LyricsSyncEngine.formatOffset(nextOffset)}")
            onVisibilityChanged()
            scroll.removeCallbacks(ticker)
            scroll.post(ticker)
        }

        offsetMinusBtn.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            applyOffsetChange(LyricsSyncEngine.shiftOffsetMs(act, t, -500L))
        }
        offsetPlusBtn.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            applyOffsetChange(LyricsSyncEngine.shiftOffsetMs(act, t, 500L))
        }
        val resetOffsetListener = View.OnLongClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            LyricsSyncEngine.resetOffset(act, t)
            applyOffsetChange(0L)
            true
        }
        offsetMinusBtn.setOnLongClickListener(resetOffsetListener)
        offsetPlusBtn.setOnLongClickListener(resetOffsetListener)

        // Quote card button
        quoteBtn.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            val sourceLines = if (showingTranslated && !translatedSynced.isNullOrEmpty()) translatedSynced!! else synced
            val snippet = if (sourceLines.isNotEmpty()) {
                val start = lastActive.coerceAtLeast(0)
                sourceLines.drop(start).take(4).map { it.text }.filter { it.isNotBlank() }.joinToString("\n")
            } else {
                val srcPlain = if (showingTranslated && !translatedText.isNullOrBlank()) translatedText!! else plainText
                srcPlain.lines().filter { it.isNotBlank() }.take(4).joinToString("\n")
            }
            if (snippet.isNotBlank()) shareQuote(snippet)
        }

        // Copy lyrics button
        copyBtn.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            val textToCopy = when {
                showingTranslated && !translatedSynced.isNullOrEmpty() ->
                    translatedSynced!!.joinToString("\n") { it.text }
                showingTranslated && !translatedText.isNullOrBlank() ->
                    translatedText!!
                plainText.isNotBlank() ->
                    plainText
                synced.isNotEmpty() ->
                    synced.joinToString("\n") { it.text }
                else -> ""
            }
            if (textToCopy.isBlank()) return@setOnClickListener
            val cm = act.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("${t.artist} — ${t.title}", textToCopy))
            act.auraSnack("Текст скопирован")
        }

        dlg.setContentView(root)
        dlg.setOnShowListener {
            val sheet = dlg.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            if (sheet != null) {
                sheet.setBackgroundColor(Color.TRANSPARENT)
                sheet.layoutParams = sheet.layoutParams.apply { height = sheetHeight }
            }
            dlg.behavior.state = BottomSheetBehavior.STATE_EXPANDED
            dlg.behavior.skipCollapsed = true
            dlg.behavior.peekHeight = sheetHeight
            Playback.controller(act) { c ->
                if (dlg.isShowing) {
                    controller = c
                    playPauseBtn.setImageResource(if (c.isPlaying) R.drawable.ic_pause else R.drawable.ic_play_arrow)
                }
            }
            scroll.post(ticker)
        }
        dlg.setOnDismissListener {
            scroll.removeCallbacks(ticker)
            controller = null
        }
        dlg.show()

        fun loadForCurrentTrack(isSwitch: Boolean) {
            val gen = ++loadGen
            val target = t
            if (isSwitch) {
                titleTv.text = target.title
                artistTv.text = target.artist
                paintFavorite(Library.isSaved(target))
                coverIv.tag = null
                Images.intoTrack(coverIv, target, R.drawable.ph_cover) { bmp ->
                    if (act.isFinishing || act.isDestroyed || !dlg.isShowing || gen != loadGen) return@intoTrack
                    val dom = Images.dominant(bmp)
                    root.background = makeAtmosphericBg(dom, initialC2)
                }
                lyricsList.removeAllViews()
                lineRows = emptyList()
                linePrimary = emptyList()
                lineSub = emptyList()
                synced = emptyList()
                translatedSynced = null
                plainText = ""
                translatedText = null
                isAutoSynced = false
                lastActive = -1
                userScrollUntilMs = 0L
                scroll.scrollTo(0, 0)
                progressIndicator.isVisible = true
                val off = LyricsSyncEngine.offsetMs(act, target)
                styleUtilPill(offsetMinusBtn, off < 0L)
                styleUtilPill(offsetPlusBtn, off > 0L)
                updateSyncBadge(off)
                if (!showingTranslated) styleTranslateBtn(active = false)
            }
            thread {
                val r = runCatching { Lyrics.find(target) }.getOrNull()
                act.runOnUiThread {
                    if (act.isFinishing || act.isDestroyed || !dlg.isShowing || gen != loadGen) return@runOnUiThread
                    progressIndicator.isVisible = false
                    if (r == null) {
                        updateSyncBadge()
                        showPlain("Текст не нашёлся.")
                        return@runOnUiThread
                    }
                    plainText = r.text.ifBlank { r.synced.joinToString("\n") { it.text } }
                    if (r.synced.isNotEmpty()) {
                        synced = r.synced
                        isAutoSynced = false
                    } else if (plainText.isNotBlank()) {
                        val durMs = durationMs().takeIf { it > 0L } ?: 180_000L
                        synced = LyricsSyncEngine.estimateSyncedLines(plainText, durMs)
                        isAutoSynced = synced.isNotEmpty()
                    } else {
                        synced = emptyList()
                        isAutoSynced = false
                    }
                    updateSyncBadge()
                    translatedSynced = LyricsTranslator.cached(target)?.takeIf { it.size == synced.size }
                    if (showingTranslated && translatedSynced == null && (synced.isNotEmpty() || plainText.isNotBlank())) {
                        // Автоматически переводим новый трек, если перевод был включён
                        showingTranslated = false
                        renderCurrentView()
                        translateBtn.performClick()
                    } else {
                        renderCurrentView()
                    }
                }
            }
        }

        // Отслеживаем смену трека, пока открыт экран текста (кнопки ⏮/⏭ или автопереход)
        val trackWatcher = object : Runnable {
            override fun run() {
                if (!dlg.isShowing) return
                controller?.let { c ->
                    val m = c.mediaMetadata
                    val mt = m.title?.toString()?.trim().orEmpty()
                    val ma = m.artist?.toString()?.trim().orEmpty()
                    if (mt.isNotBlank()) {
                        val next = Track(
                            mt,
                            ma,
                            durationSec = (c.duration.takeIf { it > 0L }?.div(1000L)?.toInt()) ?: 0,
                            cover = m.artworkUri?.toString(),
                        )
                        val nextKey = Library.key(next)
                        if (nextKey != trackKey) {
                            t = next
                            trackKey = nextKey
                            loadForCurrentTrack(isSwitch = true)
                        }
                    }
                }
                scroll.postDelayed(this, 300L)
            }
        }
        scroll.postDelayed(trackWatcher, 350L)
        dlg.setOnDismissListener {
            scroll.removeCallbacks(ticker)
            scroll.removeCallbacks(trackWatcher)
            controller = null
        }
        loadForCurrentTrack(isSwitch = false)
    }

    /**
     * Pure helper: blends two accent colors with deep dark tones so white lyrics always retain
     * high contrast while preserving an Apple Music-like atmospheric tint.
     */
    internal fun buildAtmosphericColors(topAccent: Int, bottomAccent: Int): IntArray {
        val top = blendArgb(topAccent, DEEP_BASE_COLOR, 0.58f)
        val mid = blendArgb(bottomAccent, DEEP_BASE_COLOR, 0.72f)
        val bottom = blendArgb(bottomAccent, DEEP_BOTTOM_COLOR, 0.86f)
        return intArrayOf(top, mid, bottom)
    }

    internal fun blendArgb(from: Int, to: Int, ratio: Float): Int {
        val t = ratio.coerceIn(0f, 1f)
        val inv = 1f - t
        val a = (((from ushr 24) and 0xFF) * inv + ((to ushr 24) and 0xFF) * t).toInt().coerceIn(0, 255)
        val r = (((from ushr 16) and 0xFF) * inv + ((to ushr 16) and 0xFF) * t).toInt().coerceIn(0, 255)
        val g = (((from ushr 8) and 0xFF) * inv + ((to ushr 8) and 0xFF) * t).toInt().coerceIn(0, 255)
        val b = ((from and 0xFF) * inv + (to and 0xFF) * t).toInt().coerceIn(0, 255)
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    internal fun formatTime(ms: Long): String {
        val totalSec = (ms.coerceAtLeast(0L) / 1000L)
        val min = totalSec / 60L
        val sec = totalSec % 60L
        return "$min:${sec.toString().padStart(2, '0')}"
    }

    internal fun formatRemaining(posMs: Long, durMs: Long): String {
        if (durMs <= 0L) return "-0:00"
        val rem = (durMs - posMs).coerceAtLeast(0L)
        return "-${formatTime(rem)}"
    }

    private fun renderQuoteCard(act: Activity, t: Track, quote: String): File {
        val w = 1080
        val h = 1350
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val coverBmp = Images.cached(t.cover)
        val dom = coverBmp?.let { Images.dominant(it) } ?: 0xFF281845.toInt()
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w.toFloat(), h.toFloat(),
                intArrayOf(dom, 0xFF100E1B.toInt(), DEEP_BOTTOM_COLOR), null, Shader.TileMode.CLAMP,
            )
        }
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bg)

        val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x26000000 }
        c.drawRoundRect(RectF(64f, 160f, w - 64f, 1180f), 44f, 44f, cardPaint)

        if (coverBmp != null) {
            val dst = RectF(112f, 215f, 252f, 355f)
            val path = Path().apply { addRoundRect(dst, 24f, 24f, Path.Direction.CW) }
            c.save(); c.clipPath(path)
            c.drawBitmap(coverBmp, null, dst, Paint(Paint.FILTER_BITMAP_FLAG))
            c.restore()
        }
        val titleX = if (coverBmp != null) 284f else 112f
        val pTitle = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; textSize = 44f; typeface = Typeface.DEFAULT_BOLD
        }
        val pArtist = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xB8FFFFFF.toInt(); textSize = 34f
        }
        c.drawText(t.title.take(28), titleX, 276f, pTitle)
        c.drawText(t.artist.take(32), titleX, 330f, pArtist)

        val pQuote = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; textSize = 54f; typeface = Typeface.DEFAULT_BOLD
        }
        var y = 480f
        for (rawLine in quote.lines().take(5)) {
            val words = rawLine.trim().split(" ")
            var cur = ""
            for (word in words) {
                val cand = if (cur.isEmpty()) word else "$cur $word"
                if (pQuote.measureText(cand) > w - 224f && cur.isNotEmpty()) {
                    c.drawText(cur, 112f, y, pQuote); y += 74f; cur = word
                } else cur = cand
            }
            if (cur.isNotEmpty()) { c.drawText(cur, 112f, y, pQuote); y += 84f }
            if (y > 1060f) break
        }

        c.drawText(
            "SoundAura",
            112f,
            1130f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0x88FFFFFF.toInt(); textSize = 30f; typeface = Typeface.DEFAULT_BOLD
            },
        )
        val dir = File(act.cacheDir, "share/cards").apply { mkdirs() }
        val out = File(dir, "quote.png")
        out.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 95, it) }
        return out
    }
}
