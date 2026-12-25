package com.zagruzchik.app

import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class Build238Test {
    private fun t(title: String, artist: String) = Track(title, artist, 200)

    @Before fun clean() = RecoAdapt.resetForTest()

    @Test fun skipSeriesSwitchesStrategyItself() {
        // Два уверенных скипа подряд: рекомендации плохие — алгоритм сам меняет стратегию, без кнопок.
        assertFalse(RecoAdapt.onSignal(5_000, 200_000, skipped = true))
        assertTrue(RecoAdapt.onSignal(6_000, 200_000, skipped = true))
        assertNotEquals(RecoAdapt.Strategy.BALANCED, RecoAdapt.strategy)
        // Квоты новой стратегии: последняя песня и сессия получают меньше, чем в балансе.
        assertTrue(RecoAdapt.strategy.last < RecoAdapt.Strategy.BALANCED.last)
    }

    @Test fun browsingIsNotHatred() {
        // Перелистывание по 2 секунды в поисках песни не переключает стратегию и почти не сигнал.
        repeat(7) { assertFalse(RecoAdapt.onSignal(2_000, 200_000, skipped = true)) }
        assertEquals(RecoAdapt.Strategy.BALANCED, RecoAdapt.strategy)
        assertTrue(RecoAdapt.signalWeight(2_000, 200_000, skipped = true, finished = false, liked = false) > -0.3)
        // Скип на середине — слабый сигнал, дослушивание — сильный позитив.
        assertTrue(RecoAdapt.signalWeight(100_000, 200_000, skipped = true, finished = false, liked = false) > -0.2)
        assertEquals(1.0, RecoAdapt.signalWeight(195_000, 200_000, skipped = false, finished = true, liked = false), 0.001)
    }

    @Test fun banditLearnsWhichStrategyWorks() {
        // Уехали из BALANCED по скипам, новая стратегия дала дослушивания — её оценка выросла,
        // старой упала: в следующий раз алгоритм выберет работающую.
        RecoAdapt.onSignal(5_000, 200_000, skipped = true)
        RecoAdapt.onSignal(5_000, 200_000, skipped = true)
        val working = RecoAdapt.strategy
        val before = RecoAdapt.scoreOf(working)
        repeat(3) { RecoAdapt.onSignal(195_000, 200_000, skipped = false, finished = true) }
        assertTrue(RecoAdapt.scoreOf(working) > before)
        assertTrue(RecoAdapt.scoreOf(RecoAdapt.Strategy.BALANCED) < 0.5)
        assertEquals(working, RecoAdapt.strategy) // заходит — не дёргаемся
    }

    @Test fun positiveFeatureCaps() {
        // Один трек 1990 не захватывает: каждое следующее усиление того же признака слабее.
        assertEquals(1.0, RecoAdapt.featureScale(0), 0.001)
        assertTrue(RecoAdapt.featureScale(1) < RecoAdapt.featureScale(0))
        assertTrue(RecoAdapt.featureScale(5) <= 0.12)
        // В Ауре: три дослушанных трека 90-х подряд не делают кандидата 90-х сильнее любимого профиля.
        val session = AuraSession(listOf("Любимый"))
        val fav = t("Любимая", "Любимый"); val fav2 = t("Любимая 2", "Любимый")
        session.putFeatures(fav, listOf("русский", "рок"), baseTaste = 3.0)
        session.putFeatures(fav2, listOf("русский", "рок"), baseTaste = 3.0)
        session.onFeedback(fav, skipped = false, listenedMs = 180_000)
        for (i in 1..3) {
            val old = t("Хит 199$i", "Старый$i")
            session.putFeatures(old, listOf("иностранный", "поп", "90-е"), baseTaste = 0.0)
            session.onFeedback(old, skipped = false, listenedMs = 180_000)
        }
        val candidate90 = t("Ещё хит 1995", "Старый9")
        session.putFeatures(candidate90, listOf("иностранный", "поп", "90-е"), baseTaste = 0.0)
        assertTrue(session.score(fav2) > session.score(candidate90))
    }

    @Test fun clustersKeepMoodsApart() {
        // Рок и спокойное — разные кластеры: кандидат рока не разбавляется спокойным и наоборот.
        val session = AuraSession()
        val rock = t("Rock", "Rocker"); val calm = t("Calm", "Calmer")
        val rock2 = t("Rock2", "Rocker2"); val calm2 = t("Calm2", "Calmer2")
        session.putFeatures(rock, listOf("рок", "быстрая"), baseTaste = 1.0)
        session.putFeatures(calm, listOf("джаз", "медленная"), baseTaste = 1.0)
        session.putFeatures(rock2, listOf("рок", "быстрая"), baseTaste = 1.0)
        session.putFeatures(calm2, listOf("джаз", "медленная"), baseTaste = 1.0)
        session.onFeedback(rock, skipped = false, listenedMs = 180_000)
        session.onFeedback(calm, skipped = false, listenedMs = 180_000)
        val mixed = t("Mixed", "Mixer")
        session.putFeatures(mixed, listOf("рок", "джаз"), baseTaste = 1.0)
        // Чистый рок и чистое спокойное оба сильнее усреднённого микса.
        assertTrue(session.score(rock2) > session.score(mixed))
        assertTrue(session.score(calm2) > session.score(mixed))
    }

    @Test fun hiddenTagsFromSpectrum() {
        // Высокий вокал: центр + верхняя вокальная полоса + яркий верх.
        val high = BeatSink.HiddenStats(120, 0.15f, 0.35f, 0.25f, 0.6f, 0.08f, 0.22f, 0.9f, 1000)
        val tags = Tags.hiddenTagsOf(high)
        assertTrue("вокал" in tags); assertTrue("высокие ноты" in tags); assertTrue("динамичная" in tags)
        // Низкий вокал и тёмный звук.
        val low = BeatSink.HiddenStats(90, 0.35f, 0.3f, 0.03f, 0.5f, 0.25f, 0.08f, 0.2f, 1000)
        val lowTags = Tags.hiddenTagsOf(low)
        assertTrue("низкий вокал" in lowTags); assertTrue("тёмный звук" in lowTags)
        // Инструментал без центра.
        val inst = BeatSink.HiddenStats(100, 0.2f, 0.3f, 0.1f, 0.05f, 0.05f, 0.05f, 0.5f, 1000)
        assertTrue("без вокала" in Tags.hiddenTagsOf(inst))
    }

    @Test fun coListeningAndSeason() {
        val sessions = listOf(
            listOf("Alpha", "Beta", "Gamma"),
            listOf("Alpha", "Beta", "Delta"),
            listOf("Alpha", "Gamma"),
        )
        val near = RecoAdapt.coListeningArtists("Alpha", sessions)
        assertTrue("Beta" in near && "Gamma" in near)
        assertFalse("Delta" in near) // один раз рядом — ещё не сосед по вкусу
        val year = 365L * 86_400_000L
        val now = System.currentTimeMillis()
        assertTrue(RecoAdapt.seasonWeight(now - year, now) > 0) // тот же сезон год назад
        assertEquals(0.0, RecoAdapt.seasonWeight(now - 86_400_000L, now), 0.001) // недавнее не трогаем
    }
}
