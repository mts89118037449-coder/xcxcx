package com.zagruzchik.app

/**
 * Hitplayer (box.hitplayer.ru / hotplayer.ru) — открытый РФ HLS-каталог без входа и без VPN.
 * Проверено вживую: HTTP 200 поиск (~2.7–3.6 с, 40 треков), hotplayer.ru редиректит на box.hitplayer.ru;
 * потоки `data-audio` — полные HLS-плейлисты `.m3u8` на d*.hotplayer.ru (45 сегментов, 226.9 с, совпадение с 3:47).
 */
object HitplayerSource {
    internal const val PRIMARY_BASE = "https://box.hitplayer.ru"
    private val DIRECT_BASES = listOf(PRIMARY_BASE, "https://hotplayer.ru")
    private val ITEM_RE = Regex("""<li[^>]*class="[^"]*\btrack\b[^"]*"[^>]*data-audio="([^"]+)"[^>]*>""", RegexOption.IGNORE_CASE)
    private val TITLE_RE = Regex("""<a[^>]*class="track__title"[^>]*>([\s\S]*?)</a>""", RegexOption.IGNORE_CASE)
    private val ARTIST_RE = Regex("""<a[^>]*class="track__artist"[^>]*>([\s\S]*?)</a>""", RegexOption.IGNORE_CASE)
    private val DUR_RE = Regex("""<span[^>]*class="track__duration"[^>]*>(\d{1,2}:\d{2}(?::\d{2})?)</span>""", RegexOption.IGNORE_CASE)
    private val IMG_RE = Regex("""<img[^>]*src="([^"]+)"""", RegexOption.IGNORE_CASE)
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
                    "$base/?s=${Http.enc(norm)}",
                    Http.DESKTOP_UA,
                    5500,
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
        val matches = ITEM_RE.findAll(html).toList()
        if (matches.isEmpty()) return emptyList()
        val out = ArrayList<Found>(minOf(limit, matches.size))
        val seen = HashSet<String>()
        for (i in matches.indices) {
            if (out.size >= limit) break
            val m = matches[i]
            val rawUrl = unescapeHtml(m.groupValues[1].trim())
            val url = resolveUrl(rawUrl, cleanBase) ?: continue
            if (PREVIEW_URL_RE.containsMatchIn(url) || !seen.add(url)) continue

            val nextStart = matches.getOrNull(i + 1)?.range?.first ?: html.length
            val block = html.substring(m.range.last, minOf(nextStart, m.range.last + 2200))

            val title = cleanText(TITLE_RE.find(block)?.groupValues?.get(1).orEmpty())
            val artist = cleanText(ARTIST_RE.find(block)?.groupValues?.get(1).orEmpty())
            if (title.isEmpty() || artist.isEmpty()) continue

            val dur = DUR_RE.find(block)?.groupValues?.get(1)?.let(::parseDuration) ?: 0
            // Превью (< 45 с при известной длительности) полностью исключаем.
            if (dur in 1..44) continue

            val rawCover = unescapeHtml(IMG_RE.find(block)?.groupValues?.get(1)?.trim().orEmpty())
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

    private fun parseDuration(text: String): Int =
        text.trim().split(':').mapNotNull { it.toIntOrNull() }.fold(0) { acc, x -> acc * 60 + x }

    private fun cleanText(raw: String): String =
        unescapeHtml(TAG_RE.replace(raw, " ")).replace(Regex("""\s+"""), " ").trim()
}
