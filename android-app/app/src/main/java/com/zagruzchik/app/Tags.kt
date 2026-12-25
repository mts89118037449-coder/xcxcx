package com.zagruzchik.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt

/**
 * Теги песни — из чего она сделана: жанр (Deezer, по альбому), язык, приметы в названии (slowed, phonk, remix…),
 * а у прослушанных — темп и «басовитость», измеренные в самом звуке. По тегам любимых песен складывается вкус,
 * по нему подбираются новые песни (см. [Recs]). Всё хранится только на телефоне.
 */
object Tags {
    private lateinit var file: File
    private val map = HashMap<String, JSONObject>()
    private val albumGenres = HashMap<Long, List<String>>()
    @Volatile private var dirty = false

    fun init(ctx: Context) {
        file = File(ctx.filesDir, "tags.json")
        val o = runCatching { JSONObject(file.readText()) }.getOrNull() ?: return
        synchronized(this) { o.keys().forEach { k -> o.optJSONObject(k)?.let { map[k] = it } } }
    }

    // Приметы в названии: версия и стиль, которые часто ищут именно в такой форме.
    private val MARKERS = listOf(
        "slowed" to "slowed", "reverb" to "slowed", "sped up" to "speed up", "speed up" to "speed up", "nightcore" to "speed up",
        "phonk" to "phonk", "jumpstyle" to "jumpstyle", "hardstyle" to "hardstyle", "drill" to "drill", "remix" to "ремикс",
        "acoustic" to "акустика", "акустик" to "акустика", "live" to "live", "lofi" to "lo-fi", "lo-fi" to "lo-fi", "instrumental" to "инструментал",
    )

    // Жанры Deezer — по-русски и покороче.
    private val GENRE_RU = mapOf("Rap/Hip Hop" to "рэп", "Pop" to "поп", "Rock" to "рок", "Dance" to "танцевальная", "Electro" to "электроника",
        "Alternative" to "альтернатива", "R&B" to "r&b", "Metal" to "метал", "Reggaeton" to "реггетон", "Soul & Funk" to "соул",
        "Jazz" to "джаз", "Classical" to "классика", "Folk" to "фолк", "Films/Games" to "саундтрек", "Indie Pop" to "инди", "Indie Rock" to "инди")

    /** Теги, которые видны сразу, без сети: язык и приметы в названии. */
    private fun local(t: Track): List<String> {
        val out = ArrayList<String>()
        val text = (t.title + " " + t.artist)
        out += if (text.any { it in 'а'..'я' || it in 'А'..'Я' || it == 'ё' }) "русский" else "иностранный"
        val low = t.title.lowercase()
        MARKERS.forEach { (w, tag) -> if (w in low && tag !in out) out += tag }
        if (t.explicit) out += "без цензуры"
        return out
    }

    /** Все теги песни: известные (жанр, темп) и те, что видны по названию. */
    @Synchronized fun audio(t: Track): Pair<Int,Float> {
        val data = map[Library.key(t)]
        return (data?.optInt("bpm") ?: 0) to (data?.optDouble("bass",0.0)?.toFloat() ?: 0f)
    }
    @Synchronized fun of(t: Track): List<String> {
        val o = map[Library.key(t)]
        val out = ArrayList(local(t))
        o?.optJSONArray("g")?.let { g -> for (i in 0 until g.length()) g.optString(i).takeIf { it.isNotBlank() && it !in out }?.let { out += it } }
        o?.optInt("bpm")?.takeIf { it > 0 }?.let { out += when { it < 90 -> "медленная"; it > 135 -> "быстрая"; else -> "средний темп" } }
        if (o != null && o.has("bass")) bassTag(o.optDouble("bass"))?.let { out += it }
        return out
    }

