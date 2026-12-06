package com.zagruzchik.app

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.media.audiofx.PresetReverb
import android.media.audiofx.Virtualizer
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlin.math.PI
import kotlin.math.sin

/**
 * Быстрые 1-tap звуковые режимы SoundAura:
 * - Обычный (1.0×)
 * - Slowed + Reverb (0.85×, глубокий объём и реверберация)
 * - Nightcore (1.22×, высокий тон)
 * - 8D Audio (объёмное вращение вокруг головы с плавной L/R модуляцией)
 * - Минус (Vocal Reducer): вырез середины вокального диапазона + расширение стереобазы.
 */
object SoundModes {

    enum class Mode(
        val id: String,
        val label: String,
        val sub: String,
        val speed: Float,
        val pitch: Float,
        val reverb: Boolean,
        val pan8d: Boolean,
    ) {
        NORMAL("normal", "Обычный", "Оригинальное звучание", 1.0f, 1.0f, false, false),
        SLOWED("slowed", "Slowed + Reverb", "0.85× · глубокий объём", 0.85f, 0.88f, true, false),
        NIGHTCORE("nightcore", "Nightcore", "1.22× · высокий тон", 1.22f, 1.18f, false, false),
        AUDIO_8D("8d", "8D Audio", "Объёмное вращение вокруг головы", 1.0f, 1.0f, true, true),
    }

    private const val PREFS = "soundaura_sound_modes"
    private const val KEY_MODE = "active_mode"
    private const val PAN_TICK_MS = 65L
    private const val PAN_PERIOD_SEC = 7.2f

    private val main by lazy { Handler(Looper.getMainLooper()) }

    @Volatile private var activeMode: Mode = Mode.NORMAL
    @Volatile private var vocalReduce = false
    @Volatile private var attachedSessionId: Int = 0
    private var reverbFx: PresetReverb? = null
    private var virtFx: Virtualizer? = null
    private var vocalEq: Equalizer? = null
    private var panFx: Any? = null // DynamicsProcessing on API 28+
    private var panStartMs = 0L
    private var panRunning = false

    private val panTick = object : Runnable {
        override fun run() {
            if (!panRunning || activeMode != Mode.AUDIO_8D) return
            val elapsedSec = (SystemClock.uptimeMillis() - panStartMs) / 1000f
            val phase = (elapsedSec / PAN_PERIOD_SEC) * (2f * PI.toFloat())
            val (leftDb, rightDb) = pan8dGainsDb(phase)
            val virtStrength = pan8dVirtualizerStrength(phase)

            runCatching {
                virtFx?.let { v ->
                    if (v.strengthSupported) v.setStrength(virtStrength.toShort())
                }
            }
            if (Build.VERSION.SDK_INT >= 28) {
                applyStereoPanApi28(leftDb, rightDb)
            }
            main.postDelayed(this, PAN_TICK_MS)
        }
    }

    /** Текущий активный звуковой режим. */
    fun current(): Mode = activeMode

    /** Включён ли режим караоке-минусовки (приглушение вокала). */
    fun isVocalReduce(): Boolean = vocalReduce

    /** Включает или выключает приглушение вокала (вырез середины EQ + расширение стерео Virtualizer). */
    @Synchronized
    fun setVocalReduce(ctx: Context, on: Boolean) {
        vocalReduce = on
        val sessionId = attachedSessionId
        if (on) {
            if (sessionId > 0) {
                ensureEffects(sessionId)
                applyVocalReduceEffects()
            }
        } else {
            runCatching { vocalEq?.enabled = false }
            if (activeMode.reverb || activeMode.pan8d) {
                applyAudioEffects(activeMode)
            } else {
                disableEffects()
            }
            runCatching { AudioFx.apply(ctx.applicationContext) }
        }
    }

    /** Переключает режим «Минус (без вокала)» и возвращает новое состояние. */
    fun toggleVocalReduce(ctx: Context): Boolean {
        val next = !vocalReduce
        setVocalReduce(ctx, next)
        return next
    }

