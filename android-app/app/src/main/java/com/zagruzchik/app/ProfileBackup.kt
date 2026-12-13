package com.zagruzchik.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream

/** Portable profile. Only user-facing preferences and library records are included. */
object ProfileBackup {
    private const val FORMAT = "soundaura-profile"
    private const val VERSION = 1
    private const val MAX_BYTES = 16 * 1024 * 1024

    private val textKeys = setOf("playerStyle", "startMode", "warm", "theme", "playMode", "sync",
        "quality", "source", "myService", "fx_preset", "fx_gains")
    private val boolKeys = setOf("coverSmoke", "lyricsInPlayer", "radio", "saveLiked",
        "fx_on", "fx_replay_gain", "fx_bypass", "fx_protect_peaks", "fx_level", "fx_skip_silence", "followSystemNetwork")
    private val intLimits = mapOf("motion12" to 0..2, "cacheMb" to 0..40960, "fx_exciter" to 0..2,
        "fx_quiet_boost" to 0..AudioFx.MAX_QUIET_BOOST_DB, "fx_bass" to 0..1000, "fx_virt" to 0..1000)

    internal fun publicUrl(raw: String?): String? {
        if (raw.isNullOrBlank() || raw.length > 4096) return null
        return runCatching {
            val url = java.net.URI(raw)
            raw.takeIf { url.scheme in setOf("http", "https") && !url.host.isNullOrBlank() && url.userInfo == null &&
                url.host.lowercase() !in setOf("localhost", "127.0.0.1", "[::1]") }
        }.getOrNull()
    }

    private fun portable(t: Track) = t.copy(url = publicUrl(t.url), cover = publicUrl(t.cover), preview = null)
    private fun art(album: Album) = JSONObject().put("id", album.id ?: 0L).put("title", album.title)
        .put("artist", album.artist).put("cover", publicUrl(album.cover).orEmpty())
        .put("year", album.year.orEmpty()).put("type", album.type).put("explicit", album.explicit)

    internal fun playlistOnly(list:Library.Playlist):String {
        val tracks = JSONArray(list.tracks.map { t -> Library.trackJson(t.copy(url=null,cover=null,preview=null)) })
        val item = JSONObject().put("id",list.id).put("name",list.name).put("created",list.created).put("tracks",tracks)
        return JSONObject().put("version",VERSION).put("format",FORMAT).put("favorites",JSONArray())
            .put("albums",JSONArray()).put("playlists",JSONArray().put(item)).put("settings",JSONObject()).toString()
    }
    fun export(ctx: Context): String {
        val preferences = ctx.getSharedPreferences("app", 0).all
        val settings = JSONObject()
        (textKeys + boolKeys + intLimits.keys).forEach { key -> preferences[key]?.let { settings.put(key, it) } }
        val favorites = Library.favorites.map { track ->
            val pin = Streams.pinned(track)
            Library.trackJson(portable(track)).apply {
                publicUrl(pin?.removePrefix("direct:"))?.let {
                    put("source", it)
                    put("direct", pin?.startsWith("direct:") == true)
                }
            }
        }
        val playlists = Library.playlists.map { list ->
            JSONObject().put("id", list.id).put("name", list.name).put("created", list.created)
                .put("tracks", JSONArray(list.tracks.map { Library.trackJson(portable(it)) }))
        }
        val document = JSONObject().put("pinnedActions",JSONArray(ctx.getSharedPreferences("player_pins",0)
            .getStringSet("items",emptySet()).orEmpty().toList())).put("format", FORMAT).put("version", VERSION).put("settings", settings)
            .put("aura", AuraTuner.encode(AuraTuner.current))
            .put("auraPresets", JSONObject().apply {
                val prefs = ctx.getSharedPreferences("aura_tuning",0)
                for (i in 1..3) prefs.getString("preset$i",null)?.let { put("preset$i",it) }
            })
            .put("pins",JSONArray(ctx.getSharedPreferences("library_ui",0).getStringSet("pins",emptySet()).orEmpty().toList()))
            .put("home",JSONObject().apply {
                val prefs = ctx.getSharedPreferences("flow101",0)
                put("order",FlowTools.order(prefs.getString("order","").orEmpty()).joinToString(","))
                put("hidden",JSONArray(prefs.getStringSet("hidden",emptySet()).orEmpty().toList()))
            })
            .put("favorites", JSONArray(favorites)).put("playlists", JSONArray(playlists))
            .put("albums", JSONArray(Library.albums.map(::art))).put("taste", Taste.backup()).put("tags", Tags.backup()).toString()
        require(document.toByteArray(Charsets.UTF_8).size <= MAX_BYTES) { "Файл профиля слишком большой" }
        return document
    }

