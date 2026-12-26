package com.questhorror

import com.questhorror.model.Player
import com.questhorror.voice.LocalSpeakerIdentifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

class LocalSpeakerIdentifierTest {

    private fun synthVoice(f0Hz: Double, formants: List<Double>, durationSec: Double = 1.4, seed: Int = 1, noiseLevel: Double = 0.006): FloatArray {
        val sr = LocalSpeakerIdentifier.SAMPLE_RATE
        val len = (sr * durationSec).toInt()
        val rng = Random(seed)
        return FloatArray(len) { i ->
            val t = i.toDouble() / sr
            val env = (0.35 + 0.65 * kotlin.math.abs(sin(2.0 * PI * 2.7 * t))).coerceAtMost(1.0)
            var s = 0.0
            for (h in 1..22) {
                val freq = f0Hz * h
                if (freq > sr * 0.45) break
                val fg = formants.sumOf { f -> val d = (freq - f) / 210.0; exp(-d * d) }
                s += sin(2.0 * PI * freq * t) * (0.12 + fg) / h
            }
            ((s * env * 0.55) + rng.nextDouble(-noiseLevel, noiseLevel)).toFloat().coerceIn(-1f, 1f)
        }
    }

    @Test
    fun distinguishesTwoPlayersAndDetectsStrangerAndSilence() {
        val mEmb = LocalSpeakerIdentifier.mergeEnrollmentSamples(
            listOf(
                LocalSpeakerIdentifier.extractEmbedding(synthVoice(120.0, listOf(450.0, 1100.0, 2400.0), seed = 10))!!.embedding,
                LocalSpeakerIdentifier.extractEmbedding(synthVoice(123.0, listOf(460.0, 1120.0, 2380.0), seed = 11))!!.embedding
            )
        )
        val fEmb = LocalSpeakerIdentifier.mergeEnrollmentSamples(
            listOf(
                LocalSpeakerIdentifier.extractEmbedding(synthVoice(235.0, listOf(760.0, 1950.0, 3200.0), seed = 20))!!.embedding,
                LocalSpeakerIdentifier.extractEmbedding(synthVoice(238.0, listOf(770.0, 1930.0, 3220.0), seed = 21))!!.embedding
            )
        )
        val players = listOf(
            Player("danil", "Данил", voiceEmbedding = mEmb.first, voiceSpread = mEmb.second),
            Player("anya", "Аня", voiceEmbedding = fEmb.first, voiceSpread = fEmb.second)
        )

        val idMale = LocalSpeakerIdentifier.identify(synthVoice(122.0, listOf(455.0, 1110.0, 2410.0), seed = 12, noiseLevel = 0.012), players)
        assertTrue("Должен узнать Данила: $idMale", idMale.isConfident)
        assertEquals("danil", idMale.player?.id)

        val idFemale = LocalSpeakerIdentifier.identify(synthVoice(236.0, listOf(765.0, 1960.0, 3190.0), seed = 22, noiseLevel = 0.012), players)
        assertTrue("Должен узнать Аню: $idFemale", idFemale.isConfident)
        assertEquals("anya", idFemale.player?.id)

        val idStranger = LocalSpeakerIdentifier.identify(synthVoice(365.0, listOf(1280.0, 2900.0, 4800.0), seed = 30), players)
        assertTrue("Должен распознать чужой голос: $idStranger", idStranger.isStranger)
        assertNull(idStranger.player)

        val idSilence = LocalSpeakerIdentifier.identify(FloatArray(LocalSpeakerIdentifier.SAMPLE_RATE * 2), players)
        assertFalse(idSilence.isConfident)
        assertFalse(idSilence.isStranger)
        assertEquals(0f, idSilence.confidence, 0.001f)
    }

    @Test
    fun evaluatesSampleQualityProperly() {
        assertEquals(LocalSpeakerIdentifier.SampleQuality.TOO_SHORT, LocalSpeakerIdentifier.evaluateSampleQuality(FloatArray(100)))
        assertEquals(LocalSpeakerIdentifier.SampleQuality.TOO_QUIET, LocalSpeakerIdentifier.evaluateSampleQuality(FloatArray(16000) { 0.002f }))
        assertEquals(LocalSpeakerIdentifier.SampleQuality.OK, LocalSpeakerIdentifier.evaluateSampleQuality(synthVoice(130.0, listOf(500.0, 1200.0), durationSec = 1.2)))
    }
}
