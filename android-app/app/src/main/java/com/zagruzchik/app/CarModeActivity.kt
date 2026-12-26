package com.zagruzchik.app

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.res.ResourcesCompat
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import com.google.common.util.concurrent.ListenableFuture
import kotlin.math.abs

/**
 * Режим «За рулём» (Driving Mode):
 * контрастный чёрный экран, гигантские кнопки, жесты свайпа по всему экрану (влево/вправо — трек, двойной тап — ♥),
 * экран не гаснет во время поездки.
 */
class CarModeActivity : AppCompatActivity() {

    private var future: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null

    private lateinit var titleView: TextView
    private lateinit var artistView: TextView
    private lateinit var playBtn: ImageButton
    private lateinit var likeBtn: ImageButton
    private lateinit var hintView: TextView

    private val listener = object : Player.Listener {
        override fun onMediaMetadataChanged(m: MediaMetadata) = render()
        override fun onIsPlayingChanged(isPlaying: Boolean) = render()
        override fun onPlaybackStateChanged(state: Int) = render()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            setPadding(dp(24), dp(16), dp(24), dp(28))
        }
        AuraDesign.applySystemBarsPadding(root, applyTop = true, applyBottom = true)

        // Верхняя полоса: метка «За рулём» + кнопка «Выйти»
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(TextView(this).apply {
            text = "РЕЖИМ ЗА РУЛЁМ"
            textSize = 12f
            letterSpacing = 0.16f
            setTextColor(0xFFB896FF.toInt())
            typeface = ResourcesCompat.getFont(this@CarModeActivity, R.font.onest_semibold)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(TextView(this).apply {
            text = "Выйти"
            textSize = 15f
            setTextColor(Color.WHITE)
            typeface = ResourcesCompat.getFont(this@CarModeActivity, R.font.onest_semibold)
            gravity = Gravity.CENTER
            minHeight = dp(48)
            isClickable = true
            isFocusable = true
            setPadding(dp(20), dp(10), dp(20), dp(10))
            background = AuraDesign.rippleCard(this@CarModeActivity, AuraDesign.RADIUS_PILL, 0x28FFFFFF, 0x40FFFFFF)
            setOnClickListener { finish() }
        })
        root.addView(top)

        // Центральный блок трека (клики/свайпы по всей области)
        val infoBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(24), dp(8), dp(24))
        }
        titleView = TextView(this).apply {
            text = "Нет активного трека"
            textSize = 30f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            typeface = ResourcesCompat.getFont(this@CarModeActivity, R.font.onest_bold)
        }
        artistView = TextView(this).apply {
            text = "SoundAura"
            textSize = 19f
            setTextColor(AuraDesign.TEXT_SECONDARY)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(10), 0, 0)
            typeface = ResourcesCompat.getFont(this@CarModeActivity, R.font.onest_medium)
        }
        hintView = TextView(this).apply {
            text = "Свайп влево/вправо — трек  ·  Двойной тап — ♥"
            textSize = 13f
            setTextColor(AuraDesign.TEXT_SECONDARY)
            gravity = Gravity.CENTER
            setPadding(0, dp(22), 0, 0)
        }
        infoBox.addView(titleView)
        infoBox.addView(artistView)
        infoBox.addView(hintView)
        root.addView(infoBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // Гигантские кнопки управления
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, dp(20))
        }
        fun bigBtn(iconRes: Int, sizeDp: Int, whiteBg: Boolean, desc: String, onClick: () -> Unit): ImageButton =
            ImageButton(this).apply {
                setImageResource(iconRes)
                contentDescription = desc
                scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                val p = dp(sizeDp / 4)
                setPadding(p, p, p, p)
                setColorFilter(if (whiteBg) Color.BLACK else Color.WHITE)
                background = AuraDesign.rippleCard(
                    ctx = this@CarModeActivity,
                    radiusDp = AuraDesign.RADIUS_PILL,
                    fill = if (whiteBg) Color.WHITE else 0x26FFFFFF,
                    stroke = if (whiteBg) Color.TRANSPARENT else 0x38FFFFFF,
                )
                setOnClickListener { onClick() }
            }

        val prevBtn = bigBtn(R.drawable.ic_skip_previous, 76, false, "Предыдущий") { Playback.previous(this) }
        playBtn = bigBtn(R.drawable.ic_play_arrow, 98, true, "Играть / Пауза") {
            controller?.let { if (it.isPlaying) it.pause() else it.play() }
        }
        val nextBtn = bigBtn(R.drawable.ic_skip_next, 76, false, "Следующий") { Playback.next(this) }

        controls.addView(prevBtn, LinearLayout.LayoutParams(dp(76), dp(76)))
        controls.addView(playBtn, LinearLayout.LayoutParams(dp(98), dp(98)).apply {
            marginStart = dp(26); marginEnd = dp(26)
        })
        controls.addView(nextBtn, LinearLayout.LayoutParams(dp(76), dp(76)))
        root.addView(controls)

        // Нижняя гигантская кнопка ♥ (Любимое)
        likeBtn = bigBtn(R.drawable.ic_favorite_border, 64, false, "Нравится") { toggleLike() }
        root.addView(likeBtn, LinearLayout.LayoutParams(dp(64), dp(64)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
        })

        // Жесты свайпа и двойного тапа на центральной области
        val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onDoubleTap(e: MotionEvent): Boolean {
                toggleLike()
                return true
            }
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                val dx = e2.x - (e1?.x ?: e2.x)
                val dy = e2.y - (e1?.y ?: e2.y)
                if (abs(dx) > dp(60) && abs(dx) > abs(dy)) {
                    if (dx < 0) Playback.next(this@CarModeActivity) else Playback.previous(this@CarModeActivity)
                    return true
                }
                return false
            }
        })
        infoBox.setOnTouchListener { _, ev -> detector.onTouchEvent(ev) }

        setContentView(root)
    }

    override fun onStart() {
        super.onStart()
        Playback.controller(this) { c ->
            if (isFinishing || isDestroyed) return@controller
            controller?.removeListener(listener)
            controller = c
            c.addListener(listener)
            render()
        }
    }

    override fun onStop() {
        controller?.removeListener(listener)
        controller = null
        super.onStop()
    }

    private fun toggleLike() {
        val t = Playback.currentItem()?.track ?: return
        val added = Library.toggle(t)
        auraSnack(if (added) "В любимом ♥" else "Убрано из любимого")
        render()
    }

    private fun render() {
        val c = controller
        val m = c?.mediaMetadata
        val t = Playback.currentItem()?.track
        titleView.text = m?.title?.toString()?.takeIf { it.isNotBlank() } ?: t?.title ?: "Нет активного трека"
        artistView.text = m?.artist?.toString()?.takeIf { it.isNotBlank() } ?: t?.artist ?: "SoundAura"
        playBtn.setImageResource(if (c?.isPlaying == true) R.drawable.ic_pause else R.drawable.ic_play_arrow)
        val liked = t != null && Library.isSaved(t)
        likeBtn.setImageResource(if (liked) R.drawable.ic_favorite else R.drawable.ic_favorite_border)
        likeBtn.setColorFilter(if (liked) 0xFFFF4D8D.toInt() else Color.WHITE)
    }
}