    /** Загружает последний сохранённый режим из SharedPreferences (без запуска эффектов). */
    fun savedMode(ctx: Context): Mode {
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_MODE, null)
        return modeById(raw)
    }

    /** Привязывает аудио-сессию ExoPlayer (вызывается из PlaybackService рядом с AudioFx.attach). */
    @Synchronized
    fun attachSession(audioSessionId: Int) {
        if (audioSessionId <= 0 || audioSessionId == attachedSessionId) return
        releaseEffects()
        attachedSessionId = audioSessionId
        if (activeMode.reverb || activeMode.pan8d || vocalReduce) {
            ensureEffects(audioSessionId)
            if (activeMode.reverb || activeMode.pan8d) {
                applyAudioEffects(activeMode)
            }
            if (vocalReduce) {
                applyVocalReduceEffects()
            }
        }
    }

    /** Применяет выбранный звуковой режим к плееру и эффектам Android. */
    fun apply(ctx: Context, player: Player?, mode: Mode) {
        activeMode = mode
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_MODE, mode.id)
            .apply()

        // 1. Скорость и высота тона
        if (player != null && player.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH)) {
            runCatching {
                val (speed, pitch) = paramsFor(mode)
                player.playbackParameters = PlaybackParameters(speed, pitch)
            }
        }

        // 2. Реверберация, объём и 8D-вращение
        val sessionId = attachedSessionId
        if (mode.reverb || mode.pan8d) {
            if (sessionId > 0) ensureEffects(sessionId)
            applyAudioEffects(mode)
            if (vocalReduce && sessionId > 0) applyVocalReduceEffects()
        } else {
            stop8dLoop()
            disableEffects()
            if (vocalReduce && sessionId > 0) {
                ensureEffects(sessionId)
                applyVocalReduceEffects()
            } else {
                // Восстанавливаем пользовательские настройки AudioFx после выключения режима.
                runCatching { AudioFx.apply(ctx.applicationContext) }
            }
        }
    }

    /** Освобождает аудио-эффекты и останавливает 8D-цикл. */
    @Synchronized
    fun release() {
        stop8dLoop()
        releaseEffects()
        attachedSessionId = 0
    }

    private fun ensureEffects(sessionId: Int) {
        if (reverbFx == null) {
            reverbFx = runCatching { PresetReverb(0, sessionId) }.getOrNull()
        }
        if (virtFx == null) {
            virtFx = runCatching { Virtualizer(0, sessionId) }.getOrNull()
        }
        if (vocalEq == null && sessionId > 0) {
            vocalEq = runCatching { Equalizer(1, sessionId) }.getOrNull()
        }
        if (Build.VERSION.SDK_INT >= 28 && panFx == null && sessionId > 0) {
            panFx = runCatching { createStereoPanApi28(sessionId) }.getOrNull()
        }
    }

    private fun applyVocalReduceEffects() {
        runCatching {
            vocalEq?.let { eq ->
                val range = eq.bandLevelRange
                val min = range[0].toInt()
                val max = range[1].toInt()
                for (i in 0 until eq.numberOfBands) {
                    val hz = eq.getCenterFreq(i.toShort()) / 1000f
                    val mb = (vocalReduceGainDb(hz) * 100f).toInt().coerceIn(min, max)
                    eq.setBandLevel(i.toShort(), mb.toShort())
                }
                eq.enabled = true
            }
        }
        runCatching {
            virtFx?.let { v ->
                if (!activeMode.pan8d) {
                    if (v.strengthSupported) v.setStrength(950.toShort())
                    v.enabled = true
                }
            }
        }
    }

    private fun applyAudioEffects(mode: Mode) {
        runCatching {
            reverbFx?.let { r ->
                r.preset = if (mode == Mode.SLOWED) PresetReverb.PRESET_LARGEHALL else PresetReverb.PRESET_MEDIUMHALL
                r.enabled = mode.reverb
            }
        }
        runCatching {
            virtFx?.let { v ->
                val strength = when {
                    mode.pan8d -> 880
                    vocalReduce -> 950
                    mode.reverb -> 720
                    else -> 0
                }
                if (v.strengthSupported) v.setStrength(strength.toShort())
                v.enabled = strength > 0
            }
        }
        if (mode.pan8d) {
            start8dLoop()
        } else {
            stop8dLoop()
            if (Build.VERSION.SDK_INT >= 28) {
                disableStereoPanApi28()
            }
        }
    }

    private fun disableEffects() {
        runCatching { reverbFx?.enabled = false }
        if (!vocalReduce) {
            runCatching { virtFx?.enabled = false }
        }
        if (Build.VERSION.SDK_INT >= 28) {
            disableStereoPanApi28()
        }
    }

    private fun releaseEffects() {
        runCatching { reverbFx?.release() }
        runCatching { virtFx?.release() }
        runCatching { vocalEq?.release() }
        if (Build.VERSION.SDK_INT >= 28) {
            runCatching { (panFx as? DynamicsProcessing)?.release() }
        }
        reverbFx = null
        virtFx = null
        vocalEq = null
        panFx = null
    }

    private fun start8dLoop() {
        if (panRunning) return
        panRunning = true
        panStartMs = SystemClock.uptimeMillis()
        main.removeCallbacks(panTick)
        main.post(panTick)
    }

    private fun stop8dLoop() {
        panRunning = false
        main.removeCallbacks(panTick)
    }

    @androidx.annotation.RequiresApi(28)
    private fun createStereoPanApi28(sessionId: Int): DynamicsProcessing {
        val cfg = DynamicsProcessing.Config.Builder(
            DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
            2,
            false,
            0,
            false,
            0,
            false,
            0,
            false,
        ).build()
        return DynamicsProcessing(0, sessionId, cfg)
    }

    @androidx.annotation.RequiresApi(28)
    private fun applyStereoPanApi28(leftDb: Float, rightDb: Float) {
        val dp = panFx as? DynamicsProcessing ?: return
        runCatching {
            dp.setInputGainbyChannel(0, leftDb)
            dp.setInputGainbyChannel(1, rightDb)
            if (!dp.enabled) dp.enabled = true
        }
    }

    @androidx.annotation.RequiresApi(28)
    private fun disableStereoPanApi28() {
        val dp = panFx as? DynamicsProcessing ?: return
        runCatching {
            dp.setInputGainbyChannel(0, 0f)
            dp.setInputGainbyChannel(1, 0f)
            dp.enabled = false
        }
    }

    /** Тёмно-стеклянный bottom sheet с 4 карточками звуковых режимов + переключателем «Минус (без вокала)». */
    fun showSheet(a: Activity, player: Player?, snack: (String) -> Unit) {
        val dlg = BottomSheetDialog(a)
        val muted = 0xFFA8A4B8.toInt()
        val fontBold = ResourcesCompat.getFont(a, R.font.onest_semibold)
        val fontMedium = ResourcesCompat.getFont(a, R.font.onest_medium)
        val fontReg = ResourcesCompat.getFont(a, R.font.onest_regular)

        val root = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(20), 0, a.dp(20), a.dp(24))
        }
        root.addView(glassDragHandle(a))
        root.addView(TextView(a).apply {
            text = "Звуковые режимы"
            textSize = 21f
            setTextColor(Color.WHITE)
            typeface = fontBold
        })
        root.addView(TextView(a).apply {
            text = "Мгновенный характер звучания в одно касание"
            textSize = 13f
            setTextColor(muted)
            typeface = fontReg
            setPadding(0, a.dp(3), 0, a.dp(14))
        })

        val selected = current()
        Mode.values().forEachIndexed { idx, mode ->
            val isActive = mode == selected
            val card = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(a.dp(14), a.dp(13), a.dp(14), a.dp(13))
                background = GradientDrawable().apply {
                    cornerRadius = a.dp(18).toFloat()
                    if (isActive) {
                        setColor(0x387C4DFF)
                        setStroke(a.dp(1), 0xCC9D7AFF.toInt())
                    } else {
                        setColor(0x14FFFFFF)
                        setStroke(a.dp(1), 0x1EFFFFFF)
                    }
                }
            }

            val badgeText = when (mode) {
                Mode.NORMAL -> "1×"
                Mode.SLOWED -> "0.85×"
                Mode.NIGHTCORE -> "1.22×"
                Mode.AUDIO_8D -> "8D"
            }
            val badge = TextView(a).apply {
                text = badgeText
                textSize = 12.5f
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                typeface = fontBold
                background = if (isActive) {
                    GradientDrawable(
                        GradientDrawable.Orientation.TL_BR,
                        intArrayOf(Aura.VIOLET, Aura.PINK),
                    ).apply { cornerRadius = a.dp(13).toFloat() }
                } else {
                    GradientDrawable().apply {
                        cornerRadius = a.dp(13).toFloat()
                        setColor(0x22FFFFFF)
                    }
                }
            }
            card.addView(badge, LinearLayout.LayoutParams(a.dp(48), a.dp(36)))

            val col = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(a.dp(12), 0, a.dp(8), 0)
            }
            col.addView(TextView(a).apply {
                text = mode.label
                textSize = 15.5f
                setTextColor(Color.WHITE)
                typeface = fontBold
            })
            col.addView(TextView(a).apply {
                text = mode.sub
                textSize = 12.5f
                setTextColor(muted)
                typeface = fontReg
                setPadding(0, a.dp(2), 0, 0)
            })
            card.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

            if (isActive) {
                val pill = TextView(a).apply {
                    text = "Активен"
                    textSize = 11.5f
                    setTextColor(Color.WHITE)
                    typeface = fontMedium
                    setPadding(a.dp(10), a.dp(4), a.dp(10), a.dp(4))
                    background = GradientDrawable().apply {
                        cornerRadius = a.dp(10).toFloat()
                        setColor(0x44FF4F9A)
                    }
                }
                card.addView(pill, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }

            card.setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                apply(a, player, mode)
                dlg.dismiss()
                snack(if (mode == Mode.NORMAL) "Звук: обычный" else "Режим: ${mode.label}")
            }

            root.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                if (idx > 0) topMargin = a.dp(10)
            })
        }

        // Карточка Vocal Reducer («Минус (без вокала)»)
        val vrActive = isVocalReduce()
        val vrCard = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(a.dp(14), a.dp(13), a.dp(14), a.dp(13))
            background = GradientDrawable().apply {
                cornerRadius = a.dp(18).toFloat()
                if (vrActive) {
                    setColor(0x38FF4F9A)
                    setStroke(a.dp(1), 0xCCFF6AB0.toInt())
                } else {
                    setColor(0x14FFFFFF)
                    setStroke(a.dp(1), 0x1EFFFFFF)
                }
            }
        }
        vrCard.addView(TextView(a).apply {
            text = "Караоке"
            textSize = 11f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            typeface = fontBold
            background = GradientDrawable().apply {
                cornerRadius = a.dp(13).toFloat()
                setColor(if (vrActive) 0x88FF4F9A.toInt() else 0x22FFFFFF)
            }
        }, LinearLayout.LayoutParams(a.dp(56), a.dp(36)))
        val vrCol = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(12), 0, a.dp(8), 0)
        }
        vrCol.addView(TextView(a).apply {
            text = "Минус (без вокала)"
            textSize = 15.5f
            setTextColor(Color.WHITE)
            typeface = fontBold
        })
        vrCol.addView(TextView(a).apply {
            text = "Приглушение голоса для караоке"
            textSize = 12.5f
            setTextColor(muted)
            typeface = fontReg
            setPadding(0, a.dp(2), 0, 0)
        })
        vrCard.addView(vrCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        vrCard.addView(TextView(a).apply {
            text = if (vrActive) "Вкл" else "Выкл"
            textSize = 11.5f
            setTextColor(Color.WHITE)
            typeface = fontMedium
            setPadding(a.dp(10), a.dp(4), a.dp(10), a.dp(4))
            background = GradientDrawable().apply {
                cornerRadius = a.dp(10).toFloat()
                setColor(if (vrActive) 0x44FF4F9A else 0x22FFFFFF)
            }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        vrCard.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            val on = toggleVocalReduce(a)
            dlg.dismiss()
            snack(if (on) "Минус включён — вокал приглушён" else "Минус выключен")
        }
        root.addView(vrCard, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = a.dp(14)
        })

        dlg.setContentView(root)
        dlg.makeGlassSheet(root) {
            val sheet = dlg.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            if (sheet != null) BottomSheetBehavior.from(sheet).state = BottomSheetBehavior.STATE_EXPANDED
        }
        dlg.show()
    }

    /** Чистая функция параметров (speed, pitch) для юнит-тестов. */
    internal fun paramsFor(mode: Mode): Pair<Float, Float> = mode.speed to mode.pitch

    /** Чистая функция поиска режима по id. */
    internal fun modeById(id: String?): Mode =
        Mode.values().firstOrNull { it.id == id } ?: Mode.NORMAL

    /** Чистая функция кривой подавления вокала в дБ по частоте (Гц). */
    internal fun vocalReduceGainDb(hz: Float): Float = when {
        hz < 180f -> 2.5f
        hz < 350f -> -3.0f
        hz <= 3200f -> -12.0f
        hz <= 5500f -> -5.0f
        else -> 1.5f
    }

    /** Чистая функция L/R панорамирования в дБ для 8D-эффекта (фаза в радианах). */
    internal fun pan8dGainsDb(phaseRad: Float): Pair<Float, Float> {
        val pan = sin(phaseRad).coerceIn(-1f, 1f) // -1 = влево, +1 = вправо
        val leftDb = if (pan > 0f) -7.5f * pan else 0.8f * (-pan)
        val rightDb = if (pan < 0f) -7.5f * (-pan) else 0.8f * pan
        return leftDb to rightDb
    }

    /** Чистая функция модуляции силы Virtualizer (550..1000) для 8D-эффекта. */
    internal fun pan8dVirtualizerStrength(phaseRad: Float): Int {
        val wave = 0.5f + 0.5f * sin(phaseRad * 2f)
        return (550 + (450f * wave).toInt()).coerceIn(550, 1000)
    }
}
