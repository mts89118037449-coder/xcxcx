package com.zagruzchik.app

import org.junit.Assert.*
import org.junit.Test

class SoundAuraV30Test {

    @Test
    fun tasteMapAnalyzeDnaComputesGenresArchetypeAndMix() {
        val favs = listOf(
            Track("ZIDANE", "OBLADAET"),
            Track("Fata Morgana", "Markul"),
            Track("Привет со дна", "Oxxxymiron"),
            Track("Numb", "Linkin Park"),
            Track("Sandstorm (Remix)", "Darude"),
        )
        val dna = TasteMapSheet.analyzeDna(favs, favs.take(3)) { t ->
            if (t.artist == "OBLADAET") 142 to 0.62f else 124 to 0.40f
        }
        assertTrue(dna.archetype.isNotBlank())
        assertEquals(5, dna.genres.size)
        assertEquals(100, dna.genres.sumOf { it.percent })
        assertTrue(dna.topArtists.isNotEmpty())
        assertTrue(dna.avgBpm in 100..160)
        assertEquals(5, TasteMapSheet.buildDnaMix(favs, favs.take(3)).size)
    }

    @Test
    fun auraBlendCompressDecompressRoundTrip() {
        val raw = "[{\"t\":\"Numb\",\"a\":\"Linkin Park\"}]"
        val comp = AuraBlend.compressPayload(raw)
        assertEquals(raw, AuraBlend.decompressPayload(comp))
    }

    @Test
    fun libraryTabsHaveNoHorizontalOverflow() {
        assertEquals(4, LibraryPage.primaryTabs().size)
        assertEquals(2, LibraryPage.secondaryTabs().size)
    }

    @Test
    fun auroraAttackIsFasterThanRelease() {
        val up = CosmicAuroraHeaderView.attackReleaseStep(0.0f, 1.0f, 0.016f)
        val down = CosmicAuroraHeaderView.attackReleaseStep(1.0f, 0.0f, 0.016f)
        assertTrue("Attack ($up) should rise faster than release ($down) falls", up > (1.0f - down))
    }
}
