package com.questhorror

import com.questhorror.data.ScenarioRepository
import com.questhorror.model.Role
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ScenariosCatalogTest {

    private fun loadAll() = ScenarioRepository.parseScenarios(
        listOf(File("src/main/assets/scenarios.json"), File("app/src/main/assets/scenarios.json"))
            .first { it.isFile }.readText(Charsets.UTF_8)
    )

    @Test
    fun contains120UniqueScenariosAcross10Families() {
        val list = loadAll()
        assertEquals(120, list.size)
        assertEquals(120, list.map { it.id }.toSet().size)
        val byFamily = list.groupBy { it.family }
        assertEquals(10, byFamily.size)
        assertTrue("Должно быть семейство found_phone", byFamily.containsKey("found_phone"))
        assertTrue("Должно быть семейство night_apartment", byFamily.containsKey("night_apartment"))
        assertTrue("Должен сохраниться extra_player", list.any { it.id == "extra_player" })
        byFamily.forEach { (fam, items) -> assertEquals("В семействе $fam должно быть 12 сценариев", 12, items.size) }
    }

    @Test
    fun everyScenarioHasUniqueFoundPhoneHook() {
        val list = loadAll()
        val titles = mutableSetOf<String>()
        val previews = mutableSetOf<String>()
        list.forEach { s ->
            val h = s.script.foundPhoneHook
            assertTrue("Пустое lockTime в ${s.id}", h.lockTime.isNotBlank())
            assertTrue("Батарея вне 1..25 в ${s.id}: ${h.batteryPercent}", h.batteryPercent in 1..25)
            assertTrue("Пустое callerOrApp в ${s.id}", h.callerOrApp.isNotBlank())
            assertTrue("Пустой notificationTitle в ${s.id}", h.notificationTitle.isNotBlank())
            assertTrue("Пустой messagePreview в ${s.id}", h.messagePreview.isNotBlank())
            assertTrue("Пустой openingWhisper в ${s.id}", h.openingWhisper.isNotBlank())
            assertTrue("Дубль notificationTitle в ${s.id}", titles.add(h.notificationTitle))
            assertTrue("Дубль messagePreview в ${s.id}", previews.add(h.messagePreview))
        }
        assertEquals(120, titles.size)
        assertEquals(120, previews.size)
    }

    @Test
    fun everyScenarioHasCompleteScriptNoTodoAndAll10RoleWhispers() {
        loadAll().forEach { s ->
            assertFalse("TODO остался в ${s.id}", s.secret.contains("TODO"))
            assertTrue("Пустое вступление в ${s.id}", s.script.introLines.size >= 2)
            assertTrue("Нет falseFinaleLine в ${s.id}", s.script.falseFinaleLine.isNotBlank())
            assertTrue("Нет climaxLine в ${s.id}", s.script.climaxLine.isNotBlank())
            assertEquals("Не все 10 roleWhispers в ${s.id}", Role.entries.size, s.script.roleWhispers.size)
            assertTrue("Мало финалов в ${s.id}", s.script.finalTexts.size >= 3)
            s.taskTypes.forEach { t ->
                assertTrue("Нет шаблона $t в ${s.id}", !s.script.taskTemplates[t].isNullOrEmpty())
            }
        }
    }

    @Test
    fun everyChoiceTaskHasTwoPlayableOptionsWithKeywords() {
        loadAll().forEach { s ->
            s.script.taskTemplates[com.questhorror.model.TaskType.CHOICE]?.forEach { tpl ->
                assertTrue("В ${s.id} нужно >= 2 choiceOptions", tpl.choiceOptions.size >= 2)
                tpl.choiceOptions.forEach { opt ->
                    assertTrue("Пустые keywords в ${s.id}/${opt.id}", opt.keywords.isNotEmpty())
                    assertTrue("Пустая реакция в ${s.id}/${opt.id}", opt.reactionLine.isNotBlank())
                }
            }
        }
    }
}
