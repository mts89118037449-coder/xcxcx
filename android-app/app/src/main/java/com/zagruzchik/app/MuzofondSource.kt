package com.zagruzchik.app

/**
 * Muzofond.fm — открытый MP3-каталог без входа и без Python:
 * один быстрый HTTP-запрос возвращает прямую ссылку на MP3 (часто 320 kbps), длительность и обложку.
 * Статус живой проверки (build 260): с текущей сети muzofond.fm / muzofond.org дают TLS timeout (8 с),
 * muzofond.net — HTTP 415, muzofond.top — нет DNS; оставлен для пользователей РФ с прямым доступом.
 */
object MuzofondSource {
    private const val BASE = "https://muzofond.fm"
    private val DUR_RE = Regex("""data-duration="(\d+)"""")
    private val IMG_RE = Regex("""data-img="([^"]+)"""")
    private val PLAY_RE = Regex("""<li[^>]*class="play"[^>]*data-url="([^"]+)"""")
    private val ARTIST_RE = Regex("""<span[^>]*class="artist"[^>]*>([\s\S]*?)</span>""")
    private val TRACK_RE = Regex("""<span[^>]*class="track"[^>]*>([\s\S]*?)</span>""")
    private val TAG_RE = Regex("""<[^>]+>""")
    private val PREVIEW_URL_RE = Regex("""(?:preview|/sample|_sample|-sample|[/_-](?:30s|30sec|clip|excerpt)(?:[._/?&#-]|$))""", RegexOption.IGNORE_CASE)

    class Found(val title: String, val artist: String, val durationSec: Int, val url: String, val cover: String?)

    private val UNSAFE_PATH_RE = Regex("""["'«»„“”/\\?#&]+""")
    private val BRACKETS_RE = Regex("""\s*[(\[].*?[)\]]""")
    private val FEAT_RE = Regex("""\s+(feat|ft)\.?\s.*$""", RegexOption.IGNORE_CASE)
    private val SPACES_RE = Regex("""\s+""")

    internal fun sanitizeQuery(query: String): String =
        query.replace('ё', 'е').replace('Ё', 'Е')
            .replace(UNSAFE_PATH_RE, " ")
            .replace('(', ' ').replace(')', ' ')
            .replace('[', ' ').replace(']', ' ')
            .replace(SPACES_RE, " ")
            .trim()

    fun search(query: String, limit: Int = 15): List<Found> {
        val norm = sanitizeQuery(query)
        if (norm.isEmpty()) return emptyList()
        val first = runCatching { fetch(norm, limit) }
        val list = first.getOrNull()
        if (list != null && list.isNotEmpty()) return list
        val err = first.exceptionOrNull()
        val simple = sanitizeQuery(query.replace(BRACKETS_RE, "").replace(FEAT_RE, ""))
        if (simple.isNotEmpty() && !simple.equals(norm, ignoreCase = true) && (err == null || (err is Http.HttpError && err.code == 404))) {
            return fetch(simple, limit)
        }
        if (err != null) throw err
        return emptyList()
    }

    private fun fetch(query: String, limit: Int): List<Found> {
        val html = Http.get(
            "$BASE/search/${Http.encPath(query)}",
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
            if (PREVIEW_URL_RE.containsMatchIn(url)) continue
            val title = cleanText(TRACK_RE.find(block)?.groupValues?.get(1).orEmpty())
            val artist = cleanText(ARTIST_RE.find(block)?.groupValues?.get(1).orEmpty())
            if (title.isEmpty() || artist.isEmpty()) continue
            val dur = DUR_RE.find(block.take(260))?.groupValues?.get(1)?.toIntOrNull() ?: 0
            // Превью (< 45 с при известной длительности) полностью исключаем.
            if (dur in 1..44) continue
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
