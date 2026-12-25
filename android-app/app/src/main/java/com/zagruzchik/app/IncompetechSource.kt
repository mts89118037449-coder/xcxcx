package com.zagruzchik.app

import org.json.JSONArray

/**
 * Incompetech (Kevin MacLeod) — бесплатная музыка по лицензии Creative Commons BY.
 * Режим: без VPN, работает всегда. Ключ не нужен.
 * Поиска на сайте нет: скачиваем каталог pieces.json один раз и держим в памяти,
 * дальше ищем по названию прямо на телефоне. MP3 полные, без вставок.
 */
object IncompetechSource {
    const val NAME = "Incompetech"
    private const val CATALOG = "https://incompetech.com/music/royalty-free/pieces.json"
    private const val MP3_DIR = "https://incompetech.com/music/royalty-free/mp3-royaltyfree/"

    // Каталог весит около мегабайта, поэтому кэшируем его на время работы приложения.
    @Volatile private var cachedCatalog: String? = null

    fun search(query: String): List<MusicSearch.Option> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        SourceTelemetry.recordSearched(NAME)
        val raw = cachedCatalog ?: Http.get(CATALOG, timeoutMs = 8000).also { cachedCatalog = it }
        return parseCatalogJson(raw, q)
    }

    /** Ищем в каталоге: все слова запроса должны встречаться в названии или описании. */
    internal fun parseCatalogJson(rawJson: String, query: String): List<MusicSearch.Option> {
        val arr = runCatching { JSONArray(rawJson.trim()) }.getOrNull() ?: return emptyList()
        val words = query.lowercase().split(Regex("\\s+")).filter { it.length > 2 }
        if (words.isEmpty()) return emptyList()
        val out = ArrayList<MusicSearch.Option>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val title = o.optString("title").trim()
            val file = o.optString("filename").trim()
            if (title.isEmpty() || file.isEmpty()) continue
            val haystack = (title + " " + o.optString("description") + " " + o.optString("feel")).lowercase()
            if (!words.all { it in haystack }) continue
            out += MusicSearch.Option(
                title = title,
                artist = "Kevin MacLeod",
                durationSec = parseLength(o.optString("length")),
                url = MP3_DIR + Http.encPath(file),
                source = NAME,
            )
            if (out.size >= 10) break
        }
        return out
    }

    /** Длина в каталоге записана как «00:05:07» — переводим в секунды. */
    private fun parseLength(length: String): Int {
        val parts = length.split(":").mapNotNull { it.toIntOrNull() }
        return when (parts.size) {
            3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
            2 -> parts[0] * 60 + parts[1]
            else -> 0
        }
    }
}
