package com.zagruzchik.app

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.graphics.Outline
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import com.google.android.material.color.MaterialColors
import java.util.WeakHashMap

/**
 * Полоска «сейчас играет» внизу любого экрана приложения (подборка, перенос, эквалайзер, Telegram…):
 * тот же мини-плеер, что на главном экране, — обложка с лайком поверх, название, назад, кольцо прогресса вокруг паузы,
 * «следующая»; нажатие открывает плеер. На экране плеера и видео полоска не нужна.
 */
object MiniBar {
    internal fun openPlayer(a:Activity,art:View) {
        if (a is MainActivity) {
            a.openPlayerStage(animated = true)
            return
        }
        val intent=Intent(a,NowPlayingActivity::class.java)
            .putExtra("discOrigin",CoverMotion.origin(art))
        a.startActivity(intent)
        @Suppress("DEPRECATION")
        a.overridePendingTransition(0,0)
    }

    internal fun relevant(events:Player.Events) = events.containsAny(
        Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_MEDIA_METADATA_CHANGED, Player.EVENT_TIMELINE_CHANGED,
        Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_PLAY_WHEN_READY_CHANGED,
        Player.EVENT_POSITION_DISCONTINUITY, Player.EVENT_AVAILABLE_COMMANDS_CHANGED, Player.EVENT_REPEAT_MODE_CHANGED,
        Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED)

    internal fun present(c:MediaController?) = c!=null && c.mediaItemCount>0 &&
        (c.playbackState!=Player.STATE_IDLE || c.playWhenReady || c.playerError!=null)

    private val skip = setOf<Class<*>>(
        MainActivity::class.java, PlayerActivity::class.java,
        ShareActivity::class.java, LoginActivity::class.java,
    )
    private val bars = WeakHashMap<Activity, Bar>()

    fun bottomInset(a: Activity): Int = bars[a]?.currentBottomInset() ?: 0

