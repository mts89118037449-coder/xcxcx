package com.zagruzchik.app

import org.json.JSONObject
import org.jsoup.Jsoup
import java.util.concurrent.Executors
import java.util.concurrent.Future

/**
 * Поиск песни по всему интернету — для удалённых с площадок песен, перезаливов, ремиксов.
 * Все источники опрашиваются одновременно; результаты приходят по мере ответа.
 *
 * [direct] = ссылка сразу на аудиофайл (Internet Archive, Audius) — играет мгновенно, без yt-dlp.
 */
data class WebResult(
    val url: String,
    val title: String,
    val artist: String,
    val duration: Int,
    val source: String,
    val cover: String? = null,
    val direct: Boolean = false,
    /** Прослушивания/просмотры — официальная загрузка обычно популярнее перезаливов. */
    val views: Long = 0,
    val pageUrl: String? = null,
) {
    fun track() = Track(title, artist, duration, cover = cover)
}

object WebSearch {
    private val pool = Executors.newFixedThreadPool(6)
    private val archivePool = Executors.newFixedThreadPool(4)

    /** Источник: название и функция поиска. */
    private class Source(val name: String, val search: (String) -> List<WebResult>)

    // Запуски yt-dlp текущего поиска: при новом запросе старые останавливаем, а не копим.
    private val running = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    private val gen = java.util.concurrent.atomic.AtomicInteger()
    private val processIds = ThreadLocal<String?>()

    private val currentRadio = station("The Current", 211872343)
    private val kexp = station("KEXP", 121393815)
    private val kutx = station("KUTX", 599651321)
    private val kpsu = station("KPSU", 878736550)

    private val SOURCES = listOf(
        // Главные площадки — средствами телефона, без Python: ответ за секунду и не стоит в очереди за фоновой подготовкой.
        // Не получилось — прежний путь через yt-dlp.
        Source("SoundCloud") { q -> fast("SoundCloud") { NewPipeSource.search(true, q) } ?: ytdlp("scsearch8:$q", "SoundCloud") },
        Source("Hitmotop", ::hitmotop),
        Source("Muzofond", ::muzofond),
        Source("LightAudio", ::lightaudio),
        Source("JioSaavn", ::jiosaavn),
        Source("YouTube Music") { q -> fast("YouTube Music") { NewPipeSource.searchSongs(q) } ?: emptyList() },
        Source("YouTube") { q -> fast("YouTube") { NewPipeSource.search(false, q) } ?: ytdlp("ytsearch8:$q", "YouTube") },
        Source("Яндекс Музыка", ::yandex),
        Source("Rutube", ::rutube),
        Source("PROMODJ", ::promoDj),
        Source("Tunguska", ::tunguska),
        Source("Русский архив", ::russianArchive),
        Source("Википедия RU", ::russianFiles),
        Source(ARCHIVE, ::archive),
        Source(NETLABELS, ::netlabels),
        Source("Live Music Archive", ::liveMusic),
        Source("Bandcamp", ::bandcamp),
        Source("Wikimedia Commons", ::commons),
        Source("Dailymotion", ::dailymotion),
        Source("Audius", ::audius),
        Source("Hearthis", ::hearthis),
        Source("The Current", currentRadio),
        Source("KEXP", kexp),
        Source("ccMixter", ::ccMixter),
        Source("Scott Buckley", ::buckley),
        Source("Musopen", ::musopen),
        Source("Free Music Archive", ::freeMusic),
        Source("Openverse", ::openverse),
        Source("Mixcloud", ::mixcloud),
        Source("KUTX", kutx),
        Source("KPSU", kpsu),
    )

    val sourceCount get() = SOURCES.size

