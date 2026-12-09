package com.zagruzchik.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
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
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.sin

/**
 * Космическая неоновая аврора для верхней части экранов SoundAura:
 * - На API 33+ работает на GPU через [RuntimeShader] (AGSL Domain-Warping Smoke +
 *   SoundAura Ribbons) с плавной 60–120fps анимацией по [Choreographer] и живой реакцией
 *   на аудиоэнергию из [BeatSink.bandsNow] + защитой читаемости текста сверху и слева.
 * - На API 24–32 (и при любой ошибке компиляции шейдера) плавно откатывается на
 *   Canvas-аврору с неоновыми шёлковыми лентами и звёздными искрами.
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
            high: Float
        ): Shader? {
            val s = shader ?: return null
            if (failed) return null
            return runCatching {
                s.setFloatUniform("u_res", w, h)
                s.setFloatUniform("u_time", timeSec)
                s.setFloatUniform("u_bass", bass)
                s.setFloatUniform("u_mid", mid)
                s.setFloatUniform("u_high", high)
                s
            }.onFailure {
                failed = true
            }.getOrNull()
        }
    }

    private val density = resources.displayMetrics.density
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

    // Animation & audio-reactive state
    private var elapsedSec = 0f
    private var phase = 0f
    private var smoothBass = IDLE_BASS
    private var smoothMid = IDLE_MID
    private var smoothHigh = IDLE_HIGH
    private var running = false
    private var lastFrameNanos = 0L
    private var lastDrawNanos = 0L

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

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            if (!isAttachedToWindow || visibility != VISIBLE) {
                stopAnim()
                invalidate()
                return
            }

            // В eco-режиме плавно снижаем частоту обновлений (~30fps), не останавливая аврору
            val isEco = runCatching { BatteryEcoMode.isEcoActive(context) }.getOrDefault(false)
            if (isEco && lastDrawNanos != 0L && (frameTimeNanos - lastDrawNanos) < ECO_FRAME_INTERVAL_NANOS) {
                runCatching { Choreographer.getInstance().postFrameCallback(this) }
                return
            }
            lastDrawNanos = frameTimeNanos

            val dt = computeDeltaSeconds(lastFrameNanos, frameTimeNanos)
            lastFrameNanos = frameTimeNanos

            elapsedSec = (elapsedSec + dt) % TIME_WRAP_SEC
            phase = (phase + dt * 0.55f) % (200f * PI.toFloat())

            val bands = runCatching { BeatSink.bandsNow() }.getOrNull()
            val targetBass = if (bands != null && bands.size >= 3) bands[0].coerceIn(0f, 1f) else IDLE_BASS
            val targetMid = if (bands != null && bands.size >= 3) bands[1].coerceIn(0f, 1f) else IDLE_MID
            val targetHigh = if (bands != null && bands.size >= 3) bands[2].coerceIn(0f, 1f) else IDLE_HIGH

            val alpha = smoothingFactor(dt)
            smoothBass += (targetBass - smoothBass) * alpha
            smoothMid += (targetMid - smoothMid) * alpha
            smoothHigh += (targetHigh - smoothHigh) * alpha

            invalidate()
            runCatching { Choreographer.getInstance().postFrameCallback(this) }
        }
    }

    init {
        isClickable = false
        isFocusable = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            shaderRenderer = runCatching { AuroraShaderRenderer() }.getOrNull()
        }
    }

    private fun startAnim() {
        if (running || !isAttachedToWindow || visibility != VISIBLE) return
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

        poolVioletShader = RadialGradient(
            wf * 0.78f, hf * 0.14f, maxOf(wf * 0.62f, hf * 0.85f),
            intArrayOf(0x529D4EDD, 0x229D4EDD, 0x009D4EDD),
            floatArrayOf(0f, 0.48f, 1f),
            Shader.TileMode.CLAMP
        )
        poolMagentaShader = RadialGradient(
            wf * 0.92f, hf * 0.24f, maxOf(wf * 0.50f, hf * 0.72f),
            intArrayOf(0x4AE0115F, 0x1AE0115F, 0x00E0115F),
            floatArrayOf(0f, 0.50f, 1f),
            Shader.TileMode.CLAMP
        )
        poolCyanShader = RadialGradient(
            wf * 0.48f, hf * 0.06f, maxOf(wf * 0.42f, hf * 0.62f),
            intArrayOf(0x3600F5D4, 0x1200F5D4, 0x0000F5D4),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )

        ribbonShader1 = LinearGradient(
            wf * 0.08f, hf * 0.48f, wf * 1.05f, hf * 0.02f,
            intArrayOf(0x0000F5D4, 0xAA00F5D4.toInt(), 0xCC9D4EDD.toInt(), 0xCCE0115F.toInt(), 0x00E0115F),
            floatArrayOf(0f, 0.24f, 0.55f, 0.84f, 1f),
            Shader.TileMode.CLAMP
        )
        ribbonShader2 = LinearGradient(
            wf * 0.22f, hf * 0.62f, wf * 1.08f, hf * 0.12f,
            intArrayOf(0x009D4EDD, 0x999D4EDD.toInt(), 0xDCE0115F.toInt(), 0xBB00F5D4.toInt(), 0x0000F5D4),
            floatArrayOf(0f, 0.28f, 0.60f, 0.85f, 1f),
            Shader.TileMode.CLAMP
        )
        ribbonShader3 = LinearGradient(
            wf * 0.34f, hf * 0.34f, wf * 1.02f, hf * 0.04f,
            intArrayOf(0x00E0115F, 0x88E0115F.toInt(), 0xB800F5D4.toInt(), 0x009D4EDD),
            floatArrayOf(0f, 0.35f, 0.72f, 1f),
            Shader.TileMode.CLAMP
        )

        bottomFadeShader = LinearGradient(
            0f, hf * 0.56f, 0f, hf,
            intArrayOf(0x0008070E, 0x9908070E.toInt(), 0xFF08070E.toInt()),
            floatArrayOf(0f, 0.62f, 1f),
            Shader.TileMode.CLAMP
        )
        bottomFadePaint.shader = bottomFadeShader

        post { startAnim() }
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // GPU AGSL shader path on API 33+
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val renderer = shaderRenderer
            if (renderer != null && !renderer.failed) {
                val activeShader = renderer.prepare(
                    w = w,
                    h = h,
                    timeSec = elapsedSec,
                    bass = smoothBass,
                    mid = smoothMid,
                    high = smoothHigh
                )
                if (activeShader != null) {
                    shaderPaint.shader = activeShader
                    canvas.drawRect(0f, 0f, w, h, shaderPaint)
                    return
                }
            }
        }

        // Smooth Canvas fallback for API 24–32 (or if RuntimeShader failed)
        drawCanvasFallback(canvas, w, h)
    }

    private fun drawCanvasFallback(canvas: Canvas, w: Float, h: Float) {
        // 1. Soft atmospheric radial aura pools in the top-right cosmic sky
        glowPoolPaint.shader = poolVioletShader
        canvas.drawRect(0f, 0f, w, h, glowPoolPaint)

        glowPoolPaint.shader = poolMagentaShader
        canvas.drawRect(0f, 0f, w, h, glowPoolPaint)

        glowPoolPaint.shader = poolCyanShader
        canvas.drawRect(0f, 0f, w, h, glowPoolPaint)

        val audioBoost = 1f + smoothBass * 0.38f + smoothMid * 0.22f

        // 2. Flowing translucent multi-layered neon silk ribbons
        drawSilkRibbon(
            canvas = canvas,
            w = w,
            h = h,
            shader = ribbonShader1,
            yStart = 0.44f,
            yCtrl1 = 0.20f,
            yCtrl2 = 0.52f,
            yEnd = 0.08f,
            phaseOffset = 0f,
            ampDp = 12f * audioBoost,
            baseWidthDp = 15f
        )
        drawSilkRibbon(
            canvas = canvas,
            w = w,
            h = h,
            shader = ribbonShader2,
            yStart = 0.58f,
            yCtrl1 = 0.36f,
            yCtrl2 = 0.14f,
            yEnd = 0.24f,
            phaseOffset = 1.9f,
            ampDp = 14f * audioBoost,
            baseWidthDp = 18f
        )
        drawSilkRibbon(
            canvas = canvas,
            w = w,
            h = h,
            shader = ribbonShader3,
            yStart = 0.30f,
            yCtrl1 = 0.48f,
            yCtrl2 = 0.08f,
            yEnd = 0.14f,
            phaseOffset = 3.6f,
            ampDp = 9f * audioBoost,
            baseWidthDp = 10f
        )

        // 3. Gentle drifting stardust sparkles
        for (s in stars) {
            val t = phase * s.speed + s.phase
            val sx = w * s.xFrac + sin(t.toDouble()).toFloat() * s.driftX * density
            val sy = h * s.yFrac + cos((t * 0.85f).toDouble()).toFloat() * s.driftY * density
            val vFade = verticalFade(sy / h)
            if (vFade <= 0.01f) continue
            val twinkle = 0.35f + 0.65f * (0.5f + 0.5f * sin((t * 1.7f).toDouble()).toFloat())
            val alpha = (255f * twinkle * vFade).toInt().coerceIn(0, 255)
            val r = s.radiusDp * density

            starHaloPaint.color = ColorUtils.setAlphaComponent(s.color, (alpha * 0.28f).toInt())
            canvas.drawCircle(sx, sy, r * 3.1f, starHaloPaint)

            starPaint.color = ColorUtils.setAlphaComponent(s.color, alpha)
            canvas.drawCircle(sx, sy, r, starPaint)
        }

        // 4. Smooth dissolve into cosmic obsidian #08070E at bottom edge
        canvas.drawRect(0f, h * 0.55f, w, h, bottomFadePaint)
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
        val amp = ampDp * density
        val p1 = phase + phaseOffset
        val dy1 = sin(p1.toDouble()).toFloat() * amp
        val dy2 = cos((p1 * 0.8f + 1.1f).toDouble()).toFloat() * amp
        val dy3 = sin((p1 * 0.65f + 2.3f).toDouble()).toFloat() * amp * 0.7f

        ribbonPath.reset()
        ribbonPath.moveTo(w * 0.04f, h * yStart + dy1 * 0.45f)
        ribbonPath.cubicTo(
            w * 0.36f, h * yCtrl1 + dy1,
            w * 0.68f, h * yCtrl2 + dy2,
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
        ribbonCorePaint.alpha = 190
        canvas.drawPath(ribbonPath, ribbonCorePaint)
    }

    internal companion object {
        internal const val IDLE_BASS = 0.12f
        internal const val IDLE_MID = 0.10f
        internal const val IDLE_HIGH = 0.06f
        private const val TIME_WRAP_SEC = 10_000f
        private const val ECO_FRAME_INTERVAL_NANOS = 33_000_000L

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

        /**
         * AGSL-порт шейдера Domain-Warping Smoke + SoundAura Ribbons (API 33+).
         * Координаты `uv` и `p` инвертированы по Y относительно `fragCoord`, чтобы ленты
         * уходили вверх-вправо и мягко растворялись в `#08070E` к нижней границе (`uv.y -> 0`),
         * а верхняя панель и левые заголовки всегда сохраняли высокую читаемость.
         */
        internal const val AGSL_AURORA_SHADER: String = """
            uniform float2 u_res;
            uniform float u_time;
            uniform float u_bass;
            uniform float u_mid;
            uniform float u_high;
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

                float t = u_time * 0.25;

                // Domain-warping smoke
                float2 q = float2(
                    fbm(p * 1.4 + float2(0.0, t * 0.6)),
                    fbm(p * 1.4 + float2(5.2, 1.3 - t * 0.5))
                );
                float2 r = float2(
                    fbm(p * 1.6 + 3.2 * q + float2(1.7 + u_bass * 0.45, 9.2 + t * 0.4)),
                    fbm(p * 1.6 + 3.2 * q + float2(8.3 - t * 0.35, 2.8 + u_mid * 0.35))
                );
                float f = fbm(p * 1.5 + 2.6 * r);
                float smoke = smoothstep(0.18, 0.92, f);

                // SoundAura silk ribbons sweeping upward-right
                float diag = p.y - p.x * 0.42;
                float w1 = sin(p.x * 2.4 + t * 1.8 + q.x * 2.2) * (0.18 + u_bass * 0.14);
                float wave1 = exp(-abs(diag - w1 + 0.08) * (7.5 - u_bass * 2.0));

                float w2 = cos(p.x * 3.1 - t * 1.5 + r.y * 2.5) * (0.15 + u_mid * 0.12);
                float wave2 = exp(-abs(diag - w2 - 0.14) * (9.0 - u_high * 2.4));

                float ribbons = clamp(wave1 * 0.85 + wave2 * 0.72, 0.0, 1.35);

                // Color composition
                float3 baseBg = float3(0.031, 0.027, 0.055);
                float3 smokeCol = mix(u_col1, u_col2, clamp(length(q) * 0.85, 0.0, 1.0));
                smokeCol = mix(smokeCol, u_col3, clamp(r.x * r.y * 1.15 + u_high * 0.25, 0.0, 1.0));

                float3 ribbonCol = mix(u_col2, u_col3, smoothstep(-0.6, 0.8, p.x + wave2 * 0.5));
                ribbonCol = mix(u_col1, ribbonCol, 0.65);

                float3 col = baseBg;
                col += smokeCol * smoke * (0.42 + u_bass * 0.22);
                col += ribbonCol * ribbons * (0.55 + u_mid * 0.25 + u_high * 0.18);

                float core = clamp(wave1 * wave2 * 1.6, 0.0, 1.0);
                col += float3(1.0, 0.92, 1.0) * core * core * (0.35 + u_high * 0.25);

                // Bottom fade into #08070E + top/left readability protection
                float fade = smoothstep(0.0, 0.48, uv.y);
                float topSafe = smoothstep(0.0, 0.32, fragCoord.y / max(u_res.y, 1.0));
                float leftSafe = mix(0.45, 0.92, smoothstep(0.0, 0.72, uv.x));
                col = mix(baseBg, min(col, float3(0.76)), fade * leftSafe * mix(0.55, 1.0, topSafe));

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