    fun install(app: Application) {
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(a: Activity) {
                if (a.javaClass in skip) return
                runCatching { bars.getOrPut(a) { Bar(a, navOnly = a is NowPlayingActivity) }.start() }
            }
            override fun onActivityStopped(a: Activity) { bars[a]?.stop() }
            override fun onActivityDestroyed(a: Activity) { bars.remove(a) }
            override fun onActivityCreated(a: Activity, s: Bundle?) {}
            override fun onActivityResumed(a: Activity) {}
            override fun onActivityPaused(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, out: Bundle) {}
        })
    }

    private val scrubbingViews = WeakHashMap<View, Boolean>()

    internal fun isScrubbing(v: View): Boolean = scrubbingViews[v] == true

    private fun fmtMs(ms: Long): String {
        val sec = (ms / 1000L).coerceAtLeast(0L)
        return "%d:%02d".format(sec / 60L, sec % 60L)
    }

    /**
     * Перемотка пальцем прямо по мини-плееру: короткий тап открывает плеер,
     * а движение пальца влево-вправо плавно двигает полоску прогресса и перематывает трек при отпускании.
     */
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    internal fun attachScrub(
        bar: View,
        progressLine: AuraProgressLine,
        artistView: TextView,
        ring: RingProgressView? = null,
        fillView: AuraMiniFillView? = null,
        getController: () -> MediaController?,
        restoreArtist: () -> Unit,
        onSwipeUp: (() -> Unit)? = null,
        onSwipeUpProgress: ((Float) -> Unit)? = null,
        onSwipeUpRelease: ((Boolean) -> Unit)? = null,
    ) {
        val slop = android.view.ViewConfiguration.get(bar.context).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var scrubbing = false
        var savedArtistColor: android.content.res.ColorStateList? = null

        fun applyFraction(v: View, x: Float): Pair<Float, Long>? {
            val c = getController() ?: return null
            val d = Playback.duration(c)
            if (d <= 0L || v.width <= 0) return null
            val f = (x / v.width.toFloat()).coerceIn(0f, 1f)
            progressLine.progress = f
            fillView?.progress = f
            ring?.progress = f
            artistView.text = "${fmtMs((f * d).toLong())} / ${fmtMs(d)}"
            return f to d
        }

        val activity=bar.context as? Activity
        if(activity!=null) bar.setOnLongClickListener {
            QueueSheet.show(activity) { msg -> activity.auraSnack(msg) }
            true
        }
        var vertical=false
        var pullingUp=false
        bar.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    vertical=false
                    pullingUp=false
                    downX = e.x
                    downY = e.y
                    scrubbing = false
                    scrubbingViews[v] = false
                    false
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val dxRaw = e.x - downX
                    val dyRaw = e.y - downY
                    if (!scrubbing) {
                        val dx = kotlin.math.abs(dxRaw)
                        val dy = kotlin.math.abs(dyRaw)
                        if (dy > slop && dy > dx) vertical = true
                        if (vertical || dx > slop) v.cancelLongPress()
                        if (vertical && dyRaw < -slop && (onSwipeUp != null || onSwipeUpProgress != null)) {
                            pullingUp = true
                            v.parent?.requestDisallowInterceptTouchEvent(true)
                            if (onSwipeUpProgress != null) {
                                val frac = (-dyRaw / v.context.dp(240).toFloat()).coerceIn(0f, 1f)
                                onSwipeUpProgress(frac)
                            } else {
                                v.translationY = dyRaw.coerceAtLeast(-v.context.dp(72).toFloat())
                            }
                            return@setOnTouchListener true
                        }
                        val c = getController()
                        if (!vertical && dx > slop && dx > dy && c != null && Playback.duration(c) > 0L) {
                            scrubbing = true
                            scrubbingViews[v] = true
                            fillView?.scrubbing = true
                            v.parent?.requestDisallowInterceptTouchEvent(true)
                            v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                            savedArtistColor = artistView.textColors
                            artistView.setTextColor(0xFFE2C8FF.toInt())
                            progressLine.pivotY = progressLine.height.toFloat().coerceAtLeast(1f)
                            progressLine.animate().scaleY(2.0f).setDuration(Ui.FAST).setInterpolator(Ui.curve()).start()
                        }
                    }
                    if (scrubbing) {
                        applyFraction(v, e.x)
                        true
                    } else false
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    val dyUp = e.y - downY
                    if (pullingUp) {
                        pullingUp = false
                        v.isPressed = false
                        if (onSwipeUpRelease != null) {
                            val commit = e.actionMasked == android.view.MotionEvent.ACTION_UP && dyUp < -v.context.dp(48)
                            onSwipeUpRelease(commit)
                        } else {
                            v.animate().translationY(0f).setDuration(Ui.FAST).setInterpolator(Ui.curve()).start()
                            if (e.actionMasked == android.view.MotionEvent.ACTION_UP && dyUp < -v.context.dp(36)) {
                                onSwipeUp?.invoke() ?: v.performClick()
                            }
                        }
                        return@setOnTouchListener true
                    }
                    val gesture=if(activity!=null && e.actionMasked==android.view.MotionEvent.ACTION_UP)
                        BarGeometry.gesture(e.x-downX,dyUp,e.eventTime-e.downTime,activity.dp(52).toFloat()) else 0
                    if(gesture!=0 && activity!=null) {
                        v.isPressed=false
                        when(gesture) {
                            1 -> v.performClick()
                            2 -> Playback.next(activity)
                            3 -> Playback.previous(activity)
                        }
                    }
                    if (scrubbing) {
                        scrubbing = false
                        v.isPressed=false
                        scrubbingViews[v] = false
                        fillView?.scrubbing = false
                        progressLine.animate().scaleY(1f).setDuration(Ui.FAST).setInterpolator(Ui.curve()).start()
                        savedArtistColor?.let { artistView.setTextColor(it) }
                        if (gesture==0 && e.actionMasked == android.view.MotionEvent.ACTION_UP) {
                            val c = getController()
                            val res = applyFraction(v, e.x)
                            if (c != null && res != null) {
                                val target = ((res.first * res.second).toLong() - Playback.offset(c)).coerceAtLeast(0L)
                                c.seekTo(target)
                            }
                        }
                        restoreArtist()
                        true
                    } else if(vertical || gesture!=0) { v.isPressed=false; true } else false
                }
                else -> false
            }
        }
    }

    /**
     * [navOnly] — только меню разделов, без полоски «сейчас играет» (в самом плеере она не нужна). Владелец 20.11: «слушая песню,
     * не могу попасть в остальные пункты» — теперь меню есть и в плеере; нажатие закрывает плеер и открывает раздел.
     */
    private class Bar(private val a: Activity, private val navOnly: Boolean = false) {
        private val content: FrameLayout = a.findViewById(android.R.id.content)
        private val onSurface = MaterialColors.getColor(content, com.google.android.material.R.attr.colorOnSurface)
        private val muted = MaterialColors.getColor(content, com.google.android.material.R.attr.colorOnSurfaceVariant)
        private val cover = ImageView(a).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width, v.height, a.dp(Ui.RADIUS_S).toFloat())
            }
            setImageResource(R.drawable.ph_cover)
        }
        private val title = TextView(a).apply {
            textSize = 15f
            setTextColor(AuraDesign.TEXT_PRIMARY)
            typeface = androidx.core.content.res.ResourcesCompat.getFont(a, R.font.onest_semibold)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        private val artist = TextView(a).apply {
            textSize = 13f
            setTextColor(AuraDesign.TEXT_SECONDARY)
            typeface = androidx.core.content.res.ResourcesCompat.getFont(a, R.font.onest_regular)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        private val play = button(R.drawable.ic_pause, "Пауза") { controller?.let { if (it.isPlaying) it.pause() else it.play() } }
        private val next = button(R.drawable.ic_skip_next, "Следующая") { Playback.next(a) }
        // build 257: на месте лайка — кнопка назад; лайк поверх обложки, клик по обложке.
        private val prev = button(R.drawable.ic_skip_previous, "Предыдущая") { Playback.previous(a) }
        private val likeBadge = ImageView(a).apply {
            setImageResource(R.drawable.ic_favorite_border)
            setColorFilter(0xFFFFFFFF.toInt())
            setBackgroundResource(R.drawable.bg_mini_like_badge)
            setPadding(a.dp(3), a.dp(3), a.dp(3), a.dp(3))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        private val coverWrap = FrameLayout(a).apply {
            isClickable = true; isFocusable = true
            contentDescription = "В любимое"
            setOnClickListener { toggleLike() }
            addView(cover, FrameLayout.LayoutParams(a.dp(44), a.dp(44), Gravity.CENTER))
            addView(likeBadge, FrameLayout.LayoutParams(a.dp(18), a.dp(18), Gravity.BOTTOM or Gravity.END))
        }
        private val ring = RingProgressView(a).apply {
            stroke = a.dp(2).toFloat(); knob = false; seekable = false
        }
        private val progressLine = AuraProgressLine(a)
        private val progressFill = AuraMiniFillView(a)
        private val view = FrameLayout(a).apply {
            setBackgroundResource(R.drawable.bg_mini_player)
            clipToOutline = true
            elevation = 0f
            isClickable = true; isFocusable = true
            visibility = View.GONE
            contentDescription = "Сейчас играет — открыть плеер"
            addView(progressFill, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(a.dp(8), 0, a.dp(4), 0)
                addView(coverWrap, LinearLayout.LayoutParams(a.dp(48), a.dp(48)))
                addView(LinearLayout(a).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(title); addView(artist)
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = a.dp(10) })
                addView(prev, LinearLayout.LayoutParams(a.dp(48), a.dp(48)))
                addView(FrameLayout(a).apply {
                    addView(ring, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                    addView(play, FrameLayout.LayoutParams(a.dp(48), a.dp(48)))
                }, LinearLayout.LayoutParams(a.dp(48), a.dp(48)))
                addView(next, LinearLayout.LayoutParams(a.dp(48), a.dp(48)))
            }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(progressLine, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, a.dp(2), Gravity.BOTTOM))
            setOnClickListener {
                openPlayer(a,cover)
            }
            attachScrub(this, progressLine, artist, ring, progressFill, { controller }, restoreArtist = { update() }, onSwipeUp = { openPlayer(a, cover) })
        }
        private var controller: MediaController? = null
        private var started = false
        private var coverUrl: String? = null
        private var coverArtKey: String? = null
        private val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) { if(relevant(events)) update() }
        }
        private val tick = object : Runnable {
            override fun run() {
                val c = controller ?: return
                if (!started || !view.isVisible) return
                if (!isScrubbing(view)) {
                    val d = Playback.duration(c)
                    val p = if (d > 0) Playback.position(c).toFloat() / d else 0f
                    progressLine.progress = p
                    progressFill.progress = p
                    ring.progress = p
                }
                if (c.isPlaying) view.postDelayed(this, 1000L)
            }
        }

        // Нижнее меню — как на главном экране: раньше при переходе в раздел оно пропадало.
        private val nav = PillNav(a).apply {
            setItems(MainActivity.navItems(),MainActivity.currentPage)
            val go = { id: Int ->
                a.startActivity(Intent(a, MainActivity::class.java).putExtra(MainActivity.EXTRA_PAGE, id)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                @Suppress("DEPRECATION")
                a.overridePendingTransition(0,0)
            }
            listener = go; onReselect = go
        }

        private val navHeight = a.resources.getDimensionPixelSize(R.dimen.section_nav_height)
        private val navEdge = a.resources.getDimensionPixelSize(R.dimen.section_nav_edge)
        private val navBottom = a.resources.getDimensionPixelSize(R.dimen.section_nav_bottom)

        init {
            content.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, a.dp(HEIGHT), Gravity.BOTTOM).apply {
                marginStart = navEdge; marginEnd = navEdge; bottomMargin = navHeight + a.dp(6)
            })
            content.addView(nav, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, navHeight, Gravity.BOTTOM).apply {
                bottomMargin = navBottom
            })
            if (navOnly && (a.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_TYPE_MASK) ==
                android.content.res.Configuration.UI_MODE_TYPE_TELEVISION) {
                a.findViewById<View>(R.id.npPlay).nextFocusDownId = nav.selectedItemId
                nav.linkToPlayer(R.id.npPlay)
            }
            // Reserve space before drawing, even when the mini player is hidden.
            ViewCompat.setOnApplyWindowInsetsListener(nav) { _, insets -> place(); insets }
            content.addOnLayoutChangeListener { _,l,t,r,b,ol,ot,oright,ob ->
                if(l!=ol || t!=ot || r!=oright || b!=ob) place()
            }
            place()
            content.viewTreeObserver.addOnPreDrawListener(object:android.view.ViewTreeObserver.OnPreDrawListener {
                private var retried = false
                override fun onPreDraw():Boolean {
                    place()
                    if (!retried && nav.isLayoutRequested) {
                        retried = true
                        return false
                    }
                    content.viewTreeObserver.removeOnPreDrawListener(this)
                    return true
                }
            })
        }

        private fun button(icon: Int, label: String, click: () -> Unit) = ImageView(a).apply {
            setImageResource(icon); setColorFilter(onSurface)
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = label
            setBackgroundResource(R.drawable.bg_icon_ghost)
            setOnClickListener { click() }
        }

        private val jobBadge:(Job?)->Unit = {
            nav.post { if(started) nav.setBadge(R.id.nav_jobs,Jobs.all.count { it.active }) }
        }
        fun start() {
            started = true
            Jobs.listen(jobBadge)
            nav.setBadge(R.id.nav_jobs,Jobs.all.count { it.active })
            place()
            if(navOnly) return
            Playback.controller(a) { c ->
                if (!started) return@controller
                controller?.removeListener(listener)
                controller = c
                c.addListener(listener)
                update()
            }
        }

        fun stop() {
            Jobs.unlisten(jobBadge)
            started = false
            view.removeCallbacks(hide)
            view.removeCallbacks(tick)
            controller?.removeListener(listener)
            controller = null
        }

        private val hide=Runnable {
            if (started && !present(controller)) {
                Ui.slideOut(view) { view.isVisible = false; animateReserve(0) }
            }
        }
        // Резерв места под мини-плеер меняется плавно, контент под ним не прыгает.
        private var reserveExtra = 0
        private var reserveAnim: android.animation.ValueAnimator? = null
        private fun animateReserve(target: Int) {
            if (reserveExtra == target) { place(); return }
            reserveAnim?.cancel()
            reserveAnim = android.animation.ValueAnimator.ofInt(reserveExtra, target).apply {
                duration = Ui.NORMAL
                interpolator = Ui.curve()
                addUpdateListener { reserveExtra = it.animatedValue as Int; place() }
                start()
            }
        }
        private fun systemBottom():Int {
            val inset=ViewCompat.getRootWindowInsets(content)?.getInsets(WindowInsetsCompat.Type.navigationBars())?.bottom ?: 0
            return BarGeometry.windowBottom(content.height, content.rootView.height, inset) {
                content.getLocationInWindow(it)
            }
        }
        private fun reserved(sys:Int) = navBottom + navHeight + sys + reserveExtra
        fun currentBottomInset():Int = reserved(systemBottom())

        private fun place() {
            val sys=systemBottom()
            // Build 260: сам фон PillNav тянется ДО САМОГО НИЗА экрана за жестовой полосой —
            // вместо bottomMargin (который оставлял обрез/чёрную полосу снизу) даём нижний padding!
            nav.applyBottomInset(sys)
            val lp = nav.layoutParams as? FrameLayout.LayoutParams
            if (lp != null && lp.height != ViewGroup.LayoutParams.WRAP_CONTENT) {
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                lp.bottomMargin = navBottom
                nav.layoutParams = lp
            }
            fun margin(v:View,b:Int) {
                val params=v.layoutParams as? FrameLayout.LayoutParams ?: return
                if(params.bottomMargin!=b) { params.bottomMargin=b; v.layoutParams=params }
            }
            margin(view,navBottom+sys+navHeight+a.dp(6))
            val room=reserved(sys)
            for (i in 0 until content.childCount) {
                val child = content.getChildAt(i)
                if (child === view || child === this.nav || child.javaClass.name.contains("Snackbar")) continue
                val lp = child.layoutParams as? FrameLayout.LayoutParams ?: continue
                if (lp.bottomMargin != room) { lp.bottomMargin = room; child.layoutParams = lp }
            }
        }

        /** Лайк как на главном экране: то же действие, то же сердце с Overshoot. */
        private fun toggleLike() {
            val m = controller?.mediaMetadata ?: return
            val title = m.title?.toString()?.trim().orEmpty()
            if (title.isEmpty()) return
            val x = m.extras
            val track = Track(title, m.artist?.toString().orEmpty(), cover = m.artworkUri?.toString())
            val saved = Library.like(a, track, x?.getString(Playback.X_PAGE_URL), x?.getString(Playback.X_SOURCE_URL))
            coverWrap.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
            coverWrap.announceForAccessibility(TrackActions.favoriteMessage(saved))
            likeBadge.animate().cancel()
            likeBadge.scaleX = 1.35f; likeBadge.scaleY = 1.35f
            likeBadge.animate().scaleX(1f).scaleY(1f).setDuration(Ui.FAST)
                .setInterpolator(android.view.animation.OvershootInterpolator(2f)).start()
            update()
        }

        private fun update() {
            val c = controller
            val has = !navOnly && present(c)
            view.removeCallbacks(hide)
            if (has && !view.isVisible) { Ui.slideIn(view); animateReserve(a.dp(HEIGHT + 12)) }
            if (!has && view.isVisible) view.postDelayed(hide,180)
            view.removeCallbacks(tick)
            if (!has || c == null) return
            nav.refreshAccent()
            nav.invalidate()
            val m = c.mediaMetadata
            val name=m.title ?: "Без названия"
            if(!TextUtils.equals(title.text,name)) title.text=name
            val sub=listOfNotNull(m.artist,m.albumTitle).joinToString(" · ")
            if(!isScrubbing(view) && artist.text.toString()!=sub) artist.text=sub
            artist.isVisible = artist.text.isNotEmpty()
            val likeTrack = Track(m.title?.toString().orEmpty(), m.artist?.toString().orEmpty(), cover = m.artworkUri?.toString())
            val saved = likeTrack.title.isNotBlank() && Library.isSaved(likeTrack)
            likeBadge.setImageResource(if (saved) R.drawable.ic_favorite else R.drawable.ic_favorite_border)
            likeBadge.setColorFilter(if (saved) Ui.PINK else 0xFFFFFFFF.toInt())
            play.setImageResource(if (c.isPlaying) R.drawable.ic_pause else R.drawable.ic_play_arrow)
            play.contentDescription = if (c.isPlaying) "Пауза" else "Играть"
            next.visibility=if(Playback.hasNext(c)) View.VISIBLE else View.INVISIBLE
            if(!isScrubbing(view)) {
                val d = Playback.duration(c)
                val p=if(d>0) Playback.position(c).toFloat()/d else 0f
                progressLine.progress=p
                progressFill.progress=p
                ring.progress=p
            }
            if (started && c.isPlaying) view.postDelayed(tick, 1000L)
            // Обложка LightAudio с логотипом не показывается: донор или плейсхолдер.
            val isLightAudio = m.extras?.getString(Playback.X_SOURCE)?.startsWith("LightAudio") == true
            val art = if (isLightAudio) null else m.artworkData
            val url = m.artworkUri?.toString()?.takeUnless { Images.isLogoCover(it) }
            when {
                art != null -> {
                    coverUrl = null
                    val artKey = "${art.size}:${art.contentHashCode()}"
                    if (artKey != coverArtKey) {
                        coverArtKey = artKey
                        cover.tag = null
                        Images.loadArtwork(art, a.dp(48)) { bmp ->
                            if (started && coverArtKey == artKey) {
                                if (bmp != null) cover.setImageBitmap(bmp) else cover.setImageResource(R.drawable.ph_cover)
                            }
                        }
                    }
                }
                url != null && url != coverUrl -> { coverArtKey = null; coverUrl = url; Images.into(cover, url, R.drawable.ph_cover) }
                url == null && coverUrl != "donor:${m.title}|${m.artist}" -> {
                    coverArtKey = null; coverUrl = "donor:${m.title}|${m.artist}"; cover.tag = null
                    val donorTrack = Track(m.title?.toString().orEmpty(), m.artist?.toString().orEmpty())
                    Images.intoTrack(cover, donorTrack, R.drawable.ph_cover)
                }
            }
        }
    }

    private const val HEIGHT = 62
}
