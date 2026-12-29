package com.zagruzchik.app

import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.min

/**
 * Aura Engine v3 — бесконечный адаптивный поток, который подстраивается под текущее настроение
 * в реальном времени (по каждому прослушиванию, лайку и пропуску).
 *
 * Все тяжёлые вычисления (`Tags.of`, `Taste.score`) предзагружаются в фоновом потоке через [registerFeatures],
 * поэтому пересортировка очереди на главном потоке выполняется за < 1 мс без блокировок UI.
 */
class AuraSession(initialSeedArtists: List<String> = emptyList()) {

    data class Features(
        val tags: Set<String>,
        val specificTags: Set<String>,
        val artistKey: String,
        val baseTaste: Double,
        val bpm: Int = 0,
        val bass: Float = 0f,
    )

    private val features = ConcurrentHashMap<String, Features>()
    private val posTagEma = HashMap<String, Double>()
    private val negTagEma = HashMap<String, Double>()
    private val artistBoost = HashMap<String, Double>()
    private val artistSkips = HashMap<String, Int>()
    private val artistPlays = HashMap<String, Int>()
    private val likedArtists = LinkedHashSet<String>()
    private val artistNames = HashMap<String, String>() // ключ артиста -> имя для семян волны
    private val lastArtists = ArrayDeque<String>()
    private val seenKeys = HashSet<String>()
    // Вкус несколькими настроениями, а не одним вектором: рок для дороги и спокойное
    // для вечера живут в разных кластерах и не усредняются в кашу.
    private val clusters = ArrayList<HashMap<String, Double>>()
    // Потолки позитива по признакам: эпоха/жанр/темп одного трека не захватывают очередь.
    private val featureHits = HashMap<String, Int>()
    // Отказы по жанру считаем по разным артистам: не люблю артиста != не люблю жанр.
    private val negTagArtists = HashMap<String, MutableSet<String>>()
    private var weightedSkipStreak = 0.0

    var consecutiveSkips: Int = 0
        private set
    var pivotCount: Int = 0
        private set
    var targetBpm: Double = 0.0
        private set
    var targetBass: Double = 0.0
        private set

    init {
        initialSeedArtists.forEach { a ->
            val ak = artistKeyOf(a)
            if (ak.isNotEmpty()) artistBoost[ak] = 0.6
        }
    }

    companion object {
        private val LANG_TAGS = setOf("русский", "иностранный")
        private val MARKERS = listOf(
            "slowed" to "slowed", "reverb" to "slowed", "sped up" to "speed up", "speed up" to "speed up",
            "nightcore" to "speed up", "phonk" to "phonk", "jumpstyle" to "jumpstyle", "hardstyle" to "hardstyle",
            "drill" to "drill", "remix" to "ремикс", "acoustic" to "акустика", "акустик" to "акустика",
            "live" to "live", "lofi" to "lo-fi", "lo-fi" to "lo-fi", "instrumental" to "инструментал",
        )

        internal fun artistKeyOf(artist: String): String {
            if (artist.isBlank() || artist.equals("Скачано", ignoreCase = true)) return ""
            return Match.norm(Library.mainArtist(artist))
        }

        /** Быстрое извлечение тегов без блокировок и без сети (фолбэк для главного потока). */
        internal fun localTags(t: Track): Set<String> {
            val out = LinkedHashSet<String>()
            val text = t.title + " " + t.artist
            out += if (text.any { it in 'а'..'я' || it in 'А'..'Я' || it == 'ё' || it == 'Ё' }) "русский" else "иностранный"
            val low = t.title.lowercase()
            for ((w, tag) in MARKERS) if (w in low) out += tag
            if (t.explicit) out += "без цензуры"
            return out
        }

        internal fun featuresOf(t: Track, tags: Collection<String>, baseTaste: Double = 0.0, bpm: Int = 0, bass: Float = 0f): Features {
            val all = tags.toSet()
            val specific = all.filterTo(LinkedHashSet()) { it !in LANG_TAGS }
            return Features(all, specific, artistKeyOf(t.artist), baseTaste, bpm, bass)
        }
    }

    /** Предзагрузка признаков треков в фоновом потоке (чтобы main-thread был lock-free). */
    fun registerFeatures(tracks: List<Track>) {
        for (t in tracks) {
            val key = Library.key(t)
            if (features.containsKey(key)) continue
            val tags = runCatching { Tags.allForReco(t) }.getOrElse { localTags(t) }
            val taste = runCatching { Taste.score(t) }.getOrDefault(0.0)
            val (tempo,bass) = Tags.audio(t)
            if (features.size > 2000) features.clear()
            features[key] = featuresOf(t, tags, taste,tempo,bass)
        }
    }

