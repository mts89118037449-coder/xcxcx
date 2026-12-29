package com.zagruzchik.app

import android.content.Context
import com.yausername.youtubedl_android.YoutubeDLRequest
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/**
 * Память прослушанного: всё, что звучало из интернета, тихо сохраняется в приложение,
 * чтобы в следующий раз играть мгновенно и без интернета. Старое удаляется, когда память
 * больше лимита из Настроек (по умолчанию 2 ГБ).
 */
object MediaCache {
    private lateinit var dir: File
    private lateinit var indexFile: File
    private val index = LinkedHashMap<String, JSONObject>() // ключ песни → {file, size, used, title, artist, cover}
    private val pending = mutableSetOf<String>()
    private val worker = Executors.newSingleThreadExecutor()
    private val metaWorker = Executors.newSingleThreadExecutor()
    @Volatile private var inited = false

    @Synchronized
    fun init(ctx: Context) {
        if (inited) return
        dir = File(ctx.filesDir, "media_cache").apply { mkdirs() }
        indexFile = File(dir, "index.json")
        runCatching { JSONObject(indexFile.readText()) }.getOrNull()?.let { o ->
            o.keys().forEach { k -> index[k] = o.getJSONObject(k) }
        }
        inited = true
        // Проверка файлов на диске (обрывки, лишнее) — в общем IO-пуле, без лишних сырых потоков.
        AppExecutors.io.execute {
            val snapshot = synchronized(this) { index.entries.map { it.key to it.value.optString("file") } }
            val badKeys = mutableListOf<String>()
            for ((k, fileName) in snapshot) {
                val f = File(dir, fileName)
                val bad = !f.exists() || !isFinal(f.name)
                if (bad) {
                    f.delete()
                    badKeys += k
                }
            }
            val known = synchronized(this) {
                badKeys.forEach { index.remove(it) }
                index.values.map { it.optString("file") }.toSet() + indexFile.name
            }
            // Свежие файлы не трогаем: это может быть идущая загрузка (проверка теперь идёт в фоне, одновременно с работой).
            dir.listFiles().orEmpty().filter { it.isFile && it.name !in known && !it.name.endsWith(".tmp") &&
                System.currentTimeMillis() - it.lastModified() > 600_000 }.forEach { it.delete() }
            synchronized(this) { save() }
        }
    }

    /** Доготавливаемся сами, если фоновый запуск ещё не дошёл до нас (первые доли секунды работы приложения). */
    fun ensure() { if (!inited) init(App.instance) }

    private const val CHUNK = 1024L * 1024
    private val AUDIO = setOf("m4a", "mp4", "webm", "opus", "ogg", "mp3", "aac", "flac", "mka", "wav")

    /** Готовый файл, а не кусок загрузки (.part, -Frag12, .ytdl, .temp). */
    private fun isFinal(name: String) = name.substringAfterLast('.').lowercase() in AUDIO &&
        listOf(".part", "-frag", ".ytdl", ".temp").none { name.lowercase().contains(it) }

    /** Длительность файла, мс (0 — не читается: значит, файл битый или недокачан). */
    private fun durationMs(f: File): Long = runCatching {
        val m = android.media.MediaMetadataRetriever()
        try { m.setDataSource(f.absolutePath); m.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L }
        finally { m.release() }
    }.getOrDefault(0L)

    @Synchronized
    fun fileFor(t: Track): File? {
        ensure()
        val key = Library.key(t)
        val e = index[key] ?: return null
        val f = File(dir, e.optString("file"))
        if (!f.exists()) {
            index.remove(key)
            metaWorker.execute { synchronized(this) { save() } }
            return null
        }
        // За песней закреплён другой источник, чем тот, откуда этот файл, — файл не годится.
        if (stale(t, e)) {
            index.remove(key)
            metaWorker.execute { f.delete(); synchronized(this) { save() } }
            return null
        }
        e.put("used", System.currentTimeMillis())
        e.put("hits", e.optInt("hits", 0) + 1)
        metaWorker.execute { synchronized(this) { save() } }
        return f
    }

