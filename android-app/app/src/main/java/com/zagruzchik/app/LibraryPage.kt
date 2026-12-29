package com.zagruzchik.app

import androidx.core.widget.doAfterTextChanged
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.isVisible
import com.google.android.material.color.MaterialColors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Лёгкий векторный баннер для карточки «Умный микс» на экране Медиатеки:
 * рисует на Canvas неоновую фиолетово-маджентовую звуковую волну и вертикальные
 * полосы эквалайзера вдоль правой половины карточки без битмапов и фоновых таймеров.
 */
class AuraWaveBannerView(ctx: Context) : View(ctx) {

    private val density = ctx.resources.displayMetrics.density
    private val barHeights = computeWaveBarHeights(BAR_COUNT)

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val waveGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 6.5f * density
    }
    private val waveCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 2.0f * density
    }
    private val waveSecondaryPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 1.3f * density
        color = 0x58C4B5FD
    }
    private val barGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 4.6f * density
        color = 0x35EC4899
    }
    private val barCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 2.2f * density
    }
    private val leftScrimPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val primaryWavePath = Path()
    private val secondaryWavePath = Path()

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return

        val wf = w.toFloat()
        val hf = h.toFloat()
        val midY = hf * 0.50f
        val startX = wf * 0.34f

        val c1 = AuraDesign.accent(context)
        val c2 = AuraDesign.accent2(context)
        val cLight = androidx.core.graphics.ColorUtils.blendARGB(c1, Color.WHITE, 0.42f)
        glowPaint.shader = RadialGradient(
            wf * 0.58f,
            midY,
            wf * 0.44f,
            intArrayOf(
                androidx.core.graphics.ColorUtils.setAlphaComponent(c1, 0x48),
                androidx.core.graphics.ColorUtils.setAlphaComponent(c2, 0x30),
                0x00000000,
            ),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP,
        )

        waveGlowPaint.shader = LinearGradient(
            startX,
            0f,
            wf,
            0f,
            intArrayOf(
                0x00000000,
                androidx.core.graphics.ColorUtils.setAlphaComponent(c1, 0x5C),
                androidx.core.graphics.ColorUtils.setAlphaComponent(c2, 0x6C),
                0x00000000,
            ),
            floatArrayOf(0f, 0.25f, 0.68f, 1f),
            Shader.TileMode.CLAMP,
        )

        waveCorePaint.shader = LinearGradient(
            startX,
            0f,
            wf,
            0f,
            intArrayOf(
                0x00000000,
                androidx.core.graphics.ColorUtils.setAlphaComponent(cLight, 0xD8),
                c2,
                0x00000000,
            ),
            floatArrayOf(0f, 0.24f, 0.66f, 1f),
            Shader.TileMode.CLAMP,
        )

        barCorePaint.shader = LinearGradient(
            wf * 0.40f,
            0f,
            wf * 0.80f,
            0f,
            intArrayOf(
                androidx.core.graphics.ColorUtils.setAlphaComponent(c1, 0x30),
                androidx.core.graphics.ColorUtils.setAlphaComponent(cLight, 0xE6),
                c2,
                androidx.core.graphics.ColorUtils.setAlphaComponent(c1, 0x40),
            ),
            floatArrayOf(0f, 0.35f, 0.72f, 1f),
            Shader.TileMode.CLAMP,
        )
        waveSecondaryPaint.color = androidx.core.graphics.ColorUtils.setAlphaComponent(cLight, 0x52)
        barGlowPaint.color = androidx.core.graphics.ColorUtils.setAlphaComponent(c2, 0x32)

        leftScrimPaint.shader = null

        // Предрасчёт плавных звуковых волн вдоль средней/правой части баннера
        primaryWavePath.reset()
        secondaryWavePath.reset()
        val steps = 44
        val spanX = wf - startX
        val maxAmp1 = hf * 0.28f
        val maxAmp2 = hf * 0.18f
        for (i in 0..steps) {
            val u = i.toFloat() / steps
            val x = startX + spanX * u
            val envelope = sin(u * PI).toFloat()
            val y1 = midY + sin(u * 3.4 * PI).toFloat() * maxAmp1 * (0.35f + 0.65f * envelope)
            val y2 = midY + cos(u * 4.6 * PI + 0.7).toFloat() * maxAmp2 * (0.30f + 0.70f * envelope)
            if (i == 0) {
                primaryWavePath.moveTo(x, y1)
                secondaryWavePath.moveTo(x, y2)
            } else {
                primaryWavePath.lineTo(x, y1)
                secondaryWavePath.lineTo(x, y2)
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // 1. Мягкое фиолетово-маджентовое неоновое свечение в центре-справа
        canvas.drawRect(0f, 0f, w, h, glowPaint)

        // 2. Двойная неоновая звуковая волна
        canvas.drawPath(primaryWavePath, waveGlowPaint)
        canvas.drawPath(secondaryWavePath, waveSecondaryPaint)
        canvas.drawPath(primaryWavePath, waveCorePaint)

        // 3. Вертикальные полосы эквалайзера вдоль средней части (до белой кнопки ▶)
        val midY = h * 0.50f
        val barStart = w * 0.40f
        val barEnd = w * 0.78f
        val maxHalfH = h * 0.30f
        val stepX = if (BAR_COUNT > 1) (barEnd - barStart) / (BAR_COUNT - 1) else 0f
        for (i in 0 until BAR_COUNT) {
            val x = barStart + i * stepX
            val halfH = maxHalfH * barHeights[i]
            val yTop = midY - halfH
            val yBot = midY + halfH
            canvas.drawLine(x, yTop, x, yBot, barGlowPaint)
            canvas.drawLine(x, yTop, x, yBot, barCorePaint)
        }
    }

    companion object {
        internal const val BAR_COUNT = 22

        internal fun computeWaveBarHeights(count: Int = BAR_COUNT): FloatArray = FloatArray(count) { i ->
            val u = if (count > 1) i.toDouble() / (count - 1) else 0.5
            val envelope = sin(u * PI)
            val harmonic = 0.52 + 0.28 * sin(u * 5.0 * PI + 0.5) + 0.20 * cos(u * 9.0 * PI - 0.3)
            (harmonic * (0.28 + 0.72 * envelope)).toFloat().coerceIn(0.14f, 1.0f)
        }
    }
}