    /** «Басовая» — если доля баса выше, чем у большинства уже измеренных песен (по самой медиатеке, без выдуманных порогов). */
    private var bassCut: Double? = null
    private var bassCutValid = false
    private fun bassTag(share: Double): String? {
        if (!bassCutValid) {
            val all = map.values.mapNotNull { v -> v.optDouble("bass").takeIf { v.has("bass") && !it.isNaN() } }.sorted()
            bassCut = if (all.size < 10) null else all[(all.size * 0.7).toInt().coerceAtMost(all.size - 1)]
            bassCutValid = true
        }
        val cut = bassCut ?: return null
        return if (share >= cut) "басовая" else null
    }

    /**
     * Скрытые теги из спектрального портрета играющего трека (BeatSink.HiddenStats).
     * Хранятся по треку и питают только алгоритм; в интерфейс не выводятся.
     * Честно: это эвристика по полосам, а не распознавание нот или голоса.
     */
    internal fun hiddenTagsOf(st: BeatSink.HiddenStats): List<String> {
        val out = ArrayList<String>()
        // Вокал в центре и заметная вокальная полоса — похоже, что поют, а не инструментал.
        val vocal = st.lowVocal + st.highVocal
        if (st.center >= 0.35f && vocal >= 0.18f) {
            out += "вокал"
            if (st.highVocal > st.lowVocal * 1.35f && st.high >= 0.12f) out += "высокие ноты"
            if (st.lowVocal > st.highVocal * 1.5f) out += "низкий вокал"
        } else if (st.center < 0.15f) out += "без вокала"
        if (st.high >= 0.22f) out += "яркий верх"
        if (st.high <= 0.05f && st.bass >= 0.25f) out += "тёмный звук"
        if (st.mid >= 0.45f) out += "середина плотная"
        if (st.dynamics >= 0.85f) out += "динамичная"
        if (st.dynamics in 0.01f..0.35f) out += "ровная громкость"
        return out
    }

    /**
     * Сырой скрытый портрет трека по ключу: [mid, high, center, lowVocal, highVocal, dynamics].
     * Нужен адаптивному звуку (сборка 246); null — трек ещё не слушали.
     */
    @Synchronized fun hiddenPortrait(key: String): FloatArray? {
        val h = map[key]?.optJSONArray("h") ?: return null
        if (h.length() < 6) return null
        return FloatArray(6) { h.optDouble(it, 0.0).toFloat() }
    }

