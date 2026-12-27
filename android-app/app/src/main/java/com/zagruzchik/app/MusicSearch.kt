package com.zagruzchik.app

import org.json.JSONObject
import java.util.concurrent.*

/**
 * Поиск песен по названию через открытые API (Deezer, Apple/iTunes) — без ключей, быстро.
 * Возвращает треки с обложкой и длительностью; дальше их можно сразу слушать или скачать.
 */
object MusicSearch {
    /** Найденный вариант аудиопотока от внешнего источника (Audius и др.). */
    data class Option(
        val title: String,
        val artist: String,
        val durationSec: Int = 0,
        val url: String,
        val cover: String? = null,
        val source: String = "",
        val bitrateKbps: Int = 0,
    )

    private const val SEARCH_TTL_MS = 10 * 60_000L
    private val searchCache = object : LinkedHashMap<String, Pair<Long, List<Track>>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, List<Track>>>) = size > 50
    }

    private val catalogsPool = ThreadPoolExecutor(6,6,30,TimeUnit.SECONDS,
        ArrayBlockingQueue(18), ThreadPoolExecutor.AbortPolicy()).apply { allowCoreThreadTimeOut(true) }

    internal fun parallelCatalogs(tasks: List<() -> List<Track>>): List<List<Track>> {
        val results = MutableList(tasks.size) { emptyList<Track>() }
        val completion = ExecutorCompletionService<Pair<Int,List<Track>>>(catalogsPool)
        val jobs = tasks.mapIndexedNotNull { i, fetch ->
            try { completion.submit(Callable { i to runCatching(fetch).getOrDefault(emptyList()) }) }
            catch (_: RejectedExecutionException) { null }
        }
        var deadline = System.nanoTime() + 4500000000L
        try {
            for (n in jobs.indices) {
                val next = completion.poll((deadline-System.nanoTime()).coerceAtLeast(0),TimeUnit.NANOSECONDS) ?: break
                val (i,items) = next.get()
                results[i] = items
                if (i < 2 && items.isNotEmpty())
                    deadline = minOf(deadline,System.nanoTime() + if (items.size >= 6) 350000000L else 950000000L)
            }
        } finally { jobs.forEach { if (!it.isDone) it.cancel(true) } }
        return results
    }

    internal fun tokenMatches(token: String, words: List<String>): Boolean {
        if (words.any { it.contains(token) }) return true
        if (token.length < 5) return false
        return words.any { word ->
            if (Match.sound(word) == Match.sound(token)) return@any true
            if (kotlin.math.abs(word.length-token.length) > 1) return@any false
            val a = if (word.length >= token.length) word else token
            val b = if (word.length >= token.length) token else word
            val i = b.indices.firstOrNull { a[it] != b[it] } ?: return@any true
            a.substring(i+1) == b.substring(if (a.length == b.length) i+1 else i)
        }
    }

    fun search(query: String, limit: Int = 20): List<Track> {
        val q = query.trim()
        if (q.length < 2) return emptyList()
        val cacheKey = "${q.lowercase()}|$limit"
        val now = System.currentTimeMillis()
        synchronized(searchCache) {
            searchCache[cacheKey]?.let { (ts, list) -> if (now - ts < SEARCH_TTL_MS) return list }
        }
        val qw = Match.norm(q).split(' ').filter { it.length > 1 }
        val lookups = listOf<() -> List<Track>>({ deezer(q,limit) }, { apple(q,limit) }) +
            if (qw.size >= 3) listOf({ lrclib(q,8) }) else emptyList()
        val catalogs = parallelCatalogs(lookups)
        val deezer = catalogs[0]
        val apple = catalogs[1]
        val byLyrics = catalogs.getOrNull(2) ?: if (deezer.isEmpty() && apple.isEmpty() && qw.isNotEmpty())
            runCatching { lrclib(q,8) }.getOrDefault(emptyList()) else emptyList()
        // Без повторов: одна и та же песня из двух каталогов показывается один раз.
        // Каталоги сами ставят переделки (Piano, Remix…) выше оригинала — пересортировываем:
        // оригинал выше переделок, версия без цензуры выше «чистой», порядок каталога — при равенстве.
        fun coverage(t: Track): Double {
            if (qw.isEmpty()) return 1.0
            val hay = Match.norm(t.title + " " + t.artist).split(' ')
            return qw.count { tokenMatches(it,hay) }.toDouble() / qw.size
        }
        // Главное — похожесть на запрос; дальше оригинал выше переделок, без цензуры — чуть выше.
        val ranked = (deezer + apple).withIndex().sortedByDescending { (i, t) ->
            3.0 * coverage(t) - 1.5 * Match.versionPenaltyWords(t.title, q).size +
                (if (t.explicit || Match.isUncensored(t.title)) 0.4 else 0.0) - i * 0.01
        }.map { it.value }
        // Без повторов, но версия без цензуры не теряется за «чистой» с тем же названием.
        val seen = HashSet<String>()
        val merged = if (ranked.isEmpty() || (qw.size >= 4 && coverage(ranked.first()) < 0.5)) byLyrics + ranked else ranked + byLyrics
        val result = merged.filter { seen.add(Match.searchKey(it)) }.take(limit) // build 258: clean-дубль не показываем
        if (result.isNotEmpty()) synchronized(searchCache) { searchCache[cacheKey] = System.currentTimeMillis() to result }
        return result
    }

    private fun deezer(q: String, limit: Int): List<Track> {
        val data = JSONObject(Http.get("https://api.deezer.com/search?limit=$limit&q=" + Http.enc(q), timeoutMs=4200)).optJSONArray("data") ?: return emptyList()
        return (0 until data.length()).map { DeezerSource.track(data.getJSONObject(it)) }
    }

    private fun apple(q: String, limit: Int): List<Track> {
        val r = JSONObject(Http.get("https://itunes.apple.com/search?entity=song&country=us&limit=$limit&term=" + Http.enc(q), timeoutMs=4200)).getJSONArray("results")
        return (0 until r.length()).map { AppleSource.track(r.getJSONObject(it)) }
    }

    private fun lrclib(q: String, limit: Int): List<Track> {
        val raw = Http.get("https://lrclib.net/api/search?q=" + Http.enc(q), timeoutMs = 6000)
        return parseLrclibSearch(raw, limit)
    }

    /** Чистый парсер ответа LRCLIB /api/search (покрыт unit-тестами). */
    internal fun parseLrclibSearch(raw: String, limit: Int = 8): List<Track> {
        val arr = runCatching { org.json.JSONArray(raw) }.getOrNull() ?: return emptyList()
        val out = ArrayList<Track>(minOf(arr.length(), limit))
        val seen = HashSet<String>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val title = o.optString("trackName").trim()
            val artist = o.optString("artistName").trim()
            if (title.isEmpty() || artist.isEmpty()) continue
            val dur = o.optDouble("duration", 0.0).toInt().coerceAtLeast(0)
            val key = "${title.lowercase()}|${artist.lowercase()}"
            if (seen.add(key)) {
                out += Track(title = title, artist = artist, durationSec = dur)
                if (out.size >= limit) break
            }
        }
        return out
    }
}

/** Готовый к проигрыванию поток: прямая ссылка, страница источника (для скачивания) и откуда он. */
data class StreamInfo(
    val url: String,
    val pageUrl: String,
    val source: String,
    val cover: String?,
    val title: String,
    val confirmedFlac: Boolean = false,
)

/**
 * Поток для «Слушать» без скачивания.
 * Шаг 1 — быстрый поиск (без разбора каждого результата), выбор лучшего варианта сами;
 * шаг 2 — прямая ссылка только для него. Приоритет источников: Hitmotop, Muzofond, SoundCloud, остальные, LightAudio в конце (таблица providerPriority).
 * prefetch() начинает это заранее (когда открыли панель «Поделиться» или показали результаты поиска),
 * поэтому к нажатию «Слушать» поток часто уже готов.
 */
object Streams {
    private const val TTL_MS = 50 * 60 * 1000L // ссылки на поток живут около часа
    private val done = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, StreamInfo>>()
    /** Платные (DRM) записи SoundCloud на этот сеанс: одна и та же запись пробовалась 3 раза подряд по 2–5 с (журнал 24.11) — больше не тратим. */
    private val drmSeen = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    /** Удалённые/скрытые (UNPLAYABLE / Video unavailable) ролики YouTube на этот сеанс — не тратим по 6–8 с повторно. */
    private val unavailableSeen = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private fun isUnavailableError(errs: Collection<String>): Boolean = errs.any { e ->
        e.contains("UNPLAYABLE", ignoreCase = true) ||
            e.contains("Video unavailable", ignoreCase = true) ||
            e.contains("удалено или скрыто", ignoreCase = true)
    }
    private const val BLACKLIST_TTL_MS = 180_000L // 3 минуты: упавшая ссылка/источник пропускаются при авто-восстановлении
    private val blacklisted = java.util.concurrent.ConcurrentHashMap<String, Long>()

    fun blacklist(vararg urlsOrKeys: String?) {
        val until = System.currentTimeMillis() + BLACKLIST_TTL_MS
        for (raw in urlsOrKeys) {
            val k = raw?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            blacklisted[k] = until
            if (k.startsWith("direct:")) blacklisted[k.removePrefix("direct:")] = until
        }
    }

    internal fun isBlacklisted(vararg urlsOrKeys: String?): Boolean {
        val now = System.currentTimeMillis()
        for (raw in urlsOrKeys) {
            val k = raw?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val until = blacklisted[k] ?: continue
            if (now < until) return true
            blacklisted.remove(k, until)
        }
        return false
    }
    private val pending = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.Future<StreamInfo>>()
    // Подготовка заранее: 3 одновременно, свежие экраны — первыми (очередь «последним пришёл — первым готовим»).
    private val pool = java.util.concurrent.ThreadPoolExecutor(2, 2, 30, java.util.concurrent.TimeUnit.SECONDS,
        object : java.util.concurrent.LinkedBlockingDeque<Runnable>() {
            override fun offer(e: Runnable) = offerFirst(e) // LIFO
        })
    private val searchPool = java.util.concurrent.Executors.newCachedThreadPool()
    /** Подготовка, начатая списком (экраном): при новом экране ещё не начатые — отменяем. */
    private val batch = java.util.Collections.synchronizedList(mutableListOf<Pair<String, java.util.concurrent.Future<StreamInfo>>>())

    private fun key(t: Track) = Match.streamKey(t)

    /** Начать готовить поток заранее. */
    @Synchronized fun prefetch(t: Track, full: Boolean = false): java.util.concurrent.Future<StreamInfo>? {
        if (t.title.isBlank() || t.title.equals(t.artist, true)) return null // мусор от переноса («Поиск в плейлисте — Поиск в плейлисте»)
        val k = key(t)
        if (cached(k) != null) return null
        pending[k]?.takeIf { !it.isCancelled }?.let { return it }
        val f = object: java.util.concurrent.FutureTask<StreamInfo>(java.util.concurrent.Callable {
                // Сначала быстрые источники без Python (Zaycev, YouTube Music) — секунда-две; не нашлось — полный поиск.
                // Фоновая подготовка — только быстрые источники (Zaycev, YouTube Music) и только пока ничего не ищется по нажатию:
                // иначе она отбирает сеть у песни, которую человек ждёт.
                waitForeground(quiet = false) // следующие песни очереди нужны скоро — ждём только идущий поиск
                // [full] — следующие песни очереди: ищем везде, включая SoundCloud (через телефон это дёшево). Раньше только быстрые
                // источники — песня, которая есть лишь на SoundCloud, не готовилась, и свайп «дальше» показывал загрузку.
                bgOne { Ytdlp.inBackground { find(t, light = !full) } }
                    .also {
                        if (!Thread.currentThread().isInterrupted && pending[k]?.isCancelled == false) {
                            done[k] = System.currentTimeMillis() to it
                            HeadCache.storeAsync(t, it)
                        }
                    }
        }) {
            override fun done() { pending.remove(k,this) }
        }
        pending[k] = f
        pool.execute(f)
        return f
    }

    /**
     * Песни очереди, которые зазвучат следующими: готовим заранее (ближайшая — первой),
     * чтобы слушать подряд без ожидания. Экранная подготовка их не отменяет.
     */
    private val ahead = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.Future<StreamInfo>>()
    @Volatile private var nearest = emptySet<String>()
    fun isNear(t:Track) = key(t) in nearest
    @Synchronized fun prefetchAhead(tracks: List<Track>, warm:Int=3) {
        nearest = tracks.take(warm).mapTo(hashSetOf(),::key)
        val wanted = tracks.mapTo(hashSetOf(), ::key)
        for (k in wanted) {
            val old=done[k] ?: continue
            val ttl=if(old.second.source.startsWith("Zaycev")) 600000L else TTL_MS
            if (System.currentTimeMillis()-old.first > ttl-90000L) done.remove(k,old)
        }
        ahead.forEach { (k, future) ->
            if (k !in wanted || future.isDone) {
                if (ahead.remove(k, future) && !future.isDone && future.cancel(true)) pending.remove(k, future)
            }
        }
        pool.purge()
        // A fresh executor assigns its first tasks immediately, bypassing the LIFO queue.
        pool.prestartAllCoreThreads()
        val ordered = tracks.distinctBy(::key)
        // Keep the nearest streams ahead of speculative requests for off-screen rows.
        ordered.take(warm).forEach { t -> cachedFor(t)?.let { HeadCache.storeAsync(t,it) } }
        val jobs = ordered.mapNotNull { t -> prefetch(t, full = true)?.also { ahead[key(t)] = it } }
        jobs.asReversed().forEach { f ->
            if (f is Runnable && pool.remove(f)) pool.execute(f)
        } // очередь подготовки «последним пришёл — первым», поэтому с конца
    }

    /** Палец коснулся песни — начинаем искать сразу, без очереди: к отпусканию часть работы уже сделана. */
    @Synchronized fun touch(t: Track) {
        val k = key(t)
        if (cached(k) != null) return
        pending[k]?.let { f -> if (f !is Runnable || !pool.remove(f) || !f.cancel(false)) return; pending.remove(k, f) }
        val task=object:java.util.concurrent.FutureTask<StreamInfo>(java.util.concurrent.Callable {
            fgStart()
            try {
                find(t).also {
                    if (!Thread.currentThread().isInterrupted && pending[k]?.isCancelled == false) {
                        done[k] = System.currentTimeMillis() to it
                        HeadCache.storeAsync(t, it)
                        if (SeekableStreamDataSource.needsSeekableProxy(it.url)) {
                            runCatching { SeekableStreamDataSource.prefetch(App.instance, it.url) }
                        }
                    }
                }
            } finally { fgEnd() }
        }) {
            override fun done() { pending.remove(k,this) }
        }
        pending[k]=task
        searchPool.execute(task)
    }

    /**
     * Готовим первые песни экрана (чарт, альбом, результаты поиска), чтобы по нажатию
     * полная версия включалась сразу с начала. Не начатое от прошлого экрана — отменяем.
     */
    fun prefetchMany(tracks: List<Track>, n: Int = 6) {
        val visible = tracks.take(n).distinctBy(::key)
        val keys = visible.mapTo(hashSetOf(), ::key)
        synchronized(batch) {
            val stale = batch.filter { (k, f) -> k !in keys || f.isDone }
            stale.forEach { (k, f) -> if (k !in keys && ahead[k] !== f && f.cancel(true)) pending.remove(k, f) }
            batch.removeAll(stale.toSet())
            val active = batch.mapTo(hashSetOf()) { it.first }
            // Очередь LIFO: сначала ставим в очередь дальние строки.
            visible.asReversed().forEach { track ->
                val k = key(track)
                if (k !in active && pending[k] == null) prefetch(track)?.let { batch += k to it }
            }
        }
    }

    /** Область отмены одного поиска: позволяет мгновенно оборвать дочерние потоки и OkHttp-сокеты при быстром протапе. */
    internal class SearchScope {
        val cancelled = java.util.concurrent.atomic.AtomicBoolean(false)
        private val futures = java.util.concurrent.CopyOnWriteArrayList<java.util.concurrent.Future<*>>()
        private val threadIds = java.util.concurrent.ConcurrentHashMap.newKeySet<Long>()
        fun <T> track(f: java.util.concurrent.Future<T>?): java.util.concurrent.Future<T>? = f?.also {
            if (cancelled.get()) it.cancel(true) else futures += it
        }
        fun enterThread() { threadIds += Thread.currentThread().id }
        fun exitThread() { threadIds -= Thread.currentThread().id }
        fun cancel() {
            if (!cancelled.compareAndSet(false, true)) return
            futures.forEach { it.cancel(true) }
            threadIds.forEach { Http.cancelThreadCalls(it) }
        }
    }

    @Volatile private var activeFgScope: SearchScope? = null

