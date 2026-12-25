package com.zagruzchik.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.media.audiofx.Visualizer
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.sin

/**
 * Режим визуализации вокруг винилового диска на экране «Сейчас играет».
 */
enum class VisualMode(val key: String, val label: String) {
    SMOKE("smoke", "Дым"),
    SPECTRUM("spectrum", "Спектр"),
    BOTH("both", "Дым + Спектр"),
    EDGE_GLOW("edge", "Края"),
    SMOKE_EDGE("smoke_edge", "Дым + Края");

    companion object {
        private const val PREFS = "soundaura_visual"
        private const val KEY_MODE = "visual_mode"

        fun currentMode(ctx: Context): VisualMode {
            val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_MODE, null)
            return fromKey(raw)
        }

        fun setMode(ctx: Context, mode: VisualMode) {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_MODE, mode.key)
                .apply()
        }

        internal fun fromKey(key: String?): VisualMode =
            values().firstOrNull { it.key == key } ?: SMOKE
    }
}

/**
 * Живой круговой аудио-визуализатор вокруг винилового диска:
 * - 48 радиальных светящихся полос с мягким ореолом и плавающими пиками
 * - Пульсирующее внешнее кольцо, реагирующее на энергию баса
 * - При наличии разрешения RECORD_AUDIO и валидного audioSessionId читает реальный FFT через Visualizer
 * - Без разрешения или на прошивках с отключённым Visualizer плавно синтезирует органичные волны
 *   (бас / середина / верх) через VSync postOnAnimation + SystemClock.uptimeMillis() (без ObjectAnimator).
 */