    /** Скрытые теги трека (только для алгоритма). */
    @Synchronized fun hiddenOf(t: Track): List<String> {
        val a = map[Library.key(t)]?.optJSONArray("ht") ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optString(it).takeIf { v -> v.isNotBlank() } }
    }

    /** Все теги для рекомендаций: обычные + скрытые + эпоха. В интерфейс это не идёт. */
    fun allForReco(t: Track): List<String> {
        val out = ArrayList(of(t))
        hiddenOf(t).forEach { if (it !in out) out += it }
        RecoAdapt.eraOf(t, out)?.let { era -> val tag = "эпоха:$era"; if (tag !in out) out += tag }
        return out
    }

    /** Песня звучала: спектральный портрет и скрытые теги фиксируем за треком. */
    @Synchronized fun heardHidden(t: Track, st: BeatSink.HiddenStats) {
        heard(t, st.bpm, st.bass)
        val o = map.getOrPut(Library.key(t)) { JSONObject() }
        o.put("h", JSONArray(listOf(st.mid, st.high, st.center, st.lowVocal, st.highVocal, st.dynamics).map { it.toDouble() }))
        o.put("ht", JSONArray(hiddenTagsOf(st)))
        dirty = true
    }

    /** Песня дослушана: темп и доля баса, измеренные в звуке (BeatSink). */
    @Synchronized fun heard(t: Track, bpm: Int, bassShare: Float) {
        if (bpm <= 0 && bassShare <= 0f) return
        val o = map.getOrPut(Library.key(t)) { JSONObject() }
        if (bpm > 0) o.put("bpm", bpm)
        if (bassShare > 0f) { o.put("bass", bassShare.toDouble()); bassCutValid = false }
        dirty = true
    }

    @Synchronized private fun known(t: Track) = map[Library.key(t)]?.has("g") == true

    /** Жанр из Deezer (одна-две сетевые просьбы; жанры альбома запоминаются). Звать не из главного потока. */
    fun enrich(t: Track): Boolean {
        if (known(t) || t.artist.isBlank()) return false
        val data = runCatching { Http.cachedJson("https://api.deezer.com/search?limit=5&q=" + Http.enc("${t.artist} ${t.title}"), 8000).optJSONArray("data") }
            .getOrNull() ?: return false
        val items = (0 until data.length()).map { data.getJSONObject(it) }
        val best = Match.ranked(t, items) { Triple(it.optString("title"), it.optJSONObject("artist")?.optString("name").orEmpty(), it.optInt("duration")) }
            .firstOrNull()
        val albumId = best?.optJSONObject("album")?.optLong("id") ?: 0L
        val artistId = best?.optJSONObject("artist")?.optLong("id") ?: 0L
        val genres = if (albumId > 0) synchronized(this) { albumGenres[albumId] } ?: runCatching {
            val g = Http.json("https://api.deezer.com/album/$albumId").optJSONObject("genres")?.optJSONArray("data") ?: JSONArray()
            (0 until g.length()).mapNotNull { i -> g.getJSONObject(i).optString("name").let { GENRE_RU[it] ?: it.lowercase() }.takeIf { it.isNotBlank() } }
        }.getOrDefault(emptyList()).also { synchronized(this) { albumGenres[albumId] = it } } else emptyList()
        synchronized(this) {
            val o = map.getOrPut(Library.key(t)) { JSONObject() }
            o.put("g", JSONArray(genres.distinct().take(3)))
            if (artistId > 0) o.put("a", artistId)
            dirty = true
        }
        return true
    }

    /** Deezer-номер исполнителя песни (если уже узнали). */
    @Synchronized fun artistId(t: Track): Long = map[Library.key(t)]?.optLong("a") ?: 0L

    /** Вкус: вес каждого тега по любимым и часто слушаемым песням (Taste.score). Чем больше вес — тем сильнее тег. */
    fun profile(): Map<String, Double> {
        val w = HashMap<String, Double>()
        val since = System.currentTimeMillis() - 14 * 86400000L
        Library.favorites.forEachIndexed { index, t ->
            val s = Taste.affinityWeight(index, Taste.playedSince(Library.key(t), since)) * (1.0 + maxOf(0.0, Taste.score(t)) * 0.3)
            allForReco(t).forEach { w.merge(it, s, Double::plus) } }
        val now = System.currentTimeMillis()
        // История — поправка к любимым, а не наоборот: вес меньше, один трек считается один раз
        // (повторы одной песни не накручивают профиль), вклад одного артиста ограничен потолком.
        val perArtist = HashMap<String, Double>()
        History.all.asSequence().filter { it.kind == Kind.MUSIC && !Taste.disliked(it.track) && Taste.repeats(it.track) > 0 }
            .distinctBy { Library.key(it.track) }
            .take(120).forEach { play ->
                val ak = Reco.artistKey(play.track)
                val used = perArtist[ak] ?: 0.0
                if (used >= 2.0) return@forEach
                val weight = minOf(Taste.periodWeight(now - play.time) * 1.2, 2.0 - used)
                perArtist[ak] = used + weight
                allForReco(play.track).forEach { w.merge(it,weight,Double::plus) }
            }
        val total = w.values.maxOrNull() ?: return emptyMap()
        return w.mapValues { it.value / total }
    }

    /** Косинусная близость профиля вкуса и тегов трека. */
    internal fun cosineScore(profile: Map<String, Double>, tags: Collection<String>): Double {
        if (profile.isEmpty() || tags.isEmpty()) return 0.0
        val uniq = tags.toSet()
        var dot = 0.0
        for (t in uniq) dot += profile[t] ?: 0.0
        if (dot <= 0.0) return 0.0
        var sumSq = 0.0
        for (v in profile.values) sumSq += v * v
        val normP = sqrt(sumSq)
        val normT = sqrt(uniq.size.toDouble())
        if (normP <= 0.0 || normT <= 0.0) return 0.0
        return dot / (normP * normT)
    }

    /** Самые «ваши» теги — для подписи на главной. */
    fun top(n: Int): List<String> = profile().entries.filter { it.key != "иностранный" }.sortedByDescending { it.value }.take(n).map { it.key }

    /** Готовые «ваши» теги для экрана — считаются фоном (на 1000+ песнях это заметная работа для главного потока). */
    @Volatile var topCached: List<String> = emptyList()
        private set
    fun refreshTop() { topCached = runCatching { top(3) }.getOrDefault(emptyList()) }

    @Synchronized internal fun backup(): JSONObject = JSONObject().apply { map.forEach { (key, value) -> put(key, JSONObject(value.toString())) } }

    internal fun restore(snapshot: JSONObject) {
        synchronized(this) {
            snapshot.keys().forEach { key ->
                val incoming = snapshot.optJSONObject(key) ?: return@forEach
                val current = map.getOrPut(key) { JSONObject() }
                if (!current.has("bpm")) incoming.optInt("bpm").takeIf { it in 30..400 }?.let { current.put("bpm", it) }
                if (!current.has("bass")) incoming.optDouble("bass").takeIf { it in 0.0..1.0 }?.let { current.put("bass", it) }
                if (!current.has("a")) incoming.optLong("a").takeIf { it > 0L }?.let { current.put("a", it) }
                if (!current.has("g")) incoming.optJSONArray("g")?.let { genres ->
                    current.put("g", JSONArray((0 until minOf(16, genres.length())).mapNotNull { i ->
                        genres.optString(i).takeIf { it.isNotBlank() && it.length <= 80 }
                    }))
                }
            }
            bassCutValid = false
            dirty = true
        }
        save()
        refreshTop()
    }

    fun save() {
        if (!::file.isInitialized) return
        val json = synchronized(this) {
            if (!dirty) return
            val o = JSONObject()
            map.forEach { (k, v) -> o.put(k, v) }
            dirty = false
            o.toString()
        }
        synchronized(file) { runCatching { File(file.path + ".tmp").apply { writeText(json) }.renameTo(file) } }
    }

    @Volatile private var enriching = false

    /** Фоном: жанры для любимых песен, у которых их ещё нет. Уступает нажатому; не чаще трёх запросов в секунду. */
    fun enrichFavorites() {
        if (enriching) return
        enriching = true
        Thread({
            try {
                refreshTop()
                Thread.sleep(30_000) // не в первые секунды после запуска
                val todo = Library.favorites.filter { !known(it) && it.artist.isNotBlank() && !it.title.equals(it.artist, true) }
                var n = 0
                for (t in todo) {
                    Streams.waitForeground()
                    if (runCatching { enrich(t) }.getOrDefault(false)) n++
                    if (n % 20 == 0) save()
                    Thread.sleep(350)
                }
                save()
                refreshTop()
                if (n > 0) AppLog.add("ТЕГИ: добавлены жанры для $n песен; ваши теги: ${topCached.joinToString(", ")}")
            } finally { enriching = false }
        }, "tags").start()
    }
}

