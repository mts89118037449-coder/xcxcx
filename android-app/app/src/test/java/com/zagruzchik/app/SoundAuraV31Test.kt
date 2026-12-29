package com.zagruzchik.app

import org.junit.Assert.*
import org.junit.Test

class SoundAuraV31Test {

    @Test
    fun trackMatcherPenalizesRemixFlipAndSlowedVersions() {
        val wanted = Track("Numb", "Linkin Park", durationSec = 185)
        val studioScore = TrackMatcher.matchScore(wanted, "Numb", "Linkin Park", candDurSec = 186)
        val flipScore = TrackMatcher.matchScore(wanted, "Linkin Park - Numb (Sabertvvth Flip)", "Sabertvvth", candDurSec = 134)
        val slowedScore = TrackMatcher.matchScore(wanted, "Numb (Slowed + Reverb)", "Linkin Park", candDurSec = 230)

        assertTrue("Studio ($studioScore) must score >= 80", studioScore >= 80)
        assertTrue("Flip ($flipScore) must be heavily penalized vs studio ($studioScore)", flipScore < 50)
        assertTrue("Slowed ($slowedScore) must be heavily penalized vs studio ($studioScore)", slowedScore < 55)

        // Even fake FLAC on a flip must NEVER beat a 256kbps studio original
        val flacFlipRank = TrackMatcher.combinedRank(flipScore, StreamQuality("FLAC", 1000, lossless = true), ResolutionProfile.DOWNLOAD_BEST)
        val studioRank = TrackMatcher.combinedRank(studioScore, StreamQuality("AAC", 256, lossless = false), ResolutionProfile.DOWNLOAD_BEST)
        assertTrue("Studio ($studioRank) must beat FLAC flip ($flacFlipRank)", studioRank > flacFlipRank)
    }

    @Test
    fun trackMatcherExactIsrcWinsImmediately() {
        val wanted = Track("Numb", "Linkin Park")
        assertEquals(100, TrackMatcher.matchScore(wanted, "Different Title", "Other", candIsrc = "USWB10300474", wantedIsrc = "USWB10300474"))
    }

    @Test
    fun audiusSourceParsesSearchJson() {
        val raw = """
            {
              "data": [
                {
                  "id": "RaBzqKZ",
                  "title": "Numb",
                  "duration": 185,
                  "user": { "name": "Linkin Park" },
                  "artwork": { "480x480": "https://cdn.audius.co/cover.jpg" }
                }
              ]
            }
        """.trimIndent()
        val items = AudiusSource.parseSearchJson(raw)
        assertEquals(1, items.size)
        assertEquals("Numb", items[0].title)
        assertTrue(items[0].url.contains("api.audius.co/v1/tracks/RaBzqKZ/stream"))
    }

    @Test
    fun auroraShaderHasFilmicToneMappingWithoutWhiteHotspot() {
        val src = CosmicAuroraHeaderView.AGSL_AURORA_SHADER
        assertFalse(src.contains("wave1 * wave2"))
        assertTrue(src.contains("col / (1.0 + col * mix(0.20, 0.44, u_player_mode))"))
    }
}
