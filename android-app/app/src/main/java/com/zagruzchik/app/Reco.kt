package com.zagruzchik.app

/**
 * Баланс рекомендаций: одна песня не должна захватывать всю очередь.
 * Здесь только простая арифметика квот и разнообразия, без сети и интерфейса:
 * профиль истории и любимые важнее сессии, а последний трек — лишь часть микса.
 */
object Reco {
    /** Ключ артиста для потолков и кулдауна (главный артист, без feat.). */
    fun artistKey(t: Track): String = Match.norm(Library.mainArtist(t.artist))

    /**
     * Смешать списки кандидатов по квотам: [lists] — пары «список → сколько максимум взять из него».
     * Порядок внутри списка сохраняется, списки чередуются по кругу, дубли и сверх потолка
     * одного артиста ([maxPerArtist]) отбрасываются. Так последний трек получает только свою квоту,
     * а не всю очередь, даже если его радио ответило первым и самым полным списком.
     */
    fun blend(lists: List<Pair<List<Track>, Int>>, limit: Int, maxPerArtist: Int = 2): List<Track> {
        if (limit <= 0) return emptyList()
        val queues = lists.map { (list, quota) -> ArrayDeque(list.take(quota.coerceAtLeast(0))) }
        val out = ArrayList<Track>(limit)
        val seen = HashSet<String>()
        val perArtist = HashMap<String, Int>()
        var progressed = true
        while (out.size < limit && progressed) {
            progressed = false
            for (q in queues) {
                if (out.size >= limit) break
                // Пропускаем дубли и артистов сверх потолка, но не теряем остальные кандидаты списка.
                while (q.isNotEmpty()) {
                    val t = q.removeFirst()
                    progressed = true
                    val ak = artistKey(t)
                    if (!seen.add(Library.key(t))) continue
                    if (ak.isNotEmpty() && (perArtist[ak] ?: 0) >= maxPerArtist) continue
                    if (ak.isNotEmpty()) perArtist[ak] = (perArtist[ak] ?: 0) + 1
                    out += t
                    break
                }
            }
        }
        return out
    }

    /**
     * Потолок одного артиста + кулдаун: тот же артист не чаще, чем через [minGap] треков.
     * Порядок в целом сохраняется (это уже ранжированный список), просто повторные артисты
     * сдвигаются позже, а сверх [maxPerArtist] — в самый конец, а не выбрасываются совсем:
     * если кандидатов мало, очередь не должна обрываться.
     */
    fun spacedCap(tracks: List<Track>, maxPerArtist: Int = 3, minGap: Int = 3): List<Track> {
        if (tracks.size <= 1) return tracks
        val counts = HashMap<String, Int>()
        val main = ArrayList<Track>()
        val overflow = ArrayList<Track>()
        for (t in tracks) {
            val ak = artistKey(t)
            val n = if (ak.isEmpty()) 0 else (counts[ak] ?: 0)
            if (ak.isNotEmpty()) counts[ak] = n + 1
            if (n >= maxPerArtist) overflow += t else main += t
        }
        return AuraDay.sequenceWithSpacing(main, minGap = minGap) + overflow
    }

    /** Вес события по давности внутри сессии: последнее — 1, каждое следующее слабее, но не в ноль. */
    fun sessionWeight(positionFromLatest: Int): Double {
        var w = 1.0
        repeat(positionFromLatest.coerceAtLeast(0)) { w *= 0.82 }
        return w
    }
}
