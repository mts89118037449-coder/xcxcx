package com.zagruzchik.app

import org.json.JSONArray
import org.json.JSONObject

/**
 * Чистые доноры метаданных (блок 5 ночной сборки 248): только официальные открытые API,
 * без ключей и чужих аккаунтов. Аудио здесь нет вообще — ни превью, ни потоков,
 * только чарты, «что играет», рекомендации и описания артистов.
 *
 * Каждый донор — пара функций: чистый парсер (тестируется без сети) и сетевой fetch.
 * Все ошибки сети и формата превращаются в пустой список / null, наружу ничего не бросаем:
 * донор не ответил — интерфейс просто не покажет блок, а не упадёт.
 *
 * Что уже было и потому здесь НЕ дублируется:
 * - тексты песен LRCLIB — Lyrics.kt;
 * - обложки MusicBrainz / Cover Art Archive — ArchiveArtwork.kt;
 * - профили наушников AutoEq — AutoEqImport.kt;
 * - чарт Apple в интерфейсе уже берёт Catalog.appleFeed (приватно, с повторами и кэшем);
 *   здесь только чистый парсер того же формата для повторного использования и тестов.
 */
object CleanDonors {

    // Непустая строка из JSON или null (optString отдаёт "" и строку "null" — обе нам не нужны).
    private fun str(o: JSONObject, key: String): String? =
        o.optString(key).trim().takeIf { it.isNotEmpty() && it != "null" }

    // ---------- 1. Apple Music RSS: чарт России ----------

    /** Одна позиция чарта; [rank] — место с единицы, как в исходной ленте. */
    data class ChartEntry(val title: String, val artist: String, val artworkUrl: String?, val rank: Int)

    /**
     * Парсер ленты Apple: настоящий формат — {"feed": {"results": [...]}},
     * голый {"results": [...]} тоже принимаем. Обложку 100x100 поднимаем до 600x600.
     */
    fun parseAppleChart(json: String): List<ChartEntry> = runCatching {
        val root = JSONObject(json)
        val results = root.optJSONObject("feed")?.optJSONArray("results")
            ?: root.optJSONArray("results") ?: return emptyList()
        (0 until results.length()).mapNotNull { i ->
            val item = results.optJSONObject(i) ?: return@mapNotNull null
            val title = str(item, "name") ?: return@mapNotNull null
            val artist = str(item, "artistName") ?: return@mapNotNull null
            val art = str(item, "artworkUrl100")?.replace("100x100", "600x600")
            ChartEntry(title, artist, art, i + 1)
        }
    }.getOrDefault(emptyList())

    /** Топ песен России из Apple Music RSS. [limit] зажимаем в 1..100, как умеет лента. */
    fun fetchAppleChartRu(limit: Int = 25): List<ChartEntry> = runCatching {
        val n = limit.coerceIn(1, 100)
        parseAppleChart(Http.get(
            "https://rss.marketingtools.apple.com/api/v2/ru/music/most-played/$n/songs.json",
            timeoutMs = 6000,
        ))
    }.getOrDefault(emptyList())

    // ---------- 2. Radio Paradise: что играет сейчас ----------

    /** Текущий трек канала Radio Paradise (только метаданные, сам поток не трогаем). */
    data class RadioNow(
        val title: String,
        val artist: String,
        val album: String?,
        val artworkUrl: String?,
        val channel: String,
    )

    /**
     * Парсер now_playing. Поля могут лежать прямо в корне или во вложенном "song";
     * обложка бывает относительным путём — достраиваем до img.radioparadise.com.
     */
    fun parseRadioParadise(json: String, channel: String = "main"): RadioNow? = runCatching {
        val root = JSONObject(json)
        val src = root.optJSONObject("song") ?: root
        val title = str(src, "title") ?: return null
        val artist = str(src, "artist") ?: return null
        val cover = str(src, "cover")?.let {
            if (it.startsWith("http")) it else "https://img.radioparadise.com/" + it.trimStart('/')
        }
        RadioNow(title, artist, str(src, "album"), cover, channel)
    }.getOrNull()

    /** Что играет на канале Radio Paradise (0 — основной). */
    fun fetchRadioParadise(channel: Int = 0): RadioNow? = runCatching {
        parseRadioParadise(
            Http.get("https://api.radioparadise.com/api/now_playing?chan=$channel", timeoutMs = 5000),
            channel.toString(),
        )
    }.getOrNull()

    // ---------- 3. ListenBrainz: похожие артисты и рекомендации (чтение без ключа) ----------

    /** Похожий артист по данным ListenBrainz; [score] — чем больше, тем ближе. */
    data class SimilarArtist(val name: String, val mbid: String?, val score: Double)

    /** Рекомендованный ListenBrainz трек (метаданные; играть его будут обычные источники). */
    data class RecommendedTrack(val title: String, val artist: String, val recordingMbid: String?)

