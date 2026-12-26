package com.zagruzchik.app

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

/**
 * Регрессионные тесты хотфикса build 261:
 * - параллельный зонд probeBestWith не обрывает медленные РФ CDN на 700 мс, но не ждёт хвосты при быстром 320 kbps;
 * - распознавание HLS-плейлистов #EXTM3U и bypass/Referer для muzok.net;
 * - сквозная проверка DSP-цепочки на PCM_16BIT и PCM_FLOAT без NaN/Inf.
 */
class PlaybackAndProbe261Test {

    @Test
    fun probeBestWaitsPast700msAndPicks320InGraceWindow() {
        val t0 = System.currentTimeMillis()
        val res = Streams.probeBestWith(
            urls = listOf("u192", "u320", "udead"),
            firstTimeoutMs = 5_000L,
            extraGraceMs = 450L,
        ) { u ->
            when (u) {
                "u192" -> { Thread.sleep(1_100L); 192 }
                "u320" -> { Thread.sleep(1_300L); 320 }
                else -> { Thread.sleep(200L); -1 }
            }
        }
        val dt = System.currentTimeMillis() - t0
        assertNotNull("Медленный РФ CDN (> 700 мс) не должен отбрасываться", res)
        assertEquals(1, res!!.first)
        assertEquals(320, res.second)
        assertTrue("dt=$dt", dt in 1_200L..3_000L)
    }

    @Test
    fun probeBestReturnsImmediatelyOnFastHighBitrate() {
        val t0 = System.currentTimeMillis()
        val res = Streams.probeBestWith(
            urls = listOf("fast320", "slow4000"),
            firstTimeoutMs = 5_000L,
            extraGraceMs = 350L,
        ) { u ->
            if (u == "fast320") { Thread.sleep(150L); 320 }
            else { Thread.sleep(4_000L); 128 }
        }
        val dt = System.currentTimeMillis() - t0
        assertNotNull(res)
        assertEquals(0, res!!.first)
        assertEquals(320, res.second)
        assertTrue("Ожидался быстрый возврат без ожидания 4 с, dt=$dt", dt < 1_000L)
    }

    @Test
    fun detectAudioBitrateAcceptsExtM3uAndRejectsHtml() {
        val hls = "#EXTM3U\n#EXT-X-VERSION:3\n#EXTINF:5.0,\nseg0.ts\n".toByteArray()
        assertEquals(192, Http.detectAudioBitrate(hls, 0L, 220))
        assertEquals(-1, Http.detectAudioBitrate("<!DOCTYPE html><html>error</html>".toByteArray(), 2000L, 220))
    }

    @Test
    fun muzokBypassAndRefererAreConfigured() {
        for (u in listOf("https://muzok.net/search/kino", "https://cdn.muzok.net/track.m4a")) {
            assertTrue("Ожидался bypass VPN для $u", Http.shouldBypassVpn(u))
            assertEquals("https://muzok.net/", Http.refererFor(u))
        }
    }

    @Test
    fun audioDspChainPassesPcm16AndFloatWithoutNanOrInf() {
        val sr = 44100
        val frames = 1024
        val restoreDsp = SoundRestoreDsp(sr)
        restoreDsp.params = SoundRestore.paramsFor(
            SoundRestore.Mode.AUTO,
            SoundRestore.Output.SPEAKER,
            btSpeaker = false,
            eco = false,
        )
        val left = FloatArray(frames) { (0.35 * sin(2.0 * PI * 440.0 * it / sr)).toFloat() }
        val right = FloatArray(frames) { (0.35 * sin(2.0 * PI * 880.0 * it / sr)).toFloat() }
        restoreDsp.process(left, right)
        assertTrue(left.all { it.isFinite() } && right.all { it.isFinite() })
        val (tailL, tailR) = restoreDsp.flushTail()
        assertTrue(tailL.all { it.isFinite() } && tailR.all { it.isFinite() })

        for (enc in listOf(C.ENCODING_PCM_16BIT, C.ENCODING_PCM_FLOAT)) {
            val fmt = AudioProcessor.AudioFormat(sr, 2, enc)
            val eq = DspEqProcessor()
            val exc = Exciter()
            assertEquals(enc, eq.configure(fmt).encoding)
            assertEquals(enc, exc.configure(fmt).encoding)
            DspEqProcessor.configure(
                enabled = true,
                gainsDb = floatArrayOf(2f, 1f, 0f, 1f, 2f),
                bass = 50,
                virt = 20,
                protectPeaks = true,
                leveling = true,
                quietBoostDb = 0,
            )
            Exciter.level = 2

            val bps = if (enc == C.ENCODING_PCM_FLOAT) 4 else 2
            val inBuf = ByteBuffer.allocateDirect(frames * 2 * bps).order(ByteOrder.nativeOrder())
            for (i in 0 until frames) {
                if (enc == C.ENCODING_PCM_FLOAT) {
                    inBuf.putFloat(left[i])
                    inBuf.putFloat(right[i])
                } else {
                    inBuf.putShort((left[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort())
                    inBuf.putShort((right[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort())
                }
            }
            inBuf.flip()
            eq.queueInput(inBuf)
            val eqOut = eq.output
            assertTrue("enc=$enc eqOut пуст", eqOut.remaining() > 0)
            exc.queueInput(eqOut)
            val excOut = exc.output
            assertTrue("enc=$enc excOut пуст", excOut.remaining() > 0)
            if (enc == C.ENCODING_PCM_FLOAT) {
                while (excOut.remaining() >= 4) assertTrue(excOut.float.isFinite())
            } else {
                assertEquals(0, excOut.remaining() % 4)
            }
        }
        Exciter.level = 0
        DspEqProcessor.configure(false, FloatArray(5), 0, 0, true, false, 0)
    }
}
