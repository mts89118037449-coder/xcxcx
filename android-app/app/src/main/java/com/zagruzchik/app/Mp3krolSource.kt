package com.zagruzchik.app

/**
 * Mp3krol.com (редирект с krolik.biz) — российский каталог без VPN:
 * отдаёт прямые полные потоки M4A/MP3 через sunproxy.net с HTTP 206 Range-перемоткой
 * (проверено вживую: audio/mp4, 10.9 МБ).
 */
object Mp3krolSource {
    private const val PRIMARY_BASE = "https://mp3krol.com"
    private val BASES = listOf("https://mp3krol.com", "https://krolik.biz")
    private val ITEM_RE = Regex(
        """<li[^>]*class="__adv_list_track"[\s\S]{0,2200}?data-url="([^"]+)"[\s\S]{0,900}?playlist-duration">([^<]+)</span>[\s\S]{0,600}?__adv_artist">([\s\S]*?)</span>[\s\S]{0,500}?__adv_name">([\s\S]*?)</span>""",
        RegexOption.IGNORE_CASE,
    )
    private val TAG_RE = Regex("""<[^>]+>""")

    class Found(val title: String, val artist: String, val durationSec: Int, val url: String, val cover: String?, val bitrate: Int = 0)

    fun search(query: String, limit: Int = 15): List<Found> {
        val q = query.replace('ё', 'е').replace('Ё', 'Е').trim()
        if (q.isEmpty()) return emptyList()
        for (base in BASES) {
            val got = runCatching {
                val html = Http.get(
                    "$base/search/?q=${Http.enc(q)}",
                    Http.DESKTOP_UA,
                    7500,
                    headers = mapOf("Referer" to "$base/"),
                )
                parseHtml(html, limit, PRIMARY_BASE)
            }.getOrNull()
            if (!got.isNullOrEmpty()) return got
        }
        return emptyList()
    }

    private fun clean(raw: String): String =
        unescapeHtml(TAG_RE.replace(raw, "")).replace(Regex("""\s+"""), " ").trim()

    internal fun parseHtml(html: String, limit: Int = 15, base: String = PRIMARY_BASE): List<Found> {
        val out = ArrayList<Found>()
        for (m in ITEM_RE.findAll(html)) {
            if (out.size >= limit) break
            val url = RuAudioFilter.absUrl(unescapeHtml(m.groupValues[1]), base) ?: continue
            val dur = RuAudioFilter.parseDuration(m.groupValues[2])
            val artist = clean(m.groupValues[3])
            var title = clean(m.groupValues[4])
            // Часто заголовок повторяет «Исполнитель - Название» — оставляем чистое название.
            if (" - " in title) {
                title = title.substringAfter(" - ").trim().ifEmpty { title }
            }
            if (title.isEmpty() || artist.isEmpty() || !RuAudioFilter.isFullTrack(url, dur)) continue
            out += Found(title, artist, dur, url, cover = null)
        }
        return out
    }
}