    /** Есть ли в памяти — только проверка, без записи на диск (её зовут при отрисовке списков). */
    @Synchronized
    fun has(t: Track): Boolean {
        ensure()
        return index[Library.key(t)]?.let { !stale(t, it) } == true
    }

    /** Файл скачан не из того источника, который человек выбрал для этой песни. */
    private fun stale(t: Track, e: JSONObject): Boolean = Streams.chosen(t).let { it != null && e.optString("pin") != it }

    val sizeBytes: Long @Synchronized get() {
        ensure()
        return index.values.sumOf { it.optLong("size") }
    }

    /**
     * Сохранить песню в память по ссылке на звук, которая уже есть (без yt-dlp: раньше на каждую прослушанную песню
     * запускался отдельный процесс Python — журнал 17.11: телефон захлёбывался, поиск и интерфейс стояли).
     * Потоки по кусочкам (HLS, SoundCloud) не сохраняем — это снова Python.
     */
    fun store(ctx: Context, t: Track, s: StreamInfo, onStored: (() -> Unit)? = null) {
        ensure()
        if (!plain(s.url)) return
        // Build 257: фиксируем изначальный источник — потом честно покажем,
        // откуда песня на телефоне, а не безликое «из памяти».
        store(ctx, t, s.url, directOnly = true, onStored = onStored, origin = s.source)
    }

    /** Изначальный источник файла на телефоне («Hitmotop · MP3 320»), если известен. */
    @Synchronized
    fun originOf(t: Track): String? {
        ensure()
        return index[Library.key(t)]?.optString("origin")?.takeIf { it.isNotBlank() }
    }

    private fun plain(u: String) = u.startsWith("http") && !u.contains(".m3u8")

    private val urgentWorker = java.util.concurrent.Executors.newFixedThreadPool(2)

    /** Сохранить песню в память по странице/ссылке, откуда она звучала. Фоном, по одной. */
    fun store(ctx: Context, t: Track, url: String, directOnly: Boolean = false, onStored: (() -> Unit)? = null, origin: String? = null) {
        ensure()
        if (Settings.cacheLimitMb(ctx) <= 0) return
        val key = Library.key(t)
        val already = synchronized(this) {
            val existing = index[key]
            if (existing != null) {
                if (stale(t, existing)) {
                    index.remove(key)
                    File(dir, existing.optString("file")).delete()
                    save()
                    if (!pending.add(key)) return
                    false
                } else true
            } else if (!pending.add(key)) return
            else false
        }
        if (already) {
            // Build 259: origin дописываем задним числом старым записям.
            if (origin != null) synchronized(this) { index[key]?.let { if (it.optString("origin").isBlank()) { it.put("origin", origin); save() } } }
            onStored?.invoke()
            return
        }
        val exec = if (onStored != null) urgentWorker else worker
        exec.execute {
            android.os.Process.setThreadPriority(
                if (onStored != null) android.os.Process.THREAD_PRIORITY_DEFAULT
                else android.os.Process.THREAD_PRIORITY_BACKGROUND
            )
            try {
                if (download(ctx, t, url, keep = false, direct = directOnly, origin = origin)) onStored?.invoke()
            } finally { synchronized(this) { pending -= key } }
        }
    }

    /**
     * Скачать песню целиком прямо сейчас (в потоке вызывающего) — для «Медиатеки на телефоне».
     * [keep] — любимая: при нехватке места её не вытесняет прослушанное. true — файл на месте.
     */
    fun storeNow(ctx: Context, t: Track, s: StreamInfo, keep: Boolean = true): Boolean {
        ensure()
        val key = Library.key(t)
        synchronized(this) { if (index.containsKey(key)) return true; if (!pending.add(key)) return false }
        // Только прямой загрузкой по ссылке на звук (без Python); поток по кусочкам (HLS) — пропускаем.
        if (!plain(s.url)) { synchronized(this) { pending -= key }; return false }
        return try { download(ctx, t, s.url, keep, direct = true, origin = s.source) }
        finally { synchronized(this) { pending -= key } }
    }

