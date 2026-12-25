package com.zagruzchik.app

/**
 * Mp3uk.net — быстрый российский каталог без VPN (~1.1–1.6 с):
 * прямые полные MP3-файлы с HTTP 206 Range-перемоткой (проверено вживую: 8.6 МБ ID3 MP3).
 */
object Mp3ukSource {
    private const val PRIMARY_BASE = "https://mp3uk.net"
    private val BASES = listOf("https://mp3uk.net", "https://www.mp3uk.net")
    private val ITEM_RE = Regex(
        """data-track="([^"]+)"[^>]*data-title="([^"]*)"[^>]*data-artist="([^"]*)"(?:[^>]*data-img="([^"]*)")?([\s\S]{0,1200}?)<div\s+class="track-time">([^<]+)</div>""",
        RegexOption.IGNORE_CASE,
    )

    class Found(val title: String, val artist: String, val durationSec: Int, val url: String, val cover: String?, val bitrate: Int = 0)

    fun search(query: String, limit: Int = 15): List<Found> {
        val q = query.replace('ё', 'е').replace('Ё', 'Е').trim()
        if (q.isEmpty()) return emptyList()
        for (base in BASES) {
            val got = runCatching {
                val html = Http.get(
                    "$base/index.php?do=search&subaction=search&story=${Http.enc(q)}",
                    Http.DESKTOP_UA,
                    4000,
                    headers = mapOf("Referer" to "$base/"),
                )
                parseHtml(html, limit, base)
            }.getOrNull()
            if (!got.isNullOrEmpty()) return got
        }
        return emptyList()
    }

    internal fun parseHtml(html: String, limit: Int = 15, base: String = PRIMARY_BASE): List<Found> {
        val out = ArrayList<Found>()
        for (m in ITEM_RE.findAll(html)) {
            if (out.size >= limit) break
            val url = RuAudioFilter.absUrl(unescapeHtml(m.groupValues[1]), base) ?: continue
            val title = unescapeHtml(m.groupValues[2]).trim()
            val artist = unescapeHtml(m.groupValues[3]).trim()
            val dur = RuAudioFilter.parseDuration(m.groupValues[6])
            if (title.isEmpty() || artist.isEmpty() || !RuAudioFilter.isFullTrack(url, dur)) continue
            val rawCover = m.groupValues[4].trim()
            val cover = if (rawCover.isNotEmpty() && !rawCover.contains("no_image")) RuAudioFilter.absUrl(rawCover, base) else null
            out += Found(title, artist, dur, url, cover)
        }
        return out
    }
}
