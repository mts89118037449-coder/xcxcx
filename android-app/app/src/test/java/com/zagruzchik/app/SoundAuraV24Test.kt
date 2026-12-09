package com.zagruzchik.app

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

class SoundAuraV24Test {

    @Test
    fun normalizePcm16BoostsQuietAudioAndSkipsSilence() {
        // Quiet signal (peak = 1000) should be boosted toward ~24000
        val quiet = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
        quiet.putShort(1000); quiet.putShort(-1000); quiet.putShort(500); quiet.putShort(-500)
        val boosted = MusicRecognizer.normalizePcm16(quiet.array())
        val outBuf = ByteBuffer.wrap(boosted).order(ByteOrder.LITTLE_ENDIAN)
        val peak = abs(outBuf.getShort(0).toInt())
        assertTrue("Quiet peak 1000 should be boosted > 10000, got $peak", peak > 10_000)

        // Pure silence (peak = 20) should NOT be amplified into noise
        val silent = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
        silent.putShort(20); silent.putShort(-15)
        val untouched = MusicRecognizer.normalizePcm16(silent.array())
        val silentPeak = abs(ByteBuffer.wrap(untouched).order(ByteOrder.LITTLE_ENDIAN).getShort(0).toInt())
        assertEquals(20, silentPeak)
    }

    @Test
    fun releaseRadarParsesItunesAlbumsAndSorts() {
        val json = """
            {
              "resultCount": 2,
              "results": [
                {
                  "collectionName": "PLAYERS CLUB 2",
                  "artistName": "OBLADAET",
                  "releaseDate": "2026-11-15T08:00:00Z",
                  "artworkUrl100": "https://is1-ssl.mzstatic.com/image/thumb/cover/100x100bb.jpg",
                  "collectionType": "Album"
                },
                {
                  "collectionName": "Old Tape",
                  "artistName": "OBLADAET",
                  "releaseDate": "2020-01-10T08:00:00Z",
                  "artworkUrl100": "https://is1-ssl.mzstatic.com/image/thumb/old/100x100bb.jpg",
                  "collectionType": "Album"
                }
              ]
            }
        """.trimIndent()
        val items = ReleaseRadar.parseItunesAlbums(json, "OBLADAET", cutoffIso = "2026-01-01")
        assertEquals(1, items.size)
        assertEquals("PLAYERS CLUB 2", items[0].title)
        assertEquals("2026-11-15", items[0].releaseDate)
    }

    @Test
    fun cosmicUiHelpersReturnExpectedLabels() {
        assertEquals("● Вечерний поток", HomeViews.flowPillLabel(null, 20))
        assertEquals("● Утренний поток", HomeViews.flowPillLabel(null, 8))
        assertEquals("● Ночной поток", HomeViews.flowPillLabel(null, 2))
        assertTrue(SettingsHub.neonColorFor(R.drawable.ic_equalizer, "Звук и эквалайзер") != 0)
    }
}