    /** Явная регистрация признаков (для юнит-тестов и кастомных источников). */
    internal fun putFeatures(t: Track, tags: Collection<String>, baseTaste: Double = 0.0, bpm: Int = 0, bass: Float = 0f) {
        if (features.size > 2000) features.clear()
        features[Library.key(t)] = featuresOf(t, tags, baseTaste, bpm, bass)
    }

    @Synchronized fun markSeen(tracks: Collection<Track>) {
        tracks.forEach { seenKeys += Library.key(it) }
    }

    @Synchronized fun seenSnapshot(): Set<String> = HashSet(seenKeys)

    private fun featureFor(t: Track): Features {
        val key = Library.key(t)
        return features[key] ?: run {
            val lt = localTags(t)
            featuresOf(t, lt, 0.0)
        }
    }

    /**
     * Обновляет живой вектор настроения после каждого трека.
     * Возвращает true, если сработал Mood Pivot (серия пропусков — пора резко сменить волну).
     */
    @Synchronized fun onFeedback(
        t: Track,
        skipped: Boolean,
        listenedMs: Long,
        liked: Boolean = false,
        bpm: Int = 0,
        bass: Float = 0f,
        durationMs: Long = 0L,
    ): Boolean {
        val key = Library.key(t)
        seenKeys += key
        val f = featureFor(t)
        val ak = f.artistKey
        if (ak.isNotEmpty()) {
            lastArtists.addLast(ak)
            if (lastArtists.size > 20) lastArtists.removeFirst()
        }
        val tagsForUpdate = if (f.specificTags.isNotEmpty()) f.specificTags else f.tags

        // Сила сигнала по глубине: дослушивание и лайк — позитив, середина — почти нейтрально,
        // уверенный скип в начале — негатив, перелистывание <3 с — вообще не про вкус.
        val signal = RecoAdapt.signalWeight(listenedMs, durationMs, skipped, finished = !skipped && durationMs > 0 && listenedMs >= durationMs * 9 / 10, liked = liked)
        if (signal > 0.2) {
            // Позитивный сигнал: дослушали или лайкнули!
            consecutiveSkips = 0
            weightedSkipStreak = maxOf(0.0, weightedSkipStreak - 1.0)
            // Защита от случайного лайка: первый лайк артисту — вполсилы, повторный подтверждает вкус.
            var strength = signal
            if (liked && ak.isNotEmpty() && (artistPlays[ak] ?: 0) == 0 && ak !in likedArtists.map { artistKeyOf(it) }) strength = 0.6
            // Потолок по эпохе: один трек 1990 года не делает всю очередь 1990 годом.
            val era = RecoAdapt.eraOf(t, f.tags)
            if (era != null) {
                val hits = featureHits["era:$era"] ?: 0
                strength *= 0.55 + 0.45 * RecoAdapt.featureScale(hits)
                featureHits["era:$era"] = hits + 1
            }
            decayMap(posTagEma, 0.96) // сессия помнит дольше: профиль важнее последнего трека
            clusters.forEach { decayMap(it, 0.96) }
            // Кладём позитив в ближайший кластер настроения; непохожее — в новый, а не в среднее.
            val cluster = run {
                val best = clusters.maxByOrNull { Tags.cosineScore(it, tagsForUpdate) }
                val bestScore = best?.let { Tags.cosineScore(it, tagsForUpdate) } ?: 0.0
                if (best != null && (bestScore >= 0.25 || clusters.size >= 3)) best
                else HashMap<String, Double>().also { clusters += it }
            }
            for (tag in tagsForUpdate) {
                // Потолок по жанру/признаку: повторное усиление того же тега слабеет.
                val hits = featureHits["tag:$tag"] ?: 0
                featureHits["tag:$tag"] = hits + 1
                val w = (if (tag in LANG_TAGS) 0.25 else 1.0) * strength * (0.5 + 0.5 * RecoAdapt.featureScale(hits))
                posTagEma[tag] = min(4.0, (posTagEma[tag] ?: 0.0) + w)
                cluster[tag] = min(4.0, (cluster[tag] ?: 0.0) + w)
                negTagEma[tag]?.let { old ->
                    val next = old * 0.5
                    if (next < 0.05) negTagEma.remove(tag) else negTagEma[tag] = next
                }
            }
            if (ak.isNotEmpty()) {
                artistPlays[ak] = (artistPlays[ak] ?: 0) + 1
                artistSkips.remove(ak)
                artistBoost[ak] = min(1.2, (artistBoost[ak] ?: 0.0) + if (liked) 0.6 else 0.35)
                if (t.artist.isNotBlank()) {
                    likedArtists += Library.mainArtist(t.artist)
                    artistNames[ak] = Library.mainArtist(t.artist)
                }
            }
            if (bpm in 50..220) {
                targetBpm = if (targetBpm <= 0.0) bpm.toDouble() else targetBpm * 0.82 + bpm * 0.18 // темп сессии не прыгает за одним треком
            }
            if (bass > 0f) {
                targetBass = if (targetBass <= 0.0) bass.toDouble() else targetBass * 0.82 + bass * 0.18
            }
            return false
        }

        if (signal >= -0.25) return false // перелистывает в поисках песни или почти дослушал: вкус не трогаем
        // Негативный сигнал: уверенный пропуск, вес по глубине.
        val fastSkip = listenedMs < 10_000L
        val penalty = -signal
        consecutiveSkips++
        weightedSkipStreak += penalty
        decayMap(negTagEma, 0.95)
        for (tag in tagsForUpdate) {
            if (tag in LANG_TAGS) continue // пропуск русской песни не банит весь русский язык
            negTagEma[tag] = min(4.0, (negTagEma[tag] ?: 0.0) + penalty)
            if (ak.isNotEmpty()) negTagArtists.getOrPut(tag) { HashSet() } += ak
            posTagEma[tag]?.let { old ->
                val next = old * 0.8 // один скип не стирает накопленный вкус
                if (next < 0.05) posTagEma.remove(tag) else posTagEma[tag] = next
            }
        }
        if (ak.isNotEmpty()) {
            val cnt = (artistSkips[ak] ?: 0) + 1
            artistSkips[ak] = cnt
            artistBoost[ak] = ((artistBoost[ak] ?: 0.0) - (if (fastSkip) 0.6 else 0.35)).coerceAtLeast(-3.0)
        }

        // Mood Pivot: взвешенная серия скипов — рекомендации плохие, волна сама меняется.
        // Два уверенных скипа или три средних; перелистывание сюда не попадает.
        if (weightedSkipStreak >= 2.0) {
            pivotCount++
            consecutiveSkips = 0
            weightedSkipStreak = 0.8 // гистерезис, как в RecoAdapt
            decayMap(posTagEma, 0.5) // волна меняется мягче: контраст выплывает, но вкус сессии не обнуляется
            clusters.forEach { decayMap(it, 0.5) }
            return true
        }
        return false
    }

