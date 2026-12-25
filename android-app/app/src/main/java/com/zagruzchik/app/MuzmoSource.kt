package com.zagruzchik.app

/**
 * Rux.muzmo.cc — открытый РФ MP3-каталог без входа и без VPN.
 * Проверено вживую: HTTP 200 поиск (~2.7–3.6 с), прямые MP3 на nc*.mzmdl.com (HTTP 206):
 * `/get/music/` — 320 kbps (5.72 МБ), `/get/cuts/` — полный трек 128 kbps (3.74 МБ, ставим после /get/music/).
 */
object MuzmoSource {
    internal const val PRIMARY_BASE = "https://rux.muzmo.cc"
    private val DIRECT_BASES = listOf(PRIMARY_BASE)
    private val PLAY_RE = Regex("""<td[^>]*class="[^"]*play[^"]*"[^>]*data-file="([^"]+)"[^>]*>""", RegexOption.IGNORE_CASE)
    private val DATA_TITLE_RE = Regex("""data-title="([^"]*)"""")
    private val BOLD_ARTIST_RE = Regex("""<a[^>]*class="block"[^>]*>([\s\S]*?)</a>""", RegexOption.IGNORE_CASE)
    private val B_TAG_RE = Regex("""<b>([\s\S]*?)</b>""", RegexOption.IGNORE_CASE)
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

    @Volatile private var liveBase: String? = null

    fun bases(): List<String> {
        val cached = liveBase
        return if (cached != null && cached in DIRECT_BASES) listOf(cached) + (DIRECT_BASES - cached) else DIRECT_BASES
    }

    fun search(query: String, limit: Int = 15): List<Found> {
        val norm = query.replace('ё', 'е').replace('Ё', 'Е').trim()
        if (norm.isEmpty()) return emptyList()
        for (base in bases()) {
            val got = runCatching {
                val html = Http.get(
                    "$base/search?q=${Http.enc(norm)}",
                    Http.DESKTOP_UA,
                    5000,
                    headers = mapOf("Referer" to "$base/", "Accept-Language" to "ru-RU,ru;q=0.9,en;q=0.8"),
                )
                parseHtml(html, limit, base)
            }
            val list = got.getOrNull()
            if (!list.isNullOrEmpty()) {
                liveBase = base
                return list
            }
        }
        return emptyList()
    }

    internal fun parseHtml(html: String, limit: Int = 15, base: String = PRIMARY_BASE): List<Found> {
        val cleanBase = base.trimEnd('/')
        val matches = PLAY_RE.findAll(html).toList()
        if (matches.isEmpty()) return emptyList()
        val parsed = ArrayList<Found>(matches.size)
        val seen = HashSet<String>()
        for (i in matches.indices) {
            val m = matches[i]
            val rawUrl = unescapeHtml(m.groupValues[1].trim())
            val url = resolveUrl(rawUrl, cleanBase) ?: continue
            if (PREVIEW_URL_RE.containsMatchIn(url) || !seen.add(url)) continue

            val nextStart = matches.getOrNull(i + 1)?.range?.first ?: html.length
            val block = html.substring(m.range.first, minOf(nextStart, m.range.last + 1200))

            var artist = ""
            var title = ""
            val anchor = BOLD_ARTIST_RE.find(block)?.groupValues?.get(1).orEmpty()
            if (anchor.isNotEmpty()) {
                artist = cleanText(B_TAG_RE.find(anchor)?.groupValues?.get(1).orEmpty())
                val rest = anchor.replace(B_TAG_RE, "")
                title = cleanText(rest)
            }
            if (title.isEmpty() || artist.isEmpty()) {
                val dt = unescapeHtml(DATA_TITLE_RE.find(m.value)?.groupValues?.get(1).orEmpty()).trim()
                val sep = dt.indexOf(" - ")
                if (sep > 0) {
                    if (artist.isEmpty()) artist = dt.substring(0, sep).trim()
                    if (title.isEmpty()) title = dt.substring(sep + 3).trim()
                }
            }
            if (title.isEmpty() || artist.isEmpty()) continue

            // На rux.muzmo.cc пути /get/music/ обычно 320 kbps, /get/cuts/ — 128 kbps (но это полные треки).
            val estBitrate = if ("/get/cuts/" in rawUrl) 128 else 0
            parsed += Found(title, artist, durationSec = 0, url = url, cover = null, bitrate = estBitrate)
        }
        // Сортируем так, чтобы полные оригиналы /get/music/ шли раньше /get/cuts/.
        return parsed.sortedBy { if ("/get/cuts/" in it.url) 1 else 0 }.take(limit)
    }

    private fun resolveUrl(raw: String, base: String): String? = when {
        raw.isEmpty() -> null
        raw.startsWith("https://") || raw.startsWith("http://") -> raw
        raw.startsWith("//") -> "https:$raw"
        raw.startsWith("/") -> "$base$raw"
        else -> null
    }

    private fun cleanText(raw: String): String =
        unescapeHtml(TAG_RE.replace(raw, " ")).replace(Regex("""\s+"""), " ").trim()
}
