package com.zagruzchik.app

import org.junit.Assert.assertTrue
import org.junit.Test

/** Build 253: дым чуть-чуть, спираль пульсирует и плавно уходит вниз без чёрного обреза. */
class Build253Test {

    private val shader = CosmicAuroraHeaderView.AGSL_AURORA_SHADER

    @Test fun smokeBarelyThereSpiralMainEverywhere() {
        // Дым почти до минимума с build 254: главная 0.01, плеер 0.016.
        // Спираль: главная 1.08, плеер 0.95.
        assertTrue(shader.contains("mix(0.005, 0.010, u_player_mode)"))
        assertTrue(shader.contains("mix(1.04, 0.92, u_player_mode)"))
        // Третья жила теперь и в плеере.
        assertTrue(shader.contains("mix(1.0, 0.72, u_player_mode)"))
    }

    @Test fun spiralPulsatesGlowCut() {
        assertTrue(shader.contains("float pulse = 1.0 + u_bass * 0.34"))
        // Ореол вокруг лент убавлен до 0.03/0.05.
        assertTrue(shader.contains("mix(0.03, 0.05, u_player_mode)"))
    }

    @Test fun longColoredDissolveNoBlackCut() {
        // Длинное растворение вниз в цветной градиент палитры, не в чёрный.
        assertTrue(shader.contains("smoothstep(mix(0.32, 0.0, u_player_mode), mix(0.84, 0.45, u_player_mode), uv.y)")) // build 268: растворение внутри единого фона
        assertTrue(shader.contains("tailCol"))
        // Прежнего короткого fade в baseBg на главной не осталось.
        assertTrue(!shader.contains("smoothstep(0.0, 0.22, uv.y)"))
    }
}
