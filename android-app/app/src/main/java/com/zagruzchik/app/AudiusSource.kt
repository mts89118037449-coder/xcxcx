package com.zagruzchik.app

import org.json.JSONObject

/**
 * Audius — открытая музыкальная платформа (API v1 без ключа):
 * возвращает прямую ссылку на аудиопоток, длительность и обложку.
 * Реальная доступность потока проверяется отдельно перед воспроизведением.
 */
object AudiusSource {
    const val NAME = "Audius"
    private const val BASE = "https://api.audius.co/v1"
    private const val APP_NAME = "SoundAura"

    fun search(query: String): List<MusicSearch.Option> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        SourceTelemetry.recordSearched(NAME)
        val raw = Http.get("$BASE/tracks/search?query=${Http.enc(q)}&app_name=$APP_NAME", timeoutMs = 5500)
        return parseSearchJson(raw)
    }

    internal fun parseSearchJson(rawJson: String): List<MusicSearch.Option> {
        val trimmed = rawJson.trim()
        if (!trimmed.startsWith("{")) return emptyList()
        val root = runCatching { JSONObject(trimmed) }.getOrNull() ?: return emptyList()
        val arr = root.optJSONArray("data") ?: return emptyList()
        val out = ArrayList<MusicSearch.Option>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optBoolean("is_stream_gated", false)) continue
            if (o.has("is_streamable") && !o.optBoolean("is_streamable", true)) continue
            val id = o.optString("id").trim()
            val title = o.optString("title").trim()
            if (id.isEmpty() || title.isEmpty()) continue
            val artist = o.optJSONObject("user")?.optString("name")?.trim().orEmpty()
            val duration = o.optInt("duration", 0).takeIf { it > 0 }
                ?: o.optString("duration").toIntOrNull()?.coerceAtLeast(0)
                ?: 0
            val artwork = o.optJSONObject("artwork")
            val cover = artwork?.optString("480x480")?.takeIf { it.startsWith("http") }
                ?: artwork?.optString("150x150")?.takeIf { it.startsWith("http") }
            val streamUrl = "$BASE/tracks/$id/stream?app_name=$APP_NAME"
            out += MusicSearch.Option(
                title = title,
                artist = artist,
                durationSec = duration,
                url = streamUrl,
                cover = cover,
                source = NAME,
                bitrateKbps = o.optInt("bitrate", 0).coerceAtLeast(0),
            )
        }
        return out
    }
}
