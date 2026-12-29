package com.zagruzchik.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.AttributeSet
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.round

/** Кривая эквалайзера: 5 или 10 точек, тянутся пальцем вверх-вниз; линия и заливка — от обложки. */
class EqCurveView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    var gains = FloatArray(5)
        set(v) { field = v.copyOf(); invalidate() }
    var onChange: ((FloatArray, Boolean) -> Unit)? = null // (кривая, отпустили ли палец)
    var active = true
        set(v) { field = v; invalidate() }

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = ctx.dp(3).toFloat(); strokeCap = Paint.Cap.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = ctx.dp(1).toFloat(); color = 0x1FFFFFFF }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    // Zero-alloc кэши геометрии и градиентов для 120 Гц перерисовки без мусора в GC.
    private val curvePath = Path()
    private val areaPath = Path()
    private val gridLines = floatArrayOf(-AudioFx.MAX_DB, 0f, AudioFx.MAX_DB)
    private var cachedShaderW = -1
    private var cachedShaderH = -1
    private var cachedC1 = 0
    private var cachedC2 = 0
    private var cachedC3 = 0
    private var cachedActive = false
    private var drag = -1

    private fun count(): Int = gains.size.coerceAtLeast(2)
    private fun x(i: Int) = paddingLeft + (width - paddingLeft - paddingRight) * (i / (count() - 1).toFloat())
    private fun y(db: Float) = paddingTop + (height - paddingTop - paddingBottom) * (0.5f - db / (2 * AudioFx.MAX_DB))
    private fun db(y: Float) = ((0.5f - (y - paddingTop) / (height - paddingTop - paddingBottom).toFloat()) * 2 * AudioFx.MAX_DB).coerceIn(-AudioFx.MAX_DB, AudioFx.MAX_DB)

    init { val p = ctx.dp(18); setPadding(p, p, p, p) }

    override fun onDraw(c: Canvas) {
        val n = gains.size
        if (n < 2) return
        val pl = paddingLeft.toFloat()
        val pr = (width - paddingRight).toFloat()
        val pt = paddingTop.toFloat()
        val pb = (height - paddingBottom).toFloat()
        for (g in gridLines) c.drawLine(pl, y(g), pr, y(g), grid)
        for (i in 0 until n) c.drawLine(x(i), pt, x(i), pb, grid)
        // Плавная кривая через точки (кубические сплайны по середине отрезков) без аллокаций Path.
        curvePath.reset()
        curvePath.moveTo(x(0), y(gains[0]))
        for (i in 0 until n - 1) {
            val mx = (x(i) + x(i + 1)) / 2
            curvePath.cubicTo(mx, y(gains[i]), mx, y(gains[i + 1]), x(i + 1), y(gains[i + 1]))
        }
        val c1 = AuraDesign.accent(context); val c2 = AuraDesign.coverTone(context, 3); val c3 = AuraDesign.accent2(context)
        val alpha = if (active) 255 else 90
        if (width != cachedShaderW || height != cachedShaderH ||
            c1 != cachedC1 || c2 != cachedC2 || c3 != cachedC3 || active != cachedActive
        ) {
            cachedShaderW = width; cachedShaderH = height
            cachedC1 = c1; cachedC2 = c2; cachedC3 = c3; cachedActive = active
            line.shader = LinearGradient(0f, 0f, width.toFloat(), 0f, intArrayOf(c1, c2, c3), null, Shader.TileMode.CLAMP)
            fill.shader = LinearGradient(0f, pt, 0f, pb,
                intArrayOf(androidx.core.graphics.ColorUtils.setAlphaComponent(c2, if (active) 0x66 else 0x22), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
        }
        line.alpha = alpha
        areaPath.set(curvePath)
        areaPath.lineTo(x(n - 1), pb)
        areaPath.lineTo(x(0), pb)
        areaPath.close()
        c.drawPath(areaPath, fill)
        c.drawPath(curvePath, line)
        val baseR = if (n > 6) 6 else 8
        val dragR = if (n > 6) 9 else 11
        for (i in 0 until n) {
            dot.color = if (i == drag) AuraDesign.readableAccent(context) else Color.WHITE
            dot.alpha = alpha
            c.drawCircle(x(i), y(gains[i]), context.dp(if (i == drag) dragR else baseR).toFloat(), dot)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val n = gains.size
        if (n < 2) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                drag = (0 until n).minByOrNull { abs(x(it) - e.x) } ?: -1
                parent?.requestDisallowInterceptTouchEvent(true)
                if (drag in gains.indices) { gains[drag] = db(e.y); invalidate(); onChange?.invoke(gains.copyOf(), false) }
            }
            MotionEvent.ACTION_MOVE -> if (drag in gains.indices) { gains[drag] = db(e.y); invalidate(); onChange?.invoke(gains.copyOf(), false) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { drag = -1; invalidate(); onChange?.invoke(gains.copyOf(), true) }
        }
        return true
    }
}

/**
 * Единый аудиоцентр SoundAura:
 * кривая эквалайзера, эффекты звучания (Slowed/Nightcore/8D + тонкая настройка скорости/тона + караоке-минус),
 * пресеты, бас/3D, плавные переходы (кроссфейд) и системные улучшения звука.
 */
class EqualizerActivity : AppCompatActivity() {
    private var auroraHeader: CosmicAuroraHeaderView? = null
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private lateinit var curve: EqCurveView
    private lateinit var soundModeRow: TextView
    private lateinit var tuneCard: LinearLayout
    private lateinit var speedValueText: TextView
    private lateinit var pitchValueText: TextView
    private lateinit var speedSlider: Slider
    private lateinit var pitchSlider: Slider
    private lateinit var presets: TextView
    private lateinit var crossfadeRow: TextView
    private val eqDrums = mutableListOf<EqDrumView>()
    private lateinit var labelsRow: LinearLayout
    private lateinit var drumsHost: FrameLayout
    private lateinit var bandPill5: TextView
    private lateinit var bandPill10: TextView
    private var renderedBandCount = 0
    private lateinit var bass: Slider
    private lateinit var virt: Slider
    private lateinit var sw: MaterialSwitch
    private lateinit var presetName: TextView
    private var selectedSoundMode: SoundModes.Mode = SoundModes.Mode.NORMAL
    private var updatingTuneSliders = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            runCatching {
                overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
                overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
            }
        } else {
            @Suppress("DEPRECATION")
            runCatching { overridePendingTransition(0, 0) }
            Unit
        }
        val onSurface = COSMIC_ON_SURFACE
        val muted = COSMIC_MUTED
        val fontSemibold = ResourcesCompat.getFont(this, R.font.onest_semibold)
        val fontMedium = ResourcesCompat.getFont(this, R.font.onest_medium)
        val fontRegular = ResourcesCompat.getFont(this, R.font.onest_regular)

        selectedSoundMode = SoundModes.current().takeIf { it != SoundModes.Mode.NORMAL } ?: SoundModes.savedMode(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(28))
            setBackgroundColor(Color.TRANSPARENT)
        }
        // MiniBar добавляет нижний отступ для контента, поэтому сверху учитываем только статус-бар.
        AuraDesign.applySystemBarsPadding(root, applyTop = true, applyBottom = false)

        fun toggle(title: String, hint: String, checked: Boolean, onChange: (Boolean) -> Unit) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(8), 0, dp(8))
            }
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            col.addView(TextView(this).apply {
                text = title; textSize = 16f; setTextColor(onSurface); typeface = fontRegular
            })
            if (hint.isNotBlank()) col.addView(TextView(this).apply {
                text = hint; textSize = 13f; setTextColor(muted); typeface = fontRegular
                setPadding(0, dp(2), dp(12), 0)
            })
            row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(MaterialSwitch(this).apply {
                contentDescription = title
                isChecked = checked
                setOnCheckedChangeListener { _, on -> onChange(on) }
            })
            root.addView(row)
        }

        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(ImageButton(this).apply {
            setImageResource(R.drawable.ic_arrow_back); setColorFilter(AuraDesign.TEXT_PRIMARY)
            setBackgroundResource(R.drawable.bg_glass_circle)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
            contentDescription = "Назад"; setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        head.addView(TextView(this).apply {
            text = "Эквалайзер"; textSize = 24f; setTextColor(onSurface)
            typeface = ResourcesCompat.getFont(this@EqualizerActivity, R.font.onest_bold)
            setShadowLayer(dp(4).toFloat(), 0f, dp(1).toFloat(), 0xF006040D.toInt())
            setPadding(dp(14), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        sw = MaterialSwitch(this).apply { contentDescription = "Включить эквалайзер" }
        head.addView(sw)
        root.addView(head)

        presetName = TextView(this).apply { textSize = 14f; setTextColor(muted); setPadding(0, dp(14), 0, dp(4)) }
        root.addView(presetName)

        // Живой статус аудиотракта (LavaSR / SoundRestore / Limiter) в единой системе AuraDesign.
        val chainCard = AuraDesign.groupContainer(this).apply {
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        val chainTitle = TextView(this).apply {
            text = "Аудиотракт 32-bit float · MasteringLimiter -0.3 dBFS"
            textSize = 13.5f
            setTextColor(AuraDesign.TEXT_PRIMARY)
            typeface = fontSemibold
        }
        val chainSub = TextView(this).apply {
            val lavaTxt = when {
                LiveUpscale.isCurrentSourceLossless -> "LavaSR: обход (lossless)"
                LiveUpscale.isActivelyUpscaling -> "LavaSR: активен (${LiveUpscale.processedWindows} окон)"
                LiveUpscale.mode == LiveUpscale.Mode.OFF -> "LavaSR: выключен"
                else -> "LavaSR: ${LiveUpscale.statusForUi()}"
            }
            text = "$lavaTxt · SoundRestore: ${SoundRestore.mode.label}"
            textSize = 12.5f
            setTextColor(AuraDesign.readableAccent(this@EqualizerActivity))
            typeface = fontMedium
            setPadding(0, dp(2), 0, 0)
        }
        chainCard.addView(chainTitle)
        chainCard.addView(chainSub)
        root.addView(chainCard, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8)
            bottomMargin = dp(4)
        })

        // Переключатель 5 полос / 10 полос (пилюли AuraDesign, мин. высота 48dp).
        val modeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(2))
        }
        fun makeBandPill(label: String, enable10: Boolean): TextView = TextView(this).apply {
            text = label
            textSize = 14f
            typeface = fontSemibold
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            setPadding(dp(18), dp(10), dp(18), dp(10))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                AudioFx.setBandMode10(this@EqualizerActivity, enable10)
                render()
            }
        }
        bandPill5 = makeBandPill("5 полос", enable10 = false)
        bandPill10 = makeBandPill("10 полос", enable10 = true)
        modeRow.addView(bandPill5, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(8)
        })
        modeRow.addView(bandPill10, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(modeRow)

        curve = EqCurveView(this).apply {
            background = AuraDesign.glassCard(this@EqualizerActivity, AuraDesign.RADIUS_CARD, AuraDesign.SURFACE_GLASS, AuraDesign.STROKE_SUBTLE, 1f)
        }
        root.addView(curve, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(220)).apply { topMargin = dp(6) })
        labelsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(4), dp(6), dp(4), 0) }
        root.addView(labelsRow)

        // Точные барабаны полос: кривая выше — обзор, барабан — шаг ровно 0,5 дБ.
        root.addView(TextView(this).apply {
            text = "Полосы"
            textSize = 13f; setTextColor(muted); typeface = fontRegular
            setPadding(0, dp(12), 0, dp(2))
        })
        drumsHost = FrameLayout(this)
        root.addView(drumsHost, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // ---- Эффекты звучания (Unified Audio Center) ----
        root.addView(TextView(this, null, 0, R.style.SectionTitle).apply {
            text = "Эффекты звучания"
            setPadding(0, dp(14), 0, dp(8))
        })
        soundModeRow = choiceRow()
        root.addView(soundModeRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // ---- Карточка «Тонкая настройка эффекта» (видима при режиме != NORMAL) ----
        tuneCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(12))
            background = AuraDesign.glassCard(this@EqualizerActivity, AuraDesign.RADIUS_CARD, AuraDesign.SURFACE_GLASS, AuraDesign.STROKE_SUBTLE, 1f)
        }
        val tuneHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        tuneHeader.addView(TextView(this).apply {
            text = "Тонкая настройка эффекта"
            textSize = 15f
            setTextColor(onSurface)
            typeface = fontSemibold
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val resetBtn = TextView(this).apply {
            text = "Сбросить"
            textSize = 13f
            setTextColor(Color.WHITE)
            typeface = fontSemibold
            gravity = Gravity.CENTER
            minHeight = dp(40)
            isClickable = true
            isFocusable = true
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = AuraDesign.rippleCard(this@EqualizerActivity, AuraDesign.RADIUS_PILL, 0x26FFFFFF, AuraDesign.STROKE_SUBTLE)
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                val mode = activeTuneMode()
                if (mode != SoundModes.Mode.NORMAL) {
                    Playback.controller(this@EqualizerActivity) { c ->
                        SoundModes.resetCustom(this@EqualizerActivity, c, mode)
                        renderEffectTuning()
                    }
                    SoundModes.resetCustom(this@EqualizerActivity, null, mode)
                    renderEffectTuning()
                }
            }
        }
        tuneHeader.addView(resetBtn)
        tuneCard.addView(tuneHeader)

        fun labeledRow(label: String): TextView {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(10), 0, 0)
            }
            row.addView(TextView(this).apply {
                text = label
                textSize = 13.5f
                setTextColor(muted)
                typeface = fontRegular
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val valTv = TextView(this).apply {
                textSize = 13.5f
                setTextColor(onSurface)
                typeface = fontSemibold
            }
            row.addView(valTv)
            tuneCard.addView(row)
            return valTv
        }

        val activeTint = ColorStateList.valueOf(AuraColors.c2(this))
        val thumbTint = ColorStateList.valueOf(Color.WHITE)

        speedValueText = labeledRow("Скорость")
        speedSlider = Slider(this).apply {
            valueFrom = 0.65f
            valueTo = 1.45f
            stepSize = 0f // шаг 0.02 применяется вручную, чтобы избежать IllegalStateException при дефолте 1.22×
            isTickVisible = false
            trackActiveTintList = activeTint
            thumbTintList = thumbTint
            contentDescription = "Скорость эффекта"
            setLabelFormatter { formatMultiplier(snapStep02(it, 0.65f, 1.45f)) }
            addOnChangeListener { _, value, fromUser ->
                if (updatingTuneSliders || !fromUser) return@addOnChangeListener
                val snapped = SoundModes.clampSpeed(snapStep02(value, 0.65f, 1.45f))
                speedValueText.text = formatMultiplier(snapped)
                val mode = activeTuneMode()
                if (mode != SoundModes.Mode.NORMAL) {
                    Playback.controller(this@EqualizerActivity) { c ->
                        SoundModes.setCustomSpeed(this@EqualizerActivity, c, mode, snapped)
                    }
                }
            }
        }
        tuneCard.addView(speedSlider)

        pitchValueText = labeledRow("Высота тона")
        pitchSlider = Slider(this).apply {
            valueFrom = 0.70f
            valueTo = 1.35f
            stepSize = 0f // шаг 0.02 применяется вручную, чтобы (1.35 - 0.70) не вызывал ошибку валидации Slider
            isTickVisible = false
            trackActiveTintList = activeTint
            thumbTintList = thumbTint
            contentDescription = "Высота тона эффекта"
            setLabelFormatter { formatMultiplier(snapStep02(it, 0.70f, 1.35f)) }
            addOnChangeListener { _, value, fromUser ->
                if (updatingTuneSliders || !fromUser) return@addOnChangeListener
                val snapped = SoundModes.clampPitch(snapStep02(value, 0.70f, 1.35f))
                pitchValueText.text = formatMultiplier(snapped)
                val mode = activeTuneMode()
                if (mode != SoundModes.Mode.NORMAL) {
                    Playback.controller(this@EqualizerActivity) { c ->
                        SoundModes.setCustomPitch(this@EqualizerActivity, c, mode, snapped)
                    }
                }
            }
        }
        tuneCard.addView(pitchSlider)

        root.addView(tuneCard, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(10)
            bottomMargin = dp(4)
        })

        toggle(
            title = "Приглушить вокал (Караоке-минус)",
            hint = "",
            checked = SoundModes.isVocalReduce(),
        ) { checked ->
            SoundModes.setVocalReduce(this, checked)
        }

        // ---- Пресеты ----
        root.addView(TextView(this, null, 0, R.style.SectionTitle).apply {
            text = "Пресеты"
            setPadding(0, dp(6), 0, dp(8))
        })
        root.addView(
            AuraDesign.pillButton(this, "Импорт AutoEq · наушники", R.drawable.ic_headphones, active = true) {
                AutoEqImport.show(this@EqualizerActivity) { render() }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
            }
        )
        presets = choiceRow()
        root.addView(presets, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        fun slider(title: String): Slider {
            root.addView(TextView(this, null, 0, R.style.SectionTitle).apply { text = title })
            return Slider(this).apply {
                valueFrom = 0f; valueTo = 1000f; stepSize = 50f; isTickVisible = false
                trackActiveTintList = activeTint
                thumbTintList = thumbTint
                setLabelFormatter { "${(it / 10).toInt()}%" }
            }.also { root.addView(it) }
        }
        bass = slider("Усиление баса")
        virt = slider("Объём (3D-звук)")

        val advancedStart = root.childCount
        // ---- Звук: кроссфейд, Smart Gapless, громкость, верхи ----
        root.addView(TextView(this, null, 0, R.style.SectionTitle).apply { text = "Звук" })

        root.addView(TextView(this).apply {
            text = "Плавные переходы (Кроссфейд)"
            textSize = 16f
            setTextColor(onSurface)
            typeface = fontRegular
            setPadding(0, dp(4), 0, 0)
        })
        crossfadeRow = choiceRow()
        root.addView(crossfadeRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(8)
        })

        toggle(
            title = "Умная обрезка тишины (Smart Gapless)",
            hint = "",
            checked = AudioFx.skipSilence(this),
        ) { AudioFx.setSkipSilence(this, it) }

        root.addView(TextView(this).apply {
            text = "Усиление тихих записей"
            textSize = 16f
            setTextColor(onSurface)
            setPadding(0, dp(8), 0, 0)
        })
        val boostAvailable = AudioFx.quietBoostAvailable()
        root.addView(TextView(this).apply {
            text = if (boostAvailable) "До +3 дБ" else "Недоступно на этом устройстве"
            textSize = 13f
            setTextColor(muted)
        })
        root.addView(Slider(this).apply {
            valueFrom = 0f
            valueTo = AudioFx.MAX_QUIET_BOOST_DB.toFloat()
            stepSize = 1f
            value = AudioFx.quietBoost(this@EqualizerActivity).toFloat()
            isEnabled = boostAvailable
            contentDescription = "Усиление тихих записей"
            setLabelFormatter { if (it == 0f) "Выключено" else "+${it.toInt()} дБ" }
            addOnChangeListener { _, value, fromUser ->
                if (fromUser) AudioFx.setQuietBoost(this@EqualizerActivity, value.toInt())
            }
        })

        val gainPrefs = getSharedPreferences("app",0)
        toggle("ReplayGain", "",
            gainPrefs.getBoolean("fx_replay_gain",false)) {
            gainPrefs.edit().putBoolean("fx_replay_gain",it).apply()
            AudioFx.apply(this)
        }
        toggle("Громкость альбома", "",
            gainPrefs.getBoolean("fx_album_gain",false)) {
            gainPrefs.edit().putBoolean("fx_album_gain",it).apply()
            AudioFx.apply(this)
        }
        toggle("Без обработки", "", AudioFx.bypass(this)) { AudioFx.setBypass(this, it) }
        toggle("Выравнивание громкости", "", AudioFx.leveling(this)) { AudioFx.setLeveling(this, it) }
        toggle("Защита от перегруза", "", AudioFx.protectPeaks(this)) { AudioFx.setProtectPeaks(this, it) }

        root.addView(TextView(this).apply { text = "Яркость высоких частот"; textSize = 16f; setTextColor(onSurface); setPadding(0, dp(10), 0, 0) })
        val exLevels = listOf("Выключено", "Легко", "Сильнее")
        val exRow = choiceRow()
        fun drawEx() {
            val active = AudioFx.exciter(this).coerceIn(exLevels.indices)
            bindChoice(exRow, "Высокие частоты", exLevels, active) { index ->
                AudioFx.setExciter(this, index)
                drawEx()
            }
        }
        drawEx()
        root.addView(exRow)
        val advanced = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        while (root.childCount > advancedStart) {
            val item = root.getChildAt(advancedStart)
            root.removeViewAt(advancedStart)
            advanced.addView(item)
        }
        val advancedButton = choiceRow().apply {
            text = "Дополнительные настройки  +"
            setOnClickListener {
                val open = advanced.visibility == View.VISIBLE
                advanced.visibility = if (open) View.GONE else View.VISIBLE
                text = if (open) "Дополнительные настройки  +" else "Дополнительные настройки  −"
            }
        }
        root.addView(AuraDesign.groupLabel(this, "Дополнительно"))
        val advGroup = AuraDesign.groupContainer(this).apply {
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        advGroup.addView(choiceRow().apply {
            text = "Параметрический EQ  ·  AutoEq  ›"
            setOnClickListener { Parametric.show(this@EqualizerActivity) { render() } }
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        advGroup.addView(advancedButton, LinearLayout.LayoutParams(-1, -2))
        advGroup.addView(advanced, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        root.addView(advGroup)
        val container = FrameLayout(this).apply {
            setBackgroundColor(0xFF08070E.toInt())
        }
        // Build 254: цветной градиент палитры вместо чёрного низа + плёнка
        // читаемости чуть сильнее — экран текстовый, баланс в пользу текста.
        val aurora = CosmicAuroraHeaderView(this).also { auroraHeader = it; it.setFilmStrength(0.8f) }
        val activeCover = CosmicAuroraHeaderView.sharedCoverColors
        if (activeCover != null && activeCover.size >= 3) {
            aurora.setCoverPalette(activeCover)
        } else {
            Playback.currentItem()?.track?.cover?.takeIf { it.isNotBlank() }?.let { url ->
                Images.load(url) { bmp ->
                    if (isDestroyed || isFinishing) return@load
                    runCatching {
                        val pal = Images.auroraPalette(bmp)
                        aurora.setCoverPalette(pal)
                        CosmicAuroraHeaderView.setActiveCoverColors(pal)
                    }
                }
            }
        }
        container.addView(
            aurora,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        val scrollView = androidx.core.widget.NestedScrollView(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            addView(root)
            setOnScrollChangeListener { _, _, scrollY, _, _ ->
                auroraHeader?.setScrollOffset(scrollY)
            }
        }
        container.addView(
            scrollView,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        setContentView(container)
        if (savedInstanceState == null) CoverMotion.enterContent(this)

        sw.setOnCheckedChangeListener { _, on -> AudioFx.setEnabled(this, on); render() }
        curve.onChange = { g, done ->
            if (AudioFx.bandMode10(this)) AudioFx.setGains10(this, g) else AudioFx.setGains(this, g)
            eqDrums.forEachIndexed { i, drum -> drum.db = g.getOrElse(i) { 0f } }
            if (done) render()
        }
        bass.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(s: Slider) {}
            override fun onStopTrackingTouch(s: Slider) { AudioFx.setBass(this@EqualizerActivity, s.value.toInt()); render() }
        })
        virt.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(s: Slider) {}
            override fun onStopTrackingTouch(s: Slider) { AudioFx.setVirt(this@EqualizerActivity, s.value.toInt()); render() }
        })
        drawSoundModes()
        renderEffectTuning()
        drawCrossfade()
        render()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        val header = auroraHeader
        if (header != null) {
            val w = window.decorView.width.coerceAtLeast(1).toFloat()
            val h = window.decorView.height.coerceAtLeast(1).toFloat()
            val normX = (ev.rawX / w).coerceIn(0f, 1f)
            val normY = (ev.rawY / h).coerceIn(0f, 1f)
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastTouchX = ev.rawX
                    lastTouchY = ev.rawY
                    header.onTouchImpulse(normX, normY, 0.45f, true)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dist = hypot(ev.rawX - lastTouchX, ev.rawY - lastTouchY)
                    val force = (0.35f + dist / 45f).coerceIn(0.35f, 1f)
                    lastTouchX = ev.rawX
                    lastTouchY = ev.rawY
                    header.onTouchImpulse(normX, normY, force, true)
                }
                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_CANCEL -> {
                    header.onTouchImpulse(normX, normY, 0.2f, false)
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    private var closing = false
    override fun finish() {
        if (closing) return
        closing = true
        val done = {
            super.finish()
            @Suppress("DEPRECATION")
            runCatching { overridePendingTransition(0, 0) }
            Unit
        }
        if (!CoverMotion.fadeOut(this, done)) done()
    }

    private fun activeTuneMode(): SoundModes.Mode =
        if (SoundModes.current() != SoundModes.Mode.NORMAL) SoundModes.current() else selectedSoundMode

    private fun renderEffectTuning() {
        val mode = activeTuneMode()
        val visible = mode != SoundModes.Mode.NORMAL
        tuneCard.visibility = if (visible) View.VISIBLE else View.GONE
        if (!visible) return

        val spd = SoundModes.speedFor(this, mode)
        val ptc = SoundModes.pitchFor(this, mode)
        updatingTuneSliders = true
        speedSlider.value = spd.coerceIn(speedSlider.valueFrom, speedSlider.valueTo)
        pitchSlider.value = ptc.coerceIn(pitchSlider.valueFrom, pitchSlider.valueTo)
        speedValueText.text = formatMultiplier(spd)
        pitchValueText.text = formatMultiplier(ptc)
        updatingTuneSliders = false
    }

    private fun choiceRow() = TextView(this).apply {
        minimumHeight = dp(54)
        textSize = 15.5f
        setTextColor(AuraDesign.TEXT_PRIMARY)
        typeface = ResourcesCompat.getFont(this@EqualizerActivity, R.font.onest_medium)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(16), dp(12), dp(16), dp(12))
        background = AuraDesign.rippleCard(this@EqualizerActivity, AuraDesign.RADIUS_ROW, AuraDesign.SURFACE_GLASS, AuraDesign.STROKE_SUBTLE)
        isClickable = true
        isFocusable = true
    }

    private fun bindChoice(row: TextView, title: String, options: List<String>, selected: Int, apply: (Int) -> Unit) {
        val current = options[selected]
        row.text = "$title · $current  ›"
        row.setOnClickListener {
            showChoiceSheet(this, title, options.mapIndexed { i, option ->
                option to if (i == selected) "Выбрано" else ""
            }, selected, apply)
        }
    }

    private fun drawSoundModes() {
        val options = SoundModes.Mode.entries
        bindChoice(soundModeRow, "Эффект звучания", options.map { it.label }, options.indexOf(selectedSoundMode)) { index ->
            val mode = options[index]
            selectedSoundMode = mode
            drawSoundModes()
            renderEffectTuning()
            Playback.controller(this) { c ->
                SoundModes.apply(this, c, mode)
                selectedSoundMode = SoundModes.current()
                drawSoundModes()
                renderEffectTuning()
            }
        }
    }

    private fun drawCrossfade() {
        val options = Settings.CROSSFADE_OPTIONS.toList()
        val active = nearestCrossfadeOption(Settings.crossfadeSec(this), options)
        bindChoice(crossfadeRow, "Плавные переходы", options.map(::formatCrossfadeOption), options.indexOf(active)) { index ->
            Settings.setCrossfadeSec(this, options[index])
            drawCrossfade()
        }
    }

    private fun rebuildBandControls(is10: Boolean) {
        val targetCount = if (is10) 10 else 5
        if (renderedBandCount == targetCount) return
        renderedBandCount = targetCount
        val fontMedium = ResourcesCompat.getFont(this, R.font.onest_medium)
        val bandLabels = if (is10) AudioFx.LABELS_10 else AudioFx.LABELS

        labelsRow.removeAllViews()
        bandLabels.forEach { l ->
            labelsRow.addView(
                TextView(this).apply {
                    text = l
                    textSize = if (is10) 10.5f else 12f
                    setTextColor(AuraDesign.TEXT_SECONDARY)
                    typeface = fontMedium
                    gravity = Gravity.CENTER
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
        }

        drumsHost.removeAllViews()
        eqDrums.clear()
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        bandLabels.forEachIndexed { i, l ->
            val drum = EqDrumView(this, l)
            drum.onChange = { db, done ->
                val cur10 = AudioFx.bandMode10(this)
                val gains = if (cur10) AudioFx.gains10(this) else AudioFx.gains(this)
                if (i in gains.indices) {
                    gains[i] = db
                    if (cur10) AudioFx.setGains10(this, gains) else AudioFx.setGains(this, gains)
                    curve.gains = gains
                    if (done) render()
                }
            }
            eqDrums += drum
            if (is10) {
                row.addView(drum, LinearLayout.LayoutParams(dp(54), ViewGroup.LayoutParams.WRAP_CONTENT))
            } else {
                row.addView(drum, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
        }
        if (is10) {
            drumsHost.addView(
                android.widget.HorizontalScrollView(this).apply {
                    isHorizontalScrollBarEnabled = false
                    addView(row)
                },
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
        } else {
            drumsHost.addView(
                row,
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
        }
    }

    private fun styleBandPill(pill: TextView, active: Boolean) {
        val acc = AuraDesign.accent(this)
        pill.background = if (active) {
            AuraDesign.rippleCard(
                this,
                AuraDesign.RADIUS_PILL,
                androidx.core.graphics.ColorUtils.setAlphaComponent(acc, 0x44),
                androidx.core.graphics.ColorUtils.setAlphaComponent(AuraDesign.readableAccent(this), 0xCC),
            )
        } else {
            AuraDesign.rippleCard(this, AuraDesign.RADIUS_PILL, AuraDesign.SURFACE_PILL, AuraDesign.STROKE_SOFT)
        }
        pill.setTextColor(if (active) AuraDesign.TEXT_PRIMARY else AuraDesign.TEXT_SECONDARY)
    }

    private fun render() {
        val on = AudioFx.enabled(this)
        val is10 = AudioFx.bandMode10(this)
        sw.isChecked = on
        styleBandPill(bandPill5, !is10)
        styleBandPill(bandPill10, is10)
        rebuildBandControls(is10)
        val activeGains = if (is10) AudioFx.gains10(this) else AudioFx.gains(this)
        curve.gains = activeGains
        eqDrums.forEachIndexed { i, drum -> drum.db = activeGains.getOrElse(i) { 0f } }
        val pk = Parametric.bands(this)
        curve.active = on && pk.isEmpty()
        curve.visibility = if (pk.isEmpty()) View.VISIBLE else View.GONE
        presets.visibility = curve.visibility
        bass.value = AudioFx.bass(this).coerceIn(0, 1000).toFloat()
        virt.value = AudioFx.virt(this).coerceIn(0, 1000).toFloat()
        val current = AudioFx.preset(this)
        val dev = AudioFx.currentOutputDevice(this)
        val modeTag = if (is10) "10 полос" else "5 полос"
        presetName.text = if (on && pk.isNotEmpty()) "Параметрический EQ · "+pk.size+" · "+dev else if (on) "Пресет: $current · $modeTag · $dev (профиль сохраняется автоматически)"
            else "Выключен · $modeTag · $dev"
        val options = AudioFx.PRESETS.map { it.name } + AudioFx.CUSTOM
        bindChoice(presets, "Пресет эквалайзера", options, options.indexOf(current).coerceAtLeast(0)) { index ->
            AudioFx.PRESETS.firstOrNull { it.name == options[index] }?.let { AudioFx.applyPreset(this, it) }
                ?: AudioFx.setEnabled(this, true)
            render()
        }
    }

    companion object {
        internal const val COSMIC_ON_SURFACE = Ui.TEXT
        internal const val COSMIC_MUTED = Ui.MUTED
        /** Чистое форматирование длительности кроссфейда для пилюль и юнит-тестов. */
        internal fun formatCrossfadeOption(sec: Int): String = if (sec <= 0) "Выкл" else "$sec с"

        /** Находит ближайший допустимый вариант кроссфейда из списка [options]. */
        internal fun nearestCrossfadeOption(currentSec: Int, options: List<Int>): Int {
            if (options.isEmpty()) return currentSec.coerceAtLeast(0)
            if (currentSec in options) return currentSec
            return options.minByOrNull { abs(it - currentSec) } ?: options.first()
        }

        /** Округляет значение ползунка к ближайшему шагу 0.02 в пределах [min..max]. */
        internal fun snapStep02(value: Float, min: Float, max: Float): Float =
            (round(value * 50f) / 50f).coerceIn(min, max)

        /** Форматирует множитель скорости/тона в строку вида `0.85×`. */
        internal fun formatMultiplier(v: Float): String = String.format(Locale.US, "%.2f×", v)
    }
}