    /** Каталоги передач Song of the Day. Повторный поиск использует уже полученный список. */
    private fun station(name: String, id: Int): (String) -> List<WebResult> {
        val lock = Any()
        var catalog = emptyList<WebResult>()
        var expires = 0L
        return { query ->
            val entries = synchronized(lock) {
                val now = android.os.SystemClock.elapsedRealtime()
                if (now >= expires) {
                    val url = "https://itunes.apple.com/lookup?id=$id&entity=podcastEpisode&limit=35"
                    val episodes = JSONObject(Http.get(url, timeoutMs = 5000)).getJSONArray("results")
                    catalog = (0 until episodes.length()).mapNotNull { i ->
                        val ep = episodes.getJSONObject(i)
                        val audio = ep.optString("episodeUrl")
                        if (!audio.startsWith("https://") || ep.optString("kind") != "podcast-episode") return@mapNotNull null
                        if (ep.optLong("trackTimeMillis") > 720000L) return@mapNotNull null
                        val parts = ep.optString("trackName").split(": ", " – ", " - ", " — ", limit = 2)
                        val title = parts.last().replace("“", "").replace("”", "").trim()
                        if (title.isBlank()) return@mapNotNull null
                        WebResult(audio, title, if (parts.size == 2) parts.first() else "",
                            ep.optInt("trackTimeMillis") / 1000, name, ep.optString("artworkUrl600").ifBlank { null }, direct = true)
                    }
                    expires = now + 3600000L
                }
                catalog
            }
            val words = Match.norm(query).split(' ').filter(String::isNotBlank)
            entries.filter { entry ->
                val text = Match.norm(entry.artist + " " + entry.title)
                words.isNotEmpty() && words.all(text::contains)
            }
        }
    }

    fun cancelSearch(): Int = synchronized(running) {
        val generation = gen.incrementAndGet()
        running.toList().forEach(Ytdlp::cancel)
        running.clear()
        generation
    }

    /** Все источники разом. [onResults] вызывается из фоновых потоков по мере ответа каждого источника. */
    fun searchAll(q: String, onResults: (source: String, results: List<WebResult>, error: String?) -> Unit, onDone: () -> Unit): List<Future<*>> {
        val my = cancelSearch()
        // Серые источники в «везде в интернете» — только включённые пользователем.
        val active = SOURCES.filter { GreyModules.isSourceEnabled(runCatching { App.instance }.getOrNull(), it.name) }
        val left = java.util.concurrent.atomic.AtomicInteger(active.size)
        if (active.isEmpty()) { onDone(); return emptyList() }
        return active.map { s ->
            pool.submit {
                val id = "ws-$my-${s.name}"
                synchronized(running) {
                    if (gen.get() != my) return@submit
                    running += id
                }
                processIds.set(id)
                // «Везде в интернете» — фоном: песня, которую включили, важнее.
                val r = runCatching { Ytdlp.inBackground { s.search(q) } }
                processIds.set(null)
                running -= id
                if (gen.get() != my) return@submit
                onResults(s.name, r.getOrDefault(emptyList()), r.exceptionOrNull()?.let { (it as? UserError)?.message ?: it.javaClass.simpleName })
                if (left.decrementAndGet() == 0) onDone()
            }
        }
    }

    /**
     * Дополнительные источники для «Слушать»/«Скачать» песни из каталога (Hitmotop/Muzofond/LightAudio/JioSaavn
     * идут отдельными быстрыми задачами в MusicSearch.kt без дублирования запросов).
     */
    val playbackSources: Map<String, (String) -> List<WebResult>> = linkedMapOf(
        "Rutube" to ::rutube,
        "PROMODJ" to ::promoDj,
        "Tunguska" to ::tunguska,
        "Русский архив" to ::russianArchive,
        "Википедия RU" to ::russianFiles,
        "Dailymotion" to ::dailymotion,
        "Hearthis" to ::hearthis,
        "The Current" to currentRadio,
        "KEXP" to kexp,
        "Free Music Archive" to ::freeMusic,
        "Musopen" to ::musopen,
        "Openverse" to ::openverse,
        "ccMixter" to ::ccMixter,
        "Scott Buckley" to ::buckley,
        "Bandcamp" to ::bandcamp,
        ARCHIVE to ::archive,
        NETLABELS to ::netlabels,
        "Live Music Archive" to ::liveMusic,
        "Wikimedia Commons" to ::commons,
        "Mixcloud" to ::mixcloud,
        "KUTX" to kutx,
        "KPSU" to kpsu,
    )