    /** Есть ли ещё место под лимитом (с запасом на одну песню). */
    fun hasRoom(ctx: Context): Boolean = sizeBytes < Settings.cacheLimitMb(ctx) * 1024L * 1024L - 12L * 1024 * 1024

    private fun download(ctx: Context, t: Track, url: String, keep: Boolean, direct: Boolean = false, origin: String? = null): Boolean {
        val key = Library.key(t)
        if (Streams.detoured(t)) return false // выбранный источник не ответил, это замена — на телефон её не кладём
        val pin = Streams.chosen(t)
        val name = key.hashCode().toUInt().toString(16)
        val useChunks = url.contains("googlevideo.com", ignoreCase = true)
        val isLight = url.contains("lightaudio", ignoreCase = true) || url.contains("ligaudio", ignoreCase = true)
        var lastErr: Throwable? = null
        val ok = if (direct && !useChunks) runCatching {
            val tmp = File(dir, "$name.part.tmp")
            val reused = runCatching {
                SeekableStreamDataSource.awaitCompletedFile(url)?.let { (srcFile, contentType) ->
                    val extFromType = when {
                        contentType.contains("flac") -> "flac"
                        contentType.contains("mp4") || contentType.contains("m4a") || contentType.contains("aac") -> "m4a"
                        contentType.contains("ogg") || contentType.contains("opus") -> "ogg"
                        contentType.contains("webm") -> "webm"
                        else -> url.substringBefore('?').substringAfterLast('.', "").lowercase()
                            .takeIf { it in AUDIO } ?: "mp3"
                    }
                    srcFile.copyTo(tmp, overwrite = true)
                    tmp.renameTo(File(dir, "$name.$extFromType"))
                }
            }.getOrNull()
            if (reused == true) return@runCatching true
            // Прямая ссылка (LightAudio, Muzofond, Hitmotop, Zaycev) — качаем через OkHttp, как ExoPlayer:
            // корректные кросс-протокольные редиректы, Referer, Accept-Language и Split-Routing.
            val req = okhttp3.Request.Builder()
                .url(url)
                .header("User-Agent", Http.DESKTOP_UA)
                .header("Accept-Language", "ru,en;q=0.8")
                .apply { Http.refererFor(url)?.let { header("Referer", it) } }
                .build()
            val call = Http.directOrDefaultCallFactory().newCall(req)
            var ext = "mp3"
            call.execute().use { resp ->
                if (!resp.isSuccessful) throw java.io.IOException("HTTP ${resp.code}")
                val type = resp.header("Content-Type").orEmpty()
                ext = when {
                    type.contains("flac") -> "flac"
                    type.contains("mp4") || type.contains("m4a") || type.contains("aac") -> "m4a"
                    type.contains("ogg") || type.contains("opus") -> "ogg"
                    type.contains("webm") -> "webm"
                    else -> "mp3"
                }
                val body = resp.body ?: throw java.io.IOException("Empty body")
                tmp.outputStream().use { out -> body.byteStream().copyTo(out, 64 * 1024) }
            }
            tmp.renameTo(File(dir, "$name.$ext"))
        }.onFailure { lastErr = it }.getOrDefault(false)
        else if (direct) runCatching {
            // YouTube: качаем кусками по 1 МБ (режет скорость цельным запросам).
            val tmp = File(dir, "$name.part.tmp")
            var pos = 0L; var total = -1L; var ext = "mp3"
            tmp.outputStream().use { out ->
                while (total < 0 || pos < total) {
                    val c = Net.open(java.net.URL(url))
                    c.connectTimeout = 10_000; c.readTimeout = 20_000
                    c.setRequestProperty("User-Agent", Http.DESKTOP_UA)
                    c.setRequestProperty("Accept-Language", "ru,en;q=0.8")
                    Http.refererFor(url)?.let { c.setRequestProperty("Referer", it) }
                    c.setRequestProperty("Range", "bytes=$pos-${pos + CHUNK - 1}")
                    try {
                        val code = c.responseCode
                        if (code !in 200..299) throw java.io.IOException("HTTP $code")
                        if (pos == 0L) {
                            val type = c.contentType.orEmpty()
                            ext = when { type.contains("flac") -> "flac"; type.contains("mp4") || type.contains("m4a") || type.contains("aac") -> "m4a"; type.contains("ogg") || type.contains("opus") -> "ogg"; type.contains("webm") -> "webm"; else -> "mp3" }
                        }
                        total = if (code == 206) c.getHeaderField("Content-Range")?.substringAfter('/')?.toLongOrNull() ?: -1L else c.contentLengthLong
                        val n = c.inputStream.use { it.copyTo(out, 64 * 1024) }
                        if (n <= 0) break
                        pos += n
                        if (keep) { Streams.waitForeground(); Thread.sleep(700) }
                        if (code == 200 || total < 0) break
                    } finally { c.disconnect() }
                }
            }
            tmp.renameTo(File(dir, "$name.$ext"))
        }.onFailure { lastErr = it }.getOrDefault(false) else run {
            App.awaitReadyOrNull() ?: return false
            val r = YoutubeDLRequest(url).apply {
                addOption("--no-playlist")
                addOption("--no-warnings")
                addOption("-f", "bestaudio/best")
                addOption("-N", "4")
                addOption("-o", File(dir, "$name.%(ext)s").absolutePath)
            }
            runCatching { Ytdlp.inBackground { Ytdlp.execute(r, timeoutSec = 600) } }.isSuccess
        }
        val pieces = dir.listFiles().orEmpty().filter { it.name.startsWith("$name.") }
        val f = pieces.firstOrNull { isFinal(it.name) }
        // В память — только целиком скачанное: загрузка завершилась и длительность файла как у песни.
        val dur = f?.let { durationMs(it) } ?: 0L
        val whole = ok && f != null && dur > 0 && (t.durationSec <= 0 || dur >= t.durationSec * 1000L * 0.9)
        if (!whole) {
            if (isLight) AppLog.add("КЭШ LightAudio не сохранён «${t.title}»: ok=$ok dur=${dur / 1000}с/${t.durationSec}с err=${lastErr?.message ?: "нет"}")
            pieces.forEach { it.delete() }
            return false
        }
        // Пока качали, человек выбрал другой источник — скачанное уже «не то».
        if (Streams.chosen(t) != pin) { pieces.forEach { it.delete() }; return false }
        pieces.filter { it != f }.forEach { it.delete() }
        synchronized(this) {
            index[key] = JSONObject().put("file", f!!.name).put("size", f.length()).put("used", System.currentTimeMillis())
                .put("hits", 1)
                .put("title", t.title).put("artist", t.artist).put("cover", t.cover ?: "").put("keep", keep).put("pin", pin ?: "")
                .put("origin", origin ?: Streams.whereOf(t)?.let { Streams.nameOfPublic(it) } ?: "")
            trim(ctx)
            save()
        }
        return true
    }

