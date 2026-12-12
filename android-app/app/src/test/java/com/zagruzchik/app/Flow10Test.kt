package com.zagruzchik.app

import org.junit.Assert.*
import org.junit.Test

class Flow10Test {
    @Test fun presetRoundTrip() {
        val c = AuraTuner.Config(AuraTuner.Mood.CALM,AuraTuner.Novelty.DISCOVERY,AuraTuner.Lang.RU,AuraTuner.Era.E00,true,"рок",18,"группа, поп")
        assertEquals(c,AuraTuner.decode(AuraTuner.encode(c)))
        assertTrue(AuraTuner.decode("broken").isDefault())
    }
    @Test fun strictAppliesEvenToOneCandidate() {
        val s = AuraSession()
        val t = Track("Лето","Группа")
        s.putFeatures(t,listOf("русский","рок"))
        s.setTuning(AuraTuner.Config(strict=true,lang=AuraTuner.Lang.FOREIGN))
        assertTrue(s.rebalance(listOf(t)){it}.isEmpty())
        s.setTuning(AuraTuner.Config(strict=true,genre="рок"))
        assertEquals(listOf(t),s.rebalance(listOf(t)){it})
        s.setTuning(AuraTuner.Config(exclude="группа"))
        assertTrue(s.rebalance(listOf(t)){it}.isEmpty())
    }
    @Test fun energyChangesOrder() {
        val s = AuraSession()
        val a = Track("A","Alpha")
        val b = Track("B","Beta")
        s.putFeatures(a,emptyList(),bpm=78)
        s.putFeatures(b,emptyList(),bpm=150)
        s.setTuning(AuraTuner.Config(energy=0))
        assertTrue(s.score(a)>s.score(b))
        s.setTuning(AuraTuner.Config(energy=100))
        assertTrue(s.score(a)<s.score(b))
    }
    @Test fun accountMustBeUnambiguous() {
        assertNull(VkSource.profileFromPage("/id21 owner_id:5 user_id:23"))
        assertNull(VkSource.profileFromPage("viewer_id:1 viewerId:2"))
        assertEquals(42L,VkSource.profileFromPage("""{"viewer_id":42,"owner_id":1}"""))
    }
    @Test fun alternateVersions() {
        assertFalse(TrackMatcher.sameVersion("Лето","Лето (ускоренная версия)"))
        assertFalse(TrackMatcher.sameVersion("Лето","Лето — лайв"))
        assertTrue(TrackMatcher.sameVersion("Лето (acoustic)","Лето (акустика)"))
    }
    @Test fun periods() {
        assertEquals(listOf(0.35,0.30,0.20,0.10),listOf(0,1,7,30).map { Taste.periodWeight(it*86400000L) })
    }
}
