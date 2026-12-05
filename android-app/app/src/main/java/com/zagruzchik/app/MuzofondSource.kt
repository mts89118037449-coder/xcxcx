package com.zagruzchik.app

/**
 * Muzofond.fm — открытый MP3-каталог без входа и без Python:
 * один быстрый HTTP-запрос возвращает прямую ссылку на MP3 (часто 320 kbps), длительность и обложку.
 */
object MuzofondSource {
    private const val BASE = "https://muzofond.fm"
    private val DUR_RE = Regex("""data-duration="(\d+)"""")
    private val IMG_RE = Regex("""data-img="([^"]+)"""")
    private val PLAY_RE = Regex("""<li[^>]*class="play"[^>]*data-url="([^"]+)"""")
    private val ARTIST_RE = Regex("""<span[^>]*class="artist"[^>]*>([\s\S]*?)</span>""")
    private val TRACK_RE = Regex("""<span[^>]*class="track"[^>]*>([\s\S]*?)</span>""")
    private val TAG_RE = Regex("""<[^>]+>""")

    class Found(val title: String, val artist: String, val durationSec: Int, val url: String, val cover: String?)

    fun search(query: String, limit: Int = 15): List<Found> {
        val norm = query.replace('ё', 'е').replace('Ё', 'Е').trim()
        if (norm.isEmpty()) return emptyList()
        val html = Http.get(
            "$BASE/search/${Http.encPath(norm)}",
            Http.DESKTOP_UA,
            4500,
            headers = mapOf("Referer" to "$BASE/", "Accept-Language" to "ru-RU,ru;q=0.9,en;q=0.8"),
        )
        return parseHtml(html, limit)
    }

    internal fun parseHtml(html: String, limit: Int = 15): List<Found> {
        val parts = html.split("<li class=\"item\"")
        if (parts.size <= 1) return emptyList()
        val out = ArrayList<Found>(minOf(limit, parts.size - 1))
        for (i in 1 until parts.size) {
            if (out.size >= limit) break
            val block = parts[i]
            val rawUrl = PLAY_RE.find(block)?.groupValues?.get(1)?.trim().orEmpty()
            val url = when {
                rawUrl.startsWith("http") -> rawUrl
                rawUrl.startsWith("//") -> "https:$rawUrl"
                rawUrl.startsWith("/") -> "$BASE$rawUrl"
                else -> continue
            }
            val title = cleanText(TRACK_RE.find(block)?.groupValues?.get(1).orEmpty())
            val artist = cleanText(ARTIST_RE.find(block)?.groupValues?.get(1).orEmpty())
            if (title.isEmpty() || artist.isEmpty()) continue
            val dur = DUR_RE.find(block.take(260))?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val rawImg = IMG_RE.find(block.take(260))?.groupValues?.get(1)?.trim().orEmpty()
            val cover = when {
                rawImg.startsWith("http") -> rawImg
                rawImg.startsWith("//") -> "https:$rawImg"
                rawImg.startsWith("/") -> "$BASE$rawImg"
                else -> null
            }
            out += Found(title, artist, dur, url, cover)
        }
        return out
    }

    private fun cleanText(raw: String): String =
        unescapeHtml(TAG_RE.replace(raw, "")).replace(Regex("""\s+"""), " ").trim()
}

internal fun unescapeHtml(s: String): String {
    if ('&' !in s) return s
    return s
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&nbsp;", " ")
        .replace("&mdash;", "—")
        .replace("&ndash;", "–")
        .replace("&laquo;", "«")
        .replace("&raquo;", "»")
        .replace(Regex("""&#(\d+);""")) { m ->
            m.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: m.value
        }
}
