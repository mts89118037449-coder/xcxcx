package com.questhorror

import com.questhorror.data.LocalStorage
import com.questhorror.data.ScenarioRepository
import com.questhorror.engine.QuestGenerator
import com.questhorror.model.PartySettings
import com.questhorror.model.Player
import com.questhorror.model.QuestDuration
import com.questhorror.model.QuestPoint
import com.questhorror.model.TaskType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class QuestGeneratorTest {

    private fun loadRepoScenarios() = ScenarioRepository.parseScenarios(
        listOf(File("src/main/assets/scenarios.json"), File("app/src/main/assets/scenarios.json"))
            .first { it.isFile }.readText(Charsets.UTF_8)
    )

    @Test
    fun generatesAll120ScenariosFullNight16ScenesWithoutDuplicates() {
        val scenarios = loadRepoScenarios()
        val points = LocalStorage.defaultSafePoints()
        var deductionGenerated = 0
        val seenNewTypes = mutableSetOf<TaskType>()
        scenarios.forEachIndexed { idx, sc ->
            val players = listOf(Player("1", "Данил"), Player("2", "Аня"))
            val state = QuestGenerator(seed = 1000L + idx).generate(
                scenarios = scenarios,
                players = players,
                points = points,
                settings = PartySettings(duration = QuestDuration.NORMAL, scenarioId = sc.id)
            )
            assertEquals(sc.id, state.scenario.id)
            assertEquals(16, state.tasks.size)
            assertNotEquals(players[0].role, players[1].role)
            val nonEmptyIds = state.tasks.map { it.contentId }.filter { it.isNotBlank() }
            assertEquals("Дубли contentId внутри партии ${sc.id}: $nonEmptyIds", nonEmptyIds.size, nonEmptyIds.toSet().size)
            for (i in 1 until state.tasks.size) {
                assertNotEquals("Одинаковые типы подряд в ${sc.id} на шаге $i", state.tasks[i - 1].type, state.tasks[i].type)
            }
            state.tasks.forEach { t ->
                assertTrue("Пустой prompt в ${sc.id}/${t.type}", t.prompt.isNotBlank())
                seenNewTypes += t.type
                if (t.isDeductionRiddle) {
                    deductionGenerated++
                    assertTrue("Пустая метка артефакта в ${sc.id}", t.phoneArtifactLabel.isNotBlank())
                    assertTrue("Пустые expectedAnswers в ${sc.id}", t.expectedAnswers.isNotEmpty())
                }
                if (t.type == TaskType.COUNT) assertTrue(t.expectedCount in 3..7)
                if (t.type == TaskType.SEQUENCE) assertEquals(3, t.expectedSequence.size)
                if (t.type == TaskType.RITUAL) assertTrue(t.ritualKeywords.isNotEmpty())
                if (t.type == TaskType.CHOICE) assertTrue(t.choiceOptions.size >= 2)
                if (t.type == TaskType.PIN_CRACK) assertEquals(4, t.pinData?.code?.length)
                if (t.type == TaskType.CHAT_DETECTIVE) assertTrue(t.chatLines.size >= 3)
                if (t.type == TaskType.BLITZ_INTERROGATION) assertEquals(3, t.blitzQuestions.size)
            }
        }
        assertTrue("Должны генерироваться дедуктивные загадки (получено $deductionGenerated)", deductionGenerated >= 10)
        listOf(
            TaskType.PIN_CRACK, TaskType.INCOMING_CALL, TaskType.CHAT_DETECTIVE,
            TaskType.AUDIO_PUZZLE, TaskType.EARPIECE_SECRET, TaskType.SENSOR_TRIAL, TaskType.BLITZ_INTERROGATION
        ).forEach { nt ->
            assertTrue("Тип $nt не встретился в генерации", nt in seenNewTypes)
        }
    }

    @Test
    fun antiRepeatExcludesPreviouslyUsedIdsAndLongNightFitsRandomBudget() {
        val scenarios = loadRepoScenarios()
        val points = LocalStorage.defaultSafePoints()
        val p1 = listOf(Player("1", "Данил"), Player("2", "Аня"))
        val firstRun = QuestGenerator(seed = 11L).generate(
            scenarios, p1, points, PartySettings(duration = QuestDuration.LONG, scenarioId = "extra_player")
        )
        // Случайные 60–90 минут: число сцен следует из бюджета seed, а не фиксировано.
        val expectedScenes = com.questhorror.engine.DurationPlanner.sceneCountFor(QuestDuration.LONG, 11L)
        assertEquals(expectedScenes, firstRun.tasks.size)
        assertTrue(com.questhorror.engine.DurationPlanner.fitsBudget(firstRun.tasks.map { it.type }, QuestDuration.LONG, 11L))
        val usedFirst = firstRun.usedContentIds.toSet()
        assertEquals(usedFirst.size, firstRun.usedContentIds.size)

        val secondRun = QuestGenerator(seed = 12L).generate(
            scenarios, p1, points, PartySettings(duration = QuestDuration.NORMAL, scenarioId = "extra_player"),
            previouslyUsedIds = usedFirst
        )
        val overlap = secondRun.usedContentIds.filter { it in usedFirst && !it.startsWith("obj_") }
        assertTrue("Не должно быть повторов между двумя партиями подряд: $overlap", overlap.isEmpty())
    }

    @Test
    fun picksUnplayedScenarioWhenRequested() {
        val scenarios = loadRepoScenarios()
        val targetUnplayed = scenarios.last().id
        val state = QuestGenerator(seed = 77L).generate(
            scenarios = scenarios,
            players = listOf(Player("1", "Данил"), Player("2", "Аня")),
            points = LocalStorage.defaultSafePoints(),
            settings = PartySettings(scenarioId = null),
            unplayedScenarioIds = setOf(targetUnplayed)
        )
        assertEquals(targetUnplayed, state.scenario.id)
    }

    @Test
    fun generatesReproducibleRouteWithDistinctRolesAndNoAdjacentSameTypes() {
        val scenarios = loadRepoScenarios()
        val points = LocalStorage.defaultSafePoints()
        val settings = PartySettings(duration = QuestDuration.NORMAL, scenarioId = "extra_player")

        val p1a = listOf(Player("1", "Данил"), Player("2", "Аня"))
        val p1b = listOf(Player("1", "Данил"), Player("2", "Аня"))
        val stateA = QuestGenerator(seed = 42L).generate(scenarios, p1a, points, settings, taskCountOverride = 5)
        val stateB = QuestGenerator(seed = 42L).generate(scenarios, p1b, points, settings, taskCountOverride = 5)

        assertEquals(stateA.tasks.map { it.point.id }, stateB.tasks.map { it.point.id })
        assertEquals(stateA.tasks.map { it.type }, stateB.tasks.map { it.type })
        for (i in 1 until stateA.tasks.size) {
            assertNotEquals(stateA.tasks[i - 1].type, stateA.tasks[i].type)
        }
    }

    @Test
    fun respectsPointSafetyFlags() {
        val scenarios = loadRepoScenarios()
        val restrictedPoints = listOf(
            QuestPoint("a", "Комната", "Картина", canTouch = false, canBring = false, safeInDark = true),
            QuestPoint("b", "Прихожая", "Зеркало", canTouch = false, canBring = false, safeInDark = true),
            QuestPoint("c", "Коридор", "Часы", canTouch = false, canBring = false, safeInDark = true)
        )
        val state = QuestGenerator(seed = 123L).generate(
            scenarios = scenarios,
            players = listOf(Player("1", "Данил"), Player("2", "Аня")),
            points = restrictedPoints,
            settings = PartySettings(duration = QuestDuration.LONG, scenarioId = null)
        )
        state.tasks.forEach { task ->
            assertNotEquals(TaskType.BRING, task.type)
            assertNotEquals(TaskType.RITUAL, task.type)
        }
    }
}
