package com.zagruzchik.app

import android.app.Activity
import android.content.Context
import kotlin.concurrent.thread

/**
 * «Аура дня»: при каждом нажатии — новый набор. Готовый следующий набор лежит в файле (нажатие играет сразу);
 * песни двух прошлых наборов избегаются (повторов не больше четверти), исполнители и рекомендации каждый раз другие.
 */
object AuraDay {
    internal fun discoveryCount(mode:AuraTuner.Novelty)=when(mode) {
        AuraTuner.Novelty.FAMILIAR -> 4
        AuraTuner.Novelty.BALANCED -> 12
        AuraTuner.Novelty.DISCOVERY -> 24
    }
    private fun file(ctx: android.content.Context) = java.io.File(ctx.filesDir, "aura_next.json")
    @Volatile private var building = false
    @Volatile private var readyDeck: List<Track> = emptyList()

    /** Забрать заранее подготовленную горячую колоду для мгновенного старта «Моя AURA». */
    fun takeReadyDeck(ctx: android.content.Context): List<Track> {
        val mem = readyDeck
        if (mem.isNotEmpty()) {
            readyDeck = emptyList()
            return mem
        }
        val arr = read(ctx).optJSONArray("deck") ?: return emptyList()
        val disk = (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val title = o.optString("title").trim()
            if (title.isEmpty()) return@mapNotNull null
            Track(
                title = title,
                artist = o.optString("artist"),
                durationSec = o.optInt("dur"),
                cover = o.optString("cover").ifEmpty { null },
                url = o.optString("url").ifEmpty { null },
            )
        }
        return disk
    }

    private fun saveReadyDeck(ctx: android.content.Context, list: List<Track>) {
        readyDeck = list
        val o = read(ctx)
        val arr = org.json.JSONArray()
        list.take(30).forEach { t ->
            arr.put(
                org.json.JSONObject()
                    .put("title", t.title)
                    .put("artist", t.artist)
                    .put("dur", t.durationSec)
                    .put("cover", t.cover.orEmpty())
                    .put("url", t.url.orEmpty())
            )
        }
        o.put("deck", arr)
        write(ctx, o)
    }
    // Радио исполнителей — помним 30 минут (прогревается при запуске): сборка по нажатию идёт из готового.
    private val radios = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<Track>>>()
    private val net = java.util.concurrent.Executors.newFixedThreadPool(4)
    private fun radioOf(name: String): List<Track> =
        radios[name]?.takeIf { System.currentTimeMillis() - it.first < 30 * 60_000L }?.second
            ?: runCatching { Catalog.radio(Track(name, name), emptyList()) }.getOrDefault(emptyList())
                .also { if (it.isNotEmpty()) { if (radios.size > 64) radios.clear(); radios[name] = System.currentTimeMillis() to it } }


    @Synchronized private fun read(ctx: android.content.Context): org.json.JSONObject =
        runCatching { org.json.JSONObject(file(ctx).readText()) }.getOrDefault(org.json.JSONObject())
    @Synchronized private fun write(ctx: android.content.Context, o: org.json.JSONObject) { runCatching { file(ctx).writeText(o.toString()) } }

    /** Набор начал играть: запоминаем его, чтобы следующий был другим. */
    fun played(ctx: android.content.Context, list: List<Track>) {
        val o = read(ctx)
        o.put("prev2", o.optJSONArray("prev1") ?: org.json.JSONArray()); o.put("prev2At", o.optLong("prev1At"))
        o.put("prev1", org.json.JSONArray(list.map { Library.key(it) })); o.put("prev1At", System.currentTimeMillis())
        write(ctx, o)
    }

    /**
     * Песни прошлых наборов, которые вы уже услышали (дослушали или пропустили после того, как набор включился), — их
     * в новый набор не берём. Не дошедшие до вас песни прошлого набора могут попасть снова — это не повтор для вас.
     */
    private fun heard(o: org.json.JSONObject): Set<String> {
        val out = HashSet<String>()
        for (k in listOf("prev1", "prev2")) {
            val at = o.optLong(k + "At")
            o.optJSONArray(k)?.let { a -> for (i in 0 until a.length()) a.optString(i).let { key -> if (at > 0 && Taste.heardSince(key, at)) out += key } }
        }
        return out
    }
    private fun previous(o: org.json.JSONObject): Set<String> {
        val out = HashSet<String>()
        for (k in listOf("prev1", "prev2")) o.optJSONArray(k)?.let { a -> for (i in 0 until a.length()) out += a.optString(i) }
        return out
    }

