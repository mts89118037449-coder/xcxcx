package com.questhorror.sound

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.SoundPool
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.questhorror.model.PartySettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** Интерфейс звукового режиссёра v1.0.0. */
interface AudioScareController {
    suspend fun playScare(scare: ScareDirector.Scare, onFlash: (Float) -> Unit = {})
    suspend fun playSubtleCue(soundId: String) {}
    suspend fun playKnockCount(count: Int) {}
    suspend fun playSoundSequence(soundIds: List<String>, gapMs: Long = 900L) {}
    suspend fun playMorseKnocks(groups: List<Int>) {}
    suspend fun playRingPulse() {}
    suspend fun playSoundTest(onFlash: (Float) -> Unit = {}) {}
    fun startAmbient() {}
    fun startAmbientForFamily(family: String) { startAmbient() }
    fun updateFearLevel(fearLevel: Int) {}
    fun duckAmbient(ducked: Boolean) {}
    fun pauseAmbientForSilence() {}
    fun stopAmbient() {}
    fun emergencyStop()
    fun updateSettings(settings: PartySettings)
    /** Накал эмбиента под таймер 0..1 (жуткий фон при ограниченном времени). */
    fun setTimerTension(intensity: Float) {}
    /** Зов игроков к телефону-базе: громкий звук + вибрация + вспышка экрана. */
    suspend fun playCallPlayers(onFlash: (Float) -> Unit = {}) {}
    /** Простучать заданный ритм (паузы между ударами, мс). */
    suspend fun playKnockPattern(gapsMs: List<Long>) {}
    /** Один удар сердца (последние 30 секунд таймера). */
    suspend fun playHeartbeatPulse() {}
    /** Короткая вибрация-подтверждение (тап/подъём телефона). */
    fun vibrateShort() {}
}

/**
 * Проигрыватель 27 реальных студийных аудиоассетов Quest Horror:
 *  - 4 эмбиента под разные семейства сценариев (MediaPlayer, плавный рост с уровнем страха);
 *  - 5 клипов реального концертного рояля Yamaha C5;
 *  - 18 CC0 хоррор-фоли и стингеров (включая single_knock.wav для заданий COUNT).
 */
class HorrorAudioController(context: Context) : AudioScareController {

    private val appContext = context.applicationContext
    private val stopped = AtomicBoolean(false)
    @Volatile private var settings = PartySettings()
    @Volatile private var ambientPlayer: MediaPlayer? = null
    @Volatile private var currentAmbientAsset: String? = null
    @Volatile private var ambientDuckFactor = 1.0f
    @Volatile private var ambientFearBoost = 0f
    @Volatile private var ambientPausedForSilence = false
    @Volatile private var timerTension = 0f

