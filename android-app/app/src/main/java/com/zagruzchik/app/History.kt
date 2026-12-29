package com.zagruzchik.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors

/** История: что слушали и смотрели (новое — первым). Отсюда всё включается снова — мгновенно, если есть в памяти. */
object History {
    class Entry(
        val track: Track,
        val kind: Kind,
        val pageUrl: String?,
        val sourceUrl: String?,
        val local: SavedFile?,
        val time: Long,
    )

    private lateinit var file: File
    @Volatile private var loaded = false
    private val loadLock = Any()
    private val list = mutableListOf<Entry>()
    private val revision = java.util.concurrent.atomic.AtomicLong()
    val version: Long get() = revision.get()
    private val listeners = CopyOnWriteArraySet<() -> Unit>()
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "history-io") }
    private const val MAX = 200

    /** Асинхронная инициализация без дискового I/O на главном потоке. */
    fun initAsync(ctx: Context) {
        file = File(ctx.filesDir, "history.json")
        AppExecutors.io.execute { ensureLoaded() }
    }

    private fun ensureLoaded() {
        if (loaded || !::file.isInitialized) return
        val loadedList = synchronized(loadLock) {
            if (loaded) return@synchronized null
            val arr = runCatching { JSONArray(file.readText()) }.getOrNull()
            val out = ArrayList<Entry>(arr?.length() ?: 0)
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    out += Entry(
                        Track(o.getString("title"), o.optString("artist"), cover = o.optString("cover").ifEmpty { null }),
                        runCatching { Kind.valueOf(o.getString("kind")) }.getOrDefault(Kind.MUSIC),
                        o.optString("page").ifEmpty { null }, o.optString("source").ifEmpty { null },
                        o.optString("localUri").takeIf { it.isNotEmpty() }?.let { SavedFile(it, o.optString("localName"), o.optString("localMime")) },
                        o.optLong("time"),
                    )
                }
            }
            loaded = true
            out
        } ?: return
        synchronized(list) {
            list.clear()
            list.addAll(loadedList)
        }
        revision.incrementAndGet()
        android.os.Handler(android.os.Looper.getMainLooper()).post { listeners.forEach { it() } }
    }

    fun init(ctx: Context) {
        file = File(ctx.filesDir, "history.json")
        loaded = false
        val arr = runCatching { JSONArray(file.readText()) }.getOrNull() ?: run { loaded = true; return }
        val loadedList = ArrayList<Entry>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            loadedList += Entry(
                Track(o.getString("title"), o.optString("artist"), cover = o.optString("cover").ifEmpty { null }),
                runCatching { Kind.valueOf(o.getString("kind")) }.getOrDefault(Kind.MUSIC),
                o.optString("page").ifEmpty { null }, o.optString("source").ifEmpty { null },
                o.optString("localUri").takeIf { it.isNotEmpty() }?.let { SavedFile(it, o.optString("localName"), o.optString("localMime")) },
                o.optLong("time"),
            )
        }
        synchronized(list) { list.clear(); list.addAll(loadedList) }
        loaded = true
    }

    val all: List<Entry> get() { ensureLoaded(); return synchronized(list) { list.toList() } }

    fun add(e: Entry) {
        ensureLoaded()
        val k = Library.key(e.track)
        val snapshot = synchronized(list) {
            list.removeAll { Library.key(it.track) == k && it.kind == e.kind }
            list.add(0, e)
            while (list.size > MAX) list.removeAt(list.lastIndex)
            list.toList()
        }
        save(snapshot)
        revision.incrementAndGet()
        listeners.forEach { it() }
    }

    internal fun mergeMusic(incoming:List<Entry>) {
        if (incoming.isEmpty()) return
        synchronized(list) {
            val merged=(list+incoming).sortedByDescending { it.time }
                .distinctBy { it.kind to Library.key(it.track) }.take(MAX)
            list.clear()
            list.addAll(merged)
            save(merged)
            revision.incrementAndGet()
        }
        android.os.Handler(android.os.Looper.getMainLooper()).post { listeners.forEach { it() } }
    }

    fun clear() {
        synchronized(list) { list.clear() }
        save(emptyList())
        revision.incrementAndGet()
        listeners.forEach { it() }
    }

    fun listen(l: () -> Unit) { listeners += l }
    fun unlisten(l: () -> Unit) { listeners -= l }

    private fun save(snapshot: List<Entry>) {
        val arr = JSONArray()
        snapshot.forEach { e ->
            arr.put(JSONObject().put("title", e.track.title).put("artist", e.track.artist).put("cover", e.track.cover ?: "")
                .put("kind", e.kind.name).put("page", e.pageUrl ?: "").put("source", e.sourceUrl ?: "")
                .put("localUri", e.local?.uri ?: "").put("localName", e.local?.name ?: "").put("localMime", e.local?.mime ?: "")
                .put("time", e.time))
        }
        val json = arr.toString()
        io.execute { runCatching { File(file.path + ".tmp").apply { writeText(json) }.renameTo(file) } }
    }
}