    internal fun sequenceWithSpacing(
        tracks: List<Track>,
        minGap: Int = 4,
        artistOf: (Track) -> String = { Library.mainArtist(it.artist) },
    ): List<Track> {
        if (tracks.size <= 1 || minGap <= 0) return tracks.toList()
        val remaining = tracks.toMutableList()
        val out = ArrayList<Track>(tracks.size)
        val lastSeen = HashMap<String, Int>()
        while (remaining.isNotEmpty()) {
            val pos = out.size
            var pickIdx = -1
            for (i in remaining.indices) {
                val ak = Match.norm(artistOf(remaining[i]))
                val prev = lastSeen[ak]
                if (ak.isEmpty() || prev == null || pos - prev >= minGap) {
                    pickIdx = i
                    break
                }
            }
            if (pickIdx == -1) {
                var bestPrev = Int.MAX_VALUE
                for (i in remaining.indices) {
                    val ak = Match.norm(artistOf(remaining[i]))
                    val prev = lastSeen[ak] ?: -1
                    if (prev < bestPrev) {
                        bestPrev = prev
                        pickIdx = i
                    }
                }
            }
            val chosen = remaining.removeAt(pickIdx)
            val ak = Match.norm(artistOf(chosen))
            if (ak.isNotEmpty()) lastSeen[ak] = pos
            out += chosen
        }
        return out
    }

    /** Собрать новый набор (сеть). Звать не из главного потока. */
    fun build(ctx: android.content.Context, progress: (String) -> Unit = {}): List<Track> {
        val state = read(ctx)
        val avoid = heard(state)           // услышанное из прошлых наборов — не берём
        val before = previous(state)       // остальное из прошлых наборов — можно, но не больше четверти
        val rnd = java.util.Random()
        val slotName = Taste.daySlotName(Taste.currentDaySlot())
        // Каждый раз — другие любимые исполнители (из двенадцати самых любимых).
        val artists = Taste.favoriteArtists(12).shuffled(rnd).take(4)
        progress("Собираю Ауру дня…")
        val pool = if (artists.isEmpty()) runCatching { Catalog.chartRu() }.getOrDefault(emptyList()).shuffled(rnd)
        else {
            val lists = artists.map { name -> net.submit<List<Track>> { radioOf(name) } }   // все четыре — одновременно
                .map { f -> runCatching { f.get() }.getOrDefault(emptyList()).shuffled(rnd) }
            val out = mutableListOf<Track>()
            val seen = HashSet<String>()
            for (i in 0 until (lists.maxOfOrNull { it.size } ?: 0)) for (l in lists) l.getOrNull(i)?.let { if (seen.add(Library.key(it))) out += it }
            out
        }

        // 50% ядро под текущий вкус/слот дня (до 20 из 40), с ограничением повторов из прошлых наборов.
        val (oldPool, freshPool) = pool.filter { Library.key(it) !in avoid && !Taste.disliked(it) }.partition { Library.key(it) in before }
        val rankedFresh = Taste.smart(freshPool) { it }
        val rankedOld = Taste.smart(oldPool) { it }
        val baseAll = rankedFresh + rankedOld.take(8)
        val discoveries = discoveryCount(AuraTuner.current.novelty)
        val base = baseAll.take(32-discoveries)
        val usedKeys = base.map { Library.key(it) }.toHashSet()

        progress("Подбираю треки…")
        // Доля открытий задаётся в настройках Ауры.
        val allRecs = runCatching { Recs.today(ctx, 60) }.getOrDefault(emptyList())
            .filter { Library.key(it) !in avoid && Library.key(it) !in usedKeys && !Taste.disliked(it) }
        val newRecs = allRecs.filter { Library.key(it) !in before }.shuffled(rnd)
        val oldBudget = maxOf(0, 10 - base.count { Library.key(it) in before })
        val recs = (newRecs + allRecs.filter { Library.key(it) in before }.shuffled(rnd).take(oldBudget)).distinctBy(Match::streamKey).take(discoveries)
        recs.forEach { usedKeys += Library.key(it) }

        // 20% забытые любимые (до 8 из 40).
        val forgotten = Taste.forgottenFavorites(10)
            .filter { Library.key(it) !in avoid && Library.key(it) !in usedKeys }
            .take(8)
        forgotten.forEach { usedKeys += Library.key(it) }

        // Если открытий или забытых не хватило до полного микса, добираем из запаса ядра.
        val targetSize = 40
        val extraBase = if (base.size + recs.size + forgotten.size < targetSize) {
            baseAll.drop(base.size).filter { Library.key(it) !in usedKeys }.take(targetSize - (base.size + recs.size + forgotten.size))
        } else emptyList()
        val baseFull = base + extraBase

        // Wave Flow: плавное чередование 50/30/20 (ядро / открытия / забытые любимые) + Anti-Repeat spacing.
        val interleaved = ArrayList<Track>(baseFull.size + recs.size + forgotten.size)
        val bi = baseFull.iterator()
        val ri = recs.iterator()
        val fi = forgotten.iterator()
        while (bi.hasNext() || ri.hasNext() || fi.hasNext()) {
            if (bi.hasNext()) interleaved += bi.next()
            if (bi.hasNext()) interleaved += bi.next()
            if (ri.hasNext()) interleaved += ri.next()
            if (fi.hasNext()) interleaved += fi.next()
        }
        val mixed = sequenceWithSpacing(interleaved.distinctBy(Match::streamKey), minGap = 4)

        if (mixed.isNotEmpty()) AppLog.add("АУРА ДНЯ ($slotName): собрана — ${mixed.size} песен (исполнители: ${artists.joinToString(", ")}), " +
            "ядро ${baseFull.size}, открытий ${recs.size}, забытых ${forgotten.size}, из прошлых наборов ${mixed.count { Library.key(it) in before }} (услышанных исключено ${avoid.size})")
        return mixed
    }

