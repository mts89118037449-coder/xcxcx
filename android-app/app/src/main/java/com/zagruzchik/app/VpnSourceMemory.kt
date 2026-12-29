package com.zagruzchik.app

import android.content.Context
import org.json.JSONObject

/**
 * Запоминает здоровье и скорость аудио-источников отдельно для режима с VPN (`vpnOn = true`)
 * и без VPN (`vpnOn = false`). Позволяет мгновенно приоритизировать быстрые рабочие источники
 * и временно отправлять проблемные в адаптивный cooldown.
 */
object VpnSourceMemory {
    private const val PREFS_NAME = "vpn_source_memory"
    private const val KEY_STATS = "stats_v1"
    private const val KEY_ARTIST_FAILS = "artist_fails_v1"
    private const val KEY_ARTIST_QUALITY = "artist_quality_v1"
    private const val KEY_PROBE_FIX_268 = "probe_fix_268_cleared"
    // Умный автоподбор: источник четыре раза подряд дал битый/пустой результат по артисту —
    // для этого артиста он временно уходит во второй проход на 20 минут (без недельного бана).
    internal const val ARTIST_FAIL_LIMIT = 4
    internal const val ARTIST_BLOCK_MS = 20L * 60_000L

    internal const val COOLDOWN_2_FAILS_MS = 45_000L
    internal const val COOLDOWN_3_PLUS_FAILS_MS = 90_000L

    data class SourceHealth(
        val okCount: Int = 0,
        val failCount: Int = 0,
        val consecutiveFails: Int = 0,
        val avgMs: Long = 0L,
        val cooldownUntilMs: Long = 0L,
        val updated:Long = 0L,
    ) {
        val totalCount: Int get() = okCount + failCount
        val successRate: Double
            get() = if (totalCount <= 0) 0.75 else okCount.toDouble() / totalCount.toDouble()
    }

    private val lock = Any()
    private val stats = HashMap<String, SourceHealth>()
    // Ключ: артист|источник, значение: серия неудач и срок паузы.
    private val artistFails = HashMap<String, Pair<Int, Long>>()
    // Память качества: артист|источник -> (лучший kbps, сколько раз давал >=256). Стабильно 320 — идём сразу туда.
    private val artistQuality = HashMap<String, Pair<Int, Int>>()
    private var loaded = false

    @Volatile private var transport = "unknown"
    internal fun network(metered:Boolean) { transport=if(metered) "metered" else "unmetered" }
    internal fun aged(health:SourceHealth,now:Long):SourceHealth {
        if(health.updated<=0 || now<=health.updated) return health
        val weeks=((now-health.updated)/604800000L).coerceAtMost(5).toInt()
        if(weeks==0) return health
        return health.copy(okCount=health.okCount shr weeks,failCount=health.failCount shr weeks,
            consecutiveFails=0,cooldownUntilMs=0,updated=now)
    }
    private fun key(vpnOn: Boolean, source: String): String =
        "$transport:${if (vpnOn) "vpn" else "direct"}:${source.trim().lowercase()}"

