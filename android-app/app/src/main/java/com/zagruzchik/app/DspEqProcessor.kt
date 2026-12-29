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
        private const val PEAKING_Q_10 = 1.41 // 1-октавная добротность для 10-полосного режима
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
            val count = if (gainsDb.size >= 10) 10 else BAND_COUNT
            val copy = FloatArray(count) { i ->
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
         * 64-битные коэффициенты peaking EQ biquad (RBJ Audio EQ Cookbook), нормированные по `a0`.
         */
        internal fun computePeakingCoeffs64(
            freqHz: Double,
            sampleRate: Double,
            gainDb: Double,
            q: Double = PEAKING_Q,
        ): DoubleArray {
            if (abs(gainDb) < 0.001) return doubleArrayOf(1.0, 0.0, 0.0, 0.0, 0.0)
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

            return doubleArrayOf(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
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
        ): FloatArray = computePeakingCoeffs64(freqHz, sampleRate, gainDb, q).let { c ->
            floatArrayOf(c[0].toFloat(), c[1].toFloat(), c[2].toFloat(), c[3].toFloat(), c[4].toFloat())
        }

        /**
         * 64-битные коэффициенты low-shelf biquad (Butterworth slope S = 1.0), нормированные по `a0`.
         */
        internal fun computeLowShelfCoeffs64(
            freqHz: Double,
            sampleRate: Double,
            gainDb: Double,
        ): DoubleArray {
            if (abs(gainDb) < 0.001) return doubleArrayOf(1.0, 0.0, 0.0, 0.0, 0.0)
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

            return doubleArrayOf(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
        }

        /**
         * 64-битные коэффициенты high-shelf biquad (Butterworth slope S = 1.0), нормированные по `a0`.
         */
        internal fun computeHighShelfCoeffs64(
            freqHz: Double,
            sampleRate: Double,
            gainDb: Double,
        ): DoubleArray {
            if (abs(gainDb) < 0.001) return doubleArrayOf(1.0, 0.0, 0.0, 0.0, 0.0)
            val sr = sampleRate.coerceAtLeast(8000.0)
            val f0 = freqHz.coerceIn(10.0, sr * 0.45)
            val a = 10.0.pow(gainDb / 40.0)
            val w0 = 2.0 * PI * f0 / sr
            val cosW0 = cos(w0)
            val sinW0 = sin(w0)
            val alpha = sinW0 * sqrt(0.5)
            val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha

            val b0 = a * ((a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha)
            val b1 = -2.0 * a * ((a - 1.0) + (a + 1.0) * cosW0)
            val b2 = a * ((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha)
            val a0 = (a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha
            val a1 = 2.0 * ((a - 1.0) - (a + 1.0) * cosW0)
            val a2 = (a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha

            return doubleArrayOf(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
        }

        /**
         * RBJ Audio EQ Cookbook low-shelf biquad coefficients (Butterworth slope S = 1.0)
         * normalized by `a0`: returns `floatArrayOf(b0, b1, b2, a1, a2)`.
         */
        internal fun computeLowShelfCoeffs(
            freqHz: Double,
            sampleRate: Double,
            gainDb: Double,
        ): FloatArray = computeLowShelfCoeffs64(freqHz, sampleRate, gainDb).let { c ->
            floatArrayOf(c[0].toFloat(), c[1].toFloat(), c[2].toFloat(), c[3].toFloat(), c[4].toFloat())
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

    // 64-битные коэффициенты биквадов (FP64 на ARM64 убирает шум квантования в суб-басе 30–100 Гц).
    private val b0 = DoubleArray(NUM_FILTERS) { 1.0 }
    private val b1 = DoubleArray(NUM_FILTERS)
    private val b2 = DoubleArray(NUM_FILTERS)
    private val a1 = DoubleArray(NUM_FILTERS)
    private val a2 = DoubleArray(NUM_FILTERS)
    private val filterActive = BooleanArray(NUM_FILTERS)

    // Transposed Direct Form II 64-битные состояния задержек: index = filterIndex * channels + channelIndex
    private var z1 = DoubleArray(NUM_FILTERS * 2)
    private var z2 = DoubleArray(NUM_FILTERS * 2)

    // Кроссовер Bass-Mono (150 Гц) для стерео-расширителя «Объём 3D».
    private var sideBassAlpha = 0.02
    private var sideBassLp = 0.0

    // Scratch buffer for 1..8 channel frames (allocated once, never in queueInput)
    private val frameBuf = DoubleArray(8)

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
            z1 = DoubleArray(stateSize)
            z2 = DoubleArray(stateSize)
        } else {
            z1.fill(0.0)
            z2.fill(0.0)
        }
        sideBassAlpha = 1.0 - exp(-2.0 * PI * 150.0 / sampleRate)
        sideBassLp = 0.0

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
            1f + 0.42f * (c.virt / 1000f)
        } else {
            1f
        }

        if (c.enabled) {
            val use10 = c.bands.isEmpty() && c.gainsDb.size >= 10
            for (f in 0 until BASS_BAND_INDEX) {
                val band = c.bands.getOrNull(f)
                val g = if (c.bands.isEmpty()) c.gainsDb.getOrNull(f)?.toDouble() ?: 0.0 else band?.db ?: 0.0
                if (abs(g) < 0.001) {
                    setIdentity(f)
                } else {
                    val hz = band?.hz ?: if (use10) AudioFx.FREQS_10[f].toDouble() else AudioFx.FREQS[f].toDouble()
                    val q = band?.q ?: if (use10) PEAKING_Q_10 else PEAKING_Q
                    val coeffs = computePeakingCoeffs64(hz, sampleRate, g, q)
                    setFilter(f, coeffs)
                }
            }
            val bassDb = (c.bass / 1000.0) * 6.0
            if (bassDb < 0.001) {
                setIdentity(BASS_BAND_INDEX)
            } else {
                val coeffs = computeLowShelfCoeffs64(BASS_SHELF_HZ, sampleRate, bassDb)
                setFilter(BASS_BAND_INDEX, coeffs)
            }
        } else {
            for (f in 0 until NUM_FILTERS) setIdentity(f)
        }
    }

    private fun setIdentity(f: Int) {
        b0[f] = 1.0
        b1[f] = 0.0
        b2[f] = 0.0
        a1[f] = 0.0
        a2[f] = 0.0
        filterActive[f] = false
    }

    private fun setFilter(f: Int, c: DoubleArray) {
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
                var l = (if (isFloat) inputBuffer.float else inputBuffer.short * (1f / 32768f)).toDouble()
                var r = (if (isFloat) inputBuffer.float else inputBuffer.short * (1f / 32768f)).toDouble()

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
                        // Bass-Mono (>150 Гц): суб-бас собирается к 0.85×, расширяются только СЧ/ВЧ.
                        val mid = (l + r) * 0.5
                        val side = (l - r) * 0.5
                        sideBassLp += sideBassAlpha * (side - sideBassLp)
                        val sideLow = sideBassLp
                        val sideHigh = side - sideLow
                        val newSide = sideLow * 0.85 + sideHigh * width.toDouble()
                        l = mid + newSide
                        r = mid - newSide
                    }
                }

                l *= gain.toDouble()
                r *= gain.toDouble()

                if (doLevel) {
                    val lg = updateLeveler(((l * l + r * r) * 0.5).toFloat()).toDouble()
                    l *= lg
                    r *= lg
                }

                if (isFloat) {
                    // В float-тракте не давим пики memoryless softLimit: их точно поймает MasteringLimiterProcessor.
                    val lf = l.toFloat()
                    val rf = r.toFloat()
                    out.putFloat(if (lf.isFinite()) lf.coerceIn(-4f, 4f) else 0f)
                    out.putFloat(if (rf.isFinite()) rf.coerceIn(-4f, 4f) else 0f)
                } else {
                    val lf = softLimit(l.toFloat())
                    val rf = softLimit(r.toFloat())
                    out.putShort(kotlin.math.round(lf * 32768f).toInt().coerceIn(-32768, 32767).toShort())
                    out.putShort(kotlin.math.round(rf * 32768f).toInt().coerceIn(-32768, 32767).toShort())
                }
            }
        } else {
            val chCount = channels
            val frameBytes = chCount * bytesPerSample
            val invCh = 1.0 / chCount
            while (inputBuffer.remaining() >= frameBytes) {
                var sumSq = 0.0
                for (ch in 0 until chCount) {
                    var s = (if (isFloat) inputBuffer.float else inputBuffer.short * (1f / 32768f)).toDouble()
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
                    s *= gain.toDouble()
                    frameBuf[ch] = s
                    sumSq += s * s
                }

                val lg = if (doLevel) updateLeveler((sumSq * invCh).toFloat()).toDouble() else 1.0
                for (ch in 0 until chCount) {
                    val s = (frameBuf[ch] * lg).toFloat()
                    if (isFloat) {
                        out.putFloat(if (s.isFinite()) s.coerceIn(-4f, 4f) else 0f)
                    } else {
                        out.putShort(kotlin.math.round(softLimit(s) * 32768f).toInt().coerceIn(-32768, 32767).toShort())
                    }
                }
            }
        }

        out.flip()
    }

    override fun onFlush() {
        z1.fill(0.0)
        z2.fill(0.0)
        sideBassLp = 0.0
        rmsSq = TARGET_RMS * TARGET_RMS
        levelGain = 1f
    }

    override fun onReset() {
        onFlush()
        appliedVersion = -1
    }
}
