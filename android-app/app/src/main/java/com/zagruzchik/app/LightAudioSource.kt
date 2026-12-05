package com.zagruzchik.app

/**
 * LightAudio (web.ligaudio.ru) — открытый MP3-каталог без входа и без Python:
 * один HTTP-запрос возвращает прямую ссылку на MP3/M4A на storage*.lightaudio.ru.
 */
object LightAudioSource {
    private const val BASE = "https://web.ligaudio.ru"
    private val TITLE_RE = Regex("""itemprop="name"[^>]*>([\s\S]*?)</span>""")
    private val ARTIST_RE = Regex("""itemprop="byArtist"[^>]*>([\s\S]*?)</span>""")
    private val DUR_RE = Regex("""<span[^>]*class="d"[^>]*>(\d+:\d+(?::\d+)?)</span>""")
    private val DOWN_RE = Regex("""<a[^>]*class="down"[^>]*href="([^"]+)"""")
    private val HREF_MP3_RE = Regex("""href="(//[^"]+\.mp3[^"]*)"""")
    private val TAG_RE = Regex("""<[^>]+>""")

    class Found(val title: String, val artist: String, val durationSec: Int, val url: String)

    fun search(query: String, limit: Int = 20): List<Found> {
        val norm = query.replace('ё', 'е').replace('Ё', 'Е').trim()
        if (norm.isEmpty()) return emptyList()
        val html = Http.get(
            "$BASE/mp3/${Http.encPath(norm)}",
            Http.DESKTOP_UA,
            4500,
            headers = mapOf("Referer" to "$BASE/", "Accept-Language" to "ru-RU,ru;q=0.9,en;q=0.8"),
        )
        return parseHtml(html, limit)
    }

    internal fun parseHtml(html: String, limit: Int = 20): List<Found> {
        val parts = html.split("class=\"item\"")
        if (parts.size <= 1) return emptyList()
        val out = ArrayList<Found>(minOf(limit, parts.size - 1))
        for (i in 1 until parts.size) {
            if (out.size >= limit) break
            val block = parts[i]
            val rawUrl = (DOWN_RE.find(block) ?: HREF_MP3_RE.find(block))?.groupValues?.get(1)?.trim().orEmpty()
            val url = when {
                rawUrl.startsWith("http") -> rawUrl
                rawUrl.startsWith("//") -> "https:$rawUrl"
                rawUrl.startsWith("/") -> "$BASE$rawUrl"
                else -> continue
            }
            val title = clean(TITLE_RE.find(block)?.groupValues?.get(1).orEmpty())
            val artist = clean(ARTIST_RE.find(block)?.groupValues?.get(1).orEmpty())
            if (title.isEmpty() || artist.isEmpty()) continue
            val dur = DUR_RE.find(block)?.groupValues?.get(1)
                ?.split(':')?.mapNotNull { it.toIntOrNull() }?.fold(0) { acc, x -> acc * 60 + x } ?: 0
            out += Found(title, artist, dur, url)
        }
        return out
    }

    private fun clean(raw: String): String =
        unescapeHtml(TAG_RE.replace(raw, "")).replace(Regex("""\s+"""), " ").trim()
}