    private val soundPool: SoundPool = SoundPool.Builder()
        .setMaxStreams(8)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        )
        .build()

    private val soundIds = ConcurrentHashMap<String, Int>()
    private val loadedIds = ConcurrentHashMap.newKeySet<Int>()

    private val soundAssetMap = mapOf(
        "piano_dissonant" to "sounds/piano_dissonant.wav",
        "piano_wrong_arpeggio" to "sounds/piano_wrong_arpeggio.wav",
        "piano_lone_false_note" to "sounds/piano_lone_false_note.wav",
        "piano_low_toll" to "sounds/piano_low_toll.wav",
        "piano_cluster_stinger" to "sounds/piano_cluster_stinger.wav",
        "wall_knock" to "sounds/wall_knock.wav",
        "single_knock" to "sounds/single_knock.wav",
        "floor_creak" to "sounds/floor_creak.ogg",
        "creak_2" to "sounds/creak_2.ogg",
        "door_creak" to "sounds/door_creak.wav",
        "door_handle" to "sounds/door_handle.ogg",
        "door_close" to "sounds/door_close.ogg",
        "object_fall" to "sounds/object_fall.wav",
        "water_drip" to "sounds/water_drip.wav",
        "glass_touch" to "sounds/glass_touch.wav",
        "clock_tick" to "sounds/clock_tick.wav",
        "steps_behind_door" to "sounds/steps_behind_door.ogg",
        "step_wood_2" to "sounds/step_wood_2.ogg",
        "string_snap" to "sounds/string_snap.wav",
        "fridge_hum_stop" to "sounds/fridge_hum_stop.ogg",
        "horror_sting" to "sounds/horror_sting.ogg",
        "jumpscare_hit" to "sounds/jumpscare_hit.ogg",
        "heartbeat" to "sounds/heartbeat.ogg"
    )

    private val vibrator: Vibrator? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            appContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }.getOrNull()

    init {
        soundPool.setOnLoadCompleteListener { _, sampleId, status ->
            if (status == 0) loadedIds += sampleId
        }
    }

    override fun updateSettings(settings: PartySettings) {
        this.settings = settings
        applyAmbientVolume()
    }

    override fun updateFearLevel(fearLevel: Int) {
        ambientFearBoost = (fearLevel.coerceIn(0, 10) * 0.012f)
        applyAmbientVolume()
    }

    suspend fun warmUp() = withContext(Dispatchers.IO) {
        soundAssetMap.forEach { (key, path) ->
            if (soundIds.containsKey(key)) return@forEach
            runCatching {
                appContext.assets.openFd(path).use { afd ->
                    val id = soundPool.load(afd, 1)
                    if (id > 0) soundIds[key] = id
                }
            }
        }
    }

    override fun startAmbient() {
        startAmbientAsset("sounds/ambient_eerie.ogg")
    }

    override fun startAmbientForFamily(family: String) {
        val asset = when (family) {
            "supernatural", "cursed_objects" -> "sounds/ambient_water_drops.ogg"
            "house_space", "rituals" -> "sounds/ambient_wind.ogg"
            "experiments_tech", "time_memory", "found_phone" -> "sounds/ambient_ominous.ogg"
            "night_apartment" -> "sounds/ambient_eerie.ogg"
            else -> "sounds/ambient_eerie.ogg"
        }
        startAmbientAsset(asset)
    }

    private fun startAmbientAsset(assetPath: String) {
        stopped.set(false)
        ambientPausedForSilence = false
        if (ambientPlayer != null && currentAmbientAsset == assetPath) {
            runCatching {
                if (ambientPlayer?.isPlaying == false) ambientPlayer?.start()
                applyAmbientVolume()
            }
            return
        }
        stopAmbient()
        runCatching {
            val mp = MediaPlayer()
            appContext.assets.openFd(assetPath).use { afd ->
                mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            }
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            mp.isLooping = true
            mp.prepare()
            ambientPlayer = mp
            currentAmbientAsset = assetPath
            applyAmbientVolume()
            mp.start()
        }
    }

    override fun duckAmbient(ducked: Boolean) {
        ambientDuckFactor = if (ducked) 0.36f else 1.0f
        applyAmbientVolume()
    }

    override fun pauseAmbientForSilence() {
        ambientPausedForSilence = true
        runCatching { ambientPlayer?.setVolume(0f, 0f) }
    }

    override fun stopAmbient() {
        val mp = ambientPlayer
        ambientPlayer = null
        currentAmbientAsset = null
        runCatching {
            mp?.stop()
            mp?.release()
        }
    }

    private fun applyAmbientVolume() {
        val mp = ambientPlayer ?: return
        val vol = if (ambientPausedForSilence || stopped.get()) {
            0f
        } else {
            val master = settings.volumeLimitPercent.coerceIn(40, 100) / 100f
            val teen = if (settings.teenSafeMode) 0.72f else 1.0f
            ((0.18f + ambientFearBoost + timerTension * 0.22f) * master * teen * ambientDuckFactor).coerceIn(0f, 0.52f)
        }
        runCatching { mp.setVolume(vol, vol) }
    }

    override suspend fun playSubtleCue(soundId: String) {
        if (stopped.get()) return
        if (soundIds.isEmpty()) warmUp()
        val master = settings.volumeLimitPercent.coerceIn(40, 100) / 100f
        playAsset(soundId, (0.36f * master).coerceIn(0.14f, 0.50f))
        delay(680L)
    }

    override suspend fun playKnockCount(count: Int) {
        if (stopped.get() || count <= 0) return
        if (soundIds.isEmpty()) warmUp()
        val master = settings.volumeLimitPercent.coerceIn(40, 100) / 100f
        val vol = (0.78f * master).coerceIn(0.35f, 0.90f)
        delay(420L)
        repeat(count.coerceIn(1, 12)) {
            if (stopped.get()) return
            playAsset("single_knock", vol)
            delay(620L)
        }
        delay(350L)
    }

    override suspend fun playSoundSequence(soundIds: List<String>, gapMs: Long) {
        if (stopped.get() || soundIds.isEmpty()) return
        if (this.soundIds.isEmpty()) warmUp()
        val wasSilenced = ambientPausedForSilence
        runCatching { ambientPlayer?.setVolume(0f, 0f) }
        val master = settings.volumeLimitPercent.coerceIn(40, 100) / 100f
        val vol = (0.82f * master).coerceIn(0.35f, 0.92f)
        delay(350L)
        for (id in soundIds) {
            if (stopped.get()) break
            playAsset(id, vol)
            delay(gapMs.coerceIn(600L, 1800L))
        }
        delay(280L)
        if (!stopped.get() && !wasSilenced) {
            ambientPausedForSilence = false
            applyAmbientVolume()
        }
    }

    override suspend fun playMorseKnocks(groups: List<Int>) {
        if (stopped.get() || groups.isEmpty()) return
        if (soundIds.isEmpty()) warmUp()
        val wasSilenced = ambientPausedForSilence
        runCatching { ambientPlayer?.setVolume(0f, 0f) }
        val master = settings.volumeLimitPercent.coerceIn(40, 100) / 100f
        val vol = (0.80f * master).coerceIn(0.35f, 0.92f)
        delay(380L)
        groups.forEachIndexed { gi, count ->
            if (stopped.get()) return@forEachIndexed
            repeat(count.coerceIn(1, 9)) {
                if (stopped.get()) return@repeat
                playAsset("single_knock", vol)
                delay(360L)
            }
            if (gi < groups.lastIndex && !stopped.get()) {
                delay(1350L)
            }
        }
        delay(350L)
        if (!stopped.get() && !wasSilenced) {
            ambientPausedForSilence = false
            applyAmbientVolume()
        }
    }

    override suspend fun playRingPulse() {
        if (stopped.get()) return
        if (soundIds.isEmpty()) warmUp()
        val master = settings.volumeLimitPercent.coerceIn(40, 100) / 100f
        val vol = (0.68f * master).coerceIn(0.28f, 0.85f)
        repeat(2) {
            if (stopped.get()) return
            playAsset("clock_tick", vol * 0.8f)
            playAsset("heartbeat", vol)
            if (settings.vibrationEnabled) triggerVibration(5)
            delay(650L)
        }
    }

    override suspend fun playSoundTest(onFlash: (Float) -> Unit) {
        stopped.set(false)
        if (soundIds.isEmpty()) warmUp()
        val master = settings.volumeLimitPercent.coerceIn(40, 100) / 100f
        playAsset("wall_knock", 0.76f * master)
        delay(320L)
        if (settings.flashEnabled && !settings.teenSafeMode) onFlash(0.22f)
        playAsset("piano_dissonant", 0.85f * master)
        if (settings.vibrationEnabled) triggerVibration(6)
        delay(180L)
        onFlash(0f)
        delay(1600L)
    }

    override suspend fun playScare(scare: ScareDirector.Scare, onFlash: (Float) -> Unit) {
        stopped.set(false)
        if (soundIds.isEmpty()) warmUp()

        val wasSilenced = ambientPausedForSilence
        runCatching { ambientPlayer?.setVolume(0f, 0f) }
        delay(if (scare.kind == ScareDirector.Kind.BEFORE_FINAL) 680L else 390L)
        if (stopped.get()) return

        val master = settings.volumeLimitPercent.coerceIn(40, 100) / 100f
        val teenScale = if (settings.teenSafeMode) 0.72f else 1.0f
        val intensityScale = (0.55f + scare.intensity * 0.045f).coerceIn(0.55f, 1.0f)
        val mainVol = (master * teenScale * intensityScale).coerceIn(0.25f, 0.96f)

        val household = scare.sounds.firstOrNull { !it.startsWith("piano_") } ?: "wall_knock"
        playAsset(household, (mainVol * 0.90f).coerceAtMost(0.95f))
        if (settings.vibrationEnabled) triggerVibration(scare.intensity)

        delay(220L)
        if (stopped.get()) return

        if (settings.flashEnabled && !settings.teenSafeMode) {
            onFlash((0.12f + scare.intensity * 0.032f).coerceAtMost(0.45f))
        }
        val pianoId = scare.sounds.firstOrNull { it.startsWith("piano_") } ?: "piano_dissonant"
        playAsset(pianoId, mainVol)

        if (scare.kind == ScareDirector.Kind.BEFORE_FINAL || scare.kind == ScareDirector.Kind.STRANGER_VOICE) {
            delay(140L)
            if (!stopped.get()) {
                val sting = if (scare.kind == ScareDirector.Kind.STRANGER_VOICE) "jumpscare_hit" else "horror_sting"
                playAsset(sting, (mainVol * 0.72f).coerceAtMost(0.76f))
            }
        } else if (scare.sounds.count { it.startsWith("piano_") } > 1) {
            delay(500L)
            if (!stopped.get()) playAsset("piano_wrong_arpeggio", (mainVol * 0.65f).coerceAtMost(0.72f))
        }

        delay(170L)
        onFlash(0f)
        delay(1400L)

        if (!stopped.get() && !wasSilenced) {
            ambientPausedForSilence = false
            applyAmbientVolume()
        }
    }

    override fun setTimerTension(intensity: Float) {
        timerTension = intensity.coerceIn(0f, 1f)
        applyAmbientVolume()
    }

    override suspend fun playCallPlayers(onFlash: (Float) -> Unit) {
        if (stopped.get()) return
        if (soundIds.isEmpty()) warmUp()
        val master = settings.volumeLimitPercent.coerceIn(40, 100) / 100f
        repeat(3) {
            if (stopped.get()) return
            playAsset("wall_knock", (0.9f * master).coerceAtMost(0.95f))
            if (settings.vibrationEnabled) triggerVibration(7)
            if (settings.flashEnabled && !settings.teenSafeMode) onFlash(0.35f)
            delay(420L)
            onFlash(0f)
            delay(380L)
        }
    }

    override suspend fun playKnockPattern(gapsMs: List<Long>) {
        if (stopped.get()) return
        if (soundIds.isEmpty()) warmUp()
        val master = settings.volumeLimitPercent.coerceIn(40, 100) / 100f
        val vol = (0.85f * master).coerceIn(0.4f, 0.95f)
        delay(400L)
        playAsset("single_knock", vol)
        for (gap in gapsMs) {
            if (stopped.get()) return
            delay(gap.coerceIn(150L, 2500L))
            playAsset("single_knock", vol)
        }
        delay(400L)
    }

    override suspend fun playHeartbeatPulse() {
        if (stopped.get()) return
        if (soundIds.isEmpty()) warmUp()
        val master = settings.volumeLimitPercent.coerceIn(40, 100) / 100f
        playAsset("heartbeat", (0.8f * master).coerceAtMost(0.9f))
        if (settings.vibrationEnabled) triggerVibration(4)
    }

    override fun vibrateShort() {
        if (settings.vibrationEnabled) triggerVibration(3)
    }

    override fun emergencyStop() {
        stopped.set(true)
        timerTension = 0f
        runCatching { vibrator?.cancel() }
        runCatching { soundPool.autoPause() }
        stopAmbient()
    }

    fun release() {
        emergencyStop()
        runCatching { soundPool.release() }
    }

    private fun playAsset(id: String, volume: Float) {
        val sampleId = soundIds[id] ?: soundIds["wall_knock"] ?: return
        runCatching { soundPool.play(sampleId, volume.coerceIn(0f, 0.96f), volume.coerceIn(0f, 0.96f), 1, 0, 1.0f) }
    }

    private fun triggerVibration(intensity: Int) {
        val v = vibrator ?: return
        if (!v.hasVibrator()) return
        val strong = if (settings.teenSafeMode) (intensity * 14).coerceIn(35, 110)
        else (intensity * 22).coerceIn(75, 220)
        runCatching {
            val timings = longArrayOf(0, 65, 50, 120, 55, 160)
            val amps = intArrayOf(0, strong, 0, (strong * 0.75f).toInt(), 0, strong)
            v.vibrate(VibrationEffect.createWaveform(timings, amps, -1))
        }
    }
}
