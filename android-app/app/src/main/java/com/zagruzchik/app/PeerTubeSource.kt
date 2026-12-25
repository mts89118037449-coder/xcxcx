package com.zagruzchik.app

import org.json.JSONObject

/**
 * PeerTube — открытая федеративная видеоплатформа, ищем через публичный
 * поисковый индекс peertube.tv. Режим: без VPN, работает всегда. Ключ не нужен.
 * Берём только категорию Music и только аудио-файл, если инстанс его отдаёт:
 * качать видео ради звука тяжело и медленно.
 */
object PeerTubeSource {
    const val NAME = "PeerTube"
    private const val BASE = "https://peertube.tv/api/v1"

    fun search(query: String): List<MusicSearch.Option> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        SourceTelemetry.recordSearched(NAME)
        val url = "$BASE/search/videos?search=${Http.enc(q)}&count=8&categoryOneOf=1"
        val found = parseSearchJson(Http.get(url, timeoutMs = 5500))
        // Ссылка на файл лежит в карточке видео, поэтому для первых трёх
        // делаем второй запрос и оставляем только те, где есть аудио-файл.
        return found.take(3).mapNotNull { option ->
            val audio = runCatching { audioFileUrl(option.url) }.getOrNull() ?: return@mapNotNull null
            option.copy(url = audio)
        }
    }

    /** Разбор поиска: url пока хранит uuid видео, настоящий файл подставит search(). */
    internal fun parseSearchJson(rawJson: String): List<MusicSearch.Option> {
        val root = runCatching { JSONObject(rawJson.trim()) }.getOrNull() ?: return emptyList()
        val arr = root.optJSONArray("data") ?: return emptyList()
        val out = ArrayList<MusicSearch.Option>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val title = o.optString("name").trim()
            val uuid = o.optString("uuid").trim()
            if (title.isEmpty() || uuid.isEmpty()) continue
            out += MusicSearch.Option(
                title = title,
                artist = o.optJSONObject("account")?.optString("displayName")?.trim()
                    ?: o.optJSONObject("account")?.optString("name")?.trim().orEmpty(),
                durationSec = o.optInt("duration", 0).coerceAtLeast(0),
                url = uuid,
                cover = o.optString("thumbnailUrl").takeIf { it.startsWith("http") },
                source = NAME,
            )
        }
        return out
    }

    /** Карточка видео: ищем файл с пометкой «Audio only». */
    private fun audioFileUrl(uuid: String): String? {
        val root = JSONObject(Http.get("$BASE/videos/$uuid", timeoutMs = 5500))
        val files = root.optJSONArray("files") ?: return null
        for (i in 0 until files.length()) {
            val f = files.optJSONObject(i) ?: continue
            val label = f.optJSONObject("resolution")?.optString("label").orEmpty()
            val fileUrl = f.optString("fileUrl").trim()
            if (label.contains("Audio", ignoreCase = true) && fileUrl.startsWith("http")) return fileUrl
        }
        return null
    }
}
