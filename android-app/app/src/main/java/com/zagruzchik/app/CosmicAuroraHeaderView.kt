package com.zagruzchik.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Picture
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.util.AttributeSet
import android.view.Choreographer
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.annotation.RequiresApi
import androidx.core.graphics.ColorUtils
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.sin

/**
 * Космическая неоновая аврора для верхней части экранов и полноэкранного плеера SoundAura 30.0:
 * - На API 33+ работает на GPU через [RuntimeShader] (AGSL Domain-Warping Smoke +
 *   SoundAura Ribbons) с плавной 60–120fps анимацией по [Choreographer], быстрой атакой (`28f`)
 *   и мягким спадом (`6.5f`) аудиореактивности из [BeatSink] (`bandsNow`, `beatNow`, `notesAfter`),
 *   переключением вкладок/треков (камера + морфинг палитры с 72% влиянием обложки активного трека
 *   на всех 5 вкладках), вертикальным скроллом (параллакс глубины) и касаниями/свайпами без
 *   сингулярностей (жидкий шлейф дыма по вектору `u_drag`), а также полной бесшовной передачей
 *   состояния потока (`sharedElapsedSec`, `sharedCamX/Y`, `sharedCol*`, `sharedBass/Mid/High`,
 *   `sharedCoverColors`) между всеми экранами.
 * - На API 24–32 (и при любой ошибке компиляции шейдера) плавно откатывается на
 *   Canvas-аврору с неоновыми шёлковыми лентами, звёздными искрами и тем же интерактивом.
 * - Автоматически останавливается при скрытии/отсоединении, а в режиме [BatteryEcoMode]
 *   плавно снижает частоту кадров (~30fps) вместо заморозки.
 */
