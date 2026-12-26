package com.zagruzchik.app

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Потоковый кэширующий DataSource для площадок, которые ломают HTTP Range-перемотку (в частности LightAudio).
 *
 * Как работает:
 * - На один URL запускает ОДИН последовательный GET-поток (без Range, с нужным Referer и bypass VPN)
 *   и пишет байты в локальный временный файл в `cacheDir/stream_seek/`.
 * - ExoPlayer читает из локального файла с любого смещения `dataSpec.position`:
 *   - старт воспроизведения мгновенный (как только пришли первые байты);
 *   - перемотка назад — мгновенная (0 мс);
 *   - перемотка вперёд — либо мгновенная (если файл уже докачался за 1–2 с), либо ждёт ровно до нужного байта
 *     в том же единственном соединении, без повторных Range-запросов к серверу.
 */
@androidx.media3.common.util.UnstableApi
class SeekableStreamDataSource(private val appCtx: Context) : BaseDataSource(/* isNetwork = */ true) {

    class Factory(ctx: Context) : DataSource.Factory {
        private val app = ctx.applicationContext
        override fun createDataSource(): DataSource = SeekableStreamDataSource(app)
    }

    private var uri: Uri? = null
    private var entry: StreamEntry? = null
    private var raf: RandomAccessFile? = null
    private var readPos: Long = 0L
    private var remaining: Long = C.LENGTH_UNSET.toLong()
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        val u = dataSpec.uri
        val url = u.toString()
        uri = u
        val e = getOrStart(appCtx, url)
        entry = e

        // Ждём первые заголовки/байты (или Content-Length), чтобы ExoPlayer знал размер файла для точной CBR-перемотки.
        e.awaitHeaders()
        if (e.failed && e.downloaded <= 0L) {
            throw IOException("LightAudio stream error: ${e.errorMsg ?: "network"}")
        }

        val total = e.totalLength
        readPos = dataSpec.position.coerceAtLeast(0L)
        // CBR-оценка позиции перемотки может чуть overshoot-нуть конец файла (VBR):
        // не падаем с ошибкой, а честно встаём в конец — плеер сам завершит трек.
        if (total > 0L && readPos > total) readPos = total

        // Ждём байт в точке перемотки. Раньше ждали максимум 20 секунд и потом
        // отдавали пустой файл: экстрактор видел EOF и перемотка «не срабатывала» —
        // песня продолжала играть с прежнего места. Теперь ждём, пока закачка
        // реально продвигается, и падаем только при настоящем простое сети.
        val want = minOf(readPos + 1L, if (total > 0L) total else readPos + 1L)
        if (want > 0L && e.awaitProgress(want) < want && !e.done) {
            throw IOException("LightAudio stream stalled before seek point: ${e.errorMsg ?: "no progress"}")
        }
        if (!e.file.exists()) throw IOException("Stream cache file missing")

        raf = RandomAccessFile(e.file, "r")
        remaining = when {
            dataSpec.length != C.LENGTH_UNSET.toLong() -> dataSpec.length
            total > 0L -> (total - readPos).coerceAtLeast(0L)
            else -> C.LENGTH_UNSET.toLong()
        }
        opened = true
        transferStarted(dataSpec)
        return remaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val e = entry ?: return C.RESULT_END_OF_INPUT
        val file = raf ?: return C.RESULT_END_OF_INPUT

        val toRead = if (remaining == C.LENGTH_UNSET.toLong()) length else minOf(length.toLong(), remaining).toInt()
        val avail = e.awaitProgress(readPos + 1L)
        if (avail <= readPos) {
            if (e.done) return C.RESULT_END_OF_INPUT
            // Не EOF: иначе плеер думает, что песня закончилась/перемотка не нужна.
            // Честная ошибка включает восстановление и фолбэк на другой источник.
            throw IOException("Stream read stalled: ${e.errorMsg ?: "no progress"}")
        }

