package com.zagruzchik.app

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * Опциональные источники: Audiomack, Mirlo, Dogmazic, Internet Archive, OpenSubsonic.
 *
 * Честно про статус: чистые парсеры и строители URL, без сети внутри.
 * К поиску подключены (MusicSearch), но каждый ВЫКЛЮЧЕН по умолчанию:
 * Audiomack/Mirlo — только со своим ключом, Dogmazic/Internet Archive —
 * явным тумблером, OpenSubsonic — только свой сервер и логин/пароль. Форматы ответов
 * Audiomack/Mirlo/Dogmazic здесь приняты по типовым схемам и вживую не проверены;
 * Internet Archive и Subsonic собраны по их публичным спецификациям, но в этом
 * файле тоже не проверялись на живом сервере.
 *
 * Превью-треки не берём: записи с явным признаком preview пропускаются,
 * нужны только полные треки.
 */
data class OptionalTrack(
    val source: String,
    val title: String,
    val artist: String,
    /** Прямая ссылка на полный аудиопоток, если источник её дал. */
    val streamUrl: String?,
    /** Страница трека/альбома, если прямой ссылки нет или в дополнение к ней. */
    val pageUrl: String?,
    val coverUrl: String?,
    val durationSec: Int = 0,
)

object OptionalSources {

    // ---------- Общие мелочи ----------

    /** Кодирование значения для query-строки. */
    private fun enc(value: String): String = URLEncoder.encode(value.trim(), "UTF-8")

    /** Кодирование одного сегмента пути: пробел — %20, а не «+». */
    private fun pathEnc(segment: String): String =
        enc(segment).replace("+", "%20").replace("*", "%2A")

    /** Первое непустое строковое поле из списка ключей; JSON-null и "null" не считаются. */
    private fun str(obj: JSONObject, vararg keys: String): String? {
        for (key in keys) {
            val value = obj.opt(key) ?: continue
            if (value == JSONObject.NULL) continue
            val text = value.toString().trim()
            if (text.isNotEmpty() && !text.equals("null", ignoreCase = true)) return text
        }
        return null
    }

    /** Исполнитель: строка, объект {name: ...} или отдельное поле artistName. */
    private fun artistOf(obj: JSONObject): String {
        val raw = obj.opt("artist")
        if (raw is JSONObject) str(raw, "name", "title")?.let { return it }
        return str(obj, "artist", "artistName", "creator") ?: ""
    }

    /** Длительность в секундах: число, строка секунд, "mm:ss" или "hh:mm:ss". */
    private fun durationOf(value: Any?): Int {
        val seconds = when (value) {
            is Number -> value.toDouble()
            is String -> {
                val text = value.trim()
                if (text.contains(':')) {
                    var total = 0.0
                    for (part in text.split(':')) {
                        total = total * 60 + (part.trim().toDoubleOrNull() ?: return 0)
                    }
                    total
                } else {
                    text.toDoubleOrNull() ?: 0.0
                }
            }
            else -> 0.0
        }
        return seconds.toInt().coerceAtLeast(0)
    }

    /** Явный признак превью в записи: такие треки не берём вообще. */
    private fun isPreview(obj: JSONObject): Boolean =
        obj.optBoolean("is_preview", false) ||
            obj.optBoolean("isPreview", false) ||
            obj.optBoolean("preview", false) ||
            str(obj, "is_preview", "preview")?.equals("true", ignoreCase = true) == true

    /** Массив записей: корень-массив или первое подходящее поле объекта. */
    private fun trackArray(raw: String, vararg keys: String): JSONArray? {
        val text = raw.trim()
        if (text.startsWith("[")) return runCatching { JSONArray(text) }.getOrNull()
        if (!text.startsWith("{")) return null
        val root = runCatching { JSONObject(text) }.getOrNull() ?: return null
        for (key in keys) root.optJSONArray(key)?.let { return it }
        return null
    }