class CosmicAuroraHeaderView @JvmOverloads constructor(
    ctx: Context,
    attrs: AttributeSet? = null
) : View(ctx, attrs) {

    private data class Star(
        val xFrac: Float,
        val yFrac: Float,
        val radiusDp: Float,
        val phase: Float,
        val speed: Float,
        val driftX: Float,
        val driftY: Float,
        val color: Int
    )

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private class AuroraShaderRenderer {
        private val shader: RuntimeShader? = runCatching {
            RuntimeShader(AGSL_AURORA_SHADER).apply {
                setFloatUniform("u_col1", 0.616f, 0.306f, 0.867f) // #9D4EDD
                setFloatUniform("u_col2", 0.878f, 0.067f, 0.373f) // #E0115F
                setFloatUniform("u_col3", 0.000f, 0.961f, 0.831f) // #00F5D4
                setFloatUniform("u_cam", 0f, 0f)
                setFloatUniform("u_touch", 0.5f, 0.5f)
                setFloatUniform("u_touch_force", 0f)
                setFloatUniform("u_drag", 0f, 0f)
                setFloatUniform("u_player_mode", 0f)
                setFloatUniform("u_note", 0f)
            }
        }.getOrNull()

        var failed: Boolean = (shader == null)
            private set

        fun prepare(
            w: Float,
            h: Float,
            timeSec: Float,
            bass: Float,
            mid: Float,
            high: Float,
            camX: Float,
            camY: Float,
            touchX: Float,
            touchY: Float,
            touchForce: Float,
            dragX: Float,
            dragY: Float,
            playerMode: Boolean,
            note: Float,
            col1R: Float,
            col1G: Float,
            col1B: Float,
            col2R: Float,
            col2G: Float,
            col2B: Float,
            col3R: Float,
            col3G: Float,
            col3B: Float
        ): Shader? {
            val s = shader ?: return null
            if (failed) return null
            return runCatching {
                s.setFloatUniform("u_res", w, h)
                s.setFloatUniform("u_time", timeSec)
                s.setFloatUniform("u_bass", bass)
                s.setFloatUniform("u_mid", mid)
                s.setFloatUniform("u_high", high)
                s.setFloatUniform("u_cam", camX, camY)
                s.setFloatUniform("u_touch", touchX, touchY)
                s.setFloatUniform("u_touch_force", touchForce)
                s.setFloatUniform("u_drag", dragX, dragY)
                s.setFloatUniform("u_player_mode", if (playerMode) 1f else 0f)
                s.setFloatUniform("u_note", note)
                s.setFloatUniform("u_col1", col1R, col1G, col1B)
                s.setFloatUniform("u_col2", col2R, col2G, col2B)
                s.setFloatUniform("u_col3", col3R, col3G, col3B)
                s
            }.onFailure {
                failed = true
            }.getOrNull()
        }
    }

    /**
     * Полноэкранный режим плеера:
     * - `false` (по умолчанию): верхняя шапка с защитой читаемости сверху и слева.
     * - `true`: полноэкранная насыщенная аврора за обложкой с плавным затуханием нижних 34% в `#08070E`.
     */
    var playerMode: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                if (width > 0 && height > 0) {
                    rebuildBottomFadeShader(height.toFloat())
                }
                invalidate()
            }
        }

    private val density = resources.displayMetrics.density.coerceAtLeast(1f)
    private val shaderPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var shaderRenderer: AuroraShaderRenderer? = null

    // Canvas fallback paints & shaders (API 24–32 or shader failure)
    private val ribbonPath = Path()
    private val glowPoolPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ribbonOuterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val ribbonMidPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val ribbonCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val starPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val starHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val bottomFadePaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private var poolVioletShader: Shader? = null
    private var poolMagentaShader: Shader? = null
    private var poolCyanShader: Shader? = null
    private var ribbonShader1: Shader? = null
    private var ribbonShader2: Shader? = null
    private var ribbonShader3: Shader? = null
    private var bottomFadeShader: Shader? = null

    // Animation & audio-reactive state (seeded from shared AuroraFlowState)
    private var elapsedSec = sharedElapsedSec
    private var phase = (sharedElapsedSec * 0.55f) % (200f * PI.toFloat())
    private var smoothBass = sharedBass
    private var smoothMid = sharedMid
    private var smoothHigh = sharedHigh
    private var smoothNote = 0f
    private var beatTimeline = 0L
    private var lastNoteUs = Long.MIN_VALUE
    private var playbackIntensityTarget = 1f
    private var smoothPlaybackIntensity = 1f
    private var running = false
    private var lastFrameNanos = 0L
    private var motionScale = 1f
    private var cachedEco = false
    private var ecoCheckedAt = 0L
    private var slowFrames = 0
    private var reducedUntil = 0L
    private var lastDrawNanos = 0L

    // Interactive camera, scroll parallax & singularity-free liquid drag wake state
    private var currentTab = 0
    private var appliedCoverVersion = -1
    private var activePalette: IntArray = TAB_PALETTES[0]
    private var targetCamX = sharedCamX
    private var targetCamY = sharedCamY
    private var smoothCamX = sharedCamX
    private var smoothCamY = sharedCamY
    private var dragVelX = 0f
    private var dragVelY = 0f
    private var smoothDragX = 0f
    private var smoothDragY = 0f
    private var camDragOffsetX = 0f

    private var targetTouchX = 0.5f
    private var targetTouchY = 0.5f
    private var smoothTouchX = 0.5f
    private var smoothTouchY = 0.5f
    private var targetTouchForce = 0f
    private var smoothTouchForce = 0f
    private var touchActive = false

    // Smoothly morphed RGB palette (u_col1, u_col2, u_col3) seeded from shared state
    private var targetCol1R = sharedCol1R
    private var targetCol1G = sharedCol1G
    private var targetCol1B = sharedCol1B
    private var targetCol2R = sharedCol2R
    private var targetCol2G = sharedCol2G
    private var targetCol2B = sharedCol2B
    private var targetCol3R = sharedCol3R
    private var targetCol3G = sharedCol3G
    private var targetCol3B = sharedCol3B

    private var smoothCol1R = sharedCol1R
    private var smoothCol1G = sharedCol1G
    private var smoothCol1B = sharedCol1B
    private var smoothCol2R = sharedCol2R
    private var smoothCol2G = sharedCol2G
    private var smoothCol2B = sharedCol2B
    private var smoothCol3R = sharedCol3R
    private var smoothCol3G = sharedCol3G
    private var smoothCol3B = sharedCol3B

    private val stars: Array<Star> = Array(22) { i ->
        val seed = (i + 1) * 7919
        fun frac(k: Int): Float {
            val v = sin(seed * 0.137 + k * 3.17).toFloat()
            return (v - floor(v.toDouble()).toFloat()).coerceIn(0f, 1f)
        }
        val palette = intArrayOf(
            Color.WHITE,
            0xFFF0ABFC.toInt(),
            0xFFC4B5FD.toInt(),
            0xFF67E8F9.toInt()
        )
        Star(
            xFrac = 0.08f + frac(1) * 0.88f,
            yFrac = 0.05f + frac(2) * 0.68f,
            radiusDp = 0.8f + frac(3) * 1.45f,
            phase = frac(4) * (2f * PI.toFloat()),
            speed = 0.7f + frac(5) * 1.1f,
            driftX = (frac(6) - 0.5f) * 10f,
            driftY = (frac(7) - 0.5f) * 8f,
            color = palette[i % palette.size]
        )
    }

    private fun applyTargetPalette(palette: IntArray) {
        activePalette = palette
        targetCol1R = colorR(palette[0])
        targetCol1G = colorG(palette[0])
        targetCol1B = colorB(palette[0])
        targetCol2R = colorR(palette[1])
        targetCol2G = colorG(palette[1])
        targetCol2B = colorB(palette[1])
        targetCol3R = colorR(palette[2])
        targetCol3G = colorG(palette[2])
        targetCol3B = colorB(palette[2])
    }

    private fun resolveTabPalette(tabIndex: Int): IntArray {
        val tabPal = TAB_PALETTES[tabIndex.coerceIn(0, 4)]
        val cover = sharedCoverColors
        return if (!playerMode && cover != null && cover.size >= 3) {
            blendPalettes(cover, tabPal, COVER_TINT_WEIGHT)
        } else {
            tabPal
        }
    }

    private fun seedSmoothFromShared() {
        elapsedSec = sharedElapsedSec
        phase = (sharedElapsedSec * 0.55f) % (200f * PI.toFloat())
        smoothCamX = sharedCamX
        smoothCamY = sharedCamY
        smoothBass = sharedBass
        smoothMid = sharedMid
        smoothHigh = sharedHigh
        smoothCol1R = sharedCol1R
        smoothCol1G = sharedCol1G
        smoothCol1B = sharedCol1B
        smoothCol2R = sharedCol2R
        smoothCol2G = sharedCol2G
        smoothCol2B = sharedCol2B
        smoothCol3R = sharedCol3R
        smoothCol3G = sharedCol3G
        smoothCol3B = sharedCol3B
    }

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            if (!isAttachedToWindow || !isShown || windowVisibility != VISIBLE) {
                stopAnim()
                invalidate()
                return
            }

            // В eco-режиме плавно снижаем частоту обновлений (~30fps), не останавливая аврору
            if (frameTimeNanos - ecoCheckedAt > 1000000000L || ecoCheckedAt == 0L) {
                ecoCheckedAt = frameTimeNanos
                motionScale = when(context.getSharedPreferences("app",0).getInt("motion12",1)) {
                    0 -> 0.56f
                    2 -> 1.45f
                    else -> 1f
                }
                cachedEco = runCatching { BatteryEcoMode.isEcoActive(context) }.getOrDefault(false)
            }
            val isEco = cachedEco
            if (frameTimeNanos > reducedUntil && lastDrawNanos != 0L) {
                slowFrames = if (frameTimeNanos - lastDrawNanos > 26000000L) slowFrames + 1 else 0
                if (slowFrames >= 5) {
                    reducedUntil = frameTimeNanos + 4000000000L
                    slowFrames = 0
                }
            }
            if ((isEco || frameTimeNanos < reducedUntil) && lastDrawNanos != 0L && (frameTimeNanos - lastDrawNanos) < ECO_FRAME_INTERVAL_NANOS) {
                runCatching { Choreographer.getInstance().postFrameCallback(this) }
                return
            }
            lastDrawNanos = frameTimeNanos

            val dt = computeDeltaSeconds(lastFrameNanos, frameTimeNanos)
            lastFrameNanos = frameTimeNanos

            // Multiple visible surfaces may render the same Choreographer frame.
            if(frameTimeNanos > sharedFrameNanos) {
                val step=computeDeltaSeconds(sharedFrameNanos,frameTimeNanos)
                val energy = ((smoothBass-IDLE_BASS).coerceAtLeast(0f) +
                    0.45f * (smoothMid-IDLE_MID).coerceAtLeast(0f) +
                    0.2f * (smoothHigh-IDLE_HIGH).coerceAtLeast(0f)).coerceAtMost(1f)
                sharedElapsedSec=(sharedElapsedSec+step*motionScale*(1f+0.42f*energy))%TIME_WRAP_SEC
                sharedFrameNanos=frameTimeNanos
            }
            elapsedSec=sharedElapsedSec
            phase=(elapsedSec*0.55f)%(200f*PI.toFloat())

            // On all 5 main tabs, blend 72% active cover colors + 28% tab palette whenever a track is active
            if (!playerMode) {
                val cover = sharedCoverColors
                if (cover != null && cover.size >= 3 && appliedCoverVersion != sharedCoverVersion) {
                    val tabPal = TAB_PALETTES[currentTab.coerceIn(0, 4)]
                    val blended = blendPalettes(cover, tabPal, COVER_TINT_WEIGHT)
                    applyTargetPalette(blended)
                    if (appliedCoverVersion != sharedCoverVersion) {
                        appliedCoverVersion = sharedCoverVersion
                        if (width > 0 && height > 0) {
                            rebuildFallbackShaders(width.toFloat(), height.toFloat(), blended)
                        }
                    }
                }
            }

            // Smooth playback intensity (1.0 when playing, gentle 0.28 ambient breathing when paused)
            smoothPlaybackIntensity += ((playbackIntensityTarget * motionScale).coerceAtMost(1.22f) - smoothPlaybackIntensity) * smoothingFactor(dt, 4.5f)

            // Sync BeatSink timeline on track switch so note timestamps never stall
            val tl = runCatching { BeatSink.timeline }.getOrDefault(0L)
            if (tl != beatTimeline) {
                beatTimeline = tl
                lastNoteUs = Long.MIN_VALUE
            }

            // Read live bands, beat pulse & transient note sparkles from BeatSink
            val bands = runCatching { BeatSink.bandsNow() }.getOrNull()
            val beatNow = runCatching { BeatSink.beatNow() }.getOrNull()
            val bandBass = if (bands != null && bands.size >= 3) bands[0].coerceIn(0f, 1f) else IDLE_BASS
            val rawBass = maxOf(bandBass, (beatNow ?: 0f) * 1.15f).coerceIn(0f, 1f)
            val rawMid = if (bands != null && bands.size >= 3)
                maxOf(bands[1], bands.getOrNull(3) ?: 0f).coerceIn(0f, 1f) else IDLE_MID
            val rawHigh = if (bands != null && bands.size >= 3) bands[2].coerceIn(0f, 1f) else IDLE_HIGH

            val targetBass = IDLE_BASS + (rawBass - IDLE_BASS) * smoothPlaybackIntensity
            val targetMid = IDLE_MID + (rawMid - IDLE_MID) * smoothPlaybackIntensity
            val targetHigh = IDLE_HIGH + (rawHigh - IDLE_HIGH) * smoothPlaybackIntensity

            // Fast-attack (28f), smooth-release (6.5f) audio physics for punchy kick & vocal response
            smoothBass = attackReleaseStep(smoothBass, targetBass, dt)
            smoothMid = attackReleaseStep(smoothMid, targetMid, dt)
            smoothHigh = attackReleaseStep(smoothHigh, targetHigh, dt)

            // Transient crystalline shimmer from BeatSink.notesAfter
            smoothNote *= exp(-dt * 6.5f)
            val notes = runCatching { BeatSink.notesAfter(lastNoteUs) }.getOrNull()
            if (!notes.isNullOrEmpty()) {
                var maxStrength = 0f
                for (n in notes) {
                    if (n.first > lastNoteUs) lastNoteUs = n.first
                    if (n.third > maxStrength) maxStrength = n.third
                }
                val noteStrength = (maxStrength * smoothPlaybackIntensity).coerceIn(0f, 1f)
                smoothNote = maxOf(smoothNote, noteStrength)
            }
            if (smoothNote < 0.001f) smoothNote = 0f

            // Smooth horizontal/vertical drag velocity for liquid smoke wake + elastic camera offset
            camDragOffsetX = (camDragOffsetX + dragVelX * dt * 2.2f).coerceIn(-0.32f, 0.32f)
            val dragDecay = exp(-dt * 6.5f)
            dragVelX *= dragDecay
            dragVelY *= dragDecay
            if (abs(dragVelX) < 0.0005f) dragVelX = 0f
            if (abs(dragVelY) < 0.0005f) dragVelY = 0f

            val dragSmoothAlpha = smoothingFactor(dt, 14f)
            smoothDragX += (dragVelX - smoothDragX) * dragSmoothAlpha
            smoothDragY += (dragVelY - smoothDragY) * dragSmoothAlpha
            if (abs(smoothDragX) < 0.0005f) smoothDragX = 0f
            if (abs(smoothDragY) < 0.0005f) smoothDragY = 0f

            if (!touchActive) {
                camDragOffsetX *= exp(-dt * 4.0f)
            }

            // Camera pan & scroll parallax smoothing (1 - exp(-dt * 5.5f))
            val camAlpha = smoothingFactor(dt, 5.5f)
            smoothCamX += ((targetCamX + camDragOffsetX) - smoothCamX) * camAlpha
            smoothCamY += (targetCamY - smoothCamY) * camAlpha

            // Touch position smoothing (1 - exp(-dt * 12f))
            val touchPosAlpha = smoothingFactor(dt, 12f)
            smoothTouchX += (targetTouchX - smoothTouchX) * touchPosAlpha
            smoothTouchY += (targetTouchY - smoothTouchY) * touchPosAlpha

            // Touch force: rises fast while active, decays gracefully with exp(-dt * 3.8f) when lifted
            if (touchActive) {
                val riseAlpha = smoothingFactor(dt, 16f)
                smoothTouchForce += (targetTouchForce - smoothTouchForce) * riseAlpha
                targetTouchForce *= exp(-dt * 1.6f)
            } else {
                val decay = exp(-dt * 3.8f)
                smoothTouchForce *= decay
                targetTouchForce *= decay
                if (smoothTouchForce < 0.001f) smoothTouchForce = 0f
                if (targetTouchForce < 0.001f) targetTouchForce = 0f
            }

            // Palette RGB morphing (1 - exp(-dt * 3.2f))
            val colAlpha = smoothingFactor(dt, 3.2f)
            smoothCol1R += (targetCol1R - smoothCol1R) * colAlpha
            smoothCol1G += (targetCol1G - smoothCol1G) * colAlpha
            smoothCol1B += (targetCol1B - smoothCol1B) * colAlpha
            smoothCol2R += (targetCol2R - smoothCol2R) * colAlpha
            smoothCol2G += (targetCol2G - smoothCol2G) * colAlpha
            smoothCol2B += (targetCol2B - smoothCol2B) * colAlpha
            smoothCol3R += (targetCol3R - smoothCol3R) * colAlpha
            smoothCol3G += (targetCol3G - smoothCol3G) * colAlpha
            smoothCol3B += (targetCol3B - smoothCol3B) * colAlpha

            // Sync full live flow, RGB & audio state to Companion so transitions have ZERO break
            sharedElapsedSec = elapsedSec
            sharedCamX = smoothCamX
            sharedCamY = smoothCamY
            sharedBass = smoothBass
            sharedMid = smoothMid
            sharedHigh = smoothHigh
            sharedCol1R = smoothCol1R
            sharedCol1G = smoothCol1G
            sharedCol1B = smoothCol1B
            sharedCol2R = smoothCol2R
            sharedCol2G = smoothCol2G
            sharedCol2B = smoothCol2B
            sharedCol3R = smoothCol3R
            sharedCol3G = smoothCol3G
            sharedCol3B = smoothCol3B

            invalidate()
            runCatching { Choreographer.getInstance().postFrameCallback(this) }
        }
    }

    init {
        isClickable = false
        isFocusable = false
        seedSmoothFromShared()
        targetCamX = sharedCamX
        targetCamY = sharedCamY
        targetCol1R = sharedCol1R
        targetCol1G = sharedCol1G
        targetCol1B = sharedCol1B
        targetCol2R = sharedCol2R
        targetCol2G = sharedCol2G
        targetCol2B = sharedCol2B
        targetCol3R = sharedCol3R
        targetCol3G = sharedCol3G
        targetCol3B = sharedCol3B
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            shaderRenderer = runCatching { AuroraShaderRenderer() }.getOrNull()
        }
    }

    /**
     * Плавно переводит камеру и неоновую палитру авроры на выбранную вкладку (0..4)
     * с лёгким импульсом для живого отклика (если играет трек — 72% цвета его обложки + 28% вкладки).
     */
    fun setTab(tabIndex: Int) {
        val clamped = tabIndex.coerceIn(0, 4)
        currentTab = clamped
        targetCamX = tabCameraX(clamped)

        val palette = resolveTabPalette(clamped)
        applyTargetPalette(palette)
        appliedCoverVersion = sharedCoverVersion

        targetTouchForce = maxOf(targetTouchForce, 0.65f)
        smoothTouchForce = maxOf(smoothTouchForce, 0.35f)

        if (width > 0 && height > 0) {
            rebuildFallbackShaders(width.toFloat(), height.toFloat(), palette)
        }
        if (!running) invalidate()
    }

    /**
     * Плавно перекрашивает аврору, сохраняя оттенки и насыщенность обложки.
     */
    fun setCoverPalette(c1: Int, c2: Int, c3: Int) {
        val palette = visibleCoverPalette(c1, c2, c3)
        applyTargetPalette(palette)

        if (width > 0 && height > 0) {
            rebuildFallbackShaders(width.toFloat(), height.toFloat(), palette)
        }
        if (!running) invalidate()
    }

    /**
     * Плавно сдвигает камеру авроры на [deltaX] с мягким энергетическим импульсом
     * (например, при переключении трека в плеере).
     */
    fun nudgeCamera(deltaX: Float) {
        targetCamX += deltaX
        targetTouchForce = maxOf(targetTouchForce, 0.45f)
        smoothTouchForce = maxOf(smoothTouchForce, 0.25f)
        if (!running) invalidate()
    }

    /**
     * Плавно масштабирует аудиореактивность авроры при воспроизведении (`true`) и паузе (`false`).
     */
    fun setPlaybackIntensity(playing: Boolean) {
        playbackIntensityTarget = if (playing) 1f else 0.28f
        if (!running) invalidate()
    }

    /**
     * Передаёт вертикальное смещение скролла в пикселях для плавного параллакса глубины и лент.
     */
    fun setScrollOffset(scrollYPx: Int) {
        targetCamY = scrollYPx / (density * 210f)
        if (!running) invalidate()
    }

    /**
     * Реакция на касания и перетягивания пальцем: создаёт гладкий жидкий шлейф дыма
     * по вектору движения пальца (`u_drag`) без сингулярностей и лёгкий импульс камеры.
     *
     * @param normX нормализованная X-координата в диапазоне `0f..1f` (слева направо)
     * @param normY нормализованная Y-координата в диапазоне `0f..1f` (сверху вниз)
     * @param force сила импульса в диапазоне `0f..1f`
     * @param active `true`, пока палец касается экрана; `false` при отпускании/отмене
     */
    fun onTouchImpulse(normX: Float, normY: Float, force: Float, active: Boolean) {
        val nx = normX.coerceIn(0f, 1f)
        val ny = (1f - normY.coerceIn(0f, 1f)).coerceIn(0f, 1f)
        val clampedForce = force.coerceIn(0f, 1f)

        if (touchActive && active) {
            val dx = nx - targetTouchX
            val dy = ny - targetTouchY
            dragVelX = (dragVelX + dx * 1.45f).coerceIn(-0.95f, 0.95f)
            dragVelY = (dragVelY + dy * 1.45f).coerceIn(-0.95f, 0.95f)
        }

        targetTouchX = nx
        targetTouchY = ny
        touchActive = active
        targetTouchForce = maxOf(targetTouchForce, clampedForce)
        if (!running) invalidate()
    }

    private fun startAnim() {
        if (running || !isAttachedToWindow || !isShown || windowVisibility != VISIBLE) return
        seedSmoothFromShared()
        running = true
        lastFrameNanos = 0L
        lastDrawNanos = 0L
        runCatching {
            val ch = Choreographer.getInstance()
            ch.removeFrameCallback(frameCallback)
            ch.postFrameCallback(frameCallback)
        }
    }

    private fun stopAnim() {
        running = false
        lastFrameNanos = 0L
        lastDrawNanos = 0L
        runCatching {
            Choreographer.getInstance().removeFrameCallback(frameCallback)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        seedSmoothFromShared()
        post { startAnim() }
    }

    override fun onDetachedFromWindow() {
        stopAnim()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE && this.visibility == VISIBLE && isAttachedToWindow) {
            post { startAnim() }
        } else {
            stopAnim()
        }
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE && this.visibility == VISIBLE && isAttachedToWindow) {
            post { startAnim() }
        } else {
            stopAnim()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        val wf = w.toFloat()
        val hf = h.toFloat()

        rebuildFallbackShaders(wf, hf, activePalette)
        rebuildBottomFadeShader(hf)

        post { startAnim() }
    }

    private fun rebuildBottomFadeShader(hf: Float) {
        val fadeStart = if (playerMode) hf * 0.66f else hf * 0.56f
        bottomFadeShader = LinearGradient(
            0f, fadeStart, 0f, hf,
            if (AmoledTheme.isEnabled(context)) intArrayOf(0, 0x99000000.toInt(), Color.BLACK)
            else intArrayOf(0x0008070E, 0xA808070E.toInt(), 0xFF08070E.toInt()),
            floatArrayOf(0f, 0.62f, 1f),
            Shader.TileMode.CLAMP
        )
        bottomFadePaint.shader = bottomFadeShader
    }

    private fun rebuildFallbackShaders(wf: Float, hf: Float, palette: IntArray) {
        val c1 = palette[0]
        val c2 = palette[1]
        val c3 = palette[2]

        poolVioletShader = RadialGradient(
            wf * 0.78f, hf * 0.14f, maxOf(wf * 0.62f, hf * 0.85f),
            intArrayOf(
                ColorUtils.setAlphaComponent(c1, 0x52),
                ColorUtils.setAlphaComponent(c1, 0x22),
                ColorUtils.setAlphaComponent(c1, 0x00)
            ),
            floatArrayOf(0f, 0.48f, 1f),
            Shader.TileMode.CLAMP
        )
        poolMagentaShader = RadialGradient(
            wf * 0.92f, hf * 0.24f, maxOf(wf * 0.50f, hf * 0.72f),
            intArrayOf(
                ColorUtils.setAlphaComponent(c2, 0x4A),
                ColorUtils.setAlphaComponent(c2, 0x1A),
                ColorUtils.setAlphaComponent(c2, 0x00)
            ),
            floatArrayOf(0f, 0.50f, 1f),
            Shader.TileMode.CLAMP
        )
        poolCyanShader = RadialGradient(
            wf * 0.48f, hf * 0.06f, maxOf(wf * 0.42f, hf * 0.62f),
            intArrayOf(
                ColorUtils.setAlphaComponent(c3, 0x36),
                ColorUtils.setAlphaComponent(c3, 0x12),
                ColorUtils.setAlphaComponent(c3, 0x00)
            ),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )

        ribbonShader1 = LinearGradient(
            wf * 0.08f, hf * 0.48f, wf * 1.05f, hf * 0.02f,
            intArrayOf(
                ColorUtils.setAlphaComponent(c3, 0x00),
                ColorUtils.setAlphaComponent(c3, 0xAA),
                ColorUtils.setAlphaComponent(c1, 0xCC),
                ColorUtils.setAlphaComponent(c2, 0xCC),
                ColorUtils.setAlphaComponent(c2, 0x00)
            ),
            floatArrayOf(0f, 0.24f, 0.55f, 0.84f, 1f),
            Shader.TileMode.CLAMP
        )
        ribbonShader2 = LinearGradient(
            wf * 0.22f, hf * 0.62f, wf * 1.08f, hf * 0.12f,
            intArrayOf(
                ColorUtils.setAlphaComponent(c1, 0x00),
                ColorUtils.setAlphaComponent(c1, 0x99),
                ColorUtils.setAlphaComponent(c2, 0xDC),
                ColorUtils.setAlphaComponent(c3, 0xBB),
                ColorUtils.setAlphaComponent(c3, 0x00)
            ),
            floatArrayOf(0f, 0.28f, 0.60f, 0.85f, 1f),
            Shader.TileMode.CLAMP
        )
        ribbonShader3 = LinearGradient(
            wf * 0.34f, hf * 0.34f, wf * 1.02f, hf * 0.04f,
            intArrayOf(
                ColorUtils.setAlphaComponent(c2, 0x00),
                ColorUtils.setAlphaComponent(c2, 0x88),
                ColorUtils.setAlphaComponent(c3, 0xB8),
                ColorUtils.setAlphaComponent(c1, 0x00)
            ),
            floatArrayOf(0f, 0.35f, 0.72f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val dimmed=FlowTools.dimUntil>android.os.SystemClock.elapsedRealtime() && SleepTimer.isActive()
        // На Samsung полноэкранный RuntimeShader может давать артефакты при композиции плеера.
        val samsungPlayer = playerMode && samsungDevice
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && canvas.isHardwareAccelerated && !samsungPlayer) {
            val renderer = shaderRenderer
            if (renderer != null && !renderer.failed) {
                val activeShader = renderer.prepare(
                    w = w,
                    h = h,
                    timeSec = elapsedSec,
                    bass = smoothBass,
                    mid = smoothMid,
                    high = smoothHigh,
                    camX = smoothCamX,
                    camY = smoothCamY,
                    touchX = smoothTouchX,
                    touchY = smoothTouchY,
                    touchForce = smoothTouchForce,
                    dragX = smoothDragX,
                    dragY = smoothDragY,
                    playerMode = playerMode,
                    note = smoothNote,
                    col1R = smoothCol1R,
                    col1G = smoothCol1G,
                    col1B = smoothCol1B,
                    col2R = smoothCol2R,
                    col2G = smoothCol2G,
                    col2B = smoothCol2B,
                    col3R = smoothCol3R,
                    col3G = smoothCol3G,
                    col3B = smoothCol3B
                )
                if (activeShader != null) {
                    shaderPaint.shader = activeShader
                    canvas.drawRect(0f, 0f, w, h, shaderPaint)
                    canvas.drawRect(0f, h * 0.55f, w, h, bottomFadePaint)
                    if (dimmed) canvas.drawColor(0x63000000)
                    return
                }
            }
        }

        // Smooth Canvas fallback for API 24–32 (or if RuntimeShader failed)
        drawCanvasFallback(canvas, w, h)
        if (dimmed) canvas.drawColor(0x63000000)
    }

    private fun drawCanvasFallback(canvas: Canvas, w: Float, h: Float) {
        val camShiftX = sin(smoothCamX.toDouble()).toFloat() * w * 0.09f - smoothDragX * w * 0.06f
        val camShiftY = -smoothCamY * h * 0.08f + smoothDragY * h * 0.05f
        val touchPulse = smoothTouchForce * 14f * density

        // 1. Soft atmospheric radial aura pools shifted smoothly by camera pan & scroll parallax
        canvas.save()
        canvas.translate(-camShiftX * 0.9f, camShiftY * 0.75f + touchPulse * 0.25f)
        glowPoolPaint.shader = poolVioletShader
        canvas.drawRect(-w * 0.25f, -h * 0.25f, w * 1.25f, h * 1.25f, glowPoolPaint)
        canvas.restore()

        canvas.save()
        canvas.translate(camShiftX * 0.7f, camShiftY * 1.05f - touchPulse * 0.2f)
        glowPoolPaint.shader = poolMagentaShader
        canvas.drawRect(-w * 0.25f, -h * 0.25f, w * 1.25f, h * 1.25f, glowPoolPaint)
        canvas.restore()

        canvas.save()
        canvas.translate(-camShiftX * 1.15f, camShiftY * 0.55f)
        glowPoolPaint.shader = poolCyanShader
        canvas.drawRect(-w * 0.25f, -h * 0.25f, w * 1.25f, h * 1.25f, glowPoolPaint)
        canvas.restore()

        val playerBoost = if (playerMode) 1.65f else 1.24f
        val audioBoost = 1f + (smoothBass * 0.58f + smoothMid * 0.42f + smoothNote * 0.54f) * playerBoost + smoothTouchForce * 0.85f
        val scrollYFrac = sin((smoothCamY * 0.75f).toDouble()).toFloat() * 0.11f

        // 2. Flowing translucent multi-layered neon silk ribbons
        drawSilkRibbon(
            canvas = canvas,
            w = w,
            h = h,
            shader = ribbonShader1,
            yStart = 0.44f + scrollYFrac,
            yCtrl1 = 0.20f + scrollYFrac * 0.8f,
            yCtrl2 = 0.52f + scrollYFrac * 1.1f,
            yEnd = 0.08f + scrollYFrac * 0.6f,
            phaseOffset = 0f + smoothCamX * 1.15f + smoothCamY * 1.35f,
            ampDp = 12f * audioBoost,
            baseWidthDp = 15f
        )
        drawSilkRibbon(
            canvas = canvas,
            w = w,
            h = h,
            shader = ribbonShader2,
            yStart = 0.58f + scrollYFrac * 1.1f,
            yCtrl1 = 0.36f + scrollYFrac,
            yCtrl2 = 0.14f + scrollYFrac * 0.7f,
            yEnd = 0.24f + scrollYFrac * 0.9f,
            phaseOffset = 1.9f + smoothCamX * 1.45f - smoothCamY * 1.10f,
            ampDp = 14f * audioBoost,
            baseWidthDp = 18f
        )
        drawSilkRibbon(
            canvas = canvas,
            w = w,
            h = h,
            shader = ribbonShader3,
            yStart = 0.30f + scrollYFrac * 0.7f,
            yCtrl1 = 0.48f + scrollYFrac * 0.9f,
            yCtrl2 = 0.08f + scrollYFrac * 0.5f,
            yEnd = 0.14f + scrollYFrac * 0.6f,
            phaseOffset = 3.6f + smoothCamX * 0.9f + smoothCamY * 1.65f,
            ampDp = 9f * audioBoost,
            baseWidthDp = 10f
        )

        // 3. Gentle drifting stardust sparkles with subtle parallax & note shimmer
        for (s in stars) {
            val t = phase * s.speed + s.phase
            val sx = w * s.xFrac + sin(t.toDouble()).toFloat() * s.driftX * density - camShiftX * 0.35f
            val sy = h * s.yFrac + cos((t * 0.85f).toDouble()).toFloat() * s.driftY * density + camShiftY * 0.45f
            val vFade = verticalFade(sy / h)
            if (vFade <= 0.01f) continue
            val twinkle = (0.35f + 0.65f * (0.5f + 0.5f * sin((t * 1.7f).toDouble()).toFloat())) *
                (1f + smoothNote * 0.60f)
            val alpha = (255f * twinkle * vFade).toInt().coerceIn(0, 255)
            val r = s.radiusDp * density

            starHaloPaint.color = ColorUtils.setAlphaComponent(s.color, (alpha * 0.28f).toInt())
            canvas.drawCircle(sx, sy, r * 3.1f, starHaloPaint)

            starPaint.color = ColorUtils.setAlphaComponent(s.color, alpha)
            canvas.drawCircle(sx, sy, r, starPaint)
        }

        // 4. Smooth dissolve into cosmic obsidian #08070E at bottom edge
        val fadeTop = if (playerMode) h * 0.65f else h * 0.55f
        canvas.drawRect(0f, fadeTop, w, h, bottomFadePaint)
    }

    private fun drawSilkRibbon(
        canvas: Canvas,
        w: Float,
        h: Float,
        shader: Shader?,
        yStart: Float,
        yCtrl1: Float,
        yCtrl2: Float,
        yEnd: Float,
        phaseOffset: Float,
        ampDp: Float,
        baseWidthDp: Float
    ) {
        if (shader == null) return
        val amp = ampDp * density * 1.26f
        val p1 = phase * 1.22f + phaseOffset
        val dy1 = sin(p1.toDouble()).toFloat() * amp
        val dy2 = cos((p1 * 0.8f + 1.1f).toDouble()).toFloat() * amp
        val dy3 = sin((p1 * 0.65f + 2.3f).toDouble()).toFloat() * amp * (0.7f + smoothHigh * 0.26f)

        ribbonPath.reset()
        ribbonPath.moveTo(w * 0.04f, h * yStart + dy1 * 0.45f)
        ribbonPath.cubicTo(
            w * 0.36f + dy2 * 0.6f, h * yCtrl1 + dy1,
            w * 0.68f - dy1 * 0.6f, h * yCtrl2 + dy2,
            w * 1.06f, h * yEnd + dy3
        )

        ribbonOuterPaint.shader = shader
        ribbonOuterPaint.strokeWidth = baseWidthDp * 2.5f * density
        ribbonOuterPaint.alpha = 46
        canvas.drawPath(ribbonPath, ribbonOuterPaint)

        ribbonMidPaint.shader = shader
        ribbonMidPaint.strokeWidth = baseWidthDp * 1.05f * density
        ribbonMidPaint.alpha = 115
        canvas.drawPath(ribbonPath, ribbonMidPaint)

        ribbonCorePaint.shader = shader
        ribbonCorePaint.strokeWidth = (baseWidthDp * 0.28f).coerceAtLeast(1.8f) * density
        ribbonCorePaint.alpha = (190 + (smoothNote * 55f).toInt()).coerceIn(0, 255)
        canvas.drawPath(ribbonPath, ribbonCorePaint)
    }

    companion object {
        /** Небольшой цикл авроры, который лаунчер проигрывает локально. */
        internal fun widgetFrames(context: Context, cover: Bitmap?, frameCount: Int): List<Bitmap> {
            val colors = cover?.let { Images.auroraPalette(it) } ?: sharedCoverColors ?: TAB_PALETTES[0]
            val palette = visibleCoverPalette(colors[0], colors[1], colors[2])
            val amplitude=when(context.getSharedPreferences("app",0).getInt("motion12",1)) {
                0 -> 0.55f
                2 -> 1.35f
                else -> 1f
            }
            val width = 288
            val height = 72
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !samsungDevice) {
                runCatching { shaderWidgetFrames(palette, width, height, frameCount,amplitude) }.getOrNull()?.let { return it }
            }
            val renderer = CosmicAuroraHeaderView(context).apply { playerMode = true }
            val w = width * renderer.density
            val h = height * renderer.density
            renderer.rebuildFallbackShaders(w, h, palette)
            renderer.rebuildBottomFadeShader(h)
            return List(frameCount) { index ->
                val angle = 2.0 * PI * index / frameCount
                renderer.phase = 1.4f + amplitude * 2.05f * sin(angle).toFloat()
                renderer.smoothCamX = 0.6f * cos(angle).toFloat()
                val frame = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(frame)
                canvas.drawColor(0xFF100D18.toInt())
                canvas.scale(1f / renderer.density, 1f / renderer.density)
                renderer.drawCanvasFallback(canvas, w, h)
                frame
            }
        }

        @RequiresApi(Build.VERSION_CODES.TIRAMISU)
        private fun shaderWidgetFrames(palette: IntArray, width: Int, height: Int, count: Int, amplitude:Float): List<Bitmap> {
            val renderer = AuroraShaderRenderer()
            return List(count) { index ->
                val phase = 2.0 * PI * index / count
                val shader = checkNotNull(renderer.prepare(
                    w = width.toFloat(), h = height.toFloat(), timeSec = 12f + amplitude * 1.6f * sin(phase).toFloat(),
                    bass = 0.35f + 0.21f * sin(phase).toFloat(), mid = 0.29f + 0.18f * cos(phase).toFloat(), high = 0.18f + 0.10f * sin(phase * 2).toFloat(),
                    camX = 0.63f * cos(phase).toFloat(), camY = 0.23f * sin(phase * 2).toFloat(),
                    touchX = 0.5f, touchY = 0.5f, touchForce = 0f, dragX = 0f, dragY = 0f,
                    playerMode = true, note = 0f,
                    col1R = colorR(palette[0]), col1G = colorG(palette[0]), col1B = colorB(palette[0]),
                    col2R = colorR(palette[1]), col2G = colorG(palette[1]), col2B = colorB(palette[1]),
                    col3R = colorR(palette[2]), col3G = colorG(palette[2]), col3B = colorB(palette[2]),
                ))
                val picture = Picture()
                val canvas = picture.beginRecording(width, height)
                canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), Paint().apply { this.shader = shader })
                picture.endRecording()
                val gpu = Bitmap.createBitmap(picture)
                try {
                    checkNotNull(gpu.copy(Bitmap.Config.ARGB_8888, false))
                } finally {
                    gpu.recycle()
                }
            }
        }

        internal const val IDLE_BASS = 0.12f
        internal const val IDLE_MID = 0.10f
        internal const val IDLE_HIGH = 0.06f
        internal const val COVER_TINT_WEIGHT = 0.72f
        private const val TIME_WRAP_SEC = 10_000f
        private const val ECO_FRAME_INTERVAL_NANOS = 33_000_000L

        private val TAB_PALETTES: Array<IntArray> = arrayOf(
            // 0 (Музыка): #9D4EDD, #E0115F, #00F5D4
            intArrayOf(0xFF9D4EDD.toInt(), 0xFFE0115F.toInt(), 0xFF00F5D4.toInt()),
            // 1 (Медиатека): #8B5CF6, #FF4D94, #38BDF8
            intArrayOf(0xFF8B5CF6.toInt(), 0xFFFF4D94.toInt(), 0xFF38BDF8.toInt()),
            // 2 (Инструменты): #6366F1, #D946EF, #2DD4BF
            intArrayOf(0xFF6366F1.toInt(), 0xFFD946EF.toInt(), 0xFF2DD4BF.toInt()),
            // 3 (Загрузки): #7C3AED, #F43F5E, #22D3EE
            intArrayOf(0xFF7C3AED.toInt(), 0xFFF43F5E.toInt(), 0xFF22D3EE.toInt()),
            // 4 (Настройки): #A855F7, #EC4899, #14B8A6
            intArrayOf(0xFFA855F7.toInt(), 0xFFEC4899.toInt(), 0xFF14B8A6.toInt())
        )

        private fun colorR(argb: Int): Float = ((argb ushr 16) and 0xFF) / 255f
        private fun colorG(argb: Int): Float = ((argb ushr 8) and 0xFF) / 255f
        private fun colorB(argb: Int): Float = (argb and 0xFF) / 255f

        // Shared global AuroraFlowState for seamless continuous flow across Main tabs & Player
        private val samsungDevice by lazy { Build.MANUFACTURER.equals("samsung",ignoreCase=true) }
        private var sharedFrameNanos=0L
        internal var sharedElapsedSec: Float = 0f
        internal var sharedCamX: Float = 0f
        internal var sharedCamY: Float = 0f
        internal var sharedBass: Float = IDLE_BASS
        internal var sharedMid: Float = IDLE_MID
        internal var sharedHigh: Float = IDLE_HIGH
        internal var sharedCol1R: Float = colorR(TAB_PALETTES[0][0])
        internal var sharedCol1G: Float = colorG(TAB_PALETTES[0][0])
        internal var sharedCol1B: Float = colorB(TAB_PALETTES[0][0])
        internal var sharedCol2R: Float = colorR(TAB_PALETTES[0][1])
        internal var sharedCol2G: Float = colorG(TAB_PALETTES[0][1])
        internal var sharedCol2B: Float = colorB(TAB_PALETTES[0][1])
        internal var sharedCol3R: Float = colorR(TAB_PALETTES[0][2])
        internal var sharedCol3G: Float = colorG(TAB_PALETTES[0][2])
        internal var sharedCol3B: Float = colorB(TAB_PALETTES[0][2])
        internal var sharedCoverColors: IntArray? = null
        internal var sharedCoverVersion: Int = 0

        /**
         * Обновляет общую палитру активного трека для всех экранов (Главная, Медиатека,
         * Инструменты, Загрузки, Настройки и Плеер).
         */
        fun setActiveCoverColors(c1: Int, c2: Int, c3: Int) {
            sharedCoverColors = visibleCoverPalette(c1, c2, c3)
            sharedCoverVersion++
        }

        private fun visibleCoverPalette(c1: Int, c2: Int, c3: Int): IntArray =
            intArrayOf(c1, c2, c3).map { ensureLushColor(it, minSat = 0f) }.toIntArray()

        /** Смешивает два ARGB-цвета (weightA ∈ [0..1]) без зависимостей от Android-фреймворка. */
        internal fun blendArgb(cA: Int, cB: Int, weightA: Float): Int {
            val wA = weightA.coerceIn(0f, 1f)
            val wB = 1f - wA
            val r = (((cA ushr 16) and 0xFF) * wA + ((cB ushr 16) and 0xFF) * wB + 0.5f).toInt().coerceIn(0, 255)
            val g = (((cA ushr 8) and 0xFF) * wA + ((cB ushr 8) and 0xFF) * wB + 0.5f).toInt().coerceIn(0, 255)
            val b = ((cA and 0xFF) * wA + (cB and 0xFF) * wB + 0.5f).toInt().coerceIn(0, 255)
            return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }

        /** Смешивает 3-цветную палитру обложки (72%) и палитру вкладки (28%). */
        internal fun blendPalettes(cover: IntArray, tab: IntArray, coverWeight: Float = COVER_TINT_WEIGHT): IntArray {
            return intArrayOf(
                blendArgb(cover[0], tab[0], coverWeight),
                blendArgb(cover[1], tab[1], coverWeight),
                blendArgb(cover[2], tab[2], coverWeight)
            )
        }

        /**
         * Гарантирует насыщенный неоновый цвет (`S >= minSat`, `V >= minVal`) без зависимости
         * от Android-классов, чтобы тёмные и серые обложки оставались сочными.
         */
        internal fun ensureLushColor(
            argb: Int,
            minSat: Float = 0.45f,
            minVal: Float = 0.55f,
            defaultHue: Float = 275f
        ): Int {
            val r = ((argb ushr 16) and 0xFF) / 255f
            val g = ((argb ushr 8) and 0xFF) / 255f
            val b = (argb and 0xFF) / 255f
            val maxC = maxOf(r, g, b)
            val minC = minOf(r, g, b)
            val delta = maxC - minC

            val h = when {
                delta < 1e-5f -> defaultHue
                maxC == r -> 60f * (((g - b) / delta) % 6f)
                maxC == g -> 60f * (((b - r) / delta) + 2f)
                else -> 60f * (((r - g) / delta) + 4f)
            }.let { raw ->
                var deg = raw % 360f
                if (deg < 0f) deg += 360f
                deg
            }

            val s = (if (maxC < 1e-5f) 0f else delta / maxC).coerceAtLeast(minSat).coerceIn(0f, 1f)
            val v = maxC.coerceAtLeast(minVal).coerceIn(0f, 1f)

            val c = v * s
            val x = c * (1f - abs((h / 60f) % 2f - 1f))
            val m = v - c
            val (rp, gp, bp) = when {
                h < 60f -> Triple(c, x, 0f)
                h < 120f -> Triple(x, c, 0f)
                h < 180f -> Triple(0f, c, x)
                h < 240f -> Triple(0f, x, c)
                h < 300f -> Triple(x, 0f, c)
                else -> Triple(c, 0f, x)
            }
            val ri = ((rp + m) * 255f + 0.5f).toInt().coerceIn(0, 255)
            val gi = ((gp + m) * 255f + 0.5f).toInt().coerceIn(0, 255)
            val bi = ((bp + m) * 255f + 0.5f).toInt().coerceIn(0, 255)
            return (0xFF shl 24) or (ri shl 16) or (gi shl 8) or bi
        }

        /** Целевая X-позиция камеры авроры для указанной вкладки (0..4). */
        internal fun tabCameraX(tabIndex: Int): Float = tabIndex.coerceIn(0, 4) * 0.92f

        /** Плавный коэффициент затухания по вертикали (1 вверху, 0 внизу). */
        internal fun verticalFade(yFraction: Float): Float {
            if (yFraction <= 0.52f) return 1f
            if (yFraction >= 0.94f) return 0f
            val t = (yFraction - 0.52f) / (0.94f - 0.52f)
            return (1f - t * t).coerceIn(0f, 1f)
        }

        /** Реальный шаг времени `dt` в секундах по `Choreographer.frameTimeNanos` с защитой от скачков. */
        internal fun computeDeltaSeconds(prevNanos: Long, nowNanos: Long): Float {
            if (prevNanos == 0L || nowNanos <= prevNanos) return 0.016f
            return ((nowNanos - prevNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
        }

        /** Коэффициент экспоненциального сглаживания `1 - exp(-dt * rate)`. */
        internal fun smoothingFactor(dt: Float, rate: Float = 8f): Float {
            val safeDt = dt.coerceIn(0f, 0.05f)
            return (1f - exp(-safeDt * rate)).coerceIn(0f, 1f)
        }

        /** Физика аудио-огибающей: быстрая атака (`28f`) на ударе и плавный спад (`6.5f`). */
        internal fun attackReleaseStep(
            current: Float,
            target: Float,
            dt: Float,
            attackRate: Float = 28f,
            releaseRate: Float = 6.5f
        ): Float {
            val rate = if (target > current) attackRate else releaseRate
            return current + (target - current) * smoothingFactor(dt, rate)
        }

        /**
         * AGSL-порт шейдера Domain-Warping Smoke + SoundAura Ribbons (API 33+)
         * с поддержкой панорамирования камеры по вкладкам/трекам (`u_cam`), параллакса скролла,
         * 100% безсингулярного жидкого шлейфа от касаний (`u_touch`, `u_touch_force`, `u_drag`),
         * кристального мерцания нот (`u_note`) и усиленной аудиореактивности плеера (`u_player_mode`).
         */
        internal const val AGSL_AURORA_SHADER: String = """
            uniform float2 u_res;
            uniform float u_time;
            uniform float u_bass;
            uniform float u_mid;
            uniform float u_high;
            uniform float2 u_cam;
            uniform float2 u_touch;
            uniform float u_touch_force;
            uniform float2 u_drag;
            uniform float u_player_mode;
            uniform float u_note;
            uniform float3 u_col1;
            uniform float3 u_col2;
            uniform float3 u_col3;

            float hash(float2 p) {
                return fract(sin(dot(p, float2(127.1, 311.7))) * 43758.5453123);
            }

            float noise(float2 p) {
                float2 i = floor(p);
                float2 f = fract(p);
                float2 u = f * f * (3.0 - 2.0 * f);
                return mix(
                    mix(hash(i + float2(0.0, 0.0)), hash(i + float2(1.0, 0.0)), u.x),
                    mix(hash(i + float2(0.0, 1.0)), hash(i + float2(1.0, 1.0)), u.x),
                    u.y
                );
            }

            float fbm(float2 p) {
                float value = 0.0;
                float amp = 0.5;
                float2x2 rot = float2x2(0.80, 0.60, -0.60, 0.80);
                for (int i = 0; i < 5; i++) {
                    value += amp * noise(p);
                    p = rot * p * 2.02;
                    amp *= 0.5;
                }
                return value;
            }

            half4 main(float2 fragCoord) {
                float2 safeRes = max(u_res, float2(1.0, 1.0));
                float2 uv = float2(fragCoord.x / safeRes.x, 1.0 - fragCoord.y / safeRes.y);
                float2 p = (float2(fragCoord.x, safeRes.y - fragCoord.y) - 0.5 * safeRes) / min(safeRes.x, safeRes.y);

                // Visceral bass kick depth zoom in full-screen player mode
                p *= (1.0 - u_bass * 0.14 * u_player_mode);

                // Camera pan + scroll parallax
                p += u_cam;

                // 100% singularity-free liquid smoke wake displacement (zero pinch, zero vortex)
                float2 toTouch = uv - u_touch;
                float g = exp(-dot(toTouch, toTouch) * 6.5) * u_touch_force;
                p -= u_drag * g * 0.48;

                float t = u_time * 0.36;
                float breath = sin(t * 1.3 + p.x * 2.2 + p.y);
                p += float2(0.042 * breath * (1.0 + u_mid), 0.052 * cos(t + p.x * 2.1) * (1.0 + u_high));
                p += (0.085 + 0.136 * u_bass) * float2(sin(p.y * 4.1 + t * 2.2), cos(p.x * 3.6 - t * 1.9));

                // Domain-warping smoke
                float2 q = float2(
                    fbm(p * 1.4 + float2(0.0, t * 0.6)),
                    fbm(p * 1.4 + float2(5.2, 1.3 - t * 0.5))
                );
                float2 r = float2(
                    fbm(p * 1.6 + 3.2 * q + float2(1.7 + u_bass * (0.45 + 0.35 * u_player_mode), 9.2 + t * 0.4)),
                    fbm(p * 1.6 + 3.2 * q + float2(8.3 - t * 0.35, 2.8 + u_mid * (0.35 + 0.30 * u_player_mode)))
                );
                float f = fbm(p * 1.5 + (2.95 + 0.16 * u_mid) * r);
                float smoke = smoothstep(0.18, 0.92, f);
                float body = smoothstep(0.05, 0.8, uv.y);
                smoke *= 1.0 + u_bass * body * 0.14;
                p.x += u_mid * 0.19 * sin(t * 2.3 + uv.y * 5.0);
                p.y += u_high * 0.105 * cos(uv.x * 6.0 - t * 1.8);

                // Infinite endless scroll ribbons: anchored vertically in viewport via smooth wave breathing,
                // while domain-warped smoke (p += u_cam) and ribbon wave phase travel infinitely with scroll!
                float scrollBreath = sin(u_cam.y * 0.75) * 0.10;
                float2 pRibbon = p - float2(u_cam.x, u_cam.y - scrollBreath);
                float diag = pRibbon.y - pRibbon.x * 0.42;
                float midSway = u_mid * (0.14 + 0.20 * u_player_mode);
                float w1 = sin(p.x * 2.4 + t * 1.8 + u_cam.y * 1.25 + q.x * 2.2) * (0.19 + u_bass * (0.16 + 0.14 * u_player_mode) + midSway * 0.45 + u_touch_force * 0.16);
                float wave1 = exp(-abs(diag - w1 + 0.08) * (7.0 - u_bass * (2.0 + 1.2 * u_player_mode) - u_touch_force * 1.6));

                float w2 = cos(p.x * 3.1 - t * 1.5 - u_cam.y * 1.05 + r.y * 2.5) * (0.16 + midSway + u_touch_force * 0.14);
                float wave2 = exp(-abs(diag - w2 - 0.14) * (8.4 - u_high * (2.2 + 1.2 * u_player_mode) - u_touch_force * 1.8));

                float ribbons = clamp(wave1 * 0.85 + wave2 * 0.72, 0.0, 1.45);

                // Color composition
                float3 baseBg = float3(0.031, 0.027, 0.055);
                float scrollHue = 0.5 + 0.5 * sin(u_cam.y * 0.42);
                float3 smokeCol = mix(u_col1, u_col2, clamp(length(q) * 0.85 * (0.75 + 0.45 * scrollHue), 0.0, 1.0));
                smokeCol = mix(smokeCol, u_col3, clamp(r.x * r.y * 1.15 + u_high * 0.25 + (1.0 - scrollHue) * 0.18, 0.0, 1.0));

                float3 ribbonCol = mix(u_col2, u_col3, smoothstep(-0.6, 0.8, pRibbon.x + wave2 * 0.5));
                ribbonCol = mix(u_col1, ribbonCol, 0.65);

                float3 col = baseBg;
                col += smokeCol * smoke * (0.48 + u_bass * (0.26 + 0.36 * u_player_mode) + u_touch_force * 0.38 + g * 0.16);
                col += ribbonCol * ribbons * (0.62 + u_mid * (0.28 + 0.34 * u_player_mode) + u_high * (0.20 + 0.18 * u_player_mode) + u_touch_force * 0.48 + g * 0.18);

                float sheen = pow(clamp(ribbons * 0.55, 0.0, 1.0), 2.2);
                col += mix(u_col3, u_col2, 0.45) * sheen * (0.28 + u_high * 0.22 + u_note * 0.45);
                // Soft filmic tone-mapping so bright intersections NEVER blow out to harsh white!
                col = col / (1.0 + col * 0.42);

                // Mode-aware readability & edge dissolve into #08070E
                if (u_player_mode > 0.5) {
                    float fade = smoothstep(0.0, 0.34, uv.y);
                    col = mix(baseBg, min(col, float3(0.98)), fade);
                } else {
                    float fade = smoothstep(0.0, 0.48, uv.y);
                    float topSafe = smoothstep(0.0, 0.26, fragCoord.y / safeRes.y);
                    float leftSafe = mix(0.48, 1.0, smoothstep(0.0, 0.68, uv.x));
                    col = mix(baseBg, min(col, float3(0.94)), fade * leftSafe * mix(0.58, 1.0, topSafe));
                }

                // Compress only bright peaks. One multiplier keeps the artwork hue intact.
                float luma = dot(col, float3(0.2126, 0.7152, 0.0722));
                float knee = mix(0.19, 0.32, u_player_mode);
                float room = mix(0.11, 0.17, u_player_mode);
                float excess = max(luma - knee, 0.0);
                col *= (min(luma, knee) + room * excess / (room + excess)) / max(luma, 0.0001);
                return half4(half3(clamp(col, 0.0, 1.0)), 1.0);
            }
        """
    }
}

