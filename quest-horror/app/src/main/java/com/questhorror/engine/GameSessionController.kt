package com.questhorror.engine

import com.questhorror.model.AudioPuzzleData
import com.questhorror.model.AudioPuzzleKind
import com.questhorror.model.ChatClueLine
import com.questhorror.model.DramaAct
import com.questhorror.model.FoundPhoneHook
import com.questhorror.model.GameState
import com.questhorror.model.IncomingCallData
import com.questhorror.model.PartyRecord
import com.questhorror.model.PinCrackData
import com.questhorror.model.Player
import com.questhorror.model.PlayerFinale
import com.questhorror.model.QuestTask
import com.questhorror.model.Role
import com.questhorror.model.SensorTrialData
import com.questhorror.model.SensorTrialKind
import com.questhorror.model.TaskType
import com.questhorror.sensor.NoOpSensorMonitor
import com.questhorror.sensor.SensorMonitor
import com.questhorror.sound.AudioScareController
import com.questhorror.sound.ScareDirector
import com.questhorror.voice.HeardAnswer
import com.questhorror.voice.Identification
import com.questhorror.voice.NarratorEngine
import com.questhorror.voice.VoiceEngine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/**
 * Конечный автомат игровой партии Quest Horror v2.0.0.
 * Полная поддержка всех 16 типов заданий (включая PIN-код, звонки, переписки, аудиопазлы,
 * шёпот на ухо через датчик приближения, физические датчики и блиц-допрос),
 * эффекта «перехвата телефона» на 2% заряда и памяти прошлых ночей.
 */
