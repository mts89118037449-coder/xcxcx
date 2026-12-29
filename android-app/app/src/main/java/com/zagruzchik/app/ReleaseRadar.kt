package com.zagruzchik.app

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.graphics.Color
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Прозрачные «Новинки» и «Радар релизов» SoundAura (build 260).
 *
 * Главная идея — всегда понятно, за кем мы следим (подписки / любимое / история)
 * и почему появился каждый релиз. Даже на маленькой библиотеке экран не пустует:
 * свежие релизы отслеживаемых артистов (≤ 60 дней) строго отделены от чарта РФ и вкуса.
 * Источники работают без VPN: iTunes RU, Deezer, Apple Marketing Tools RSS RU.
 */
object ReleaseRadar {
    private const val CHANNEL_ID = "soundaura_releases"
    private const val CHANNEL_NAME = "Радар релизов"
    private const val NOTIFY_ID = 4208
    private const val PREFS_NAME = "soundaura_release_radar"
    private const val KEY_SEEN = "seen_keys"
    private const val KEY_FOLLOW = "follow"
    private const val KEY_MANUAL_FOLLOW = "manual_follow"
    private const val LOOKBACK_DAYS = 60
    private const val EXTENDED_LOOKBACK_DAYS = 180
    private const val LATEST_FALLBACK_LIMIT = 12
    private const val MAX_ARTISTS = 12
    private const val APPLE_RSS_RU_SONGS = "https://rss.marketingtools.apple.com/api/v2/ru/music/most-played/25/songs.json"

    data class ReleaseItem(
        val title: String,
        val artist: String,
        val cover: String?,
        val releaseDate: String,
        val track: Track,
        val single: Boolean = false,
    )

    enum class TrackedOrigin(val label: String) {
        FOLLOWED("Подписка"),
        FAVORITE("Любимое"),
        HISTORY("История"),
    }

    data class TrackedArtist(
        val name: String,
        val origin: TrackedOrigin,
    )

    enum class ReleaseReason(val label: String) {
        YOUR_ARTIST("Ваш артист"),
        FOLLOWED_ARTIST("Подписка"),
        SIMILAR_TASTE("Похоже на ваш вкус"),
        RU_CHART_NEW("Новинка чарта РФ"),
    }

    data class ReleaseEntry(
        val item: ReleaseItem,
        val reason: ReleaseReason,
        val reasonLabel: String = reason.label,
    )

