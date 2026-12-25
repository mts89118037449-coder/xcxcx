package com.zagruzchik.app

import org.json.JSONObject

/**
 * SomaFM — некоммерческое интернет-радио из Сан-Франциско, каналы по жанрам.
 * Режим: без VPN, работает всегда. Ключ не нужен.
 * Список каналов маленький: скачиваем его и оставляем те, где слова запроса
 * встречаются в названии, жанре или описании.
 */
object SomaFmSource {
    const val NAME = "SomaFM"

    fun search(query: String): List<MusicSearch.Option> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        SourceTelemetry.recordSearched(NAME)
        val raw = Http.get("https://somafm.com/channels.json", timeoutMs = 5500)
        return parseChannelsJson(raw, q)
    }

    internal fun parseChannelsJson(rawJson: String, query: String): List<MusicSearch.Option> {
        val root = runCatching { JSONObject(rawJson.trim()) }.getOrNull() ?: return emptyList()
        val arr = root.optJSONArray("channels") ?: return emptyList()
        val words = query.lowercase().split(Regex("\\s+")).filter { it.length > 2 }
        if (words.isEmpty()) return emptyList()
        val out = ArrayList<MusicSearch.Option>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id").trim()
            val title = o.optString("title").trim()
            if (id.isEmpty() || title.isEmpty()) continue
            val haystack = (title + " " + o.optString("genre") + " " + o.optString("description")).lowercase()
            if (!words.any { it in haystack }) continue
            out += MusicSearch.Option(
                title = title,
                artist = o.optString("lastPlaying").trim().ifEmpty { "SomaFM" },
                durationSec = 0, // радио играет без конца
                url = "https://ice1.somafm.com/$id-128-mp3",
                cover = o.optString("image").takeIf { it.startsWith("http") },
                source = NAME,
                bitrateKbps = 128,
            )
            if (out.size >= 5) break
        }
        return out
    }
}
