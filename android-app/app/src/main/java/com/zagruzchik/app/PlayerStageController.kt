package com.zagruzchik.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.R as M
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot

/**
 * Переиспользуемая сцена полного плеера (`PlayerStage`):
 * - В [MainActivity] работает прямо поверх **единой** спирали [sharedAurora] —
 *   переход `Главная ↔ Плеер` двигает камеру без перезапуска `Activity` и без сноса списка.
 * - В [NowPlayingActivity] работает как тонкая прозрачная обёртка для уведомлений,
 *   виджетов и вторичных экранов.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PlayerStageController(
    private val activity: AppCompatActivity,
    private val host: FrameLayout,
    private val sharedAurora: CosmicAuroraHeaderView?,
    private val isTv: Boolean = false,
    private val applyTopInset: Boolean = true,
    private val onRequestCollapse: () -> Unit,
    private val onCollapseDrag: (Float) -> Unit,
    private val onCollapseRelease: (Boolean) -> Unit,
    private val onSwitchToJobs: () -> Unit,
    private val onPaletteChanged: (() -> Unit)? = null,
) {
    private var rootView: View? = null
    private var mountedWaveStyle: Boolean? = null
    private var attached = false
    private var stageVisible = false
    private var started = false

    private var preparingShare = false
    private var controller: MediaController? = null
    private var cover: ImageView? = null
    private var title: TextView? = null
    private var artist: TextView? = null
    private var source: TextView? = null
    private var seekView: View? = null
    private val seek: AuraSeek? get() = seekView as? AuraSeek
    private var pos: TextView? = null
    private var dur: TextView? = null
    private var play: ImageButton? = null
    private var loading: View? = null
    private var status: TextView? = null
    private var retry: View? = null
    private var npLike: ImageView? = null
    private var npPrev: View? = null
    private var npShare: View? = null
    private var npHeader: TextView? = null
    private var npSpinner: View? = null
    private var npEq: EqBarsView? = null
    private var npLyricsPeek: View? = null
    private var npLyrPrev: TextView? = null
    private var npLyrNow: TextView? = null
    private var npLyrNext: TextView? = null
    private var npBackground: View? = null
    private var npDiscHole: View? = null
    private var playerAurora: CosmicAuroraHeaderView? = null
    private var coverStyleOverlay: CoverStyleOverlayView? = null
    private var coverCarousel: CoverCarouselView? = null
    private var glow: Aura.Glow? = null

    private val activeAurora: CosmicAuroraHeaderView? get() = sharedAurora ?: playerAurora

    private var coverBitmap: Bitmap? = null
    private var coverKey: Any? = null
    private var waveformKey: String? = null
    private var requestedCatalogCover: String? = null
    private var catalogCover: String? = null
    private var emptyCoverTrack: String? = null
    private var currentCoverPalette: IntArray? = null

    private val likeIdleTint by lazy {
        MaterialColors.getColor(activity, M.attr.colorOnSurface, 0xFFF4F4F5.toInt())
    }
    private val surfaceColor by lazy {
        cover?.let { MaterialColors.getColor(it, M.attr.colorSurface) } ?: AuraDesign.BG_DEEP
    }
    private var discRotates = false
    private var currentCoverStyle: CoverStyle = CoverStyle.CLEAN
    private val paletteExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()

    private var lastRenderedTitle: String? = null
    private var lastRenderedArtistKey: String? = null
    private var lastRenderedHeader: String? = null
    private var lastRenderedSaved: Boolean? = null
    private var lastRenderedLikeEnabled: Boolean? = null
    private var lastRenderedPlayRequested: Boolean? = null

    private var lyricsKey: String? = null
    private var lyrics: Lyrics.Result? = null
    private var translatedLyrics: List<Lyrics.Line>? = null
    private var lyricsInRu = false
    private var translatingKey: String? = null
    private var refreshTranslationBadge: (() -> Unit)? = null
    private var lyricsLangPill: TextView? = null
    private var lyricLine = -2

    private val discBack = DiscBack()
    private var front: Drawable? = null
    private var flipping = false
    private var shownKey: String? = null
    private var coverFade = false

    private var positionSecond = -1L
    private var durationSecond = -1L
    private var lastProgressMs = 0L
    private var progressTarget = 0f

    private var lastAuroraTouchX = 0f
    private var lastAuroraTouchY = 0f

    private val motion = DiscMotion(sharedLastDiscAngle)
    private val tempo = DiscTempo()
    private var discRequested = false
    private var scrubDrive = 0f
    private var lastScrub = -1f
    private var discSpinning = false
    private var discSpinLastMs = 0L

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (events.contains(Player.EVENT_POSITION_DISCONTINUITY)) progressItem = null
            if (stageVisible || sharedAurora == null) render()
        }
    }
    private val pendingListener = {
        if (stageVisible || sharedAurora == null) render()
    }

    private val progressAnimator = android.animation.ValueAnimator().apply {
        duration = 230L
        interpolator = android.view.animation.LinearInterpolator()
        addUpdateListener {
            val s = seek ?: return@addUpdateListener
            if (!s.isScrubbing) s.progress = it.animatedValue as Float
        }
    }
    private var progressItem: MediaItem? = null
    private var tickerPosted = false
    private val ticker = object : Runnable {
        override fun run() {
            if (!stageVisible && sharedAurora != null) {
                tickerPosted = false
                return
            }
            updateProgress()
            updateLyrics()
            tickerPosted = needsTicker()
            if (tickerPosted) seekView?.postDelayed(this, 500)
        }
    }

    private val discSpinTick = object : Runnable {
        override fun run() {
            val cv = cover ?: return
            if (!discSpinning || !ring || activity.isDestroyed || activity.isFinishing) return
            val now = android.os.SystemClock.uptimeMillis()
            val dt = if (discSpinLastMs == 0L) 0f else minOf(64L, now - discSpinLastMs) / 1000f
            discSpinLastMs = now
            val beat = if (discRequested) Exciter.beatNow() ?: 0f else 0f
            scrubDrive *= exp(-dt * 5f)
            val speed = if (discRequested) tempo.speed(BeatSink.timeline, BeatSink.presentedBeatUs(), BeatSink.lastBeatAgeMs()) else 22f
            motion.step(dt, discRequested, maxOf(beat, scrubDrive), speed)
            sharedLastDiscAngle = motion.degrees
            cv.rotation = motion.degrees
            discBack.pulse = motion.pulse
            coverStyleOverlay?.reflect(motion.degrees + 3f * motion.pulse)
            if (!discRequested && motion.speed == 0f) {
                updateDiscSpin(false, immediate = true)
                return
            }
            cv.postOnAnimation(this)
        }
    }

    private val ring get() = seekView is RingProgressView

    fun coverView(): ImageView? = cover

    /** Монтирует разметку плеера в [host] (с учётом выбранного стиля WAVE/RING). */
    fun attach() {
        val wantWave = Settings.playerStyle(activity) == Settings.PlayerStyle.WAVE
        if (attached && mountedWaveStyle == wantWave) return
        detachViews()
        mountedWaveStyle = wantWave
        attached = true
        stageVisible = sharedAurora == null

        val layoutRes = when {
            isTv -> R.layout.activity_now_playing_tv
            wantWave -> R.layout.activity_now_playing_wave
            else -> R.layout.activity_now_playing
        }
        val root = LayoutInflater.from(activity).inflate(layoutRes, host, false)
        host.removeAllViews()
        host.addView(root, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
        ))
        rootView = root

        if (applyTopInset) {
            root.findViewById<View>(R.id.npRootContent)?.let {
                // Внутри MainActivity плеер полноэкранный edge-to-edge, поэтому добавляем нижний inset жестовой полосы.
                AuraDesign.applySystemBarsPadding(it, applyTop = true, applyBottom = sharedAurora != null)
            }
        }

        cover = root.findViewById(R.id.npCover)
        title = root.findViewById(R.id.npTitle)
        artist = root.findViewById(R.id.npArtist)
        source = root.findViewById(R.id.npSource)
        npLike = root.findViewById(R.id.npLike)
        npPrev = root.findViewById(R.id.npPrev)
        npShare = root.findViewById(R.id.npShare)
        npHeader = root.findViewById(R.id.npHeader)
        npSpinner = root.findViewById(R.id.npSpinner)
        npEq = root.findViewById(R.id.npEq)
        npLyricsPeek = root.findViewById(R.id.npLyricsPeek)
        npLyrPrev = root.findViewById(R.id.npLyrPrev)
        npLyrNow = root.findViewById(R.id.npLyrNow)
        npLyrNext = root.findViewById(R.id.npLyrNext)
        npBackground = root.findViewById(R.id.npBackground)
        npDiscHole = root.findViewById(R.id.npDiscHole)
        pos = root.findViewById(R.id.npPos)
        dur = root.findViewById(R.id.npDur)
        play = root.findViewById(R.id.npPlay)
        loading = root.findViewById(R.id.npLoading)
        status = root.findViewById(R.id.npStatus)
        retry = root.findViewById(R.id.npRetry)

        val localAurora = root.findViewById<CosmicAuroraHeaderView?>(R.id.playerAurora)
        if (sharedAurora != null) {
            // Единый шейдер живёт в MainActivity — второй экземпляр не создаём и не рисуем.
            localAurora?.visibility = View.GONE
            playerAurora = null
        } else {
            playerAurora = localAurora?.apply { playerMode = true }
        }
        glow = Aura.Glow(root.findViewById(R.id.npAura))

        // Верхняя плашка источника — выбор площадки; долгое нажатие — диагностика.
        val headerView = npHeader
        val headerPill = headerView?.parent as? View
        val openSources = View.OnClickListener { currentTrack()?.let { SourcePicker.show(activity, it) } }
        headerView?.setOnClickListener(openSources)
        headerPill?.setOnClickListener(openSources)
        val headerLongClick = View.OnLongClickListener {
            val t = currentTrack() ?: return@OnLongClickListener false
            val report = "Старт: ${Playback.startInfo ?: "—"}\n\n" + (Streams.report(t) ?: "Поиска не было: источник уже был известен или песня играла с телефона.")
            MaterialAlertDialogBuilder(activity)
                .setTitle("Как включилась «${t.title}»")
                .setMessage(report)
                .setPositiveButton("Скопировать") { _, _ ->
                    activity.getSystemService(ClipboardManager::class.java)
                        ?.setPrimaryClip(ClipData.newPlainText("SoundAura", "${t.artist} — ${t.title}\n$report"))
                }
                .setNeutralButton("Скопировать журнал") { _, _ -> AppLog.copy(activity) }
                .setNegativeButton("Закрыть", null).show()
            true
        }
        headerView?.setOnLongClickListener(headerLongClick)
        headerPill?.setOnLongClickListener(headerLongClick)

        seekView = root.findViewById(if (isTv && wantWave) R.id.npTvWaveSeek else R.id.npSeek)
        if (isTv) {
            root.findViewById<View>(R.id.npSeek).isVisible = !wantWave
            root.findViewById<View>(R.id.npTvDiscHole).isVisible = !wantWave
            root.findViewById<View>(R.id.npTvWaveSeek).visibility = if (wantWave) View.VISIBLE else View.INVISIBLE
            if (wantWave) cover?.let { cv ->
                (cv.layoutParams as FrameLayout.LayoutParams).apply {
                    setMargins(0, 0, 0, 0)
                    cv.layoutParams = this
                }
            }
        }

        // Обложка — физическая Poweramp-карусель (prev | current | next).
        val box = root.findViewById<ViewGroup>(R.id.npCoverBox)
        val frame = root.findViewById<View>(R.id.npCoverFrame)
        currentCoverStyle = CoverStyle.current(activity)
        discRotates = currentCoverStyle.rotatesDisc
        (frame as? FrameLayout)?.let { f ->
            coverStyleOverlay = CoverStyleOverlayView(activity).also { ov ->
                ov.setStyle(currentCoverStyle)
                f.addView(ov, FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
                ))
            }
        }
        updateDiscHoleVisibility()
        if (!isTv) {
            coverCarousel = CoverCarouselView(activity).also { car ->
                car.attachCenter(frame)
                car.onDragProgress = { frac ->
                    val fade = 1f - abs(frac) * 0.25f
                    title?.alpha = fade
                    artist?.alpha = fade
                    if (abs(frac) > 0.02f) {
                        activeAurora?.nudgeCamera(frac * 0.04f)
                    }
                }
                car.onSwipePalette = { neighborPalette, frac ->
                    val base = currentCoverPalette ?: CosmicAuroraHeaderView.sharedCoverColors
                    if (base != null && base.size >= 3) {
                        activeAurora?.setLivePaletteBlend(base, neighborPalette, frac)
                    }
                }
                box.addView(car, FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
                ))
            }
        }

        if (!isTv) {
            val layer = root.findViewById<View>(R.id.npAura).parent as ViewGroup
            if (layer is FrameLayout) {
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
                    onSwipeDown = { onRequestCollapse() },
                    onHorizontal = { right -> if (right) Playback.next(activity) else Playback.previous(activity) },
                    onCollapseDrag = onCollapseDrag,
                    onCollapseRelease = onCollapseRelease,
                    onHorizontalDrag = { dx -> coverCarousel?.setRawDragX(dx) },
                    onHorizontalRelease = { dx, vx ->
                        val car = coverCarousel
                        if (car == null) {
                            if (dx < 0) Playback.next(activity) else Playback.previous(activity)
                        } else {
                            val stride = car.currentStridePx()
                            val toNext = dx < 0f || (dx == 0f && vx < 0f)
                            val hasTarget = if (toNext) car.hasNext else car.hasPrev
                            if (CoverCarouselMath.shouldCommit(dx, stride, vx, hasTarget)) {
                                runCatching { frame.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK) }
                                car.animateCommit(toNext) {
                                    if (toNext) Playback.next(activity) else Playback.previous(activity)
                                }
                            } else {
                                currentCoverPalette?.let { activeAurora?.setCoverPalette(it) }
                                car.animateSnapBack()
                            }
                        }
                    },
                    onSwipeUp = { QueueSheet.show(activity) { msg -> activity.auraSnack(msg) } },
                )
            }
        }

        applyVisualMode()
        root.findViewById<View?>(R.id.npQueue)?.setOnClickListener {
            QueueSheet.show(activity) { msg -> activity.auraSnack(msg) }
        }
        box.addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ ->
            val w = (r - l).coerceAtLeast(0)
            val h = (b - t).coerceAtLeast(0)
            val side = minOf(w, h).coerceAtLeast(0)
            val car = coverCarousel
            if (car != null) {
                if (side > 0) car.post {
                    car.updateGeometry(w, h)
                    if (ring) cover?.let { cv ->
                        (cv.layoutParams as? FrameLayout.LayoutParams)?.apply {
                            val m = (side * 0.068f).toInt()
                            setMargins(m, m, m, m)
                            cv.layoutParams = this
                        }
                    }
                }
            } else if (frame.layoutParams.width != side) frame.post {
                frame.layoutParams = frame.layoutParams.apply { width = side; height = side }
                if (ring) cover?.let { cv ->
                    (cv.layoutParams as FrameLayout.LayoutParams).apply {
                        val m = (side * 0.068f).toInt()
                        setMargins(m, m, m, m)
                        cv.layoutParams = this
                    }
                }
            }
        }

        root.findViewById<View>(R.id.npClose).setOnClickListener { onRequestCollapse() }
        fun springTap(v: View) {
            v.animate().cancel()
            v.scaleX = 0.88f; v.scaleY = 0.88f
            v.animate().scaleX(1f).scaleY(1f).setDuration(Ui.FAST)
                .setInterpolator(Ui.curve()).start()
        }
        play?.setOnClickListener { v ->
            v.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
            springTap(v)
            controller?.let { setPlaying(it, !wantsToPlay(it)) }
        }
        npPrev?.setOnClickListener { v ->
            v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
            springTap(v)
            coverCarousel?.animateProgrammaticStep(toNext = false)
            Playback.previous(activity)
        }
        root.findViewById<View>(R.id.npNext).setOnClickListener { v ->
            v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
            springTap(v)
            coverCarousel?.animateProgrammaticStep(toNext = true)
            Playback.next(activity)
        }
        if (isTv || root.findViewById<View>(R.id.npAura).parent !is FrameLayout) {
            Swipe.attach(frame, onRight = { Playback.next(activity) }, onLeft = { Playback.previous(activity) })
        }
        seekView?.isFocusable = true
        frame.apply {
            setOnClickListener { flipDisc() }
            isFocusable = ring || !isTv
        }
        seek?.onScrub = { f ->
            if (lastScrub < 0f) activeAurora?.setScrubbing(true)
            if (lastScrub >= 0f) scrubDrive = maxOf(scrubDrive, (abs(f - lastScrub) * 28f).coerceAtMost(1f))
            lastScrub = f
            progressAnimator.cancel()
            positionSecond = -1L
            val d = controller?.let { Playback.duration(it) } ?: 0
            if (d > 0) pos?.text = time((f * d).toLong())
            activeAurora?.setScrollOffset((f * 1800f).toInt())
        }
        seek?.onSeek = { f ->
            lastScrub = -1f
            activeAurora?.setScrubbing(false)
            activeAurora?.setPlaybackIntensity(controller?.isPlaying == true)
            controller?.let { c -> val d = Playback.duration(c); if (d > 0) Playback.seek(c, (f * d).toLong()) }
        }
        retry?.setOnClickListener { Playback.retry(activity) }
        status?.setOnClickListener { Playback.Pending.track?.takeIf { Playback.Pending.error != null }?.let(::notFoundDialog) }
        npLike?.setOnClickListener { toggleLike() }
        npShare?.setOnClickListener { share() }
        root.findViewById<View>(R.id.npEqualizer).setOnClickListener {
            activity.startActivity(Intent(activity, EqualizerActivity::class.java))
        }
        root.findViewById<View>(R.id.npMore).setOnClickListener { showActions() }

        val lyricsPeek = npLyricsPeek as? ViewGroup
        if (lyricsPeek != null) {
            lyricsPeek.background = AuraDesign.glassCard(
                ctx = activity,
                radiusDp = 20,
                fill = 0xB8110E1E.toInt(),
                stroke = Color.TRANSPARENT,
                strokeWidthDp = 0f,
            )
            lyricsPeek.setOnClickListener { openLyrics() }
            val langPill = TextView(activity).apply {
                text = "文A"
                textSize = 12f
                gravity = Gravity.CENTER
                includeFontPadding = false
                typeface = ResourcesCompat.getFont(activity, R.font.onest_bold)
                contentDescription = "Перевести бегущий текст"
                isClickable = true; isFocusable = true
                fun paintPill() {
                    val ru = LyricsTranslator.isEnabledInPlayer(activity)
                    val acc = AuraDesign.accent(activity)
                    setTextColor(if (ru) Color.WHITE else 0xE6FFFFFF.toInt())
                    background = AuraDesign.rippleCard(
                        ctx = activity,
                        radiusDp = 14,
                        fill = if (ru) ColorUtils.setAlphaComponent(acc, 0x77) else 0x26FFFFFF,
                        stroke = if (ru) ColorUtils.setAlphaComponent(acc, 0xCC) else 0x33FFFFFF,
                    )
                }
                refreshTranslationBadge = { paintPill() }
                paintPill()
                setOnClickListener {
                    val nextRu = !LyricsTranslator.isEnabledInPlayer(activity)
                    LyricsTranslator.setEnabledInPlayer(activity, nextRu)
                    paintPill()
                    lyricLine = -2
                    updateLyrics()
                    activity.auraSnack(if (nextRu) "Перевод строк: включён" else "Перевод строк: оригинал")
                }
            }
            lyricsLangPill = langPill
            val peekParent = lyricsPeek.parent as? ViewGroup
            if (peekParent != null) {
                val idx = peekParent.indexOfChild(lyricsPeek)
                val origLp = lyricsPeek.layoutParams
                peekParent.removeViewAt(idx)
                val wrap = FrameLayout(activity).apply {
                    clipChildren = false; clipToPadding = false
                }
                wrap.addView(lyricsPeek, FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                ))
                wrap.addView(langPill, FrameLayout.LayoutParams(activity.dp(40), activity.dp(24)).apply {
                    gravity = Gravity.TOP or Gravity.END
                    topMargin = activity.dp(7); marginEnd = activity.dp(10)
                })
                langPill.isVisible = false
                peekParent.addView(wrap, idx, origLp)
            }
        }

        artist?.setOnClickListener {
            val raw = currentTrack()?.artist?.takeIf { it.isNotBlank() && it != "Скачано" } ?: return@setOnClickListener
            ArtistUtils.openArtistOrPicker(activity, raw, title?.text?.toString().orEmpty())
        }

        val castButton = root.findViewById<androidx.mediarouter.app.MediaRouteButton>(R.id.npCast)
        activity.setupCastButton(castButton)
        root.findViewById<View>(R.id.npCastSlot).isVisible = isTv || castButton.isVisible
        if (isTv) setupTvFocus(root, castButton)

        if (started) render()
    }

    /** Пересоздаёт внутренний layout сцены, если пользователь переключил стиль WAVE ↔ RING. */
    fun rebindLayoutIfStyleChanged() {
        val wantWave = Settings.playerStyle(activity) == Settings.PlayerStyle.WAVE
        if (attached && mountedWaveStyle != wantWave) {
            attach()
            if (stageVisible) render()
        }
    }

    fun onStageShown() {
        stageVisible = true
        rebindLayoutIfStyleChanged()
        coverCarousel?.resetSwipeState()
        render()
        if (!started) onStart()
    }

    fun onStageHidden() {
        if (sharedAurora == null) return
        stageVisible = false
        seekView?.removeCallbacks(ticker)
        tickerPosted = false
        progressAnimator.cancel()
        updateDiscSpin(false, immediate = true)
        coverStyleOverlay?.setPlaying(false)
        npEq?.playing(false)
    }

    fun onStart() {
        started = true
        Playback.Pending.listen(pendingListener)
        Playback.controller(activity) { c ->
            if (!activity.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) return@controller
            controller?.removeListener(listener)
            controller = c
            c.addListener(listener)
            if (stageVisible || sharedAurora == null) render()
        }
        if (stageVisible || sharedAurora == null) render()
        if (sharedAurora == null && (!activity.window.decorView.isInTouchMode || isTv)) {
            play?.post { if (!activity.isFinishing && !activity.isDestroyed) play?.requestFocus() }
        }
    }

    fun onStop() {
        started = false
        Playback.Pending.unlisten(pendingListener)
        controller?.removeListener(listener)
        controller = null
        seekView?.removeCallbacks(ticker)
        tickerPosted = false
        progressAnimator.cancel()
        updateDiscSpin(false, immediate = true)
        glow?.stop()
        if (sharedAurora == null) playerAurora?.setPlaybackIntensity(false)
        coverStyleOverlay?.setPlaying(false)
        discBack.pulse = 0f
        npEq?.playing(false)
    }

    fun onDestroy() {
        detachViews()
        paletteExecutor.shutdownNow()
    }

    private fun detachViews() {
        updateDiscSpin(false, immediate = true)
        seekView?.removeCallbacks(ticker)
        tickerPosted = false
        progressAnimator.cancel()
        glow?.stop()
        coverKey = null
        emptyCoverTrack = null
        requestedCatalogCover = null
        catalogCover = null
        waveformKey = null
        shownKey = null
        lastRenderedTitle = null
        lastRenderedArtistKey = null
        lastRenderedHeader = null
        lastRenderedSaved = null
        lastRenderedLikeEnabled = null
        lastRenderedPlayRequested = null
        attached = false
        rootView = null
        coverCarousel = null
        coverStyleOverlay = null
        playerAurora = null
        glow = null
    }

    fun onTouchEventForAurora(ev: MotionEvent) {
        val aurora = playerAurora ?: return
        if (!aurora.isVisible) return
        val w = activity.window.decorView.width.coerceAtLeast(1).toFloat()
        val h = activity.window.decorView.height.coerceAtLeast(1).toFloat()
        val normX = (ev.rawX / w).coerceIn(0f, 1f)
        val normY = (ev.rawY / h).coerceIn(0f, 1f)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastAuroraTouchX = ev.rawX
                lastAuroraTouchY = ev.rawY
                aurora.onTouchImpulse(normX, normY, 0.45f, true)
            }
            MotionEvent.ACTION_MOVE -> {
                val dist = hypot(ev.rawX - lastAuroraTouchX, ev.rawY - lastAuroraTouchY)
                val force = (0.35f + dist / 45f).coerceIn(0.35f, 1f)
                lastAuroraTouchX = ev.rawX
                lastAuroraTouchY = ev.rawY
                aurora.onTouchImpulse(normX, normY, force, true)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                aurora.onTouchImpulse(normX, normY, 0.2f, false)
            }
        }
    }

    fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN) return false
        val c = controller
        when (event.keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY,
            KeyEvent.KEYCODE_MEDIA_PAUSE,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_SPACE -> {
                if (c != null && event.repeatCount == 0) {
                    val shouldPlay = when (event.keyCode) {
                        KeyEvent.KEYCODE_MEDIA_PLAY -> true
                        KeyEvent.KEYCODE_MEDIA_PAUSE -> false
                        else -> !wantsToPlay(c)
                    }
                    setPlaying(c, shouldPlay)
                }
                return true
            }
            KeyEvent.KEYCODE_MEDIA_NEXT,
            KeyEvent.KEYCODE_CHANNEL_UP -> {
                coverCarousel?.animateProgrammaticStep(toNext = true)
                Playback.next(activity)
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PREVIOUS,
            KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                coverCarousel?.animateProgrammaticStep(toNext = false)
                Playback.previous(activity)
                return true
            }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                if (c != null) {
                    val d = Playback.duration(c)
                    val target = (Playback.position(c) + 10_000L).let { if (d > 0) minOf(d, it) else it }
                    Playback.seek(c, target)
                }
                return true
            }
            KeyEvent.KEYCODE_MEDIA_REWIND -> {
                if (c != null) Playback.seek(c, maxOf(0L, Playback.position(c) - 10_000L))
                return true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                val f = activity.currentFocus
                if (c != null && (f === seekView || f?.id == R.id.npCoverFrame)) {
                    val d = Playback.duration(c)
                    val target = (Playback.position(c) + 10_000L).let { if (d > 0) minOf(d, it) else it }
                    Playback.seek(c, target)
                    return true
                }
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                val f = activity.currentFocus
                if (c != null && (f === seekView || f?.id == R.id.npCoverFrame)) {
                    Playback.seek(c, maxOf(0L, Playback.position(c) - 10_000L))
                    return true
                }
            }
        }
        return false
    }

    private fun setupTvFocus(root: View, castButton: androidx.mediarouter.app.MediaRouteButton) {
        val control = activity.resources.getDimensionPixelSize(R.dimen.player_control_size)
        val gap = activity.resources.getDimensionPixelSize(R.dimen.player_control_gap)
        val close = root.findViewById<View>(R.id.npClose)
        close.layoutParams = (close.layoutParams as android.widget.LinearLayout.LayoutParams).apply {
            marginEnd = (control + gap) * 2
        }
        val header = root.findViewById<View>(R.id.npHeader)
        header.isFocusable = true
        close.nextFocusRightId = R.id.npHeader
        header.nextFocusLeftId = R.id.npClose
        header.nextFocusRightId = R.id.npCast
        castButton.nextFocusLeftId = R.id.npHeader
        castButton.nextFocusRightId = R.id.npEqualizer
        root.findViewById<View>(R.id.npEqualizer).nextFocusLeftId = R.id.npCast
        seekView?.let { sv ->
            sv.nextFocusUpId = R.id.npHeader
            sv.nextFocusDownId = R.id.npPlay
            play?.nextFocusUpId = sv.id
            header.nextFocusDownId = sv.id
        }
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

    private fun updateDiscSpin(shouldSpin: Boolean, immediate: Boolean = false) {
        discRequested = shouldSpin
        val cv = cover ?: return
        if (!ring) return
        if (shouldSpin) {
            if (!discSpinning) {
                discSpinning = true
                discSpinLastMs = android.os.SystemClock.uptimeMillis()
                cv.removeCallbacks(discSpinTick)
                cv.postOnAnimation(discSpinTick)
            }
        } else if (discSpinning && immediate) {
            motion.stop()
            discSpinning = false
            discSpinLastMs = 0L
            cv.removeCallbacks(discSpinTick)
        }
    }

    private fun needsTicker(): Boolean {
        val c = controller ?: return false
        return c.isPlaying || (!showingPending() && extras()?.getBoolean(Playback.X_PREVIEW) == true && c.playWhenReady)
    }

    private fun extras(): Bundle? = controller?.currentMediaItem?.mediaMetadata?.extras

    private fun showingPending(): Boolean {
        val p = Playback.Pending
        return p.track != null && (p.loading || p.error != null)
    }

    private fun currentTrack(): Track? {
        if (showingPending()) return Playback.Pending.track
        val m = controller?.mediaMetadata ?: return null
        val t = m.title?.toString() ?: return null
        return Track(
            t,
            m.artist?.toString().orEmpty(),
            durationSec = m.extras?.getInt(Playback.X_TRACK_DURATION) ?: 0,
            cover = m.artworkUri?.toString(),
            explicit = m.extras?.getBoolean(Playback.X_EXPLICIT) == true || Match.isUncensored(t),
        )
    }

    fun render() {
        if (!attached) return
        val c = controller
        if (c != null && !showingPending() &&
            c.currentMediaItem?.mediaMetadata?.extras?.let {
                it.getBoolean(Playback.X_VIDEO) || it.getString(Playback.X_LOCAL_MIME)?.startsWith("video/") == true
            } == true
        ) {
            if (sharedAurora == null) {
                activity.startActivity(Intent(activity, PlayerActivity::class.java))
                activity.finish()
            } else {
                onRequestCollapse()
                activity.startActivity(Intent(activity, PlayerActivity::class.java))
            }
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
            npLike?.isEnabled = likeEnabled
            npLike?.setImageResource(if (saved) R.drawable.ic_favorite else R.drawable.ic_favorite_border)
            npLike?.imageTintList = ColorStateList.valueOf(if (saved) Aura.PINK else likeIdleTint)
            npLike?.contentDescription = if (saved) "Убрать из любимого" else "В любимое"
        }
        val prevEnabled = c != null && (Playback.hasPrevious(c) || c.currentPosition > 4_000L)
        if (npPrev?.isEnabled != prevEnabled) npPrev?.isEnabled = prevEnabled
        if (npShare?.isEnabled != likeEnabled) npShare?.isEnabled = likeEnabled
        if (loading?.isVisible != pending) loading?.isVisible = pending
        if (pending || extras()?.getBoolean(Playback.X_PREVIEW) == true) {
            if (npLyricsPeek?.isVisible == true) npLyricsPeek?.isVisible = false
            lyricLine = -2
        }
        val nowKey = if (pending) p.track?.let { it.title + "|" + it.artist } else c?.mediaMetadata?.let { "${it.title}|${it.artist}" }
        val changed = nowKey != null && nowKey != shownKey
        if (changed) {
            shownKey = nowKey
            title?.let { fadeIn(it, 0) }
            artist?.let { fadeIn(it, 40) }
            source?.let { fadeIn(it, 80) }
            coverFade = true
            activeAurora?.nudgeCamera(0.45f)
        }
        if (pending) {
            val t = p.track!!
            if (lastRenderedTitle != t.title) {
                lastRenderedTitle = t.title
                title?.text = t.title
            }
            val artistKey = "${t.artist}|${t.title}|"
            if (lastRenderedArtistKey != artistKey) {
                lastRenderedArtistKey = artistKey
                artist?.let { ArtistUtils.setArtistLinks(it, t.artist, t.title) }
            }
            val srcText = if (p.error != null) "Недоступно" else ""
            if (source?.text?.toString() != srcText) source?.text = srcText
            source?.isVisible = p.error != null
            val stText = if (p.error != null) "Недоступно" + (if (p.error!!.startsWith("Включаю следующую")) " · следующая" else "") else "Загрузка…"
            if (status?.text?.toString() != stText) status?.text = stText
            val hdr = "Сейчас играет"
            if (lastRenderedHeader != hdr) {
                lastRenderedHeader = hdr
                npHeader?.text = hdr
            }
            val showSpinner = p.error == null
            if (npSpinner?.isVisible != showSpinner) npSpinner?.isVisible = showSpinner
            if (retry?.isVisible != !showSpinner) retry?.isVisible = !showSpinner
            setCover(t.cover ?: LinkCache.get(t)?.track?.cover, null)
        } else if (c != null && c.mediaItemCount > 0) {
            val m = c.mediaMetadata
            val titleStr = m.title?.toString() ?: "Без названия"
            if (lastRenderedTitle != titleStr) {
                lastRenderedTitle = titleStr
                title?.text = titleStr
            }
            val artistStr = m.artist?.toString().orEmpty()
            val albumStr = m.albumTitle?.toString()
            val artistKey = "$artistStr|$titleStr|${albumStr.orEmpty()}"
            if (lastRenderedArtistKey != artistKey) {
                lastRenderedArtistKey = artistKey
                artist?.let { ArtistUtils.setArtistLinks(it, artistStr, titleStr, albumStr) }
            }
            val x = extras()
            val src = x?.getString(Playback.X_SOURCE)
            val isPreview = x?.getBoolean(Playback.X_PREVIEW) == true
            val tv = Cast.deviceName(activity)
            val srcText = if (tv != null) "На телевизоре: $tv" else ""
            if (source?.text?.toString() != srcText) source?.text = srcText
            val srcVis = if (tv != null) View.VISIBLE else View.GONE
            if (source?.visibility != srcVis) source?.visibility = srcVis
            val isLightAudio = src?.startsWith("LightAudio") == true
            setCover(
                m.artworkUri?.toString()?.takeUnless { Images.isLogoCover(it) },
                if (isLightAudio) null else m.artworkData,
            )
            val hdr = when {
                tv != null -> tv
                src == "Скачано" || src.equals("памяти", ignoreCase = true) || src.equals("из памяти", ignoreCase = true) -> "На телефоне"
                isPreview -> "Фрагмент"
                src != null -> src.substringBefore(" · ").replaceFirstChar { it.uppercase() }
                else -> "Сейчас играет"
            }
            if (lastRenderedHeader != hdr) {
                lastRenderedHeader = hdr
                npHeader?.text = hdr
            }
            if (!isPreview) loadLyrics(Track(
                m.title?.toString().orEmpty(),
                m.artist?.toString().orEmpty(),
                (Playback.duration(c) / 1000).toInt().coerceAtLeast(0),
            ))
            (seekView as? WaveSeekView)?.let { w ->
                val tTitle = m.title?.toString().orEmpty()
                val tArtist = m.artist?.toString().orEmpty()
                val s = (tTitle + tArtist).hashCode()
                if (w.seed != s) {
                    w.seed = s
                    val tr = Track(tTitle, tArtist)
                    val uri = c.currentMediaItem?.localConfiguration?.uri
                    val localPath = TrackWaveform.resolveLocalPath(activity, tr, uri)
                    TrackWaveform.load(activity, Library.key(tr), localPath) { samples ->
                        if (w.seed == s) w.setSamples(samples)
                    }
                }
            }
        }
        val playing = c?.isPlaying == true
        npEq?.playing(playing)
        val playRequested = c?.let(::wantsToPlay) == true
        if (lastRenderedPlayRequested != playRequested) {
            lastRenderedPlayRequested = playRequested
            play?.setImageResource(if (playRequested) R.drawable.ic_pause else R.drawable.ic_play_arrow)
            play?.contentDescription = if (playRequested) "Пауза" else "Играть"
        }
        val eco = BatteryEcoMode.isEcoActive(activity)
        val visualPlaying = playing && !eco
        glow?.playing(visualPlaying && !isTv && activeAurora?.isVisible != true)
        activeAurora?.setPlaybackIntensity(visualPlaying)
        coverStyleOverlay?.setPlaying(visualPlaying)
        updateDiscSpin(playing && discRotates)
        Playback.adjacentTracks().let { (pTrack, nTrack) ->
            coverCarousel?.bindAdjacent(pTrack, nTrack)
        }
        updateDiscHoleVisibility()
        val playEnabled = !pending && c?.isCommandAvailable(Player.COMMAND_PLAY_PAUSE) == true
        if (play?.isEnabled != playEnabled) play?.isEnabled = playEnabled
        updateProgress()
        if (needsTicker() && !tickerPosted) {
            tickerPosted = true
            seekView?.postDelayed(ticker, 500)
        }
    }

    private fun setCover(url: String?, data: ByteArray?, allowRemembered: Boolean = true) {
        val track = currentTrack()
        val trackKey = track?.let(Library::key)
        val cv = cover ?: return
        if (data == null && track != null && trackKey != null && requestedCatalogCover != trackKey) {
            requestedCatalogCover = trackKey
            catalogCover = Images.cachedArtworkUrl(track)
            if (catalogCover == null) Images.resolveCover(track) { candidate ->
                if (activity.isDestroyed || activity.isFinishing || requestedCatalogCover != trackKey ||
                    currentTrack()?.let(Library::key) != trackKey
                ) return@resolveCover
                val applyCandidate: (String) -> Unit = { chosen ->
                    Playback.updateCurrentArtworkIfMissing(activity, trackKey, chosen)
                    Images.loadCover(chosen) { bitmap ->
                        if (bitmap != null && !activity.isDestroyed && !activity.isFinishing &&
                            requestedCatalogCover == trackKey && currentTrack()?.let(Library::key) == trackKey
                        ) {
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
                        activity.runOnUiThread {
                            if (!activity.isDestroyed && !activity.isFinishing && requestedCatalogCover == trackKey &&
                                currentTrack()?.let(Library::key) == trackKey
                            ) {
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
            Images.loadArtwork(data, activity.dp(512)) { bitmap ->
                if (coverKey == key && !activity.isDestroyed) {
                    if (bitmap != null) applyCover(bitmap) else setCover(url, null)
                }
            }
            return
        }
        if (resolvedUrl == null) {
            if (coverBitmap != null && showingPending()) return
            if (trackKey != null && emptyCoverTrack == trackKey) return
            emptyCoverTrack = trackKey
            coverBitmap = null
            if (ring) setFront(android.graphics.drawable.LayerDrawable(arrayOf(
                GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(MaterialColors.getColor(cv, M.attr.colorSurfaceContainerHighest)) },
                androidx.core.content.ContextCompat.getDrawable(activity, R.drawable.ic_music_note_white)?.mutate()?.apply { alpha = 0x55 },
            )).apply { val p = (cv.width.takeIf { it > 0 } ?: activity.dp(240)) * 3 / 10; setLayerInset(1, p, p, p, p) })
            else cv.setImageResource(R.drawable.player_artwork)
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
            if (coverKey != key || activity.isDestroyed) return@loadCover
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

    private fun applyVisualMode() {
        val showAurora = !isTv && Settings.coverSmoke(activity)
        if (sharedAurora == null) {
            playerAurora?.visibility = if (showAurora) View.VISIBLE else View.GONE
        }
        npBackground?.visibility = if (showAurora) View.GONE else View.VISIBLE
        rootView?.findViewById<View?>(R.id.npAura)?.visibility = if (showAurora) View.INVISIBLE else View.VISIBLE
    }

    private fun setFront(d: Drawable) {
        val cv = cover ?: return
        front = d
        cv.rotation = motion.degrees
        cv.setImageDrawable(if (sharedDiscFlipped) discBack else d)
    }

    private fun flipDisc() {
        val cv = cover ?: return
        if (!ring || flipping) return
        flipping = true
        cv.cameraDistance = activity.resources.displayMetrics.density * 9000
        cv.animate().rotationY(90f).setDuration(170).setInterpolator(AccelerateInterpolator()).withLayer().withEndAction {
            sharedDiscFlipped = !sharedDiscFlipped
            cv.setImageDrawable(if (sharedDiscFlipped) discBack else front)
            cv.rotationY = -90f
            cv.animate().rotationY(0f).setDuration(190).setInterpolator(DecelerateInterpolator()).withLayer()
                .withEndAction {
                    flipping = false
                    updateDiscSpin(controller?.isPlaying == true)
                }.start()
        }.start()
    }

    private fun fadeIn(v: View, delay: Long) {
        v.animate().cancel()
        v.alpha = 0f; v.translationY = activity.dp(6).toFloat()
        v.animate().alpha(1f).translationY(0f).setStartDelay(delay).setDuration(220)
            .setInterpolator(Ui.curve()).withLayer().start()
    }

    private fun applyCover(b: Bitmap) {
        val cv = cover ?: return
        if (!flipping && !sharedDiscFlipped && (coverFade || coverBitmap != null && coverBitmap !== b)) {
            coverFade = false
            cv.animate().cancel()
            cv.rotationY = 0f; flipping = false
            cv.alpha = 0.72f; cv.scaleX = 0.985f; cv.scaleY = 0.985f
            cv.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(Ui.SLOW)
                .setInterpolator(Ui.curve()).withLayer().start()
        }
        coverBitmap = b
        if (ring) setFront(disc(b)) else cv.setImageBitmap(b)
        paintBackground(b)
    }

    private fun disc(b: Bitmap): Drawable {
        val sq = if (b.width == b.height) b else {
            val side = minOf(b.width, b.height)
            Bitmap.createBitmap(b, (b.width - side) / 2, (b.height - side) / 2, side, side)
        }
        return androidx.core.graphics.drawable.RoundedBitmapDrawableFactory.create(activity.resources, sq).apply {
            isCircular = true; setAntiAlias(true)
        }
    }

    private fun paintBackground(b: Bitmap?) {
        fun applyPalette(palette: IntArray?) {
            currentCoverPalette = palette
            val c1 = palette?.firstOrNull()
            seek?.accent = c1?.let { Images.accentColor(it) } ?: STAGE_NO_COVER_ACCENT
            if (palette != null) {
                activeAurora?.setCoverPalette(palette)
                CosmicAuroraHeaderView.setActiveCoverColors(palette)
                onPaletteChanged?.invoke()
            } else {
                activeAurora?.setCoverPalette(AuraDesign.FALLBACK_ACCENT, AuraDesign.FALLBACK_ACCENT_2, 0xFF00F5D4.toInt())
            }
            val tone = c1?.let { if (activeAurora?.isVisible == true) it else ColorUtils.blendARGB(it, Aura.VIOLET, 0.25f) } ?: STAGE_NO_COVER_TONE
            glow?.color(tone)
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
            activity.runOnUiThread {
                if (!activity.isDestroyed && !activity.isFinishing && coverBitmap === b) {
                    applyPalette(palette)
                }
            }
        }
    }

    private fun updateProgress() {
        val c = controller ?: return
        val s = seek ?: return
        val pending = showingPending()
        val d = if (pending) 0L else Playback.duration(c).coerceAtLeast(0)
        val p = if (pending) 0L else Playback.position(c).coerceAtLeast(0)
        if (!pending) AbLoopController.checkAndLoop(c, currentTrack()?.let(Library::key))
        if (!s.isScrubbing) {
            val fraction = if (d > 0) (p.toFloat() / d).coerceIn(0f, 1f) else 0f
            val item = c.currentMediaItem
            val smooth = c.isPlaying && !pending && item == progressItem &&
                p >= lastProgressMs && p - lastProgressMs < 1_000L
            progressItem = item
            lastProgressMs = p
            if (progressTarget != fraction || !smooth) {
                progressTarget = fraction
                progressAnimator.cancel()
                if (smooth && fraction > s.progress) {
                    progressAnimator.setFloatValues(s.progress, fraction)
                    progressAnimator.start()
                } else if (s.progress != fraction) {
                    s.progress = fraction
                }
            }
            if (positionSecond != p / 1000) {
                positionSecond = p / 1000
                pos?.text = time(p)
            }
        }
        if (durationSecond != d / 1000) {
            durationSecond = d / 1000
            dur?.text = time(d)
        }
    }

    private fun time(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }

    private fun loadLyrics(t: Track) {
        if (t.title.isBlank() || !Settings.lyricsInPlayer(activity)) {
            lyricsKey = null
            lyrics = null
            translatedLyrics = null
            npLyricsPeek?.isVisible = false
            lyricsLangPill?.isVisible = false
            return
        }
        val key = Library.key(t)
        if (key == lyricsKey) return
        lyricsKey = key; lyrics = null; translatedLyrics = null; translatingKey = null; lyricLine = -2
        lyricsInRu = LyricsTranslator.isEnabledInPlayer(activity)
        npLyricsPeek?.isVisible = false
        lyricsLangPill?.isVisible = false
        kotlin.concurrent.thread(name = "lyrics-load") {
            val r = runCatching { Lyrics.find(t) }.getOrNull()
            val tr = if (r != null && r.synced.isNotEmpty() && LyricsTranslator.isEnabledInPlayer(activity)) {
                LyricsTranslator.cached(t) ?: runCatching { LyricsTranslator.translateSynced(t, r.synced) }.getOrNull()
            } else null
            activity.runOnUiThread {
                if (lyricsKey == key && !activity.isDestroyed) {
                    lyrics = r
                    translatedLyrics = tr
                    updateLyrics()
                }
            }
        }
    }

    private fun updateLyrics() {
        val peek = npLyricsPeek ?: return
        val r = lyrics
        val c = controller
        val preview = extras()?.getBoolean(Playback.X_PREVIEW) == true
        if (r == null || c == null || preview || showingPending()) {
            peek.isVisible = false
            lyricsLangPill?.isVisible = false
            lyricLine = -2
            return
        }
        val baseLines = if (r.synced.isNotEmpty()) r.synced else {
            val durMs = Playback.duration(c).takeIf { it > 10_000L } ?: 180_000L
            LyricsSyncEngine.estimateSyncedLines(r.text, durMs)
        }
        if (baseLines.isEmpty()) {
            peek.isVisible = false
            lyricsLangPill?.isVisible = false
            return
        }
        val wantRu = LyricsTranslator.isEnabledInPlayer(activity)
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
                kotlin.concurrent.thread(name = "lyrics-tr") {
                    val tr = runCatching { LyricsTranslator.translateSynced(curTrack, baseLines) }.getOrNull()
                    activity.runOnUiThread {
                        if (lyricsKey == key && !activity.isDestroyed && tr != null) {
                            translatedLyrics = tr
                            lyricLine = -2
                            updateLyrics()
                        }
                    }
                }
            }
        }
        val activeLines = if (wantRu && !translatedLyrics.isNullOrEmpty()) translatedLyrics!! else baseLines
        val offset = curTrack?.let { LyricsSyncEngine.offsetMs(activity, it) } ?: 0L
        val curPos = Playback.position(c) + 300L + offset
        val i = activeLines.indexOfLast { it.timeMs <= curPos }.coerceAtLeast(0)
        if (i == lyricLine && peek.isVisible) return
        lyricLine = i
        npLyrPrev?.text = activeLines.getOrNull(i - 1)?.text.orEmpty()
        npLyrNow?.text = activeLines.getOrNull(i)?.text?.ifEmpty { "♪" } ?: "♪"
        npLyrNext?.text = activeLines.getOrNull(i + 1)?.text.orEmpty()
        npLyrNow?.let { now ->
            now.animate().cancel()
            now.alpha = 0.35f; now.translationY = activity.dp(5).toFloat()
            now.animate().alpha(1f).translationY(0f).setDuration(Ui.NORMAL)
                .setInterpolator(Ui.curve()).start()
        }
        peek.isVisible = true
        lyricsLangPill?.isVisible = true
    }

    private fun openLyrics() {
        val t = currentTrack() ?: return
        val d = controller?.let { Playback.duration(it) }?.takeIf { it > 0 }?.let { (it / 1000).toInt() } ?: 0
        LyricsSheet.show(
            activity,
            t.copy(durationSec = d),
            position = { controller?.let { Playback.position(it) } ?: 0L },
            seek = { ms -> controller?.let { Playback.seek(it, ms) } },
            onVisibilityChanged = { refreshTranslationBadge?.invoke(); lyricLine = -2; render() },
        )
    }

    private fun toggleLike() {
        val t = currentTrack() ?: return
        val x = extras()?.takeUnless { showingPending() }
        val saved = Library.like(activity, t, x?.getString(Playback.X_PAGE_URL), x?.getString(Playback.X_SOURCE_URL))
        if (saved) activeAurora?.pulseLike()
        render()
        npLike?.let { heart ->
            heart.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
            heart.animate().cancel()
            heart.scaleX = 1f; heart.scaleY = 1f
            heart.animate().scaleX(1.28f).scaleY(1.28f).setDuration(110L)
                .withEndAction {
                    heart.animate().scaleX(1f).scaleY(1f).setDuration(110L)
                        .setInterpolator(OvershootInterpolator(2.2f))
                        .start()
                }.start()
            heart.announceForAccessibility(TrackActions.favoriteMessage(saved))
        }
    }

    private fun showActions() {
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
            AudioFx.enabled(activity) -> AudioFx.preset(activity)
            else -> null
        }
        PlayerMenuSheet.show(
            a = activity,
            track = track,
            c = c,
            eqSubtitle = eqSub,
            sleepLabel = SleepTimer.remainingLabel(),
            jamCode = AuraJam.roomCode(),
            canDownload = !pending && !local && !downloading && url != null,
            cb = PlayerMenuSheet.Callbacks(
                onQueue = { QueueSheet.show(activity) { msg -> activity.auraSnack(msg) } },
                onTuner = { AuraTuner.show(activity, { msg -> activity.auraSnack(msg) }) },
                onLyrics = { openLyrics() },
                onEqualizer = { activity.startActivity(Intent(activity, EqualizerActivity::class.java)) },
                onSleep = { SleepTimer.showSheet(activity) { msg -> activity.auraSnack(msg) } },
                onJam = { AuraJam.showSheet(activity) { msg -> activity.auraSnack(msg) } },
                onCarMode = { activity.startActivity(Intent(activity, CarModeActivity::class.java)) },
                onVisualChanged = {
                    applyVisualMode()
                    activity.auraSnack(if (Settings.coverSmoke(activity)) "Живая аура включена" else "Живая аура выключена")
                },
                onShuffle = { c?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled } },
                onRepeat = {
                    c?.let { p ->
                        p.repeatMode = when (p.repeatMode) {
                            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                            else -> Player.REPEAT_MODE_OFF
                        }
                        activity.auraSnack(PlayerMenuSheet.repeatPillLabel(p.repeatMode))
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
                            a = activity,
                            t = t,
                            snack = { msg -> activity.auraSnack(msg) },
                            local = localFile,
                            directUrl = directAudio,
                            currentPosSec = curPosSec,
                            durationSec = curDurSec,
                        )
                    }
                },
                onShare = { share() },
                onDownload = { downloadCurrent() },
                onSource = { track?.let { SourcePicker.show(activity, it) } },
                onNotFound = {
                    track?.let { TransferActivity.openTrack(activity, it, x?.getString(Playback.X_SOURCE_URL)) }
                },
                onTrackRadio = {
                    track?.let { t ->
                        activity.auraSnack("Радио по треку «${t.title}»…")
                        kotlin.concurrent.thread(name = "track-radio") {
                            val radio = runCatching { Catalog.radio(t, listOf(t)) }.getOrDefault(emptyList())
                            activity.runOnUiThread {
                                if (activity.isDestroyed || activity.isFinishing) return@runOnUiThread
                                if (radio.isNotEmpty()) {
                                    Playback.playAura(activity, radio.map { Playback.QItem(it, Library.localFor(it), it.url) })
                                } else {
                                    activity.auraSnack("Не удалось собрать радио по этому треку")
                                }
                            }
                        }
                    }
                },
                onBookmarks = {
                    track?.let { t ->
                        val posMs = c?.let { Playback.position(it) } ?: 0L
                        TrackBookmarks.showSheet(
                            a = activity,
                            track = t,
                            currentPosMs = posMs,
                            onSeek = { ms -> c?.let { Playback.seek(it, ms) } },
                            snack = { msg -> activity.auraSnack(msg) },
                        )
                    }
                },
                onAbLoop = {
                    track?.let { t ->
                        val posMs = c?.let { Playback.position(it) } ?: 0L
                        AbLoopController.showSheet(activity, t, posMs) { msg -> activity.auraSnack(msg) }
                    }
                },
                onCoverStyleSelected = { style ->
                    currentCoverStyle = style
                    discRotates = style.rotatesDisc
                    coverStyleOverlay?.setStyle(style)
                    if (!style.rotatesDisc) cover?.rotation = 0f
                    updateDiscHoleVisibility()
                    render()
                    activity.auraSnack("Стиль обложки: ${style.label}")
                },
            ),
        )
    }

    private fun share() {
        val t = currentTrack() ?: return
        val item = controller?.currentMediaItem?.takeUnless { showingPending() }
        val info = item?.mediaMetadata?.extras
        val sourceUrl = info?.getString(Playback.X_SOURCE_URL)
        val audio = info?.getString(Playback.X_LOCAL_URI) ?: item?.mediaId?.takeIf {
            it.startsWith("http") && info?.getBoolean(Playback.X_PREVIEW) != true && info?.getBoolean(Playback.X_HEAD) != true
        }
        showChoiceSheet(activity, "Поделиться песней", listOf("Карточкой" to "", "MP3-файлом" to "")) { mode ->
            if (mode == 0) {
                val entry = LinkCache.prefetch(t, sourceUrl)
                SongCard.share(activity, entry.track, Images.cached(entry.track.cover), LinkCache.linksFor(entry))
            } else if (!preparingShare) {
                preparingShare = true
                val statusBar = activity.auraSnack("Готовлю MP3 · ${t.title}", Snackbar.LENGTH_INDEFINITE)
                kotlin.concurrent.thread(name = "share-mp3") {
                    val result = runCatching { ShareMp3.intent(activity.applicationContext, t, audio) }
                    activity.runOnUiThread {
                        preparingShare = false
                        if (activity.isDestroyed || activity.isFinishing) return@runOnUiThread
                        statusBar.dismiss()
                        result.onSuccess { activity.startActivity(Intent.createChooser(it, "Отправить MP3")) }
                            .onFailure { activity.auraSnack("Не удалось подготовить MP3", Snackbar.LENGTH_LONG) }
                    }
                }
            }
        }
    }

    private fun downloadCurrent() {
        val x = extras() ?: return
        val url = x.getString(Playback.X_PAGE_URL) ?: x.getString(Playback.X_SOURCE_URL) ?: return
        val t = currentTrack()
        DownloadService.enqueue(activity, url, Format.MP3, t?.label)
        activity.auraSnack("Скачиваю «${t?.title ?: "песню"}»", Snackbar.LENGTH_LONG, "Загрузки") {
            onSwitchToJobs()
        }
    }

    private fun notFoundDialog(t: Track) {
        val report = (Streams.report(t) ?: "Отчёта пока нет — нажмите «Ещё раз».")
        val text = TextView(activity).apply {
            this.text = report
            textSize = 13f
            setTextIsSelectable(true)
            setPadding(activity.dp(24), activity.dp(12), activity.dp(24), activity.dp(12))
        }
        MaterialAlertDialogBuilder(activity)
            .setTitle("«${t.title}» не нашлась")
            .setView(ScrollView(activity).apply { addView(text) })
            .setPositiveButton("Источники") { _, _ -> SourcePicker.show(activity, t, fresh = true) }
            .setNeutralButton("Скопировать журнал") { _, _ -> AppLog.copy(activity) }
            .setNegativeButton("Закрыть", null).show()
    }
}

private var sharedLastDiscAngle = 0f
private var sharedDiscFlipped = false
private const val STAGE_NO_COVER_TONE = 0xFF4A4C5C.toInt()
private const val STAGE_NO_COVER_ACCENT = 0xFFD8D9E3.toInt()
