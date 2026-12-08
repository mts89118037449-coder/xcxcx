package com.zagruzchik.app

import androidx.media3.common.PlaybackException
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class SoundAuraV23Test {

    @Test
    fun crossfadeEqualPowerHasNoMidpointDip() {
        val mid = CrossfadeGain.gain(0.5f, CrossfadeCurve.EQUAL_POWER)
        assertTrue("Equal-power midpoint should be ~0.707, got $mid", mid > 0.70f && mid < 0.72f)
        assertEquals(0f, CrossfadeGain.gain(0f, CrossfadeCurve.EQUAL_POWER), 1e-5f)
        assertEquals(1f, CrossfadeGain.gain(1f, CrossfadeCurve.EQUAL_POWER), 1e-5f)
        assertEquals(0.5f, CrossfadeGain.gain(0.5f, CrossfadeCurve.LINEAR), 1e-5f)
        assertEquals(0.5f, CrossfadeGain.gain(0.5f, CrossfadeCurve.SMOOTH), 1e-5f)
        assertEquals(CrossfadeCurve.EQUAL_POWER, CrossfadeCurve.fromKey("unknown"))
    }

    @Test
    fun dspEqBiquadCoefficientsAreFiniteAndStable() {
        val flat = DspEqProcessor.computePeakingCoeffs(1000.0, 48000.0, 0.0, 1.0)
        assertEquals(5, flat.size)
        assertTrue(flat.all { it.isFinite() })
        assertEquals(1f, flat[0], 1e-4f)

        val boost = DspEqProcessor.computePeakingCoeffs(60.0, 44100.0, 8.0, 1.0)
        assertTrue(boost.all { it.isFinite() })

        val shelf = DspEqProcessor.computeLowShelfCoeffs(95.0, 48000.0, 6.0)
        assertEquals(5, shelf.size)
        assertTrue(shelf.all { it.isFinite() })

        assertTrue(abs(DspEqProcessor.softLimit(5.0f)) <= 1.0f)
        assertTrue(abs(DspEqProcessor.softLimit(-5.0f)) <= 1.0f)
        assertEquals(0.5f, DspEqProcessor.softLimit(0.5f), 1e-5f)
    }

    @Test
    fun waveformEnvelopeFoldsAndNormalizes() {
        val env = WaveformEnvelope(bars = 48)
        for (i in 0 until 20_000) {
            val amp = if (i < 10_000) 0.25 else 0.9
            env.add(amp)
        }
        val bars = env.finish()
        assertNotNull(bars)
        assertEquals(48, bars!!.size)
        assertTrue(bars.all { it in 0f..1f })
        assertTrue("Second half should be louder than first half", bars.last() > bars.first() * 2f)
    }

    @Test
    fun playerRecoveryClassifiesErrorsAndWindow() {
        PlayerRecovery.resetForTest()
        assertTrue(PlayerRecovery.isAudioOutputError(PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED))
        assertTrue(PlayerRecovery.isAudioOutputError(PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED))
        assertFalse(PlayerRecovery.isAudioOutputError(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED))
        assertTrue(PlayerRecovery.isNetworkError(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED))
        assertTrue(PlayerRecovery.isNetworkError(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT))

        var now = 1_000L
        PlayerRecovery.clock = { now }
        assertTrue(PlayerRecovery.consumeAudioRetrySlot())
        assertTrue(PlayerRecovery.consumeAudioRetrySlot())
        assertFalse(PlayerRecovery.consumeAudioRetrySlot())
        now += 20_000L
        assertTrue(PlayerRecovery.consumeAudioRetrySlot())
        PlayerRecovery.resetForTest()
    }

    @Test
    fun btScenariosRoundTripSerialization() {
        val list = listOf(
            BtScenario("Car Audio", eqPreset = "Машина", autoPlay = true, launchAura = true, shuffle = true),
            BtScenario("AirPods Pro", eqPreset = "Наушники", autoPlay = false, launchAura = false, shuffle = false),
        )
        val json = BtScenarios.serialize(list)
        val parsed = BtScenarios.deserialize(json)
        assertEquals(list, parsed)
    }

    @Test
    fun discordPresencePayloadAndSanitize() {
        assertEquals("abc.123", DiscordPresence.sanitizeToken("  \"abc.123\"  "))
        val payload = DiscordPresence.buildPresencePayload(
            title = "Numb",
            artist = "Linkin Park",
            playing = true,
            positionMs = 30_000L,
            durationMs = 185_000L,
            lyricLine = "I have become so numb",
            hidePaused = true,
            showLyrics = true,
        )
        assertTrue(payload.contains("SoundAura"))
        assertTrue(payload.contains("Numb"))
        assertTrue(payload.contains("I have become so numb"))
    }
}
