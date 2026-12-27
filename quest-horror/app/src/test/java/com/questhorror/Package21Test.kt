package com.questhorror

import com.questhorror.data.LocalStorage
import com.questhorror.data.ScenarioRepository
import com.questhorror.engine.AnswerMatcher
import com.questhorror.engine.BackstoryGenerator
import com.questhorror.engine.DirectorBrain
import com.questhorror.engine.DurationPlanner
import com.questhorror.engine.HearingQuality
import com.questhorror.engine.MechanicsBank
import com.questhorror.engine.PhraseInterpreter
import com.questhorror.engine.QuestGenerator
import com.questhorror.engine.QuestTimer
import com.questhorror.model.PartySettings
import com.questhorror.model.Player
import com.questhorror.model.QuestDuration
import com.questhorror.model.TaskType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

/** Тесты пакета 2.1.0: фразы, режиссёр, предыстории, таймеры, длительности, механики, каталог >100. */
class Package21Test {

    private fun loadScenarios() = ScenarioRepository.parseScenarios(
        listOf(File("src/main/assets/scenarios.json"), File("app/src/main/assets/scenarios.json"))
            .first { it.isFile }.readText(Charsets.UTF_8)
    )

    @Test
    fun catalogHasMoreThan100ScenariosWithCompleteScripts() {
        val list = loadScenarios()
        assertTrue("Сценариев должно быть >100, получено ${list.size}", list.size > 100)
        assertEquals(list.size, list.map { it.id }.toSet().size)
        assertEquals(list.size, list.map { it.title }.toSet().size)
        list.forEach { s ->
            assertTrue("Пустое вступление в ${s.id}", s.script.introLines.size >= 2)
            assertTrue("Нет финалов в ${s.id}", s.script.finalTexts.size >= 3)
            assertTrue("Пустой хук в ${s.id}", s.script.foundPhoneHook.messagePreview.isNotBlank())
        }
    }

    @Test
    fun durationsFitBudget15_30_60_Random60to90() {
        val scenarios = loadScenarios()
        val points = LocalStorage.defaultSafePoints()
        for (duration in QuestDuration.entries) {
            val state = QuestGenerator(seed = 7L).generate(
                scenarios,
                listOf(Player("1", "Данил"), Player("2", "Аня")),
                points,
                PartySettings(duration = duration, scenarioId = "extra_player")
            )
            val target = DurationPlanner.targetMinutes(duration, 7L)
            if (duration == QuestDuration.LONG) {
                assertTrue("Случайная длина 60..90, получено $target", target in 60..90)
            }
            assertTrue(
                "Маршрут $duration не укладывается в $target мин: оценка " +
                    "${DurationPlanner.estimateMinutes(state.tasks.map { it.type })}",
                DurationPlanner.fitsBudget(state.tasks.map { it.type }, duration, 7L)
            )
        }
        assertEquals(15, DurationPlanner.targetMinutes(QuestDuration.SHORT, 1L))
        assertEquals(30, DurationPlanner.targetMinutes(QuestDuration.HALF_HOUR, 1L))
        assertEquals(60, DurationPlanner.targetMinutes(QuestDuration.NORMAL, 1L))
    }

    @Test
    fun phraseInterpreterUnderstandsIntentEmotionAndMeaning() {
        assertEquals(
            PhraseInterpreter.Intent.HINT_REQUEST,
            PhraseInterpreter.interpret("подскажи пожалуйста, я не понимаю загадку").intent
        )
        assertEquals(
            PhraseInterpreter.Intent.REFUSAL,
            PhraseInterpreter.interpret("нет, я не пойду туда один").intent
        )
        assertEquals(
            PhraseInterpreter.Intent.FEAR,
            PhraseInterpreter.interpret("мне страшно, мурашки по коже").intent
        )
        // Смысл целой фразы: описание вместо кодового слова.
        assertEquals(
            AnswerMatcher.Result.CORRECT,
            PhraseInterpreter.matchMeaning(
                "там, где вода течёт, когда никто не смотрит",
                listOf("кран"), emptyList()
            )
        )
        // Отрицание не засчитывает отвергнутый вариант.
        assertFalse(
            PhraseInterpreter.matchMeaning("не кран это, а что-то другое", listOf("кран"), emptyList()) ==
                AnswerMatcher.Result.CORRECT
        )
    }

    @Test
    fun directorRemembersCausesAndAdaptsMood() {
        val brain = DirectorBrain("human_threat", "Тест", Random(1))
        val player = Player("1", "Данил")
        val lie = PhraseInterpreter.interpret("честно честно, это не я, я не трогал")
        assertNotNull(brain.reactToPhrase(1, player, "честно честно, это не я", lie))
        assertEquals(1, brain.countersFor(player).lies)
        val callback = brain.causalCallback()
        assertNotNull(callback)
        assertTrue(callback!!.contains("Данил"))
        // Сюжетный фильтр: демон не появляется в истории про маньяка.
        assertFalse(brain.passesPlotFilter("Демон уже здесь"))
        assertTrue(brain.passesPlotFilter("Кто-то стоит за дверью"))
        // Смех делает ночь злее.
        repeat(3) {
            brain.reactToPhrase(2, player, "хаха, смешно", PhraseInterpreter.interpret("хаха смешно"))
        }
        assertTrue(brain.scareIntensityDelta() > 0)
    }

