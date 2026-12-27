package com.zagruzchik.app

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import androidx.media3.common.C
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import com.google.android.material.color.MaterialColors
import com.google.android.material.imageview.ShapeableImageView
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.R as M

/**
 * Экран «Сейчас играет» для музыки: большая обложка, фон в цвет обложки, перемотка,
 * управление и три главных действия — скачать, сервисы, отправить.
 * Видео показывается в [PlayerActivity].
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class NowPlayingActivity : AppCompatActivity() {

    private var preparingShare = false
    private var controller: MediaController? = null
    private lateinit var cover: ImageView
    private lateinit var title: TextView
    private lateinit var artist: TextView
    private lateinit var source: TextView
    private lateinit var seekView: View
    private val seek: AuraSeek get() = seekView as AuraSeek
    private lateinit var pos: TextView
    private lateinit var dur: TextView
    private lateinit var play: ImageButton
    private lateinit var loading: View
    private lateinit var status: TextView
    private lateinit var retry: View
    private var coverBitmap: Bitmap? = null
    private var coverKey: Any? = null
    private var waveformKey:String?=null
    private var requestedCatalogCover: String? = null
    private var catalogCover: String? = null
    private var emptyCoverTrack: String? = null
    private val npLike by lazy { findViewById<ImageView>(R.id.npLike) }
    private val npPrev by lazy { findViewById<View>(R.id.npPrev) }
    private val npShare by lazy { findViewById<View>(R.id.npShare) }
    private val npHeader by lazy { findViewById<TextView>(R.id.npHeader) }
    private val npSpinner by lazy { findViewById<View>(R.id.npSpinner) }
    private val npEq by lazy { findViewById<EqBarsView>(R.id.npEq) }
    private val npLyricsPeek by lazy { findViewById<View>(R.id.npLyricsPeek) }
    private val npLyrPrev by lazy { findViewById<TextView>(R.id.npLyrPrev) }
    private val npLyrNow by lazy { findViewById<TextView>(R.id.npLyrNow) }
    private val npLyrNext by lazy { findViewById<TextView>(R.id.npLyrNext) }
    private val npBackground by lazy { findViewById<View?>(R.id.npBackground) }
    private val npDiscHole by lazy { findViewById<View?>(R.id.npDiscHole) }
    private val likeIdleTint by lazy {
        MaterialColors.getColor(this, M.attr.colorOnSurface, 0xFFF4F4F5.toInt())
    }
    private val surfaceColor by lazy { MaterialColors.getColor(cover, M.attr.colorSurface) }
    private var discRotates = false
    private var currentCoverStyle: CoverStyle = CoverStyle.CLEAN
    private var coverCarousel: CoverCarouselView? = null
    private val paletteExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
    private var lastRenderedTitle: String? = null
    private var lastRenderedArtistKey: String? = null
    private var lastRenderedHeader: String? = null
    private var lastRenderedSaved: Boolean? = null
    private var lastRenderedLikeEnabled: Boolean? = null
    private var lastRenderedPlayRequested: Boolean? = null

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (events.contains(Player.EVENT_POSITION_DISCONTINUITY)) progressItem = null
            render()
        }
    }
    private val pendingListener = { render() }
    private val isTv by lazy {
        resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_TYPE_MASK ==
            android.content.res.Configuration.UI_MODE_TYPE_TELEVISION
    }
    private val progressAnimator = android.animation.ValueAnimator().apply {
        duration = 230L
        interpolator = android.view.animation.LinearInterpolator()
        addUpdateListener { if (!seek.isScrubbing) seek.progress = it.animatedValue as Float }
    }
    private var progressItem: androidx.media3.common.MediaItem? = null
    private var tickerPosted = false
    private val ticker = object : Runnable {
        override fun run() {
            updateProgress()
            updateLyrics()
            tickerPosted = needsTicker()
            if (tickerPosted) seekView.postDelayed(this, 500) // батарея: прогрессу и тексту хватает 2 раз в секунду
        }
    }

    private fun needsTicker(): Boolean {
        val c = controller ?: return false
        return c.isPlaying || (!showingPending() && extras()?.getBoolean(Playback.X_PREVIEW) == true && c.playWhenReady)
    }

    private lateinit var glow: Aura.Glow

    private var collapsing=false
    override fun finish() {
        if(collapsing) return
        // Обложка улетает обратно в мини-плеер; если полёта нет (открывали из уведомления) —
        // экран просто мягко растворяется, а не срезается рывком.
        if(!isFinishing && !isDestroyed &&
            ((::cover.isInitialized && CoverMotion.fly(this,cover,true) { closePlayer() }) ||
                CoverMotion.fadeOut(this) { closePlayer() })) {
            collapsing=true
            return
        }
        closePlayer()
    }
    private fun closePlayer() {
        super.finish()
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            runCatching { overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0,0) }
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0,0)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        PlaybackReport.mark(PlaybackReport.Stage.OPEN_PLAYER)
        super.onCreate(savedInstanceState)
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            runCatching { overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0,0) }
        } else {
            @Suppress("DEPRECATION") runCatching { overridePendingTransition(0,0) }
        }
        // Два вида плеера — выбираются в настройках: «Кольцо» (диск и кольцо ауры) или «Волна».
        val wave = Settings.playerStyle(this) == Settings.PlayerStyle.WAVE
        setContentView(when {
            isTv -> R.layout.activity_now_playing_tv
            wave -> R.layout.activity_now_playing_wave
            else -> R.layout.activity_now_playing
        })
        // MiniBar(navOnly = true) уже оставляет нижний отступ под PillNav и жестовую полосу.
        findViewById<View>(R.id.npRootContent)?.let {
            AuraDesign.applySystemBarsPadding(it, applyTop = true, applyBottom = false)
        }
        cover = findViewById(R.id.npCover)
        if(savedInstanceState==null && !isTv) CoverMotion.enter(this,cover)
        title = findViewById(R.id.npTitle)
        artist = findViewById(R.id.npArtist)
        source = findViewById(R.id.npSource)
        // Верхняя плашка с названием площадки — выбор источника; долгое нажатие — диагностика (отчёт площадок).
        val headerView = findViewById<View>(R.id.npHeader)
        // Нажимается вся плашка источника, а не только текст внутри неё.
        val headerPill = headerView.parent as? View
        val openSources = View.OnClickListener { currentTrack()?.let { SourcePicker.show(this, it) } }
        headerView.setOnClickListener(openSources)
        headerPill?.setOnClickListener(openSources)
        val headerLongClick = View.OnLongClickListener {
            val t = currentTrack() ?: return@OnLongClickListener false
            val report = "Старт: ${Playback.startInfo ?: "—"}\n\n" + (Streams.report(t) ?: "Поиска не было: источник уже был известен или песня играла с телефона.")
            com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle("Как включилась «${t.title}»")
                .setMessage(report)
                .setPositiveButton("Скопировать") { _, _ ->
                    getSystemService(android.content.ClipboardManager::class.java)
                        ?.setPrimaryClip(android.content.ClipData.newPlainText("SoundAura", "${t.artist} — ${t.title}\n$report"))
                }
                .setNeutralButton("Скопировать журнал") { _, _ -> AppLog.copy(this) }
                .setNegativeButton("Закрыть", null).show()
            true
        }
        headerView.setOnLongClickListener(headerLongClick)
        headerPill?.setOnLongClickListener(headerLongClick)
        seekView = findViewById(if (isTv && wave) R.id.npTvWaveSeek else R.id.npSeek)
        if (isTv) {
            findViewById<View>(R.id.npSeek).isVisible = !wave
            findViewById<View>(R.id.npTvDiscHole).isVisible = !wave
            findViewById<View>(R.id.npTvWaveSeek).visibility = if (wave) View.VISIBLE else View.INVISIBLE
            if (wave) (cover.layoutParams as android.widget.FrameLayout.LayoutParams).apply {
                setMargins(0, 0, 0, 0)
                cover.layoutParams = this
            }
        }
        pos = findViewById(R.id.npPos)
        dur = findViewById(R.id.npDur)
        play = findViewById(R.id.npPlay)
        glow = Aura.Glow(findViewById(R.id.npAura))
        playerAurora = findViewById<CosmicAuroraHeaderView?>(R.id.playerAurora)?.apply { playerMode = true }
        loading = findViewById(R.id.npLoading)
        status = findViewById(R.id.npStatus)
        retry = findViewById(R.id.npRetry)

        // Обложка — физическая Poweramp-карусель (prev | current | next) внутри npCoverBox.
        val box = findViewById<ViewGroup>(R.id.npCoverBox)
        val frame = findViewById<View>(R.id.npCoverFrame)
        currentCoverStyle = CoverStyle.current(this)
        discRotates = currentCoverStyle.rotatesDisc
        (frame as? android.widget.FrameLayout)?.let { f ->
            coverStyleOverlay = CoverStyleOverlayView(this).also { ov ->
                ov.setStyle(currentCoverStyle)
                f.addView(ov, android.widget.FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
                ))
            }
        }
        updateDiscHoleVisibility()
        if (!isTv) {
            coverCarousel = CoverCarouselView(this).also { car ->
                car.attachCenter(frame)
                car.onDragProgress = { frac ->
                    val fade = 1f - kotlin.math.abs(frac) * 0.25f
                    title.alpha = fade
                    artist.alpha = fade
                    if (kotlin.math.abs(frac) > 0.02f) {
                        playerAurora?.nudgeCamera(frac * 0.14f)
                    }
                }
                box.addView(car, android.widget.FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
                ))
            }
        }
        if (!isTv) {
            val layer = findViewById<View>(R.id.npAura).parent as ViewGroup
            if (layer is android.widget.FrameLayout) {
                val rootCard = findViewById<View>(android.R.id.content)
                var collapseCornerPx = 0f
                rootCard.outlineProvider = object : android.view.ViewOutlineProvider() {
                    override fun getOutline(v: View, o: android.graphics.Outline) {
                        o.setRoundRect(0, 0, v.width, v.height, collapseCornerPx)
                    }
                }
                PlayerGestures.attach(
                    overlayHost = layer,
                    target = frame,
                    onSeekDelta = { delta ->
                        val c = controller ?: return@attach
                        val d = Playback.duration(c)
                        val targetMs = (Playback.position(c) + delta).coerceIn(0L, if (d > 0) d else Long.MAX_VALUE)
                        Playback.seek(c, targetMs)
                    },
                    onDoubleLike = { toggleLike() },
                    onSwipeDown = { finish() },
                    onHorizontal = { right -> if (right) Playback.next(this) else Playback.previous(this) },
                    onCollapseDrag = { f ->
                        // Весь экран едет за пальцем, скругляется и открывает живую страницу под плеером.
                        rootCard.clipToOutline = f > 0.01f
                        collapseCornerPx = f * dp(28)
                        rootCard.invalidateOutline()
                        rootCard.translationY = f * dp(260)
                        val scale = 1f - f * 0.08f
                        rootCard.scaleX = scale; rootCard.scaleY = scale
                        rootCard.alpha = 1f - f * 0.32f
                    },
                    onCollapseRelease = { collapse ->
                        if (collapse) finish() else rootCard.animate()
                            .translationY(0f).scaleX(1f).scaleY(1f).alpha(1f)
                            .setDuration(Ui.NORMAL).setInterpolator(Ui.curve())
                            .withEndAction {
                                collapseCornerPx = 0f
                                rootCard.clipToOutline = false
                                rootCard.invalidateOutline()
                            }.start()
                    },
                    onHorizontalDrag = { dx -> coverCarousel?.setRawDragX(dx) },
                    onHorizontalRelease = { dx, vx ->
                        val car = coverCarousel
                        if (car == null) {
                            if (dx < 0) Playback.next(this) else Playback.previous(this)
                        } else {
                            val stride = car.currentStridePx()
                            val toNext = dx < 0f || (dx == 0f && vx < 0f)
                            val hasTarget = if (toNext) car.hasNext else car.hasPrev
                            if (CoverCarouselMath.shouldCommit(dx, stride, vx, hasTarget)) {
                                performHapticFeedbackSafe(frame)
                                car.animateCommit(toNext) {
                                    if (toNext) Playback.next(this) else Playback.previous(this)
                                }
                            } else {
                                car.animateSnapBack()
                            }
                        }
                    },
                    onSwipeUp = { QueueSheet.show(this) { msg -> auraSnack(msg) } },
                )
            }
        }
        applyVisualMode()
        findViewById<View?>(R.id.npQueue)?.setOnClickListener {
            QueueSheet.show(this) { msg -> auraSnack(msg) }
        }
        box.addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ ->
            val w = (r - l).coerceAtLeast(0)
            val h = (b - t).coerceAtLeast(0)
            val side = minOf(w, h).coerceAtLeast(0)
            val car = coverCarousel
            if (car != null) {
                if (side > 0) car.post {
                    car.updateGeometry(w, h)
                    if (ring) {
                        (cover.layoutParams as? android.widget.FrameLayout.LayoutParams)?.apply {
                            val m = (side * 0.068f).toInt()
                            setMargins(m, m, m, m)
                            cover.layoutParams = this
                        }
                    }
                }
            } else if (frame.layoutParams.width != side) frame.post {
                frame.layoutParams = frame.layoutParams.apply { width = side; height = side }
                if (ring) (cover.layoutParams as android.widget.FrameLayout.LayoutParams).apply {
                    val m = (side * 0.068f).toInt()
                    setMargins(m, m, m, m)
                    cover.layoutParams = this
                }
            }
        }

        findViewById<View>(R.id.npClose).setOnClickListener { finish() }
        fun springTap(v: View) {
            v.animate().cancel()
            v.scaleX = 0.88f; v.scaleY = 0.88f
            // Overshoot остался только сердцу; кнопки плеера — общий ритм и кривая.
            v.animate().scaleX(1f).scaleY(1f).setDuration(Ui.FAST)
                .setInterpolator(Ui.curve()).start()
        }
        play.setOnClickListener { v ->
            v.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
            springTap(v)
            controller?.let { setPlaying(it, !wantsToPlay(it)) }
        }
        findViewById<View>(R.id.npPrev).setOnClickListener { v ->
            v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
            springTap(v)
            coverCarousel?.animateProgrammaticStep(toNext = false)
            Playback.previous(this)
        }
        findViewById<View>(R.id.npNext).setOnClickListener { v ->
            v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
            springTap(v)
            coverCarousel?.animateProgrammaticStep(toNext = true)
            Playback.next(this)
        }
        // Свайп по обложке: вправо — следующая песня из текущего списка, влево — предыдущая.
        if (isTv || findViewById<View>(R.id.npAura).parent !is android.widget.FrameLayout) {
            Swipe.attach(frame,onRight={ Playback.next(this) },onLeft={ Playback.previous(this) })
        }
        seekView.isFocusable = true
        findViewById<View>(R.id.npCoverFrame).apply {
            setOnClickListener { flipDisc() }
            isFocusable = ring || !isTv
        }
        // Перемотка: по кольцу пальцем по кругу или по волне — влево-вправо.
        seek.onScrub = { f ->
            if (lastScrub < 0f) playerAurora?.setScrubbing(true)
            if(lastScrub>=0f) scrubDrive=maxOf(scrubDrive,(kotlin.math.abs(f-lastScrub)*28f).coerceAtMost(1f))
            lastScrub=f
            progressAnimator.cancel()
            positionSecond = -1L
            val d = controller?.let { Playback.duration(it) } ?: 0
            if (d > 0) pos.text = time((f * d).toLong())
            playerAurora?.setScrollOffset((f * 1800f).toInt())
        }
        seek.onSeek = { f ->
            lastScrub=-1f
            playerAurora?.setScrubbing(false)
            playerAurora?.setPlaybackIntensity(controller?.isPlaying == true)
            controller?.let { c -> val d = Playback.duration(c); if (d > 0) Playback.seek(c, (f * d).toLong()) }
        }
        retry.setOnClickListener { Playback.retry(this) }
        // Не нашлась — по нажатию на сообщение: что ответили площадки и поле для своей ссылки.
        status.setOnClickListener { Playback.Pending.track?.takeIf { Playback.Pending.error != null }?.let(::notFoundDialog) }
        findViewById<View>(R.id.npLike).setOnClickListener { toggleLike() }
        findViewById<View>(R.id.npShare).setOnClickListener { share() }
        findViewById<View>(R.id.npEqualizer).setOnClickListener {
            startActivity(Intent(this, EqualizerActivity::class.java))
        }
        findViewById<View>(R.id.npMore).setOnClickListener(::showActions)
        val lyricsPeek = findViewById<ViewGroup>(R.id.npLyricsPeek)
        lyricsPeek.setOnClickListener { openLyrics() }
        // Компактный общепринятый значок перевода «文A» в правом верхнем углу области текста
        // (не занимает отдельную строку под текстом).
        val langPill = TextView(this).apply {
            text = "文A"
            textSize = 12f
            gravity = android.view.Gravity.CENTER
            includeFontPadding = false
            typeface = androidx.core.content.res.ResourcesCompat.getFont(this@NowPlayingActivity, R.font.onest_bold)
            contentDescription = "Перевести бегущий текст"
            isClickable = true; isFocusable = true
            fun paintPill() {
                val ru = LyricsTranslator.isEnabledInPlayer(this@NowPlayingActivity)
                setTextColor(if (ru) 0xFFFFFFFF.toInt() else 0xE6FFFFFF.toInt())
                background = AuraDesign.rippleCard(
                    ctx = this@NowPlayingActivity,
                    radiusDp = 14,
                    fill = if (ru) androidx.core.graphics.ColorUtils.setAlphaComponent(AuraDesign.accent(this@NowPlayingActivity), 0x77) else 0x26FFFFFF,
                    stroke = if (ru) 0xCC9B5CF6.toInt() else 0x33FFFFFF,
                )
            }
            refreshTranslationBadge = { paintPill() }
            paintPill()
            setOnClickListener {
                val nextRu = !LyricsTranslator.isEnabledInPlayer(this@NowPlayingActivity)
                LyricsTranslator.setEnabledInPlayer(this@NowPlayingActivity, nextRu)
                paintPill()
                lyricLine = -2
                updateLyrics()
                auraSnack(if (nextRu) "Перевод строк: включён" else "Перевод строк: оригинал")
            }
        }
        lyricsLangPill = langPill
        val peekParent = lyricsPeek.parent as? ViewGroup
        if (peekParent != null) {
            val idx = peekParent.indexOfChild(lyricsPeek)
            val origLp = lyricsPeek.layoutParams
            peekParent.removeViewAt(idx)
            val wrap = android.widget.FrameLayout(this).apply {
                clipChildren = false; clipToPadding = false
            }
            wrap.addView(lyricsPeek, android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            wrap.addView(langPill, android.widget.FrameLayout.LayoutParams(dp(42), dp(28)).apply {
                gravity = android.view.Gravity.TOP or android.view.Gravity.END
                topMargin = dp(6); marginEnd = dp(8)
            })
            langPill.isVisible = false
            peekParent.addView(wrap, idx, origLp)
        }
        // Исполнитель — ссылкой на его страницу; если на треке фит — выбор нужного исполнителя.
        artist.setOnClickListener {
            val raw = currentTrack()?.artist?.takeIf { it.isNotBlank() && it != "Скачано" } ?: return@setOnClickListener
            ArtistUtils.openArtistOrPicker(this, raw, title.text?.toString().orEmpty())
        }
        val castButton = findViewById<androidx.mediarouter.app.MediaRouteButton>(R.id.npCast)
        setupCastButton(castButton)
        findViewById<View>(R.id.npCastSlot).isVisible = isTv || castButton.isVisible
        if (isTv) {
            val control = resources.getDimensionPixelSize(R.dimen.player_control_size)
            val gap = resources.getDimensionPixelSize(R.dimen.player_control_gap)
            val close = findViewById<View>(R.id.npClose)
            close.layoutParams = (close.layoutParams as android.widget.LinearLayout.LayoutParams).apply {
                marginEnd = (control + gap) * 2
            }
            val header = findViewById<View>(R.id.npHeader)
            header.isFocusable = true
            close.nextFocusRightId = R.id.npHeader
            header.nextFocusLeftId = R.id.npClose
            header.nextFocusRightId = R.id.npCast
            castButton.nextFocusLeftId = R.id.npHeader
            castButton.nextFocusRightId = R.id.npEqualizer
            findViewById<View>(R.id.npEqualizer).nextFocusLeftId = R.id.npCast
            seekView.nextFocusUpId = R.id.npHeader
            seekView.nextFocusDownId = R.id.npPlay
            play.nextFocusUpId = seekView.id
            header.nextFocusDownId = seekView.id
        }
    }

    private fun performHapticFeedbackSafe(v: View) {
        runCatching { v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK) }
    }

    private fun updateDiscHoleVisibility() {
        val showHole = ring && (currentCoverStyle == CoverStyle.CD || currentCoverStyle == CoverStyle.VINYL)
        npDiscHole?.isVisible = showHole
    }

    private fun wantsToPlay(c: Player) = c.playWhenReady && c.playbackState != Player.STATE_ENDED

    private fun setPlaying(c: Player, shouldPlay: Boolean) {
        if (shouldPlay) {
            if (c.playbackState == Player.STATE_ENDED) c.seekTo(0)
            c.play()
        } else {
            c.pause()
        }
    }

    private var lastAuroraTouchX = 0f
    private var lastAuroraTouchY = 0f

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        val aurora = playerAurora
        if (aurora != null && aurora.isVisible) {
            val w = window.decorView.width.coerceAtLeast(1).toFloat()
            val h = window.decorView.height.coerceAtLeast(1).toFloat()
            val normX = (ev.rawX / w).coerceIn(0f, 1f)
            val normY = (ev.rawY / h).coerceIn(0f, 1f)
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    lastAuroraTouchX = ev.rawX
                    lastAuroraTouchY = ev.rawY
                    aurora.onTouchImpulse(normX, normY, 0.45f, true)
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val dist = kotlin.math.hypot(ev.rawX - lastAuroraTouchX, ev.rawY - lastAuroraTouchY)
                    val force = (0.35f + dist / 45f).coerceIn(0.35f, 1f)
                    lastAuroraTouchX = ev.rawX
                    lastAuroraTouchY = ev.rawY
                    aurora.onTouchImpulse(normX, normY, force, true)
                }
                android.view.MotionEvent.ACTION_UP,
                android.view.MotionEvent.ACTION_CANCEL -> {
                    aurora.onTouchImpulse(normX, normY, 0.2f, false)
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (event.action == android.view.KeyEvent.ACTION_DOWN) {
            val c = controller
            when (event.keyCode) {
                android.view.KeyEvent.KEYCODE_MEDIA_PLAY,
                android.view.KeyEvent.KEYCODE_MEDIA_PAUSE,
                android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                android.view.KeyEvent.KEYCODE_SPACE -> {
                    if (c != null && event.repeatCount == 0) {
                        val shouldPlay = when (event.keyCode) {
                            android.view.KeyEvent.KEYCODE_MEDIA_PLAY -> true
                            android.view.KeyEvent.KEYCODE_MEDIA_PAUSE -> false
                            else -> !wantsToPlay(c)
                        }
                        setPlaying(c, shouldPlay)
                    }
                    return true
                }
                android.view.KeyEvent.KEYCODE_MEDIA_NEXT,
                android.view.KeyEvent.KEYCODE_CHANNEL_UP -> {
                    Playback.next(this)
                    return true
                }
                android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS,
                android.view.KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                    Playback.previous(this)
                    return true
                }
                android.view.KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                    if (c != null) {
                        val d = Playback.duration(c)
                        val target = (Playback.position(c) + 10_000L).let { if (d > 0) minOf(d, it) else it }
                        Playback.seek(c, target)
                    }
                    return true
                }
                android.view.KeyEvent.KEYCODE_MEDIA_REWIND -> {
                    if (c != null) Playback.seek(c, maxOf(0L, Playback.position(c) - 10_000L))
                    return true
                }
                android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    val f = currentFocus
                    if (c != null && (f === seekView || f?.id == R.id.npCoverFrame)) {
                        val d = Playback.duration(c)
                        val target = (Playback.position(c) + 10_000L).let { if (d > 0) minOf(d, it) else it }
                        Playback.seek(c, target)
                        return true
                    }
                }
                android.view.KeyEvent.KEYCODE_DPAD_LEFT -> {
                    val f = currentFocus
                    if (c != null && (f === seekView || f?.id == R.id.npCoverFrame)) {
                        Playback.seek(c, maxOf(0L, Playback.position(c) - 10_000L))
                        return true
                    }
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onStart() {
        super.onStart()
        Playback.Pending.listen(pendingListener)
        Playback.controller(this) { c ->
            if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) return@controller
            controller = c
            c.addListener(listener)
            render()
        }
        render()
        if (!window.decorView.isInTouchMode || isTv) {
            play.post { if (!isFinishing && !isDestroyed) play.requestFocus() }
        }
    }

    private val motion = DiscMotion(lastDiscAngle)
    private val tempo = DiscTempo()
    private var discRequested = false
    private var scrubDrive = 0f
    private var lastScrub = -1f
    private var discSpinning = false
    private var discSpinLastMs = 0L
    private val discSpinTick = object : Runnable {
        override fun run() {
            if (!discSpinning || !ring || isDestroyed || isFinishing) return
            val now = android.os.SystemClock.uptimeMillis()
            val dt = if (discSpinLastMs == 0L) 0f else minOf(64L, now - discSpinLastMs) / 1000f
            discSpinLastMs = now
            val beat = if (discRequested) Exciter.beatNow() ?: 0f else 0f
            scrubDrive *= kotlin.math.exp(-dt*5f)
            val speed=if(discRequested) tempo.speed(BeatSink.timeline,BeatSink.presentedBeatUs(),BeatSink.lastBeatAgeMs()) else 22f
            motion.step(dt,discRequested,maxOf(beat,scrubDrive),speed)
            lastDiscAngle = motion.degrees
            cover.rotation = motion.degrees
            discBack.pulse = motion.pulse
            coverStyleOverlay?.reflect(motion.degrees + 3f * motion.pulse)
            if (!discRequested && motion.speed == 0f) {
                updateDiscSpin(false,immediate=true)
                return
            }
            cover.postOnAnimation(this)
        }
    }

    private fun updateDiscSpin(shouldSpin: Boolean, immediate:Boolean=false) {
        discRequested = shouldSpin
        if (!ring) return
        if (shouldSpin) {
            if (!discSpinning) {
                discSpinning = true
                discSpinLastMs = android.os.SystemClock.uptimeMillis()
                cover.removeCallbacks(discSpinTick)
                cover.postOnAnimation(discSpinTick)
            }
        } else if (discSpinning && immediate) {
            motion.stop()
            discSpinning = false
            discSpinLastMs = 0L
            cover.removeCallbacks(discSpinTick)
        }
    }

    override fun onDestroy() {
        updateDiscSpin(false,true)
        if (::glow.isInitialized) glow.stop()
        paletteExecutor.shutdownNow()
        super.onDestroy()
    }

    override fun onStop() {
        Playback.Pending.unlisten(pendingListener)
        controller?.removeListener(listener)
        controller = null
        seekView.removeCallbacks(ticker)
        tickerPosted = false
        progressAnimator.cancel()
        updateDiscSpin(false,true)
        glow.stop()
        playerAurora?.setPlaybackIntensity(false)
        coverStyleOverlay?.setPlaying(false)
        discBack.pulse = 0f
        npEq.playing(false)
        super.onStop()
    }

    // Метки песни (фрагмент или полная, откуда играет) — из текущего элемента очереди. Общие данные
    // проигрывателя не обновляются при переходе фрагмент → полная: название, исполнитель и обложка те же.
    // ---------------- Текст песни в плеере ----------------

    private var lyricsKey: String? = null
    private var lyrics: Lyrics.Result? = null
    private var translatedLyrics: List<Lyrics.Line>? = null
    private var lyricsInRu = false
    private var translatingKey: String? = null
    private var refreshTranslationBadge: (() -> Unit)? = null
    private var lyricsLangPill: TextView? = null

    private var lyricLine = -2

    /** Текст новой песни — фоном; синхронный (LRCLIB) — строки пойдут вместе с музыкой (и в переводе, если включён). */
    private fun loadLyrics(t: Track) {
        if (t.title.isBlank() || !Settings.lyricsInPlayer(this)) {
            lyricsKey = null
            lyrics = null
            translatedLyrics = null
            npLyricsPeek.isVisible = false
            return
        }
        val key = Library.key(t)
        if (key == lyricsKey) return
        lyricsKey = key; lyrics = null; translatedLyrics = null; translatingKey = null; lyricLine = -2
        lyricsInRu = LyricsTranslator.isEnabledInPlayer(this)
        npLyricsPeek.isVisible = false
        Thread {
            val r = runCatching { Lyrics.find(t) }.getOrNull()
            val tr = if (r != null && r.synced.isNotEmpty() && LyricsTranslator.isEnabledInPlayer(this)) {
                LyricsTranslator.cached(t) ?: runCatching { LyricsTranslator.translateSynced(t, r.synced) }.getOrNull()
            } else null
            runOnUiThread {
                if (lyricsKey == key && !isDestroyed) {
                    lyrics = r
                    translatedLyrics = tr
                    updateLyrics()
                }
            }
        }.start()
    }

    private fun updateLyrics() {
        val peek = npLyricsPeek
        val r = lyrics
        val c = controller
        val preview = extras()?.getBoolean(Playback.X_PREVIEW) == true
        if (r == null || c == null || preview || showingPending()) {
            peek.isVisible = false
            lyricsLangPill?.isVisible = false
            lyricLine = -2
            return
        }
        val prev = npLyrPrev
        val now = npLyrNow
        val next = npLyrNext
        // Если у песни нет LRC-таймкодов — автоматически раскладываем обычный текст по длительности трека!
        val baseLines = if (r.synced.isNotEmpty()) r.synced else {
            val durMs = Playback.duration(c).takeIf { it > 10_000L } ?: 180_000L
            LyricsSyncEngine.estimateSyncedLines(r.text, durMs)
        }
        if (baseLines.isEmpty()) {
            peek.isVisible = false
            lyricsLangPill?.isVisible = false
            return
        }
        val wantRu = LyricsTranslator.isEnabledInPlayer(this)
        if (wantRu != lyricsInRu) {
            refreshTranslationBadge?.invoke()
            lyricsInRu = wantRu
            lyricLine = -2
        }
        val curTrack = currentTrack()
        if (wantRu && translatedLyrics == null && curTrack != null) {
            val cached = LyricsTranslator.cached(curTrack)
            if (cached != null) {
                translatedLyrics = cached
                lyricLine = -2
            } else if (translatingKey != lyricsKey) {
                val key = lyricsKey
                translatingKey = key
                Thread {
                    val tr = runCatching { LyricsTranslator.translateSynced(curTrack, baseLines) }.getOrNull()
                    runOnUiThread {
                        if (lyricsKey == key && !isDestroyed && tr != null) {
                            translatedLyrics = tr
                            lyricLine = -2
                            updateLyrics()
                        }
                    }
                }.start()
            }
        }
        val activeLines = if (wantRu && !translatedLyrics.isNullOrEmpty()) translatedLyrics!! else baseLines
        val offset = curTrack?.let { LyricsSyncEngine.offsetMs(this, it) } ?: 0L
        val pos = Playback.position(c) + 300L + offset
        val i = activeLines.indexOfLast { it.timeMs <= pos }.coerceAtLeast(0)
        if (i == lyricLine && peek.isVisible) return
        lyricLine = i
        prev.text = activeLines.getOrNull(i - 1)?.text.orEmpty()
        now.text = activeLines.getOrNull(i)?.text?.ifEmpty { "♪" } ?: "♪"
        next.text = activeLines.getOrNull(i + 1)?.text.orEmpty()
        now.animate().cancel()
        now.alpha = 0.35f; now.translationY = dp(5).toFloat()
        now.animate().alpha(1f).translationY(0f).setDuration(Ui.NORMAL)
            .setInterpolator(Ui.curve()).start()
        peek.isVisible = true
        lyricsLangPill?.isVisible = true
    }

    private fun extras(): Bundle? = controller?.currentMediaItem?.mediaMetadata?.extras

    /** Пока поток готовится — показываем песню из запроса, когда заиграла — из проигрывателя. */
    private fun showingPending(): Boolean {
        val p = Playback.Pending
        return p.track != null && (p.loading || p.error != null)
    }

    private fun currentTrack(): Track? {
        if (showingPending()) return Playback.Pending.track
        val m = controller?.mediaMetadata ?: return null
        val t = m.title?.toString() ?: return null
        return Track(t, m.artist?.toString().orEmpty(),
            durationSec = m.extras?.getInt(Playback.X_TRACK_DURATION) ?: 0,
            cover = m.artworkUri?.toString(),
            explicit = m.extras?.getBoolean(Playback.X_EXPLICIT) == true || Match.isUncensored(t))
    }

    private fun previewStatus(c: MediaController) =
        Playback.joinIn(c)?.let { "Полная версия найдена · продолжит без паузы через $it с" }
            ?: "Фрагмент · ищу полную версию, продолжит с этого же места"

    private fun render() {
        val c = controller
        // Видео — на отдельный экран.
        if (c != null && !showingPending() && c.currentMediaItem?.mediaMetadata?.extras?.let { it.getBoolean(Playback.X_VIDEO) || it.getString(Playback.X_LOCAL_MIME)?.startsWith("video/") == true } == true) {
            startActivity(Intent(this, PlayerActivity::class.java))
            finish()
            return
        }
        val pending = showingPending()
        val p = Playback.Pending
        val track = currentTrack()
        val saved = track?.let(Library::isSaved) == true
        val likeEnabled = track != null
        if (lastRenderedSaved != saved || lastRenderedLikeEnabled != likeEnabled) {
            lastRenderedSaved = saved
            lastRenderedLikeEnabled = likeEnabled
            npLike.isEnabled = likeEnabled
            npLike.setImageResource(if (saved) R.drawable.ic_favorite else R.drawable.ic_favorite_border)
            npLike.imageTintList = android.content.res.ColorStateList.valueOf(if (saved) Aura.PINK else likeIdleTint)
            npLike.contentDescription = if (saved) "Убрать из любимого" else "В любимое"
        }
        val prevEnabled = c != null && (Playback.hasPrevious(c) || c.currentPosition > 4_000L)
        if (npPrev.isEnabled != prevEnabled) npPrev.isEnabled = prevEnabled
        if (npShare.isEnabled != likeEnabled) npShare.isEnabled = likeEnabled
        if (loading.isVisible != pending) loading.isVisible = pending
        if (pending || extras()?.getBoolean(Playback.X_PREVIEW) == true) {
            if (npLyricsPeek.isVisible) npLyricsPeek.isVisible = false
            lyricLine = -2
        }
        // Сменилась песня — название, исполнитель и обложка мягко проявляются, а не подменяются рывком.
        val nowKey = if (pending) p.track?.let { it.title + "|" + it.artist } else c?.mediaMetadata?.let { "${it.title}|${it.artist}" }
        val changed = nowKey != null && nowKey != shownKey
        if (changed) {
            shownKey = nowKey
            fadeIn(title, 0); fadeIn(artist, 40); fadeIn(source, 80); coverFade = true
            playerAurora?.nudgeCamera(0.95f)
        }
        if (pending) {
            val t = p.track!!
            if (lastRenderedTitle != t.title) {
                lastRenderedTitle = t.title
                title.text = t.title
            }
            val artistKey = "${t.artist}|${t.title}|"
            if (lastRenderedArtistKey != artistKey) {
                lastRenderedArtistKey = artistKey
                ArtistUtils.setArtistLinks(artist, t.artist, t.title)
            }
            val srcText = if (p.error != null) "Недоступно" else ""
            if (source.text.toString() != srcText) source.text = srcText
            source.isVisible = p.error != null
            val stText = if (p.error != null) "Недоступно" + (if (p.error!!.startsWith("Включаю следующую")) " · следующая" else "") else "Загрузка…"
            if (status.text.toString() != stText) status.text = stText
            val hdr = "Сейчас играет"
            if (lastRenderedHeader != hdr) {
                lastRenderedHeader = hdr
                npHeader.text = hdr
            }
            val showSpinner = p.error == null
            if (npSpinner.isVisible != showSpinner) npSpinner.isVisible = showSpinner
            if (retry.isVisible != !showSpinner) retry.isVisible = !showSpinner
            setCover(t.cover ?: LinkCache.get(t)?.track?.cover, null)
        } else if (c != null && c.mediaItemCount > 0) {
            val m = c.mediaMetadata
            val titleStr = m.title?.toString() ?: "Без названия"
            if (lastRenderedTitle != titleStr) {
                lastRenderedTitle = titleStr
                title.text = titleStr
            }
            val artistStr = m.artist?.toString().orEmpty()
            val albumStr = m.albumTitle?.toString()
            val artistKey = "$artistStr|$titleStr|${albumStr.orEmpty()}"
            if (lastRenderedArtistKey != artistKey) {
                lastRenderedArtistKey = artistKey
                ArtistUtils.setArtistLinks(artist, artistStr, titleStr, albumStr)
            }
            val x = extras()
            val src = x?.getString(Playback.X_SOURCE)
            val isPreview = x?.getBoolean(Playback.X_PREVIEW) == true
            val tv = Cast.deviceName(this)
            // Под артистом только человеческое: телевизор, если играет на нём.
            // Формат и кбит/с убраны по принципу Danil (сборка 234).
            val srcText = if (tv != null) "На телевизоре: $tv" else ""
            if (source.text.toString() != srcText) source.text = srcText
            val srcVis = if (tv != null) View.VISIBLE else View.INVISIBLE
            if (source.visibility != srcVis) source.visibility = srcVis
            // LightAudio подмешивает в теги файла обложку с логотипом сайта — её не показываем,
            // нормальную достаёт донор обложек (Images.resolveCover), пока плейсхолдер.
            val isLightAudio = src?.startsWith("LightAudio") == true
            setCover(m.artworkUri?.toString()?.takeUnless { Images.isLogoCover(it) },
                if (isLightAudio) null else m.artworkData)
            // Вверху — чистое название источника (без падежных «Памяти» и технических суффиксов вроде «· MP3 320»).
            val hdr = when {
                tv != null -> tv
                src == "Скачано" || src.equals("памяти", ignoreCase = true) || src.equals("из памяти", ignoreCase = true) -> "На телефоне"
                isPreview -> "Фрагмент"
                src != null -> src.substringBefore(" · ").replaceFirstChar { it.uppercase() }
                else -> "Сейчас играет"
            }
            if (lastRenderedHeader != hdr) {
                lastRenderedHeader = hdr
                npHeader.text = hdr
            }
            if (!isPreview) loadLyrics(Track(m.title?.toString().orEmpty(), m.artist?.toString().orEmpty(),
                (Playback.duration(c) / 1000).toInt().coerceAtLeast(0)))
            // Рисунок «волны» — свой у каждой песни (мгновенно заглушка + реальная огибающая из файла/кэша).
            (seekView as? RingProgressView)?.let { ringView ->
                val t=Track(titleStr,m.artist?.toString().orEmpty())
                val key=Library.key(t)
                if(waveformKey!=key) {
                    waveformKey=key
                    ringView.setWave(null)
                    val path=TrackWaveform.resolveLocalPath(this,t,c.currentMediaItem?.localConfiguration?.uri)
                    TrackWaveform.load(this,key,path) { samples ->
                        if(!isDestroyed && waveformKey==key) ringView.setWave(samples)
                    }
                }
            }
            (seekView as? WaveSeekView)?.let { w ->
                val tTitle = m.title?.toString().orEmpty()
                val tArtist = m.artist?.toString().orEmpty()
                val s = (tTitle + tArtist).hashCode()
                if (w.seed != s) {
                    w.seed = s
                    val track = Track(tTitle, tArtist)
                    val uri = c.currentMediaItem?.localConfiguration?.uri
                    val localPath = TrackWaveform.resolveLocalPath(this, track, uri)
                    TrackWaveform.load(this, Library.key(track), localPath) { samples ->
                        if (w.seed == s) w.setSamples(samples)
                    }
                }
            }
        }
        val playing = c?.isPlaying == true
        npEq.playing(playing)
        val playRequested = c?.let(::wantsToPlay) == true
        if (lastRenderedPlayRequested != playRequested) {
            lastRenderedPlayRequested = playRequested
            play.setImageResource(if (playRequested) R.drawable.ic_pause else R.drawable.ic_play_arrow)
            play.contentDescription = if (playRequested) "Пауза" else "Играть"
        }
        val eco = BatteryEcoMode.isEcoActive(this)
        val visualPlaying = playing && !eco
        glow.playing(visualPlaying && !isTv && playerAurora?.isVisible != true)
        playerAurora?.setPlaybackIntensity(visualPlaying)
        coverStyleOverlay?.setPlaying(visualPlaying)
        updateDiscSpin(playing && discRotates)
        Playback.adjacentTracks().let { (pTrack, nTrack) ->
            coverCarousel?.bindAdjacent(pTrack, nTrack)
        }
        updateDiscHoleVisibility()
        val playEnabled = !pending && c?.isCommandAvailable(Player.COMMAND_PLAY_PAUSE) == true
        if (play.isEnabled != playEnabled) play.isEnabled = playEnabled
        updateProgress()
        if (needsTicker() && !tickerPosted) {
            tickerPosted = true
            seekView.postDelayed(ticker, 500)
        }
    }

    private fun setCover(url: String?, data: ByteArray?, allowRemembered: Boolean = true) {
        val track = currentTrack()
        val trackKey = track?.let(Library::key)
        if (data == null && track != null && trackKey != null && requestedCatalogCover != trackKey) {
            requestedCatalogCover = trackKey
            catalogCover = Images.cachedArtworkUrl(track)
            if (catalogCover == null) Images.resolveCover(track) { candidate ->
                if (isDestroyed || isFinishing || requestedCatalogCover != trackKey ||
                    currentTrack()?.let(Library::key) != trackKey) return@resolveCover
                val applyCandidate: (String) -> Unit = { chosen ->
                    Images.loadCover(chosen) { bitmap ->
                        if (bitmap != null && !isDestroyed && !isFinishing && requestedCatalogCover == trackKey &&
                            currentTrack()?.let(Library::key) == trackKey) {
                            catalogCover = chosen
                            Images.rememberTrackArtwork(track, chosen)
                            setCover(chosen, null)
                        }
                    }
                }
                if (candidate != null && candidate != url) {
                    applyCandidate(candidate)
                } else if (candidate == null) {
                    kotlin.concurrent.thread(name = "cover-fallback") {
                        val fb = runCatching { Catalog.coverFor(track) }.getOrNull() ?: return@thread
                        runOnUiThread {
                            if (!isDestroyed && !isFinishing && requestedCatalogCover == trackKey &&
                                currentTrack()?.let(Library::key) == trackKey) {
                                applyCandidate(fb)
                            }
                        }
                    }
                }
            }
        }
        val resolvedUrl = catalogCover.takeIf { requestedCatalogCover == trackKey }
            ?: url?.takeUnless(Images::isLogoCover)
            ?: track?.let(Images::cachedArtworkUrl).takeIf { allowRemembered }
        val key: Any? = (data?.let { it.size to it.contentHashCode() } ?: resolvedUrl)?.let { trackKey to it }
        if (key != null && key == coverKey) return
        coverKey = key
        if (key != null) emptyCoverTrack = null
        if (data != null) {
            Images.loadArtwork(data, dp(512)) { bitmap ->
                if (coverKey == key && !isDestroyed) {
                    if (bitmap != null) applyCover(bitmap) else setCover(url, null)
                }
            }
            return
        }
        if (resolvedUrl == null) {
            // Пока трек ещё грузится или уже показана обложка — не затираем её серой заглушкой.
            if (coverBitmap != null && showingPending()) return
            if (trackKey != null && emptyCoverTrack == trackKey) return
            emptyCoverTrack = trackKey
            coverBitmap = null
            if (ring) setFront(android.graphics.drawable.LayerDrawable(arrayOf(
                GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(MaterialColors.getColor(cover, M.attr.colorSurfaceContainerHighest)) },
                androidx.core.content.ContextCompat.getDrawable(this, R.drawable.ic_music_note_white)?.mutate()?.apply { alpha = 0x55 },
            )).apply { val p = (cover.width.takeIf { it > 0 } ?: dp(240)) * 3 / 10; setLayerInset(1, p, p, p, p) })
            else cover.setImageResource(R.drawable.player_artwork)
            paintBackground(null)
            return
        }
        val cached = Images.cached(resolvedUrl)
        if (cached != null) {
            if (track != null) Images.rememberTrackArtwork(track, resolvedUrl)
            else Images.rememberArtwork(trackKey, resolvedUrl)
            applyCover(cached)
            return
        }
        Images.loadCover(resolvedUrl) { bitmap ->
            if (coverKey != key || isDestroyed) return@loadCover
            if (bitmap != null) {
                if (track != null) Images.rememberTrackArtwork(track, resolvedUrl)
                else Images.rememberArtwork(trackKey, resolvedUrl)
                applyCover(bitmap)
            } else if (catalogCover != null && url != null && url != resolvedUrl) {
                catalogCover = null
                setCover(url, null)
            } else {
                coverKey = null
                setCover(null, null, allowRemembered = false)
            }
        }
    }

    private var playerAurora: CosmicAuroraHeaderView? = null
    private var coverStyleOverlay: CoverStyleOverlayView? = null

    private fun applyVisualMode() {
        val showAurora = !isTv && Settings.coverSmoke(this)
        playerAurora?.visibility = if (showAurora) View.VISIBLE else View.GONE
        if (playerAurora != null) {
            findViewById<View?>(R.id.npBackground)?.visibility = if (showAurora) View.GONE else View.VISIBLE
            findViewById<View?>(R.id.npAura)?.visibility = if (showAurora) View.INVISIBLE else View.VISIBLE
        }
    }

    // ---- Диск переворачивается по нажатию ----
    private val discBack = DiscBack()
    private var front: android.graphics.drawable.Drawable? = null
    private var flipping = false

    /** Лицевая сторона диска (обложка или заглушка); если диск перевёрнут — на экране остаётся обратная. */
    private fun setFront(d: android.graphics.drawable.Drawable) {
        front = d
        cover.rotation = motion.degrees
        cover.setImageDrawable(if (discFlipped) discBack else d)
    }

    private fun flipDisc() {
        if (!ring || flipping) return
        flipping = true
        cover.cameraDistance = resources.displayMetrics.density * 9000
        cover.animate().rotationY(90f).setDuration(170).setInterpolator(android.view.animation.AccelerateInterpolator()).withLayer().withEndAction {
            discFlipped = !discFlipped
            cover.setImageDrawable(if (discFlipped) discBack else front)
            cover.rotationY = -90f
            cover.animate().rotationY(0f).setDuration(190).setInterpolator(android.view.animation.DecelerateInterpolator()).withLayer()
                .withEndAction {
                    flipping = false
                    updateDiscSpin(controller?.isPlaying == true)
                }.start()
        }.start()
    }
    private var shownKey: String? = null
    private var coverFade = false

    private fun fadeIn(v: View, delay: Long) {
        v.animate().cancel()
        v.alpha = 0f; v.translationY = dp(6).toFloat()
        v.animate().alpha(1f).translationY(0f).setStartDelay(delay).setDuration(220)
            .setInterpolator(Ui.curve()).withLayer().start()
    }

    private fun applyCover(b: Bitmap) {
        // Новая обложка проявляется поверх старой (старая не сбрасывается на заглушку — экран не мигает).
        if (!flipping && !discFlipped && (coverFade || coverBitmap != null && coverBitmap !== b)) {
            coverFade = false
            cover.animate().cancel()
            cover.rotationY = 0f; flipping = false
            cover.alpha = 0.72f; cover.scaleX = 0.985f; cover.scaleY = 0.985f
            cover.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(Ui.SLOW)
                .setInterpolator(Ui.curve()).withLayer().start()
        }
        coverBitmap = b
        // «Кольцо»: обложка — круглый диск (сама картинка обрезается по кругу, по центру квадрата).
        if (ring) setFront(disc(b)) else cover.setImageBitmap(b)
        paintBackground(b)
    }

    private val ring get() = seekView is RingProgressView

    /** Круглая картинка из любой: центральный квадрат, обрезанный по кругу (без лишней копии для квадрата). */
    private fun disc(b: Bitmap): android.graphics.drawable.Drawable {
        val sq = if (b.width == b.height) b else {
            val side = minOf(b.width, b.height)
            Bitmap.createBitmap(b, (b.width - side) / 2, (b.height - side) / 2, side, side)
        }
        return androidx.core.graphics.drawable.RoundedBitmapDrawableFactory.create(resources, sq).apply { isCircular = true; setAntiAlias(true) }
    }

    /** Фон: цвет обложки сверху, плавно уходящий в обычный фон (вычисление палитры — вне UI-потока). */
    private fun paintBackground(b: Bitmap?) {
        fun applyPalette(palette: IntArray?) {
            val c1 = palette?.firstOrNull()
            seek.accent = c1?.let { Images.accentColor(it) } ?: NO_COVER_ACCENT
            if (palette != null) {
                // build 257: вся палитра (до шести цветов), лучи разными цветами
                playerAurora?.setCoverPalette(palette)
                CosmicAuroraHeaderView.setActiveCoverColors(palette)
            } else {
                playerAurora?.setCoverPalette(0xFF8B5CF6.toInt(), 0xFFE0115F.toInt(), 0xFF00F5D4.toInt())
            }
            // Цвет обложки с оттенком ауры — сверху, плавно уходит в фон; вокруг обложки — свечение того же цвета.
            // С дымом — чистый цвет обложки, без подмешивания цвета приложения.
            val tone = c1?.let { if (playerAurora?.isVisible == true) it else ColorUtils.blendARGB(it, Aura.VIOLET, 0.25f) } ?: NO_COVER_TONE
            glow.color(tone)
            val bg = npBackground
            if (bg != null && bg.isVisible) {
                val top = ColorUtils.blendARGB(tone, surfaceColor, 0.45f)
                bg.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(top, surfaceColor, surfaceColor))
            }
        }
        if (b == null) {
            applyPalette(null)
            return
        }
        Images.cachedAuroraPalette(b)?.let {
            applyPalette(it)
            return
        }
        paletteExecutor.execute {
            val palette = runCatching { Images.auroraPalette(b) }.getOrNull() ?: return@execute
            runOnUiThread {
                if (!isDestroyed && !isFinishing && coverBitmap === b) {
                    applyPalette(palette)
                }
            }
        }
    }

    private fun speedLabel(speed: Float) = speed.toString().removeSuffix(".0").replace('.', ',') + "×"

    private var positionSecond = -1L
    private var durationSecond = -1L
    private var lastProgressMs = 0L
    private var progressTarget = 0f

    private fun updateProgress() {
        val c = controller ?: return
        val pending = showingPending()
        val d = if (pending) 0L else Playback.duration(c).coerceAtLeast(0)
        val p = if (pending) 0L else Playback.position(c).coerceAtLeast(0)
        if (!pending) AbLoopController.checkAndLoop(c, currentTrack()?.let(Library::key))
        if (!seek.isScrubbing) {
            val fraction = if (d > 0) (p.toFloat() / d).coerceIn(0f, 1f) else 0f
            val item = c.currentMediaItem
            val smooth = c.isPlaying && !pending && item == progressItem &&
                p >= lastProgressMs && p - lastProgressMs < 1_000L
            progressItem = item
            lastProgressMs = p
            if (progressTarget != fraction || !smooth) {
                progressTarget = fraction
                progressAnimator.cancel()
                if (smooth && fraction > seek.progress) {
                    progressAnimator.setFloatValues(seek.progress, fraction)
                    progressAnimator.start()
                } else if (seek.progress != fraction) {
                    seek.progress = fraction
                }
            }
            if (positionSecond != p / 1000) {
                positionSecond = p / 1000
                pos.text = time(p)
            }
        }
        if (durationSecond != d / 1000) {
            durationSecond = d / 1000
            dur.text = time(d)
        }
    }

    private fun time(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }

    private fun openLyrics() {
        val t = currentTrack() ?: return
        val d = controller?.let { Playback.duration(it) }?.takeIf { it > 0 }?.let { (it / 1000).toInt() } ?: 0
        LyricsSheet.show(this, t.copy(durationSec = d), position = { controller?.let { Playback.position(it) } ?: 0L },
            seek = { ms -> controller?.let { Playback.seek(it, ms) } }, onVisibilityChanged = { refreshTranslationBadge?.invoke(); lyricLine = -2; render() })
    }

    private fun toggleLike() {
        val t = currentTrack() ?: return
        val x = extras()?.takeUnless { showingPending() }
        val saved = Library.like(this, t, x?.getString(Playback.X_PAGE_URL), x?.getString(Playback.X_SOURCE_URL))
        if (saved) playerAurora?.pulseLike() // вспышка дыма цветом обложки
        render()
        val heart = findViewById<ImageView>(R.id.npLike)
        heart.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
        heart.animate().cancel()
        heart.scaleX = 1f
        heart.scaleY = 1f
        heart.animate().scaleX(1.28f).scaleY(1.28f).setDuration(110L)
            .withEndAction {
                heart.animate().scaleX(1f).scaleY(1f).setDuration(110L)
                    .setInterpolator(android.view.animation.OvershootInterpolator(2.2f))
                    .start()
            }.start()
        val msg = TrackActions.favoriteMessage(saved)
        heart.announceForAccessibility(msg)
    }

    private fun showActions(@Suppress("UNUSED_PARAMETER") anchor: View) {
        val track = currentTrack()
        val c = controller
        val x = extras()
        val pending = showingPending()
        val url = x?.getString(Playback.X_PAGE_URL) ?: x?.getString(Playback.X_SOURCE_URL)
        val local = x?.getString(Playback.X_LOCAL_URI) != null && x.getString(Playback.X_SOURCE) == "Скачано" && !pending
        val downloading = url != null && Jobs.all.any { it.active && it.url == url }
        val smode = SoundModes.current()
        val eqSub = when {
            SoundModes.isVocalReduce() -> "Минус"
            smode != SoundModes.Mode.NORMAL -> smode.label
            AudioFx.enabled(this) -> AudioFx.preset(this)
            else -> null
        }
        PlayerMenuSheet.show(
            a = this,
            track = track,
            c = c,
            eqSubtitle = eqSub,
            sleepLabel = SleepTimer.remainingLabel(),
            jamCode = AuraJam.roomCode(),
            canDownload = !pending && !local && !downloading && url != null,
            cb = PlayerMenuSheet.Callbacks(
                onQueue = { QueueSheet.show(this) { msg -> auraSnack(msg) } },
                onTuner = { AuraTuner.show(this, { msg -> auraSnack(msg) }) },
                onLyrics = { openLyrics() },
                onEqualizer = { startActivity(Intent(this, EqualizerActivity::class.java)) },
                onSleep = { SleepTimer.showSheet(this) { msg -> auraSnack(msg) } },
                onJam = { AuraJam.showSheet(this) { msg -> auraSnack(msg) } },
                onCarMode = { startActivity(Intent(this, CarModeActivity::class.java)) },
                onVisualChanged = {
                    applyVisualMode()
                    auraSnack(if (Settings.coverSmoke(this)) "Живая аура включена" else "Живая аура выключена")
                },
                onShuffle = { c?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled } },
                onRepeat = {
                    c?.let { p ->
                        p.repeatMode = when (p.repeatMode) {
                            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                            else -> Player.REPEAT_MODE_OFF
                        }
                        auraSnack(PlayerMenuSheet.repeatPillLabel(p.repeatMode))
                    }
                },
                onRingtone = {
                    track?.let { t ->
                        val curPosSec = c?.let { (Playback.position(it) / 1000L).toInt() }?.coerceAtLeast(0) ?: 0
                        val curDurSec = c?.let { (Playback.duration(it) / 1000L).toInt() }?.coerceAtLeast(0) ?: 0
                        val localFile = x?.getString(Playback.X_LOCAL_URI)?.let { SavedFile(it, t.label, "audio/mpeg") }
                        val directAudio = c?.currentMediaItem?.mediaId?.takeIf {
                            it.startsWith("http") && x?.getBoolean(Playback.X_PREVIEW) != true && x?.getBoolean(Playback.X_HEAD) != true
                        }
                        RingtoneMaker.show(
                            a = this,
                            t = t,
                            snack = { msg -> auraSnack(msg) },
                            local = localFile,
                            directUrl = directAudio,
                            currentPosSec = curPosSec,
                            durationSec = curDurSec,
                        )
                    }
                },
                onShare = { share() },
                onDownload = { downloadCurrent() },
                onSource = { track?.let { SourcePicker.show(this, it) } },
                onNotFound = {
                    track?.let { TransferActivity.openTrack(this, it, x?.getString(Playback.X_SOURCE_URL)) }
                },
                onTrackRadio = {
                    track?.let { t ->
                        auraSnack("Радио по треку «${t.title}»…")
                        Thread {
                            val radio = runCatching { Catalog.radio(t, listOf(t)) }.getOrDefault(emptyList())
                            runOnUiThread {
                                if (isDestroyed || isFinishing) return@runOnUiThread
                                if (radio.isNotEmpty()) {
                                    Playback.playAura(this, radio.map { Playback.QItem(it, Library.localFor(it), it.url) })
                                } else {
                                    auraSnack("Не удалось собрать радио по этому треку")
                                }
                            }
                        }.start()
                    }
                },
                onBookmarks = {
                    track?.let { t ->
                        val posMs = c?.let { Playback.position(it) } ?: 0L
                        TrackBookmarks.showSheet(
                            a = this,
                            track = t,
                            currentPosMs = posMs,
                            onSeek = { ms -> c?.let { Playback.seek(it, ms) } },
                            snack = { msg -> auraSnack(msg) },
                        )
                    }
                },
                onAbLoop = {
                    track?.let { t ->
                        val posMs = c?.let { Playback.position(it) } ?: 0L
                        AbLoopController.showSheet(this, t, posMs) { msg -> auraSnack(msg) }
                    }
                },
                onCoverStyleSelected = { style ->
                    currentCoverStyle = style
                    discRotates = style.rotatesDisc
                    coverStyleOverlay?.setStyle(style)
                    if (!style.rotatesDisc) cover.rotation = 0f
                    updateDiscHoleVisibility()
                    render()
                    auraSnack("Стиль обложки: ${style.label}")
                },
            ),
        )
    }

    private fun share() {
        val t = currentTrack() ?: return
        val item = controller?.currentMediaItem?.takeUnless { showingPending() }
        val info = item?.mediaMetadata?.extras
        val source = info?.getString(Playback.X_SOURCE_URL)
        val audio = info?.getString(Playback.X_LOCAL_URI) ?: item?.mediaId?.takeIf {
            it.startsWith("http") && info?.getBoolean(Playback.X_PREVIEW) != true && info?.getBoolean(Playback.X_HEAD) != true
        }
        showChoiceSheet(this, "Поделиться песней", listOf("Карточкой" to "", "MP3-файлом" to "")) { mode ->
            if (mode == 0) {
                val entry = LinkCache.prefetch(t, source)
                SongCard.share(this, entry.track, Images.cached(entry.track.cover), LinkCache.linksFor(entry))
            } else if (!preparingShare) {
                preparingShare = true
                val status = auraSnack("Готовлю MP3 · ${t.title}", Snackbar.LENGTH_INDEFINITE)
                Thread {
                    val result = runCatching { ShareMp3.intent(applicationContext, t, audio) }
                    runOnUiThread {
                        preparingShare = false
                        if (isDestroyed || isFinishing) return@runOnUiThread
                        status.dismiss()
                        result.onSuccess { startActivity(Intent.createChooser(it, "Отправить MP3")) }
                            .onFailure { auraSnack("Не удалось подготовить MP3", Snackbar.LENGTH_LONG) }
                    }
                }.start()
            }
        }
    }

    /** Скачать то, что звучит сейчас: по странице потока — без повторного поиска. */
    private fun downloadCurrent() {
        val x = extras() ?: return
        val url = x.getString(Playback.X_PAGE_URL) ?: x.getString(Playback.X_SOURCE_URL) ?: return
        val t = currentTrack()
        DownloadService.enqueue(this, url, Format.MP3, t?.label)
        auraSnack("Скачиваю «${t?.title ?: "песню"}»", Snackbar.LENGTH_LONG, "Загрузки") {
            startActivity(Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_SHOW_JOBS, true)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        }
    }

    private fun notFoundDialog(t: Track) {
        val report = (Streams.report(t) ?: "Отчёта пока нет — нажмите «Ещё раз».")
        val text = TextView(this).apply {
            this.text = report
            textSize = 13f
            setTextIsSelectable(true)
            setPadding(dp(24), dp(12), dp(24), dp(12))
        }
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("«${t.title}» не нашлась")
            .setView(android.widget.ScrollView(this).apply { addView(text) })
            .setPositiveButton("Источники") { _, _ -> SourcePicker.show(this, t, fresh = true) }
            .setNeutralButton("Скопировать журнал") { _, _ -> AppLog.copy(this) }
            .setNegativeButton("Закрыть", null).show()
    }
}

/** Диск перевёрнут обратной стороной — помним, пока приложение открыто. */
private var lastDiscAngle = 0f
private var discFlipped = false

/** Песня без обложки: нейтральные цвета фона и бегунка. */
private const val NO_COVER_TONE = 0xFF4A4C5C.toInt()
private const val NO_COVER_ACCENT = 0xFFD8D9E3.toInt()
