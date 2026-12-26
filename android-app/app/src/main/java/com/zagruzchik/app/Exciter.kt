package com.zagruzchik.app

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp

/**
 * «Восстановление верхов / Studio Clarity» (эксайтер + мягкое расширение сцены + аналоговый софт-лимитер).
 * MP3 режет верхние гармоники выше ~14–16 кГц; из верхней части спектра (> 6.5 кГц) мягко строятся
 * гармонические обертоны, сцена на СЧ/ВЧ слегка раскрывается (бас остаётся плотно в моно), а на пиках
 * вместо жёсткого цифрового клиппинга работает плавный софт-лимитер.
 */
@UnstableApi
class Exciter : BaseAudioProcessor() {
    companion object {
        /** 0 — выключено, 1 — легко (Studio), 2 — сильнее (Hi-Res Clarity). Меняется на лету из настроек. */
        @Volatile var level = 0

        // Ритм для экрана плеера считается в BeatSink — по часам самого звука.
        fun beatNow(): Float? = BeatSink.beatNow()
        fun lastBeat(): Long = BeatSink.lastBeat()
        fun lastBeatAgeMs(): Long = BeatSink.lastBeatAgeMs()
        fun bandsNow(): FloatArray? = BeatSink.bandsNow()
        fun notesAfter(after: Long) = BeatSink.notesAfter(after)
    }

    private var brightness = 0f
    private fun adaptive(amount: Float, peak: Float): Float {
        brightness += (peak - brightness) * if (peak > brightness) 0.012f else 0.0004f
        return amount / (1f + 14f * brightness)
    }

    private var channels = 2
    private var isFloat = false
    private var alphaHigh = 0.5f            // фильтр верхних частот (~6.5 кГц)
    private var alphaLow = 0.02f            // фильтр суб-баса (~120 Гц, остаётся в моно)
    private var lpHigh = FloatArray(2)
    private var lpLow = FloatArray(2)

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT && inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        isFloat = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        channels = inputAudioFormat.channelCount
        lpHigh = FloatArray(channels)
        lpLow = FloatArray(channels)
        val sr = inputAudioFormat.sampleRate.toDouble().coerceAtLeast(8000.0)
        alphaHigh = (1.0 - exp(-2.0 * PI * 6500.0 / sr)).toFloat()
        alphaLow = (1.0 - exp(-2.0 * PI * 120.0 / sr)).toFloat()
        return inputAudioFormat
    }

    private fun softLimit(x: Float): Float {
        val ax = abs(x)
        if (ax <= 0.97f) return x // build 258
        val over = ax - 0.97f
        val limited = 0.97f + 0.03f * (over / (over + 0.03f))
        return if (x >= 0f) limited else -limited
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val n = inputBuffer.remaining()
        if (n == 0) return
        val out = replaceOutputBuffer(n)
        val lvl = level
        val mix = when (lvl) { 1 -> 0.20f; 2 -> 0.34f; else -> 0f }
        if (mix == 0f) {
            if (out !== inputBuffer) out.put(inputBuffer)
            out.flip()
            return
        }
        val widthBoost = if (lvl >= 2) 0.20f else 0.11f
        val lowWarmth = if (lvl >= 2) 0.08f else 0.0f
        val bytesPerSample = if (isFloat) 4 else 2
        if (channels == 2) {
            val frameBytes = bytesPerSample * 2
            while (inputBuffer.remaining() >= frameBytes) {
                val sl = if (isFloat) inputBuffer.float else inputBuffer.short / 32768f
                val sr = if (isFloat) inputBuffer.float else inputBuffer.short / 32768f

                lpHigh[0] += alphaHigh * (sl - lpHigh[0])
                lpHigh[1] += alphaHigh * (sr - lpHigh[1])
                val hiL = sl - lpHigh[0]
                val hiR = sr - lpHigh[1]

                lpLow[0] += alphaLow * (sl - lpLow[0])
                lpLow[1] += alphaLow * (sr - lpLow[1])
                val loL = lpLow[0]
                val loR = lpLow[1]

                val dL = hiL * 3.8f
                val dR = hiR * 3.8f
                val exL = dL / (1f + abs(dL)) - hiL * 0.45f
                val exR = dR / (1f + abs(dR)) - hiR * 0.45f

                // Мягкое расширение стерео только выше 120 Гц (бас остаётся собранным по центру).
                val sideHi = ((sl - loL) - (sr - loR)) * 0.5f * widthBoost
                val amount = adaptive(mix, maxOf(abs(hiL), abs(hiR)))
                var yL = sl + amount * exL + sideHi + lowWarmth * (loL / (1f + abs(loL)))
                var yR = sr + amount * exR - sideHi + lowWarmth * (loR / (1f + abs(loR)))

                yL = softLimit(yL)
                yR = softLimit(yR)
                if (isFloat) {
                    out.putFloat(yL.coerceIn(-1f, 1f))
                    out.putFloat(yR.coerceIn(-1f, 1f))
                } else {
                    out.putShort(kotlin.math.round(yL * 32768f).toInt().coerceIn(-32768, 32767).toShort())
                    out.putShort(kotlin.math.round(yR * 32768f).toInt().coerceIn(-32768, 32767).toShort())
                }
            }
        } else {
            var ch = 0
            while (inputBuffer.remaining() >= bytesPerSample) {
                val s = if (isFloat) inputBuffer.float else inputBuffer.short / 32768f
                lpHigh[ch] += alphaHigh * (s - lpHigh[ch])
                val high = s - lpHigh[ch]
                val driven = high * 3.8f
                val shaped = driven / (1f + abs(driven))
                val y = softLimit(s + adaptive(mix, abs(high)) * (shaped - high * 0.45f))
                if (isFloat) {
                    out.putFloat(y.coerceIn(-1f, 1f))
                } else {
                    out.putShort(kotlin.math.round(y * 32768f).toInt().coerceIn(-32768, 32767).toShort())
                }
                ch = if (ch + 1 >= channels) 0 else ch + 1
            }
        }
        out.flip()
    }

    override fun onFlush() {
        brightness = 0f
        lpHigh = FloatArray(channels)
        lpLow = FloatArray(channels)
    }
}