    /** Артист замьючен на эту сессию (2+ пропуска в сессии без прослушиваний). */
    @Synchronized fun isMuted(t: Track): Boolean {
        val ak = artistKeyOf(t.artist)
        if (ak.isEmpty()) return false
        return (artistSkips[ak] ?: 0) >= 2 && (artistPlays[ak] ?: 0) == 0
    }

    @Volatile var tuning: AuraTuner.Config = AuraTuner.current
        private set

    @Synchronized fun setTuning(cfg: AuraTuner.Config) {
        tuning = cfg
    }

    /** Итоговая оценка трека под ТЕКУЩЕЕ настроение сессии (lock-free по кэшу признаков). */
    @Synchronized fun score(t: Track): Double {
        if (isMuted(t)) return -100.0
        val f = featureFor(t)
        // Стратегия RecoAdapt решает, чему верить: после серии скипов опора — история и любимое,
        // а не уехавшая сессия. Пользователь ничего не нажимает, алгоритм сам переключился.
        var s = f.baseTaste * RecoAdapt.historyFactor()
        val tagSet = if (f.specificTags.isNotEmpty()) f.specificTags else f.tags
        val damp = if (f.specificTags.isEmpty()) 0.35 else 1.0
        if (tagSet.isNotEmpty()) {
            // Лучший кластер настроения, а не среднее всех: рок не разбавляет спокойное.
            val clusterScore = clusters.maxOfOrNull { Tags.cosineScore(it, tagSet) }
                ?: if (posTagEma.isNotEmpty()) Tags.cosineScore(posTagEma, tagSet) else 0.0
            s += 1.6 * damp * RecoAdapt.sessionFactor() * clusterScore
        }
        if (negTagEma.isNotEmpty() && f.specificTags.isNotEmpty()) {
            // Жанр наказываем в полную силу, только если скипали разных артистов этого жанра:
            // один нелюбимый артист жанр не хоронит.
            val distinctArtists = f.specificTags.maxOfOrNull { negTagArtists[it]?.size ?: 0 } ?: 0
            val genreFactor = if (distinctArtists >= 3) 1.0 else if (distinctArtists == 2) 0.7 else 0.4
            s -= 1.4 * genreFactor * Tags.cosineScore(negTagEma, f.specificTags)
        }
        s += RecoAdapt.contextBoost(java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY), f.tags)
        if (f.artistKey.isNotEmpty()) {
            val occurrences = lastArtists.count { it == f.artistKey }
            s -= occurrences.coerceAtMost(4) * 0.55
            if (lastArtists.lastOrNull() == f.artistKey) s -= 0.9
            s += artistBoost[f.artistKey] ?: 0.0
            val sk = artistSkips[f.artistKey] ?: 0
            if (sk > 0 && (artistPlays[f.artistKey] ?: 0) == 0) s -= 0.4 * sk
        }
        if (targetBpm > 0.0 && f.bpm > 0) {
            val diff = abs(f.bpm - targetBpm)
            s += when {
                diff <= 15.0 -> 0.8
                diff <= 30.0 -> 0.3
                diff >= 55.0 -> -0.6
                else -> 0.0
            }
        }
        if (targetBass > 0.0 && f.bass > 0f) {
            val diff = abs(f.bass - targetBass)
            if (diff < 0.12) s += 0.4
        }
        // Живой пульт волны (AuraTuner): характер / новизна / язык
        val cfg = tuning
        if (cfg.genre.isNotEmpty() && cfg.genre in f.tags) s += 4.0
        val drive = when {
            f.bpm > 0 -> ((f.bpm - 110) / 40.0).coerceIn(-1.0,1.0)
            f.tags.any { it in setOf("быстрая","танцевальная","phonk","метал") } -> 1.0
            f.tags.any { it in setOf("медленная","lo-fi","акустика","slowed") } -> -1.0
            else -> 0.0
        }
        s += (cfg.energy - 50) * 0.09 * drive
        when (cfg.mood) {
            AuraTuner.Mood.CALM -> {
                if (f.tags.any { it in setOf("медленная", "lo-fi", "акустика", "slowed", "джаз", "соул") }) s += 2.2
                if (f.tags.any { it in setOf("быстрая", "hardstyle", "phonk", "jumpstyle", "метал") }) s -= 2.0
                if (f.bpm in 1..105) s += 0.8 else if (f.bpm >= 135) s -= 0.8
            }
            AuraTuner.Mood.ENERGY -> {
                if (f.tags.any { it in setOf("быстрая", "phonk", "басовая", "рок", "hardstyle", "танцевальная") }) s += 2.2
                if (f.tags.any { it in setOf("медленная", "lo-fi", "slowed", "акустика") }) s -= 1.8
                if (f.bpm >= 122) s += 0.8 else if (f.bpm in 1..95) s -= 0.8
            }
            AuraTuner.Mood.DARK -> {
                if (f.tags.any { it in setOf("slowed", "phonk", "drill", "альтернатива", "инди", "медленная") }) s += 1.8
                if (f.tags.any { it in setOf("танцевальная", "поп") }) s -= 1.0
            }
            AuraTuner.Mood.BRIGHT -> {
                if (f.tags.any { it in setOf("танцевальная", "поп", "электроника", "быстрая", "хип-хоп") }) s += 1.8
                if (f.tags.any { it in setOf("slowed", "метал") }) s -= 1.0
            }
            AuraTuner.Mood.ANY -> Unit
        }
        when (cfg.novelty) {
            AuraTuner.Novelty.FAMILIAR -> s += if (Library.isSaved(t)) 2.4 else -0.8
            AuraTuner.Novelty.DISCOVERY -> s += if (Library.isSaved(t)) -2.2 else 1.8
            AuraTuner.Novelty.BALANCED -> Unit
        }
        when (cfg.lang) {
            AuraTuner.Lang.RU -> s += if ("русский" in f.tags) 2.5 else -3.5
            AuraTuner.Lang.FOREIGN -> s += if ("иностранный" in f.tags) 2.5 else -3.5
            AuraTuner.Lang.INSTRUMENTAL -> s += if (f.tags.any { it in setOf("инструментал", "lo-fi", "классика", "саундтрек") }) 3.0 else -1.5
            AuraTuner.Lang.ANY -> Unit
        }
        if (cfg.era != AuraTuner.Era.ANY) {
            s += AuraTuner.eraScoreDelta(cfg.era, "${t.title} ${t.artist}", f.tags)
        }
        return s
    }

    /**
     * Пересортировывает хвост очереди под текущее настроение:
     * выкидывает замьюченных артистов, поднимает попадающие в текущий вайб треки,
     * сохраняет Anti-Repeat spacing (`minGap = 4`).
     */
    @Synchronized fun <T> rebalance(tail: List<T>, trackOf: (T) -> Track): List<T> {
        val cfg = tuning
        val excluded = cfg.exclude.lowercase().split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        val filtered = tail.filter { item ->
            val t = trackOf(item)
            val tags = featureFor(t).tags
            !isMuted(t) && !Taste.disliked(t) && tags.none { it in excluded } && t.artist.lowercase().split(',', '&').none { it.trim() in excluded } &&
                (!cfg.strict || ((cfg.genre.isEmpty() || cfg.genre in tags) &&
                    (cfg.era == AuraTuner.Era.ANY || AuraTuner.eraScoreDelta(cfg.era,t.title + " " + t.artist,tags) > 0) &&
                    when (cfg.lang) {
                        AuraTuner.Lang.ANY -> true
                        AuraTuner.Lang.RU -> "русский" in tags
                        AuraTuner.Lang.FOREIGN -> "иностранный" in tags
                        AuraTuner.Lang.INSTRUMENTAL -> "инструментал" in tags
                    }))
        }
        if (filtered.size <= 1) return filtered
        // Жадный выбор с разнообразием: следующий трек штрафуется за похожесть тегов
        // на уже выбранные и за повтор артиста, а каждый пятый слот — исследование
        // (лучший из непохожих на текущий вектор), чтобы очередь не залипала в одном вкусе.
        val pool = filtered.distinctBy { Match.streamKey(trackOf(it)) to trackOf(it).explicit }
            .map { it to score(trackOf(it)) }.toMutableList()
        val ranked = ArrayList<T>(pool.size)
        val pickedTags = ArrayList<Set<String>>()
        val pickedArtists = HashMap<String, Int>()
        var lastBpm = 0
        var lastBass = 0f
        var lastTags: Set<String> = emptySet()
        while (pool.isNotEmpty()) {
            val explore = ranked.size % RecoAdapt.exploreEvery() == RecoAdapt.exploreEvery() - 1 && pool.size > 4
            var bestIdx = 0
            var bestValue = Double.NEGATIVE_INFINITY
            for (i in pool.indices) {
                val (item, sc) = pool[i]
                val t = trackOf(item)
                val feat = featureFor(t)
                val tags = feat.specificTags
                val similarity = pickedTags.takeLast(3).maxOfOrNull { prev ->
                    if (tags.isEmpty() || prev.isEmpty()) 0.0
                    else tags.intersect(prev).size.toDouble() / tags.union(prev).size
                } ?: 0.0
                val ak = artistKeyOf(t.artist)
                val artistRepeat = if (ak.isEmpty()) 0 else (pickedArtists[ak] ?: 0)
                val flowBonus = if (ranked.isEmpty()) 0.0 else FlowSequencer.transitionBonus(
                    prevBpm = lastBpm,
                    nextBpm = feat.bpm,
                    prevBass = lastBass,
                    nextBass = feat.bass,
                    prevTags = lastTags,
                    nextTags = feat.tags,
                    slotIndex = ranked.size,
                )
                val value = (if (explore) {
                    // Исследование: непохожесть важнее, но совсем мимо вкуса не уходим (score всё ещё в деле).
                    sc * 0.4 + (1.0 - similarity) * 2.0 - artistRepeat * 1.5
                } else {
                    sc - similarity * 1.6 - artistRepeat * 1.5
                }) + flowBonus
                if (value > bestValue) { bestValue = value; bestIdx = i }
            }
            val (chosen, _) = pool.removeAt(bestIdx)
            val chosenFeat = featureFor(trackOf(chosen))
            ranked += chosen
            if (chosenFeat.bpm > 0) lastBpm = chosenFeat.bpm
            if (chosenFeat.bass > 0f) lastBass = chosenFeat.bass
            lastTags = chosenFeat.tags
            pickedTags += chosenFeat.specificTags
            val ak = artistKeyOf(trackOf(chosen).artist)
            if (ak.isNotEmpty()) pickedArtists[ak] = (pickedArtists[ak] ?: 0) + 1
        }
        val map = HashMap<String, ArrayDeque<T>>()
        for (item in ranked) {
            val k = Library.key(trackOf(item))
            map.getOrPut(k) { ArrayDeque() }.addLast(item)
        }
        val spacedTracks = AuraDay.sequenceWithSpacing(ranked.map(trackOf), minGap = 4)
        val out = ArrayList<T>(spacedTracks.size)
        for (tr in spacedTracks) {
            map[Library.key(tr)]?.removeFirstOrNull()?.let { out += it }
        }
        return out
    }

    /** Лучшие «зашедшие» в этой сессии артисты — семена для следующей бесконечной волны. */
    @Synchronized fun topSessionArtists(limit: Int = 3): List<String> =
        // По весу сессии (прослушивания + буст), а не «кто играл последним»: иначе волна строится от хвоста.
        artistNames.entries
            .filter { (ak, _) -> (artistSkips[ak] ?: 0) == 0 && (artistPlays[ak] ?: 0) > 0 }
            .sortedByDescending { (ak, _) -> (artistPlays[ak] ?: 0) * 1.0 + (artistBoost[ak] ?: 0.0) }
            .map { it.value }
            .take(limit)

    @Synchronized fun moodSummary(): String {
        val topPos = posTagEma.entries.sortedByDescending { it.value }.take(3).map { it.key }
        val topNeg = negTagEma.entries.sortedByDescending { it.value }.take(2).map { it.key }
        val parts = mutableListOf<String>()
        if (topPos.isNotEmpty()) parts += "вайб: ${topPos.joinToString(", ")}"
        if (topNeg.isNotEmpty()) parts += "мимо: ${topNeg.joinToString(", ")}"
        if (targetBpm > 0.0) parts += "~${targetBpm.toInt()} BPM"
        if (pivotCount > 0) parts += "смен волны: $pivotCount"
        return parts.joinToString(" · ").ifEmpty { "стартовый профиль" }
    }

    private fun decayMap(m: MutableMap<String, Double>, factor: Double) {
        val it = m.entries.iterator()
        while (it.hasNext()) {
            val e = it.next()
            val next = e.value * factor
            if (next < 0.05) it.remove() else e.setValue(next)
        }
    }
}

