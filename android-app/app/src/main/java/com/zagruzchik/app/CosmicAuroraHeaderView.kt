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
/** Чистая логика частоты дыма: отдельно, чтобы проверялась тестом без Android. */
object FramePacing {
    // Build 256: отзыв Danil на 255 — «анимация рывками от конца к концу...
    // и она очень медленная». Рывки давали scroll-hold (заморозка 90 мс при
    // скролле, потом прыжок фазы) и ступенчатая защита fps 30->24->15.
    // Больше никаких заморозок и ступеней: один стабильный ритм, время
    // непрерывное. Шейдер удешевлён (2 октавы, дым — след), фон один на
    // весь экран, поэтому при игре держим 60 fps, на паузе/в эко — 30.
    const val PLAYING_INTERVAL_NS = 16_666_667L // 60 fps при игре
    const val ECO_INTERVAL_NS = 33_333_333L // 30 fps на паузе и в эко
    const val VSYNC_TOLERANCE_NS = 2_000_000L // 2 мс допуск джиттера VSync (120 Гц дисплеи)

    fun intervalNs(playing: Boolean, eco: Boolean): Long =
        if (eco || !playing) ECO_INTERVAL_NS else PLAYING_INTERVAL_NS

    fun shouldDraw(
        elapsedNs: Long,
        targetIntervalNs: Long,
        animatingTransition: Boolean,
        eco: Boolean,
    ): Boolean {
        if (elapsedNs <= 0L) return true
        if (animatingTransition && !eco) return true
        return elapsedNs >= (targetIntervalNs - VSYNC_TOLERANCE_NS).coerceAtLeast(0L)
    }

    // Дым почти до минимума, спираль аналитическая: 2 октавы fbm хватает,
    // шейдер на весь экран остаётся дешёвым для стабильных 60 fps.
    fun octaves() = 2

    // Скорость жизни спирали: было u_time*0.36 при капе 30 fps — «очень
    // медленная». Теперь множитель времени выше, ритм 60 fps.
    const val TIME_SCALE = 0.62f
}

/** Плёнка читаемости по вкладкам (build 254, баланс Danil): главная почти без
 *  плёнки — спираль главный слой; медиатека — небольшая; инструменты и
 *  настройки — чуть сильнее, баланс в пользу текста. */
object ReadabilityFilm {
    // Настройки остаются на 0.85f (дополнительно защищены тёмным стеклом #CC131022, WCAG AAA >= 7:1),
    // на главной спираль остаётся главным слоем (0.25f).
    fun alphaForTab(tabIndex: Int): Float = when (tabIndex.coerceIn(0, 4)) {
        0 -> 0.25f // Музыка (главная): плёнки почти не надо
        1 -> 0.65f // Медиатека: песни/артисты/альбомы/плейлисты
        2 -> 0.80f // Инструменты
        3 -> 0.80f // Загрузки
        else -> 0.85f // Настройки: максимум читаемости
    }
}

/**
 * Build 255: тон фона экрана. Отзыв Danil на 254: «вместо черного там
 * розово голубое все и все равно четкая граница». Причина была в подложке:
 * blendArgb(bg, palette, 0.06) — это 6% фона и 94% насыщенной палитры,
 * вес стоял наоборот. Теперь фон — глубокий тёмный, палитра лишь слегка
 * подкрашивает: сначала цвет сильно десатурируется к своей светлоте,
 * потом берётся малая доля поверх тёмной базы. Ориентир проверен на
 * артефакте-превью: яркая розово-голубая обложка даёт фон порядка
 * #1b1729 сверху → #0e0d16 снизу, а не розово-голубую заливку.
 */
object AuraTone {
    /** Тёмная база фона, общая для подложки и хвоста спирали. */
    const val BASE: Int = 0xFF0B0A14.toInt()

    // Доля палитры по высоте экрана: сверху тон чуть заметнее, книзу сходит.
    val STRENGTHS = floatArrayOf(0.08f, 0.06f, 0.045f, 0.035f)
    val STOPS = floatArrayOf(0f, 0.38f, 0.68f, 1f)

