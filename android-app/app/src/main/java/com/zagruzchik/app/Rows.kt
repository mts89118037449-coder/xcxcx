package com.zagruzchik.app

import android.app.Activity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible
import com.google.android.material.button.MaterialButton
import com.google.android.material.imageview.ShapeableImageView
import com.google.android.material.shape.ShapeAppearanceModel

/** Строки и карточки, общие для главной, поиска и страниц исполнителя/альбома. */
object Rows {

    /** Статус в строке песни: показываем только активную загрузку, без системного шума («в памяти · мгновенно»). */
    fun statusOf(t: Track, local: SavedFile?): String? = when {
        Library.downloading(t) -> "качается…"
        else -> null
    }

    /**
     * Строка песни: обложка, название, ♥, скачать, ▶. Долгое нажатие — быстрые действия.
     * [pageUrl] — конкретная страница (SoundCloud/YouTube), [local] — уже скачанный файл.
     */
    fun track(
        act: Activity, parent: ViewGroup, t: Track, snack: (String) -> Unit,
        pageUrl: String? = null, local: SavedFile? = null,
        subtitle: String? = null, onPlay: (() -> Unit)? = null,
        directUrl: String? = null, directSource: String? = null,
        status: String? = null, video: Boolean = false, number: Int? = null,
        beforePlay: () -> Unit = {},
    ): View {
        val row = LayoutInflater.from(act).inflate(R.layout.item_search, parent, false)
        // Храним Track на строке для мгновенного точечного обновления (без home.removeAllViews()).
        row.setTag(R.id.srTitle, t)
        // Песня из каталога (не файл и не конкретная страница) — помечаем: пока строка на экране, готовим её к мгновенному старту.
        if (local == null && pageUrl == null && directUrl == null && !video) row.setTag(R.id.libContent, t)
        Images.intoTrack(row.findViewById(R.id.srCover), t, R.drawable.ph_cover, localUri = local?.uri)
        row.findViewById<TextView>(R.id.srTitle).text = t.title + if (t.explicit) "  🅴" else ""
        row.findViewById<TextView>(R.id.srNumber).apply { isVisible = number != null; text = number?.toString() }
        val d = if (t.durationSec > 0) "%d:%02d".format(t.durationSec / 60, t.durationSec % 60) else null
        val st = status ?: statusOf(t, local)
        row.findViewById<TextView>(R.id.srSub).text = listOfNotNull((subtitle ?: t.artist).ifBlank { null }, d, st).joinToString(" · ")
        val play = View.OnClickListener {
            beforePlay()
            if (onPlay != null) onPlay()
            else Playback.playQueue(act, listOf(Playback.QItem(t, local ?: Library.localFor(t), t.url, pageUrl, directUrl, directSource)), 0)
        }
        row.setOnClickListener(play)
        if(!video) {
            val sample=local?.uri ?: t.preview?.takeIf { it.startsWith("https://") }
            if(sample!=null) row.findViewById<View>(R.id.srCover).apply {
                setOnClickListener(play)
                setOnLongClickListener { TrackSample.show(act,t,android.net.Uri.parse(sample)); true }
            }
        }
        // Палец задержался на песне (не листание) — уже ищем полную версию, к отпусканию часть работы сделана.
        // При прокрутке ничего не запускаем: иначе десятки поисков забивали очередь и нажатая песня ждала.
        val doPrefetch = !video && local == null && directUrl == null
        val slop = android.view.ViewConfiguration.get(act).scaledTouchSlop
        var downX = 0f; var downY = 0f
        val start = if (doPrefetch) Runnable {
            if (Library.localFor(t) == null && !MediaCache.has(t)) {
                if (pageUrl != null) Streams.prefetchPage(pageUrl, Describe.site(pageUrl), t.title) else Streams.touch(t)
            }
        } else null
        // Свайп по треку: вправо — играть следующим, влево — убрать строку с отменой.
        // Строка едет за пальцем; вертикальная прокрутка списка не страдает.
        var swiping = false
        var movedBeyondSlop = false
        row.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; swiping = false; movedBeyondSlop = false
                    v.animate().scaleX(0.98f).scaleY(0.98f).setDuration(Ui.FAST).setInterpolator(Ui.curve()).start()
                    if (start != null) v.postDelayed(start, android.view.ViewConfiguration.getTapTimeout().toLong())
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    // Анимацию возврата масштаба запускаем один раз за жест, а не на каждый MOVE:
                    // перезапуск на каждом движении дёргал Choreographer при прокрутке списков.
                    if (!movedBeyondSlop && (kotlin.math.abs(dx) > slop || kotlin.math.abs(dy) > slop)) {
                        movedBeyondSlop = true
                        if (start != null) v.removeCallbacks(start)
                        v.animate().scaleX(1f).scaleY(1f).setDuration(Ui.FAST).setInterpolator(Ui.curve()).start()
                    }
                    if (!video && kotlin.math.abs(dx) > act.dp(18) &&
                        kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.6f) {
                        swiping = true
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                        v.translationX = dx * 0.65f
                        v.alpha = 1f - (kotlin.math.abs(dx) / act.dp(320)).coerceIn(0f, 0.45f)
                    }
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    if (start != null) v.removeCallbacks(start)
                    v.animate().scaleX(1f).scaleY(1f).setDuration(Ui.FAST).setInterpolator(Ui.curve()).start()
                    if (swiping && e.actionMasked == android.view.MotionEvent.ACTION_UP) {
                        val dir = GestureMath.swipeDirection(
                            e.rawX - downX, e.rawY - downY, act.dp(72).toFloat())
                        when (dir) {
                            1 -> {
                                Playback.playNext(act, Playback.QItem(
                                    t, local ?: Library.localFor(t), t.url, pageUrl, directUrl, directSource))
                                snack("Следующим: ${t.title}")
                                v.animate().translationX(0f).alpha(1f).setDuration(Ui.NORMAL).start()
                            }
                            -1 -> {
                                v.animate().translationX(-v.width.toFloat()).alpha(0f)
                                    .setDuration(Ui.NORMAL).withEndAction {
                                        v.visibility = View.GONE
                                        act.auraSnack("Убрано: ${t.title}",
                                            com.google.android.material.snackbar.Snackbar.LENGTH_LONG,
                                            "Отменить") {
                                            v.visibility = View.VISIBLE
                                            v.translationX = 0f; v.alpha = 1f
                                        }
                                    }.start()
                            }
                            else -> v.animate().translationX(0f).alpha(1f).setDuration(Ui.NORMAL).start()
                        }
                        swiping = false
                        return@setOnTouchListener true // свайп не должен ещё и включать песню
                    }
                    if (swiping) {
                        v.animate().translationX(0f).alpha(1f).setDuration(Ui.NORMAL).start()
                        swiping = false
                    }
                }
            }
            false
        }
        // Долгое нажатие — три быстрых действия (следующим / в очередь / лайк),
        // полное меню — по трём точкам, как раньше.
        if (!video) row.setOnLongClickListener {
            TrackActions.showQuick(act, t, snack, pageUrl = pageUrl, directUrl = directUrl, local = local)
            true
        }
        // Играет сейчас — столбики ауры справа и мягкая аура-подсветка строки.
        // Песня уже в «Любимом» — сердечко ауры справа (видно везде: у исполнителя, в альбоме, в поиске).
        val likedView = row.findViewById<android.widget.ImageView>(R.id.srLiked).apply {
            imageTintList = android.content.res.ColorStateList.valueOf(Aura.PINK)
            isVisible = !video && Library.isSaved(t)
        }
        val playingNow = Playback.nowPlayingKey == Library.key(t)
        if (playingNow) {
            val acc = AuraDesign.accent(act)
            row.background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(
                    androidx.core.graphics.ColorUtils.setAlphaComponent(acc, 0x30),
                    androidx.core.graphics.ColorUtils.setAlphaComponent(acc, 0x0A),
                ),
            ).apply {
                cornerRadius = act.dp(14).toFloat()
            }
            row.findViewById<TextView>(R.id.srTitle).setTextColor(AuraDesign.readableAccent(act))
        }
        row.findViewById<EqBarsView>(R.id.srEq).apply { isVisible = playingNow; playing(playingNow) }
        row.findViewById<View>(R.id.srMore).apply {
            isVisible = !video
            setOnClickListener {
                TrackActions.show(act, t, snack, pageUrl = pageUrl, directUrl = directUrl, local = local) { liked ->
                    likedView.apply {
                        animate().cancel()
                        isVisible = liked
                        if (liked) {
                            alpha = 0f
                            scaleX = 0.72f
                            scaleY = 0.72f
                            animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(Ui.NORMAL)
                                .setInterpolator(android.view.animation.OvershootInterpolator(2f))
                                .start()
                        } else {
                            alpha = 1f
                            scaleX = 1f
                            scaleY = 1f
                        }
                    }
                    row.announceForAccessibility(TrackActions.favoriteMessage(liked))
                }
            }
        }
        row.isFocusable = true
        row.setOnFocusChangeListener { v, focused ->
            v.foreground = if (focused) android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = act.dp(16).toFloat()
                setColor(android.graphics.Color.TRANSPARENT)
                setStroke(act.dp(2), 0xFFB388FF.toInt())
            } else null
            v.animate().scaleX(if (focused) 1.02f else 1f).scaleY(if (focused) 1.02f else 1f).setDuration(Ui.FAST).setInterpolator(Ui.curve()).start()
        }
        return row
    }

    /** Точечное обновление состояния строки песни (подсветка, EqBars, сердечко) без пересоздания View. */
    fun updateRowLiveState(act: Activity, row: View) {
        val t = row.getTag(R.id.srTitle) as? Track ?: return
        val eq = row.findViewById<EqBarsView?>(R.id.srEq) ?: return
        val titleView = row.findViewById<TextView?>(R.id.srTitle) ?: return
        val likedView = row.findViewById<android.widget.ImageView?>(R.id.srLiked)
        val playingNow = Playback.nowPlayingKey == Library.key(t)
        if (playingNow) {
            val acc = AuraDesign.accent(act)
            row.background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(
                    androidx.core.graphics.ColorUtils.setAlphaComponent(acc, 0x30),
                    androidx.core.graphics.ColorUtils.setAlphaComponent(acc, 0x0A),
                ),
            ).apply {
                cornerRadius = act.dp(14).toFloat()
            }
            titleView.setTextColor(AuraDesign.readableAccent(act))
        } else {
            val out = android.util.TypedValue()
            if (act.theme.resolveAttribute(android.R.attr.selectableItemBackground, out, true)) {
                row.setBackgroundResource(out.resourceId)
            } else {
                row.background = null
            }
            titleView.setTextColor(AuraDesign.TEXT_PRIMARY)
        }
        eq.isVisible = playingNow
        eq.playing(playingNow)
        if (likedView != null) {
            likedView.imageTintList = android.content.res.ColorStateList.valueOf(AuraDesign.accent(act))
            likedView.isVisible = Library.isSaved(t)
        }
    }

    /** Чистая подпись кнопки действия в заголовке секции (без дублирования стрелки «›»). */
    internal fun formatActionLabel(action: String): String {
        val clean = action.trim().trimEnd('›').trim()
        return if (clean.isEmpty() || clean == "Слушать") clean else "$clean ›"
    }

    /**
     * Один заголовок секции на всё приложение (главная, поиск, коллекция):
     * раньше у главной был свой, у коллекции свой TextView с другими отступами.
     */
    fun sectionHeader(act: Activity, title: String, action: String? = null, onAction: (() -> Unit)? = null): View {
        val row = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        row.addView(TextView(act, null, 0, R.style.SectionTitle).apply {
            text = title
            textSize = 19f
            letterSpacing = -0.02f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                topMargin = act.dp(Ui.PAD); bottomMargin = act.dp(8); marginStart = act.dp(2)
            }
        })
        if (action != null && onAction != null) {
            // «Слушать» — главная кнопка ауры; остальное («Все», «История») — тихая ссылка.
            val formatted = formatActionLabel(action)
            val primary = formatted == "Слушать"
            row.addView(MaterialButton(act, null, if (primary) com.google.android.material.R.attr.materialButtonStyle else androidx.appcompat.R.attr.borderlessButtonStyle).apply {
                text = formatted
                if (primary) {
                    setIconResource(R.drawable.ic_play_arrow)
                    Aura.primaryButton(this)
                    setPadding(act.dp(14), 0, act.dp(Ui.PAD), 0)
                } else {
                    setTextColor(AuraDesign.readableAccent(act))
                    textSize = 14f
                    setPadding(act.dp(10), 0, act.dp(6), 0)
                }
                minHeight = act.dp(44); minimumHeight = act.dp(44)
                insetTop = 0; insetBottom = 0
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, act.dp(44)).apply { topMargin = act.dp(10) }
                setOnClickListener { onAction() }
            })
        }
        return row
    }

    /** Горизонтальная лента карточек. */
    fun shelf(act: Activity): Pair<HorizontalScrollView, LinearLayout> {
        val inner = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        val scroll = HorizontalScrollView(act).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            addView(inner)
        }
        return scroll to inner
    }

    /** Карточка альбома или исполнителя (форма единая). В onClick приходит сама карточка — для полёта обложки. */
    fun card(act: Activity, parent: ViewGroup, title: String, sub: String?, image: String?, round: Boolean, onClick: (View) -> Unit): View {
        val v = LayoutInflater.from(act).inflate(R.layout.item_card, parent, false)
        val img = v.findViewById<ShapeableImageView>(R.id.cardImage)
        // Артист — та же форма карточки, что альбом (16dp), без полуовала и белого блика по контуру.
        if (round) {
            img.shapeAppearanceModel = ShapeAppearanceModel.builder().setAllCornerSizes(act.dp(16).toFloat()).build()
            img.strokeWidth = 0f
        }
        Images.into(img, image, if (round) R.drawable.ph_artist else R.drawable.ph_cover)
        if (image.isNullOrBlank()) {
            if (round) {
                Images.resolveArtistPhoto(title) { pic ->
                    if (!act.isFinishing && !act.isDestroyed && !pic.isNullOrBlank()) {
                        Images.into(img, pic, R.drawable.ph_artist)
                    }
                }
            } else {
                Images.intoTrack(img, Track(title, sub.orEmpty()), R.drawable.ph_cover)
            }
        }
        v.findViewById<TextView>(R.id.cardTitle).apply {
            text = title
            textAlignment = if (round) View.TEXT_ALIGNMENT_CENTER else View.TEXT_ALIGNMENT_VIEW_START
        }
        v.findViewById<TextView>(R.id.cardSub).apply {
            text = sub.orEmpty(); isVisible = !sub.isNullOrBlank()
            textAlignment = if (round) View.TEXT_ALIGNMENT_CENTER else View.TEXT_ALIGNMENT_VIEW_START
        }
        v.setOnClickListener { onClick(v) }
        v.isFocusable = true
        v.setOnFocusChangeListener { view, focused ->
            view.foreground = if (focused) android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = act.dp(16).toFloat()
                setColor(android.graphics.Color.TRANSPARENT)
                setStroke(act.dp(2), android.graphics.Color.WHITE)
            } else null
            view.animate().scaleX(if (focused) 1.03f else 1f).scaleY(if (focused) 1.03f else 1f).setDuration(Ui.FAST).setInterpolator(Ui.curve()).start()
        }
        return v
    }

    fun albumCard(act: Activity, parent: ViewGroup, a: Album): View =
        card(act, parent, a.title + if (a.explicit) " 🅴" else "",
            listOfNotNull(a.artist.ifBlank { null }, a.year).joinToString(" · "), a.cover, false) { v ->
            openAlbum(act, a, v.findViewById(R.id.cardImage))
        }

    fun artistCard(act: Activity, parent: ViewGroup, a: Artist): View =
        card(act, parent, a.name, null, a.picture, true) { v ->
            openArtist(act, a, v.findViewById(R.id.cardImage))
        }

    /**
     * Единый вход в коллекцию: если есть обложка-источник, она перелетает на экран коллекции
     * и обратно при возврате. Раньше полёт был только у альбома из карточки.
     */
    fun openAlbum(act: Activity, a: Album, from: View? = null) =
        act.startActivity(CollectionActivity.album(act, a).withOrigin(from))

    fun openArtist(act: Activity, a: Artist, from: View? = null) =
        act.startActivity(CollectionActivity.artist(act, a.id, a.name, a.picture).withOrigin(from))

    fun openArtist(act: Activity, name: String, from: View? = null) =
        act.startActivity(CollectionActivity.artistByName(act, name).withOrigin(from))

    fun openPlaylist(act: Activity, id: String, from: View? = null) =
        act.startActivity(CollectionActivity.playlist(act, id).withOrigin(from))

    private fun android.content.Intent.withOrigin(from: View?): android.content.Intent {
        if (from != null && from.width > 0) putExtra("discOrigin", CoverMotion.origin(from))
        return this
    }

    private val chunkTasks = java.util.WeakHashMap<ViewGroup, Pair<Any, Runnable>>()

    fun cancelChunked(container: ViewGroup) {
        chunkTasks.remove(container)?.let { (_, r) -> container.removeCallbacks(r) }
    }

    /**
     * Добавляет длинный список порциями: первые [firstChunk] строк сразу (с мягким проявлением),
     * остальные — по [chunkSize] через post(), чтобы не блокировать UI-поток и не вызывать инпут-лаг.
     */
    fun <T> fillChunked(
        container: ViewGroup,
        items: List<T>,
        firstChunk: Int = 12,
        chunkSize: Int = 12,
        buildRow: (Int, T) -> View,
    ) {
        cancelChunked(container)
        if (items.isEmpty()) return
        val token = Any()
        var idx = 0
        val firstEnd = minOf(items.size, firstChunk)
        while (idx < firstEnd) {
            val v = buildRow(idx, items[idx])
            v.alpha = 0f
            container.addView(v)
            v.animate().alpha(1f).setDuration(Ui.FAST).setInterpolator(Ui.curve()).start()
            idx++
        }
        if (idx >= items.size) return
        val step = object : Runnable {
            override fun run() {
                if (chunkTasks[container]?.first !== token) return
                if (!container.isAttachedToWindow) {
                    chunkTasks.remove(container)
                    return
                }
                val end = minOf(items.size, idx + chunkSize)
                while (idx < end) {
                    container.addView(buildRow(idx, items[idx]))
                    idx++
                }
                if (idx < items.size) container.post(this) else chunkTasks.remove(container)
            }
        }
        chunkTasks[container] = token to step
        container.post(step)
    }
}

