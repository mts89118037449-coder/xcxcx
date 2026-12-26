package com.questhorror

import com.questhorror.data.LocalStorage
import com.questhorror.data.ScenarioRepository
import com.questhorror.engine.GameSessionController
import com.questhorror.engine.QuestGenerator
import com.questhorror.model.GameState
import com.questhorror.model.PartyRecord
import com.questhorror.model.PartySettings
import com.questhorror.model.Player
import com.questhorror.model.QuestDuration
import com.questhorror.model.QuestPoint
import com.questhorror.model.QuestTask
import com.questhorror.model.TaskType
import com.questhorror.sound.AudioScareController
import com.questhorror.sound.ScareDirector
import com.questhorror.voice.HeardAnswer
import com.questhorror.voice.Identification
import com.questhorror.voice.NarratorEngine
import com.questhorror.voice.VoiceEngine
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.ArrayDeque

class GameSessionFlowTest {

    private class FakeNarrator : NarratorEngine {
        val lines = mutableListOf<Pair<String, Boolean>>()
        var stopped = false
        override suspend fun speak(text: String, whisper: Boolean, fearLevel: Int) { lines += text to whisper }
        override fun stopImmediately() { stopped = true }
        override fun updateVolumeLimit(percent: Int) {}
    }

    private class FakeScares : AudioScareController {
        val triggered = mutableListOf<ScareDirector.Scare>()
        val subtleCues = mutableListOf<String>()
        var knockCountsPlayed = mutableListOf<Int>()
        var ambientFamily: String? = null
        var ambientSilenced = false
        var stopped = false
        override fun startAmbientForFamily(family: String) { ambientFamily = family }
        override fun pauseAmbientForSilence() { ambientSilenced = true }
        override suspend fun playSubtleCue(soundId: String) { subtleCues += soundId }
        override suspend fun playKnockCount(count: Int) { knockCountsPlayed += count }
        override suspend fun playScare(scare: ScareDirector.Scare, onFlash: (Float) -> Unit) { triggered += scare }
        override fun emergencyStop() { stopped = true }
        override fun updateSettings(settings: PartySettings) {}
    }

    private class ScriptedVoice(private val answers: ArrayDeque<Pair<HeardAnswer, Identification>>) : VoiceEngine {
        private var lastId: Identification = Identification(null, 0f)
        override suspend fun enroll(playerName: String): FloatArray = FloatArray(0)
        override suspend fun listenAnswer(): HeardAnswer {
            if (answers.isEmpty()) { lastId = Identification(null, 0f); return HeardAnswer("", FloatArray(0), 0f) }
            val next = answers.removeFirst(); lastId = next.second; return next.first
        }
        override fun identify(audio: FloatArray, players: List<Player>): Identification = lastId
        override suspend fun monitorSilence(durationSec: Int, onRms: (Float) -> Unit): Boolean = true
    }

    private fun loadScenarios() = ScenarioRepository.parseScenarios(
        listOf(File("src/main/assets/scenarios.json"), File("app/src/main/assets/scenarios.json"))
            .first { it.isFile }.readText(Charsets.UTF_8)
    )

    @Test
    fun completesFullExtraPlayerWithAmbientPhantomCueAndSavesPartyRecord() = runBlocking {
        val scenarios = loadScenarios()
        val p1 = Player("p1", "Данил", voiceEmbedding = floatArrayOf(1f, 0f))
        val p2 = Player("p2", "Аня", voiceEmbedding = floatArrayOf(0f, 1f))
        val players = listOf(p1, p2)

        val state = QuestGenerator(seed = 99L).generate(
            scenarios, players, LocalStorage.defaultSafePoints(),
            PartySettings(duration = QuestDuration.NORMAL, scenarioId = "extra_player")
        )

        val queue = ArrayDeque<Pair<HeardAnswer, Identification>>()
        var injected = false
        state.tasks.forEach { task ->
            if (task.type == TaskType.SILENCE) return@forEach
            val target = players.firstOrNull { it.id == task.targetPlayerId } ?: p1
            val other = players.first { it.id != target.id }
            if (!injected && task.type == TaskType.PERSONAL && task.nearAnswers.isNotEmpty()) {
                injected = true
                queue += HeardAnswer("", FloatArray(10), 0.02f) to Identification(null, 0f)
                queue += HeardAnswer("чужой тут", FloatArray(10), 0.4f) to Identification(null, 0.9f)
                queue += HeardAnswer("Я ${target.name} вижу ${task.nearAnswers.first()}", FloatArray(10), 0.4f) to Identification(target, 0.9f)
                queue += HeardAnswer("Я ${other.name} отвечаю ${task.expectedAnswers.first()}", FloatArray(10), 0.4f) to Identification(other, 0.9f)
            }
            if (task.type == TaskType.CHOICE) {
                val kw = task.choiceOptions.first().keywords.first()
                queue += HeardAnswer("Я ${target.name} выбираю $kw", FloatArray(10), 0.4f) to Identification(target, 0.9f)
            } else {
                queue += HeardAnswer("Я ${target.name} нашёл ${task.expectedAnswers.first()}", FloatArray(10), 0.4f) to Identification(target, 0.9f)
            }
        }

        var savedRecord: PartyRecord? = null
        val scares = FakeScares()
        val controller = GameSessionController(
            voiceEngine = ScriptedVoice(queue),
            narrator = FakeNarrator(),
            audioScares = scares,
            scareDirector = ScareDirector(kotlin.random.Random(1)),
            pauseBetweenLinesMs = 0L,
            onFinished = { _, rec -> savedRecord = rec }
        )

        controller.start(state, this)
        withTimeout(5000L) { while (!controller.uiState.value.isCompleted) delay(20L) }

        val ui = controller.uiState.value
        assertEquals(GameSessionController.Phase.FINALE, ui.phase)
        assertNotNull(savedRecord)
        assertEquals("human_threat", scares.ambientFamily)
        assertTrue(scares.ambientSilenced)
        assertTrue(scares.subtleCues.isNotEmpty())
        assertTrue(state.strangerEvents >= 1)
        assertNotEquals(p1.role, p2.role)
        assertNotEquals(ui.finales[0].finalId, ui.finales[1].finalId)
        controller.emergencyStop(notify = false)
    }

