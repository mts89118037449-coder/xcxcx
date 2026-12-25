package com.zagruzchik.app
import org.junit.Assert.*
import org.junit.Test
class Build236Test {
    @Test fun light320BeatsUnknownButHit320BeatsLight() {
        val light = StreamInfo("https://x/a.mp3","https://x/a.mp3","LightAudio · MP3 320",null,"Song")
        val hitUnknown = StreamInfo("https://x/b.mp3","https://x/b.mp3","Hitmotop · MP3",null,"Song")
        val hit320 = StreamInfo("https://x/c.mp3","https://x/c.mp3","Hitmotop · MP3 320",null,"Song")
        assertTrue(Streams.streamScore(light) > Streams.streamScore(hitUnknown))
        assertTrue(Streams.streamScore(hit320) > Streams.streamScore(light))
    }
    @Test fun fakeQualityDetected() {
        assertTrue(Http.isFakeQuality(320,128)); assertFalse(Http.isFakeQuality(320,320))
        // кадр MPEG1 L3 320: FF FB E0
        assertEquals(320, Http.mp3FrameKbps(byteArrayOf(0xff.toByte(),0xfb.toByte(),0xe0.toByte(),0)))
    }
    @Test fun lyricsAnchorsAndPauses() {
        val text="[Verse]\nline one here\nline two here\n\n[Chorus]\nchorus line here\nlast line here"
        val plain=LyricsSyncEngine.estimateSyncedLines(text,180000)
        val anchored=LyricsSyncEngine.estimateSyncedLines(text,180000,
            listOf(LyricsSyncEngine.Anchor(2,90000)),null)
        assertEquals(4,plain.size); assertEquals(90000L,anchored[2].timeMs)
        assertTrue(plain.zipWithNext().all{it.first.timeMs<it.second.timeMs})
        // пауза перед припевом больше обычного шага
        assertTrue(plain[2].timeMs-plain[1].timeMs > plain[1].timeMs-plain[0].timeMs)
    }
    @Test fun aheadCountSmall() { assertTrue(Playback.aheadCount(false,100000,false)<=5) }
}
