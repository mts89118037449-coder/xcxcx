package com.zagruzchik.app

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.core.view.doOnPreDraw

/** Move a temporary image in decor coordinates, leaving navigation and content bounds intact. */
internal object CoverMotion {
    fun origin(v:View):IntArray {
        val xy=IntArray(2)
        v.getLocationOnScreen(xy)
        return intArrayOf(xy[0]+v.width/2,xy[1]+v.height/2,v.width)
    }

    fun enter(a:Activity,v:ImageView) {
        if(!a.intent.hasExtra("discOrigin")) return
        v.doOnPreDraw { if(!a.isFinishing && !a.isDestroyed) fly(a,v,false) {} }
    }

    fun fly(a:Activity,v:ImageView,reverse:Boolean,end:()->Unit):Boolean {
        val from=a.intent.getIntArrayExtra("discOrigin")?.takeIf { it.size==3 && it[2]>0 } ?: return false
        if (android.os.Build.VERSION.SDK_INT >= 26 && !android.animation.ValueAnimator.areAnimatorsEnabled()) return false
        if(!v.isAttachedToWindow || !v.isShown || v.width<=0 || v.height<=0 || v.drawable==null || v.alpha<0.1f) return false
        val root=a.window.decorView as? ViewGroup ?: return false
        val pos=IntArray(2)
        val frame=IntArray(2)
        root.getLocationOnScreen(pos)
        val host=v.parent as? View ?: return false
        host.getLocationOnScreen(frame)
        frame[0]+=v.left-host.scrollX
        frame[1]+=v.top-host.scrollY
        val image=v.drawable.constantState?.newDrawable(a.resources)?.mutate() ?: return false
        val ghost=ImageView(a).apply {
            scaleType=v.scaleType
            setImageDrawable(image)
            rotation=v.rotation
            clipToOutline = v.clipToOutline
            outlineProvider = v.outlineProvider
            layout(frame[0]-pos[0],frame[1]-pos[1],frame[0]-pos[0]+v.width,frame[1]-pos[1]+v.height)
        }
        val dx=from[0]-frame[0]-v.width/2f
        val dy=from[1]-frame[1]-v.height/2f
        val scale=(from[2].toFloat()/v.width).coerceIn(0.08f,1f)
        if(!reverse) {
            ghost.translationX=dx; ghost.translationY=dy
            ghost.scaleX=scale; ghost.scaleY=scale
        }
        root.overlay.add(ghost)
        v.visibility=View.INVISIBLE
        var finished = false
        fun finishFlight() {
            if (finished) return
            finished = true
            root.overlay.remove(ghost)
            v.visibility = View.VISIBLE
            if (!a.isDestroyed) end()
        }
        ghost.animate().translationX(if(reverse) dx else 0f).translationY(if(reverse) dy else 0f)
            .scaleX(if(reverse) scale else 1f).scaleY(if(reverse) scale else 1f)
            .setDuration(if(reverse) 185L else 240L)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .setListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) = finishFlight()
                override fun onAnimationCancel(animation: android.animation.Animator) = finishFlight()
            }).start()
        return true
    }
}
