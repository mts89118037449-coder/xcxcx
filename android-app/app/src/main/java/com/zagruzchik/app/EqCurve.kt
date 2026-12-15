package com.zagruzchik.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.View
import kotlin.math.*

internal object EqResponse {
    fun db(coeffs:List<FloatArray>, hz:Double, rate:Double=48000.0):Double {
        val w = 2*PI*hz/rate
        val c = cos(w); val s = sin(w); val c2 = cos(2*w); val s2 = sin(2*w)
        fun power(x:Double,y:Double,z:Double):Double {
            val re = x+y*c+z*c2
            val im = y*s+z*s2
            return (re*re+im*im).coerceAtLeast(1e-24)
        }
        return coeffs.sumOf { b ->
            10*log10(power(b[0].toDouble(),b[1].toDouble(),b[2].toDouble()) /
                power(1.0,b[3].toDouble(),b[4].toDouble()))
        }
    }
}

internal class EqCurve(ctx:Context, val change:(List<Parametric.Band>)->Unit):View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private var bands = emptyList<Parametric.Band>()
    private var active = -1
    private val d = resources.displayMetrics.density
    private val pad = 12*d
    init { contentDescription="Частотная характеристика. Частоту, усиление и добротность можно ввести под графиком." }
    fun update(next:List<Parametric.Band>) {
        bands=next
        rebuild()
    }
    private fun x(hz:Double) = pad + (width-2*pad)*(log10(hz/20)/3).toFloat()
    private fun y(db:Double) = pad + (height-2*pad)*(0.5f-db.toFloat()/24)
    override fun onSizeChanged(w:Int,h:Int,oldw:Int,oldh:Int) = rebuild()
    private fun rebuild() {
        val coeffs=bands.map { DspEqProcessor.computePeakingCoeffs(it.hz,48000.0,it.db,it.q) }
        path.reset()
        for (i in 0..160) {
            val hz=20*10.0.pow(3.0*i/160)
            val v=y(EqResponse.db(coeffs,hz))
            if(i==0) path.moveTo(x(hz),v) else path.lineTo(x(hz),v)
        }
        invalidate()
    }
    override fun onDraw(canvas:Canvas) {
        paint.style=Paint.Style.STROKE
        paint.strokeWidth=d
        paint.color=0x558888AA
        for (i in -12..12 step 6) canvas.drawLine(pad,y(i.toDouble()),width-pad,y(i.toDouble()),paint)
        for (i in 0..3) {
            val px=x(20*10.0.pow(i))
            canvas.drawLine(px,pad,px,height-pad,paint)
        }
        paint.color=0xFFAA86FF.toInt()
        paint.strokeWidth=2*d
        canvas.drawPath(path,paint)
        paint.style=Paint.Style.FILL
        bands.forEachIndexed { i,b ->
            paint.color=if(i==active) 0xFFFF589D.toInt() else 0xFF51C9CE.toInt()
            canvas.drawCircle(x(b.hz),y(b.db),6*d,paint)
        }
    }
    override fun performClick():Boolean { super.performClick(); return true }
    override fun onTouchEvent(event:MotionEvent):Boolean {
        when(event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                active=bands.indices.minByOrNull { hypot(x(bands[it].hz)-event.x,y(bands[it].db)-event.y) } ?: return false
                val b=bands[active]
                if(hypot(x(b.hz)-event.x,y(b.db)-event.y)>28*d) { active=-1; return false }
                parent.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> if(active in bands.indices) {
                val hz=20*10.0.pow(3.0*((event.x-pad)/(width-2*pad)).coerceIn(0f,1f))
                val db=12.0-24.0*((event.y-pad)/(height-2*pad)).coerceIn(0f,1f)
                change(bands.toMutableList().apply { set(active,get(active).copy(hz=round(hz),db=round(db*10)/10)) })
            }
            MotionEvent.ACTION_UP,MotionEvent.ACTION_CANCEL -> {
                active=-1
                invalidate()
                if(event.actionMasked==MotionEvent.ACTION_UP) performClick()
            }
        }
        return true
    }
}
