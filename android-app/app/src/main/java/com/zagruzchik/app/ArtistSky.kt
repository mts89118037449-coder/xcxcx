package com.zagruzchik.app

import android.app.Activity
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.TextView
import kotlin.math.*

/** An edge joins artists sharing at least one tag in this week's local history. */
internal class ArtistSky(private val host:Activity, week:List<Track>):FrameLayout(host) {
    private val groups = week.filter { it.artist.isNotBlank() }.groupBy { Library.mainArtist(it.artist) }
        .entries.sortedByDescending { it.value.size }.take(7)
    private val tags = groups.map { entry -> entry.value.flatMap(Tags::of).filterNot {
        it in setOf("иностранный","русский","русская","explicit")
    }.toSet() }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth=host.dp(1).toFloat() }
    init {
        setWillNotDraw(false)
        groups.forEachIndexed { index, group ->
            val node=TextView(host).apply {
                text=group.key
                contentDescription=group.key+", песен за неделю "+group.value.size
                textSize=if(index==0) 14f else 12f
                typeface=androidx.core.content.res.ResourcesCompat.getFont(host,R.font.onest_semibold)
                setTextColor(android.graphics.Color.WHITE)
                gravity=Gravity.CENTER
                maxLines=2
                ellipsize=android.text.TextUtils.TruncateAt.END
                setPadding(host.dp(4),0,host.dp(4),0)
                background=GradientDrawable().apply {
                    cornerRadius=host.dp(Ui.RADIUS_L).toFloat()
                    setColor(if(index==0) 0xFF5E368B.toInt() else 0xFF211A33.toInt())
                    setStroke(host.dp(1),if(index==0) 0xFFECADFF.toInt() else 0xFF755B98.toInt())
                }
                setOnClickListener {
                    showChoiceSheet(host,group.key,group.value.map { it.title to it.artist }) { selected ->
                        Playback.playQueue(host,group.value.map { Playback.QItem(it,Library.localFor(it),it.url) },selected)
                    }
                }
            }
            addView(node,LayoutParams(1,host.dp(56)))
        }
    }
    override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int) {
        val w=MeasureSpec.getSize(widthMeasureSpec)
        for (i in groups.indices) getChildAt(i).layoutParams.width=(w*.31f).toInt()
        super.onMeasure(widthMeasureSpec,heightMeasureSpec)
    }
    override fun onLayout(changed:Boolean,l:Int,t:Int,r:Int,b:Int) {
        groups.indices.forEach { i ->
            val v=getChildAt(i)
            val angle=(i-1)*2*PI/maxOf(1,groups.size-1)-PI/2
            val x=width*(.5+if(i==0) 0.0 else .34*cos(angle))
            val y=height*(.5+if(i==0) 0.0 else .37*sin(angle))
            val left=(x-v.measuredWidth/2).toInt()
            val top=(y-v.measuredHeight/2).toInt()
            v.layout(left,top,left+v.measuredWidth,top+v.measuredHeight)
        }
    }
    override fun onDraw(canvas:Canvas) {
        for(i in groups.indices) for(j in 0 until i) {
            val shared=tags[i].count { it in tags[j] }
            if(shared==0) continue
            line.color=android.graphics.Color.argb(minOf(210,50+40*shared),195,156,255)
            val a=getChildAt(i); val b=getChildAt(j)
            canvas.drawLine(a.x+a.width/2,a.y+a.height/2,b.x+b.width/2,b.y+b.height/2,line)
        }
    }
}