    /** Отменяет текущий активный поиск по нажатию (вызывается при новом нажатии / быстром протапе). */
    fun cancelActiveForeground() {
        activeFgScope?.cancel()
    }

    /** Возвращает true, если сбой вызван отменой поиска/протапом, а не реальной поломкой источника. */
    internal fun isCancellationError(err: Throwable?, scopeCancelled: Boolean = false): Boolean {
        if (scopeCancelled || Thread.currentThread().isInterrupted) return true
        var cur: Throwable? = err
        var depth = 0
        while (cur != null && depth++ < 6) {
            if (cur is InterruptedException || cur is java.util.concurrent.CancellationException ||
                cur is java.io.InterruptedIOException) return true
            if (cur is java.io.IOException && cur.message?.contains("Canceled", ignoreCase = true) == true) return true
            cur = cur.cause
        }
        return false
    }

    /** Готовый поток (ждёт, если он уже готовится). Вызывать не из главного потока.
     * [force] — человек нажал сам: недавняя неудача не в счёт, ищем заново (площадки флапают —
     * журнал 24.11: Zaycev дал 320 kbps через 5 секунд после таймаута, а антикэш не пускал). */
    fun resolve(t: Track, force: Boolean = false, preferHighQuality: Boolean = false): StreamInfo {
        val k = key(t)
        cached(k)?.let { return it }
        // Отменяем устаревшие фоновые заготовки других песен, чтобы не забивали пул при быстром переключении.
        synchronized(batch) {
            val it = batch.iterator()
            while (it.hasNext()) {
                val (bk, bf) = it.next()
                if (bk != k) { if (ahead[bk] !== bf && bf.cancel(true)) pending.remove(bk, bf); it.remove() }
            }
        }
        // Недавно искали и не нашли (платная, удалена) — не ищем те же пару минут заново (авто-переходы в очереди).
        val failureKey = k to Net.vpnActive()
        if (force) failed.remove(failureKey)
        else failed[failureKey]?.let { (time, e) ->
            if (System.currentTimeMillis() - time < FAIL_TTL_MS) throw e else failed.remove(failureKey)
        }
        pending[k]?.let { f ->
            // Ещё в очереди подготовки — не ждём её, ищем сами сразу; уже ищется — ждём (так быстрее).
            if (f is Runnable && pool.remove(f) && f.cancel(false)) pending.remove(k, f)
            // Подготовка была лёгкой (без SoundCloud и YouTube): её неудача — не приговор, ищем полностью.
            else try {
                return f.get(if (force) 125L else 650L, java.util.concurrent.TimeUnit.MILLISECONDS)
            } catch (_: java.util.concurrent.TimeoutException) {
                cached(k)?.let { return it }
                if (force && ahead[k] === f && pending.remove(k,f)) {
                    ahead.remove(k,f)
                    f.cancel(true)
                }
            } catch (_: java.util.concurrent.ExecutionException) {
            } catch (_: java.util.concurrent.CancellationException) {
            }
        }
        val scope = if (force) {
            // При новом ручном запуске сразу рвём старые HTTP-сокеты предыдущего протапанного трека.
            activeFgScope?.cancel()
            SearchScope().also { activeFgScope = it }
        } else SearchScope()
        if (force) fgStart()
        return try { find(t, preferHighQuality = preferHighQuality, scope = scope).also { done[k] = System.currentTimeMillis() to it } }
        catch (e: UserError) {
            if (!scope.cancelled.get()) failed[failureKey] = System.currentTimeMillis() to e
            throw e
        } finally {
            scope.cancel()
            if (force) {
                if (activeFgScope === scope) activeFgScope = null
                fgEnd()
            }
        }
    }

    /** Сколько поисков идёт по нажатию: пока они есть, фоновая подготовка ждёт. */
    private val foreground = java.util.concurrent.atomic.AtomicInteger()
    /**
     * Фоновая работа (подготовка, «Медиатека на телефоне») ждёт, пока идёт нажатое, и ещё 20 с после: журнал 17.11 — фон
     * забивал yt-dlp («площадка не ответила за 8 с» у всех), и нажатая песня и окно источников ничего не получали.
     */
    @Volatile private var quietUntil = 0L
    // Сокращено с 20 с до 3 с: предзагрузка следующих треков очереди не голодает после каждого протапа.
    fun busy() { quietUntil = System.currentTimeMillis() + 3_000L }
    fun waitForeground(quiet: Boolean = true) { var n = 0; while ((foreground.get() > 0 || quiet && System.currentTimeMillis() < quietUntil) && n++ < 900) Thread.sleep(200) }
    /**
     * Фоновые поиски — строго по одному. Каждый поиск — это десяток соединений сразу (все площадки); после нескольких
     * переключений подряд в фоне шли 3–4 таких поиска одновременно, и через VPN связь падала у всех площадок разом
     * (журнал 20.11, 22:30:44: «failed to connect» у Zaycev, SoundCloud и YouTube одновременно). Нажатое ждать не должно — оно мимо очереди.
     */
    private val bgGate = java.util.concurrent.Semaphore(1, true)
    private fun <T> bgOne(block: () -> T): T { bgGate.acquire(); try { return block() } finally { bgGate.release() } }

    private fun fgStart() { foreground.incrementAndGet(); busy() }
    private fun fgEnd() { foreground.decrementAndGet(); busy() }

    // Площадка не отвечает с этого телефона (YouTube и SoundCloud так бывает из России без VPN) — после двух отказов подряд
    // не ждём её 3 минуты: каждая попытка стоила 6–15 секунд ожидания.
    // Предохранители пропускают площадку только для работы в фоне. Нажатую песню ищем везде: журнал 17.11 — «Кальций»
    // «не нашлась», потому что YouTube был пропущен после пары сбоев сети, хотя мог бы ответить.
    internal class Breaker { val fails = java.util.concurrent.atomic.AtomicInteger(); @Volatile var until = 0L
        val open get() = System.currentTimeMillis() < until
        fun ok() { fails.set(0) }
        fun fail() { if (fails.incrementAndGet() >= 2) { until = System.currentTimeMillis() + 3 * 60_000L; fails.set(0) } }
        fun trip(ms: Long = 5 * 60_000L) { until = System.currentTimeMillis() + ms; fails.set(0) } }
    private val ytBreakers = Array(2) { Breaker() }
    private val ytmBreakers = Array(2) { Breaker() }
    private val ytPhoneBreakers = Array(2) { Breaker() }
    private val scPhoneBreakers = Array(2) { Breaker() }
    private val yandexBreakers = Array(2) { Breaker() }
    private val muzofondBreakers = Array(2) { Breaker() }
    private val lightAudioBreakers = Array(2) { Breaker() }
    private val lmusicBreakers = Array(2) { Breaker() }
    private val muzmoBreakers = Array(2) { Breaker() }
    private val muzskyBreakers = Array(2) { Breaker() }
    private val hitplayerBreakers = Array(2) { Breaker() }
    private val jioSaavnBreakers = Array(2) { Breaker() }
    private val audiusBreakers = Array(2) { Breaker() }
    private val jamendoBreakers = Array(2) { Breaker() }

    /** Сбрасывает все временные предохранители источников после серии неудач подряд. */
    fun resetBreakers() {
        for (arr in listOf(
            ytBreakers, ytmBreakers, ytPhoneBreakers, scPhoneBreakers, yandexBreakers,
            muzofondBreakers, lightAudioBreakers, lmusicBreakers, muzmoBreakers,
            muzskyBreakers, hitplayerBreakers, jioSaavnBreakers, audiusBreakers, jamendoBreakers,
        )) {
            arr.forEach { it.until = 0L; it.fails.set(0) }
        }
    }

    private fun isBreakerFailure(err: Throwable?, scopeCancelled: Boolean = false): Boolean {
        if (err == null || isCancellationError(err, scopeCancelled)) return false
        if (runCatching { App.instance }.getOrNull()?.let { !PlayerRecovery.hasNetwork(it) } == true) return false
        return (err is Http.HttpError && (err.code == 403 || err.code == 429 || err.code >= 500)) ||
            err is java.io.IOException ||
            err.cause is java.io.IOException
    }

    private const val FAIL_TTL_MS = 3 * 60 * 1000L // авто-переходы не долбят одну и ту же недоступную песню, но 3 минуты — не 20
    private val failed = java.util.concurrent.ConcurrentHashMap<Pair<String, Boolean>, Pair<Long, UserError>>()
    /**
     * Только Zaycev: быстро (доли секунды) и почти без трафика — этим путём начала песен готовятся на любой сети.
     * null — на Zaycev песни нет (ничего не запоминаем: позже её найдёт обычный поиск).
     */
    fun zaycevOnly(t: Track): StreamInfo? {
        val k = key(t)
        if (pinned(t) != null) return null // источник выбран человеком — Zaycev сам не подставляем
        cached(k)?.let { return it }
        waitForeground()
        SourceTelemetry.recordSearched("Zaycev")
        val ok = rankWithMatcher(t, ZaycevSource.search(t.query)) { Triple(it.title, it.artist, it.durationSec) }
        // Заранее готовим только то, что точно без цензуры: помеченное так на Zaycev или песню, которая и в каталоге «чистая».
        val c = ok.take(3).filter { it.explicit || !t.explicit }.maxByOrNull { it.bitrate } ?: return null
        val u = ZaycevSource.streamUrl(c.id) ?: return null
        if (isBlacklisted(u, "zaycev:${c.id}:${c.bitrate}")) return null
        remember(k, "zaycev:${c.id}:${c.bitrate}")
        return StreamInfo(u, u, "Zaycev · MP3 ${c.bitrate}", t.cover ?: c.cover, c.title).also {
            done[k] = System.currentTimeMillis() to it
            SourceTelemetry.recordStreamFound(it.source)
        }
    }

    /** Для «Медиатеки на телефоне»: полный поиск в фоне (уступает нажатому). null — нигде не нашлась или сеть не дала. */
    fun forSync(t: Track): StreamInfo? {
        val k = key(t)
        cached(k)?.let { return it }
        waitForeground()
        return runCatching { bgOne { Ytdlp.inBackground { find(t) } }.also { done[k] = System.currentTimeMillis() to it } }.getOrNull()
    }