    internal fun playbackQueries(track: Track): List<String> =
        listOf(track.query, listOf(track.artist, Match.base(track.title)).filter(String::isNotBlank).joinToString(" "))
            .filter(String::isNotBlank).distinctBy(Match::norm)

    fun rankCandidates(t: Track, results: List<WebResult>) =
        Match.ranked(t, results.filter { TrackMatcher.sameVersion(t.title,it.title) && (!it.source.startsWith("PROMODJ") || fitsPromoDj(t, it)) }) { Triple(it.title, it.artist + " | " + it.title.substringBefore(" - ", ""), it.duration) }

    fun extraCandidates(t: Track): List<WebResult> {
        val q = t.query
        val jobs = listOf(::yandex, ::muzofond, ::lightaudio, ::jiosaavn, ::rutube, ::dailymotion, ::audius, ::hearthis, ::openverse, ::archive, ::netlabels, ::bandcamp, ::commons).map { f -> pool.submit<List<WebResult>> { runCatching { f(q) }.getOrDefault(emptyList()) } }
        // Ждём все площадки не дольше 6 с суммарно: медленная не задерживает остальных.
        val deadline = System.currentTimeMillis() + 6000
        val all = jobs.flatMap { j ->
            runCatching { j.get(maxOf(1, deadline - System.currentTimeMillis()), java.util.concurrent.TimeUnit.MILLISECONDS) }.getOrDefault(emptyList())
        }
        return rankCandidates(t, all)
    }

    /** Насколько результат похож на запрос: доля слов запроса, которые есть в названии/исполнителе. */
    fun relevance(q: String, r: WebResult): Double {
        val qw = Match.norm(q).split(' ').filter { it.length > 1 }.toSet()
        if (qw.isEmpty()) return 0.0
        val hay = Match.norm(r.title + " " + r.artist)
        val hit = qw.count { hay.contains(it) }
        var s = hit.toDouble() / qw.size
        val title = Match.norm(r.title)
        val qn = Match.norm(q)
        if (title.startsWith(qn) || qn.endsWith(title) && title.length > 3) s += 0.1
        // Все слова запроса в «Исполнитель — Название» — самое похожее на оригинал.
        if (Match.norm(r.artist + " " + r.title).let { hay2 -> qw.all { hay2.contains(it) } } && r.artist.isNotBlank()) s += 0.1
        // Ремиксы, миксы, каверы, концерты — ниже оригинала (если их не искали специально).
        if (Match.versionPenaltyWords(r.title, q).isNotEmpty()) s -= 0.35
        if (Match.isUncensored(r.title) && !Match.isUncensored(q)) s += 0.15 // без цензуры — выше
        if (r.views > 0) s += minOf(0.7, kotlin.math.log10(r.views.toDouble() + 1) / 10) // популярное (обычно оригинал) — выше
        if (r.duration in 1..59) s -= 0.3 // превью/отрывки
        if (r.duration > 600) s -= 0.25 // часовые сборники и миксы — ниже
        if (r.duration > 1200) s -= 0.2
        return s
    }

    // ---------------- Источники ----------------

    private fun fast(source: String, find: () -> List<NewPipeSource.Found>): List<WebResult>? =
        runCatching { find() }.getOrNull()?.takeIf { it.isNotEmpty() }?.take(10)?.map { WebResult(it.url, it.title, it.artist, it.durationSec, source) }

    private fun ytdlp(query: String, source: String): List<WebResult> {
        App.awaitReadyOrNull() ?: return emptyList()
        return Downloader.searchOrThrow(query, source, processIds.get()).map {
            WebResult(it.url, it.title, it.author.substringBefore(" | "), it.duration, source, views = it.views)
        }
    }