/**
 * Умное построение потока (Flow Sequencing): плавные переходы по BPM (в т.ч. half/double-time),
 * близости энергии баса, защите от резкого слома настроения и мягкой волне энергии.
 */
internal object FlowSequencer {
    private val CALM_TAGS = setOf("медленная", "lo-fi", "акустика", "slowed", "джаз")
    private val EXTREME_TAGS = setOf("hardstyle", "метал", "jumpstyle", "phonk")

    fun transitionBonus(
        prevBpm: Int,
        nextBpm: Int,
        prevBass: Float,
        nextBass: Float,
        prevTags: Set<String>,
        nextTags: Set<String>,
        slotIndex: Int,
    ): Double {
        var bonus = 0.0
        if (prevBpm > 0 && nextBpm > 0) {
            val diff = abs(nextBpm - prevBpm)
            val halfDouble = minOf(abs(nextBpm - prevBpm * 2), abs(nextBpm * 2 - prevBpm))
            bonus += when {
                diff in 4..20 || halfDouble <= 12 -> 0.65
                diff < 4 -> 0.20
                diff > 45 -> -0.75
                else -> 0.0
            }
        }
        if (prevBass > 0f && nextBass > 0f) {
            val bDiff = abs(nextBass - prevBass)
            bonus += when {
                bDiff <= 0.14f -> 0.25
                bDiff > 0.38f -> -0.35
                else -> 0.0
            }
        }
        val prevCalm = prevTags.any { it in CALM_TAGS }
        val nextCalm = nextTags.any { it in CALM_TAGS }
        val prevExt = prevTags.any { it in EXTREME_TAGS }
        val nextExt = nextTags.any { it in EXTREME_TAGS }
        if ((prevCalm && nextExt) || (prevExt && nextCalm)) {
            bonus -= 1.10
        }
        bonus += 0.15 * kotlin.math.sin(Math.PI * (slotIndex % 8) / 4.0)
        return bonus
    }
}
