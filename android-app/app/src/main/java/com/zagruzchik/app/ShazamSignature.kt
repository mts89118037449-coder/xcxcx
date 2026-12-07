package com.zagruzchik.app

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64
import java.util.UUID
import java.util.zip.CRC32
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.sin

/**
 * Pure-Kotlin implementation of the Shazam v3 (SongRec / shazamio) audio fingerprinting engine.
 * Converts 16 kHz 16-bit signed little-endian mono PCM into a binary Shazam v3 signature
 * and queries the Shazam discovery v5 endpoint with zero native or external dependencies.
 */
object ShazamSignature {
    private const val SAMPLE_RATE = 16_000
    private const val FFT_SIZE = 2048
    private const val FFT_BINS = FFT_SIZE / 2 + 1 // 1025
    private const val HOP_SIZE = 128
    private const val RING_FRAMES = 256
    private const val TIMEOUT_MS = 10_000

    private const val HEADER_MAGIC1 = 0xcafe2580.toInt()
    private const val HEADER_MAGIC2 = 0x94119c00.toInt()
    private const val SHIFTED_SAMPLE_RATE_16K = 3 shl 27
    private const val FIXED_VALUE = (15 shl 19) + 0x40000
    private const val TLV_ROOT_ID = 0x40000000
    private const val BAND_BASE_ID = 0x60030040

    private val SPREAD_TIME_OFFSETS = intArrayOf(-1, -3, -6)
    private val FREQ_CHECK_OFFSETS = intArrayOf(-10, -7, -4, -3, 1, 2, 5, 8)
    private val PEAK_CHECK_OFFSETS = intArrayOf(
        -53, -45, 165, 172, 179, 186, 193, 200, 214, 221, 228, 235, 242, 249,
    )

    private val HANN_WINDOW: DoubleArray by lazy {
        DoubleArray(FFT_SIZE) { i ->
            0.5 * (1.0 - cos(2.0 * PI * (i + 1) / (FFT_SIZE + 1).toDouble()))
        }
    }

    private data class FrequencyPeak(
        val fftPassNumber: Int,
        val peakMagnitude: Int,
        val correctedPeakFrequencyBin: Int,
    )

    /**
     * Converts 16-bit signed little-endian mono PCM bytes into [ShortArray]
     * and applies gentle peak normalization (up to 6x gain for quiet signals).
     */
    internal fun normalizePcm16(pcm: ByteArray): ShortArray {
        val sampleCount = pcm.size / 2
        if (sampleCount == 0) return ShortArray(0)
        val out = ShortArray(sampleCount)
        var peak = 0
        for (i in 0 until sampleCount) {
            val lo = pcm[i * 2].toInt() and 0xFF
            val hi = pcm[i * 2 + 1].toInt()
            val sample = ((hi shl 8) or lo).toShort()
            out[i] = sample
            val mag = abs(sample.toInt())
            if (mag > peak) peak = mag
        }
        if (peak in 1 until 28_000) {
            val gain = min(6.0, 28_000.0 / peak.toDouble())
            if (gain > 1.05) {
                for (i in 0 until sampleCount) {
                    val scaled = (out[i] * gain).toInt()
                        .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                    out[i] = scaled.toShort()
                }
            }
        }
        return out
    }