class GameSessionController(
    private val voiceEngine: VoiceEngine,
    private val narrator: NarratorEngine,
    private val audioScares: AudioScareController,
    private val scareDirector: ScareDirector = ScareDirector(),
    private val sensorMonitor: SensorMonitor = NoOpSensorMonitor(),
    private val pauseBetweenLinesMs: Long = 550L,
    private val ritualCountdownSeconds: Int = 0,
    private val onStatePersist: ((GameState) -> Unit)? = null,
    private val onFinished: ((GameState, PartyRecord) -> Unit)? = null
) {

    enum class Phase {
        IDLE, FOUND_PHONE_ENTRY, NARRATING, LISTENING, SILENCE_CHECK,
        PIN_CRACK, INCOMING_CALL, CHAT_DETECTIVE, AUDIO_PUZZLE, EARPIECE_SECRET,
        SENSOR_TRIAL, BLITZ_INTERROGATION, SCARE, PAUSED, STOPPED, FINALE,
        MECHANIC
    }

    data class GameUiState(
        val phase: Phase = Phase.IDLE,
        val chapterIndex: Int = 0,
        val totalChapters: Int = 0,
        val actTitle: String = "",
        val currentTaskTitle: String = "",
        val currentTaskType: TaskType? = null,
        val lastLine: String = "",
        val whisperHint: String = "",
        val partialHeard: String = "",
        val lastHeardText: String = "",
        val statusLabel: String = "",
        val ritualSecondsLeft: Int = 0,
        val micRms: Float = 0f,
        val flashAlpha: Float = 0f,
        val micError: String? = null,
        val isPaused: Boolean = false,
        val isStopped: Boolean = false,
        val isCompleted: Boolean = false,
        val scenarioTitle: String = "",
        val scenarioSecret: String = "",
        val seed: Long = 0L,
        val strangerEvents: Int = 0,
        val finales: List<PlayerFinale> = emptyList(),
        val players: List<Player> = emptyList(),
        val activeTaskTargetName: String? = null,
        val foundPhoneHook: FoundPhoneHook = FoundPhoneHook(),
        val currentArtifactLabel: String = "",
        val activePinData: PinCrackData? = null,
        val pinAttemptsLeft: Int = 4,
        val pinErrorShake: Int = 0,
        val activeCallData: IncomingCallData? = null,
        val activeChatLines: List<ChatClueLine> = emptyList(),
        val activeChatHeader: String = "",
        val activeAudioPuzzle: AudioPuzzleData? = null,
        val activeEarpieceTarget: String? = null,
        val earpieceNearState: Boolean = false,
        val activeSensorData: SensorTrialData? = null,
        val sensorProgressText: String = "",
        val sensorRevealedText: String = "",
        val sensorAvailable: Boolean = true,
        val blitzIndex: Int = 0,
        val blitzTotal: Int = 0,
        val requireWhisper: Boolean = false,
        val batteryPercentDisplay: Int = 13,
        // Пакет 2.1.0: видимый таймер (единый снимок для экрана/голоса/эмбиента).
        val timerTitle: String = "",
        val timerRemainingSec: Int = 0,
        val timerTotalSec: Int = 0,
        val timerFractionLeft: Float = 1f,
        val timerPhase: QuestTimer.Phase = QuestTimer.Phase.CALM,
        val timerFormatted: String = "",
        // Честная реальность: слышимость, режим базы, датчики.
        val hearingLabel: String = "",
        val phoneBaseMode: Boolean = true,
        val subtitlesAlways: Boolean = true,
        val realityLabel: String = "",
        val backstoryTitle: String = "",
        val storyBeat: String = "",
        // Механики 2.1.0.
        val activeMechanic: com.questhorror.model.MechanicData? = null,
        val fakeMessageSender: String = "",
        val fakeMessageText: String = "",
        val compassErrorDeg: Float = 0f,
        val compassAvailable: Boolean = false,
        val knockBeatsHeard: Int = 0,
        val knockBeatsTotal: Int = 0
    )

    private val _uiState = MutableStateFlow(GameUiState())
    val uiState: StateFlow<GameUiState> = _uiState.asStateFlow()

    @Volatile var currentState: GameState? = null
        private set

    private var sessionJob: Job? = null
    private var sessionScope: CoroutineScope? = null
    private var randomScareJob: Job? = null
    private val paused = AtomicBoolean(false)
    private val stopped = AtomicBoolean(false)
    private val skipRitual = AtomicBoolean(false)
    private val isSpeakingOrScaring = AtomicBoolean(false)
    private var manualInputDeferred: CompletableDeferred<HeardAnswer>? = null
    private var pinInputDeferred: CompletableDeferred<String>? = null
    private var callChoiceDeferred: CompletableDeferred<Boolean>? = null
    private var earpieceManualDeferred: CompletableDeferred<Boolean>? = null
    private var sensorManualDeferred: CompletableDeferred<Boolean>? = null
    private var activeAudioPuzzleRef: AudioPuzzleData? = null
    private var director: DirectorBrain? = null
    private var timerJob: Job? = null
    private var activeTimer: QuestTimer? = null
    private var mechanicDeferred: CompletableDeferred<Boolean>? = null
    private var lastPlayerPhrase: String = ""
    private var lastPlayerPhraseName: String = ""
    @Volatile var torchBlink: (suspend (String) -> Boolean)? = null

    fun start(state: GameState, scope: CoroutineScope) {
        emergencyStop(notify = false)
        currentState = state
        paused.set(false)
        stopped.set(false)
        skipRitual.set(false)
        scareDirector.updateSettings(state.settings)
        audioScares.updateSettings(state.settings)
        val brain = DirectorBrain(state.scenario.family, state.scenario.title, kotlin.random.Random(state.seed))
        director = brain
        val persona = brain.voicePersona()
        narrator.setPersona(persona.pitch, persona.rate)
        sensorMonitor.startRealityWatch()
        audioScares.updateFearLevel(state.fearLevel)
        narrator.updateVolumeLimit(state.settings.volumeLimitPercent)

        _uiState.value = GameUiState(
            phase = if (ritualCountdownSeconds > 0 && state.chapter == 0) Phase.FOUND_PHONE_ENTRY else Phase.NARRATING,
            chapterIndex = state.chapter,
            totalChapters = state.tasks.size,
            actTitle = state.tasks.getOrNull(state.chapter)?.act?.titleRu ?: DramaAct.INTRO.titleRu,
            scenarioTitle = state.scenario.title,
            scenarioSecret = state.scenario.secret,
            seed = state.seed,
            players = state.players,
            ritualSecondsLeft = if (state.chapter == 0) ritualCountdownSeconds else 0,
            foundPhoneHook = state.scenario.script.foundPhoneHook,
            currentArtifactLabel = "",
            batteryPercentDisplay = state.scenario.script.foundPhoneHook.batteryPercent,
            phoneBaseMode = state.settings.phoneBaseMode,
            subtitlesAlways = state.settings.subtitlesAlways,
            backstoryTitle = state.backstoryTitle
        )

        sessionScope = scope
        audioScares.startAmbientForFamily(state.scenario.family)
        randomScareJob = scope.launch { runRandomScareLoop(state) }
        sessionJob = scope.launch { runSession(state) }
    }

    fun unlockFoundPhone() { skipRitual.set(true) }

    fun skipRitualIntro() = unlockFoundPhone()

    fun pause() {
        if (stopped.get() || _uiState.value.isCompleted) return
        paused.set(true)
        voiceEngine.stopListening()
        audioScares.duckAmbient(true)
        _uiState.update { it.copy(phase = Phase.PAUSED, isPaused = true, statusLabel = "Пауза") }
    }

    fun resume() {
        if (stopped.get() || _uiState.value.isCompleted) return
        paused.set(false)
        audioScares.duckAmbient(false)
        _uiState.update { it.copy(isPaused = false, micError = null, statusLabel = "") }
    }

    fun emergencyStop(notify: Boolean = true) {
        stopped.set(true)
        paused.set(false)
        randomScareJob?.cancel()
        sessionJob?.cancel()
        manualInputDeferred?.cancel(); manualInputDeferred = null
        pinInputDeferred?.cancel(); pinInputDeferred = null
        callChoiceDeferred?.cancel(); callChoiceDeferred = null
        earpieceManualDeferred?.cancel(); earpieceManualDeferred = null
        sensorManualDeferred?.cancel(); sensorManualDeferred = null
        sensorMonitor.cancel()
        sensorMonitor.stopRealityWatch()
        stopTimer()
        mechanicDeferred?.cancel(); mechanicDeferred = null
        voiceEngine.stopListening()
        narrator.stopImmediately()
        audioScares.emergencyStop()
        if (notify) {
            _uiState.update {
                it.copy(
                    phase = Phase.STOPPED,
                    isStopped = true,
                    isPaused = false,
                    flashAlpha = 0f,
                    micRms = 0f,
                    statusLabel = "Игра экстренно остановлена"
                )
            }
        }
    }

    fun submitManualFallback(playerId: String?, text: String) {
        val state = currentState ?: return
        val player = state.players.firstOrNull { it.id == playerId }
        val phrase = if (player != null) "Я, ${player.name}, отвечаю: $text" else text
        manualInputDeferred?.complete(HeardAnswer(phrase, FloatArray(0), peakRms = 0.5f))
        resume()
    }

    fun submitPinCode(code: String) {
        pinInputDeferred?.complete(code.filter { it.isDigit() })
    }

    fun answerIncomingCall(accepted: Boolean) {
        callChoiceDeferred?.complete(accepted)
    }

    fun confirmEarpieceManual() {
        earpieceManualDeferred?.complete(true)
    }

    fun confirmSensorManual() {
        sensorManualDeferred?.complete(true)
    }

    fun replayAudioPuzzle(scope: CoroutineScope) {
        val puzzle = activeAudioPuzzleRef ?: return
        if (stopped.get()) return
        scope.launch {
            playAudioPuzzleMedia(puzzle, announceSplit = false)
        }
    }

    fun updateMicRms(rms: Float) {
        _uiState.update { it.copy(micRms = rms.coerceIn(0f, 1f)) }
    }

    fun updatePartialText(text: String) {
        _uiState.update { it.copy(partialHeard = text) }
    }

    /** UI механик: фото сделано (яркость кадра и возраст снимка — честная проверка). */
    fun submitPhotoResult(avgLuma: Float, photoAgeSec: Long) {
        val task = currentState?.tasks?.getOrNull(currentState?.chapter ?: -1) ?: return
        val expected = task.mechanic?.photoBrightness ?: "any"
        mechanicDeferred?.complete(MechanicsBank.photoProofOk(expected, avgLuma, photoAgeSec))
    }

    /** UI механик: код с QR-карточки (скан или ручной ввод). */
    fun submitQrCode(code: String) {
        val task = currentState?.tasks?.getOrNull(currentState?.chapter ?: -1) ?: return
        mechanicDeferred?.complete(code.filter { it.isDigit() } == (task.mechanic?.code ?: ""))
    }

    /** UI механик: подтверждение зеркала/компаса/фото-подмены кнопкой. */
    fun confirmMechanic(ok: Boolean = true) {
        mechanicDeferred?.complete(ok)
    }

    // --- Видимый таймер на монотонном дедлайне: экран, голос и эмбиент из одного снимка ---
    private fun startTimer(title: String, totalSec: Int) {
        val scope = sessionScope ?: return
        stopTimer()
        if (totalSec <= 0) return
        val timer = QuestTimer(title, totalSec) { System.nanoTime() / 1_000_000L }
        activeTimer = timer
        timer.start()
        timerJob = scope.launch {
            var lastHeartbeatSec = -1
            while (!stopped.get()) {
                if (paused.get()) {
                    if (!timer.isPaused) timer.pause()
                } else if (timer.isPaused) {
                    timer.resume()
                }
                val snap = with(QuestTimer.Companion) { timer.snapshot() }
                _uiState.update {
                    it.copy(
                        timerTitle = snap.title,
                        timerRemainingSec = snap.remainingSec,
                        timerTotalSec = snap.totalSec,
                        timerFractionLeft = snap.fractionLeft,
                        timerPhase = snap.phase,
                        timerFormatted = snap.formatted
                    )
                }
                audioScares.setTimerTension(snap.ambientIntensity)
                if (snap.phase == QuestTimer.Phase.FINAL_30 && snap.remainingSec != lastHeartbeatSec && !paused.get()) {
                    lastHeartbeatSec = snap.remainingSec
                    if (snap.remainingSec % 5 == 0 || snap.remainingSec <= 5) {
                        audioScares.playHeartbeatPulse()
                    }
                }
                if (snap.phase == QuestTimer.Phase.EXPIRED) break
                delay(200L)
            }
            audioScares.setTimerTension(0f)
        }
    }

    private fun stopTimer() {
        timerJob?.cancel()
        timerJob = null
        activeTimer = null
        audioScares.setTimerTension(0f)
        _uiState.update {
            it.copy(timerTitle = "", timerRemainingSec = 0, timerTotalSec = 0, timerFormatted = "")
        }
    }

    private suspend fun runSession(state: GameState) {
        if (state.chapter == 0 && ritualCountdownSeconds > 0) {
            audioScares.playSubtleCue("clock_tick")
            for (sec in ritualCountdownSeconds downTo 1) {
                if (checkCancelled() || skipRitual.get()) break
                _uiState.update {
                    it.copy(
                        phase = Phase.FOUND_PHONE_ENTRY,
                        ritualSecondsLeft = sec,
                        statusLabel = "Найденный телефон · автозапуск через $sec с"
                    )
                }
                delayQuietly(1000L)
            }
            if (!checkCancelled()) {
                audioScares.playSubtleCue("door_handle")
            }
            _uiState.update { it.copy(ritualSecondsLeft = 0) }
        }

        if (state.chapter == 0) {
            val names = state.players.joinToString(", ") { it.name }
            val firstRoom = state.tasks.firstOrNull()?.point?.room ?: "комната"
            val hookWhisper = state.scenario.script.foundPhoneHook.openingWhisper
            if (hookWhisper.isNotBlank() && !checkCancelled()) {
                val line = hookWhisper
                    .replace("{players}", names)
                    .replace("{firstRoom}", firstRoom)
                say(line, whisper = true, fear = state.fearLevel)
                delayQuietly(pauseBetweenLinesMs)
            }
            if (!state.lastNightMemory.isNullOrBlank() && !checkCancelled()) {
                say(state.lastNightMemory, whisper = true, fear = state.fearLevel)
                delayQuietly(pauseBetweenLinesMs / 2)
            }
            // Телефон чувствует, что его взяли в руки при запуске квеста.
            if (sensorMonitor.hasAccelerometer && !checkCancelled()) {
                val pickedUp = sensorMonitor.awaitPickup(6_000L) { msg ->
                    _uiState.update { it.copy(realityLabel = msg) }
                }
                if (!checkCancelled()) {
                    if (pickedUp) {
                        audioScares.vibrateShort()
                        say("Я чувствую ваши руки… Хорошо. Теперь положите меня на видное место — и не выключайте экран.", whisper = true, fear = state.fearLevel)
                    } else if (state.settings.phoneBaseMode) {
                        say("Я лежу и жду. Подходите отвечать рядом со мной — из другой комнаты я вас не услышу.", whisper = true, fear = state.fearLevel)
                    }
                    _uiState.update { it.copy(realityLabel = "") }
                }
            }
            // Предыстория под сценарий и квартиру, со звуковым сопровождением.
            if (state.backstoryOpening.isNotBlank() && !checkCancelled()) {
                val soundId = BackstoryGenerator.generate(
                    state.scenario, state.tasks.map { it.point }.distinctBy { it.id },
                    state.players.map { it.name }, kotlin.random.Random(state.seed)
                ).openingSoundId
                audioScares.playSubtleCue(soundId)
                say(state.backstoryOpening, whisper = false, fear = state.fearLevel)
                delayQuietly(pauseBetweenLinesMs)
            }
            val introLines = state.scenario.script.introLines.ifEmpty {
                listOf("Вы сами оставили меня на видном месте. Я слышу всех вас: $names.")
            }
            for (raw in introLines) {
                if (checkCancelled()) return
                val line = raw.replace("{players}", names)
                    .replace("{firstRoom}", firstRoom)
                say(line, whisper = false, fear = state.fearLevel)
                delayQuietly(pauseBetweenLinesMs)
            }
            for (player in state.players) {
                if (checkCancelled()) return
                val roleWhisper = player.role?.let { state.scenario.script.roleWhispers[it] }
                if (!roleWhisper.isNullOrBlank()) {
                    say("${player.name}… $roleWhisper", whisper = true, fear = state.fearLevel)
                    delayQuietly(pauseBetweenLinesMs / 2)
                }
            }
        }

        var falseFinalePlayed = false
        var midTwistPlayed = false
        val startBattery = state.scenario.script.foundPhoneHook.batteryPercent
        while (state.chapter < state.tasks.size) {
            if (checkCancelled()) return
            val task = state.tasks[state.chapter]
            val targetPlayer = state.players.firstOrNull { it.id == task.targetPlayerId }
            audioScares.updateFearLevel(state.fearLevel)

            val dynBattery = if (falseFinalePlayed) 2 else {
                val drop = ((state.chapter.toFloat() / state.tasks.size.coerceAtLeast(1)) * (startBattery - 3).coerceAtLeast(1)).toInt()
                (startBattery - drop).coerceAtLeast(3)
            }

            // Короткий перелом «Разлом» в середине длинной партии (10+ сцен).
            if (state.tasks.size >= 10 && !midTwistPlayed && state.chapter == state.tasks.size / 2) {
                midTwistPlayed = true
                audioScares.pauseAmbientForSilence()
                triggerScare(state, ScareDirector.Kind.RANDOM_TIME)
                say("Половина ночи позади… И теперь каждый из вас слышит не только меня.", whisper = true, fear = state.fearLevel + 1)
                audioScares.startAmbientForFamily(state.scenario.family)
            }

            if (task.act == DramaAct.FALSE_FINALE && !falseFinalePlayed) {
                falseFinalePlayed = true
                _uiState.update { it.copy(batteryPercentDisplay = 2) }
                val falseLine = state.scenario.script.falseFinaleLine
                if (falseLine.isNotBlank()) {
                    audioScares.pauseAmbientForSilence()
                    say(falseLine, whisper = true, fear = state.fearLevel)
                    delayQuietly((pauseBetweenLinesMs * 3).coerceAtMost(2500L))
                    triggerScare(state, ScareDirector.Kind.BEFORE_FINAL)
                    val climaxLine = state.scenario.script.climaxLine
                    if (climaxLine.isNotBlank()) say(climaxLine, whisper = false, fear = state.fearLevel + 2)
                    audioScares.startAmbientForFamily(state.scenario.family)
                }
            }

            // Связность: сцена вытекает из предыдущей и предыстории.
            if (task.linkLine.isNotBlank() && !checkCancelled()) {
                say(task.linkLine, whisper = true, fear = state.fearLevel)
                delayQuietly(pauseBetweenLinesMs / 2)
            }
            if (task.act == DramaAct.CLIMAX && !checkCancelled()) {
                director?.causalCallback()?.let { callback ->
                    say(callback, whisper = false, fear = state.fearLevel + 1)
                    delayQuietly(pauseBetweenLinesMs / 2)
                }
            }
            // Психологическая уловка Muse: припоминает прошлые ошибки по имени или слегка врёт в narrator_lies.
            maybeWhisperMemoryTaunt(state, targetPlayer)

            activeAudioPuzzleRef = task.audioPuzzle
            _uiState.update {
                val lux = sensorMonitor.currentLux()
                it.copy(
                    realityLabel = buildString {
                        if (state.settings.phoneBaseMode) append("Телефон-база · ")
                        if (sensorMonitor.isMoving()) append("телефон в руках · ") else append("телефон лежит · ")
                        if (lux != null) append(if (lux < 25f) "темно (${lux.toInt()} лк)" else "светло (${lux.toInt()} лк)")
                        else append("датчика света нет")
                    }
                )
            }
            _uiState.update {
                it.copy(
                    chapterIndex = state.chapter,
                    actTitle = task.act.titleRu,
                    currentTaskTitle = task.title,
                    currentTaskType = task.type,
                    currentArtifactLabel = task.phoneArtifactLabel,
                    whisperHint = task.whisperHint,
                    activeTaskTargetName = targetPlayer?.name,
                    partialHeard = "",
                    lastHeardText = "",
                    micError = null,
                    activePinData = task.pinData,
                    pinAttemptsLeft = 4,
                    activeCallData = task.callData,
                    activeChatLines = task.chatLines,
                    activeChatHeader = if (task.type == TaskType.CHAT_DETECTIVE) task.phoneArtifactLabel else "",
                    activeAudioPuzzle = task.audioPuzzle,
                    activeEarpieceTarget = if (task.type == TaskType.EARPIECE_SECRET) targetPlayer?.name else null,
                    earpieceNearState = false,
                    activeSensorData = task.sensorData,
                    sensorProgressText = "",
                    sensorRevealedText = "",
                    requireWhisper = task.requireWhisper,
                    storyBeat = task.storyBeat,
                    activeMechanic = task.mechanic,
                    batteryPercentDisplay = dynBattery
                )
            }
            onStatePersist?.invoke(state)

            when (task.type) {
                TaskType.SILENCE -> runSilenceTask(state, task)
                TaskType.PIN_CRACK -> runPinCrackTask(state, task)
                TaskType.INCOMING_CALL -> runIncomingCallTask(state, task)
                TaskType.CHAT_DETECTIVE -> runChatDetectiveTask(state, task)
                TaskType.AUDIO_PUZZLE -> runAudioPuzzleTask(state, task)
                TaskType.EARPIECE_SECRET -> runEarpieceSecretTask(state, task, targetPlayer)
                TaskType.SENSOR_TRIAL -> runSensorTrialTask(state, task)
                TaskType.BLITZ_INTERROGATION -> runBlitzInterrogationTask(state, task, targetPlayer)
                TaskType.PHOTO_PROOF, TaskType.PHOTO_SWAP, TaskType.MIRROR, TaskType.QR_HUNT,
                TaskType.KNOCK_RHYTHM, TaskType.FLASH_CODE, TaskType.COMPASS,
                TaskType.REVERSE_VOICE, TaskType.FAKE_MESSAGE,
                TaskType.DIAL_CODE, TaskType.PHANTOM_GALLERY ->
                    runMechanicTask(state, task, targetPlayer)
                else -> runVoiceTask(state, task, targetPlayer)
            }
            activeAudioPuzzleRef = null
            if (checkCancelled()) return

            state.chapter++
            state.fearLevel = (state.fearLevel + 1).coerceAtMost(10)
            audioScares.updateFearLevel(state.fearLevel)
            onStatePersist?.invoke(state)
        }

        if (checkCancelled()) return
        audioScares.pauseAmbientForSilence()
        triggerScare(state, ScareDirector.Kind.BEFORE_FINAL)
        val finales = FinaleCalculator.computeFinales(state)
        state.finales.clear()
        state.finales.addAll(finales)
        state.isCompleted = true
        randomScareJob?.cancel()

        val record = PartyRecord(
            id = "rec_${UUID.randomUUID().toString().take(8)}",
            timestampMs = System.currentTimeMillis(),
            seed = state.seed,
            scenarioId = state.scenario.id,
            scenarioTitle = state.scenario.title,
            durationName = state.settings.duration.titleRu,
            scareLevelName = state.settings.scareLevel.titleRu,
            strangerEvents = state.strangerEvents,
            finales = finales
        )
        onFinished?.invoke(state, record)

        _uiState.update {
            it.copy(
                phase = Phase.FINALE,
                isCompleted = true,
                finales = finales,
                players = state.players,
                strangerEvents = state.strangerEvents,
                statusLabel = "Партия завершена"
            )
        }

        say("Игра окончена… Но я запомнила каждого.", whisper = true, fear = state.fearLevel)
        for (f in finales) {
            if (checkCancelled()) return
            say("${f.finalTitle}. ${f.finalText}", whisper = false, fear = state.fearLevel)
            delayQuietly(pauseBetweenLinesMs)
        }
        audioScares.stopAmbient()
    }

    private suspend fun maybeWhisperMemoryTaunt(state: GameState, target: Player?) {
        val offender = target?.takeIf { it.mistakes > 0 }
            ?: state.players.firstOrNull { it.mistakes > 0 || it.role == Role.SUSPECT || it.role == Role.LIAR }
            ?: return
        if (state.scenario.id == "narrator_lies" && state.chapter == 1) {
            say("Кстати, ${offender.name}, не верь тому, что сейчас услышишь… Или наоборот.", whisper = true, fear = state.fearLevel)
        } else if (state.fearLevel >= 3 && offender.mistakes >= 1 && state.chapter % 2 == 1) {
            say("${offender.name}, я всё ещё помню твою прошлую ошибку. На этот раз не спеши.", whisper = true, fear = state.fearLevel)
        }
    }

    private suspend fun runSilenceTask(state: GameState, task: QuestTask) {
        say(task.prompt, whisper = false, fear = state.fearLevel)
        waitIfPaused()
        if (checkCancelled()) return

        audioScares.pauseAmbientForSilence()
        val totalSec = task.silenceDurationSec.coerceAtLeast(6)
        val firstHalf = totalSec / 2
        val secondHalf = (totalSec - firstHalf).coerceAtLeast(3)

        _uiState.update { it.copy(phase = Phase.SILENCE_CHECK, statusLabel = "Тишина ($totalSec сек)…") }
        startTimer("Тишина", totalSec)
        val quiet1 = voiceEngine.monitorSilence(firstHalf) { rms -> updateMicRms(rms) }
        if (checkCancelled()) return

        if (quiet1) {
            isSpeakingOrScaring.set(true)
            try {
                audioScares.playSubtleCue(if (state.fearLevel >= 3) "steps_behind_door" else "floor_creak")
            } finally {
                isSpeakingOrScaring.set(false)
            }
            delayQuietly(350L)
        }

        val quiet2 = if (quiet1 && !checkCancelled()) {
            voiceEngine.monitorSilence(secondHalf) { rms -> updateMicRms(rms) }
        } else false
        if (checkCancelled()) return

        if (quiet1 && quiet2) {
            state.players.forEach { it.trust += 1 }
            say(task.correctLine, whisper = true, fear = state.fearLevel)
        } else {
            state.fearLevel = (state.fearLevel + 2).coerceAtMost(10)
            state.players.forEach { it.mistakes += 1 }
            triggerScare(state, ScareDirector.Kind.SILENCE)
            say(task.wrongLine, whisper = false, fear = state.fearLevel)
        }
        stopTimer()
        audioScares.startAmbientForFamily(state.scenario.family)
        delayQuietly(pauseBetweenLinesMs)
    }

    private suspend fun runVoiceTask(state: GameState, task: QuestTask, targetPlayer: Player?) {
        val hasAnyVoiceProfile = state.players.any { it.hasVoiceProfile }
        say(task.prompt, whisper = false, fear = state.fearLevel)

        // Для задания COUNT телефон реально отстукивает N стуков в тишине!
        if (task.type == TaskType.COUNT && task.expectedCount > 0) {
            audioScares.pauseAmbientForSilence()
            delayQuietly(300L)
            isSpeakingOrScaring.set(true)
            try {
                audioScares.playKnockCount(task.expectedCount)
            } finally {
                isSpeakingOrScaring.set(false)
            }
            audioScares.startAmbientForFamily(state.scenario.family)
        }

        var attemptsLeft = 5
        var wrongCount = 0
        var emptyMicStreak = 0
        var unknownSpeakerRetries = 0
        var weakHearingStreak = 0
        val reactedIntents = mutableSetOf<PhraseInterpreter.Intent>()
        var hintGiven = false

        while (attemptsLeft > 0) {
            waitIfPaused()
            if (checkCancelled()) return

            val askStartMs = System.currentTimeMillis()
            _uiState.update {
                it.copy(
                    phase = Phase.LISTENING,
                    statusLabel = when {
                        targetPlayer != null -> "Жду ответ: ${targetPlayer.name}"
                        task.type == TaskType.COUNT -> "Назови число стуков…"
                        task.type == TaskType.SEQUENCE -> "Повтори 3 слова…"
                        task.type == TaskType.RITUAL -> "Скажи «готово»…"
                        else -> "Слушаю…"
                    },
                    partialHeard = ""
                )
            }
            val heard = awaitAnswer()
            if (checkCancelled()) return

            if (heard.text.isNotBlank()) {
                _uiState.update { it.copy(lastHeardText = heard.text, micError = null) }
            }

            if (AnswerMatcher.isEmergencyStopPhrase(heard.text)) {
                emergencyStop(notify = true)
                return
            }

            if (heard.text.isBlank() && heard.audio.isEmpty() && heard.peakRms <= 0f) {
                emptyMicStreak++
                _uiState.update {
                    it.copy(micError = "Микрофон не передаёт звук. Откройте ПАУЗА, чтобы ввести ответ вручную или проверить доступ.")
                }
                if (emptyMicStreak >= 2) {
                    pause()
                    return
                }
                attemptsLeft--
                continue
            }

            if (heard.text.isBlank()) {
                // Честная слышимость: не притворяемся, что расслышали.
                val assessment = HearingQuality.assess(heard.peakRms, heard.text, weakHearingStreak)
                weakHearingStreak++
                _uiState.update { it.copy(hearingLabel = assessment.labelRu) }
                attemptsLeft--
                if (state.settings.phoneBaseMode && assessment.action == HearingQuality.Action.CALL_CLOSER) {
                    audioScares.playCallPlayers { alpha -> _uiState.update { it.copy(flashAlpha = alpha) } }
                    say(HearingQuality.callLine(weakHearingStreak - 1), whisper = false, fear = state.fearLevel)
                } else if (assessment.action == HearingQuality.Action.OFFER_TAP_INPUT) {
                    say("Я не разбираю слов. Подойдите к телефону — или введите ответ тапом на паузе.", whisper = false, fear = state.fearLevel)
                } else {
                    say("Я почти не слышу… Подойди ближе ко мне и повтори.", whisper = true, fear = state.fearLevel)
                }
                continue
            }
            weakHearingStreak = 0
            _uiState.update { it.copy(hearingLabel = HearingQuality.assess(heard.peakRms, heard.text).labelRu) }

            // Контроль шёпота: если задача требует шёпот, а игрок заговорил слишком громко.
            if (task.requireWhisper && heard.peakRms > 0.24f) {
                state.fearLevel = (state.fearLevel + 1).coerceAtMost(10)
                say("Тише! Я сказала шёпотом — ты чуть не разбудил то, что за стеной.", whisper = true, fear = state.fearLevel)
            }

            val idResult = if (hasAnyVoiceProfile && heard.audio.isNotEmpty()) {
                voiceEngine.identify(heard.audio, state.players)
            } else Identification(null, 0f)
            val namedPlayer = AnswerMatcher.extractSpokenName(heard.text, state.players)

            if (idResult.isStranger) {
                state.strangerEvents++
                state.fearLevel = (state.fearLevel + 2).coerceAtMost(10)
                state.history += "Чужой голос: «${heard.text}»"
                triggerScare(state, ScareDirector.Kind.STRANGER_VOICE)
                say("Стойте… Чей это голос? Этого человека не было, когда мы начинали. Кто ещё в квартире?", whisper = false, fear = state.fearLevel)
                attemptsLeft--
                continue
            }

            val speaker: Player? = when {
                idResult.isConfident -> idResult.player
                namedPlayer != null -> namedPlayer
                !hasAnyVoiceProfile -> targetPlayer ?: state.players.firstOrNull()
                else -> null
            }

            if (speaker == null) {
                unknownSpeakerRetries++
                if (unknownSpeakerRetries <= 1) {
                    attemptsLeft--
                    say("Кто это сказал?.. Назови своё имя и повтори ответ.", whisper = true, fear = state.fearLevel)
                    continue
                }
            }

            val activeSpeaker = speaker ?: targetPlayer ?: state.players.first()
            activeSpeaker.totalResponseMs += (System.currentTimeMillis() - askStartMs).coerceIn(500L, 120_000L)
            activeSpeaker.answeredCount += 1

            if (targetPlayer != null && speaker != null && speaker.id != targetPlayer.id) {
                speaker.violations += 1
                speaker.mistakes += 1
                speaker.trust -= 2
                state.fearLevel = (state.fearLevel + 2).coerceAtMost(10)
                state.history += "${speaker.name} ответил вместо ${targetPlayer.name}"
                triggerScare(state, ScareDirector.Kind.WRONG_PLAYER)
                say("${speaker.name}… Я звала не тебя. Запомню это. Повтори ответ, ${targetPlayer.name}.", whisper = false, fear = state.fearLevel)
                attemptsLeft--
                continue
            }

            // Целые фразы: режиссёр реагирует на смысл, а не только на кодовое слово.
            val interpretation = PhraseInterpreter.interpret(heard.text)
            lastPlayerPhrase = heard.text
            lastPlayerPhraseName = activeSpeaker.name
            if (interpretation.intent == PhraseInterpreter.Intent.HINT_REQUEST && !hintGiven) {
                hintGiven = true
                director?.reactToPhrase(state.chapter, activeSpeaker, heard.text, interpretation)
                say(task.whisperHint.ifBlank { "Ищи то, что кажется лишним." }, whisper = true, fear = state.fearLevel)
                continue
            }
            if (interpretation.intent in setOf(
                    PhraseInterpreter.Intent.JOKE, PhraseInterpreter.Intent.FEAR,
                    PhraseInterpreter.Intent.REFUSAL, PhraseInterpreter.Intent.ARGUMENT,
                    PhraseInterpreter.Intent.DECEPTION, PhraseInterpreter.Intent.DONT_KNOW
                ) && interpretation.intent !in reactedIntents && interpretation.confidence >= 0.6f
            ) {
                reactedIntents += interpretation.intent
                val reaction = director?.reactToPhrase(state.chapter, activeSpeaker, heard.text, interpretation)
                if (reaction != null) {
                    say(reaction, whisper = interpretation.intent == PhraseInterpreter.Intent.FEAR, fear = state.fearLevel)
                    // Реакция не съедает попытку: игрок ещё должен ответить по заданию,
                    // кроме отказа — он считается ходом.
                    if (interpretation.intent == PhraseInterpreter.Intent.REFUSAL) {
                        attemptsLeft--
                    }
                    continue
                }
            }

            // Обработка выбора вслух.
            if (task.type == TaskType.CHOICE && task.choiceOptions.isNotEmpty()) {
                val chosen = AnswerMatcher.matchChoice(heard.text, task.choiceOptions)
                if (chosen != null) {
                    state.choices += chosen.id
                    activeSpeaker.trust += chosen.trustDelta
                    state.fearLevel = (state.fearLevel + chosen.fearDelta).coerceIn(0, 10)
                    state.history += "${activeSpeaker.name} выбрал: ${chosen.label}"
                    say(chosen.reactionLine, whisper = false, fear = state.fearLevel)
                    return
                }
                attemptsLeft--
                say(task.nearLine, whisper = true, fear = state.fearLevel)
                continue
            }

            // Единая оценка ответа для всех остальных типов (COUNT, SEQUENCE, RITUAL, RIDDLE, FIND, BRING, PERSONAL).
            val result = when (task.type) {
                TaskType.COUNT -> {
                    val num = AnswerMatcher.extractNumber(heard.text)
                    when {
                        num == null -> AnswerMatcher.Result.WRONG
                        num == task.expectedCount -> AnswerMatcher.Result.CORRECT
                        abs(num - task.expectedCount) == 1 -> AnswerMatcher.Result.NEAR
                        else -> AnswerMatcher.Result.WRONG
                    }
                }
                TaskType.SEQUENCE -> AnswerMatcher.matchSequence(heard.text, task.expectedSequence)
                TaskType.RITUAL -> AnswerMatcher.match(heard.text, task.ritualKeywords, listOf("да", "ага", "угу", "все"))
                else -> PhraseInterpreter.matchMeaning(heard.text, task.expectedAnswers, task.nearAnswers)
            }

            when (result) {
                AnswerMatcher.Result.CORRECT -> {
                    director?.recordOutcome(state.chapter, activeSpeaker, true, heard.text)
                    activeSpeaker.trust += 2
                    state.history += "${activeSpeaker.name}: верно («${heard.text}»)"
                    say(task.correctLine, whisper = false, fear = state.fearLevel)
                    return
                }
                AnswerMatcher.Result.NEAR -> {
                    attemptsLeft--
                    state.history += "${activeSpeaker.name}: близко («${heard.text}»)"
                    say(task.nearLine, whisper = true, fear = state.fearLevel)
                }
                AnswerMatcher.Result.WRONG -> {
                    director?.recordOutcome(state.chapter, activeSpeaker, false, heard.text)
                    wrongCount++
                    attemptsLeft--
                    activeSpeaker.mistakes += 1
                    activeSpeaker.trust -= 1
                    state.fearLevel = (state.fearLevel + 1).coerceAtMost(10)
                    state.history += "${activeSpeaker.name}: ошибка («${heard.text}»)"
                    triggerScare(state, ScareDirector.Kind.MISTAKE)
                    say(task.wrongLine, whisper = false, fear = state.fearLevel)
                    if (wrongCount >= 2) {
                        say("Хватит… Я записала твою ошибку, ${activeSpeaker.name}. Идём дальше.", whisper = true, fear = state.fearLevel)
                        return
                    }
                }
            }
        }
        say("Время вышло… Я запомнила эту тишину.", whisper = true, fear = state.fearLevel)
    }

    private suspend fun runPinCrackTask(state: GameState, task: QuestTask) {
        val pin = task.pinData ?: return
        say(task.prompt, whisper = false, fear = state.fearLevel)
        var attempts = 4
        var shakes = 0
        while (attempts > 0 && !checkCancelled()) {
            waitIfPaused()
            val def = CompletableDeferred<String>()
            pinInputDeferred = def
            _uiState.update {
                it.copy(
                    phase = Phase.PIN_CRACK,
                    activePinData = pin,
                    pinAttemptsLeft = attempts,
                    statusLabel = "Введите 4 цифры кода"
                )
            }
            val code = def.await()
            pinInputDeferred = null
            if (checkCancelled()) return

            if (code == pin.code) {
                state.players.forEach { it.trust += 1 }
                state.history += "PIN ${pin.code} взломан"
                say(pin.unlockedLine, whisper = false, fear = state.fearLevel)
                return
            }
            attempts--
            shakes++
            state.fearLevel = (state.fearLevel + 1).coerceAtMost(10)
            triggerScare(state, ScareDirector.Kind.MISTAKE)
            _uiState.update { it.copy(pinAttemptsLeft = attempts, pinErrorShake = shakes, statusLabel = "Неверный код! Осталось попыток: $attempts") }
            if (attempts > 0) say(task.wrongLine, whisper = true, fear = state.fearLevel)
        }
        state.players.forEach { it.mistakes += 1 }
        say(pin.failedLine, whisper = false, fear = state.fearLevel)
    }

    private suspend fun runIncomingCallTask(state: GameState, task: QuestTask) {
        val call = task.callData ?: return
        isSpeakingOrScaring.set(true)
        try {
            audioScares.playRingPulse()
        } finally {
            isSpeakingOrScaring.set(false)
        }
        val def = CompletableDeferred<Boolean>()
        callChoiceDeferred = def
        _uiState.update {
            it.copy(
                phase = Phase.INCOMING_CALL,
                activeCallData = call,
                statusLabel = "Автосброс через 25 секунд…"
            )
        }
        startTimer("Входящий звонок", 25)
        val accepted = withTimeoutOrNull(25_000L) { def.await() } ?: false
        stopTimer()
        callChoiceDeferred = null
        if (checkCancelled()) return

        if (!accepted) {
            state.fearLevel = (state.fearLevel + call.fearDeltaOnReject).coerceAtMost(10)
            state.history += "Звонок «${call.callerName}» сброшен"
            triggerScare(state, ScareDirector.Kind.MISTAKE)
            say(call.rejectReaction, whisper = false, fear = state.fearLevel)
            return
        }

        state.history += "Звонок «${call.callerName}» принят"
        say(call.acceptWhisper, whisper = true, fear = state.fearLevel)
        say(call.acceptQuestion, whisper = false, fear = state.fearLevel)
        runVoiceTask(
            state = state,
            task = task.copy(
                type = TaskType.RIDDLE,
                expectedAnswers = call.acceptExpected,
                nearAnswers = call.acceptNear,
                correctLine = call.acceptCorrectLine
            ),
            targetPlayer = null
        )
    }

    private suspend fun runChatDetectiveTask(state: GameState, task: QuestTask) {
        _uiState.update {
            it.copy(
                phase = Phase.CHAT_DETECTIVE,
                activeChatLines = task.chatLines,
                activeChatHeader = task.phoneArtifactLabel,
                statusLabel = "Изучите сообщения на экране…"
            )
        }
        say(task.prompt, whisper = false, fear = state.fearLevel)
        var attemptsLeft = 4
        while (attemptsLeft > 0 && !checkCancelled()) {
            waitIfPaused()
            _uiState.update {
                it.copy(
                    phase = Phase.CHAT_DETECTIVE,
                    statusLabel = "Назовите ответ вслух…",
                    partialHeard = ""
                )
            }
            val heard = awaitAnswer()
            if (checkCancelled()) return
            if (AnswerMatcher.isEmergencyStopPhrase(heard.text)) {
                emergencyStop(notify = true)
                return
            }
            if (heard.text.isNotBlank()) _uiState.update { it.copy(lastHeardText = heard.text) }
            when (AnswerMatcher.match(heard.text, task.expectedAnswers, task.nearAnswers)) {
                AnswerMatcher.Result.CORRECT -> {
                    state.players.forEach { it.trust += 1 }
                    state.history += "Переписка «${task.title}» раскрыта"
                    say(task.correctLine, whisper = false, fear = state.fearLevel)
                    return
                }
                AnswerMatcher.Result.NEAR -> {
                    attemptsLeft--
                    say(task.nearLine, whisper = true, fear = state.fearLevel)
                }
                AnswerMatcher.Result.WRONG -> {
                    attemptsLeft--
                    state.fearLevel = (state.fearLevel + 1).coerceAtMost(10)
                    triggerScare(state, ScareDirector.Kind.MISTAKE)
                    say(task.wrongLine, whisper = false, fear = state.fearLevel)
                }
            }
        }
        say("Время вышло. Эта переписка осталась неразгаданной.", whisper = true, fear = state.fearLevel)
    }

    private suspend fun runAudioPuzzleTask(state: GameState, task: QuestTask) {
        val puzzle = task.audioPuzzle ?: return
        _uiState.update { it.copy(phase = Phase.AUDIO_PUZZLE, activeAudioPuzzle = puzzle, statusLabel = "Слушайте запись…") }
        say(task.prompt, whisper = false, fear = state.fearLevel)
        playAudioPuzzleMedia(puzzle, announceSplit = true)

        var attemptsLeft = 4
        while (attemptsLeft > 0 && !checkCancelled()) {
            waitIfPaused()
            _uiState.update {
                it.copy(
                    phase = Phase.AUDIO_PUZZLE,
                    statusLabel = when (puzzle.kind) {
                        AudioPuzzleKind.ORDER -> "Назовите 3 звука по порядку…"
                        AudioPuzzleKind.MORSE_CODE -> "Назовите 3-значный код…"
                        AudioPuzzleKind.ODD_SOUND -> "Назовите лишний звук…"
                    },
                    partialHeard = ""
                )
            }
            val heard = awaitAnswer()
            if (checkCancelled()) return
            if (AnswerMatcher.isEmergencyStopPhrase(heard.text)) {
                emergencyStop(notify = true)
                return
            }
            if (heard.text.isNotBlank()) _uiState.update { it.copy(lastHeardText = heard.text) }

            val res = when (puzzle.kind) {
                AudioPuzzleKind.ORDER -> AnswerMatcher.matchSoundOrder(heard.text, puzzle.expectedSoundKeys)
                AudioPuzzleKind.MORSE_CODE -> AnswerMatcher.matchDigitsCode(heard.text, puzzle.morseGroups.joinToString(""))
                AudioPuzzleKind.ODD_SOUND -> AnswerMatcher.matchSoundSingle(heard.text, puzzle.expectedSoundKeys.firstOrNull().orEmpty())
            }
            when (res) {
                AnswerMatcher.Result.CORRECT -> {
                    state.players.forEach { it.trust += 1 }
                    state.history += "Аудиопазл «${puzzle.recordingTitle}» пройден"
                    say(task.correctLine, whisper = false, fear = state.fearLevel)
                    return
                }
                AnswerMatcher.Result.NEAR -> {
                    attemptsLeft--
                    say(task.nearLine, whisper = true, fear = state.fearLevel)
                }
                AnswerMatcher.Result.WRONG -> {
                    attemptsLeft--
                    state.fearLevel = (state.fearLevel + 1).coerceAtMost(10)
                    triggerScare(state, ScareDirector.Kind.MISTAKE)
                    say(task.wrongLine, whisper = false, fear = state.fearLevel)
                }
            }
        }
        say("Запись оборвалась. Идём дальше.", whisper = true, fear = state.fearLevel)
    }

    private suspend fun playAudioPuzzleMedia(puzzle: AudioPuzzleData, announceSplit: Boolean) {
        isSpeakingOrScaring.set(true)
        try {
            when (puzzle.kind) {
                AudioPuzzleKind.ORDER -> audioScares.playSoundSequence(puzzle.soundSequence, 900L)
                AudioPuzzleKind.MORSE_CODE -> audioScares.playMorseKnocks(puzzle.morseGroups)
                AudioPuzzleKind.ODD_SOUND -> {
                    audioScares.playSoundSequence(puzzle.soundSequence, 850L)
                    if (announceSplit && !stopped.get()) {
                        narrator.speak("А теперь вторая запись.", whisper = true, fearLevel = 2)
                    }
                    audioScares.playSoundSequence(puzzle.secondSequence, 850L)
                }
            }
        } finally {
            isSpeakingOrScaring.set(false)
        }
    }

    private suspend fun runEarpieceSecretTask(state: GameState, task: QuestTask, targetPlayer: Player?) {
        val ear = task.earpieceData ?: return
        val pName = targetPlayer?.name ?: state.players.firstOrNull()?.name ?: "Игрок"
        _uiState.update {
            it.copy(
                phase = Phase.EARPIECE_SECRET,
                activeEarpieceTarget = pName,
                earpieceNearState = false,
                sensorAvailable = sensorMonitor.hasProximity,
                statusLabel = "Жду, пока $pName поднесёт телефон к уху…"
            )
        }
        say(task.prompt, whisper = false, fear = state.fearLevel)

        val manual = CompletableDeferred<Boolean>()
        earpieceManualDeferred = manual
        if (sensorMonitor.hasProximity) {
            var nearConfirmed = false
            val job = kotlinx.coroutines.coroutineScope {
                val sensorJob = launch {
                    val ok = sensorMonitor.awaitNearEar(20_000L) { isNear ->
                        _uiState.update { it.copy(earpieceNearState = isNear) }
                    }
                    if (ok && !manual.isCompleted) manual.complete(true)
                }
                nearConfirmed = withTimeoutOrNull(22_000L) { manual.await() } ?: false
                sensorJob.cancel()
            }
            @Suppress("UNUSED_EXPRESSION") job
            _uiState.update { it.copy(earpieceNearState = nearConfirmed) }
        } else {
            withTimeoutOrNull(20_000L) { manual.await() }
        }
        earpieceManualDeferred = null
        if (checkCancelled()) return

        // Шёпот уходит в тихий разговорный динамик!
        say(ear.secretInstruction, whisper = true, fear = state.fearLevel, earpiece = true)
        delayQuietly(700L)
        say(ear.publicPromptAfter, whisper = false, fear = state.fearLevel)
        runVoiceTask(
            state = state,
            task = task.copy(
                type = TaskType.PERSONAL,
                expectedAnswers = ear.expectedAnswers,
                nearAnswers = ear.nearAnswers,
                correctLine = ear.correctLine,
                wrongLine = ear.wrongLine
            ),
            targetPlayer = targetPlayer
        )
    }

    private suspend fun runSensorTrialTask(state: GameState, task: QuestTask) {
        val sensor = task.sensorData ?: return
        val hasHw = when (sensor.kind) {
            SensorTrialKind.FACE_DOWN, SensorTrialKind.STILL_TABLE -> sensorMonitor.hasAccelerometer
            SensorTrialKind.DARKNESS_CHECK, SensorTrialKind.LIGHT_REVEAL -> sensorMonitor.hasLight
        }
        _uiState.update {
            it.copy(
                phase = Phase.SENSOR_TRIAL,
                activeSensorData = sensor,
                sensorAvailable = hasHw,
                sensorProgressText = "Подготовка датчика…",
                sensorRevealedText = ""
            )
        }
        say(sensor.instruction, whisper = false, fear = state.fearLevel)
        if (checkCancelled()) return
        startTimer(sensor.kind.titleRu, task.timeLimitSec.coerceAtLeast(sensor.durationSec))

        val manual = CompletableDeferred<Boolean>()
        sensorManualDeferred = manual
        var success = false
        kotlinx.coroutines.coroutineScope {
            val sJob = launch {
                val res = when (sensor.kind) {
                    SensorTrialKind.FACE_DOWN -> sensorMonitor.monitorFaceDown(sensor.durationSec) { msg ->
                        _uiState.update { it.copy(sensorProgressText = msg) }
                    }
                    SensorTrialKind.DARKNESS_CHECK -> sensorMonitor.monitorDarkness(sensor.durationSec) { msg ->
                        _uiState.update { it.copy(sensorProgressText = msg) }
                    }
                    SensorTrialKind.LIGHT_REVEAL -> sensorMonitor.awaitLightFlash(sensor.durationSec * 1000L) { msg ->
                        _uiState.update { it.copy(sensorProgressText = msg) }
                    }
                    SensorTrialKind.STILL_TABLE -> sensorMonitor.monitorStillSurface(sensor.durationSec) { msg ->
                        _uiState.update { it.copy(sensorProgressText = msg) }
                    }
                }
                if (!manual.isCompleted) manual.complete(res)
            }
            success = withTimeoutOrNull((sensor.durationSec + 20) * 1000L) { manual.await() } ?: true
            sJob.cancel()
        }
        sensorManualDeferred = null
        stopTimer()
        if (checkCancelled()) return

        if (sensor.kind == SensorTrialKind.LIGHT_REVEAL && sensor.revealedText.isNotBlank()) {
            _uiState.update { it.copy(sensorRevealedText = sensor.revealedText) }
            say(if (success) sensor.successLine else sensor.failLine, whisper = true, fear = state.fearLevel)
            delayQuietly(1800L)
        } else if (success) {
            state.players.forEach { it.trust += 1 }
            say(sensor.successLine, whisper = true, fear = state.fearLevel)
        } else {
            state.fearLevel = (state.fearLevel + 2).coerceAtMost(10)
            state.players.forEach { it.mistakes += 1 }
            triggerScare(state, ScareDirector.Kind.SILENCE)
            say(sensor.failLine, whisper = false, fear = state.fearLevel)
        }
    }


    /**
     * Сцены механик 2.1.0. Каждая честно проверяется офлайн и ограничена
     * видимым таймером; у каждой есть запасной путь (голос/тап), чтобы игра
     * не вставала, если камера/датчик/вспышка недоступны.
     */
    private suspend fun runMechanicTask(state: GameState, task: QuestTask, targetPlayer: Player?) {
        val data = task.mechanic ?: com.questhorror.model.MechanicData()
        _uiState.update {
            it.copy(
                phase = Phase.MECHANIC,
                activeMechanic = data,
                statusLabel = task.type.titleRu,
                knockBeatsHeard = 0,
                knockBeatsTotal = data.knockGapsMs.size + 1,
                compassAvailable = sensorMonitor.hasCompass,
                fakeMessageSender = "",
                fakeMessageText = ""
            )
        }
        say(task.prompt, whisper = false, fear = state.fearLevel)
        if (task.type == TaskType.DIAL_CODE && data.code.length == 3 && !checkCancelled()) {
            val digits = data.code.map { it.digitToInt() }
            say(
                "Подсказки квартиры: первая цифра — ${if (digits[0] % 2 == 0) "чётная" else "нечётная"}. " +
                    "Сумма всех трёх — ${digits.sum()}. Последняя — ${if (digits[2] > digits[0]) "больше первой" else "не больше первой"}.",
                whisper = true, fear = state.fearLevel
            )
        }
        if (checkCancelled()) return
        startTimer(task.type.titleRu, task.timeLimitSec)

        var success = false
        try {
            success = when (task.type) {
                TaskType.KNOCK_RHYTHM -> {
                    audioScares.pauseAmbientForSilence()
                    audioScares.playKnockPattern(data.knockGapsMs)
                    say("Теперь вы. Стучите по столу рядом со мной.", whisper = true, fear = state.fearLevel)
                    val gaps = sensorMonitor.listenKnocks(data.knockGapsMs.size + 1, 25_000L) { beats ->
                        _uiState.update { it.copy(knockBeatsHeard = beats) }
                    }
                    audioScares.startAmbientForFamily(state.scenario.family)
                    if (gaps.isEmpty()) {
                        // Датчик не услышал стуки — честный голосовой запасной путь.
                        say("Я не услышала стуков. Назовите вслух, сколько ударов было.", whisper = true, fear = state.fearLevel)
                        val heard = awaitAnswer()
                        AnswerMatcher.extractNumber(heard.text) == data.knockGapsMs.size + 1
                    } else {
                        MechanicsBank.matchKnockRhythm(data.knockGapsMs, gaps)
                    }
                }
                TaskType.FLASH_CODE -> {
                    val lux = sensorMonitor.currentLux()
                    if (lux != null && lux > 80f) {
                        say("Слишком светло: код вспышки не будет виден. Выключите свет — я подожду.", whisper = true, fear = state.fearLevel)
                        delayQuietly(4000L)
                    }
                    val blinked = torchBlink?.invoke(data.code) ?: false
                    if (!blinked) {
                        // Нет вспышки — честно говорим и моргаем экраном (UI слушает flashAlpha).
                        say("Вспышки у этого телефона нет. Смотрите на экран: я проморгаю код им.", whisper = true, fear = state.fearLevel)
                        for ((on, ms) in MechanicsBank.flashSequence(data.code)) {
                            _uiState.update { it.copy(flashAlpha = if (on) 0.85f else 0f) }
                            delayQuietly(ms)
                        }
                        _uiState.update { it.copy(flashAlpha = 0f) }
                    }
                    say("Назовите код вслух, цифрами.", whisper = false, fear = state.fearLevel)
                    val heard = awaitAnswer()
                    val digits = heard.text.filter { it.isDigit() }.ifBlank {
                        AnswerMatcher.extractNumber(heard.text)?.toString() ?: ""
                    }
                    digits == data.code || AnswerMatcher.matchDigitsCode(heard.text, data.code) == AnswerMatcher.Result.CORRECT
                }
                TaskType.REVERSE_VOICE -> {
                    narrator.speakReversed(data.reversePhrase, fearLevel = state.fearLevel)
                    delayQuietly(600L)
                    say("Повторите эту фразу правильно.", whisper = true, fear = state.fearLevel)
                    val heard = awaitAnswer()
                    MechanicsBank.matchReverse(heard.text, data.reversePhrase) != AnswerMatcher.Result.WRONG
                }
                TaskType.FAKE_MESSAGE -> {
                    val phrase = lastPlayerPhrase.ifBlank { "мы уже здесь" }
                    val sender = if (lastPlayerPhraseName.isNotBlank()) lastPlayerPhraseName else "Неизвестный"
                    _uiState.update {
                        it.copy(
                            fakeMessageSender = sender,
                            fakeMessageText = "«$phrase» — ты правда так говорил? Я записала."
                        )
                    }
                    audioScares.playRingPulse()
                    say("Сообщение от «$sender». Но $sender стоит рядом с вами. Кто мог это написать?", whisper = false, fear = state.fearLevel)
                    val heard = awaitAnswer()
                    heard.text.isNotBlank()
                }
                TaskType.COMPASS -> {
                    if (!sensorMonitor.hasCompass) {
                        say("Компаса у этого телефона нет. Идите в «${task.point.room}» и скажите «здесь», когда дойдёте.", whisper = true, fear = state.fearLevel)
                    }
                    val def = CompletableDeferred<Boolean>()
                    mechanicDeferred = def
                    var reached = false
                    val deadline = System.currentTimeMillis() + task.timeLimitSec.coerceAtLeast(60) * 1000L
                    while (System.currentTimeMillis() < deadline && !checkCancelled() && !def.isCompleted) {
                        val azimuth = sensorMonitor.currentAzimuthDeg()
                        if (azimuth != null) {
                            val err = MechanicsBank.compassErrorDeg(azimuth, data.compassBearingDeg, data.compassLies)
                            _uiState.update { it.copy(compassErrorDeg = err, compassAvailable = true) }
                            if (MechanicsBank.compassReached(azimuth, data.compassBearingDeg, data.compassLies)) {
                                reached = true
                                break
                            }
                        }
                        delay(200L)
                    }
                    success = reached || (def.isCompleted && def.await())
                    mechanicDeferred = null
                    if (data.compassLies && success) {
                        say("Стрелка врала. Вы всё равно дошли — квартира это оценила.", whisper = true, fear = state.fearLevel)
                    }
                    success
                }
                TaskType.PHOTO_PROOF, TaskType.PHOTO_SWAP, TaskType.QR_HUNT, TaskType.MIRROR,
                TaskType.DIAL_CODE, TaskType.PHANTOM_GALLERY -> {
                    val def = CompletableDeferred<Boolean>()
                    mechanicDeferred = def
                    val voiceJob = sessionScope?.launch {
                        // Голосовой запасной путь: код вслух / «готово» от ведущего.
                        val heard = awaitAnswer()
                        if (!def.isCompleted) {
                            val ok = when (task.type) {
                                TaskType.QR_HUNT, TaskType.DIAL_CODE, TaskType.PHANTOM_GALLERY ->
                                    heard.text.filter { it.isDigit() } == data.code
                                TaskType.PHOTO_SWAP ->
                                    PhraseInterpreter.matchMeaning(heard.text, data.swapExpected, emptyList()) == AnswerMatcher.Result.CORRECT
                                else -> AnswerMatcher.normalize(heard.text).let {
                                    it.contains("готов") || it.contains("сделал") || it.contains("сфотограф")
                                }
                            }
                            def.complete(ok)
                        }
                    }
                    val result = withTimeoutOrNull(task.timeLimitSec.coerceAtLeast(60) * 1000L) { def.await() } ?: false
                    voiceJob?.cancel()
                    mechanicDeferred = null
                    result
                }
                else -> false
            }
        } finally {
            stopTimer()
            _uiState.update { it.copy(flashAlpha = 0f) }
        }
        if (checkCancelled()) return
        director?.recordOutcome(state.chapter, targetPlayer, success, task.title)
        if (success) {
            state.players.forEach { it.trust += 1 }
            say(task.correctLine, whisper = false, fear = state.fearLevel)
        } else {
            state.fearLevel = (state.fearLevel + 1).coerceAtMost(10)
            triggerScare(state, ScareDirector.Kind.MISTAKE)
            say(task.wrongLine, whisper = false, fear = state.fearLevel)
        }
        delayQuietly(pauseBetweenLinesMs)
    }

    private suspend fun runBlitzInterrogationTask(state: GameState, task: QuestTask, targetPlayer: Player?) {
        val questions = task.blitzQuestions
        if (questions.isEmpty()) return
        val pName = targetPlayer?.name ?: state.players.firstOrNull()?.name ?: "Игрок"
        say(task.prompt, whisper = false, fear = state.fearLevel)

        questions.forEachIndexed { idx, q ->
            if (checkCancelled()) return
            _uiState.update {
                it.copy(
                    phase = Phase.BLITZ_INTERROGATION,
                    blitzIndex = idx + 1,
                    blitzTotal = questions.size,
                    statusLabel = "Блиц ${idx + 1}/${questions.size} · $pName"
                )
            }
            say(q.prompt, whisper = false, fear = state.fearLevel)
            val askStartMs = System.currentTimeMillis()
            val heard = awaitAnswer()
            if (checkCancelled()) return
            if (AnswerMatcher.isEmergencyStopPhrase(heard.text)) {
                emergencyStop(notify = true)
                return
            }
            val elapsedMs = System.currentTimeMillis() - askStartMs
            targetPlayer?.let {
                it.totalResponseMs += elapsedMs.coerceIn(500L, 60_000L)
                it.answeredCount += 1
            }
            if (heard.text.isBlank() || elapsedMs > 4500L) {
                state.fearLevel = (state.fearLevel + 1).coerceAtMost(10)
                targetPlayer?.let { it.mistakes += 1 }
                say(q.slowReaction, whisper = true, fear = state.fearLevel)
            } else {
                targetPlayer?.let { it.trust += 1 }
                say(q.fastReaction, whisper = false, fear = state.fearLevel)
            }
        }
        state.history += "Блиц-допрос завершён для $pName"
    }

    private suspend fun awaitAnswer(): HeardAnswer {
        val deferred = CompletableDeferred<HeardAnswer>()
        manualInputDeferred = deferred
        val heard = voiceEngine.listenAnswer()
        return if (deferred.isCompleted) {
            manualInputDeferred = null
            deferred.await()
        } else {
            manualInputDeferred = null
            heard
        }
    }

    private suspend fun runRandomScareLoop(state: GameState) {
        while (!stopped.get() && !state.isCompleted) {
            delay(scareDirector.nextRandomScareDelayMs())
            if (stopped.get() || paused.get() || state.isCompleted) continue
            if (isSpeakingOrScaring.get()) continue
            val p = _uiState.value.phase
            if (p == Phase.SILENCE_CHECK || p == Phase.FOUND_PHONE_ENTRY ||
                p == Phase.EARPIECE_SECRET || p == Phase.SENSOR_TRIAL ||
                p == Phase.AUDIO_PUZZLE || p == Phase.INCOMING_CALL || p == Phase.MECHANIC
            ) continue
            triggerScare(state, ScareDirector.Kind.RANDOM_TIME)
        }
    }

    private suspend fun triggerScare(state: GameState, kind: ScareDirector.Kind) {
        if (stopped.get()) return
        isSpeakingOrScaring.set(true)
        _uiState.update { it.copy(phase = Phase.SCARE) }
        try {
            val scare = scareDirector.makeScare(kind, state.fearLevel, state.scenario.soundPalette)
            audioScares.playScare(scare) { alpha ->
                _uiState.update { it.copy(flashAlpha = alpha) }
            }
        } finally {
            _uiState.update { it.copy(flashAlpha = 0f) }
            isSpeakingOrScaring.set(false)
        }
    }

    private suspend fun say(text: String, whisper: Boolean, fear: Int, earpiece: Boolean = false) {
        waitIfPaused()
        if (stopped.get()) return
        isSpeakingOrScaring.set(true)
        audioScares.duckAmbient(true)
        _uiState.update {
            it.copy(
                phase = if (it.isCompleted) Phase.FINALE
                else if (it.phase == Phase.PIN_CRACK || it.phase == Phase.CHAT_DETECTIVE || it.phase == Phase.AUDIO_PUZZLE ||
                    it.phase == Phase.EARPIECE_SECRET || it.phase == Phase.SENSOR_TRIAL || it.phase == Phase.INCOMING_CALL ||
                    it.phase == Phase.BLITZ_INTERROGATION || it.phase == Phase.MECHANIC
                ) it.phase else Phase.NARRATING,
                lastLine = text,
                statusLabel = if (it.isCompleted) "Партия завершена"
                else if (earpiece) "Шёпот на ухо…"
                else if (whisper) "Шёпот…"
                else "Muse говорит…"
            )
        }
        try {
            narrator.speak(text, whisper = whisper, fearLevel = fear, earpiece = earpiece)
        } finally {
            audioScares.duckAmbient(false)
            isSpeakingOrScaring.set(false)
        }
    }

    private suspend fun waitIfPaused() {
        while (paused.get() && !stopped.get()) delay(150L)
    }

    private suspend fun delayQuietly(ms: Long) {
        if (ms <= 0L) return
        val step = 100L
        var left = ms
        while (left > 0 && !stopped.get()) {
            waitIfPaused()
            delay(step.coerceAtMost(left))
            left -= step
        }
    }

    private fun checkCancelled(): Boolean = stopped.get()
}
