package com.zagruzchik.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Recap «Твоя аура за месяц»: окно 30 дней, честные счётчики, бейджи фактами
 * без стриков и колода вкуса только порядком, без превью.
 * «Сейчас» фиксировано: 2023-01-15 12:00 UTC, воскресенье.
 */
class RecapTest {

    private val now = 1673784000000L // 2023-01-15T12:00:00Z
    private val dayMs = 24L * 60 * 60 * 1000
    private val hourMs = 60L * 60 * 1000

    private fun entry(title: String, artist: String, daysShift: Long = 0, hoursShift: Long = 0) =
        ListenEntry(title, artist, now + daysShift * dayMs + hoursShift * hourMs)

    @Test fun emptyHistory() {
        val recap = Recap.monthRecap(emptyList(), now)
        assertEquals(0, recap.totalPlays)
        assertEquals(0, recap.activeDays)
        assertEquals(0, recap.distinctArtists)
        assertTrue(recap.topArtists.isEmpty())
        assertTrue(recap.topTracks.isEmpty())
        assertNull(recap.mostActiveWeekday)
        assertTrue(recap.badges.isEmpty())
    }

    @Test fun monthWindowBoundaries() {
        val recap = Recap.monthRecap(
            listOf(
                entry("Старый", "A", daysShift = -31),
                ListenEntry("Ровно граница", "A", now - 30 * dayMs), // граница не входит
                ListenEntry("Внутри", "A", now - 30 * dayMs + 1),
                entry("Сейчас", "A"),
                entry("Будущее", "A", daysShift = 1)
            ),
            now
        )
        assertEquals(2, recap.totalPlays)
        assertEquals(listOf("Внутри", "Сейчас"), recap.topTracks.map { it.title }.sorted())
    }

    @Test fun emptyTitleSkippedEmptyArtistUnknown() {
        val recap = Recap.monthRecap(
            listOf(entry("  ", "A"), entry("Песня", "  ")),
            now
        )
        assertEquals(1, recap.totalPlays)
        assertEquals("Неизвестный исполнитель", recap.topArtists[0].name)
    }

    @Test fun topArtistsAndTracksNormalization() {
        val recap = Recap.monthRecap(
            listOf(
                entry("  Song   A ", "  Artist X "),
                entry("song a", "artist x"), // тот же трек, другой регистр и пробелы
                entry("Song B", "Artist Y"),
                entry("Song C", "Artist X"),
                entry("Song D", "Artist Z")
            ),
            now
        )
        assertEquals(5, recap.totalPlays)
        assertEquals(3, recap.distinctArtists)
        assertEquals(4, recap.distinctTracks)
        // Artist X: 3 прослушивания, форма написания — первая встреченная.
        assertEquals(CountedName("Artist X", 3), recap.topArtists[0])
        assertEquals(CountedTrack("Song A", "Artist X", 2), recap.topTracks[0])
    }

    @Test fun topLimitedToFive() {
        // Семь артистов с убывающими счётчиками 7..1.
        val entries = ArrayList<ListenEntry>()
        for (artist in 1..7) repeat(8 - artist) { entries.add(entry("T$artist-$it", "Artist $artist")) }
        val recap = Recap.monthRecap(entries, now)
        assertEquals(5, recap.topArtists.size)
        assertEquals("Artist 1", recap.topArtists[0].name)
        assertEquals(7, recap.topArtists[0].count)
        assertEquals("Artist 5", recap.topArtists[4].name)
    }

    @Test fun activeDaysAndMostActiveWeekday() {
        // 2023-01-10 вторник, 11 среда, 12 четверг; в четверг два прослушивания.
        val recap = Recap.monthRecap(
            listOf(
                entry("T1", "A", daysShift = -5),
                entry("T2", "A", daysShift = -4),
                entry("T3", "A", daysShift = -3),
                entry("T4", "A", daysShift = -3, hoursShift = 1)
            ),
            now
        )
        assertEquals(3, recap.activeDays)
        assertEquals(4, recap.mostActiveWeekday) // четверг
    }

    @Test fun weekdayTiePicksSmallerNumber() {
        // По одному во вторник, среду и четверг: побеждает вторник (2).
        val recap = Recap.monthRecap(
            listOf(
                entry("T1", "A", daysShift = -5),
                entry("T2", "A", daysShift = -4),
                entry("T3", "A", daysShift = -3)
            ),
            now
        )
        assertEquals(2, recap.mostActiveWeekday)
    }

