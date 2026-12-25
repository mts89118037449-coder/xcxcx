package com.zagruzchik.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ночь 249: чистая математика жестов, барабанов EQ и наклона дыма. */
class Build249Test {

    @Test fun collapseFractionClamps() {
        assertEquals(0f, GestureMath.collapseFraction(-50f, 200f), 0.001f)
        assertEquals(0.5f, GestureMath.collapseFraction(100f, 200f), 0.001f)
        assertEquals(1f, GestureMath.collapseFraction(500f, 200f), 0.001f)
        assertEquals(0f, GestureMath.collapseFraction(100f, 0f), 0.001f)
    }

    @Test fun shouldCollapseByDistanceOrFling() {
        assertTrue(GestureMath.shouldCollapse(0.6f, 0f))
        assertTrue(GestureMath.shouldCollapse(0.25f, 1200f))
        assertFalse(GestureMath.shouldCollapse(0.25f, 100f))
        assertFalse(GestureMath.shouldCollapse(0.1f, 2000f))
    }

    @Test fun swipeDirectionNeedsHorizontal() {
        assertEquals(1, GestureMath.swipeDirection(120f, 10f, 72f))
        assertEquals(-1, GestureMath.swipeDirection(-120f, 10f, 72f))
        assertEquals(0, GestureMath.swipeDirection(50f, 0f, 72f))
        assertEquals(0, GestureMath.swipeDirection(120f, 100f, 72f))
    }

    @Test fun drumStepsHalfDbAndClamps() {
        // Вверх (dy отрицательный) прибавляет, шаг ровно 0,5 дБ.
        assertEquals(1.5f, GestureMath.drumDb(0f, -10.5f, 7f), 0.001f)
        assertEquals(-2f, GestureMath.drumDb(0f, 14f, 7f), 0.001f)
        assertEquals(12f, GestureMath.drumDb(11f, -700f, 7f), 0.001f)
        assertEquals(-12f, GestureMath.drumDb(-11f, 700f, 7f), 0.001f)
    }

    @Test fun tiltDeadZoneAndClamp() {
        assertEquals(0f, GestureMath.tiltShift(0.3f), 0.001f)
        assertEquals(1f, GestureMath.tiltShift(9f), 0.001f)
        assertEquals(-1f, GestureMath.tiltShift(-9f), 0.001f)
        assertTrue(GestureMath.tiltShift(2.5f) in 0.4f..0.6f)
    }
}