    /** Убрать песню из памяти (файл не играет) — в следующий раз она снова придёт из сети. */
    @Synchronized
    fun forget(t: Track) {
        ensure()
        index.remove(Library.key(t))?.let { File(dir, it.optString("file")).delete() }
        save()
    }

    /** Скопировать песню из памяти — например, чтобы сохранить её в «Загрузки» без повторного скачивания. */
    fun copyOf(t: Track, to: File): File? {
        val f = fileFor(t) ?: return null
        val out = File(to, "${t.label.replace(Regex("""[\\/:*?"<>|]"""), "_").take(120)}.${f.extension}")
        f.copyTo(out, overwrite = true)
        return out
    }

    internal fun cleanManaged(cutoff: Long, duplicates: Boolean): Pair<Int, Long> {
        ensure()
        val protectedKeys = Library.favorites.mapTo(hashSetOf(), Library::key)
        val snapshot = synchronized(this) { index.entries.sortedByDescending { it.value.optLong("used") }
            .map { Triple(it.key, it.value.optString("file"), it.value.optLong("used")) } }
        val sizes = snapshot.groupingBy { File(dir, it.second).length() }.eachCount()
        val seen = HashMap<String, File>()
        var removed = 0
        var bytes = 0L
        for ((key, name, used) in snapshot) {
            if (name.isEmpty() || File(name).name != name || !isFinal(name)) continue
            val file = File(dir, name)
            val length = file.length()
            if (length <= 0L || !file.isFile) continue
            val twin = if (duplicates) {
                if ((sizes[length] ?: 0) < 2) continue
                val hash = runCatching {
                    val digest = java.security.MessageDigest.getInstance("SHA-256")
                    file.inputStream().buffered().use { stream ->
                        val buf = ByteArray(65536)
                        while (true) {
                            val n = stream.read(buf)
                            if (n < 0) break
                            digest.update(buf, 0, n)
                        }
                    }
                    digest.digest().joinToString(",")
                }.getOrNull() ?: continue
                seen.putIfAbsent(hash, file) ?: continue
            } else null
            if (!duplicates && (used <= 0L || used >= cutoff)) continue
            if (key in protectedKeys || key == Playback.nowPlayingKey) continue
            synchronized(this) {
                val row = index[key] ?: return@synchronized
                if (key == Playback.nowPlayingKey || key in pending || row.optBoolean("keep") || row.optLong("used") != used ||
                    row.optString("file") != name || (twin != null && (twin == file || twin.length() != length))) return@synchronized
                if (file.delete()) { index.remove(key); removed++; bytes += length }
            }
        }
        if (removed > 0) synchronized(this) { save() }
        return removed to bytes
    }

    @Synchronized
    fun clear() {
        ensure()
        index.values.forEach { File(dir, it.optString("file")).delete() }
        index.clear()
        save()
    }

    /** Умное LFU+LRU вытеснение: редкие и давние записи уходят первыми, закреплённое любимое — в последнюю очередь. */
    private fun trim(ctx: Context) {
        val limit = Settings.cacheLimitMb(ctx) * 1024L * 1024L
        val now = System.currentTimeMillis()
        while (sizeBytes > limit && index.isNotEmpty()) {
            val victim = index.entries.minByOrNull { (_, obj) ->
                CacheEvictionPolicy.evictionScore(
                    hits = obj.optInt("hits", 1),
                    lastUsedMs = obj.optLong("used", 0L),
                    nowMs = now,
                    keep = obj.optBoolean("keep", false),
                )
            } ?: break
            File(dir, victim.value.optString("file")).delete()
            index.remove(victim.key)
        }
    }

    private fun save() {
        val o = JSONObject()
        index.forEach { (k, v) -> o.put(k, v) }
        runCatching { File(indexFile.path + ".tmp").apply { writeText(o.toString()) }.renameTo(indexFile) }
    }
}

/**
 * Чистая LFU+LRU политика вытеснения кэша аудио:
 * защищает закреплённые (`keep = true`) и часто прослушиваемые треки.
 */
internal object CacheEvictionPolicy {
    fun evictionScore(hits: Int, lastUsedMs: Long, nowMs: Long, keep: Boolean): Double {
        val ageDays = ((nowMs - lastUsedMs).coerceAtLeast(0L)).toDouble() / 86_400_000.0
        val recency = Math.pow(0.5, ageDays / 7.0)
        val freq = kotlin.math.ln(1.0 + hits.coerceAtLeast(0).toDouble())
        val pinBonus = if (keep) 1_000_000.0 else 0.0
        // Вес частоты выше давности, чтобы часто слушаемый трек жил дольше одноразового вчерашнего.
        return pinBonus + 0.35 * recency + 0.65 * (freq / (1.0 + freq))
    }
}
