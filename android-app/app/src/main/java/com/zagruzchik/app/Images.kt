package com.zagruzchik.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Обложки по ссылке. Для списков картинка уменьшается до размера миниатюры (раньше 1000×1000
 * раскодировались ради значка 52 dp), кэш в памяти — по объёму.
 * Все размеры одной обложки используют один запрос и одну копию на диске.
 */
object Images {
    private val memory = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 8 / 1024).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = (value.byteCount / 1024).coerceAtLeast(1)
    }
    // Свежие запросы — первыми (при наборе текста старые строки уже не нужны).
    private val pool = ThreadPoolExecutor(4, 4, 30, TimeUnit.SECONDS, object : LinkedBlockingDeque<Runnable>() {
        override fun offer(e: Runnable) = offerFirst(e)
    })
    private val main = Handler(Looper.getMainLooper())

    private fun keyOf(url: String, maxPx: Int) = "$maxPx:$url"
    private val requests = mutableMapOf<String, MutableList<Request>>()
    private val recentFailures = android.util.LruCache<String, Long>(128)
    private data class Request(val maxPx: Int, val wanted: () -> Boolean, val onReady: (Bitmap) -> Unit, val onFailure: () -> Unit)

    private fun targetSize(px: Int) = when {
        px <= 128 && px > 0 -> 128
        px <= 256 && px > 0 -> 256
        px <= 512 && px > 0 -> 512
        else -> 1024
    }

    /** Система просит память — отдаём половину кэша обложек, а не ждём убийства процесса. */
    fun trimMemory() { memory.trimToSize(memory.size() / 2) }

    fun cached(url: String?): Bitmap? {
        if (url.isNullOrBlank()) return null
        return listOf(1024, 512, 256, 128).firstNotNullOfOrNull { memory.get(keyOf(url, it)) }
    }

    /** Полноразмерная картинка (обложка в плеере, карточка песни). */
    fun load(url: String?, onReady: (Bitmap) -> Unit) = load(url, 0, { true }, onReady = onReady)

    fun loadCover(url: String, onResult: (Bitmap?) -> Unit) =
        load(url, 512, { true }, onFailure = { onResult(null) }, onReady = { onResult(it) })

    private val artworkLinks by lazy { App.instance.getSharedPreferences("artwork_links", 0) }

    fun trackArtwork(trackKey: String?): String? =
        trackKey?.let { artworkLinks.getString(Http.sha1(it), null) }

    fun rememberArtwork(trackKey: String?, url: String) {
        if (trackKey != null && trackArtwork(trackKey) != url) {
            artworkLinks.edit().putString(Http.sha1(trackKey), url).apply()
        }
    }

    private fun load(
        url: String?,
        maxPx: Int,
        wanted: () -> Boolean,
        onFailure: () -> Unit = {},
        onReady: (Bitmap) -> Unit,
    ) {
        if (url.isNullOrBlank()) return
        val size = targetSize(maxPx)
        val key = keyOf(url, size)
        memory.get(key)?.let { if (wanted()) onReady(it); return }
        val lastFailure = recentFailures.get(url)
        if (lastFailure != null && android.os.SystemClock.elapsedRealtime() - lastFailure < 4_000L) { if (wanted()) onFailure(); return }
        synchronized(requests) {
            requests[url]?.let { it += Request(size, wanted, onReady, onFailure); return }
            requests[url] = mutableListOf(Request(size, wanted, onReady, onFailure))
        }
        pool.execute {
            val bytes = runCatching { imageBytes(url) }.getOrNull()
            val pending = synchronized(requests) { requests.getValue(url).toList().also { requests.getValue(url).clear() } }
            val variants = mutableMapOf<Int, Bitmap?>()
            fun deliver(batch: List<Request>) = batch.forEach { request ->
                val variantKey = keyOf(url, request.maxPx)
                val b = memory.get(variantKey) ?: variants.getOrPut(request.maxPx) {
                    bytes?.let { runCatching { decodeBytes(it, request.maxPx) }.getOrNull() }
                        ?.also { memory.put(variantKey, it) }
                }
                main.post { if (request.wanted()) { if (b != null) request.onReady(b) else request.onFailure() } }
            }
            deliver(pending)
            if (bytes == null || (variants.isNotEmpty() && variants.values.all { it == null })) {
                recentFailures.put(url, android.os.SystemClock.elapsedRealtime())
                if (bytes != null) diskFile(url).delete()
            }
            while (true) {
                val more = synchronized(requests) {
                    val queued = requests.getValue(url)
                    if (queued.isEmpty()) { requests.remove(url); null }
                    else queued.toList().also { queued.clear() }
                } ?: break
                deliver(more)
            }
        }
    }

    private val diskDir by lazy { java.io.File(App.instance.cacheDir, "img").apply { mkdirs() } }
    private val writesSincePrune = java.util.concurrent.atomic.AtomicInteger()
    private val pruneLock = Any()
    private const val DISK_LIMIT = 128L * 1024 * 1024
    private const val MAX_IMAGE_BYTES = 12L * 1024 * 1024

    private fun diskFile(url: String): java.io.File = java.io.File(diskDir, Http.sha1(url))

    private fun pruneDisk() {
        synchronized(pruneLock) {
            val files = diskDir.listFiles()?.filter { it.name.length == 40 } ?: return
            var total = files.sumOf { it.length() }
            if (total <= DISK_LIMIT) return
            for (file in files.sortedBy { it.lastModified() }) {
                if (total <= DISK_LIMIT) break
                val size = file.length()
                if (file.delete()) total -= size
            }
        }
    }

    private fun imageBytes(url: String): ByteArray? {
        val file = diskFile(url)
        if (file.length() in 1..MAX_IMAGE_BYTES) {
            val bytes = runCatching { file.readBytes() }.getOrNull()
            if (bytes != null && bytes.isNotEmpty()) {
                val now = System.currentTimeMillis()
                if (now - file.lastModified() > 60_000L) file.setLastModified(now)
                return bytes
            }
        }
        val bytes = Http.bytes(url, timeoutMs = 8000, maxBytes = MAX_IMAGE_BYTES)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        runCatching {
            val tmp = java.io.File(diskDir, "${file.name}.tmp.${Thread.currentThread().id}")
            try {
                tmp.writeBytes(bytes)
                if (tmp.renameTo(file) && writesSincePrune.incrementAndGet() % 4 == 1) pruneDisk()
            } finally {
                tmp.delete()
            }
        }
        return bytes
    }

    fun loadArtwork(bytes: ByteArray, maxPx: Int, onReady: (Bitmap?) -> Unit) {
        val size = targetSize(maxPx)
        val key = "art:$size:${bytes.size}:${bytes.contentHashCode()}"
        memory.get(key)?.let { onReady(it); return }
        pool.execute {
            val bitmap = memory.get(key) ?: runCatching { decodeBytes(bytes, size) }.getOrNull()
                ?.also { memory.put(key, it) }
            main.post { onReady(bitmap) }
        }
    }

    /** Извлекает встроенную обложку (ID3/MP4/FLAC) из локального файла с кэшем в памяти. */
    fun loadLocalEmbeddedCover(ctx: android.content.Context, uriString: String, maxPx: Int, onReady: (Bitmap?) -> Unit) {
        if (uriString.isBlank()) { onReady(null); return }
        val size = targetSize(maxPx)
        val key = "local:$size:$uriString"
        memory.get(key)?.let { onReady(it); return }
        val appCtx = ctx.applicationContext
        pool.execute {
            val bitmap = memory.get(key) ?: runCatching {
                val retriever = android.media.MediaMetadataRetriever()
                try {
                    val uri = android.net.Uri.parse(uriString)
                    if (uri.scheme == "file" || uri.scheme.isNullOrEmpty()) {
                        retriever.setDataSource(uri.path ?: uriString)
                    } else {
                        retriever.setDataSource(appCtx, uri)
                    }
                    val bytes = retriever.embeddedPicture ?: return@runCatching null
                    decodeBytes(bytes, size)
                } finally {
                    runCatching { retriever.release() }
                }
            }.getOrNull()?.also { memory.put(key, it) }
            main.post { onReady(bitmap) }
        }
    }

    private fun decodeBytes(bytes: ByteArray, maxPx: Int): Bitmap? {
        if (bytes.isEmpty()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxPx * 2) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
            inSampleSize = sample
            if (maxPx <= 256) inPreferredConfig = Bitmap.Config.RGB_565
        })
    }

    private val coverPool = java.util.concurrent.Executors.newFixedThreadPool(2)
    private val coverMisses = android.util.LruCache<String, Long>(256)
    private val coverPending = HashMap<String, MutableList<(String?) -> Unit>>()

    /**
     * Донор обложек: нормальная обложка для любого трека, даже если у источника
     * звука её нет или она с логотипом сайта (LightAudio). Не зависит от источника
     * аудио, работает асинхронно (resolveCover), старт трека не тормозит:
     * пока донор ищет, на экране плейсхолдер или каталожная картинка.
     * Каскад по качеству и доступности без VPN:
     * запомненная ссылка (кэш) → Deezer cover_xl → iTunes 600×600 →
     * Яндекс Музыка (русские треки, без VPN) → MusicBrainz/Cover Art Archive.
     * Найденное кэшируется в artworkLinks, сеть повторно не дёргаем.
     */
    internal fun artworkKey(t:Track):String {
        val isrc=t.isrc?.uppercase()?.replace("-","")?.takeIf { it.matches(Regex("[A-Z]{2}[A-Z0-9]{3}[0-9]{7}")) }
        return "art14:"+(isrc ?: Match.streamKey(t)+"|"+t.explicit)
    }

    /** Единый поиск кэшированной обложки трека по всем ключам (hd:artworkKey, hd:Library.key, Library.key). */
    fun cachedArtworkUrl(t: Track): String? {
        val libKey = Library.key(t)
        val artKey = artworkKey(t)
        return listOf(
            trackArtwork("hd:$artKey"),
            trackArtwork("hd:$libKey"),
            trackArtwork(libKey),
        ).firstOrNull { !it.isNullOrBlank() && !isLogoCover(it) }
    }

    /** Сохраняет найденную обложку сразу под всеми рабочими ключами кэша. */
    fun rememberTrackArtwork(t: Track, url: String) {
        if (url.isBlank() || isLogoCover(url)) return
        val libKey = Library.key(t)
        val artKey = artworkKey(t)
        rememberArtwork("hd:$artKey", url)
        rememberArtwork("hd:$libKey", url)
        rememberArtwork(libKey, url)
    }

    internal fun coverMatchScore(t: Track, candTitle: String, candArtist: String, candDurSec: Int): Int? =
        CoverHelpers.coverMatchScore(t, candTitle, candArtist, candDurSec)

    internal fun parseYandexCoverUri(trackJson: org.json.JSONObject): String? =
        CoverHelpers.parseYandexCoverUri(trackJson)

    private fun hasCyrillic(text: String): Boolean = text.any { it in '\u0400'..'\u04FF' }

    fun resolveCoverSync(t: Track): String? {
        if (t.title.isBlank()) return null
        val key = artworkKey(t)
        cachedArtworkUrl(t)?.let { return it }
        val missedAt = coverMisses.get(key)
        if (missedAt != null && android.os.SystemClock.elapsedRealtime() - missedAt < 10 * 60_000L) return null
        val q = listOf(t.artist, Match.base(t.title).ifEmpty { t.title }).filter { it.isNotBlank() }.joinToString(" ").trim()
        if (q.isEmpty()) return null
        // Для кириллицы сразу идём в iTunes RU и Яндекс Музыку (быстрее и полнее Deezer).
        val found = if (hasCyrillic(q)) {
            findItunesCover(t, q) ?: findYandexCover(t, q) ?: findDeezerCover(t, q)
        } else {
            findDeezerCover(t, q) ?: findItunesCover(t, q) ?: findYandexCover(t, q)
        } ?: ArchiveArtwork.find(t) ?: ArchiveArtwork.findBySearch(t)
        if (!found.isNullOrBlank()) {
            rememberTrackArtwork(t, found)
            return found
        }
        coverMisses.put(key, android.os.SystemClock.elapsedRealtime())
        return null
    }

    private fun findDeezerCover(t: Track, query: String): String? = runCatching {
        val arr = org.json.JSONObject(Http.get("https://api.deezer.com/search?limit=5&q=${Http.enc(query)}", timeoutMs = 4500)).optJSONArray("data")
            ?: return@runCatching null
        var bestUrl: String? = null
        var bestScore = Int.MIN_VALUE
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val title = o.optString("title")
            val artist = o.optJSONObject("artist")?.optString("name").orEmpty()
            if (!TrackMatcher.sameVersion(t.title,title)) continue
            val sc = coverMatchScore(t, title, artist, o.optInt("duration")) ?: continue
            val alb = o.optJSONObject("album")
            val u = alb?.optString("cover_xl")?.ifBlank { null }
                ?: alb?.optString("cover_big")?.ifBlank { null }
                ?: alb?.optString("cover_medium")?.ifBlank { null }
                ?: continue
            if (sc > bestScore) { bestScore = sc; bestUrl = u }
        }
        bestUrl
    }.getOrNull()

    private fun findItunesCover(t: Track, query: String): String? = runCatching {
        val arr = org.json.JSONObject(Http.get("https://itunes.apple.com/search?media=music&entity=song&limit=5&country=RU&term=${Http.enc(query)}", timeoutMs = 4500))
            .optJSONArray("results") ?: return@runCatching null
        var bestUrl: String? = null
        var bestScore = Int.MIN_VALUE
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val title = o.optString("trackName")
            val artist = o.optString("artistName")
            if (!TrackMatcher.sameVersion(t.title,title)) continue
            val sc = coverMatchScore(t, title, artist, (o.optLong("trackTimeMillis") / 1000L).toInt()) ?: continue
            val raw = o.optString("artworkUrl100")
            if (raw.isBlank()) continue
            val hd = raw.replace("100x100bb", "600x600bb")
            if (sc > bestScore) { bestScore = sc; bestUrl = hd }
        }
        bestUrl
    }.getOrNull()

    /** Яндекс Музыка: обложки русских треков, которых нет в Deezer/iTunes. Работает без VPN. */
    private fun findYandexCover(t: Track, query: String): String? = runCatching {
        val arr = org.json.JSONObject(Http.get(
            "https://api.music.yandex.net/search?type=track&page=0&text=${Http.enc(query)}", timeoutMs = 4500))
            .optJSONObject("result")?.optJSONObject("tracks")?.optJSONArray("results")
            ?: return@runCatching null
        var bestUrl: String? = null
        var bestScore = Int.MIN_VALUE
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val title = o.optString("title")
            val artist = o.optJSONArray("artists")?.optJSONObject(0)?.optString("name").orEmpty()
            if (!TrackMatcher.sameVersion(t.title, title)) continue
            val sc = coverMatchScore(t, title, artist, (o.optLong("durationMs") / 1000L).toInt()) ?: continue
            val u = parseYandexCoverUri(o) ?: continue
            if (sc > bestScore) { bestScore = sc; bestUrl = u }
        }
        bestUrl
    }.getOrNull()

    fun resolveCover(t: Track, onFound: (String?) -> Unit) {
        if (t.title.isBlank()) { onFound(null); return }
        val key = artworkKey(t)
        cachedArtworkUrl(t)?.let { onFound(it); return }
        val missedAt = coverMisses.get(key)
        if (missedAt != null && android.os.SystemClock.elapsedRealtime() - missedAt < 10 * 60_000L) { onFound(null); return }
        synchronized(coverPending) {
            coverPending[key]?.let { it += onFound; return }
            coverPending[key] = mutableListOf(onFound)
        }
        coverPool.execute {
            val url = runCatching { resolveCoverSync(t) }.getOrNull()
            val callbacks = synchronized(coverPending) { coverPending.remove(key).orEmpty() }
            main.post { callbacks.forEach { it(url) } }
        }
    }

    private fun isBlankDeezerArtist(url: String): Boolean =
        url.contains("/artist//") || url.contains("d41d8cd98f00b204e9800998ecf8427e")

    private fun findItunesArtistArtwork(name: String): String? = runCatching {
        val mainName = Library.mainArtist(name).ifBlank { name }
        val normMain = Match.fold(Match.norm(mainName))
        val arr = org.json.JSONObject(Http.get(
            "https://itunes.apple.com/search?media=music&entity=song&limit=5&country=RU&term=${Http.enc(mainName)}",
            timeoutMs = 4500,
        )).optJSONArray("results") ?: return@runCatching null
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val artist = o.optString("artistName")
            val normCand = Match.fold(Match.norm(Library.mainArtist(artist).ifBlank { artist }))
            if (normMain.isNotEmpty() && (normCand == normMain || normCand.contains(normMain) || normMain.contains(normCand))) {
                val raw = o.optString("artworkUrl100")
                if (raw.isNotBlank()) return@runCatching raw.replace("100x100bb", "600x600bb")
            }
        }
        null
    }.getOrNull()

    /**
     * Подбирает фото или обложку артиста с кэшем `artist_v2:<norm>`:
     * Deezer artist picture -> iTunes RU 600×600 -> fallbackTrack.
     */
    fun resolveArtistPhoto(name: String, fallbackTrack: Track? = null, onFound: (String?) -> Unit) {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) { onFound(null); return }
        val key = "artist_v2:" + Match.norm(cleanName).ifEmpty { cleanName.lowercase() }
        trackArtwork(key)?.takeIf { it.isNotBlank() && !isBlankDeezerArtist(it) && !isLogoCover(it) }?.let {
            onFound(it); return
        }
        val missedAt = coverMisses.get(key)
        if (missedAt != null && android.os.SystemClock.elapsedRealtime() - missedAt < 10 * 60_000L) {
            onFound(fallbackTrack?.cover?.takeIf { it.isNotBlank() && !isLogoCover(it) })
            return
        }
        synchronized(coverPending) {
            coverPending[key]?.let { it += onFound; return }
            coverPending[key] = mutableListOf(onFound)
        }
        coverPool.execute {
            val url = runCatching {
                Catalog.artistByName(cleanName)?.picture?.takeIf { it.isNotBlank() && !isBlankDeezerArtist(it) }
                    ?: findItunesArtistArtwork(cleanName)
                    ?: fallbackTrack?.let { it.cover?.takeIf { u -> u.isNotBlank() && !isLogoCover(u) } ?: resolveCoverSync(it) }
            }.getOrNull()
            if (!url.isNullOrBlank()) {
                rememberArtwork(key, url)
            } else {
                coverMisses.put(key, android.os.SystemClock.elapsedRealtime())
            }
            val callbacks = synchronized(coverPending) { coverPending.remove(key).orEmpty() }
            main.post { callbacks.forEach { it(url) } }
        }
    }

    /**
     * Рисует живую обложку/мозаику 2×2 в контейнере [host]:
     * 0 треков -> радиальный акцент + иконка, 1..3 -> полная обложка трека, 4+ -> 2×2 коллаж с зазором 1dp.
     */
    fun intoMosaic(
        host: android.widget.FrameLayout,
        tracks: List<Track>,
        sizeDp: Int,
        cornerDp: Int,
        fallbackIcon: Int,
        accentColor: Int,
    ) {
        val ctx = host.context
        host.removeAllViews()
        host.clipToOutline = true
        val radiusPx = ctx.dp(cornerDp).toFloat()
        host.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(v: android.view.View, o: android.graphics.Outline) {
                o.setRoundRect(0, 0, v.width, v.height, radiusPx)
            }
        }
        val unique = tracks.distinctBy { Library.key(it) }.take(4)
        if (unique.isEmpty()) {
            val sz = ctx.dp(sizeDp).coerceAtLeast(1)
            host.background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                cornerRadius = radiusPx
                gradientType = android.graphics.drawable.GradientDrawable.RADIAL_GRADIENT
                gradientRadius = sz * 0.72f
                colors = intArrayOf(
                    androidx.core.graphics.ColorUtils.setAlphaComponent(accentColor, 0x88),
                    androidx.core.graphics.ColorUtils.setAlphaComponent(accentColor, 0x2A),
                    0xFF141122.toInt(),
                )
            }
            val iconPx = ctx.dp((sizeDp * 0.44f).toInt().coerceAtLeast(16))
            host.addView(
                ImageView(ctx).apply {
                    setImageResource(fallbackIcon)
                    setColorFilter(android.graphics.Color.WHITE)
                    importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                android.widget.FrameLayout.LayoutParams(iconPx, iconPx, android.view.Gravity.CENTER),
            )
            return
        }
        host.background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = radiusPx
            setColor(0xFF141122.toInt())
        }
        if (unique.size < 4) {
            val iv = ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            host.addView(iv, android.widget.FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            ))
            intoTrack(iv, unique[0], R.drawable.ph_cover)
            return
        }
        val gap = ctx.dp(1)
        val col = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.VERTICAL
        }
        for (r in 0..1) {
            val row = android.widget.LinearLayout(ctx).apply {
                orientation = android.widget.LinearLayout.HORIZONTAL
            }
            for (c in 0..1) {
                val t = unique[r * 2 + c]
                val iv = ImageView(ctx).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                row.addView(iv, android.widget.LinearLayout.LayoutParams(
                    0,
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    1f,
                ).apply {
                    if (c == 1) marginStart = gap
                })
                intoTrack(iv, t, R.drawable.ph_cover)
            }
            col.addView(row, android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            ).apply {
                if (r == 1) topMargin = gap
            })
        }
        host.addView(col, android.widget.FrameLayout.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
        ))
    }

    /** В список: картинка размером с вид; подставляется, только если строку не переиспользовали под другую песню. */
    fun into(view: ImageView, url: String?, placeholder: Int, onFailure: () -> Unit = {}, onReady: (Bitmap) -> Unit = {}) {
        view.animate().cancel()
        view.alpha = 1f
        view.tag = url
        val lp = view.layoutParams
        val maxPx = maxOf(lp?.width ?: 0, lp?.height ?: 0).takeIf { it > 0 } ?: 0
        val key = url?.let { keyOf(it, targetSize(maxPx)) }
        val c = key?.let { memory.get(it) }
        if (c != null) { view.setImageBitmap(c); onReady(c); return }
        val previousSize = cached(url)
        if (previousSize != null) view.setImageBitmap(previousSize) else view.setImageResource(placeholder)
        if (url.isNullOrEmpty()) { onFailure(); return }
        load(url, maxPx, wanted = { view.tag == url }, onFailure = { if (view.tag == url) onFailure() }) {
            if (view.tag == url) {
                if (previousSize == null) view.alpha = 0.4f
                view.setImageBitmap(it)
                onReady(it)
                view.animate().alpha(1f).setDuration(Ui.FAST).setInterpolator(Ui.curve()).start()
            }
        }
    }

    /** Источники, чья обложка с логотипом сайта: такую не показываем, достаёт донор. */
    internal fun isLogoCover(url: String?): Boolean {
        val u = url?.lowercase() ?: return false
        return "lightaudio" in u || "ligaudio" in u
    }

    /** Обложка трека: сперва кэш/источник, затем встроенная картинка локального файла, затем донор. */
    fun intoTrack(view: ImageView, t: Track, placeholder: Int, localUri: String? = null, onReady: (Bitmap) -> Unit = {}) {
        val artKey = Library.key(t)
        val hd = cachedArtworkUrl(t)
        val original = t.cover?.takeIf { it.isNotBlank() && !isLogoCover(it) }
            ?: trackArtwork(artKey)?.takeUnless { isLogoCover(it) }
        val initial = hd ?: original
        fun fallback() {
            val marker = "resolve:$artKey"
            view.tag = marker
            resolveCover(t) { found ->
                if (view.tag != marker || found.isNullOrBlank()) return@resolveCover
                into(view, found, placeholder, onReady = onReady)
            }
        }
        if (initial.isNullOrBlank()) {
            view.setImageResource(placeholder)
            val effLocal = localUri ?: runCatching { Library.localFor(t)?.uri }.getOrNull()
            if (!effLocal.isNullOrBlank()) {
                val lp = view.layoutParams
                val maxPx = maxOf(lp?.width ?: 0, lp?.height ?: 0).takeIf { it > 0 } ?: 256
                val marker = "local:$artKey"
                view.tag = marker
                loadLocalEmbeddedCover(view.context, effLocal, maxPx) { bmp ->
                    if (view.tag != marker) return@loadLocalEmbeddedCover
                    if (bmp != null) {
                        view.setImageBitmap(bmp)
                        onReady(bmp)
                    } else {
                        fallback()
                    }
                }
            } else {
                fallback()
            }
            return
        }
        into(view, initial, placeholder, onFailure = {
            if (hd == null) fallback() else {
                artworkLinks.edit().remove(Http.sha1("hd:$artKey")).remove(Http.sha1("hd:${artworkKey(t)}")).apply()
                if (original != null && original != hd) into(view, original, placeholder, onFailure = { fallback() }, onReady = onReady) else fallback()
            }
        }) { bmp ->
            rememberTrackArtwork(t, initial)
            onReady(bmp)
        }
    }

    fun palette(b: Bitmap): List<Pair<Int, Float>> {
        val n = 48 // build 259: тонкая надпись-акцент не растворяется при даунскейле
        val small = runCatching { Bitmap.createScaledBitmap(b, n, n, true) }.getOrNull() ?: return emptyList()
        val px = IntArray(n * n)
        try { small.getPixels(px, 0, n, 0, 0, n, n) } finally { if (small !== b) small.recycle() }
        return extractCoverPalette(px)
    }

    // Кэш палитры по идентичности Bitmap: не пересканируем обложку повторно на UI-потоке.
    private val paletteCache = java.util.WeakHashMap<Bitmap, IntArray>()

    internal fun cachedAuroraPalette(b: Bitmap): IntArray? = synchronized(paletteCache) { paletteCache[b] }

    /** Цвета авроры в порядке доли на обложке. Монохром сохраняет нейтральный тон. */
    fun auroraPalette(b: Bitmap): IntArray {
        synchronized(paletteCache) { paletteCache[b] }?.let { return it }
        // Build 257: до шести цветов обложки. Цветов мало — добиваем
        // сероватым и фирменным фиолетовым, а не дублем первого (Danil:
        // чёрный+красный+белый прожектор давал только красные лучи).
        val colors = palette(b).map { it.first }
        val first = colors.firstOrNull() ?: run {
            val small = Bitmap.createScaledBitmap(b, 1, 1, true)
            val pixel = small.getPixel(0, 0)
            if (small !== b) small.recycle()
            val gray = (android.graphics.Color.red(pixel) * 30 +
                android.graphics.Color.green(pixel) * 59 +
                android.graphics.Color.blue(pixel) * 11) / 100
            android.graphics.Color.rgb(gray, gray, gray)
        }
        // Самый насыщенный цвет (даже малый акцент-надпись или галстук) — в первый слот, самый сильный луч.
        fun chroma(c: Int): Int { val r=(c ushr 16) and 0xFF; val g=(c ushr 8) and 0xFF; val b=c and 0xFF; return maxOf(r,g,b)-minOf(r,g,b) }
        val ordered = colors.sortedByDescending { if (chroma(it) >= 62) chroma(it) else -1 }
        val accent = ordered.firstOrNull()?.takeIf { chroma(it) >= 62 }
        fun mixGray(c: Int, k: Float): Int {
            val r = (c ushr 16) and 0xFF; val g = (c ushr 8) and 0xFF; val b = c and 0xFF
            val gray = (r * 30 + g * 59 + b * 11) / 100
            val mr = (r + (gray - r) * k).toInt().coerceIn(0, 255)
            val mg = (g + (gray - g) * k).toInt().coerceIn(0, 255)
            val mb = (b + (gray - b) * k).toInt().coerceIn(0, 255)
            return (0xFF shl 24) or (mr shl 16) or (mg shl 8) or mb
        }
        // При акценте филлеры — его приглушённые варианты, а не фирменный
        // фиолетовый, который топил акцент на нейтральной обложке.
        val fallbacks = if (accent != null) intArrayOf(0xFF9B97AC.toInt(), mixGray(accent,0.55f), mixGray(accent,0.3f), 0xFF6B7280.toInt(), mixGray(accent,0.7f))
            else intArrayOf(0xFF9B97AC.toInt(), Ui.VIOLET, 0xFFC4B5FD.toInt(), 0xFF6B7280.toInt(), Ui.VIOLET)
        return IntArray(6) { i -> ordered.getOrElse(i) { if (i == 0) first else fallbacks[i - 1] } }.also { result ->
            synchronized(paletteCache) { paletteCache[b] = result }
        }
    }

    /** Основной цвет картинки (по площади, без грязного смешивания противоположных цветов) — для фона плеера. */
    fun dominant(b: Bitmap): Int {
        palette(b).firstOrNull()?.first?.let { return it }
        val s = Bitmap.createScaledBitmap(b, 1, 1, true)
        return s.getPixel(0, 0).also { if (s !== b) s.recycle() }
    }

    /**
     * Основной акцент обложки: самый весомый по площади цветной оттенок,
     * достаточно светлый, чтобы быть видным на тёмном фоне. У серой/чёрно-белой обложки — светло-серый.
     */
    fun accent(b: Bitmap): Int {
        val primary = palette(b).firstOrNull()?.first ?: return 0xFFD8D8DE.toInt()
        return accentColor(primary)
    }

    fun accentColor(primary: Int): Int {
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(primary, hsv)
        hsv[1] = (hsv[1] * 1.08f).coerceIn(0f, 1f)
        hsv[2] = hsv[2].coerceIn(0.76f, 1f)
        return android.graphics.Color.HSVToColor(hsv)
    }
}