    data class Result(val added: Int, val settings: Int)

    internal fun m3u(songs: List<Track>) = buildString {
        appendLine("#EXTM3U")
        songs.forEach { t ->
            val name = listOf(t.artist,t.title).filter { it.isNotBlank() }.joinToString(" - ").replace('\n',' ').replace('\r',' ')
            appendLine("#EXTINF:${t.durationSec.takeIf { it > 0 } ?: -1},$name")
            appendLine(publicUrl(t.url)?.takeIf { '?' !in it && '#' !in it }
                ?: "https://musicbrainz.org/search?type=recording&query=" + java.net.URLEncoder.encode(name,"UTF-8"))
        }
    }

    internal fun preview(bytes: ByteArray): String {
        require(bytes.size <= MAX_BYTES)
        val doc = JSONObject(String(bytes, Charsets.UTF_8))
        require(doc.optString("format") == FORMAT && doc.optInt("version") == VERSION)
        val lists = doc.getJSONArray("playlists")
        if (lists.length()==1 && doc.getJSONArray("favorites").length()==0 && doc.getJSONObject("settings").length()==0 &&
            doc.getJSONArray("albums").length()==0 && doc.length()==6) {
            val list = lists.getJSONObject(0)
            return "Плейлист · ${list.getString("name")}\nПесен · ${list.getJSONArray("tracks").length()}"
        }
        return "Лайки · ${doc.getJSONArray("favorites").length()}\nПлейлисты · ${doc.getJSONArray("playlists").length()}\nАльбомы · ${doc.getJSONArray("albums").length()}\nНастройки · ${doc.getJSONObject("settings").length() + if (doc.has("aura")) 1 else 0}"
    }

    fun previous(ctx: Context) = java.io.File(ctx.filesDir,"profile-before-import.json")