/**
 * Безрамочная светящаяся радиальная аура-подложка для неоновых иконок в XML и коде.
 * Цвет свечения можно задать через `glowColor` или в XML через `android:tag="#E040FB"`.
 */
class NeonHaloView @JvmOverloads constructor(
    ctx: Context,
    attrs: AttributeSet? = null
) : View(ctx, attrs) {

    var glowColor: Int = 0xFF8B5CF6.toInt()
        set(value) {
            if (field != value) {
                field = value
                shaderW = -1
                invalidate()
            }
        }

    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var shaderW = -1
    private var shaderH = -1

    init {
        val tagStr = tag as? String
        if (!tagStr.isNullOrBlank()) {
            runCatching { glowColor = Color.parseColor(tagStr) }
        }
        isClickable = false
        isFocusable = false
    }

    override fun onDraw(canvas: Canvas) {
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return
        val cx = w / 2f
        val cy = h / 2f
        val radius = minOf(cx, cy)
        if (shaderW != w || shaderH != h) {
            shaderW = w
            shaderH = h
            haloPaint.shader = RadialGradient(
                cx, cy, radius,
                intArrayOf(
                    ColorUtils.setAlphaComponent(glowColor, 145),
                    ColorUtils.setAlphaComponent(glowColor, 68),
                    ColorUtils.setAlphaComponent(glowColor, 18),
                    ColorUtils.setAlphaComponent(glowColor, 0)
                ),
                floatArrayOf(0f, 0.42f, 0.74f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx, cy, radius, haloPaint)
    }
}

/**
 * Полноширинная яркая фиолетово-пурпурная градиентная подложка для главной CTA-кнопки
 * («Скачать» на вкладке «Инструменты»: #7C3AED → #C026D3).
 */
class CosmicGradientPillView @JvmOverloads constructor(
    ctx: Context,
    attrs: AttributeSet? = null
) : View(ctx, attrs) {

    private val density = resources.displayMetrics.density
    private val rect = RectF()
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        color = 0x38FFFFFF
    }

    init {
        isClickable = false
        isFocusable = false
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        fillPaint.shader = LinearGradient(
            0f, 0f, w.toFloat(), h * 0.4f,
            intArrayOf(0xFF7C3AED.toInt(), 0xFFA21CAF.toInt(), 0xFFC026D3.toInt()),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val r = (h / 2f).coerceAtMost(24f * density)
        rect.set(0f, 0f, w, h)
        canvas.drawRoundRect(rect, r, r, fillPaint)
        val inset = rimPaint.strokeWidth / 2f
        rect.set(inset, inset, w - inset, h - inset)
        canvas.drawRoundRect(rect, r, r, rimPaint)
    }
}

/**
 * Фабрика безрамочных неоновых иконок с радиальным свечением для Главной, Настроек и Инструментов.
 */
object NeonIcon {
    fun makeGlowBadge(
        ctx: Context,
        iconRes: Int,
        glowColor: Int,
        iconTint: Int = Color.WHITE,
        sizeDp: Int = 46,
        iconDp: Int = 24
    ): FrameLayout {
        val sizePx = ctx.dp(sizeDp)
        val iconPx = ctx.dp(iconDp)
        return FrameLayout(ctx).apply {
            layoutParams = FrameLayout.LayoutParams(sizePx, sizePx)
            clipChildren = false
            clipToPadding = false
            addView(
                NeonHaloView(ctx).apply {
                    this.glowColor = glowColor
                },
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    Gravity.CENTER
                )
            )
            addView(
                ImageView(ctx).apply {
                    setImageResource(iconRes)
                    setColorFilter(iconTint)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                FrameLayout.LayoutParams(iconPx, iconPx, Gravity.CENTER)
            )
        }
    }
}
