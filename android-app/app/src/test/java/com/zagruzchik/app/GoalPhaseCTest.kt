package com.zagruzchik.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress

/**
 * Тесты Фазы C (Этапы 5–6):
 * - `CachingDns` (TTL, stale-фолбэк при сбое сети, лимит `maxEntries`);
 * - `CacheEvictionPolicy` (LFU+LRU и защита закреплённого любимого);
 * - `RecoAdapt` контекстный бандит по слотам суток (Beta-posterior + UCB1);
 * - `FlowSequencer` (плавный BPM / half-double-time / анти-шок настроения);
 * - `CoListeningGraph` (граф со-прослушиваний за 30 мин, cold start, анти-усталость);
 * - `AdaptiveSourceRouter`, `PredictiveCachePolicy` и адаптивная сила `SoundRestore.paramsFor`.
 */
class GoalPhaseCTest {

    @Test
    fun cachingDnsCachesRespectsTtlFallsBackStaleAndEvicts() {
        var now = 1_000L
        var calls = 0
        var fail = false
        val ip1 = InetAddress.getByAddress("a.ru", byteArrayOf(1, 2, 3, 4))
        val ip2 = InetAddress.getByAddress("a.ru", byteArrayOf(5, 6, 7, 8))
        val dns = CachingDns(ttlMs = 10_000L, maxEntries = 2, clock = { now }) { host ->
            calls++
            if (fail) throw IOException("dns down")
            when (host) {
                "a.ru" -> listOf(if (calls == 1) ip1 else ip2)
                "b.ru" -> listOf(InetAddress.getByAddress("b.ru", byteArrayOf(2, 2, 2, 2)))
                else -> listOf(InetAddress.getByAddress(host, byteArrayOf(3, 3, 3, 3)))
            }
        }

        // Первый запрос кэшируется, второй в пределах TTL не дёргает delegate.
        assertEquals(listOf(ip1), dns.lookup("a.ru"))
        assertEquals(listOf(ip1), dns.lookup("a.ru"))
        assertEquals(1, calls)

        // После TTL при сбое сети отдаётся stale-запись вместо падения.
        now = 20_000L
        fail = true
        assertEquals(listOf(ip1), dns.lookup("a.ru"))
        assertEquals(2, calls)

        // Свежий ответ обновляет кэш; при переполнении maxEntries=2 старейший вытесняется.
        fail = false
        assertEquals(listOf(ip2), dns.lookup("a.ru"))
        dns.lookup("b.ru")
        dns.lookup("c.ru") // вытесняет a.ru
        val callsBefore = calls
        dns.lookup("a.ru")
        assertEquals(callsBefore + 1, calls)
    }

    @Test
    fun cacheEvictionPolicyProtectsFrequentAndPinnedTracks() {
        val now = 100L * 86_400_000L
        val oneShotYesterday = CacheEvictionPolicy.evictionScore(
            hits = 1,
            lastUsedMs = now - 86_400_000L,
            nowMs = now,
            keep = false,
        )
        val frequentWeekAgo = CacheEvictionPolicy.evictionScore(
            hits = 25,
            lastUsedMs = now - 7L * 86_400_000L,
            nowMs = now,
            keep = false,
        )
        val pinnedOld = CacheEvictionPolicy.evictionScore(
            hits = 1,
            lastUsedMs = 0L,
            nowMs = now,
            keep = true,
        )
        assertTrue("Частый трек должен жить дольше одноразового", frequentWeekAgo > oneShotYesterday)
        assertTrue("Закреплённое любимое всегда защищено", pinnedOld > frequentWeekAgo)
    }

    @Test
    fun recoAdaptContextualBanditLearnsPerTimeSlotAndExplores() {
        RecoAdapt.resetForTest()
        assertEquals(RecoAdapt.TimeSlot.MORNING, RecoAdapt.timeSlotOf(8))
        assertEquals(RecoAdapt.TimeSlot.DAY, RecoAdapt.timeSlotOf(14))
        assertEquals(RecoAdapt.TimeSlot.EVENING, RecoAdapt.timeSlotOf(20))
        assertEquals(RecoAdapt.TimeSlot.NIGHT, RecoAdapt.timeSlotOf(2))

        // Утром хорошо заходит DISCOVERY, ночью — CALM/FAVORITES.
        repeat(6) {
            RecoAdapt.recordSlotOutcome(RecoAdapt.TimeSlot.MORNING, RecoAdapt.Strategy.DISCOVERY, 1.0)
            RecoAdapt.recordSlotOutcome(RecoAdapt.TimeSlot.MORNING, RecoAdapt.Strategy.FAVORITES, -1.0)
            RecoAdapt.recordSlotOutcome(RecoAdapt.TimeSlot.NIGHT, RecoAdapt.Strategy.FAVORITES, 1.0)
            RecoAdapt.recordSlotOutcome(RecoAdapt.TimeSlot.NIGHT, RecoAdapt.Strategy.DISCOVERY, -1.0)
        }
        assertTrue(
            RecoAdapt.ucbScore(RecoAdapt.TimeSlot.MORNING, RecoAdapt.Strategy.DISCOVERY) >
                RecoAdapt.ucbScore(RecoAdapt.TimeSlot.MORNING, RecoAdapt.Strategy.FAVORITES),
        )
        assertTrue(
            RecoAdapt.ucbScore(RecoAdapt.TimeSlot.NIGHT, RecoAdapt.Strategy.FAVORITES) >
                RecoAdapt.ucbScore(RecoAdapt.TimeSlot.NIGHT, RecoAdapt.Strategy.DISCOVERY),
        )
        assertEquals(
            RecoAdapt.Strategy.DISCOVERY,
            RecoAdapt.selectContextualStrategy(RecoAdapt.TimeSlot.MORNING, exclude = RecoAdapt.Strategy.BALANCED),
        )
        assertEquals(
            RecoAdapt.Strategy.FAVORITES,
            RecoAdapt.selectContextualStrategy(RecoAdapt.TimeSlot.NIGHT, exclude = RecoAdapt.Strategy.BALANCED),
        )
        RecoAdapt.resetForTest()
    }

