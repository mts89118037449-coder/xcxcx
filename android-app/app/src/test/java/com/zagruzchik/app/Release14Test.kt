package com.zagruzchik.app

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class Release14Test {
    private val day = 86400000L
    @Test fun historyWindowsAreDisjointAndIdempotent() {
        val now = 400*day
        val w = ListeningWindows()
        w.record("new",now)
        w.record("month",now-3*day)
        repeat(50) { w.record("old",now-30*day-it) }
        val p=w.profile(now)
        assertEquals(.45,p.getValue("new"),1e-8)
        assertEquals(.35,p.getValue("month"),1e-8)
        assertEquals(.20,p.getValue("old"),1e-8)
        val snapshot=w.export()
        w.merge(snapshot,now)
        assertEquals(52,w.export().length())
        assertEquals(p,w.profile(now))
        assertTrue(w.profile(now+366*day).isEmpty())
    }
    @Test fun boundaryExpiresWithoutNewPlayback() {
        val w=ListeningWindows()
        w.record("one",1)
        w.record("two",day)
        assertEquals(.5,w.profile(day*3).getValue("one"),1e-8)
        assertEquals(.35/.80,w.profile(day*3+1).getValue("one"),1e-8)
    }
    @Test fun invalidImportsIgnoreFuture() {
        val w=ListeningWindows()
        w.merge(JSONArray().put(JSONArray().put("a").put(99)).put("invalid"),10)
        assertTrue(w.profile(10).isEmpty())
    }
    @Test fun reverseDuringRapidSkip() {
        assertEquals(9,Playback.pendingBack(10,0,true))
        assertEquals(5,Playback.pendingBack(null,6,false))
        assertEquals(0,Playback.pendingBack(null,0,false))
        assertNull(Playback.pendingBack(null,1,true))
    }
    @Test fun p95() {
        assertTrue(Pulse.latency((1L..100L).toList()).contains("95% до 95 мс"))
    }
    @Test fun queueStripsNetworkCredentials() {
        val t=Track("Title","Artist",url="https://example.org/?token=secret",cover="file:///secret")
        val raw=JSONObject().put("items",JSONArray().put(Library.trackJson(t))).put("index",0).put("position",-1)
        val clean=ProfileBackup.cleanQueue(raw)
        assertFalse(clean.toString().contains("secret"))
        assertEquals(0L,clean.getLong("position"))
        assertTrue(runCatching { ProfileBackup.cleanQueue(raw.put("index",1)) }.isFailure)
    }
    @Test fun albumGainHasIndependentPeak() {
        val tags=mapOf("REPLAYGAIN_TRACK_GAIN" to "-6 dB","REPLAYGAIN_ALBUM_GAIN" to "+4 dB",
            "REPLAYGAIN_ALBUM_PEAK" to "0.95")
        assertEquals(-6f,ReplayGain.calculate(tags)!!,0.001f)
        assertEquals(.4455f,ReplayGain.calculate(tags,true)!!,.001f)
        assertNull(ReplayGain.calculate(emptyMap(),true))
    }
    @Test fun graphUsesActualFilterResponse() {
        for(freq in listOf(60.0,1000.0,12000.0)) {
            val coeffs=DspEqProcessor.computePeakingCoeffs(freq,48000.0,6.0,1.5)
            assertEquals(6.0,EqResponse.db(listOf(coeffs),freq),0.03)
        }
    }
    @Test fun rejectWrongTagAndArtifact() {
        fun feed(tag:String,name:String)=JSONArray().put(JSONObject().put("tag_name",tag)
            .put("assets",JSONArray().put(JSONObject().put("size",1234).put("digest","sha256:"+"a".repeat(64))
            .put("browser_download_url","https://github.com/"+ReleaseCheck.repo+"/releases/download/"+tag+"/"+name))))
        assertEquals(1,ReleaseCheck.releases(feed("soundaura-13.5-apk","SoundAura-13.5.apk"),false).size)
        assertTrue(ReleaseCheck.releases(feed("other","SoundAura.apk"),false).isEmpty())
        assertTrue(ReleaseCheck.releases(feed("soundaura-14.0","Other.apk"),false).isEmpty())
    }
    @Test fun authorLibrary() {
        val url="https://www.scottbuckley.com.au/library/wp-content/uploads/2020/04/sb_signaltonoise.mp3"
        fun feed(audio:String) = JSONArray().put(JSONObject().put("link","https://www.scottbuckley.com.au/library/signal-to-noise/")
            .put("title",JSONObject().put("rendered","Signal to Noise"))
            .put("content",JSONObject().put("rendered","<audio src='$audio'/>"))).toString()
        val song=WebSearch.parseBuckley(feed(url)).single()
        assertEquals(url,song.url)
        assertEquals("Signal to Noise",song.title)
        assertTrue(song.direct)
        assertTrue(WebSearch.parseBuckley(feed(url.replace("scottbuckley","other"))).isEmpty())
        assertTrue("ccMixter" in WebSearch.playbackSources)
    }
    @Test fun distinctEditions() {
        assertEquals(ReleaseRadar.editionKey("Артист","Море - Single",true),
            ReleaseRadar.editionKey("артист","Море",true))
        assertNotEquals(ReleaseRadar.editionKey("Артист","Море",false),
            ReleaseRadar.editionKey("Артист","Море",true))
    }
    @Test fun tempoAdaptsAndResets() {
        val tempo=DiscTempo()
        listOf(60,90,120,160).forEach { bpm ->
            val step=60000000L/bpm
            val epoch=bpm.toLong()
            assertEquals(22f,tempo.speed(epoch,step,0),0f)
            repeat(3) { tempo.speed(epoch,step*(it+2),0) }
            assertEquals((bpm*360f/(60*32)).coerceIn(14f,36f),tempo.speed(epoch,step*4,0),.001f)
            assertEquals(22f,tempo.speed(epoch,step*4,2200),0f)
        }
    }
    @Test fun healthAgesAndSeparatesConnections() {
        val health=VpnSourceMemory.SourceHealth(16,4,2,1000,120,100)
        assertEquals(4,VpnSourceMemory.aged(health,100+2*604800000L).okCount)
        VpnSourceMemory.network(true)
        VpnSourceMemory.recordFailure(null,false,"sample",100)
        VpnSourceMemory.network(false)
        assertNull(VpnSourceMemory.health(false,"sample"))
        VpnSourceMemory.resetForTests()
    }
    @Test fun encryptedLargeQueueAndSingleUseReceipt() {
        val ip=java.net.NetworkInterface.getNetworkInterfaces().toList().flatMap { it.inetAddresses.toList() }
            .filterIsInstance<java.net.Inet4Address>().first { it.isSiteLocalAddress }
        val songs=JSONArray()
        repeat(10000) { songs.put(Library.trackJson(Track("Песня $it","Группа"))) }
        val payload=JSONObject().put("favorites",songs).toString()
        val ack=java.util.concurrent.CountDownLatch(1)
        ProfileLink.serve(ip,payload) { ack.countDown() }.use {
            val bytes=ProfileLink.receive(it.code,java.net.Socket())
            assertEquals(payload,String(bytes))
            assertTrue(ack.await(3,java.util.concurrent.TimeUnit.SECONDS))
            assertTrue(runCatching { ProfileLink.receive(it.code,java.net.Socket()) }.isFailure)
        }
    }
}
