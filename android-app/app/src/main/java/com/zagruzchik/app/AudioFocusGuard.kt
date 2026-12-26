package com.zagruzchik.app

import android.content.Context
import android.media.AudioAttributes as SysAudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.Player

/**
 * Чистая машина состояний аудиофокуса и защиты от зависшего приглушения (ducking).
 * Вынесена отдельно от Android API для прямого покрытия JVM-тестами.
 */
internal object AudioFocusPolicy {
    const val DUCK_VOLUME = 0.35f
    const val STUCK_DUCK_CHECK_MS = 4_000L
    const val STUCK_DUCK_RECHECK_MS = 2_500L

    enum class Action {
        NONE,
        SET_VOLUME,
        PAUSE_FOR_FOCUS,
        PAUSE_PERMANENT,
        RESUME_FROM_FOCUS,
    }

    data class State(
        val hasFocus: Boolean = false,
        val ducked: Boolean = false,
        val resumeOnGain: Boolean = false,
        val pausedByFocus: Boolean = false,
    )

    data class Transition(
        val state: State,
        val action: Action,
        val targetVolume: Float? = null,
        val scheduleDuckWatchdog: Boolean = false,
    )

    fun onRequestResult(state: State, result: Int, isPlayingOrReady: Boolean): Transition = when (result) {
        AudioManager.AUDIOFOCUS_REQUEST_GRANTED -> Transition(
            state = State(hasFocus = true, ducked = false, resumeOnGain = false, pausedByFocus = false),
            action = Action.SET_VOLUME,
            targetVolume = 1f,
        )
        AudioManager.AUDIOFOCUS_REQUEST_DELAYED -> Transition(
            state = state.copy(
                hasFocus = false,
                resumeOnGain = isPlayingOrReady,
                pausedByFocus = isPlayingOrReady,
            ),
            action = if (isPlayingOrReady) Action.PAUSE_FOR_FOCUS else Action.NONE,
        )
        else -> Transition(
            // При отказе системы не сбрасываем playWhenReady втихую: дадим шанс повтору после входа в FGS.
            state = state.copy(hasFocus = false),
            action = Action.NONE,
        )
    }

    fun onFocusChange(
        state: State,
        focusChange: Int,
        isPlayWhenReady: Boolean,
        manualPause: Boolean,
    ): Transition = when (focusChange) {
        AudioManager.AUDIOFOCUS_GAIN -> {
            val nextState = State(hasFocus = true, ducked = false, resumeOnGain = false, pausedByFocus = false)
            if (state.resumeOnGain && !manualPause) {
                Transition(nextState, Action.RESUME_FROM_FOCUS, targetVolume = 1f)
            } else {
                Transition(nextState, Action.SET_VOLUME, targetVolume = 1f)
            }
        }
        AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> Transition(
            state = state.copy(ducked = true),
            action = Action.SET_VOLUME,
            targetVolume = DUCK_VOLUME,
            scheduleDuckWatchdog = true,
        )
        AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> Transition(
            // Фокус не отзываем, чтобы система вернула AUDIOFOCUS_GAIN после звонка/уведомления.
            state = state.copy(
                ducked = false,
                resumeOnGain = isPlayWhenReady || state.resumeOnGain,
                pausedByFocus = isPlayWhenReady,
            ),
            action = if (isPlayWhenReady) Action.PAUSE_FOR_FOCUS else Action.NONE,
            targetVolume = 1f,
        )
        AudioManager.AUDIOFOCUS_LOSS -> Transition(
            state = State(
                hasFocus = false,
                ducked = false,
                resumeOnGain = false,
                pausedByFocus = isPlayWhenReady,
            ),
            action = if (isPlayWhenReady) Action.PAUSE_PERMANENT else Action.NONE,
            targetVolume = 1f,
        )
        else -> Transition(state, Action.NONE)
    }

    fun shouldAutoRestoreDuck(
        state: State,
        otherActiveAudioCount: Int,
        elapsedSinceDuckMs: Long,
    ): Boolean = state.ducked && otherActiveAudioCount <= 0 && elapsedSinceDuckMs >= STUCK_DUCK_CHECK_MS
}

