package com.zagruzchik.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar
import java.util.concurrent.Executors
import kotlin.math.ln
import kotlin.math.pow

/**
 * Предпочтения: что слушают до конца и часто, что пролистывают, каких исполнителей любят.
 * Отсюда «умная» сортировка медиатеки и порядок песен в радио. Хранится только на телефоне.
 */
object Taste {
    private class Stat(var plays: Int = 0, var skips: Int = 0, var last: Long = 0, var lastPlay: Long = 0, val slots: IntArray = IntArray(4), var finishes: Int = 0)

    private const val HALF_LIFE_MS = 21.0 * 86_400_000.0
    private const val ARTIST_COOLDOWN_MS = 2 * 3_600_000.0

    private lateinit var file: File
    @Volatile private var loaded = false
    private val loadLock = Any()
    private val daily = java.util.TreeMap<String, Int>()
    internal fun dayKey(time: Long): String =
        java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(time))

    @Synchronized internal fun weeklyPlays() = daily.toMap()
    @Synchronized internal fun playedSince(key: String, since: Long) = (tracks[key]?.lastPlay ?: 0L) >= since
    private val exclusions = hashSetOf<String>()
    internal fun exclusionKey(t: Track, version: Boolean) = if (version)
        "v|" + Match.norm(t.artist) + "|" + Match.norm(t.title) else "t|" + Library.key(t)
    @Synchronized fun hidden(t: Track, version: Boolean): Boolean { ensureLoaded(); return exclusionKey(t, version) in exclusions }
    @Synchronized fun toggleHidden(ctx: Context, t: Track, version: Boolean) {
        val k = exclusionKey(t, version)
        if (!exclusions.add(k)) exclusions.remove(k)
        Recs.invalidate(ctx)
        save()
    }
    @Synchronized fun repeats(t: Track) = tracks[Library.key(t)]?.plays ?: 0
    internal fun mixScore(recent: Double, repeats: Double, likes: Double, similar: Double, lifetime: Double): Double =
        0.30 * recent.coerceIn(0.0, 1.0) + 0.25 * repeats.coerceIn(0.0, 1.0) +
        0.20 * likes.coerceIn(0.0, 1.0) + 0.15 * similar.coerceIn(0.0, 1.0) + 0.10 * lifetime.coerceIn(0.0, 1.0)

    private val windows = ListeningWindows()
    private val tracks = HashMap<String, Stat>()
    private val artists = HashMap<String, Int>()
    private val names = HashMap<String, String>() // ключ → имя как пишется (для поиска новинок)
    private val artistSkips = HashMap<String, Long>() // ключ артиста → время последнего пропуска
    private val artistSkipCounts = HashMap<String, Int>() // ключ артиста → сколько раз пропустили
    private val blockedArtists = HashSet<String>() // явно скрытые пользователем исполнители (soundKey)
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "taste-io") }

    internal fun daySlotOf(hour: Int): Int = when (hour) {
        in 5..11 -> 0  // утро
        in 12..17 -> 1 // день
        in 18..22 -> 2 // вечер
        else -> 3      // ночь
    }

    internal fun currentDaySlot(): Int = daySlotOf(Calendar.getInstance().get(Calendar.HOUR_OF_DAY))

    internal fun daySlotName(slot: Int): String = when (slot) {
        0 -> "утро"
        1 -> "день"
        2 -> "вечер"
        else -> "ночь"
    }

    internal fun periodWeight(ageMs: Long): Double = when (ageMs.coerceAtLeast(0L) / 86400000L) {
        0L -> 0.35
        in 1L..6L -> 0.30
        in 7L..29L -> 0.20
        else -> 0.10
    }

    internal fun timeDecay(ageMs: Long): Double {
        if (ageMs <= 0L) return 1.0
        return 0.5.pow(ageMs.toDouble() / HALF_LIFE_MS)
    }

    /** Асинхронная инициализация без чтения JSON с диска на главном потоке. */
    fun initAsync(ctx: Context) {
        file = File(ctx.filesDir, "taste.json")
        AppExecutors.io.execute { ensureLoaded() }
    }

    private fun ensureLoaded() {
        if (loaded || !::file.isInitialized) return
        synchronized(loadLock) {
            if (loaded) return
            val o = runCatching { JSONObject(file.readText()) }.getOrNull()
            if (o != null) merge(o)
            loaded = true
        }
    }

    fun init(ctx: Context) {
        file = File(ctx.filesDir, "taste.json")
        loaded = false
        val o = runCatching { JSONObject(file.readText()) }.getOrNull()
        if (o != null) merge(o)
        loaded = true
    }

    @Synchronized private fun merge(o: JSONObject) {
        windows.merge(o.optJSONArray("completed14"),System.currentTimeMillis())
        o.optJSONObject("daily")?.let { days ->
            days.keys().forEach { day ->
                if (day.length == 10 && day <= dayKey(System.currentTimeMillis())) {
                    daily[day] = maxOf(daily[day] ?: 0, days.optInt(day).coerceIn(0, 10000))
                }
            }
            while (daily.size > 7) daily.pollFirstEntry()
        }
        o.optJSONObject("t")?.let { t ->
            t.keys().forEach { k ->
                val a = t.optJSONArray(k) ?: return@forEach
                val stat = tracks.getOrPut(k) { Stat() }
                stat.plays = maxOf(stat.plays, a.optInt(0).coerceIn(0, 1_000_000))
                stat.finishes = maxOf(stat.finishes, a.optInt(8).coerceIn(0, stat.plays))
                stat.skips = maxOf(stat.skips, a.optInt(1).coerceIn(0, 1_000_000))
                stat.last = maxOf(stat.last, a.optLong(2).coerceAtMost(System.currentTimeMillis()))
                stat.lastPlay = maxOf(stat.lastPlay, a.optLong(7, if (stat.skips == 0 && stat.plays > 0) stat.last else 0L).coerceAtMost(stat.last))
                for (i in 0..3) stat.slots[i] = maxOf(stat.slots[i], a.optInt(3 + i).coerceIn(0, 1_000_000))
            }
        }
        o.optJSONObject("a")?.let { a -> a.keys().forEach { k -> artists[k] = maxOf(artists[k] ?: 0, a.optInt(k).coerceIn(0, 1_000_000)) } }
        o.optJSONObject("n")?.let { n -> n.keys().forEach { k -> names.putIfAbsent(k, n.optString(k)) } }
        o.optJSONObject("as")?.let { sk -> sk.keys().forEach { k -> artistSkips[k] = maxOf(artistSkips[k] ?: 0, sk.optLong(k).coerceAtMost(System.currentTimeMillis())) } }
        o.optJSONObject("asc")?.let { sc -> sc.keys().forEach { k -> artistSkipCounts[k] = maxOf(artistSkipCounts[k] ?: 0, sc.optInt(k).coerceIn(0, 1_000_000)) } }
        o.optJSONArray("hidden")?.let { a ->
            for (i in 0 until a.length()) exclusions.add(a.optString(i))
        }
        o.optJSONArray("blk")?.let { blk ->
            for (i in 0 until blk.length()) blk.optString(i).takeIf { it.isNotEmpty() }?.let { blockedArtists += it }
        }
    }

    @Synchronized internal fun restore(snapshot: JSONObject) {
        merge(snapshot)
        favMemo = null
        save()
    }

    private val artistSplit = Regex("""\s*(,|&| feat\.? | ft\.? )\s*""", RegexOption.IGNORE_CASE)
    private fun mainArtist(a: String) = a.split(artistSplit).first().trim()
    // Нормализация имени дорогая (Unicode + регулярные выражения); на 1400 любимых это 2–2,7 с в главном потоке
    // (журнал 17.11: «ЗАВИСАНИЕ ИНТЕРФЕЙСА … Taste.favoriteArtists»). Запоминаем.
    private val keys = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val soundKeys = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val shownNames = java.util.concurrent.ConcurrentHashMap<String, String>()
    private fun artistKey(a: String) = keys.getOrPut(a) { Match.norm(mainArtist(a)) }
    private fun soundKey(a: String) = soundKeys.getOrPut(a) { Match.sound(Match.norm(mainArtist(a))) }
    private fun mainName(a: String) = shownNames.getOrPut(a) { mainArtist(a) }
    @Volatile private var favMemo: Triple<Int, Int, List<String>>? = null // (размер медиатеки, n, ответ)

    /**
     * Любимые исполнители: чьи песни под ♥ (каждая — как 3 прослушивания) и кого слушаете чаще.
     * Из них собираются «Новинки».
     */
    internal fun affinityWeight(position: Int, recent: Boolean): Double =
        if (recent) 1.0 else 1.0 / (1.0 + position.coerceAtLeast(0) / 12.0)

    @Synchronized fun favoriteArtists(n: Int): List<String> {
        ensureLoaded()
        val fav = Library.favorites
        favMemo?.let { (size, nn, r) -> if (size == fav.size && nn >= n && System.currentTimeMillis() - memoAt < 60_000) return r.take(n) }
        val w = HashMap<String, Double>()
        val recentProfile = windows.profile(System.currentTimeMillis())
        val shown = HashMap<String, String>()
        val since = System.currentTimeMillis() - 14 * 86400000L
        fav.forEachIndexed { index, t ->
            if (t.artist.isBlank()) return@forEachIndexed
            val weight = affinityWeight(index, playedSince(Library.key(t), since))
            val k = artistKey(t.artist); w[k] = ((w[k] ?: 0.0) + 3.0 * weight).coerceAtMost(6.0); shown.putIfAbsent(k, mainName(t.artist))
        }
        History.all.asSequence().filter { it.kind == Kind.MUSIC && it.time >= since && it.track.artist.isNotBlank() }
            .forEach { e ->
                val k = artistKey(e.track.artist)
                val s = tracks[Library.key(e.track)] ?: return@forEach
                if (s.lastPlay < since || s.skips > s.plays) return@forEach
                // Потолок вклада истории на артиста: один зацикленный трек не делает артиста «любимым №1».
                val add = 1.2 * timeDecay(System.currentTimeMillis() - s.lastPlay) + 4.0 * (recentProfile[Library.key(e.track)] ?: 0.0)
                w[k] = minOf(9.0, (w[k] ?: 0.0) + add)
                shown.putIfAbsent(k, mainName(e.track.artist))
            }
        artists.forEach { (k, c) -> if (c >= 2) { w.merge(k, ln(1.0 + c).coerceAtMost(3.0), Double::plus); names[k]?.let { shown.putIfAbsent(k, it) } } }
        return w.entries.sortedByDescending { it.value }.mapNotNull { shown[it.key] }.filter { !artistDisliked(it) }.take(maxOf(n, 12))
            .also { favMemo = Triple(fav.size, maxOf(n, 12), it); memoAt = System.currentTimeMillis() }.take(n)
    }
    @Volatile private var memoAt = 0L

    /**
     * Для экрана: готовый ответ без ожидания (журнал 20.11: первый подсчёт по 1400 любимым в главном потоке — 2,1 с при запуске).
     * Нет готового — пустой список, а подсчёт уходит в фон; [onReady] позовут, когда будет.
     */
    fun favoriteArtistsFast(n: Int, onReady: (() -> Unit)? = null): List<String> {
        favMemo?.let { (_, nn, r) -> if (nn >= n && System.currentTimeMillis() - memoAt < 60_000) return r.take(n) }
        if (!warming) { warming = true; Thread({ try { favoriteArtists(maxOf(12,n)) } finally { warming = false }; onReady?.let { android.os.Handler(android.os.Looper.getMainLooper()).post(it) } }, "taste").start() }
        return emptyList()
    }
    @Volatile private var warming = false

    /** Дослушали (или почти) — плюс песне и исполнителю. */
    internal fun completed(ms: Long, duration: Long) =
        duration in 10_000L..86_400_000L && ms >= duration * 9 / 10

    @Synchronized fun finishes(t: Track) = tracks[Library.key(t)]?.finishes ?: 0

    @Synchronized fun played(t: Track, finished: Boolean = false) {
        ensureLoaded()
        val s = tracks.getOrPut(Library.key(t)) { Stat() }
        s.plays++
        if (finished) s.finishes++
        s.last = System.currentTimeMillis()
        s.lastPlay = s.last
        windows.record(Library.key(t), s.last)
        daily.merge(dayKey(s.last), 1, Int::plus)
        while (daily.size > 7) daily.pollFirstEntry()
        favMemo = null
        s.slots[currentDaySlot()]++
        if (t.artist.isNotBlank()) {
            val k = artistKey(t.artist)
            val sk = soundKey(t.artist)
            artists.merge(k, 1, Int::plus)
            names[k] = mainArtist(t.artist)
            artistSkips.remove(k)
            artistSkipCounts.remove(k)
            if (sk.isNotEmpty()) artistSkipCounts.remove(sk)
            CoListeningGraph.recordPlay(t.artist, s.last)
        }
        save()
    }

    /** Переключили в первые 30 секунд — минус. */
    @Synchronized fun skipped(t: Track) {
        ensureLoaded()
        val now = System.currentTimeMillis()
        val s = tracks.getOrPut(Library.key(t)) { Stat() }
        favMemo = null
        s.skips++
        s.last = now
        if (t.artist.isNotBlank()) {
            val k = artistKey(t.artist)
            val sk = soundKey(t.artist)
            artistSkips[k] = now
            artistSkipCounts.merge(k, 1, Int::plus)
            if (sk.isNotEmpty() && sk != k) artistSkipCounts.merge(sk, 1, Int::plus)
        }
        save()
    }

    /** Навсегда скрыть исполнителя из подборок, радио, Ауры дня и рекомендаций (кириллица и латиница считаются вместе). */
    @Synchronized fun blockArtist(ctx: Context?, artist: String) {
        val sk = soundKey(artist)
        if (sk.isEmpty()) return
        blockedArtists += sk
        favMemo = null
        ctx?.let { Recs.invalidate(it) }
        save()
    }

    @Synchronized fun unblockArtist(artist: String) {
        val sk = soundKey(artist)
        if (sk.isEmpty()) return
        blockedArtists -= sk
        artistSkipCounts.remove(artistKey(artist))
        artistSkipCounts.remove(sk)
        favMemo = null
        save()
    }

    @Synchronized fun isArtistBlocked(artist: String): Boolean {
        val sk = soundKey(artist)
        return sk.isNotEmpty() && sk in blockedArtists
    }

    /** Исполнитель скрыт пользователем или его стабильно пролистывают — больше не подкидываем в подборки. */
    @Synchronized fun artistDisliked(artist: String): Boolean {
        ensureLoaded()
        if (artist.isBlank()) return false
        val ak = artistKey(artist)
        val sk = soundKey(artist)
        if (ak.isEmpty()) return false
        if (sk.isNotEmpty() && sk in blockedArtists) return true
        val skipCnt = maxOf(artistSkipCounts[ak] ?: 0, if (sk.isNotEmpty()) artistSkipCounts[sk] ?: 0 else 0)
        if (skipCnt < 2) return false
        val plays = artists[ak] ?: 0
        if (plays > 0 && skipCnt < plays * 2 + 2) return false
        return Library.favorites.none { it.artist.isNotBlank() && (artistKey(it.artist) == ak || (sk.isNotEmpty() && soundKey(it.artist) == sk)) }
    }

    /** Насколько песня «моя»: прослушивания с затуханием, слот суток, ♥, любимый исполнитель, пропуски и cooldown. */
    @Synchronized fun score(t: Track): Double {
        ensureLoaded()
        val now = System.currentTimeMillis()
        val s = tracks[Library.key(t)]
        val profile = windows.profile(now)
        val ak = if (t.artist.isNotBlank()) artistKey(t.artist) else ""
        val artist = if (ak.isNotEmpty()) (artists[ak] ?: 0) else 0
        var x = FlowTools.vote(t)
        if (s != null) {
            val ageMs = (now - s.lastPlay).coerceAtLeast(0L)
            val decay = timeDecay(ageMs)
            x += 2.0 * ln(1.0 + s.plays) * (0.65 * periodWeight(ageMs) / 0.35 + 0.35 * decay) - 1.5 * s.skips * timeDecay(now - s.last)
            x += 1.25 * decay * s.finishes / (s.plays + 2.0)
            val totalSlots = s.slots.sum()
            val slotHits = s.slots[currentDaySlot()]
            if (totalSlots > 0 && slotHits > 0) {
                x += 1.2 * (slotHits.toDouble() / totalSlots) * ln(1.0 + slotHits).coerceAtMost(2.0)
            }
            val days = ageMs / 86_400_000.0
            x += Pulse.recentWeight(days,s.plays) // недавно нравилось
            x += RecoAdapt.seasonWeight(s.lastPlay, now) // тот же сезон год назад — чуть выше
            if (s.plays > 3 && days < 1) x -= 0.7 // заслушано сегодня — чуть реже
        }
        if (ak.isNotEmpty()) {
            artistSkips[ak]?.let { lastSkip ->
                val skipAge = now - lastSkip
                if (skipAge in 0L until ARTIST_COOLDOWN_MS.toLong()) {
                    x -= 2.5 * (1.0 - skipAge / ARTIST_COOLDOWN_MS)
                }
            }
            val skipCnt = artistSkipCounts[ak] ?: 0
            if (skipCnt > 0 && artist == 0 && !Library.isSaved(t)) {
                x -= 3.0 * skipCnt
            }
        }
        if (Library.isSaved(t)) x += 0.65 + (s?.let { 3.0 * periodWeight(now - it.lastPlay) } ?: 0.0)
        val share = profile[Library.key(t)] ?: 0.0
        x += 3.0 * kotlin.math.sqrt(share)
        x += ln(1.0 + artist).coerceAtMost(3.0) * if (profile.isEmpty()) 0.4 else 0.12
        return x
    }

    /** Лайкнутые/любимые треки, которые давно не слушали и не пропускали. */
    @Synchronized fun forgottenFavorites(limit: Int, minAgeDays: Int = 14): List<Track> {
        if (limit <= 0) return emptyList()
        val cutoff = System.currentTimeMillis() - minAgeDays.coerceAtLeast(0) * 86_400_000L
        return Library.favorites.filter { t ->
            !disliked(t) && (tracks[Library.key(t)]?.let { it.last < cutoff } ?: true)
        }.shuffled().take(limit)
    }

    /** Умная сортировка: любимое и часто слушаемое — выше, но с долей случайности, чтобы не было одинаково каждый раз. */
    fun <T> smart(items: List<T>, track: (T) -> Track): List<T> {
        val rnd = java.util.Random()
        return items.map { it to score(track(it)) + rnd.nextDouble() * 1.2 }.sortedByDescending { it.second }.map { it.first }
    }

    /** То же без случайности — для показа списка (чтобы он не перемешивался при каждом обновлении). */
    fun <T> smartStable(items: List<T>, track: (T) -> Track): List<T> =
        items.map { it to score(track(it)) }.sortedByDescending { it.second }.map { it.first }

    /** Песню слушали (дослушали или пропустили) после момента [since] — для «Ауры дня»: такое в новый набор не берём. */
    @Synchronized fun heardSince(key: String, since: Long): Boolean = tracks[key]?.let { it.last >= since } ?: false

    /** Часто пропускаемые песни и нелюбимых исполнителей радио и рекомендации не предлагают. */
    @Synchronized fun disliked(t: Track): Boolean {
        if (FlowTools.muted(t) || hidden(t, true) || hidden(t, false) || artistDisliked(t.artist)) return true
        return tracks[Library.key(t)]?.let { it.skips >= 2 && it.skips > it.plays } ?: false
    }

    @Synchronized internal fun backup(): JSONObject {
        val t = JSONObject()
        tracks.forEach { (k, s) ->
            t.put(k, JSONArray().put(s.plays).put(s.skips).put(s.last)
                .put(s.slots[0]).put(s.slots[1]).put(s.slots[2]).put(s.slots[3]).put(s.lastPlay).put(s.finishes))
        }
        val a = JSONObject()
        artists.forEach { (k, n) -> a.put(k, n) }
        val n = JSONObject()
        names.forEach { (k, v) -> n.put(k, v) }
        val sk = JSONObject()
        val now = System.currentTimeMillis()
        artistSkips.forEach { (k, ts) -> if (now - ts < ARTIST_COOLDOWN_MS.toLong()) sk.put(k, ts) }
        val sc = JSONObject()
        artistSkipCounts.forEach { (k, c) -> if (c > 0) sc.put(k, c) }
        val blk = JSONArray()
        blockedArtists.forEach { blk.put(it) }
        return JSONObject().put("completed14",windows.export()).put("hidden", JSONArray(exclusions.toList())).put("daily", JSONObject(daily)).put("t", t).put("a", a).put("n", n).put("as", sk).put("asc", sc).put("blk", blk)
    }

    private val saveRevision = java.util.concurrent.atomic.AtomicLong()
    private fun save() {
        if (!::file.isInitialized) return
        val revision = saveRevision.incrementAndGet()
        io.execute {
            if (revision != saveRevision.get()) return@execute
            val json = backup().toString()
            runCatching { File(file.path + ".tmp").apply { writeText(json) }.renameTo(file) }
        }
    }
}

