package com.zagruzchik.app

import org.junit.Assert.*
import org.junit.Test

class Release13Test {
    @Test fun periodsMerge() {
        val day="""{"a":{"artist":"Б","name":"Трек","plays":1,"time":35000}}"""
        val data=mapOf("day_2026-01-02" to day,"day_2026-01-03" to day,"day_2026-02-01" to day,"day_2026-01-08" to "broken")
        val months=Pulse.periods(data,true)
        assertEquals(2,months.size)
        assertEquals("2026-02",months.first().name)
        assertEquals(70000L,months.last().total)
        assertEquals(2,months.last().tracks.single().plays)
        assertEquals(3,Pulse.periods(data,false).size)
    }
    @Test fun recent() {
        assertTrue(Pulse.recentWeight(5.0,3)>Pulse.recentWeight(8.0,3))
        assertTrue(Pulse.recentWeight(12.0,3)>Pulse.recentWeight(40.0,8))
    }
    @Test fun stats() {
        assertTrue(Pulse.latency((1L..10L).toList()).contains("9 мс"))
        assertEquals("Пока нет замеров",Pulse.latency(listOf(-1,0)))
    }
    @Test fun graphic() {
        val g=AutoEqImport.parse("GraphicEQ: 60 -20; 910 0; 14000 20")
        assertEquals(5,g.size)
        assertEquals(-12f,g.first(),0.01f)
        assertEquals(0f,g[2],0.01f)
        assertEquals(12f,g.last(),0.01f)
        assertTrue(g[1]<0 && g[3]>0)
    }
    @Test fun invalidCurve() {
        for(s in listOf("","10 NaN; 30 5","0 12; 1 4","1 0; 1 0","90 0; 20 0"))
            assertTrue(runCatching {AutoEqImport.parse("GraphicEQ: "+s)}.isFailure)
    }
    @Test fun taggedVersions() {
        assertFalse(TrackMatcher.fullLength(240,30))
        assertTrue(TrackMatcher.fullLength(240,238))
        assertTrue(TrackMatcher.fullLength(240,0))
        assertFalse(TrackMatcher.sameVersion("Rain","Rain (Snippet)"))
        assertFalse(TrackMatcher.sameVersion("Море","Море (отрывок)"))
        assertTrue(TrackMatcher.sameVersion("Rain sped up","Rain spedup"))
    }
    @Test fun releases() {
        assertEquals(ReleaseRadar.dedupeKey("Артист","Хит"),ReleaseRadar.dedupeKey("Артист","Хит - Single [Explicit]"))
        assertNotEquals(ReleaseRadar.dedupeKey("Артист","Хит"),ReleaseRadar.dedupeKey("Артист","Хит Remix"))
    }
    @Test fun receipt() {
        val key=ByteArray(16)
        val a=ProfileLink.receipt(key,ByteArray(12))
        assertEquals(32,a.size)
        assertFalse(a.contentEquals(ProfileLink.receipt(key,ByteArray(12){1})))
    }
    @Test fun mixter() {
        val doc="""[{"upload_name":"Song","user_real_name":"Artist","files":[{"download_url":"https://ccmixter.org/content/song.mp3"}]}]"""
        assertEquals("Song",WebSearch.parseMixter(doc).single().title)
        assertTrue(WebSearch.parseMixter(doc.replace("org/","org.example.com/")).isEmpty())
    }
    @Test fun explanation() {
        val a=AuraSettings.Sound(Track("A","B"),90,0.2f,setOf("рок"))
        assertTrue(AuraSettings.explain(a,a.copy(bpm=95)).contains("90 → 95"))
        assertEquals("",AuraSettings.explain(a,a.copy(bpm=0,bass=0f,tags=emptySet())))
    }
    @Test fun discoveryModes() {
        assertEquals(listOf(12,4,24),AuraTuner.Novelty.values().map(AuraDay::discoveryCount))
    }
    @Test fun sourceRank() {
        val bad=VpnSourceMemory.SourceHealth(0,5,5,6000)
        val good=VpnSourceMemory.SourceHealth(10,0,0,90)
        assertTrue(VpnSourceMemory.rankAdjustment(good)>VpnSourceMemory.rankAdjustment(bad))
        assertEquals(0,VpnSourceMemory.rankAdjustment(null))
    }
}
