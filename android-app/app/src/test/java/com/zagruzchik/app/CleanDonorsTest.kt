package com.zagruzchik.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Чистые доноры (блок 5, сборка 248): парсеры проверяются на примерах ответов без сети.
 * Сетевые fetch здесь не дёргаем — они тонкие обёртки над Http.get и теми же парсерами.
 */
class CleanDonorsTest {

    @Test fun appleChartParsesFeedAndUpgradesArtwork() {
        // Настоящий формат ленты Apple — results внутри feed.
        val json = """{"feed":{"results":[
            {"name":"Song A","artistName":"Artist A","artworkUrl100":"https://example.com/100x100bb.jpg"},
            {"name":"  ","artistName":"Artist B"},
            {"name":"Song C","artistName":""},
            {"name":"Song D","artistName":"Artist D"}
        ]}}"""
        val list = CleanDonors.parseAppleChart(json)
        assertEquals(2, list.size)
        assertEquals(1, list[0].rank)
        assertEquals("Song A", list[0].title)
        assertTrue(list[0].artworkUrl!!.contains("600x600"))
        // Пропущенные позиции не сдвигают места: Song D был четвёртым в ленте.
        assertEquals(4, list[1].rank)
        assertNull(list[1].artworkUrl)
    }

    @Test fun appleChartBrokenJsonIsEmpty() {
        assertTrue(CleanDonors.parseAppleChart("not json").isEmpty())
        assertTrue(CleanDonors.parseAppleChart("{}").isEmpty())
    }

    @Test fun radioParadiseParsesAndFixesRelativeCover() {
        val now = CleanDonors.parseRadioParadise(
            """{"title":"Track X","artist":"Band X","album":"Album X","cover":"/covers/c1.jpg"}""",
            "main",
        )!!
        assertEquals("Track X", now.title)
        assertEquals("Album X", now.album)
        assertEquals("https://img.radioparadise.com/covers/c1.jpg", now.artworkUrl)
        assertEquals("main", now.channel)
    }

    @Test fun radioParadiseNestedSongAndBlankIsNull() {
        val now = CleanDonors.parseRadioParadise(
            """{"song":{"title":"T","artist":"A","cover":"https://cdn.example.com/c.jpg"}}""",
        )!!
        assertEquals("https://cdn.example.com/c.jpg", now.artworkUrl)
        assertNull(now.album)
        assertNull(CleanDonors.parseRadioParadise("""{"title":"","artist":"  "}"""))
        assertNull(CleanDonors.parseRadioParadise("garbage"))
    }

    @Test fun listenBrainzSimilarParsesBareArraySortsAndDedupes() {
        // labs API отдаёт голый массив; поля плавают между name/artist_name и score/similarity.
        val json = """[
            {"name":"Artist One","artist_mbid":"11111111-2222-3333-4444-555555555555","score":0.9},
            {"artist_name":"Artist Two","mbid":"66666666-7777-8888-9999-000000000000","similarity":0.8},
            {"name":"artist one","score":0.7},
            {"name":"No Score"}
        ]"""
        val list = CleanDonors.parseListenBrainzSimilar(json)
        assertEquals(2, list.size)
        assertEquals("Artist One", list[0].name)
        assertEquals(0.9, list[0].score, 0.0001)
        assertEquals("Artist Two", list[1].name)
        assertEquals("66666666-7777-8888-9999-000000000000", list[1].mbid)
    }

    @Test fun listenBrainzSimilarWrappedAndBroken() {
        val wrapped = """{"payload":{"artists":[{"name":"A","score":1.5}]}}"""
        assertEquals(1, CleanDonors.parseListenBrainzSimilar(wrapped).size)
        assertTrue(CleanDonors.parseListenBrainzSimilar("[]").isEmpty())
        assertTrue(CleanDonors.parseListenBrainzSimilar("nope").isEmpty())
        // Не-UUID в сеть не ходит и сразу даёт пустой список.
        assertTrue(CleanDonors.fetchListenBrainzSimilar("not-a-uuid").isEmpty())
    }

    @Test fun listenBrainzRecommendationsParse() {
        val json = """{"payload":{"recordings":[
            {"track_name":"Track A","artist_name":"Artist A","recording_mbid":"abcd"},
            {"title":"Track B","artist":"Artist B"},
            {"track_name":"","artist_name":"Artist C"}
        ]}}"""
        val rec = CleanDonors.parseListenBrainzRecommendations(json)
        assertEquals(2, rec.size)
        assertEquals("abcd", rec[0].recordingMbid)
        assertNull(rec[1].recordingMbid)
        assertTrue(CleanDonors.parseListenBrainzRecommendations("{}").isEmpty())
    }

    @Test fun wikipediaSummaryParsesWithAttribution() {
        val json = """{
            "title":"Artist Name","extract":"Short description.","type":"standard",
            "content_urls":{"mobile":{"page":"https://ru.wikipedia.org/wiki/Artist_Name"}},
            "thumbnail":{"source":"https://example.com/thumb.jpg"}
        }"""
        val bio = CleanDonors.parseWikipediaSummary(json)!!
        assertEquals("Artist Name", bio.title)
        assertEquals("https://ru.wikipedia.org/wiki/Artist_Name", bio.pageUrl)
        assertEquals("https://example.com/thumb.jpg", bio.thumbnailUrl)
        assertEquals("Wikipedia (CC BY-SA)", bio.attribution)
    }

    @Test fun wikipediaDisambiguationAndBrokenAreNull() {
        assertNull(CleanDonors.parseWikipediaSummary(
            """{"type":"disambiguation","title":"Foo","extract":"..."}"""))
        assertNull(CleanDonors.parseWikipediaSummary("""{"title":"Foo"}"""))
        assertNull(CleanDonors.parseWikipediaSummary("not a json"))
        // Неподдерживаемый язык и пустой артист в сеть не ходят.
        assertNull(CleanDonors.fetchWikipediaBio("Foo", "de"))
        assertNull(CleanDonors.fetchWikipediaBio("  "))
    }
}