/**
 * Пропорциональная палитра обложки: до 6 основных оттенков с их долей площади (сумма = 1f).
 * Вес пикселя почти линейный по площади (не chroma²), чтобы 70% изумрудного зелёного
 * всегда доминировали над 30% яркого оранжевого, но второй цвет сохранялся пропорционально.
 */
internal fun extractCoverPalette(px: IntArray): List<Pair<Int, Float>> {
    if (px.isEmpty()) return emptyList()
    val bins = 12
    val w = FloatArray(bins)
    val rSum = FloatArray(bins)
    val gSum = FloatArray(bins)
    val bSum = FloatArray(bins)
    var totalW = 0f
    var colorfulCount = 0
    var vividCount = 0
    var neutralW = 0f; var neutralR = 0f; var neutralG = 0f; var neutralB = 0f
    for (p in px) {
        val cr = (p ushr 16) and 0xFF
        val cg = (p ushr 8) and 0xFF
        val cb = p and 0xFF
        val mx = maxOf(cr, cg, cb)
        val mn = minOf(cr, cg, cb)
        val chroma = mx - mn
        if (chroma < 30 || mx < 28) {
            // Белый/серый свет на обложке — тоже цвет луча (прожектор Danil),
            // а не мусор: копим нейтральный кластер отдельно.
            if (mx >= 120 && chroma < 40) { neutralW += 1f; neutralR += cr; neutralG += cg; neutralB += cb }
            continue
        }
        colorfulCount++
        if (chroma >= 62) vividCount++
        val hue = coverHueDegrees(cr, cg, cb, mx, chroma)
        val idx = ((hue / 30f).toInt() % bins + bins) % bins
        // Линейная площадь + мягкий бонус за насыщенность (макс ×1.45, а не ×6 как при chroma²).
        val weight = 1f + 0.45f * (chroma / 255f)
        w[idx] += weight
        rSum[idx] += cr * weight
        gSum[idx] += cg * weight
        bSum[idx] += cb * weight
        totalW += weight
    }
    // На ч/б обложке отсеиваем мелкий шум/кожу (<3%), но яркий малый акцент (chroma>=62, >=0.25%) сохраняем.
    if (totalW <= 0f || (colorfulCount < px.size * 0.03f && vividCount < maxOf(2f, px.size * 0.0025f))) return emptyList()

    val used = BooleanArray(bins)
    val clusters = mutableListOf<Pair<Int, Float>>()
    repeat(6) {
        var best = -1
        var bestW = 0f
        for (i in 0 until bins) {
            if (!used[i] && w[i] > bestW) { bestW = w[i]; best = i }
        }
        if (best < 0 || bestW / totalW < 0.008f) return@repeat // сохраняем малый выразительный акцент
        var cw = 0f; var cr = 0f; var cg = 0f; var cb = 0f
        for (d in -1..1) {
            val j = (best + d + bins) % bins
            if (!used[j] && w[j] > 0f) {
                used[j] = true
                cw += w[j]; cr += rSum[j]; cg += gSum[j]; cb += bSum[j]
            }
        }
        if (cw > 0f) {
            val rgb = (0xFF shl 24) or
                (((cr / cw).toInt().coerceIn(0, 255)) shl 16) or
                (((cg / cw).toInt().coerceIn(0, 255)) shl 8) or
                ((cb / cw).toInt().coerceIn(0, 255))
            clusters += rgb to cw
        }
    }
    if (neutralW > px.size * 0.03f) {
        val rgb = (0xFF shl 24) or (((neutralR / neutralW).toInt().coerceIn(0, 255)) shl 16) or
            (((neutralG / neutralW).toInt().coerceIn(0, 255)) shl 8) or ((neutralB / neutralW).toInt().coerceIn(0, 255))
        // Нейтральный — вторым: красный луч + белый луч, как на обложке.
        clusters.add(minOf(1, clusters.size), rgb to neutralW)
    }
    if (clusters.isEmpty()) return emptyList()
    val sum = clusters.sumOf { it.second.toDouble() }.toFloat().coerceAtLeast(1f)
    return clusters.map { (c, cw) -> c to (cw / sum) }
}

