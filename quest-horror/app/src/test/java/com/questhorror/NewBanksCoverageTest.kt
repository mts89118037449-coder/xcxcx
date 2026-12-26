package com.questhorror

import com.questhorror.engine.AnswerMatcher
import com.questhorror.engine.AudioPuzzleBank
import com.questhorror.engine.ChatDetectiveBank
import com.questhorror.engine.DeductionRiddleBank
import com.questhorror.engine.PhoneInteractionBank
import com.questhorror.model.AudioPuzzleKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

class NewBanksCoverageTest {

    private fun soundsDir(): File = listOf(
        File("src/main/assets/sounds"),
        File("app/src/main/assets/sounds")
    ).first { it.isDirectory }

    @Test
    fun deductionBankHas80UniqueWithValidAnswers() {
        val all = DeductionRiddleBank.all
        assertEquals(80, all.size)
        assertEquals(80, all.map { it.id }.toSet().size)
        all.forEach { r ->
            val res = AnswerMatcher.match("Я Данил отвечаю ${r.expectedAnswers.first()}", r.expectedAnswers, r.nearAnswers)
            assertEquals("Не сработал каноничный ответ '${r.expectedAnswers.first()}' в ${r.id}", AnswerMatcher.Result.CORRECT, res)
        }
    }

    @Test
    fun chatDetectiveBankHas24UniqueCasesAndCanonicalAnswersMatch() {
        val all = ChatDetectiveBank.all
        assertEquals(24, all.size)
        assertEquals(24, all.map { it.id }.toSet().size)
        all.forEach { c ->
            assertTrue("Мало строк в ${c.id}", c.lines.size >= 3)
            assertTrue("Пустой вопрос в ${c.id}", c.question.isNotBlank())
            val canonical = c.expectedAnswers.first()
            val res = AnswerMatcher.match("Я Аня думаю это $canonical", c.expectedAnswers, c.nearAnswers)
            assertEquals("Ответ '$canonical' не прошёл match() в ${c.id}", AnswerMatcher.Result.CORRECT, res)
        }
    }

    @Test
    fun audioPuzzleBankHas24UniquePuzzlesAndAllAssetsExist() {
        val all = AudioPuzzleBank.all
        assertEquals(24, all.size)
        assertEquals(24, all.map { it.data.id }.toSet().size)
        val available = soundsDir().listFiles().orEmpty().map { it.nameWithoutExtension }.toSet()

        all.forEach { entry ->
            val d = entry.data
            (d.soundSequence + d.secondSequence).forEach { s ->
                assertTrue("Звук '$s' отсутствует в assets/sounds/ (${d.id})", s in available)
            }
            when (d.kind) {
                AudioPuzzleKind.ORDER -> {
                    val spoken = d.expectedSoundKeys.joinToString(" ") { AudioPuzzleBank.readableLabel(it) }
                    assertEquals(
                        "ORDER не прошёл для ${d.id}: '$spoken'",
                        AnswerMatcher.Result.CORRECT,
                        AnswerMatcher.matchSoundOrder(spoken, d.expectedSoundKeys)
                    )
                }
                AudioPuzzleKind.MORSE_CODE -> {
                    val code = d.morseGroups.joinToString("")
                    assertEquals(
                        "MORSE не прошёл для ${d.id}: '$code'",
                        AnswerMatcher.Result.CORRECT,
                        AnswerMatcher.matchDigitsCode(code, code)
                    )
                    val wordsMap = mapOf('1' to "один", '2' to "два", '3' to "три", '4' to "четыре", '5' to "пять")
                    val spokenWords = code.mapNotNull { wordsMap[it] }.joinToString(" ")
                    assertEquals(
                        "MORSE словами не прошёл для ${d.id}: '$spokenWords'",
                        AnswerMatcher.Result.CORRECT,
                        AnswerMatcher.matchDigitsCode(spokenWords, code)
                    )
                }
                AudioPuzzleKind.ODD_SOUND -> {
                    val oddKey = d.expectedSoundKeys.first()
                    val label = AudioPuzzleBank.readableLabel(oddKey)
                    assertEquals(
                        "ODD_SOUND не прошёл для ${d.id}: '$label'",
                        AnswerMatcher.Result.CORRECT,
                        AnswerMatcher.matchSoundSingle("лишний был $label", oddKey)
                    )
                }
            }
        }
    }

    @Test
    fun phoneInteractionBankIsCompleteAndPinCodesAreUnique4Digits() {
        assertEquals(12, PhoneInteractionBank.calls.size)
        assertEquals(12, PhoneInteractionBank.calls.map { it.id }.toSet().size)
        assertEquals(10, PhoneInteractionBank.earpieceSecrets.size)
        assertEquals(10, PhoneInteractionBank.earpieceSecrets.map { it.id }.toSet().size)
        assertEquals(8, PhoneInteractionBank.blitzSets.size)
        PhoneInteractionBank.calls.forEach { c ->
            assertEquals(
                AnswerMatcher.Result.CORRECT,
                AnswerMatcher.match(c.acceptExpected.first(), c.acceptExpected, c.acceptNear)
            )
        }
        PhoneInteractionBank.earpieceSecrets.forEach { e ->
            assertEquals(
                AnswerMatcher.Result.CORRECT,
                AnswerMatcher.match(e.expectedAnswers.first(), e.expectedAnswers, e.nearAnswers)
            )
        }

        val rng = Random(7)
        val used = mutableSetOf<String>()
        val codes = mutableSetOf<String>()
        repeat(20) {
            val (id, pin) = PhoneInteractionBank.generatePinCrack(rng, it % 3, used)
            used += id
            assertEquals(4, pin.code.length)
            assertTrue(pin.code.all { ch -> ch.isDigit() })
            assertEquals(4, pin.clueLines.size)
            assertTrue("Дубль PIN ${pin.code}", codes.add(pin.code))
        }
    }
}
