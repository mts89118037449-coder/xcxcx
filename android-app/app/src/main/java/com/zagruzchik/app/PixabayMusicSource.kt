package com.zagruzchik.app

import org.json.JSONObject

/**
 * Pixabay Music — бесплатная музыка для видео и проектов, полные треки.
 * Режим: с VPN (Pixabay в России работает нестабильно), только при VPN.
 * Нужен бесплатный ключ (pixabay.com/api/docs): хранится в настройках
 * (Settings.pixabayApiKey), пустой ключ = источник выключен.
 * ВНИМАНИЕ: живым запросом с ключом не проверялся, формат ответа — по документации,
 * парсер специально терпимый к именам полей.
 */
object PixabayMusicSource {
    const val NAME = "PixabayMusic"

    fun search(query: String, apiKey: String): List<MusicSearch.Option> {
        val q = query.trim()
        if (q.isEmpty() || apiKey.isBlank()) return emptyList()
        SourceTelemetry.recordSearched(NAME)
        val url = "https://pixabay.com/api/audio/?key=${Http.enc(apiKey.trim())}&q=${Http.enc(q)}&per_page=10"
        return parseSearchJson(Http.get(url, timeoutMs = 5500))
    }

    internal fun parseSearchJson(rawJson: String): List<MusicSearch.Option> {
        val root = runCatching { JSONObject(rawJson.trim()) }.getOrNull() ?: return emptyList()
        val arr = root.optJSONArray("hits") ?: return emptyList()
        val out = ArrayList<MusicSearch.Option>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            // Ссылка на звук в разных версиях API называется по-разному — пробуем все.
            val audio = listOf("audio", "url", "previewURL", "audioURL")
                .firstNotNullOfOrNull { key -> o.optString(key).trim().takeIf { it.startsWith("http") } }
                ?: continue
            val title = o.optString("title").trim().ifEmpty { o.optString("tags").trim() }
            if (title.isEmpty()) continue
            out += MusicSearch.Option(
                title = title,
                artist = o.optString("user").trim(),
                durationSec = o.optInt("duration", 0).coerceAtLeast(0),
                url = audio,
                cover = o.optString("userImageURL").takeIf { it.startsWith("http") },
                source = NAME,
            )
        }
        return out
    }
}
