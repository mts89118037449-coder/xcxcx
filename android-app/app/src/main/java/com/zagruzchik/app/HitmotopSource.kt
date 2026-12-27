package com.zagruzchik.app

import org.json.JSONObject

/**
 * Hitmotop (ru.hitmos.site / eu.hitmotop.com) — открытый MP3-каталог без входа и без Python:
 * один быстрый HTTP-запрос сразу даёт прямую ссылку на MP3, длительность и обложку.
 */
object HitmotopSource {
    private const val PRIMARY_BASE = "https://ru.hitmos.site"
    // Живые проверенные зеркала (build 260):
    // ru.hitmos.site — стабильно 200 OK на поиске (2.8–3.7 с) и 206 на MP3 (5.57 МБ, 192 kbps);
    // rus.hitmotop.com / eu.hitmotop.com — периодически 403 при повторных запросах и MP3.
    // Домены hitmotop.com, hitmos.site, rus.hitmos.site, eu.hitmos.site стабильно дают 403 — убраны.
    private val DIRECT_BASES = listOf(
        PRIMARY_BASE,
        "https://rus.hitmotop.com",
        "https://eu.hitmotop.com",
    )
    // На Android при включённом VPN ru.hitmos.site идёт напрямую через Split-Routing (Http.VPN_BYPASS_HOSTS),
    // поэтому ставим его первым в обоих режимах (rus.hitmotop.com / eu.hitmotop.com иногда закрывают TLS).
    private val VPN_BASES = listOf(
        PRIMARY_BASE,
        "https://rus.hitmotop.com",
        "https://eu.hitmotop.com",
    )
    private val ITEM_RE = Regex("""data-musmeta='(\{[^']+\})'([\s\S]{0,1500}?)<div class="track__fulltime">([^<]+)</div>""")
    private val PREVIEW_URL_RE = Regex("""(?:preview|/sample|_sample|-sample|[/_-](?:30s|30sec|clip|excerpt)(?:[._/?&#-]|$))""", RegexOption.IGNORE_CASE)

    class Found(val title: String, val artist: String, val durationSec: Int, val url: String, val cover: String?, val bitrate: Int = 0)

    internal fun orderedBases(vpnOn: Boolean): List<String> = if (vpnOn) VPN_BASES else DIRECT_BASES

    @Volatile private var liveBase: String? = null

    /** Последнее живое зеркало первым, остальные кандидаты следом. */
    fun bases(): List<String> {
        val ordered = orderedBases(runCatching { Net.vpnOn(App.instance) }.getOrDefault(false)).distinct()
        val cached = liveBase ?: runCatching {
            App.instance.getSharedPreferences("app", 0).getString("hitmotop_live_base", null)
        }.getOrNull()?.also { liveBase = it }
        return if (cached != null && cached in ordered) listOf(cached) + (ordered - cached) else ordered
    }

    /** Зеркало ответило результатами — запоминаем как живое. */
    fun rememberLive(base: String) {
        if (liveBase == base) return
        liveBase = base
        runCatching {
            App.instance.getSharedPreferences("app", 0).edit()
                .putString("hitmotop_live_base", base).apply()
        }
    }

    fun search(query: String, limit: Int = 15): List<Found> {
        for (base in bases()) {
            val got = runCatching { searchByBase(query, base, limit) }
            if (got.isSuccess && got.getOrDefault(emptyList()).isNotEmpty()) {
                rememberLive(base)
                return got.getOrDefault(emptyList())
            }
        }
        return emptyList()
    }

    fun searchByBase(query: String, base: String, limit: Int = 15): List<Found> {
        val norm = query.replace('ё', 'е').replace('Ё', 'Е').trim()
        val first = fetch(norm, limit, base)
        if (first.isNotEmpty()) return first
        val simple = norm
            .replace(Regex("""\s*[(\[].*?[)\]]"""), "")
            .replace(Regex("""\s+(feat|ft)\.?\s.*$""", RegexOption.IGNORE_CASE), "")
            .trim()
        if (simple.isNotEmpty() && !simple.equals(norm, ignoreCase = true)) {
            return fetch(simple, limit, base)
        }
        return emptyList()
    }

    private fun fetch(query: String, limit: Int, base: String): List<Found> {
        val html = Http.get("$base/search?q=${Http.enc(query)}", Http.DESKTOP_UA, 7000, headers = mapOf("Referer" to "$base/"))
        return parseHtml(html, limit, base)
    }

    internal fun parseHtml(html: String, limit: Int = 15, base: String = PRIMARY_BASE): List<Found> {
        val cleanBase = base.trimEnd('/')
        return ITEM_RE.findAll(html).mapNotNull { m ->
            val o = runCatching { JSONObject(m.groupValues[1]) }.getOrNull() ?: return@mapNotNull null
            val rawUrl = o.optString("url").trim()
            val url = when {
                rawUrl.startsWith("http") -> rawUrl
                rawUrl.startsWith("//") -> "https:$rawUrl"
                rawUrl.startsWith("/") -> "$cleanBase$rawUrl"
                else -> return@mapNotNull null
            }
            val title = o.optString("title").trim()
            val artist = o.optString("artist").trim()
            if (title.isEmpty() || artist.isEmpty()) return@mapNotNull null
            if (PREVIEW_URL_RE.containsMatchIn(url)) return@mapNotNull null
            val dur = m.groupValues[3].trim().split(':').mapNotNull { it.toIntOrNull() }.fold(0) { acc, x -> acc * 60 + x }
            // Превью (< 45 с при известной длительности) полностью исключаем.
            if (dur in 1..44) return@mapNotNull null
            val rawCover = o.optString("img").trim()
            val cover = when {
                rawCover.startsWith("http") -> rawCover
                rawCover.startsWith("//") -> "https:$rawCover"
                rawCover.startsWith("/") -> "$cleanBase$rawCover"
                else -> null
            }
            Found(title, artist, dur, url, cover)
        }.take(limit).toList()
    }
}
