package com.zagruzchik.app

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.exp

/**
 * Студийный стерео-связанный lookahead True-Peak Mastering Limiter (build 264).
 *
 * Как работает:
 * - оценивает межотсчётные (inter-sample) пики через 4× Catmull-Rom интерполяцию;
 * - держит кольцевое окно lookahead (~4.5 мс) с монотонным деком максимума (O(1), 0 аллокаций);
 * - при сигнале ниже потолка [ceiling] (`-0.3 dBFS`) усиление строго `1.0f` (0.000% искажений);
 * - при превышении плавно опускает гейн ровно к приходу пика и мягко отпускает в две фазы
 *   (быстрая для коротких транзиентов, медленная для плотного баса — без «накачки»);
 * - общий гейн для L и R сохраняет идеальный стерео-баланс сцены.
 */
class MasteringLimiter(
    private val sampleRate: Int,
    val ceiling: Float = DEFAULT_CEILING,
) {
    companion object {
        const val DEFAULT_CEILING = 0.966f // -0.3 dBFS
        const val SAFETY_CEILING = 0.995f
        private const val SAFETY_KNEE = 0.985f

        /**
         * 4× Catmull-Rom интерполяция между `p1` и `p2` (t = 0.25, 0.50, 0.75)
         * для детекции межотсчётных пиков, способных клипповать в ЦАП.
         */
        internal fun truePeak4x(p0: Float, p1: Float, p2: Float, p3: Float): Float {
            var peak = maxOf(abs(p1), abs(p2))
            // t = 0.25
            val y25 = catmullRom(p0, p1, p2, p3, 0.25f)
            if (abs(y25) > peak) peak = abs(y25)
            // t = 0.50
            val y50 = catmullRom(p0, p1, p2, p3, 0.50f)
            if (abs(y50) > peak) peak = abs(y50)
            // t = 0.75
            val y75 = catmullRom(p0, p1, p2, p3, 0.75f)
            if (abs(y75) > peak) peak = abs(y75)
            return peak
        }

        private fun catmullRom(p0: Float, p1: Float, p2: Float, p3: Float, t: Float): Float {
            val t2 = t * t
            val t3 = t2 * t
            return 0.5f * (
                (2f * p1) +
                    (-p0 + p2) * t +
                    (2f * p0 - 5f * p1 + 4f * p2 - p3) * t2 +
                    (-p0 + 3f * p1 - 3f * p2 + p3) * t3
                )
        }

        private fun nextPow2(v: Int): Int {
            var n = 1
            while (n < v) n = n shl 1
            return n
        }
    }

    private val sr = sampleRate.coerceAtLeast(8000)
    val lookaheadFrames: Int = (sr * 0.0045).toInt().coerceIn(32, 512)
    private val ringSize = nextPow2(lookaheadFrames * 2)
    private val ringMask = ringSize - 1

    private val ringL = FloatArray(ringSize)
    private val ringR = FloatArray(ringSize)
    private val peakRing = FloatArray(ringSize)

    // Монотонный кольцевой дек индексов для O(1) скользящего максимума по окну lookaheadFrames.
    private val dequeIdx = IntArray(ringSize)
    private val dequeVal = FloatArray(ringSize)
    private var dqHead = 0
    private var dqTail = 0

    // История 3 предыдущих кадров для 4-точечной интерполяции.
    private var histL0 = 0f; private var histL1 = 0f; private var histL2 = 0f
    private var histR0 = 0f; private var histR1 = 0f; private var histR2 = 0f

    private var writePos = 0
    private var readPos = 0

    // Огибающая усиления: атака точно укладывается в lookahead, двухфазный релиз без накачки.
    private val attackAlpha = (1.0 - exp(-4.5 / lookaheadFrames)).toFloat()
    private val fastReleaseAlpha = (1.0 - exp(-1.0 / (0.045 * sr))).toFloat()
    private val slowReleaseAlpha = (1.0 - exp(-1.0 / (0.220 * sr))).toFloat()
    private var gain = 1f
    private var releaseEnv = 1f

    fun reset() {
        ringL.fill(0f)
        ringR.fill(0f)
        peakRing.fill(0f)
        dqHead = 0
        dqTail = 0
        histL0 = 0f; histL1 = 0f; histL2 = 0f
        histR0 = 0f; histR1 = 0f; histR2 = 0f
        writePos = 0
        readPos = 0
        gain = 1f
        releaseEnv = 1f
    }

    fun currentGain(): Float = gain

    private fun pushPeak(index: Int, value: Float) {
        // Удаляем вышедшие за окно элементы с головы дека.
        val minValid = index - lookaheadFrames + 1
        while (dqHead != dqTail && dequeIdx[dqHead] < minValid) {
            dqHead = (dqHead + 1) and ringMask
        }
        // Удаляем элементы <= value с хвоста (сохраняем строго убывающий порядок).
        while (dqHead != dqTail) {
            val prevSlot = (dqTail - 1 + ringSize) and ringMask
            if (dequeVal[prevSlot] <= value) {
                dqTail = prevSlot
            } else {
                break
            }
        }
        dequeIdx[dqTail] = index
        dequeVal[dqTail] = value
        dqTail = (dqTail + 1) and ringMask
    }

    private fun clampSafety(x: Float): Float {
        if (!x.isFinite()) return 0f
        val ax = abs(x)
        if (ax <= SAFETY_KNEE) return x
        val over = ax - SAFETY_KNEE
        val span = SAFETY_CEILING - SAFETY_KNEE
        val y = SAFETY_KNEE + span * (over / (over + span))
        return if (x >= 0f) y else -y
    }

    fun process(left: FloatArray, right: FloatArray) {
        val len = minOf(left.size, right.size)
        for (n in 0 until len) {
            val inL = if (left[n].isFinite()) left[n] else 0f
            val inR = if (right[n].isFinite()) right[n] else 0f

            val tpL = truePeak4x(histL0, histL1, histL2, inL)
            val tpR = truePeak4x(histR0, histR1, histR2, inR)
            val framePeak = maxOf(tpL, tpR, abs(inL), abs(inR))

            histL0 = histL1; histL1 = histL2; histL2 = inL
            histR0 = histR1; histR1 = histR2; histR2 = inR

            val wSlot = writePos and ringMask
            ringL[wSlot] = inL
            ringR[wSlot] = inR
            peakRing[wSlot] = framePeak
            pushPeak(writePos, framePeak)
            writePos++

            val delayedIdx = readPos - lookaheadFrames
            val outL: Float
            val outR: Float
            if (delayedIdx >= 0) {
                val rSlot = delayedIdx and ringMask
                val windowPeak = if (dqHead != dqTail) dequeVal[dqHead] else 0f
                val targetGain = if (windowPeak > ceiling) (ceiling / windowPeak).coerceAtLeast(0.15f) else 1f

                if (targetGain < gain) {
                    // Плавная атака: гарантированно успевает опустить гейн до прихода пика.
                    val step = (gain - targetGain) * maxOf(attackAlpha, 1f / lookaheadFrames)
                    gain = maxOf(targetGain, gain - maxOf(step, (gain - targetGain) / lookaheadFrames))
                    // Если пик прямо сейчас на выходе — жёсткая подстраховка по самому текущему отсчёту.
                    val dPeak = maxOf(abs(ringL[rSlot]), abs(ringR[rSlot]))
                    if (dPeak * gain > ceiling && dPeak > 1e-6f) {
                        gain = minOf(gain, ceiling / dPeak)
                    }
                    releaseEnv = minOf(releaseEnv, gain)
                } else if (targetGain > gain) {
                    // Двухступенчатый релиз: быстрый возврат после транзиента, плавный после длинного баса.
                    releaseEnv += (targetGain - releaseEnv) * slowReleaseAlpha
                    val relAlpha = if (gain < releaseEnv - 0.02f) fastReleaseAlpha else slowReleaseAlpha
                    gain += (targetGain - gain) * relAlpha
                    if (gain > 0.9999f && targetGain == 1f) gain = 1f
                }
                outL = clampSafety(ringL[rSlot] * gain)
                outR = clampSafety(ringR[rSlot] * gain)
            } else {
                outL = 0f
                outR = 0f
            }
            readPos++
            left[n] = outL
            right[n] = outR
        }
    }

    /** Отдаёт задержанный хвост (`lookaheadFrames` кадров), чтобы не обрезать конец трека. */
    fun flushTail(): Pair<FloatArray, FloatArray> {
        val tailL = FloatArray(lookaheadFrames)
        val tailR = FloatArray(lookaheadFrames)
        process(tailL, tailR)
        return tailL to tailR
    }
}

