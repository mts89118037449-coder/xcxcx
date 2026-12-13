package com.zagruzchik.app

import kotlin.math.exp

/** Time based envelope, shared by both faces. Audio amplitude is already aligned to presentation time. */
internal class DiscMotion(initial:Float = 0f) {
    var degrees = initial
        private set
    var speed = 0f
        private set
    var pulse = 0f
        private set

    fun step(seconds:Float, playing:Boolean, beat:Float) {
        val dt = seconds.coerceIn(0f,0.064f)
        val power = if (playing && beat.isFinite()) beat.coerceIn(0f,1f) else 0f
        pulse += (power-pulse)*(1f-exp(-dt*(if(power>pulse) 38f else 8f)))
        val target = if(playing) 22f + 48f*pulse else 0f
        val old = speed
        speed += (target-speed)*(1f-exp(-dt*(if(playing && speed>17f) 15f else 6f)))
        if(!playing && speed<0.25f) speed=0f
        degrees=(degrees+dt*(old+speed)*0.5f)%360f
    }
    fun stop() { speed=0f; pulse=0f }
}

internal object BarGeometry {
    fun bottom(contentY:Int, contentHeight:Int, windowHeight:Int, inset:Int):Int {
        if (windowHeight<=0 || contentHeight<=0) return 0
        val consumed=(windowHeight-contentY-contentHeight).coerceAtLeast(0)
        return (inset-consumed).coerceIn(0,inset.coerceAtLeast(0))
    }
    fun gesture(dx:Float,dy:Float,ms:Long,threshold:Float):Int = when {
        -dy>=threshold && -dy>kotlin.math.abs(dx) -> 1
        ms in 1..300 && kotlin.math.abs(dx)>=threshold && kotlin.math.abs(dx)>kotlin.math.abs(dy)*1.5f ->
            if(dx>0) 2 else 3
        else -> 0
    }
}
