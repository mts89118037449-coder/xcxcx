package com.zagruzchik.app

/**
 * Muzsky.net — открытый РФ MP3-каталог без входа и без VPN.
 * Проверено вживую: HTTP 200 поиск (~1.6–3.0 с, до 40 треков), прямые ссылки dl.muzsky.net/?h=...
 * отдают HTTP 206 audio/mpeg (редирект на st.muzstorage.org, 6.50 МБ, настоящий MPEG1 L3 192 kbps).
 */
object MuzskySource {
    internal const val PRIMARY_BASE = "https://muzsky.net"
    private val DATA_ID_RE = Regex("""data-id="([^"]+)"""")
    private val NAME_RE = Regex("""<span[^>]*class="nl-name"[^>]*>([\s\S]*?)</span>""", RegexOption.IGNORE_CASE)
    private val ARTIST_RE = Regex("""<span[^>]*class="nl-artist"[^>]*>([\s\S]*?)</span>""", RegexOption.IGNORE_CASE)
    private val COVER_RE = Regex("""<img[^>]*class="nl-cover"[^>]*src="([^"]+)"""", RegexOption.IGNORE_CASE)
    private val DUR_ATTR_RE = Regex("""duration-minute="([^"]*)"""")
    private val DUR_TEXT_RE = Regex("""<span[^>]*class="nl-dur"[^>]*>([^<]+)</span>""", RegexOption.IGNORE_CASE)
    private val TAG_RE = Regex("""<[^>]+>""")
    private val PREVIEW_URL_RE = Regex("""(?:preview|/sample|_sample|-sample|[/_-](?:30s|30sec|clip|excerpt)(?:[._/?&#-]|$))""", RegexOption.IGNORE_CASE)

    class Found(
        val title: String,
        val artist: String,
        val durationSec: Int,
        val url: String,
        val cover: String?,
        val bitrate: Int = 0,
    )

    fun search(query: String, limit: Int = 15): List<Found> {
        val norm = query.replace('ё', 'е').replace('Ё', 'Е').trim()
        if (norm.isEmpty()) return emptyList()
        val html = Http.get(
            "$PRIMARY_BASE/search/${Http.encPath(norm)}",
            Http.DESKTOP_UA,
            7500,
            headers = mapOf("Referer" to "$PRIMARY_BASE/", "Accept-Language" to "ru-RU,ru;q=0.9,en;q=0.8"),
        )
        return parseHtml(html, limit, PRIMARY_BASE)
    }

    internal fun parseHtml(html: String, limit: Int = 15, base: String = PRIMARY_BASE): List<Found> {
        val cleanBase = base.trimEnd('/')
        val parts = html.split("<div class=\"nl-row\"")
        if (parts.size <= 1) return emptyList()
        val out = ArrayList<Found>(minOf(limit, parts.size - 1))
        val seen = HashSet<String>()
        for (i in 1 until parts.size) {
            if (out.size >= limit) break
            val block = parts[i].take(2500)
            val rawUrl = unescapeHtml(DATA_ID_RE.find(block)?.groupValues?.get(1)?.trim().orEmpty())
            val url = resolveUrl(rawUrl, cleanBase) ?: continue
            if (PREVIEW_URL_RE.containsMatchIn(url) || !seen.add(url)) continue

            val title = cleanText(NAME_RE.find(block)?.groupValues?.get(1).orEmpty())
            val artist = cleanText(ARTIST_RE.find(block)?.groupValues?.get(1).orEmpty())
            if (title.isEmpty() || artist.isEmpty()) continue

            val durStr = DUR_TEXT_RE.find(block)?.groupValues?.get(1)?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: DUR_ATTR_RE.find(block)?.groupValues?.get(1)?.trim().orEmpty()
            val dur = parseDuration(durStr)
            if (dur in 1..44) continue

            val rawCover = unescapeHtml(COVER_RE.find(block)?.groupValues?.get(1)?.trim().orEmpty())
            val cover = resolveUrl(rawCover, cleanBase)
            out += Found(title, artist, dur, url, cover, bitrate = 0)
        }
        return out
    }

    private fun resolveUrl(raw: String, base: String): String? = when {
        raw.isEmpty() -> null
        raw.startsWith("https://") || raw.startsWith("http://") -> raw
        raw.startsWith("//") -> "https:$raw"
        raw.startsWith("/") -> "$base$raw"
        else -> null
    }

    private fun parseDuration(text: String): Int {
        val clean = text.trim()
        if (clean.isEmpty()) return 0
        if (':' in clean) {
            return clean.split(':').mapNotNull { it.toIntOrNull() }.fold(0) { acc, x -> acc * 60 + x }
        }
        return clean.toIntOrNull()?.coerceAtLeast(0) ?: 0
    }

    private fun cleanText(raw: String): String =
        unescapeHtml(TAG_RE.replace(raw, " ")).replace(Regex("""\s+"""), " ").trim()
}
