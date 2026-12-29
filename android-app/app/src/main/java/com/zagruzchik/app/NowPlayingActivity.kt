package com.zagruzchik.app

import android.content.Intent
import android.graphics.Color
import android.graphics.Outline
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat

/**
 * Тонкая прозрачная обёртка над [PlayerStageController] для внешних входов
 * (уведомление, виджет, вторичные экраны). Внутри главного окна плеер работает
 * напрямую в [MainActivity] через общую 2D-камеру без перезагрузок и второго шейдера.
 * Делегирует карусель `CoverCarouselView` и кнопку очереди `npQueue` сцене [PlayerStageController].
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class NowPlayingActivity : AppCompatActivity() {

    private var stage: PlayerStageController? = null
    private var collapsing = false
    private var collapseCornerPx = 0f

    private val isTv by lazy {
        resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_TYPE_MASK ==
            android.content.res.Configuration.UI_MODE_TYPE_TELEVISION
    }

    override fun finish() {
        if (collapsing) return
        val cv = stage?.coverView()
        if (!isFinishing && !isDestroyed &&
            ((cv != null && CoverMotion.fly(this, cv, true) { closePlayer() }) ||
                CoverMotion.fadeOut(this) { closePlayer() })
        ) {
            collapsing = true
            return
        }
        closePlayer()
    }

    private fun closePlayer() {
        super.finish()
        if (Build.VERSION.SDK_INT >= 34) {
            runCatching { overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0) }
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        PlaybackReport.mark(PlaybackReport.Stage.OPEN_PLAYER)
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 34) {
            runCatching { overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0) }
        } else {
            @Suppress("DEPRECATION")
            runCatching { overridePendingTransition(0, 0) }
        }

        val host = FrameLayout(this)
        setContentView(host)

        val rootCard = findViewById<View>(android.R.id.content)
        rootCard.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) {
                o.setRoundRect(0, 0, v.width, v.height, collapseCornerPx)
            }
        }

        stage = PlayerStageController(
            activity = this,
            host = host,
            sharedAurora = null,
            isTv = isTv,
            applyTopInset = true,
            onRequestCollapse = { finish() },
            onCollapseDrag = { f ->
                rootCard.clipToOutline = f > 0.01f
                collapseCornerPx = f * dp(28)
                rootCard.invalidateOutline()
                rootCard.translationY = f * dp(260)
                val scale = 1f - f * 0.08f
                rootCard.scaleX = scale; rootCard.scaleY = scale
                rootCard.alpha = 1f - f * 0.32f
            },
            onCollapseRelease = { collapse ->
                if (collapse) finish() else rootCard.animate()
                    .translationY(0f).scaleX(1f).scaleY(1f).alpha(1f)
                    .setDuration(Ui.NORMAL).setInterpolator(Ui.curve())
                    .withEndAction {
                        collapseCornerPx = 0f
                        rootCard.clipToOutline = false
                        rootCard.invalidateOutline()
                    }.start()
            },
            onSwitchToJobs = {
                startActivity(
                    Intent(this, MainActivity::class.java)
                        .putExtra(MainActivity.EXTRA_SHOW_JOBS, true)
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                )
            },
        ).also { s ->
            s.attach()
            if (savedInstanceState == null && !isTv) {
                s.coverView()?.let { CoverMotion.enter(this, it) }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        stage?.onStart()
    }

    override fun onStop() {
        stage?.onStop()
        super.onStop()
    }

    override fun onDestroy() {
        stage?.onDestroy()
        stage = null
        super.onDestroy()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        stage?.onTouchEventForAurora(ev)
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (stage?.onKeyEvent(event) == true) return true
        return super.dispatchKeyEvent(event)
    }
}
