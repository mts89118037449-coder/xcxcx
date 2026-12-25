package com.zagruzchik.app

import org.json.JSONArray

/**
 * Radio Browser — открытый каталог интернет-радио со всего мира.
 * Режим: без VPN, работает всегда. Ключ не нужен.
 * Это радио, а не треки: ищем станцию по словам запроса (жанр, название),
 * поток идёт без конца, длительности у него нет.
 */
object RadioBrowserSource {
    const val NAME = "RadioBrowser"

    fun search(query: String): List<MusicSearch.Option> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        SourceTelemetry.recordSearched(NAME)
        val url = "https://de1.api.radio-browser.info/json/stations/search" +
            "?name=${Http.enc(q)}&limit=10&hidebroken=true&order=votes&reverse=true"
        return parseSearchJson(Http.get(url, timeoutMs = 5500))
    }

    internal fun parseSearchJson(rawJson: String): List<MusicSearch.Option> {
        val arr = runCatching { JSONArray(rawJson.trim()) }.getOrNull() ?: return emptyList()
        val out = ArrayList<MusicSearch.Option>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val title = o.optString("name").trim()
            val stream = o.optString("url_resolved").trim().ifEmpty { o.optString("url").trim() }
            if (title.isEmpty() || !stream.startsWith("http")) continue
            out += MusicSearch.Option(
                title = title,
                artist = o.optString("tags").trim().ifEmpty { o.optString("country").trim() },
                durationSec = 0, // радио играет без конца
                url = stream,
                cover = o.optString("favicon").takeIf { it.startsWith("http") },
                source = NAME,
                bitrateKbps = o.optInt("bitrate", 0).coerceAtLeast(0),
            )
        }
        return out
    }
}
