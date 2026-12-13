package com.zagruzchik.app

import android.app.Activity
import android.media.MediaPlayer
import android.net.Uri
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** Audition only an existing preview or a local file, without replacing the queue. */
internal object TrackSample {
    fun show(a:Activity,t:Track,uri:Uri) {
        val dialog=MaterialAlertDialogBuilder(a).setTitle(t.title).setMessage("Готовлю фрагмент…")
            .setNegativeButton("Закрыть",null).create()
        val mp=MediaPlayer()
        val handler=android.os.Handler(android.os.Looper.getMainLooper())
        var resume:(()->Unit)?=null
        var closed=false
        val observer=object:androidx.lifecycle.DefaultLifecycleObserver {
            override fun onPause(owner:androidx.lifecycle.LifecycleOwner) { dialog.dismiss() }
        }
        val life=(a as? androidx.lifecycle.LifecycleOwner)?.lifecycle
        fun failed() {
            if(!closed) { dialog.dismiss(); a.auraSnack("Фрагмент недоступен") }
        }
        dialog.setOnDismissListener {
            closed=true
            life?.removeObserver(observer)
            handler.removeCallbacksAndMessages(null)
            mp.release()
            if(!a.isDestroyed && !a.isFinishing && life?.currentState==androidx.lifecycle.Lifecycle.State.RESUMED) resume?.invoke()
        }
        dialog.show()
        life?.addObserver(observer)
        handler.postDelayed({ if(dialog.isShowing) dialog.dismiss() },15000)
        mp.setOnErrorListener { _,_,_ -> failed(); true }
        mp.setOnCompletionListener { dialog.dismiss() }
        mp.setOnPreparedListener {
            if(!dialog.isShowing || closed) return@setOnPreparedListener
            Playback.controller(a) { c ->
                if(!dialog.isShowing || closed || a.isFinishing || a.isDestroyed) return@controller
                val item=c.currentMediaItem
                if(c.isPlaying) {
                    c.pause()
                    resume={ if(c.currentMediaItem==item && !c.playWhenReady) c.play() }
                }
                dialog.setMessage(t.artist+" · 12 секунд")
                handler.removeCallbacksAndMessages(null)
                handler.postDelayed({ dialog.dismiss() },12000)
                runCatching { mp.start() }.onFailure { failed() }
            }
        }
        runCatching {
            mp.setDataSource(a,uri)
            mp.prepareAsync()
        }.onFailure { failed() }
    }
}
