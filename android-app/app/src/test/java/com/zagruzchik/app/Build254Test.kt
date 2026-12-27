package com.zagruzchik.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Build 254: плавный скролл без отрезков, цветной низ вместо чёрного, плёнка по вкладкам. */
class Build254Test {

    private val shader = CosmicAuroraHeaderView.AGSL_AURORA_SHADER

    @Test fun noFpsCliffSegments() {
        // Build 256: стабильные 60 fps при игре, ступеней и hold нет.
        assertEquals(16_666_667L, FramePacing.intervalNs(playing = true, eco = false))
    }

    @Test fun smokeNearMinimumSpiralEverything() {
        assertTrue(shader.contains("mix(0.005, 0.010, u_player_mode)"))
        assertTrue(shader.contains("mix(1.04, 0.92, u_player_mode)"))
        assertTrue(shader.contains("float pulse = 1.0 + u_bass * 0.34"))
        assertEquals(2, FramePacing.octaves()) // build 256
    }

    @Test fun coloredTailEverywhereNoBlackBottom() {
        // Главная и плеер растворяются в цветной хвост палитры.
        assertTrue(shader.contains("smoothstep(mix(0.32, 0.0, u_player_mode), mix(0.84, 0.45, u_player_mode), uv.y)")) // build 268: единый фон
        assertTrue(shader.contains("tailCol"))
    }

    @Test fun readabilityFilmBalanceByTab() {
        // Главная почти без плёнки, медиатека небольшая, настройки сильнее.
        assertEquals(0.25f, ReadabilityFilm.alphaForTab(0), 0.001f)
        assertEquals(0.65f, ReadabilityFilm.alphaForTab(1), 0.001f)
        assertEquals(0.80f, ReadabilityFilm.alphaForTab(2), 0.001f)
        assertEquals(0.85f, ReadabilityFilm.alphaForTab(4), 0.001f)
        assertTrue(ReadabilityFilm.alphaForTab(0) < ReadabilityFilm.alphaForTab(1))
    }
}
