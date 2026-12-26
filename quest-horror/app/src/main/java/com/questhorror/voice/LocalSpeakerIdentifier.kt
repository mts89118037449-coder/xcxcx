package com.questhorror.voice

import com.questhorror.model.Player
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Локальное распознавание говорящего v1.0.0:
 *  - спектральное вычитание стационарного шума комнаты (по 15% самых тихих кадров);
 *  - 20 MFCC + 20 delta-MFCC + оценка F0 + спектральный центроид и роллофф (86 признаков);
 *  - оценка качества записи контрольной фразы (SampleQuality);
 *  - адаптивный порог уверенности по voiceSpread.
 */
object LocalSpeakerIdentifier {

    const val SAMPLE_RATE = 16000
    private const val FRAME_SIZE = 400
    private const val FRAME_HOP = 160
    private const val FFT_SIZE = 512
    private const val NUM_MELS = 26
    private const val NUM_MFCC = 20
    const val EMBEDDING_DIM = NUM_MFCC * 4 + 6

    enum class SampleQuality(val labelRu: String) {
        OK("Отличная запись"),
        TOO_SHORT("Слишком коротко — скажи целую фразу"),
        TOO_QUIET("Слишком тихо — говори ближе к телефону"),
        TOO_NOISY("Слишком шумно — попроси всех замолчать")
    }

    data class SpeakerFeatures(
        val embedding: FloatArray,
        val activeSpeechSec: Float,
        val snrDb: Float
    )

    private val hamming = FloatArray(FRAME_SIZE) { i ->
        (0.54 - 0.46 * cos(2.0 * PI * i / (FRAME_SIZE - 1))).toFloat()
    }
    private val melFilterBank: Array<FloatArray> by lazy { buildMelFilterBank() }

    /** Оценка качества контрольной фразы при регистрации голосового профиля. */
    fun evaluateSampleQuality(audio: FloatArray, sampleRate: Int = SAMPLE_RATE): SampleQuality {
        if (audio.size < FRAME_SIZE * 10) return SampleQuality.TOO_SHORT
        val peak = audio.maxOfOrNull { kotlin.math.abs(it) } ?: 0f
        if (peak < 0.015f) return SampleQuality.TOO_QUIET
        val features = extractEmbedding(audio, sampleRate) ?: return SampleQuality.TOO_SHORT
        return when {
            features.activeSpeechSec < 0.45f -> SampleQuality.TOO_SHORT
            features.snrDb < 4.5f -> SampleQuality.TOO_NOISY
            else -> SampleQuality.OK
        }
    }

