package com.zagruzchik.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Build 252: на главной спираль ярче дыма, вуаль читаемости убрана, плеер прежний. */
class Build252Test {

    private val shader = CosmicAuroraHeaderView.AGSL_AURORA_SHADER

    @Test fun homeSpiralOutweighsSmoke() {
        // Build 253 перекрутила баланс ещё сильнее: дым чуть-чуть, спираль главная
        // и на главной, и в плеере (подробности — Build253Test).
        assertTrue(shader.contains("mix(0.005, 0.010, u_player_mode)")) // build 268: дым сведён к следу, главная — спираль
        assertTrue(shader.contains("mix(1.04, 0.92, u_player_mode)"))
    }

    @Test fun readabilityVeilRemovedOnHome() {
        // Прежние leftSafe/topSafe глушили верх-лево до ~28% яркости.
        assertTrue(!shader.contains("leftSafe"))
        assertTrue(shader.contains("mix(0.42, 0.32, u_player_mode)"))
    }

    @Test fun framePacingUnchanged() {
        assertEquals(16_666_667L, FramePacing.intervalNs(playing = true, eco = false))
        assertEquals(2, FramePacing.octaves()) // build 256 // build 254
    }
}

/** Build 252: «Студии» нет, все 18 пунктов живут в группах Настроек Ауры по одному разу. */
class Build252AuraSettingsTest {
    @Test fun allStudioItemsMovedOnce() {
        val ids = AuraSettings.groups.flatMap { it.second }
        assertEquals((0..17).toList(), ids.sorted())
        assertEquals(18, ids.distinct().size)
    }

    @Test fun frequentGroupsFirst() {
        assertEquals("Поток и подбор", AuraSettings.groups.first().first)
        assertEquals("Сервер и диагностика", AuraSettings.groups.last().first)
    }
}
