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
            playerModeAmount: Float,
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
                s.setFloatUniform("u_player_mode", playerModeAmount.coerceIn(0f, 1f))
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
     * Непрерывный прогресс камеры «Главная/Вкладка ↔ Плеер» (`0f..1f`):
     * единый шейдер плавно переезжает без перезагрузки и без второго экземпляра спирали.
     */
    var playerProgress: Float = 0f
        private set

    fun setPlayerProgress(progress: Float) {
        val next = progress.coerceIn(0f, 1f)
        if (abs(playerProgress - next) < 0.0005f) return
        val wasPlayer = playerProgress >= 0.5f
        playerProgress = next
        if ((next >= 0.5f) != wasPlayer && width > 0 && height > 0) {
            rebuildBottomFadeShader(height.toFloat())
        }
        invalidate()
    }

    /**
     * Полноэкранный режим плеера (совместимость со старыми вызовами):
     * переводит [playerProgress] в `0f` или `1f`.
     */
    var playerMode: Boolean
        get() = playerProgress >= 0.5f
        set(value) = setPlayerProgress(if (value) 1f else 0f)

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
        return if (cover != null && cover.size >= 3) {
            val weight = CameraFlowMath.effectiveCoverWeight(COVER_TINT_WEIGHT, playerProgress)
            blendPalettes(cover, tabPal, weight)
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

    /** Живое смешивание палитры спирали прямо под пальцем при свайпе карусели обложек. */
    fun setLivePaletteBlend(from: IntArray, to: IntArray, fraction: Float) {
        val blended = visibleCoverPalette(CameraFlowMath.blendPaletteColors(from, to, fraction))
        applyTargetPalette(blended)
        smoothCol1R = targetCol1R; smoothCol1G = targetCol1G; smoothCol1B = targetCol1B
        smoothCol2R = targetCol2R; smoothCol2G = targetCol2G; smoothCol2B = targetCol2B
        smoothCol3R = targetCol3R; smoothCol3G = targetCol3G; smoothCol3B = targetCol3B
        smoothCol4R = targetCol4R; smoothCol4G = targetCol4G; smoothCol4B = targetCol4B
        smoothCol5R = targetCol5R; smoothCol5G = targetCol5G; smoothCol5B = targetCol5B
        smoothCol6R = targetCol6R; smoothCol6G = targetCol6G; smoothCol6B = targetCol6B
        invalidate()
    }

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
                    camY = CameraFlowMath.cameraYShift(smoothCamY, playerProgress),
                    touchX = smoothTouchX,
                    touchY = smoothTouchY,
                    touchForce = smoothTouchForce,
                    dragX = smoothDragX,
                    dragY = smoothDragY,
                    playerModeAmount = playerProgress,
                    film = CameraFlowMath.effectiveFilm(filmSmooth, playerProgress),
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
                    playerModeAmount = 1f, film = 0f, note = 0f,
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
        internal const val AGSL_AURORA_SHADER: String = AuroraShaderSource.AGSL_AURORA_SHADER
    }
}

/**
 * Чистая JVM-математика непрерывной 2D-камеры «Главная/Вкладки ↔ Плеер» и живой
 * интерполяции палитры спирали при свайпе карусели обложек.
 */
internal object CameraFlowMath {
    fun effectiveFilm(tabFilm: Float, playerProgress: Float): Float =
        (tabFilm * (1f - playerProgress.coerceIn(0f, 1f))).coerceIn(0f, 1f)

    fun effectiveCoverWeight(baseWeight: Float, playerProgress: Float): Float =
        baseWeight + (1f - baseWeight) * playerProgress.coerceIn(0f, 1f)

    fun cameraYShift(scrollCamY: Float, playerProgress: Float): Float {
        val p = playerProgress.coerceIn(0f, 1f)
        return scrollCamY * (1f - p) - 0.18f * p
    }

    fun mainLayerScale(p: Float): Float = 1f - 0.045f * p.coerceIn(0f, 1f)

    fun mainLayerAlpha(p: Float): Float = (1f - p.coerceIn(0f, 1f)).coerceIn(0f, 1f)

    fun blendPaletteColors(from: IntArray, to: IntArray, fraction: Float): IntArray {
        val t = fraction.coerceIn(0f, 1f)
        val inv = 1f - t
        return IntArray(6) { i ->
            val c1 = from.getOrElse(i) { from.lastOrNull() ?: 0xFF8B5CF6.toInt() }
            val c2 = to.getOrElse(i) { to.lastOrNull() ?: c1 }
            val a = (((c1 ushr 24) and 0xFF) * inv + ((c2 ushr 24) and 0xFF) * t).toInt().coerceIn(0, 255)
            val r = (((c1 ushr 16) and 0xFF) * inv + ((c2 ushr 16) and 0xFF) * t).toInt().coerceIn(0, 255)
            val g = (((c1 ushr 8) and 0xFF) * inv + ((c2 ushr 8) and 0xFF) * t).toInt().coerceIn(0, 255)
            val b = ((c1 and 0xFF) * inv + (c2 and 0xFF) * t).toInt().coerceIn(0, 255)
            (a shl 24) or (r shl 16) or (g shl 8) or b
        }
    }
}

/** Чистый структурный штамп Главной: смена играющего трека НЕ вызывает `home.removeAllViews()`. */
internal object HomeStructureStamp {
    fun of(
        pinnedCount: Int,
        stationCount: Int,
        chartCount: Int,
        albumsCount: Int,
        releasesCount: Int,
        hasFavorites: Boolean,
        hasRecent: Boolean,
    ): String = "$pinnedCount|$stationCount|$chartCount|$albumsCount|$releasesCount|$hasFavorites|$hasRecent"
}
