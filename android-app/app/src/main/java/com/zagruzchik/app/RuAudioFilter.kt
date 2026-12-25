package com.zagruzchik.app

/**
 * Общий фильтр против превью/обрезков для российских каталогов (правило Danil:
 * «превью запрещены полностью — только полные треки»).
 */
internal object RuAudioFilter {
    private val BAD_URL_RE = Regex("""(?i)(?:/cuts/|preview|sample|snippet|ringtone|_b64|_b128|/30s|\b30sec\b)""")

    fun isFullTrack(url: String, durationSec: Int): Boolean {
        if (url.isBlank() || !url.startsWith("http")) return false
        if (BAD_URL_RE.containsMatchIn(url)) return false
        // Если длительность известна и меньше 45 секунд — почти наверняка превью или джингл.
        if (durationSec in 1..44) return false
        return true
    }

    fun parseDuration(raw: String): Int =
        raw.trim().split(':').mapNotNull { it.trim().toIntOrNull() }.fold(0) { acc, x -> acc * 60 + x }

    fun absUrl(raw: String, base: String): String? {
        val u = raw.trim()
        val cleanBase = base.trimEnd('/')
        return when {
            u.startsWith("http://") -> u.replaceFirst("http://", "https://")
            u.startsWith("https://") -> u
            u.startsWith("//") -> "https:$u"
            u.startsWith("/") -> "$cleanBase$u"
            else -> null
        }
    }
}
