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
    private val lastArtists = ArrayDeque<String>()
    private val seenKeys = HashSet<String>()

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
            val tags = runCatching { Tags.of(t) }.getOrElse { localTags(t) }
            val taste = runCatching { Taste.score(t) }.getOrDefault(0.0)
            val (tempo,bass) = Tags.audio(t)
            features[key] = featuresOf(t, tags, taste,tempo,bass)
        }
    }

    /** Явная регистрация признаков (для юнит-тестов и кастомных источников). */
    internal fun putFeatures(t: Track, tags: Collection<String>, baseTaste: Double = 0.0, bpm: Int = 0, bass: Float = 0f) {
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

        if (!skipped || liked || listenedMs >= 30_000L) {
            // Позитивный сигнал: дослушали или лайкнули!
            consecutiveSkips = 0
            val strength = when {
                liked -> 2.0
                !skipped && listenedMs >= 30000L -> 1.75
                listenedMs >= 90_000L -> 1.5
                else -> 1.0
            }
            decayMap(posTagEma, 0.90)
            for (tag in tagsForUpdate) {
                val w = if (tag in LANG_TAGS) 0.25 * strength else strength
                posTagEma[tag] = min(6.0, (posTagEma[tag] ?: 0.0) + w)
                negTagEma[tag]?.let { old ->
                    val next = old * 0.5
                    if (next < 0.05) negTagEma.remove(tag) else negTagEma[tag] = next
                }
            }
            if (ak.isNotEmpty()) {
                artistPlays[ak] = (artistPlays[ak] ?: 0) + 1
                artistSkips.remove(ak)
                artistBoost[ak] = min(3.0, (artistBoost[ak] ?: 0.0) + if (liked) 1.5 else 0.9)
                if (t.artist.isNotBlank()) likedArtists += Library.mainArtist(t.artist)
            }
            if (bpm in 50..220) {
                targetBpm = if (targetBpm <= 0.0) bpm.toDouble() else targetBpm * 0.65 + bpm * 0.35
            }
            if (bass > 0f) {
                targetBass = if (targetBass <= 0.0) bass.toDouble() else targetBass * 0.65 + bass * 0.35
            }
            return false
        }

        // Негативный сигнал: пропуск в первые 30 секунд.
        val fastSkip = listenedMs < 10_000L
        val penalty = if (fastSkip) 2.0 else 1.1
        consecutiveSkips++
        decayMap(negTagEma, 0.92)
        for (tag in tagsForUpdate) {
            if (tag in LANG_TAGS) continue // пропуск русской песни не банит весь русский язык
            negTagEma[tag] = min(6.0, (negTagEma[tag] ?: 0.0) + penalty)
            posTagEma[tag]?.let { old ->
                val next = old * 0.55
                if (next < 0.05) posTagEma.remove(tag) else posTagEma[tag] = next
            }
        }
        if (ak.isNotEmpty()) {
            val cnt = (artistSkips[ak] ?: 0) + 1
            artistSkips[ak] = cnt
            artistBoost[ak] = ((artistBoost[ak] ?: 0.0) - (if (fastSkip) 2.2 else 1.2)).coerceAtLeast(-5.0)
        }

        // Mood Pivot: 2+ пропуска подряд — текущая волна не зашла, переключаем настроение!
        if (consecutiveSkips >= 2) {
            pivotCount++
            consecutiveSkips = 0
            decayMap(posTagEma, 0.25) // сбрасываем прежний вектор, чтобы выплыли контрастные теги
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
        var s = f.baseTaste * 0.45
        val tagSet = if (f.specificTags.isNotEmpty()) f.specificTags else f.tags
        val damp = if (f.specificTags.isEmpty()) 0.35 else 1.0
        if (posTagEma.isNotEmpty() && tagSet.isNotEmpty()) {
            s += 3.2 * damp * Tags.cosineScore(posTagEma, tagSet)
        }
        if (negTagEma.isNotEmpty() && f.specificTags.isNotEmpty()) {
            s -= 3.8 * Tags.cosineScore(negTagEma, f.specificTags)
        }
        if (f.artistKey.isNotEmpty()) {
            val occurrences = lastArtists.count { it == f.artistKey }
            s -= (occurrences - 2).coerceAtLeast(0) * 0.65
            if (lastArtists.lastOrNull() == f.artistKey) s -= 0.9
            s += artistBoost[f.artistKey] ?: 0.0
            val sk = artistSkips[f.artistKey] ?: 0
            if (sk > 0 && (artistPlays[f.artistKey] ?: 0) == 0) s -= 2.2 * sk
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
        val ranked = filtered.distinctBy { Match.streamKey(trackOf(it)) to trackOf(it).explicit }
            .map { it to score(trackOf(it)) }.sortedByDescending { it.second }.map { it.first }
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
        likedArtists.toList().reversed().filter { a ->
            val ak = artistKeyOf(a)
            ak.isNotEmpty() && (artistSkips[ak] ?: 0) == 0
        }.take(limit)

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