    private fun ensureLoadedLocked(ctx: Context?) {
        if (loaded || ctx == null) return
        loaded = true
        runCatching {
            val prefs = ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            // Одноразовый сброс отравленной статистики builds 260–267 (отмены быстрого протапа банили все РФ-источники).
            val cleared268 = !prefs.getBoolean(KEY_PROBE_FIX_268, false)
            if (cleared268) {
                prefs.edit()
                    .remove(KEY_STATS)
                    .remove(KEY_ARTIST_FAILS)
                    .putBoolean(KEY_PROBE_FIX_268, true)
                    .apply()
            }
            val raw = if (cleared268) null else prefs.getString(KEY_STATS, null)
            val rawArtist = if (cleared268) null else prefs.getString(KEY_ARTIST_FAILS, null)
            if (rawArtist != null) {
                val aroot = JSONObject(rawArtist)
                val akeys = aroot.keys()
                while (akeys.hasNext()) {
                    val k = akeys.next()
                    val o = aroot.optJSONObject(k) ?: continue
                    artistFails[k] = o.optInt("n", 0).coerceAtLeast(0) to o.optLong("until", 0L)
                }
            }
            val rawQ = prefs.getString(KEY_ARTIST_QUALITY, null)
            if (rawQ != null) {
                val qroot = JSONObject(rawQ); val qkeys = qroot.keys()
                while (qkeys.hasNext()) { val k = qkeys.next(); val o = qroot.optJSONObject(k) ?: continue
                    artistQuality[k] = o.optInt("kbps", 0) to o.optInt("n", 0) }
            }
            if (raw == null) return@runCatching
            val root = JSONObject(raw)
            val keys = root.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val o = root.optJSONObject(k) ?: continue
                stats[k] = SourceHealth(
                    okCount = o.optInt("ok", 0).coerceAtLeast(0),
                    failCount = o.optInt("fail", 0).coerceAtLeast(0),
                    consecutiveFails = o.optInt("cf", 0).coerceAtLeast(0),
                    avgMs = o.optLong("avg", 0L).coerceAtLeast(0L),
                    updated = o.optLong("at"),
                    cooldownUntilMs = o.optLong("cd", 0L).coerceAtLeast(0L),
                )
            }
        }
    }

    private fun persistLocked(ctx: Context?) {
        if (ctx == null) return
        runCatching {
            val root = JSONObject()
            for ((k, h) in stats) {
                val o = JSONObject()
                o.put("ok", h.okCount)
                o.put("fail", h.failCount)
                o.put("cf", h.consecutiveFails)
                o.put("avg", h.avgMs)
                o.put("at",h.updated)
                o.put("cd", h.cooldownUntilMs)
                root.put(k, o)
            }
            ctx.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_STATS, root.toString())
                .putString(KEY_ARTIST_QUALITY, JSONObject().also { qroot ->
                    for ((k, v) in artistQuality) qroot.put(k, JSONObject().put("kbps", v.first).put("n", v.second))
                }.toString())
                .putString(KEY_ARTIST_FAILS, JSONObject().also { aroot ->
                    for ((k, v) in artistFails) aroot.put(k, JSONObject().put("n", v.first).put("until", v.second))
                }.toString())
                .apply()
        }
    }

    /** Ленивая инициализация кэша из SharedPreferences (безопасно вызывать многократно). */
    fun warmUp(ctx: Context?) {
        synchronized(lock) {
            ensureLoadedLocked(ctx)
        }
    }

    /** Фиксирует успешный ответ источника: сбрасывает серию ошибок, обновляет EWMA avgMs и снимает cooldown. */
    fun recordSuccess(ctx: Context?, vpnOn: Boolean, source: String, elapsedMs: Long) {
        if (source.isBlank()) return
        val clampedMs = elapsedMs.coerceIn(1L, 60_000L)
        synchronized(lock) {
            ensureLoadedLocked(ctx)
            val k = key(vpnOn, source)
            val prev = aged(stats[k] ?: SourceHealth(),System.currentTimeMillis())
            val nextAvg = if (prev.avgMs <= 0L) {
                clampedMs
            } else {
                (prev.avgMs * 0.7 + clampedMs * 0.3).toLong().coerceAtLeast(1L)
            }
            stats[k] = prev.copy(
                updated=System.currentTimeMillis(),
                okCount = prev.okCount + 1,
                consecutiveFails = 0,
                avgMs = nextAvg,
                cooldownUntilMs = 0L,
            )
            persistLocked(ctx)
        }
    }

    /**
     * Фиксирует ошибку источника: увеличивает consecutiveFails и при >= 2 подряд
     * ставит адаптивный cooldown (5 мин за 2 ошибки, 15 мин за 3+ ошибки).
     */
    fun recordFailure(
        ctx: Context?,
        vpnOn: Boolean,
        source: String,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        if (source.isBlank()) return
        synchronized(lock) {
            ensureLoadedLocked(ctx)
            val k = key(vpnOn, source)
            val prev = aged(stats[k] ?: SourceHealth(),nowMs)
            val fails = prev.consecutiveFails + 1
            val cooldownUntil = when {
                fails >= 3 -> nowMs + COOLDOWN_3_PLUS_FAILS_MS
                fails == 2 -> nowMs + COOLDOWN_2_FAILS_MS
                else -> prev.cooldownUntilMs
            }
            stats[k] = prev.copy(
                updated=nowMs,
                failCount = prev.failCount + 1,
                consecutiveFails = fails,
                cooldownUntilMs = cooldownUntil,
            )
            persistLocked(ctx)
        }
    }

    /** Сбрасывает все временные cooldown'ы источников и паузы по артистам (например, при серии сбоев подряд). */
    fun clearAllCooldowns(ctx: Context?) {
        synchronized(lock) {
            ensureLoadedLocked(ctx)
            val cleared = stats.mapValues { (_, h) ->
                if (h.cooldownUntilMs != 0L || h.consecutiveFails != 0) {
                    h.copy(consecutiveFails = 0, cooldownUntilMs = 0L)
                } else h
            }
            stats.clear()
            stats.putAll(cleared)
            artistFails.clear()
            persistLocked(ctx)
        }
    }

    /** Проверяет, находится ли источник в cooldown для текущего состояния VPN. */
    fun isCoolingDown(
        vpnOn: Boolean,
        source: String,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (source.isBlank()) return false
        synchronized(lock) {
            val h = stats[key(vpnOn, source)] ?: return false
            return h.cooldownUntilMs > nowMs
        }
    }

    /** Возвращает снимок статистики по источнику (если есть). */
    fun health(vpnOn: Boolean, source: String): SourceHealth? {
        if (source.isBlank()) return null
        synchronized(lock) {
            return stats[key(vpnOn, source)]
        }
    }

    private fun artistKey(artist: String, source: String): String =
        artist.trim().lowercase() + "|" + source.trim().lowercase()

    /** Источник для этого артиста в паузе после серии битых результатов? */
    fun isArtistBlocked(artist: String, source: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (artist.isBlank() || source.isBlank()) return false
        synchronized(lock) {
            val v = artistFails[artistKey(artist, source)] ?: return false
            return v.first >= ARTIST_FAIL_LIMIT && v.second > nowMs
        }
    }

    /** Битый/пустой результат источника по артисту. Три подряд — пауза на неделю. */
    fun recordArtistFailure(ctx: Context?, artist: String, source: String, nowMs: Long = System.currentTimeMillis()) {
        if (artist.isBlank() || source.isBlank()) return
        synchronized(lock) {
            ensureLoadedLocked(ctx)
            val k = artistKey(artist, source)
            val prev = artistFails[k]
            // Пауза истекла — серия начинается заново, а не висит вечно.
            val n = if (prev == null || (prev.first >= ARTIST_FAIL_LIMIT && prev.second <= nowMs)) 1 else prev.first + 1
            artistFails[k] = n to if (n >= ARTIST_FAIL_LIMIT) nowMs + ARTIST_BLOCK_MS else 0L
            if (artistFails.size > 500) artistFails.entries.removeIf { it.value.second in 1..nowMs }
            persistLocked(ctx)
        }
    }

    /** Источник дал играющий трек этого артиста — серия неудач сброшена. */
    fun recordArtistSuccess(ctx: Context?, artist: String, source: String) {
        if (artist.isBlank() || source.isBlank()) return
        synchronized(lock) {
            ensureLoadedLocked(ctx)
            if (artistFails.remove(artistKey(artist, source)) != null) persistLocked(ctx)
        }
    }

    /** Источник дал артисту качество kbps. Запоминаем стабильно хорошее. */
    fun recordArtistQuality(ctx: Context?, artist: String, source: String, kbps: Int) {
        if (artist.isBlank() || source.isBlank() || kbps <= 0) return
        synchronized(lock) {
            ensureLoadedLocked(ctx)
            val k = artistKey(artist, source); val prev = artistQuality[k] ?: (0 to 0)
            artistQuality[k] = maxOf(prev.first, kbps) to if (kbps >= 256) prev.second + 1 else prev.second
            if (artistQuality.size > 1000) artistQuality.entries.removeIf { it.value.second == 0 }
            persistLocked(ctx)
        }
    }

    /** Источник, который этому артисту стабильно (>=2 раз) давал >=256 без гонки остальных. */
    fun preferredSourceForArtist(artist: String): String? {
        if (artist.isBlank()) return null
        synchronized(lock) {
            return artistQuality.entries
                .filter { it.key.startsWith(artist.trim().lowercase() + "|") && it.value.first >= 256 && it.value.second >= 2 }
                .maxByOrNull { it.value.first * 10 + it.value.second }
                ?.key?.substringAfter('|')?.replaceFirstChar { it.uppercase() }
        }
    }

    /**
     * Сортирует источники для текущего состояния VPN:
     * сначала не в cooldown (по высокой доле успехов и малому `avgMs`),
     * затем источники в cooldown (или исключает их при `skipCoolingDown = true`).
     */
    fun orderSources(
        vpnOn: Boolean,
        sources: List<String>,
        nowMs: Long = System.currentTimeMillis(),
        skipCoolingDown: Boolean = false,
    ): List<String> {
        if (sources.size <= 1) {
            if (skipCoolingDown && sources.size == 1 && isCoolingDown(vpnOn, sources[0], nowMs)) {
                return emptyList()
            }
            return sources
        }
        val snapshot: Map<String, SourceHealth> = synchronized(lock) {
            stats.mapValues { aged(it.value,nowMs) }
        }
        val active = ArrayList<IndexedValue<String>>(sources.size)
        val cooling = ArrayList<IndexedValue<String>>()
        for ((idx, src) in sources.withIndex()) {
            val h = snapshot[key(vpnOn, src)]
            if (h != null && h.cooldownUntilMs > nowMs) {
                cooling.add(IndexedValue(idx, src))
            } else {
                active.add(IndexedValue(idx, src))
            }
        }
        active.sortWith(compareByDescending<IndexedValue<String>> {
            scoreHealth(snapshot[key(vpnOn, it.value)])
        }.thenBy { it.index })

        if (skipCoolingDown) {
            return active.map { it.value }
        }
        cooling.sortWith(compareBy<IndexedValue<String>> {
            snapshot[key(vpnOn, it.value)]?.cooldownUntilMs ?: Long.MAX_VALUE
        }.thenBy { it.index })
        return active.map { it.value } + cooling.map { it.value }
    }

    // Small tie-breaker, so that speed cannot outweigh a lossless recording.
    internal fun rankAdjustment(h:SourceHealth?):Int {
        if (h==null || h.totalCount<3) return 0
        return ((scoreHealth(h)-0.78)*20).toInt().coerceIn(-10,4)
    }

    private fun scoreHealth(h: SourceHealth?): Double {
        if (h == null || h.totalCount == 0) {
            // Нейтральный базовый рейтинг для ещё не опробованного источника.
            return 0.78
        }
        val rate = h.successRate
        val effectiveMs = if (h.avgMs > 0L) h.avgMs.coerceAtMost(10_000L) else 1_500L
        val speedScore = 1.0 - (effectiveMs.toDouble() / 10_000.0)
        val failPenalty = if (h.consecutiveFails > 0) 0.15 * h.consecutiveFails.coerceAtMost(3) else 0.0
        return (0.70 * rate + 0.30 * speedScore - failPenalty).coerceAtLeast(0.0)
    }

    internal fun resetForTests() {
        synchronized(lock) {
            stats.clear()
            artistFails.clear()
            artistQuality.clear()
            loaded = false
        }
    }
}

