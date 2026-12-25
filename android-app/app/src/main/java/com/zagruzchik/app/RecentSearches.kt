package com.zagruzchik.app

import android.content.Context

/**
 * Недавние запросы поиска. build 258: раньше история загрязнялась
 * префиксами при наборе («met», «meta», «metal»…), старые записи жили
 * вечно, а «Кино!» и «кино» считались разными. Теперь: схлопывание
 * префиксов, дедуп по нормализованной форме, TTL 30 дней.
 */
object RecentSearches {
    private const val KEY = "recentSearches"
    private const val MAX = 6
    private const val SEP = "\n"
    private const val TTL_MS = 30L * 24 * 3600 * 1000

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("app", Context.MODE_PRIVATE)

    fun all(ctx: Context): List<String> {
        val now = System.currentTimeMillis()
        return prefs(ctx).getString(KEY, "").orEmpty().split(SEP)
            .mapNotNull { line ->
                val parts = line.split('\t', limit = 2)
                // Старый формат без метки времени считаем свежим один раз.
                val ts = parts.getOrNull(0)?.toLongOrNull()
                val q = if (ts != null) parts.getOrNull(1).orEmpty() else line
                if (q.isBlank() || (ts != null && now - ts > TTL_MS)) null else q.trim()
            }.filter { it.isNotEmpty() }
    }

    fun remember(ctx: Context, query: String) {
        val next = merge(all(ctx), query)
        val now = System.currentTimeMillis()
        prefs(ctx).edit().putString(KEY, next.joinToString(SEP) { "$now\t$it" }).apply()
    }

    fun clear(ctx: Context) { prefs(ctx).edit().remove(KEY).apply() }

    /** Чистая логика для тестов: префиксы схлопнуты, дубли по norm убраны. */
    internal fun merge(old: List<String>, query: String): List<String> {
        val q = query.trim()
        if (q.length < 2) return old
        val nq = Match.norm(q)
        val kept = old.filter { o ->
            val no = Match.norm(o)
            no != nq && !nq.startsWith(no) && !no.startsWith(nq)
        }
        // Если в истории уже есть более длинный вариант этого запроса — не плодим короткий.
        val longer = old.firstOrNull { Match.norm(it).startsWith(nq) && Match.norm(it) != nq }
        return (listOf(longer ?: q) + kept).take(MAX)
    }
}