    @Test
    fun runsCountSequenceAndRitualTasksWithoutVoiceProfiles() = runBlocking {
        val scenarios = loadScenarios()
        val sc = scenarios.first { it.id == "extra_player" }
        val p1 = Player("p1", "Данил") // без голосового профиля
        val p2 = Player("p2", "Аня")
        val pt = QuestPoint("pt1", "Прихожая", "Зеркало", true, true, true)
        val tasks = listOf(
            QuestTask(pt, TaskType.COUNT, null, listOf("4"), emptyList(), expectedCount = 4),
            QuestTask(pt, TaskType.SEQUENCE, null, listOf("тень", "ключ", "порог"), emptyList(), expectedSequence = listOf("тень", "ключ", "порог")),
            QuestTask(pt, TaskType.RITUAL, null, listOf("готово"), emptyList(), ritualKeywords = listOf("готово", "сделал"))
        )
        val state = GameState(seed = 55L, scenario = sc, players = listOf(p1, p2), tasks = tasks)
        val queue = ArrayDeque<Pair<HeardAnswer, Identification>>().apply {
            add(HeardAnswer("четыре", FloatArray(0), 0.3f) to Identification(null, 0f))
            add(HeardAnswer("тень ключ порог", FloatArray(0), 0.3f) to Identification(null, 0f))
            add(HeardAnswer("готово", FloatArray(0), 0.3f) to Identification(null, 0f))
        }
        val scares = FakeScares()
        val controller = GameSessionController(
            voiceEngine = ScriptedVoice(queue),
            narrator = FakeNarrator(),
            audioScares = scares,
            pauseBetweenLinesMs = 0L
        )
        controller.start(state, this)
        withTimeout(5000L) { while (!controller.uiState.value.isCompleted) delay(20L) }
        assertEquals(listOf(4), scares.knockCountsPlayed)
        assertTrue(controller.uiState.value.isCompleted)
        controller.emergencyStop(notify = false)
    }

    @Test
    fun foundPhoneEntryTransitionsToOpeningWhisperAndCompletes() = runBlocking {
        val scenarios = loadScenarios()
        val sc = scenarios.first { it.family == "found_phone" }
        val p1 = Player("p1", "Данил")
        val p2 = Player("p2", "Аня")
        val pt = QuestPoint("pt1", "Прихожая", "Зеркало", true, true, true)
        val task = QuestTask(pt, TaskType.RITUAL, null, listOf("готово"), emptyList(), ritualKeywords = listOf("готово"))
        val state = GameState(seed = 12L, scenario = sc, players = listOf(p1, p2), tasks = listOf(task))

        val narrator = FakeNarrator()
        val scares = FakeScares()
        val queue = ArrayDeque<Pair<HeardAnswer, Identification>>().apply {
            add(HeardAnswer("готово", FloatArray(0), 0.3f) to Identification(null, 0f))
        }
        val controller = GameSessionController(
            voiceEngine = ScriptedVoice(queue),
            narrator = narrator,
            audioScares = scares,
            pauseBetweenLinesMs = 0L,
            ritualCountdownSeconds = 2
        )

        controller.start(state, this)
        assertEquals(GameSessionController.Phase.FOUND_PHONE_ENTRY, controller.uiState.value.phase)
        assertEquals(sc.script.foundPhoneHook.notificationTitle, controller.uiState.value.foundPhoneHook.notificationTitle)
        delay(80L)
        controller.unlockFoundPhone()
        withTimeout(5000L) { while (!controller.uiState.value.isCompleted) delay(20L) }

        assertTrue("Должен проиграться clock_tick", "clock_tick" in scares.subtleCues)
        assertTrue("Должен проиграться door_handle", "door_handle" in scares.subtleCues)
        val expectedWhisperPrefix = sc.script.foundPhoneHook.openingWhisper.substringBefore("{players}").trim()
        assertTrue(
            "openingWhisper не произнесён; lines=${narrator.lines.take(3)}",
            narrator.lines.any { it.second && it.first.contains(expectedWhisperPrefix) }
        )
        controller.emergencyStop(notify = false)
    }

    @Test
    fun emergencyStopImmediatelyHaltsAudioAndUpdatesState() {
        val narrator = FakeNarrator()
        val scares = FakeScares()
        val controller = GameSessionController(ScriptedVoice(ArrayDeque()), narrator, scares)
        controller.emergencyStop()
        assertTrue(narrator.stopped)
        assertTrue(scares.stopped)
        assertTrue(controller.uiState.value.isStopped)
    }
}
