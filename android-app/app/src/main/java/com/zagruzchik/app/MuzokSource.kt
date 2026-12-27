package com.zagruzchik.app

/**
 * Muzok.net — быстрый российский каталог без VPN (~2.7 с):
 * отдаёт прямые полные аудиопотоки M4A/AAC/MP3 через cdn.muzok.net с HTTP 206 Range-перемоткой
 * (проверено вживую: 4.48 МБ ftyp M4A, обложка).
 */
object MuzokSource {
    private const val PRIMARY_BASE = "https://muzok.net"
    private val ITEM_RE = Regex(
        """data-src="([^"]+)"[\s\S]{0,200}?<span>([^<]+)</span>[\s\S]{0,400}?mp3source="([^"]+)"""",
        RegexOption.IGNORE_CASE,
    )

    class Found(val title: String, val artist: String, val durationSec: Int, val url: String, val cover: String?, val bitrate: Int = 0)

    fun search(query: String, limit: Int = 15): List<Found> {
        val q = query.replace('ё', 'е').replace('Ё', 'Е').trim()
        if (q.isEmpty()) return emptyList()
        val html = runCatching {
            Http.get("$PRIMARY_BASE/search/${Http.encPath(q)}", Http.DESKTOP_UA, 7000, headers = mapOf("Referer" to "$PRIMARY_BASE/"))
        }.getOrNull() ?: return emptyList()
        return parseHtml(html, limit, PRIMARY_BASE)
    }

    internal fun parseHtml(html: String, limit: Int = 15, base: String = PRIMARY_BASE): List<Found> {
        val out = ArrayList<Found>()
        for (m in ITEM_RE.findAll(html)) {
            if (out.size >= limit) break
            val cover = RuAudioFilter.absUrl(unescapeHtml(m.groupValues[1]), base)
            val fullName = unescapeHtml(m.groupValues[2]).trim()
            val rawMp3 = unescapeHtml(m.groupValues[3]).trim()
            // На части карточек Muzok сервер отдаёт битый base64-токен с обратным слэшем (HTTP 500/400) — пропускаем его сразу.
            if ('\\' in rawMp3) continue
            val url = RuAudioFilter.absUrl(rawMp3, base) ?: continue
            if (!RuAudioFilter.isFullTrack(url, 0)) continue
            val (artist, title) = if (" - " in fullName) {
                fullName.substringBefore(" - ").trim() to fullName.substringAfter(" - ").trim()
            } else "" to fullName
            if (title.isEmpty() || artist.isEmpty()) continue
            out += Found(title, artist, durationSec = 0, url = url, cover = cover)
        }
        return out
    }
}
