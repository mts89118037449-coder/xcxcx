package com.zagruzchik.app

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Software PCM DSP Equalizer, Bass Low-Shelf, Stereo Widener & Auto Loudness Leveler
 * for Media3 1.8.0 (`BaseAudioProcessor`).
 *
 * Works on `C.ENCODING_PCM_16BIT` (1..8 channels) with zero per-sample allocations.
 */
@UnstableApi
class DspEqProcessor : BaseAudioProcessor() {

    private class Config(
        val enabled: Boolean = false,
        val replayDb: Float = 0f,
        val preamp: Double? = null,
        val gainsDb: FloatArray = FloatArray(BAND_COUNT),
        val bass: Int = 0,
        val virt: Int = 0,
        val protectPeaks: Boolean = true,
        val leveling: Boolean = false,
        val quietBoostDb: Int = 0,
        val bands: List<Parametric.Band> = emptyList(),
    )

    companion object {
        private const val BAND_COUNT = 5
        private const val BASS_BAND_INDEX = 10
        private const val NUM_FILTERS = 11
        private const val PEAKING_Q = 1.0
        private const val BASS_SHELF_HZ = 95.0
        private const val TARGET_RMS = 0.16f
        private const val MIN_LEVEL_GAIN = 0.45f
        private const val MAX_LEVEL_GAIN = 2.2f
        private const val LIMITER_KNEE = 0.97f // build 258: 0.88 давил пики каждой громкой песни

        @Volatile
        private var config = Config()

        /** Incremented on every [configure] call so the audio thread refreshes coefficients lock-free. */
        @Volatile
        var version: Int = 0
            private set

        @Synchronized
        fun configure(
            enabled: Boolean,
            gainsDb: FloatArray,
            bass: Int,
            virt: Int,
            protectPeaks: Boolean,
            leveling: Boolean,
            quietBoostDb: Int,
            bands: List<Parametric.Band> = emptyList(),
            replayDb: Float = 0f,
            preamp: Double? = null,
        ) {
            val copy = FloatArray(BAND_COUNT) { i ->
                if (i < gainsDb.size) gainsDb[i].coerceIn(-AudioFx.MAX_DB, AudioFx.MAX_DB) else 0f
            }
            config = Config(
                enabled = enabled,
                bands = bands.toList(),
                replayDb = replayDb,
                preamp = preamp,
                gainsDb = copy,
                bass = bass.coerceIn(0, 1000),
                virt = virt.coerceIn(0, 1000),
                protectPeaks = protectPeaks,
                leveling = leveling,
                quietBoostDb = quietBoostDb.coerceIn(0, AudioFx.MAX_QUIET_BOOST_DB),
            )
            version++
        }

        /** Returns true when all DSP stages are off and `queueInput` can take the zero-copy fast path. */
        internal fun isBypassed(): Boolean {
            val c = config
            return c.replayDb == 0f && !c.enabled && !c.leveling && c.quietBoostDb <= 0
        }

        /**
         * RBJ Audio EQ Cookbook peaking EQ biquad coefficients normalized by `a0`:
         * returns `floatArrayOf(b0, b1, b2, a1, a2)`.
         */
        internal fun computePeakingCoeffs(
            freqHz: Double,
            sampleRate: Double,
            gainDb: Double,
            q: Double = PEAKING_Q,
        ): FloatArray {
            if (abs(gainDb) < 0.001) return floatArrayOf(1f, 0f, 0f, 0f, 0f)
            val sr = sampleRate.coerceAtLeast(8000.0)
            val f0 = freqHz.coerceIn(10.0, sr * 0.45)
            val a = 10.0.pow(gainDb / 40.0)
            val w0 = 2.0 * PI * f0 / sr
            val cosW0 = cos(w0)
            val sinW0 = sin(w0)
            val alpha = sinW0 / (2.0 * q.coerceAtLeast(0.1))

            val b0 = 1.0 + alpha * a
            val b1 = -2.0 * cosW0
            val b2 = 1.0 - alpha * a
            val a0 = 1.0 + alpha / a
            val a1 = -2.0 * cosW0
            val a2 = 1.0 - alpha / a

            return floatArrayOf(
                (b0 / a0).toFloat(),
                (b1 / a0).toFloat(),
                (b2 / a0).toFloat(),
                (a1 / a0).toFloat(),
                (a2 / a0).toFloat(),
            )
        }

        /**
         * RBJ Audio EQ Cookbook low-shelf biquad coefficients (Butterworth slope S = 1.0)
         * normalized by `a0`: returns `floatArrayOf(b0, b1, b2, a1, a2)`.
         */
        internal fun computeLowShelfCoeffs(
            freqHz: Double,
            sampleRate: Double,
            gainDb: Double,
        ): FloatArray {
            if (abs(gainDb) < 0.001) return floatArrayOf(1f, 0f, 0f, 0f, 0f)
            val sr = sampleRate.coerceAtLeast(8000.0)
            val f0 = freqHz.coerceIn(10.0, sr * 0.45)
            val a = 10.0.pow(gainDb / 40.0)
            val w0 = 2.0 * PI * f0 / sr
            val cosW0 = cos(w0)
            val sinW0 = sin(w0)
            val alpha = sinW0 * sqrt(0.5)
            val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha

            val b0 = a * ((a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha)
            val b1 = 2.0 * a * ((a - 1.0) - (a + 1.0) * cosW0)
            val b2 = a * ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha)
            val a0 = (a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha
            val a1 = -2.0 * ((a - 1.0) + (a + 1.0) * cosW0)
            val a2 = (a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha

            return floatArrayOf(
                (b0 / a0).toFloat(),
                (b1 / a0).toFloat(),
                (b2 / a0).toFloat(),
                (a1 / a0).toFloat(),
                (a2 / a0).toFloat(),
            )
        }

        /** C1-smooth soft limiter above [LIMITER_KNEE] (0.88), asymptoting at 1.0. */
        internal fun softLimit(x: Float): Float {
            val ax = abs(x)
            if (ax <= LIMITER_KNEE) return x
            val over = ax - LIMITER_KNEE
            val headroom = 1f - LIMITER_KNEE
            val limited = LIMITER_KNEE + headroom * (over / (over + headroom))
            return if (x >= 0f) limited else -limited
        }
    }

    private var channels = 2
    private var isFloat = false
    private var sampleRate = 48000.0

    // Per-filter normalized biquad coefficients (5 peaking bands + 1 low-shelf bass)
    private val b0 = FloatArray(NUM_FILTERS) { 1f }
    private val b1 = FloatArray(NUM_FILTERS)
    private val b2 = FloatArray(NUM_FILTERS)
    private val a1 = FloatArray(NUM_FILTERS)
    private val a2 = FloatArray(NUM_FILTERS)
    private val filterActive = BooleanArray(NUM_FILTERS)

    // Transposed Direct Form II delay states: index = filterIndex * channels + channelIndex
    private var z1 = FloatArray(NUM_FILTERS * 2)
    private var z2 = FloatArray(NUM_FILTERS * 2)

    // Scratch buffer for 1..8 channel frames (allocated once, never in queueInput)
    private val frameBuf = FloatArray(8)

    // Active audio-thread snapshot parameters
    private var appliedVersion = -1
    private var localEqEnabled = false
    private var localLeveling = false
    private var staticGain = 1f
    private var sideGain = 1f

    // Smooth RMS auto-leveler state
    private var rmsAlpha = 0.00007f
    private var attackAlpha = 0.0005f
    private var releaseAlpha = 0.00005f
    private var rmsSq = TARGET_RMS * TARGET_RMS
    private var levelGain = 1f

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if ((inputAudioFormat.encoding != C.ENCODING_PCM_16BIT && inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT) ||
            inputAudioFormat.channelCount !in 1..8
        ) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        isFloat = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        channels = inputAudioFormat.channelCount
        sampleRate = inputAudioFormat.sampleRate.toDouble().coerceAtLeast(8000.0)

        val stateSize = NUM_FILTERS * channels
        if (z1.size != stateSize) {
            z1 = FloatArray(stateSize)
            z2 = FloatArray(stateSize)
        } else {
            z1.fill(0f)
            z2.fill(0f)
        }

        rmsAlpha = (1.0 - exp(-1.0 / (0.30 * sampleRate))).toFloat()
        attackAlpha = (1.0 - exp(-1.0 / (0.04 * sampleRate))).toFloat()
        releaseAlpha = (1.0 - exp(-1.0 / (0.45 * sampleRate))).toFloat()
        rmsSq = TARGET_RMS * TARGET_RMS
        levelGain = 1f

        appliedVersion = -1
        refreshParamsIfNeeded()
        return inputAudioFormat
    }

    private fun refreshParamsIfNeeded() {
        val v = version
        if (v == appliedVersion) return
        val c = config
        appliedVersion = v

        localEqEnabled = c.enabled
        localLeveling = c.leveling

        val headroomDb = if (c.enabled && c.protectPeaks) {
            if (c.bands.isEmpty()) AudioFx.headroom(c.gainsDb, c.bass)
            else (c.preamp?.let { -it } ?: c.bands.sumOf { it.db.coerceAtLeast(0.0) }).toFloat() + 6f*c.bass/1000f
        } else {
            0f
        }
        val netDb = c.replayDb + c.quietBoostDb.toDouble() - headroomDb.toDouble()
        staticGain = 10.0.pow(netDb / 20.0).toFloat()

        sideGain = if (c.enabled && c.virt > 0) {
            1f + 0.35f * (c.virt / 1000f)
        } else {
            1f
        }

        if (c.enabled) {
            for (f in 0 until BASS_BAND_INDEX) {
                val band=c.bands.getOrNull(f)
                val g = if (c.bands.isEmpty()) c.gainsDb.getOrNull(f)?.toDouble() ?: 0.0 else band?.db ?: 0.0
                if (abs(g) < 0.001) {
                    setIdentity(f)
                } else {
                    val coeffs = computePeakingCoeffs(band?.hz ?: AudioFx.FREQS[f].toDouble(), sampleRate, g, band?.q ?: PEAKING_Q)
                    setFilter(f, coeffs)
                }
            }
            val bassDb = (c.bass / 1000.0) * 6.0
            if (bassDb < 0.001) {
                setIdentity(BASS_BAND_INDEX)
            } else {
                val coeffs = computeLowShelfCoeffs(BASS_SHELF_HZ, sampleRate, bassDb)
                setFilter(BASS_BAND_INDEX, coeffs)
            }
        } else {
            for (f in 0 until NUM_FILTERS) setIdentity(f)
        }
    }

    private fun setIdentity(f: Int) {
        b0[f] = 1f
        b1[f] = 0f
        b2[f] = 0f
        a1[f] = 0f
        a2[f] = 0f
        filterActive[f] = false
    }

    private fun setFilter(f: Int, c: FloatArray) {
        b0[f] = c[0]
        b1[f] = c[1]
        b2[f] = c[2]
        a1[f] = c[3]
        a2[f] = c[4]
        filterActive[f] = true
    }

    private fun updateLeveler(frameMeanSq: Float): Float {
        rmsSq += rmsAlpha * (frameMeanSq - rmsSq)
        if (rmsSq > 1e-6f) {
            val rms = sqrt(rmsSq)
            val target = (TARGET_RMS / rms).coerceIn(MIN_LEVEL_GAIN, MAX_LEVEL_GAIN)
            val alpha = if (target < levelGain) attackAlpha else releaseAlpha
            levelGain += alpha * (target - levelGain)
        } else {
            levelGain += releaseAlpha * (1f - levelGain)
        }
        return levelGain
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return
        val out = replaceOutputBuffer(remaining)

        if (isBypassed()) {
            if (out !== inputBuffer) out.put(inputBuffer)
            out.flip()
            return
        }

        refreshParamsIfNeeded()

        val doEq = localEqEnabled
        val doLevel = localLeveling
        val gain = staticGain
        val width = sideGain
        val doWidth = doEq && width != 1f && channels == 2

        val bytesPerSample = if (isFloat) 4 else 2
        if (channels == 2) {
            val frameBytes = bytesPerSample * 2
            while (inputBuffer.remaining() >= frameBytes) {
                var l = if (isFloat) inputBuffer.float else inputBuffer.short * (1f / 32768f)
                var r = if (isFloat) inputBuffer.float else inputBuffer.short * (1f / 32768f)

                if (doEq) {
                    for (f in 0 until NUM_FILTERS) {
                        if (!filterActive[f]) continue
                        val fb0 = b0[f]
                        val fb1 = b1[f]
                        val fb2 = b2[f]
                        val fa1 = a1[f]
                        val fa2 = a2[f]

                        val idxL = f * 2
                        val yL = fb0 * l + z1[idxL]
                        z1[idxL] = fb1 * l - fa1 * yL + z2[idxL]
                        z2[idxL] = fb2 * l - fa2 * yL
                        l = yL

                        val idxR = idxL + 1
                        val yR = fb0 * r + z1[idxR]
                        z1[idxR] = fb1 * r - fa1 * yR + z2[idxR]
                        z2[idxR] = fb2 * r - fa2 * yR
                        r = yR
                    }
                    if (doWidth) {
                        val mid = (l + r) * 0.5f
                        val side = (l - r) * 0.5f * width
                        l = mid + side
                        r = mid - side
                    }
                }

                l *= gain
                r *= gain

                if (doLevel) {
                    val lg = updateLeveler((l * l + r * r) * 0.5f)
                    l *= lg
                    r *= lg
                }

                l = softLimit(l)
                r = softLimit(r)
                if (isFloat) {
                    out.putFloat(l.coerceIn(-1f, 1f))
                    out.putFloat(r.coerceIn(-1f, 1f))
                } else {
                    out.putShort(kotlin.math.round(l * 32768f).toInt().coerceIn(-32768, 32767).toShort())
                    out.putShort(kotlin.math.round(r * 32768f).toInt().coerceIn(-32768, 32767).toShort())
                }
            }
        } else {
            val chCount = channels
            val frameBytes = chCount * bytesPerSample
            val invCh = 1f / chCount
            while (inputBuffer.remaining() >= frameBytes) {
                var sumSq = 0f
                for (ch in 0 until chCount) {
                    var s = if (isFloat) inputBuffer.float else inputBuffer.short * (1f / 32768f)
                    if (doEq) {
                        for (f in 0 until NUM_FILTERS) {
                            if (!filterActive[f]) continue
                            val idx = f * chCount + ch
                            val y = b0[f] * s + z1[idx]
                            z1[idx] = b1[f] * s - a1[f] * y + z2[idx]
                            z2[idx] = b2[f] * s - a2[f] * y
                            s = y
                        }
                    }
                    s *= gain
                    frameBuf[ch] = s
                    sumSq += s * s
                }

                val lg = if (doLevel) updateLeveler(sumSq * invCh) else 1f
                for (ch in 0 until chCount) {
                    val y = softLimit(frameBuf[ch] * lg)
                    if (isFloat) {
                        out.putFloat(y.coerceIn(-1f, 1f))
                    } else {
                        out.putShort(kotlin.math.round(y * 32768f).toInt().coerceIn(-32768, 32767).toShort())
                    }
                }
            }
        }

        out.flip()
    }

    override fun onFlush() {
        z1.fill(0f)
        z2.fill(0f)
        rmsSq = TARGET_RMS * TARGET_RMS
        levelGain = 1f
    }

    override fun onReset() {
        onFlush()
        appliedVersion = -1
    }
}
