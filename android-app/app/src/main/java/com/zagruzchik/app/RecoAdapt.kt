package com.zagruzchik.app

import android.content.Context
import java.util.Calendar
import kotlin.math.abs

/**
 * Самоадаптация рекомендаций без кнопок для пользователя.
 *
 * Логика Danil: если человек много песен подряд пропускает — это не он «не в настроении»,
 * это алгоритм даёт плохое. Значит алгоритм сам меняет стратегию и запоминает, какая
 * стратегия после этого дала дослушивания. Никакого «верни как было»: уехал — сам вернулся.
 *
 * Сигналы взвешены по глубине: скип на 2-й секунде (перелистывает в поисках песни) —
 * почти не сигнал; скип на 5–10 с — сильный; скип на середине — слабый, песня почти зашла;
 * дослушивание и лайк — позитив, но с потолками по признакам (см. [featureScale]),
 * чтобы один трек 1990 года не сделал всю очередь 1990 годом.
 */
object RecoAdapt {

    /** Стратегии очереди. Квоты из 15: последняя песня / сессия-профиль / любимые / открытия. */
    enum class Strategy(val last: Int, val session: Int, val favorites: Int, val discoveries: Int) {
        BALANCED(4, 5, 4, 2),     // как в 237: последний трек — только четверть
        FAVORITES(1, 3, 9, 2),    // рекомендации мимо — идём в проверенное любимое
        PROFILE(1, 9, 4, 1),      // сессия уехала — возвращаемся к профилю истории
        DISCOVERY(2, 3, 3, 7),    // знакомое надоело — больше открытий рядом со вкусом
        DIVERSE(2, 4, 4, 5),      // всё однообразно — разнообразие и потолок артиста жёстче
    }

    @Volatile var strategy: Strategy = Strategy.BALANCED
        private set
    /** Взвешенная серия скипов: не «сколько раз нажал», а насколько уверенно не заходит. */
    @Volatile var skipStreak: Double = 0.0
        private set
    var switchCount: Int = 0
        private set

    /** Временной слот суток для контекстного бандита (без ручного выбора/сброса). */
    enum class TimeSlot { MORNING, DAY, EVENING, NIGHT }

    internal fun timeSlotOf(hour: Int): TimeSlot = when (hour) {
        in 5..11 -> TimeSlot.MORNING
        in 12..17 -> TimeSlot.DAY
        in 18..22 -> TimeSlot.EVENING
        else -> TimeSlot.NIGHT
    }

    // Bandit-память: какая стратегия реально давала дослушивания (0..1, EMA). Живёт между запусками.
    private val strategyScore = HashMap<Strategy, Double>()
    // Контекстные апостериорные параметры Beta(alpha, beta) по ключу (TimeSlot, Strategy).
    private val slotAlpha = HashMap<Pair<TimeSlot, Strategy>, Double>()
    private val slotBeta = HashMap<Pair<TimeSlot, Strategy>, Double>()
    private var prefs: android.content.SharedPreferences? = null

    fun init(ctx: Context) {
        prefs = ctx.getSharedPreferences("reco_adapt", Context.MODE_PRIVATE)
        val p = prefs ?: return
        strategy = runCatching { Strategy.valueOf(p.getString("strategy", "") ?: "") }.getOrDefault(Strategy.BALANCED)
        for (s in Strategy.entries) {
            strategyScore[s] = p.getFloat("score_${s.name}", 0.5f).toDouble()
            for (slot in TimeSlot.entries) {
                val key = slot to s
                slotAlpha[key] = p.getFloat("a_${slot.name}_${s.name}", 1.0f).toDouble().coerceAtLeast(1.0)
                slotBeta[key] = p.getFloat("b_${slot.name}_${s.name}", 1.0f).toDouble().coerceAtLeast(1.0)
            }
        }
        switchCount = p.getInt("switches", 0)
    }

    private fun save() {
        val p = prefs ?: return
        val e = p.edit().putString("strategy", strategy.name).putInt("switches", switchCount)
        for (s in Strategy.entries) {
            e.putFloat("score_${s.name}", (strategyScore[s] ?: 0.5).toFloat())
            for (slot in TimeSlot.entries) {
                val key = slot to s
                e.putFloat("a_${slot.name}_${s.name}", (slotAlpha[key] ?: 1.0).toFloat())
                e.putFloat("b_${slot.name}_${s.name}", (slotBeta[key] ?: 1.0).toFloat())
            }
        }
        e.apply()
    }

    /** Только для юнит-тестов: чистое состояние без диска. */
    internal fun resetForTest() {
        strategy = Strategy.BALANCED; skipStreak = 0.0; switchCount = 0
        strategyScore.clear(); slotAlpha.clear(); slotBeta.clear(); prefs = null
    }

