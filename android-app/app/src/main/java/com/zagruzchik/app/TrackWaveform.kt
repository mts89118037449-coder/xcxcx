package com.zagruzchik.app

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Process
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.concurrent.Executors
import kotlin.math.sqrt

/**
 * Streaming RMS waveform envelope with power-of-2 bucket folding.
 * Memory usage is O([bars]) regardless of track length.
 */
internal class WaveformEnvelope(private val bars: Int = TrackWaveform.BARS) {
    init {
        require(bars > 0) { "bars must be positive" }
    }

    private val energy = DoubleArray(bars * 2)
    private var bucketWidth = 1L
    private var count = 0L

    fun add(sample: Double) {
        if (!sample.isFinite()) return
        if (count == energy.size * bucketWidth) {
            for (i in 0 until bars) energy[i] = energy[i * 2] + energy[i * 2 + 1]
            energy.fill(0.0, bars)
            bucketWidth *= 2
        }
        energy[(count / bucketWidth).toInt()] += sample * sample
        count++
    }

    fun finish(): FloatArray? {
        if (count == 0L) return null
        val bins = minOf(count, bars.toLong()).toInt()
        val peaks = FloatArray(bins) { i ->
            var position = count * i / bins
            val end = count * (i + 1) / bins
            val length = end - position
            var sum = 0.0
            while (position < end) {
                val bucket = (position / bucketWidth).toInt()
                val bucketEnd = minOf((bucket + 1) * bucketWidth, count)
                val next = minOf(bucketEnd, end)
                sum += energy[bucket] * (next - position) / (bucketEnd - bucket * bucketWidth)
                position = next
            }
            sqrt(sum / length).toFloat()
        }
        var top = 0.001f
        for (p in peaks) {
            if (p > top) top = p
        }
        return FloatArray(bins) { i -> (peaks[i] / top).coerceIn(0f, 1f) }
    }
}

/**
 * Extracts and caches real audio waveforms (48 normalized RMS bars) from local/cached files.
 * Uses a synchronized 120-entry RAM LRU cache + 192-byte raw IEEE-754 float disk cache,
 * with a single low-priority background thread so decoding never competes with playback.
 */
object TrackWaveform {
    const val BARS = 48
    private const val MAX_RAM_ENTRIES = 120
    private const val MAX_IDLE_ITERATIONS = 200
    private const val SAMPLE_STEP = 8

    private val main by lazy { Handler(Looper.getMainLooper()) }

    private val executor by lazy {
        Executors.newSingleThreadExecutor { r ->
            Thread(r, "track-waveform").apply {
                isDaemon = true
                priority = Thread.MIN_PRIORITY + 1
            }
        }
    }

    private val lock = Any()