    fun extractEmbedding(audio: FloatArray, sampleRate: Int = SAMPLE_RATE): SpeakerFeatures? {
        if (audio.size < FRAME_SIZE * 10) return null

        val signal = FloatArray(audio.size)
        signal[0] = audio[0]
        for (i in 1 until audio.size) signal[i] = audio[i] - 0.97f * audio[i - 1]

        val numFrames = (signal.size - FRAME_SIZE) / FRAME_HOP + 1
        if (numFrames < 10) return null

        val frameRms = FloatArray(numFrames)
        for (f in 0 until numFrames) {
            val start = f * FRAME_HOP
            var sumSq = 0.0
            for (i in 0 until FRAME_SIZE) {
                val s = audio[start + i].toDouble()
                sumSq += s * s
            }
            frameRms[f] = sqrt(sumSq / FRAME_SIZE).toFloat()
        }

        val sortedRms = frameRms.copyOf().apply { sort() }
        val p15 = sortedRms[(numFrames * 0.15f).toInt().coerceIn(0, numFrames - 1)]
        val noiseFloor = max(0.002f, p15)
        val speechPeak = sortedRms[(numFrames * 0.92f).toInt().coerceIn(0, numFrames - 1)]
        val vadThreshold = if (speechPeak < 0.015f) {
            Float.MAX_VALUE
        } else if (noiseFloor > speechPeak * 0.25f) {
            max(0.012f, speechPeak * 0.25f)
        } else {
            max(0.012f, max(noiseFloor * 2.2f, speechPeak * 0.22f))
        }

        val activeIndices = mutableListOf<Int>()
        val quietIndices = mutableListOf<Int>()
        var speechEnergySum = 0.0
        for (f in 0 until numFrames) {
            if (frameRms[f] >= vadThreshold) {
                activeIndices += f
                speechEnergySum += frameRms[f] * frameRms[f]
            } else if (frameRms[f] <= p15 * 1.35f) {
                quietIndices += f
            }
        }

        val activeSec = activeIndices.size * FRAME_HOP.toFloat() / sampleRate
        if (activeSec < 0.38f || activeIndices.size < 20) return null

        val speechRms = sqrt(speechEnergySum / activeIndices.size).toFloat()
        val effectiveFloor = if (noiseFloor > speechPeak * 0.25f) 0.008f else noiseFloor
        val snrDb = (20.0 * log10((speechRms / effectiveFloor).coerceAtLeast(1.01f))).toFloat()

        // Спектральная оценка стационарного шума комнаты (если есть тихие кадры).
        val real = DoubleArray(FFT_SIZE)
        val imag = DoubleArray(FFT_SIZE)
        val noiseSpectrum = FloatArray(FFT_SIZE / 2 + 1)
        if (quietIndices.size >= 4) {
            val sampleQuiet = quietIndices.take(24)
            for (fi in sampleQuiet) {
                val start = fi * FRAME_HOP
                for (i in 0 until FFT_SIZE) {
                    real[i] = if (i < FRAME_SIZE) (signal[start + i] * hamming[i]).toDouble() else 0.0
                    imag[i] = 0.0
                }
                fft(real, imag)
                for (k in 0..FFT_SIZE / 2) {
                    noiseSpectrum[k] += (real[k] * real[k] + imag[k] * imag[k]).toFloat() / sampleQuiet.size
                }
            }
        }

        val mfccFrames = ArrayList<FloatArray>(activeIndices.size)
        val f0Values = ArrayList<Float>(activeIndices.size)
        val centroids = ArrayList<Float>(activeIndices.size)
        val rolloffs = ArrayList<Float>(activeIndices.size)
        val power = FloatArray(FFT_SIZE / 2 + 1)

        for (frameIdx in activeIndices) {
            val start = frameIdx * FRAME_HOP
            for (i in 0 until FFT_SIZE) {
                real[i] = if (i < FRAME_SIZE) (signal[start + i] * hamming[i]).toDouble() else 0.0
                imag[i] = 0.0
            }
            fft(real, imag)

            var totalPower = 1e-12
            var weightedFreq = 0.0
            for (k in 0..FFT_SIZE / 2) {
                val rawP = (real[k] * real[k] + imag[k] * imag[k]).toFloat()
                // Мягкое спектральное вычитание шума комнаты с полом 15%.
                val p = max(rawP * 0.15f, rawP - noiseSpectrum[k] * 0.60f)
                power[k] = p
                totalPower += p
                weightedFreq += p * k * sampleRate / FFT_SIZE
            }

            centroids += ((weightedFreq / totalPower) / (sampleRate / 2.0)).toFloat()
            var cumulative = 0.0
            var rolloffBin = FFT_SIZE / 2
            val targetPower = totalPower * 0.85
            for (k in 0..FFT_SIZE / 2) {
                cumulative += power[k]
                if (cumulative >= targetPower) { rolloffBin = k; break }
            }
            rolloffs += rolloffBin.toFloat() / (FFT_SIZE / 2)
            mfccFrames += computeMfcc(power)
            estimateF0(audio, start, FRAME_SIZE, sampleRate)?.let { f0Values += it }
        }

        val deltaFrames = ArrayList<FloatArray>(mfccFrames.size)
        for (i in mfccFrames.indices) {
            val prev = mfccFrames[max(0, i - 1)]
            val next = mfccFrames[min(mfccFrames.lastIndex, i + 1)]
            deltaFrames += FloatArray(NUM_MFCC) { c -> (next[c] - prev[c]) * 0.5f }
        }

        val vec = FloatArray(EMBEDDING_DIM)
        val n = mfccFrames.size.toFloat()
        for (c in 0 until NUM_MFCC) {
            var sum = 0f; for (fr in mfccFrames) sum += fr[c]
            val mean = sum / n
            var sq = 0f; for (fr in mfccFrames) { val d = fr[c] - mean; sq += d * d }
            val w = if (c == 0) 0.25f else 1.0f
            vec[c] = mean * w
            vec[NUM_MFCC + c] = sqrt(sq / n) * w
        }
        for (c in 0 until NUM_MFCC) {
            var sum = 0f; for (fr in deltaFrames) sum += fr[c]
            val mean = sum / n
            var sq = 0f; for (fr in deltaFrames) { val d = fr[c] - mean; sq += d * d }
            vec[NUM_MFCC * 2 + c] = mean * 0.8f
            vec[NUM_MFCC * 3 + c] = sqrt(sq / n) * 0.8f
        }

        val f0Mean = if (f0Values.isNotEmpty()) f0Values.average().toFloat() else 160f
        val f0Std = if (f0Values.size > 1) sqrt(f0Values.map { (it - f0Mean) * (it - f0Mean) }.average()).toFloat() else 0f
        vec[80] = ((f0Mean - 180f) / 90f) * 2.4f
        vec[81] = (f0Std / 60f) * 1.1f

        val cMean = centroids.average().toFloat()
        val cStd = sqrt(centroids.map { (it - cMean) * (it - cMean) }.average()).toFloat()
        val rMean = rolloffs.average().toFloat()
        val rStd = sqrt(rolloffs.map { (it - rMean) * (it - rMean) }.average()).toFloat()
        vec[82] = (cMean - 0.25f) * 3.0f
        vec[83] = cStd * 2.0f
        vec[84] = (rMean - 0.45f) * 2.4f
        vec[85] = rStd * 1.8f

        return SpeakerFeatures(l2Normalize(vec), activeSec, snrDb)
    }

