package com.zagruzchik.app

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessingPipeline
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import com.google.common.collect.ImmutableList
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

/**
 * Регрессионные тесты хотфикса build 262:
 * воспроизводят краш Media3 на устройстве (`IllegalArgumentException: The source buffer is this buffer`),
 * возникавший когда первый процессор задерживал старт на 140 мс и `AudioProcessingPipeline.getOutput()`
 * прогонял `AudioProcessor.EMPTY_BUFFER` через `Exciter` при `Exciter.level == 0`.
 */
class AudioPipeline262Test {

    private class DelayPassProcessor(private val delayFrames: Int) : BaseAudioProcessor() {
        private var bytesPerFrame = 4
        private var held = ByteArray(0)
        private var heldLen = 0

        override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
            bytesPerFrame = inputAudioFormat.bytesPerFrame
            held = ByteArray(delayFrames * bytesPerFrame)
            heldLen = 0
            return inputAudioFormat
        }

        override fun queueInput(inputBuffer: ByteBuffer) {
            val rem = inputBuffer.remaining()
            if (rem == 0) return
            val incoming = ByteArray(rem)
            inputBuffer.get(incoming)
            val combined = ByteArray(heldLen + incoming.size)
            System.arraycopy(held, 0, combined, 0, heldLen)
            System.arraycopy(incoming, 0, combined, heldLen, incoming.size)
            val holdBytes = delayFrames * bytesPerFrame
            val emitLen = (combined.size - holdBytes).coerceAtLeast(0)
            if (emitLen > 0) {
                val out = replaceOutputBuffer(emitLen)
                out.put(combined, 0, emitLen)
                out.flip()
            }
            heldLen = combined.size - emitLen
            held = ByteArray(maxOf(holdBytes, heldLen))
            System.arraycopy(combined, emitLen, held, 0, heldLen)
        }

        override fun onQueueEndOfStream() {
            if (heldLen > 0) {
                val out = replaceOutputBuffer(heldLen)
                out.put(held, 0, heldLen)
                out.flip()
                heldLen = 0
            }
        }
    }

    @Test
    fun exciterHandlesEmptyBufferInBypassAndActiveModes() {
        try {
            for (enc in listOf(C.ENCODING_PCM_16BIT, C.ENCODING_PCM_FLOAT)) {
                val fmt = AudioProcessor.AudioFormat(44100, 2, enc)
                for (lvl in listOf(0, 1, 2)) {
                    Exciter.level = lvl
                    val exc = Exciter()
                    exc.configure(fmt)
                    exc.flush()
                    exc.queueInput(AudioProcessor.EMPTY_BUFFER)
                    val out = exc.output
                    assertTrue("Expected empty output for enc=$enc lvl=$lvl", !out.hasRemaining())
                }
            }
        } finally {
            Exciter.level = 0
        }
    }

    @Test
    fun dspEqHandlesEmptyBufferInBypassAndActiveModes() {
        try {
            for (enc in listOf(C.ENCODING_PCM_16BIT, C.ENCODING_PCM_FLOAT)) {
                val fmt = AudioProcessor.AudioFormat(44100, 2, enc)
                for (on in listOf(false, true)) {
                    DspEqProcessor.configure(
                        enabled = on,
                        gainsDb = floatArrayOf(1f, 0f, 0f, 0f, 1f),
                        bass = 0,
                        virt = 0,
                        protectPeaks = true,
                        leveling = false,
                        quietBoostDb = 0,
                    )
                    val eq = DspEqProcessor()
                    eq.configure(fmt)
                    eq.flush()
                    eq.queueInput(AudioProcessor.EMPTY_BUFFER)
                    val out = eq.output
                    assertTrue("Expected empty output for enc=$enc eq=$on", !out.hasRemaining())
                }
            }
        } finally {
            DspEqProcessor.configure(false, FloatArray(5), 0, 0, true, false, 0)
        }
    }

    @Test
    fun realMedia3AudioProcessingPipelineSurvivesInitialZeroOutputAndPlaysAudio() {
        val sr = 44100
        val delayFrames = sr * 14 / 100 // 140 мс, как LiveUpscaleProcessor
        try {
            Exciter.level = 0
            DspEqProcessor.configure(false, FloatArray(5), 0, 0, true, false, 0)
            for (enc in listOf(C.ENCODING_PCM_16BIT, C.ENCODING_PCM_FLOAT)) {
                val pipeline = AudioProcessingPipeline(
                    ImmutableList.of<AudioProcessor>(
                        DelayPassProcessor(delayFrames),
                        DspEqProcessor(),
                        Exciter(),
                    ),
                )
                pipeline.configure(AudioProcessor.AudioFormat(sr, 2, enc))
                pipeline.flush()

                val bps = if (enc == C.ENCODING_PCM_FLOAT) 4 else 2
                fun makeSine(frames: Int): ByteBuffer {
                    val buf = ByteBuffer.allocateDirect(frames * 2 * bps).order(ByteOrder.nativeOrder())
                    repeat(frames) { i ->
                        val s = (0.35 * sin(2.0 * PI * 440.0 * i / sr)).toFloat()
                        if (enc == C.ENCODING_PCM_FLOAT) {
                            buf.putFloat(s); buf.putFloat(s)
                        } else {
                            val v = (s * 32767f).toInt().toShort()
                            buf.putShort(v); buf.putShort(v)
                        }
                    }
                    buf.flip()
                    return buf
                }

                // Первый маленький блок (< 140 мс): первый процессор выдаст 0 байт,
                // и AudioProcessingPipeline.getOutput() прогонит EMPTY_BUFFER через Exciter!
                pipeline.queueInput(makeSine(1024))
                val initialOut = pipeline.output
                var totalOutBytes = initialOut.remaining()
                if (initialOut.hasRemaining()) initialOut.position(initialOut.limit())

                // Затем 500 мс звука — должен выйти непустой конечный PCM.
                val mainBlock = makeSine(sr / 2)
                pipeline.queueInput(mainBlock)
                var guard = 0
                while (guard++ < 32) {
                    val out = pipeline.output
                    if (!out.hasRemaining()) break
                    if (enc == C.ENCODING_PCM_FLOAT) {
                        while (out.remaining() >= 4) assertTrue(out.float.isFinite())
                    }
                    totalOutBytes += out.remaining()
                    out.position(out.limit())
                }

                pipeline.queueEndOfStream()
                while (!pipeline.isEnded && guard++ < 64) {
                    val out = pipeline.output
                    if (!out.hasRemaining()) break
                    totalOutBytes += out.remaining()
                    out.position(out.limit())
                }

                assertTrue("Ожидался непустой звук на выходе для enc=$enc, bytes=$totalOutBytes", totalOutBytes > 0)
            }
        } finally {
            Exciter.level = 0
            DspEqProcessor.configure(false, FloatArray(5), 0, 0, true, false, 0)
        }
    }
}