    /** Найденная ссылка не заиграла — забываем её и запомненный источник: следующий раз ищем с нуля. */
    private val reserves = java.util.Collections.synchronizedMap(
        object : LinkedHashMap<String, Pair<Long,List<StreamInfo>>>() {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String,Pair<Long,List<StreamInfo>>>) = size > 48
        })
    fun recover(t: Track, failedUrl: String?): StreamInfo? {
        if (pinned(t) != null) return null
        return takeReserve(t,failedUrl)
    }
    internal fun takeReserve(t:Track,failedUrl:String?):StreamInfo? = synchronized(reserves) {
        val k = key(t)
        val (at, options) = reserves.remove(k) ?: return@synchronized null
        if (System.currentTimeMillis()-at !in 0..180000L) return@synchronized null
        val valid = options.filter { it.url != failedUrl && !isBlacklisted(it.url,it.pageUrl) }
        if (valid.size > 1) reserves[k] = at to valid.drop(1)
        valid.firstOrNull()
    }

    fun forget(t: Track) { val k = key(t); done.remove(k); remember(k, null) }

    /** Подключили новый источник (Telegram) — то, что раньше «не нашлось», стоит поискать снова. */
    fun forgetFailures() { failed.clear() }
    /** «Ещё раз» — искать заново, даже если недавно не нашли. */
    fun forgetFailure(t: Track) {
        val k = key(t)
        failed.remove(k to true)
        failed.remove(k to false)
    }

    // Конкретная страница (результат «Везде в интернете», история): ссылка на звук — тоже заранее.
    private val pages = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.Future<StreamInfo?>>()
    private val pageTimes = java.util.concurrent.ConcurrentHashMap<String, Long>()

    fun prefetchPage(pageUrl: String, source: String, title: String): java.util.concurrent.Future<StreamInfo?> {
        val t = pageTimes[pageUrl]
        pages[pageUrl]?.takeIf { t != null && System.currentTimeMillis() - t < TTL_MS }?.let { return it }
        pageTimes[pageUrl] = System.currentTimeMillis()
        val bg = Ytdlp.isBackground
        return searchPool.submit<StreamInfo?> { Ytdlp.withBackground(bg) { Downloader.streamOf(pageUrl, source, title) } }.also { pages[pageUrl] = it }
    }

    /** Ссылка уже готова (подготовили заранее) — без ожидания. */
    fun pageIfReady(pageUrl: String): StreamInfo? = pages[pageUrl]?.takeIf { it.isDone }?.let { runCatching { it.get() }.getOrNull() }

    fun page(pageUrl: String, source: String, title: String): StreamInfo? =
        runCatching { prefetchPage(pageUrl, source, title).get() }.getOrNull().also { if (it == null) pages.remove(pageUrl) }

    /** Готовый поток, если уже нашли (тогда фрагмент не нужен — сразу полная версия). */
    fun cachedFor(t: Track): StreamInfo? = cached(key(t))

    // Ссылки Zaycev живут меньше часа (привязаны к текущему часу) — держим их 10 минут.
    private fun cached(k: String) = done[k]?.let { (time, s) ->
        s.takeIf { System.currentTimeMillis() - time < (if (s.source.startsWith("Zaycev")) 10 * 60 * 1000L else TTL_MS) && !isBlacklisted(it.url, it.pageUrl) }
    }

    // ---- Своя ссылка для песни: если поиск не находит, человек указывает страницу сам — запоминаем навсегда. ----
    private val pins by lazy { App.instance.getSharedPreferences("pins", 0) }
    fun pinned(t: Track): String? = pins.getString(key(t), null)
    fun pin(t: Track, url: String?, option: Option? = null) {
        val k = key(t)
        pins.edit().apply { if (url.isNullOrBlank()) remove(k) else putString(k, url.trim()) }.apply()
        forgetFailure(t); done.remove(k)
        option?.ready?.takeIf { option.where == url && System.currentTimeMillis() - option.created < 120_000 }?.let {
            detours.remove(k)
            done[k] = System.currentTimeMillis() to it
        }
    }

    /** Что ответила каждая площадка в последнем поиске этой песни — чтобы понять, почему не нашлась. */
    private val reports = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val live = java.util.concurrent.ConcurrentHashMap<String, java.util.Queue<String>>()
    private val waitingOn = java.util.concurrent.ConcurrentHashMap<String, MutableSet<String>>()
    /** Что происходит прямо сейчас, пока песня ищется (для экрана плеера): последние ответы площадок. */
    fun progress(t: Track): String? {
        val k = key(t)
        val done = live[k]?.toList()?.takeLast(3)?.joinToString("\n") { it.lineSequence().first().replace(Regex("""\s*\[[^\]]*]"""), "").take(150) }.orEmpty()
        val wait = waitingOn[k]?.toList()?.takeIf { it.isNotEmpty() }?.let { "Ещё ищут: " + it.joinToString(", ") }.orEmpty()
        return listOf(done, wait).filter { it.isNotBlank() }.joinToString("\n").takeIf { it.isNotBlank() }
    }

    /** Причина сбоя — коротко, для отчёта и экрана плеера (раньше ошибки терялись, и было видно только «результатов 0»). */
    private fun why(e: Throwable?, where: String = ""): String = if (e == null) "" else
        " · ошибка${if (where.isEmpty()) "" else " ($where)"}: ${e.javaClass.simpleName} ${(e.cause?.message ?: e.message).orEmpty().take(90)}"
    /** Когда YouTube последний раз потребовал «вы не робот» (0 — не требовал). */
    @Volatile var youtubeBlockedAt = 0L
    fun report(t: Track): String? = reports[key(t)]

    // ---- Где лежит песня: запоминаем после первого поиска. Дальше поиск не нужен — сразу берём звук (секунда вместо нескольких). ----
    private val sourcesPrefs by lazy {
        App.instance.getSharedPreferences("sources", 0).also { p ->
            // 8.5: раньше Zaycev запоминался без оглядки на цензуру — один раз забываем такие записи, пусть найдутся заново по новым правилам.
            if (!p.getBoolean("#uncensored_v1", false)) {
                val e = p.edit()
                p.all.forEach { (k, v) -> if ((v as? String)?.startsWith("zaycev:") == true) e.remove(k) }
                e.putBoolean("#uncensored_v1", true).apply()
                runCatching { HeadCache.dropWhere { it.startsWith("zaycev:") } }
            }
        }
    }
    private fun knownRaw(k: String): String? = runCatching { sourcesPrefs.getString(k, null) }.getOrNull()
    /** Источник этой песни уже известен (включится быстро, без поиска). */
    fun known(t: Track): Boolean = pinned(t) != null || knownRaw(key(t))?.startsWith("none:") == false
    private fun remember(k: String, where: String?) {
        sourcesPrefs.edit().apply { if (where == null) remove(k) else putString(k, where) }.apply()
    }

    // Кэш разрешённых источников: прямой путь + качество + время. Повторный старт мгновенный,
    // ссылка проверяется одним байтом; протухла — обычный поиск.
    // build 257: концерт не фиксируется как основная запись. Раньше
    // live-вариант мог лечь в resolved-кэш на 7 дней и в remember(), и
    // студийный трек потом всегда играл концерт, а заголовок маскировался
    // названием трека. Теперь несовпадение live-статуса = кэш сбрасывается,
    // а новая фиксация такого варианта запрещена.
    internal fun liveMismatch(wantedTitle: String, streamTitle: String, source: String = ""): Boolean {
        val wantedLive = "live" in TrackMatcher.extractVersionTags(wantedTitle)
        val streamLive = "live" in TrackMatcher.extractVersionTags(streamTitle) ||
            source.startsWith("Live Music Archive")
        return wantedLive != streamLive
    }

    private fun resolvedCached(k: String, wanted: Track? = null): StreamInfo? {
        val raw = runCatching { sourcesPrefs.getString("resolved:$k", null) }.getOrNull() ?: return null
        val parts = raw.split('|')
        if (parts.size < 4) return null
        val at = parts[3].toLongOrNull() ?: return null
        if (System.currentTimeMillis() - at > 7L * 24 * 3600_000) return null
        val url = parts[0]; if (!url.startsWith("https://") || isBlacklisted(url)) return null
        // Rutube: кэш мог сохранить вариант от старой сборки или другого режима качества
        // (476p/128 вместо 192) и неделю отдавать его. Такой кэш не используем.
        if (isRutubeUrl(url) && parts.getOrNull(4) != Downloader.rutubeMode().name) {
            sourcesPrefs.edit().remove("resolved:$k").apply(); return null
        }
        if (wanted != null && liveMismatch(wanted.title, parts[2], parts[1])) {
            sourcesPrefs.edit().remove("resolved:$k").apply(); return null
        }
        val ageMs = System.currentTimeMillis() - at
        if (ageMs in 0L until 30L * 60_000L && !url.contains("zaycev", ignoreCase = true)) {
            return StreamInfo(url, url, parts[1], null, parts[2])
        }
        if (Http.probeAudio(url, 0) < 0) { sourcesPrefs.edit().remove("resolved:$k").apply(); return null }
        return StreamInfo(url, url, parts[1], null, parts[2])
    }
    private fun isRutubeUrl(url: String) = url.contains("rutube.ru") || url.contains("rtbcdn.ru")
    private fun resolvedStore(k: String, stream: StreamInfo) {
        if (!stream.url.startsWith("https://")) return
        runCatching { sourcesPrefs.edit().putString("resolved:$k",
            listOf(stream.url, stream.source, stream.title, System.currentTimeMillis().toString(),
                if (isRutubeUrl(stream.url)) Downloader.rutubeMode().name else "").joinToString("|")).apply() }
    }

    private fun isYoutube(url: String) = Service.of(url).let { it == Service.YOUTUBE || it == Service.YOUTUBE_MUSIC }

    /** Где лежит песня (своя ссылка или запомненный источник). null — неизвестно. */
    fun whereOf(t: Track): String? = pinned(t) ?: knownRaw(key(t))?.takeIf { !it.startsWith("none:") }

    /** Звук из известного источника; [wantTotal] — нужна запись именно такого размера (продолжение уже сохранённого начала). */
    fun streamFrom(t: Track, where: String, wantTotal: Long? = null): StreamInfo? = runCatching { fromKnown(t, where, wantTotal) }.getOrNull()

    private fun fromKnown(t: Track, where: String, wantTotal: Long? = null): StreamInfo? {
        if (isBlacklisted(where)) return null
        if (where.startsWith("direct:https://") || where.startsWith("direct:http://")) {
            val url = where.removePrefix("direct:")
            if (isBlacklisted(url)) return null
            return StreamInfo(url, url, Describe.site(url), t.cover, t.title)
        }
        if (where.startsWith("zaycev:")) {
            val p = where.split(':')
            val id = p.getOrNull(1)?.toLongOrNull() ?: return null
            val u = runCatching { ZaycevSource.streamUrl(id) }.getOrNull() ?: return null
            return StreamInfo(u, u, "Zaycev · MP3 ${p.getOrNull(2) ?: ""}".trim(), t.cover, t.title)
        }
        if (where.startsWith("tg:")) {
            // Файл Telegram: играет, только пока аккаунт подключён.
            if (!Telegram.ready) throw UserError("Telegram не подключён")
            val id = where.removePrefix("tg:").substringBefore('|')
            val u = Telegram.streamUrl(id)
            return StreamInfo(u, u, where.substringAfter('|', "Telegram"), t.cover, t.title)
        }
        if (VkSource.isSourceKey(where)) {
            // Ссылка ВК недолговечна — каждый раз берём свежую (как сайт при нажатии «играть»).
            if (!VkSource.available) throw UserError("ВК не подключён")
            return VkSource.streamOf(t, where) ?: throw UserError("ВК не отдал ссылку")
        }
        if (PublicTelegram.canonical(where) != null) return PublicTelegram.stream(where, t.title)
        if (!isYoutube(where) && Service.of(where) != Service.SOUNDCLOUD) App.awaitReady() // YouTube и SoundCloud — средствами телефона, движок не ждём
        return Downloader.streamOf(where, Describe.site(where), t.title, wantTotal = wantTotal)
    }

    /**
     * Подготовка медиатеки: узнать (и запомнить) источник песни и вернуть ссылку на звук — по ней сохраняется начало.
     * null — не нашлась (повторяем не чаще раза в неделю) или не получилось.
     */
    fun warm(t: Track): StreamInfo? {
        val k = key(t)
        cached(k)?.let { return it }
        knownRaw(k)?.let { w ->
            if (w.startsWith("none:") && System.currentTimeMillis() / 86_400_000L - (w.substringAfter(':').toLongOrNull() ?: 0) < 7) return null
        }
        // Только быстрые источники без Python (Zaycev, YouTube Music): так медиатека готовится в несколько потоков.
        waitForeground()
        return try { find(t, light = true).also { done[k] = System.currentTimeMillis() to it } }
        catch (_: UserError) { remember(k, "none:" + System.currentTimeMillis() / 86_400_000L); null }
        catch (_: Exception) { null }
    }

    // Выбранный источник сейчас не ответил, и песня взята из другого места: такое не сохраняем на телефон,
    // иначе «не та» запись осталась бы в памяти и играла бы вместо выбранной.
    private val detours = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    fun detoured(t: Track): Boolean = key(t) in detours

    private fun find(
        t: Track,
        light: Boolean = false,
        preferHighQuality: Boolean = false,
        scope: SearchScope = SearchScope(),
    ): StreamInfo {
        // Пока искали, человек мог выбрать другой источник — тогда найденное уже не годится, берём заново.
        repeat(2) {
            val pin = pinned(t)
            val s = findOnce(t, light, pin, preferHighQuality, scope)
            if (pinned(t) == pin) return s
        }
        return findOnce(t, light, pinned(t), preferHighQuality, scope)
    }

    private fun findOnce(
        t: Track,
        light: Boolean,
        pin: String?,
        preferHighQuality: Boolean = false,
        scope: SearchScope = SearchScope(),
    ): StreamInfo {
        val k = key(t)
        // Источник, выбранный человеком для этой песни (или своя ссылка), — всегда первым.
        if (pin != null) {
            var err: Throwable? = null
            runCatching { fromKnown(t, pin) }.onFailure { err = it }.getOrNull()?.let {
                detours.remove(k)
                SourceTelemetry.recordStreamFound(it.source)
                return it
            }
            detours += k
            AppLog.add("ВЫБРАННЫЙ ИСТОЧНИК не ответил для «${t.label}» (${nameOf(pin)})${why(err)} — играю из другого места, выбор остаётся")
        } else detours.remove(k)
        if (pin == null && !light) resolvedCached(k, t)?.let { s ->
            // Обложку подставит донор/каталог, заголовок — из трека.
            return s.copy(cover = t.cover, title = t.title)
        }
        val known = knownRaw(k)?.takeUnless { it.startsWith("none:") || it == pin }
        val bg = Ytdlp.isBackground
        val remembered = known?.let { where ->
            scope.track(searchPool.submit<StreamInfo?> {
                scope.enterThread()
                try { Ytdlp.withBackground(bg) { fromKnown(t, where) } } finally { scope.exitThread() }
            })
        }
        val log = java.util.concurrent.ConcurrentLinkedQueue<String>()
        live[k] = log
        val picked = java.util.concurrent.ConcurrentHashMap<String, String>()
        try {
            return search(t, log, picked, light, remembered = remembered, preferHighQuality = preferHighQuality, scope = scope).also { s ->
                SourceTelemetry.recordStreamFound(s.source)
                val where = picked[s.source.substringBefore(" ·")] ?: s.pageUrl.takeIf { it != s.url && it.startsWith("http") }
                if (liveMismatch(t.title, s.title, s.source)) {
                    // Концерт для студийки (или наоборот) играем только если
                    // ничего другого не нашлось, но НЕ фиксируем как основной.
                    remember(k, null)
                    sourcesPrefs.edit().remove("resolved:$k").apply()
                } else {
                    if (where != null) remember(k, where)
                    resolvedStore(k, s)
                }
            }
        } finally {
            live.remove(k); waitingOn.remove(k)
            AppLog.add("ПОИСК «${t.label}» (${t.durationSec} с)\n" + log.sorted().joinToString("\n"))
            reports[key(t)] = "Искал: «${t.query}»" + (if (t.durationSec > 0) " (${t.durationSec} с)" else "") + "\n\n" + log.sorted().joinToString("\n\n")
        }
    }

    fun resolveSelection(t: Track, where: String?, option: Option?): StreamInfo? = runCatching {
        if (where != null) {
            option?.takeIf { it.where == where && System.currentTimeMillis() - it.created < 120_000 }
                ?.ready?.takeUnless { isBlacklisted(it.url, it.pageUrl) } ?: fromKnown(t, where)
        } else {
            fgStart()
            try { findOnce(t, light = false, pin = null) } finally { fgEnd() }
        }
    }.getOrNull()

    /** Один найденный вариант песни: площадка, название записи и «где лежит» (для запоминания выбора). */
    class Option(val label: String, val title: String, val where: String, val ready: StreamInfo? = null) { val created = System.currentTimeMillis() }

    /**
     * Живой список источников песни: пополняется по мере ответа площадок. Первым в нём сразу стоит источник,
     * откуда песня играет сейчас. [done] — опрос закончен.
     */
    class Live(val urgent: Boolean = false) {
        val list = java.util.concurrent.CopyOnWriteArrayList<Option>()
        @Volatile var done = false
        val since = System.currentTimeMillis()
        val listeners = java.util.concurrent.CopyOnWriteArraySet<() -> Unit>()
        @Synchronized internal fun add(o: Option) {
            val i = list.indexOfFirst { it.where == o.where }
            if (i < 0) list += o else if (list[i].ready == null && o.ready != null) list[i] = o else return
            listeners.forEach { it() }
        }
        internal fun finish() { done = true; listeners.forEach { it() } }
    }

    private val lives = java.util.concurrent.ConcurrentHashMap<Pair<String, Boolean>, Live>()
    private val optionPool = java.util.concurrent.Executors.newFixedThreadPool(2)

    /**
     * Источники этой песни. Опрос запускается один раз (в фоне, не мешая музыке) и живёт полчаса; повторный вызов
     * возвращает тот же список — уже с тем, что успело найтись. [urgent] — человек открыл окно: опрос идёт вне очереди.
     */
    fun live(t: Track, urgent: Boolean = false, fresh: Boolean = false): Live {
        val trackKey = key(t)
        val k = trackKey to Net.vpnActive()
        // Готовый список берём, только если в нём что-то есть: пустой мог получиться, когда фоновый опрос уступил сеть
        // самой песне (журнал 17.11: песня находилась, а окно писало «нигде не нашлась»).
        // Окно открыто человеком — это главный приоритет: фоновый опрос (низкий приоритет, YouTube мог быть пропущен после
        // сбоев) не подхватываем, а ищем заново сразу и вне очереди. Готовый непустой список — показываем сразу.
        lives[k]?.takeIf { !fresh && System.currentTimeMillis() - it.since < 30 * 60_000L &&
            (if (it.done) it.list.isNotEmpty() else (it.urgent || !urgent)) }?.let { return it }
        val live = Live(urgent)
        lives[k] = live
        // То, откуда песня играет сейчас, известно сразу.
        val ready = cached(trackKey)
        val known = whereOf(t) ?: ready?.let { stream ->
            stream.pageUrl.takeIf { it != stream.url && it.startsWith("https://") }
                ?: stream.url.takeIf { it.startsWith("https://") }?.let { "direct:$it" }
        }
        if (known != null) live.add(Option(ready?.source ?: nameOf(known), ready?.title ?: t.title, known, ready))
        // Build 259: дубль cache: убран — строка «На телефоне» одна, в SourcePicker.
        // Окно, открытое человеком, — в своём потоке и сразу: раньше оно стояло в очереди за фоновыми опросами (они ждут,
        // пока человек что-то включает, — до 3 минут) и за запуском yt-dlp, хотя большинство площадок без него.
        val exec: (Runnable) -> Unit = if (urgent) { r -> Thread(r, "sources-now").start() } else optionPool::execute
        exec(Runnable {
            try {
                if (!urgent) App.awaitReadyOrNull()
                val log = java.util.concurrent.ConcurrentLinkedQueue<String>()
                val run = {
                    runCatching { search(t, log, java.util.concurrent.ConcurrentHashMap(), collect = live::add) }
                    // В журнал — как и обычный поиск: раньше окно источников искало «молча», и по журналу было не понять, почему пусто.
                    AppLog.add("ИСТОЧНИКИ «${t.label}»${if (urgent) " (окно открыто)" else ""}: найдено ${live.list.size}" +
                        live.list.joinToString("") { "\n  ✓ ${it.label} · ${it.title.take(50)}" } + "\n" + log.sorted().joinToString("\n"))
                }
                if (urgent) { fgStart(); try { run() } finally { fgEnd() } }
                else { waitForeground(); bgOne { Ytdlp.inBackground { run() } } }
            } finally {
                if (live.list.isEmpty()) lives.remove(k, live) // пусто — в следующий раз опросить заново
                live.finish()
            }
        })
        return live
    }

    /**
     * Название площадки по «где лежит». Build 257: просто «Hitmotop»,
     * без адреса зеркала и миллиарда букв (Danil).
     */
    internal fun nameOf(where: String): String {
        val low = where.lowercase()
        return when {
            where.startsWith("zaycev:") -> "Zaycev · MP3 ${where.split(':').getOrNull(2).orEmpty()}".trim()
            where.startsWith("tg:") -> where.substringAfter('|', "Telegram")
            VkSource.isSourceKey(where) -> VkSource.SOURCE_NAME
            "hitmotop" in low || "hitmos" in low || "hitmcdn" in low -> "Hitmotop"
            "lightaudio" in low || "ligaudio" in low -> "LightAudio"
            "muzofond" in low -> "Muzofond"
            else -> Describe.site(where.removePrefix("direct:"))
        }
    }

    internal fun nameOfPublic(where: String): String = nameOf(where)

    /** Какой источник сейчас закреплён за песней (выбран человеком). null — выбирается автоматически. */
    fun chosen(t: Track): String? = pinned(t)

    private fun isVpnCoolingDown(vpnOn: Boolean, source: String): Boolean =
        runCatching { VpnSourceMemory.isCoolingDown(vpnOn, source) }.getOrDefault(false)

    private fun recordVpnSuccess(vpnOn: Boolean, source: String, elapsedMs: Long, artist: String = "") {
        val ctx = runCatching { App.instance }.getOrNull() ?: return
        runCatching { VpnSourceMemory.recordSuccess(ctx, vpnOn, source, elapsedMs) }
        // Играющий трек артиста сбрасывает серию битых результатов этого источника.
        runCatching { VpnSourceMemory.recordArtistSuccess(ctx, artist, source) }
    }

    private fun recordVpnFailure(
        vpnOn: Boolean,
        source: String,
        artist: String = "",
        err: Throwable? = null,
        scopeCancelled: Boolean = false,
    ) {
        if (isCancellationError(err, scopeCancelled)) return
        val ctx = runCatching { App.instance }.getOrNull() ?: return
        if (!PlayerRecovery.hasNetwork(ctx)) return
        runCatching { VpnSourceMemory.recordFailure(ctx, vpnOn, source) }
        // Четыре битых/пустых ответа подряд по артисту — источник для него уходит на короткую паузу (см. VpnSourceMemory).
        runCatching { VpnSourceMemory.recordArtistFailure(ctx, artist, source) }
    }

    /**
     * Источники, которые в России без VPN мертвы или сильно ограничены (аудит 2026-12-20):
     * YouTube и YouTube Music (замедление и DNS-блокировка), SoundCloud (ограничен РКН с 2022),
     * JioSaavn (гео-ограничение Индии), Dailymotion (заблокирован с 2017) и всё на archive.org
     * (в реестре РКН, у части провайдеров недоступен целиком).
     * Без VPN они не удаляются и приоритет Danil не меняется: они уходят во второй проход
     * и пробуются, только если рабочие источники не ответили. Поиск не ждёт мёртвых.
     * С VPN работают как раньше, в первом проходе.
     */
    internal val needsVpnInRussia = setOf(
        "YouTube", "YouTube Music", "SoundCloud", "JioSaavn", "Dailymotion",
        "Internet Archive", "Internet Archive Netlabels", "Live Music Archive",
        "Free Music Archive", "Musopen", "Tunguska", "Русский архив",
    )

    // Русские запасные источники, живые без VPN: в запасной гонке они идут первыми.
    // (Русский архив и Tunguska сюда не входят: файлы лежат на archive.org, см. выше.)
    internal val russianSpareFirst = listOf("Rutube", "PROMODJ", "Википедия RU")

    /**
     * Приоритет источников, как просил Danil: сначала Hitmotop, потом Muzofond,
     * потом SoundCloud. LightAudio — последний только при равном/низком качестве:
     * если он отдаёт 320, качество решает в самом начале и трек берётся сразу
     * (см. qualityFirstBonus). Чем больше число, тем раньше источник выигрывает
     * при равном качестве звука. Чтобы поменять порядок — поменять числа здесь.
     */
    internal val providerPriority = linkedMapOf(
        "Hitmotop" to 50,       // самый приоритетный
        "Lmusic" to 44,         // РФ/СНГ без VPN, живой MP3 до 320 kbps
        "Muzmo" to 42,          // РФ без VPN, живой MP3 до 320 kbps (/get/music)
        "Muzofond" to 40,       // зеркало для сетей с прямым доступом
        "Muzsky" to 34,         // РФ без VPN, Range HTTP 206
        "Hitplayer" to 32,      // РФ без VPN, полные HLS треки
        "SoundCloud" to 30,     // с VPN / где доступен
        "Muzok" to 28,          // РФ без VPN, M4A/MP3 CDN
        "Zaycev" to 26,
        "Mp3uk" to 24,          // РФ без VPN, быстрые MP3
        "VK" to 24,
        "ВК" to 24,
        "Telegram" to 22,
        "YouTube Music" to 20,
        "YouTube" to 18,
        "Яндекс Музыка" to 16,
        "Yandex" to 16,
        "Mp3krol" to 15,        // резерв РФ (sunproxy)
        "Muzrecord" to 15,      // резерв РФ
        "JioSaavn" to 14,
        "Audius" to 12,
        "Jamendo" to 10,        // новый легальный источник, см. JamendoSource.kt
        // Новые источники 5+5: без VPN работают всегда, с VPN — только при включённом VPN.
        // Все ниже SoundCloud и выше LightAudio. Превью-источников нет: только полные треки и радио.
        "Incompetech" to 9,     // без VPN, полные MP3 Kevin MacLeod
        "Europeana" to 9,       // с VPN, архивный звук, нужен ключ
        "PixabayMusic" to 9,    // с VPN, полные треки, нужен ключ
        "Newgrounds" to 9,      // без VPN, полные MP3 независимых музыкантов
        "PeerTube" to 8,        // без VPN, аудио-файлы открытой платформы
        "OC ReMix" to 8,        // без VPN, полные ремиксы игровой музыки
        "Library of Congress" to 8, // без VPN, архивные записи, общественное достояние
        "RadioBrowser" to 7,    // без VPN, интернет-радио
        "SomaFM" to 7,          // без VPN, интернет-радио
        "NTS" to 7,             // с VPN, радио-mixtapes
        "LightAudio" to -20,    // последний при равном качестве; 320 перебивает штраф (qualityFirstBonus)
    )

    /** Вес источника из таблицы выше. Неизвестные запасные площадки получают небольшой вес 5. */
    internal fun providerWeight(source: String): Int =
        providerPriority[source.substringBefore(" ·").trim()] ?: 5

    /**
     * Оценка качества аудиопотока для выбора лучшего варианта среди нескольких готовых источников.
     * Чем выше число — тем лучше звук (FLAC / 320 / Opus / M4A / Telegram / VK / SoundCloud HQ > 128 MP3).
     */
    internal fun qualityScore(url: String, source: String): Int {
        val u = url.lowercase()
        val s = source.lowercase()
        var score = 0

        // 1. Формат / кодек
        when {
            "flac" in s || ".flac" in u || "alac" in s || "lossless" in s || ".wav" in u || s.endsWith(" · wav") -> score += 100
            "opus" in s || ".opus" in u || ("webm" in u && "audio" in u) -> score += 78
            "aac" in s || "m4a" in s || ".m4a" in u || ".aac" in u -> score += 72
            "ogg" in s || ".ogg" in u -> score += 68
            "mp3" in s || ".mp3" in u -> score += 50
            else -> score += 55
        }

        // 2. Битрейт (из подписи источника или URL)
        val kbps = Regex("""\b(320|256|192|160|128|96|64)\b""").find(s)?.groupValues?.get(1)?.toIntOrNull()
            ?: Regex("""(?:_|/|-)((?:320|256|192|160|128|96|64))(?:k|kbps)?(?:\.|_|-|/|$)""").find(u)?.groupValues?.get(1)?.toIntOrNull()
        if (kbps != null) {
            score += when {
                kbps >= 320 -> 45
                kbps >= 256 -> 36
                kbps >= 192 -> 24
                kbps >= 160 -> 16
                kbps >= 128 -> 8
                else -> 0
            }
        }

        // Availability is ranked separately. A provider name is not a codec.
        if (kbps != null && kbps < 128) score -= 30
        return score
    }

    /** Битрейт из подписи источника («LightAudio · MP3 320»), 0 — неизвестен. */
    internal fun kbpsOf(source: String): Int =
        Regex("(320|256|192|160|128|96|64)").find(source)?.groupValues?.get(1)?.toIntOrNull() ?: 0

    /**
     * Качество решает в самом начале (правило Danil): известный высокий битрейт
     * перебивает штраф провайдера. LightAudio 320 берём сразу, не ждём остальных
     * ради приоритета; LightAudio 128 и неизвестный — как раньше, в конце.
     * Числа менять здесь: 320 -> +80, 256 -> +40.
     */
    /** Честно ли поток lossless: по подписи/URL, а не по имени провайдера. */
    internal fun isLossless(url: String, source: String): Boolean {
        val u = url.lowercase(); val s = source.lowercase()
        return "flac" in s || ".flac" in u || "alac" in s || "lossless" in s ||
            ".wav" in u || s.endsWith(" · wav")
    }

    internal fun qualityFirstBonus(source: String): Int = when {
        kbpsOf(source) >= 320 -> 80
        kbpsOf(source) >= 256 -> 40
        else -> 0
    }

    /** Итоговая оценка готового потока: качество, потом приоритет Danil, потом здоровье сети. */
    internal fun streamScore(stream: StreamInfo, wanted: Track? = null, healthAdj: Int = 0): Int {
        var sc = qualityScore(stream.url, stream.source) + if (stream.confirmedFlac) 60 else 0
        // Build 257: lossless всегда выше любого lossy. Раньше MP3 320 с
        // бонусом качества (50+45+80) перебивал FLAC (100+60) — качество терялось.
        if (stream.confirmedFlac || isLossless(stream.url, stream.source)) sc += 160
        sc += qualityFirstBonus(stream.source)
        sc += providerWeight(stream.source)
        // LightAudio всегда с цензурой: при равном качестве проигрывает Hitmotop без цензуры.
        if (stream.source.startsWith("LightAudio")) sc -= 15
        // Память качества: источник стабильно давал этому артисту >=256 — небольшой бонус, без гонки.
        if (wanted != null && VpnSourceMemory.preferredSourceForArtist(wanted.artist)
                ?.equals(stream.source.substringBefore(" ·").trim(), true) == true) sc += 12
        sc += healthAdj.coerceIn(-5, 2) // здоровье сети не перебивает приоритет, только равенство
        if (wanted != null && !TrackMatcher.sameVersion(wanted.title, stream.title)) sc -= 80
        // Build 257: студийку и концерт не смешиваем. FLAC-live не выигрывает
        // у студийного MP3: концертная версия только когда трек сам live.
        if (wanted != null) {
            val wantedLive = "live" in TrackMatcher.extractVersionTags(wanted.title)
            val streamLive = "live" in TrackMatcher.extractVersionTags(stream.title) ||
                stream.source.startsWith("Live Music Archive")
            if (wantedLive != streamLive) sc -= 500
        }
        return sc
    }

    /**
     * Параллельный зонд качества через ExecutorCompletionService:
     * ждём до [firstTimeoutMs] (5 с) первый подтверждённый рабочий поток (kbps >= 0) —
     * на реальных РФ-сетях TLS + Range занимают 1.6–4.3 с.
     * Как только пришёл поток >= 256 kbps (или FLAC) — возвращаем мгновенно.
     * Если первый поток < 256 kbps — даём короткую фору [extraGraceMs] (350 мс) более
     * качественному кандидату и сразу отдаём лучший, отменяя хвосты.
     */
    internal fun probeBest(urls: List<String>, durationSec: Int, extraGraceMs: Long = 350L): Pair<Int, Int>? =
        probeBestWith(urls, extraGraceMs = extraGraceMs) { u -> Http.probeAudio(u, durationSec) }

    internal fun probeBestWith(
        urls: List<String>,
        firstTimeoutMs: Long = 5_000L,
        extraGraceMs: Long = 350L,
        probe: (String) -> Int,
    ): Pair<Int, Int>? {
        if (urls.isEmpty()) return null
        val completion = ExecutorCompletionService<Pair<Int, Int>>(searchPool)
        val jobs = urls.mapIndexed { i, u ->
            completion.submit(Callable { i to probe(u) })
        }
        var best: Pair<Int, Int>? = null
        var deadline = System.nanoTime() + firstTimeoutMs * 1_000_000L
        try {
            for (n in jobs.indices) {
                val leftNs = (deadline - System.nanoTime()).coerceAtLeast(0L)
                if (leftNs == 0L && best != null) break
                val done = completion.poll(leftNs, TimeUnit.NANOSECONDS) ?: break
                val (idx, kbps) = runCatching { done.get() }.getOrDefault(-1 to -1)
                if (idx >= 0 && kbps >= 0) {
                    val firstHit = best == null
                    if (best == null || kbps > best!!.second) {
                        best = idx to kbps
                    }
                    if ((best?.second ?: 0) >= 256) break
                    if (firstHit) {
                        deadline = minOf(deadline, System.nanoTime() + extraGraceMs * 1_000_000L)
                    }
                }
            }
        } finally {
            jobs.forEach { if (!it.isDone) it.cancel(true) }
        }
        return best
    }

    /**
     * Ранжирование кандидатов с помощью Audio Engine 2.0 ([TrackMatcher.matchScore]):
     * студийный оригинал всегда выше slowed/reverb/flip/remix/live-ловушек.
     */
    internal fun <T> rankWithMatcher(
        wanted: Track,
        candidates: List<T>,
        extract: (T) -> Triple<String, String, Int>,
    ): List<T> {
        val matched = Match.ranked(wanted, candidates, extract).filter {
            val (title,_,seconds) = extract(it)
            TrackMatcher.sameVersion(wanted.title,title) && TrackMatcher.fullLength(wanted.durationSec,seconds)
        }
        if (matched.size <= 1) return matched
        val scored = matched.map { item ->
            val (title, artist, dur) = extract(item)
            item to TrackMatcher.matchScore(wanted, title, artist, dur)
        }
        val strong = scored.filter { it.second >= 55 }
        val pool = if (strong.isNotEmpty()) strong else scored
        return pool.sortedByDescending { it.second }.map { it.first }
    }

    private fun search(
        t: Track,
        log: java.util.Queue<String>,
        picked: MutableMap<String, String>,
        light: Boolean = false,
        collect: ((Option) -> Unit)? = null,
        remembered: java.util.concurrent.Future<StreamInfo?>? = null,
        preferHighQuality: Boolean = false,
        scope: SearchScope = SearchScope(),
    ): StreamInfo {
        val sources = listOf(
            "SoundCloud" to "scsearch8:${t.query}",
            "YouTube" to "ytsearch8:${t.query}",
            // Перезаливы часто названы иначе («Не вспоминать МАЯК Х») — ищем и по одному названию;
            // чужие песни с таким же названием отсеивает проверка исполнителя.
            "SoundCloud" to "scsearch10:${Match.base(t.title).ifEmpty { t.title }}",
        )
        // Основные площадки ищут и проверяют поток параллельно.
        // SoundCloud получает небольшую фору, затем берём доступный источник.
        Http.warmConnections() // прогрев Hitmotop/Muzofond, троттлинг внутри
        val bg = Ytdlp.isBackground // подготовка заранее не мешает нажатому
        val appCtx = runCatching { App.instance }.getOrNull()
        runCatching { appCtx?.getSystemService(android.net.ConnectivityManager::class.java)?.let { VpnSourceMemory.network(it.isActiveNetworkMetered) } }
        val vpnOn = appCtx?.let { runCatching { Net.vpnOn(it) }.getOrDefault(false) } ?: false
        val networkIndex = if (vpnOn) 1 else 0
        val ytBreaker = ytBreakers[networkIndex]
        val ytmBreaker = ytmBreakers[networkIndex]
        val ytPhoneBreaker = ytPhoneBreakers[networkIndex]
        val scPhoneBreaker = scPhoneBreakers[networkIndex]
        val yandexBreaker = yandexBreakers[networkIndex]
        val muzofondBreaker = muzofondBreakers[networkIndex]
        val lightAudioBreaker = lightAudioBreakers[networkIndex]
        val lmusicBreaker = lmusicBreakers[networkIndex]
        val muzmoBreaker = muzmoBreakers[networkIndex]
        val muzskyBreaker = muzskyBreakers[networkIndex]
        val hitplayerBreaker = hitplayerBreakers[networkIndex]
        val jioSaavnBreaker = jioSaavnBreakers[networkIndex]
        val audiusBreaker = audiusBreakers[networkIndex]
        val jamendoBreaker = jamendoBreakers[networkIndex]
        runCatching { VpnSourceMemory.warmUp(appCtx) }
        val probeGraceMs = if (preferHighQuality) 800L else 350L
        fun <T> submitScoped(block: () -> T): java.util.concurrent.Future<T> =
            scope.track(searchPool.submit<T> {
                scope.enterThread()
                try { block() } finally { scope.exitThread() }
            })!!
        // Умный автоподбор: успехи/неудачи источников запоминаются по артисту этого поиска.
        fun recordVpnSuccess(vpnOn: Boolean, source: String, elapsedMs: Long) =
            this@Streams.recordVpnSuccess(vpnOn, source, elapsedMs, t.artist)
        fun recordVpnFailure(vpnOn: Boolean, source: String, err: Throwable? = null) =
            this@Streams.recordVpnFailure(vpnOn, source, t.artist, err, scope.cancelled.get())
        val cooledLaunchers = java.util.Collections.synchronizedList(mutableListOf<Pair<String, () -> java.util.concurrent.Future<StreamInfo?>?>>())
        fun launchIfHealthy(sourceKey: String, launcher: () -> java.util.concurrent.Future<StreamInfo?>?): java.util.concurrent.Future<StreamInfo?>? {
            // Серые источники — только если пользователь сам включил их в настройках
            // после предупреждения (по умолчанию выключены). Не второй проход, а совсем нет.
            if (!GreyModules.isSourceEnabled(appCtx, sourceKey)) {
                log += "$sourceKey: серый источник выключен в настройках — пропускаю"
                return null
            }
            // Второй проход вместо первого: источник в паузе по здоровью сети, мёртв без VPN
            // или четыре раза дал битый результат по этому артисту. Не удаляем — пробуем позже,
            // если рабочие источники не ответили. В режиме «все источники» показываем всё сразу.
            val defer = collect == null && (isVpnCoolingDown(vpnOn, sourceKey) ||
                (!vpnOn && sourceKey in needsVpnInRussia) ||
                VpnSourceMemory.isArtistBlocked(t.artist, sourceKey))
            if (defer) {
                log += "$sourceKey: отложен во второй проход — повторю, если остальные не ответят"
                cooledLaunchers += sourceKey to launcher
                return null
            }
            return scope.track(launcher())
        }

        val problems = java.util.concurrent.ConcurrentLinkedQueue<String>()
        val foundOn = java.util.concurrent.ConcurrentLinkedQueue<String>()
        val waiting = java.util.concurrent.ConcurrentHashMap.newKeySet<String>().also { waitingOn[key(t)] = it }
        // Zaycev — MP3 до 320 kbps, отвечает быстро: первым по старшинству.
        val yandexName = Service.YANDEX.title
        fun startYandex() = if (light) null else run {
            if (bg && yandexBreaker.open) { log += "$yandexName: пропущен — не отвечает без сессии (проверю снова через пару минут)"; return@run null }
            launchIfHealthy("Yandex") {
                waiting += yandexName
                searchPool.submit<StreamInfo?> {
                    val t0 = System.currentTimeMillis()
                    try {
                        Ytdlp.withBackground(bg) {
                            val exact = t.url?.takeIf { Service.of(it) == Service.YANDEX && "/album/" in it && "/track/" in it }
                            val pages = exact?.let { listOf(it) } ?: WebSearch.rankCandidates(t, WebSearch.yandex(t.query))
                                .map { it.url }.filter { "/album/" in it }.distinct().take(2)
                            log += "$yandexName: подходящих страниц ${pages.size}"
                            if (pages.isNotEmpty()) App.awaitReady()
                            val res = pages.filter { !isBlacklisted(it) }.firstNotNullOfOrNull { page ->
                                Downloader.streamOf(page, yandexName, t.title, problems)?.takeUnless { isBlacklisted(it.url, it.pageUrl) }?.also { picked[yandexName] = page }
                            }
                            if (res != null) {
                                yandexBreaker.ok()
                                recordVpnSuccess(vpnOn, "Yandex", System.currentTimeMillis() - t0)
                            } else if (!scope.cancelled.get() && problems.any { it.contains("yandexmusic", ignoreCase = true) || it.contains("NoneType", ignoreCase = true) }) {
                                yandexBreaker.trip(5 * 60_000L)
                                recordVpnFailure(vpnOn, "Yandex")
                            }
                            res
                        }
                    } catch (e: Exception) {
                        if (!isCancellationError(e, scope.cancelled.get())) {
                            if (e.message?.let { it.contains("yandexmusic", ignoreCase = true) || it.contains("NoneType", ignoreCase = true) } == true) yandexBreaker.trip(5 * 60_000L)
                            recordVpnFailure(vpnOn, "Yandex", e)
                        }
                        log += yandexName + why(e)
                        null
                    } finally {
                        waiting -= yandexName
                    }
                }
            }
        }
        fun launchZaycev() = submitScoped {
            val t0 = System.currentTimeMillis()
            val got = runCatching { ZaycevSource.search(t.query) }
            val err = got.exceptionOrNull()
            if (isBreakerFailure(err, scope.cancelled.get())) recordVpnFailure(vpnOn, "Zaycev", err)
            val raw = got.getOrDefault(emptyList())
            val ok = rankWithMatcher(t, raw) { Triple(it.title, it.artist, it.durationSec) }
            log += "Zaycev [${t.query.take(40)}]: результатов ${raw.size}, подошло ${ok.size}" + why(err) +
                // Не нашёл — Zaycev отдаёт свои популярные песни; их в журнал не пишем, чтобы он оставался коротким.
                if (ok.isEmpty() && raw.all { Match.reason(t, it.title, it.artist, it.durationSec) == "другое название" }) (if (raw.isEmpty()) "" else " · ничего похожего") else
                raw.take(5).joinToString("") { c -> "\n  ${if (c in ok) "✓" else "✗ " + Match.reason(t, c.title, c.artist, c.durationSec)} · ${c.title.take(50)} | ${c.artist.take(26)} | ${c.durationSec} с | ${c.bitrate} kbps" }
            if (ok.isNotEmpty()) foundOn += "Zaycev"
            // Из подходящих — сначала помеченные «без цензуры», затем лучший битрейт (среди первых трёх).
            ok.take(3).sortedWith(compareByDescending<ZaycevSource.Found> { it.explicit }.thenByDescending { it.bitrate }).firstNotNullOfOrNull { c ->
                runCatching { ZaycevSource.streamUrl(c.id) }.getOrNull()?.let { u ->
                    if (isBlacklisted(u, "zaycev:${c.id}:${c.bitrate}")) return@let null
                    picked["Zaycev"] = "zaycev:${c.id}:${c.bitrate}"
                    StreamInfo(u, u, "Zaycev · MP3 ${c.bitrate}", t.cover ?: c.cover, c.title)
                }
            }.also {
                val dt = System.currentTimeMillis() - t0
                if (it != null) recordVpnSuccess(vpnOn, "Zaycev", dt)
                log += "Zaycev звук: ${if (it != null) "готов" else "нет"} за ${dt / 100 / 10.0} с"
            }
        }
        val zaycev = launchIfHealthy("Zaycev", ::launchZaycev)

        fun launchHitmotop() = submitScoped {
            val t0 = System.currentTimeMillis()
            // Зеркала параллельно, берём самое быстрое с подходящим результатом.
            val mirrorJobs = HitmotopSource.bases().map { base ->
                base to submitScoped {
                    val got = runCatching { HitmotopSource.searchByBase(t.query, base) }
                    got.getOrDefault(emptyList()) to got.exceptionOrNull()
                }
            }
            var raw: List<HitmotopSource.Found> = emptyList()
            var lastErr: Throwable? = null
            var anyCleanResponse = false
            val deadline = System.currentTimeMillis() + 7500L
            val pendingMirrors = mirrorJobs.toMutableList()
            while (pendingMirrors.isNotEmpty() && System.currentTimeMillis() < deadline && !scope.cancelled.get()) {
                val done = pendingMirrors.firstOrNull { it.second.isDone }
                if (done == null) { Thread.sleep(20); continue }
                pendingMirrors.remove(done)
                val (list, err) = runCatching { done.second.get() }.getOrDefault(emptyList<HitmotopSource.Found>() to null)
                if (err != null) lastErr = err else anyCleanResponse = true
                if (list.isNotEmpty()) {
                    raw = list
                    HitmotopSource.rememberLive(done.first)
                    break
                }
            }
            mirrorJobs.forEach { if (!it.second.isDone) it.second.cancel(true) }
            if (scope.cancelled.get() || Thread.currentThread().isInterrupted) return@submitScoped null
            val ok = rankWithMatcher(t, raw) { Triple(it.title, it.artist, it.durationSec) }
            if (ok.isNotEmpty()) foundOn += "Hitmotop"
            val cands = ok.filter { !isBlacklisted(it.url) }.take(3)
            val best = probeBest(cands.map { it.url }, t.durationSec, extraGraceMs = probeGraceMs)
            val pickedStream = best?.let { (i, kbps) ->
                val found = cands[i]
                picked["Hitmotop"] = "direct:${found.url}"
                if (kbps > 0) VpnSourceMemory.recordArtistQuality(appCtx, t.artist, "Hitmotop", kbps)
                StreamInfo(found.url, found.url, if (kbps > 0) "Hitmotop · MP3 $kbps" else "Hitmotop · MP3", t.cover ?: found.cover, found.title)
            }
            val dt = System.currentTimeMillis() - t0
            if (pickedStream != null) recordVpnSuccess(vpnOn, "Hitmotop", dt)
            else if (!scope.cancelled.get() && !Thread.currentThread().isInterrupted &&
                (ok.isNotEmpty() || (raw.isEmpty() && !anyCleanResponse && isBreakerFailure(lastErr, scope.cancelled.get())))) {
                recordVpnFailure(vpnOn, "Hitmotop", lastErr)
            }
            log += "Hitmotop [${t.query.take(40)}]: результатов ${raw.size}, подошло ${ok.size}" + why(lastErr)
            pickedStream.also { log += "Hitmotop звук: ${if (it != null) "готов" else "нет"} за ${dt / 100 / 10.0} с" }
        }
        val hitmotop = launchIfHealthy("Hitmotop", ::launchHitmotop)

        fun launchMuzofond() = submitScoped {
            if (bg && muzofondBreaker.open) { log += "Muzofond: пропущен — не отвечает с этого телефона (пауза 3 мин)"; return@submitScoped null }
            val t0 = System.currentTimeMillis()
            val got = runCatching { MuzofondSource.search(t.query) }
            val err = got.exceptionOrNull()
            if (isBreakerFailure(err, scope.cancelled.get())) {
                muzofondBreaker.fail()
                recordVpnFailure(vpnOn, "Muzofond", err)
            }
            if (scope.cancelled.get() || Thread.currentThread().isInterrupted) return@submitScoped null
            val raw = got.getOrDefault(emptyList())
            val ok = rankWithMatcher(t, raw) { Triple(it.title, it.artist, it.durationSec) }
            log += "Muzofond [${t.query.take(40)}]: результатов ${raw.size}, подошло ${ok.size}" + why(err)
            if (ok.isNotEmpty()) foundOn += "Muzofond"
            val cands = ok.filter { !isBlacklisted(it.url) }.take(3)
            val stream = probeBest(cands.map { it.url }, t.durationSec, extraGraceMs = probeGraceMs)?.let { (i, kbps) ->
                val c = cands[i]
                picked["Muzofond"] = "direct:${c.url}"
                if (kbps > 0) VpnSourceMemory.recordArtistQuality(appCtx, t.artist, "Muzofond", kbps)
                StreamInfo(c.url, c.url, if (kbps > 0) "Muzofond · MP3 $kbps" else "Muzofond · MP3", t.cover ?: c.cover, c.title)
            }
            val dt = System.currentTimeMillis() - t0
            if (err == null) muzofondBreaker.ok()
            if (stream != null) recordVpnSuccess(vpnOn, "Muzofond", dt)
            else if (ok.isNotEmpty() && !scope.cancelled.get() && !Thread.currentThread().isInterrupted) recordVpnFailure(vpnOn, "Muzofond") // нашлось, но не играет
            stream.also { log += "Muzofond звук: ${if (it != null) "готов" else "нет"} за ${dt / 100 / 10.0} с" }
        }
        val muzofond = launchIfHealthy("Muzofond", ::launchMuzofond)

        // Универсальный быстрый запуск проверенных РФ-каталогов без VPN (build 260).
        fun launchRuDirect(
            name: String,
            breaker: Breaker?,
            fetch: () -> List<Triple<Triple<String, String, Int>, String, String?>>,
            isHls: Boolean = false,
        ) = submitScoped {
            if (bg && breaker?.open == true) { log += "$name: пропущен (пауза 3 мин)"; return@submitScoped null }
            val t0 = System.currentTimeMillis()
            val got = runCatching(fetch)
            val err = got.exceptionOrNull()
            if (isBreakerFailure(err, scope.cancelled.get())) {
                breaker?.fail()
                recordVpnFailure(vpnOn, name, err)
            } else if (err == null) {
                breaker?.ok()
            }
            if (scope.cancelled.get() || Thread.currentThread().isInterrupted) return@submitScoped null
            val raw = got.getOrDefault(emptyList())
            val ok = rankWithMatcher(t, raw) { it.first }
            log += "$name [${t.query.take(40)}]: результатов ${raw.size}, подошло ${ok.size}" + why(err)
            if (ok.isNotEmpty()) foundOn += name
            val cands = ok.filter { !isBlacklisted(it.second) }.take(3)
            val stream = if (cands.isEmpty()) null else if (isHls) {
                probeBest(cands.map { it.second }, t.durationSec, extraGraceMs = probeGraceMs)?.let { (i, _) ->
                    val c = cands[i]
                    picked[name] = "direct:${c.second}"
                    StreamInfo(c.second, c.second, "$name · HLS", t.cover ?: c.third, c.first.first)
                }
            } else {
                probeBest(cands.map { it.second }, t.durationSec, extraGraceMs = probeGraceMs)?.let { (i, kbps) ->
                    val c = cands[i]
                    picked[name] = "direct:${c.second}"
                    if (kbps > 0) VpnSourceMemory.recordArtistQuality(appCtx, t.artist, name, kbps)
                    val label = if (kbps >= 1000) "$name · FLAC" else if (kbps > 0) "$name · MP3 $kbps" else "$name · MP3"
                    StreamInfo(c.second, c.second, label, t.cover ?: c.third, c.first.first, confirmedFlac = kbps >= 1000)
                }
            }
            val dt = System.currentTimeMillis() - t0
            if (stream != null) recordVpnSuccess(vpnOn, name, dt)
            else if (ok.isNotEmpty() && !scope.cancelled.get() && !Thread.currentThread().isInterrupted) recordVpnFailure(vpnOn, name)
            stream.also { log += "$name звук: ${if (it != null) "готов" else "нет"} за ${dt / 100 / 10.0} с" }
        }

        val lmusic = launchIfHealthy("Lmusic") {
            launchRuDirect("Lmusic", lmusicBreaker, {
                LmusicSource.search(t.query).map { Triple(Triple(it.title, it.artist, it.durationSec), it.url, it.cover) }
            })
        }
        val muzmo = launchIfHealthy("Muzmo") {
            launchRuDirect("Muzmo", muzmoBreaker, {
                MuzmoSource.search(t.query).map { Triple(Triple(it.title, it.artist, it.durationSec), it.url, it.cover) }
            })
        }
        val muzsky = launchIfHealthy("Muzsky") {
            launchRuDirect("Muzsky", muzskyBreaker, {
                MuzskySource.search(t.query).map { Triple(Triple(it.title, it.artist, it.durationSec), it.url, it.cover) }
            })
        }
        val hitplayer = launchIfHealthy("Hitplayer") {
            launchRuDirect("Hitplayer", hitplayerBreaker, {
                HitplayerSource.search(t.query).map { Triple(Triple(it.title, it.artist, it.durationSec), it.url, it.cover) }
            }, isHls = true)
        }
        val muzok = launchIfHealthy("Muzok") {
            launchRuDirect("Muzok", null, {
                MuzokSource.search(t.query).map { Triple(Triple(it.title, it.artist, it.durationSec), it.url, it.cover) }
            })
        }

        // Волна 2: резервные РФ-каталоги (запускаются только если Волна 1 не успела или не нашла, либо в «Показать все источники»).
        fun launchMp3uk() = launchIfHealthy("Mp3uk") {
            launchRuDirect("Mp3uk", null, {
                Mp3ukSource.search(t.query).map { Triple(Triple(it.title, it.artist, it.durationSec), it.url, it.cover) }
            })
        }
        fun launchMp3krol() = launchIfHealthy("Mp3krol") {
            launchRuDirect("Mp3krol", null, {
                Mp3krolSource.search(t.query).map { Triple(Triple(it.title, it.artist, it.durationSec), it.url, it.cover) }
            })
        }
        fun launchMuzrecord() = launchIfHealthy("Muzrecord") {
            launchRuDirect("Muzrecord", null, {
                MuzrecordSource.search(t.query).map { Triple(Triple(it.title, it.artist, it.durationSec), it.url, it.cover) }
            })
        }

        fun launchLightAudio() = submitScoped {
            if (bg && lightAudioBreaker.open) { log += "LightAudio: пропущен — не отвечает с этого телефона (пауза 3 мин)"; return@submitScoped null }
            val t0 = System.currentTimeMillis()
            val got = runCatching { LightAudioSource.search(t.query) }
            val err = got.exceptionOrNull()
            if (isBreakerFailure(err, scope.cancelled.get())) {
                lightAudioBreaker.fail()
                recordVpnFailure(vpnOn, "LightAudio", err)
            }
            if (scope.cancelled.get() || Thread.currentThread().isInterrupted) return@submitScoped null
            val raw = got.getOrDefault(emptyList())
            val ok = rankWithMatcher(t, raw) { Triple(it.title, it.artist, it.durationSec) }
            log += "LightAudio [${t.query.take(40)}]: результатов ${raw.size}, подошло ${ok.size}" + why(err)
            if (ok.isNotEmpty()) foundOn += "LightAudio"
            // Качество понимаем в самом начале: один байт Range-запросом даёт размер
            // файла, по нему и длительности — битрейт. 320 берём сразу (qualityFirstBonus),
            // из первых трёх кандидатов выбираем лучший; битая ссылка отсекается здесь же.
            val cands = ok.filter { !isBlacklisted(it.url) }.take(3)
            val best = probeBest(cands.map { it.url }, t.durationSec, extraGraceMs = probeGraceMs)
                ?.let { (i, kbps) -> cands[i] to kbps }
            val stream = best?.let { (c, kbps) ->
                picked["LightAudio"] = "direct:${c.url}"
                // Обложку LightAudio не берём никогда (логотип сайта в тегах файла):
                // только каталожная t.cover, иначе донор обложек в Images.
                StreamInfo(c.url, c.url, if (kbps > 0) "LightAudio · MP3 $kbps" else "LightAudio · MP3", t.cover, c.title)
            }
            val dt = System.currentTimeMillis() - t0
            if (err == null) lightAudioBreaker.ok()
            if (stream != null) recordVpnSuccess(vpnOn, "LightAudio", dt)
            else if (ok.isNotEmpty() && !scope.cancelled.get() && !Thread.currentThread().isInterrupted) recordVpnFailure(vpnOn, "LightAudio") // нашлось, но не играет
            stream.also { log += "LightAudio звук: ${if (it != null) "готов" else "нет"} за ${dt / 100 / 10.0} с" }
        }
        val lightaudio = launchIfHealthy("LightAudio", ::launchLightAudio)

        fun launchJioSaavn() = searchPool.submit<StreamInfo?> {
            if (jioSaavnBreaker.open) return@submit null
            val t0 = System.currentTimeMillis()
            val got = runCatching { JioSaavnSource.search(t.query) }
            val err = got.exceptionOrNull()
            if (isBreakerFailure(err)) {
                jioSaavnBreaker.fail()
                recordVpnFailure(vpnOn, "JioSaavn")
            } else {
                jioSaavnBreaker.ok()
            }
            val raw = got.getOrDefault(emptyList())
            val ok = rankWithMatcher(t, raw) { Triple(it.title, it.artist, it.durationSec) }
            log += "JioSaavn [${t.query.take(40)}]: результатов ${raw.size}, подошло ${ok.size}" + why(err)
            if (ok.isNotEmpty()) foundOn += "JioSaavn"
            ok.take(2).firstOrNull { !isBlacklisted(it.url) && Http.canReadAudio(it.url) }?.let { c ->
                picked["JioSaavn"] = "direct:${c.url}"
                val label = if (c.bitrate > 0) "JioSaavn · AAC ${c.bitrate}" else "JioSaavn · AAC"
                StreamInfo(c.url, c.url, label, t.cover ?: c.cover, c.title)
            }.also {
                val dt = System.currentTimeMillis() - t0
                if (it != null) recordVpnSuccess(vpnOn, "JioSaavn", dt)
                log += "JioSaavn звук: ${if (it != null) "готов" else "нет"} за ${dt / 100 / 10.0} с"
            }
        }
        val jiosaavn = launchIfHealthy("JioSaavn", ::launchJioSaavn)

        fun launchAudius() = searchPool.submit<StreamInfo?> {
            if (audiusBreaker.open) return@submit null
            val t0 = System.currentTimeMillis()
            val got = runCatching { AudiusSource.search(t.query) }
            val err = got.exceptionOrNull()
            if (isBreakerFailure(err)) {
                audiusBreaker.fail()
                recordVpnFailure(vpnOn, AudiusSource.NAME)
            } else {
                audiusBreaker.ok()
            }
            val raw = got.getOrDefault(emptyList())
            val ok = rankWithMatcher(t, raw) { Triple(it.title, it.artist, it.durationSec) }
                .filter { TrackMatcher.matchScore(t, it.title, it.artist, it.durationSec) >= 55 }
            log += "Audius [${t.query.take(40)}]: результатов ${raw.size}, подошло ${ok.size}" + why(err)
            if (ok.isNotEmpty()) foundOn += AudiusSource.NAME
            ok.take(2).firstOrNull { !isBlacklisted(it.url) && Http.canReadAudio(it.url) }?.let { c ->
                SourceTelemetry.recordStreamFound(AudiusSource.NAME)
                picked[AudiusSource.NAME] = "direct:${c.url}"
                val label = if (c.bitrateKbps > 0) "${AudiusSource.NAME} · ${c.bitrateKbps} kbps" else AudiusSource.NAME
                StreamInfo(c.url, c.url, label, t.cover ?: c.cover, c.title)
            }.also {
                val dt = System.currentTimeMillis() - t0
                if (it != null) recordVpnSuccess(vpnOn, AudiusSource.NAME, dt)
                log += "Audius звук: ${if (it != null) "готов" else "нет"} за ${dt / 100 / 10.0} с"
            }
        }
        fun startAudius() = launchIfHealthy(AudiusSource.NAME, ::launchAudius)

        // Jamendo — легальный каталог независимых артистов (Creative Commons).
        // Работает, только если в настройках задан client_id; пустой ключ = источник выключен.
        fun launchJamendo() = searchPool.submit<StreamInfo?> {
            if (jamendoBreaker.open) return@submit null
            val clientId = appCtx?.let { Settings.jamendoClientId(it) }.orEmpty()
            if (clientId.isBlank()) return@submit null
            val t0 = System.currentTimeMillis()
            val got = runCatching { JamendoSource.search(t.query, clientId) }
            val err = got.exceptionOrNull()
            if (isBreakerFailure(err)) {
                jamendoBreaker.fail()
                recordVpnFailure(vpnOn, JamendoSource.NAME)
            } else {
                jamendoBreaker.ok()
            }
            val raw = got.getOrDefault(emptyList())
            val ok = rankWithMatcher(t, raw) { Triple(it.title, it.artist, it.durationSec) }
                .filter { TrackMatcher.matchScore(t, it.title, it.artist, it.durationSec) >= 55 }
            log += "Jamendo [${t.query.take(40)}]: результатов ${raw.size}, подошло ${ok.size}" + why(err)
            if (ok.isNotEmpty()) foundOn += JamendoSource.NAME
            ok.take(2).firstOrNull { !isBlacklisted(it.url) && Http.canReadAudio(it.url) }?.let { c ->
                picked[JamendoSource.NAME] = "direct:${c.url}"
                StreamInfo(c.url, c.url, JamendoSource.NAME, t.cover ?: c.cover, c.title)
            }.also {
                val dt = System.currentTimeMillis() - t0
                if (it != null) recordVpnSuccess(vpnOn, JamendoSource.NAME, dt)
                log += "Jamendo звук: ${if (it != null) "готов" else "нет"} за ${dt / 100 / 10.0} с"
            }
        }
        fun startJamendo() = launchIfHealthy(JamendoSource.NAME, ::launchJamendo)

        /**
         * Общий запуск простого открытого источника: поиск, проверка совпадения,
         * проверка, что ссылка реально играет. Так устроены Audius и Jamendo выше,
         * а здесь тот же код один раз для всех новых источников 5+5.
         * [minScore] ниже у радио: станция называется жанром, а не песней.
         */
        fun launchOpenSource(name: String, minScore: Int = 55, fetch: () -> List<MusicSearch.Option>) =
            submitScoped {
                val t0 = System.currentTimeMillis()
                val got = runCatching { fetch() }
                val err = got.exceptionOrNull()
                if (isBreakerFailure(err, scope.cancelled.get())) recordVpnFailure(vpnOn, name, err)
                if (scope.cancelled.get() || Thread.currentThread().isInterrupted) return@submitScoped null
                val raw = got.getOrDefault(emptyList())
                val ok = rankWithMatcher(t, raw) { Triple(it.title, it.artist, it.durationSec) }
                    .filter { TrackMatcher.matchScore(t, it.title, it.artist, it.durationSec) >= minScore }
                    // Студийка != концерт: live-кандидат для студийного трека не берём.
                    .filter {
                        val wantedLive = "live" in TrackMatcher.extractVersionTags(t.title)
                        val candLive = "live" in TrackMatcher.extractVersionTags(it.title) ||
                            name == "Live Music Archive"
                        wantedLive == candLive
                    }
                log += "$name [${t.query.take(40)}]: результатов ${raw.size}, подошло ${ok.size}" + why(err)
                if (ok.isNotEmpty()) foundOn += name
                // Build 257: FLAC открытых архивов (Internet Archive, Bandcamp
                // name-your-price, Musopen) не теряется: кандидаты сортируются
                // по качеству, метка формата честная, confirmedFlac по расширению.
                ok.sortedByDescending { qualityScore(it.url, it.source) }
                    .take(4).firstOrNull { !isBlacklisted(it.url) && Http.canReadAudio(it.url) }?.let { c ->
                    picked[name] = "direct:${c.url}"
                    val ext = c.url.substringBefore('?').substringAfterLast('.', "").uppercase()
                    val label = if (ext in setOf("FLAC", "WAV", "MP3", "OGG", "M4A", "AAC", "OPUS"))
                        "$name · $ext" else name
                    StreamInfo(c.url, c.url, label, t.cover ?: c.cover, c.title, ext == "FLAC" || ext == "WAV")
                }.also {
                    val dt = System.currentTimeMillis() - t0
                    if (it != null) recordVpnSuccess(vpnOn, name, dt)
                    else if (ok.isNotEmpty() && !scope.cancelled.get() && !Thread.currentThread().isInterrupted) recordVpnFailure(vpnOn, name) // нашлось, но не играет — битый файл
                    log += "$name звук: ${if (it != null) "готов" else "нет"} за ${dt / 100 / 10.0} с"
                }
            }

        // --- Волна 2: только живые музыкальные источники (без мёртвых 403/архивов/радиостанций в обычном поиске песен). ---
        fun launchOpenWave2(): List<java.util.concurrent.Future<StreamInfo?>> {
            val includeAll = collect != null
            val europeanaKey = appCtx?.let { Settings.europeanaApiKey(it) }.orEmpty()
            val pixabayKey = appCtx?.let { Settings.pixabayApiKey(it) }.orEmpty()
            return listOfNotNull(
                launchMp3uk(),
                launchMp3krol(),
                launchMuzrecord(),
                startAudius(),
                startJamendo(),
                if (!includeAll) null else launchIfHealthy(IncompetechSource.NAME) {
                    launchOpenSource(IncompetechSource.NAME) { IncompetechSource.search(t.query) }
                },
                if (!includeAll) null else launchIfHealthy(PeerTubeSource.NAME) {
                    launchOpenSource(PeerTubeSource.NAME) { PeerTubeSource.search(t.query) }
                },
                if (!includeAll) null else launchIfHealthy(NewgroundsSource.NAME) {
                    launchOpenSource(NewgroundsSource.NAME) { NewgroundsSource.search(t.query) }
                },
                if (!includeAll) null else launchIfHealthy(OcRemixSource.NAME) {
                    launchOpenSource(OcRemixSource.NAME) { OcRemixSource.search(t.query) }
                },
                if (!includeAll) null else launchIfHealthy(LibraryOfCongressSource.NAME) {
                    launchOpenSource(LibraryOfCongressSource.NAME) { LibraryOfCongressSource.search(t.query) }
                },
                if (!includeAll) null else launchIfHealthy(RadioBrowserSource.NAME) {
                    launchOpenSource(RadioBrowserSource.NAME, minScore = 40) { RadioBrowserSource.search(t.query) }
                },
                if (!includeAll) null else launchIfHealthy(SomaFmSource.NAME) {
                    launchOpenSource(SomaFmSource.NAME, minScore = 40) { SomaFmSource.search(t.query) }
                },
                if (!vpnOn || europeanaKey.isBlank()) null else launchIfHealthy(EuropeanaSource.NAME) {
                    launchOpenSource(EuropeanaSource.NAME) {
                        EuropeanaSource.search(t.query, europeanaKey)
                    }
                },
                if (!vpnOn || pixabayKey.isBlank()) null else launchIfHealthy(PixabayMusicSource.NAME) {
                    launchOpenSource(PixabayMusicSource.NAME) {
                        PixabayMusicSource.search(t.query, pixabayKey)
                    }
                },
                if (!vpnOn || !includeAll) null else launchIfHealthy(NtsMixtapesSource.NAME) {
                    launchOpenSource(NtsMixtapesSource.NAME, minScore = 40) { NtsMixtapesSource.search(t.query) }
                },
            )
        }

        // --- Опциональные источники (ночь 249): выключены, пока Danil сам не задаст
        // ключ, тумблер или свой сервер в «Ключах источников». Превью не берём. ---
        fun optionalOptions(tracks: List<OptionalTrack>, name: String) = tracks
            .filter { !it.streamUrl.isNullOrBlank() }
            .map { MusicSearch.Option(it.title, it.artist, it.durationSec, it.streamUrl!!, it.coverUrl, name) }
        // Настройки опциональных источников читаем один раз на поиск. Выключенный
        // источник даёт null до запуска: ни сети, ни потоков, ни парсинга.
        val ctx249 = appCtx
        val audiomackKey = ctx249?.let { Settings.audiomackKey(it) }.orEmpty()
        val mirloKey = ctx249?.let { Settings.mirloKey(it) }.orEmpty()
        val dogmazicOn = ctx249?.let { Settings.dogmazicOn(it) } == true
        val archiveOn = ctx249?.let { Settings.internetArchiveOn(it) } == true
        val subsonicBase = ctx249?.let { Settings.subsonicBase(it) }.orEmpty()
        val subsonicUser = ctx249?.let { Settings.subsonicUser(it) }.orEmpty()
        val subsonicPass = ctx249?.let { Settings.subsonicPass(it) }.orEmpty()
        val audiomack = if (audiomackKey.isBlank()) null
            else launchIfHealthy("Audiomack") {
                launchOpenSource("Audiomack") {
                    val url = OptionalSources.audiomackSearchUrl(t.query, audiomackKey)
                    if (url == null) emptyList()
                    else optionalOptions(OptionalSources.parseAudiomack(Http.get(url, timeoutMs = 5500)), "Audiomack")
                }
            }
        val mirlo = if (mirloKey.isBlank()) null
            else launchIfHealthy("Mirlo") {
                launchOpenSource("Mirlo") {
                    val url = OptionalSources.mirloSearchUrl(t.query)
                    if (url == null) emptyList()
                    else optionalOptions(OptionalSources.parseMirlo(Http.get(url, timeoutMs = 5500)), "Mirlo")
                }
            }
        val dogmazic = if (!dogmazicOn) null
            else launchIfHealthy("Dogmazic") {
                launchOpenSource("Dogmazic") {
                    val url = OptionalSources.dogmazicSearchUrl(t.query)
                    if (url == null) emptyList()
                    else optionalOptions(OptionalSources.parseDogmazic(Http.get(url, timeoutMs = 5500)), "Dogmazic")
                }
            }
        val internetArchive = if (!archiveOn) null
            else launchIfHealthy("Internet Archive") {
                launchOpenSource("Internet Archive") {
                    val url = OptionalSources.internetArchiveSearchUrl(t.query) ?: return@launchOpenSource emptyList()
                    val hits = OptionalSources.parseInternetArchiveSearch(Http.get(url, timeoutMs = 6500))
                    // Поток даёт список файлов: проверяем первые три элемента архива.
                    hits.take(3).flatMap { hit ->
                        val id = hit.pageUrl?.substringAfterLast('/') ?: return@flatMap emptyList()
                        val meta = OptionalSources.internetArchiveMetadataUrl(id) ?: return@flatMap emptyList()
                        runCatching {
                            optionalOptions(
                                OptionalSources.parseInternetArchiveFiles(id, Http.get(meta, timeoutMs = 6500)),
                                "Internet Archive",
                            )
                        }.getOrDefault(emptyList())
                    }
                }
            }
        val openSubsonic = if (subsonicBase.isBlank() || subsonicUser.isBlank() || subsonicPass.isEmpty()) null
            else launchIfHealthy("OpenSubsonic") {
                launchOpenSource("OpenSubsonic") {
                    // Свой сервер Danil, его логин и пароль; соль новая на каждый поиск.
                    val salt = java.util.UUID.randomUUID().toString().replace("-", "").take(12)
                    val base = subsonicBase
                    val user = subsonicUser
                    val pass = subsonicPass
                    val url = OptionalSources.openSubsonicSearchUrl(base, user, pass, salt, t.query)
                    if (url == null) emptyList()
                    else optionalOptions(
                        OptionalSources.parseOpenSubsonicSearch(Http.get(url, timeoutMs = 6500), base, user, pass, salt),
                        "OpenSubsonic",
                    )
                }
            }

        // --- Новые источники с VPN: запускаются внутри launchOpenWave2() (только при VPN и во Волне 2). ---

        // Telegram (свой аккаунт): встроенный поиск музыки, файлы обычно 320 kbps, бывает FLAC. Только по нажатию —
        // в фоновой подготовке не используем: Telegram ограничивает частые запросы.
        fun launchTelegram() = searchPool.submit<StreamInfo?> {
            if (bg || !Telegram.available) return@submit null
            val t0 = System.currentTimeMillis()
            val raw = try { Telegram.search(t.query) } catch (e: Exception) {
                recordVpnFailure(vpnOn, "Telegram")
                log += "Telegram: ${(e as? UserError)?.message ?: e.message}"
                return@submit null
            }
            val ok = rankWithMatcher(t, raw) { Triple(it.title, it.artist, it.durationSec) }
            log += "Telegram [${t.query.take(40)}]: результатов ${raw.size}, подошло ${ok.size}" +
                raw.take(5).joinToString("") { c -> "\n  ${if (c in ok) "✓" else "✗"} ${c.title.take(60)} | ${c.artist.take(30)} | ${c.durationSec} с | ${c.format} ${c.kbps}" } +
                "\n  за ${(System.currentTimeMillis() - t0) / 100 / 10.0} с"
            // Из подходящих — без потерь, затем лучший битрейт (среди первых трёх).
            val best = ok.take(3).sortedWith(compareByDescending<Telegram.Found> { it.format == "FLAC" }.thenByDescending { it.kbps })
                .firstOrNull { !isBlacklisted("tg:${it.remoteId}|${it.label}") } ?: return@submit null
            foundOn += "Telegram"
            picked["Telegram"] = "tg:${best.remoteId}|${best.label}"
            val u = Telegram.streamUrl(best.remoteId)
            if (isBlacklisted(u)) return@submit null
            recordVpnSuccess(vpnOn, "Telegram", System.currentTimeMillis() - t0)
            StreamInfo(u, u, best.label, t.cover, best.title)
        }
        val telegram = if (bg || !Telegram.available) null else launchIfHealthy("Telegram", ::launchTelegram)

        // ВКонтакте (свой аккаунт, веб-сессия как у сайта): почти вся русская музыка. Только по нажатию —
        // в фоновой подготовке не используем: ВК ограничивает частые запросы.
        fun launchVk() = searchPool.submit<StreamInfo?> {
            if (bg || !VkSource.available) return@submit null
            val t0 = System.currentTimeMillis()
            val raw = try { VkSource.search(t.query) } catch (e: Exception) {
                recordVpnFailure(vpnOn, "VK")
                log += "ВК: ${(e as? UserError)?.message ?: e.message}"
                return@submit null
            }
            val ok = rankWithMatcher(t, raw) { Triple(it.title, it.artist, it.durationSec) }
            val vkNote = if (raw.isEmpty() && VkSource.lastSearchNote.isNotBlank()) " · ${VkSource.lastSearchNote}" else ""
            log += "ВК [${t.query.take(40)}]: результатов ${raw.size}, подошло ${ok.size}$vkNote" +
                raw.take(5).joinToString("") { c -> "\n  ${if (c in ok) "✓" else "✗"} ${c.title.take(60)} | ${c.artist.take(30)} | ${c.durationSec} с" } +
                "\n  за ${(System.currentTimeMillis() - t0) / 100 / 10.0} с"
            if (ok.isEmpty()) return@submit null
            // Ссылки ВК недолговечны: для лучших вариантов берём свежие одним запросом, первый играющий — в дело.
            val best = runCatching { VkSource.streamOf(t, ok.take(5)) }.getOrNull() ?: return@submit null
            if (isBlacklisted(best.second.url, best.second.pageUrl)) return@submit null
            foundOn += "ВК"
            picked[VkSource.SOURCE_NAME] = best.first
            recordVpnSuccess(vpnOn, "VK", System.currentTimeMillis() - t0)
            best.second
        }
        val vk = if (bg || !VkSource.available) null else launchIfHealthy("VK", ::launchVk)

        // YouTube Music, вкладка «Песни»: с исполнителем и длительностью — находит и официальные авто-треки («Исполнитель – Topic»),
        // которых нет в обычном поиске YouTube. Ищем на самом телефоне, без Python; не вышло — через открытые зеркала.
        fun launchYtm() = searchPool.submit<StreamInfo?> {
            if (bg && ytmBreaker.open) { log += "YouTube Music: пропущен — YouTube не отвечает с этого телефона (проверю снова через пару минут)"; return@submit null }
            val t0 = System.currentTimeMillis()
            var via = ""
            val raw = runCatching { NewPipeSource.searchSongs(t.query) { via = it } }.getOrDefault(emptyList())
            if (raw.isEmpty() && via.contains("не ответил")) {
                ytmBreaker.fail()
                recordVpnFailure(vpnOn, "YouTube Music")
            } else if (raw.isNotEmpty()) {
                ytmBreaker.ok()
            }
            val ok = rankWithMatcher(t, raw) { Triple(it.title, it.artist, it.durationSec) }
            log += "YouTube Music [${t.query.take(40)}]: результатов ${raw.size}, подошло ${ok.size} · $via" +
                raw.take(5).joinToString("") { c -> "\n  ${if (c in ok) "✓" else "✗ " + Match.reason(t, c.title, c.artist, c.durationSec)} · ${c.title.take(50)} | ${c.artist.take(26)} | ${c.durationSec} с" } +
                "\n  поиск за ${(System.currentTimeMillis() - t0) / 100 / 10.0} с"
            if (ok.isNotEmpty()) foundOn += "YouTube Music"
            ok.filter { it.url !in unavailableSeen && !isBlacklisted(it.url) }.take(3).firstNotNullOfOrNull { c ->
                val t1 = System.currentTimeMillis()
                val errs = java.util.concurrent.ConcurrentLinkedQueue<String>()
                Ytdlp.withBackground(bg) { Downloader.streamOf(c.url, "YouTube Music", c.title, errs) }
                    ?.takeUnless { isBlacklisted(it.url, it.pageUrl) }
                    .also {
                        problems += errs
                        if (it == null && isUnavailableError(errs)) unavailableSeen += c.url
                        log += "YouTube Music звук «${c.title.take(40)}»: ${if (it != null) "готов" else "не играет — " + errs.joinToString("; ").ifBlank { "без объяснения" }.take(200)} за ${(System.currentTimeMillis() - t1) / 100 / 10.0} с"
                    }
            }.also {
                if (it != null) recordVpnSuccess(vpnOn, "YouTube Music", System.currentTimeMillis() - t0)
            }
        }
        val ytm = launchIfHealthy("YouTube Music", ::launchYtm)

        // Каждая площадка ищется двумя путями сразу — средствами телефона и через yt-dlp. Это отдельные участники гонки:
        // раньше второй путь ждал, пока сдастся первый, и медленный отказ одного задерживал всё.
        fun lines(raw: List<Downloader.Candidate>, ok: List<Downloader.Candidate>) =
            if (ok.isEmpty() && raw.isNotEmpty() && raw.all { Match.reason(t, it.title, it.author, it.duration) == "другое название" }) " · ничего похожего" else
            raw.take(5).joinToString("") { c ->
            "\n  ${if (c in ok) "✓" else "✗ " + Match.reason(t, c.title, c.author, c.duration)} · ${c.title.take(50)} | ${c.author.take(26)} | ${c.duration} с"
        }
        fun sounds(name: String, candidates: List<Downloader.Candidate>): StreamInfo? {
            // Ссылки берём по две одновременно (лучший вариант может оказаться платным — DRM или удалённым), до 4 вариантов.
            val fresh = candidates.filter { it.url !in drmSeen && it.url !in unavailableSeen && !isBlacklisted(it.url) }
            if (fresh.size < candidates.size) log += "$name: платных/недоступных знаем заранее — ${candidates.size - fresh.size} пропущено, не тратя время"
            return fresh.take(4).chunked(2).firstNotNullOfOrNull { pair ->
                val completed = java.util.concurrent.ExecutorCompletionService<StreamInfo?>(searchPool)
                val tasks = pair.map { c -> completed.submit(java.util.concurrent.Callable { Ytdlp.withBackground(bg) {
                    val t0 = System.currentTimeMillis()
                    if (Service.of(c.url).let { it != Service.YOUTUBE && it != Service.YOUTUBE_MUSIC && it != Service.SOUNDCLOUD }) App.awaitReady() // YouTube и SoundCloud берёт и телефон — движок не ждём
                    val errs = java.util.concurrent.ConcurrentLinkedQueue<String>()
                    Downloader.streamOf(c.url, name.substringBefore(" ("), c.title, errs)?.takeUnless { isBlacklisted(it.url, it.pageUrl) }.also {
                        problems += errs
                        // Платная или удалённая запись повторной попыткой не оживает — запоминаем на сеанс.
                        if (it == null && errs.any { e -> e.contains("DRM") || e.contains("платн", ignoreCase = true) }) drmSeen += c.url
                        if (it == null && isUnavailableError(errs)) unavailableSeen += c.url
                        log += "$name звук «${c.title.take(40)}»: ${if (it != null) "готов" else "не играет — " + (errs.joinToString("; ").ifBlank { "без объяснения" }).take(400)} за ${(System.currentTimeMillis() - t0) / 100 / 10.0} с"
                    }
                } }) }
                try {
                    firstReadyStream(completed, tasks.size)
                } finally {
                    tasks.forEach { if (!it.isDone) it.cancel(true) }
                }
            }
        }
        val onPhone = (if (light) emptyList() else sources.take(2)).map { (site, query) ->
            val name = "$site (на телефоне)"
            launchIfHealthy(site) {
                waiting += name
                searchPool.submit<StreamInfo?> {
                    val t0 = System.currentTimeMillis()
                    try {
                        val breaker = if (site == "SoundCloud") scPhoneBreaker else ytPhoneBreaker
                        if (bg && breaker.open) { log += "$name: пропущен — не отвечает с этого телефона"; return@submit null }
                        val got = runCatching { NewPipeSource.search(site == "SoundCloud", query.substringAfter(':')) }
                        if (got.isFailure) {
                            breaker.fail()
                            recordVpnFailure(vpnOn, site)
                        } else {
                            breaker.ok()
                        }
                        val raw = got.getOrNull().orEmpty().take(10).map {
                            Downloader.Candidate(it.url, it.title, listOf(it.artist, it.title.substringBefore(" - ", "")).filter { x -> x.isNotBlank() }.joinToString(" | "), it.durationSec, site, 0)
                        }
                        val ok = rankWithMatcher(t, raw) { Triple(it.title, it.author, it.duration) }
                        log += "$name: результатов ${raw.size}, подошло ${ok.size}" + why(got.exceptionOrNull()) + lines(raw, ok)
                        if (ok.isNotEmpty()) foundOn += site
                        sounds(name, ok).also {
                            if (it != null) recordVpnSuccess(vpnOn, site, System.currentTimeMillis() - t0)
                        }
                    } finally { waiting -= name }
                }
            }
        }
        fun startViaYtdlp() = (if (light) emptyList() else sources).map { (site, query) ->
            val name = if (query.startsWith("scsearch10")) "$site по названию" else "$site (yt-dlp)"
            launchIfHealthy(site) {
                waiting += name
                searchPool.submit<StreamInfo?> {
                    val t0 = System.currentTimeMillis()
                    try {
                        Ytdlp.withBackground(bg) {
                            if (bg && site == "YouTube" && ytBreaker.open) { log += "$name: пропущен — YouTube не отвечает с этого телефона"; return@withBackground null }
                            App.awaitReady()
                            val got = runCatching { Downloader.searchOrThrow(query, site) }
                            if (site == "YouTube") { if (got.isFailure) ytBreaker.fail() else ytBreaker.ok() }
                            if (got.isFailure) recordVpnFailure(vpnOn, site)
                            val raw = got.getOrNull().orEmpty()
                            val ok = rankWithMatcher(t, raw) { Triple(it.title, it.author, it.duration) }
                            log += "$name: результатов ${raw.size}, подошло ${ok.size}" + why(got.exceptionOrNull()) + lines(raw, ok)
                            if (ok.isNotEmpty()) foundOn += site
                            sounds(name, ok).also {
                                if (it != null) recordVpnSuccess(vpnOn, site, System.currentTimeMillis() - t0)
                            }
                        }
                    } finally { waiting -= name }
                }
            }
        }
        fun startSpare(): List<java.util.concurrent.Future<StreamInfo?>> {
            if (light) return emptyList()
            val sources = WebSearch.playbackSources
            val byHealth = VpnSourceMemory.orderSources(vpnOn, sources.keys.toList())
            // Без VPN русские живые источники — первыми, остальные по здоровью сети как раньше.
            val names = if (vpnOn) byHealth
                else russianSpareFirst.filter { it in sources } + byHealth.filter { it !in russianSpareFirst }
            return names.mapNotNull { name ->
                if (name == "Live Music Archive" && !TrackMatcher.sameVersion(t.title, t.title + " live")) return@mapNotNull null
                val lookup = sources.getValue(name)
                launchIfHealthy(name) {
                    searchPool.submit<StreamInfo?> { Ytdlp.withBackground(bg) {
                        val startedAt = System.currentTimeMillis()
                        val candidates = LinkedHashSet<String>()
                        for (query in WebSearch.playbackQueries(t)) {
                            if (Thread.currentThread().isInterrupted) break
                            val results = runCatching { lookup(query) }.getOrElse { error ->
                                if (isBreakerFailure(error)) recordVpnFailure(vpnOn, name)
                                emptyList()
                            }
                            val matches = WebSearch.rankCandidates(t, results)
                                .filter { TrackMatcher.sameVersion(t.title, it.title) && TrackMatcher.fullLength(t.durationSec,it.duration) }
                                .filter { !it.source.startsWith("Openverse") && it.source !in setOf("ccMixter","Scott Buckley") || TrackMatcher.matchScore(t, it.title, it.artist, it.duration) >= 70 }
                                .sortedWith(compareByDescending<WebResult> {
                                    TrackMatcher.matchScore(t, it.title, it.artist, it.duration)
                                }.thenByDescending { qualityScore(it.url, it.source) })
                            var found = false
                            for (w in matches.filter { candidates.add(it.url) && !isBlacklisted(it.url) }.take(3)) {
                                if (Thread.currentThread().isInterrupted) return@withBackground null
                                val stream = if (w.direct) {
                                    Http.inspectAudio(w.url)?.let { probe ->
                                        val sourceKey = w.source.substringBefore(" ·")
                                        picked.putIfAbsent(sourceKey, "direct:${w.url}")
                                        val source = if (probe.isFlac) "$sourceKey · FLAC" else w.source
                                        StreamInfo(w.url, w.pageUrl ?: w.url, source, t.cover ?: w.cover, w.title, probe.isFlac)
                                    }
                                } else Downloader.streamOf(w.url, w.source, w.title, problems)
                                    ?.takeUnless { isBlacklisted(it.url, it.pageUrl) }
                                if (stream != null) {
                                    found = true
                                    recordVpnSuccess(vpnOn, name, System.currentTimeMillis() - startedAt)
                                    if (collect == null) return@withBackground stream
                                    collect(Option(stream.source, stream.title, if (w.direct) "direct:${w.url}" else w.url, stream))
                                }
                            }
                            if (found) break
                        }
                        null
                    } }
                }
            }
        }
        fun startWave2(): List<java.util.concurrent.Future<StreamInfo?>> {
            if (light) return emptyList()
            return launchOpenWave2() + listOfNotNull(startYandex()) + startViaYtdlp().filterNotNull() + startSpare()
        }
        val started = System.currentTimeMillis()
        if (collect != null) {
            val yandex = startYandex()
            val viaYtdlp = startViaYtdlp()
            val spare = startSpare()
            val extraWave2 = launchOpenWave2()
            val soundcloud = listOfNotNull(viaYtdlp.getOrNull(0), onPhone.getOrNull(0), viaYtdlp.getOrNull(2))
            // Порядок показа — как приоритет Danil: Hitmotop, Muzofond, SoundCloud, остальные; LightAudio по качеству.
            val jobs = listOfNotNull(remembered, hitmotop, lmusic, muzmo, muzofond, muzsky, hitplayer, muzok) + soundcloud +
                listOfNotNull(zaycev, vk, telegram, ytm, onPhone.getOrNull(1), viaYtdlp.getOrNull(1), yandex, jiosaavn,
                    audiomack, mirlo, dogmazic, internetArchive, openSubsonic, lightaudio) + extraWave2 + spare
            // Режим «показать все источники»: отдаём каждый найденный вариант сразу, как только площадка ответила.
            val told = HashSet<Any>()
            while (true) {
                for (f in jobs) {
                    if (!f.isDone || !told.add(f)) continue
                    val s = runCatching { f.get() }.getOrNull() ?: continue
                    val where = picked[s.source.substringBefore(" ·")] ?: s.pageUrl.takeIf { it != s.url && it.startsWith("http") } ?: s.url.takeIf { f in spare && it.startsWith("https://") }?.let { "direct:$it" } ?: continue
                    collect(Option(s.source, s.title, where, s))
                }
                if (jobs.all { it.isDone } || System.currentTimeMillis() - started >= 9_000) break
                Thread.sleep(20)
            }
            jobs.forEach { if (!it.isDone) it.cancel(true) }
            throw UserError("источники собраны")
        }
        val preferSoundCloud = Settings.sourceOrder(App.instance) == Settings.SourceOrder.SOUNDCLOUD
        // Быстрый приоритет — только запомненный источник (выбор человека).
        // SoundCloud сюда больше не входит: раньше он выигрывал гонку почти всегда,
        // а по приоритету Danil он третий, после Hitmotop и Muzofond.
        val fastPriority = listOfNotNull(remembered)
        // Волна 1: проверенные РФ-каталоги, личные и включённые пользователем источники.
        // Запасные/медленные/зарубежные площадки стартуют только во Волне 2 (startWave2).
        val namedFallback = linkedMapOf(
            "Hitmotop" to hitmotop,
            "Lmusic" to lmusic,
            "Muzmo" to muzmo,
            "Muzofond" to muzofond,
            "Muzsky" to muzsky,
            "Hitplayer" to hitplayer,
            "Muzok" to muzok,
            "SoundCloud" to onPhone.getOrNull(0),
            "Zaycev" to zaycev,
            "VK" to vk,
            "Telegram" to telegram,
            "YouTube Music" to ytm,
            "YouTube" to onPhone.getOrNull(1),
            "JioSaavn" to jiosaavn,
            "Audiomack" to audiomack,
            "Mirlo" to mirlo,
            "Dogmazic" to dogmazic,
            "Internet Archive" to internetArchive,
            "OpenSubsonic" to openSubsonic,
            "LightAudio" to lightaudio, // последний при равном качестве, 320 выигрывает по qualityFirstBonus
        )
        // Порядок больше НЕ пересортировываем по «здоровью» сети, иначе приоритет Danil плывёт.
        // VpnSourceMemory остаётся только фильтром паузы: источник в cooldown откладывается
        // в launchIfHealthy и пробуется вторым проходом, если остальные не ответили.
        val fallback = namedFallback.values.filterNotNull()
        val hasWave1Flac = telegram != null || openSubsonic != null || mirlo != null || internetArchive != null || dogmazic != null
        // Фора, чтобы Hitmotop/Muzofond/Zaycev 320 успели ответить, прежде чем возьмём слабый 128 kbps поток.
        // Для фоновой предзагрузки следующего трека (preferHighQuality) спокойно ждём лучший битрейт / FLAC.
        val graceMs = when {
            preferHighQuality -> 1_800L
            preferSoundCloud -> 450L
            else -> 650L
        }
        awaitStream(
            started = started,
            graceMs = graceMs,
            fastPriority = fastPriority,
            fallback = fallback,
            slowDelayMs = 1600L,
            startSlow = if (light) null else ::startWave2,
            onTimeout = { log += "Ждал площадки 25 с — не дождался" },
            wanted = t,
            hasWave1FlacSource = hasWave1Flac,
        )?.let { return it }

        // Второй проход: если все здоровые источники не дали поток, пробуем отложенные в VPN-паузе.
        if (!light && !scope.cancelled.get() && cooledLaunchers.isNotEmpty()) {
            val toRetry = synchronized(cooledLaunchers) { cooledLaunchers.toList() }
            log += "Активные источники не ответили — пробую отложенные: ${toRetry.map { it.first }.distinct().joinToString(", ")}"
            val retryJobs = toRetry.mapNotNull { (_, launch) -> runCatching { launch() }.getOrNull() }
            if (retryJobs.isNotEmpty()) {
                awaitStream(
                    started = System.currentTimeMillis(),
                    graceMs = 400L,
                    totalMs = 12_000L,
                    fastPriority = emptyList(),
                    fallback = retryJobs,
                    wanted = t,
                )?.let { return it }
            }
        }

        if (light) throw UserError("В быстрых источниках не нашлась")
        if (problems.isNotEmpty()) log += "Ошибки:\n  " + problems.distinct().joinToString("\n  ") { it.take(160) }
        // Честно: где песня есть и почему не играет (чаще всего — платная на SoundCloud).
        val drm = problems.filter { it.contains("DRM") || it.contains("платн", ignoreCase = true) }.map { it.substringBefore(":") }.distinct()
        val missing = listOf("SoundCloud", "YouTube").filter { it !in foundOn }
        throw UserError(buildString {
            if (problems.any { it.contains(Downloader.YT_BLOCKED) }) append("Песня есть на YouTube, но ${Downloader.YT_BLOCKED}. " +
                "В меню источников можно проверить другие площадки.")
            else if (drm.isNotEmpty()) append("На ${drm.joinToString(" и ")} песня есть, но платная (DRM) — бесплатно её не включить.")
            else if (problems.isNotEmpty()) append("Нашёл, но не играет: ${problems.first()}.")
            else append("Не нашёл «${t.label}».")
            if (missing.isNotEmpty()) append(" На ${missing.joinToString(" и ")} её нет.")
            append(" Искал: Hitmotop, Lmusic, Muzmo, Muzofond, Muzsky, Hitplayer, Mp3uk, Muzok, Mp3krol, Muzrecord, SoundCloud, Zaycev, JioSaavn, Audius, Jamendo, Incompetech, PeerTube, Newgrounds, OC ReMix, Library of Congress, RadioBrowser, SomaFM, LightAudio," + (if (vpnOn) " Europeana, PixabayMusic, NTS," else "") + " Hearthis, KEXP, PROMODJ, Tunguska, Русский архив, Википедия RU, Free Music Archive, Musopen, Openverse, ccMixter, Scott Buckley," + (if (Telegram.ready) " Telegram," else "") + (if (VkSource.loggedIn) " ВК," else "") + " SoundCloud, YouTube, YouTube Music, Яндекс, Rutube, Dailymotion, Bandcamp, Internet Archive, Live Music Archive и Netlabels.")
            append(" Нажмите на это сообщение, чтобы проверить альтернативные источники.")
        })
    }

    internal fun firstReadyStream(
        completed: java.util.concurrent.CompletionService<StreamInfo?>,
        count: Int,
    ): StreamInfo? {
        repeat(count) {
            val task = completed.take()
            try {
                task.get()?.let { return it }
            } catch (_: java.util.concurrent.ExecutionException) {
            } catch (_: java.util.concurrent.CancellationException) {
            }
        }
        return null
    }

    // Быстрая Волна 1: проверенные РФ-каталоги, личные и включённые серые источники.
    // Редкие/медленные/зарубежные площадки уходят во Волну 2 (только если Волна 1 не успела или промахнулась).
    internal val WAVE1_SOURCES = setOf(
        "Hitmotop", "Lmusic", "Muzmo", "Muzofond", "Muzsky",
        "Hitplayer", "Muzok", "Zaycev", "LightAudio",
        "VK", "Telegram", "YouTube Music", "YouTube", "SoundCloud", "JioSaavn",
        "Audiomack", "Mirlo", "Dogmazic", "Internet Archive", "OpenSubsonic",
    )

    internal fun isWave1Source(name: String): Boolean = name in WAVE1_SOURCES

    internal fun shouldStartSlowWave(
        slowStarted: Boolean,
        hasWinner: Boolean,
        elapsedMs: Long,
        slowDelayMs: Long,
        wave1AllDone: Boolean,
    ): Boolean = !slowStarted && !hasWinner && (elapsedMs >= slowDelayMs || wave1AllDone)

    fun upgradeRememberedIfBetter(t: Track, better: StreamInfo, where: String?) {
        if (pinned(t) != null) return
        val highQuality = better.confirmedFlac || isLossless(better.url, better.source) || kbpsOf(better.source) >= 256
        if (!highQuality || isBlacklisted(better.url, better.pageUrl)) return
        if (liveMismatch(t.title, better.title, better.source)) return
        val k = key(t)
        if (!where.isNullOrBlank()) remember(k, where)
        resolvedStore(k, better)
        done[k] = System.currentTimeMillis() to better
    }

    internal fun effectiveGraceMs(baseGraceMs: Long, bestStream: StreamInfo?): Long {
        if (bestStream == null) return baseGraceMs
        if (bestStream.confirmedFlac || isLossless(bestStream.url, bestStream.source) || kbpsOf(bestStream.source) >= 256) {
            return 0L
        }
        if (kbpsOf(bestStream.source) in 1..128) {
            return maxOf(baseGraceMs, 1450L)
        }
        return baseGraceMs
    }

    internal fun awaitStream(
        started: Long,
        graceMs: Long,
        totalMs: Long = 25_000L,
        fastPriority: List<java.util.concurrent.Future<StreamInfo?>>,
        fallback: List<java.util.concurrent.Future<StreamInfo?>>,
        startSlow: (() -> List<java.util.concurrent.Future<StreamInfo?>>)? = null,
        onTimeout: () -> Unit = {},
        wanted: Track? = null,
        slowDelayMs: Long = 1600L,
        hasWave1FlacSource: Boolean = false,
    ): StreamInfo? {
        val vpnForRanking = runCatching { Net.vpnActive() }.getOrDefault(false)
        val ratings = mutableMapOf<String,Int>()
        fun streamScore(stream: StreamInfo): Int {
            val provider = stream.source.substringBefore(" ·").trim()
            val health = ratings.getOrPut(provider) {
                VpnSourceMemory.rankAdjustment(VpnSourceMemory.health(vpnForRanking, provider))
            }
            return this@Streams.streamScore(stream, wanted, health)
        }
        val consumed = java.util.Collections.newSetFromMap(
            java.util.IdentityHashMap<java.util.concurrent.Future<StreamInfo?>, Boolean>())
        var bestPriority: StreamInfo? = null
        var bestPriorityScore = Int.MIN_VALUE
        var slowStarted = startSlow == null
        val priority = fastPriority
        val allFallback = fallback.toMutableList()
        var fallbackStream: StreamInfo? = null
        var fallbackScore = Int.MIN_VALUE
        var firstReadyAt: Long? = null
        try {
            while (true) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                val elapsed = System.currentTimeMillis() - started
                for (f in priority) {
                    if (!f.isDone || !consumed.add(f) || f.isCancelled) continue
                    val stream = runCatching { f.get() }.getOrNull() ?: continue
                    val sc = streamScore(stream)
                    if (bestPriority == null || sc > bestPriorityScore) {
                        bestPriority = stream
                        bestPriorityScore = sc
                    }
                }
                if (allFallback.isNotEmpty()) {
                    for (f in allFallback) {
                        if (!f.isDone || !consumed.add(f) || f.isCancelled) continue
                        val stream = runCatching { f.get() }.getOrNull() ?: continue
                        val sc = streamScore(stream)
                        if (fallbackStream == null || sc > fallbackScore) {
                            fallbackStream = stream
                            fallbackScore = sc
                        }
                    }
                }
                val wave1AllDone = priority.all { it.isDone } && allFallback.all { it.isDone }
                if (shouldStartSlowWave(slowStarted, bestPriority != null || fallbackStream != null, elapsed, slowDelayMs, wave1AllDone)) {
                    slowStarted = true
                    val wave2 = startSlow!!.invoke()
                    if (wave2.isNotEmpty()) {
                        allFallback += wave2
                        continue
                    }
                }
                val alternate = fallbackStream
                val preferred = bestPriority
                val winner = if (preferred == null) {
                    alternate
                } else if (alternate != null && wanted != null) {
                    val preferredMatches = TrackMatcher.sameVersion(wanted.title,preferred.title)
                    val alternateMatches = TrackMatcher.sameVersion(wanted.title,alternate.title)
                    when {
                        !preferredMatches && alternateMatches -> alternate
                        preferredMatches && alternateMatches && alternate.confirmedFlac && !preferred.confirmedFlac -> alternate
                        preferredMatches && alternateMatches && !preferred.confirmedFlac &&
                            fallbackScore >= bestPriorityScore + 25 -> alternate
                        else -> preferred
                    }
                } else preferred

                val allStartedDone = priority.all { it.isDone } && allFallback.all { it.isDone }
                val grace = effectiveGraceMs(graceMs, alternate)
                val readyToPlay = preferred != null ||
                    (alternate != null && (allStartedDone || elapsed >= grace || fallbackScore >= 110))
                if (winner != null && readyToPlay) {
                    val readyAt = firstReadyAt ?: elapsed.also { firstReadyAt = it }
                    val winnerScore = if (winner === preferred) bestPriorityScore else fallbackScore
                    val skipFlacWait = !slowStarted && !hasWave1FlacSource && winnerScore >= 140
                    val lookForFlac = !skipFlacWait && wanted != null && !winner.confirmedFlac &&
                        elapsed < totalMs && elapsed - readyAt < (if (winnerScore >= 110) 40L else 115L) &&
                        (priority.any { !it.isDone } || allFallback.any { !it.isDone })
                    if (!lookForFlac) {
                        if (wanted != null) {
                            val candidates = (priority + allFallback).asSequence().filter { it.isDone && !it.isCancelled }
                                .mapNotNull { runCatching { it.get() }.getOrNull() }
                                .filter { it.url != winner.url && it.url.startsWith("https://") &&
                                    TrackMatcher.sameVersion(wanted.title,it.title) }
                                .distinctBy { it.url }.sortedByDescending(::streamScore).take(2).toList()
                            if (candidates.isNotEmpty()) reserves.put(key(wanted),System.currentTimeMillis() to candidates)
                        }
                        return winner
                    }
                }
                if (slowStarted && priority.all { it.isDone } && allFallback.all { it.isDone }) break
                if (elapsed > totalMs) {
                    onTimeout()
                    break
                }
                Thread.sleep(20)
            }
            return fallbackStream
        } finally {
            (priority + allFallback).forEach { if (!it.isDone) it.cancel(true) }
        }
    }
}