    /**
     * Парсер similar-artists: labs API отдаёт голый JSON-массив, но принимаем и обёртки
     * {"payload": {"artists": [...]}} / {"artists": [...]}. Имена полей у сервиса плавают
     * (name/artist_name, artist_mbid/mbid, score/similarity) — берём что есть.
     * Сортируем по убыванию score, дубли по имени (без регистра) убираем.
     */
    fun parseListenBrainzSimilar(json: String): List<SimilarArtist> = runCatching {
        val trimmed = json.trim()
        val arr: JSONArray = if (trimmed.startsWith("[")) JSONArray(trimmed) else {
            val root = JSONObject(trimmed)
            root.optJSONObject("payload")?.optJSONArray("artists")
                ?: root.optJSONArray("artists") ?: return emptyList()
        }
        val seen = mutableSetOf<String>()
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val name = str(o, "name") ?: str(o, "artist_name") ?: return@mapNotNull null
            val score = o.optDouble("score", o.optDouble("similarity", Double.NaN))
            if (score.isNaN()) return@mapNotNull null
            SimilarArtist(name, str(o, "artist_mbid") ?: str(o, "mbid"), score)
        }.sortedByDescending { it.score }
            .filter { seen.add(it.name.lowercase()) }
    }.getOrDefault(emptyList())

    /** Похожие артисты по MusicBrainz ID артиста. Не-UUID сразу даёт пустой список. */
    fun fetchListenBrainzSimilar(artistMbid: String): List<SimilarArtist> = runCatching {
        if (!artistMbid.matches(Regex("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}"))) {
            return emptyList()
        }
        // Алгоритм — штатный из документации labs API (session-based), не наш вымысел.
        val algorithm = "session_based_days_7500_session_300_contribution_5_threshold_10_limit_100_filter_True_skip_30"
        parseListenBrainzSimilar(Http.get(
            "https://labs.api.listenbrainz.org/similar-artists/json?artist_mbids=$artistMbid&algorithm=$algorithm",
            timeoutMs = 6000,
        ))
    }.getOrDefault(emptyList())

    /**
     * Парсер рекомендаций: {"payload": {"recordings": [...]}} или голый {"recordings": [...]}.
     * Поля track_name/artist_name/recording_mbid, с запасными title/artist/mbid.
     */
    fun parseListenBrainzRecommendations(json: String): List<RecommendedTrack> = runCatching {
        val root = JSONObject(json)
        val arr = root.optJSONObject("payload")?.optJSONArray("recordings")
            ?: root.optJSONArray("recordings") ?: return emptyList()
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val title = str(o, "track_name") ?: str(o, "title") ?: return@mapNotNull null
            val artist = str(o, "artist_name") ?: str(o, "artist") ?: return@mapNotNull null
            RecommendedTrack(title, artist, str(o, "recording_mbid") ?: str(o, "mbid"))
        }
    }.getOrDefault(emptyList())

    /** Рекомендации для публичного пользователя ListenBrainz; ключ для чтения не нужен. */
    fun fetchListenBrainzRecommendations(user: String): List<RecommendedTrack> = runCatching {
        if (user.isBlank()) return emptyList()
        parseListenBrainzRecommendations(Http.get(
            "https://api.listenbrainz.org/1/cf/recommendation/user/${Http.encPath(user.trim())}/recording?count=25",
            timeoutMs = 6000,
        ))
    }.getOrDefault(emptyList())

    // ---------- 4. Wikipedia REST: краткое описание артиста ----------

    /** Краткое описание из Википедии; [attribution] показывать рядом с текстом (CC BY-SA). */
    data class ArtistBio(
        val title: String,
        val extract: String,
        val pageUrl: String?,
        val thumbnailUrl: String?,
        val attribution: String = "Wikipedia (CC BY-SA)",
    )

    /**
     * Парсер REST summary. Страницы-разводные (type=disambiguation) отбрасываем:
     * «это может означать…» описанием артиста не является.
     */
    fun parseWikipediaSummary(json: String): ArtistBio? = runCatching {
        val root = JSONObject(json)
        if (root.optString("type") == "disambiguation") return null
        val title = str(root, "title") ?: return null
        val extract = str(root, "extract") ?: return null
        val urls = root.optJSONObject("content_urls")
        val page = urls?.optJSONObject("mobile")?.let { str(it, "page") }
            ?: urls?.optJSONObject("desktop")?.let { str(it, "page") }
        val thumb = root.optJSONObject("thumbnail")?.let { str(it, "source") }
        ArtistBio(title, extract, page, thumb)
    }.getOrNull()

    /** Описание артиста из Википедии ([lang] только ru/en — прочие разделы не дёргаем). */
    fun fetchWikipediaBio(artist: String, lang: String = "ru"): ArtistBio? = runCatching {
        if (artist.isBlank() || lang !in setOf("ru", "en")) return null
        parseWikipediaSummary(Http.get(
            "https://$lang.wikipedia.org/api/rest_v1/page/summary/${Http.encPath(artist.trim())}",
            // Википедия просит честный User-Agent с названием приложения.
            ua = "SoundAura/1.0 (clean donors; contact via app)",
            timeoutMs = 5000,
            headers = mapOf("Accept" to "application/json"),
        ))
    }.getOrNull()
}