/**
 * Новые песни по вкусу: исполнители, похожие на любимых (Deezer «related»), и чарт любимого жанра. Из них — то, чего ещё
 * нет в медиатеке и что не пропускали, по совпадению тегов с вашим вкусом. Собирается раз в день и запоминается.
 */
object Recs {
    private fun file(ctx: Context) = File(ctx.filesDir, "recs.json")
    private val explanations=java.util.concurrent.ConcurrentHashMap<String,String>()
    internal fun reason(t:Track)=explanations[Library.key(t)]
    internal fun invalidate(ctx: Context) { explanations.clear(); file(ctx).delete() }
    private fun day() = System.currentTimeMillis() / 86_400_000L

    // Жанры Deezer для чарта любимого жанра (номера из api.deezer.com/genre).
    private val GENRE_ID = mapOf("рэп" to 116, "поп" to 132, "рок" to 152, "танцевальная" to 113, "электроника" to 106,
        "альтернатива" to 85, "r&b" to 165, "метал" to 464, "соул" to 169)

    /** Подборка на сегодня (из файла, если уже собрана). Звать не из главного потока. */
    fun today(ctx: Context, n: Int = 30): List<Track> {
        val favoriteArtists = Taste.favoriteArtists(8)
        // Подборка дня не должна перестраиваться от последней песни: ключ — день, любимые и любимые артисты.
        val profileKey = listOf(
            "ranking15-balanced",favoriteArtists.map(Match::norm),
            Library.favorites.map(Library::key),
        ).hashCode()
        runCatching {
            val o = JSONObject(file(ctx).readText())
            if (o.optLong("day") == day() && o.optInt("profile", Int.MIN_VALUE) == profileKey) {
                val a = o.getJSONArray("t")
                return (0 until a.length()).map { i ->
                    val row=a.getJSONObject(i)
                    val song=trackFrom(row)
                    row.optString("why").takeIf { it.isNotBlank() }?.let { explanations[Library.key(song)]=it }
                    song
                }.filterNot { Taste.disliked(it) || Taste.hidden(it,true) || Taste.hidden(it,false) }.take(n)
            }
        }
        return build(maxOf(n, 30), favoriteArtists).also { list ->
            if (list.isNotEmpty()) runCatching {
                val payload = JSONObject().put("day", day()).put("profile", profileKey)
                    .put("t", JSONArray(list.map { trackTo(it).put("why",reason(it)) }))
                file(ctx).writeText(payload.toString())
            }
        }.take(n)
    }

