package com.zagruzchik.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Батарея: при низком заряде меньше предзагрузки и реже кадры дыма. */
class Build245Test {
    @Test fun ecoPrefetchOnlyNextTrack() {
        assertEquals(2, Playback.aheadCount(metered = false, kbps = 90000, lowRam = false, eco = true))
        assertTrue(Playback.aheadCount(metered = false, kbps = 90000, lowRam = false, eco = false) > 2)
    }

    @Test fun ecoSmokeFramesSlower() {
        assertTrue(SmokeView.computeNextFrameDelayMs(8L, eco = true) > SmokeView.computeNextFrameDelayMs(8L, eco = false))
    }
}