    fun yandex(q: String): List<WebResult> {
        val r = JSONObject(Http.get("https://api.music.yandex.net/search?type=track&page=0&text=" + Http.enc(q), timeoutMs = 4500))
            .optJSONObject("result")?.optJSONObject("tracks")?.optJSONArray("results") ?: return emptyList()
        return (0 until minOf(r.length(), 8)).mapNotNull { i ->
            val o = r.getJSONObject(i)
            val t = YandexSource.track(o)
            val link = YandexSource.link(o) ?: return@mapNotNull null
            WebResult(link, t.title, t.artist, t.durationSec, "Яндекс Музыка", t.cover)
        }
    }

    private fun rutube(q: String): List<WebResult> {
        val r = Http.json("https://rutube.ru/api/search/video/?query=" + Http.enc(q)).optJSONArray("results") ?: return emptyList()
        return (0 until minOf(r.length(), 8)).mapNotNull { i ->
            val o = r.getJSONObject(i)
            val url = o.optString("video_url").takeIf { it.startsWith("http") } ?: return@mapNotNull null
            WebResult(url, o.optString("title"), o.optJSONObject("author")?.optString("name").orEmpty(),
                o.optInt("duration"), "Rutube", o.optString("thumbnail_url").ifEmpty { null })
        }
    }

    private fun dailymotion(q: String): List<WebResult> {
        val o = Http.json("https://api.dailymotion.com/videos?limit=8&fields=title,duration,url,owner.screenname,thumbnail_240_url&search=" + Http.enc(q))
        val list = o.optJSONArray("list") ?: return emptyList()
        return (0 until list.length()).map { i ->
            val v = list.getJSONObject(i)
            WebResult(v.optString("url"), v.optString("title"), v.optString("owner.screenname"),
                v.optInt("duration"), "Dailymotion", v.optString("thumbnail_240_url").ifEmpty { null })
        }.filter { it.url.startsWith("http") }
    }

    /** Internet Archive: ищем записи, берём аудиофайлы, чьё название похоже на запрос. Ссылки — прямые на MP3. */
    // Metadata only. Audio is hosted by Internet Archive, CC BY-ND 3.0.
    private val society by lazy {
        val rows = App.instance.assets.open("tunguska.json").bufferedReader().use { JSONObject(it.readText()).getJSONArray("tracks") }
        (0 until rows.length()).map { i ->
            val row = rows.getJSONArray(i)
            val id = row.getString(3)
            val result = WebResult("https://archive.org/download/$id/" + row.getString(4), row.getString(1),
                row.getString(0), row.getInt(2), "Tunguska · CC BY-ND 3.0", "https://archive.org/services/img/$id",
                direct = true, pageUrl = "https://archive.org/details/$id")
            Match.norm(result.artist + " " + result.title) to result
        }
    }
    internal fun tunguska(q: String): List<WebResult> {
        val words = Match.norm(q).split(" ").filter { it.length > 1 }
        if (words.isEmpty()) return emptyList()
        return society.asSequence().filter { (name, _) -> words.all { it in name } }
            .map { it.second }.take(25).sortedByDescending { relevance(q, it) }.take(10).toList()
    }

    private fun promoDj(q: String) = parsePromoDj(Http.get(
        "https://promodj.com/search?mode=audio&results=1&searchfor=" + Http.enc(q), timeoutMs = 4200
    ))