/**
 * Подготовка медиатеки заранее: в фоне, по одной песне, узнаём и запоминаем, где лежит каждая любимая.
 * После этого нажатие включает песню сразу, без поиска и без фрагмента.
 */
object Warm {
    private const val THREADS = 3
    private val pool = java.util.concurrent.Executors.newFixedThreadPool(THREADS + 1)
    @Volatile private var running = false
    @Volatile var left = 0; private set

    fun start(ctx: android.content.Context) {
        val app = ctx.applicationContext
        // Батарея: подготовка медиатеки подождёт зарядки, при низком заряде не стартуем.
        if (running || Settings.warm(app) == Settings.Warm.OFF || BatteryEcoMode.isEcoActive(app)) return
        running = true
        pool.execute {
            try {
                // Всё, что ещё не лежит на телефоне целиком и чьё начало не сохранено. Новые любимые — первыми.
                // SoundCloud отдаёт звук нарезкой — начало для него сохранить нельзя, такие песни не перебираем заново.
                val list = Library.favorites.filter {
                    Library.localFor(it) == null && !MediaCache.has(it) && !HeadCache.has(it) && Streams.whereOf(it)?.contains("soundcloud") != true
                }.take(15)
                val remaining = java.util.concurrent.atomic.AtomicInteger(list.size)
                left = list.size
                // 1) Zaycev — на любой сети, в том числе мобильной: ответ в килобайт и 256 КБ начала песни.
                //    Что там нашлось, включается мгновенно. Это основной путь для русскоязычной медиатеки.
                val missed = java.util.Collections.synchronizedList(mutableListOf<Track>())
                val next = java.util.concurrent.atomic.AtomicInteger(0)
                (1..THREADS).map {
                    pool.submit {
                        while (true) {
                            val i = next.getAndIncrement()
                            if (i >= list.size || Settings.warm(app) == Settings.Warm.OFF) break
                            val t = list[i]
                            val s = runCatching { Streams.zaycevOnly(t) }.getOrNull()
                            if (s != null && runCatching { HeadCache.store(t, s) }.getOrDefault(false)) left = remaining.decrementAndGet() else missed += t
                            Thread.sleep(150)
                        }
                    }
                }.forEach { runCatching { it.get() } }
                AppLog.add("ПОДГОТОВКА: Zaycev — готово ${list.size - missed.size} из ${list.size}, начал на телефоне ${HeadCache.count}")
                // 2) Остальное (YouTube Music) — тяжелее по трафику: только когда разрешено настройкой (по умолчанию Wi‑Fi).
                val next2 = java.util.concurrent.atomic.AtomicInteger(0)
                (1..THREADS).map {
                    pool.submit {
                        while (true) {
                            val i = next2.getAndIncrement()
                            if (i >= missed.size || !allowed(app)) break
                            val t = missed[i]
                            runCatching { Ytdlp.inBackground { Streams.warm(t) }?.let { s -> HeadCache.store(t, s) } }
                            left = remaining.decrementAndGet()
                            Thread.sleep(250)
                        }
                    }
                }.forEach { runCatching { it.get() } }
            } finally { running = false; left = 0 }
        }
    }

    private fun allowed(ctx: android.content.Context): Boolean = when (Settings.warm(ctx)) {
        Settings.Warm.OFF -> false
        Settings.Warm.ALWAYS -> true
        Settings.Warm.WIFI -> runCatching {
            !ctx.getSystemService(android.net.ConnectivityManager::class.java).isActiveNetworkMetered
        }.getOrDefault(false)
    }
}