    private val ramCache = object : LinkedHashMap<String, FloatArray>(MAX_RAM_ENTRIES + 8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, FloatArray>?): Boolean =
            size > MAX_RAM_ENTRIES
    }

    private val inFlight = HashMap<String, MutableList<(FloatArray) -> Unit>>()

    /**
     * Loads a waveform for [trackKey]. If already in RAM, invokes [onReady] immediately.
     * Otherwise checks disk cache and, if missing and [localPath] is available, decodes PCM
     * on a single background thread and delivers the result on the main thread.
     */
    fun load(ctx: Context, trackKey: String, localPath: String?, onReady: (FloatArray) -> Unit) {
        if (trackKey.isBlank()) return
        val cached = synchronized(lock) { ramCache[trackKey] }
        if (cached != null) {
            onReady(cached)
            return
        }

        val shouldSubmit = synchronized(lock) {
            val existing = inFlight[trackKey]
            if (existing != null) {
                existing.add(onReady)
                false
            } else {
                inFlight[trackKey] = mutableListOf(onReady)
                true
            }
        }
        if (!shouldSubmit) return

        val appCtx = ctx.applicationContext
        executor.execute {
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND) }
            val result = try {
                readDisk(appCtx, trackKey)
                    ?: localPath?.takeIf { it.isNotBlank() }?.let { path ->
                        decodeLocal(appCtx, path)?.also { samples ->
                            writeDisk(appCtx, trackKey, samples)
                        }
                    }
            } catch (_: Throwable) {
                null
            }

            val callbacks = synchronized(lock) {
                if (result != null) ramCache[trackKey] = result
                inFlight.remove(trackKey).orEmpty()
            }

            if (result != null && callbacks.isNotEmpty()) {
                main.post {
                    callbacks.forEach { cb -> runCatching { cb(result) } }
                }
            }
        }
    }

    /**
     * Resolves a decodable local file path or `content://` URI for a track from its active
     * [mediaUri] or [MediaCache]. Returns `null` if only a remote stream is available.
     */
    fun resolveLocalPath(ctx: Context, track: Track?, mediaUri: Uri?): String? {
        if (mediaUri != null) {
            when (mediaUri.scheme?.lowercase()) {
                "content" -> return mediaUri.toString()
                "file" -> mediaUri.path?.takeIf { File(it).isFile }?.let { return it }
            }
        }
        if (track != null) {
            runCatching { MediaCache.fileFor(track) }
                .getOrNull()
                ?.takeIf { it.isFile }
                ?.absolutePath
                ?.let { return it }
        }
        return null
    }

    internal fun getCachedRam(trackKey: String): FloatArray? = synchronized(lock) { ramCache[trackKey] }

    internal fun putCachedRam(trackKey: String, samples: FloatArray) {
        synchronized(lock) { ramCache[trackKey] = samples }
    }

    internal fun clearRamCache() {
        synchronized(lock) { ramCache.clear() }
    }

    internal fun encodeFloats(samples: FloatArray): ByteArray {
        val buf = ByteBuffer.allocate(samples.size * 4).order(ByteOrder.BIG_ENDIAN)
        for (v in samples) buf.putFloat(v.coerceIn(0f, 1f))
        return buf.array()
    }

    internal fun decodeFloats(bytes: ByteArray, expectedCount: Int = BARS): FloatArray? {
        if (bytes.size != expectedCount * 4) return null
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        return FloatArray(expectedCount) {
            val v = buf.getFloat()
            if (v.isFinite()) v.coerceIn(0f, 1f) else 0f
        }
    }

    internal fun cacheFileName(trackKey: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(trackKey.toByteArray(Charsets.UTF_8))
        val hex = StringBuilder(digest.size * 2)
        for (b in digest) {
            val v = b.toInt() and 0xFF
            hex.append(HEX[v ushr 4]).append(HEX[v and 0x0F])
        }
        return hex.toString() + ".wf"
    }

    private fun cacheDir(ctx: Context): File =
        File(ctx.cacheDir, "waveforms").apply { if (!exists()) mkdirs() }

    private fun readDisk(ctx: Context, trackKey: String): FloatArray? = runCatching {
        val f = File(cacheDir(ctx), cacheFileName(trackKey))
        if (!f.isFile || f.length() != (BARS * 4).toLong()) return null
        decodeFloats(f.readBytes(), BARS)
    }.getOrNull()

    private fun writeDisk(ctx: Context, trackKey: String, samples: FloatArray) {
        if (samples.size != BARS) return
        runCatching {
            val dir = cacheDir(ctx)
            val target = File(dir, cacheFileName(trackKey))
            val tmp = File(dir, target.name + ".tmp")
            tmp.writeBytes(encodeFloats(samples))
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        }
    }

    private fun decodeLocal(ctx: Context, localPath: String): FloatArray? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        return try {
            when {
                localPath.startsWith("content://", ignoreCase = true) -> {
                    extractor.setDataSource(ctx, Uri.parse(localPath), null)
                }
                localPath.startsWith("file://", ignoreCase = true) -> {
                    val path = Uri.parse(localPath).path ?: return null
                    if (!File(path).isFile) return null
                    extractor.setDataSource(path)
                }
                else -> {
                    if (!File(localPath).isFile) return null
                    extractor.setDataSource(localPath)
                }
            }

            val trackIndex = (0 until extractor.trackCount).firstOrNull { i ->
                extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null

            val format = extractor.getTrackFormat(trackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            extractor.selectTrack(trackIndex)

            val decoder = MediaCodec.createDecoderByType(mime)
            codec = decoder
            decoder.configure(format, null, null, 0)
            decoder.start()

            val info = MediaCodec.BufferInfo()
            val envelope = WaveformEnvelope(BARS)
            var inputDone = false
            var floating = false
            var idle = 0

            while (idle < MAX_IDLE_ITERATIONS) {
                var fed = false
                if (!inputDone) {
                    val inSlot = decoder.dequeueInputBuffer(0L)
                    if (inSlot >= 0) {
                        val inputBuf = decoder.getInputBuffer(inSlot) ?: return null
                        val size = extractor.readSampleData(inputBuf, 0)
                        inputDone = size < 0
                        decoder.queueInputBuffer(
                            inSlot,
                            0,
                            size.coerceAtLeast(0),
                            if (inputDone) 0L else extractor.sampleTime,
                            if (inputDone) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0,
                        )
                        if (!inputDone) extractor.advance()
                        idle = 0
                        fed = true
                    }
                }

                val outSlot = decoder.dequeueOutputBuffer(info, if (fed) 0L else 10_000L)
                if (outSlot == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val output = decoder.outputFormat
                    floating = output.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                        output.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                } else if (outSlot >= 0) {
                    idle = 0
                    val buffer = decoder.getOutputBuffer(outSlot)?.order(ByteOrder.nativeOrder())
                    if (buffer != null && info.size > 0) {
                        val width = if (floating) 4 else 2
                        val step = width * SAMPLE_STEP
                        val lastStart = info.offset + info.size - width
                        var i = info.offset
                        while (i <= lastStart) {
                            val sample = if (floating) {
                                buffer.getFloat(i).toDouble()
                            } else {
                                buffer.getShort(i) / 32768.0
                            }
                            envelope.add(sample)
                            i += step
                        }
                    }
                    decoder.releaseOutputBuffer(outSlot, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                } else if (!fed) {
                    idle++
                }
            }

            if (idle >= MAX_IDLE_ITERATIONS) null else envelope.finish()
        } catch (_: Throwable) {
            null
        } finally {
            codec?.let { c ->
                runCatching { c.stop() }
                runCatching { c.release() }
            }
            runCatching { extractor.release() }
        }
    }

    private const val HEX = "0123456789abcdef"
}
