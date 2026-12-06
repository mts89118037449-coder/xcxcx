package com.zagruzchik.app

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.isVisible
import com.google.android.material.button.MaterialButton
import kotlin.concurrent.thread

/** Страница исполнителя (Artist 2.0: популярное, альбомы, похожие, радио по артисту) или альбома/плейлиста. */
class CollectionActivity : AppCompatActivity() {

    private lateinit var content: LinearLayout
    private var tracks: List<Track> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            runCatching { overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, android.R.anim.fade_in, android.R.anim.fade_out) }
        } else {
            @Suppress("DEPRECATION") runCatching { overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out) }
        }
        VisiblePrefetch.install(this)
        setContentView(R.layout.activity_collection)
        content = findViewById(R.id.colContent)
        val backBtn = findViewById<View>(R.id.colBack)
        val baseTop = (backBtn.layoutParams as? android.view.ViewGroup.MarginLayoutParams)?.topMargin ?: 0
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(backBtn) { v, insets ->
            val topInset = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.statusBars()).top
            (v.layoutParams as? android.view.ViewGroup.MarginLayoutParams)?.let { lp ->
                lp.topMargin = baseTop + topInset
                v.layoutParams = lp
            }
            insets
        }
        backBtn.setOnClickListener { finish() }
        findViewById<View>(R.id.colPlay).setOnClickListener { playAll(shuffle = false) }
        findViewById<View>(R.id.colShuffle).setOnClickListener { playAll(shuffle = true) }

        val i = intent
        val title = i.getStringExtra(X_TITLE).orEmpty()
        findViewById<TextView>(R.id.colTitle).text = title
        setHeadCover(i.getStringExtra(X_IMAGE))
        when (i.getStringExtra(X_KIND)) {
            KIND_LIST -> { AuraSkeleton.fill(content, 6); loadList(i.getStringExtra(X_ID_S).orEmpty()) }
            KIND_PLAYLIST -> loadPlaylist(i.getStringExtra(X_ID_S).orEmpty())
            KIND_ALBUM -> {
                AuraSkeleton.fill(content, 6)
                loadAlbum(Album(i.getLongExtra(X_ID, 0).takeIf { it > 0 }, title, i.getStringExtra(X_ARTIST).orEmpty(), i.getStringExtra(X_IMAGE)))
            }
            else -> {
                // Исполнитель — фото на всю ширину, имя поверх.
                findViewById<View>(R.id.colHero).isVisible = true
                findViewById<View>(R.id.colHead).isVisible = false
                findViewById<TextView>(R.id.colHeroName).text = title
                i.getStringExtra(X_IMAGE)?.takeIf { !isBlankArtistAvatar(it) }?.let { url ->
                    Images.load(url) { findViewById<android.widget.ImageView>(R.id.colHeroImage).setImageBitmap(it) }
                }
                AuraSkeleton.fill(content, 6)
                loadArtist(i.getLongExtra(X_ID, 0).takeIf { it > 0 }, title)
            }
        }
    }

    override fun finish() {
        super.finish()
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            runCatching { overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, android.R.anim.fade_in, android.R.anim.fade_out) }
        } else {
            @Suppress("DEPRECATION") runCatching { overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out) }
        }
    }

    private fun setHeadCover(url: String?) {
        Images.into(findViewById(R.id.colImage), url, R.drawable.ph_cover)
        val blur = findViewById<android.widget.ImageView>(R.id.colHeadBlur)
        Images.into(blur, url, R.drawable.ph_cover)
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            blur.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(48f, 48f, android.graphics.Shader.TileMode.CLAMP))
        }
    }

    private fun loadAlbum(a: Album) {
        findViewById<TextView>(R.id.colSub).text = a.artist
        thread {
            val r = runCatching { Catalog.album(a) }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                findViewById<View>(R.id.colProgress).isVisible = false
                r.onFailure { return@runOnUiThread error(it) }
                content.removeAllViews()
                val (full, list) = r.getOrThrow()
                findViewById<TextView>(R.id.colTitle).text = full.title + if (full.explicit) "  🅴" else ""
                val total = list.sumOf { it.durationSec }
                findViewById<TextView>(R.id.colSub).apply {
                    text = listOfNotNull(full.artist, full.year, "${list.size} ${plural(list.size, "трек", "трека", "треков")}",
                        if (total > 0) "${total / 60} мин" else null).joinToString(" · ")
                    setOnClickListener { Rows.openArtist(this@CollectionActivity, full.artist) }
                }
                setHeadCover(full.cover)
                // ♥ — альбом в медиатеку (вкладка «Альбомы»).
                findViewById<android.widget.ImageButton>(R.id.colLike).apply {
                    isVisible = true
                    fun paint() = setImageResource(if (Library.isAlbumSaved(full)) R.drawable.ic_favorite else R.drawable.ic_favorite_border)
                    paint()
                    setOnClickListener { snack(if (Library.toggleAlbum(full)) "Альбом — в медиатеке" else "Альбом убран из медиатеки"); paint() }
                }
                tracks = list
                showTracks(list, numbered = true)
                Streams.prefetchMany(list, 6)
            }
        }
    }

    /** Перенесённый плейлист из медиатеки. */
    private fun loadPlaylist(id: String) {
        findViewById<View>(R.id.colProgress).isVisible = false
        val p = Library.playlist(id) ?: return error(UserError("Плейлист удалён"))
        findViewById<TextView>(R.id.colTitle).text = p.name
        findViewById<TextView>(R.id.colSub).text = "${p.tracks.size} песен · из ${p.source}"
        setHeadCover(p.tracks.firstOrNull { it.cover != null }?.cover)
        tracks = p.tracks
        showTracks(p.tracks, numbered = false)
        Streams.prefetchMany(p.tracks, 4)
        // ♥ здесь — удалить плейлист из медиатеки (с подтверждением).
        findViewById<android.widget.ImageButton>(R.id.colLike).apply {
            isVisible = true
            setImageResource(R.drawable.ic_delete_outline)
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
        findViewById<TextView>(R.id.colSub).text = sub
        findViewById<android.widget.ImageView>(R.id.colImage).setImageResource(R.drawable.ic_logo_mark)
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
                findViewById<View>(R.id.colProgress).isVisible = false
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
            findViewById<View>(R.id.colProgress).isVisible = false
            content.removeAllViews()
            tracks = ready
            showTracks(ready, numbered = false)
            Streams.prefetchMany(ready, 6)
            return
        }
        if (Library.favorites.isEmpty()) {
            findViewById<View>(R.id.colProgress).isVisible = false
            error(UserError("Ставьте ♥ песням — здесь появятся новинки ваших исполнителей"))
            return
        }
        findViewById<View>(R.id.colProgress).isVisible = true
        findViewById<TextView>(R.id.colSub).text = "Ищу свежие релизы ваших исполнителей…"
        AuraSkeleton.fill(content, 6)
        newsListener?.let { News.unlisten(it) }
        val listener: () -> Unit = {
            if (!isDestroyed && !News.checking) {
                newsListener?.let { News.unlisten(it) }
                newsListener = null
                val fresh = News.tracks
                if (fresh.isNotEmpty()) {
                    findViewById<View>(R.id.colProgress).isVisible = false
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
                            findViewById<View>(R.id.colProgress).isVisible = false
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
        thread {
            val r = runCatching {
                val artistId = id ?: Catalog.artistByName(name)?.id ?: throw UserError("Исполнитель «$name» не нашёлся в каталоге")
                Catalog.artist(artistId)
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                findViewById<View>(R.id.colProgress).isVisible = false
                r.onFailure { return@runOnUiThread error(it) }
                content.removeAllViews()
                val p = r.getOrThrow()
                findViewById<TextView>(R.id.colHeroName).text = p.artist.name
                findViewById<TextView>(R.id.colHeroSub).text =
                    if (p.artist.fans > 0) "${fans(p.artist.fans)} слушателей" else "Исполнитель"
                p.artist.picture?.takeIf { !isBlankArtistAvatar(it) }?.let { url ->
                    Images.load(url) { findViewById<android.widget.ImageView>(R.id.colHeroImage).setImageBitmap(it) }
                }

                // Artist 2.0: заметная стеклянная пилюля «Радио по артисту» прямо рядом с кнопкой Play.
                setupArtistRadioButton(p)

                // Песни этого исполнителя, которые уже у вас: любимые и скачанные.
                val covers = p.top.associateBy({ Match.base(it.title) }, { it.cover })
                val artistPhoto = p.artist.picture?.takeIf { !isBlankArtistAvatar(it) }
                val mine = (Library.favorites + Library.downloaded().map { it.first })
                    .filter { Library.hasArtist(it, p.artist.name) }
                    .distinctBy { Library.looseKey(it) }
                    .map { t -> if (t.cover == null) t.copy(cover = covers[Match.base(t.title)] ?: artistPhoto) else t }
                if (mine.isNotEmpty()) {
                    section("В вашей медиатеке · ${mine.size}")
                    showFolded(mine, 5)
                }
                tracks = p.top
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
            cornerRadius = dp(24)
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
        val scroll = findViewById<androidx.core.widget.NestedScrollView>(R.id.colScroll)
        scroll.setOnScrollChangeListener { v: androidx.core.widget.NestedScrollView, _: Int, y: Int, _: Int, _: Int ->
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
        content.addView(TextView(this, null, 0, R.style.SectionTitle).apply {
            text = title
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(20); bottomMargin = dp(8); marginStart = dp(4)
            }
        })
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