    internal fun parsePromoDj(raw: String): List<WebResult> {
        val results = JSONObject(raw).optJSONArray("results") ?: return emptyList()
        return (0 until minOf(16, results.length())).mapNotNull { i ->
            val row = results.optJSONObject(i) ?: return@mapNotNull null
            val id = row.optString("kindID").toLongOrNull() ?: return@mapNotNull null
            if (row.optString("kind") != "file" || id <= 0) return@mapNotNull null
            val doc = Jsoup.parseBodyFragment(row.optString("html"))
            val heading = doc.selectFirst(".title a.invert[href]") ?: return@mapNotNull null
            val page = heading.attr("href")
            if (!page.startsWith("https://promodj.com/") || "/$id/" !in page) return@mapNotNull null
            val url = doc.selectFirst("a.player_standard_tool__downloads[href]")?.attr("href") ?: return@mapNotNull null
            if (!url.startsWith("https://promodj.com/download/$id/") ||
                !url.endsWith(".mp3", ignoreCase = true) || ".." in url.substringBeforeLast('/')) return@mapNotNull null
            val time = doc.selectFirst(".player_standard_tool__time")?.text()?.split(':') ?: return@mapNotNull null
            if (time.size != 2) return@mapNotNull null
            val minutes = time[0].toIntOrNull() ?: return@mapNotNull null
            val seconds = time[1].toIntOrNull() ?: return@mapNotNull null
            if (minutes !in 0..180 || seconds !in 0..59) return@mapNotNull null
            val duration = minutes * 60 + seconds
            val parts = heading.text().split(" - ", " — ", " – ", limit = 2)
            val title = parts.last().trim()
            if (title.isEmpty() || duration < 30) return@mapNotNull null
            val artist = if (parts.size == 2) parts.first().trim() else ""
            val rate = doc.selectFirst(".player_standard_tool__bitrate")?.text()?.toIntOrNull()
            val source = if (rate != null && rate in 64..320) "PROMODJ · $rate kbps" else "PROMODJ"
            WebResult(url, title, artist, duration, source, direct = true, pageUrl = page)
        }.distinctBy { it.url }
    }

    internal fun fitsPromoDj(t: Track, item: WebResult): Boolean =
        (if (t.durationSec > 0) kotlin.math.abs(t.durationSec - item.duration) <= 12 else item.duration <= 600) &&
            TrackMatcher.sameVersion(t.title, item.title)

    private fun russianArchive(q: String): List<WebResult> =
        if (q.none { it in 'А'..'я' || it == 'ё' || it == 'Ё' }) emptyList()
        else archiveSearch(q, "Русский архив", "AND (language:rus OR language:Russian OR language:ru)")

    private fun russianFiles(q: String): List<WebResult> =
        if (q.none { it in 'А'..'я' || it == 'ё' || it == 'Ё' }) emptyList()
        else wikiAudio(q, "ru.wikipedia.org", "Википедия RU")

    private fun freeMusic(q:String) = archiveSearch(q,"Free Music Archive","AND collection:freemusicarchive")
    private fun musopen(q:String) = archiveSearch(q,"Musopen","AND collection:musopen")
    private fun buckley(q:String):List<WebResult> {
        if (!q.contains("Scott Buckley",true)) return emptyList()
        val title=q.replace("Scott Buckley","",true).trim(' ','-','—')
        if(title.isBlank()) return emptyList()
        return parseBuckley(Http.get("https://www.scottbuckley.com.au/library/wp-json/wp/v2/posts?search="+Http.enc(title),timeoutMs=4000))
    }
    internal fun parseBuckley(raw:String):List<WebResult> {
        val posts=org.json.JSONArray(raw)
        val mp3=Regex("""https://www[.]scottbuckley[.]com[.]au/library/wp-content/uploads/[0-9]{4}/[0-9]{2}/sb_[a-zA-Z0-9_-]+[.]mp3""")
        return (0 until minOf(posts.length(),10)).mapNotNull { i ->
            val row=posts.optJSONObject(i) ?: return@mapNotNull null
            val page=row.optString("link").takeIf { it.startsWith("https://www.scottbuckley.com.au/library/") } ?: return@mapNotNull null
            val title=Jsoup.parse(row.optJSONObject("title")?.optString("rendered").orEmpty()).text()
            if(title.isBlank()) return@mapNotNull null
            val html=row.optJSONObject("content")?.optString("rendered") ?: return@mapNotNull null
            val audio=mp3.find(html)?.value ?: return@mapNotNull null
            WebResult(audio,title,"Scott Buckley",0,"Scott Buckley",direct=true,pageUrl=page)
        }.distinctBy { it.url }
    }