    @Test
    fun flowSequencerRewardsSmoothBpmAndHalfTimeAndPenalizesMoodShock() {
        val smooth = FlowSequencer.transitionBonus(120, 128, 0.5f, 0.55f, setOf("поп"), setOf("электроника"), 2)
        val halfDouble = FlowSequencer.transitionBonus(64, 128, 0.4f, 0.45f, setOf("хип-хоп"), setOf("рэп"), 2)
        val shock = FlowSequencer.transitionBonus(80, 175, 0.1f, 0.8f, setOf("медленная", "lo-fi"), setOf("hardstyle"), 2)
        assertTrue("Плавный шаг BPM ($smooth) должен быть выше шока ($shock)", smooth > shock + 1.5)
        assertTrue("Half/double-time ($halfDouble) должен поощряться (> 0)", halfDouble > 0.5)
        assertTrue("Шоковый переход ($shock) должен штрафоваться (< -1.5)", shock < -1.5)
    }

    @Test
    fun coListeningGraphColdStartAndFatigueWorkWithoutReset() {
        CoListeningGraph.resetForTest()
        val t0 = 1_000_000L
        CoListeningGraph.recordPlay("Artist A", t0)
        CoListeningGraph.recordPlay("Artist B", t0 + 5 * 60_000L) // в пределах 30 мин -> ребро A-B
        CoListeningGraph.recordPlay("Artist C", t0 + 60 * 60_000L) // позже 30 мин -> разрыв

        val relatedA = CoListeningGraph.relatedArtists("Artist A")
        assertEquals(1, relatedA.size)
        assertEquals("artist b", relatedA[0].first)
        assertTrue(CoListeningGraph.relatedArtists("Artist C").isEmpty())

        // Cold start: не более 2 треков одного артиста, дедупликация между библиотекой и чартом.
        val lib = listOf(Track("1", "X"), Track("2", "X"), Track("3", "X"))
        val chart = listOf(Track("1", "X"), Track("4", "Y"), Track("5", "Z"), Track("6", "Y"))
        val seeds = CoListeningGraph.coldStartSeeds(lib, chart, limit = 5)
        assertTrue(seeds.count { it.artist == "X" } <= 2)
        assertEquals(5, seeds.size)

        // Анти-усталость: переслушанный трек прижимается и сам восстанавливается через 72 часа.
        val fresh = CoListeningGraph.fatigueFactor(playsLast24h = 0, hoursSinceLastPlay = 0.0)
        val tired = CoListeningGraph.fatigueFactor(playsLast24h = 5, hoursSinceLastPlay = 0.5)
        val recovered = CoListeningGraph.fatigueFactor(playsLast24h = 5, hoursSinceLastPlay = 72.0)
        assertEquals(1.0, fresh, 0.001)
        assertTrue("Переслушанный трек ($tired) должен быть < 0.5", tired < 0.5)
        assertTrue("Через 72 ч ($recovered) должен восстановиться (> 0.9)", recovered > 0.9)
        CoListeningGraph.resetForTest()
    }

    @Test
    fun adaptiveSourceRouterPredictiveCacheAndSoundRestoreAdaptToQuality() {
        val fast320 = VpnSourceMemory.SourceHealth(okCount = 10, failCount = 0, avgMs = 600L)
        val slowBad = VpnSourceMemory.SourceHealth(okCount = 2, failCount = 8, avgMs = 7000L)
        assertTrue(
            AdaptiveSourceRouter.ucbSourceScore(fast320, totalProbes = 20, avgKbps = 320, providerPriority = 40) >
                AdaptiveSourceRouter.ucbSourceScore(slowBad, totalProbes = 20, avgKbps = 128, providerPriority = 10),
        )

        val q = listOf(Track("Q1", "A"), Track("Q2", "B"))
        val r = listOf(Track("Q1", "A"), Track("R1", "C"), Track("R2", "D"))
        val f = listOf(Track("F1", "E"), Track("F2", "F"))
        assertEquals(2, PredictiveCachePolicy.selectWarmupCandidates(q, r, f, isMetered = false, isEco = true).size)
        assertEquals(3, PredictiveCachePolicy.selectWarmupCandidates(q, r, f, isMetered = true, isEco = false).size)
        val full = PredictiveCachePolicy.selectWarmupCandidates(q, r, f, isMetered = false, isEco = false, maxCount = 5)
        assertEquals(listOf("Q1", "Q2", "R1", "R2", "F1"), full.map { it.title })

        val lowMp3 = SoundRestore.paramsFor(SoundRestore.Mode.AUTO, SoundRestore.Output.BLUETOOTH, false, false, false, sourceKbps = 128, isLossless = false)
        val mp3320 = SoundRestore.paramsFor(SoundRestore.Mode.AUTO, SoundRestore.Output.BLUETOOTH, false, false, false, sourceKbps = 320, isLossless = false)
        val flac = SoundRestore.paramsFor(SoundRestore.Mode.AUTO, SoundRestore.Output.BLUETOOTH, false, false, false, sourceKbps = 1411, isLossless = true)
        assertTrue(lowMp3.strength > mp3320.strength)
        assertTrue(mp3320.strength > flac.strength)
    }
}