/**
 * Граф со-прослушиваний в рамках одной сессии (окно 30 минут), плюс cold-start и анти-усталость.
 * Работает полностью локально без сброса алгоритма: старые/редкие рёбра вытесняются сами,
 * а усталость от переслушанных треков автоматически затухает.
 */
internal object CoListeningGraph {
    private const val SESSION_WINDOW_MS = 30L * 60_000L
    private const val MAX_EDGES = 300
    private const val MAX_PER_ARTIST_COLD_START = 2

    private val artistSplit = Regex("""\s*(,|&| feat\.? | ft\.? )\s*""", RegexOption.IGNORE_CASE)
    private val whitespace = Regex("""\s+""")
    private val edgeWeights = LinkedHashMap<String, Int>()
    private val degrees = HashMap<String, Int>()
    private var lastArtist: String = ""
    private var lastPlayMs: Long = 0L

    private fun normalizeArtist(raw: String): String =
        raw.split(artistSplit).firstOrNull().orEmpty().trim().replace(whitespace, " ").lowercase(java.util.Locale.ROOT)

    private fun trackKey(t: Track): String =
        "${t.title.trim().replace(whitespace, " ").lowercase(java.util.Locale.ROOT)}|${normalizeArtist(t.artist)}"

    /** Записывает переход между исполнителями, если между стартами прошло не больше 30 минут. */
    @Synchronized fun recordPlay(artist: String, nowMs: Long = System.currentTimeMillis()) {
        val cur = normalizeArtist(artist)
        if (cur.isEmpty()) return
        if (lastArtist.isNotEmpty() && lastArtist != cur && nowMs - lastPlayMs in 0L..SESSION_WINDOW_MS) {
            val (a, b) = if (lastArtist < cur) lastArtist to cur else cur to lastArtist
            val key = "$a|$b"
            edgeWeights[key] = (edgeWeights[key] ?: 0) + 1
            degrees[a] = (degrees[a] ?: 0) + 1
            degrees[b] = (degrees[b] ?: 0) + 1
            if (edgeWeights.size > MAX_EDGES) {
                pruneWeakest()
            }
        }
        lastArtist = cur
        lastPlayMs = nowMs
    }

