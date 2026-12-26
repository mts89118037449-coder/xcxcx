package com.questhorror.engine

import com.questhorror.model.DramaAct
import com.questhorror.model.FoundPhoneHook
import com.questhorror.model.GameState
import com.questhorror.model.PartyRecord
import com.questhorror.model.Player
import com.questhorror.model.PlayerFinale
import com.questhorror.model.QuestTask
import com.questhorror.model.Role
import com.questhorror.model.TaskType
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
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/**
 * Конечный автомат игровой партии Quest Horror v1.0.0.
 * Полная поддержка всех 9 типов заданий (включая COUNT со стуками, SEQUENCE, RITUAL, BRING),
 * психологические уловки и память Muse, динамический эмбиент под семейство сценария
 * и сохранение хроники ночей.
 */
class GameSessionController(
    private val voiceEngine: VoiceEngine,
    private val narrator: NarratorEngine,
    private val audioScares: AudioScareController,
    private val scareDirector: ScareDirector = ScareDirector(),
    private val pauseBetweenLinesMs: Long = 550L,
    private val ritualCountdownSeconds: Int = 0,
    private val onStatePersist: ((GameState) -> Unit)? = null,
    private val onFinished: ((GameState, PartyRecord) -> Unit)? = null
) {

    enum class Phase { IDLE, FOUND_PHONE_ENTRY, NARRATING, LISTENING, SILENCE_CHECK, SCARE, PAUSED, STOPPED, FINALE }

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
        val currentArtifactLabel: String = ""
    )

    private val _uiState = MutableStateFlow(GameUiState())
    val uiState: StateFlow<GameUiState> = _uiState.asStateFlow()

    @Volatile var currentState: GameState? = null
        private set

    private var sessionJob: Job? = null
    private var randomScareJob: Job? = null
    private val paused = AtomicBoolean(false)
    private val stopped = AtomicBoolean(false)
    private val skipRitual = AtomicBoolean(false)
    private val isSpeakingOrScaring = AtomicBoolean(false)
    private var manualInputDeferred: CompletableDeferred<HeardAnswer>? = null

    fun start(state: GameState, scope: CoroutineScope) {
        emergencyStop(notify = false)
        currentState = state
        paused.set(false)
        stopped.set(false)
        skipRitual.set(false)
        scareDirector.updateSettings(state.settings)
        audioScares.updateSettings(state.settings)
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
            currentArtifactLabel = ""
        )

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
        manualInputDeferred?.cancel()
        manualInputDeferred = null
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

    fun updateMicRms(rms: Float) {
        _uiState.update { it.copy(micRms = rms.coerceIn(0f, 1f)) }
    }

    fun updatePartialText(text: String) {
        _uiState.update { it.copy(partialHeard = text) }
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
        while (state.chapter < state.tasks.size) {
            if (checkCancelled()) return
            val task = state.tasks[state.chapter]
            val targetPlayer = state.players.firstOrNull { it.id == task.targetPlayerId }
            audioScares.updateFearLevel(state.fearLevel)

            // Предрендерим фразу следующей главы, пока не перешли к ней.
            if (task.act == DramaAct.FALSE_FINALE && !falseFinalePlayed) {
                falseFinalePlayed = true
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

            // Психологическая уловка Muse: припоминает прошлые ошибки по имени или слегка врёт в narrator_lies.
            maybeWhisperMemoryTaunt(state, targetPlayer)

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
                    micError = null
                )
            }
            onStatePersist?.invoke(state)

            if (task.type == TaskType.SILENCE) {
                runSilenceTask(state, task)
            } else {
                runVoiceTask(state, task, targetPlayer)
            }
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
                attemptsLeft--
                say("Я почти не слышу… Подойди ближе ко мне и повтори.", whisper = true, fear = state.fearLevel)
                continue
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
                else -> AnswerMatcher.match(heard.text, task.expectedAnswers, task.nearAnswers)
            }

            when (result) {
                AnswerMatcher.Result.CORRECT -> {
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
            if (p == Phase.SILENCE_CHECK || p == Phase.FOUND_PHONE_ENTRY) continue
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

    private suspend fun say(text: String, whisper: Boolean, fear: Int) {
        waitIfPaused()
        if (stopped.get()) return
        isSpeakingOrScaring.set(true)
        audioScares.duckAmbient(true)
        _uiState.update {
            it.copy(
                phase = if (it.isCompleted) Phase.FINALE else Phase.NARRATING,
                lastLine = text,
                statusLabel = if (it.isCompleted) "Партия завершена" else if (whisper) "Шёпот…" else "Muse говорит…"
            )
        }
        try {
            narrator.speak(text, whisper = whisper, fearLevel = fear)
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
