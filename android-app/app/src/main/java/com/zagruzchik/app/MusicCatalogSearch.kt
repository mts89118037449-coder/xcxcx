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
