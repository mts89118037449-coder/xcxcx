package com.zagruzchik.app

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture

/** Подключение к проигрывателю и запуск треков/видео из списка загрузок. */
object Playback {
    private var future: ListenableFuture<MediaController>? = null

    /** Только для тестов экрана: там нет настоящего сервиса проигрывателя. */
    @androidx.annotation.VisibleForTesting
    internal var enabled = true

    fun controller(ctx: Context, onReady: (MediaController) -> Unit) {
        connect(ctx.applicationContext, true, {}, onReady)
    }

    private fun connect(app: Context, retry: Boolean, unavailable: () -> Unit, onReady: (MediaController) -> Unit) {
        if (!enabled) return
        // The controller and every callback must share the UI looper, even after a cold start.
        if (android.os.Looper.myLooper() !== main.looper) {
            main.post { connect(app, retry, unavailable, onReady) }
            return
        }
        fun failed(error: Exception?) {
            AppLog.add("ОШИБКА подключения Media3: " + (error?.javaClass?.simpleName ?: "нет соединения"))
            if (retry) main.postDelayed({ connect(app, false, unavailable, onReady) }, 200L)
            else unavailable()
        }
        val f = try {
            future ?: MediaController.Builder(app, SessionToken(app, ComponentName(app, PlaybackService::class.java)))
                .buildAsync().also { future = it }
        } catch (error: RuntimeException) {
            failed(error)
            return
        }
        f.addListener({
            val c = try { f.get() } catch (error: Exception) {
                if (future === f) future = null
                failed(error)
                return@addListener
            }
            if (!c.isConnected || future !== f) {
                if (future === f) future = null
                failed(null)
                return@addListener
            }
            hook(app, c)
            onReady(c)
        }, ContextCompat.getMainExecutor(app))
    }

