package com.zagruzchik.app

import org.json.JSONObject

/**
 * Library of Congress — официальный архив Библиотеки Конгресса США.
 * Старинные записи (National Jukebox и др.), в основном общественное
 * достояние, полные MP3, официальный JSON-API без ключа.
 * Качество — как у старых пластинок, поэтому вес источника невысокий.
 */
object LibraryOfCongressSource {
    const val NAME = "Library of Congress"

    fun search(query: String): List<MusicSearch.Option> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        SourceTelemetry.recordSearched(NAME)
        val raw = Http.get(
            "https://www.loc.gov/audio/?q=${Http.enc(q)}&fo=json&c=10",
            timeoutMs = 7000,
        )
        return parseSearchJson(raw)
    }

    internal fun parseSearchJson(rawJson: String): List<MusicSearch.Option> {
        val trimmed = rawJson.trim()
        if (!trimmed.startsWith("{")) return emptyList()
        val root = runCatching { JSONObject(trimmed) }.getOrNull() ?: return emptyList()
        val arr = root.optJSONArray("results") ?: return emptyList()
        val out = ArrayList<MusicSearch.Option>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val title = o.optString("title").trim()
            if (title.isEmpty()) continue
            // Прямая ссылка на файл лежит в resources[0].media; без неё запись не играется.
            val resource = o.optJSONArray("resources")?.optJSONObject(0) ?: continue
            val media = resource.optString("media").trim()
            if (!media.startsWith("http") || ".mp3" !in media.lowercase()) continue
            val contributors = o.optJSONObject("item")?.optJSONArray("contributors")
            val artist = contributors?.optString(0)?.trim().orEmpty()
            val cover = resource.optString("image").takeIf { it.startsWith("http") }
            out += MusicSearch.Option(
                title = title,
                artist = artist,
                durationSec = 0, // API длительность не отдаёт
                url = media,
                cover = cover,
                source = NAME,
                bitrateKbps = 0,
            )
        }
        return out
    }
}
