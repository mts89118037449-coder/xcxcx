package com.questhorror

import com.questhorror.model.PartySettings
import com.questhorror.model.ScareLevel
import com.questhorror.sound.HouseholdSoundSynth
import com.questhorror.sound.PianoSynthesizer
import com.questhorror.sound.ScareDirector
import com.questhorror.voice.MuseVoiceDsp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

class ScareAndAudioTest {

    @Test
    fun everyScareContainsHouseholdSoundAndPiano() {
        val director = ScareDirector(Random(7))
        for (level in ScareLevel.entries) {
            for (teen in listOf(false, true)) {
                director.updateSettings(PartySettings(scareLevel = level, teenSafeMode = teen))
                for (kind in ScareDirector.Kind.entries) {
                    val scare = director.makeScare(kind, fearLevel = 6)
                    assertTrue(scare.sounds.any { it.startsWith("piano_") })
                    assertTrue(scare.sounds.any { !it.startsWith("piano_") })
                    if (teen || level == ScareLevel.LIGHT) assertTrue(scare.intensity <= 6)
                }
                assertTrue(director.nextRandomScareDelayMs() in 35_000..210_000)
            }
        }
    }

    @Test
    fun all27RealAudioAssetsExistAndPassAcousticAudit() {
        val dir = listOf(File("src/main/assets/sounds"), File("app/src/main/assets/sounds")).first { it.isDirectory }
        val files = dir.listFiles()?.filter { it.isFile }.orEmpty()
        assertEquals("Должно быть 27 реальных аудиофайлов", 27, files.size)
        files.forEach { f ->
            assertTrue("${f.name} слишком мал", f.length() > 2048L)
            val bytes = f.readBytes()
            if (f.name.endsWith(".ogg")) {
                assertEquals("OGG header ${f.name}", "OggS", String(bytes, 0, 4, Charsets.US_ASCII))
            } else {
                val decoded = MuseVoiceDsp.decodeWav(bytes)
                assertNotNull("WAV decode ${f.name}", decoded)
                val peak = decoded!!.samples.maxOf { abs(it) }
                val dc = decoded.samples.average()
                assertTrue("Peak ${f.name}: $peak", peak <= 0.90f)
                assertTrue("DC ${f.name}: $dc", abs(dc) < 0.01)
                assertTrue("NaN ${f.name}", decoded.samples.all { it.isFinite() })
            }
        }
    }

    @Test
    fun fallbackSynthesizersAndMuseDspAreStableWithoutExplosion() {
        listOf(
            PianoSynthesizer.dissonantCluster(Random(1)),
            PianoSynthesizer.wrongArpeggio(Random(2)),
            PianoSynthesizer.loneFalseNote(Random(3)),
            HouseholdSoundSynth.generate("wall_knock", Random(6))
        ).forEach { pcm ->
            assertTrue(pcm.all { it.isFinite() })
            assertTrue(pcm.maxOf { abs(it) } <= 0.98f)
        }

        val sr = 22050
        val impulse = FloatArray(sr).apply { this[100] = 0.9f }
        val resp = MuseVoiceDsp.processMuse(impulse, sr, whisper = false, fearLevel = 5, volumeLimitPercent = 80)
        assertTrue(resp.all { it.isFinite() })
        assertTrue(resp.takeLast(sr / 6).maxOf { abs(it) } < 0.25f)
        assertTrue(resp.maxOf { abs(it) } <= 0.81f)
    }

    @Test
    fun museDspParsesNonStandardWavWithExtraChunksAndLimitsPeak() {
        val sr = 16000
        val samples = ShortArray(sr / 2) { i -> (sin(2.0 * Math.PI * 220.0 * i / sr) * 16000).toInt().toShort() }
        val wav = buildWavWithExtraChunk(sr, samples)
        val decoded = MuseVoiceDsp.decodeWav(wav)
        assertNotNull(decoded)
        assertEquals(sr, decoded!!.sampleRate)
        val processed = MuseVoiceDsp.processMuse(decoded.samples, sr, whisper = true, fearLevel = 4, volumeLimitPercent = 60)
        assertTrue(processed.all { it.isFinite() })
        assertTrue(processed.maxOf { abs(it) } <= 0.61f)
    }

    private fun buildWavWithExtraChunk(sampleRate: Int, pcm: ShortArray): ByteArray {
        val out = ByteArrayOutputStream()
        fun ascii(s: String) = out.write(s.toByteArray(Charsets.US_ASCII))
        fun intLE(v: Int) = out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array())
        fun shortLE(v: Short) = out.write(ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(v).array())
        val dataBytes = pcm.size * 2
        val listPayload = "INFO".toByteArray(Charsets.US_ASCII)
        ascii("RIFF"); intLE(4 + 24 + 8 + listPayload.size + 8 + dataBytes); ascii("WAVE")
        ascii("fmt "); intLE(16); shortLE(1); shortLE(1); intLE(sampleRate); intLE(sampleRate * 2); shortLE(2); shortLE(16)
        ascii("LIST"); intLE(listPayload.size); out.write(listPayload)
        ascii("data"); intLE(dataBytes)
        val bb = ByteBuffer.allocate(dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        pcm.forEach { bb.putShort(it) }
        out.write(bb.array())
        return out.toByteArray()
    }
}