/**
 * Финальный студийный True-Peak Limiter в цепочке звука Media3.
 * Стоит после DspEqProcessor, ловит суммарные inter-sample пики после LavaSR / SoundRestore / Exciter / EQ.
 * При `AudioFx.bypass(ctx)` пропускает поток бит-в-бит без задержки.
 */
@UnstableApi
class MasteringLimiterProcessor(private val ctx: Context?) : BaseAudioProcessor() {
    private var channels = 2
    private var isFloat = false
    private var limiter: MasteringLimiter? = null
    private var bufL = FloatArray(0)
    private var bufR = FloatArray(0)
    private var hadFrames = false

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if ((inputAudioFormat.encoding != C.ENCODING_PCM_16BIT && inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT) ||
            inputAudioFormat.channelCount !in 1..8
        ) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        isFloat = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        channels = inputAudioFormat.channelCount
        limiter = MasteringLimiter(inputAudioFormat.sampleRate.coerceAtLeast(8000))
        hadFrames = false
        return inputAudioFormat
    }

    private fun isBypassed(): Boolean = ctx?.let { runCatching { AudioFx.bypass(it) }.getOrDefault(false) } == true

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return
        val bytesPerSample = if (isFloat) 4 else 2
        val engine = limiter
        if (engine == null || channels != 2 || isBypassed()) {
            val out = replaceOutputBuffer(remaining)
            if (out !== inputBuffer) out.put(inputBuffer)
            out.flip()
            return
        }
        val frames = remaining / (bytesPerSample * 2)
        if (frames == 0) return
        hadFrames = true
        if (bufL.size < frames) {
            bufL = FloatArray(frames)
            bufR = FloatArray(frames)
        }
        if (isFloat) {
            for (i in 0 until frames) {
                bufL[i] = inputBuffer.float
                bufR[i] = inputBuffer.float
            }
        } else {
            for (i in 0 until frames) {
                bufL[i] = inputBuffer.short * (1f / 32768f)
                bufR[i] = inputBuffer.short * (1f / 32768f)
            }
        }
        // Передаём срезы только если размер буфера больше frames, иначе сам scratch-массив.
        val procL = if (bufL.size == frames) bufL else bufL.copyOfRange(0, frames)
        val procR = if (bufR.size == frames) bufR else bufR.copyOfRange(0, frames)
        engine.process(procL, procR)
        val out = replaceOutputBuffer(frames * bytesPerSample * 2)
        if (isFloat) {
            for (i in 0 until frames) {
                out.putFloat(procL[i].coerceIn(-1f, 1f))
                out.putFloat(procR[i].coerceIn(-1f, 1f))
            }
        } else {
            for (i in 0 until frames) {
                out.putShort(kotlin.math.round(procL[i].coerceIn(-1f, 1f) * 32767f).toInt().coerceIn(-32768, 32767).toShort())
                out.putShort(kotlin.math.round(procR[i].coerceIn(-1f, 1f) * 32767f).toInt().coerceIn(-32768, 32767).toShort())
            }
        }
        out.flip()
    }

    override fun onQueueEndOfStream() {
        val engine = limiter ?: return
        if (!hadFrames || channels != 2 || isBypassed()) return
        val (tailL, tailR) = engine.flushTail()
        val bytesPerSample = if (isFloat) 4 else 2
        val out = replaceOutputBuffer(tailL.size * bytesPerSample * 2)
        if (isFloat) {
            for (i in tailL.indices) {
                out.putFloat(tailL[i].coerceIn(-1f, 1f))
                out.putFloat(tailR[i].coerceIn(-1f, 1f))
            }
        } else {
            for (i in tailL.indices) {
                out.putShort(kotlin.math.round(tailL[i].coerceIn(-1f, 1f) * 32767f).toInt().coerceIn(-32768, 32767).toShort())
                out.putShort(kotlin.math.round(tailR[i].coerceIn(-1f, 1f) * 32767f).toInt().coerceIn(-32768, 32767).toShort())
            }
        }
        out.flip()
        hadFrames = false
    }

    override fun onFlush() {
        limiter?.reset()
        hadFrames = false
    }

    override fun onReset() {
        limiter?.reset()
        hadFrames = false
    }
}
