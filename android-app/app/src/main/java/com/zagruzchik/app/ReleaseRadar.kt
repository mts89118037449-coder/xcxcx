package com.zagruzchik.app

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.res.ResourcesCompat
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.Executors

/**
 * «Радар релизов» — отслеживает свежие альбомы и синглы любимых артистов через Deezer и iTunes Search API
 * и присылает аккуратное уведомление при выходе новинок.
 */
object ReleaseRadar {
    private const val CHANNEL_ID = "soundaura_releases"
    private const val CHANNEL_NAME = "Радар релизов"
    private const val NOTIFY_ID = 4208
    private const val PREFS_NAME = "soundaura_release_radar"
    private const val KEY_SEEN = "seen_keys"
    private const val LOOKBACK_DAYS = 30
    private const val EXTENDED_LOOKBACK_DAYS = 180
    private const val LATEST_FALLBACK_LIMIT = 12
    private const val MAX_ARTISTS = 6

    data class ReleaseItem(
        val title: String,
        val artist: String,
        val cover: String?,
        val releaseDate: String,
        val track: Track,
        val single:Boolean = false,
    )

    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val localReads = Executors.newSingleThreadExecutor()
    private val lookups = Executors.newFixedThreadPool(3)
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "sa-radar-io") }

    @Volatile private var cached: List<ReleaseItem> = emptyList()
    @Volatile private var lastCheckedAt: Long = 0L
    @Volatile private var usedExtendedWindow: Boolean = false
    @Volatile private var usedLatestFallback: Boolean = false

    private val releaseSuffix = Regex("""(?i)\s*(?:[-–—:]\s*|[(\[])\s*(?:single|ep|сингл|мини-альбом)\s*[)\]]?$""")
    private val separators = Regex("""[^\p{L}\p{N}]+""")
    internal fun dedupeKey(artist: String, title: String): String {
        fun norm(raw: String) = raw.lowercase().replace('ё', 'е').replace(separators, " ").trim()
        val clean = java.text.Normalizer.normalize(title, java.text.Normalizer.Form.NFKC)
            .replace(Regex("""(?i)\s*(?:\[explicit]|\(explicit\)|🅴)\s*$"""),"")
        return norm(artist) + "|" + norm(clean.trim().replace(releaseSuffix, ""))
    }

    /**
     * Парсит JSON-ответ Deezer (`/artist/{id}/albums` или `/search/album?q=`)
     * и возвращает релизы с `release_date >= cutoffIso` (формат `YYYY-MM-DD`).
     */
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

                val single = o.optString("record_type") in setOf("single","ep") ||
                    releaseSuffix.containsMatchIn(title) || o.optInt("trackCount")==1
                val key = editionKey(resolvedArtist,title,single)
                if (!seen.add(key)) continue

                val cover = listOf(
                    o.optString("cover_xl", ""),
                    o.optString("cover_big", ""),
                    o.optString("cover_medium", ""),
                    o.optString("cover", ""),
                ).firstOrNull { it.isNotBlank() && it != "null" }

                val track = Track(
                    title = title,
                    artist = resolvedArtist,
                    durationSec = 0,
                    cover = cover,
                )
                out += ReleaseItem(
                    title = title,
                    artist = resolvedArtist,
                    cover = cover,
                    releaseDate = isoDate,
                    track = track, single = single,
                )
            }
            out.sortedByDescending { it.releaseDate }
        }.getOrDefault(emptyList())
    }

    /**
     * Парсит JSON-ответ iTunes Search API (`entity=album`) в список [ReleaseItem].
     * Чистая функция без сетевых вызовов — легко покрывается JVM-тестами.
     */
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

                val single = o.optString("record_type") in setOf("single","ep") ||
                    releaseSuffix.containsMatchIn(title) || o.optInt("trackCount")==1
                val key = editionKey(resolvedArtist,title,single)
                if (!seen.add(key)) continue

                val cover = listOf(
                    o.optString("artworkUrl100", "").takeIf { it.isNotBlank() }?.replace("100x100bb", "600x600bb"),
                    o.optString("artworkUrl60", "").takeIf { it.isNotBlank() }?.replace("60x60bb", "600x600bb"),
                ).firstOrNull { !it.isNullOrBlank() && it != "null" }

                val url = o.optString("collectionViewUrl", "").trim().takeIf { it.isNotEmpty() }
                val track = Track(
                    title = title,
                    artist = resolvedArtist,
                    durationSec = 0,
                    cover = cover,
                    url = url,
                )
                out += ReleaseItem(
                    title = title,
                    artist = resolvedArtist,
                    cover = cover,
                    releaseDate = isoDate,
                    track = track, single = single,
                )
            }
            out.sortedByDescending { it.releaseDate }
        }.getOrDefault(emptyList())
    }

    internal fun fetchArtistAlbumsItunes(artist: String): List<ReleaseItem> {
        val encoded = Http.enc(artist)
        val raw = runCatching {
            Http.get("https://itunes.apple.com/search?entity=album&limit=15&term=$encoded", timeoutMs = 4500)
        }.getOrNull() ?: return emptyList()
        return parseItunesAlbums(raw, artist, cutoffIso = "")
    }

    private fun cutoffIso(daysAgo: Int = LOOKBACK_DAYS): String {
        val cal = Calendar.getInstance()
        cal.add(Calendar.DAY_OF_YEAR, -daysAgo)
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.time)
    }

    private fun follows(ctx: Context) = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        .getStringSet("follow", null)?.toSet()
    private fun artists(ctx: Context): List<String> = follows(ctx)?.sorted()
        ?: topFavoriteArtists().takeIf { Library.hasFavorites() }.orEmpty()
    internal fun editionKey(artist:String,title:String,single:Boolean) =
        dedupeKey(artist,title) + if(single) "|single" else ""
    private fun identity(item: ReleaseItem) = editionKey(item.artist,item.title,item.single)
    fun weeklyTracks(ctx: Context): List<Track> {
        val albums = News.releases.associateBy { editionKey(it.album.artist,it.album.title,it.album.isSingle) }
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
    private fun subscriptions(a: Activity, changed: () -> Unit) {
        val selected = artists(a).toMutableSet()
        val names = (selected + Library.favorites.map { it.artist.trim() }).filter { it.isNotEmpty() }.distinctBy { it.lowercase() }
        if (names.isEmpty()) { a.auraSnack("Сначала добавьте трек в любимое"); return }
        com.google.android.material.dialog.MaterialAlertDialogBuilder(a)
            .setTitle("Исполнители · до 12")
            .setMultiChoiceItems(names.toTypedArray(), names.map { it in selected }.toBooleanArray()) { dialog, i, on ->
                if (!on) selected.remove(names[i])
                else if (selected.size < 12) selected.add(names[i])
                else (dialog as? androidx.appcompat.app.AlertDialog)?.listView?.setItemChecked(i, false)
            }.setPositiveButton("Сохранить") { _, _ ->
                a.getSharedPreferences(PREFS_NAME, 0).edit().putStringSet("follow", selected.toSet()).remove("checked").apply()
                cached = emptyList()
                changed()
            }.setNeutralButton("Автовыбор") { _, _ ->
                a.getSharedPreferences(PREFS_NAME, 0).edit().remove("follow").remove("checked").apply()
                cached = emptyList()
                changed()
            }.setNegativeButton("Отмена", null).show()
    }

    @Volatile private var rankedArtists: Pair<Long,List<String>>? = null
    private fun topFavoriteArtists(limit: Int = MAX_ARTISTS): List<String> {
        val version = Library.version
        rankedArtists?.takeIf { it.first == version }?.let { return it.second.take(limit) }
        val fromFavorites = Library.favorites
            .map { it.artist.trim() }
            .filter { it.isNotEmpty() }
            .groupingBy { it }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .map { it.key }
            .take(MAX_ARTISTS)
        if (fromFavorites.isNotEmpty()) {
            rankedArtists = version to fromFavorites
            return fromFavorites.take(limit)
        }

        val fromHistoryMusic = History.all
            .filter { it.kind == Kind.MUSIC }
            .map { it.track.artist.trim() }
            .filter { it.isNotEmpty() }
            .groupingBy { it }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .map { it.key }
            .take(limit)
        if (fromHistoryMusic.isNotEmpty()) return fromHistoryMusic

        return History.all
            .map { it.track.artist.trim() }
            .filter { it.isNotEmpty() }
            .groupingBy { it }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .map { it.key }
            .take(limit)
    }

    private fun fallbackFromNews(): List<ReleaseItem> = runCatching {
        News.releases.mapNotNull { rel ->
            val alb = rel.album
            val title = alb.title.trim()
            val artist = alb.artist.trim().ifEmpty { "Неизвестный исполнитель" }
            if (title.isEmpty()) return@mapNotNull null
            val date = alb.date?.trim()?.takeIf { it.length >= 4 }
                ?: alb.year?.trim()?.takeIf { it.isNotEmpty() }
                ?: ""
            val track = rel.tracks.firstOrNull() ?: Track(
                title = title,
                artist = artist,
                durationSec = 0,
                cover = alb.cover,
            )
            ReleaseItem(
                title = title,
                artist = artist,
                cover = alb.cover ?: track.cover,
                releaseDate = date,
                track = track, single = alb.isSingle,
            )
        }
    }.getOrDefault(emptyList())

    private fun inbox(ctx: Context): List<ReleaseItem> = runCatching {
        val data = org.json.JSONArray(ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString("inbox", "[]") ?: "[]")
        recent((0 until data.length()).map { i ->
            val o = data.getJSONObject(i)
            val title = o.getString("title")
            val artist = o.getString("artist")
            val cover = o.optString("cover").takeIf { it.isNotEmpty() }
            ReleaseItem(title, artist, cover, o.getString("date"),
                Track(title, artist, cover = cover, url = o.optString("url").takeIf { it.isNotEmpty() }),o.optBoolean("single",releaseSuffix.containsMatchIn(title)))
        }).distinctBy(::identity)
    }.getOrDefault(emptyList())

    @Synchronized private fun saveInbox(ctx: Context, releases: List<ReleaseItem>) {
        val data = org.json.JSONArray()
        (recent(releases) + inbox(ctx)).distinctBy(::identity)
            .sortedByDescending { it.releaseDate }.take(60).forEach { item ->
                data.put(JSONObject().put("title", item.title).put("artist", item.artist)
                    .put("date", item.releaseDate).put("single",item.single).put("cover", item.cover.orEmpty())
                    .put("url", item.track.url.orEmpty()))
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
        items.filter { it.releaseDate in since..today && (it.artist.trim().lowercase() in names ||
            it.artist.lowercase().split(Regex("""(?i)\s+(?:feat\.?|ft\.?|&|x)\s+|,\s+""")).any { part -> part.trim() in names }) }

    private fun recent(items: List<ReleaseItem>) = recentFavorites(items,
        artists(App.instance).map { it.trim().lowercase() }.toSet(),
        cutoffIso(6), cutoffIso(0))

    fun checkAsync(
        ctx: Context,
        notify: Boolean = true,
        forceRefresh: Boolean = false,
        onReady: (List<ReleaseItem>) -> Unit = {},
    ) {
        val app = ctx.applicationContext
        if (forceRefresh) {
            cached = emptyList()
            lastCheckedAt = 0L
        } else if (cached.isNotEmpty() && System.currentTimeMillis() - lastCheckedAt < 10 * 60_000L) {
            val snap = cached
            main.post { onReady(snap) }
            return
        }

        io.execute {
            if (!forceRefresh && cached.isNotEmpty() && System.currentTimeMillis() - lastCheckedAt < 600000L) {
                val snapshot = cached
                main.post { onReady(snapshot) }
                return@execute
            }
            val artists = if (notify || follows(app) != null) artists(app) else topFavoriteArtists(MAX_ARTISTS)
            val tasks = artists.flatMap { artist ->
                listOf(
                    lookups.submit<List<ReleaseItem>> { fetchArtistAlbumsItunes(artist) },
                    lookups.submit<List<ReleaseItem>> {
                        val raw = fetchArtistAlbumsJson(artist).orEmpty()
                        parseRecentDeezerAlbums(raw, artist, cutoffIso = "")
                    }
                )
            }
            val allArtistReleases = tasks.flatMap { task -> runCatching { task.get() }.getOrDefault(emptyList()) }
            if (allArtistReleases.isEmpty() && notify) {
                app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().remove("checked").apply()
            }

            val mergedArtistReleases = allArtistReleases
                .distinctBy(::identity)
                .sortedByDescending { it.releaseDate }

            val cutoff30 = cutoffIso(LOOKBACK_DAYS)
            val collected = ArrayList<ReleaseItem>()
            collected.addAll(mergedArtistReleases.filter { it.releaseDate >= cutoff30 })

            var widened = false
            var latestFallback = false
            if (collected.isEmpty() && mergedArtistReleases.isNotEmpty()) {
                val cutoff180 = cutoffIso(EXTENDED_LOOKBACK_DAYS)
                collected.addAll(mergedArtistReleases.filter { it.releaseDate >= cutoff180 })
                if (collected.isNotEmpty()) widened = true
            }

            if (collected.isEmpty() && mergedArtistReleases.isNotEmpty()) {
                collected.addAll(mergedArtistReleases.take(LATEST_FALLBACK_LIMIT))
                latestFallback = true
            }

            if (collected.isEmpty() && !notify && follows(app) == null) {
                collected.addAll(fallbackFromNews())
            }

            val deduped = collected
                .distinctBy(::identity)
                .sortedByDescending { it.releaseDate }

            usedExtendedWindow = widened
            usedLatestFallback = latestFallback
            saveInbox(app, mergedArtistReleases)
            cached = deduped
            lastCheckedAt = System.currentTimeMillis()

            if (notify && deduped.isNotEmpty()) {
                val unseen = if (NotificationManagerCompat.from(app).areNotificationsEnabled()) filterAndMarkUnseen(app, recent(mergedArtistReleases)) else emptyList()
                if (unseen.isNotEmpty()) {
                    postReleaseNotification(app, unseen)
                }
            }

            main.post { onReady(deduped) }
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
            if (parts.size != 3) null else if(parts[1]=="v14") parts[2]
            else editionKey(parts[1],parts[2],releaseSuffix.containsMatchIn(parts[2]))
        }.toMutableSet()
        val fresh = items.filter { item ->
            identities.add(identity(item))
        }
        if (fresh.isNotEmpty()) {
            fresh.forEach { item ->
                seen += "${item.releaseDate}|v14|${identity(item)}"
            }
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
                            description = "Уведомления о свежих релизах любимых исполнителей"
                        }
                    )
                }
            }
            val first = fresh.first()
            val title = if (fresh.size == 1) {
                "Новый релиз: ${first.artist}"
            } else {
                "Новых релизов: ${fresh.size}"
            }
            val text = if (fresh.size == 1) {
                "${first.title} (${first.releaseDate})"
            } else {
                fresh.take(3).joinToString(", ") { "${it.artist} — ${it.title}" }
            }
            val smallIcon = ctx.applicationInfo.icon.takeIf { it != 0 } ?: android.R.drawable.ic_media_play
            val open = android.content.Intent(ctx, MainActivity::class.java)
                .putExtra("release_center", true)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val notif = NotificationCompat.Builder(ctx, CHANNEL_ID)
                .setContentIntent(android.app.PendingIntent.getActivity(ctx, NOTIFY_ID, open,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE))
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

    fun showSheet(a: Activity, snack: (String) -> Unit, center: Boolean) {
        if (a.isFinishing || a.isDestroyed) return

        val dlg = BottomSheetDialog(a)
        val muted = 0xFFA8A4B8.toInt()
        val fontBold = ResourcesCompat.getFont(a, R.font.onest_bold)
        val fontSemi = ResourcesCompat.getFont(a, R.font.onest_semibold)
        val fontMed = ResourcesCompat.getFont(a, R.font.onest_medium)

        val root = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(20), 0, a.dp(20), a.dp(22))
        }
        root.addView(glassDragHandle(a))
        root.addView(TextView(a).apply {
            text = if (center) "Уведомления" else "Радар релизов"
            textSize = 20f
            setTextColor(Color.WHITE)
            typeface = fontBold
        })
        val subtitleView = TextView(a).apply {
            text = "Свежие синглы и альбомы ваших любимых исполнителей"
            textSize = 13f
            setTextColor(muted)
            setPadding(0, a.dp(4), 0, a.dp(14))
        }
        root.addView(subtitleView)
        if (center) root.addView(TextView(a).apply {
            text = "Подписки на исполнителей  ›"
            textSize = 15f
            setTextColor(0xFFD6BFFF.toInt())
            setPadding(0, a.dp(10), 0, a.dp(16))
            setOnClickListener { subscriptions(a) { dlg.dismiss(); showSheet(a, snack, true) } }
        })

        val loadingBox = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, a.dp(18), 0, a.dp(18))
            visibility = View.GONE
        }
        val spinner = ProgressBar(a).apply {
            isIndeterminate = true
        }
        loadingBox.addView(spinner, LinearLayout.LayoutParams(a.dp(22), a.dp(22)).apply {
            marginEnd = a.dp(10)
        })
        val loadingText = TextView(a).apply {
            text = "Проверяем новинки…"
            textSize = 13.5f
            setTextColor(muted)
            typeface = fontMed
        }
        loadingBox.addView(loadingText)
        root.addView(loadingBox)

        val statusView = TextView(a).apply {
            text = ""
            textSize = 13.5f
            setTextColor(muted)
            typeface = fontMed
            gravity = Gravity.CENTER
            setPadding(0, a.dp(18), 0, a.dp(18))
            visibility = View.GONE
        }
        root.addView(statusView)

        val listScroll = ScrollView(a).apply { isVerticalScrollBarEnabled = false }
        val listHost = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        listScroll.addView(listHost)
        root.addView(listScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, a.dp(340)))

        fun showLoading(msg: String) {
            loadingText.text = msg
            loadingBox.visibility = View.VISIBLE
            statusView.visibility = View.GONE
            listScroll.visibility = View.GONE
        }

        var renderId = 0
        fun display(all: List<ReleaseItem>, artistCount: Int) {
            val pass = ++renderId
            val items = all
            val prefs = a.getSharedPreferences(PREFS_NAME, 0)
            val read = prefs.getStringSet("read", emptySet()).orEmpty()
            loadingBox.visibility = View.GONE
            listHost.removeAllViews()
            subtitleView.text = when {
                center -> "За неделю · подписок  ${artistCount}   /   новых  ${items.count { identity(it) !in read }}"
                usedLatestFallback && items.isNotEmpty() ->
                    "Последние релизы ваших любимых исполнителей"
                usedExtendedWindow && items.isNotEmpty() ->
                    "Релизы ваших любимых исполнителей за последние 6 месяцев"
                else ->
                    "Свежие синглы и альбомы ваших любимых исполнителей"
            }

            if (items.isEmpty()) {
                statusView.visibility = View.VISIBLE
                statusView.text = if (center) "За неделю новых релизов не найдено" else if (Library.favorites.isEmpty() && History.all.isEmpty()) {
                    "Добавьте любимые треки или послушайте музыку, чтобы радар отслеживал ваших артистов"
                } else {
                    "Новинок ваших артистов пока не найдено"
                }
                listScroll.visibility = View.GONE
                return
            }
            statusView.visibility = View.GONE
            listScroll.visibility = View.VISIBLE
            if (center) {
                prefs.edit().putStringSet("read", items.map(::identity).toSet()).apply()
                NotificationManagerCompat.from(a).cancel(NOTIFY_ID)
                (a as? MainActivity)?.updateReleaseBadge()
            }
            fun batch(start: Int) {
                if (renderId != pass || !dlg.isShowing || a.isDestroyed) return
                val end = minOf(start + 5, items.size)
                for (idx in start until end) {
                    val item = items[idx]
                    if (center && (idx == 0 || items[idx-1].releaseDate != item.releaseDate)) {
                        listHost.addView(TextView(a).apply {
                            text = when (item.releaseDate) {
                                cutoffIso(0) -> "Сегодня"
                                cutoffIso(1) -> "Вчера"
                                else -> item.releaseDate
                            }
                            setTextColor(0xFFCAB7FF.toInt())
                            textSize = 14f
                            setPadding(a.dp(8),a.dp(12),0,a.dp(6))
                        })
                    }
                    val row = LinearLayout(a).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(a.dp(10), a.dp(10), a.dp(12), a.dp(10))
                        background = GradientDrawable().apply {
                            cornerRadius = a.dp(16).toFloat()
                            setColor(0x14FFFFFF)
                            setStroke(a.dp(1), 0x1EFFFFFF)
                        }
                        setOnClickListener {
                            it.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                            Playback.playQueue(a, listOf(Playback.QItem(item.track)), 0, openScreen = true)
                            dlg.dismiss()
                        }
                    }
                    val cover = ImageView(a).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        clipToOutline = true
                        outlineProvider = object : android.view.ViewOutlineProvider() {
                            override fun getOutline(v: View, o: android.graphics.Outline) {
                                o.setRoundRect(0, 0, v.width, v.height, a.dp(10).toFloat())
                            }
                        }
                        Images.into(this, item.cover, R.drawable.ph_cover)
                    }
                    row.addView(cover, LinearLayout.LayoutParams(a.dp(48), a.dp(48)))

                    val textCol = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
                    textCol.addView(TextView(a).apply {
                        text = if (center && identity(item) !in read) "●  ${item.title}" else item.title
                        textSize = 14.5f
                        setTextColor(Color.WHITE)
                        typeface = fontSemi
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    })
                    textCol.addView(TextView(a).apply {
                        text = if (item.releaseDate.isNotBlank()) "${item.artist} · ${item.releaseDate}" else item.artist
                        textSize = 12.5f
                        setTextColor(muted)
                        typeface = fontMed
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        setPadding(0, a.dp(2), 0, 0)
                    })
                    row.addView(textCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = a.dp(12)
                    })

                    row.addView(TextView(a).apply {
                        text = "▶"
                        textSize = 14f
                        setTextColor(Aura.PINK)
                        typeface = fontBold
                        setPadding(a.dp(8), 0, 0, 0)
                    })

                    listHost.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        if (idx > 0) topMargin = a.dp(8)
                    })
                }
                if (end < items.size) listHost.postOnAnimation { batch(end) }
            }
            batch(0)
        }

        var request = 0
        fun renderItems(all: List<ReleaseItem>, loading: Boolean = false) {
            val id = ++request
            localReads.execute {
                val items = if (center) inbox(a) else all.distinctBy(::identity)
                val count = if (center) artists(a).size else 0
                main.post {
                    if (request == id && dlg.isShowing && !a.isFinishing && !a.isDestroyed) {
                        if (items.isEmpty() && loading) showLoading("Проверяем новинки…")
                        else display(items, count)
                    }
                }
            }
        }

        val refreshBtn = TextView(a).apply {
            text = "Обновить"
            textSize = 15f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            typeface = fontSemi
            setPadding(a.dp(16), a.dp(13), a.dp(16), a.dp(13))
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Aura.VIOLET, Aura.PINK),
            ).apply { cornerRadius = a.dp(18).toFloat() }
        }
        refreshBtn.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
            refreshBtn.isEnabled = false
            refreshBtn.alpha = 0.6f
            cached = emptyList()
            lastCheckedAt = 0L
            request++
            if (listHost.childCount == 0) showLoading("Обновляем радар релизов…")
            checkAsync(a, notify = false, forceRefresh = true) { fresh ->
                if (!dlg.isShowing || a.isFinishing || a.isDestroyed) return@checkAsync
                refreshBtn.isEnabled = true
                refreshBtn.alpha = 1f
                renderItems(fresh)
                if (!center) snack(if (fresh.isEmpty()) "Новинок пока нет" else "Найдено релизов: ${fresh.size}")
            }
        }
        root.addView(refreshBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = a.dp(14)
        })

        dlg.setContentView(root)
        dlg.makeGlassSheet(root) {
            val sheet = dlg.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            if (sheet != null) BottomSheetBehavior.from(sheet).state = BottomSheetBehavior.STATE_EXPANDED
        }
        dlg.show()
        root.post {
            if (!dlg.isShowing) return@post
            if (cached.isNotEmpty() && System.currentTimeMillis() - lastCheckedAt < 10 * 60_000L) {
                renderItems(cached)
            } else {
                refreshBtn.isEnabled = false
                refreshBtn.alpha = 0.6f
                renderItems(cached, loading = true)
                checkAsync(a, notify = false, forceRefresh = false) { fresh ->
                    if (!dlg.isShowing || a.isFinishing || a.isDestroyed) return@checkAsync
                    refreshBtn.isEnabled = true
                    refreshBtn.alpha = 1f
                    renderItems(fresh)
                }
            }

        }

    }
}