    @Test fun badgesByFactsOnly() {
        // 55 прослушиваний, 12 артистов, все треки разные, по 10 ночных и ранних.
        val entries = ArrayList<ListenEntry>()
        repeat(35) { entries.add(entry("Song ${it % 22}", "Artist ${it % 12}")) }
        repeat(10) { entries.add(entry("Night $it", "Artist ${it % 12}", hoursShift = -12)) } // 00:00 UTC
        repeat(10) { entries.add(entry("Early $it", "Artist ${it % 12}", hoursShift = -7)) } // 05:00 UTC
        val recap = Recap.monthRecap(entries, now)

        assertEquals(55, recap.totalPlays)
        assertEquals(12, recap.distinctArtists)
        val ids = recap.badges.map { it.id }.toSet()
        assertTrue("plays_50" in ids)
        assertFalse("plays_200" in ids)
        assertTrue("artists_10" in ids)
        assertFalse("artists_30" in ids)
        assertTrue("night_owl" in ids)
        assertTrue("early_bird" in ids)
        assertTrue("explorer" in ids)
        assertFalse("loyal" in ids) // топ-артист дал 5 из 55, это не 30%
        // Факт бейджа честно содержит реальную цифру.
        assertTrue(recap.badges.first { it.id == "plays_50" }.fact.contains("55"))
    }

    @Test fun noBadgesWithoutFacts() {
        // 9 ночных прослушиваний — ночного бейджа ещё нет, порог 10.
        val entries = (1..9).map { entry("Night $it", "A", hoursShift = -12) }
        val recap = Recap.monthRecap(entries, now)
        assertTrue(recap.badges.isEmpty())
    }

    @Test fun loyalBadgeNeedsShareAndVolume() {
        // 20 прослушиваний, половина — один артист: бейдж есть.
        val loyal = ArrayList<ListenEntry>()
        repeat(10) { loyal.add(entry("Hit $it", "Любимый")) }
        repeat(10) { loyal.add(entry("Other $it", "Artist $it")) }
        assertTrue(Recap.monthRecap(loyal, now).badges.any { it.id == "loyal" })

        // 19 прослушиваний одного артиста: объёма мало, бейджа нет.
        val small = (1..19).map { entry("Hit $it", "Любимый") }
        assertFalse(Recap.monthRecap(small, now).badges.any { it.id == "loyal" })
    }

    @Test fun tasteDeckOrderingDedupAndLimit() {
        // История: Artist A — 3 (Song X дважды), Artist B — 2 (Song Z дважды).
        val history = listOf(
            entry("Song X", "Artist A", daysShift = -1),
            entry("Song X", "Artist A", daysShift = -2),
            entry("Song Y", "Artist A", daysShift = -3),
            entry("Song Z", "Artist B", daysShift = -1),
            entry("Song Z", "Artist B", daysShift = -2),
            entry("Song Old", "Artist C", daysShift = -40) // вне окна, не считается
        )
        val candidates = listOf(
            entry("Song New", "Artist B"), // балл 2*2 = 4
            entry("Song X", "Artist A"), // балл 3*2 + 2*3 = 12
            entry("Song New", "Artist A"), // балл 3*2 = 6
            entry("Song Z", "Artist B"), // балл 2*2 + 2*3 = 10
            entry("song x", "artist a"), // дубль, отбрасывается
            entry("", "Artist A"), // пустое название, отбрасывается
            entry("Song Old", "Artist C") // история вне окна: балл 0
        )
        val deck = Recap.tasteDeck(candidates, history, now, limit = 4)
        assertEquals(
            listOf("Song X", "Song Z", "Song New", "Song New"),
            deck.map { it.title }
        )
        assertEquals("Artist A", deck[2].artist)
        assertEquals("Artist B", deck[3].artist)
    }

    @Test fun tasteDeckEmptyHistoryKeepsOrderAndLimit() {
        val candidates = listOf(entry("B", "X"), entry("A", "Y"), entry("C", "Z"))
        assertEquals(listOf("B", "A"), Recap.tasteDeck(candidates, emptyList(), now, limit = 2).map { it.title })
        assertTrue(Recap.tasteDeck(candidates, emptyList(), now, limit = 0).isEmpty())
        assertTrue(Recap.tasteDeck(candidates, emptyList(), now, limit = -1).isEmpty())
    }

    @Test fun tasteDeckUnknownArtistMatches() {
        // Пустой исполнитель в истории и у кандидата — один и тот же «неизвестный».
        val history = listOf(entry("Песня", "", daysShift = -1))
        val deck = Recap.tasteDeck(
            listOf(entry("Чужая", "Кто-то"), entry("Песня", "")),
            history,
            now
        )
        assertEquals("Песня", deck[0].title)
    }
}