/**
 * Адаптивный маршрутизатор источников (UCB1): балансирует проверенную скорость/качество (kbps)
 * и осторожное исследование временно незадействованных площадок.
 */
internal object AdaptiveSourceRouter {
    fun ucbSourceScore(
        health: VpnSourceMemory.SourceHealth?,
        totalProbes: Int,
        avgKbps: Int,
        providerPriority: Int,
    ): Double {
        val pulls = health?.totalCount ?: 0
        val rate = health?.successRate ?: 0.78
        val latScore = if (health != null && health.avgMs > 0L) {
            1.0 - (health.avgMs.coerceAtMost(10_000L) / 10_000.0)
        } else {
            0.70
        }
        val kbpsScore = when {
            avgKbps >= 320 -> 1.0
            avgKbps >= 256 -> 0.85
            avgKbps >= 192 -> 0.65
            avgKbps >= 128 -> 0.45
            avgKbps > 0 -> 0.25
            else -> 0.55
        }
        val prioNorm = (providerPriority.coerceIn(-20, 60) + 20) / 80.0
        val exploration = 0.22 * kotlin.math.sqrt(kotlin.math.ln(totalProbes.coerceAtLeast(1) + 2.0) / (pulls + 1.0))
        return 0.38 * rate + 0.20 * latScore + 0.24 * kbpsScore + 0.18 * prioNorm + exploration
    }

    fun rankSources(
        vpnOn: Boolean,
        candidates: List<String>,
        artist: String,
        nowMs: Long = System.currentTimeMillis(),
    ): List<String> {
        if (candidates.size <= 1) return candidates
        val total = candidates.sumOf { VpnSourceMemory.health(vpnOn, it)?.totalCount ?: 0 }.coerceAtLeast(1)
        val preferred = VpnSourceMemory.preferredSourceForArtist(artist)
        return candidates.sortedByDescending { src ->
            val h = VpnSourceMemory.health(vpnOn, src)
            val coolingPenalty = if (h != null && h.cooldownUntilMs > nowMs) -1.5 else 0.0
            val artistBonus = if (preferred != null && preferred.equals(src, ignoreCase = true)) 0.25 else 0.0
            val avgKbps = if (preferred != null && preferred.equals(src, ignoreCase = true)) 320 else 0
            ucbSourceScore(h, total, avgKbps, 0) + coolingPenalty + artistBonus
        }
    }
}
