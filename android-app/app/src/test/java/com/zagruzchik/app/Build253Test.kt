package com.zagruzchik.app

import org.junit.Assert.assertTrue
import org.junit.Test

/** Build 253: дым чуть-чуть, спираль пульсирует и плавно уходит вниз без чёрного обреза. */
class Build253Test {

    private val shader = CosmicAuroraHeaderView.AGSL_AURORA_SHADER

    @Test fun smokeBarelyThereSpiralMainEverywhere() {
        // Дым почти до минимума с build 254: главная 0.01, плеер 0.016.
        // Спираль: главная 1.08, плеер 0.95.
        assertTrue(shader.contains("mix(0.01, 0.016, u_player_mode)"))
        assertTrue(shader.contains("mix(1.08, 0.95, u_player_mode)"))
        // Третья жила теперь и в плеере.
        assertTrue(shader.contains("mix(1.0, 0.7, u_player_mode)"))
    }

    @Test fun spiralPulsatesGlowCut() {
        assertTrue(shader.contains("float pulse = 1.0 + u_bass * 0.38"))
        // Ореол вокруг лент убавлен до 0.10/0.14.
        assertTrue(shader.contains("mix(0.10, 0.14, u_player_mode)"))
    }

    @Test fun longColoredDissolveNoBlackCut() {
        // Длинное растворение вниз в цветной градиент палитры, не в чёрный.
        assertTrue(shader.contains("smoothstep(0.0, 0.55, uv.y)")) // build 255: растворение длиннее, без полосы
        assertTrue(shader.contains("tailCol"))
        // Прежнего короткого fade в baseBg на главной не осталось.
        assertTrue(!shader.contains("smoothstep(0.0, 0.22, uv.y)"))
    }
}