    private fun ccMixter(q:String) = parseMixter(Http.get(
        "https://ccmixter.org/api/query?f=json&limit=10&search="+Http.enc(q),timeoutMs=4000))
    internal fun parseMixter(raw:String):List<WebResult> {
        val data=org.json.JSONArray(raw)
        return (0 until minOf(10,data.length())).mapNotNull { i ->
            val row=data.optJSONObject(i) ?: return@mapNotNull null
            val files=row.optJSONArray("files") ?: return@mapNotNull null
            val url=(0 until files.length()).map { files.optJSONObject(it)?.optString("download_url").orEmpty() }
                .firstOrNull { it.startsWith("https://ccmixter.org/") && it.endsWith(".mp3",true) } ?: return@mapNotNull null
            val title=row.optString("upload_name").trim().ifBlank { return@mapNotNull null }
            WebResult(url,title,row.optString("user_real_name"),0,"ccMixter",direct=true)
        }.distinctBy { it.url }
    }
    private fun commons(q: String) = wikiAudio(q, "commons.wikimedia.org", "Wikimedia Commons")

    private fun wikiAudio(q: String, host: String, source: String): List<WebResult> {
        val endpoint = "https://$host/w/api.php?action=query&format=json&formatversion=2" +
            "&generator=search&gsrnamespace=6&gsrlimit=12&prop=imageinfo&iiprop=url%7Cmime%7Cmetadata" +
            "&gsrsearch=" + Http.enc("$q filetype:audio")
        val pages = JSONObject(Http.get(endpoint, timeoutMs = 5000,
            headers = mapOf("Api-User-Agent" to "SoundAura Android audio search"))).optJSONObject("query")
            ?.optJSONArray("pages") ?: return emptyList()
        return (0 until pages.length()).mapNotNull { i ->
            val page = pages.optJSONObject(i) ?: return@mapNotNull null
            val info = page.optJSONArray("imageinfo")?.optJSONObject(0) ?: return@mapNotNull null
            val url = info.optString("url")
            val mime = info.optString("mime")
            if (!url.startsWith("https://upload.wikimedia.org/") ||
                !(mime.startsWith("audio/") || mime == "application/ogg")) return@mapNotNull null
            val title = page.optString("title").removePrefix("File:").removePrefix("Файл:").substringBeforeLast('.').replace('_', ' ')
            if (title.isBlank()) return@mapNotNull null
            if (source == "Википедия RU") {
                val seconds = info.optJSONArray("metadata")?.let { data ->
                    (0 until data.length()).mapNotNull { data.optJSONObject(it) }
                        .firstOrNull { it.optString("name").lowercase() in setOf("length", "duration", "playtime_seconds") }
                        ?.optDouble("value", 0.0)?.toInt()
                } ?: 0
                if (seconds < 60) return@mapNotNull null
                return@mapNotNull WebResult(url, title, "", seconds, source, direct = true)
            }
            WebResult(url, title, "", 0, source, direct = true)
        }
    }

    private const val ARCHIVE = "Internet Archive"
    private const val NETLABELS = "Internet Archive Netlabels"

    private fun bandcamp(q: String): List<WebResult> {
        val url = "https://bandcamp.com/search?item_type=t&q=${Http.enc(q)}"
        return parseBandcamp(Http.get(url, timeoutMs = 3500))
    }

    internal fun parseBandcamp(html: String): List<WebResult> =
        Jsoup.parse(html).select(".searchresult").asSequence().mapNotNull { result ->
            val heading = result.selectFirst(".heading a[href]") ?: return@mapNotNull null
            val uri = runCatching { java.net.URI(heading.attr("href").trim()) }.getOrNull() ?: return@mapNotNull null
            val host = uri.host?.lowercase() ?: return@mapNotNull null
            val path = uri.rawPath.orEmpty()
            val title = heading.text().trim()
            if (uri.scheme != "https" || !host.endsWith(".bandcamp.com") || !path.startsWith("/track/") ||
                path == "/track/" || uri.userInfo != null || title.isBlank()) return@mapNotNull null
            val artist = result.selectFirst(".subhead")?.text().orEmpty().removePrefix("by ")
                .substringAfterLast(" by ").trim()
            WebResult("https://$host$path", title, artist, 0, "Bandcamp")
        }.distinctBy { it.url }.take(8).toList()

