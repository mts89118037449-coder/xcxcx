package com.zagruzchik.app

/**
 * Muzrecord.com — российский каталог без VPN:
 * отдаёт прямые полные MP3 с HTTP 206 Range-перемоткой (проверено вживую: ID3 MP3, 2.9–10 МБ).
 */
object MuzrecordSource {
    private const val PRIMARY_BASE = "https://muzrecord.com"
    private val PLAY_RE = Regex("""data-url="(https?://[^"]+\.mp3)"""", RegexOption.IGNORE_CASE)
    private val ARTIST_RE = Regex("""data-artist="([^"]*)"""", RegexOption.IGNORE_CASE)
    private val TITLE_RE = Regex("""data-title="([^"]*)"""", RegexOption.IGNORE_CASE)
    private val DUR_RE = Regex("""(\d{1,2}:\d{2})""")

    class Found(val title: String, val artist: String, val durationSec: Int, val url: String, val cover: String?, val bitrate: Int = 0)

    fun search(query: String, limit: Int = 12): List<Found> {
        val q = query.replace('ё', 'е').replace('Ё', 'Е').trim()
        if (q.isEmpty()) return emptyList()
        val html = runCatching {
            Http.get(
                "$PRIMARY_BASE/?do=search&subaction=search&story=${Http.enc(q)}",
                Http.DESKTOP_UA,
                5000,
                headers = mapOf("Referer" to "$PRIMARY_BASE/"),
            )
        }.getOrNull() ?: return emptyList()
        return parseHtml(html, limit, PRIMARY_BASE)
    }

    internal fun parseHtml(html: String, limit: Int = 12, base: String = PRIMARY_BASE): List<Found> {
        val out = ArrayList<Found>()
        val seen = HashSet<String>()
        for (m in PLAY_RE.findAll(html)) {
            if (out.size >= limit) break
            val url = RuAudioFilter.absUrl(unescapeHtml(m.groupValues[1]), base) ?: continue
            if (!seen.add(url)) continue
            val start = maxOf(0, m.range.first - 200)
            val end = minOf(html.length, m.range.last + 600)
            val ctx = html.substring(start, end)
            val artist = unescapeHtml(ARTIST_RE.find(ctx)?.groupValues?.get(1).orEmpty()).trim()
            val title = unescapeHtml(TITLE_RE.find(ctx)?.groupValues?.get(1).orEmpty()).trim()
            val dur = DUR_RE.find(ctx)?.groupValues?.get(1)?.let { RuAudioFilter.parseDuration(it) } ?: 0
            if (title.isEmpty() || !RuAudioFilter.isFullTrack(url, dur)) continue
            out += Found(title, artist.ifEmpty { "Неизвестный исполнитель" }, dur, url, cover = null)
        }
        return out
    }
}
