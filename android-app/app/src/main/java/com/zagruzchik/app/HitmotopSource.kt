package com.zagruzchik.app

import org.json.JSONObject

/**
 * Hitmotop (ru.hitmos.site / eu.hitmotop.com) — открытый MP3-каталог без входа и без Python:
 * один быстрый HTTP-запрос сразу даёт прямую ссылку на MP3, длительность и обложку.
 */
object HitmotopSource {
    private const val PRIMARY_BASE = "https://ru.hitmos.site"
    private val VPN_BASES = listOf("https://rus.hitmotop.com", "https://eu.hitmotop.com", PRIMARY_BASE)
    private val DIRECT_BASES = listOf(PRIMARY_BASE, "https://rus.hitmotop.com", "https://eu.hitmotop.com")
    private val ITEM_RE = Regex("""data-musmeta='(\{[^']+\})'([\s\S]{0,1500}?)<div class="track__fulltime">([^<]+)</div>""")

    class Found(val title: String, val artist: String, val durationSec: Int, val url: String, val cover: String?)

    internal fun orderedBases(vpnOn: Boolean): List<String> = if (vpnOn) VPN_BASES else DIRECT_BASES

    fun bases(): List<String> = orderedBases(runCatching { Net.vpnOn(App.instance) }.getOrDefault(false))

    fun search(query: String, limit: Int = 15): List<Found> {
        for (base in bases()) {
            val found = searchByBase(query, base, limit)
            if (found.isNotEmpty()) return found
        }
        return emptyList()
    }

    fun searchByBase(query: String, base: String, limit: Int = 15): List<Found> {
        val norm = query.replace('ё', 'е').replace('Ё', 'Е').trim()
        val first = fetch(norm, limit, base)
        if (first.isNotEmpty()) return first
        val simple = norm
            .replace(Regex("""\s*[(\[].*?[)\]]"""), "")
            .replace(Regex("""\s+(feat|ft)\.?\s.*$""", RegexOption.IGNORE_CASE), "")
            .trim()
        if (simple.isNotEmpty() && !simple.equals(norm, ignoreCase = true)) {
            return fetch(simple, limit, base)
        }
        return emptyList()
    }

    private fun fetch(query: String, limit: Int, base: String): List<Found> {
        val html = runCatching {
            Http.get("$base/search?q=${Http.enc(query)}", Http.DESKTOP_UA, 3500, headers = mapOf("Referer" to "$base/"))
        }.getOrNull() ?: return emptyList()
        return parseHtml(html, limit, base)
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