    private fun archive(q: String): List<WebResult> = archiveSearch(q, ARCHIVE, "AND NOT collection:(netlabels OR musopen OR freemusicarchive OR etree)")

    private fun liveMusic(q: String) = archiveSearch(q, "Live Music Archive",
        """AND collection:etree AND (format:"Flac" OR format:"VBR MP3") AND NOT access-restricted-item:true""", "etree")

    internal fun archiveTitle(source: String, title: String): String =
        if (source == "Live Music Archive" && "live" !in TrackMatcher.extractVersionTags(title))
            "$title (Live)" else title

    internal fun archiveAudio(files: org.json.JSONArray) = (0 until files.length()).mapNotNull { files.optJSONObject(it) }
        .filterNot { it.optBoolean("private") || it.optString("name").isBlank() ||
            it.optString("name").split('/').any { part -> part == ".." || part == "." } }
        .filter { it.optString("format").uppercase() in setOf("VBR MP3", "MP3", "128KBPS MP3", "64KBPS MP3", "OGG VORBIS", "FLAC", "AAC", "M4A") }
        .sortedByDescending { it.optString("format").equals("FLAC", true) }

    private fun netlabels(q: String): List<WebResult> = archiveSearch(q, NETLABELS, "AND collection:netlabels")

    private fun archiveSearch(q: String, source: String, collectionFilter: String, media: String = "audio"): List<WebResult> {
        val docs = JSONObject(Http.get(
            "https://archive.org/advancedsearch.php?rows=6&output=json&fl%5B%5D=identifier&fl%5B%5D=title&fl%5B%5D=creator&q=" +
                Http.enc("($q) AND mediatype:$media $collectionFilter"), timeoutMs = 3500,
        )).optJSONObject("response")?.optJSONArray("docs") ?: return emptyList()
        val ids = (0 until docs.length()).map { docs.getJSONObject(it).optString("identifier") }.filter { it.isNotEmpty() }
        val items = ids.map { id -> archivePool.submit<List<WebResult>> { runCatching { archiveItem(id, q, source) }.getOrDefault(emptyList()) } }
        val deadline = System.currentTimeMillis() + 6000
        return try {
            items.flatMap {
                runCatching { it.get(maxOf(1, deadline - System.currentTimeMillis()), java.util.concurrent.TimeUnit.MILLISECONDS) }
                    .getOrDefault(emptyList())
            }
        } finally {
            items.filterNot { it.isDone }.forEach { it.cancel(true) }
        }
    }

    private fun archiveItem(id: String, q: String, source: String): List<WebResult> {
        val m = JSONObject(Http.get("https://archive.org/metadata/$id", timeoutMs = 5000))
        val meta = m.optJSONObject("metadata") ?: JSONObject()
        if (m.optBoolean("is_dark") || meta.optBoolean("access-restricted-item")) return emptyList()
        val creator = meta.optString("creator")
        val files = m.optJSONArray("files") ?: return emptyList()
        val audio = archiveAudio(files)
        val cover = "https://archive.org/services/img/$id"
        val results = audio.map { f ->
            val name = f.optString("name")
            val title = f.optString("title").ifEmpty { name.substringAfterLast('/').substringBeforeLast('.') }
            WebResult(
                "https://archive.org/download/$id/" + name.split('/').joinToString("/") { android.net.Uri.encode(it) },
                archiveTitle(source, title), f.optString("creator").ifEmpty { f.optString("artist").ifEmpty { creator } },
                f.optString("length").toDoubleOrNull()?.toInt() ?: 0, source, cover, direct = true, pageUrl = "https://archive.org/details/$id",
            )
        }
        // В записи-сборнике десятки песен — оставляем похожие на запрос.
        return results.sortedByDescending { relevance(q, it) }.distinctBy { Match.streamKey(it.track()) }.take(3).filter { relevance(q, it) > 0.3 }
    }

