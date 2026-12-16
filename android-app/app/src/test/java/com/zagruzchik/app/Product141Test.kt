package com.zagruzchik.app

import org.junit.Assert.*
import org.junit.Test

class Product141Test {
    @Test fun backupRotationKeepsPreviousAndOlderDays() {
        val d = 86400000L
        val now = 10*d
        assertEquals(setOf(now+3, now+2, now-d, now-2*d),
            LocalSnapshots.retain(listOf(now+1, now-d, now-2*d, now-3*d, now+2, now+3)))
        assertTrue(LocalSnapshots.retain(emptyList()).isEmpty())
    }

    @Test fun completionRequiresKnownDurationAndSubstantialListening() {
        assertFalse(Taste.completed(100000, -1))
        assertFalse(Taste.completed(89999, 100000))
        assertTrue(Taste.completed(90000, 100000))
        assertFalse(Taste.completed(5000, 5000))
        assertTrue(Taste.completed(19000, 20000))
    }

    @Test fun neverPresentPeakAsAverage() {
        assertNull(AudioEvidence.rate(-1,-1))
        assertEquals("до 320 кбит/с", AudioEvidence.rate(-1,320000))
        assertEquals("192 кбит/с в среднем", AudioEvidence.rate(192000,320000))
    }

    @Test fun upgradesSkipInstalledAndFixedOlderArtifacts() {
        fun asset(code: String) = ReleaseCheck.Asset("", "https://example.org/SoundAura-14.0-beta.3-$code.apk", "", 0, "")
        val assets = listOf(asset("222"), asset("223"), asset("220-fix"), asset("230"))
        assertEquals(listOf(asset("230"), asset("223")), ReleaseCheck.newer(assets, 222))
    }

    @Test fun liveArchiveUsesOriginalAudioAndPreservesVersion() {
        val files = org.json.JSONArray("""[
            {"format":"Flac","name":"private.flac","private":true},
            {"format":"MP3","name":"../file.mp3"},
            {"format":"VBR MP3","name":"hb.mp3"},
            {"format":"Flac","name":"hb.flac"},
            {"format":"Spectrogram","name":"hb.png"}]""")
        assertEquals(listOf("hb.flac","hb.mp3"), WebSearch.archiveAudio(files).map { it.getString("name") })
        val title = WebSearch.archiveTitle("Live Music Archive","Fast Enough For You")
        assertFalse(TrackMatcher.sameVersion("Fast Enough For You",title))
        assertEquals(title, WebSearch.archiveTitle("Live Music Archive",title))
        assertEquals("Studio", WebSearch.archiveTitle("Musopen","Studio"))
    }

    @Test fun floatAndShortAudioGiveEquivalentInputWithoutMutatingPlayerBuffer() {
        val b = java.nio.ByteBuffer.allocate(10).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.putFloat(0.5f).putShort(16384.toShort()).putFloat(Float.NaN)
        b.flip()
        val input = b.duplicate().order(java.nio.ByteOrder.LITTLE_ENDIAN)
        assertEquals(AudioMotion.sample(input,true), AudioMotion.sample(input,false), 0f)
        assertEquals(0f, AudioMotion.sample(input,true), 0f)
        assertEquals(0,b.position())
    }

    @Test fun centerEnergyRejectsSilenceAndSideOnlyContent() {
        assertEquals(0f, AudioMotion.centerPresence(0f,0f,0f),0f)
        assertEquals(0f, AudioMotion.centerPresence(0f,.1f,.15f),0f)
        assertTrue(AudioMotion.centerPresence(.05f,.05f,.1f) > .9f)
    }
}
