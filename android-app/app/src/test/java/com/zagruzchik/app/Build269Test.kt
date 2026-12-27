package com.zagruzchik.app

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Тесты Build 269:
 * - физическая математика карусели обложек Poweramp (`CoverCarouselMath`);
 * - исправленный парсинг `albums[]` Яндекс Музыки и мягкий обложечный матчинг;
 * - обход VPN для `avatars.yandex.net` / `avatars.mds.yandex.net`;
 * - `Playback.adjacentFrom` для соседних обложек;
 * - чистый дефолт `CoverStyle.fromKey(null) == CLEAN`.
 */
class Build269Test {

    @Test
    fun coverCarouselMathScalesFadesCommitsAndRubberBands() {
        assertEquals(CoverCarouselMath.PEEK_SCALE, CoverCarouselMath.sideScale(0f), 0.0001f)
        assertEquals(1f, CoverCarouselMath.sideScale(1f), 0.0001f)
        assertEquals(1f, CoverCarouselMath.centerScale(0f), 0.0001f)
        assertEquals(CoverCarouselMath.PEEK_SCALE, CoverCarouselMath.centerScale(1f), 0.0001f)
        assertEquals(CoverCarouselMath.PEEK_ALPHA, CoverCarouselMath.sideAlpha(0f), 0.0001f)
        assertEquals(1f, CoverCarouselMath.sideAlpha(1f), 0.0001f)
        assertEquals(1f, CoverCarouselMath.centerAlpha(0f), 0.0001f)
        assertEquals(CoverCarouselMath.PEEK_ALPHA, CoverCarouselMath.centerAlpha(1f), 0.0001f)

        // Резиновый край, если соседнего трека нет.
        assertEquals(-100f * CoverCarouselMath.RUBBER_BAND_FACTOR, CoverCarouselMath.dampedDrag(-100f, hasPrev = true, hasNext = false), 0.001f)
        assertEquals(100f * CoverCarouselMath.RUBBER_BAND_FACTOR, CoverCarouselMath.dampedDrag(100f, hasPrev = false, hasNext = true), 0.001f)
        assertEquals(-100f, CoverCarouselMath.dampedDrag(-100f, hasPrev = true, hasNext = true), 0.001f)

        // Порог фиксации по дистанции и по скорости флинга.
        val stride = 1000f
        assertTrue(CoverCarouselMath.shouldCommit(-290f, stride, 0f, hasTarget = true))
        assertFalse(CoverCarouselMath.shouldCommit(-150f, stride, -200f, hasTarget = true))
        assertTrue(CoverCarouselMath.shouldCommit(-60f, stride, -900f, hasTarget = true))
        assertFalse(CoverCarouselMath.shouldCommit(-60f, stride, 900f, hasTarget = true)) // противоположное направление
        assertFalse(CoverCarouselMath.shouldCommit(-500f, stride, -1200f, hasTarget = false))
    }

    @Test
    fun yandexCoverParserReadsAlbumsArray() {
        val withDirect = JSONObject().put("coverUri", "avatars.yandex.net/get-music-content/1/direct/%%")
        assertEquals(
            "https://avatars.yandex.net/get-music-content/1/direct/600x600",
            CoverHelpers.parseYandexCoverUri(withDirect),
        )

        val withAlbumsArray = JSONObject().put(
            "albums",
            JSONArray().put(JSONObject().put("coverUri", "avatars.yandex.net/get-music-content/2/album/%%")),
        )
        assertEquals(
            "https://avatars.yandex.net/get-music-content/2/album/600x600",
            CoverHelpers.parseYandexCoverUri(withAlbumsArray),
        )

        assertNull(CoverHelpers.parseYandexCoverUri(JSONObject()))
    }

    @Test
    fun coverMatchScoreAcceptsCleanBaseAndRejectsRemix() {
        val src = Track("Иди за мной", "Playingtheangel", durationSec = 0)
        val exact = CoverHelpers.coverMatchScore(src, "Иди за мной", "Playingtheangel", 185)
        assertNotNull(exact)
        assertTrue(exact!! > 0)

        // Другой фит / сильно отличающаяся длительность допускаются для ОБЛОЖКИ, если база и главный артист совпали.
        val withFeat = CoverHelpers.coverMatchScore(Track("Иди за мной", "Playingtheangel", durationSec = 180), "Иди за мной (feat. Guest)", "playingtheangel, Guest", 260)
        assertNotNull(withFeat)

        // Но ремиксы и slowed-версии строго отклоняются.
        assertNull(CoverHelpers.coverMatchScore(src, "Иди за мной (Remix)", "Playingtheangel", 185))
        assertNull(CoverHelpers.coverMatchScore(src, "Иди за мной (Slowed)", "Playingtheangel", 220))
    }

    @Test
    fun httpBypassesVpnForYandexAvatars() {
        assertTrue(Http.shouldBypassVpn("https://avatars.yandex.net/get-music-content/123/abc/600x600"))
        assertTrue(Http.shouldBypassVpn("https://avatars.mds.yandex.net/get-music-content/123/abc/600x600"))
    }

    @Test
    fun playbackAdjacentTracksReturnsPrevAndNext() {
        val a = Track("A", "Artist 1")
        val b = Track("B", "Artist 2")
        val c = Track("C", "Artist 3")
        val list = listOf(a, b, c)

        assertEquals(null to b, Playback.adjacentFrom(list, 0))
        assertEquals(a to c, Playback.adjacentFrom(list, 1))
        assertEquals(b to null, Playback.adjacentFrom(list, 2))
        assertEquals(null to null, Playback.adjacentFrom(emptyList(), 0))
        assertEquals(null to null, Playback.adjacentFrom(list, 5))
    }

    @Test
    fun coverStyleDefaultsToCleanAndSupportsAllStyles() {
        assertEquals(CoverStyle.CLEAN, CoverStyle.fromKey(null))
        assertEquals(CoverStyle.CLEAN, CoverStyle.fromKey(""))
        assertEquals(CoverStyle.VINYL, CoverStyle.fromKey("vinyl"))
        assertEquals(CoverStyle.CD, CoverStyle.fromKey("cd"))
        assertEquals(CoverStyle.CASSETTE, CoverStyle.fromKey("cassette"))
        assertEquals(CoverStyle.CLEAN, CoverStyle.fromKey("clean"))
    }
}