    private fun build(n: Int, favArtists: List<String>): List<Track> {
        val profile = Tags.profile().filterKeys { it != "иностранный" }
        val known = HashSet<String>()
        Library.favorites.forEach { known += Library.key(it) }
        History.all.forEach { known += Library.key(it.track) }
        val since = System.currentTimeMillis() - 14 * 86400000L
        val now = System.currentTimeMillis()
        // Живой вектор сессии: последние треки с затуханием по давности, а не равным весом,
        // и с потолком на тег — одна песня не задаёт всю подборку.
        val liveTags = HashMap<String, Double>()
        History.all.asSequence().filter { it.kind == Kind.MUSIC && it.time >= now-1800000L }
            .filter { Taste.playedSince(Library.key(it.track),now-1800000L) && !Taste.disliked(it.track) }
            .distinctBy { Library.key(it.track) }
            .take(12).forEachIndexed { index, play ->
                val w = Reco.sessionWeight(index)
                Tags.of(play.track).filter { it !in setOf("русский","иностранный","без цензуры") }
                    .forEach { tag -> liveTags[tag] = minOf(2.0, (liveTags[tag] ?: 0.0) + w) }
            }
        val recent = History.all.filter { it.kind == Kind.MUSIC && it.time >= since && Taste.playedSince(Library.key(it.track), since) && !Taste.disliked(it.track) }
            .groupBy { Match.norm(it.track.artist.substringBefore(",")) }
        val likes = Library.favorites.take(60).mapIndexed { i, t -> Match.norm(t.artist.substringBefore(",")) to Taste.affinityWeight(i, false) }
            .groupBy({ it.first }, { it.second })
        val favKeys = favArtists.map { Match.norm(it) }.toSet()

        val pool = Executors.newFixedThreadPool(5)
        try {
            // Чарт самого «вашего» жанра — запускаем параллельно с похожими артистами.
            val topGenre = profile.entries.filter { it.key in GENRE_ID }.maxByOrNull { it.value }?.key
            val chartFuture = topGenre?.let { g ->
                pool.submit<List<Pair<Track, Double>>> {
                    val d = runCatching { Http.cachedJson("https://api.deezer.com/chart/${GENRE_ID[g]}/tracks?limit=40").optJSONArray("data") }.getOrNull()
                        ?: return@submit emptyList()
                    (0 until d.length()).map { DeezerSource.track(d.getJSONObject(it)) to 0.35 }
                }
            }

            // Похожие исполнители: чем к большему числу любимых они «похожи», тем выше.
            val seedFutures = favArtists.map { name ->
                pool.submit<ArtistPage?> {
                    val artist = runCatching { Catalog.artistByName(name) }.getOrNull() ?: return@submit null
                    runCatching { Catalog.artist(artist.id) }.getOrNull()
                }
            }
            val related = HashMap<Long, Pair<Artist, Int>>()
            val candidates = ArrayList<Pair<Track, Double>>()
            val seedDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(9)
            seedFutures.forEachIndexed { index, future ->
                val remaining = maxOf(1L, seedDeadline - System.nanoTime())
                val page = runCatching { future.get(remaining, TimeUnit.NANOSECONDS) }.getOrNull() ?: return@forEachIndexed
                page.top.filter { Library.key(it) !in known && !Taste.disliked(it) }.take(3).forEach { track ->
                    candidates += track to (3.5 - index * 0.19)
                }
                page.related.filter { Match.norm(it.name) !in favKeys && !Taste.artistDisliked(it.name) }.forEach { artist ->
                    related[artist.id] = artist to ((related[artist.id]?.second ?: 0) + 1)
                }
            }
            seedFutures.filterNot { it.isDone }.forEach { it.cancel(true) }

            val topFutures = related.values
                .sortedByDescending { (artist, votes) ->
                    // Гасим «гравитацию» мейнстрим-хабов Deezer (вроде Макса Коржа), которые приклеены ко всем русским артистам.
                    val cappedVotes = minOf(votes, 3)
                    val hubPenalty = if (artist.fans > 50_000) 0.45 * kotlin.math.ln(artist.fans / 50_000.0).coerceAtMost(2.5) else 0.0
                    cappedVotes - hubPenalty
                }
                .take(14)
                .map { (artist, votes) ->
                    pool.submit<List<Pair<Track, Double>>> {
                        val top = runCatching { Catalog.artist(artist.id).top }.getOrDefault(emptyList()).filter { Library.key(it) !in known }.take(3)
                        val hubPenalty = if (artist.fans > 50_000) 0.35 * kotlin.math.ln(artist.fans / 50_000.0).coerceAtMost(2.0) else 0.0
                        top.map { it to (1.0 + 0.35 * minOf(votes, 3) - hubPenalty) }
                    }
                }
            val relatedDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(9)
            topFutures.forEach { f ->
                val remaining = maxOf(1L, relatedDeadline - System.nanoTime())
                candidates += runCatching { f.get(remaining, TimeUnit.NANOSECONDS) }.getOrDefault(emptyList())
            }
            chartFuture?.let { f ->
                val remaining = maxOf(1L, relatedDeadline - System.nanoTime())
                val chart = runCatching { f.get(remaining, TimeUnit.NANOSECONDS) }.getOrDefault(emptyList())
                candidates += chart.filter { (track, _) -> Tags.cosineScore(profile, Tags.of(track)) >= 0.35 }.take(5)
            }

            val why = HashMap<String,String>()
            val scored = candidates.sortedByDescending { it.second }.distinctBy { Library.key(it.first) }
                .filter { (track, _) -> Library.key(track) !in known && !Taste.disliked(track) && !Taste.hidden(track,true) && !Taste.hidden(track,false) && track.title.isNotBlank() }
                .map { (t, base) ->
                    val cos = Tags.cosineScore(profile, Tags.of(t))
                    val artist = Match.norm(t.artist.substringBefore(","))
                    val history = recent[artist].orEmpty()
                    val freshness = history.maxOfOrNull { Taste.periodWeight(System.currentTimeMillis() - it.time) / 0.35 } ?: 0.0
                    val unique = history.distinctBy { Library.key(it.track) }
                    val finishes = unique.sumOf { Taste.finishes(it.track) }
                    val repeats = unique.sumOf { (Taste.repeats(it.track) - 1).coerceAtLeast(0) } / 6.0
                    val affinity = Taste.mixScore(freshness, repeats, likes[artist]?.maxOrNull() ?: 0.0,
                        cos, if (artist in favKeys) 1.0 else 0.0)
                    val live = Tags.cosineScore(liveTags, Tags.of(t))
                    why[Library.key(t)] = buildList {
                        if (history.isNotEmpty()) add("Слушали исполнителя за последние 14 дней")
                        if (finishes > 0) add("Дослушивали песни исполнителя до конца")
                        if (repeats > 0) add("Возвращались к песням исполнителя")
                        if (artist in likes) add("Есть в недавних лайках")
                        if (live>0) add("Общие теги с текущей сессией")
                        if (cos>0) add("Совпадения с профилем · "+Tags.of(t).filter { it in profile }.sortedByDescending { profile[it] }.take(3).joinToString())
                        if (isEmpty()) add("Открытие вне привычного круга")
                    }.joinToString("\n")
                    // Сессия (live) — поправка, не основа: вес 0.35 вместо прежних 0.9.
                    t to (0.35 * freshness * finishes.coerceAtMost(3) / 3 + live * 0.35 + FlowTools.vote(t) + base * 0.45 + 4.0 * (affinity + if (artist !in favKeys && history.isEmpty()) 0.05 else 0.0))
                }
                .toMutableList()

            val picked = ArrayList<Track>(minOf(n, scored.size))
            val artistCount = HashMap<String, Int>()
            while (picked.size < n && scored.isNotEmpty()) {
                var bestIdx = -1
                var bestScore = Double.NEGATIVE_INFINITY
                for (i in scored.indices) {
                    val (track, sc) = scored[i]
                    val ak = Match.sound(Match.norm(Library.mainArtist(track.artist)))
                    val cnt = if (ak.isNotEmpty()) (artistCount[ak] ?: 0) else 0
                    // Жёсткий штраф за повтор артиста в одной подборке: максимум разнообразия, никто не залипает пачками.
                    if (cnt >= 2) continue
                    val adj = sc - 2.8 * cnt
                    if (adj > bestScore) {
                        bestScore = adj
                        bestIdx = i
                    }
                }
                if (bestIdx < 0) break
                val chosen = scored.removeAt(bestIdx).first
                picked += chosen
                val ak = Match.sound(Match.norm(Library.mainArtist(chosen.artist)))
                if (ak.isNotEmpty()) artistCount[ak] = (artistCount[ak] ?: 0) + 1
            }
            if(explanations.size>500) explanations.clear()
            picked.forEach { t -> why[Library.key(t)]?.let { explanations[Library.key(t)] = it } }
            return picked
        } finally {
            pool.shutdownNow()
        }
    }

    private fun trackTo(t: Track) = JSONObject().put("t", t.title).put("a", t.artist).put("d", t.durationSec).put("c", t.cover ?: "")
        .put("u", t.url ?: "").put("p", t.preview ?: "").put("e", t.explicit)
    private fun trackFrom(o: JSONObject) = Track(o.optString("t"), o.optString("a"), o.optInt("d"), cover = o.optString("c").ifEmpty { null },
        url = o.optString("u").ifEmpty { null }, preview = o.optString("p").ifEmpty { null }, explicit = o.optBoolean("e"))
}
