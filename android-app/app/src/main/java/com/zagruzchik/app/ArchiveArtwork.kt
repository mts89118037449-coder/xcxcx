package com.zagruzchik.app

import org.json.JSONObject

/** Last resort for tracks with a recording identifier. */
internal object ArchiveArtwork {
    private var next = 0L
    internal fun release(raw: String,t: Track): String? {
        val recordings = JSONObject(raw).optJSONArray("recordings") ?: return null
        for (i in 0 until recordings.length()) {
            val recording = recordings.getJSONObject(i)
            val artist = recording.optJSONArray("artist-credit")?.optJSONObject(0)?.optString("name").orEmpty()
            if (Match.score(t,recording.optString("title"),artist,recording.optInt("length")/1000) == null) continue
            val releases = recording.optJSONArray("releases") ?: continue
            for (j in 0 until releases.length()) {
                val release = releases.getJSONObject(j)
                val id = release.optString("id")
                if (release.optString("status") == "Official" && id.matches(Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}"))) return id
            }
        }
        return null
    }
    /** Тот же донор без ISRC: поиск записи по исполнителю и названию. Последний в каскаде:
     *  coverartarchive.org живёт на archive.org и без VPN может не ответить. */
    fun findBySearch(t: Track): String? = runCatching {
        if (t.title.isBlank() || t.artist.isBlank()) return null
        synchronized(this) {
            val now = android.os.SystemClock.elapsedRealtime()
            if (now < next) return null
            next = now + 1200
        }
        val q = "recording:\"${t.title}\" AND artist:\"${t.artist}\""
        val raw = Http.get("https://musicbrainz.org/ws/2/recording/?query=" + Http.enc(q) + "&limit=5&fmt=json",
            ua = "SoundAura/11.0 (https://github.com/mts89118037449-coder/xcxcx)", timeoutMs = 4000)
        val id = release(raw, t) ?: return null
        val cover = JSONObject(Http.get("https://coverartarchive.org/release/$id", timeoutMs = 3000)).getJSONArray("images")
        (0 until cover.length()).map { cover.getJSONObject(it) }.firstOrNull { it.optBoolean("front") }
            ?.optJSONObject("thumbnails")?.optString("large")?.takeIf { it.startsWith("https://") }
    }.getOrNull()

    fun find(t: Track): String? = runCatching {
        val code = t.isrc?.uppercase()?.replace("-","") ?: return null
        if (!code.matches(Regex("[A-Z]{2}[A-Z0-9]{3}[0-9]{7}"))) return null
        synchronized(this) {
            val now = android.os.SystemClock.elapsedRealtime()
            if (now < next) return null
            next = now + 1200
        }
        val raw = Http.get("https://musicbrainz.org/ws/2/isrc/$code?inc=artists+releases&fmt=json",
            ua="SoundAura/11.0 (https://github.com/mts89118037449-coder/xcxcx)",timeoutMs=4000)
        val id = release(raw,t) ?: return null
        val cover = JSONObject(Http.get("https://coverartarchive.org/release/$id",timeoutMs=4000)).getJSONArray("images")
        (0 until cover.length()).map { cover.getJSONObject(it) }.firstOrNull { it.optBoolean("front") }
            ?.optJSONObject("thumbnails")?.optString("large")?.takeIf { it.startsWith("https://") }
    }.getOrNull()
}