class SpectrumView @JvmOverloads constructor(
    ctx: Context,
    attrs: AttributeSet? = null,
) : View(ctx, attrs) {

    private var cx = 0f
    private var cy = 0f
    private var radius = 0f

    private var palette: IntArray = intArrayOf(Aura.VIOLET, Aura.ORCHID, Aura.PINK)
    private var playing = false
    private var audioSessionId = 0

    private val barValues = FloatArray(BAR_COUNT)
    private val barPeaks = FloatArray(BAR_COUNT)
    private val fftTargets = FloatArray(BAR_COUNT)
    @Volatile private var hasLiveFft = false
    @Volatile private var lastFftUptime = 0L

    private var visualizer: Visualizer? = null
    private var animClock = 0f
    private var lastFrameMs = 0L
    private var energyLevel = 0f
    private var bassEnergy = 0f
    private var frameScheduled = false

    private val visibleBounds = Rect()

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val peakPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }

    private val frameRunnable = Runnable {
        frameScheduled = false
        invalidate()
    }

    init {
        isClickable = false
        isFocusable = false
    }

    /** Якорь вокруг обложки/диска (центр и радиус в координатах этого слоя, как в SmokeView). */
    fun place(cx: Float, cy: Float, r: Float) {
        if (cx != this.cx || cy != this.cy || r != this.radius) {
            this.cx = cx
            this.cy = cy
            this.radius = r
            invalidate()
        }
    }

    /** Палитра лучей спектра (например, из обложки или цветов ауры). */
    fun setPalette(colors: IntArray) {
        if (colors.isEmpty()) return
        palette = colors.copyOf()
        invalidate()
    }

    fun setPlaying(playing: Boolean) {
        if (this.playing == playing) return
        this.playing = playing
        lastFrameMs = SystemClock.uptimeMillis()
        updateVisualizerState()
        if (playing) scheduleNextFrame() else invalidate()
    }

    fun setAudioSessionId(sessionId: Int) {
        if (this.audioSessionId == sessionId) return
        this.audioSessionId = sessionId
        releaseVisualizer()
        if (isAttachedToWindow && sessionId > 0) {
            attachVisualizer(sessionId)
        }
    }

    private fun hasRecordPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    private fun attachVisualizer(sessionId: Int) {
        if (sessionId <= 0 || !hasRecordPermission()) return
        runCatching {
            val v = Visualizer(sessionId).apply {
                val range = Visualizer.getCaptureSizeRange()
                captureSize = range[1].coerceAtMost(512).coerceAtLeast(range[0])
                setDataCaptureListener(
                    object : Visualizer.OnDataCaptureListener {
                        override fun onWaveFormDataCapture(
                            vis: Visualizer?,
                            waveform: ByteArray?,
                            samplingRate: Int,
                        ) = Unit

                        override fun onFftDataCapture(
                            vis: Visualizer?,
                            fft: ByteArray?,
                            samplingRate: Int,
                        ) {
                            if (fft == null || fft.size < 4) return
                            val mapped = fftToBars(fft, BAR_COUNT)
                            synchronized(fftTargets) {
                                System.arraycopy(mapped, 0, fftTargets, 0, BAR_COUNT)
                            }
                            lastFftUptime = SystemClock.uptimeMillis()
                            hasLiveFft = true
                        }
                    },
                    Visualizer.getMaxCaptureRate().coerceAtMost(20_000) / 2,
                    false,
                    true,
                )
                enabled = playing
            }
            visualizer = v
        }.onFailure {
            releaseVisualizer()
        }
    }

    private fun updateVisualizerState() {
        val v = visualizer
        if (v == null && playing && audioSessionId > 0 && isAttachedToWindow) {
            attachVisualizer(audioSessionId)
            return
        }
        if (v != null) {
            runCatching { v.enabled = playing }
        }
    }

    private fun releaseVisualizer() {
        val v = visualizer ?: return
        visualizer = null
        hasLiveFft = false
        runCatching { v.enabled = false }
        runCatching { v.release() }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (audioSessionId > 0) attachVisualizer(audioSessionId)
        if (playing) scheduleNextFrame()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(frameRunnable)
        frameScheduled = false
        releaseVisualizer()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        lastFrameMs = 0L
        if (isVisible) {
            updateVisualizerState()
            if (playing) scheduleNextFrame() else invalidate()
        } else {
            removeCallbacks(frameRunnable)
            frameScheduled = false
            runCatching { visualizer?.enabled = false }
        }
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        lastFrameMs = 0L
        if (hasWindowFocus && playing) scheduleNextFrame()
    }

    private fun scheduleNextFrame() {
        // Батарея: спектру хватает 30 fps, частота экрана (60-120) ему не нужна.
        if (!frameScheduled && isAttachedToWindow && isShown && hasWindowFocus()) {
            frameScheduled = true
            postDelayed(frameRunnable, 32L)
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (radius <= 0f || !isShown || windowVisibility != VISIBLE || !getLocalVisibleRect(visibleBounds)) return

        val now = SystemClock.uptimeMillis()
        val dt = if (lastFrameMs == 0L) 0.016f else minOf(64L, now - lastFrameMs) / 1000f
        lastFrameMs = now

        val targetEnergy = if (playing) 1f else 0f
        energyLevel += (targetEnergy - energyLevel) * minOf(1f, dt * if (playing) 5.5f else 4.0f)
        if (playing) animClock += dt

        val useLive = playing && hasLiveFft && (now - lastFftUptime) < 600L
        val targetBars = if (!playing) {
            null
        } else if (useLive) {
            FloatArray(BAR_COUNT).also { dst ->
                synchronized(fftTargets) { System.arraycopy(fftTargets, 0, dst, 0, BAR_COUNT) }
            }
        } else {
            syntheticBars(animClock, BAR_COUNT)
        }

        var sumBass = 0f
        var maxBar = 0f
        val riseLerp = minOf(1f, dt * 24f)
        val fallLerp = minOf(1f, dt * 8.5f)
        val peakFall = dt * 0.52f

        for (i in 0 until BAR_COUNT) {
            val target = if (targetBars != null) targetBars[i] else 0f
            val cur = barValues[i]
            val next = cur + (target - cur) * if (target > cur) riseLerp else fallLerp
            barValues[i] = next
            if (next >= barPeaks[i]) {
                barPeaks[i] = next
            } else {
                barPeaks[i] = (barPeaks[i] - peakFall).coerceAtLeast(next)
            }
            if (i < 8 || i >= BAR_COUNT - 8) sumBass += next
            if (next > maxBar) maxBar = next
        }
        val targetBass = (sumBass / 16f).coerceIn(0f, 1f)
        bassEnergy += (targetBass - bassEnergy) * minOf(1f, dt * 14f)

        val dp = resources.displayMetrics.density
        val innerR = radius * 1.045f
        val maxReach = minOf(
            radius * 0.36f,
            maxOf(dp * 12f, minOf(cx, width - cx, cy, height - cy) - innerR - dp * 6f),
        ).coerceAtLeast(dp * 8f)

        // 1. Внешнее пульсирующее кольцо вокруг диска
        val ringAlpha = ((0.14f + 0.34f * bassEnergy) * (0.28f + 0.72f * energyLevel) * 255f)
            .toInt().coerceIn(0, 255)
        if (ringAlpha > 2) {
            val ringR = innerR + dp * 3f + maxReach * (0.16f + 0.34f * bassEnergy)
            val ringColor = colorAt(0.25f)
            ringPaint.color = ColorUtils.setAlphaComponent(ringColor, ringAlpha / 2)
            ringPaint.strokeWidth = dp * (5.5f + 3f * bassEnergy)
            canvas.drawCircle(cx, cy, ringR, ringPaint)

            ringPaint.color = ColorUtils.setAlphaComponent(
                ColorUtils.blendARGB(ringColor, Color.WHITE, 0.35f),
                ringAlpha,
            )
            ringPaint.strokeWidth = dp * 1.5f
            canvas.drawCircle(cx, cy, ringR, ringPaint)
        }

        // 2. 48 радиальных светящихся полос + плавающие пики
        val barWidth = maxOf(dp * 2.4f, (2f * PI.toFloat() * innerR / BAR_COUNT) * 0.42f)
        glowPaint.strokeWidth = barWidth * 2.15f
        barPaint.strokeWidth = barWidth

        val baseLen = dp * 3.2f
        val angleStep = (2.0 * PI / BAR_COUNT).toFloat()

        for (i in 0 until BAR_COUNT) {
            val v = barValues[i]
            val p = barPeaks[i]
            val len = baseLen + maxReach * v * (0.18f + 0.82f * energyLevel)
            val angle = i * angleStep - (PI / 2.0).toFloat()
            val cosA = cos(angle)
            val sinA = sin(angle)

            val x0 = cx + cosA * innerR
            val y0 = cy + sinA * innerR
            val x1 = cx + cosA * (innerR + len)
            val y1 = cy + sinA * (innerR + len)

            val baseColor = colorAt(i.toFloat() / BAR_COUNT)
            val brightColor = ColorUtils.blendARGB(baseColor, Color.WHITE, (0.15f + 0.45f * v).coerceAtMost(0.65f))
            val alphaFactor = (0.25f + 0.75f * energyLevel) * (0.45f + 0.55f * v)

            // Мягкое свечение под лучом
            glowPaint.color = ColorUtils.setAlphaComponent(
                baseColor,
                (alphaFactor * 0.34f * 255f).toInt().coerceIn(0, 255),
            )
            canvas.drawLine(x0, y0, x1, y1, glowPaint)

            // Яркое ядро луча
            barPaint.color = ColorUtils.setAlphaComponent(
                brightColor,
                (alphaFactor * 0.94f * 255f).toInt().coerceIn(0, 255),
            )
            canvas.drawLine(x0, y0, x1, y1, barPaint)

            // Плавающий световой пик на верхушке активных полос
            if (p > 0.14f && energyLevel > 0.05f) {
                val peakR = innerR + baseLen + maxReach * p * (0.18f + 0.82f * energyLevel) + dp * 3.5f
                val px = cx + cosA * peakR
                val py = cy + sinA * peakR
                peakPaint.color = ColorUtils.setAlphaComponent(
                    ColorUtils.blendARGB(baseColor, Color.WHITE, 0.55f),
                    ((p * energyLevel * 0.85f) * 255f).toInt().coerceIn(0, 255),
                )
                canvas.drawCircle(px, py, barWidth * 0.44f, peakPaint)
            }
        }

        val stillSettling = maxBar > 0.008f || energyLevel > 0.01f
        if (hasWindowFocus() && (playing || stillSettling)) {
            scheduleNextFrame()
        }
    }

    private fun colorAt(fraction: Float): Int {
        val pal = palette
        if (pal.size == 1) return pal[0]
        val wrapped = ((fraction % 1f) + 1f) % 1f
        val scaled = wrapped * pal.size
        val idx0 = scaled.toInt() % pal.size
        val idx1 = (idx0 + 1) % pal.size
        val t = scaled - scaled.toInt()
        return ColorUtils.blendARGB(pal[idx0], pal[idx1], t)
    }

    companion object {
        const val BAR_COUNT = 48

        /**
         * Преобразует сырой массив FFT из android.media.audiofx.Visualizer в [barCount]
         * нормализованных значений 0..1 с зеркальной симметрией по кругу.
         */
        internal fun fftToBars(fft: ByteArray, barCount: Int = BAR_COUNT): FloatArray {
            val out = FloatArray(barCount.coerceAtLeast(1))
            val half = (barCount + 1) / 2
            val bins = (fft.size / 2).coerceAtLeast(1)
            for (i in 0 until half) {
                // Логарифмическая шкала частот: бас занимает больше видимых полос.
                val frac0 = i.toFloat() / half
                val frac1 = (i + 1).toFloat() / half
                val b0 = (1 + ((bins - 2) * (frac0 * frac0)).toInt()).coerceIn(1, bins - 1)
                val b1 = (1 + ((bins - 2) * (frac1 * frac1)).toInt()).coerceIn(b0, bins - 1)
                var magSum = 0f
                var count = 0
                for (b in b0..b1) {
                    val re = fft[2 * b].toFloat()
                    val im = if (2 * b + 1 < fft.size) fft[2 * b + 1].toFloat() else 0f
                    magSum += hypot(re, im)
                    count++
                }
                val avgMag = if (count > 0) magSum / count else 0f
                val norm = (ln(1f + avgMag) / ln(1f + 90f)).coerceIn(0f, 1f)
                out[i] = norm
                val mirror = barCount - 1 - i
                if (mirror in out.indices) out[mirror] = norm
            }
            return out
        }

        /**
         * Органичный процедурный спектр (бас + середина + верх) для работы без RECORD_AUDIO.
         */
        internal fun syntheticBars(timeSec: Float, barCount: Int = BAR_COUNT): FloatArray {
            val out = FloatArray(barCount.coerceAtLeast(1))
            val half = (barCount + 1) / 2
            val bassBeat = 0.5f + 0.5f * sin(timeSec * 3.7f) * sin(timeSec * 1.85f)
            val groove = 0.5f + 0.5f * sin(timeSec * 2.3f + 0.8f)

            for (i in 0 until half) {
                val normIdx = i.toFloat() / maxOf(1, half - 1)
                val bassWeight = (1f - normIdx * 1.35f).coerceIn(0f, 1f)
                val midWeight = (1f - abs(normIdx - 0.45f) * 2.1f).coerceIn(0f, 1f)
                val highWeight = ((normIdx - 0.5f) * 2f).coerceIn(0f, 1f)

                val bassWave = bassWeight * (0.35f + 0.65f * bassBeat) *
                    (0.75f + 0.25f * sin(timeSec * 5.2f + i * 0.42f))
                val midWave = midWeight * (0.28f + 0.58f * groove) *
                    (0.55f + 0.45f * sin(timeSec * 6.4f - i * 0.65f))
                val highWave = highWeight *
                    (0.22f + 0.55f * (0.5f + 0.5f * sin(timeSec * 9.1f + i * 1.15f)) *
                        (0.5f + 0.5f * cos(timeSec * 4.3f - i * 0.7f)))

                val v = (bassWave + midWave + highWave).coerceIn(0.06f, 0.96f)
                out[i] = v
                val mirror = barCount - 1 - i
                if (mirror in out.indices) out[mirror] = v
            }
            return out
        }
    }
}