/**
 * Мгновенный старт и для новых песен: всё, что видно на экране (поиск, чарт, альбом, исполнитель, медиатека),
 * готовится заранее — находится источник и сохраняется начало полной версии. Нажать можно только на то, что видно,
 * так что к нажатию песня обычно уже готова.
 */
object VisiblePrefetch {
    private val io = java.util.concurrent.Executors.newSingleThreadExecutor()

    fun install(a: Activity) {
        val root = a.window.decorView
        var lastVisible = emptyList<String>()
        val run = Runnable {
            if (!root.isShown || !root.hasWindowFocus()) return@Runnable
            // В главном потоке — только сбор видимых строк (без диска). Что из них уже готово, решает фоновый поток.
            val screen = android.graphics.Rect(0, 0, root.width, root.height)
            val seen = mutableListOf<Track>()
            val r = android.graphics.Rect()
            fun walk(v: View) {
                if (seen.size >= 12 || v.visibility != View.VISIBLE) return
                (v.getTag(R.id.libContent) as? Track)?.let { t ->
                    if (v.getGlobalVisibleRect(r) && android.graphics.Rect.intersects(r, screen)) seen += t
                    return
                }
                if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
            walk(root)
            val visible = seen.map(Library::key)
            if (visible == lastVisible) return@Runnable
            lastVisible = visible
            if (seen.isNotEmpty()) io.execute {
                val need = seen.filter { !MediaCache.has(it) && !HeadCache.has(it) }.take(3)
                if (need.isNotEmpty()) Streams.prefetchMany(need, 3)
            }
        }
        var lastLayout = 0L
        root.viewTreeObserver.addOnWindowFocusChangeListener { focused ->
            root.removeCallbacks(run)
            if (focused) root.postDelayed(run, 400) else lastVisible = emptyList()
        }
        root.viewTreeObserver.addOnScrollChangedListener { root.removeCallbacks(run); root.postDelayed(run, 400) }
        // Раскладка меняется постоянно (ползунок мини-плеера, счётчики) — на неё реагируем не чаще раза в полторы секунды.
        root.viewTreeObserver.addOnGlobalLayoutListener {
            val now = android.os.SystemClock.uptimeMillis()
            if (now - lastLayout > 1500) { lastLayout = now; root.removeCallbacks(run); root.postDelayed(run, 400) }
        }
    }
}