/**
 * Управляет аудиофокусом вместо встроенного AudioFocusManager Media3:
 * - поддерживает отложенное получение фокуса (setAcceptsDelayedFocusGain);
 * - не даёт громкости навсегда зависнуть на уровне ducking после пропавшего AUDIOFOCUS_GAIN (HyperOS / Android 17);
 * - не сбрасывает BtScenarios.manualPause при паузе от потери фокуса;
 * - пишет все переходы фокуса в AppLog для диагностики.
 */
class AudioFocusGuard(
    private val ctx: Context,
    private val player: Player,
) {
    companion object {
        private const val MAX_DUCK_WATCH_MS = 60_000L

        @Volatile var isDucked: Boolean = false
            private set
        @Volatile var pausedByFocus: Boolean = false
            private set
        @Volatile private var activeInstance: AudioFocusGuard? = null

        /** Вызывается при возврате приложения на экран, чтобы снять зависшее приглушение. */
        fun onAppForegrounded() {
            activeInstance?.checkStuckDuckNow()
        }
    }

    private val appCtx = ctx.applicationContext
    private val am = appCtx.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())

    private var state = AudioFocusPolicy.State()
    private var duckedAtMs = 0L
    private var retryAttempted = false
    private var released = false

    private val retryFocusTask = Runnable {
        if (released) return@Runnable
        if (player.playWhenReady && player.playbackState != Player.STATE_IDLE && player.playbackState != Player.STATE_ENDED) {
            requestFocusInternal(isRetry = true)
        }
    }

    private val duckWatchdogTask = object : Runnable {
        override fun run() {
            if (released || !state.ducked) return
            val elapsed = SystemClock.elapsedRealtime() - duckedAtMs
            val others = otherActiveAudioCount()
            if (AudioFocusPolicy.shouldAutoRestoreDuck(state, others, elapsed)) {
                restoreFromStuckDuck()
            } else if (elapsed < MAX_DUCK_WATCH_MS) {
                main.postDelayed(this, AudioFocusPolicy.STUCK_DUCK_RECHECK_MS)
            }
        }
    }

    private val focusListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        if (released) return@OnAudioFocusChangeListener
        val label = when (focusChange) {
            AudioManager.AUDIOFOCUS_GAIN -> "GAIN"
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> "CAN_DUCK"
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> "LOSS_TRANSIENT"
            AudioManager.AUDIOFOCUS_LOSS -> "LOSS"
            else -> "$focusChange"
        }
        AppLog.add("ФОКУС: $label (fg=${App.isForeground})")
        val transition = AudioFocusPolicy.onFocusChange(
            state = state,
            focusChange = focusChange,
            isPlayWhenReady = player.playWhenReady,
            manualPause = BtScenarios.manualPause,
        )
        applyTransition(transition)
    }

    private val focusRequest: AudioFocusRequest? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                SysAudioAttributes.Builder()
                    .setUsage(SysAudioAttributes.USAGE_MEDIA)
                    .setContentType(SysAudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAcceptsDelayedFocusGain(true)
            .setWillPauseWhenDucked(false)
            .setOnAudioFocusChangeListener(focusListener, main)
            .build()
    } else {
        null
    }

    init {
        activeInstance = this
    }

    fun onPlaybackStateOrIntentChanged(playWhenReady: Boolean, playbackState: Int) {
        if (released) return
        if (playWhenReady && playbackState != Player.STATE_IDLE && playbackState != Player.STATE_ENDED) {
            pausedByFocus = false
            retryAttempted = false
            if (!state.hasFocus || state.ducked) {
                requestFocusInternal(isRetry = false)
            }
        } else if (!playWhenReady && !state.resumeOnGain && !state.pausedByFocus && playbackState == Player.STATE_IDLE) {
            abandonFocus()
        }
    }

    private fun requestFocusInternal(isRetry: Boolean) {
        val manager = am ?: return
        main.removeCallbacks(retryFocusTask)
        val req = focusRequest
        val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && req != null) {
            runCatching { manager.requestAudioFocus(req) }.getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        } else {
            @Suppress("DEPRECATION")
            runCatching {
                manager.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
            }.getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        }
        val label = when (result) {
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED -> "GRANTED"
            AudioManager.AUDIOFOCUS_REQUEST_DELAYED -> "DELAYED"
            else -> "FAILED"
        }
        if (result != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            AppLog.add("ФОКУС: отклонён системой ($label, fg=${App.isForeground})")
        } else if (isRetry) {
            AppLog.add("ФОКУС: повторный запрос успешен (fg=${App.isForeground})")
        }
        val active = player.playWhenReady && player.playbackState != Player.STATE_IDLE && player.playbackState != Player.STATE_ENDED
        val transition = AudioFocusPolicy.onRequestResult(state, result, isPlayingOrReady = active)
        applyTransition(transition)
        if (result == AudioManager.AUDIOFOCUS_REQUEST_FAILED && !isRetry && !retryAttempted && active) {
            retryAttempted = true
            main.postDelayed(retryFocusTask, 350L)
        }
    }

    private fun applyTransition(t: AudioFocusPolicy.Transition) {
        state = t.state
        isDucked = state.ducked
        pausedByFocus = state.pausedByFocus
        if (state.ducked) {
            if (duckedAtMs == 0L) duckedAtMs = SystemClock.elapsedRealtime()
        } else {
            duckedAtMs = 0L
            main.removeCallbacks(duckWatchdogTask)
        }
        t.targetVolume?.let(::applyVolume)
        when (t.action) {
            AudioFocusPolicy.Action.PAUSE_FOR_FOCUS,
            AudioFocusPolicy.Action.PAUSE_PERMANENT -> {
                if (t.action == AudioFocusPolicy.Action.PAUSE_PERMANENT) abandonFocus()
                runCatching { player.pause() }
            }
            AudioFocusPolicy.Action.RESUME_FROM_FOCUS -> {
                runCatching {
                    if (player.playbackState == Player.STATE_IDLE) player.prepare()
                    player.play()
                }
            }
            AudioFocusPolicy.Action.SET_VOLUME,
            AudioFocusPolicy.Action.NONE -> Unit
        }
        if (t.scheduleDuckWatchdog) {
            main.removeCallbacks(duckWatchdogTask)
            main.postDelayed(duckWatchdogTask, AudioFocusPolicy.STUCK_DUCK_CHECK_MS)
        }
    }

    private fun applyVolume(vol: Float) {
        // Не затираем плавное затухание активного таймера сна повышением громкости.
        if (SleepTimer.isActive() && vol > player.volume) return
        runCatching { player.volume = vol }
    }

    private fun otherActiveAudioCount(): Int {
        val manager = am ?: return 0
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return 0
        return runCatching {
            val total = manager.activePlaybackConfigurations.size
            val selfCount = if (player.isPlaying) 1 else 0
            (total - selfCount).coerceAtLeast(0)
        }.getOrDefault(0)
    }

    private fun restoreFromStuckDuck() {
        main.removeCallbacks(duckWatchdogTask)
        duckedAtMs = 0L
        state = state.copy(ducked = false)
        isDucked = false
        if (!SleepTimer.isActive()) {
            applyVolume(1f)
        }
        AppLog.add("ФОКУС: автовосстановление громкости после зависшего приглушения")
        if (player.playWhenReady) {
            requestFocusInternal(isRetry = true)
        }
    }

    private fun checkStuckDuckNow() {
        main.post {
            if (released || !state.ducked) return@post
            val elapsed = SystemClock.elapsedRealtime() - duckedAtMs
            val others = otherActiveAudioCount()
            if (AudioFocusPolicy.shouldAutoRestoreDuck(state, others, elapsed)) {
                restoreFromStuckDuck()
            } else {
                main.removeCallbacks(duckWatchdogTask)
                main.postDelayed(duckWatchdogTask, AudioFocusPolicy.STUCK_DUCK_RECHECK_MS)
            }
        }
    }

    private fun abandonFocus() {
        val manager = am ?: return
        state = state.copy(hasFocus = false, ducked = false)
        isDucked = false
        duckedAtMs = 0L
        main.removeCallbacks(duckWatchdogTask)
        val req = focusRequest
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && req != null) {
            runCatching { manager.abandonAudioFocusRequest(req) }
        } else {
            @Suppress("DEPRECATION")
            runCatching { manager.abandonAudioFocus(focusListener) }
        }
    }

    fun release() {
        released = true
        main.removeCallbacks(retryFocusTask)
        main.removeCallbacks(duckWatchdogTask)
        abandonFocus()
        pausedByFocus = false
        if (activeInstance === this) activeInstance = null
    }
}
