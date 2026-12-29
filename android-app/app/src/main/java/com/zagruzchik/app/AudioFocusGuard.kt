package com.zagruzchik.app

import android.content.Context
import android.media.AudioAttributes as SysAudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.RequiresApi
import androidx.media3.common.Player
import java.util.Locale
import kotlin.math.abs

/**
 * Чистая машина состояний аудиофокуса и защиты от зависшего приглушения (ducking).
 * Вынесена отдельно от Android API для прямого покрытия JVM-тестами.
 */
internal object AudioFocusPolicy {
    // setWillPauseWhenDucked(true) отключает скрытое системное VolumeShaper-приглушение (0.2× без коллбека)
    // на Android 8–17 / HyperOS и заставляет AudioService всегда доставлять CAN_DUCK в наш слушатель.
    const val USE_APP_MANAGED_DUCKING = true
    const val DUCK_VOLUME = 0.78f
    const val IDLE_DUCK_RESTORE_MS = 450L
    const val STUCK_DUCK_CHECK_MS = 2_000L
    const val MAX_DUCK_DURATION_MS = 2_500L
    const val STUCK_DUCK_RECHECK_MS = 1_000L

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
        allowDucking: Boolean = true,
    ): Transition = when (focusChange) {
        AudioManager.AUDIOFOCUS_GAIN -> {
            val nextState = State(hasFocus = true, ducked = false, resumeOnGain = false, pausedByFocus = false)
            if (state.resumeOnGain && !manualPause) {
                Transition(nextState, Action.RESUME_FROM_FOCUS, targetVolume = 1f)
            } else {
                Transition(nextState, Action.SET_VOLUME, targetVolume = 1f)
            }
        }
        AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> if (allowDucking) Transition(
            state = state.copy(ducked = true),
            action = Action.SET_VOLUME,
            targetVolume = DUCK_VOLUME,
            scheduleDuckWatchdog = true,
        ) else Transition(
            // Стабильная громкость: не приглушаем трек на уведомлениях и кратких потерях фокуса.
            state = state.copy(ducked = false),
            action = Action.SET_VOLUME,
            targetVolume = 1f,
            scheduleDuckWatchdog = false,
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
    ): Boolean = state.ducked && (
        (otherActiveAudioCount <= 0 && elapsedSinceDuckMs >= STUCK_DUCK_CHECK_MS) ||
            // На Android 14–17 (HyperOS) activePlaybackConfigurations держит paused-плееры:
            // жёсткий потолок гарантирует, что громкость никогда не залипнет тихой.
            elapsedSinceDuckMs >= MAX_DUCK_DURATION_MS
        )

    fun shouldAutoRestoreOnPlaybackIdle(
        state: State,
        otherActiveAudioCount: Int,
        elapsedSinceDuckMs: Long,
    ): Boolean = state.ducked && otherActiveAudioCount <= 0 && elapsedSinceDuckMs >= IDLE_DUCK_RESTORE_MS

    /**
     * Фильтр конкурирующих аудиопотоков: системные клики UI/клавиатуры (`USAGE_ASSISTANCE_SONIFICATION`)
     * и неизвестные служебные звуки не должны мешать автовосстановлению громкости из ducking.
     */
    fun isBlockingAudioUsage(usage: Int): Boolean = when (usage) {
        SysAudioAttributes.USAGE_MEDIA,
        SysAudioAttributes.USAGE_VOICE_COMMUNICATION,
        SysAudioAttributes.USAGE_ALARM,
        SysAudioAttributes.USAGE_NOTIFICATION_RINGTONE,
        SysAudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE,
        SysAudioAttributes.USAGE_ASSISTANT,
        SysAudioAttributes.USAGE_GAME,
        SysAudioAttributes.USAGE_NOTIFICATION -> true
        else -> false
    }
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
    private var playbackCallback: Any? = null

    private val retryFocusTask = Runnable {
        if (released) return@Runnable
        if (player.playWhenReady && player.playbackState != Player.STATE_IDLE && player.playbackState != Player.STATE_ENDED) {
            requestFocusInternal(isRetry = true)
        }
    }

    private val idleDuckRestoreTask = Runnable {
        if (released || !state.ducked) return@Runnable
        val elapsed = SystemClock.elapsedRealtime() - duckedAtMs
        val others = otherActiveAudioCount()
        if (AudioFocusPolicy.shouldAutoRestoreOnPlaybackIdle(state, others, elapsed)) {
            restoreFromStuckDuck()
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
        val allowDuck = Settings.duckOnFocus(appCtx)
        AppLog.add("ФОКУС: $label (fg=${App.isForeground}, others=${otherActiveAudioCount()}, allowDuck=$allowDuck, vol=${"%.2f".format(Locale.US, player.volume)})")
        val transition = AudioFocusPolicy.onFocusChange(
            state = state,
            focusChange = focusChange,
            isPlayWhenReady = player.playWhenReady,
            manualPause = BtScenarios.manualPause,
            allowDucking = allowDuck,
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
            // Не даём AOSP/HyperOS молча применять VolumeShaper (0.2× без коллбека).
            .setWillPauseWhenDucked(AudioFocusPolicy.USE_APP_MANAGED_DUCKING)
            .setOnAudioFocusChangeListener(focusListener, main)
            .build()
    } else {
        null
    }

    init {
        activeInstance = this
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            registerPlaybackCallbackApi26()
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun registerPlaybackCallbackApi26() {
        val manager = am ?: return
        val cb = object : AudioManager.AudioPlaybackCallback() {
            override fun onPlaybackConfigChanged(configs: List<AudioPlaybackConfiguration>) {
                if (released || !state.ducked) return
                val selfCount = if (player.isPlaying) 1 else 0
                val blockingCount = configs.count { AudioFocusPolicy.isBlockingAudioUsage(it.audioAttributes.usage) }
                val otherActive = (blockingCount - selfCount).coerceAtLeast(0)
                main.removeCallbacks(idleDuckRestoreTask)
                if (otherActive <= 0) {
                    main.postDelayed(idleDuckRestoreTask, AudioFocusPolicy.IDLE_DUCK_RESTORE_MS)
                }
            }
        }
        playbackCallback = cb
        runCatching { manager.registerAudioPlaybackCallback(cb, main) }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun unregisterPlaybackCallbackApi26() {
        val manager = am ?: return
        val cb = playbackCallback as? AudioManager.AudioPlaybackCallback ?: return
        playbackCallback = null
        runCatching { manager.unregisterAudioPlaybackCallback(cb) }
    }

    fun isHoldingFocus(): Boolean = state.hasFocus

    fun ensureFocusForPlayback() {
        if (released) return
        if (!SleepTimer.isActive() && player.volume < 0.99f && (!state.ducked || !Settings.duckOnFocus(appCtx))) {
            state = state.copy(ducked = false)
            isDucked = false
            duckedAtMs = 0L
            runCatching { player.volume = 1f }
        }
        if (player.playWhenReady && player.playbackState != Player.STATE_IDLE &&
            player.playbackState != Player.STATE_ENDED && (!state.hasFocus || state.ducked)
        ) {
            requestFocusInternal(isRetry = false)
        }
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
        val hadFocus = state.hasFocus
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
        } else if (!hadFocus) {
            AppLog.add("ФОКУС: получен (fg=${App.isForeground}, appDuck=${AudioFocusPolicy.USE_APP_MANAGED_DUCKING})")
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
            main.removeCallbacks(idleDuckRestoreTask)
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
        val target = if (!Settings.duckOnFocus(appCtx) && vol < 0.99f) 1f else vol
        // Не затираем плавное затухание активного таймера сна повышением громкости.
        if (SleepTimer.isActive() && target > player.volume) return
        runCatching { player.volume = target }
    }

    private fun otherActiveAudioCount(): Int {
        val manager = am ?: return 0
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return 0
        return runCatching {
            val total = manager.activePlaybackConfigurations.count {
                AudioFocusPolicy.isBlockingAudioUsage(it.audioAttributes.usage)
            }
            val selfCount = if (player.isPlaying) 1 else 0
            (total - selfCount).coerceAtLeast(0)
        }.getOrDefault(0)
    }

    private fun restoreFromStuckDuck() {
        main.removeCallbacks(duckWatchdogTask)
        main.removeCallbacks(idleDuckRestoreTask)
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
            if (released) return@post
            if (state.ducked) {
                restoreFromStuckDuck()
            } else if (!SleepTimer.isActive() && player.volume < 0.99f && !Settings.duckOnFocus(appCtx)) {
                runCatching { player.volume = 1f }
            }
        }
    }

    private fun abandonFocus() {
        val manager = am ?: return
        state = state.copy(hasFocus = false, ducked = false)
        isDucked = false
        duckedAtMs = 0L
        main.removeCallbacks(duckWatchdogTask)
        main.removeCallbacks(idleDuckRestoreTask)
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
        main.removeCallbacks(idleDuckRestoreTask)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            unregisterPlaybackCallbackApi26()
        }
        abandonFocus()
        pausedByFocus = false
        if (activeInstance === this) activeInstance = null
    }
}

/**
 * Форматирование и сравнение снимков состояния фонового аудио для диагностики в AppLog.
 * Вынесено в чистый Kotlin-объект без зависимостей от Android API для JVM-тестов.
 */
internal object BackgroundAudioAudit {
    data class Snapshot(
        val fgsRunning: Boolean,
        val playbackOngoing: Boolean,
        val playerVolume: Float,
        val streamVolume: Int,
        val streamMax: Int,
        val hasFocus: Boolean,
        val ducked: Boolean,
        val audioSessionId: Int,
        val effectSessionOpen: Boolean,
        val activeConfigs: Int,
        val audioMode: Int,
        val spatializerActive: Boolean,
    )

    fun format(s: Snapshot): String =
        "fgs=${s.fgsRunning} ongoing=${s.playbackOngoing} vol=${"%.2f".format(Locale.US, s.playerVolume)} " +
            "stream=${s.streamVolume}/${s.streamMax} focus=${s.hasFocus} duck=${s.ducked} sid=${s.audioSessionId} " +
            "fxSess=${s.effectSessionOpen} cfgs=${s.activeConfigs} mode=${s.audioMode} spat=${s.spatializerActive}"

    fun diffSummary(before: Snapshot, after: Snapshot): String? {
        val diffs = ArrayList<String>(6)
        if (before.fgsRunning != after.fgsRunning) diffs += "fgs:${before.fgsRunning}->${after.fgsRunning}"
        if (before.playbackOngoing != after.playbackOngoing) diffs += "ongoing:${before.playbackOngoing}->${after.playbackOngoing}"
        if (abs(before.playerVolume - after.playerVolume) > 0.01f) {
            diffs += "vol:${"%.2f".format(Locale.US, before.playerVolume)}->${"%.2f".format(Locale.US, after.playerVolume)}"
        }
        if (before.streamVolume != after.streamVolume || before.streamMax != after.streamMax) {
            diffs += "stream:${before.streamVolume}/${before.streamMax}->${after.streamVolume}/${after.streamMax}"
        }
        if (before.hasFocus != after.hasFocus) diffs += "focus:${before.hasFocus}->${after.hasFocus}"
        if (before.ducked != after.ducked) diffs += "duck:${before.ducked}->${after.ducked}"
        if (before.audioSessionId != after.audioSessionId) diffs += "sid:${before.audioSessionId}->${after.audioSessionId}"
        if (before.effectSessionOpen != after.effectSessionOpen) diffs += "fxSess:${before.effectSessionOpen}->${after.effectSessionOpen}"
        if (before.activeConfigs != after.activeConfigs) diffs += "cfgs:${before.activeConfigs}->${after.activeConfigs}"
        if (before.audioMode != after.audioMode) diffs += "mode:${before.audioMode}->${after.audioMode}"
        if (before.spatializerActive != after.spatializerActive) diffs += "spat:${before.spatializerActive}->${after.spatializerActive}"
        return if (diffs.isEmpty()) null else diffs.joinToString(", ")
    }
}