    private fun pruneWeakest() {
        val weakest = edgeWeights.entries.minByOrNull { it.value } ?: return
        edgeWeights.remove(weakest.key)
        val sep = weakest.key.indexOf('|')
        if (sep > 0) {
            decrementDegree(weakest.key.substring(0, sep), weakest.value)
            decrementDegree(weakest.key.substring(sep + 1), weakest.value)
        }
    }

    private fun decrementDegree(artist: String, delta: Int) {
        val next = (degrees[artist] ?: 0) - delta
        if (next <= 0) degrees.remove(artist) else degrees[artist] = next
    }

    /** Ближайшие исполнители по косинусно-нормированному весу со-прослушиваний w / sqrt(degA * degB). */
    @Synchronized fun relatedArtists(seedArtist: String, limit: Int = 5): List<Pair<String, Double>> {
        val seed = normalizeArtist(seedArtist)
        if (seed.isEmpty() || limit <= 0) return emptyList()
        val degSeed = degrees[seed] ?: return emptyList()
        val result = ArrayList<Pair<String, Double>>()
        for ((key, weight) in edgeWeights) {
            val sep = key.indexOf('|')
            if (sep <= 0) continue
            val a = key.substring(0, sep)
            val b = key.substring(sep + 1)
            val other = when {
                a == seed -> b
                b == seed -> a
                else -> continue
            }
            val degOther = degrees[other] ?: continue
            val norm = weight.toDouble() / kotlin.math.sqrt((degSeed.toLong() * degOther.toLong()).toDouble().coerceAtLeast(1.0))
            result.add(other to norm)
        }
        return result.sortedByDescending { it.second }.take(limit)
    }

