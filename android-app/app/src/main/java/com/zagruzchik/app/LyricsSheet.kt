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
import android.graphics.drawable.GradientDrawable
import android.os.Build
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
import android.widget.TextView
import androidx.core.content.FileProvider
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.widget.NestedScrollView
import androidx.media3.session.MediaController
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.progressindicator.CircularProgressIndicator
import java.io.File
import kotlin.concurrent.thread

/**
 * SoundAura 20.0 — Полноэкранный экран текста песни в эстетике Apple Music.
 *
 * Возможности:
 * - Полноэкранный атмосферный вертикальный градиент на основе обложки и палитры Aura.
 * - Верхняя шапка: скруглённая обложка, трек/артист (тап — к началу текста), избранное и закрытие.
 * - Изолированные зоны жестов: свайп вниз по тексту всегда скроллит текст, закрытие — за пилюлю/шапку.
 * - Умная пауза автоскролла (10с) и плавающая капсула «↑/↓ К текущей строке».
 * - Крупные выровненные по левому краю строки караоке с переводом сверху и оригиналом снизу.
 * - Тап по строке — перемотка; долгое нажатие — создание карточки-цитаты.
 * - Плавающие кнопки «文A» (синхронный перевод на русский) и «Минус» (приглушение вокала).
 * - Нижний мини-транспорт: WaveSeekView, время, раскрывающийся бейдж синхронизации («−0.5с» / «+0.5с»),
 *   ⏮ ▶/⏸ ⏭, «Цитата», «Копировать».
 * - Авто-синхронизация обычных текстов через [LyricsSyncEngine.estimateSyncedLines].
 */
object LyricsSheet {

    private const val DEEP_BASE_COLOR = 0xFF100E18.toInt()
    private const val DEEP_BOTTOM_COLOR = 0xFF0A0912.toInt()
    private const val USER_SCROLL_PAUSE_MS = 10_000L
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

