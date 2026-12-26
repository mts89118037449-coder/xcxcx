package com.questhorror

import com.questhorror.data.LocalStorage
import com.questhorror.engine.AnswerMatcher
import com.questhorror.engine.ObjectRiddleBank
import com.questhorror.model.ChoiceOption
import com.questhorror.model.Player
import com.questhorror.model.QuestPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnswerMatcherTest {

    @Test
    fun matchesExactSynonymAndDiminutive() {
        val (expected, near) = AnswerMatcher.expandObjectAnswers("Зеркало", "Прихожая")
        assertEquals(AnswerMatcher.Result.CORRECT, AnswerMatcher.match("Я Данил нашёл зеркало", expected, near))
        assertEquals(AnswerMatcher.Result.CORRECT, AnswerMatcher.match("Это Аня, зеркальце", expected, near))
        assertEquals(AnswerMatcher.Result.CORRECT, AnswerMatcher.match("нашел трюмо", expected, near))
    }

    @Test
    fun matchesNearAnswerWithoutPunishment() {
        val (expected, near) = AnswerMatcher.expandObjectAnswers("Зеркало", "Прихожая")
        assertEquals(AnswerMatcher.Result.NEAR, AnswerMatcher.match("Я Данил вижу отражение", expected, near))
        assertEquals(AnswerMatcher.Result.NEAR, AnswerMatcher.match("там стекло", expected, near))
    }

    @Test
    fun toleratesSmallAsrTyposAndYoNormalization() {
        val (expected, near) = AnswerMatcher.expandObjectAnswers("Холодильник", "Кухня")
        assertEquals(AnswerMatcher.Result.CORRECT, AnswerMatcher.match("я нашёл халодильник", expected, near))
        assertEquals(AnswerMatcher.Result.CORRECT, AnswerMatcher.match("холодильник", expected, near))
        assertEquals(AnswerMatcher.Result.WRONG, AnswerMatcher.match("подушка и цветок", expected, near))
    }

    @Test
    fun extractsSpokenPlayerNameIncluding40PlusColloquialVariants() {
        val players = listOf(Player("p1", "Данил"), Player("p2", "Аня"), Player("p3", "Дмитрий"), Player("p4", "Екатерина"))
        assertEquals("p1", AnswerMatcher.extractSpokenName("Я, Данил, нашёл зеркало", players)?.id)
        assertEquals("p1", AnswerMatcher.extractSpokenName("это даниил ключ", players)?.id)
        assertEquals("p1", AnswerMatcher.extractSpokenName("даня отвечает стол", players)?.id)
        assertEquals("p2", AnswerMatcher.extractSpokenName("Я Анюта отвечаю холод", players)?.id)
        assertEquals("p3", AnswerMatcher.extractSpokenName("димон говорит дверь", players)?.id)
        assertEquals("p4", AnswerMatcher.extractSpokenName("катюша шкаф", players)?.id)
        assertNull(AnswerMatcher.extractSpokenName("просто какое-то слово", players))
    }

    @Test
    fun extractsRussianNumeralsAndDigitsForCountTasks() {
        assertEquals(1, AnswerMatcher.extractNumber("один раз"))
        assertEquals(3, AnswerMatcher.extractNumber("я слышал три стука"))
        assertEquals(5, AnswerMatcher.extractNumber("было 5"))
        assertEquals(7, AnswerMatcher.extractNumber("кажется семь"))
        assertEquals(12, AnswerMatcher.extractNumber("двенадцать"))
        assertEquals(20, AnswerMatcher.extractNumber("двадцать ударов"))
        assertNull(AnswerMatcher.extractNumber("ничего не понял"))
    }

    @Test
    fun matchesSequenceOrderCorrectly() {
        val expected = listOf("тень", "ключ", "порог")
        assertEquals(AnswerMatcher.Result.CORRECT, AnswerMatcher.matchSequence("тень ключ порог", expected))
        assertEquals(AnswerMatcher.Result.NEAR, AnswerMatcher.matchSequence("ключ тень порог", expected))
        assertEquals(AnswerMatcher.Result.NEAR, AnswerMatcher.matchSequence("тень и ключ", expected))
        assertEquals(AnswerMatcher.Result.WRONG, AnswerMatcher.matchSequence("стол окно вода", expected))
    }

    @Test
    fun allRiddleVariationsNeverSpoilAnswerWord() {
        val extraPoints = listOf(
            "Кровать", "Телевизор", "Ключи", "Раковина", "Картина", "Настольная лампа", "Часы",
            "Ковер", "Штора", "Стул", "Микроволновка", "Стиральная машина", "Батарея", "Выключатель",
            "Вешалка", "Тумбочка", "Комод", "Ваза", "Пульт", "Плед", "Полка для обуви",
            "Зонт", "Рюкзак", "Чайник", "Полотенце", "Календарь", "Удлинитель"
        ).mapIndexed { i, name -> QuestPoint("e_$i", "Комната", name, true, false, true) }

        assertTrue("В банке должно быть >= 35 групп предметов", ObjectRiddleBank.totalObjectGroups >= 35)
        (LocalStorage.defaultSafePoints() + extraPoints).forEach { pt ->
            ObjectRiddleBank.allRiddlesFor(pt).forEach { r ->
                assertTrue("Спойлер для «${pt.place}»: ${r.prompt}", ObjectRiddleBank.doesNotSpoil(r, pt.place))
            }
        }
    }

    @Test
    fun matchesChoiceAndEmergencyStopPhrase() {
        val opts = listOf(
            ChoiceOption("expel", "Выгнать", listOf("выгнать", "прогнать"), "ok"),
            ChoiceOption("let_in", "Впустить", listOf("впустить", "открыть"), "ok2")
        )
        assertEquals("expel", AnswerMatcher.matchChoice("мы решили выгнать его", opts)?.id)
        assertNotNull(AnswerMatcher.matchChoice("давайте впустим", opts))
        assertTrue(AnswerMatcher.isEmergencyStopPhrase("стоп игра"))
        assertTrue(AnswerMatcher.isEmergencyStopPhrase("экстренная остановка"))
        assertFalse(AnswerMatcher.isEmergencyStopPhrase("мы нашли зеркало"))
    }
}
