package com.zagruzchik.app

/**
 * OC ReMix — сообщество ремиксов игровой музыки, работает с 1999 года.
 * Все треки полные, бесплатные MP3 на зеркалах ocremix.org, ключ не нужен.
 * Поиск отдаёт только номера OCRxxxxx, поэтому за прямой ссылкой
 * приходится заглянуть на страницу трека (берём первые четыре результата,
 * чтобы не тормозить гонку источников).
 */
object OcRemixSource {
    const val NAME = "OC ReMix"

    fun search(query: String): List<MusicSearch.Option> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        SourceTelemetry.recordSearched(NAME)
        val html = Http.get(
            "https://ocremix.org/quicksearch/remix/?qs_query=${Http.enc(q)}",
            ua = Http.DESKTOP_UA,
            timeoutMs = 7000,
        )
        val out = ArrayList<MusicSearch.Option>()
        for ((id, title) in parseSearchHtml(html).take(4)) {
            // Страница трека может не ответить — тогда просто пропускаем этот вариант.
            val page = runCatching {
                Http.get("https://ocremix.org/remix/$id", ua = Http.DESKTOP_UA, timeoutMs = 7000)
            }.getOrNull() ?: continue
            val mp3 = parseTrackPageMp3(page) ?: continue
            out += MusicSearch.Option(
                title = title,
                artist = "",
                durationSec = 0, // в выдаче длительности нет
                url = mp3,
                cover = null,
                source = NAME,
                bitrateKbps = 0,
            )
        }
        return out
    }

    // В выдаче: <a href="/remix/OCR01452" title="ReMix: Chrono Trigger 'At the End of All Things' ">
    private val itemRegex = Regex(
        """href="/remix/(OCR\d+)"\s+title="ReMix:\s*([^"]*)"""",
    )

    internal fun parseSearchHtml(html: String): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        val seen = HashSet<String>()
        for (m in itemRegex.findAll(html)) {
            val id = m.groupValues[1]
            if (!seen.add(id)) continue
            val title = m.groupValues[2].trim().trimEnd()
            if (title.isNotEmpty()) out += id to title
        }
        return out
    }

    // На странице трека первая MP3-ссылка — сам файл на главном зеркале.
    private val mp3Regex = Regex("""https://ocremix\.org/files/music/remixes/[^"'\s]+\.mp3""")

    internal fun parseTrackPageMp3(html: String): String? = mp3Regex.find(html)?.value
}
