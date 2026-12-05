package com.zagruzchik.app

import org.json.JSONObject

/**
 * JioSaavn (через открытый JSON-эндпоинт saavn.sumit.co) — без ключа и без Python:
 * быстрый поиск зарубежных треков с прямой ссылкой на 320 kbps AAC (MP4).
 */
object JioSaavnSource {
    private const val BASE = "https://saavn.sumit.co"

    class Found(val title: String, val artist: String, val durationSec: Int, val url: String, val cover: String?, val bitrate: Int)

    fun search(query: String, limit: Int = 8): List<Found> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val raw = Http.get(
            "$BASE/api/search/songs?query=${Http.enc(q)}&limit=$limit",
            Http.DESKTOP_UA,
            4000,
        )
        return parseJson(raw, limit)
    }

    internal fun parseJson(raw: String, limit: Int = 8): List<Found> {
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyList()
        val arr = root.optJSONObject("data")?.optJSONArray("results") ?: return emptyList()
        val out = ArrayList<Found>(minOf(limit, arr.length()))
        for (i in 0 until arr.length()) {
            if (out.size >= limit) break
            val o = arr.optJSONObject(i) ?: continue
            val title = unescapeHtml(o.optString("name").trim())
            if (title.isEmpty()) continue
            val primary = o.optJSONObject("artists")?.optJSONArray("primary")
            val artist = if (primary != null && primary.length() > 0) {
                (0 until primary.length()).mapNotNull { idx ->
                    primary.optJSONObject(idx)?.optString("name")?.trim()?.takeIf { it.isNotEmpty() }
                }.joinToString(", ").let(::unescapeHtml)
            } else {
                unescapeHtml(o.optString("primaryArtists").trim())
            }
            if (artist.isEmpty()) continue
            val dls = o.optJSONArray("downloadUrl") ?: continue
            var bestUrl: String? = null
            var bestKbps = -1
            for (j in 0 until dls.length()) {
                val item = dls.optJSONObject(j) ?: continue
                val u = item.optString("url").trim().takeIf { it.startsWith("http") } ?: continue
                val kbps = Regex("""(\d+)""").find(item.optString("quality"))?.groupValues?.get(1)?.toIntOrNull() ?: 0
                if (kbps >= bestKbps) {
                    bestKbps = kbps
                    bestUrl = u
                }
            }
            val url = bestUrl ?: continue
            val dur = o.optInt("duration", 0).takeIf { it > 0 } ?: o.optString("duration").toIntOrNull() ?: 0
            val imgs = o.optJSONArray("image")
            val cover = if (imgs != null && imgs.length() > 0) {
                imgs.optJSONObject(imgs.length() - 1)?.optString("url")?.takeIf { it.startsWith("http") }
            } else null
            out += Found(title, artist, dur, url, cover, bestKbps.coerceAtLeast(0))
        }
        return out
    }
}