    /**
     * Общий разбор JSON-списка треков для Audiomack/Mirlo/Dogmazic:
     * отличаются только имена полей. Запись без названия или без обоих URL пропускаем.
     */
    private fun parseJsonTracks(
        raw: String,
        source: String,
        arrayKeys: Array<String>,
        streamKeys: Array<String>,
        pageKeys: Array<String>,
        coverKeys: Array<String>,
    ): List<OptionalTrack> = runCatching {
        val array = trackArray(raw, *arrayKeys) ?: return@runCatching emptyList()
        val out = ArrayList<OptionalTrack>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            if (isPreview(obj)) continue
            val title = str(obj, "title", "name") ?: continue
            val streamUrl = str(obj, *streamKeys)
            val pageUrl = str(obj, *pageKeys)
            if (streamUrl == null && pageUrl == null) continue
            out += OptionalTrack(
                source = source,
                title = title,
                artist = artistOf(obj),
                streamUrl = streamUrl,
                pageUrl = pageUrl,
                coverUrl = str(obj, *coverKeys),
                durationSec = durationOf(obj.opt("duration") ?: obj.opt("length")),
            )
        }
        out
    }.getOrDefault(emptyList())

    // ---------- Audiomack: нужен собственный ключ пользователя ----------

    /**
     * URL поиска Audiomack. Нужен ключ самого пользователя, чужие ключи не используем.
     * Честно: настоящий API Audiomack может требовать OAuth-подпись запроса,
     * поэтому одного api_key в URL может не хватить — это заготовка, а не рабочий клиент.
     */
    fun audiomackSearchUrl(query: String, apiKey: String): String? {
        if (query.isBlank() || apiKey.isBlank()) return null
        return "https://api.audiomack.com/v1/search?q=${enc(query)}&type=song&api_key=${enc(apiKey)}"
    }

    fun parseAudiomack(raw: String): List<OptionalTrack> = parseJsonTracks(
        raw = raw,
        source = "Audiomack",
        arrayKeys = arrayOf("results", "data", "tracks"),
        streamKeys = arrayOf("stream_url", "streamUrl"),
        pageKeys = arrayOf("url", "page_url", "permalink"),
        coverKeys = arrayOf("image", "cover", "cover_url", "coverUrl"),
    )

    // ---------- Mirlo: опциональный, endpoint вживую не проверен ----------

    /** Предполагаемый URL поиска Mirlo (mirlo.space); перед включением проверить вживую. */
    fun mirloSearchUrl(query: String): String? {
        if (query.isBlank()) return null
        return "https://mirlo.space/api/v1/tracks?search=${enc(query)}"
    }

    fun parseMirlo(raw: String): List<OptionalTrack> = parseJsonTracks(
        raw = raw,
        source = "Mirlo",
        arrayKeys = arrayOf("results", "tracks", "data", "items"),
        streamKeys = arrayOf("streamUrl", "audioUrl", "audio_url", "stream_url"),
        // Поле url не считаем потоком: неизвестно, страница это или файл, честнее pageUrl.
        pageKeys = arrayOf("url", "pageUrl", "permalink"),
        coverKeys = arrayOf("coverUrl", "cover", "image", "cover_url"),
    )

    // ---------- Dogmazic: опциональный, JSON или простой XML ----------

    /** Предполагаемый URL поиска Dogmazic; перед включением проверить вживую. */
    fun dogmazicSearchUrl(query: String): String? {
        if (query.isBlank()) return null
        return "https://www.dogmazic.net/search?query=${enc(query)}"
    }

    fun parseDogmazic(raw: String): List<OptionalTrack> {
        val text = raw.trim()
        if (text.startsWith("<")) return parseDogmazicXml(text)
        return parseJsonTracks(
            raw = text,
            source = "Dogmazic",
            arrayKeys = arrayOf("results", "tracks", "data", "items"),
            streamKeys = arrayOf("streamUrl", "stream_url", "audioUrl"),
            pageKeys = arrayOf("url", "pageUrl", "permalink"),
            coverKeys = arrayOf("cover", "image", "coverUrl"),
        )
    }

    /**
     * Простой XML вида <track><title>..</title><artist>..</artist><url>..</url>...</track>.
     * Разбираем регулярками, а не XML-парсером: формат плоский, зато нет риска
     * внешних сущностей (XXE) из чужого ответа.
     */
    private fun parseDogmazicXml(raw: String): List<OptionalTrack> = runCatching {
        val trackRe = Regex("""<track\b[^>]*>(.*?)</track>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        val out = ArrayList<OptionalTrack>()
        for (match in trackRe.findAll(raw)) {
            val body = match.groupValues[1]
            fun tag(name: String): String? {
                val found = Regex("""<$name\b[^>]*>(.*?)</$name>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
                    .find(body)?.groupValues?.get(1) ?: return null
                return decodeXml(found).trim().takeIf { it.isNotEmpty() }
            }
            if (tag("preview")?.equals("true", ignoreCase = true) == true) continue
            val title = tag("title") ?: continue
            val url = tag("streamUrl") ?: tag("stream_url") ?: tag("url")
            val pageUrl = tag("pageUrl") ?: tag("permalink")
            if (url == null && pageUrl == null) continue
            // url считаем потоком, только если он похож на аудиофайл; иначе это страница.
            val looksLikeAudio = url != null && listOf(".mp3", ".ogg", ".flac", ".m4a")
                .any { url.substringBefore('?').lowercase().endsWith(it) }
            out += OptionalTrack(
                source = "Dogmazic",
                title = title,
                artist = tag("artist") ?: "",
                streamUrl = if (looksLikeAudio) url else null,
                pageUrl = pageUrl ?: if (looksLikeAudio) null else url,
                coverUrl = tag("cover") ?: tag("image"),
                durationSec = durationOf(tag("duration") ?: tag("length")),
            )
        }
        out
    }.getOrDefault(emptyList())

    /** Минимальное декодирование XML-сущностей и CDATA. */
    private fun decodeXml(text: String): String {
        var out = text.trim()
        if (out.startsWith("<![CDATA[") && out.endsWith("]]>")) {
            out = out.removePrefix("<![CDATA[").removeSuffix("]]>")
        }
        out = Regex("""&#(\d+);""").replace(out) { m ->
            m.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: m.value
        }
        return out
            .replace("&lt;", "<").replace("&gt;", ">")
            .replace("&quot;", "\"").replace("&apos;", "'")
            .replace("&amp;", "&") // &amp; последним, чтобы не декодировать дважды
    }

    // ---------- Internet Archive: открытый архив, только полные аудиофайлы ----------

    /** Поиск по аудио-коллекциям archive.org (advancedsearch, ответ JSON). */
    fun internetArchiveSearchUrl(query: String): String? {
        if (query.isBlank()) return null
        val q = enc("(${query.trim()}) AND mediatype:(audio)")
        return "https://archive.org/advancedsearch.php?q=$q" +
            "&fl%5B%5D=identifier&fl%5B%5D=title&fl%5B%5D=creator&rows=20&output=json"
    }

    /** Результаты поиска: пока только страница и обложка, поток даёт список файлов ниже. */
    fun parseInternetArchiveSearch(raw: String): List<OptionalTrack> = runCatching {
        val root = JSONObject(raw.trim())
        val docs = root.optJSONObject("response")?.optJSONArray("docs")
            ?: root.optJSONArray("docs")
            ?: return@runCatching emptyList()
        val out = ArrayList<OptionalTrack>()
        for (i in 0 until docs.length()) {
            val obj = docs.optJSONObject(i) ?: continue
            val identifier = str(obj, "identifier") ?: continue
            out += OptionalTrack(
                source = "Internet Archive",
                title = str(obj, "title") ?: identifier,
                artist = creatorOf(obj),
                streamUrl = null,
                pageUrl = "https://archive.org/details/${pathEnc(identifier)}",
                coverUrl = "https://archive.org/services/img/${pathEnc(identifier)}",
            )
        }
        out
    }.getOrDefault(emptyList())

    fun internetArchiveMetadataUrl(identifier: String): String? {
        if (identifier.isBlank()) return null
        return "https://archive.org/metadata/${pathEnc(identifier)}"
    }

    /**
     * Файлы одного элемента архива (ответ /metadata/<id>).
     * Берём только полные аудиофайлы mp3/ogg/flac; картинки, тексты и preview-файлы пропускаем.
     */
    fun parseInternetArchiveFiles(identifier: String, raw: String): List<OptionalTrack> = runCatching {
        if (identifier.isBlank()) return@runCatching emptyList()
        val root = JSONObject(raw.trim())
        val files = root.optJSONArray("files") ?: return@runCatching emptyList()
        val metadata = root.optJSONObject("metadata")
        val albumArtist = metadata?.let { creatorOf(it) } ?: ""
        val out = ArrayList<OptionalTrack>()
        for (i in 0 until files.length()) {
            val obj = files.optJSONObject(i) ?: continue
            val name = str(obj, "name") ?: continue
            val lower = name.lowercase()
            if (!lower.endsWith(".mp3") && !lower.endsWith(".ogg") && !lower.endsWith(".flac")) continue
            if ("preview" in lower) continue // превью не берём, только полные треки
            val encodedName = name.split('/').joinToString("/") { pathEnc(it) }
            out += OptionalTrack(
                source = "Internet Archive",
                title = str(obj, "title") ?: name.substringAfterLast('/').substringBeforeLast('.'),
                artist = creatorOf(obj).ifBlank { albumArtist },
                streamUrl = "https://archive.org/download/${pathEnc(identifier)}/$encodedName",
                pageUrl = "https://archive.org/details/${pathEnc(identifier)}",
                coverUrl = "https://archive.org/services/img/${pathEnc(identifier)}",
                durationSec = durationOf(obj.opt("length") ?: obj.opt("duration")),
            )
        }
        out
    }.getOrDefault(emptyList())

    /** creator бывает строкой или массивом строк. */
    private fun creatorOf(obj: JSONObject): String {
        val raw = obj.opt("creator") ?: return ""
        if (raw is JSONArray) {
            val parts = ArrayList<String>()
            for (i in 0 until raw.length()) {
                val part = raw.optString(i).trim()
                if (part.isNotEmpty() && !part.equals("null", ignoreCase = true)) parts += part
            }
            return parts.joinToString(", ")
        }
        return str(obj, "creator") ?: ""
    }

    // ---------- OpenSubsonic: СВОЙ сервер пользователя, его логин и пароль ----------

    /**
     * Токен по спецификации Subsonic: t = md5(password + salt), hex в нижнем регистре.
     * Пароль в URL не попадает, но соль и токен всё равно чувствительны:
     * такие URL нельзя писать в логи и шарить.
     */
    fun subsonicToken(password: String, salt: String): String {
        val digest = MessageDigest.getInstance("MD5")
            .digest((password + salt).toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    /** Общие параметры авторизации Subsonic/OpenSubsonic. */
    private fun subsonicAuth(username: String, password: String, salt: String): String =
        "u=${enc(username)}&t=${subsonicToken(password, salt)}&s=${enc(salt)}&v=1.16.1&c=SoundAura"

    /** База сервера пользователя без хвостового слэша; пустая или не http(s) — null. */
    private fun subsonicBase(baseUrl: String): String? {
        val base = baseUrl.trim().trimEnd('/')
        return base.takeIf { it.startsWith("http://") || it.startsWith("https://") }
    }

    fun openSubsonicSearchUrl(
        baseUrl: String,
        username: String,
        password: String,
        salt: String,
        query: String,
    ): String? {
        val base = subsonicBase(baseUrl) ?: return null
        if (username.isBlank() || password.isEmpty() || salt.isBlank() || query.isBlank()) return null
        return "$base/rest/search3.view?query=${enc(query)}&${subsonicAuth(username, password, salt)}&f=json"
    }

    /**
     * Ответ search3 (JSON): subsonic-response.searchResult3.song[].
     * Ссылки на поток и обложку собираем на сервер самого пользователя с его токеном.
     */
    fun parseOpenSubsonicSearch(
        raw: String,
        baseUrl: String,
        username: String,
        password: String,
        salt: String,
    ): List<OptionalTrack> = runCatching {
        val base = subsonicBase(baseUrl) ?: return@runCatching emptyList()
        if (username.isBlank() || password.isEmpty() || salt.isBlank()) return@runCatching emptyList()
        val auth = subsonicAuth(username, password, salt)
        val songs = JSONObject(raw.trim())
            .optJSONObject("subsonic-response")
            ?.optJSONObject("searchResult3")
            ?.optJSONArray("song")
            ?: return@runCatching emptyList()
        val out = ArrayList<OptionalTrack>()
        for (i in 0 until songs.length()) {
            val obj = songs.optJSONObject(i) ?: continue
            val id = str(obj, "id") ?: continue
            val title = str(obj, "title") ?: continue
            val coverArt = str(obj, "coverArt")
            out += OptionalTrack(
                source = "OpenSubsonic",
                title = title,
                artist = str(obj, "artist") ?: "",
                streamUrl = "$base/rest/stream.view?id=${enc(id)}&$auth",
                pageUrl = null,
                coverUrl = coverArt?.let { "$base/rest/getCoverArt.view?id=${enc(it)}&$auth" },
                durationSec = durationOf(obj.opt("duration")),
            )
        }
        out
    }.getOrDefault(emptyList())
}