    @Test
    fun backstoryWeavesPointsAndHasSoundAndLayers() {
        val scenarios = loadScenarios()
        val scenario = scenarios.first { it.family == "night_apartment" }
        val points = LocalStorage.defaultSafePoints()
        val story = BackstoryGenerator.generate(scenario, points, listOf("Данил", "Аня"), Random(3))
        assertTrue(story.opening.isNotBlank())
        assertTrue(story.layers.size >= 3)
        assertTrue(story.openingSoundId.isNotBlank())
        assertEquals("knock_door", story.archetype)
    }

    @Test
    fun timerUsesMonotonicDeadlineAndAmbientRises() {
        var now = 1_000_000L
        val timer = QuestTimer("Тишина", 180) { now }
        timer.start()
        assertEquals("3:00", timer.formatRemaining())
        val calmIntensity = timer.ambientIntensity()
        now += 110_000L // сворачивание/блокировка не сдвигают дедлайн
        assertEquals(70, timer.remainingSec())
        assertEquals(QuestTimer.Phase.TENSION, timer.phase())
        now += 50_000L
        assertEquals(QuestTimer.Phase.FINAL_30, timer.phase())
        assertTrue(timer.ambientIntensity() > calmIntensity)
        // Пауза честно замораживает остаток.
        timer.pause()
        now += 60_000L
        assertEquals(20, timer.remainingSec())
        timer.resume()
        now += 21_000L
        assertEquals(QuestTimer.Phase.EXPIRED, timer.phase())
    }

    @Test
    fun hearingQualityIsHonestAboutWeakSignal() {
        assertEquals(
            HearingQuality.Level.GOOD,
            HearingQuality.assess(0.4f, "зеркало").level
        )
        assertEquals(
            HearingQuality.Action.CALL_CLOSER,
            HearingQuality.assess(0.01f, "", weakStreak = 0).action
        )
        assertEquals(
            HearingQuality.Action.OFFER_TAP_INPUT,
            HearingQuality.assess(0.01f, "", weakStreak = 3).action
        )
        assertEquals(
            HearingQuality.Level.NO_MIC,
            HearingQuality.assess(0f, "").level
        )
    }

    @Test
    fun mechanicsLogicKnockFlashCompassPhoto() {
        val gaps = listOf(350L, 700L, 350L)
        assertTrue(MechanicsBank.matchKnockRhythm(gaps, listOf(380L, 760L, 360L)))
        assertFalse(MechanicsBank.matchKnockRhythm(gaps, listOf(700L, 350L, 700L)))
        val seq = MechanicsBank.flashSequence("21")
        assertEquals(3, seq.count { it.first })
        assertTrue(MechanicsBank.compassReached(10f, 0, lies = false))
        assertFalse(MechanicsBank.compassReached(10f, 0, lies = true))
        assertTrue(MechanicsBank.photoProofOk("dark", 0.05f, photoAgeSec = 10))
        assertFalse(MechanicsBank.photoProofOk("dark", 0.9f, photoAgeSec = 10))
        assertFalse(MechanicsBank.photoProofOk("any", 0.5f, photoAgeSec = 999))
    }

    @Test
    fun generatedRouteHasCoherenceTimersAndMechanics() {
        val scenarios = loadScenarios()
        val state = QuestGenerator(seed = 21L).generate(
            scenarios,
            listOf(Player("1", "Данил"), Player("2", "Аня")),
            LocalStorage.defaultSafePoints(),
            PartySettings(duration = QuestDuration.NORMAL, scenarioId = "extra_player")
        )
        assertTrue("Предыстория не сгенерирована", state.backstoryOpening.isNotBlank())
        assertTrue("Нет слоёв предыстории", state.backstoryLayers.isNotEmpty())
        state.tasks.forEach { task ->
            assertTrue("Нет сюжетного бита у ${task.title}", task.storyBeat.isNotBlank())
        }
        assertTrue(
            "Связующие реплики отсутствуют",
            state.tasks.drop(1).any { it.linkLine.isNotBlank() }
        )
        val mechanicTypes = setOf(
            TaskType.PHOTO_PROOF, TaskType.PHOTO_SWAP, TaskType.MIRROR, TaskType.QR_HUNT,
            TaskType.KNOCK_RHYTHM, TaskType.FLASH_CODE, TaskType.COMPASS,
            TaskType.REVERSE_VOICE, TaskType.FAKE_MESSAGE
        )
        assertTrue(
            "Механики 2.1 не попали в маршрут часа: ${state.tasks.map { it.type }}",
            state.tasks.any { it.type in mechanicTypes }
        )
        assertTrue(
            "У механик нет видимого таймера",
            state.tasks.filter { it.type in mechanicTypes }.all { it.timeLimitSec > 0 }
        )
    }
}