    data class HomeSectionSummary(
        val title: String,
        val subtitle: String,
        val trackedCount: Int,
        val freshPersonalCount: Int,
        val chartNewCount: Int,
    )

    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val localReads = Executors.newSingleThreadExecutor()
    private val lookups = Executors.newFixedThreadPool(4)
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "sa-radar-io") }

    @Volatile private var cached: List<ReleaseItem> = emptyList()
    @Volatile private var cachedChart: List<ReleaseItem> = emptyList()
    @Volatile private var cachedLatest: List<ReleaseItem> = emptyList()
    @Volatile private var lastCheckedAt: Long = 0L
    @Volatile private var usedExtendedWindow: Boolean = false
    @Volatile private var usedLatestFallback: Boolean = false

    private val releaseSuffix = Regex("""(?i)\s*(?:[-–—:]\s*|[(\[])\s*(?:single|ep|сингл|мини-альбом)\s*[)\]]?$""")
    private val separators = Regex("""[^\p{L}\p{N}]+""")

    internal fun dedupeKey(artist: String, title: String): String {
        fun norm(raw: String) = raw.lowercase().replace('ё', 'е').replace(separators, " ").trim()
        val clean = java.text.Normalizer.normalize(title, java.text.Normalizer.Form.NFKC)
            .replace(Regex("""(?i)\s*(?:\[explicit]|\(explicit\)|🅴)\s*$"""), "")
        return norm(artist) + "|" + norm(clean.trim().replace(releaseSuffix, ""))
    }

    /** Парсит Deezer JSON (`/artist/{id}/albums` или `/search/album?q=`). */
    internal fun parseRecentDeezerAlbums(
        rawJson: String,
        artistName: String,
        cutoffIso: String,
    ): List<ReleaseItem> {
        if (rawJson.isBlank()) return emptyList()
        return runCatching {
            val data = JSONObject(rawJson).optJSONArray("data") ?: return emptyList()
            val out = ArrayList<ReleaseItem>()
            val seen = HashSet<String>()
            for (i in 0 until data.length()) {
                val o = data.optJSONObject(i) ?: continue
                val title = o.optString("title", "").trim()
                val releaseDate = o.optString("release_date", "").trim()
                if (title.isEmpty() || releaseDate.length < 10) continue
                val isoDate = releaseDate.take(10)
                if (cutoffIso.isNotEmpty() && isoDate < cutoffIso) continue

                val resolvedArtist = o.optJSONObject("artist")
                    ?.optString("name", "")
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?: artistName.trim().ifEmpty { "Неизвестный исполнитель" }

                val single = o.optString("record_type") in setOf("single", "ep") ||
                    releaseSuffix.containsMatchIn(title) || o.optInt("trackCount") == 1
                val key = editionKey(resolvedArtist, title, single)
                if (!seen.add(key)) continue

                val cover = listOf(
                    o.optString("cover_xl", ""),
                    o.optString("cover_big", ""),
                    o.optString("cover_medium", ""),
                    o.optString("cover", ""),
                ).firstOrNull { it.isNotBlank() && it != "null" }

                out += ReleaseItem(
                    title = title,
                    artist = resolvedArtist,
                    cover = cover,
                    releaseDate = isoDate,
                    track = Track(title = title, artist = resolvedArtist, durationSec = 0, cover = cover),
                    single = single,
                )
            }
            out.sortedByDescending { it.releaseDate }
        }.getOrDefault(emptyList())
    }

    /** Парсит iTunes Search API JSON (`entity=album`). */
    internal fun parseItunesAlbums(
        rawJson: String,
        artistName: String,
        cutoffIso: String = "",
    ): List<ReleaseItem> {
        if (rawJson.isBlank()) return emptyList()
        return runCatching {
            val results = JSONObject(rawJson).optJSONArray("results") ?: return emptyList()
            val artistNorm = artistName.trim().lowercase()
            val out = ArrayList<ReleaseItem>()
            val seen = HashSet<String>()
            for (i in 0 until results.length()) {
                val o = results.optJSONObject(i) ?: continue
                val title = o.optString("collectionName", "").trim()
                val releaseDate = o.optString("releaseDate", "").trim()
                if (title.isEmpty() || releaseDate.length < 10) continue
                val isoDate = releaseDate.take(10)
                if (cutoffIso.isNotEmpty() && isoDate < cutoffIso) continue

                val resolvedArtist = o.optString("artistName", "").trim()
                    .ifEmpty { artistName.trim().ifEmpty { "Неизвестный исполнитель" } }

                if (artistNorm.isNotEmpty()) {
                    val resNorm = resolvedArtist.lowercase()
                    if (!resNorm.contains(artistNorm) && !artistNorm.contains(resNorm)) continue
                }

                val single = o.optString("record_type") in setOf("single", "ep") ||
                    releaseSuffix.containsMatchIn(title) || o.optInt("trackCount") == 1
                val key = editionKey(resolvedArtist, title, single)
                if (!seen.add(key)) continue

                val cover = listOf(
                    o.optString("artworkUrl100", "").takeIf { it.isNotBlank() }?.replace("100x100bb", "600x600bb"),
                    o.optString("artworkUrl60", "").takeIf { it.isNotBlank() }?.replace("60x60bb", "600x600bb"),
                ).firstOrNull { !it.isNullOrBlank() && it != "null" }

                val url = o.optString("collectionViewUrl", "").trim().takeIf { it.isNotEmpty() }
                out += ReleaseItem(
                    title = title,
                    artist = resolvedArtist,
                    cover = cover,
                    releaseDate = isoDate,
                    track = Track(title = title, artist = resolvedArtist, durationSec = 0, cover = cover, url = url),
                    single = single,
                )
            }
            out.sortedByDescending { it.releaseDate }
        }.getOrDefault(emptyList())
    }

    /** Парсит Apple Marketing Tools RSS чарта РФ (`most-played/25/songs.json`). */
    internal fun parseAppleRssChart(rawJson: String, limit: Int = 18): List<ReleaseItem> {
        if (rawJson.isBlank()) return emptyList()
        return runCatching {
            val results = JSONObject(rawJson).optJSONObject("feed")?.optJSONArray("results") ?: return emptyList()
            val out = ArrayList<ReleaseItem>()
            val seen = HashSet<String>()
            for (i in 0 until results.length()) {
                if (out.size >= limit) break
                val o = results.optJSONObject(i) ?: continue
                val title = o.optString("name", "").trim()
                val artist = o.optString("artistName", "").trim()
                if (title.isEmpty() || artist.isEmpty()) continue
                val key = editionKey(artist, title, true)
                if (!seen.add(key)) continue
                val date = o.optString("releaseDate", "").trim().take(10)
                val cover = o.optString("artworkUrl100", "").trim()
                    .takeIf { it.isNotEmpty() && it != "null" }
                    ?.replace("100x100bb", "600x600bb")
                val url = o.optString("url", "").trim().takeIf { it.isNotEmpty() }
                out += ReleaseItem(
                    title = title,
                    artist = artist,
                    cover = cover,
                    releaseDate = date,
                    track = Track(title = title, artist = artist, durationSec = 0, cover = cover, url = url),
                    single = true,
                )
            }
            out
        }.getOrDefault(emptyList())
    }

    /**
     * Чистая классификация релизов на два прозрачных блока:
     * 1) личные новинки отслеживаемых артистов (≤ cutoffIso),
     * 2) свежее в чарте РФ и похожее на вкус.
     */
    internal fun classifyReleases(
        tracked: List<TrackedArtist>,
        personalItems: List<ReleaseItem>,
        chartItems: List<ReleaseItem>,
        cutoffIso: String,
    ): Pair<List<ReleaseEntry>, List<ReleaseEntry>> {
        val originByName = LinkedHashMap<String, TrackedOrigin>()
        tracked.forEach { t ->
            val k = t.name.trim().lowercase()
            if (k.isNotEmpty()) originByName.putIfAbsent(k, t.origin)
        }
        val names = originByName.keys

        fun matchedOrigin(artist: String): TrackedOrigin? {
            val full = artist.trim().lowercase()
            originByName[full]?.let { return it }
            val parts = full.split(Regex("""(?i)\s+(?:feat\.?|ft\.?|&|x)\s+|,\s+""")).map { it.trim() }
            return parts.firstNotNullOfOrNull { originByName[it] }
        }

        val personal = personalItems
            .distinctBy(::identity)
            .filter { cutoffIso.isEmpty() || it.releaseDate >= cutoffIso }
            .sortedByDescending { it.releaseDate }
            .map { item ->
                val origin = matchedOrigin(item.artist)
                val reason = if (origin == TrackedOrigin.FOLLOWED) ReleaseReason.FOLLOWED_ARTIST else ReleaseReason.YOUR_ARTIST
                val label = if (origin == TrackedOrigin.FOLLOWED) "Подписка" else "Ваш артист"
                ReleaseEntry(item, reason, label)
            }

        val personalIds = personal.mapTo(HashSet()) { identity(it.item) }
        val chart = chartItems
            .distinctBy(::identity)
            .filterNot { identity(it) in personalIds }
            .map { item ->
                val origin = matchedOrigin(item.artist)
                when {
                    origin == TrackedOrigin.FOLLOWED -> ReleaseEntry(item, ReleaseReason.FOLLOWED_ARTIST, "Подписка")
                    origin != null -> ReleaseEntry(item, ReleaseReason.YOUR_ARTIST, "Ваш артист")
                    names.isNotEmpty() && item.artist.trim().lowercase().let { a -> names.any { it in a || a in it } } ->
                        ReleaseEntry(item, ReleaseReason.SIMILAR_TASTE, "Похоже на ваш вкус")
                    else -> ReleaseEntry(item, ReleaseReason.RU_CHART_NEW, "Новинка чарта РФ")
                }
            }
        return personal to chart
    }

    /** Чистое построение списка отслеживаемых артистов (для JVM-тестов). */
    internal fun buildTrackedArtists(
        manualFollowed: Collection<String>,
        favoriteArtists: Collection<String>,
        historyArtists: Collection<String>,
        limit: Int = MAX_ARTISTS,
    ): List<TrackedArtist> {
        val out = ArrayList<TrackedArtist>()
        val seen = HashSet<String>()
        fun addAll(source: Collection<String>, origin: TrackedOrigin) {
            for (raw in source) {
                val clean = raw.trim()
                if (clean.isEmpty() || clean.equals("Скачано", true)) continue
                if (seen.add(clean.lowercase())) {
                    out += TrackedArtist(clean, origin)
                    if (out.size >= limit) return
                }
            }
        }
        addAll(manualFollowed, TrackedOrigin.FOLLOWED)
        if (out.size < limit) addAll(favoriteArtists, TrackedOrigin.FAVORITE)
        if (out.size < limit) addAll(historyArtists, TrackedOrigin.HISTORY)
        return out
    }

    /** Чистая сводка для карточки «Новинки» на главной странице. */
    internal fun buildHomeSummary(
        trackedCount: Int,
        freshPersonalCount: Int,
        chartNewCount: Int,
    ): HomeSectionSummary {
        val subtitle = when {
            trackedCount == 0 && chartNewCount > 0 ->
                "Артисты не выбраны · чарт РФ: $chartNewCount"
            trackedCount == 0 ->
                "Добавьте артистов — или откройте чарт РФ"
            freshPersonalCount > 0 ->
                "Следим за $trackedCount · новых: $freshPersonalCount"
            chartNewCount > 0 ->
                "Следим за $trackedCount · в чарте РФ: $chartNewCount"
            else ->
                "Следим за $trackedCount · ждём релизы"
        }
        return HomeSectionSummary(
            title = "Новинки",
            subtitle = subtitle,
            trackedCount = trackedCount,
            freshPersonalCount = freshPersonalCount,
            chartNewCount = chartNewCount,
        )
    }

    internal fun fetchArtistAlbumsItunes(artist: String): List<ReleaseItem> {
        val encoded = Http.enc(artist)
        val raw = runCatching {
            Http.get("https://itunes.apple.com/search?entity=album&country=ru&limit=15&term=$encoded", timeoutMs = 4500)
        }.getOrNull() ?: return emptyList()
        return parseItunesAlbums(raw, artist, cutoffIso = "")
    }

    private fun fetchRuChart(): List<ReleaseItem> {
        val raw = runCatching { Http.get(APPLE_RSS_RU_SONGS, timeoutMs = 4500) }.getOrNull() ?: return emptyList()
        return parseAppleRssChart(raw, limit = 18)
    }

    private fun cutoffIso(daysAgo: Int = LOOKBACK_DAYS): String {
        val cal = Calendar.getInstance()
        cal.add(Calendar.DAY_OF_YEAR, -daysAgo)
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.time)
    }

    private fun follows(ctx: Context): Set<String>? =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getStringSet(KEY_FOLLOW, null)?.toSet()

    private fun manualFollows(ctx: Context): Set<String> =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getStringSet(KEY_MANUAL_FOLLOW, emptySet()).orEmpty().toSet()

    /** Добавить любого исполнителя вручную (не обязательно иметь его в «Любимом»). */
    fun followArtist(ctx: Context, name: String) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val nextManual = manualFollows(ctx).filterNot { it.equals(clean, true) }.toMutableSet().apply { add(clean) }
        val nextFollow = (follows(ctx) ?: emptySet()).filterNot { it.equals(clean, true) }.toMutableSet().apply { add(clean) }
        prefs.edit()
            .putStringSet(KEY_MANUAL_FOLLOW, nextManual)
            .apply { if (follows(ctx) != null) putStringSet(KEY_FOLLOW, nextFollow) }
            .remove("checked")
            .apply()
        cached = emptyList()
        lastCheckedAt = 0L
    }

    /** Убрать исполнителя из ручных подписок. */
    fun unfollowArtist(ctx: Context, name: String) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val nextManual = manualFollows(ctx).filterNot { it.equals(clean, true) }.toSet()
        val existingFollow = follows(ctx)
        prefs.edit()
            .putStringSet(KEY_MANUAL_FOLLOW, nextManual)
            .apply {
                if (existingFollow != null) {
                    putStringSet(KEY_FOLLOW, existingFollow.filterNot { it.equals(clean, true) }.toSet())
                }
            }
            .remove("checked")
            .apply()
        cached = emptyList()
        lastCheckedAt = 0L
    }

    /** Прозрачный список всех исполнителей, за которыми сейчас следит Радар. */
    fun trackedArtists(ctx: Context): List<TrackedArtist> {
        val explicit = (manualFollows(ctx) + (follows(ctx) ?: emptySet()))
            .map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }
        val favs = Library.favorites
            .map { Library.mainArtist(it.artist).trim() }
            .filter { it.isNotEmpty() }
            .groupingBy { it }.eachCount()
            .entries.sortedByDescending { it.value }.map { it.key }
        val hist = History.all
            .filter { it.kind == Kind.MUSIC }
            .map { Library.mainArtist(it.track.artist).trim() }
            .filter { it.isNotEmpty() }
            .groupingBy { it }.eachCount()
            .entries.sortedByDescending { it.value }.map { it.key }
        return buildTrackedArtists(explicit, favs, hist, limit = MAX_ARTISTS)
    }

    /** Сводка для плитки/заголовка «Новинки» на главном экране (вызывается из MainActivity). */
    fun homeSectionModel(ctx: Context): HomeSectionSummary {
        val tracked = trackedArtists(ctx)
        val cutoff60 = cutoffIso(LOOKBACK_DAYS)
        val freshPersonal = cached.count { it.releaseDate >= cutoff60 }
        val chartCount = cachedChart.size
        return buildHomeSummary(tracked.size, freshPersonal, chartCount)
    }

    private fun artists(ctx: Context): List<String> =
        trackedArtists(ctx).map { it.name }

    internal fun editionKey(artist: String, title: String, single: Boolean) =
        dedupeKey(artist, title) + if (single) "|single" else ""

    private fun identity(item: ReleaseItem) = editionKey(item.artist, item.title, item.single)

    fun weeklyTracks(ctx: Context): List<Track> {
        val albums = News.releases.associateBy { editionKey(it.album.artist, it.album.title, it.album.isSingle) }
        return inbox(ctx).flatMap { release ->
            albums[identity(release)]?.tracks?.takeIf { it.isNotEmpty() } ?: listOf(release.track)
        }
    }

    fun unreadAsync(ctx: Context, callback: (Int) -> Unit) {
        val app = ctx.applicationContext
        localReads.execute {
            val count = unread(app)
            main.post { callback(count) }
        }
    }

    fun unread(ctx: Context): Int {
        val read = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getStringSet("read", emptySet()).orEmpty()
        return inbox(ctx).count { identity(it) !in read }
    }

    private fun promptAddArtist(a: Activity, onAdded: () -> Unit) {
        val input = EditText(a).apply {
            hint = "Например: Miyagi, Земфира, Linkin Park"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            isSingleLine = true
            setTextColor(AuraDesign.TEXT_PRIMARY)
            setHintTextColor(AuraDesign.TEXT_TERTIARY)
            setPadding(a.dp(16), a.dp(12), a.dp(16), a.dp(12))
        }
        MaterialAlertDialogBuilder(a)
            .setTitle("Отслеживать артиста")
            .setMessage("Добавьте любого исполнителя — его свежие синглы и альбомы будут появляться здесь.")
            .setView(input)
            .setPositiveButton("Добавить") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) {
                    followArtist(a, name)
                    onAdded()
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    @Volatile private var rankedArtists: Pair<Long, List<String>>? = null
    private fun topFavoriteArtists(limit: Int = MAX_ARTISTS): List<String> {
        val version = Library.version
        rankedArtists?.takeIf { it.first == version }?.let { return it.second.take(limit) }
        val fromFavorites = Library.favorites
            .map { it.artist.trim() }
            .filter { it.isNotEmpty() }
            .groupingBy { it }.eachCount()
            .entries.sortedByDescending { it.value }.map { it.key }.take(MAX_ARTISTS)
        if (fromFavorites.isNotEmpty()) {
            rankedArtists = version to fromFavorites
            return fromFavorites.take(limit)
        }
        return History.all
            .filter { it.kind == Kind.MUSIC }
            .map { it.track.artist.trim() }
            .filter { it.isNotEmpty() }
            .groupingBy { it }.eachCount()
            .entries.sortedByDescending { it.value }.map { it.key }.take(limit)
    }

    private fun fallbackFromNews(): List<ReleaseItem> = runCatching {
        News.releases.mapNotNull { rel ->
            val alb = rel.album
            val title = alb.title.trim()
            val artist = alb.artist.trim().ifEmpty { "Неизвестный исполнитель" }
            if (title.isEmpty()) return@mapNotNull null
            val date = alb.date?.trim()?.takeIf { it.length >= 4 } ?: alb.year?.trim().orEmpty()
            val track = rel.tracks.firstOrNull() ?: Track(title = title, artist = artist, durationSec = 0, cover = alb.cover)
            ReleaseItem(title = title, artist = artist, cover = alb.cover ?: track.cover, releaseDate = date, track = track, single = alb.isSingle)
        }
    }.getOrDefault(emptyList())

    private fun inbox(ctx: Context): List<ReleaseItem> = runCatching {
        val data = JSONArray(ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString("inbox", "[]") ?: "[]")
        recent((0 until data.length()).map { i ->
            val o = data.getJSONObject(i)
            val title = o.getString("title")
            val artist = o.getString("artist")
            val cover = o.optString("cover").takeIf { it.isNotEmpty() }
            ReleaseItem(
                title, artist, cover, o.getString("date"),
                Track(title, artist, cover = cover, url = o.optString("url").takeIf { it.isNotEmpty() }),
                o.optBoolean("single", releaseSuffix.containsMatchIn(title)),
            )
        }).distinctBy(::identity)
    }.getOrDefault(emptyList())

    @Synchronized private fun saveInbox(ctx: Context, releases: List<ReleaseItem>) {
        val data = JSONArray()
        (recent(releases) + inbox(ctx)).distinctBy(::identity)
            .sortedByDescending { it.releaseDate }.take(60).forEach { item ->
                data.put(
                    JSONObject().put("title", item.title).put("artist", item.artist)
                        .put("date", item.releaseDate).put("single", item.single).put("cover", item.cover.orEmpty())
                        .put("url", item.track.url.orEmpty())
                )
            }
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putString("inbox", data.toString()).apply()
    }

    fun checkDue(ctx: Context, onReady: () -> Unit = {}) {
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (now - prefs.getLong("checked", 0L) in 0L until 6 * 3600000L || artists(ctx).isEmpty()) return
        prefs.edit().putLong("checked", now).apply()
        checkAsync(ctx, notify = true) { onReady() }
    }

    internal fun recentFavorites(items: List<ReleaseItem>, names: Set<String>, since: String, today: String) =
        items.filter {
            it.releaseDate in since..today && (it.artist.trim().lowercase() in names ||
                it.artist.lowercase().split(Regex("""(?i)\s+(?:feat\.?|ft\.?|&|x)\s+|,\s+""")).any { part -> part.trim() in names })
        }

    private fun recent(items: List<ReleaseItem>) = recentFavorites(
        items,
        artists(App.instance).map { it.trim().lowercase() }.toSet(),
        cutoffIso(6),
        cutoffIso(0),
    )

    fun checkAsync(
        ctx: Context,
        notify: Boolean = true,
        forceRefresh: Boolean = false,
        onReady: (List<ReleaseItem>) -> Unit = {},
    ) {
        val app = ctx.applicationContext
        if (forceRefresh) {
            cached = emptyList()
            cachedChart = emptyList()
            cachedLatest = emptyList()
            lastCheckedAt = 0L
        } else if (cached.isNotEmpty() && System.currentTimeMillis() - lastCheckedAt < 10 * 60_000L) {
            val snap = cached
            main.post { onReady(snap) }
            return
        }

        io.execute {
            val tracked = trackedArtists(app).map { it.name }
            val chartFuture = lookups.submit<List<ReleaseItem>> { fetchRuChart() }
            val artistTasks = tracked.take(8).flatMap { artist ->
                listOf(
                    lookups.submit<List<ReleaseItem>> { fetchArtistAlbumsItunes(artist) },
                    lookups.submit<List<ReleaseItem>> {
                        val raw = fetchArtistAlbumsJson(artist).orEmpty()
                        parseRecentDeezerAlbums(raw, artist, cutoffIso = "")
                    },
                )
            }
            val mergedPersonal = artistTasks
                .flatMap { runCatching { it.get() }.getOrDefault(emptyList()) }
                .distinctBy(::identity)
                .sortedByDescending { it.releaseDate }

            val chartList = runCatching { chartFuture.get() }.getOrDefault(emptyList())
            val cutoff60 = cutoffIso(LOOKBACK_DAYS)
            val freshPersonal = mergedPersonal.filter { it.releaseDate >= cutoff60 }

            usedExtendedWindow = freshPersonal.isEmpty() && mergedPersonal.any { it.releaseDate >= cutoffIso(EXTENDED_LOOKBACK_DAYS) }
            usedLatestFallback = freshPersonal.isEmpty() && mergedPersonal.isNotEmpty()
            cachedLatest = mergedPersonal.take(LATEST_FALLBACK_LIMIT)
            cachedChart = chartList
            val deduped = (if (freshPersonal.isNotEmpty()) freshPersonal else fallbackFromNews().filter { it.releaseDate >= cutoff60 })
                .distinctBy(::identity)
                .sortedByDescending { it.releaseDate }

            if (mergedPersonal.isNotEmpty()) saveInbox(app, mergedPersonal)
            cached = if (deduped.isNotEmpty()) deduped else mergedPersonal.take(LATEST_FALLBACK_LIMIT)
            lastCheckedAt = System.currentTimeMillis()

            if (notify && mergedPersonal.isNotEmpty()) {
                val unseen = if (NotificationManagerCompat.from(app).areNotificationsEnabled()) {
                    filterAndMarkUnseen(app, recent(mergedPersonal))
                } else emptyList()
                if (unseen.isNotEmpty()) postReleaseNotification(app, unseen)
            }

            main.post { onReady(cached) }
        }
    }

    private fun fetchArtistAlbumsJson(artist: String): String? {
        val encoded = Http.enc(artist)
        val artistId = runCatching {
            val search = JSONObject(Http.get("https://api.deezer.com/search/artist?limit=1&q=$encoded", timeoutMs = 3500))
            search.optJSONArray("data")?.optJSONObject(0)?.optLong("id", 0L) ?: 0L
        }.getOrDefault(0L)
        if (artistId > 0L) {
            val raw = runCatching {
                Http.get("https://api.deezer.com/artist/$artistId/albums?limit=30", timeoutMs = 4500)
            }.getOrNull()
            if (!raw.isNullOrBlank()) return raw
        }
        return runCatching {
            Http.get("https://api.deezer.com/search/album?limit=15&q=$encoded", timeoutMs = 4500)
        }.getOrNull()
    }

    @Synchronized private fun filterAndMarkUnseen(ctx: Context, items: List<ReleaseItem>): List<ReleaseItem> {
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val seen = prefs.getStringSet(KEY_SEEN, emptySet())?.toMutableSet() ?: mutableSetOf()
        val identities = seen.mapNotNull { entry ->
            val parts = entry.split('|', limit = 3)
            if (parts.size != 3) null else if (parts[1] == "v14") parts[2]
            else editionKey(parts[1], parts[2], releaseSuffix.containsMatchIn(parts[2]))
        }.toMutableSet()
        val fresh = items.filter { identities.add(identity(it)) }
        if (fresh.isNotEmpty()) {
            fresh.forEach { seen += "${it.releaseDate}|v14|${identity(it)}" }
            prefs.edit().putStringSet(KEY_SEEN, seen.sortedDescending().take(200).toSet()).apply()
        }
        return fresh
    }

    private fun postReleaseNotification(ctx: Context, fresh: List<ReleaseItem>) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
                    nm.createNotificationChannel(
                        NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_DEFAULT).apply {
                            description = "Уведомления о свежих релизах отслеживаемых исполнителей"
                        }
                    )
                }
            }
            val first = fresh.first()
            val title = if (fresh.size == 1) "Новый релиз: ${first.artist}" else "Новых релизов: ${fresh.size}"
            val text = if (fresh.size == 1) "${first.title} (${first.releaseDate})"
            else fresh.take(3).joinToString(", ") { "${it.artist} — ${it.title}" }
            val smallIcon = ctx.applicationInfo.icon.takeIf { it != 0 } ?: android.R.drawable.ic_media_play
            val open = android.content.Intent(ctx, MainActivity::class.java)
                .putExtra("release_center", true)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val notif = NotificationCompat.Builder(ctx, CHANNEL_ID)
                .setContentIntent(
                    android.app.PendingIntent.getActivity(
                        ctx, NOTIFY_ID, open,
                        android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
                    )
                )
                .setSmallIcon(smallIcon)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build()
            NotificationManagerCompat.from(ctx).notify(NOTIFY_ID, notif)
        }
    }

    fun showSheet(a: Activity, snack: (String) -> Unit) = showSheet(a, snack, false)

    /** Прозрачный лист «Новинки» на базе AuraDesign: кого отслеживаем → личные релизы → чарт РФ и по вкусу. */
    fun showSheet(a: Activity, snack: (String) -> Unit, center: Boolean) {
        if (a.isFinishing || a.isDestroyed) return

        val fontBold = ResourcesCompat.getFont(a, R.font.onest_bold)
        val fontSemi = ResourcesCompat.getFont(a, R.font.onest_semibold)
        val fontMed = ResourcesCompat.getFont(a, R.font.onest_medium)
        val fontReg = ResourcesCompat.getFont(a, R.font.onest_regular)
        val accent = AuraDesign.accent(a)

        val (dlg, content) = AuraDesign.sheetShell(
            a = a,
            title = if (center) "Новинки и подписки" else "Новинки",
            subtitle = "Видно, за кем мы следим и почему появился каждый релиз",
            expandImmediately = true,
        )

        var showLatestArchive = false

        val body = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        val chipsHeader = TextView(a).apply {
            textSize = AuraDesign.SIZE_GROUP_LABEL
            setTextColor(AuraDesign.TEXT_GROUP)
            typeface = fontSemi
            letterSpacing = 0.06f
            setPadding(a.dp(4), a.dp(4), a.dp(4), a.dp(8))
        }
        val chipsRow = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val chipsScroll = HorizontalScrollView(a).apply {
            isHorizontalScrollBarEnabled = false
            addView(chipsRow)
        }
        body.addView(chipsHeader)
        body.addView(chipsScroll, LinearLayout.LayoutParams(-1, -2))

        val statusBanner = TextView(a).apply {
            textSize = 13.5f
            setTextColor(AuraDesign.TEXT_SECONDARY)
            typeface = fontReg
            setPadding(a.dp(4), a.dp(10), a.dp(4), a.dp(2))
        }
        body.addView(statusBanner)

        val listHost = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        body.addView(listHost, LinearLayout.LayoutParams(-1, -2))

        lateinit var reload: (Boolean) -> Unit

        fun renderChips(tracked: List<TrackedArtist>) {
            chipsHeader.text = "КОГО ОТСЛЕЖИВАЕМ (${tracked.size})"
            chipsRow.removeAllViews()
            tracked.forEachIndexed { idx, ta ->
                val isManual = ta.origin == TrackedOrigin.FOLLOWED
                val chip = LinearLayout(a).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = a.dp(38)
                    setPadding(a.dp(12), a.dp(6), a.dp(10), a.dp(6))
                    background = AuraDesign.glassCard(
                        a,
                        radiusDp = AuraDesign.RADIUS_PILL,
                        fill = if (isManual) ColorUtils.setAlphaComponent(accent, 0x3C) else AuraDesign.SURFACE_GLASS,
                        stroke = if (isManual) ColorUtils.setAlphaComponent(AuraDesign.ACCENT_LAVENDER, 0x88) else AuraDesign.STROKE_SUBTLE,
                    )
                    addView(TextView(a).apply {
                        text = "${ta.name} · ${ta.origin.label}"
                        textSize = 12.5f
                        setTextColor(AuraDesign.TEXT_PRIMARY)
                        typeface = fontMed
                        maxLines = 1
                    })
                    if (isManual) {
                        addView(TextView(a).apply {
                            text = "  ×"
                            textSize = 14f
                            setTextColor(AuraDesign.TEXT_SECONDARY)
                            typeface = fontBold
                        })
                        setOnClickListener {
                            unfollowArtist(a, ta.name)
                            reload(true)
                        }
                    }
                }
                chipsRow.addView(chip, LinearLayout.LayoutParams(-2, -2).apply {
                    if (idx > 0) marginStart = a.dp(8)
                })
            }
            val addChip = AuraDesign.pillButton(a, "+ Добавить артиста") {
                promptAddArtist(a) { reload(true) }
            }
            chipsRow.addView(addChip, LinearLayout.LayoutParams(-2, -2).apply {
                if (tracked.isNotEmpty()) marginStart = a.dp(8)
            })
        }

        fun buildReleaseCard(entry: ReleaseEntry, unreadSet: Set<String>): View {
            val item = entry.item
            val isUnread = center && identity(item) !in unreadSet
            return LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = a.dp(68)
                setPadding(a.dp(12), a.dp(10), a.dp(12), a.dp(10))
                isClickable = true
                isFocusable = true
                background = AuraDesign.rowRipple(a, AuraDesign.RADIUS_ROW)
                setOnClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                    Playback.playQueue(a, listOf(Playback.QItem(item.track)), 0, openScreen = true)
                    dlg.dismiss()
                }
                addView(ImageView(a).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    clipToOutline = true
                    outlineProvider = object : android.view.ViewOutlineProvider() {
                        override fun getOutline(v: View, o: android.graphics.Outline) {
                            o.setRoundRect(0, 0, v.width, v.height, a.dp(10).toFloat())
                        }
                    }
                    Images.intoTrack(this, Track(item.title, item.artist, cover = item.cover), R.drawable.ph_cover)
                }, LinearLayout.LayoutParams(a.dp(50), a.dp(50)))

                val col = LinearLayout(a).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(a.dp(12), 0, a.dp(8), 0)
                }
                col.addView(TextView(a).apply {
                    text = if (isUnread) "● ${item.title}" else item.title
                    textSize = 15.5f
                    setTextColor(AuraDesign.TEXT_PRIMARY)
                    typeface = fontSemi
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                col.addView(TextView(a).apply {
                    text = listOfNotNull(item.artist, item.releaseDate.takeIf { it.isNotBlank() }).joinToString(" · ")
                    textSize = 13f
                    setTextColor(AuraDesign.TEXT_SECONDARY)
                    typeface = fontReg
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, a.dp(2), 0, 0)
                })
                val badgeFill = when (entry.reason) {
                    ReleaseReason.FOLLOWED_ARTIST -> ColorUtils.setAlphaComponent(accent, 0x45)
                    ReleaseReason.YOUR_ARTIST -> ColorUtils.setAlphaComponent(AuraDesign.accent2(a), 0x3A)
                    ReleaseReason.SIMILAR_TASTE -> ColorUtils.setAlphaComponent(AuraDesign.coverTone(a, 2), 0x30)
                    ReleaseReason.RU_CHART_NEW -> 0x22FFFFFF
                }
                col.addView(TextView(a).apply {
                    text = entry.reasonLabel
                    textSize = 11.5f
                    setTextColor(AuraDesign.TEXT_PRIMARY)
                    typeface = fontMed
                    setPadding(a.dp(8), a.dp(2), a.dp(8), a.dp(2))
                    background = AuraDesign.glassCard(a, AuraDesign.RADIUS_PILL, badgeFill, AuraDesign.STROKE_SOFT, 1f)
                }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = a.dp(4) })
                addView(col, LinearLayout.LayoutParams(0, -2, 1f))
                addView(TextView(a).apply {
                    text = "▶"
                    textSize = 15f
                    setTextColor(AuraDesign.readableAccent(a))
                    typeface = fontBold
                })
            }
        }

        fun renderContent(loading: Boolean = false) {
            val tracked = trackedArtists(a)
            renderChips(tracked)
            val prefs = a.getSharedPreferences(PREFS_NAME, 0)
            val read = prefs.getStringSet("read", emptySet()).orEmpty()
            val sourcePersonal = if (showLatestArchive) cachedLatest else cached
            val (personalEntries, chartEntries) = classifyReleases(
                tracked = tracked,
                personalItems = sourcePersonal,
                chartItems = cachedChart,
                cutoffIso = if (showLatestArchive) "" else cutoffIso(LOOKBACK_DAYS),
            )
            val summary = buildHomeSummary(tracked.size, personalEntries.size, chartEntries.size)
            val smallLibNote = if (tracked.size < 5) {
                " · Пока в библиотеке немного артистов, поэтому ниже добавили свежий чарт РФ."
            } else ""
            statusBanner.text = if (loading) "Проверяем свежие релизы без VPN…" else summary.subtitle + smallLibNote

            listHost.removeAllViews()
            if (loading && personalEntries.isEmpty() && chartEntries.isEmpty()) {
                AuraSkeleton.fill(listHost, 4)
                return
            }

            if (center && personalEntries.isNotEmpty()) {
                prefs.edit().putStringSet("read", personalEntries.map { identity(it.item) }.toSet()).apply()
                NotificationManagerCompat.from(a).cancel(NOTIFY_ID)
                (a as? MainActivity)?.updateReleaseBadge()
            }

            // Секция 1: От ваших исполнителей (строго отделена от чарта РФ).
            listHost.addView(AuraDesign.sectionTitle(a, if (showLatestArchive) "Последние релизы артистов" else "От ваших исполнителей"))
            if (personalEntries.isEmpty()) {
                val emptyBox = AuraDesign.groupContainer(a).apply {
                    setPadding(a.dp(16), a.dp(14), a.dp(16), a.dp(14))
                }
                emptyBox.addView(TextView(a).apply {
                    text = if (tracked.isEmpty()) {
                        "Пока нет отслеживаемых артистов. Добавьте любимых исполнителей вручную — мы будем показывать их новые треки."
                    } else {
                        "За последние 60 дней у отслеживаемых артистов новых релизов нет."
                    }
                    textSize = 14f
                    setTextColor(AuraDesign.TEXT_SECONDARY)
                    typeface = fontReg
                })
                val btns = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
                btns.addView(AuraDesign.pillButton(a, "Добавить артиста") {
                    promptAddArtist(a) { reload(true) }
                }, LinearLayout.LayoutParams(0, -2, 1f))
                if (cachedLatest.isNotEmpty()) {
                    btns.addView(AuraDesign.pillButton(a, "Последние релизы") {
                        showLatestArchive = true
                        renderContent(false)
                    }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = a.dp(8) })
                }
                emptyBox.addView(btns, LinearLayout.LayoutParams(-1, -2).apply { topMargin = a.dp(12) })
                listHost.addView(emptyBox)
            } else {
                val group = AuraDesign.groupContainer(a)
                personalEntries.forEachIndexed { idx, entry ->
                    group.addView(buildReleaseCard(entry, read))
                    if (idx < personalEntries.lastIndex) group.addView(AuraDesign.divider(a, 74))
                }
                listHost.addView(group)
            }

            // Секция 2: Свежее в чарте РФ и по вкусу.
            if (chartEntries.isNotEmpty()) {
                listHost.addView(AuraDesign.sectionTitle(a, "Свежее в чарте РФ и по вкусу"))
                val chartGroup = AuraDesign.groupContainer(a)
                chartEntries.forEachIndexed { idx, entry ->
                    chartGroup.addView(buildReleaseCard(entry, read))
                    if (idx < chartEntries.lastIndex) chartGroup.addView(AuraDesign.divider(a, 74))
                }
                listHost.addView(chartGroup)
            }
        }

        reload = { force ->
            showLatestArchive = false
            renderContent(loading = true)
            checkAsync(a, notify = false, forceRefresh = force) {
                if (!dlg.isShowing || a.isFinishing || a.isDestroyed) return@checkAsync
                renderContent(loading = false)
                if (force && !center) snack("Новинки обновлены")
            }
        }

        val maxH = (a.resources.displayMetrics.heightPixels * 0.68f).toInt()
        val scroll = ScrollView(a).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(body)
        }
        content.addView(scroll, LinearLayout.LayoutParams(-1, maxH))

        val refreshBtn = AuraDesign.primaryButton(a, "Обновить новинки") {
            reload(true)
        }
        content.addView(refreshBtn, LinearLayout.LayoutParams(-1, -2).apply { topMargin = a.dp(12) })

        dlg.show()
        body.post {
            if (!dlg.isShowing) return@post
            val freshCache = (cached.isNotEmpty() || cachedChart.isNotEmpty()) &&
                System.currentTimeMillis() - lastCheckedAt < 10 * 60_000L
            if (freshCache) renderContent(loading = false) else reload(false)
        }
    }
}