        val topCornerRadius = act.dp(28).toFloat()
        fun makeAtmosphericBg(topAccent: Int, bottomAccent: Int): GradientDrawable {
            val colors = buildAtmosphericColors(topAccent, bottomAccent)
            return GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, colors).apply {
                cornerRadii = floatArrayOf(
                    topCornerRadius, topCornerRadius,
                    topCornerRadius, topCornerRadius,
                    0f, 0f,
                    0f, 0f,
                )
                setStroke(act.dp(1).coerceAtLeast(1), 0x388B5CF6)
                alpha = 0xEB
            }
        }

        val initialC1 = AuraColors.c1(act)
        val initialC2 = AuraColors.c2(act)

        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.TRANSPARENT)
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, sheetHeight)
        }

        // Only top drag pill and header enable BottomSheet dragging
        val enableDragOnTouch = View.OnTouchListener { _, ev ->
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
                dlg.behavior.isDraggable = true
            }
            false
        }

        // 1. Subtle centered drag pill (40dp × 4dp, cosmic glass tint) in generous touch zone
        val dragPillZone = FrameLayout(act).apply {
            setPadding(0, act.dp(10), 0, act.dp(10))
            setOnTouchListener(enableDragOnTouch)
            addView(View(act).apply {
                background = GradientDrawable().apply {
                    cornerRadius = act.dp(2).toFloat()
                    setColor(0x58C4B5FD)
                }
            }, FrameLayout.LayoutParams(act.dp(40), act.dp(4), Gravity.CENTER))
        }
        root.addView(dragPillZone, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // 2. Apple Music Top Header
        val header = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(act.dp(20), act.dp(2), act.dp(20), act.dp(10))
            setOnTouchListener(enableDragOnTouch)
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
            setOnTouchListener(enableDragOnTouch)
        }
        val waveSeek = WaveSeekView(act).apply {
            seed = (t.title + t.artist).hashCode()
            accent = initialC1
            contentDescription = "Перемотка"
        }
        fun loadRealWave(target: Track) {
            val s = (target.title + target.artist).hashCode()
            val localUri = Library.localFor(target)?.uri?.let { android.net.Uri.parse(it) }
            val localPath = TrackWaveform.resolveLocalPath(act, target, localUri)
            TrackWaveform.load(act, Library.key(target), localPath) { samples ->
                if (waveSeek.seed == s) waveSeek.setSamples(samples)
            }
        }
        loadRealWave(t)
        Images.intoTrack(coverIv, t, R.drawable.ph_cover) { bmp ->
            if (act.isFinishing || act.isDestroyed || !dlg.isShowing) return@intoTrack
            val dom = Images.dominant(bmp)
            root.background = makeAtmosphericBg(dom, initialC2)
            waveSeek.accent = Images.accent(bmp)
        }
        header.addView(coverIv, LinearLayout.LayoutParams(act.dp(46), act.dp(46)))

        val titleCol = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            isFocusable = true
            setOnTouchListener(enableDragOnTouch)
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
            setPadding(act.dp(10), act.dp(10), act.dp(10), act.dp(10))
            setBackgroundResource(R.drawable.bg_glass_circle)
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
        header.addView(favBtn, LinearLayout.LayoutParams(act.dp(44), act.dp(44)))

        val closeBtn = ImageView(act).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(act.dp(10), act.dp(10), act.dp(10), act.dp(10))
            setImageResource(R.drawable.ic_close)
            imageTintList = ColorStateList.valueOf(0xEEFFFFFF.toInt())
            setBackgroundResource(R.drawable.bg_glass_circle)
            contentDescription = "Закрыть"
            setOnClickListener { dlg.dismiss() }
        }
        header.addView(closeBtn, LinearLayout.LayoutParams(act.dp(44), act.dp(44)).apply {
            marginStart = act.dp(8)
        })

        root.addView(header)

        // State declared early so scroll gesture & jump capsule can access it cleanly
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
        var offsetControlsVisible = false

        // 3. Bold Left-Aligned Apple Music Lyrics Body (weight = 1)
        val bodyContainer = FrameLayout(act)
        val progressIndicator = CircularProgressIndicator(act).apply {
            isIndeterminate = true
            setIndicatorColor(Color.WHITE)
            trackColor = 0x26FFFFFF
        }
        val scroll = object : NestedScrollView(act) {
            override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        parent?.requestDisallowInterceptTouchEvent(true)
                        dlg.behavior.isDraggable = false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        parent?.requestDisallowInterceptTouchEvent(true)
                        dlg.behavior.isDraggable = false
                        userScrollUntilMs = SystemClock.elapsedRealtime() + USER_SCROLL_PAUSE_MS
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        val handled = super.dispatchTouchEvent(ev)
                        dlg.behavior.isDraggable = true
                        return handled
                    }
                }
                return super.dispatchTouchEvent(ev)
            }
        }.apply {
            isVerticalScrollBarEnabled = false
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(act.dp(40))
            overScrollMode = View.OVER_SCROLL_NEVER
            isFillViewport = true
            isNestedScrollingEnabled = false
        }
        val lyricsList = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.START
            setPadding(act.dp(24), act.dp(48), act.dp(24), act.dp(160))
        }
        scroll.addView(lyricsList, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        bodyContainer.addView(scroll, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // Floating «К текущей строке» capsule overlaid at bottom of lyrics area
        val jumpToCurrentBtn = TextView(act).apply {
            visibility = View.GONE
            text = "↓ К текущей строке"
            textSize = 12.5f
            typeface = fontMedium
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(act.dp(14), act.dp(7), act.dp(14), act.dp(7))
            elevation = act.dp(4).toFloat()
            background = GradientDrawable().apply {
                cornerRadius = act.dp(Ui.RADIUS_L).toFloat()
                setColor(0xCC1A172B.toInt())
                setStroke(act.dp(1), 0x55A78BFA)
            }
        }
        bodyContainer.addView(
            jumpToCurrentBtn,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                bottomMargin = act.dp(10)
            },
        )
        bodyContainer.addView(progressIndicator, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.CENTER
        })
        root.addView(bodyContainer, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        fun updateJumpToCurrentBtn() {
            val now = SystemClock.elapsedRealtime()
            val row = if (now < userScrollUntilMs && lastActive >= 0) lineRows.getOrNull(lastActive) else null
            if (row == null || scroll.height <= 0) {
                jumpToCurrentBtn.isVisible = false
                return
            }
            val dir = jumpDirectionForActiveRow(scroll.scrollY, scroll.height, row.top, row.bottom)
            when {
                dir < 0 -> {
                    jumpToCurrentBtn.text = "↑ К текущей строке"
                    jumpToCurrentBtn.isVisible = true
                }
                dir > 0 -> {
                    jumpToCurrentBtn.text = "↓ К текущей строке"
                    jumpToCurrentBtn.isVisible = true
                }
                else -> {
                    jumpToCurrentBtn.isVisible = false
                }
            }
        }

        jumpToCurrentBtn.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            userScrollUntilMs = 0L
            jumpToCurrentBtn.isVisible = false
            val row = lineRows.getOrNull(lastActive)
            if (row != null) {
                val targetY = (row.top - (scroll.height - row.height) / 2).coerceAtLeast(0)
                scroll.smoothScrollTo(0, targetY)
            }
        }

        // Tap title/artist in header to jump to top of lyrics
        titleCol.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            userScrollUntilMs = SystemClock.elapsedRealtime() + USER_SCROLL_PAUSE_MS
            scroll.smoothScrollTo(0, 0)
            updateJumpToCurrentBtn()
        }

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
            translateBtn.isEnabled = !loading
            translateBtn.text = if (loading) "…" else "文A"
            translateBtn.alpha = if (loading) 0.7f else 1f
            translateBtn.background = circleGlassBg(if (active) 0xEEFFFFFF.toInt() else 0x24FFFFFF)
            translateBtn.setTextColor(if (active) 0xFF14141C.toInt() else 0xE6FFFFFF.toInt())
        }
        styleTranslateBtn(active = false)
        floatingRow.addView(translateBtn, LinearLayout.LayoutParams(act.dp(46), act.dp(46)))

        floatingRow.addView(View(act), LinearLayout.LayoutParams(0, 1, 1f))

        val vocalBtn = ImageView(act).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(act.dp(11), act.dp(11), act.dp(11), act.dp(11))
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
        floatingRow.addView(vocalBtn, LinearLayout.LayoutParams(act.dp(46), act.dp(46)))

        root.addView(floatingRow)

        // 5. Bottom Mini-Transport — фирменная волна WaveSeekView + кнопки основного плеера SoundAura
        root.addView(waveSeek, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, act.dp(40)).apply {
            marginStart = act.dp(20)
            marginEnd = act.dp(20)
            topMargin = act.dp(2)
            bottomMargin = act.dp(4)
        })

        // Time row: elapsed left · quality/sync pill center · remaining right
        val timeRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(act.dp(24), 0, act.dp(24), act.dp(4))
        }
        val elapsedTv = TextView(act).apply {
            text = "0:00"
            textSize = 12.5f
            typeface = fontMedium
            setTextColor(AuraDesign.TEXT_SECONDARY)
        }
        val syncBadgeTv = TextView(act).apply {
            text = "HQ · Sync ▾"
            textSize = 12f
            typeface = fontMedium
            setTextColor(AuraDesign.TEXT_PRIMARY)
            gravity = Gravity.CENTER
            minHeight = act.dp(32)
            setPadding(act.dp(12), act.dp(4), act.dp(12), act.dp(4))
            background = GradientDrawable().apply {
                cornerRadius = act.dp(16).toFloat()
                setColor(0x26FFFFFF)
            }
        }
        val remainingTv = TextView(act).apply {
            text = formatRemaining(0L, t.durationSec * 1000L)
            textSize = 12.5f
            typeface = fontMedium
            setTextColor(AuraDesign.TEXT_SECONDARY)
            gravity = Gravity.END
        }
        timeRow.addView(elapsedTv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        timeRow.addView(syncBadgeTv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        timeRow.addView(remainingTv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(timeRow)

        // Фирменная строка управления — 1-в-1 стиль основного плеера (bg_icon_ghost + bg_play_hero)
        fun springTap(v: View) {
            v.animate().cancel()
            v.scaleX = 0.88f; v.scaleY = 0.88f
            v.animate().scaleX(1f).scaleY(1f).setDuration(180L)
                .setInterpolator(android.view.animation.OvershootInterpolator(2.0f)).start()
        }
        val transportRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(act.dp(24), act.dp(6), act.dp(24), act.dp(6))
        }
        val prevBtn = ImageView(act).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setBackgroundResource(R.drawable.bg_icon_ghost)
            setPadding(act.dp(10), act.dp(10), act.dp(10), act.dp(10))
            setImageResource(R.drawable.ic_skip_previous)
            imageTintList = ColorStateList.valueOf(Color.WHITE)
            contentDescription = "Предыдущий трек"
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                springTap(it)
                Playback.previous(act)
            }
        }
        val playPauseBtn = ImageView(act).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setBackgroundResource(R.drawable.bg_play_hero)
            elevation = act.dp(6).toFloat()
            setPadding(act.dp(14), act.dp(14), act.dp(14), act.dp(14))
            setImageResource(R.drawable.ic_pause)
            imageTintList = ColorStateList.valueOf(0xFF111118.toInt())
            contentDescription = "Воспроизведение / Пауза"
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                springTap(it)
                Playback.controller(act) { c ->
                    if (c.isPlaying) c.pause() else c.play()
                }
            }
        }
        val nextBtn = ImageView(act).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setBackgroundResource(R.drawable.bg_icon_ghost)
            setPadding(act.dp(10), act.dp(10), act.dp(10), act.dp(10))
            setImageResource(R.drawable.ic_skip_next)
            imageTintList = ColorStateList.valueOf(Color.WHITE)
            contentDescription = "Следующий трек"
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                springTap(it)
                Playback.next(act)
            }
        }
        val stepPx = act.resources.getDimensionPixelSize(R.dimen.transport_step)
        val primaryPx = act.resources.getDimensionPixelSize(R.dimen.transport_primary)
        val gapPx = act.resources.getDimensionPixelSize(R.dimen.player_control_gap)
        transportRow.addView(prevBtn, LinearLayout.LayoutParams(stepPx, stepPx))
        transportRow.addView(playPauseBtn, LinearLayout.LayoutParams(primaryPx, primaryPx).apply {
            marginStart = gapPx
            marginEnd = gapPx
        })
        transportRow.addView(nextBtn, LinearLayout.LayoutParams(stepPx, stepPx))
        root.addView(transportRow)

        // Bottom utility row: [−0.5с · +0.5с (hidden by default)] · Цитата · Копировать
        val utilRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(act.dp(16), act.dp(4), act.dp(16), act.dp(16))
        }
        val utilBaseBottom = act.dp(16)
        ViewCompat.setOnApplyWindowInsetsListener(utilRow) { v, insets ->
            val navBottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            v.setPadding(v.paddingLeft, v.paddingTop, v.paddingRight, utilBaseBottom + navBottom)
            insets
        }
        fun styleUtilPill(tv: TextView, active: Boolean) {
            tv.background = GradientDrawable().apply {
                cornerRadius = act.dp(Ui.RADIUS_M).toFloat()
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
            textSize = 13f
            typeface = fontMedium
            setTextColor(0xEBFFFFFF.toInt())
            gravity = Gravity.CENTER
            minHeight = act.dp(38)
            setPadding(act.dp(14), act.dp(7), act.dp(14), act.dp(7))
            styleUtilPill(this, active)
        }

        val initialOffset = LyricsSyncEngine.offsetMs(act, t)
        val offsetMinusBtn = utilPill("−0.5с", active = initialOffset < 0L).apply { isVisible = false }
        val offsetPlusBtn = utilPill("+0.5с", active = initialOffset > 0L).apply { isVisible = false }
        val quoteBtn = utilPill("Цитата")
        val copyBtn = utilPill("Копировать")

        fun utilLp(hasEndGap: Boolean) = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply {
            if (hasEndGap) marginEnd = act.dp(8)
        }
        utilRow.addView(offsetMinusBtn, utilLp(true))
        utilRow.addView(offsetPlusBtn, utilLp(true))
        utilRow.addView(quoteBtn, utilLp(true))
        utilRow.addView(copyBtn, utilLp(false))
        root.addView(utilRow)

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
            val cue = if (offsetControlsVisible) " ▴" else " ▾"
            val label = if (offsetMs != 0L) "$base · ${LyricsSyncEngine.formatOffset(offsetMs)}" else base
            syncBadgeTv.text = label + cue
        }

        syncBadgeTv.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            offsetControlsVisible = !offsetControlsVisible
            offsetMinusBtn.isVisible = offsetControlsVisible
            offsetPlusBtn.isVisible = offsetControlsVisible
            updateSyncBadge()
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

        scroll.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                    dlg.behavior.isDraggable = false
                    userScrollUntilMs = SystemClock.elapsedRealtime() + USER_SCROLL_PAUSE_MS
                }
                MotionEvent.ACTION_UP -> {
                    userScrollUntilMs = SystemClock.elapsedRealtime() + USER_SCROLL_PAUSE_MS
                }
            }
            false
        }
        scroll.setOnScrollChangeListener(NestedScrollView.OnScrollChangeListener { _, _, _, _, _ ->
            updateJumpToCurrentBtn()
        })

        waveSeek.onScrub = { f ->
            isScrubbing = true
            val dur = durationMs()
            if (dur > 0L) {
                val target = (dur * f).toLong().coerceIn(0L, dur)
                elapsedTv.text = formatTime(target)
                remainingTv.text = formatRemaining(target, dur)
            }
        }
        waveSeek.onSeek = { f ->
            isScrubbing = false
            val dur = durationMs()
            if (dur > 0L) {
                userScrollUntilMs = 0L
                jumpToCurrentBtn.isVisible = false
                seek((dur * f).toLong().coerceIn(0L, dur))
            }
        }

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

                if (!waveSeek.isScrubbing && !isScrubbing) {
                    elapsedTv.text = formatTime(posMs)
                    remainingTv.text = formatRemaining(posMs, durMs)
                    if (durMs > 0L) {
                        waveSeek.progress = (posMs.toFloat() / durMs.toFloat()).coerceIn(0f, 1f)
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
                        if (idx >= 0 && DiscordPresence.isEnabled(act) && DiscordPresence.showLyrics(act)) {
                            val lineText = synced.getOrNull(idx)?.text?.trim()
                            if (!lineText.isNullOrBlank()) {
                                DiscordPresence.updateTrack(
                                    ctx = act,
                                    title = t.title,
                                    artist = t.artist,
                                    playing = true,
                                    positionMs = posMs.coerceAtLeast(0L),
                                    durationMs = durMs.coerceAtLeast(0L),
                                    lyricLine = lineText,
                                )
                            }
                        }
                    }
                    updateJumpToCurrentBtn()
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
            jumpToCurrentBtn.isVisible = false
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
                        jumpToCurrentBtn.isVisible = false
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

        fun setTranslation(enabled: Boolean) {
            showingTranslated = enabled
            LyricsTranslator.setEnabledInPlayer(act, enabled)
            styleTranslateBtn(active = enabled)
            onVisibilityChanged()
        }
        translateBtn.setOnClickListener {
            if (plainText.isBlank() && synced.isEmpty()) return@setOnClickListener
            val requestedKey = trackKey
            val requestGen = loadGen
            val original = t
            val lines = synced
            val plain = plainText
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            if (showingTranslated) {
                setTranslation(false)
                renderCurrentView()
                return@setOnClickListener
            }

            if (synced.isNotEmpty()) {
                val cached = translatedSynced ?: LyricsTranslator.cached(t)?.takeIf { it.size == synced.size }
                if (cached != null) {
                    translatedSynced = cached
                    setTranslation(true)
                    renderCurrentView()
                    return@setOnClickListener
                }
                styleTranslateBtn(active = false, loading = true)
                thread {
                    // build 257: частичный перевод показываем сразу,
                    // не ждём все пачки.
                    val tr = LyricsTranslator.translateSynced(original, lines) { partial ->
                        act.runOnUiThread {
                            if (act.isFinishing || act.isDestroyed || !dlg.isShowing ||
                                requestedKey != trackKey || requestGen != loadGen) return@runOnUiThread
                            translatedSynced = partial
                            setTranslation(true)
                            renderCurrentView()
                        }
                    }
                    act.runOnUiThread {
                        if (act.isFinishing || act.isDestroyed || !dlg.isShowing || requestedKey != trackKey || requestGen != loadGen) return@runOnUiThread
                        if (!tr.isNullOrEmpty()) {
                            translatedSynced = tr
                            setTranslation(true)
                            renderCurrentView()

                        } else {
                            styleTranslateBtn(active = false)
                            act.auraSnack("Не удалось перевести текст")
                        }
                    }
                }
                return@setOnClickListener
            }

            translatedText?.let {
                setTranslation(true)
                renderCurrentView()
                return@setOnClickListener
            }
            styleTranslateBtn(active = false, loading = true)
            thread {
                val tr = LyricsTranslator.translatePlain(plain)
                act.runOnUiThread {
                    if (act.isFinishing || act.isDestroyed || !dlg.isShowing || requestedKey != trackKey || requestGen != loadGen) return@runOnUiThread
                    if (!tr.isNullOrBlank()) {
                        translatedText = tr
                        setTranslation(true)
                        renderCurrentView()
                    } else {
                        styleTranslateBtn(active = false)
                        act.auraSnack("Не удалось перевести текст")
                    }
                }
            }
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

        root.minimumHeight = sheetHeight
        dlg.setContentView(root, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, sheetHeight))
        dlg.makeGlassSheet(root) {
            val sheet = dlg.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            if (sheet != null) {
                sheet.layoutParams = sheet.layoutParams.apply { height = sheetHeight }
            }
            root.layoutParams = (root.layoutParams ?: ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, sheetHeight)).apply {
                height = sheetHeight
            }
            dlg.window?.let { w ->
                w.navigationBarColor = Color.TRANSPARENT
                if (Build.VERSION.SDK_INT >= 29) w.isNavigationBarContrastEnforced = false
            }
            root.requestLayout()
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
        dlg.show()

        fun loadForCurrentTrack(isSwitch: Boolean) {
            val gen = ++loadGen
            val target = t
            if (isSwitch) {
                titleTv.text = target.title
                artistTv.text = target.artist
                waveSeek.seed = (target.title + target.artist).hashCode()
                waveSeek.progress = 0f
                loadRealWave(target)
                paintFavorite(Library.isSaved(target))
                coverIv.tag = null
                Images.intoTrack(coverIv, target, R.drawable.ph_cover) { bmp ->
                    if (act.isFinishing || act.isDestroyed || !dlg.isShowing || gen != loadGen) return@intoTrack
                    val dom = Images.dominant(bmp)
                    root.background = makeAtmosphericBg(dom, initialC2)
                    waveSeek.accent = Images.accent(bmp)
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
                jumpToCurrentBtn.isVisible = false
                scroll.scrollTo(0, 0)
                progressIndicator.isVisible = true
                val off = LyricsSyncEngine.offsetMs(act, target)
                styleUtilPill(offsetMinusBtn, off < 0L)
                styleUtilPill(offsetPlusBtn, off > 0L)
                updateSyncBadge(off)
                styleTranslateBtn(active = false)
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
                    showingTranslated = LyricsTranslator.isEnabledInPlayer(act)
                    styleTranslateBtn(showingTranslated)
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
     * Pure helper: returns -1 if the active lyrics row is above the middle band of the viewport,
     * +1 if below, or 0 if already comfortably visible within the middle band.
     */
    internal fun jumpDirectionForActiveRow(
        scrollY: Int,
        viewportHeight: Int,
        rowTop: Int,
        rowBottom: Int,
    ): Int {
        if (viewportHeight <= 0) return 0
        val rowCenter = (rowTop + rowBottom) / 2
        val bandTop = scrollY + (viewportHeight * 0.2f).toInt()
        val bandBottom = scrollY + (viewportHeight * 0.8f).toInt()
        return when {
            rowCenter < bandTop -> -1
            rowCenter > bandBottom -> 1
            else -> 0
        }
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
        val fontBold = ResourcesCompat.getFont(act, R.font.onest_bold) ?: Typeface.DEFAULT_BOLD
        val fontReg = ResourcesCompat.getFont(act, R.font.onest_regular) ?: Typeface.DEFAULT
        val titleX = if (coverBmp != null) 284f else 112f
        val pTitle = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; textSize = 44f; typeface = fontBold
        }
        val pArtist = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xD2FFFFFF.toInt(); textSize = 34f; typeface = fontReg
        }
        c.drawText(t.title.take(28), titleX, 276f, pTitle)
        c.drawText(t.artist.take(32), titleX, 330f, pArtist)

        val pQuote = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; textSize = 54f; typeface = fontBold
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
                color = 0xA8FFFFFF.toInt(); textSize = 30f; typeface = fontBold
            },
        )
        val dir = File(act.cacheDir, "share/cards").apply { mkdirs() }
        val out = File(dir, "quote.png")
        out.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 95, it) }
        return out
    }
}
