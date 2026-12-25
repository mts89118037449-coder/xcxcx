package com.zagruzchik.app

import org.json.JSONObject

/**
 * NTS Radio — лондонское радио, mixtapes: тематические потоки без ведущих.
 * Режим: с VPN (поток отдаётся через geo-эндпоинт), включается только при VPN.
 * Ключ не нужен. Это радио: ищем mixtape по словам запроса в названии и описании.
 */
object NtsMixtapesSource {
    const val NAME = "NTS"

    fun search(query: String): List<MusicSearch.Option> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        SourceTelemetry.recordSearched(NAME)
        val raw = Http.get("https://www.nts.live/api/v2/mixtapes", timeoutMs = 5500)
        return parseMixtapesJson(raw, q)
    }

    internal fun parseMixtapesJson(rawJson: String, query: String): List<MusicSearch.Option> {
        val root = runCatching { JSONObject(rawJson.trim()) }.getOrNull() ?: return emptyList()
        val arr = root.optJSONArray("results") ?: return emptyList()
        val words = query.lowercase().split(Regex("\\s+")).filter { it.length > 2 }
        if (words.isEmpty()) return emptyList()
        val out = ArrayList<MusicSearch.Option>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val title = o.optString("title").trim()
            val stream = o.optString("audio_stream_endpoint").trim()
            if (title.isEmpty() || !stream.startsWith("http")) continue
            val haystack = (title + " " + o.optString("subtitle") + " " + o.optString("description")).lowercase()
            if (!words.any { it in haystack }) continue
            out += MusicSearch.Option(
                title = title,
                artist = "NTS Mixtapes",
                durationSec = 0, // радио играет без конца
                url = stream,
                cover = o.optJSONObject("media")?.optString("picture_medium")?.takeIf { it.startsWith("http") },
                source = NAME,
            )
            if (out.size >= 5) break
        }
        return out
    }
}
