package com.zagruzchik.app

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.widget.NestedScrollView
import com.google.android.material.button.MaterialButton
import kotlin.concurrent.thread

/** Страница исполнителя (Artist 2.0: мгновенный локальный предпросмотр + популярное, альбомы, похожие, радио) или альбома/плейлиста. */
class CollectionActivity : AppCompatActivity() {

    private lateinit var content: LinearLayout
    private var collectionAurora: CosmicAuroraHeaderView? = null
    private var barTitleView: TextView? = null
    private var scrollMoreHandler: ((NestedScrollView, Int) -> Unit)? = null
    private var tracks: List<Track> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            runCatching { overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0,0) }
        } else {
            @Suppress("DEPRECATION") runCatching { overridePendingTransition(0,0) }
        }
        VisiblePrefetch.install(this)
        setContentView(R.layout.activity_collection)
        content = findViewById(R.id.colContent)
        collectionAurora = findViewById<CosmicAuroraHeaderView?>(R.id.collectionAurora)?.apply { setTab(1); setFilmStrength(0.55f) }
                barTitleView = findViewById(R.id.colBarTitle)

        val topBar = findViewById<View?>(R.id.colTopBar)
        val topBarDivider = findViewById<View?>(R.id.colTopBarDivider)
        val backBtn = findViewById<View>(R.id.colBack)
        if (topBar != null) {
            val basePadTop = topBar.paddingTop
            ViewCompat.setOnApplyWindowInsetsListener(topBar) { v, insets ->
                val topInset = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
                v.setPadding(v.paddingLeft, basePadTop + topInset, v.paddingRight, v.paddingBottom)
                insets
            }
        } else {
            val baseTop = (backBtn.layoutParams as? android.view.ViewGroup.MarginLayoutParams)?.topMargin ?: 0
            ViewCompat.setOnApplyWindowInsetsListener(backBtn) { v, insets ->
                val topInset = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
                (v.layoutParams as? android.view.ViewGroup.MarginLayoutParams)?.let { lp ->
                    lp.topMargin = baseTop + topInset
                    v.layoutParams = lp
                }
                insets
            }
        }
        backBtn.setOnClickListener { finish() }
        findViewById<View>(R.id.colPlay).setOnClickListener { playAll(shuffle = false) }
        findViewById<View>(R.id.colShuffle).setOnClickListener { playAll(shuffle = true) }

        val scroll = findViewById<NestedScrollView>(R.id.colScroll)
        val barFadeStart = dp(80)
        val barFadeSpan = dp(80).coerceAtLeast(1)
        fun updateTopBarChrome(scrollY: Int) {
            val t = ((scrollY - barFadeStart).toFloat() / barFadeSpan.toFloat()).coerceIn(0f, 1f)
            barTitleView?.alpha = t
            topBarDivider?.alpha = t
            val bgAlpha = (t * 0xCC).toInt().coerceIn(0, 0xCC)
            topBar?.setBackgroundColor(Color.argb(bgAlpha, 0x08, 0x07, 0x0E))
        }
        updateTopBarChrome(0)
        scroll.setOnScrollChangeListener { v: NestedScrollView, _: Int, y: Int, _: Int, _: Int ->
            collectionAurora?.setScrollOffset(y)
            updateTopBarChrome(y)
            scrollMoreHandler?.invoke(v, y)
        }

        val i = intent
        val title = i.getStringExtra(X_TITLE).orEmpty()
        findViewById<TextView>(R.id.colTitle).text = title
        barTitleView?.text = title
        setHeadCover(i.getStringExtra(X_IMAGE))
        if(savedInstanceState==null) {
            val kind = i.getStringExtra(X_KIND)
            val flyTarget: ImageView = if (kind == KIND_ALBUM || kind == KIND_PLAYLIST || kind == KIND_LIST)
                findViewById(R.id.colImage) else findViewById(R.id.colHeroImage)
            CoverMotion.enter(this, flyTarget)
        }
        when (i.getStringExtra(X_KIND)) {
            KIND_LIST -> { AuraSkeleton.fill(content, 6); loadList(i.getStringExtra(X_ID_S).orEmpty()) }
            KIND_PLAYLIST -> loadPlaylist(i.getStringExtra(X_ID_S).orEmpty())
            KIND_ALBUM -> {
                AuraSkeleton.fill(content, 6)
                loadAlbum(Album(i.getLongExtra(X_ID, 0).takeIf { it > 0 }, title, i.getStringExtra(X_ARTIST).orEmpty(), i.getStringExtra(X_IMAGE)))
            }
            else -> {
                // Исполнитель — бесшовная аврора (или фото при наличии), имя поверх, и 0ms мгновенный показ локальных треков.
                findViewById<View>(R.id.colHero).isVisible = true
                findViewById<View>(R.id.colHead).isVisible = false
                findViewById<TextView>(R.id.colHeroName).text = title
                i.getStringExtra(X_IMAGE)?.takeIf { !isBlankArtistAvatar(it) }?.let { url ->
                    Images.load(url) { bmp ->
                        if (isDestroyed) return@load
                        showArtistHeroBitmap(bmp)
                    }
                }
                loadArtist(i.getLongExtra(X_ID, 0).takeIf { it > 0 }, title)
            }
        }
    }

    private fun showArtistHeroBitmap(bmp: Bitmap) {
        val heroImg = findViewById<ImageView>(R.id.colHeroImage)
        heroImg.setImageBitmap(bmp)
        heroImg.isVisible = true
        // build 257: высота кадра задана в layout сразу (440dp), фото
        // растворяется в аврору через FadeBottomImageView — ни прыжка
        // высоты при загрузке фото, ни прямой линии снизу.
        applyCoverPalette(bmp)
    }

    private var closing = false

    override fun finish() {
        // Возврат тем же движением, что вход: обложка улетает обратно в карточку.
        // Раньше здесь был срез super.finish() + overridePendingTransition(0,0).
        if (closing) return
        closing = true
        val hero = findViewById<ImageView?>(R.id.colHeroImage)
        val head = findViewById<ImageView?>(R.id.colImage)
        val target = when {
            hero != null && hero.isShown && hero.drawable != null -> hero
            head != null && head.isShown && head.drawable != null -> head
            else -> null
        }
        val done = {
            super.finish()
            @Suppress("DEPRECATION")
            runCatching { overridePendingTransition(0, 0) }
            Unit
        }
        if (!CoverMotion.exit(this, target, done)) done()
    }

    private fun applyCoverPalette(b: Bitmap?) {
        val aurora = collectionAurora ?: return
        if (b == null) return
        runCatching {
            // build 257: настоящая палитра обложки до шести цветов,
            // а не dominant+accent+выдуманный сдвиг оттенка.
            aurora.setCoverPalette(Images.auroraPalette(b))
        }
    }

    private fun setHeadCover(url: String?, fallbackTrack: Track? = null) {
        val img = findViewById<ImageView>(R.id.colImage)
        val blur = findViewById<ImageView>(R.id.colHeadBlur)
        if (!url.isNullOrBlank()) {
            Images.into(img, url, R.drawable.ph_cover)
            Images.into(blur, url, R.drawable.ph_cover)
        } else if (fallbackTrack != null) {
            Images.intoTrack(img, fallbackTrack, R.drawable.ph_cover) { bmp ->
                if (!isDestroyed) {
                    blur.setImageBitmap(bmp)
                    applyCoverPalette(bmp)
                }
            }
            Images.intoTrack(blur, fallbackTrack, R.drawable.ph_cover)
        } else {
            img.setImageResource(R.drawable.ph_cover)
            blur.setImageResource(R.drawable.ph_cover)
        }
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            blur.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(48f, 48f, android.graphics.Shader.TileMode.CLAMP))
        }
        if (!url.isNullOrBlank()) {
            Images.load(url) { bmp ->
                if (!isDestroyed) applyCoverPalette(bmp)
            }
        }
    }

    private fun loadAlbum(a: Album) {
        findViewById<TextView>(R.id.colSub).text = a.artist
        thread {
            val r = runCatching { Catalog.album(a) }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                                r.onFailure { return@runOnUiThread error(it) }
                content.removeAllViews()
                val (full, list) = r.getOrThrow()
                val displayTitle = full.title + if (full.explicit) "  🅴" else ""
                findViewById<TextView>(R.id.colTitle).text = displayTitle
                barTitleView?.text = full.title
                val total = list.sumOf { it.durationSec }
                findViewById<TextView>(R.id.colSub).apply {
                    text = listOfNotNull(full.artist, full.year, "${list.size} ${plural(list.size, "трек", "трека", "треков")}",
                        if (total > 0) "${total / 60} мин" else null).joinToString(" · ")
                    setOnClickListener { Rows.openArtist(this@CollectionActivity, full.artist) }
                }
                setHeadCover(full.cover)
                // ♥ — альбом в медиатеку (вкладка «Альбомы») с неоново-розовым акцентом #FF4D94.
                findViewById<ImageButton>(R.id.colLike).apply {
                    isVisible = true
                    fun paint() {
                        val saved = Library.isAlbumSaved(full)
                        setImageResource(if (saved) R.drawable.ic_favorite else R.drawable.ic_favorite_border)
                        imageTintList = ColorStateList.valueOf(if (saved) COLOR_HEART_LIKED else COLOR_ON_SURFACE)
                    }
                    paint()
                    setOnClickListener {
                        it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        snack(if (Library.toggleAlbum(full)) "Альбом — в медиатеке" else "Альбом убран из медиатеки")
                        paint()
                    }
                }
                tracks = list
                if (list.isNotEmpty()) content.addView(
                    AuraDesign.pillButton(
                        ctx = this@CollectionActivity,
                        text = "Продолжить альбом похожей музыкой",
                        iconRes = R.drawable.ic_queue_music,
                        active = true,
                    ) { AuraSettings.extend(this@CollectionActivity, list) }.apply {
                        layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                            topMargin = dp(12)
                            bottomMargin = dp(8)
                        }
                    }
                )
                showTracks(list, numbered = true)
                Streams.prefetchMany(list, 6)
            }
        }
    }

    /** Перенесённый плейлист из медиатеки. */
    private fun loadPlaylist(id: String) {
                val p = Library.playlist(id) ?: return error(UserError("Плейлист удалён"))
        findViewById<TextView>(R.id.colTitle).text = p.name
        barTitleView?.text = p.name
        findViewById<TextView>(R.id.colSub).apply {
            text = "${p.tracks.size} песен · Поделиться по QR   ›"
            minimumHeight = dp(48)
            setOnClickListener { QrSync.showSheet(this@CollectionActivity,{ this@CollectionActivity.auraSnack(it) },playlist=p) }
        }
        setHeadCover(p.tracks.firstOrNull { !it.cover.isNullOrBlank() }?.cover, p.tracks.firstOrNull())
        tracks = p.tracks
        showTracks(p.tracks, numbered = false)
        Streams.prefetchMany(p.tracks, 4)
        // ♥ здесь — удалить плейлист из медиатеки (с подтверждением).
        findViewById<ImageButton>(R.id.colLike).apply {
            isVisible = true
            setImageResource(R.drawable.ic_delete_outline)
            imageTintList = ColorStateList.valueOf(COLOR_ON_SURFACE)
            contentDescription = "Удалить плейлист"
            setOnClickListener {
                com.google.android.material.dialog.MaterialAlertDialogBuilder(this@CollectionActivity)
                    .setTitle("Удалить «${p.name}»?")
                    .setMessage("Плейлист пропадёт из медиатеки. Песни в «Любимом» останутся.")
                    .setPositiveButton("Удалить") { _, _ -> Library.removePlaylist(p.id); finish() }
                    .setNegativeButton("Отмена", null).show()
            }
        }
    }

    private var newsListener: (() -> Unit)? = null

    override fun onDestroy() {
        newsListener?.let { News.unlisten(it) }
        newsListener = null
        scrollMoreHandler = null
        super.onDestroy()
    }

    /** Чарт России, мировой чарт или новинки — полный список с «Слушать». */
    private fun loadList(which: String) {
        val (name, sub) = when (which) {
            LIST_RU -> "Чарт России" to "Apple Music · обновляется каждый день"
            LIST_WORLD -> "Мировой чарт" to "Deezer · самое популярное в мире"
            else -> "Новинки для вас" to "Свежие релизы ваших исполнителей"
        }
        findViewById<TextView>(R.id.colTitle).text = name
        barTitleView?.text = name
        findViewById<TextView>(R.id.colSub).text = sub
        findViewById<ImageView>(R.id.colImage).setImageResource(R.drawable.ic_logo_mark)
        if (which == LIST_NEWS) {
            loadNewsLive()
            return
        }
        thread {
            val list = runCatching {
                when (which) {
                    LIST_RU -> Catalog.chartRu()
                    else -> Catalog.chartWorld()
                }
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                                list.onFailure { return@runOnUiThread error(it) }
                content.removeAllViews()
                val l = list.getOrThrow()
                if (l.isEmpty()) return@runOnUiThread error(UserError("Не загрузилось. Проверьте интернет."))
                tracks = l
                showTracks(l, numbered = true)
                Streams.prefetchMany(l, 6)
            }
        }
    }

    private fun loadNewsLive() {
        val ready = News.tracks
        if (ready.isNotEmpty()) {
                        content.removeAllViews()
            tracks = ready
            showTracks(ready, numbered = false)
            Streams.prefetchMany(ready, 6)
            return
        }
        if (Library.favorites.isEmpty()) {
                        error(UserError("Ставьте ♥ песням — здесь появятся новинки ваших исполнителей"))
            return
        }
                findViewById<TextView>(R.id.colSub).text = "Ищу свежие релизы ваших исполнителей…"
        AuraSkeleton.fill(content, 6)
        newsListener?.let { News.unlisten(it) }
        val listener: () -> Unit = {
            if (!isDestroyed && !News.checking) {
                newsListener?.let { News.unlisten(it) }
                newsListener = null
                val fresh = News.tracks
                if (fresh.isNotEmpty()) {
                                        findViewById<TextView>(R.id.colSub).text = "Свежие релизы ваших исполнителей"
                    content.removeAllViews()
                    tracks = fresh
                    showTracks(fresh, numbered = false)
                    Streams.prefetchMany(fresh, 6)
                } else {
                    // У любимых артистов нет релизов за 90 дней — показываем свежее из чарта вместо пустой ошибки.
                    thread {
                        val fallback = runCatching { Catalog.chartRu().filter { !Taste.disliked(it) }.take(30) }.getOrDefault(emptyList())
                        runOnUiThread {
                            if (isDestroyed) return@runOnUiThread
                                                        content.removeAllViews()
                            if (fallback.isNotEmpty()) {
                                findViewById<TextView>(R.id.colSub).text = "Свежее из чарта (у ваших исполнителей пока тихо)"
                                tracks = fallback
                                showTracks(fallback, numbered = false)
                                Streams.prefetchMany(fallback, 6)
                            } else {
                                error(UserError("Свежих релизов пока не нашлось. Проверьте интернет."))
                            }
                        }
                    }
                }
            }
        }
        newsListener = listener
        News.listen(listener)
        News.check()
    }

    private fun loadArtist(id: Long?, name: String) {
        findViewById<TextView>(R.id.colSub).text = "Исполнитель"

        // 0ms МГНОВЕННАЯ ЗАГРУЗКА: сразу показываем треки артиста из «Любимого», скачанного и истории.
        val instantLocal = gatherLocalArtistTracks(
            artistName = name,
            favorites = Library.favorites,
            downloaded = Library.downloaded().map { it.first },
            historyTracks = History.all.filter { it.kind == Kind.MUSIC }.map { it.track },
        )
        if (instantLocal.isNotEmpty()) {
            content.removeAllViews()
            tracks = instantLocal
            findViewById<TextView>(R.id.colHeroSub).text = "В вашей медиатеке · ${instantLocal.size}"
            section("В вашей медиатеке · ${instantLocal.size}")
            showFolded(instantLocal, 5)
            // Если фото артиста ещё не передано, подтягиваем его через общий каскад (Deezer → iTunes RU → локальный трек).
            if (isBlankArtistAvatar(intent.getStringExtra(X_IMAGE))) {
                Images.resolveArtistPhoto(name, instantLocal.firstOrNull()) { pic ->
                    if (!isDestroyed && !pic.isNullOrBlank()) {
                        Images.load(pic) { bmp ->
                            if (!isDestroyed) showArtistHeroBitmap(bmp)
                        }
                    }
                }
            }
        } else {
            AuraSkeleton.fill(content, 6)
        }

        // Параллельно догружаем полную дискографию, популярное и похожих артистов из сети.
        thread {
            val r = runCatching {
                val artistId = id ?: Catalog.artistByName(name)?.id ?: throw UserError("Исполнитель «$name» не нашёлся в каталоге")
                Catalog.artist(artistId)
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                                r.onFailure { err ->
                    if (instantLocal.isNotEmpty()) {
                        snack("Каталог недоступен — показаны ваши треки")
                        return@runOnUiThread
                    }
                    return@runOnUiThread error(err)
                }
                scrollMoreHandler = null
                content.removeAllViews()
                val p = r.getOrThrow()
                findViewById<TextView>(R.id.colHeroName).text = p.artist.name
                barTitleView?.text = p.artist.name
                findViewById<TextView>(R.id.colHeroSub).text =
                    if (p.artist.fans > 0) "${fans(p.artist.fans)} слушателей" else "Исполнитель"
                val resolvedPic = p.artist.picture?.takeIf { !isBlankArtistAvatar(it) }
                if (resolvedPic != null) {
                    Images.load(resolvedPic) { bmp ->
                        if (isDestroyed) return@load
                        showArtistHeroBitmap(bmp)
                    }
                } else {
                    Images.resolveArtistPhoto(p.artist.name, p.top.firstOrNull() ?: instantLocal.firstOrNull()) { pic ->
                        if (!isDestroyed && !pic.isNullOrBlank()) {
                            Images.load(pic) { bmp ->
                                if (!isDestroyed) showArtistHeroBitmap(bmp)
                            }
                        }
                    }
                }

                // Artist 2.0: заметная стеклянная пилюля «Радио по артисту» прямо рядом с кнопкой Play.
                setupArtistRadioButton(p)

                // Песни этого исполнителя, которые уже у вас: любимые, скачанные и история.
                val covers = p.top.associateBy({ Match.base(it.title) }, { it.cover })
                val artistPhoto = p.artist.picture?.takeIf { !isBlankArtistAvatar(it) }
                val mine = gatherLocalArtistTracks(
                    artistName = p.artist.name,
                    favorites = Library.favorites,
                    downloaded = Library.downloaded().map { it.first },
                    historyTracks = History.all.filter { it.kind == Kind.MUSIC }.map { it.track },
                ).distinctBy { Library.looseKey(it) }
                    .map { t -> if (t.cover == null) t.copy(cover = covers[Match.base(t.title)] ?: artistPhoto) else t }
                if (mine.isNotEmpty()) {
                    section("В вашей медиатеке · ${mine.size}")
                    showFolded(mine, 5)
                }
                tracks = if (p.top.isNotEmpty()) p.top else mine
                if (p.top.isNotEmpty()) {
                    section("Популярное")
                    showTracks(p.top, numbered = true)
                    Streams.prefetchMany(p.top, 6)
                }
                // Альбомы и синглы — отдельно, новые первыми.
                for ((title, list) in listOf("Альбомы" to p.longPlays, "Синглы и EP" to p.singles)) {
                    if (list.isEmpty()) continue
                    section(title)
                    val (scroll, inner) = Rows.shelf(this)
                    list.forEach { inner.addView(Rows.albumCard(this, inner, it)) }
                    content.addView(scroll)
                }
                // Похожие исполнители с фильтрацией пустых аватаров Deezer (/artist//).
                val similar = filterSimilarArtists(p.related, p.artist.id, p.artist.name)
                if (similar.isNotEmpty()) {
                    section("Похожие исполнители")
                    val (scroll, inner) = Rows.shelf(this)
                    similar.forEach { inner.addView(Rows.artistCard(this, inner, it)) }
                    content.addView(scroll)
                }
                // Биография из Википедии (чистый донор, без ключа): догружается
                // фоном и появляется внизу, страницу не задерживает.
                thread {
                    val bio = CleanDonors.fetchWikipediaBio(p.artist.name)
                        ?: CleanDonors.fetchWikipediaBio(p.artist.name, "en")
                    if (bio != null && bio.extract.isNotBlank()) runOnUiThread {
                        if (isDestroyed) return@runOnUiThread
                        section("Об исполнителе")
                        content.addView(TextView(this@CollectionActivity).apply {
                            text = bio.extract + "\n\n" + bio.attribution
                            textSize = 14.5f
                            setTextColor(0xFFD8D0EA.toInt())
                            setLineSpacing(0f, 1.35f)
                            setPadding(dp(4), dp(2), dp(4), dp(16))
                        })
                    }
                }
            }
        }
    }

    /** Настраивает стеклянную пилюлю «Радио по артисту» прямо рядом с кнопкой Play. */
    private fun setupArtistRadioButton(page: ArtistPage) {
        val buttons = findViewById<LinearLayout>(R.id.colButtons)
        val radioBtn = findViewById<MaterialButton>(R.id.colRadio)
        if (radioBtn.parent === buttons) {
            buttons.removeView(radioBtn)
            buttons.addView(radioBtn, 1) // сразу после colPlay
        }
        radioBtn.apply {
            isVisible = true
            text = "Радио по артисту"
            isAllCaps = false
            typeface = ResourcesCompat.getFont(this@CollectionActivity, R.font.onest_semibold)
            backgroundTintList = ColorStateList.valueOf(0x28FFFFFF)
            strokeColor = ColorStateList.valueOf(0x66B388FF)
            strokeWidth = dp(1)
            cornerRadius = dp(Ui.RADIUS_L)
            setPadding(dp(16), 0, dp(18), 0)
            (layoutParams as? LinearLayout.LayoutParams)?.apply {
                marginStart = dp(12)
            }
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                radio(page)
            }
        }
        buttons.isVisible = true
    }

    private fun showTracks(list: List<Track>, numbered: Boolean) {
        findViewById<View>(R.id.colButtons).isVisible = list.isNotEmpty()
        val items = list.map { Playback.QItem(it, Library.localFor(it), it.url) }
        val trackBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(trackBox)
        // Первую страницу (до 36) добавляем порциями по 12, остальные — при прокрутке.
        val firstEnd = minOf(list.size, 36)
        Rows.fillChunked(trackBox, (0 until firstEnd).toList(), firstChunk = 12, chunkSize = 12) { _, i ->
            Rows.track(this, trackBox, list[i], ::snack, local = items[i].local, number = if (numbered) i + 1 else null,
                onPlay = { Playback.playQueue(this, items, i) })
        }
        var next = firstEnd
        fun more() {
            val end = minOf(list.size, next + 12)
            while (next < end) {
                val i = next++
                trackBox.addView(Rows.track(this, trackBox, list[i], ::snack, local = items[i].local, number = if (numbered) i + 1 else null,
                    onPlay = { Playback.playQueue(this, items, i) }))
            }
        }
        scrollMoreHandler = { v, y ->
            if (next < list.size && v.getChildAt(0).bottom - (v.height + y) < dp(1200)) more()
        }
    }

    /**
     * Короткий список: первые [shown] песен и «Показать все» — раскрывает остальные на месте.
     * Раньше любимые песни исполнителя шли сплошняком, и до «Популярного» и альбомов приходилось листать все.
     */
    private fun showFolded(list: List<Track>, shown: Int) {
        findViewById<View>(R.id.colButtons).isVisible = true
        val items = list.map { Playback.QItem(it, Library.localFor(it), it.url) }
        fun row(i: Int) = Rows.track(this, content, list[i], ::snack, local = items[i].local, onPlay = { Playback.playQueue(this, items, i) })
        for (i in 0 until minOf(shown, list.size)) content.addView(row(i))
        if (list.size <= shown) return
        val more = MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
            text = "Показать все · ${list.size}"
            isAllCaps = false
            setTextColor(0xFFC4B5FD.toInt())
        }
        more.setOnClickListener {
            val at = content.indexOfChild(more)
            content.removeView(more)
            for (i in shown until list.size) content.addView(row(i), at + i - shown)
        }
        content.addView(more, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }

    private fun playAll(shuffle: Boolean) {
        if (tracks.isEmpty()) return
        val items = tracks.map { Playback.QItem(it, Library.localFor(it), it.url) }.let { if (shuffle) it.shuffled() else it }
        Playback.playQueue(this, items, 0)
    }

    /**
     * Радио по артисту: треки исполнителя + радио Deezer + треки похожих артистов,
     * запускается как бесконечный поток Aura.
     */
    private fun radio(page: ArtistPage) {
        val artist = page.artist
        snack("Включаю радио «${artist.name}»…")
        thread {
            val radioTracks = runCatching {
                Catalog.radio(Track(artist.name, artist.name), emptyList())
            }.getOrDefault(emptyList())

            val relatedTracks = mutableListOf<Track>()
            if (radioTracks.size < 15 && page.related.isNotEmpty()) {
                for (rel in page.related.shuffled().take(3)) {
                    val top = runCatching { Catalog.artist(rel.id).top.take(4) }.getOrDefault(emptyList())
                    relatedTracks += top
                }
            }

            val combined = buildArtistRadioQueue(
                artistTop = page.top.filter { !Taste.disliked(it) },
                radioTracks = radioTracks.filter { !Taste.disliked(it) },
                relatedTracks = relatedTracks.filter { !Taste.disliked(it) },
            )
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (combined.isEmpty()) {
                    snack("Радио сейчас недоступно")
                } else {
                    val items = combined.map { Playback.QItem(it, Library.localFor(it), it.url) }
                    Playback.playAura(this, items)
                }
            }
        }
    }

    private fun section(title: String) {
        // Тот же заголовок секции, что на главной и в поиске.
        content.addView(Rows.sectionHeader(this, title))
    }

    private fun error(e: Throwable) {
        content.removeAllViews()
        findViewById<TextView>(R.id.colError).apply {
            isVisible = true
            text = (e as? UserError)?.message ?: "Не удалось загрузить. Проверьте интернет."
        }
    }

    private fun snack(text: String) { auraSnack(text) }

    private fun fans(n: Int) = when {
        n >= 1_000_000 -> "%.1f млн".format(n / 1_000_000.0)
        n >= 1_000 -> "${n / 1000} тыс."
        else -> n.toString()
    }

    private fun plural(n: Int, one: String, few: String, many: String) = when {
        n % 100 in 11..14 -> many
        n % 10 == 1 -> one
        n % 10 in 2..4 -> few
        else -> many
    }

    companion object {
        private const val COLOR_HEART_LIKED = Ui.PINK
        private const val COLOR_ON_SURFACE = Ui.TEXT

        private const val X_KIND = "kind"
        private const val X_ID = "id"
        private const val X_TITLE = "title"
        private const val X_ARTIST = "artist"
        private const val X_IMAGE = "image"
        private const val KIND_ALBUM = "album"
        private const val KIND_ARTIST = "artist"
        private const val KIND_LIST = "list"
        private const val KIND_PLAYLIST = "playlist"
        private const val X_ID_S = "list_id"
        const val LIST_RU = "ru"
        const val LIST_WORLD = "world"
        const val LIST_NEWS = "news"

        private val ARTIST_SPLIT_REGEX = Regex("""\s*(?:,|&|;|/|×|\bfeat\.?|\bft\.?|\bx\b|\bwith\b)\s*""")

        fun playlist(ctx: Context, id: String) = Intent(ctx, CollectionActivity::class.java)
            .putExtra(X_KIND, KIND_PLAYLIST).putExtra(X_ID_S, id)

        fun list(ctx: Context, which: String) = Intent(ctx, CollectionActivity::class.java)
            .putExtra(X_KIND, KIND_LIST).putExtra(X_ID_S, which)

        fun album(ctx: Context, a: Album) = Intent(ctx, CollectionActivity::class.java)
            .putExtra(X_KIND, KIND_ALBUM).putExtra(X_ID, a.id ?: 0L).putExtra(X_TITLE, a.title)
            .putExtra(X_ARTIST, a.artist).putExtra(X_IMAGE, a.cover)

        fun artist(ctx: Context, id: Long, name: String, picture: String?) = Intent(ctx, CollectionActivity::class.java)
            .putExtra(X_KIND, KIND_ARTIST).putExtra(X_ID, id).putExtra(X_TITLE, name).putExtra(X_IMAGE, picture)

        fun artistByName(ctx: Context, name: String) = Intent(ctx, CollectionActivity::class.java)
            .putExtra(X_KIND, KIND_ARTIST).putExtra(X_TITLE, name)

        /** Регистронезависимое сопоставление имени исполнителя (включая фиты и коллаборации). */
        internal fun matchesArtistName(trackArtist: String, artistName: String): Boolean {
            val needle = artistName.trim().lowercase()
            if (needle.isEmpty()) return false
            val raw = trackArtist.trim().lowercase()
            if (raw == needle) return true
            return raw.split(ARTIST_SPLIT_REGEX).any { it.trim() == needle }
        }

        /** Мгновенно собирает локальные треки исполнителя (любимые + скачанные + история) без дублей. */
        internal fun gatherLocalArtistTracks(
            artistName: String,
            favorites: List<Track>,
            downloaded: List<Track>,
            historyTracks: List<Track>,
        ): List<Track> {
            if (artistName.isBlank()) return emptyList()
            val seen = HashSet<String>()
            val out = ArrayList<Track>()
            fun accept(list: List<Track>) {
                for (t in list) {
                    if (!matchesArtistName(t.artist, artistName)) continue
                    val key = "${t.title.trim().lowercase()}|${t.artist.trim().lowercase()}"
                    if (seen.add(key)) out += t
                }
            }
            accept(favorites)
            accept(downloaded)
            accept(historyTracks)
            return out
        }

        /** Проверяет, является ли URL пустой заглушкой аватара Deezer (/artist//). */
        internal fun isBlankArtistAvatar(url: String?): Boolean {
            val u = url?.trim() ?: return true
            if (u.isEmpty()) return true
            if (u.contains("/artist//", ignoreCase = true)) return true
            if (u.contains("/images/artist/0", ignoreCase = true)) return true
            return false
        }

        /** Фильтрует похожих исполнителей: убирает самого артиста, дубли и пустые заглушки Deezer. */
        internal fun filterSimilarArtists(related: List<Artist>, selfId: Long, selfName: String): List<Artist> {
            val seen = HashSet<Long>()
            return related.filter { a ->
                a.id != selfId &&
                    !a.name.equals(selfName, ignoreCase = true) &&
                    !isBlankArtistAvatar(a.picture) &&
                    seen.add(a.id)
            }
        }

        /** Собирает сбалансированную очередь радио по артисту: чередует треки артиста с радио и похожими исполнителями. */
        internal fun buildArtistRadioQueue(
            artistTop: List<Track>,
            radioTracks: List<Track>,
            relatedTracks: List<Track>,
            limit: Int = 35,
        ): List<Track> {
            val seen = HashSet<String>()
            fun keyOf(t: Track) = "${t.title.trim().lowercase()}|${t.artist.trim().lowercase()}"

            val own = artistTop.filter { seen.add(keyOf(it)) }
            val others = (radioTracks + relatedTracks).filter { seen.add(keyOf(it)) }

            val result = ArrayList<Track>(minOf(limit, own.size + others.size))
            var oi = 0
            var ri = 0
            // Сначала 1-2 хита артиста, затем чередование с похожими для ощущения настоящего радио.
            while (result.size < limit && (oi < own.size || ri < others.size)) {
                if (oi < own.size) result += own[oi++]
                if (result.size < limit && ri < others.size) result += others[ri++]
                if (result.size < limit && ri < others.size) result += others[ri++]
            }
            return result
        }
    }
}