        val canRead = minOf(toRead.toLong(), avail - readPos).toInt().coerceAtLeast(1)
        file.seek(readPos)
        val n = file.read(buffer, offset, canRead)
        if (n <= 0) return C.RESULT_END_OF_INPUT
        readPos += n
        if (remaining != C.LENGTH_UNSET.toLong()) remaining -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        runCatching { raf?.close() }
        raf = null
        entry = null
        uri = null
        if (opened) {
            opened = false
            transferEnded()
        }
    }

    private class StreamEntry(val url: String, val file: File) {
        val lock = Object()
        @Volatile var headersReady = false
        @Volatile var totalLength: Long = C.LENGTH_UNSET.toLong()
        @Volatile var downloaded: Long = 0L
        @Volatile var done = false
        @Volatile var failed = false
        @Volatile var errorMsg: String? = null
        @Volatile var contentType: String = ""

        fun awaitHeaders(timeoutMs: Long = 15_000L) {
            val deadline = System.currentTimeMillis() + timeoutMs
            synchronized(lock) {
                while (!headersReady && !done && !failed) {
                    val left = deadline - System.currentTimeMillis()
                    if (left <= 0L) break
                    lock.wait(minOf(left, 200L))
                }
            }
        }

        /**
         * Ждём [targetBytes] байт, пока закачка продвигается. Тайм-аут — только
         * на простой: [stallMs] без единого нового байта. Медленная, но живая
         * сеть перемотку не ломает.
         */
        fun awaitProgress(targetBytes: Long, stallMs: Long = 30_000L): Long {
            var lastSeen = downloaded
            var lastProgressAt = System.currentTimeMillis()
            synchronized(lock) {
                while (downloaded < targetBytes && !done && !failed) {
                    if (downloaded != lastSeen) {
                        lastSeen = downloaded
                        lastProgressAt = System.currentTimeMillis()
                    }
                    val left = stallMs - (System.currentTimeMillis() - lastProgressAt)
                    if (left <= 0L) break
                    lock.wait(minOf(left, 250L))
                }
                return downloaded
            }
        }
    }

    companion object {
        private const val MAX_TEMP_FILES = 6
        private val entries = ConcurrentHashMap<String, StreamEntry>()
        private val pool = Executors.newCachedThreadPool { r ->
            Thread(r, "sa-seek-stream").apply { isDaemon = true }
        }

        /**
         * Подходит ли URL для потокового локального кэширования ради 100% перемотки.
         * Build 257: не только LightAudio. Русские MP3-каталоги массово ломают
         * Range (отдают 200 с начала файла или режут соединение) — перемотка
         * у Danil не работала ни вперёд, ни назад. Чистая музыка должна
         * крутиться как угодно, поэтому все они идут через локальный файл.
         */
        internal fun needsSeekableProxy(url: String?): Boolean {
            if (url.isNullOrBlank()) return false
            val low = url.lowercase()
            if (!low.startsWith("http")) return false
            return listOf(
                "lightaudio", "ligaudio", "hitmotop", "hitmos", "hitmcdn",
                "muzofond", "zaycev", "lmusic", "muzmo", "mzmdl",
                "muzsky", "muzstorage", "mp3uk", "muzok", "muzrecord",
            ).any { it in low }
        }

        internal fun urlHash(url: String): String {
            val md = MessageDigest.getInstance("SHA-256").digest(url.toByteArray())
            return md.take(10).joinToString("") { "%02x".format(it) }
        }

        /** Предзагрузка начала файла (TCP/TLS + первые байты) для мгновенного старта и скипа. */
        fun prefetch(ctx: Context, url: String?) {
            if (url.isNullOrBlank() || !needsSeekableProxy(url)) return
            if (runCatching { BatteryEcoMode.isEcoActive(ctx) }.getOrDefault(false)) return
            runCatching { getOrStart(ctx.applicationContext, url) }
        }

        /** Ждёт окончания уже идущей потоковой закачки и отдаёт файл для переноса в MediaCache без двойного трафика. */
        fun awaitCompletedFile(url: String, timeoutMs: Long = 60_000L): Pair<File, String>? {
            val e = entries[url] ?: return null
            val deadline = System.currentTimeMillis() + timeoutMs
            synchronized(e.lock) {
                while (!e.done && !e.failed) {
                    val left = deadline - System.currentTimeMillis()
                    if (left <= 0L) break
                    e.lock.wait(minOf(left, 250L))
                }
            }
            return if (e.done && !e.failed && e.file.exists() && e.file.length() > 16_384L) {
                e.file to e.contentType
            } else {
                null
            }
        }

        // Синхронизация обязательна: Media3 открывает DataSource параллельно
        // (preload + перемотка + повтор после ошибки). Без неё две закачки
        // писали в один файл и портили друг друга — перемотка читала мусор
        // и плеер откатывался на прежнее место.
        @Synchronized
        private fun getOrStart(ctx: Context, url: String): StreamEntry {
            val dir = File(ctx.cacheDir, "stream_seek").apply { mkdirs() }
            val existing = entries[url]
            if (existing != null && !existing.failed && existing.file.exists()) {
                return existing
            }
            // После ошибки — новый файл с суффиксом: старый может ещё читать
            // предыдущий DataSource, truncat-ить его нельзя.
            val suffix = if (existing == null) "" else "-${System.currentTimeMillis()}"
            val file = File(dir, "${urlHash(url)}$suffix.mp3")
            val fresh = StreamEntry(url, file)
            entries[url] = fresh
            pruneOldFiles(dir, keep = file)
            pool.execute { downloadLoop(fresh) }
            return fresh
        }

        private fun downloadLoop(e: StreamEntry) {
            try {
                val reqBuilder = Request.Builder()
                    .url(e.url)
                    .header("User-Agent", Http.DESKTOP_UA)
                    .header("Accept-Language", "ru,en;q=0.8")
                Http.refererFor(e.url)?.let { reqBuilder.header("Referer", it) }

                val client = Http.directOrDefaultCallFactory()
                client.newCall(reqBuilder.build()).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IOException("HTTP ${resp.code}")
                    }
                    val body = resp.body ?: throw IOException("Empty body")
                    val type = body.contentType()?.toString().orEmpty().lowercase()
                    if (type.contains("text/html")) {
                        throw IOException("Stream returned HTML instead of audio")
                    }
                    val cl = body.contentLength()
                    synchronized(e.lock) {
                        if (cl > 0L) e.totalLength = cl
                        e.contentType = type
                        e.headersReady = true
                        e.lock.notifyAll()
                    }
                    val buf = ByteArray(16 * 1024)
                    body.byteStream().use { input ->
                        e.file.outputStream().use { out ->
                            var written = 0L
                            while (true) {
                                val n = input.read(buf)
                                if (n <= 0) break
                                if (written == 0L) {
                                    val head = String(buf, 0, minOf(n, 64), Charsets.ISO_8859_1).trimStart().lowercase()
                                    if (head.startsWith("<!doc") || head.startsWith("<html") || head.startsWith("fail")) {
                                        throw IOException("Stream returned invalid text instead of audio")
                                    }
                                }
                                out.write(buf, 0, n)
                                written += n
                                if (written <= 64 * 1024 || written % (32 * 1024) < n) {
                                    out.flush()
                                }
                                synchronized(e.lock) {
                                    e.downloaded = written
                                    e.lock.notifyAll()
                                }
                            }
                            out.flush()
                            synchronized(e.lock) {
                                e.downloaded = written
                                if (e.totalLength <= 0L) e.totalLength = written
                                e.done = true
                                e.headersReady = true
                                e.lock.notifyAll()
                            }
                        }
                    }
                }
            } catch (t: Throwable) {
                synchronized(e.lock) {
                    e.failed = true
                    e.errorMsg = t.message ?: t.javaClass.simpleName
                    e.headersReady = true
                    e.lock.notifyAll()
                }
            }
        }

        private fun pruneOldFiles(dir: File, keep: File) {
            runCatching {
                // Файлы живых записей не трогаем: их могут читать прямо сейчас.
                val alive = entries.values.mapTo(HashSet()) { it.file.absolutePath }
                val files = dir.listFiles()
                    ?.filter { it.isFile && it != keep && it.absolutePath !in alive }
                    ?.sortedByDescending { it.lastModified() } ?: return
                files.drop(MAX_TEMP_FILES - 1).forEach { it.delete() }
                // Карта записей не растёт бесконечно за долгий сеанс.
                if (entries.size > 24) {
                    entries.entries.filter { it.value.done || it.value.failed }
                        .take(entries.size - 24).forEach { entries.remove(it.key) }
                }
            }
        }
    }
}
