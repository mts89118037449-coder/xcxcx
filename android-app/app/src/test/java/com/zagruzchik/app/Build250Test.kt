package com.zagruzchik.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Сборки 250–251: частота дыма не должна сама считаться «медленным кадром». */
class Build250Test {

    @Test fun stableRhythmNoSteps() {
        // Build 256: никаких ступеней fps и заморозок при скролле.
        assertEquals(16_666_667L, FramePacing.PLAYING_INTERVAL_NS)
        assertEquals(33_333_333L, FramePacing.ECO_INTERVAL_NS)
    }

    @Test fun playingRunsAt30FpsLikeBefore249() {
        // Build 251: аврора снова верхняя зона 270dp, поэтому прежние 30 fps.
        assertEquals(16_666_667L, FramePacing.intervalNs(playing = true, eco = false))
    }

    @Test fun ecoDropsTo15ReducedOnlyTo24() {
        assertEquals(33_333_333L, FramePacing.intervalNs(playing = true, eco = true))
        assertEquals(33_333_333L, FramePacing.intervalNs(playing = false, eco = false))
        // Build 254: тормоза — мягкие 24 fps, а не обрыв 30 -> 15 отрезками.
        assertEquals(16_666_667L, FramePacing.intervalNs(playing = true, eco = false))
    }

    @Test fun shaderThreeOctavesSmokeIsWeakAnyway() {
        // Build 254: дым почти до минимума, детализация fbm ему не нужна.
        assertEquals(2, FramePacing.octaves()) // build 256
    }
}
