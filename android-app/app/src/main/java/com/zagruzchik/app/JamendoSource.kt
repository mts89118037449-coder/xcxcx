package com.zagruzchik.app

import org.json.JSONObject

/**
 * Jamendo — легальный каталог независимых артистов (лицензии Creative Commons).
 *
 * Как это работает, по шагам:
 * 1. Danil регистрирует приложение на devportal.jamendo.com и получает client_id.
 * 2. Ключ вводится в настройках приложения и хранится только на телефоне
 *    (см. Settings.jamendoClientId). В репозиторий ключ не коммитим.
 * 3. Без ключа источник просто выключен: search() вернёт пустой список.
 *
 * API отдаёт прямую ссылку на MP3, длительность и обложку.
 * Подпись источника «Jamendo» в интерфейсе — это обязательная атрибуция площадки.
 */
object JamendoSource {
    const val NAME = "Jamendo"
    private const val BASE = "https://api.jamendo.com/v3.0"

    /** Поиск треков. [clientId] — ключ из настроек, пустой ключ = источник выключен. */
    fun search(query: String, clientId: String): List<MusicSearch.Option> {
        val q = query.trim()
        if (q.isEmpty() || clientId.isBlank()) return emptyList()
        SourceTelemetry.recordSearched(NAME)
        // audioformat=mp32 — MP3 до 320 kbps, limit=10 — нам хватает первых вариантов.
        val url = "$BASE/tracks/?client_id=${Http.enc(clientId.trim())}" +
            "&format=json&limit=10&audioformat=mp32&search=${Http.enc(q)}"
        return parseSearchJson(Http.get(url, timeoutMs = 5500))
    }

    /** Разбор ответа Jamendo. Отдельная функция, чтобы её можно было проверить тестом на фикстуре. */
    internal fun parseSearchJson(rawJson: String): List<MusicSearch.Option> {
        val trimmed = rawJson.trim()
        if (!trimmed.startsWith("{")) return emptyList()
        val root = runCatching { JSONObject(trimmed) }.getOrNull() ?: return emptyList()
        val arr = root.optJSONArray("results") ?: return emptyList()
        val out = ArrayList<MusicSearch.Option>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id").trim()
            val title = o.optString("name").trim()
            val audio = o.optString("audio").trim()
            // Без id, названия или ссылки на звук вариант бесполезен — пропускаем.
            if (id.isEmpty() || title.isEmpty() || !audio.startsWith("http")) continue
            val cover = o.optString("album_image").takeIf { it.startsWith("http") }
                ?: o.optString("image").takeIf { it.startsWith("http") }
            out += MusicSearch.Option(
                title = title,
                artist = o.optString("artist_name").trim(),
                durationSec = o.optInt("duration", 0).coerceAtLeast(0),
                url = audio,
                cover = cover,
                source = NAME,
            )
        }
        return out
    }
}