    internal fun scoreOf(s: Strategy): Double = strategyScore[s] ?: 0.5

    internal fun recordSlotOutcome(slot: TimeSlot, s: Strategy, rewardWeight: Double) {
        val key = slot to s
        if (rewardWeight >= 0.0) {
            slotAlpha[key] = (slotAlpha[key] ?: 1.0) + rewardWeight.coerceIn(0.05, 1.5)
        } else {
            slotBeta[key] = (slotBeta[key] ?: 1.0) + (-rewardWeight).coerceIn(0.05, 1.5)
        }
    }

    /** Оценка UCB1 по контексту времени суток (баланс использования и исследования). */
    internal fun ucbScore(slot: TimeSlot, s: Strategy): Double {
        val a = slotAlpha[slot to s] ?: 1.0
        val b = slotBeta[slot to s] ?: 1.0
        val mean = a / (a + b)
        val pulls = (a + b - 2.0).coerceAtLeast(0.0)
        val total = Strategy.entries.sumOf { st ->
            val sa = slotAlpha[slot to st] ?: 1.0
            val sb = slotBeta[slot to st] ?: 1.0
            (sa + sb - 2.0).coerceAtLeast(0.0)
        }
        return mean + 0.30 * kotlin.math.sqrt(kotlin.math.ln(total + 2.0) / (pulls + 1.0))
    }

    /** Выбор следующей стратегии по контекстному бандиту (UCB1 + глобальный EMA + бонус проверенного). */
    internal fun selectContextualStrategy(slot: TimeSlot, exclude: Strategy): Strategy =
        Strategy.entries
            .filter { it != exclude }
            .maxByOrNull { st ->
                val tieFav = if (st == Strategy.FAVORITES) 0.05 else 0.0
                0.55 * ucbScore(slot, st) + 0.45 * scoreOf(st) + tieFav
            } ?: Strategy.FAVORITES

    /**
     * Вес сигнала со знаком: минус — скип, плюс — зашло.
     * Глубина важнее факта нажатия: середина песни — уже почти позитив.
     */
    internal fun signalWeight(listenedMs: Long, durationMs: Long, skipped: Boolean, finished: Boolean, liked: Boolean): Double {
        if (liked) return 1.2
        val frac = if (durationMs > 10_000) listenedMs.toDouble() / durationMs else 0.0
        if (finished || frac >= 0.9) return 1.0
        if (!skipped) return when {
            listenedMs >= 90_000 -> 0.8
            listenedMs >= 60_000 -> 0.6
            listenedMs >= 30_000 -> 0.35
            else -> 0.1
        }
        return when {
            listenedMs < 3_000 -> -0.25  // перелистывает в поисках песни: не ненависть к жанру
            listenedMs < 10_000 -> -1.0  // послушал начало и уверенно мимо
            listenedMs < 30_000 -> -0.7
            frac >= 0.6 -> 0.25          // дослушал большую часть и переключил — скорее зашло
            frac >= 0.35 -> -0.15        // середина: слабый минус
            else -> -0.35
        }
    }

    /**
     * Один сигнал от плеера. Возвращает true, если алгоритм сам сменил стратегию —
     * вызывающий может перестроить хвост очереди, пользователю ничего нажимать не надо.
     */
    @Synchronized
    fun onSignal(listenedMs: Long, durationMs: Long, skipped: Boolean, finished: Boolean = false, liked: Boolean = false): Boolean {
        val w = signalWeight(listenedMs, durationMs, skipped, finished, liked)
        val slot = timeSlotOf(Calendar.getInstance().get(Calendar.HOUR_OF_DAY))
        recordSlotOutcome(slot, strategy, w)
        if (w >= 0) {
            // Зашло: серия скипов тает, текущая стратегия получает награду в bandit-память.
            skipStreak = maxOf(0.0, skipStreak - (0.6 + w))
            val cur = scoreOf(strategy)
            strategyScore[strategy] = cur + (1.0 - cur) * 0.25 * w.coerceAtMost(1.2)
            save()
            return false
        }
        skipStreak += -w
        // Порог 2.0: два уверенных скипа, или три средних, или восемь перелистываний.
        if (skipStreak < 2.0) return false
        // Рекомендации плохие: текущая стратегия штрафуется и уступаем место лучшей из остальных по контекстному бандиту.
        strategyScore[strategy] = scoreOf(strategy) * 0.65
        strategy = selectContextualStrategy(slot, exclude = strategy)
        switchCount++
        // Гистерезис: не обнуляем серию полностью, чтобы повторная неудача переключала быстрее,
        // но и не дёргались от одного следующего скипа.
        skipStreak = 0.8
        save()
        return true
    }