    fun mergeEnrollmentSamples(samples: List<FloatArray>): Pair<FloatArray, Float> {
        require(samples.isNotEmpty()) { "Нет записей для голосового профиля" }
        val dim = samples.first().size
        val mean = FloatArray(dim)
        for (s in samples) for (i in 0 until dim) mean[i] += s[i]
        val centroid = l2Normalize(mean)
        val spread = if (samples.size >= 2) {
            samples.map { 1f - cosineSimilarity(centroid, it) }.average().toFloat().coerceIn(0.05f, 0.25f)
        } else 0.14f
        return centroid to spread
    }

    fun identify(audio: FloatArray, players: List<Player>): Identification {
        val enrolled = players.filter { it.hasVoiceProfile }
        if (enrolled.isEmpty()) return Identification(null, 0f)

        val features = extractEmbedding(audio) ?: return Identification(null, 0f)
        val scored = enrolled.map { p -> p to cosineSimilarity(features.embedding, p.voiceEmbedding!!) }
            .sortedByDescending { it.second }

        val (bestPlayer, bestSim) = scored.first()
        val secondSim = scored.getOrNull(1)?.second ?: -1f
        val margin = if (scored.size > 1) bestSim - secondSim else 1f

        val matchThreshold = (0.78f - (bestPlayer.voiceSpread - 0.12f).coerceIn(0f, 0.08f) * 0.4f).coerceIn(0.73f, 0.80f)
        if (bestSim >= matchThreshold && (scored.size == 1 || margin >= 0.045f)) {
            val confidence = (0.72f + ((bestSim - matchThreshold) / (1f - matchThreshold)) * 0.27f).coerceIn(0.72f, 0.99f)
            return Identification(bestPlayer, confidence)
        }

        if (features.activeSpeechSec >= 0.65f && features.snrDb >= 6.5f && bestSim < 0.63f) {
            val strangerConf = (0.72f + ((0.63f - bestSim) / 0.45f) * 0.24f).coerceIn(0.72f, 0.96f)
            return Identification(null, strangerConf)
        }

        val lowConf = (0.30f + ((bestSim - 0.50f) / 0.35f) * 0.34f).coerceIn(0.25f, 0.64f)
        return Identification(bestPlayer.takeIf { bestSim >= 0.66f }, lowConf)
    }

    fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size || a.isEmpty()) return 0f
        var dot = 0.0; var na = 0.0; var nb = 0.0
        for (i in a.indices) { dot += a[i] * b[i]; na += a[i] * a[i]; nb += b[i] * b[i] }
        val denom = sqrt(na * nb)
        return if (denom <= 1e-9) 0f else (dot / denom).toFloat().coerceIn(-1f, 1f)
    }

    private fun l2Normalize(vec: FloatArray): FloatArray {
        var normSq = 0.0; for (v in vec) normSq += v * v
        val norm = sqrt(normSq).toFloat()
        return if (norm <= 1e-6f) vec else FloatArray(vec.size) { i -> vec[i] / norm }
    }

    private fun computeMfcc(power: FloatArray): FloatArray {
        val logMel = DoubleArray(NUM_MELS)
        for (m in 0 until NUM_MELS) {
            var energy = 1e-9
            val filt = melFilterBank[m]
            for (k in filt.indices) energy += power[k] * filt[k]
            logMel[m] = ln(energy)
        }
        return FloatArray(NUM_MFCC) { c ->
            var sum = 0.0
            for (m in 0 until NUM_MELS) sum += logMel[m] * cos(PI * c * (m + 0.5) / NUM_MELS)
            sum.toFloat()
        }
    }

    private fun buildMelFilterBank(): Array<FloatArray> {
        val minMel = hzToMel(80.0); val maxMel = hzToMel(7600.0)
        val bins = IntArray(NUM_MELS + 2) { i ->
            val hz = melToHz(minMel + (maxMel - minMel) * i / (NUM_MELS + 1))
            ((FFT_SIZE + 1) * hz / SAMPLE_RATE).toInt().coerceIn(0, FFT_SIZE / 2)
        }
        return Array(NUM_MELS) { m ->
            val filter = FloatArray(FFT_SIZE / 2 + 1)
            val l = bins[m]; val c = bins[m + 1]; val r = bins[m + 2]
            if (c > l) for (k in l until c) filter[k] = (k - l).toFloat() / (c - l)
            if (r > c) for (k in c..r) filter[k] = (r - k).toFloat() / (r - c)
            filter
        }
    }

    private fun estimateF0(audio: FloatArray, start: Int, len: Int, sampleRate: Int): Float? {
        val minLag = (sampleRate / 420.0).toInt()
        val maxLag = min(len - 2, (sampleRate / 70.0).toInt())
        if (maxLag <= minLag) return null
        var zeroLag = 0.0
        for (i in 0 until len) { val s = audio[start + i].toDouble(); zeroLag += s * s }
        if (zeroLag < 1e-4) return null
        var bestLag = -1; var bestCorr = 0.0
        for (lag in minLag..maxLag) {
            var corr = 0.0
            for (i in 0 until len - lag) corr += audio[start + i] * audio[start + i + lag]
            val nc = corr / zeroLag
            if (nc > bestCorr) { bestCorr = nc; bestLag = lag }
        }
        return if (bestCorr >= 0.36 && bestLag > 0) sampleRate.toFloat() / bestLag else null
    }

    private fun hzToMel(hz: Double): Double = 2595.0 * log10(1.0 + hz / 700.0)
    private fun melToHz(mel: Double): Double = 700.0 * (Math.pow(10.0, mel / 2595.0) - 1.0)

    private fun fft(real: DoubleArray, imag: DoubleArray) {
        val n = real.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) {
                val tr = real[i]; real[i] = real[j]; real[j] = tr
                val ti = imag[i]; imag[i] = imag[j]; imag[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val half = len shr 1
            val ang = -2.0 * PI / len
            val wLenR = cos(ang); val wLenI = kotlin.math.sin(ang)
            var i = 0
            while (i < n) {
                var wr = 1.0; var wi = 0.0
                for (k in 0 until half) {
                    val ur = real[i + k]; val ui = imag[i + k]
                    val vr = real[i + k + half] * wr - imag[i + k + half] * wi
                    val vi = real[i + k + half] * wi + imag[i + k + half] * wr
                    real[i + k] = ur + vr; imag[i + k] = ui + vi
                    real[i + k + half] = ur - vr; imag[i + k + half] = ui - vi
                    val nextWr = wr * wLenR - wi * wLenI
                    wi = wr * wLenI + wi * wLenR; wr = nextWr
                }
                i += len
            }
            len = len shl 1
        }
    }
}