    /** Холодный старт: объединяет библиотеку и чарт без дублей и не более 2 треков на одного артиста. */
    fun coldStartSeeds(libraryTracks: List<Track>, chartTracks: List<Track>, limit: Int = 8): List<Track> {
        if (limit <= 0) return emptyList()
        val seenTracks = HashSet<String>()
        val artistCounts = HashMap<String, Int>()
        val seeds = ArrayList<Track>(limit)
        for (source in listOf(libraryTracks, chartTracks)) {
            for (t in source) {
                if (seeds.size >= limit) return seeds
                val tk = trackKey(t)
                if (!seenTracks.add(tk)) continue
                val ak = normalizeArtist(t.artist)
                val cnt = artistCounts[ak] ?: 0
                if (ak.isNotEmpty() && cnt >= MAX_PER_ARTIST_COLD_START) continue
                if (ak.isNotEmpty()) artistCounts[ak] = cnt + 1
                seeds.add(t)
            }
        }
        return seeds
    }

    /** Множитель анти-усталости: прижимает переслушанный трек и сам восстанавливается за ~72 часа. */
    fun fatigueFactor(playsLast24h: Int, hoursSinceLastPlay: Double): Double =
        1.0 / (1.0 + 0.45 * playsLast24h.coerceAtLeast(0) * kotlin.math.exp(-hoursSinceLastPlay.coerceAtLeast(0.0) / 18.0))

    @Synchronized fun resetForTest() {
        edgeWeights.clear()
        degrees.clear()
        lastArtist = ""
        lastPlayMs = 0L
    }
}