    // Множители для AuraSession.score: стратегия меняет, чему верить сильнее.
    /** Вес живого вектора сессии: в FAVORITES/PROFILE сессия уехала — верим ей меньше. */
    fun sessionFactor(): Double = when (strategy) {
        Strategy.BALANCED -> 1.0
        Strategy.FAVORITES -> 0.45
        Strategy.PROFILE -> 0.55
        Strategy.DISCOVERY -> 0.8
        Strategy.DIVERSE -> 0.7
    }

    /** Вес профиля истории и лайков: при плохой серии он становится опорой. */
    fun historyFactor(): Double = when (strategy) {
        Strategy.BALANCED -> 0.8
        Strategy.FAVORITES -> 1.3
        Strategy.PROFILE -> 1.25
        Strategy.DISCOVERY -> 0.7
        Strategy.DIVERSE -> 0.9
    }

    /** Каждый какой слот очереди — открытие/исследование. */
    fun exploreEvery(): Int = when (strategy) {
        Strategy.DISCOVERY -> 3
        Strategy.DIVERSE -> 3
        Strategy.FAVORITES -> 8
        else -> 5
    }

    fun maxPerArtist(): Int = if (strategy == Strategy.DIVERSE) 1 else 2

    /**
     * Потолок позитива по признаку: первое дослушивание с признаком (эпоха 90-е, жанр, темп)
     * усиливает заметно, второе — слабее, дальше почти никак. Один трек 1990 года
     * не захватывает очередь, а вот пять разных дослушанных треков 90-х — уже вкус.
     * [already] — сколько раз признак уже усиливали в этой сессии.
     */
    internal fun featureScale(already: Int): Double = when (already) {
        0 -> 1.0
        1 -> 0.55
        2 -> 0.3
        else -> 0.12
    }

    /** Эпоха трека по названию/тегам (тот же детектор, что у «Машины времени»), null — не знаем. */
    internal fun eraOf(t: Track, tags: Collection<String>): String? =
        AuraTuner.detectEra((t.title + " " + t.artist).lowercase(), tags.mapTo(HashSet()) { it.lowercase() })?.name

    /** Контекст времени без настроек: ночью мягче, утром бодрее. Поправка маленькая, вкус важнее. */
    internal fun contextBoost(hour: Int, tags: Collection<String>): Double {
        val calm = tags.any { it in setOf("медленная", "lo-fi", "акустика", "slowed", "джаз", "соул") }
        val drive = tags.any { it in setOf("быстрая", "танцевальная", "phonk", "hardstyle", "метал", "jumpstyle") }
        return when (hour) {
            in 0..5 -> if (calm) 0.35 else if (drive) -0.35 else 0.0
            in 6..10 -> if (drive) 0.25 else if (calm) -0.1 else 0.0
            in 22..23 -> if (calm) 0.2 else 0.0
            else -> 0.0
        }
    }

    /**
     * Сезонность вкуса: трек, который заходил в этот же сезон год назад, чуть поднимаем;
     * противоположный сезон — чуть опускаем. Только для давних прослушиваний,
     * недавние и так учтены затуханием в Taste.
     */
    internal fun seasonWeight(lastPlayMs: Long, nowMs: Long): Double {
        if (lastPlayMs <= 0 || nowMs - lastPlayMs < 180L * 86_400_000L) return 0.0
        val then = Calendar.getInstance().apply { timeInMillis = lastPlayMs }.get(Calendar.MONTH)
        val now = Calendar.getInstance().apply { timeInMillis = nowMs }.get(Calendar.MONTH)
        val dist = minOf(abs(now - then), 12 - abs(now - then))
        return when (dist) {
            0, 1 -> 0.3
            in 5..6 -> -0.1
            else -> 0.0
        }
    }

    /**
     * Совместные прослушивания из локальной истории: какие артисты реально звучали рядом
     * с [seedArtist] в одних сессиях. Глобальных данных «люди с таким вкусом» у нас нет —
     * честно используем только свою историю, этого хватает для соседей по вкусу.
     * [sessions] — последовательности артистов по времени.
     */
    internal fun coListeningArtists(seedArtist: String, sessions: List<List<String>>, limit: Int = 3): List<String> {
        val seed = Match.norm(Library.mainArtist(seedArtist))
        if (seed.isEmpty()) return emptyList()
        val counts = HashMap<String, Pair<String, Int>>() // ключ -> (имя, сколько раз рядом)
        for (session in sessions) {
            val keys = session.map { Match.norm(Library.mainArtist(it)) }
            if (seed !in keys) continue
            for ((i, name) in session.withIndex()) {
                val k = keys[i]
                if (k.isEmpty() || k == seed) continue
                val old = counts[k]
                counts[k] = name to ((old?.second ?: 0) + 1)
            }
        }
        return counts.values.filter { it.second >= 2 }.sortedByDescending { it.second }.map { it.first }.take(limit)
    }
}