/**
 * Медиатека: подвкладки Песни · Исполнители · Альбомы · Плейлисты · Скачано · История.
 * [row] — строка песни (общая с остальными экранами).
 */
class LibraryPage(
    private val a: Activity,
    private val snack: (String) -> Unit,
    private val row: (parent: ViewGroup, t: Track, local: SavedFile?, status: String?, video: Boolean, onPlay: () -> Unit) -> View,
) {
    enum class Tab(val label: String) { SONGS("Песни"), ARTISTS("Артисты"), ALBUMS("Альбомы"), PLAYLISTS("Плейлисты"), DOWNLOADED("Скачано"), HISTORY("История") }
    enum class Sort(val label: String) { RECENT("Недавние"), ABC("По алфавиту"), OFTEN("Часто") }

    private var tab = Tab.SONGS
    private var sort = Sort.entries.firstOrNull { it.name == a.getSharedPreferences("library_ui",0).getString("sort","") } ?: Sort.RECENT
    private val bar: LinearLayout = a.findViewById(R.id.libTabBar)
    private val tabChips = LinkedHashMap<Tab, TextView>()
    private val content: LinearLayout = a.findViewById(R.id.libContent)
    private val scroll: androidx.core.widget.NestedScrollView = a.findViewById(R.id.libScroll)
    private val recycler: androidx.recyclerview.widget.RecyclerView = a.findViewById(R.id.libRecycler)
    private var currentSongsQueue: List<Playback.QItem> = emptyList()
    private val songsAdapter by lazy {
        TrackListAdapter(a, snack, LIKED_HEART_COLOR) { idx ->
            if (idx in currentSongsQueue.indices) Playback.playQueue(a, currentSongsQueue, idx)
        }
    }
    var onRecyclerScroll: ((Int) -> Unit)? = null

    // Длинные списки (тысячи песен после переноса) рисуем порциями по мере прокрутки, а не все сразу.
    private var more: (() -> Boolean)? = null
    private var shown = 0          // сколько элементов уже на экране — чтобы обновление не сбрасывало прокрутку
    private var keepShown = 0

    /** Показать [items] порциями: первые 12 сразу (с мягким проявлением), остаток первой страницы по 12 через post(), далее при прокрутке по 12. */
    private fun <T> pagedChunked(items: List<T>, buildRow: (Int, T) -> View) {
        val n = items.size
        if (n == 0) return
        val first = minOf(n, maxOf(PAGE, keepShown))
        Rows.fillChunked(content, items.subList(0, first), firstChunk = 12, chunkSize = 12, buildRow)
        var i = first
        shown = first
        more = if (i < n) {
            {
                val end = minOf(n, i + 12)
                while (i < end) {
                    content.addView(buildRow(i, items[i]))
                    i++
                }
                shown = i
                i < n
            }
        } else null
    }

    /** Показать [n] элементов порциями (для сеток исполнителей): [add] добавляет i-й. */
    private fun paged(n: Int, add: (Int) -> Unit) {
        var i = 0
        fun chunk(size: Int): Boolean {
            val end = minOf(n, i + size)
            while (i < end) add(i++)
            shown = i
            return i < n
        }
        val first = maxOf(PAGE, keepShown)
        more = if (chunk(first)) { { chunk(12) } } else null
    }

    // Прокрутка остановилась — готовим звук для песен, которые сейчас на экране: нажатие включит сразу.
    private val prefetchVisible = Runnable {
        if (!scroll.isShown || !scroll.hasWindowFocus()) return@Runnable
        val top = scroll.scrollY; val bottom = top + scroll.height
        val visible = (0 until content.childCount).mapNotNull { i ->
            val v = content.getChildAt(i)
            if (v.bottom > top && v.top < bottom) v.getTag(R.id.libContent) as? Track else null
        }.filter { !MediaCache.has(it) }
        if (visible.isNotEmpty()) Streams.prefetchMany(visible, 3)
    }

    private fun loadMoreIfNear() {
        val m = more ?: return
        val child = scroll.getChildAt(0) ?: return
        if (child.bottom - (scroll.height + scroll.scrollY) < a.dp(1200)) {
            if (!m()) more = null
        }
    }
    private val onSurface = MaterialColors.getColor(a, com.google.android.material.R.attr.colorOnSurface, Color.WHITE)
    private val muted = MaterialColors.getColor(a, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY)

    private var query = ""
    private fun matches(value: String) = value.contains(query, ignoreCase = true)

    init {
        val field = a.findViewById<android.widget.EditText>(R.id.libraryQuery)
        val filter = Runnable { positions.clear(); query = field.text.toString().trim(); refresh(reset = true) }
        field.doAfterTextChanged { field.removeCallbacks(filter); field.postDelayed(filter, 150) }
        a.findViewById<View>(R.id.libShuffleAll).setOnClickListener {
            val items = songs().shuffled()
            if (items.isEmpty()) snack("Медиатека пока пуста — ставьте ♥ песням") else Playback.playQueue(a, items, 0)
        }
        buildTabs()
        recycler.layoutManager = androidx.recyclerview.widget.LinearLayoutManager(a)
        recycler.adapter = songsAdapter
        recycler.itemAnimator = null
        recycler.addOnScrollListener(object : androidx.recyclerview.widget.RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: androidx.recyclerview.widget.RecyclerView, dx: Int, dy: Int) {
                onRecyclerScroll?.invoke(rv.computeVerticalScrollOffset())
            }
        })
        scroll.setOnScrollChangeListener { _: androidx.core.widget.NestedScrollView, _: Int, _: Int, _: Int, _: Int ->
            loadMoreIfNear()
            scroll.removeCallbacks(prefetchVisible); scroll.postDelayed(prefetchVisible, 400)
        }
    }

    private fun font(id: Int) = ResourcesCompat.getFont(a, id)

    private val positions = mutableMapOf<Tab, Pair<Int,Int>>()
    private val libPrefs by lazy { a.getSharedPreferences("library_ui", 0) }
    private fun switchTab(t: Tab) {
        if (tab == t) return
        positions[tab] = scroll.scrollY to shown
        tab = t
        buildTabs()
        val (y,count) = positions[t] ?: (0 to 0)
        shown = count
        scroll.scrollTo(0,0)
        refresh()
        fun restoreScroll(attempt: Int) {
            if (tab != t || positions[t]?.first != y) return
            val range = (content.height - scroll.height).coerceAtLeast(0)
            if (range >= y || attempt == 0) scroll.scrollTo(0,y)
            else scroll.postOnAnimation { restoreScroll(attempt - 1) }
        }
        if (y > 0) scroll.postOnAnimation { restoreScroll(45) }
    }

    private fun buildTabs() {
        if (tabChips.isEmpty()) {
            bar.removeAllViews()
            // Build 268: 2 равных ряда (3 + 3 пилюли) без горизонтального скролла —
            // ни одна вкладка больше не обрезается по правому краю («Плейли»).
            val rows = allTabs().chunked(3)
            rows.forEachIndexed { rowIdx, rowTabs ->
                val row = LinearLayout(a).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                rowTabs.forEachIndexed { colIdx, t ->
                    val label = TextView(a).apply {
                        text = t.label
                        textSize = 13f
                        gravity = Gravity.CENTER
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.END
                        includeFontPadding = false
                        typeface = font(R.font.onest_semibold)
                        setPadding(a.dp(8), 0, a.dp(8), 0)
                        isClickable = true
                        isFocusable = true
                        setOnClickListener { switchTab(t) }
                    }
                    tabChips[t] = label
                    row.addView(label, LinearLayout.LayoutParams(0, a.dp(40), 1f).apply {
                        if (colIdx > 0) marginStart = a.dp(8)
                    })
                }
                bar.addView(row, LinearLayout.LayoutParams(-1, -2).apply {
                    if (rowIdx > 0) topMargin = a.dp(8)
                })
            }
        }
        val accent = AuraDesign.accent(a)
        tabChips.forEach { (t, label) ->
            val active = t == tab
            label.isSelected = active
            label.setTextColor(if (active) Color.WHITE else AuraDesign.TEXT_SECONDARY)
            label.background = AuraDesign.rippleCard(
                ctx = a,
                radiusDp = AuraDesign.RADIUS_PILL,
                fill = if (active) androidx.core.graphics.ColorUtils.setAlphaComponent(accent, 0x52) else 0x18FFFFFF,
                stroke = if (active) androidx.core.graphics.ColorUtils.setAlphaComponent(AuraDesign.readableAccent(a), 0x88) else Color.TRANSPARENT,
            )
            label.alpha = 1f
        }
    }

    private fun actionLine(title: String, click: () -> Unit) {
        content.addView(TextView(a).apply {
            text = title
            textSize = 15f
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = a.dp(48)
            typeface = font(R.font.onest_medium)
            setTextColor(0xFFD6CCFF.toInt())
            setPadding(a.dp(8),0,a.dp(8),0)
            setOnClickListener { click() }
        })
    }

    /** Любимые песни в выбранном порядке. */
    private fun songs(): List<Playback.QItem> {
        val fav = Library.favorites.filter { matches(it.artist + " " + it.title) }
        val sorted = when (sort) {
            Sort.RECENT -> fav
            Sort.ABC -> fav.sortedBy { it.title.lowercase() }
            Sort.OFTEN -> Taste.smartStable(fav) { it }
        }
        return sorted.map { Playback.QItem(it, Library.localFor(it), it.url) }
    }

    private fun empty(text: String) {
        content.addView(TextView(a).apply {
            this.text = if (query.isBlank()) text else "Ничего не найдено по запросу «$query»"; textSize = 15f; setTextColor(muted); gravity = Gravity.CENTER
            setPadding(a.dp(16), a.dp(48), a.dp(16), a.dp(16)); setLineSpacing(0f, 1.3f)
        })
        // Одна кнопка по смыслу: пустота без выхода запрещена.
        content.addView(
            AuraDesign.pillButton(
                ctx = a,
                text = if (query.isBlank()) "Найти музыку" else "Сбросить поиск",
                active = true,
            ) {
                if (query.isNotBlank()) {
                    a.findViewById<android.widget.EditText?>(R.id.libraryQuery)?.setText("")
                } else {
                    a.findViewById<PillNav?>(R.id.bottomNav)?.selectedItemId = R.id.nav_music
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = a.dp(8) }
            }
        )
    }

    /** [reset] — другая вкладка/сортировка: с начала. Иначе (♥, загрузка) — сохраняем, сколько было пролистано. */
    fun refresh(reset: Boolean = false) {
        keepShown = if (reset) 0 else shown
        more = null; shown = 0
        if (reset) scroll.scrollTo(0, 0)
        Rows.cancelChunked(content)
        content.removeAllViews()
        if (tab == Tab.SONGS) {
            songsTab()
        } else {
            recycler.isVisible = false
            scroll.isVisible = true
            when (tab) {
                Tab.SONGS -> Unit
                Tab.ARTISTS -> artistsTab()
                Tab.ALBUMS -> albumsTab()
                Tab.PLAYLISTS -> { playlistsTab(); if (content.childCount == 0) empty("Нет плейлистов") }
                Tab.DOWNLOADED -> downloadedTab()
                Tab.HISTORY -> historyTab()
            }
        }
        scroll.post { loadMoreIfNear() }
        scroll.removeCallbacks(prefetchVisible); scroll.postDelayed(prefetchVisible, 600)
    }

    /** Подкрашивает сердечко любимых треков в яркий неоново-розовый #FF4D94. */
    private fun tintLikedHeart(rowView: View): View = rowView.apply {
        findViewById<ImageView?>(R.id.srLiked)?.imageTintList =
            android.content.res.ColorStateList.valueOf(LIKED_HEART_COLOR)
    }

    /** «Умный микс» — стеклянная карточка с неоновой звуковой волной и белой кнопкой ▶ 48dp. */
    private fun mixCard(title: String, sub: String, onPlay: () -> Unit): View {
        val card = FrameLayout(a).apply {
            background = AuraDesign.rippleCard(a, AuraDesign.RADIUS_CARD, AuraDesign.SURFACE_GLASS, AuraDesign.STROKE_SUBTLE)
            clipToOutline = true
            isClickable = true
            isFocusable = true
            contentDescription = "$title, $sub"
            setOnClickListener { onPlay() }
        }

        card.addView(
            AuraWaveBannerView(a),
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )

        val rowV = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(a.dp(16), 0, a.dp(14), 0)
        }
        val col = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        col.addView(TextView(a).apply {
            text = title
            textSize = 18f
            includeFontPadding = false
            typeface = font(R.font.onest_bold)
            setTextColor(AuraDesign.TEXT_PRIMARY)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        col.addView(TextView(a).apply {
            text = sub
            textSize = 13f
            includeFontPadding = false
            typeface = font(R.font.onest_regular)
            setTextColor(AuraDesign.TEXT_SECONDARY)
            setPadding(0, a.dp(3), 0, 0)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        rowV.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        rowV.addView(ImageView(a).apply {
            setImageResource(R.drawable.ic_play_arrow)
            setColorFilter(0xFF120E1E.toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.WHITE)
            }
            elevation = a.dp(4).toFloat()
            setPadding(a.dp(12), a.dp(12), a.dp(12), a.dp(12))
            contentDescription = "Слушать"
            setOnClickListener { onPlay() }
        }, LinearLayout.LayoutParams(a.dp(48), a.dp(48)))

        card.addView(
            rowV,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        card.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            a.dp(76),
        ).apply {
            bottomMargin = a.dp(10)
        }
        return card
    }

    private fun songsTab() {
        val items = songs()
        if (items.isEmpty()) {
            recycler.isVisible = false
            scroll.isVisible = true
            if (query.isBlank()) content.addView(importCard())
            return empty("Ставьте ♥ песням или перенесите медиатеку из другого сервиса —\nпесни появятся здесь.")
        }
        // Виртуализация RecyclerView + DiffUtil для больших списков песен (120 Гц без рывков).
        scroll.isVisible = false
        recycler.isVisible = true
        currentSongsQueue = items
        val curKey = Playback.nowPlayingKey
        val rows = ArrayList<LibRowItem>(items.size + 3)
        rows += LibRowItem.Header("hdr:recap") {
            AuraDesign.groupContainer(a).apply {
                addView(
                    AuraDesign.settingRow(
                        ctx = a,
                        iconRes = R.drawable.ic_favorite,
                        title = "Твоя аура за месяц",
                        value = "Recap и колода вкуса",
                        accentTint = AuraDesign.accent2(a),
                        onClick = { RecapUi.show(a, snack) },
                    )
                )
                layoutParams = FrameLayout.LayoutParams(-1, -2).apply { bottomMargin = a.dp(12) }
            }
        }
        rows += LibRowItem.Header("hdr:mix:${items.size}") {
            mixCard("Умный микс", "${items.size} треков") {
                Playback.playQueue(a, Taste.smart(items) { it.track }, 0)
            }
        }
        rows += LibRowItem.Header("hdr:sort:${sort.name}") {
            AuraDesign.pillButton(a, "Сортировка: ${sort.label}", R.drawable.ic_expand_more) {
                showChoiceSheet(a, "Сортировка", Sort.entries.map { it.label to "" }, sort.ordinal) { i ->
                    sort = Sort.entries[i]
                    libPrefs.edit().putString("sort", sort.name).apply()
                    refresh(true)
                }
            }.apply {
                minimumHeight = a.dp(42)
                setPadding(a.dp(14), a.dp(8), a.dp(14), a.dp(8))
                layoutParams = FrameLayout.LayoutParams(-2, -2).apply {
                    topMargin = a.dp(2)
                    bottomMargin = a.dp(10)
                }
            }
        }
        items.forEachIndexed { i, q ->
            val key = Library.key(q.track)
            rows += LibRowItem.Song(
                key = "$key|$i",
                index = i,
                item = q,
                status = Rows.statusOf(q.track, q.local),
                playingNow = curKey == key,
                liked = Library.isSaved(q.track),
            )
        }
        songsAdapter.submitList(rows)
    }

    /** Исполнители из любимого и скачанного: сетка кругов, число песен; фото — фоном. */
    private fun artistsTab() {
        val all = (Library.favorites + Library.downloaded().map { it.first }).filter { it.artist.isNotBlank() && matches(it.artist) }
        val groups = Library.groupTracksByArtist(all)
        if (groups.isEmpty()) return empty("Здесь появятся исполнители песен,\nкоторые вы любите и скачиваете.")
        content.addView(TextView(a).apply { text = artistsWord(groups.size); textSize = 13f; setTextColor(muted); setPadding(0, 0, 0, a.dp(12)) })
        val cols = if (groups.size <= 2) 2 else 3
        val grid = GridLayout(a).apply { columnCount = cols }
        val fresh = News.releases.map { Match.norm(it.album.artist) }.toSet()
        val accent = AuraDesign.accent(a)
        content.addView(grid)
        paged(groups.size) { gi ->
            val (name, list) = groups[gi]
            val cell = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                setPadding(a.dp(4), a.dp(4), a.dp(4), a.dp(18)); isClickable = true
                background = AuraDesign.rowRipple(a, AuraDesign.RADIUS_CARD)
                setOnClickListener { Rows.openArtist(a, name) }
            }
            val hasNew = Match.norm(name) in fresh
            val imgSize = if (cols == 2) 112 else 90
            val ring = FrameLayout(a).apply {
                // Чистый скруглённый квадрат без серой рамки; тонкий акцентный ободок только при новом релизе.
                background = if (hasNew) AuraDesign.glassCard(
                    a,
                    radiusDp = 22,
                    fill = Color.TRANSPARENT,
                    stroke = androidx.core.graphics.ColorUtils.setAlphaComponent(accent, 0xAA),
                    strokeWidthDp = 1.5f,
                ) else null
                setPadding(a.dp(2), a.dp(2), a.dp(2), a.dp(2))
            }
            val firstTrack = list.firstOrNull()
            val fallbackCover = list.firstNotNullOfOrNull { t ->
                t.cover?.takeIf { it.isNotBlank() && !Images.isLogoCover(it) } ?: Images.cachedArtworkUrl(t)
            }
            val img = com.google.android.material.imageview.ShapeableImageView(a).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                shapeAppearanceModel = com.google.android.material.shape.ShapeAppearanceModel.builder()
                    .setAllCornerSizes(a.dp(20).toFloat()).build()
                when {
                    fallbackCover != null -> Images.into(this, fallbackCover, R.drawable.ph_artist)
                    firstTrack != null -> Images.intoTrack(this, firstTrack, R.drawable.ph_artist)
                    else -> setImageResource(R.drawable.ph_artist)
                }
            }
            ring.addView(img, FrameLayout.LayoutParams(a.dp(imgSize), a.dp(imgSize), Gravity.CENTER))
            cell.addView(ring, LinearLayout.LayoutParams(a.dp(imgSize + 4), a.dp(imgSize + 4)))
            cell.addView(TextView(a).apply {
                text = name; textSize = 14.5f; typeface = font(R.font.onest_semibold); setTextColor(AuraDesign.TEXT_PRIMARY)
                gravity = Gravity.CENTER; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(a.dp(4), a.dp(10), a.dp(4), 0)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            cell.addView(TextView(a).apply {
                text = songsWord(list.size); textSize = 12.5f; setTextColor(AuraDesign.TEXT_SECONDARY); gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            grid.addView(cell, GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(GridLayout.UNDEFINED, 1f)).apply { width = 0 })
            Images.resolveArtistPhoto(name, firstTrack) { pic ->
                if (!a.isFinishing && !a.isDestroyed && !pic.isNullOrBlank()) {
                    Images.into(img, pic, R.drawable.ph_artist)
                }
            }
        }
    }

    private fun isBlankDeezerAvatar(url: String): Boolean =
        url.contains("/artist//") || url.contains("d41d8cd98f00b204e9800998ecf8427e")

    /** Фото исполнителя: из памяти сразу, иначе — в фоне, не больше 4 запросов одновременно. */
    private fun artistPicture(name: String, set: (String) -> Unit) {
        val cacheKey = Match.norm(name).ifEmpty { name.lowercase() }
        pictures[cacheKey]?.let { if (it.isNotEmpty() && !isBlankDeezerAvatar(it)) set(it); return }
        photoPool.execute {
            val raw = pictures[cacheKey] ?: runCatching { Catalog.artistByName(name)?.picture }.getOrNull().orEmpty()
            val pic = if (isBlankDeezerAvatar(raw)) "" else raw
            pictures[cacheKey] = pic
            if (pic.isNotEmpty()) a.runOnUiThread {
                if (a.isFinishing || a.isDestroyed) return@runOnUiThread
                set(pic)
            }
        }
    }

    private fun songsWord(n: Int) = "$n " + when {
        n % 100 in 11..14 -> "песен"; n % 10 == 1 -> "песня"; n % 10 in 2..4 -> "песни"; else -> "песен"
    }

    /** Альбомы: сохранённые (♥), скачанные целиком и автоматически собранные из любимых песен (по обложке и артисту). */
    private fun albumsTab() {
        val saved = Library.albums.filter { matches(it.artist + " " + it.title) }
        val downloaded = Jobs.all.filter { it.status == Status.DONE && it.kind == Kind.MUSIC && it.files.size > 1 && matches(it.title) }

        // Собираем альбомы/релизы из любимых треков: не теряем треки без обложки, подтянем через донора.
        val savedCovers = saved.mapNotNull { it.cover }.toHashSet()
        data class DerivedAlbum(val artist: String, val cover: String?, val tracks: List<Track>)
        val grouped = LinkedHashMap<String, MutableList<Track>>()
        val coverByGroup = HashMap<String, String>()
        val artistByGroup = HashMap<String, String>()
        for (t in Library.favorites) {
            if (t.artist.isBlank()) continue
            val cov = t.cover?.takeIf { it.isNotBlank() && !Images.isLogoCover(it) } ?: Images.cachedArtworkUrl(t)
            if (cov != null && cov in savedCovers) continue
            val mainArt = Library.mainArtist(t.artist).ifBlank { t.artist }
            if (!matches("$mainArt ${t.title}")) continue
            val gk = Match.norm(mainArt) + "|" + (cov ?: Match.base(t.title))
            grouped.getOrPut(gk) { mutableListOf() }.add(t)
            if (cov != null) coverByGroup.putIfAbsent(gk, cov)
            artistByGroup.putIfAbsent(gk, mainArt)
        }
        val derived = grouped.entries
            .map { (gk, list) -> DerivedAlbum(artistByGroup[gk].orEmpty(), coverByGroup[gk], list.distinctBy { Library.key(it) }) }
            .sortedWith(compareByDescending<DerivedAlbum> { it.tracks.size > 1 }.thenByDescending { it.tracks.size })
            .take(80)

        if (saved.isEmpty() && downloaded.isEmpty() && derived.isEmpty()) {
            return empty("Добавляйте песни в ♥ или сохраняйте альбомы —\nони появятся здесь.")
        }
        val stack3d = libPrefs.getBoolean("albums_stack3d", false)
        actionLine(if (stack3d) "▦    Вид: 3D-стопка · переключить в сетку" else "▦    Вид: сетка · переключить в 3D-стопку") {
            libPrefs.edit().putBoolean("albums_stack3d", !stack3d).apply()
            refresh(true)
        }
        val grid = GridLayout(a).apply { columnCount = if (stack3d) 1 else 2 }
        fun add(title: String, sub: String, cover: String?, fallbackTrack: Track? = null, click: (View) -> Unit) {
            val cell = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(a.dp(5), 0, a.dp(5), a.dp(18)); isClickable = true }
            cell.setOnClickListener { click(cell.getChildAt(0)) }
            val img = com.google.android.material.imageview.ShapeableImageView(a).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                shapeAppearanceModel = com.google.android.material.shape.ShapeAppearanceModel.builder().setAllCornerSizes(a.dp(16).toFloat()).build()
                when {
                    !cover.isNullOrBlank() -> Images.into(this, cover, R.drawable.ph_cover)
                    fallbackTrack != null -> Images.intoTrack(this, fallbackTrack, R.drawable.ph_cover)
                    else -> setImageResource(R.drawable.ph_cover)
                }
            }
            cell.addView(img, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, a.dp(162)))
            cell.addView(TextView(a).apply { text = title; textSize = 14f; typeface = font(R.font.onest_semibold); setTextColor(onSurface); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(0, a.dp(8), 0, 0) })
            cell.addView(TextView(a).apply { text = sub; textSize = 12f; setTextColor(muted); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            if (stack3d) {
                // Стопка: карточки перекрывают друг друга с лёгким 3D-наклоном,
                // нажатие по видимой части работает как раньше.
                cell.cameraDistance = a.dp(9000).toFloat()
                cell.rotationX = -7f
                cell.elevation = a.dp(6).toFloat()
            }
            grid.addView(cell, GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(GridLayout.UNDEFINED, 1f)).apply {
                width = 0
                if (stack3d && grid.childCount > 0) topMargin = -a.dp(96)
            })
        }
        saved.forEach { al -> add(al.title + if (al.explicit) " 🅴" else "", listOfNotNull(al.artist, al.year).joinToString(" · "), al.cover, Track(al.title, al.artist, cover = al.cover)) { img -> Rows.openAlbum(a, al, img) } }
        downloaded.forEach { j ->
            add(j.title, "скачан · ${songsWord(j.files.size)}", j.coverUrl, Track(j.title, "", cover = j.coverUrl)) {
                Playback.play(a, j.files.filter { it.mime.startsWith("audio") }.map { it to j.title }, 0)
            }
        }
        derived.forEach { d ->
            val first = d.tracks.firstOrNull()
            val cardTitle = if (d.tracks.size == 1) d.tracks.first().title else d.artist
            val cardSub = if (d.tracks.size == 1) "${d.artist} · сингл" else songsWord(d.tracks.size)
            add(cardTitle, cardSub, d.cover, first) {
                Playback.playQueue(a, d.tracks.map { Playback.QItem(it, Library.localFor(it), it.url) }, 0)
            }
        }
        content.addView(grid)
    }

    /** Карточка «Перенести медиатеку» — из Spotify, Яндекса, Apple и др. */
    private fun importCard(): View {
        val v = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = a.getDrawable(R.drawable.bg_card); setPadding(a.dp(16), a.dp(14), a.dp(16), a.dp(14))
            isClickable = true; setOnClickListener { ImportActivity.open(a) }
        }
        v.addView(ImageView(a).apply {
            setImageResource(R.drawable.ic_upload_file); setColorFilter(Color.WHITE)
            background = AuraColors.drawable(a, a.dp(14).toFloat()); setPadding(a.dp(12), a.dp(12), a.dp(12), a.dp(12))
        }, LinearLayout.LayoutParams(a.dp(48), a.dp(48)))
        val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(a.dp(14), 0, 0, 0) }
        col.addView(TextView(a).apply { text = "Перенести медиатеку"; textSize = 16f; typeface = font(R.font.onest_semibold); setTextColor(onSurface) })
        col.addView(TextView(a).apply { text = "Spotify, Яндекс, Apple, YouTube Music, SoundCloud, VK…"; textSize = 13f; setTextColor(muted) })
        v.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        v.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = a.dp(14) }
        return v
    }

    /** Ваши плейлисты (перенесённые) и подборки, которые собираются сами. */
    private fun playlistsTab() {
        if (query.isBlank()) {
            content.addView(importCard())
            if (Library.playlists.isNotEmpty()) content.addView(TextView(a).apply {
                text = "Удерживайте плейлист, чтобы закрепить его"
                textSize = 13f
                setTextColor(muted)
                setPadding(0,a.dp(8),0,a.dp(10))
            })
        }
        val pins = libPrefs.getStringSet("pins",emptySet()).orEmpty()
        Library.playlists.filter { matches(it.name) }.sortedByDescending { it.id.toString() in pins }.forEach { p ->
            val key = p.id.toString()
            val r = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = a.dp(76)
                isClickable = true; isFocusable = true
                setOnClickListener { Rows.openPlaylist(a, p.id, getChildAt(0)) }
                setOnLongClickListener {
                    libPrefs.edit().putStringSet("pins", if (key in pins) pins - key else pins + key).apply()
                    snack(if (key in pins) "Плейлист откреплён" else "Плейлист закреплён")
                    refresh(true)
                    true
                }
            }
            r.addView(FrameLayout(a).apply {
                Images.intoMosaic(
                    host = this,
                    tracks = p.tracks,
                    sizeDp = 56,
                    cornerDp = 14,
                    fallbackIcon = R.drawable.ic_music_note,
                    accentColor = AuraDesign.accent(a),
                )
            }, LinearLayout.LayoutParams(a.dp(56), a.dp(56)))
            val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(a.dp(14), 0, 0, 0) }
            col.addView(TextView(a).apply { text = (if (key in pins) "★  " else "") + p.name; textSize = 16f; typeface = font(R.font.onest_semibold); setTextColor(onSurface); maxLines = 1 })
            col.addView(TextView(a).apply { text = "${songsWord(p.tracks.size)} · из ${p.source}"; textSize = 13f; setTextColor(muted) })
            r.addView(col)
            content.addView(r, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = a.dp(8) })
        }
        if (query.isBlank()) {
            content.addView(TextView(a, null, 0, R.style.SectionTitle).apply { text = "Умные плейлисты" })
            val smartStrip = SmartPlaylists.buildStrip(a, snack).also { v ->
                (v as? HorizontalScrollView)?.apply {
                    isHorizontalFadingEdgeEnabled = true
                    setFadingEdgeLength(a.dp(24))
                }
            }
            content.addView(smartStrip)
        }
        if (query.isBlank() && Library.playlists.isNotEmpty()) content.addView(TextView(a, null, 0, R.style.SectionTitle).apply { text = "Собираются сами" })
        val fav = Library.favorites
        val history = History.all.filter { it.kind == Kind.MUSIC }
        val localTracks = Library.downloaded().map { it.first }
        fun q(l: List<Track>) = l.map { Playback.QItem(it, Library.localFor(it), it.url) }
        val lists = listOf(
            Triple("Умный микс", "Любимое", { Taste.smart(q(fav)) { it.track } }),
            Triple("Часто слушаю", "На повторе", { q(Taste.smartStable(history.map { it.track }.distinctBy { Library.key(it) }) { it }.take(50)) }),
            Triple("Недавно добавленные", "Последние ♥", { q(fav.take(30)) }),
            Triple("Новинки для вас", "Новые релизы", { q(News.tracks) }),
            Triple("Без интернета", "На телефоне", { Library.downloaded().map { (t, f) -> Playback.QItem(t, f) } }),
        )
        val previewLists = listOf(
            fav.take(4),
            history.map { it.track }.distinctBy { Library.key(it) }.take(4),
            fav.take(4),
            News.tracks.take(4),
            localTracks.take(4),
        )
        val autoIcons = listOf(
            R.drawable.ic_shuffle,
            R.drawable.ic_equalizer,
            R.drawable.ic_favorite,
            R.drawable.ic_ringtone,
            R.drawable.ic_download,
        )
        lists.forEachIndexed { i, (title, sub, make) ->
            if (!matches(title)) return@forEachIndexed
            val r = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = a.dp(72)
                setPadding(a.dp(8), a.dp(6), a.dp(8), a.dp(6))
                background = AuraDesign.rowRipple(a, AuraDesign.RADIUS_ROW)
                isClickable = true; isFocusable = true
                setOnClickListener {
                    val items = make()
                    if (items.isEmpty()) snack("Пока пусто") else Playback.playQueue(a, items, 0)
                }
            }
            // Живая обложка/мозаика 2×2 из реальных треков подборки (или радиальный тон от обложки при пустом списке).
            r.addView(FrameLayout(a).apply {
                Images.intoMosaic(
                    host = this,
                    tracks = previewLists.getOrElse(i) { emptyList() },
                    sizeDp = 56,
                    cornerDp = 14,
                    fallbackIcon = autoIcons.getOrElse(i) { R.drawable.ic_music_note },
                    accentColor = AuraDesign.coverTone(a, i),
                )
            }, LinearLayout.LayoutParams(a.dp(56), a.dp(56)))
            val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(a.dp(14), 0, 0, 0) }
            col.addView(TextView(a).apply { text = title; textSize = 16f; typeface = font(R.font.onest_semibold); setTextColor(AuraDesign.TEXT_PRIMARY) })
            col.addView(TextView(a).apply { text = sub; textSize = 13f; typeface = font(R.font.onest_regular); setTextColor(AuraDesign.TEXT_SECONDARY) })
            r.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
            content.addView(r, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = a.dp(6) })
        }
    }

    /** Скачанная музыка и видео. */
    private fun downloadedTab() {
        val music = Library.downloaded().filter { (t, f) -> matches(t.artist + " " + t.title) || matches(f.name) }
        val videos = Jobs.all.filter { it.status == Status.DONE && it.kind == Kind.VIDEO && matches(it.title) }
        if (music.isEmpty() && videos.isEmpty()) return empty("Скачанного пока нет.\nСкачайте песню или поставьте ♥ — она появится здесь.")
        if (music.size > 1) content.addView(TextView(a).apply {
            text = "Найти похожие файлы   ›"
            typeface = font(R.font.onest_semibold)
            textSize = 16f
            setTextColor(0xFFB9AAFF.toInt())
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = a.dp(52)
            setOnClickListener {
                isEnabled = false
                kotlin.concurrent.thread {
                    val groups = Library.duplicates(music)
                    a.runOnUiThread {
                        isEnabled = true
                        if (a.isDestroyed || a.isFinishing) return@runOnUiThread
                        if (groups.isEmpty()) snack("Совпадений по названию и исполнителю нет")
                        else showChoiceSheet(a,"Возможные дубли",groups.map { it.first().first.label to "Файлов · ${it.size}" }) { pos ->
                            val entries = groups[pos]
                            showChoiceSheet(a,"Сравнить на слух",entries.map { it.second.name to it.second.mime }) { i ->
                                Playback.playQueue(a,entries.map { Playback.QItem(it.first,it.second) },i)
                            }
                        }
                    }
                }
            }
        })
        val items = music.map { (t, f) -> Playback.QItem(t, f) }
        if (videos.isNotEmpty()) {
            content.addView(TextView(a, null, 0, R.style.SectionTitle).apply { text = "Видео" })
            videos.forEach { j ->
                content.addView(row(content, Track(j.title, j.site, cover = j.coverUrl), null, "видео", true) { Playback.play(a, j.files.map { it to null }, 0) })
            }
            if (items.isNotEmpty()) content.addView(TextView(a, null, 0, R.style.SectionTitle).apply { text = "Музыка" })
        }
        pagedChunked(items) { i, q -> tintLikedHeart(row(content, q.track, q.local, "на телефоне", false) { Playback.playQueue(a, items, i) }) }
    }

    private fun historyTab() {
        val all = History.all.filter { matches(it.track.artist + " " + it.track.title) }.distinctBy { Library.looseKey(it.track) }
        if (all.isEmpty()) return empty("Здесь будет всё, что вы слушали и смотрели.\nПовторное включение — мгновенно.")
        if (query.isBlank()) {
            content.addView(
                AuraDesign.pillButton(a, "Календарь прослушиваний по дням  ›", R.drawable.ic_schedule, active = true) {
                    HistoryTimeline.showSheet(a, snack)
                }.apply {
                    minimumHeight = a.dp(44)
                    setPadding(a.dp(16), a.dp(10), a.dp(16), a.dp(10))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = a.dp(12)
                    }
                }
            )
        }
        pagedChunked(all) { _, e ->
            val local = e.local ?: if (e.kind == Kind.MUSIC) Library.localFor(e.track) else null
            val video = e.kind == Kind.VIDEO
            tintLikedHeart(
                row(content, e.track, local, listOfNotNull(if (video) "видео" else Rows.statusOf(e.track, local), ago(e.time)).joinToString(" · "), video) {
                    when {
                        local != null -> Playback.play(a, listOf(local to null), 0)
                        video && e.pageUrl != null -> Playback.playVideoPage(a, e.pageUrl, e.track.title)
                        else -> Playback.playQueue(a, listOf(Playback.QItem(e.track, null, e.sourceUrl, e.pageUrl)), 0)
                    }
                }
            )
        }
    }

    private fun ago(time: Long): String {
        val m = (System.currentTimeMillis() - time) / 60000
        return when {
            m < 1 -> "только что"
            m < 60 -> "$m мин назад"
            m < 60 * 24 -> "${m / 60} ч назад"
            else -> "${m / 60 / 24} дн назад"
        }
    }

    companion object {
        internal const val LIKED_HEART_COLOR = Ui.PINK
        internal const val TAB_ACTIVE_FILL = 0x2AC4B5FD
        internal const val TAB_ACTIVE_STROKE = 0x88C4B5FD.toInt()
        internal const val TAB_ACTIVE_TEXT = 0xFFFFFFFF.toInt()
        internal const val TAB_INACTIVE_FILL = 0x12FFFFFF
        internal const val TAB_INACTIVE_STROKE = 0x22FFFFFF
        internal const val TAB_INACTIVE_TEXT = Ui.MUTED

        internal fun allTabs(): List<Tab> = Tab.entries.toList()
        internal fun primaryTabs(): List<Tab> = listOf(Tab.SONGS, Tab.ARTISTS, Tab.ALBUMS, Tab.PLAYLISTS)
        internal fun secondaryTabs(): List<Tab> = listOf(Tab.DOWNLOADED, Tab.HISTORY)
        internal fun artistsWord(n: Int): String = "$n " + when {
            n % 100 in 11..14 -> "исполнителей"
            n % 10 == 1 -> "исполнитель"
            n % 10 in 2..4 -> "исполнителя"
            else -> "исполнителей"
        }
        private const val PAGE = 40
        private val pictures = java.util.concurrent.ConcurrentHashMap<String, String>()
        private val photoPool = java.util.concurrent.Executors.newFixedThreadPool(4)
    }

    @Suppress("unused") private fun hide(v: View) { v.isVisible = false }
}