    /**
     * При запуске — прогреть то, из чего собирается набор (радио двенадцати любимых исполнителей и подборку по тегам):
     * тогда сборка по нажатию идёт из готового, за доли секунды.
     */
    fun prepare(ctx: android.content.Context, delayMs: Long = 8_000) {
        if (building) return
        building = true
        thread(name = "aura-warm") {
            try {
                if (delayMs > 0) Thread.sleep(delayMs)
                Streams.waitForeground()
                Taste.favoriteArtists(12).forEach { name -> radioOf(name); Streams.waitForeground() }
                runCatching { Recs.today(ctx, 60) }
                // Build 260: заранее собираем горячую колоду и прогреваем URL + HeadCache для #0 и #1.
                val deck = runCatching { build(ctx) {} }.getOrDefault(emptyList())
                if (deck.isNotEmpty()) {
                    saveReadyDeck(ctx, deck)
                    Streams.prefetchAhead(deck.take(3), warm = 2)
                }
            } finally { building = false }
        }
    }

    /**
     * Бесконечная следующая волна Ауры дня (вызывается в фоне, когда впереди <= 8 треков или после смены настроения).
     * Строится от живого вектора [session]: зашедшие артисты + свежие любимые + открытия + забытые + оффлайн-страховка.
     */
    fun nextWave(ctx: android.content.Context, session: AuraSession, count: Int = 25): List<Track> {
        val rnd = java.util.Random()
        val seen = session.seenSnapshot().toMutableSet()
        val sessionSeeds = session.topSessionArtists(2)
        val favSeeds = Taste.favoriteArtists(18).shuffled(rnd).filter { a ->
            sessionSeeds.none { it.equals(a, ignoreCase = true) }
        }.take(if (session.pivotCount > 0) 4 else 3)
        val seeds = (sessionSeeds + favSeeds).distinctBy { Match.norm(it) }.take(4)

        val candidates = ArrayList<Track>(64)
        val localSeen = HashSet<String>(seen)
        fun addTrack(t: Track) {
            val k = Library.key(t)
            if (t.title.isNotBlank() && !Taste.disliked(t) && !session.isMuted(t) && localSeen.add(k)) {
                candidates += t
            }
        }

        // 1) Радио семян (параллельно в AuraDay.net) с квотами: семена сессии дают меньше кандидатов,
        // чем любимые артисты, иначе волна строится от хвоста сессии.
        val futures = seeds.map { name -> net.submit<List<Track>> { radioOf(name) } }
        futures.forEachIndexed { i, f ->
            val cap = if (i < sessionSeeds.size) 7 else 12
            runCatching { f.get(10, java.util.concurrent.TimeUnit.SECONDS) }.getOrDefault(emptyList())
                .shuffled(rnd).take(cap).forEach(::addTrack)
        }
        // 2) Открытия по тегам + забытые любимые.
        runCatching { Recs.today(ctx, 60) }.getOrDefault(emptyList()).shuffled(rnd).take(15).forEach(::addTrack)
        runCatching { Taste.forgottenFavorites(10) }.getOrDefault(emptyList()).forEach(::addTrack)

        // 3) Оффлайн / мало кандидатов: подстраховка из чарта, любимых и скачанных — поток никогда не обрывается.
        if (candidates.size < 8) {
            runCatching { Catalog.chartRu() }.getOrDefault(emptyList()).shuffled(rnd).take(20).forEach(::addTrack)
        }
        if (candidates.size < 8) {
            (Library.downloaded().map { it.first } + Library.favorites).shuffled(rnd).take(25).forEach(::addTrack)
        }
        if (candidates.isEmpty()) return emptyList()

        session.registerFeatures(candidates)
        val ordered = session.rebalance(candidates) { it }.take(count)
        AppLog.add("АУРА ВОЛНА: +${ordered.size} песен (${session.moodSummary()})")
        return ordered
    }
}