    /**
     * Iterative in-place Radix-2 Cooley-Tukey FFT. [re] and [im] must have power-of-2 length.
     */
    internal fun fftRadix2(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        if (n <= 1) return
        // Bit-reversal permutation
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while ((j and bit) != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        // Butterfly stages
        var len = 2
        while (len <= n) {
            val half = len shr 1
            val angle = -2.0 * PI / len.toDouble()
            val wLenRe = cos(angle)
            val wLenIm = sin(angle)
            var i = 0
            while (i < n) {
                var wRe = 1.0
                var wIm = 0.0
                for (k in 0 until half) {
                    val uRe = re[i + k]
                    val uIm = im[i + k]
                    val vRe = re[i + k + half] * wRe - im[i + k + half] * wIm
                    val vIm = re[i + k + half] * wIm + im[i + k + half] * wRe
                    re[i + k] = uRe + vRe
                    im[i + k] = uIm + vIm
                    re[i + k + half] = uRe - vRe
                    im[i + k + half] = uIm - vIm
                    val nextWRe = wRe * wLenRe - wIm * wLenIm
                    wIm = wRe * wLenIm + wIm * wLenRe
                    wRe = nextWRe
                }
                i += len
            }
            len = len shl 1
        }
    }

    /**
     * Builds the raw Shazam v3 little-endian binary signature from 16 kHz mono PCM.
     */
    internal fun buildSignature(pcm16k: ByteArray): ByteArray {
        val samples = normalizePcm16(pcm16k)
        val numSamples = samples.size
        val bands = Array(4) { ArrayList<FrequencyPeak>() }

        val ringInput = ShortArray(FFT_SIZE)
        var ringInputPos = 0

        val fftOutputs = Array(RING_FRAMES) { DoubleArray(FFT_BINS) }
        var fftWritePos = 0

        val spreadOutputs = Array(RING_FRAMES) { DoubleArray(FFT_BINS) }
        var spreadWritePos = 0
        var numSpreadFfts = 0

        val re = DoubleArray(FFT_SIZE)
        val im = DoubleArray(FFT_SIZE)
        val hann = HANN_WINDOW
        val scaleDiv = (1 shl 17).toDouble()

        var offset = 0
        while (offset + HOP_SIZE <= numSamples) {
            // 1. Append 128 samples into 2048-sample ring buffer
            for (k in 0 until HOP_SIZE) {
                ringInput[ringInputPos] = samples[offset + k]
                ringInputPos = (ringInputPos + 1) and (FFT_SIZE - 1)
            }
            offset += HOP_SIZE

            // 2. Apply Hann window & run Radix-2 FFT
            for (k in 0 until FFT_SIZE) {
                val idx = (ringInputPos + k) and (FFT_SIZE - 1)
                re[k] = ringInput[idx].toDouble() * hann[k]
                im[k] = 0.0
            }
            fftRadix2(re, im)

            // 3. Power spectrum
            val curFft = fftOutputs[fftWritePos]
            for (b in 0 until FFT_BINS) {
                val power = (re[b] * re[b] + im[b] * im[b]) / scaleDiv
                curFft[b] = if (power < 0.0000000001) 0.0000000001 else power
            }
            fftWritePos = (fftWritePos + 1) and (RING_FRAMES - 1)

            // 4. Exact Shazam v3 peak spreading (frequency max-pool width 3 + cascading backward time spread)
            val curSpread = spreadOutputs[spreadWritePos]
            for (b in 0 until FFT_BINS) {
                var maxVal = if (b < FFT_BINS - 2) {
                    maxOf(curFft[b], curFft[b + 1], curFft[b + 2])
                } else {
                    curFft[b]
                }
                curSpread[b] = maxVal
                for (dt in SPREAD_TIME_OFFSETS) {
                    val prev = spreadOutputs[(spreadWritePos + dt) and (RING_FRAMES - 1)]
                    if (maxVal > prev[b]) {
                        prev[b] = maxVal
                    } else {
                        maxVal = prev[b]
                    }
                }
            }
            spreadWritePos = (spreadWritePos + 1) and (RING_FRAMES - 1)
            numSpreadFfts++

            // 5. Exact Shazam v3 2D local peak detection (verified live against amp.shazam.com)
            if (numSpreadFfts >= 46) {
                val fftMinus46 = fftOutputs[(fftWritePos - 46) and (RING_FRAMES - 1)]
                val spreadMinus49 = spreadOutputs[(spreadWritePos - 49) and (RING_FRAMES - 1)]
                val passNumber = numSpreadFfts - 46

                for (bin in 10..1014) {
                    val fftVal = fftMinus46[bin]
                    if (fftVal < (1.0 / 64.0) || fftVal < spreadMinus49[bin - 1]) continue

                    var maxNeighbor = 0.0
                    for (fo in FREQ_CHECK_OFFSETS) {
                        val fv = spreadMinus49[bin + fo]
                        if (fv > maxNeighbor) maxNeighbor = fv
                    }
                    if (fftVal <= maxNeighbor) continue

                    var isPeak = true
                    for (otherOffset in PEAK_CHECK_OFFSETS) {
                        val otherSpread = spreadOutputs[(spreadWritePos + otherOffset) and (RING_FRAMES - 1)]
                        val v = otherSpread[bin - 1]
                        if (v > maxNeighbor) {
                            maxNeighbor = v
                            if (fftVal <= maxNeighbor) {
                                isPeak = false
                                break
                            }
                        }
                    }
                    if (!isPeak) continue

                    val peakMag = (ln(maxOf(1.0 / 64.0, fftVal)) * 1477.3 + 6144.0).coerceIn(0.0, 65535.0)
                    val peakMagBefore = (ln(maxOf(1.0 / 64.0, fftMinus46[bin - 1])) * 1477.3 + 6144.0).coerceIn(0.0, 65535.0)
                    val peakMagAfter = (ln(maxOf(1.0 / 64.0, fftMinus46[bin + 1])) * 1477.3 + 6144.0).coerceIn(0.0, 65535.0)
                    val peakVar1 = peakMag * 2.0 - peakMagBefore - peakMagAfter
                    if (peakVar1 <= 0.0) continue
                    val peakVar2 = (peakMagAfter - peakMagBefore) * 32.0 / peakVar1
                    val correctedFreqBin = (bin * 64 + peakVar2.toInt()).coerceIn(0, 65535)
                    val freqHz = correctedFreqBin * (SAMPLE_RATE.toDouble() / 2.0 / 1024.0 / 64.0)

                    val bandIdx = when {
                        freqHz >= 250.0 && freqHz < 520.0 -> 0
                        freqHz >= 520.0 && freqHz < 1450.0 -> 1
                        freqHz >= 1450.0 && freqHz < 3500.0 -> 2
                        freqHz >= 3500.0 && freqHz <= 5500.0 -> 3
                        else -> -1
                    }
                    if (bandIdx >= 0) {
                        bands[bandIdx].add(
                            FrequencyPeak(
                                fftPassNumber = passNumber,
                                peakMagnitude = peakMag.toInt().coerceIn(0, 65535),
                                correctedPeakFrequencyBin = correctedFreqBin,
                            ),
                        )
                    }
                }
            }
        }

        // 6. Serialize bands into TLV payload
        val contents = ByteArrayOutputStream(2048)
        for (b in 0 until 4) {
            val list = bands[b]
            if (list.isEmpty()) continue
            val bandBuf = ByteArrayOutputStream(list.size * 6)
            var lastPass = 0
            for (peak in list) {
                var diff = peak.fftPassNumber - lastPass
                if (diff >= 255) {
                    bandBuf.write(0xFF)
                    writeIntLE(bandBuf, peak.fftPassNumber)
                    lastPass = peak.fftPassNumber
                    diff = 0
                }
                bandBuf.write(diff and 0xFF)
                writeShortLE(bandBuf, peak.peakMagnitude)
                writeShortLE(bandBuf, peak.correctedPeakFrequencyBin)
                lastPass = peak.fftPassNumber
            }
            val rawBand = bandBuf.toByteArray()
            writeIntLE(contents, BAND_BASE_ID + b)
            writeIntLE(contents, rawBand.size)
            contents.write(rawBand)
            val pad = (4 - (rawBand.size and 3)) and 3
            for (p in 0 until pad) contents.write(0)
        }
        val contentsBytes = contents.toByteArray()

        // 7. Assemble 48-byte Shazam v3 header + 8-byte root TLV + contents
        val sizeMinusHeader = 8 + contentsBytes.size
        val out = ByteArrayOutputStream(48 + sizeMinusHeader)
        writeIntLE(out, HEADER_MAGIC1)
        writeIntLE(out, 0) // CRC32 placeholder at offset 4..7
        writeIntLE(out, sizeMinusHeader)
        writeIntLE(out, HEADER_MAGIC2)
        writeIntLE(out, 0)
        writeIntLE(out, 0)
        writeIntLE(out, 0)
        writeIntLE(out, SHIFTED_SAMPLE_RATE_16K)
        writeIntLE(out, 0)
        writeIntLE(out, 0)
        writeIntLE(out, numSamples + (SAMPLE_RATE * 0.24).toInt())
        writeIntLE(out, FIXED_VALUE)
        writeIntLE(out, TLV_ROOT_ID)
        writeIntLE(out, sizeMinusHeader)
        out.write(contentsBytes)

        val result = out.toByteArray()
        val crc = CRC32()
        crc.update(result, 8, result.size - 8)
        val crcVal = crc.value.toInt()
        result[4] = (crcVal and 0xFF).toByte()
        result[5] = ((crcVal ushr 8) and 0xFF).toByte()
        result[6] = ((crcVal ushr 16) and 0xFF).toByte()
        result[7] = ((crcVal ushr 24) and 0xFF).toByte()
        return result
    }

    /**
     * Encodes 16 kHz mono PCM into a Shazam v3 data URI and returns `(uri, sampleMs)`.
     */
    fun encodeSignatureUri(pcm16k: ByteArray): Pair<String, Int> {
        val sig = buildSignature(pcm16k)
        val sampleMs = ((pcm16k.size / 2) * 1000L / SAMPLE_RATE).toInt()
        val b64 = Base64.getEncoder().encodeToString(sig)
        return "data:audio/vnd.shazam.sig;base64,$b64" to sampleMs
    }

    /**
     * Parses a Shazam discovery v5 JSON response into a [Track], or null if no match.
     */
    internal fun parseShazamResponse(json: String): Track? {
        if (json.isBlank()) return null
        return runCatching {
            val root = JSONObject(json)
            val trackObj = root.optJSONObject("track") ?: return null
            val title = trackObj.optString("title", "").trim()
            if (title.isEmpty()) return null
            val artist = trackObj.optString("subtitle", "").trim()
                .ifEmpty { "Неизвестный исполнитель" }
            val images = trackObj.optJSONObject("images")
            val cover = listOf(
                images?.optString("coverarthq", ""),
                images?.optString("coverart", ""),
                images?.optString("background", ""),
            ).firstOrNull { !it.isNullOrBlank() }?.trim()
            val url = trackObj.optString("url", "").trim().takeIf { it.isNotEmpty() }
            Track(
                title = title,
                artist = artist,
                durationSec = 0,
                cover = cover,
                url = url,
            )
        }.getOrNull()
    }

    /**
     * Generates a Shazam v3 signature from 16 kHz mono PCM and queries the Shazam API.
     */
    fun recognize(pcm16k: ByteArray): Track? {
        if (pcm16k.size < SAMPLE_RATE) return null // < 0.5s of audio
        return runCatching {
            val (uri, sampleMs) = encodeSignatureUri(pcm16k)
            val nowMs = System.currentTimeMillis()
            val payload = JSONObject().apply {
                put(
                    "geolocation",
                    JSONObject().apply {
                        put("altitude", 300)
                        put("latitude", 55.7558)
                        put("longitude", 37.6173)
                    },
                )
                put(
                    "signature",
                    JSONObject().apply {
                        put("samplems", sampleMs)
                        put("timestamp", nowMs)
                        put("uri", uri)
                    },
                )
                put("timestamp", nowMs)
                put("timezone", "Europe/Moscow")
            }.toString()

            val endpoint =
                "https://amp.shazam.com/discovery/v5/ru/RU/android/-/tag/" +
                    "${UUID.randomUUID()}/${UUID.randomUUID()}" +
                    "?sync=true&webv3=true&sampling=true&connected=&shazamapiversion=v3&sharehub=true&video=v3"

            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                doOutput = true
                doInput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Content-Language", "ru-RU")
                setRequestProperty(
                    "User-Agent",
                    "Dalvik/2.1.0 (Linux; U; Android 13; Pixel 7 Build/TQ3A.230901.001)",
                )
            }
            try {
                conn.outputStream.use { os ->
                    os.write(payload.toByteArray(Charsets.UTF_8))
                    os.flush()
                }
                if (conn.responseCode !in 200..299) return@runCatching null
                val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                parseShazamResponse(body)
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    private fun writeIntLE(out: ByteArrayOutputStream, v: Int) {
        out.write(v and 0xFF)
        out.write((v ushr 8) and 0xFF)
        out.write((v ushr 16) and 0xFF)
        out.write((v ushr 24) and 0xFF)
    }

    private fun writeShortLE(out: ByteArrayOutputStream, v: Int) {
        out.write(v and 0xFF)
        out.write((v ushr 8) and 0xFF)
    }
}