    /** Тёмный оттенок цвета палитры: десатурация 35% + доля [strength] поверх базы. */
    fun tone(argb: Int, strength: Float): Int {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
        fun channel(v: Int, base: Int): Int {
            val desat = v + (luma - v) * 0.35f
            return (base * (1f - strength) + desat * strength + 0.5f).toInt().coerceIn(0, 255)
        }
        return (0xFF shl 24) or
            (channel(r, 0x0B) shl 16) or
            (channel(g, 0x0A) shl 8) or
            channel(b, 0x14)
    }
}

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
                setFloatUniform("u_col1", 0.616f, 0.306f, 0.867f) // #8B5CF6
                setFloatUniform("u_col2", 0.878f, 0.067f, 0.373f) // #E0115F
                setFloatUniform("u_col3", 0.000f, 0.961f, 0.831f) // #00F5D4
                setFloatUniform("u_col4", 0.769f, 0.710f, 0.992f) // #C4B5FD
                setFloatUniform("u_col5", 0.753f, 0.518f, 0.988f) // #C084FC
                setFloatUniform("u_col6", 0.608f, 0.592f, 0.675f) // сероватый #9B97AC
                setFloatUniform("u_cam", 0f, 0f)
                setFloatUniform("u_touch", 0.5f, 0.5f)
                setFloatUniform("u_touch_force", 0f)
                setFloatUniform("u_drag", 0f, 0f)
                setFloatUniform("u_player_mode", 0f)
                setFloatUniform("u_note", 0f)
                setFloatUniform("u_octaves", FramePacing.octaves().toFloat())
                setFloatUniform("u_film", 0.25f)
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
            film: Float,
            note: Float,
            col1R: Float,
            col1G: Float,
            col1B: Float,
            col2R: Float,
            col2G: Float,
            col2B: Float,
            col3R: Float,
            col3G: Float,
            col3B: Float,
            // build 257: палитра расширена до шести цветов — разные лучи
            // разными цветами обложки, а не белый + один.
            col4R: Float = col1R, col4G: Float = col1G, col4B: Float = col1B,
            col5R: Float = col2R, col5G: Float = col2G, col5B: Float = col2B,
            col6R: Float = col3R, col6G: Float = col3G, col6B: Float = col3B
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
                s.setFloatUniform("u_film", film)
                // Build 254: 3 октавы — дым слабый, спираль аналитическая.
                s.setFloatUniform("u_octaves", FramePacing.octaves().toFloat())
                s.setFloatUniform("u_note", note)
                s.setFloatUniform("u_col1", col1R, col1G, col1B)
                s.setFloatUniform("u_col2", col2R, col2G, col2B)
                s.setFloatUniform("u_col3", col3R, col3G, col3B)
                s.setFloatUniform("u_col4", col4R, col4G, col4B)
                s.setFloatUniform("u_col5", col5R, col5G, col5B)
                s.setFloatUniform("u_col6", col6R, col6G, col6B)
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
    private var ribbonShader4: Shader? = null
    private var ribbonShader5: Shader? = null
    private var bottomFadeShader: Shader? = null

    // Animation & audio-reactive state (seeded from shared AuroraFlowState)
    private var elapsedSec = sharedElapsedSec
    private var phase = (sharedElapsedSec * 0.9f) % (200f * PI.toFloat())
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
    // Build 256: плёнка читаемости — не отдельный View, а uniform единого
    // полноэкранного шейдера; сила плавно едет к целевой при смене вкладки.
    private var filmTarget = 0.25f
    private var filmSmooth = 0.25f
    // Build 257: поток — главное правило. Переход между разделами это одно
    // направленное перемещение: камера, параллакс, плёнка и палитра едут
    // вместе одной кривой за одно время, а не догоняют цели каждый со своей
    // скоростью (камера 9/с, плёнка 6/с, палитра 3.2/с — оттого рвалось).
    private var flowStartNanos = 0L
    private var flowDurationMs = 0L
    private var flowFromCamX = 0f; private var flowToCamX = 0f
    private var flowFromCamY = 0f; private var flowToCamY = 0f
    private var flowFromFilm = 0.25f; private var flowToFilm = 0.25f
    private val flowFromCols = FloatArray(18)
    private val flowToCols = FloatArray(18)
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
    private var targetCol4R = sharedCol4R
    private var targetCol4G = sharedCol4G
    private var targetCol4B = sharedCol4B
    private var targetCol5R = sharedCol5R
    private var targetCol5G = sharedCol5G
    private var targetCol5B = sharedCol5B
    private var targetCol6R = sharedCol6R
    private var targetCol6G = sharedCol6G
    private var targetCol6B = sharedCol6B

    private var smoothCol1R = sharedCol1R
    private var smoothCol1G = sharedCol1G
    private var smoothCol1B = sharedCol1B
    private var smoothCol2R = sharedCol2R
    private var smoothCol2G = sharedCol2G
    private var smoothCol2B = sharedCol2B
    private var smoothCol3R = sharedCol3R
    private var smoothCol3G = sharedCol3G
    private var smoothCol3B = sharedCol3B
    private var smoothCol4R = sharedCol4R
    private var smoothCol4G = sharedCol4G
    private var smoothCol4B = sharedCol4B
    private var smoothCol5R = sharedCol5R
    private var smoothCol5G = sharedCol5G
    private var smoothCol5B = sharedCol5B
    private var smoothCol6R = sharedCol6R
    private var smoothCol6G = sharedCol6G
    private var smoothCol6B = sharedCol6B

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
        // build 257: цвета 4–6 для отдельных лучей; если палитра старая
        // трёхцветная — добиваем сероватым и фирменным фиолетовым.
        val p4 = palette.getOrElse(3) { 0xFF9B97AC.toInt() }
        val p5 = palette.getOrElse(4) { Ui.VIOLET }
        val p6 = palette.getOrElse(5) { Ui.LAVENDER }
        targetCol4R = colorR(p4); targetCol4G = colorG(p4); targetCol4B = colorB(p4)
        targetCol5R = colorR(p5); targetCol5G = colorG(p5); targetCol5B = colorB(p5)
        targetCol6R = colorR(p6); targetCol6G = colorG(p6); targetCol6B = colorB(p6)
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
        phase = (sharedElapsedSec * 0.9f) % (200f * PI.toFloat())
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
        smoothCol4R = sharedCol4R; smoothCol4G = sharedCol4G; smoothCol4B = sharedCol4B
        smoothCol5R = sharedCol5R; smoothCol5G = sharedCol5G; smoothCol5B = sharedCol5B
        smoothCol6R = sharedCol6R; smoothCol6G = sharedCol6G; smoothCol6B = sharedCol6B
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
            if (frameTimeNanos - ecoCheckedAt > 3_000_000_000L || ecoCheckedAt == 0L) {
                ecoCheckedAt = frameTimeNanos
                motionScale = when(context.getSharedPreferences("app",0).getInt("motion12",1)) {
                    0 -> 0.56f
                    2 -> 1.45f
                    else -> 1f
                }
                cachedEco = runCatching { BatteryEcoMode.isEcoActive(context) }.getOrDefault(false)
            }
            val isEco = cachedEco
            // Build 256: стабильный ритм без ступеней и заморозок при скролле.
            val frameInterval = FramePacing.intervalNs(
                playing = playbackIntensityTarget >= 0.5f,
                eco = isEco,
            )
            val activeInteraction = flowDurationMs > 0L || touchActive || smoothTouchForce > 0.05f
            if (lastDrawNanos != 0L && !FramePacing.shouldDraw(frameTimeNanos - lastDrawNanos, frameInterval, activeInteraction, isEco)) {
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
            phase=(elapsedSec*0.9f)%(200f*PI.toFloat())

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

            // На паузе не дёргаем BeatSink: экономим CPU и даём BeatSink.visualActive() корректно уснуть.
            if (playbackIntensityTarget >= 0.5f) {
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
            } else {
                smoothBass = attackReleaseStep(smoothBass, IDLE_BASS, dt)
                smoothMid = attackReleaseStep(smoothMid, IDLE_MID, dt)
                smoothHigh = attackReleaseStep(smoothHigh, IDLE_HIGH, dt)
                smoothNote *= exp(-dt * 6.5f)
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

            // Build 257: пока идёт переход между разделами, камера едет по
            // кривой потока; обычное сглаживание в это время не вмешивается.
            val flow = flowProgress(frameTimeNanos)
            if (flow >= 0f) {
                smoothCamX = lerp(flowFromCamX, flowToCamX, flow) + camDragOffsetX
                smoothCamY = lerp(flowFromCamY, flowToCamY, flow)
            } else {
                val camAlpha = smoothingFactor(dt, 9f)
                smoothCamX += ((targetCamX + camDragOffsetX) - smoothCamX) * camAlpha
                smoothCamY += (targetCamY - smoothCamY) * camAlpha
            }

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

            // Palette RGB morphing: в переходе — той же кривой потока,
            // вне перехода — мягкий морфинг при смене трека.
            val colAlpha = if (flow >= 0f) 0f else smoothingFactor(dt, 3.2f)
            if (flow >= 0f) {
                smoothCol1R = lerp(flowFromCols[0], flowToCols[0], flow)
                smoothCol1G = lerp(flowFromCols[1], flowToCols[1], flow)
                smoothCol1B = lerp(flowFromCols[2], flowToCols[2], flow)
                smoothCol2R = lerp(flowFromCols[3], flowToCols[3], flow)
                smoothCol2G = lerp(flowFromCols[4], flowToCols[4], flow)
                smoothCol2B = lerp(flowFromCols[5], flowToCols[5], flow)
                smoothCol3R = lerp(flowFromCols[6], flowToCols[6], flow)
                smoothCol3G = lerp(flowFromCols[7], flowToCols[7], flow)
                smoothCol3B = lerp(flowFromCols[8], flowToCols[8], flow)
                smoothCol4R = lerp(flowFromCols[9], flowToCols[9], flow)
                smoothCol4G = lerp(flowFromCols[10], flowToCols[10], flow)
                smoothCol4B = lerp(flowFromCols[11], flowToCols[11], flow)
                smoothCol5R = lerp(flowFromCols[12], flowToCols[12], flow)
                smoothCol5G = lerp(flowFromCols[13], flowToCols[13], flow)
                smoothCol5B = lerp(flowFromCols[14], flowToCols[14], flow)
                smoothCol6R = lerp(flowFromCols[15], flowToCols[15], flow)
                smoothCol6G = lerp(flowFromCols[16], flowToCols[16], flow)
                smoothCol6B = lerp(flowFromCols[17], flowToCols[17], flow)
            }
            smoothCol1R += (targetCol1R - smoothCol1R) * colAlpha
            smoothCol1G += (targetCol1G - smoothCol1G) * colAlpha
            smoothCol1B += (targetCol1B - smoothCol1B) * colAlpha
            smoothCol2R += (targetCol2R - smoothCol2R) * colAlpha
            smoothCol2G += (targetCol2G - smoothCol2G) * colAlpha
            smoothCol2B += (targetCol2B - smoothCol2B) * colAlpha
            smoothCol3R += (targetCol3R - smoothCol3R) * colAlpha
            smoothCol3G += (targetCol3G - smoothCol3G) * colAlpha
            smoothCol3B += (targetCol3B - smoothCol3B) * colAlpha
            smoothCol4R += (targetCol4R - smoothCol4R) * colAlpha
            smoothCol4G += (targetCol4G - smoothCol4G) * colAlpha
            smoothCol4B += (targetCol4B - smoothCol4B) * colAlpha
            smoothCol5R += (targetCol5R - smoothCol5R) * colAlpha
            smoothCol5G += (targetCol5G - smoothCol5G) * colAlpha
            smoothCol5B += (targetCol5B - smoothCol5B) * colAlpha
            smoothCol6R += (targetCol6R - smoothCol6R) * colAlpha
            smoothCol6G += (targetCol6G - smoothCol6G) * colAlpha
            smoothCol6B += (targetCol6B - smoothCol6B) * colAlpha

            filmSmooth = if (flow >= 0f) lerp(flowFromFilm, flowToFilm, flow)
                else filmSmooth + (filmTarget - filmSmooth) * smoothingFactor(dt, 6f)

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
            sharedCol4R = smoothCol4R; sharedCol4G = smoothCol4G; sharedCol4B = smoothCol4B
            sharedCol5R = smoothCol5R; sharedCol5G = smoothCol5G; sharedCol5B = smoothCol5B
            sharedCol6R = smoothCol6R; sharedCol6G = smoothCol6G; sharedCol6B = smoothCol6B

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
        targetCol4R = sharedCol4R; targetCol4G = sharedCol4G; targetCol4B = sharedCol4B
        targetCol5R = sharedCol5R; targetCol5G = sharedCol5G; targetCol5B = sharedCol5B
        targetCol6R = sharedCol6R; targetCol6G = sharedCol6G; targetCol6B = sharedCol6B
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            shaderRenderer = runCatching { AuroraShaderRenderer() }.getOrNull()
        }
    }

    /**
     * Плавно переводит камеру и неоновую палитру авроры на выбранную вкладку (0..4)
     * с лёгким импульсом для живого отклика (если играет трек — 72% цвета его обложки + 28% вкладки).
     */
    /** Кривая потока: мягкий старт и мягкая посадка, движение чувствуется. */
    private fun flowProgress(nowNanos: Long): Float {
        if (flowDurationMs <= 0L) return -1f
        val t = ((nowNanos - flowStartNanos) / 1_000_000f / flowDurationMs).coerceIn(0f, 1f)
        if (t >= 1f) flowDurationMs = 0L
        return FlowTransition.easeInOutCubic(t)
    }

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

    fun setTab(tabIndex: Int) {
        val clamped = tabIndex.coerceIn(0, 4)
        val fromTab = currentTab
        currentTab = clamped
        filmTarget = ReadabilityFilm.alphaForTab(clamped)
        targetCamX = tabCameraX(clamped)
        targetCamY = 0f

        val palette = resolveTabPalette(clamped)
        applyTargetPalette(palette)
        appliedCoverVersion = sharedCoverVersion

        // Build 257: один направленный переход потока вместо вспышки-импульса
        // и разнобоя скоростей. Старт — из текущего состояния, поэтому быстрые
        // нажатия подряд не рвут фазу: поток просто перецеливается на ходу.
        flowFromCamX = smoothCamX - camDragOffsetX
        flowToCamX = targetCamX
        flowFromCamY = smoothCamY
        flowToCamY = 0f
        flowFromFilm = filmSmooth
        flowToFilm = filmTarget
        flowFromCols[0] = smoothCol1R; flowFromCols[1] = smoothCol1G; flowFromCols[2] = smoothCol1B
        flowFromCols[3] = smoothCol2R; flowFromCols[4] = smoothCol2G; flowFromCols[5] = smoothCol2B
        flowFromCols[6] = smoothCol3R; flowFromCols[7] = smoothCol3G; flowFromCols[8] = smoothCol3B
        flowFromCols[9] = smoothCol4R; flowFromCols[10] = smoothCol4G; flowFromCols[11] = smoothCol4B
        flowFromCols[12] = smoothCol5R; flowFromCols[13] = smoothCol5G; flowFromCols[14] = smoothCol5B
        flowFromCols[15] = smoothCol6R; flowFromCols[16] = smoothCol6G; flowFromCols[17] = smoothCol6B
        flowToCols[0] = targetCol1R; flowToCols[1] = targetCol1G; flowToCols[2] = targetCol1B
        flowToCols[3] = targetCol2R; flowToCols[4] = targetCol2G; flowToCols[5] = targetCol2B
        flowToCols[6] = targetCol3R; flowToCols[7] = targetCol3G; flowToCols[8] = targetCol3B
        flowToCols[9] = targetCol4R; flowToCols[10] = targetCol4G; flowToCols[11] = targetCol4B
        flowToCols[12] = targetCol5R; flowToCols[13] = targetCol5G; flowToCols[14] = targetCol5B
        flowToCols[15] = targetCol6R; flowToCols[16] = targetCol6G; flowToCols[17] = targetCol6B
        flowDurationMs = FlowTransition.durationMs(fromTab, clamped)
        flowStartNanos = System.nanoTime()
        if (!running) {
            // Без анимации (экран не виден) — сразу конечное состояние.
            flowDurationMs = 0L
            smoothCamX = flowToCamX; smoothCamY = flowToCamY; filmSmooth = flowToFilm
            smoothCol1R = flowToCols[0]; smoothCol1G = flowToCols[1]; smoothCol1B = flowToCols[2]
            smoothCol2R = flowToCols[3]; smoothCol2G = flowToCols[4]; smoothCol2B = flowToCols[5]
            smoothCol3R = flowToCols[6]; smoothCol3G = flowToCols[7]; smoothCol3B = flowToCols[8]
            smoothCol4R = flowToCols[9]; smoothCol4G = flowToCols[10]; smoothCol4B = flowToCols[11]
            smoothCol5R = flowToCols[12]; smoothCol5G = flowToCols[13]; smoothCol5B = flowToCols[14]
            smoothCol6R = flowToCols[15]; smoothCol6G = flowToCols[16]; smoothCol6B = flowToCols[17]
        }

        if (width > 0 && height > 0) {
            rebuildFallbackShaders(width.toFloat(), height.toFloat(), palette)
        }
        if (!running) invalidate()
    }

    /**
     * Плавно перекрашивает аврору, сохраняя оттенки и насыщенность обложки.
     */
    fun setCoverPalette(c1: Int, c2: Int, c3: Int) =
        setCoverPalette(intArrayOf(c1, c2, c3))

    /** build 257: полная палитра обложки (до шести цветов) — лучи разными цветами. */
    fun setCoverPalette(colors: IntArray) {
        val palette = visibleCoverPalette(colors)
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
     * Скраб перемотки: дым сжимается и темнеет, пока палец ведёт прогресс,
     * при отпускании — вспышка-распыление (идея SoundCloud Drag Waveform Seekbar).
     */
    fun setScrubbing(active: Boolean) {
        if (active) {
            playbackIntensityTarget = 0.45f
            targetTouchForce = maxOf(targetTouchForce, 0.55f)
        } else {
            // Отпустил — дым распыляется обратно с импульсом.
            targetTouchForce = maxOf(targetTouchForce, 0.85f)
            smoothTouchForce = maxOf(smoothTouchForce, 0.5f)
        }
        if (!running) invalidate()
    }

    /** Лайк: вспышка дыма цветом текущей палитры обложки вместо конфетти. */
    fun pulseLike() {
        targetTouchForce = 1f
        smoothTouchForce = maxOf(smoothTouchForce, 0.75f)
        nudgeCamera(0.18f)
        if (!running) invalidate()
    }

    /**
     * Передаёт вертикальное смещение скролла в пикселях для плавного параллакса глубины и лент.
     */
    /** Сила плёнки читаемости внутри единого фона (коллекция, эквалайзер). */
    fun setFilmStrength(strength: Float) {
        filmTarget = strength.coerceIn(0f, 1f)
        if (flowDurationMs > 0L) flowToFilm = filmTarget
        if (!running) { filmSmooth = filmTarget; invalidate() }
    }

    fun setScrollOffset(scrollYPx: Int) {
        // Build 256: параллакс — непрерывная ограниченная функция позиции
        // скролла. Раньше делитель 210dp давал camY в единицы, фаза лент
        // уезжала далеко и при резкой смене направления скролла было видно
        // «две разные части анимации». Теперь ход маленький и плавный,
        // заморозок нет — фон живёт в том же ритме, что и список.
        targetCamY = (scrollYPx / (density * 1400f)).coerceIn(0f, 0.55f)
        // В переходе параллакс не сбрасывается скачком, а едет к цели потока.
        if (flowDurationMs > 0L) flowToCamY = targetCamY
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

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible && isAttachedToWindow) {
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
        val fadeStart = if (playerMode) hf * 0.66f else hf * 0.80f // build 252: спираль не тонет в затемнении
        // Build 255: низ — тёмный тон палитры (AuraTone), вровень с подложкой,
        // а не 84% насыщенного цвета, как давал перевёрнутый вес в 254.
        val tail = AuraTone.tone(activePalette[0], if (AmoledTheme.isEnabled(context)) 0.05f else 0.09f)
        bottomFadeShader = LinearGradient(
            0f, fadeStart, 0f, hf,
            intArrayOf(ColorUtils.setAlphaComponent(tail, 0), ColorUtils.setAlphaComponent(tail, 0xA8), tail),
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

        // build 257: каждая лента Canvas-fallback — один цвет палитры
        // (как лучи шейдера), а не градиент из трёх цветов в белый.
        fun ribbon(c: Int, x0: Float, y0: Float, x1: Float, y1: Float) = LinearGradient(
            wf * x0, hf * y0, wf * x1, hf * y1,
            intArrayOf(
                ColorUtils.setAlphaComponent(c, 0x00),
                ColorUtils.setAlphaComponent(c, 0xD9),
                ColorUtils.setAlphaComponent(c, 0xD9),
                ColorUtils.setAlphaComponent(c, 0x00)
            ),
            floatArrayOf(0f, 0.25f, 0.80f, 1f),
            Shader.TileMode.CLAMP
        )
        ribbonShader1 = ribbon(palette[0], 0.08f, 0.48f, 1.05f, 0.02f)
        ribbonShader2 = ribbon(palette[1], 0.22f, 0.62f, 1.08f, 0.12f)
        ribbonShader3 = ribbon(palette[2], 0.34f, 0.34f, 1.02f, 0.04f)
        ribbonShader4 = ribbon(palette.getOrElse(3) { 0xFF9B97AC.toInt() }, 0.02f, 0.70f, 0.95f, 0.22f)
        ribbonShader5 = ribbon(palette.getOrElse(4) { Ui.VIOLET }, 0.40f, 0.55f, 1.10f, 0.30f)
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
                    film = if (playerMode) 0f else filmSmooth,
                    note = smoothNote,
                    col1R = smoothCol1R,
                    col1G = smoothCol1G,
                    col1B = smoothCol1B,
                    col2R = smoothCol2R,
                    col2G = smoothCol2G,
                    col2B = smoothCol2B,
                    col3R = smoothCol3R,
                    col3G = smoothCol3G,
                    col3B = smoothCol3B,
                    col4R = smoothCol4R, col4G = smoothCol4G, col4B = smoothCol4B,
                    col5R = smoothCol5R, col5G = smoothCol5G, col5B = smoothCol5B,
                    col6R = smoothCol6R, col6G = smoothCol6G, col6B = smoothCol6B
                )
                if (activeShader != null) {
                    shaderPaint.shader = activeShader
                    canvas.drawRect(0f, 0f, w, h, shaderPaint)
                    // Build 254: чёрную полосу снизу не рисуем нигде — шейдер сам
                    // растворяет спираль в цветной градиент палитры (главная и плеер).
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
        // Build 256: единый фон и в Canvas-пути: тёмный тон палитры на весь
        // экран первым слоем, ленты живут в верхней зоне, полосы нет.
        val avg = blendArgb(blendArgb(activePalette[0], activePalette[1], 0.5f), activePalette[2], 0.67f)
        val basePaint = Paint().apply {
            shader = LinearGradient(0f, 0f, 0f, h,
                intArrayOf(AuraTone.tone(avg, 0.085f), AuraTone.tone(avg, 0.06f), AuraTone.tone(avg, 0.035f)),
                floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, w, h, basePaint)
        val zoneH = if (playerMode) h else h * 0.52f
        val camShiftX = sin(smoothCamX.toDouble()).toFloat() * w * 0.09f - smoothDragX * w * 0.06f
        val camShiftY = -smoothCamY * h * 0.08f + smoothDragY * h * 0.05f
        val touchPulse = smoothTouchForce * 14f * density

        // 1. Build 253: дымные пятна — только лёгкий намёк, главный слой — спираль.
        glowPoolPaint.alpha = if (playerMode) 18 else 12 // build 254: дым почти до минимума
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
            h = zoneH,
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
            h = zoneH,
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
            h = zoneH,
            shader = ribbonShader3,
            yStart = 0.30f + scrollYFrac * 0.7f,
            yCtrl1 = 0.48f + scrollYFrac * 0.9f,
            yCtrl2 = 0.08f + scrollYFrac * 0.5f,
            yEnd = 0.14f + scrollYFrac * 0.6f,
            phaseOffset = 3.6f + smoothCamX * 0.9f + smoothCamY * 1.65f,
            ampDp = 9f * audioBoost,
            baseWidthDp = 10f
        )
        drawSilkRibbon(
            canvas = canvas, w = w, h = zoneH, shader = ribbonShader4,
            yStart = 0.66f + scrollYFrac, yCtrl1 = 0.42f, yCtrl2 = 0.60f, yEnd = 0.34f,
            phaseOffset = 5.1f + smoothCamX - smoothCamY,
            ampDp = 8f * audioBoost, baseWidthDp = 8f
        )
        drawSilkRibbon(
            canvas = canvas, w = w, h = zoneH, shader = ribbonShader5,
            yStart = 0.18f, yCtrl1 = 0.44f + scrollYFrac, yCtrl2 = 0.26f, yEnd = 0.48f,
            phaseOffset = 2.7f - smoothCamX * 1.2f + smoothCamY,
            ampDp = 10f * audioBoost, baseWidthDp = 9f
        )

        // 3. Gentle drifting stardust sparkles with subtle parallax & note shimmer
        for (s in stars) {
            val t = phase * s.speed + s.phase
            val sx = w * s.xFrac + sin(t.toDouble()).toFloat() * s.driftX * density - camShiftX * 0.35f
            val sy = zoneH * s.yFrac + cos((t * 0.85f).toDouble()).toFloat() * s.driftY * density + camShiftY * 0.45f
            val vFade = verticalFade(sy / zoneH)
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

        // Build 260: плёнка внутри фона и в Canvas-пути, градиентом без края (до 0.48 альфы).
        if (!playerMode && filmSmooth > 0.01f) {
            val filmPaint = Paint().apply {
                shader = LinearGradient(0f, h * 0.08f, 0f, h,
                    intArrayOf(
                        ColorUtils.setAlphaComponent(0xFF07060F.toInt(), (filmSmooth * 42).toInt()),
                        ColorUtils.setAlphaComponent(0xFF07060F.toInt(), (filmSmooth * 122).toInt()),
                    ),
                    null, Shader.TileMode.CLAMP)
            }
            canvas.drawRect(0f, 0f, w, h, filmPaint)
        }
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

        // Build 253: ореол вокруг лент резко уже и прозрачнее — без дымного излучения.
        ribbonOuterPaint.shader = shader
        ribbonOuterPaint.strokeWidth = baseWidthDp * 1.5f * density
        ribbonOuterPaint.alpha = 14 // build 257: ореол слабее, перекрытия читаются
        canvas.drawPath(ribbonPath, ribbonOuterPaint)

        ribbonMidPaint.shader = shader
        ribbonMidPaint.strokeWidth = baseWidthDp * 1.05f * density
        ribbonMidPaint.alpha = 175
        canvas.drawPath(ribbonPath, ribbonMidPaint)

        // Пульсация самой спирали: толщина ядра дышит от баса и середины.
        val pulse = 1f + smoothBass * 0.45f + smoothMid * 0.20f
        ribbonCorePaint.shader = shader
        ribbonCorePaint.strokeWidth = (baseWidthDp * 0.28f * pulse).coerceAtLeast(1.8f) * density
        ribbonCorePaint.alpha = (215 + (smoothBass * 40f).toInt() + (smoothNote * 20f).toInt()).coerceIn(0, 255)
        canvas.drawPath(ribbonPath, ribbonCorePaint)
    }

    companion object {
        /** Небольшой цикл авроры, который лаунчер проигрывает локально. */
        internal fun widgetFrames(context: Context, cover: Bitmap?, frameCount: Int): List<Bitmap> {
            val colors = cover?.let { Images.auroraPalette(it) } ?: sharedCoverColors ?: TAB_PALETTES[0]
            val palette = visibleCoverPalette(colors)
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
                    playerMode = true, film = 0f, note = 0f,
                    col1R = colorR(palette[0]), col1G = colorG(palette[0]), col1B = colorB(palette[0]),
                    col2R = colorR(palette[1]), col2G = colorG(palette[1]), col2B = colorB(palette[1]),
                    col3R = colorR(palette[2]), col3G = colorG(palette[2]), col3B = colorB(palette[2]),
                    col4R = colorR(palette[3]), col4G = colorG(palette[3]), col4B = colorB(palette[3]),
                    col5R = colorR(palette[4]), col5G = colorG(palette[4]), col5B = colorB(palette[4]),
                    col6R = colorR(palette[5]), col6G = colorG(palette[5]), col6B = colorB(palette[5]),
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

        private var warmedUp = false
        /** Build 259: прогрев компиляции шейдера до первого видимого кадра. */
        fun warmUp(context: Context) {
            if (warmedUp) return; warmedUp = true
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || samsungDevice) return
            runCatching {
                val palette = visibleCoverPalette(sharedCoverColors ?: TAB_PALETTES[0])
                shaderWidgetFrames(palette, 256, 256, 2, 1f).forEach { it.recycle() }
            }
        }

        internal const val IDLE_BASS = 0.12f
        internal const val IDLE_MID = 0.10f
        internal const val IDLE_HIGH = 0.06f
        internal const val COVER_TINT_WEIGHT = 0.72f
        private const val TIME_WRAP_SEC = 10_000f

        private val TAB_PALETTES: Array<IntArray> = arrayOf(
            // 0 (Музыка): #8B5CF6, #E0115F, #00F5D4
            intArrayOf(Ui.VIOLET, 0xFFE0115F.toInt(), 0xFF00F5D4.toInt(), Ui.LAVENDER, Ui.VIOLET_SOFT, 0xFF9B97AC.toInt()),
            // 1 (Медиатека): #8B5CF6, #FF4D94, #38BDF8
            intArrayOf(Ui.VIOLET, Ui.PINK, 0xFF38BDF8.toInt(), Ui.LAVENDER, 0xFF67E8F9.toInt(), Ui.VIOLET_SOFT),
            // 2 (Инструменты): #6366F1, #D946EF, #2DD4BF
            intArrayOf(0xFF6366F1.toInt(), Ui.VIOLET_SOFT, 0xFF2DD4BF.toInt(), Ui.LAVENDER, Ui.VIOLET, 0xFF5EEAD4.toInt()),
            // 3 (Загрузки): #7C3AED, #F43F5E, #22D3EE
            intArrayOf(Ui.VIOLET_DEEP, 0xFFF43F5E.toInt(), 0xFF22D3EE.toInt(), Ui.LAVENDER, Ui.VIOLET, 0xFFFDA4AF.toInt()),
            // 4 (Настройки): #8B5CF6, #EC4899, #14B8A6
            intArrayOf(Ui.VIOLET, Ui.PINK, 0xFF14B8A6.toInt(), Ui.LAVENDER, Ui.VIOLET_SOFT, 0xFF5EEAD4.toInt())
        )

        private fun colorR(argb: Int): Float = ((argb ushr 16) and 0xFF) / 255f
        private fun colorG(argb: Int): Float = ((argb ushr 8) and 0xFF) / 255f
        private fun colorB(argb: Int): Float = (argb and 0xFF) / 255f

        // Shared global AuroraFlowState for seamless continuous flow across Main tabs & Player
        private val samsungDevice by lazy { Build.MANUFACTURER.equals("samsung",ignoreCase=true) }
        private var sharedFrameNanos=0L
        internal var sharedElapsedSec: Float = 12f // build 259: спираль не стартует из статичной позы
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
        internal var sharedCol4R: Float = colorR(TAB_PALETTES[0][3])
        internal var sharedCol4G: Float = colorG(TAB_PALETTES[0][3])
        internal var sharedCol4B: Float = colorB(TAB_PALETTES[0][3])
        internal var sharedCol5R: Float = colorR(TAB_PALETTES[0][4])
        internal var sharedCol5G: Float = colorG(TAB_PALETTES[0][4])
        internal var sharedCol5B: Float = colorB(TAB_PALETTES[0][4])
        internal var sharedCol6R: Float = colorR(TAB_PALETTES[0][5])
        internal var sharedCol6G: Float = colorG(TAB_PALETTES[0][5])
        internal var sharedCol6B: Float = colorB(TAB_PALETTES[0][5])
        internal var sharedCoverColors: IntArray? = null
        internal var sharedCoverVersion: Int = 0

        /** Главный цвет активной обложки для единой дизайн-системы [AuraDesign]. */
        fun primaryCoverColor(): Int = sharedCoverColors?.firstOrNull() ?: Ui.VIOLET

        /** Второй цвет активной обложки для градиентов и активных статусов. */
        fun secondaryCoverColor(): Int = sharedCoverColors?.getOrNull(1) ?: Ui.PINK

        /**
         * Обновляет общую палитру активного трека для всех экранов (Главная, Медиатека,
         * Инструменты, Загрузки, Настройки и Плеер).
         */
        fun setActiveCoverColors(c1: Int, c2: Int, c3: Int) =
            setActiveCoverColors(intArrayOf(c1, c2, c3))

        /** build 257: полная палитра (до шести цветов) для всех экранов. */
        fun setActiveCoverColors(colors: IntArray) {
            sharedCoverColors = visibleCoverPalette(colors)
            sharedCoverVersion++
            // Цветные подложки экранов перекрашиваются вместе с авророй.
            backdrops.removeAll { it.get() == null }
            backdrops.forEach { it.get()?.refreshPalette() }
        }

        private val backdrops = mutableListOf<java.lang.ref.WeakReference<AuraBackdropView>>()

        internal fun registerBackdrop(v: AuraBackdropView) {
            backdrops.removeAll { it.get() == null || it.get() === v }
            backdrops.add(java.lang.ref.WeakReference(v))
        }

        internal fun unregisterBackdrop(v: AuraBackdropView) {
            backdrops.removeAll { it.get() == null || it.get() === v }
        }

        /** Палитра подложки вкладки: обложка 72% + вкладка 28%, как у авроры. */
        internal fun backdropPalette(tabIndex: Int): IntArray {
            val tabPal = TAB_PALETTES[tabIndex.coerceIn(0, 4)]
            val cover = sharedCoverColors
            return if (cover != null && cover.size >= 3) blendPalettes(cover, tabPal, COVER_TINT_WEIGHT)
            else tabPal
        }

        /**
         * build 257: палитра до шести цветов. Раньше было три, и
         * ensureLushColor насильно насыщал любой цвет: белый прожектор с
         * обложки (чёрный чувак, красное вокруг, белый свет снизу)
         * превращался в фиолетовый, а спираль брала только чёрный+красный.
         * Теперь яркий малонасыщенный цвет остаётся мягким белым/серым
         * лучом, тёмный нейтральный — сероватым, цветов мало — добиваем
         * сероватым и фирменным фиолетовым (Ui-токены).
         */
        internal fun visibleCoverPalette(colors: IntArray): IntArray {
            val out = colors.take(6).map { c ->
                val r = (c ushr 16) and 0xFF; val g = (c ushr 8) and 0xFF; val b = c and 0xFF
                val mx = maxOf(r, g, b); val mn = minOf(r, g, b)
                when {
                    mx >= 150 && mx - mn < 45 -> 0xFFE8E6F2.toInt() // белый прожектор — мягкий белый луч
                    mx < 70 && mx - mn < 35 -> 0xFF9B97AC.toInt() // чёрный фон — сероватый луч, не дыра
                    else -> ensureLushColor(c, minSat = 0.38f)
                }
            }.toMutableList()
            val fill = intArrayOf(0xFF9B97AC.toInt(), Ui.VIOLET, Ui.LAVENDER, 0xFF6B7280.toInt(), Ui.VIOLET_SOFT)
            var i = 0
            while (out.size < 6) { out.add(fill[i % fill.size]); i++ }
            return out.toIntArray()
        }

        /** Смешивает два ARGB-цвета (weightA ∈ [0..1]) без зависимостей от Android-фреймворка. */
        internal fun blendArgb(cA: Int, cB: Int, weightA: Float): Int {
            val wA = weightA.coerceIn(0f, 1f)
            val wB = 1f - wA
            val r = (((cA ushr 16) and 0xFF) * wA + ((cB ushr 16) and 0xFF) * wB + 0.5f).toInt().coerceIn(0, 255)
            val g = (((cA ushr 8) and 0xFF) * wA + ((cB ushr 8) and 0xFF) * wB + 0.5f).toInt().coerceIn(0, 255)
            val b = ((cA and 0xFF) * wA + (cB and 0xFF) * wB + 0.5f).toInt().coerceIn(0, 255)
            return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }

        /** Смешивает палитру обложки (72%) и палитру вкладки (28%), все шесть цветов. */
        internal fun blendPalettes(cover: IntArray, tab: IntArray, coverWeight: Float = COVER_TINT_WEIGHT): IntArray =
            IntArray(6) { i ->
                blendArgb(
                    cover.getOrElse(i) { cover.lastOrNull() ?: Ui.VIOLET },
                    tab.getOrElse(i) { tab.lastOrNull() ?: Ui.VIOLET },
                    coverWeight,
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
            uniform float u_octaves;
            uniform float u_film;
            uniform float3 u_col1;
            uniform float3 u_col2;
            uniform float3 u_col3;
            uniform float3 u_col4;
            uniform float3 u_col5;
            uniform float3 u_col6;

            // build 257: цвет луча с потолком яркости. Раньше лучи
            // складывались аддитивно в один смешанный цвет и высветлялись
            // к белому: в обложке 5-9 цветов, в узоре белый + один, а
            // перекрытия лучей не читались (у Danil зрение минус десять).
            // Теперь каждый луч — свой цвет палитры, яркость ограничена,
            // оттенок сохраняется, белый луч остаётся мягким серо-белым.
            float3 rayColor(float3 c) {
                float mx = max(c.r, max(c.g, c.b));
                float cap = 0.82;
                return c * (cap / max(mx, cap));
            }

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
                // u_octaves: 3 с build 254 (дым слабый, спираль аналитическая).
                for (int i = 0; i < 5; i++) {
                    if (float(i) >= u_octaves) break;
                    value += amp * noise(p);
                    p = rot * p * 2.02;
                    amp *= 0.5;
                }
                // Нормировка: при 3 октавах яркость та же, что при 5.
                return value / max(1.0 - 2.0 * amp, 0.001);
            }

            half4 main(float2 fragCoord) {
                float2 safeRes = max(u_res, float2(1.0, 1.0));
                float2 uv = float2(fragCoord.x / safeRes.x, 1.0 - fragCoord.y / safeRes.y);
                float2 p = (float2(fragCoord.x, safeRes.y - fragCoord.y) - 0.5 * safeRes) / min(safeRes.x, safeRes.y);

                // Visceral bass kick depth zoom in full-screen player mode
                p *= (1.0 - u_bass * 0.14 * u_player_mode);

                // Build 256: ОДИН фон на весь экран. Слоя конечной высоты
                // больше нет, поэтому нечему давать серую полосу на границе.
                // Координаты сжимаем по вертикали, чтобы спираль жила в
                // верхней части экрана, а книзу внутри того же шейдера
                // плавно сходила в тёмный тон палитры.
                p.y *= mix(0.52, 1.0, u_player_mode);
                p.y -= (1.0 - u_player_mode) * 0.28;
                // Camera pan + scroll parallax (ход маленький, непрерывный)
                p += u_cam;

                // 100% singularity-free liquid smoke wake displacement (zero pinch, zero vortex)
                float2 toTouch = uv - u_touch;
                float g = exp(-dot(toTouch, toTouch) * 6.5) * u_touch_force;
                p -= u_drag * g * 0.48;

                float t = u_time * 0.62; // build 256: живая скорость, было 0.36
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
                float f = clamp((q.x + q.y + r.x + r.y) * 0.25, 0.0, 1.0); // build 259: пятый fbm убран, дым — след
                float smoke = smoothstep(0.18, 0.92, f);
                float body = smoothstep(0.05, 0.8, uv.y);
                smoke *= 1.0 + u_bass * body * 0.14;
                p.x += u_mid * 0.19 * sin(t * 2.3 + uv.y * 5.0);
                p.y += u_high * 0.105 * cos(uv.x * 6.0 - t * 1.8);

                // Infinite endless scroll ribbons: anchored vertically in viewport via smooth wave breathing,
                // while domain-warped smoke (p += u_cam) and ribbon wave phase travel infinitely with scroll!
                float scrollBreath = sin(u_cam.y * 0.75) * 0.10;
                float2 pRibbon = p - float2(u_cam.x, u_cam.y - scrollBreath);
                // Build 252: на главной спираль круче изгибается (наклон и частота выше),
                // в плеере прежний характер.
                float diag = pRibbon.y - pRibbon.x * mix(0.58, 0.52, u_player_mode);
                float midSway = u_mid * (0.14 + 0.20 * u_player_mode);
                float w1 = sin(p.x * mix(3.1, 2.9, u_player_mode) + t * 1.8 + u_cam.y * 1.25 + q.x * 2.2) * (mix(0.31, 0.27, u_player_mode) + u_bass * (0.16 + 0.14 * u_player_mode) + midSway * 0.45 + u_touch_force * 0.16);
                // Пульсация толщины: на басе лента заметно шире, а не дым вокруг неё.
                float wave1 = exp(-abs(diag - w1 + 0.08) * (mix(7.5, 8.0, u_player_mode) - u_bass * mix(3.0, 3.2, u_player_mode) - u_touch_force * 1.6));

                float w2 = cos(p.x * mix(4.0, 3.7, u_player_mode) - t * 1.5 - u_cam.y * 1.05 + r.y * 2.5) * (mix(0.27, 0.24, u_player_mode) + midSway + u_touch_force * 0.14);
                float wave2 = exp(-abs(diag - w2 - 0.14) * (mix(8.5, 9.0, u_player_mode) - u_high * mix(3.2, 3.4, u_player_mode) - u_touch_force * 1.8));
                // Третья, тонкая яркая жила между лентами: читаемый изгиб спирали, а не туман.
                // Build 253: жила теперь и в плеере — спираль фирменная фишка везде.
                float w3 = sin(p.x * 5.2 - t * 2.2 + r.x * 3.0) * 0.22;
                float wave3 = exp(-abs(diag - w3 - 0.02) * 11.0) * mix(1.0, 0.7, u_player_mode);

                // build 257: ещё два тонких луча — палитре из шести цветов
                // есть где развернуться, а не три ленты одним цветом.
                float w4 = cos(p.x * 6.1 + t * 1.7 + r.y * 2.0) * 0.19;
                float wave4 = exp(-abs(diag - w4 + 0.20) * 13.0);
                float w5 = sin(p.x * 4.4 - t * 1.25 + q.y * 2.6) * 0.25;
                float wave5 = exp(-abs(diag - w5 - 0.24) * 9.0);

                float ribbons = clamp(wave1 * 0.95 + wave2 * 0.85 + wave3 * 0.55, 0.0, 1.70);

                // Color composition
                float3 baseBg = float3(0.031, 0.027, 0.055);
                float scrollHue = 0.5 + 0.5 * sin(u_cam.y * 0.42);
                float3 smokeCol = mix(u_col1, u_col2, clamp(length(q) * 0.85 * (0.75 + 0.45 * scrollHue), 0.0, 1.0));
                smokeCol = mix(smokeCol, u_col3, clamp(r.x * r.y * 1.15 + u_high * 0.25 + (1.0 - scrollHue) * 0.18, 0.0, 1.0));

                float3 col = baseBg;
                // Дым — только след (build 254), цвета дыма приглушены тем же потолком.
                col += smokeCol * smoke * (mix(0.01, 0.016, u_player_mode) + u_bass * mix(0.006, 0.02, u_player_mode) + u_touch_force * mix(0.01, 0.02, u_player_mode) + g * mix(0.008, 0.016, u_player_mode));
                // Пульсация самой спирали в такт музыке + лёгкое дыхание.
                float pulse = 1.0 + u_bass * 0.38 + u_mid * 0.18 + u_high * 0.10 + 0.05 * sin(t * 2.6);
                float rayGain = pulse * (mix(1.08, 0.95, u_player_mode) + u_mid * (0.34 + 0.28 * u_player_mode) + u_high * (0.26 + 0.12 * u_player_mode) + u_touch_force * 0.48 + g * 0.18);
                // build 258: возврат силуэта build 256. В 257 лучи
                // накладывались mix-слоями с альфой до 0.92 по широким
                // exp-волнам — экран заливали плоские цветные пятна,
                // силуэт спирали пропадал («каша», отзыв Danil).
                // Теперь как в 256: аддитивные ленты на тёмном фоне,
                // между лучами остаётся темнота и изгиб читается.
                // Многоцветность 257 сохранена: у каждой ленты свой
                // цвет палитры, белый луч не красим в фиолетовый.
                // pow заостряет ядро ленты, хвост остаётся мягким.
                float g1 = pow(wave1, 3.0); // build 259: ядро уже, лучи не сливаются без белого/жёлтого
                float g2 = pow(wave2, 3.0);
                float g3 = pow(wave3, 1.35);
                float g4 = pow(wave4, 1.6);
                float g5 = pow(wave5, 1.6);
                col += u_col1 * g1 * 1.15 * rayGain;
                col += u_col2 * g2 * 1.0 * rayGain;
                col += u_col3 * g3 * 0.55 * rayGain;
                // Дополнительные цвета — тонкие акценты, не заливка.
                col += u_col4 * g4 * 0.30 * rayGain;
                col += u_col5 * g5 * 0.24 * rayGain;
                col += u_col6 * g4 * u_note * 0.35;
                // Build 259: синтетическое светлое ядро оттенка самой обложки —
                // граница луча видна и без белых/жёлтых тонов на обложке.
                col += mix(u_col1, vec3(1.0), 0.35) * pow(wave1, 7.0) * 0.5 * rayGain;
                col += mix(u_col2, vec3(1.0), 0.35) * pow(wave2, 7.0) * 0.5 * rayGain;
                // Свечение-ореол как в 256, слабый.
                float sheen = pow(clamp(ribbons * 0.55, 0.0, 1.0), 2.2);
                col += mix(u_col3, u_col2, 0.45) * sheen * (mix(0.05, 0.07, u_player_mode) + u_high * mix(0.06, 0.10, u_player_mode) + u_note * mix(0.15, 0.25, u_player_mode));
                col = col / (1.0 + col * mix(0.16, 0.42, u_player_mode));

                // Build 256: бесшовный бесконечный фон. Тёмный тон палитры —
                // непрерывная функция высоты экрана внутри того же шейдера:
                // сверху тон чуть заметнее, книзу сходит. Спираль растворяется
                // в него длинным smoothstep по всему экрану, отдельной
                // подложки и плёнки-прямоугольника нет — границе взяться неоткуда.
                float3 avgCol = (u_col1 + u_col2 + u_col3 + u_col4 + u_col5 + u_col6) / 6.0;
                float lumaAvg = dot(avgCol, float3(0.2126, 0.7152, 0.0722));
                float3 desat = mix(avgCol, float3(lumaAvg), 0.35);
                float toneStrength = mix(0.035, 0.085, uv.y);
                float3 tailCol = baseBg * (1.0 - toneStrength) + desat * toneStrength;
                float fade = smoothstep(mix(0.30, 0.0, u_player_mode), mix(0.82, 0.45, u_player_mode), uv.y);
                col = mix(tailCol, min(col, float3(1.0)), fade);
                // Плёнка читаемости внутри фона: сверху нет, книзу плавно
                // набирает силу по вкладке (u_film), края у неё нет.
                float filmAmt = u_film * 0.20 * smoothstep(0.85, 0.25, uv.y);
                col = mix(col, baseBg, filmAmt);

                // Compress only bright peaks. One multiplier keeps the artwork hue intact.
                float luma = dot(col, float3(0.2126, 0.7152, 0.0722));
                // Build 252: порог сжатия яркости на главной поднят (0.19/0.11 -> 0.42/0.30),
                // иначе спираль физически не могла стать ярче ~0.30 по светлоте.
                float knee = mix(0.42, 0.32, u_player_mode);
                float room = mix(0.30, 0.17, u_player_mode);
                float excess = max(luma - knee, 0.0);
                col *= (min(luma, knee) + room * excess / (room + excess)) / max(luma, 0.0001);
                return half4(half3(clamp(col, 0.0, 1.0)), 1.0);
            }
        """
    }
}

/**
 * Build 254: мягкий цветной градиент палитры обложки на весь экран под
 * контентом. Раньше ниже зоны спирали оставался просто чёрный экран
 * (отзыв Danil). Градиент статичный: шейдер пересобирается только при
 * смене палитры/размера, на кадр скролла не стоит ничего.
 */
class AuraBackdropView @JvmOverloads constructor(
    ctx: Context,
    attrs: AttributeSet? = null
) : View(ctx, attrs) {

    /** Вкладка, чью палитру несёт подложка (0 музыка … 4 настройки). */
    var tabIndex: Int = 0
        set(value) {
            if (field != value) {
                field = value
                refreshPalette()
            }
        }

    private val paint = Paint()
    private var palette: IntArray = CosmicAuroraHeaderView.backdropPalette(0)

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun refreshPalette() {
        palette = CosmicAuroraHeaderView.backdropPalette(tabIndex)
        rebuildShader(width, height)
        invalidate()
    }

    private fun rebuildShader(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        // Build 255: глубокий тёмный фон, палитра только лёгким тоном
        // (AuraTone), без розово-голубой заливки на яркой обложке.
        // Тон берётся от среднего цвета палитры, а не от одного яркого:
        // хвост спирали в шейдере тоже смешанный, иначе на границе слоя
        // подложка розовее хвоста и видна полоса (поймано рендером 255).
        val avg = CosmicAuroraHeaderView.blendArgb(
            CosmicAuroraHeaderView.blendArgb(palette[0], palette[1], 0.5f), palette[2], 0.67f
        )
        paint.shader = LinearGradient(
            0f, 0f, 0f, h.toFloat(),
            intArrayOf(
                AuraTone.tone(avg, AuraTone.STRENGTHS[0]),
                AuraTone.tone(avg, AuraTone.STRENGTHS[1]),
                AuraTone.tone(avg, AuraTone.STRENGTHS[2]),
                AuraTone.tone(avg, AuraTone.STRENGTHS[3])
            ),
            AuraTone.STOPS,
            Shader.TileMode.CLAMP
        )
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildShader(w, h)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        CosmicAuroraHeaderView.registerBackdrop(this)
        refreshPalette()
    }

    override fun onDetachedFromWindow() {
        CosmicAuroraHeaderView.unregisterBackdrop(this)
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        if (paint.shader == null) rebuildShader(width, height)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
    }
}

/**
 * Безрамочная светящаяся радиальная аура-подложка для неоновых иконок в XML и коде.
 * Цвет свечения можно задать через `glowColor` или в XML через `android:tag="#C084FC"`.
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
