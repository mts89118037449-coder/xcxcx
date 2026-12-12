package com.zagruzchik.app

import org.junit.Assert.*
import org.junit.Test

class Release115Test {
    @Test fun peakLimitsPositiveGain() {
        val tags = mapOf("REPLAYGAIN_TRACK_GAIN" to "+8.0 dB","REPLAYGAIN_TRACK_PEAK" to "0.8")
        assertEquals(1.938f,ReplayGain.calculate(tags)!!,0.001f)
    }
    @Test fun gainDoesNotBoostWithoutPeak() {
        assertEquals(0f, ReplayGain.calculate(mapOf("REPLAYGAIN_TRACK_GAIN" to "6 dB"))!!,0f)
        assertEquals(-5.2f,ReplayGain.calculate(mapOf("REPLAYGAIN_TRACK_GAIN" to "-5,2 dB"))!!,0f)
        assertNull(ReplayGain.calculate(mapOf("REPLAYGAIN_TRACK_GAIN" to "NaN")))
    }
    @Test fun equalizerProfile() {
        val raw = "Preamp: -6.5 dB\n" + (1..10).joinToString("\n") { "Filter $it: ON PK Fc ${it*100} Hz Gain -2 dB Q 1.4" }
        assertEquals(10,Parametric.parse(raw).size)
        assertEquals(-6.5,Parametric.preamp(raw)!!,0.0)
        assertTrue(runCatching { Parametric.parse(raw.replace("-6.5","+4")) }.isFailure)
    }
    @Test fun adaptiveBudget() {
        assertEquals(960000L,HeadCache.budget("MP3 320",true,true))
        assertEquals(HeadCache.HEAD,HeadCache.budget("MP3 320",false,true))
        assertEquals(HeadCache.HEAD,HeadCache.budget("AAC 256",true,false))
    }
    @Test fun vkOffsetUsesServerCount() {
        assertEquals(100,VkSource.nextOffset(0,100,101))
        assertEquals(0,VkSource.nextOffset(100,1,101))
        assertEquals(0,VkSource.nextOffset(0,100,100))
        assertEquals(0,VkSource.nextOffset(100,0,400))
    }
    @Test fun presetsRoundTrip() {
        assertEquals(7,AuraTuner.modes().map { it.second }.distinct().size)
        for ((_,cfg) in AuraTuner.modes()) assertEquals(cfg,AuraTuner.decode(AuraTuner.encode(cfg)))
    }

    @Test fun separateFilesOnly() {
        val t = Track("Song","Band")
        fun file(path:String) = SavedFile(path,"song.mp3","audio/mpeg")
        val groups = Library.duplicates(listOf(t to file("a"),t to file("a"),t to file("b"),t.copy(explicit=true) to file("c")))
        assertEquals(listOf("a","b"),groups.single().map { it.second.uri })
    }
    @Test fun recoveryKeepsOnlyUnusedStreams() {
        val song = Track("Example","Band")
        fun stream(n:Int) = StreamInfo("https://example.org/$n.mp3","https://example.org/$n","MP3",null,song.title)
        val options = (1..3).map { java.util.concurrent.CompletableFuture.completedFuture<StreamInfo?>(stream(it)) }
        val winner = Streams.awaitStream(System.currentTimeMillis(),0,fastPriority=options,fallback=emptyList(),wanted=song)
        assertEquals(stream(1),winner)
        assertEquals(stream(2),Streams.takeReserve(song,winner?.url))
        assertEquals(stream(3),Streams.takeReserve(song,stream(2).url))
        assertNull(Streams.takeReserve(song,null))
    }
}
