package com.zagruzchik.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SoundAuraV33Test {

    @Test
    fun audiusParseDoesNotFabricateBitrateOrRecordStreamFound() {
        SourceTelemetry.reset()
        val raw = """
            {
              "data": [
                {
                  "id": "abc123",
                  "title": "Midnight Drive",
                  "duration": 210,
                  "user": { "name": "Synthwave" }
                }
              ]
            }
        """.trimIndent()
        val items = AudiusSource.parseSearchJson(raw)
        assertEquals(1, items.size)
        assertEquals(0, items[0].bitrateKbps)
        val snap = SourceTelemetry.snapshot()[AudiusSource.NAME]
        assertEquals(0, snap?.streamFound ?: 0)
    }

    @Test
    fun equalizerUsesLightTextOnCosmicDarkBackdrop() {
        val r = (EqualizerActivity.COSMIC_ON_SURFACE shr 16) and 0xFF
        val g = (EqualizerActivity.COSMIC_ON_SURFACE shr 8) and 0xFF
        val b = EqualizerActivity.COSMIC_ON_SURFACE and 0xFF
        assertTrue("Expected bright foreground on #08070E backdrop", (r + g + b) / 3 > 220)
    }
}
