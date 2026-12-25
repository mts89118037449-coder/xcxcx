package com.zagruzchik.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Тесты прозрачных «Новинок» и обновлённой «Карты вкуса» (build 260). */
class NewReleasesAndTaste260Test {

    @Test
    fun buildTrackedArtists_preservesOriginPriorityAndDeduplicates() {
        val tracked = ReleaseRadar.buildTrackedArtists(
            manualFollowed = listOf("Miyagi", "Земфира"),
            favoriteArtists = listOf("miyagi", "Скриптонит"),
            historyArtists = listOf("Земфира", "Кино", "Скачано"),
            limit = 10,
        )
        assertEquals(
            listOf(
                ReleaseRadar.TrackedArtist("Miyagi", ReleaseRadar.TrackedOrigin.FOLLOWED),
                ReleaseRadar.TrackedArtist("Земфира", ReleaseRadar.TrackedOrigin.FOLLOWED),
                ReleaseRadar.TrackedArtist("Скриптонит", ReleaseRadar.TrackedOrigin.FAVORITE),
                ReleaseRadar.TrackedArtist("Кино", ReleaseRadar.TrackedOrigin.HISTORY),
            ),
            tracked,
        )
    }

    @Test
    fun buildHomeSummary_explainsEmptyAndSmallLibrary() {
        val empty = ReleaseRadar.buildHomeSummary(trackedCount = 0, freshPersonalCount = 0, chartNewCount = 15)
        assertEquals("Новинки", empty.title)
        assertTrue(empty.subtitle.contains("чарт РФ: 15"))

        val quiet = ReleaseRadar.buildHomeSummary(trackedCount = 2, freshPersonalCount = 0, chartNewCount = 12)
        assertTrue(quiet.subtitle.contains("Следим за 2"))
        assertTrue(quiet.subtitle.contains("в чарте РФ: 12"))

        val active = ReleaseRadar.buildHomeSummary(trackedCount = 3, freshPersonalCount = 4, chartNewCount = 10)
        assertTrue(active.subtitle.contains("новых: 4"))
    }

    @Test
    fun classifyReleases_separatesPersonalSixtyDaysAndRuChartWithReasons() {
        val tracked = listOf(
            ReleaseRadar.TrackedArtist("Miyagi", ReleaseRadar.TrackedOrigin.FOLLOWED),
            ReleaseRadar.TrackedArtist("Кино", ReleaseRadar.TrackedOrigin.FAVORITE),
        )
        val personalItems = listOf(
            ReleaseRadar.ReleaseItem("Свежий сингл", "Miyagi", null, "2026-12-01", Track("Свежий сингл", "Miyagi"), true),
            ReleaseRadar.ReleaseItem("Старый альбом", "Кино", null, "2025-01-01", Track("Старый альбом", "Кино"), false),
        )
        val chartItems = listOf(
            ReleaseRadar.ReleaseItem("Свежий сингл", "Miyagi", null, "2026-12-01", Track("Свежий сингл", "Miyagi"), true),
            ReleaseRadar.ReleaseItem("Хит чарта", "Новый Артист", null, "2026-12-10", Track("Хит чарта", "Новый Артист"), true),
        )
        val (personal, chart) = ReleaseRadar.classifyReleases(tracked, personalItems, chartItems, cutoffIso = "2026-10-26")
        assertEquals(1, personal.size)
        assertEquals("Подписка", personal.first().reasonLabel)
        assertEquals(ReleaseRadar.ReleaseReason.FOLLOWED_ARTIST, personal.first().reason)
        assertEquals(1, chart.size)
        assertEquals("Новинка чарта РФ", chart.first().reasonLabel)
        assertEquals(ReleaseRadar.ReleaseReason.RU_CHART_NEW, chart.first().reason)
    }

    @Test
    fun parseAppleRssChart_extractsTracksAndUpgradesArtwork() {
        val json = """
            {"feed":{"results":[
              {"name":"Небо","artistName":"Артист","releaseDate":"2026-12-20","artworkUrl100":"https://is1.mzstatic.com/image/100x100bb.jpg","url":"https://music.apple.com/ru/1"}
            ]}}
        """.trimIndent()
        val parsed = ReleaseRadar.parseAppleRssChart(json)
        assertEquals(1, parsed.size)
        assertEquals("Небо", parsed.first().title)
        assertEquals("2026-12-20", parsed.first().releaseDate)
        assertTrue(parsed.first().cover!!.contains("600x600bb"))
    }

    @Test
    fun tasteMap_hasNoResetButtonsAndComputesDna() {
        val favs = listOf(
            Track("I Got Love", "Miyagi", 270),
            Track("Тамада", "Скриптонит", 240),
            Track("Кукушка", "Кино", 400),
        )
        val dna = TasteMapSheet.analyzeDna(favs, favs) { 120 to 0.45f }
        assertTrue(dna.diversityPercent > 0)
        assertEquals(120, dna.avgBpm)
        assertEquals(100, dna.genres.sumOf { it.percent })
        assertFalse(dna.archetype.lowercase().contains("сброс"))
    }
}
