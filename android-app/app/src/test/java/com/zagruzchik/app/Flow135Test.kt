package com.zagruzchik.app

import org.junit.Assert.*
import org.junit.Test

class Flow135Test {
    @Test fun earlyInsetsSkipUnmeasuredWindow() {
        assertEquals(0, BarGeometry.windowBottom(0, 2000, 80) { error("before layout") })
        assertEquals(0, BarGeometry.windowBottom(1900, 0, 80) { error("no root size") })
        assertEquals(0, BarGeometry.windowBottom(1900, 2000, 0) { error("no inset") })
    }

    @Test fun initialAndNestedInsetsHaveIndependentCoordinateBuffers() {
        val result = BarGeometry.windowBottom(1910, 2000, 80) { xy ->
            assertEquals(2, xy.size)
            xy[1] = 50
            assertEquals(80, BarGeometry.windowBottom(1910, 2000, 80) { it[1] = 90 })
        }
        assertEquals(40, result)
    }

    @Test fun inertiaAndPause() {
        val m=DiscMotion()
        repeat(60) { m.step(1f/60,true,0f) }
        assertEquals(22f,m.speed,0.1f)
        m.step(1f/60,false,0f)
        assertTrue(m.speed>0)
        repeat(90) { m.step(1f/60,false,0f) }
        assertEquals(0f,m.speed,0f)
        val stopped=m.degrees
        m.step(1f,false,1f)
        assertEquals(stopped,m.degrees,0f)
    }
    @Test fun kickAndCoast() {
        val m=DiscMotion(350f)
        repeat(60) { m.step(1f/60,true,0f) }
        repeat(4) { m.step(1f/60,true,1f) }
        assertTrue(m.degrees in 0f..360f && m.speed>35f)
        repeat(60) { m.step(1f/60,true,0f) }
        assertEquals(22f,m.speed,0.1f)
        val angle=m.degrees
        m.stop()
        assertEquals(angle,m.degrees,0f)
    }
    @Test fun frameRates() {
        fun run(fps:Int):Float {
            val m=DiscMotion()
            repeat(fps*4) { m.step(1f/fps,true,if(it%(fps/2)<fps/10) 1f else 0f) }
            return m.degrees
        }
        assertEquals(run(60),run(120),3f)
        assertEquals(run(90),run(120),3f)
    }
    @Test fun noDoubleInset() {
        assertEquals(80,BarGeometry.bottom(0,2000,2000,80))
        assertEquals(0,BarGeometry.bottom(50,1870,2000,80))
        assertEquals(40,BarGeometry.bottom(50,1910,2000,80))
        assertEquals(0,BarGeometry.bottom(50,1150,2000,80))
    }
    @Test fun distinguishGestures() {
        assertEquals(0,BarGeometry.gesture(120f,0f,640,52f))
        assertEquals(1,BarGeometry.gesture(10f,-110f,120,52f))
        assertEquals(2,BarGeometry.gesture(120f,8f,180,52f))
        assertEquals(3,BarGeometry.gesture(-120f,4f,180,52f))
        assertEquals(0,BarGeometry.gesture(12f,4f,180,52f))
    }
    @Test fun tolerateLateFrame() {
        val m=DiscMotion()
        m.step(1f,true,Float.NaN)
        assertTrue(m.speed in 0f..22f)
        assertTrue(m.degrees in 0f..2f)
    }
}
