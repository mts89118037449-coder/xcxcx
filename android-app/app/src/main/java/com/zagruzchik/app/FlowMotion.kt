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

    fun step(seconds:Float, playing:Boolean, beat:Float, base:Float=22f) {
        val dt = seconds.coerceIn(0f,0.064f)
        val power = if (playing && beat.isFinite()) beat.coerceIn(0f,1f) else 0f
        pulse += (power-pulse)*(1f-exp(-dt*(if(power>pulse) 38f else 8f)))
        val target = if(playing) base + 48f*pulse else 0f
        val old = speed
        speed += (target-speed)*(1f-exp(-dt*(if(playing && speed>17f) 15f else 6f)))
        if(!playing && speed<0.25f) speed=0f
        degrees=(degrees+dt*(old+speed)*0.5f)%360f
    }
    fun stop() { speed=0f; pulse=0f }
}

internal object BarGeometry {
    // Insets can be dispatched while Bar is still being constructed. Keep the
    // two coordinates local so early and nested callbacks always have storage.
    inline fun windowBottom(height: Int, rootHeight: Int, inset: Int, locate: (IntArray) -> Unit): Int {
        if (height <= 0 || rootHeight <= 0 || inset <= 0) return 0
        val xy = IntArray(2)
        locate(xy)
        return bottom(xy[1], height, rootHeight, inset)
    }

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

/** Trust a pulse train only after three consistent intervals. Reset on a new audio timeline. */
internal class DiscTempo {
    private var timeline = -1L
    private var last = 0L
    private var period = 0L
    private var consistent = 0
    fun speed(epoch:Long,beatUs:Long,ageMs:Long):Float {
        if (timeline!=epoch || beatUs<last) {
            timeline=epoch
            last=0
            period=0
            consistent=0
        }
        if(beatUs>last) {
            val delta=beatUs-last
            if(last>0 && delta in 300000L..1000000L) {
                if(kotlin.math.abs(delta-period)<=period/7) {
                    consistent=(consistent+1).coerceAtMost(3)
                    period=(period*3+delta)/4
                } else {
                    period=delta
                    consistent=1
                }
            } else consistent=0
            last=beatUs
        }
        if(consistent<3 || ageMs !in 0..period*2/1000) return 22f
        return (360_000_000f/(32*period)).coerceIn(14f,36f)
    }
}