    /** Элемент очереди из скачанного файла. Название и исполнителя берём из имени «Исполнитель — Название.mp3». */
    fun item(f: SavedFile, album: String? = null): MediaItem {
        val name = f.name.substringBeforeLast('.').replace(Regex("""\s*\[[^\]]+]$"""), "")
        val parts = name.split(" — ", limit = 2)
        val meta = MediaMetadata.Builder()
            .setTitle(if (parts.size == 2) parts[1] else name)
            .setArtist(if (parts.size == 2) parts[0] else null)
            .setAlbumTitle(album)
            .setExtras(android.os.Bundle().apply {
                putString(X_LOCAL_URI, f.uri); putString(X_LOCAL_MIME, f.mime); putString(X_LOCAL_NAME, f.name)
                putString(X_SOURCE, "Скачано")
            })
            .build()
        return MediaItem.Builder().setUri(Uri.parse(f.uri)).setMediaId(f.uri)
            .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(Uri.parse(f.uri)).build())
            .setMediaMetadata(meta).build()
    }

    fun isVideo(f: SavedFile) = f.mime.startsWith("video")

    const val EXTRA_AUDIO_URL = "audioUrl"

    // Что известно о текущей песне (в MediaMetadata.extras): откуда играет и что с ней можно сделать.
    const val X_SOURCE = "source"          // «SoundCloud», «Скачано»…
    const val X_SOURCE_URL = "sourceUrl"   // исходная ссылка сервиса (Spotify, Яндекс…)
    const val X_PAGE_URL = "pageUrl"       // страница потока — по ней «Скачать» качает именно то, что звучит
    const val X_LOCAL_URI = "localUri"     // скачанный файл — для «Отправить файл»
    const val X_LOCAL_MIME = "localMime"
    const val X_LOCAL_NAME = "localName"

    /** Состояние «готовлю поток» для экрана плеера: песня уже показана, звук ещё ищется. */
    object Pending {
        var track: Track? = null; private set
        var error: String? = null; private set
        var loading = false; private set
        private val listeners = mutableListOf<() -> Unit>()
        fun listen(l: () -> Unit) { listeners += l }
        fun unlisten(l: () -> Unit) { listeners -= l }
        internal fun set(t: Track?, loading: Boolean, error: String?) {
            this.track = t; this.loading = loading; this.error = error
            listeners.toList().forEach { it() }
        }
    }

    // Ограниченный пул для запуска треков (демон-потоки): быстрый протап не плодит сотни нитей.
    private val worker = java.util.concurrent.Executors.newFixedThreadPool(4) { r ->
        Thread(r, "sa-playback").apply { isDaemon = true }
    }
    private val prefetcher = java.util.concurrent.Executors.newFixedThreadPool(4)
    /** Ссылка → какая это песня (чтобы не узнавать дважды). */
    private val linkTracks = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.Future<Track>>()

    private fun trackOf(url: String, hint: String?): java.util.concurrent.Future<Track> =
        linkTracks.getOrPut(url) { prefetcher.submit<Track> { Music.resolve(url, hint).tracks.first() } }

    /**
     * Начать готовить песню по ссылке заранее — пока человек смотрит на панель «Поделиться».
     * К нажатию «Слушать» поток часто уже готов.
     */
    fun prefetchLink(url: String, hint: String?) {
        prefetcher.execute {
            val t = runCatching { trackOf(url, hint).get() }.getOrNull() ?: return@execute
            Streams.prefetch(t)
            LinkCache.prefetch(t, url)
        }
    }

    /** «Слушать» по ссылке на песню (Spotify, Яндекс, Apple…). У альбома — первый трек. */
    fun playLink(ctx: Context, url: String, hint: String?) {
        PublicTelegram.canonical(url)?.let { page ->
            val channel = page.substringBeforeLast('/').substringAfterLast('/')
            val post = page.substringAfterLast('/')
            playQueue(ctx, listOf(QItem(Track("Пост $post", "@$channel", url = page),
                sourceUrl = page, pageUrl = page)), 0)
            return
        }
        if (Http.isDirectAudio(url)) {
            val uri = Uri.parse(url)
            val title = uri.lastPathSegment?.substringBeforeLast('.')?.takeIf { it.isNotBlank() } ?: "Аудио"
            val source = uri.host.orEmpty()
            playQueue(ctx, listOf(QItem(Track(title, source, url = url), sourceUrl = url,
                directUrl = url, directSource = source)), 0)
            return
        }
        val guess = Music.hintTrack(hint) ?: Track("Узнаю песню…", Describe.of(url))
        Pending.set(guess, loading = true, error = null)
        ctx.startActivity(Intent(ctx, NowPlayingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        val app = ctx.applicationContext
        prefetcher.execute {
            try {
                val t = trackOf(url, hint).get()
                main.post { playTrack(app, t, url, openScreen = false) }
            } catch (e: Exception) {
                linkTracks.remove(url)
                val cause = (e as? java.util.concurrent.ExecutionException)?.cause ?: e
                main.post { Pending.set(guess, loading = false, error = (cause as? UserError)?.message ?: "Не удалось узнать песню") }
            }
        }
    }
    private val main by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }

    const val X_PREVIEW = "preview"
    const val X_EXPLICIT = "explicit"
    const val X_TRACK_DURATION = "track_duration"
    const val X_HEAD = "head"              // играет с сохранённого начала (мгновенный старт)

    /** Песня в очереди: из интернета или уже скачанная (тогда играет мгновенно и без сети). */
    class QItem(
        val track: Track, val local: SavedFile? = null, val sourceUrl: String? = null, val pageUrl: String? = null,
        /** Прямая ссылка на аудиофайл (Internet Archive, Audius) — играет сразу. */
        val directUrl: String? = null, val directSource: String? = null,
    )

    /** Поток для песни: с конкретной страницы (результат SoundCloud/YouTube) или поиском по названию. */
    private fun resolve(q: QItem, force: Boolean = false, preferHighQuality: Boolean = false): StreamInfo = q.directUrl?.let { StreamInfo(it, it, q.directSource ?: "интернета", q.track.cover, q.track.title) } ?: q.pageUrl?.let { page ->
        Streams.page(page, Describe.site(page), q.track.title) ?: throw UserError(
            if (PublicTelegram.canonical(page) != null) "В публичной версии поста Telegram нет доступного аудио."
            else "Источник не отдаёт аудио в этой сети."
        )
    } ?: Streams.resolve(q.track, force, preferHighQuality)

    // A cancelled resolver can remain inside a blocking network call. Keep one
    // spare worker for the new generation, still serializing fills via fillTicket.
    private val queueWorker = java.util.concurrent.Executors.newFixedThreadPool(2)
    private var radioTask: java.util.concurrent.Future<*>? = null
    private var queue: List<QItem> = emptyList()
    @Volatile private var queueGen = 0
    private var retainHistoryGen = -1
    private var activeQueueGen = -1
    private var requestedIndex: Int? = null
    private var skipTarget: Int? = null
    private var skipDispatch: Runnable? = null
    private var previewRefresh: java.util.concurrent.Future<*>? = null
    private var resolvingStart: java.util.concurrent.Future<StreamInfo>? = null
    private var fillTicket = 0L
    private var fillingTrack: java.util.concurrent.Future<*>? = null
    private var preparedNext: Pair<Int, java.util.concurrent.Future<MediaItem?>>? = null
    private var nextToAdd = 0
    private var filling = false
    private var hooked: MediaController? = null
    @Volatile private var auraGen = -1
    @Volatile private var auraSession: AuraSession? = null
    @Volatile private var auraWaveGen = -1
    @Volatile private var auraWaveFailAt = 0L
    @Volatile private var ignoreNextSkip = false
    private var currentGen = -1
    private val auraWavePool = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "aura-wave") }

    /** «Слушать» одну песню. */
    fun playTrack(ctx: Context, t: Track, sourceUrl: String? = null, openScreen: Boolean = true) =
        playQueue(ctx, listOf(QItem(t, Library.localFor(t), sourceUrl)), 0, openScreen)

    /**
     * Играть очередь песен (библиотека, альбом). Первая включается сразу:
     * скачанная — с телефона; из интернета — официальный 30-секундный фрагмент мгновенно,
     * а через пару секунд его сменяет полная версия (SoundCloud → YouTube Music → YouTube).
     * Следующие песни готовятся заранее, пока играет текущая, — переход без пауз.
     */
    fun restoreSaved(ctx: Context, items: List<QItem>, idx: Int, pos: Long) =
        playQueue(ctx, items, idx, openScreen = true, auto = false, resumePosition = pos.coerceAtLeast(0L))

    fun playQueue(ctx: Context, items: List<QItem>, start: Int, openScreen: Boolean = true) = playQueue(ctx, items, start, openScreen, auto = false)

    fun playAura(ctx: Context, items: List<QItem>, session: AuraSession? = null) {
        val active = session ?: AuraSession()
        val balanced = active.rebalance(items) { it.track }
        // Первая песня Ауры обязана заиграть сразу: если среди первых есть трек с готовым
        // источником (файл/кэш/ссылка), ставим его первым, остальные не трогаем.
        val readyIdx = balanced.take(6).indexOfFirst { hasStart(it) || hasLink(it) }
        val ranked = if (readyIdx > 0) listOf(balanced[readyIdx]) + balanced.filterIndexed { i, _ -> i != readyIdx }
            else balanced
        if (ranked.isEmpty()) {
            android.widget.Toast.makeText(ctx,"Нет совпадений. Ослабьте фильтры ауры",android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        current = null
        currentGen = -1
        hooked?.let { c ->
            if (c.shuffleModeEnabled) c.shuffleModeEnabled = false
            if (c.repeatMode != androidx.media3.common.Player.REPEAT_MODE_OFF) c.repeatMode = androidx.media3.common.Player.REPEAT_MODE_OFF
        }
        playQueue(ctx, ranked, 0, openScreen = true, auto = false, retainHistory = true, aura = active)
    }

    private var startIndex = 0
    private var skips = 0 // сколько песен подряд пропустили сами (не нашлись) — чтобы не листать очередь бесконечно
    internal fun shouldRecoverStall(playRequested: Boolean, waitingForFull: Boolean, bufferedAhead: Long): Boolean =
        playRequested && !waitingForFull && bufferedAhead < 1_000L

    /** Up to two automatic recoveries per track in a short window; prevents endless retry loops. */
    private val recoveryAt = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Int>>()

    /** «Ещё раз»: искать ту же песню заново, не теряя очередь. */
    fun retry(ctx: Context) {
        val q = queue.getOrNull(startIndex) ?: return
        Streams.forgetFailure(q.track)
        Streams.blacklist(q.directUrl, q.pageUrl)
        val reset = if (q.pageUrl != null || q.directUrl != null || q.directSource != null) QItem(q.track, q.local, q.sourceUrl) else q
        val items = if (reset !== q) queue.toMutableList().apply { set(startIndex, reset) } else queue
        playQueue(ctx, items, startIndex, openScreen = false, auto = false, retainHistory = retainHistoryGen == queueGen, keepAura = true)
    }

    private var sourceRequest = 0
    private var sourceSwap: SourceSwap? = null
    private var selectedSourceGeneration = -1

    private class SourceSwap(
        val generation: Int, val track: Track, val where: String?, val stream: StreamInfo,
        val items: List<MediaItem>, val index: Int, val oldPosition: Long, val position: Long,
        val play: Boolean, val replacementId: String, val failed: () -> Unit,
    ) {
        var positioned = false
    }

    fun changeSource(ctx: Context, track: Track, where: String?, option: Streams.Option?, failed: () -> Unit) {
        val app = ctx.applicationContext
        val request = ++sourceRequest
        controller(app) { c ->
            val generation = queueGen
            val original = c.currentMediaItem
            val trackKey = Library.key(track)
            val currentKey = original?.mediaMetadata?.let { Library.key(Track(it.title?.toString().orEmpty(), it.artist?.toString().orEmpty())) }
            val pendingTrack = Pending.track?.let(Library::key) == trackKey
            if (currentKey != trackKey && !pendingTrack) return@controller
            worker.execute {
                val stream = Streams.resolveSelection(track, where, option)
                main.post {
                    if (request != sourceRequest || generation != queueGen || c.currentMediaItem != original) return@post
                    if (stream == null) { failed(); return@post }
                    // Сохраняем выбор сразу и сбрасываем старый кэш от прежнего источника, чтобы выбор не терялся.
                    Streams.pin(track, where, where?.let { Streams.Option(stream.source, stream.title, it, stream) })
                    // Build 259: копию на телефоне НЕ удаляем до готовности
                    // нового потока — раньше сбой сети LightAudio оставлял
                    // трек вообще без файла («не работает даже на телефоне»).
                    val item = streamItem(QItem(track, sourceUrl = track.url ?: original?.mediaMetadata?.extras?.getString(X_SOURCE_URL)), stream)
                    if (original == null || currentKey != trackKey) {
                        val index = queue.indexOfFirst { Library.key(it.track) == trackKey }
                        playQueue(app, if (index >= 0) queue else listOf(QItem(track)), index.coerceAtLeast(0),
                            openScreen = false, auto = false, replacement = stream, manualSource = true)
                        return@post
                    }
                    if (original.mediaId == item.mediaId && c.playbackState == androidx.media3.common.Player.STATE_READY &&
                        original.mediaMetadata.extras?.getBoolean(X_PREVIEW) != true) {
                        cacheAndUpgrade(app, QItem(track, sourceUrl = track.url), stream)
                        return@post
                    }
                    val index = c.currentMediaItemIndex
                    val items = (0 until c.mediaItemCount).map(c::getMediaItemAt)
                    if (index !in items.indices) return@post
                    val swap = SourceSwap(generation, track, where, stream, items, index,
                        c.currentPosition, position(c), c.playWhenReady, item.mediaId, failed)
                    sourceSwap = swap
                    waitingFull = null
                    c.pause()
                    val updated = items.toMutableList().apply {
                        set(index, item)
                        val next = getOrNull(index + 1)?.mediaMetadata
                        if (original.mediaMetadata.extras?.getBoolean(X_PREVIEW) == true && next != null &&
                            next.title == original.mediaMetadata.title && next.artist == original.mediaMetadata.artist) {
                            removeAt(index + 1)
                        }
                    }
                    c.setMediaItems(updated, index, 0L)
                    c.prepare()
                    main.postDelayed({
                        if (sourceSwap === swap) abortSourceSwap(c, swap)
                    }, 10_000L)
                }
            }
        }
    }

    private fun abortSourceSwap(c: MediaController, swap: SourceSwap) {
        sourceSwap = null
        if (swap.generation != queueGen || c.currentMediaItemIndex != swap.index) return
        c.setMediaItems(swap.items, swap.index, swap.oldPosition)
        c.prepare()
        c.playWhenReady = swap.play
        swap.failed()
    }

    internal fun sourceResumePosition(position: Long, duration: Long): Long =
        if (duration > 2_000L && position in 0L until duration - 2_000L) position else 0L

    private val backStack = java.util.ArrayDeque<QItem>()

    internal fun pushBack(item: QItem) {
        synchronized(backStack) {
            val k = Library.key(item.track)
            if (backStack.peekLast()?.let { Library.key(it.track) } == k) return
            backStack.addLast(item)
            while (backStack.size > 50) backStack.removeFirst()
        }
    }

    internal fun popBack(currentKey: String?): QItem? {
        synchronized(backStack) {
            while (backStack.isNotEmpty()) {
                val top = backStack.removeLast()
                if (currentKey == null || Library.key(top.track) != currentKey) return top
            }
            return null
        }
    }

    internal fun clearBackStack() {
        synchronized(backStack) { backStack.clear() }
    }

    private fun currentQItem(): QItem? {
        val c = hooked
        val idx = if (c != null && c.currentMediaItemIndex in queue.indices) c.currentMediaItemIndex else startIndex
        queue.getOrNull(idx)?.let { return it }
        val m = c?.currentMediaItem?.mediaMetadata ?: return null
        val title = m.title?.toString()?.takeIf { it.isNotBlank() } ?: return null
        val artist = m.artist?.toString().orEmpty()
        val x = m.extras
        val t = Track(title, artist, cover = m.artworkUri?.toString())
        return QItem(t, Library.localFor(t), x?.getString(X_SOURCE_URL), x?.getString(X_PAGE_URL))
    }

    private fun playQueue(
        ctx: Context,
        given: List<QItem>,
        start: Int,
        openScreen: Boolean,
        auto: Boolean,
        retainHistory: Boolean = false,
        pushHistory: Boolean = true,
        resumePosition: Long = 0L,
        replacement: StreamInfo? = null,
        manualSource: Boolean = false,
        aura: AuraSession? = null,
        keepAura: Boolean = false,
    ) {
        if (given.isEmpty()) return
        cancelPendingQueueWork()
        // Источник, выбранный человеком для песни, главнее страницы, запомненной в истории.
        val items = if (given === queue) given else given.map { if (it.pageUrl != null && it.directUrl == null && Streams.chosen(it.track) != null) QItem(it.track, it.local, it.sourceUrl) else it }
        val clampedStart = start.coerceIn(0, items.lastIndex)
        val first = items[clampedStart]
        if (pushHistory) {
            currentQItem()?.let { prev ->
                if (Library.key(prev.track) != Library.key(first.track)) pushBack(prev)
            }
        }
        val app = ctx.applicationContext
        val wasAura = auraGen == queueGen
        val gen = ++queueGen
        if (aura != null) {
            auraSession = aura
            auraGen = gen
            aura.markSeen(items.map { it.track })
            auraWaveGen = -1
            auraWaveFailAt = 0L
        } else if (keepAura && wasAura && auraSession != null) {
            auraGen = gen
        } else {
            auraGen = -1
            auraSession = null
            auraWaveGen = -1
        }
        preparedNext?.second?.cancel(true)
        preparedNext = null
        sourceSwap = null
        selectedSourceGeneration = if (manualSource) gen else -1
        if (retainHistory) retainHistoryGen = gen
        val savedLongPos = if (resumePosition <= 0L) ResumeStore.savedPosition(app, first.track) else 0L
        startPosition = if (resumePosition > 0L) resumePosition else savedLongPos
        waitingFull = null
        BtScenarios.manualPause = false // новая очередь — человек хочет слушать, старая пауза не в счёт
        if (!auto) skips = 0
        startWatchdog(app, gen)
        tapAt = System.currentTimeMillis(); startInfo = null
        startClock = android.os.SystemClock.elapsedRealtime()
        readyAtTap = first.local!=null || MediaCache.has(first.track) ||
            (first.pageUrl==null && first.directUrl==null && HeadCache.entry(first.track)?.let(HeadCache::ready)==true)
        AppLog.add("НАЖАТИЕ «${items.getOrNull(start)?.track?.label}» (очередь ${items.size})")
        Streams.busy() // фон («Медиатека на телефоне», подготовка) уступает сеть нажатому
        queue = items
        startIndex = clampedStart
        requestedIndex = null
        nextToAdd = startIndex + 1
        filling = false
        // Соседние песни готовим, когда нажатая уже зазвучала (или через 8 с): раньше их поиск шёл одновременно с ней
        // и отнимал сеть — журнал 17.11: нажатая песня ждала 12,7 с, пока рядом искались две следующие.
        aheadGen = if (retainHistory) -1 else gen
        if (retainHistory) {
            val next = items.getOrNull(nextToAdd)
            if (next != null) {
                preparedNext = nextToAdd to worker.submit<MediaItem?> {
                    queueItem(next)
                }
            }
        } else {
            main.postDelayed({ if (aheadGen == gen) { aheadGen = -1; prefetchAhead(nextToAdd) } }, 1500)
        }
        PlaybackReport.mark(PlaybackReport.Stage.RESOLVE)
        if (openScreen) {
            val intent = Intent(ctx, NowPlayingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (ctx !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(intent)
        }

        if (replacement != null) {
            Pending.set(null, loading = false, error = null)
            startPath = "запасной источник"
            SeekableStreamDataSource.prefetch(app, replacement.url)
            start(app, gen, streamItem(first, replacement))
            cacheAndUpgrade(app, first, replacement)
            return
        }
        first.local?.let { f ->
            Pending.set(null, loading = false, error = null)
            startPath = "файл на телефоне"; start(app, gen, item(f).withTrack(first.track))
            return
        }
        // Уже звучала — играем из памяти: мгновенно и без интернета.
        MediaCache.fileFor(first.track)?.let { f ->
            Pending.set(null, loading = false, error = null)
            startPath = "из памяти"; start(app, gen, cachedItem(first, f))
            return
        }
        // Начало полной версии уже на телефоне — играем сразу, остальное подтянется из сети.
        if (first.pageUrl == null && first.directUrl == null) HeadCache.entry(first.track)?.takeIf(HeadCache::ready)?.let { e ->
            Pending.set(null, loading = false, error = null)
            startPath = "начало на телефоне"; start(app, gen, headItem(first, e))
            val rawUrl = e.where.removePrefix("direct:")
            if (rawUrl.startsWith("http")) {
                cacheAndUpgrade(app, first, StreamInfo(rawUrl, rawUrl, e.label.ifBlank { "интернета" }, first.track.cover, first.track.title))
            }
            return
        }
        val ready = when {
            first.directUrl != null -> resolve(first)
            first.pageUrl == null -> Streams.cachedFor(first.track)
            else -> Streams.pageIfReady(first.pageUrl)
        }
        if (ready != null) {
            Pending.set(null, loading = false, error = null)
            startPath = if (tapAt > 0 && System.currentTimeMillis() - tapAt < 150) "ссылка была готова" else "нашёл по нажатию"
            SeekableStreamDataSource.prefetch(app, ready.url)
            start(app, gen, streamItem(first, ready))
            cacheAndUpgrade(app, first, ready)
            return
        }
        // Build 260: превью (30-секундные обрывки) строго запрещены.
        // Всегда ждём полный трек из параллельного поиска; если не нашёлся нигде — честный переход к следующему.
        val fullSoon = worker.submit<StreamInfo> { resolve(first, force = !auto) }
        resolvingStart = fullSoon
        Pending.set(first.track, loading = true, error = null)
        worker.execute {
            val resolved = runCatching {
                try { fullSoon.get() } catch (e: java.util.concurrent.ExecutionException) { throw e.cause ?: e }
            }
            val s = resolved.getOrNull()
            val err = resolved.exceptionOrNull()
            if (err != null && err !is java.util.concurrent.CancellationException && err !is InterruptedException) {
                AppLog.add("ПОИСК ПОТОКА НЕ УДАЛСЯ «${first.track.label}»: ${(err as? UserError)?.message ?: err.message ?: err.javaClass.simpleName}")
            }
            main.post {
                if (gen != queueGen) return@post
                if (s != null) {
                    Pending.set(null, loading = false, error = null)
                    startPath = "нашёл по нажатию"
                    SeekableStreamDataSource.prefetch(app, s.url)
                    start(app, gen, streamItem(first, s))
                    cacheAndUpgrade(app, first, s)
                } else if (err !is java.util.concurrent.CancellationException && err !is InterruptedException) {
                    val errMsg = (err as? UserError)?.message ?: "Не нашёл полный трек ни в одном источнике"
                    if (!advanceAfterFailure(app, gen, first.track, errMsg)) {
                        Pending.set(first.track, loading = false, error = errMsg)
                    }
                }
            }
        }
    }

    /** Бесшовно добавляет треки в конец текущей очереди без остановки и перезапуска текущего трека. */
    fun appendQueue(ctx: Context, extra: List<QItem>) {
        if (extra.isEmpty()) return
        val existingKeys = queue.mapTo(HashSet()) { Library.key(it.track) }
        val fresh = extra.filter { it.track.title.isNotBlank() && existingKeys.add(Library.key(it.track)) }
        if (fresh.isEmpty()) return
        val gen = queueGen
        queue = queue + fresh
        val app = ctx.applicationContext
        Streams.prefetchAhead(fresh.take(2).map { it.track }, warm = 2)
        controller(app) { c ->
            if (gen == queueGen && c.playbackState == androidx.media3.common.Player.STATE_READY) {
                fill(app, queueGen)
            }
        }
    }

    /** Полной версии под рукой нет: фрагмент сразу, полная подхватывает. */
    private fun viaPreview(app: Context, gen: Int, first: QItem, fullSoon: java.util.concurrent.Future<StreamInfo>, auto: Boolean) {
        val preview = first.track.preview
        val canPreview = first.pageUrl == null && first.directUrl == null
        if (!canPreview || (preview != null && Previews.fresh(preview))) return previewThenFull(app, gen, first, fullSoon, auto)
        // Фрагмента нет или ссылка устарела (Deezer даёт её на ~15 минут) — берём свежую, это доли секунды.
        Pending.set(first.track, loading = true, error = null)
        // Both completions arrive on the UI thread. A slow preview provider must
        // never delay a playable full track or restart a superseded selection.
        var delivered = false
        fun deliver(fresh: String?) {
            if (gen != queueGen || delivered) return
            delivered = true
            previewRefresh?.cancel(true)
            previewRefresh = null
            val ready = if (fullSoon.isDone) runCatching { fullSoon.get() }.getOrNull() else null
            if (ready != null) {
                Pending.set(null, loading = false, error = null)
                startPath = "нашёл по нажатию"
                start(app, gen, streamItem(first, ready))
                cacheAndUpgrade(app, first, ready)
            } else {
                val q = QItem(first.track.copy(preview = fresh), first.local, first.sourceUrl, first.pageUrl, first.directUrl, first.directSource)
                previewThenFull(app, gen, q, fullSoon, auto)
            }
        }
        previewRefresh = worker.submit {
            val fresh = runCatching { Previews.refresh(first.track) }.getOrNull()
            main.post { deliver(fresh) }
        }
        worker.execute {
            if (runCatching { fullSoon.get() }.isSuccess) main.post { deliver(null) }
        }
    }

    internal const val MAX_AUTO_SKIPS = 8
    internal const val RAPID_SKIP_DEBOUNCE_MS = 240L
    @Volatile private var lastSkipTapMs = 0L

    /** Склейка быстрых нажатий «Далее / Назад»: готовый трек при паузе ≥ 240 мс стартует сразу, серия тапов — ждёт остановки. */
    internal fun skipDelayMs(trackReady: Boolean, msSinceLastSkip: Long): Long =
        if (trackReady && msSinceLastSkip >= RAPID_SKIP_DEBOUNCE_MS) 0L else RAPID_SKIP_DEBOUNCE_MS

    /**
     * Трек не заиграл сам — не стоим в тишине: переходим к следующему из очереди
     * (или подтягиваем новую волну Ауры / радио), а при 3 сбоях подряд сбрасываем cooldown'ы источников.
     */
    private fun advanceAfterFailure(app: Context, gen: Int, failed: Track, msg: String): Boolean {
        if (gen != queueGen) return false
        if (skips >= MAX_AUTO_SKIPS) return false
        if (skips == 2) {
            // Серия из 3 сбоев подряд — сбрасываем временные блокировки, чтобы источники ожили.
            VpnSourceMemory.clearAllCooldowns(app)
            Streams.resetBreakers()
        }
        val target = maxOf(nextToAdd, startIndex + 1)
        if (target !in queue.indices) {
            val canExtend = auraGen == gen || Settings.radio(app)
            if (!canExtend) return false
            skips++
            requestedIndex = queue.size
            AppLog.add("НЕ ЗАИГРАЛА «${failed.label}» — дозапрашиваю продолжение очереди (попытка $skips/$MAX_AUTO_SKIPS)")
            Pending.set(failed, loading = true, error = null)
            if (auraGen == gen) maybeRefillAura(app, gen, force = true) else radio(app, gen)
            startWatchdog(app, gen, attempt = 0, delayMs = 9_000L)
            return true
        }
        AppLog.add("НЕ ЗАИГРАЛА «${failed.label}» — включаю следующую: «${queue[target].track.label}»")
        Pending.set(failed, loading = false, error = "Включаю следующую — эта не заиграла.\n$msg")
        main.postDelayed({
            if (gen != queueGen) return@postDelayed
            skips++
            playQueue(app, queue, target, openScreen = false, auto = true,
                retainHistory = retainHistoryGen == gen, keepAura = true)
        }, 500L)
        return true
    }

    /**
     * Сторож старта: через 9 с проверяем, что звук реально пошёл. Тишина при загрузке,
     * зависшей подгрузке в начале или мёртвом плеере — автопереход/повтор, а не ожидание,
     * пока человек сам переключит. Паузу человека и звонок (фокус) не трогаем.
     */
    private fun startWatchdog(app: Context, gen: Int, attempt: Int = 0, delayMs: Long = 12_000L) {
        main.postDelayed({
            if (gen != queueGen || Cast.isPlayingRemotely) return@postDelayed
            val c = hooked
            if (c?.isPlaying == true) {
                // Фрагмент играет, а полная ещё ищется — проверим ещё раз, не кончился ли фрагмент в тишину.
                if ((Pending.loading || waitingFull != null) && attempt < 4) startWatchdog(app, gen, attempt + 1)
                return@postDelayed
            }
            if (BtScenarios.manualPause) return@postDelayed // человек сам поставил паузу
            // Пока идёт активный поиск полного трека (лимит Streams.awaitStream — 25 с), не обрываем его.
            if (Pending.loading && resolvingStart?.isDone == false && attempt < 3) {
                startWatchdog(app, gen, attempt + 1, delayMs = 6_000L)
                return@postDelayed
            }
            val state = c?.playbackState
            val bufferedAhead = if (c != null) c.bufferedPosition - c.currentPosition else 0L
            val stuck = Pending.loading || c == null ||
                state == androidx.media3.common.Player.STATE_IDLE ||
                state == androidx.media3.common.Player.STATE_ENDED ||
                (state == androidx.media3.common.Player.STATE_BUFFERING && bufferedAhead < 1_000L) ||
                (state == androidx.media3.common.Player.STATE_READY && c.playWhenReady)
            if (!stuck) {
                if (attempt < 3) startWatchdog(app, gen, attempt + 1)
                return@postDelayed
            }
            // Поток уже найден, но ещё качаются первые байты с медленного РФ CDN — даём один мягкий цикл.
            if (!Pending.loading && state == androidx.media3.common.Player.STATE_BUFFERING && attempt == 0) {
                startWatchdog(app, gen, attempt + 1, delayMs = 8_000L)
                return@postDelayed
            }
            // Готов, но не играет (система приглушила/фокус) — сначала мягкий пинок, без смены трека.
            if (state == androidx.media3.common.Player.STATE_READY && c != null && attempt == 0) {
                AppLog.add("СТОРОЖ СТАРТА: плеер готов, но молчит — prepare+play")
                runCatching { c.prepare(); c.play() }
                startWatchdog(app, gen, attempt + 1)
                return@postDelayed
            }
            val failed = queue.getOrNull(startIndex)?.track ?: Pending.track ?: return@postDelayed
            AppLog.add("СТОРОЖ СТАРТА: «${failed.label}» не заиграла за разумное время (состояние $state, загрузка=${Pending.loading})")
            if (advanceAfterFailure(app, gen, failed, "Источник не ответил вовремя.")) return@postDelayed
            if (auraGen == gen && attempt < 3) {
                // Аура ждёт волну — форсим подкачку и проверяем ещё раз.
                maybeRefillAura(app, gen, force = true)
                startWatchdog(app, gen, attempt + 1)
                return@postDelayed
            }
            if (skips < 5 && queue.isNotEmpty()) {
                // Следующей нет — один повтор того же трека с новым поиском источника.
                skips++
                Streams.forgetFailure(failed)
                playQueue(app, queue, startIndex.coerceIn(0, queue.lastIndex), openScreen = false,
                    auto = true, retainHistory = retainHistoryGen == gen, keepAura = true)
            } else {
                Pending.set(failed, loading = false, error = "Не получилось включить. Нажмите «Ещё раз».")
            }
        }, delayMs)
    }

    /** Полная версия ещё ищется: играем официальный фрагмент, потом подхватываем полную с того же места. */
    private fun previewThenFull(app: Context, gen: Int, first: QItem, fullSoon: java.util.concurrent.Future<StreamInfo>, auto: Boolean) {
        // Мгновенно — официальный фрагмент, пока ищется полная версия.
        val preview = first.track.preview
        if (preview != null) {
            Pending.set(null, loading = false, error = null)
            waitingFull = first.track
            startPath = "фрагмент"; start(app, gen, previewItem(first, preview), fill = false)
        } else {
            Pending.set(first.track, loading = true, error = null)
        }
        // Место стыка нужно найти, пока фрагмент ещё играет (с запасом на подгрузку полной).
        // При отсутствии точного совпадения используем время, уже сыгранное во фрагменте.
        val alignDeadline = System.currentTimeMillis() + PREVIEW_END_MS - 2500
        // Пока играет фрагмент — разбираем его звук, чтобы потом найти это место в полной версии.
        val previewPcm = preview?.let { url -> alignPool.submit<ShortArray?> { runCatching { Align.pcm(app, url, 31) }.getOrNull() } }
        worker.execute {
            try {
                val stream = try { fullSoon.get() } catch (e: java.util.concurrent.ExecutionException) { throw e.cause ?: e }
                if (gen != queueGen) return@execute
                val full = streamItem(first, stream)
                val align = previewPcm?.let { f ->
                    runCatching {
                        val pv = f.get(maxOf(1, alignDeadline - System.currentTimeMillis()), java.util.concurrent.TimeUnit.MILLISECONDS) ?: return@runCatching null
                        val d = first.track.durationSec
                        Align.findInStream(app, pv, stream.url, d, joinSec = PREVIEW_END_MS / 1000.0, deadline = alignDeadline)
                    }.getOrNull()
                }
                main.post {
                    if (gen != queueGen) return@post
                    waitingFull = null
                    Pending.set(null, loading = false, error = null)
                    if (preview != null) continueFromPreview(app, gen, full, preview, align) else start(app, gen, full)
                }
                // В память — уже после стыка, чтобы скачивание не мешало искать место.
                cacheAndUpgrade(app, first, stream) // в следующий раз — мгновенно, а неперематываемый поток сразу переведём на локальный файл
            } catch (e: Exception) {
                if (gen != queueGen) return@execute
                val msg = (e as? UserError)?.message ?: "Не получилось включить: ${e.message}"
                main.post {
                    if (gen != queueGen) return@post
                    waitingFull = null
                    if (preview != null) {
                        // Фрагмент уже играет — не прерываем, но честно говорим, что полной версии не будет.
                        Pending.set(first.track, loading = false, error = "Бесплатной полной версии нет — только фрагмент, дальше включу следующую.\n$msg")
                        fill(app, gen)
                    } else if (advanceAfterFailure(app, gen, first.track, msg)) {
                        // Очередь/Аура/радио: не стоим в тишине на первой же неудаче — следующая сама.
                        // Одна-единственная песня (следующей нет) честно покажет ошибку ниже.
                    } else {
                        Pending.set(first.track, loading = false, error = msg)
                    }
                }
            }
        }
    }

    /**
     * Полная версия уже стоит в очереди сразу за фрагментом: через сколько секунд начнётся (для подписи
     * «найдена · продолжит через N с»). null — ещё ищется.
     */
    fun joinIn(c: MediaController): Int? {
        val i = c.currentMediaItemIndex
        if (i + 1 >= c.mediaItemCount) return null
        if (c.getMediaItemAt(i + 1).mediaMetadata.extras?.containsKey(X_PREVIEW) == true) return null
        if (c.currentMediaItem?.mediaMetadata?.extras?.getBoolean(X_PREVIEW) != true) return null
        return ((PREVIEW_END_MS - c.currentPosition) / 1000).toInt().coerceAtLeast(0)
    }

    /** Где обрываем фрагмент и где к нему бесшовно пристыковывается полная версия. */
    private const val PREVIEW_END_MS = 28_500L

    /** Полная версия, начатая не с начала (после фрагмента): на сколько мс она сдвинута. */
    const val X_OFFSET = "offset"

    fun offset(c: MediaController): Long = c.currentMediaItem?.mediaMetadata?.extras?.getLong(X_OFFSET) ?: 0L

    /** Позиция и длительность с учётом сдвига — для полосы перемотки и текста песни. */
    fun position(c: MediaController) = c.currentPosition + offset(c)

    /**
     * Длительность для перемотки. Если экстрактор ещё не знает длину потока
     * (LightAudio без Xing/Content-Length — баг «кручу прогресс, а песня играет
     * с прежнего места»: скраб умножал долю на ноль и seek не вызывался),
     * берём длительность трека из метаданных очереди.
     */
    fun duration(c: MediaController): Long {
        val known = c.duration.takeIf { it > 0 }?.plus(offset(c))
        if (known != null) return known
        val fromTrack = (c.currentMediaItem?.mediaMetadata?.extras?.getInt(X_TRACK_DURATION) ?: 0) * 1000L
        return if (fromTrack > 0) fromTrack else c.duration
    }

    /**
     * Перемотка в песне. Назад, раньше места стыковки с фрагментом, — та же песня целиком
     * (без обрезки), с нужного места.
     */
    fun seek(c: MediaController, ms: Long) {
        val off = offset(c)
        val dur = duration(c)
        val target = if (dur > 1500L) ms.coerceIn(0L, dur - 1000L) else ms.coerceAtLeast(0L)
        if (target >= off) return c.seekTo(target - off)
        val i = c.currentMediaItemIndex
        val item = c.currentMediaItem ?: return
        val extras = android.os.Bundle(item.mediaMetadata.extras ?: android.os.Bundle()).apply { remove(X_OFFSET) }
        c.replaceMediaItem(i, item.buildUpon()
            .setClippingConfiguration(MediaItem.ClippingConfiguration.UNSET)
            .setMediaMetadata(item.mediaMetadata.buildUpon().setExtras(extras).build())
            .build())
        c.seekTo(i, target)
    }


    private val alignPool = java.util.concurrent.Executors.newSingleThreadExecutor()

    /**
     * Фрагмент → полная версия без «с начала»: включаем полную с того места песни,
     * где сейчас фрагмент (или где он закончился). Если место не удалось уверенно найти — с начала.
     */
    private fun continueFromPreview(app: Context, gen: Int, full: MediaItem, previewUrl: String, align: Align.Result?) {
        controller(app) { c ->
            if (gen != queueGen) return@controller
            if (c.currentMediaItem?.mediaId != previewUrl) return@controller
            // Бесшовно: полная версия встаёт в очередь сразу за фрагментом, обрезанная так, что начинается
            // ровно с того места песни, где фрагмент закончится. Проигрыватель заранее её подгружает и
            // переходит без паузы, перемотки и затухания — на слух звук просто становится полным.
            // Без точного совпадения сохраняем прошедшее время фрагмента.
            fun joinAt(elapsed: Long): Long {
                val length = (full.mediaMetadata.extras?.getInt(X_TRACK_DURATION) ?: 0) * 1000L
                val target = align?.fullPositionMs(elapsed) ?: elapsed
                return if (length > 0) target.coerceAtMost((length - 1000).coerceAtLeast(0)) else target
            }
            val previewAlive = c.playerError == null &&
                c.playbackState != androidx.media3.common.Player.STATE_ENDED && c.playbackState != androidx.media3.common.Player.STATE_IDLE
            if (previewAlive) {
                val start = joinAt(PREVIEW_END_MS)
                val extras = android.os.Bundle(full.mediaMetadata.extras ?: android.os.Bundle()).apply { if (start > 0) putLong(X_OFFSET, start) }
                val joined = full.buildUpon()
                    .apply { if (start > 0) setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionMs(start).build()) }
                    .setMediaMetadata(full.mediaMetadata.buildUpon().setExtras(extras).build())
                    .build()
                c.addMediaItem(c.currentMediaItemIndex + 1, joined)
                hook(app, c)
                fill(app, gen)
                return@controller
            }
            val previewPos = when {
                c.playbackState == androidx.media3.common.Player.STATE_ENDED -> c.duration.coerceAtLeast(0)
                else -> c.currentPosition
            }
            // Если фрагмент так и не заиграл, начинаем с нуля.
            val target = if (previewPos > 0) joinAt(previewPos) else 0L
            val index = c.currentMediaItemIndex
            c.replaceMediaItem(index, full)
            c.seekTo(index, target)
            c.prepare()
            if (!BtScenarios.manualPause) c.play() // фрагмент умер с ошибкой — полная обязана заиграть сама
            hook(app, c)
            fill(app, gen)
        }
    }

    // Замер «от нажатия до звука» — показываем в плеере, чтобы было видно, что и где тормозит.
    private var tapAt = 0L
    private var startClock = 0L
    private var readyAtTap = false
    private var startPosition = 0L
    private var startPath = ""
    @Volatile var startInfo: String? = null; private set

    private fun ensureForegroundService(ctx: Context) {
        if (!App.isForeground) return
        if (!PlaybackService.isForegroundRunning) {
            val app = ctx.applicationContext
            runCatching {
                ContextCompat.startForegroundService(
                    app,
                    Intent(app, PlaybackService::class.java).setAction(PlaybackService.ACTION_ENSURE_FOREGROUND),
                )
            }
        }
        PlaybackService.onAppWillPause()
    }

    private fun start(app: Context, gen: Int, item: MediaItem, fill: Boolean = true) {
        ensureForegroundService(app)
        fun unavailable() {
            if (gen != queueGen) return
            activeQueueGen = -1
            val failed = queue.getOrNull(startIndex)?.track
            if (failed == null || !advanceAfterFailure(app, gen, failed, "Не удалось запустить плеер.")) {
                Pending.set(failed, false, "Не удалось запустить плеер. Нажмите на трек ещё раз.")
            }
        }
        connect(app, true, ::unavailable) { c ->
            if (gen != queueGen) return@connect
            activeQueueGen = gen
            PlaybackReport.mark(PlaybackReport.Stage.PREPARE)
            try {
                val current = c.currentMediaItemIndex
                if (retainHistoryGen == gen && current in 0 until c.mediaItemCount &&
                    c.currentMediaItem?.mediaMetadata?.extras?.getBoolean(X_VIDEO) != true) {
                    val next = current + 1
                    c.replaceMediaItems(next, c.mediaItemCount, listOf(item))
                    c.seekTo(next, startPosition)
                } else {
                    c.setMediaItem(item, startPosition)
                }
                c.prepare()
                c.play()
                if (!SleepTimer.isActive() && !AudioFocusGuard.isDucked && crossfadeRampStartMs == 0L && c.volume < 0.99f) {
                    c.volume = 1f
                }
            } catch (error: RuntimeException) {
                AppLog.add("ОШИБКА запуска Media3: " + PlaybackReport.describe(error))
                unavailable()
                return@connect
            }
            if (fill && !Cast.isPlayingRemotely) fill(app, gen)
        }
    }

    /** Фоном сохраняем сетевой поток в MediaCache; для неперематываемых потоков (LightAudio и др.) сразу переключаемся на локальный файл. */
    private fun cacheAndUpgrade(app: Context, q: QItem, stream: StreamInfo) {
        if (!stream.url.startsWith("http")) return
        if (q.pageUrl == null && q.directUrl == null && !stream.confirmedFlac &&
            Streams.qualityScore(stream.url, stream.source) < 65 && Streams.chosen(q.track) == null) {
            val liveGen = queueGen
            main.postDelayed({
                if (queueGen == liveGen && nowPlayingKey == Library.key(q.track) && hooked?.isPlaying == true &&
                    app.getSystemService(android.net.ConnectivityManager::class.java)?.isActiveNetworkMetered == false &&
                    Streams.chosen(q.track) == null) {
                    val live = Streams.live(q.track)
                    lateinit var onFound: () -> Unit
                    onFound = {
                        val better = live.list.firstOrNull { opt ->
                            val r = opt.ready ?: return@firstOrNull false
                            r.confirmedFlac || Streams.isLossless(r.url, r.source) || Streams.kbpsOf(r.source) >= 256
                        }
                        if (better?.ready != null) {
                            Streams.upgradeRememberedIfBetter(q.track, better.ready, better.where)
                            live.listeners.remove(onFound)
                        } else if (live.done) {
                            live.listeners.remove(onFound)
                        }
                    }
                    live.listeners.add(onFound)
                    onFound()
                }
            }, 12000L)
        }
        if (MediaCache.has(q.track)) {
            upgradeToCachedIfUnseekable(app, q)
            return
        }
        MediaCache.store(app, q.track, stream) {
            upgradeToCachedIfUnseekable(app, q)
        }
    }

    private fun upgradeToCachedIfUnseekable(app: Context, q: QItem) {
        val file = MediaCache.fileFor(q.track) ?: return
        main.post {
            val c = hooked ?: return@post
            val cur = c.currentMediaItem ?: return@post
            if (cur.mediaMetadata.extras?.getBoolean(X_PREVIEW) == true) return@post
            val curUri = cur.localConfiguration?.uri ?: cur.requestMetadata.mediaUri
            if (curUri?.scheme == "file" || curUri?.scheme == "content") return@post
            val curKey = cur.mediaMetadata.title?.toString()?.let {
                Library.key(Track(it, cur.mediaMetadata.artist?.toString().orEmpty()))
            }
            if (curKey != Library.key(q.track)) return@post
            val host = curUri?.host.orEmpty()
            val srcName = cur.mediaMetadata.extras?.getString(X_SOURCE).orEmpty()
            val alreadySeekableProxy = SeekableStreamDataSource.needsSeekableProxy(curUri?.toString())
            if (c.isCurrentMediaItemSeekable && alreadySeekableProxy) return@post
            val isLightAudio = host.contains("lightaudio", ignoreCase = true) ||
                host.contains("ligaudio", ignoreCase = true) ||
                srcName.contains("LightAudio", ignoreCase = true)
            if (c.isCurrentMediaItemSeekable && !isLightAudio) return@post
            val idx = c.currentMediaItemIndex
            if (idx !in 0 until c.mediaItemCount) return@post
            val pos = position(c).coerceAtLeast(0L)
            val wasPlaying = c.playWhenReady
            val items = (0 until c.mediaItemCount).map(c::getMediaItemAt).toMutableList()
            items[idx] = cachedItem(q, file)
            c.setMediaItems(items, idx, pos)
            c.prepare()
            c.playWhenReady = wasPlaying
            AppLog.add("ПЕРЕМОТКА ВКЛЮЧЕНА: «${q.track.title}» переведена на локальный кэш (${pos / 1000} с)")
        }
    }

    /** Следим за переходами: пополняем запас подготовленных песен. */
    private fun hook(app: Context, c: MediaController) {
        if (hooked === c) return
        hooked = c
        val initial = c.currentMediaItem?.mediaMetadata
        if (initial != null && initial.extras?.getBoolean(X_PREVIEW) != true) {
            current = initial.title?.toString()?.let { Track(it, initial.artist?.toString().orEmpty()) }
            nowPlayingKey = current?.let(Library::key)
            currentGen = queueGen
            SoundDesk.clock(c.isPlaying, reset = true)
        }
        fun savePosition(ms: Long) {
            current?.let { SoundDesk.checkpoint(app, it, ms, queue, playingIndex()) }
        }
        var lastPosition = 0L
        val samplePosition = object : Runnable {
            override fun run() {
                if (hooked !== c || !c.isPlaying) return
                lastPosition = position(c)
                savePosition(lastPosition)
                main.postDelayed(this, 8_000L)
            }
        }
        if (c.isPlaying) samplePosition.run()
        c.addListener(object : androidx.media3.common.Player.Listener {
            override fun onPositionDiscontinuity(
                oldPosition: androidx.media3.common.Player.PositionInfo,
                newPosition: androidx.media3.common.Player.PositionInfo,
                reason: Int,
            ) {
                if (reason == androidx.media3.common.Player.DISCONTINUITY_REASON_SEEK) lastPosition = position(c)
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                lastPosition = position(c)
                sourceSwap?.let { swap ->
                    if (c.currentMediaItemIndex != swap.index || mediaItem?.mediaId != swap.replacementId) sourceSwap = null
                }
                // В журнал: какая песня пошла и почему (сама доиграла прошлая, человек переключил, поменялась очередь).
                AppLog.add("СМЕНА ПЕСНИ → «${mediaItem?.mediaMetadata?.artist} — ${mediaItem?.mediaMetadata?.title}» из ${mediaItem?.mediaMetadata?.extras?.getString(X_SOURCE)} · причина: " + when (reason) {
                    androidx.media3.common.Player.MEDIA_ITEM_TRANSITION_REASON_AUTO -> "прошлая доиграла"
                    androidx.media3.common.Player.MEDIA_ITEM_TRANSITION_REASON_SEEK -> "переключили (кнопка/наушники/приложение)"
                    androidx.media3.common.Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED -> "заменена очередь"
                    androidx.media3.common.Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT -> "повтор"
                    else -> "$reason"
                } + " · в очереди проигрывателя ${c.mediaItemCount}, позиция ${c.currentMediaItemIndex}")
                if (reason == androidx.media3.common.Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                    SleepTimer.onTrackTransition(c)
                    if (!SleepTimer.isActive()) rampInIfCrossfade(app, c)
                }
                ensureCrossfadeMonitor(app, c)
                // Заиграла другая песня — старая ошибка/«готовлю» больше не про неё: экран плеера
                // показывает то, что звучит (раньше оставались старые обложка и название).
                val p = Pending.track
                val nowTitle = mediaItem?.mediaMetadata?.title?.toString()
                if (p != null && nowTitle != null && (Pending.error != null || nowTitle != p.title) &&
                    mediaItem.mediaMetadata.extras?.getBoolean(X_PREVIEW) != true
                ) Pending.set(null, loading = false, error = null)
                // Фрагмент перешёл в полную версию — убираем его из очереди («назад» не вернёт к нему).
                val i = c.currentMediaItemIndex
                if (sourceSwap == null && i > 0 && mediaItem?.mediaMetadata?.extras?.getBoolean(X_PREVIEW) != true) {
                    val preview = c.getMediaItemAt(i - 1)
                    if (preview.mediaMetadata.extras?.getBoolean(X_PREVIEW) == true &&
                        preview.mediaMetadata.title == mediaItem?.mediaMetadata?.title &&
                        preview.mediaMetadata.artist == mediaItem?.mediaMetadata?.artist) main.post {
                        val j = c.currentMediaItemIndex
                        if (j > 0 && c.currentMediaItem == mediaItem && c.getMediaItemAt(j - 1) == preview) c.removeMediaItem(j - 1)
                    }
                }
                learn(reason == androidx.media3.common.Player.MEDIA_ITEM_TRANSITION_REASON_SEEK,
                    reason == androidx.media3.common.Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ||
                        reason == androidx.media3.common.Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT)
                listenedDuration = duration(c)
                nowPlayingKey = mediaItem?.mediaMetadata?.title?.toString()?.let { Library.key(Track(it, mediaItem.mediaMetadata.artist?.toString().orEmpty())) }
                current = mediaItem?.takeIf { it.mediaMetadata.extras?.getBoolean(X_PREVIEW) != true }
                    ?.mediaMetadata?.let { m -> m.title?.toString()?.let { Track(it, m.artist?.toString().orEmpty()) } }
                currentGen = if (current != null) queueGen else -1
                SoundDesk.clock(c.isPlaying, reset = true)
                mediaItem?.let { remember(it) }
                mediaItem?.mediaMetadata?.let { m ->
                    AuraWidgetProvider.updateAll(app,m.title?.toString(),m.artist?.toString(),c.isPlaying,m.artworkUri?.toString())
                }
                if (c.playbackState == androidx.media3.common.Player.STATE_READY) {
                    fill(app, queueGen)
                } else if (!BtScenarios.manualPause && !Cast.isPlayingRemotely && skipTarget == null) {
                    startWatchdog(app, queueGen, attempt = 0, delayMs = 10_000L)
                }
            }
            // Фрагмент не открылся — показываем «готовлю», полная версия включится сама, как только найдётся.
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                if (PlayerRecovery.tryAudioTrackRecover(c, error.errorCode)) {
                    AppLog.add("АВТОВОССТАНОВЛЕНИЕ AudioTrack (${error.errorCodeName})")
                    return
                }
                sourceSwap?.let { swap ->
                    main.post { if (sourceSwap === swap) abortSourceSwap(c, swap) }
                    return
                }
                if (selectedSourceGeneration == queueGen && activeQueueGen == queueGen) {
                    selectedSourceGeneration = -1
                    val metadata = c.currentMediaItem?.mediaMetadata
                    val title = metadata?.title?.toString().orEmpty()
                    val track = queue.getOrNull(startIndex)?.track ?: Track(title, metadata?.artist?.toString().orEmpty())
                    Pending.set(track, loading = false, error = "Выбранный источник сейчас недоступен. Проверьте другие варианты.")
                    return
                }
                // Файл из памяти не играет — выбрасываем его и включаем ту же песню из сети.
                val m = c.currentMediaItem?.mediaMetadata
                val resume = position(c).takeIf { it > 0L } ?: lastPosition
                val fromHead = m?.extras?.getBoolean(X_HEAD) == true
                // То же, если не удалось продолжить песню после сохранённого начала (источник изменился) — играем обычным путём.
                if (m?.extras?.getString(X_SOURCE) == "памяти" || fromHead) {
                    val t = Track(m!!.title?.toString().orEmpty(), m.artist?.toString().orEmpty(), cover = m.artworkUri?.toString())
                    if (fromHead) HeadCache.drop(t) else MediaCache.forget(t)
                    val i = c.currentMediaItemIndex
                    val rest = queue.drop(maxOf(0, nextToAdd - (c.mediaItemCount - i)))
                    val here = rest.firstOrNull { Library.key(it.track) == Library.key(t) } ?: QItem(t, null, m.extras?.getString(X_SOURCE_URL))
                    val failedGen = activeQueueGen
                    main.post {
                        if (failedGen == queueGen && c.currentMediaItem?.mediaMetadata == m && requestedIndex == null)
                            playQueue(app, listOf(here) + rest.filter { it !== here }, 0, openScreen = false, auto = false, resumePosition = resume)
                    }
                    return
                }
                if (c.currentMediaItem?.mediaMetadata?.extras?.getBoolean(X_PREVIEW) == true && waitingFull != null) {
                    Pending.set(waitingFull, loading = true, error = null)
                    return
                }
                // Любая другая ошибка проигрывателя: раньше она терялась — песня «включалась» и молчала. Теперь видно на экране и в журнале.
                AppLog.error("проигрыватель: «${m?.title}» из ${m?.extras?.getString(X_SOURCE)} (${error.errorCodeName})", error)
                val t = Track(m?.title?.toString().orEmpty(), m?.artist?.toString().orEmpty(), cover = m?.artworkUri?.toString())
                Streams.forget(t) // ссылка не играет — в следующий раз ищем заново, а не берём её же
                val failedUrl = c.currentMediaItem?.requestMetadata?.mediaUri?.toString() ?: c.currentMediaItem?.mediaId
                Streams.blacklist(failedUrl, m?.extras?.getString(X_PAGE_URL))
                val key = Library.key(t)
                val now = System.currentTimeMillis()
                val attempt = recoveryAt.compute(key) { _, prev ->
                    if (prev == null || now - prev.first > 60_000L) now to 1 else prev.first to (prev.second + 1)
                }!!
                if (t.title.isNotBlank() && PlayerRecovery.isNetworkError(error.errorCode) && !PlayerRecovery.hasNetwork(app)) {
                    AppLog.add("АВТОВОССТАНОВЛЕНИЕ: нет сети — жду возврата для «${t.label}»")
                    Pending.set(t, loading = true, error = "Нет сети — продолжу автоматически при подключении")
                    val failedGen = activeQueueGen
                    val resumePos = resume
                    val i = c.currentMediaItemIndex
                    val rest = queue.drop(maxOf(0, nextToAdd - (c.mediaItemCount - i)))
                    val here = rest.firstOrNull { Library.key(it.track) == key } ?: QItem(t, null, m?.extras?.getString(X_SOURCE_URL))
                    PlayerRecovery.scheduleNetworkResume {
                        if (failedGen == queueGen && requestedIndex == null) {
                            AppLog.add("АВТОВОССТАНОВЛЕНИЕ: сеть вернулась — продолжаю «${t.label}»")
                            playQueue(app, listOf(here) + rest.filter { it !== here }, 0, openScreen = false, auto = false, resumePosition = resumePos)
                        }
                    }
                    return
                }
                val canRecover = t.title.isNotBlank() && attempt.second <= 2
                if (canRecover) {
                    // A failed network stream is not proof the song is unavailable.
                    // Drop cached fragments and search again without losing the current queue.
                    AppLog.add("АВТОВОССТАНОВЛЕНИЕ «${t.label}»: другой поток после ${error.errorCodeName}")
                    MediaCache.forget(t)
                    HeadCache.drop(t)
                    Pending.set(t, loading = true, error = null)
                    val failedGen = activeQueueGen
                    main.post {
                        if (failedGen == queueGen && c.currentMediaItem?.mediaMetadata == m && requestedIndex == null) {
                            val i = playingIndex().takeIf { it in queue.indices && Library.key(queue[it].track) == key }
                                ?: queue.indexOfFirst { Library.key(it.track) == key }
                            if (i >= 0) {
                                val cur = queue[i]
                                val spare = Streams.recover(cur.track,failedUrl)
                                val reset = if (spare != null) QItem(cur.track, directUrl=spare.url, directSource=spare.source)
                                    else if (cur.pageUrl != null || cur.directUrl != null || cur.directSource != null) QItem(cur.track, cur.local, cur.sourceUrl) else cur
                                val items = if (reset !== cur) queue.toMutableList().apply { set(i, reset) } else queue
                                playQueue(app, items, i, openScreen = false, auto = false, resumePosition = resume, keepAura = true)
                            } else playQueue(app, listOf(QItem(t)), 0, openScreen = false, auto = false, resumePosition = resume)
                        }
                    }
                } else if (!advanceAfterFailure(app, queueGen, t, "Звук не пошёл: ${error.errorCodeName}.")) {
                    Pending.set(t, loading = false, error = "Звук не пошёл: ${error.errorCodeName}. ${error.cause?.message.orEmpty().take(120)}\nПопробовал другой поток. Нажмите «Ещё раз» для нового поиска.")
                }
            }

            // Фрагмент закончился, а полная версия ещё не готова — не тишина, а «подхватываю».
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (hooked === c) {
                    PlaybackReport.mark(if (isPlaying) PlaybackReport.Stage.PLAYING else PlaybackReport.Stage.PAUSE)
                    SoundDesk.clock(isPlaying)
                    if (isPlaying) {
                        listenedDuration = duration(c)
                        if (!SleepTimer.isActive() && !AudioFocusGuard.isDucked && crossfadeRampStartMs == 0L && c.volume < 0.99f) {
                            c.volume = 1f
                        }
                        ensureCrossfadeMonitor(app,c)
                    }
                    if (!isPlaying) savePosition(position(c))
                    main.removeCallbacks(samplePosition)
                    if (isPlaying) samplePosition.run() else if (position(c) > 0L) lastPosition = position(c)
                }
                if (isPlaying && tapAt > 0 && activeQueueGen == queueGen) {
                    Pulse.record(app, android.os.SystemClock.elapsedRealtime()-startClock, readyAtTap, Net.vpnActive())
                    startInfo = "$startPath · ${(System.currentTimeMillis() - tapAt) / 100 / 10.0} с"
                    AppLog.add("ЗВУК ПОШЁЛ «${c.mediaMetadata.title}» из ${c.mediaMetadata.extras?.getString(X_SOURCE)}: $startInfo")
                    tapAt = 0
                }
                if (isPlaying && aheadGen == queueGen) { aheadGen = -1; prefetchAhead(nextToAdd) }
                val m = c.mediaMetadata
                AuraWidgetProvider.updateAll(app, m.title?.toString(), m.artist?.toString(), isPlaying, m.artworkUri?.toString())
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
                    AuraTileService.notifyPlaybackChanged(app, m.title?.toString(), isPlaying)
                }
                if (!isPlaying) {
                    currentItem()?.track?.let { t ->
                        ResumeStore.saveIfLong(app, t, position(c), duration(c))
                    }
                }
            }

            private var focusLostAt = 0L
            private var resumeAfterFocus = false

            // Остановки посреди песни: кто поставил на паузу и почему.
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (playWhenReady || (reason == androidx.media3.common.Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST && !AudioFocusGuard.pausedByFocus))
                    BtScenarios.manualPause = !playWhenReady
                if (!playWhenReady && reason == androidx.media3.common.Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS) {
                    focusLostAt = System.currentTimeMillis()
                    resumeAfterFocus = true
                } else if (playWhenReady && resumeAfterFocus) {
                    val lostMs = System.currentTimeMillis() - focusLostAt
                    resumeAfterFocus = false
                    if (lostMs >= 5_000L) verifyResumedAfterCall(c, app, queueGen)
                }
                AppLog.add((if (playWhenReady) "ИГРАТЬ" else "ПАУЗА") + " на ${c.currentPosition / 1000} с «${c.mediaMetadata.title}» · причина: " + when (reason) {
                    androidx.media3.common.Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST -> "кнопка (экран, уведомление, наушники)"
                    androidx.media3.common.Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS -> "звук забрало другое приложение / звонок / уведомление"
                    androidx.media3.common.Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY -> "отключились наушники"
                    androidx.media3.common.Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE -> "удалённое управление"
                    androidx.media3.common.Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM -> "конец записи"
                    else -> "$reason"
                })
            }

            override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
                if (playbackSuppressionReason != androidx.media3.common.Player.PLAYBACK_SUPPRESSION_REASON_NONE) {
                    if (playbackSuppressionReason == androidx.media3.common.Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS) {
                        focusLostAt = System.currentTimeMillis()
                        resumeAfterFocus = true
                    }
                    AppLog.add("ЗВУК ПРИГЛУШЁН системой на ${c.currentPosition / 1000} с · причина $playbackSuppressionReason (1 — временно потерян звук, например уведомление)")
                } else if (resumeAfterFocus) {
                    val lostMs = System.currentTimeMillis() - focusLostAt
                    resumeAfterFocus = false
                    if (c.mediaItemCount > 0) {
                        AppLog.add("ФОКУС ВЕРНУЛСЯ после ${lostMs / 1000} с — восстанавливаю воспроизведение")
                        if (c.playbackState == androidx.media3.common.Player.STATE_IDLE) c.prepare()
                        if (c.playWhenReady) c.play()
                        if (lostMs >= 5_000L) verifyResumedAfterCall(c, app, queueGen)
                    }
                }
            }

            private fun verifyResumedAfterCall(c: MediaController, app: Context, gen: Int) {
                val posBefore = c.currentPosition.coerceAtLeast(0L)
                main.postDelayed({
                    if (gen != queueGen || !c.playWhenReady || c.mediaItemCount == 0) return@postDelayed
                    val stuck = c.playbackState == androidx.media3.common.Player.STATE_IDLE ||
                        c.playbackState == androidx.media3.common.Player.STATE_BUFFERING ||
                        (c.playbackState == androidx.media3.common.Player.STATE_READY && !c.isPlaying) ||
                        (c.currentPosition <= posBefore + 150L)
                    if (!stuck) return@postDelayed
                    AppLog.add("ПОСЛЕ ЗВОНКА поток завис на ${posBefore / 1000} с — переподключаю")
                    c.seekTo(posBefore)
                    c.prepare()
                    c.play()
                    main.postDelayed({
                        if (gen != queueGen || !c.playWhenReady || c.isPlaying) return@postDelayed
                        val item = currentQItem() ?: return@postDelayed
                        val resume = (position(c).takeIf { it > 0L } ?: posBefore).coerceAtLeast(0L)
                        AppLog.add("ПОСЛЕ ЗВОНКА повторный старт «${item.track.label}» с ${resume / 1000} с")
                        val idx = queue.indexOfFirst { Library.key(it.track) == Library.key(item.track) }.coerceAtLeast(0)
                        playQueue(app, if (queue.isNotEmpty()) queue else listOf(item), idx, openScreen = false, auto = false, resumePosition = resume)
                    }, 3_000L)
                }, 2_500L)
            }

            private var bufferingAt = 0L
            override fun onPlaybackStateChanged(state: Int) {
                if (state == androidx.media3.common.Player.STATE_READY) {
                    if (selectedSourceGeneration == queueGen && activeQueueGen == queueGen) selectedSourceGeneration = -1
                    sourceSwap?.let { swap ->
                        if (swap.generation == queueGen && c.currentMediaItemIndex == swap.index &&
                            c.currentMediaItem?.mediaId == swap.replacementId) {
                            if (!swap.positioned) {
                                swap.positioned = true
                                val target = sourceResumePosition(swap.position, c.duration)
                                if (target > 0L && c.isCurrentMediaItemSeekable) {
                                    c.seekTo(target)
                                    if (c.playbackState != androidx.media3.common.Player.STATE_READY) return
                                }
                            }
                            if (sourceSwap === swap) {
                                sourceSwap = null
                                Streams.pin(swap.track, swap.where,
                                    swap.where?.let { Streams.Option(swap.stream.source, swap.stream.title, it, swap.stream) })
                                c.playWhenReady = swap.play
                                cacheAndUpgrade(app, QItem(swap.track, sourceUrl = swap.track.url), swap.stream)
                            }
                        } else sourceSwap = null
                    }
                    fill(app, queueGen)
                    // Build 260: как только текущий трек готов — сразу прогреваем URL + HeadCache для index+1 и index+2.
                    val curIdx = playingIndex().coerceAtLeast(0)
                    val aheadTracks = queue.drop(curIdx + 1).take(2).map { it.track }
                    if (aheadTracks.isNotEmpty()) Streams.prefetchAhead(aheadTracks, warm = 2)
                }
                // Подгрузка посреди песни (сеть не успевает) — с какой секунды и сколько длилась.
                if (state == androidx.media3.common.Player.STATE_BUFFERING) {
                    val since = System.currentTimeMillis()
                    bufferingAt = since
                    val m = c.currentMediaItem?.mediaMetadata
                    val failedGen = activeQueueGen
                    if (c.currentPosition > 1500) AppLog.add("ПОДГРУЗКА началась на ${c.currentPosition / 1000} с «${m?.title}» из ${m?.extras?.getString(X_SOURCE)} (в запасе ${(c.bufferedPosition - c.currentPosition) / 1000} с)")
                    main.postDelayed({
                        if (bufferingAt == since && failedGen == queueGen && c.playbackState == androidx.media3.common.Player.STATE_BUFFERING &&
                            shouldRecoverStall(c.playWhenReady, m?.extras?.getBoolean(X_PREVIEW) == true && waitingFull != null,
                                c.bufferedPosition - c.currentPosition) &&
                            c.currentMediaItem?.mediaMetadata == m && requestedIndex == null) {
                            val t = Track(m?.title?.toString().orEmpty(), m?.artist?.toString().orEmpty(), cover = m?.artworkUri?.toString())
                            val key = Library.key(t)
                            val now = System.currentTimeMillis()
                            val attempt = recoveryAt.compute(key) { _, prev ->
                                if (prev == null || now - prev.first > 60_000L) now to 1 else prev.first to (prev.second + 1)
                            }!!
                            if (t.title.isNotBlank() && attempt.second <= 2) {
                                val failedItem = c.currentMediaItem
                                val failedUrl = failedItem?.requestMetadata?.mediaUri?.toString() ?: failedItem?.mediaId
                                AppLog.add("ДОЛГАЯ ПОДГРУЗКА «${t.label}» — ищу запасной источник")
                                Streams.forget(t)
                                Streams.blacklist(failedUrl, m?.extras?.getString(X_PAGE_URL))
                                worker.execute {
                                    val alternative = runCatching { Streams.resolve(t, force = true) }.getOrNull()
                                    if (alternative == null) {
                                        // Запасного источника нет — не висим в подгрузке навсегда, идём дальше.
                                        main.post {
                                            if (failedGen == queueGen && c.currentMediaItem == failedItem && requestedIndex == null &&
                                                !advanceAfterFailure(app, queueGen, t, "Источник завис на подгрузке.")) {
                                                Pending.set(t, loading = false, error = "Источник завис. Нажмите «Ещё раз».")
                                            }
                                        }
                                        return@execute
                                    }
                                    main.post {
                                        if (failedGen != queueGen || c.currentMediaItem != failedItem ||
                                            c.playbackState != androidx.media3.common.Player.STATE_BUFFERING ||
                                            !shouldRecoverStall(c.playWhenReady, false, c.bufferedPosition - c.currentPosition) ||
                                            requestedIndex != null) return@post
                                        val resume = position(c).takeIf { it > 0L } ?: lastPosition
                                        MediaCache.forget(t)
                                        HeadCache.drop(t)
                                        val i = queue.indexOfFirst { Library.key(it.track) == key }
                                        val items = if (i >= 0) queue else listOf(QItem(t))
                                        playQueue(app, items, i.coerceAtLeast(0), openScreen = false, auto = false,
                                            resumePosition = resume, replacement = alternative)
                                    }
                                }
                            }
                        }
                    }, if (c.currentPosition > 1500) 4500L else 10_000L)
                } else if (state == androidx.media3.common.Player.STATE_READY && bufferingAt > 0) {
                    val ms = System.currentTimeMillis() - bufferingAt; bufferingAt = 0
                    if (ms > 700 && c.currentPosition > 1500) AppLog.add("ПОДГРУЗКА закончилась: ждали ${ms / 100 / 10.0} с")
                } else if (state == androidx.media3.common.Player.STATE_ENDED) {
                    AppLog.add("ОЧЕРЕДЬ ПРОИГРЫВАТЕЛЯ КОНЧИЛАСЬ (следующая не была готова)")
                    learn(skipped = false, naturalEnd = true); current = null
                    if (c.currentMediaItem?.mediaMetadata?.extras?.getBoolean(X_PREVIEW) == true && waitingFull != null) {
                        Pending.set(waitingFull, loading = true, error = null)
                    } else if (!BtScenarios.manualPause && !Cast.isPlayingRemotely && skipTarget == null) {
                        if (c.hasNextMediaItem()) {
                            c.seekToNextMediaItem()
                            c.prepare()
                            c.play()
                        } else {
                            AppLog.add("АВТОПОДХВАТ ПОСЛЕ КОНЦА ОЧЕРЕДИ: запускаю дозагрузку продолжения")
                            requestedIndex = nextToAdd
                            if (filling && fillingTrack?.isDone != false && radioTask?.isDone != false) {
                                filling = false
                            }
                            fill(app, queueGen)
                            startWatchdog(app, queueGen, attempt = 0, delayMs = 8_000L)
                        }
                    }
                }
            }
        })
    }

    /** Что играет сейчас (ключ песни) — в списках у неё пляшут столбики. */
    @Volatile var nowPlayingKey: String? = null

    // Что играет и с какого момента — чтобы понять, дослушали песню или пролистнули.
    private var current: Track? = null
    private var listenedDuration = 0L


    /** Предпочтения: дослушано (больше 30 с) — нравится, переключено раньше — нет. В Ауре — живая перестройка очереди. */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun learn(skipped: Boolean, naturalEnd: Boolean) {
        val t = current?.takeIf { it.title.isNotBlank() && !it.artist.equals("Скачано") } ?: return
        val wasPrev = skipped && ignoreNextSkip
        if (wasPrev) ignoreNextSkip = false
        val listened = SoundDesk.elapsed()
        SoundDesk.record(t, listened)
        val finished = naturalEnd && Taste.completed(listened, listenedDuration)
        if (!wasPrev) {
            when {
                finished || listened >= 30_000 -> Taste.played(t, finished)
                // Перелистывание <3 с в поисках песни — не «не нравится», вкус не наказываем.
                skipped && listened >= 3_000 -> Taste.skipped(t)
            }
            // Алгоритм сам учится на серии скипов и дослушиваниях в любой очереди, не только в Ауре:
            // много пропусков подряд — стратегия меняется сама, без кнопок для пользователя.
            val strategyChanged = RecoAdapt.onSignal(listened, listenedDuration, skipped, finished)
            if (strategyChanged) AppLog.add("РЕКОМЕНДАЦИИ: серия пропусков — стратегия сама сменилась на ${RecoAdapt.strategy}")
        }
        // Спектральный портрет играющего трека — в скрытые теги песни (только если звучала хотя бы 30 с:
        // по трём секундам интро портрет врёт). В интерфейс скрытые теги не выводятся.
        val hidden = BeatSink.takeHiddenStats()
        val stats = hidden?.let { it.bpm to it.bass }
        if (listened >= 30_000 && hidden != null) { Tags.heardHidden(t, hidden); Thread { Tags.save() }.start() }
        val gen = queueGen
        val sess = auraSession
        if (!wasPrev && sess != null && auraGen == gen && currentGen == gen) {
            val pivoted = sess.onFeedback(
                t = t,
                skipped = skipped,
                listenedMs = listened,
                bpm = stats?.first ?: 0,
                bass = stats?.second ?: 0f,
                durationMs = listenedDuration,
            )
            rebalanceAuraQueue(App.instance, gen, pivoted)
        }
        current = null
        currentGen = -1
    }

    /** Записать в историю то, что начало играть (фрагменты — нет). */
    private fun remember(item: MediaItem) {
        val m = item.mediaMetadata
        val x = m.extras
        if (x?.getBoolean(X_PREVIEW) == true) return
        val title = m.title?.toString() ?: return
        val mime = x?.getString(X_LOCAL_MIME)
        val local = x?.getString(X_LOCAL_URI)?.takeIf { !it.startsWith("file:") }?.let { SavedFile(it, x.getString(X_LOCAL_NAME) ?: title, mime ?: "audio/mpeg") }
        val video = mime?.startsWith("video") == true || x?.getBoolean(X_VIDEO) == true
        History.add(History.Entry(
            Track(title, m.artist?.toString().orEmpty(), cover = m.artworkUri?.toString()),
            if (video) Kind.VIDEO else Kind.MUSIC,
            x?.getString(X_PAGE_URL), x?.getString(X_SOURCE_URL), local, System.currentTimeMillis(),
        ))
    }

    const val X_VIDEO = "video"

    /** Песня, для которой играет фрагмент и ещё ищется полная версия. */
    @Volatile private var waitingFull: Track? = null

    /** Есть ли следующая песня: уже в проигрывателе, в очереди или бесконечная Аура/радио. */
    fun hasNext(c: MediaController) = c.hasNextMediaItem() || nextToAdd < queue.size || radioGen == queueGen || auraGen == queueGen

    private fun cancelPendingSkip() {
        skipDispatch?.let(main::removeCallbacks)
        skipDispatch = null
        skipTarget = null
    }

    private fun cancelPendingQueueWork() {
        cancelPendingSkip()
        Streams.cancelActiveForeground()
        radioTask?.cancel(true)
        radioTask = null
        previewRefresh?.cancel(true)
        previewRefresh = null
        resolvingStart?.cancel(true)
        resolvingStart = null
        fillingTrack?.cancel(true)
        fillingTrack = null
    }

    internal fun nextUnpreparedIndex(next: Int, pending: Int?, last: Int): Int? =
        if (pending != null) (pending + 1).coerceAtMost(last).takeIf { it >= 0 } else next.takeIf { it in 0..last }

    internal fun hasStart(q: QItem) = q.local != null || MediaCache.has(q.track) ||
        (q.pageUrl == null && q.directUrl == null && HeadCache.entry(q.track)?.let(HeadCache::ready) == true)

    internal fun hasLink(q: QItem) = q.directUrl != null ||
        (q.pageUrl?.let { Streams.pageIfReady(it) } ?: if (q.pageUrl == null) Streams.cachedFor(q.track) else null) != null

    fun next(ctx: Context) {
        val app = ctx.applicationContext
        controller(app) { c ->
            val nowMs = android.os.SystemClock.elapsedRealtime()
            val dt = if (lastSkipTapMs > 0L) nowMs - lastSkipTapMs else RAPID_SKIP_DEBOUNCE_MS
            lastSkipTapMs = nowMs
            if (skipTarget == null && activeQueueGen == queueGen && requestedIndex == null && c.hasNextMediaItem()) {
                c.seekToNextMediaItem()
                c.play() // скип вправо = сразу играть, флоу не теряем
                return@controller
            }

            val target = nextUnpreparedIndex(nextToAdd, skipTarget, queue.lastIndex)
            if (target != null) {
                val gen = queueGen
                skipDispatch?.let(main::removeCallbacks)
                resolvingStart?.cancel(true)
                resolvingStart = null
                Streams.cancelActiveForeground()
                skipTarget = target
                Streams.busy()
                val q = queue[target]
                val ready = hasStart(q) || hasLink(q)
                // Мгновенно (0 мс) показываем целевой трек на экране плеера и мини-плеере при каждом тапе.
                Pending.set(q.track, loading = !ready, error = null)
                val dispatch = Runnable {
                    if (gen == queueGen && skipTarget == target && target in queue.indices) {
                        playQueue(app, queue, target, openScreen = false, auto = false,
                            retainHistory = retainHistoryGen == gen, keepAura = true)
                    } else cancelPendingSkip()
                }
                skipDispatch = dispatch
                // Прошлая песня не играет секунды после нажатия: не готова следующая — сразу пауза.
                if (!ready) runCatching { c.pause() }
                val delay = skipDelayMs(ready, dt)
                if (delay <= 0L) main.post(dispatch) else main.postDelayed(dispatch, delay)
            } else if (radioGen == queueGen || auraGen == queueGen || Settings.radio(app)) {
                requestedIndex = nextToAdd
                if (auraGen == queueGen) maybeRefillAura(app, queueGen, force = true) else radio(app, queueGen)
                startWatchdog(app, queueGen, attempt = 0, delayMs = 8_000L) // волна не пришла — сторож форсит ещё раз, а не тишина
            }
        }
    }

    fun hasPrevious(c: MediaController): Boolean {
        if (c.hasPreviousMediaItem() || startIndex > 0) return true
        if (synchronized(backStack) { backStack.isNotEmpty() }) return true
        val curKey = nowPlayingKey
        return History.all.any { it.kind == Kind.MUSIC && (curKey == null || Library.key(it.track) != curKey) }
    }

    internal fun pendingBack(pending:Int?, first:Int, active:Boolean):Int? =
        (pending ?: first.takeUnless { active })?.let { (it-1).coerceAtLeast(0) }

    fun previous(ctx: Context) = previous(ctx, restartCurrent = true)

    fun previous(ctx: Context, restartCurrent: Boolean) {
        val app = ctx.applicationContext
        controller(app) { c ->
            val currentPending = skipTarget
            if (currentPending != null && currentPending > 0 && currentPending - 1 in queue.indices) {
                val nowMs = android.os.SystemClock.elapsedRealtime()
                lastSkipTapMs = nowMs
                val gen = queueGen
                val target = currentPending - 1
                skipDispatch?.let(main::removeCallbacks)
                Streams.cancelActiveForeground()
                skipTarget = target
                val q = queue[target]
                val ready = hasStart(q) || hasLink(q)
                Pending.set(q.track, loading = !ready, error = null)
                val dispatch = Runnable {
                    if (gen == queueGen && skipTarget == target && target in queue.indices) {
                        playQueue(app, queue, target, openScreen = false, auto = false,
                            retainHistory = retainHistoryGen == gen, pushHistory = false, keepAura = true)
                    } else cancelPendingSkip()
                }
                skipDispatch = dispatch
                main.postDelayed(dispatch, if (ready) 80L else RAPID_SKIP_DEBOUNCE_MS)
                return@controller
            }
            val back = pendingBack(skipTarget,startIndex,activeQueueGen==queueGen)
            cancelPendingSkip()
            requestedIndex = null
            if(back!=null && back in queue.indices) {
                if(activeQueueGen!=queueGen || playingIndex()!=back) {
                    playQueue(app,queue,back,openScreen=false,auto=false,retainHistory=retainHistoryGen==queueGen,
                        pushHistory=false,keepAura=true)
                }
                return@controller
            }
            if (restartCurrent && c.currentPosition > 4_000L) {
                c.seekTo(0L)
                return@controller
            }
            if (c.hasPreviousMediaItem()) {
                ignoreNextSkip = true
                c.seekToPreviousMediaItem()
                return@controller
            }
            if (startIndex > 0 && startIndex - 1 < queue.size) {
                ignoreNextSkip = true
                playQueue(app, queue, startIndex - 1, openScreen = false, auto = false, retainHistory = retainHistoryGen == queueGen, pushHistory = false, keepAura = true)
                return@controller
            }
            val curKey = nowPlayingKey
            val prev = popBack(curKey) ?: History.all.firstOrNull {
                it.kind == Kind.MUSIC && (curKey == null || Library.key(it.track) != curKey)
            }?.let { e ->
                QItem(e.track, e.local ?: Library.localFor(e.track), e.sourceUrl, e.pageUrl)
            }
            if (prev != null) {
                playQueue(app, listOf(prev), 0, openScreen = false, auto = false, pushHistory = false)
            } else {
                c.seekTo(0L)
            }
        }
    }

    private const val READY_TRACKS = 6
    // Заранее разрешаем источник только ближайших треков, песни пачками не качаем и не кэшируем.
    internal fun aheadCount(metered:Boolean, kbps:Int, lowRam:Boolean, eco:Boolean=false):Int = when {
        eco -> 2 // батарея на исходе: готовим только следующий трек, без пачки запросов
        lowRam || metered || kbps < 4000 -> 3
        kbps >= 30000 -> 5
        else -> 4
    }

    private var aheadGen = -1
    private fun prefetchAhead(from: Int) {
        val count = runCatching {
            val ctx=App.instance
            val cm=ctx.getSystemService(android.net.ConnectivityManager::class.java)!!
            aheadCount(cm.isActiveNetworkMetered,cm.getNetworkCapabilities(cm.activeNetwork)?.linkDownstreamBandwidthKbps ?: 0,
                ctx.getSystemService(android.app.ActivityManager::class.java)?.isLowRamDevice == true,
                BatteryEcoMode.isEcoActive(ctx))
        }.getOrDefault(5)
        val next = queue.asSequence().drop(from).take(count).toList().filter { it.local == null && it.directUrl == null && !MediaCache.has(it.track) }
        val unresolved = next.filter { q ->
            val head = HeadCache.entry(q.track).takeIf { q.pageUrl == null }
            if (head != null && !HeadCache.ready(head)) HeadCache.resolveAsync(head)
            head == null
        }
        Streams.prefetchAhead(unresolved.filter { it.pageUrl == null }.map { it.track }, if(count>=10) 7 else if(count>=7) 5 else 3)
        next.mapNotNull { q -> q.pageUrl?.let { Triple(it, Describe.site(it), q.track.title) } }
            .forEach { (u, site, title) -> Ytdlp.inBackground { Streams.prefetchPage(u, site, title) } }
        // Прогреваем обложки соседних треков для мгновенного отображения в карусели плеера.
        val snap = queue
        for (i in (from - 1)..(from + 2)) {
            val t = snap.getOrNull(i)?.track ?: continue
            if (t.cover.isNullOrBlank() && Images.cachedArtworkUrl(t) == null) {
                Images.resolveCover(t) {}
            }
        }
    }

    /** Другая очередь (файлы, видео): старая больше не продолжается и не включает радио. */
    private fun resetQueue() {
        cancelPendingQueueWork()
        queueGen++
        auraGen = -1
        auraSession = null
        auraWaveGen = -1
        preparedNext?.second?.cancel(true)
        preparedNext = null
        sourceSwap = null
        queue = emptyList()
        requestedIndex = null
        nextToAdd = 0
        filling = false
    }

    /** Перестраивает ещё не добавленный хвост очереди Ауры на лету под текущее настроение (вызывать только с main thread). */
    private fun rebalanceAuraQueue(app: Context, gen: Int, pivoted: Boolean) {
        val sess = auraSession ?: return
        if (gen != queueGen || gen != auraGen) return
        val reorderFrom = (if (filling) nextToAdd + 1 else nextToAdd).coerceAtMost(queue.size)
        if (reorderFrom < queue.size) {
            val head = queue.take(reorderFrom)
            val newTail = sess.rebalance(queue.drop(reorderFrom)) { it.track }
            queue = head + newTail
            if (!filling) {
                preparedNext?.second?.cancel(true)
                preparedNext = null
                prefetchAhead(nextToAdd)
            }
            AppLog.add("АУРА АДАПТАЦИЯ${if (pivoted) " (смена волны!)" else ""}: ${sess.moodSummary()}")
        }
        maybeRefillAura(app, gen, force = pivoted)
    }

    /** Применяет живые настройки «Ауры дня» (AuraTuner) прямо к текущей волне. */
    fun applyAuraTuning(app: Context, cfg: AuraTuner.Config): Boolean {
        val sess = auraSession ?: return false
        if (queueGen != auraGen) return false
        sess.setTuning(cfg)
        val gen = queueGen
        main.post {
            if (gen != queueGen || gen != auraGen || sess !== auraSession) return@post
            val c = hooked
            if (c != null && activeQueueGen == gen && sourceSwap == null && skipTarget == null &&
                requestedIndex == null && c.currentMediaItem != null && c.mediaMetadata.extras?.getBoolean(X_PREVIEW) != true) {
                val cursor = playingIndex()
                if (cursor >= 0) {
                    // Remove only the already buffered future. Never seek or replace the playing item.
                    ++fillTicket
                    fillingTrack?.cancel(true)
                    fillingTrack = null
                    filling = false
                    nextToAdd = cursor + 1
                    if (c.currentMediaItemIndex + 1 < c.mediaItemCount)
                        c.removeMediaItems(c.currentMediaItemIndex + 1, c.mediaItemCount)
                }
            }
            rebalanceAuraQueue(app.applicationContext, gen, pivoted = true)
            fill(app.applicationContext, gen)
        }
        return true
    }

    /** Вставить песню сразу после текущей («Играть следующим»). */
    fun playNext(app: Context, item: QItem) {
        val ctx = app.applicationContext
        main.post {
            if (queue.isEmpty()) {
                playQueue(ctx, listOf(item), 0, openScreen = false)
                return@post
            }
            val insertAt = nextToAdd.coerceIn(0, queue.size)
            val m = queue.toMutableList()
            m.add(insertAt, item)
            queue = m
            preparedNext?.second?.cancel(true)
            preparedNext = null
            prefetchAhead(insertAt)
        }
    }

    /** Добавить песню в конец очереди («В очередь» из быстрого меню). */
    fun addToQueue(app: Context, item: QItem) {
        val ctx = app.applicationContext
        main.post {
            if (queue.isEmpty()) {
                playQueue(ctx, listOf(item), 0, openScreen = false)
                return@post
            }
            queue = queue + item
            prefetchAhead(queue.lastIndex)
        }
    }

    /** Чистая JVM-функции получения предыдущего и следующего трека из списка. */
    internal fun adjacentFrom(list: List<Track>, currentIdx: Int): Pair<Track?, Track?> {
        if (list.isEmpty() || currentIdx !in list.indices) return null to null
        return list.getOrNull(currentIdx - 1) to list.getOrNull(currentIdx + 1)
    }

    /** Предыдущий и следующий треки относительно текущей позиции (для карусели обложек). */
    fun adjacentTracks(): Pair<Track?, Track?> {
        val snap = queue
        if (snap.isEmpty()) return null to null
        val idx = skipTarget ?: playingIndex().takeIf { it >= 0 } ?: (nextToAdd - 1)
        return adjacentFrom(snap.map { it.track }, idx)
    }

    /** Текущий элемент очереди (или null, если очередь пуста). */
    fun currentItem(): QItem? =
        if (queue.isEmpty()) null else queue.getOrNull((playingIndex().takeIf { it >= 0 } ?: (nextToAdd - 1)).coerceIn(0, queue.lastIndex))

    /** Переключить воспроизведение / паузу (для виджета рабочего стола). */
    fun togglePlayPause(ctx: Context) {
        controller(ctx.applicationContext) { c ->
            when {
                c.isPlaying -> c.pause()
                // Плеер мёртв (ошибка/пусто/конец), а очередь есть — перезапуск, а не play() в пустоту.
                queue.isNotEmpty() && (c.mediaItemCount == 0 || c.playerError != null ||
                    c.playbackState == androidx.media3.common.Player.STATE_IDLE ||
                    c.playbackState == androidx.media3.common.Player.STATE_ENDED) -> {
                    ensureForegroundService(ctx)
                    retry(ctx)
                }
                else -> {
                    ensureForegroundService(ctx)
                    c.play()
                }
            }
        }
    }

    private fun playingIndex(): Int {
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) return -1
        val key = nowPlayingKey ?: return -1
        val c = hooked ?: return -1
        val estimate = nextToAdd - (c.mediaItemCount - c.currentMediaItemIndex)
        if (estimate in queue.indices && Library.key(queue[estimate].track) == key) return estimate
        return (minOf(nextToAdd, queue.size)-1 downTo 0).firstOrNull { Library.key(queue[it].track) == key } ?: -1
    }

    /** Снимок текущей очереди для экрана «Очередь воспроизведения». */
    fun queueSnapshot(): Pair<Int, List<QItem>> {
        val cur = (playingIndex().takeIf { it >= 0 } ?: (nextToAdd - 1)).coerceIn(0, (queue.size - 1).coerceAtLeast(0))
        return cur to queue.toList()
    }

    fun jumpToQueueIndex(app: Context, idx: Int) {
        if (idx !in queue.indices) return
        val keepAura = auraGen == queueGen
        playQueue(app.applicationContext, queue, idx, openScreen = false, auto = false, keepAura = keepAura)
    }

    fun moveInQueue(from: Int, to: Int) {
        main.post {
            if (from !in queue.indices || to !in queue.indices || from == to) return@post
            val m = queue.toMutableList()
            val it = m.removeAt(from)
            m.add(to, it)
            queue = m
        }
    }

    fun removeFromQueue(idx: Int) {
        main.post {
            if (idx !in queue.indices) return@post
            val m = queue.toMutableList()
            m.removeAt(idx)
            queue = m
            if (idx < nextToAdd) nextToAdd = (nextToAdd - 1).coerceAtLeast(0)
        }
    }

    // ---- Плавные DJ-переходы (AutoMix / Crossfade) ----
    private var crossfadeTickPosted = false
    private var crossfadeRampStartMs = 0L

    private fun rampInIfCrossfade(app: Context, c: MediaController) {
        val cfSec = Settings.crossfadeSec(app)
        if (cfSec <= 0) return
        crossfadeRampStartMs = android.os.SystemClock.elapsedRealtime()
        c.volume = 0.2f
    }

    private fun ensureCrossfadeMonitor(app: Context, c: MediaController) {
        if (crossfadeTickPosted) return
        crossfadeTickPosted = true
        val task = object : Runnable {
            override fun run() {
                if(hooked !== c || !c.isConnected) { crossfadeTickPosted=false; return }
                val cfSec = Settings.crossfadeSec(app)
                if (AudioFocusGuard.isDucked) {
                    // Не перезаписываем громкость, пока аудиосистема приглушила поток.
                    main.postDelayed(this, 900L)
                    return
                }
                if (cfSec <= 0 || !c.isPlaying || SleepTimer.isActive()) {
                    if (!SleepTimer.isActive() && c.volume < 0.99f) c.volume = 1f
                    crossfadeTickPosted = false
                    return
                }
                val now = android.os.SystemClock.elapsedRealtime()
                val dur = duration(c)
                val pos = position(c)
                val rem = if (dur > 0) dur - pos else Long.MAX_VALUE
                val cfMs = transitionMs(cfSec,dur,c.hasNextMediaItem(),c.mediaMetadata.extras?.getBoolean(X_PREVIEW)==true)
                val rampingIn = crossfadeRampStartMs > 0L && now - crossfadeRampStartMs < 1200L
                val curve = Settings.crossfadeCurve(app)
                val vol = when {
                    rampingIn -> {
                        val f = (now - crossfadeRampStartMs) / 1200f
                        CrossfadeGain.fadeIn(f, curve, minVol = 0.14f)
                    }
                    cfMs > 0 && dur > cfMs * 2 && rem in 1L..cfMs -> {
                        crossfadeRampStartMs = 0L
                        CrossfadeGain.fadeOut(rem.toFloat() / cfMs.toFloat(), curve, minVol = 0.14f)
                    }
                    else -> {
                        crossfadeRampStartMs = 0L
                        1f
                    }
                }
                if (kotlin.math.abs(c.volume - vol) > 0.02f) c.volume = vol
                val sleepMs = if(cfMs==0L && !rampingIn) 900L else computeCrossfadeSleepMs(dur, pos, cfMs, rampingIn)
                main.postDelayed(this, sleepMs)
            }
        }
        main.postDelayed(task, 250L)
    }

    internal fun transitionMs(seconds:Int,duration:Long,ready:Boolean,preview:Boolean):Long =
        if (!ready || preview || duration < 15000L) 0L
        else minOf(seconds.coerceIn(0,8)*1000L,duration/12)

    internal fun computeCrossfadeSleepMs(durMs: Long, posMs: Long, cfMs: Long, rampingIn: Boolean): Long {
        if (rampingIn || cfMs <= 0L) return 180L
        if (durMs <= 0L) return 2_000L
        val rem = durMs - posMs
        return if (rem > cfMs + 1500L) {
            (rem - cfMs - 800L).coerceIn(500L, 15_000L)
        } else {
            180L
        }
    }

    /**
     * Заблаговременная бесконечная подкачка новой волны Ауры (в отдельном потоке, не блокируя queueWorker).
     * Срабатывает, когда впереди осталось <= 8 треков или после Mood Pivot.
     */
    private fun maybeRefillAura(app: Context, gen: Int, force: Boolean = false) {
        val sess = auraSession ?: return
        if (gen != queueGen || gen != auraGen) return
        val remaining = queue.size - nextToAdd
        if (!force && remaining > 8) return
        if (auraWaveGen == gen) return
        val now = System.currentTimeMillis()
        if (!force && now - auraWaveFailAt < 15_000L) return
        auraWaveGen = gen
        auraWavePool.execute {
            val wave = runCatching { AuraDay.nextWave(app, sess, count = 25) }.getOrDefault(emptyList())
            main.post {
                if (gen != queueGen || gen != auraGen) return@post
                auraWaveGen = -1
                if (wave.isEmpty()) {
                    if (sess.tuning.strict && nextToAdd >= queue.size) {
                        android.widget.Toast.makeText(app,"Нет совпадений. Ослабьте фильтры ауры",android.widget.Toast.LENGTH_SHORT).show()
                        return@post
                    }
                    auraWaveFailAt = System.currentTimeMillis()
                    main.postDelayed({ if (gen == queueGen && gen == auraGen) maybeRefillAura(app, gen) }, 15_000L)
                    return@post
                }
                val filtered = wave.filter { !sess.isMuted(it) }
                if (filtered.isEmpty()) return@post
                sess.markSeen(filtered)
                val added = filtered.map { QItem(it, Library.localFor(it), it.url) }
                val reorderFrom = (if (filling) nextToAdd + 1 else nextToAdd).coerceAtMost(queue.size)
                val head = queue.take(reorderFrom)
                val combinedTail = sess.rebalance(queue.drop(reorderFrom) + added) { it.track }
                queue = head + combinedTail
                fill(app, gen)
            }
        }
    }

    private var radioGen = -1 // для какой очереди уже искали радио (чтобы не искать по кругу)

    internal fun fromCar(ctx:Context, tracks:List<Track>, index:Int):com.google.common.util.concurrent.ListenableFuture<MutableList<MediaItem>> {
        val result = com.google.common.util.concurrent.SettableFuture.create<MutableList<MediaItem>>()
        val app = ctx.applicationContext
        val expected = queueGen
        val ticket = ++carRequest
        val task = worker.submit {
            try {
                val selected = tracks[index]
                val q = QItem(selected,Library.localFor(selected),selected.url)
                val first = requireNotNull(queueItem(q)) { "Источник недоступен" }
                val list = tracks.map { QItem(it,Library.localFor(it),it.url) }
                main.post {
                    if (expected!=queueGen || ticket!=carRequest || result.isCancelled) result.cancel(false)
                    else {
                        resetQueue()
                        queue = list
                        startIndex = index
                        nextToAdd = index+1
                        activeQueueGen = queueGen
                        controller(app) { c -> if (queueGen==activeQueueGen && c.playbackState==androidx.media3.common.Player.STATE_READY) fill(app,queueGen) }
                        result.set(mutableListOf(first))
                    }
                }
            } catch (e:Exception) { result.setException(e) }
        }
        result.addListener({ if(result.isCancelled) task.cancel(true) },com.google.common.util.concurrent.MoreExecutors.directExecutor())
        main.postDelayed({ if(!result.isDone) result.cancel(true) },30000)
        return result
    }
    private var carRequest = 0L

    private fun queueItem(q: QItem, cacheIn: Context? = null): MediaItem? {
        return q.local?.let { item(it).withTrack(q.track) }
            ?: MediaCache.fileFor(q.track)?.let { cachedItem(q, it) }
            ?: (if (q.pageUrl == null && q.directUrl == null) HeadCache.entry(q.track)?.takeIf(HeadCache::ready)?.let { headItem(q, it) } else null)
            ?: runCatching {
                Ytdlp.inBackground { resolve(q, preferHighQuality = true) }.also { stream ->
                    cacheIn?.let {
                        SeekableStreamDataSource.prefetch(it, stream.url)
                        cacheAndUpgrade(it, q, stream)
                    }
                }.let { streamItem(q, it) }
            }.getOrNull() // не нашлась — пропускаем
    }

    private fun fill(app: Context, gen: Int) {
        if (skipTarget != null || sourceSwap != null || filling || gen != queueGen || gen != activeQueueGen) return
        val c = hooked ?: return
        if (requestedIndex == null && c.playbackState in setOf(
                androidx.media3.common.Player.STATE_IDLE, androidx.media3.common.Player.STATE_BUFFERING,
            )) return
        if (waitingFull != null && c.mediaMetadata.extras?.getBoolean(X_PREVIEW) == true && requestedIndex == null) return
        val isAura = gen == auraGen
        if (isAura && queue.size - nextToAdd <= 8) maybeRefillAura(app, gen)
        val readyLimit = if (isAura) 5 else READY_TRACKS
        if (requestedIndex == null && c.mediaItemCount - 1 - c.currentMediaItemIndex >= readyLimit) return
        if (nextToAdd >= queue.size) {
            if (isAura) { maybeRefillAura(app, gen, force = true); return }
            return radio(app, gen)
        }
        val index = nextToAdd
        val q = queue[index]
        val prepared = preparedNext?.takeIf { it.first == index }?.second
        filling = true
        val ticket = ++fillTicket
        fillingTrack = queueWorker.submit {
            if (gen != queueGen) return@submit
            val item = if (prepared != null) runCatching { prepared.get() }.getOrNull()
                else queueItem(q, app)
            main.post {
                if (gen != queueGen || ticket != fillTicket) return@post
                fillingTrack = null
                filling = false
                if (sourceSwap != null) return@post
                if (prepared != null) preparedNext = null
                nextToAdd++
                prefetchAhead(nextToAdd) // окно подготовки сдвигается вместе с очередью
                if (item != null) {
                    c.addMediaItem(item)
                    val elapsedTap = if (tapAt > 0L) System.currentTimeMillis() - tapAt else Long.MAX_VALUE
                    // Автопереход на добавленный трек — если прошлый доиграл (STATE_ENDED),
                    // но никогда на STATE_IDLE и не в первые 1.5 с после нажатия на новую песню.
                    val stalled = skipTarget == null && shouldAutoAdvanceOnFill(c.playbackState, c.currentMediaItemIndex, c.mediaItemCount, elapsedTap)
                    val selected = requestedIndex?.let { index >= it } == true
                    if (selected) requestedIndex = null
                    if (selected || stalled) {
                        c.seekToDefaultPosition(c.mediaItemCount - 1)
                        if (c.playbackState == androidx.media3.common.Player.STATE_IDLE ||
                            c.playbackState == androidx.media3.common.Player.STATE_ENDED) {
                            c.prepare()
                        }
                        if (!BtScenarios.manualPause) c.play()
                    }
                }
                if (nextToAdd >= queue.size && !isAura && !Settings.radio(app)) requestedIndex = null
                fill(app, gen)
            }
        }
    }

    internal fun shouldAutoAdvanceOnFill(
        playbackState: Int,
        currentIndex: Int,
        newMediaItemCount: Int,
        elapsedSinceTapMs: Long,
    ): Boolean =
        playbackState == androidx.media3.common.Player.STATE_ENDED &&
            newMediaItemCount >= 2 &&
            currentIndex < newMediaItemCount - 1 &&
            elapsedSinceTapMs >= 1_500L

    /**
     * Очередь заканчивается — продолжаем музыкой по вкусу, а не радио последней песни.
     * Микс семян по квотам: последняя песня — только четверть, остальное — профиль сессии
     * (частые артисты очереди), любимые артисты и немного открытий. Выключается в настройках.
     */
    private fun radio(app: Context, gen: Int) {
        if (queue.isEmpty() || radioGen == gen || !Settings.radio(app)) return
        radioGen = gen
        filling = true
        val played = queue.map { it.track }
        val last = queue.last().track
        // Профиль сессии: артисты, которые реально звучали в этой очереди чаще других (кроме последнего).
        val sessionArtists = played.dropLast(1).filter { it.artist.isNotBlank() }
            .groupingBy { Library.mainArtist(it.artist).lowercase() }.eachCount()
            .entries.sortedByDescending { it.value }
            .mapNotNull { (key, _) -> played.firstOrNull { Library.mainArtist(it.artist).lowercase() == key } }
            .filter { Library.mainArtist(it.artist).lowercase() != Library.mainArtist(last.artist).lowercase() }
            .take(2)
        val favArtists = Taste.favoriteArtists(8).shuffled()
            .filter { name -> played.none { Library.mainArtist(it.artist).equals(name, true) } }
            .take(3).map { Track(it, it) }
        // Соседи по совместным прослушиваниям: кто реально звучал рядом с любимыми в истории.
        val historySessions = History.all.filter { it.kind == Kind.MUSIC }
            .sortedBy { it.time }.map { it.track.artist }
            .chunked(20)
        val coArtists = favArtists.flatMap { RecoAdapt.coListeningArtists(it.artist, historySessions, 2) }
            .distinct().filter { name -> played.none { Library.mainArtist(it.artist).equals(name, true) } }
            .take(2).map { Track(it, it) }
        // Квоты задаёт текущая стратегия RecoAdapt: после серии скипов последняя песня и сессия
        // получают меньше, любимые/профиль/открытия — больше. Алгоритм переключился сам.
        val st = RecoAdapt.strategy
        val seeds = ArrayList<Pair<Track, Int>>()
        if (last.artist.isNotBlank() && st.last > 0) seeds += last to st.last
        val sessionSeeds = (sessionArtists + coArtists).distinctBy { Library.mainArtist(it.artist).lowercase() }
        if (sessionSeeds.isNotEmpty() && st.session > 0) {
            val per = maxOf(1, st.session / sessionSeeds.size)
            sessionSeeds.forEachIndexed { i, t -> seeds += t to if (i == 0) st.session - per * (sessionSeeds.size - 1) else per }
        }
        if (favArtists.isNotEmpty() && st.favorites > 0) {
            val per = maxOf(1, st.favorites / favArtists.size)
            favArtists.forEachIndexed { i, t -> seeds += t to if (i == 0) st.favorites - per * (favArtists.size - 1) else per }
        }
        radioTask = queueWorker.submit {
            // Радио семян запрашиваем параллельно: скорость важнее, ждать по очереди не будем.
            val pool = java.util.concurrent.Executors.newFixedThreadPool(4)
            val lists = try {
                seeds.map { (seed, quota) ->
                    pool.submit<Pair<List<Track>, Int>> {
                        runCatching { Catalog.radio(seed, played) }.getOrDefault(emptyList()) to quota
                    }
                }.map { f -> runCatching { f.get(12, java.util.concurrent.TimeUnit.SECONDS) }.getOrDefault(emptyList<Track>() to 0) }
            } finally { pool.shutdownNow() }
            if (gen != queueGen) return@submit
            val seen = played.map { Library.key(it) }.toHashSet()
            // Открытия вне текущего вкуса: подборка по профилю, а не по последнему треку.
            val discoveries = runCatching { Recs.today(app, 30) }.getOrDefault(emptyList())
                .filter { seen.add(Library.key(it)) && !Taste.disliked(it) }.shuffled().take(6)
            var more = Reco.blend(lists + (discoveries to RecoAdapt.strategy.discoveries), limit = 15, maxPerArtist = RecoAdapt.maxPerArtist())
                .filter { Library.key(it) !in played.map(Library::key).toHashSet() }
            more = Reco.spacedCap(more, maxPerArtist = RecoAdapt.maxPerArtist(), minGap = 3)
            var from = seeds.joinToString(", ") { it.first.artist }
            // Совсем ничего — популярное, чтобы музыка не обрывалась.
            if (more.isEmpty()) {
                val seen2 = played.map { Library.key(it) }.toHashSet()
                more = runCatching { Catalog.chartRu() + Catalog.chartWorld() }.getOrDefault(emptyList())
                    .filter { seen2.add(Library.key(it)) && !Taste.disliked(it) }.shuffled().take(15)
                if (more.isNotEmpty()) from = "популярное"
            }
            main.post {
                if (gen != queueGen) return@post
                filling = false
                if (more.isEmpty()) {
                    // Сеть не ответила — пробуем ещё раз через 15 с, пока очередь та же.
                    AppLog.add("РАДИО: продолжение не нашлось (нет сети?) — повтор через 15 с")
                    main.postDelayed({ if (gen == queueGen) { radioGen = -1; fill(app, gen) } }, 15_000)
                    return@post
                }
                AppLog.add("РАДИО: +${more.size} песен (микс: $from)")
                queue = queue + more.map { QItem(it, Library.localFor(it), it.url) }
                radioGen = -1 // и дальше — когда закончится и это
                fill(app, gen)
            }
        }
    }

    private fun MediaItem.withTrack(t: Track): MediaItem = buildUpon().setMediaMetadata(
        mediaMetadata.buildUpon().setTitle(t.title).setArtist(t.artist.ifEmpty { null }).build()
    ).build()

    private fun meta(q: QItem, source: String, spare: String? = null, extra: android.os.Bundle.() -> Unit = {}): MediaMetadata {
        // Нет обложки у песни — берём кэшированную HD-обложку или картинку записи с площадки.
        val cover = q.track.cover?.takeUnless(Images::isLogoCover)
            ?: Images.cachedArtworkUrl(q.track)
            ?: LinkCache.get(q.track)?.track?.cover?.takeUnless(Images::isLogoCover)
            ?: spare?.takeIf { it.startsWith("http") && !Images.isLogoCover(it) }
        return MediaMetadata.Builder()
            .setTitle(q.track.title)
            .setArtist(q.track.artist.ifEmpty { null })
            .setArtworkUri(cover?.let(Uri::parse))
            // Подпись отличается у фрагмента и полной версии — так проигрыватель замечает смену и обновляет экран.
            .setSubtitle(if (source == "фрагмента") "Фрагмент" else source)
            .setExtras(android.os.Bundle().apply {
                putString(X_SOURCE, source)
                putBoolean(X_EXPLICIT, q.track.explicit)
                putInt(X_TRACK_DURATION, q.track.durationSec)
                putString(X_SOURCE_URL, q.sourceUrl ?: q.track.url)
                extra()
            })
            .build()
    }

    private fun streamItem(q: QItem, s: StreamInfo): MediaItem = MediaItem.Builder()
        .setUri(s.url).setMediaId(s.url)
        .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(Uri.parse(s.url)).build())
        .setMediaMetadata(meta(q, s.source, s.cover) { putString(X_PAGE_URL, s.pageUrl) })
        .build()

    /** Мгновенный старт: начало с телефона, продолжение той же записи — из сети. */
    private fun headItem(q: QItem, e: HeadCache.Entry): MediaItem = MediaItem.Builder()
        .setUri(e.uri).setMediaId(e.uri.toString())
        .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(e.uri).build())
        .setMediaMetadata(meta(q, e.label.ifBlank { "интернета" }) { putBoolean(X_HEAD, true); if (e.where.startsWith("http")) putString(X_PAGE_URL, e.where) })
        .build()

    private fun cachedItem(q: QItem, f: java.io.File): MediaItem {
        val uri = Uri.fromFile(f)
        return MediaItem.Builder().setUri(uri).setMediaId(uri.toString())
            .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(uri).build())
            .setMediaMetadata(meta(q, "памяти") { putString(X_LOCAL_URI, uri.toString()); putString(X_LOCAL_MIME, "audio/" + f.extension) })
            .build()
    }

    private fun previewItem(q: QItem, url: String): MediaItem = MediaItem.Builder()
        .setUri(url).setMediaId(url)
        // Фрагмент заканчиваем чуть раньше его конца — там бывает затухание; дальше бесшовно идёт полная версия.
        .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setEndPositionMs(PREVIEW_END_MS).build())
        .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(Uri.parse(url)).build())
        .setMediaMetadata(meta(q, "фрагмента") { putBoolean(X_PREVIEW, true) })
        .build()

    /** Посмотреть видео из истории снова (если файла на телефоне нет): ссылка на поток — через yt-dlp. */
    fun playVideoPage(ctx: Context, pageUrl: String, title: String) {
        val app = ctx.applicationContext
        resetQueue()
        ctx.startActivity(Intent(ctx, PlayerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        worker.execute {
            val url = Downloader.videoStreamOf(pageUrl) ?: return@execute
            val item = MediaItem.Builder().setUri(url).setMediaId(url)
                .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(Uri.parse(url)).build())
                .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setExtras(android.os.Bundle().apply {
                    putBoolean(X_VIDEO, true); putString(X_PAGE_URL, pageUrl)
                }).build())
                .build()
            main.post { controller(app) { c -> c.setMediaItem(item); c.prepare(); c.play() } }
        }
    }

    /**
     * Слушать/смотреть, пока идёт загрузка: играем прямо из интернета по ссылке, которую дал yt-dlp.
     * Для видео с двумя потоками (картинка + звук) вторую ссылку передаём проигрывателю — он склеит их сам.
     */
    fun playStream(ctx: Context, job: Job) {
        val urls = job.stream
        if (urls.isEmpty()) return
        ensureForegroundService(ctx)
        resetQueue()
        Pending.set(null, loading = false, error = null)
        val video = job.kind == Kind.VIDEO
        val main = urls.first()
        val extras = android.os.Bundle().apply { if (urls.size > 1) putString(EXTRA_AUDIO_URL, urls[1]) }
        val metaExtras = android.os.Bundle().apply { putBoolean(X_VIDEO, video); putString(X_PAGE_URL, job.url); putString(X_SOURCE, job.site) }
        val parts = job.title.split(" — ", limit = 2)
        val item = MediaItem.Builder()
            .setUri(main)
            .setMediaId(main)
            .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(Uri.parse(main)).setExtras(extras).build())
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(if (parts.size == 2) parts[1] else job.title)
                    .setArtist(if (parts.size == 2) parts[0] else job.site)
                    .setExtras(metaExtras)
                    .build()
            )
            .build()
        controller(ctx) { c ->
            c.setMediaItem(item)
            c.prepare()
            c.play()
        }
        if (video) ctx.startActivity(Intent(ctx, PlayerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Играть очередь: [files] с позиции [start]. Видео сразу открывает экран проигрывателя. */
    fun play(ctx: Context, files: List<Pair<SavedFile, String?>>, start: Int) {
        if (files.isEmpty()) return
        ensureForegroundService(ctx)
        resetQueue()
        Pending.set(null, loading = false, error = null)
        controller(ctx) { c ->
            c.setMediaItems(files.map { (f, album) -> item(f, album) }, start.coerceIn(0, files.lastIndex), 0L)
            c.prepare()
            c.play()
        }
        if (isVideo(files[start.coerceIn(0, files.lastIndex)].first)) {
            ctx.startActivity(Intent(ctx, PlayerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}
