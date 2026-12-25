package com.zagruzchik.app

import org.junit.Assert.*
import org.junit.Test

class Build237Test {
    private fun t(title: String, artist: String) = Track(title, artist, 200)

    @Test fun lastTrackGetsOnlyItsQuota() {
        // Радио последней песни полное и первое — но в миксе из 15 ей положено только 4.
        val last = (1..15).map { t("Last$it", "LastArtist$it") }
        val session = (1..10).map { t("Session$it", "SessionArtist$it") }
        val favs = (1..10).map { t("Fav$it", "FavArtist$it") }
        val mixed = Reco.blend(listOf(last to 4, session to 5, favs to 4), limit = 15, maxPerArtist = 2)
        assertEquals(13, mixed.size)
        assertTrue(mixed.count { it.title.startsWith("Last") } <= 4)
        assertTrue(mixed.count { it.title.startsWith("Session") } >= 5)
        assertTrue(mixed.count { it.title.startsWith("Fav") } >= 4)
    }

    @Test fun artistCapAndCooldown() {
        val tracks = listOf(
            t("A1", "Alpha"), t("A2", "Alpha"), t("A3", "Alpha"), t("A4", "Alpha"),
            t("B1", "Beta"), t("C1", "Gamma"), t("D1", "Delta"),
        )
        val out = Reco.spacedCap(tracks, maxPerArtist = 2, minGap = 3)
        assertEquals(tracks.size, out.size) // сверх потолка — в конец, очередь не обрывается
        val firstFive = out.take(5)
        assertTrue(firstFive.count { it.artist == "Alpha" } <= 2)
        // Кулдаун: повторы одного артиста не стоят вплотную.
        val alphaPos = out.take(5).withIndex().filter { it.value.artist == "Alpha" }.map { it.index }
        assertTrue(alphaPos.zipWithNext().all { (a, b) -> b - a >= 3 })
    }

    @Test fun sessionWeightDecays() {
        assertEquals(1.0, Reco.sessionWeight(0), 0.001)
        assertTrue(Reco.sessionWeight(1) < Reco.sessionWeight(0))
        assertTrue(Reco.sessionWeight(5) > 0.2) // давнее не обнуляется
        assertTrue(Reco.sessionWeight(5) < 0.5)
    }

    @Test fun oneAtypicalTrackDoesNotCaptureAura() {
        val session = AuraSession(listOf("Любимый"))
        val fav1 = t("Любимая 1", "Любимый")
        val fav2 = t("Любимая 2", "Любимый")
        val atypical = t("Случайная", "Чужой")
        val likeAtypical = t("Похожая на случайную", "Чужой2")
        session.putFeatures(fav1, listOf("русский", "рок"), baseTaste = 3.0)
        session.putFeatures(fav2, listOf("русский", "рок"), baseTaste = 3.0)
        session.putFeatures(atypical, listOf("иностранный", "джаз", "медленная"), baseTaste = 0.0)
        session.putFeatures(likeAtypical, listOf("иностранный", "джаз", "медленная"), baseTaste = 0.0)
        // Дослушали любимое, потом одну нетипичную песню целиком.
        session.onFeedback(fav1, skipped = false, listenedMs = 180_000)
        session.onFeedback(atypical, skipped = false, listenedMs = 180_000)
        // Профиль истории всё ещё сильнее одного трека.
        assertTrue(session.score(fav2) > session.score(likeAtypical))
        // Семена волны — по весу сессии, а не «кто играл последним» в одиночку.
        assertTrue(session.topSessionArtists(2).contains("Любимый"))
    }

    @Test fun skipDoesNotEraseTaste() {
        val session = AuraSession()
        val rock1 = t("Rock1", "Rocker")
        val rock2 = t("Rock2", "Rocker2")
        val pop1 = t("Pop1", "Popper")
        session.putFeatures(rock1, listOf("рок", "быстрая"), baseTaste = 1.0)
        session.putFeatures(rock2, listOf("рок", "быстрая"), baseTaste = 1.0)
        session.putFeatures(pop1, listOf("поп", "медленная"), baseTaste = 1.0)
        val rock3 = t("Rock3", "Rocker3")
        session.putFeatures(rock3, listOf("рок", "быстрая"), baseTaste = 1.0)
        session.onFeedback(rock1, skipped = false, listenedMs = 180_000)
        val before = session.score(rock3)
        session.onFeedback(rock2, skipped = true, listenedMs = 5_000)
        // Один скип снижает жанр, но не хоронит его: следующий рок-трек всё ещё выше попа.
        // (Сам пропущенный трек дополнительно получает кулдаун артиста — это задумано.)
        assertTrue(session.score(rock3) < before)
        assertTrue(session.score(rock3) > session.score(pop1))
    }
}
