package com.zagruzchik.app

/**
 * Lmusic.kz — открытый СНГ/РФ MP3-каталог без входа и без VPN.
 * Проверено вживую: HTTP 200 поиск (~3.1–3.4 с), прямой поток `/api/stream/<id>` (HTTP 200, audio/mpeg, 11.05 МБ).
 * Внимание: сервер `/api/stream/` отдаёт HTTP 200 без поддержки Range — для перемотки нужен SeekableStreamDataSource.
 */
object LmusicSource {
    internal const val PRIMARY_BASE = "https://lmusic.kz"
    private val CARD_START_RE = Regex("""<div[^>]*class="[^"]*js-item-mp3[^"]*"[^>]*>""", RegexOption.IGNORE_CASE)
    private val SRC_RE = Regex("""data-src_url="([^"]+)"""")
    private val ARTIST_RE = Regex("""data-artist_name="([^"]*)"""")
    private val TITLE_RE = Regex("""data-song_name="([^"]*)"""")
    private val COVER_RE = Regex("""data-cover_url="([^"]*)"""")
    private val DUR_RE = Regex("""c-card-mp3__duration[^>]*>\s*(\d{1,2}:\d{2}(?::\d{2})?)\s*<""", RegexOption.IGNORE_CASE)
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
            "$PRIMARY_BASE/search?q=${Http.enc(norm)}",
            Http.DESKTOP_UA,
            8000,
            headers = mapOf("Referer" to "$PRIMARY_BASE/", "Accept-Language" to "ru-RU,ru;q=0.9,en;q=0.8"),
        )
        return parseHtml(html, limit, PRIMARY_BASE)
    }

    internal fun parseHtml(html: String, limit: Int = 15, base: String = PRIMARY_BASE): List<Found> {
        val cleanBase = base.trimEnd('/')
        val matches = CARD_START_RE.findAll(html).toList()
        if (matches.isEmpty()) return emptyList()
        val out = ArrayList<Found>(minOf(limit, matches.size))
        val seen = HashSet<String>()
        for (i in matches.indices) {
            if (out.size >= limit) break
            val m = matches[i]
            val tag = m.value
            val rawUrl = unescapeHtml(SRC_RE.find(tag)?.groupValues?.get(1)?.trim().orEmpty())
            val url = resolveUrl(rawUrl, cleanBase) ?: continue
            if (PREVIEW_URL_RE.containsMatchIn(url) || !seen.add(url)) continue

            val title = unescapeHtml(TITLE_RE.find(tag)?.groupValues?.get(1).orEmpty()).trim()
            val artist = unescapeHtml(ARTIST_RE.find(tag)?.groupValues?.get(1).orEmpty()).trim()
            if (title.isEmpty() || artist.isEmpty()) continue

            val nextStart = matches.getOrNull(i + 1)?.range?.first ?: html.length
            val block = html.substring(m.range.last, minOf(nextStart, m.range.last + 2000))
            val dur = DUR_RE.find(block)?.groupValues?.get(1)?.let(::parseDuration) ?: 0
            // Превью (1..44 с) полностью исключаем.
            if (dur in 1..44) continue

            val rawCover = unescapeHtml(COVER_RE.find(tag)?.groupValues?.get(1)?.trim().orEmpty())
            val cover = resolveUrl(rawCover, cleanBase)?.takeUnless { "default_images/song_cover" in it }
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
}
