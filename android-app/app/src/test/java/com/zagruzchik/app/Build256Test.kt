package com.zagruzchik.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Build 256: бесшовный единый фон, без серой полосы, рывков и медленной анимации. */
class Build256Test {
    private val shader = CosmicAuroraHeaderView.AGSL_AURORA_SHADER

    @Test fun singleFullscreenBackgroundFilmInside() {
        assertTrue(shader.contains("uniform float u_film;"))
        assertTrue(shader.contains("float toneStrength = mix(0.035, 0.085, uv.y);"))
        assertTrue(shader.contains("float filmAmt = u_film * 0.20"))
    }

    @Test fun stable60AndLiveSpeed() {
        assertEquals(16_666_667L, FramePacing.intervalNs(playing = true, eco = false))
        assertEquals(33_333_333L, FramePacing.intervalNs(playing = false, eco = false))
        assertEquals(2, FramePacing.octaves())
        assertTrue(shader.contains("float t = u_time * 0.62;"))
    }
}
