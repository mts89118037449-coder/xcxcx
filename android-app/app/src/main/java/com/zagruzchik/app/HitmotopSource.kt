package com.zagruzchik.app

import org.json.JSONObject

/**
 * Hitmotop (ru.hitmos.site / eu.hitmotop.com) — открытый MP3-каталог без входа и без Python:
 * один быстрый HTTP-запрос сразу даёт прямую ссылку на MP3, длительность и обложку.
 */
object HitmotopSource {
    private const val PRIMARY_BASE = "https://ru.hitmos.site"
    private val BASES = listOf(PRIMARY_BASE, "https://eu.hitmotop.com")
    private val ITEM_RE = Regex("""data-musmeta='(\{[^']+\})'([\s\S]{0,1500}?)<div class="track__fulltime">([^<]+)</div>""")

    class Found(val title: String, val artist: String, val durationSec: Int, val url: String, val cover: String?)

    fun search(query: String, limit: Int = 15): List<Found> {
        val norm = query.replace('ё', 'е').replace('Ё', 'Е').trim()
        val first = fetch(norm, limit)
        if (first.isNotEmpty()) return first
        val simple = norm
            .replace(Regex("""\s*[(\[].*?[)\]]"""), "")
            .replace(Regex("""\s+(feat|ft)\.?\s.*$""", RegexOption.IGNORE_CASE), "")
            .trim()
        if (simple.isNotEmpty() && !simple.equals(norm, ignoreCase = true)) {
            return fetch(simple, limit)
        }
        return emptyList()
    }

    private fun fetch(query: String, limit: Int): List<Found> {
        for (base in BASES) {
            val html = runCatching {
                Http.get("$base/search?q=${Http.enc(query)}", Http.DESKTOP_UA, 5500, headers = mapOf("Referer" to "$base/"))
            }.getOrNull() ?: continue
            val parsed = parseHtml(html, limit, base)
            if (parsed.isNotEmpty()) return parsed
        }
        return emptyList()
    }

    internal fun parseHtml(html: String, limit: Int = 15, base: String = PRIMARY_BASE): List<Found> {
        val cleanBase = base.trimEnd('/')
        return ITEM_RE.findAll(html).mapNotNull { m ->
            val o = runCatching { JSONObject(m.groupValues[1]) }.getOrNull() ?: return@mapNotNull null
            val rawUrl = o.optString("url").trim()
            val url = when {
                rawUrl.startsWith("http") -> rawUrl
                rawUrl.startsWith("//") -> "https:$rawUrl"
                rawUrl.startsWith("/") -> "$cleanBase$rawUrl"
                else -> return@mapNotNull null
            }
            val title = o.optString("title").trim()
            val artist = o.optString("artist").trim()
            if (title.isEmpty() || artist.isEmpty()) return@mapNotNull null
            val dur = m.groupValues[3].trim().split(':').mapNotNull { it.toIntOrNull() }.fold(0) { acc, x -> acc * 60 + x }
            val rawCover = o.optString("img").trim()
            val cover = when {
                rawCover.startsWith("http") -> rawCover
                rawCover.startsWith("//") -> "https:$rawCover"
                rawCover.startsWith("/") -> "$cleanBase$rawCover"
                else -> null
            }
            Found(title, artist, dur, url, cover)
        }.take(limit).toList()
    }
}
