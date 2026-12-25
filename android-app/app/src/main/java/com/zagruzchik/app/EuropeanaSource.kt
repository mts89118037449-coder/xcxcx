package com.zagruzchik.app

import org.json.JSONObject

/**
 * Europeana — европейский архив культуры: звук из библиотек и музеев Европы.
 * Режим: с VPN (часть файлов гео-ограничена), включается только при VPN.
 * Нужен бесплатный ключ wskey (pro.europeana.eu): хранится в настройках
 * (Settings.europeanaApiKey), пустой ключ = источник выключен.
 */
object EuropeanaSource {
    const val NAME = "Europeana"

    fun search(query: String, apiKey: String): List<MusicSearch.Option> {
        val q = query.trim()
        if (q.isEmpty() || apiKey.isBlank()) return emptyList()
        SourceTelemetry.recordSearched(NAME)
        val url = "https://api.europeana.eu/record/v2/search.json" +
            "?wskey=${Http.enc(apiKey.trim())}&query=${Http.enc(q)}" +
            "&qf=TYPE:SOUND&media=true&rows=10"
        return parseSearchJson(Http.get(url, timeoutMs = 5500))
    }

    internal fun parseSearchJson(rawJson: String): List<MusicSearch.Option> {
        val root = runCatching { JSONObject(rawJson.trim()) }.getOrNull() ?: return emptyList()
        val arr = root.optJSONArray("items") ?: return emptyList()
        val out = ArrayList<MusicSearch.Option>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val title = o.optJSONArray("title")?.optString(0)?.trim().orEmpty()
            // edmIsShownBy — прямая ссылка на файл у хранителя, edmPreview — обложка.
            val audio = o.optJSONArray("edmIsShownBy")?.optString(0)?.trim().orEmpty()
            if (title.isEmpty() || !audio.startsWith("http")) continue
            out += MusicSearch.Option(
                title = title,
                artist = o.optJSONArray("dcCreator")?.optString(0)?.trim().orEmpty(),
                durationSec = 0,
                url = audio,
                cover = o.optJSONArray("edmPreview")?.optString(0)?.takeIf { it.startsWith("http") },
                source = NAME,
            )
        }
        return out
    }
}