    @Synchronized fun restore(ctx: Context, input: InputStream): Result {
        val bytes = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            require(bytes.size() + count <= MAX_BYTES) { "Файл профиля слишком большой" }
            bytes.write(buffer, 0, count)
        }
        val root = JSONObject(bytes.toString(Charsets.UTF_8.name()))
        require(root.optString("format") == FORMAT && root.optInt("version") == VERSION) { "Неподдерживаемый файл профиля" }
        val songs = objects(root.getJSONArray("favorites")).map { o ->
            val url = publicUrl(o.optString("source"))
            val source = url?.let { if (o.optBoolean("direct") || Http.isDirectAudio(it)) "direct:$it" else it }
            portable(Library.trackFrom(o)).also { require(it.title.isNotBlank()) } to source
        }
        val lists = objects(root.getJSONArray("playlists")).map { o ->
            val tracks = objects(o.getJSONArray("tracks")).map { portable(Library.trackFrom(it)) }
            Library.Playlist(o.getString("id"), o.getString("name"), "Резервная копия", tracks, o.optLong("created"))
        }
        val albums = objects(root.getJSONArray("albums")).map { o ->
            Album(o.optLong("id").takeIf { it > 0 }, o.getString("title"), o.optString("artist"), publicUrl(o.optString("cover")),
                o.optString("year").ifBlank { null }, o.optBoolean("explicit"), o.optString("type", "album"))
        }
        val settings = root.getJSONObject("settings")
        val changes = ctx.getSharedPreferences("app", 0).edit()
        var imported = 0
        for (key in textKeys + boolKeys + intLimits.keys) {
            val value = settings.opt(key)
            when {
                key == "fx_gains" && value is String && validGains(value) -> changes.putString(key, value)
                key in textKeys && key != "fx_gains" && value is String && value.length <= 256 -> changes.putString(key, value)
                key in boolKeys && value is Boolean -> changes.putBoolean(key, value)
                value is Int && intLimits[key]?.contains(value) == true -> changes.putInt(key, value)
                else -> continue
            }
            imported++
        }
        val snapshot = export(ctx)
        val tmp = java.io.File(ctx.filesDir,"profile-before-import.tmp")
        tmp.outputStream().use { it.write(snapshot.toByteArray()); it.fd.sync() }
        check(tmp.renameTo(previous(ctx))) { "Не удалось создать резервную копию" }
        check(changes.commit()) { "Не удалось сохранить настройки" }
        val added = Library.addFavorites(songs.map { it.first })
        songs.forEach { (track, source) ->
            if (source != null && Streams.pinned(track) == null) Streams.pin(track, source)
        }
        root.optJSONArray("pinnedActions")?.let { pins ->
            val items=(0 until minOf(pins.length(),3)).map { pins.optString(it) }.filter { it.length in 1..90 }
            ctx.getSharedPreferences("player_pins",0).edit().putStringSet("items",items.toSet()).apply()
        }
        Library.mergeAlbums(albums)
        Library.mergePlaylists(lists)
        root.optJSONObject("taste")?.let(Taste::restore)
        root.optJSONObject("tags")?.let(Tags::restore)
        root.optString("aura").takeIf { it.startsWith("[") && it.length <= 4096 }?.let { raw ->
            val config = AuraTuner.decode(raw)
            if (AuraTuner.encode(config) == raw) {
                ctx.getSharedPreferences("aura_tuning", 0).edit().putString("active", raw).apply()
                AuraTuner.restore(ctx)
                imported++
            }
        }
        root.optJSONObject("auraPresets")?.let { presets ->
            val editor = ctx.getSharedPreferences("aura_tuning",0).edit()
            for (i in 1..3) {
                val raw = presets.optString("preset$i")
                if (raw.length in 1..4096 && AuraTuner.encode(AuraTuner.decode(raw)) == raw)
                    editor.putString("preset$i",raw)
            }
            editor.apply()
        }
        root.optJSONArray("pins")?.let { pins ->
            val available = lists.mapTo(hashSetOf()) { it.id }
            val selected = (0 until pins.length()).map { pins.optString(it) }.filter { it in available }
            val prefs = ctx.getSharedPreferences("library_ui",0)
            prefs.edit().putStringSet("pins",prefs.getStringSet("pins",emptySet()).orEmpty()+selected).apply()
        }
        root.optJSONObject("home")?.let { home ->
            val hidden = home.optJSONArray("hidden") ?: JSONArray()
            val keys = (0 until hidden.length()).map { hidden.optString(it) }.filter { it in FlowTools.sections }.toSet()
            if (keys.size < FlowTools.sections.size) ctx.getSharedPreferences("flow101",0).edit()
                .putString("order",FlowTools.order(home.optString("order").take(1024)).joinToString(","))
                .putStringSet("hidden",keys).apply()
        }
        Recs.invalidate(ctx)
        return Result(added, imported)
    }

    private fun validGains(value: String): Boolean {
        val parts = value.split(',')
        return parts.size == 5 && parts.all { it.toFloatOrNull()?.let { gain -> gain in -AudioFx.MAX_DB..AudioFx.MAX_DB } == true }
    }

    private fun objects(array: JSONArray) = (0 until array.length()).map(array::getJSONObject)
}
