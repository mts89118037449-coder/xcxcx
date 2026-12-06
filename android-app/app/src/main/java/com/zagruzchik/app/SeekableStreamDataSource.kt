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
        if (total > 0L && readPos > total) {
            throw IOException("Seek beyond EOF: $readPos > $total")
        }

        // Ждём, пока локальный файл физически создастся и в нём появится хотя бы 1 байт (если не пустой).
        e.awaitAvailable(minOf(readPos + 1L, if (total > 0L) total else readPos + 1L))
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
        val avail = e.awaitAvailable(readPos + 1L)
        if (avail <= readPos) {
            if (e.done) return C.RESULT_END_OF_INPUT
            if (e.failed) throw IOException("Stream read failed: ${e.errorMsg}")
            return C.RESULT_END_OF_INPUT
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

        fun awaitAvailable(targetBytes: Long, timeoutMs: Long = 20_000L): Long {
            val deadline = System.currentTimeMillis() + timeoutMs
            synchronized(lock) {
                while (downloaded < targetBytes && !done && !failed) {
                    val left = deadline - System.currentTimeMillis()
                    if (left <= 0L) break
                    lock.wait(minOf(left, 200L))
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

        /** Подходит ли URL для потокового локального кэширования ради 100% перемотки. */
        internal fun needsSeekableProxy(url: String?): Boolean {
            if (url.isNullOrBlank()) return false
            val low = url.lowercase()
            return low.contains("lightaudio.ru") || low.contains("ligaudio.ru")
        }

        internal fun urlHash(url: String): String {
            val md = MessageDigest.getInstance("SHA-256").digest(url.toByteArray())
            return md.take(10).joinToString("") { "%02x".format(it) }
        }

        private fun getOrStart(ctx: Context, url: String): StreamEntry {
            val dir = File(ctx.cacheDir, "stream_seek").apply { mkdirs() }
            val existing = entries[url]
            if (existing != null && !existing.failed && existing.file.exists()) {
                return existing
            }
            val file = File(dir, "${urlHash(url)}.mp3")
            // Если файл уже был полностью скачан ранее в этом же сеансе — отдаём сразу.
            if (existing != null && existing.done && file.exists() && file.length() > 16_384L) {
                return existing
            }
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
                    val cl = body.contentLength()
                    synchronized(e.lock) {
                        if (cl > 0L) e.totalLength = cl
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
                val files = dir.listFiles()?.filter { it.isFile && it != keep }?.sortedByDescending { it.lastModified() } ?: return
                files.drop(MAX_TEMP_FILES - 1).forEach { it.delete() }
            }
        }
    }
}
