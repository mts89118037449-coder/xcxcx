package com.zagruzchik.app

/**
 * Newgrounds Audio Portal — открытая площадка независимых музыкантов.
 * Артисты сами загружают полные MP3 (часто 192–320 kbps), превью там нет.
 * Поиск — обычная HTML-страница портала, ключ не нужен.
 * Прямая ссылка на файл: /audio/download/<id>. Если артист запретил
 * скачивание, ссылка не ответит и вариант отсеется проверкой canReadAudio.
 */
object NewgroundsSource {
    const val NAME = "Newgrounds"

    fun search(query: String): List<MusicSearch.Option> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        SourceTelemetry.recordSearched(NAME)
        val html = Http.get(
            "https://www.newgrounds.com/search/conduct/audio?terms=${Http.enc(q)}",
            ua = Http.DESKTOP_UA,
            timeoutMs = 7000,
        )
        return parseSearchHtml(html)
    }

    // Один результат поиска: ссылка на трек, название в title=, автор в <strong> после "by".
    private val itemRegex = Regex(
        """audio/listen/(\d+)"[^>]*title="([^"]*)".*?<strong>([^<]*)</strong>""",
        RegexOption.DOT_MATCHES_ALL,
    )

    internal fun parseSearchHtml(html: String): List<MusicSearch.Option> {
        val out = ArrayList<MusicSearch.Option>()
        val seen = HashSet<String>()
        for (m in itemRegex.findAll(html)) {
            val id = m.groupValues[1]
            if (!seen.add(id)) continue
            val title = decodeEntities(m.groupValues[2]).trim()
            if (title.isEmpty()) continue
            out += MusicSearch.Option(
                title = title,
                artist = decodeEntities(m.groupValues[3]).trim(),
                durationSec = 0, // в выдаче портала длительности нет
                url = "https://www.newgrounds.com/audio/download/$id",
                cover = null,
                source = NAME,
                bitrateKbps = 0,
            )
            if (out.size >= 10) break
        }
        return out
    }

    // Простой декодер HTML-сущностей, которые встречаются в названиях треков.
    private fun decodeEntities(s: String): String = s
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#039;", "'")
        .replace("&apos;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
}