    private fun hearthis(q: String) = HearthisSource.search(q).map {
        WebResult(it.url, it.title, it.artist, it.durationSec, "Hearthis", it.cover, direct = true)
    }

    private fun audius(q: String): List<WebResult> =
        AudiusSource.search(q).map {
            WebResult(it.url, it.title, it.artist, it.durationSec, it.source, it.cover, direct = true)
        }

    private fun openverse(q: String): List<WebResult> = parseOpenverse(
        Http.get(
            "https://api.openverse.org/v1/audio/?category=music&mature=false&page_size=10&q=" + Http.enc(q),
            timeoutMs = 3500,
        )
    )

    internal fun parseOpenverse(raw: String): List<WebResult> {
        val results = JSONObject(raw).optJSONArray("results") ?: return emptyList()
        return (0 until results.length()).flatMap { index ->
            val item = results.optJSONObject(index) ?: return@flatMap emptyList()
            val title = item.optString("title", "").trim()
            val page = item.optString("foreign_landing_url", "").takeIf { it.startsWith("https://") }
            if (title.isBlank() || page == null || item.optString("license", "") in setOf("", "null")) {
                return@flatMap emptyList()
            }
            val provider = when (item.optString("provider")) {
                "jamendo" -> "Openverse / Jamendo"
                "wikimedia" -> "Openverse / Wikimedia"
                else -> "Openverse"
            }
            val alternatives = item.optJSONArray("alt_files")
            val files = listOf(item) + (0 until (alternatives?.length() ?: 0)).mapNotNull {
                alternatives?.optJSONObject(it)
            }
            files.mapNotNull { file ->
                val url = file.optString("url", "")
                val codec = when (file.optString("filetype", "").lowercase()) {
                    "flac" -> "FLAC"
                    "wav" -> "WAV"
                    "opus" -> "Opus"
                    "ogg", "oga" -> "Ogg"
                    "m4a", "aac" -> "AAC"
                    "mp3" -> "MP3"
                    else -> ""
                }
                if (!url.startsWith("https://") || codec.isEmpty()) return@mapNotNull null
                WebResult(
                    url = url,
                    title = title,
                    artist = item.optString("creator", "").takeUnless { it == "null" }.orEmpty(),
                    duration = (item.optLong("duration").coerceAtLeast(0) / 1000).coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                    source = "$provider · $codec",
                    cover = item.optString("thumbnail").takeIf { it.startsWith("https://") },
                    direct = true,
                    pageUrl = page,
                )
            }.distinctBy { it.url }
        }
    }

    private fun mixcloud(q: String): List<WebResult> {
        val d = Http.json("https://api.mixcloud.com/search/?type=cloudcast&q=" + Http.enc(q)).optJSONArray("data") ?: return emptyList()
        return (0 until minOf(d.length(), 5)).map { i ->
            val c = d.getJSONObject(i)
            WebResult(c.optString("url"), c.optString("name"), c.optJSONObject("user")?.optString("name").orEmpty(),
                c.optInt("audio_length"), "Mixcloud", c.optJSONObject("pictures")?.optString("medium"))
        }.filter { it.url.startsWith("http") }
    }

    private fun hitmotop(q: String): List<WebResult> =
        HitmotopSource.search(q, 10).map { WebResult(it.url, it.title, it.artist, it.durationSec, "Hitmotop", it.cover, direct = true) }

    private fun muzofond(q: String): List<WebResult> =
        MuzofondSource.search(q, 10).map { WebResult(it.url, it.title, it.artist, it.durationSec, "Muzofond", it.cover, direct = true) }

    private fun lightaudio(q: String): List<WebResult> =
        LightAudioSource.search(q, 10).map { WebResult(it.url, it.title, it.artist, it.durationSec, "LightAudio", null, direct = true) }

    private fun jiosaavn(q: String): List<WebResult> =
        JioSaavnSource.search(q, 8).map { WebResult(it.url, it.title, it.artist, it.durationSec, "JioSaavn", it.cover, direct = true) }
}
