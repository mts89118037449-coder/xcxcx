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

    internal const val COOLDOWN_2_FAILS_MS = 90_000L
    internal const val COOLDOWN_3_PLUS_FAILS_MS = 3L * 60_000L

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
            val raw = ctx.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_STATS, null) ?: return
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
            loaded = false
        }
    }
}