private fun coverHueDegrees(r: Int, g: Int, b: Int, mx: Int, chroma: Int): Float {
    if (chroma <= 0) return 0f
    val h = when (mx) {
        r -> ((g - b).toFloat() / chroma) % 6f
        g -> (b - r).toFloat() / chroma + 2f
        else -> (r - g).toFloat() / chroma + 4f
    } * 60f
    return if (h < 0f) h + 360f else h
}

/** Чистые JVM-хелперы обложек (без обращения к `Looper.getMainLooper()` в `object Images`). */
internal object CoverHelpers {
    private val MAIN_ARTIST_SPLIT = Regex("""\s*(,|&| feat\.? | ft\.? | x | и )\s*""", RegexOption.IGNORE_CASE)

    private fun mainArtist(a: String): String = a.split(MAIN_ARTIST_SPLIT).firstOrNull()?.trim().orEmpty()

    /**
     * Мягкий скоринг кандидата ТОЛЬКО для подбора обложки (не влияет на строгий аудио-поиск):
     * сперва строгий Match.score, а при несовпадении длительности/фитов допускаем совпавшее
     * базовое название + ту же версию + совпавшего главного артиста.
     */
    fun coverMatchScore(t: Track, candTitle: String, candArtist: String, candDurSec: Int): Int? {
        if (!TrackMatcher.sameVersion(t.title, candTitle)) return null
        Match.score(t, candTitle, candArtist, candDurSec)?.let { return it }
        val tBase = Match.fold(Match.base(t.title))
        val cBase = Match.fold(Match.base(candTitle))
        if (tBase.isEmpty() || tBase != cBase) return null
        if (t.artist.isBlank()) return 1
        val tMain = Match.fold(Match.norm(mainArtist(t.artist)))
        val cMain = Match.fold(Match.norm(mainArtist(candArtist)))
        if (tMain.isEmpty() || cMain.isEmpty()) return null
        return if (tMain == cMain || cMain.contains(tMain) || tMain.contains(cMain)) 1 else null
    }

    /** Чистый парсер URL обложки из JSON-объекта трека Яндекс Музыки (учитывает albums как JSONArray). */
    fun parseYandexCoverUri(trackJson: org.json.JSONObject): String? {
        val raw = trackJson.optString("coverUri").ifBlank { null }
            ?: trackJson.optJSONArray("albums")?.optJSONObject(0)?.optString("coverUri")?.ifBlank { null }
            ?: return null
        val clean = raw.removePrefix("https://").removePrefix("http://")
        return "https://" + clean.replace("%%", "600x600")
    }
}
