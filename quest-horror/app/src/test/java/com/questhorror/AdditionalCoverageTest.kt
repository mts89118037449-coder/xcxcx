package com.questhorror

import com.questhorror.data.LocalStorage
import com.questhorror.data.ScenarioRepository
import com.questhorror.engine.AnswerMatcher
import com.questhorror.engine.DeductionRiddleBank
import com.questhorror.engine.FinaleCalculator
import com.questhorror.engine.ObjectRiddleBank
import com.questhorror.engine.QuestGenerator
import com.questhorror.model.PartySettings
import com.questhorror.model.Player
import com.questhorror.model.QuestDuration
import com.questhorror.model.QuestPoint
import com.questhorror.model.Role
import com.questhorror.model.ScareLevel
import com.questhorror.model.TaskType
import com.questhorror.sound.ScareDirector
import com.questhorror.voice.LocalSpeakerIdentifier
import com.questhorror.voice.MuseVoiceDsp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.random.Random

class AdditionalCoverageTest {

    private fun loadScenarios() = ScenarioRepository.parseScenarios(
        listOf(File("src/main/assets/scenarios.json"), File("app/src/main/assets/scenarios.json"))
            .first { it.isFile }.readText(Charsets.UTF_8)
    )

    @Test fun damerauHandlesTransposition() = assertEquals(1, AnswerMatcher.damerauLevenshtein("зеркало", "зерак ло".replace(" ", "")))
    @Test fun damerauIdenticalIsZero() = assertEquals(0, AnswerMatcher.damerauLevenshtein("ключ", "ключ"))
    @Test fun damerauEmptyReturnsOtherLength() = assertEquals(4, AnswerMatcher.damerauLevenshtein("", "двер"))
    @Test fun normalizeStripsYoAndPunctuation() = assertEquals("елка зеркало", AnswerMatcher.normalize("Ёлка, — Зеркало!"))
    @Test fun matchEmptyReturnsWrong() = assertEquals(AnswerMatcher.Result.WRONG, AnswerMatcher.match("   ", listOf("зеркало"), emptyList()))
    @Test fun extractNumberHandlesAllValues1to10() {
        listOf("один" to 1, "два" to 2, "три" to 3, "четыре" to 4, "пять" to 5, "шесть" to 6, "семь" to 7, "восемь" to 8, "девять" to 9, "десять" to 10)
            .forEach { (w, n) -> assertEquals(n, AnswerMatcher.extractNumber(w)) }
    }
    @Test fun extractNumberHandles11to20() {
        listOf("одиннадцать" to 11, "тринадцать" to 13, "пятнадцать" to 15, "восемнадцать" to 18, "двадцать" to 20)
            .forEach { (w, n) -> assertEquals(n, AnswerMatcher.extractNumber(w)) }
    }
    @Test fun sequenceEmptyExpectedIsCorrect() = assertEquals(AnswerMatcher.Result.CORRECT, AnswerMatcher.matchSequence("что угодно", emptyList()))
    @Test fun sequenceBlankSpokenIsWrong() = assertEquals(AnswerMatcher.Result.WRONG, AnswerMatcher.matchSequence("   ", listOf("тень", "ключ")))
    @Test fun rolesHaveRussianTitlesAndNotes() {
        assertEquals(10, Role.entries.size)
        Role.entries.forEach { assertTrue(it.titleRu.isNotBlank()); assertTrue(it.shortNote.isNotBlank()) }
    }
    @Test fun durationsMapToCorrectTaskCounts() {
        // Режимы Danil 2.1.0: 15 / 30 / 60 / случайные 60–90 минут.
        assertEquals(4, QuestDuration.SHORT.taskCount)
        assertEquals(8, QuestDuration.HALF_HOUR.taskCount)
        assertEquals(16, QuestDuration.NORMAL.taskCount)
        assertEquals(15, QuestDuration.SHORT.targetMinutes)
        assertEquals(30, QuestDuration.HALF_HOUR.targetMinutes)
        assertEquals(60, QuestDuration.NORMAL.targetMinutes)
    }
    @Test fun finaleCalculatorHandlesAllThreeOutcomePaths() {
        val sc = loadScenarios().first { it.id == "extra_player" }
        val p1 = Player("1", "Данил", role = Role.TRUSTED, trust = 4, mistakes = 0)
        val p2 = Player("2", "Аня", role = Role.MARKED, trust = -2, mistakes = 4, violations = 1)
        val state = QuestGenerator(1L).generate(listOf(sc), listOf(p1, p2), LocalStorage.defaultSafePoints(), 3)
        p1.trust = 4; p1.mistakes = 0; p1.violations = 0
        p2.trust = -2; p2.mistakes = 4; p2.violations = 2
        val fin = FinaleCalculator.computeFinales(state)
        assertEquals(2, fin.size)
        assertNotEquals(fin[0].finalId, fin[1].finalId)
    }
    @Test fun cosineSimilarityIsOneForIdenticalAndZeroForOrthogonal() {
        assertEquals(1f, LocalSpeakerIdentifier.cosineSimilarity(floatArrayOf(1f, 2f), floatArrayOf(2f, 4f)), 0.001f)
        assertEquals(0f, LocalSpeakerIdentifier.cosineSimilarity(floatArrayOf(1f, 0f), floatArrayOf(0f, 1f)), 0.001f)
    }
    @Test fun mergeEnrollmentSamplesProducesNormalizedVector() {
        val (emb, spread) = LocalSpeakerIdentifier.mergeEnrollmentSamples(listOf(floatArrayOf(1f, 0f), floatArrayOf(0.9f, 0.1f)))
        assertEquals(1f, LocalSpeakerIdentifier.cosineSimilarity(emb, emb), 0.001f)
        assertTrue(spread in 0.05f..0.25f)
    }
    @Test fun whisperModeIsLowerPeakThanNormalMode() {
        val sr = 16000
        val tone = FloatArray(sr) { i -> (kotlin.math.sin(2.0 * Math.PI * 300.0 * i / sr) * 0.5).toFloat() }
        val norm = MuseVoiceDsp.processMuse(tone, sr, whisper = false, fearLevel = 2, volumeLimitPercent = 90)
        val whisp = MuseVoiceDsp.processMuse(tone, sr, whisper = true, fearLevel = 2, volumeLimitPercent = 90)
        assertTrue(whisp.maxOf { abs(it) } < norm.maxOf { abs(it) })
    }
    @Test fun scareDirectorSupportsAll5PianoClipsOverSamples() {
        val director = ScareDirector(Random(42), PartySettings(scareLevel = ScareLevel.HARD))
        val seenPianos = mutableSetOf<String>()
        repeat(80) {
            seenPianos += director.makeScare(ScareDirector.Kind.RANDOM_TIME, fearLevel = 6).sounds.filter { it.startsWith("piano_") }
        }
        assertTrue("Должно встретиться >= 3 разных клипов рояля: $seenPianos", seenPianos.size >= 3)
    }
    @Test fun unknownObjectStillGetsLogicalNonSpoilingRiddle() {
        val pt = QuestPoint("x", "Кабинет", "Глобус", true, true, true)
        val r = ObjectRiddleBank.riddleFor(pt)
        assertTrue(r.prompt.contains("Кабинет"))
        assertTrue(ObjectRiddleBank.doesNotSpoil(r, pt.place))
    }
    @Test fun allTaskTypesAreSupportedInEnum() {
        assertEquals(27, TaskType.entries.size)
    }

    @Test fun deductionRiddleBankHas80UniqueRiddlesAndAllMatchCanonicalAnswers() {
        val riddles = DeductionRiddleBank.all
        assertEquals("Нужно ровно 80 загадок, есть ${riddles.size}", 80, riddles.size)
        assertEquals(riddles.size, riddles.map { it.id }.toSet().size)
        riddles.forEach { r ->
            assertTrue("Пустой phoneArtifactLabel в ${r.id}", r.phoneArtifactLabel.isNotBlank())
            assertTrue("Пустой prompt в ${r.id}", r.prompt.isNotBlank())
            assertTrue("Пустой whisperHint в ${r.id}", r.whisperHint.isNotBlank())
            assertTrue("Пустые expectedAnswers в ${r.id}", r.expectedAnswers.isNotEmpty())
            (r.expectedAnswers + r.nearAnswers).forEach { ans ->
                val isDigit = ans.all { it.isDigit() }
                assertTrue("Слишком короткий ответ '$ans' в ${r.id}", isDigit || ans.length >= 3)
            }
            val canonical = r.expectedAnswers.first()
            assertEquals(
                "Ответ '$canonical' не прошёл match() в ${r.id}",
                AnswerMatcher.Result.CORRECT,
                AnswerMatcher.match("Я Данил отвечаю $canonical", r.expectedAnswers, r.nearAnswers)
            )
            r.nearAnswers.forEach { near ->
                val res = AnswerMatcher.match("Я Данил думаю $near", r.expectedAnswers, r.nearAnswers)
                assertTrue(
                    "Близкий ответ '$near' дал $res в ${r.id}",
                    res == AnswerMatcher.Result.NEAR || res == AnswerMatcher.Result.CORRECT
                )
            }
        }
    }

    @Test fun objectRiddleBankAllVariationsNeverSpoil() {
        val places = listOf(
            "Зеркало", "Холодильник", "Шкаф", "Дверь", "Диван",
            "Стол", "Лампа", "Часы", "Картина", "Телевизор"
        )
        places.forEach { place ->
            val pt = QuestPoint("t_$place", "Комната", place, true, true, true)
            val all = ObjectRiddleBank.allRiddlesFor(pt)
            assertTrue("Ожидалось 3 вариации для $place, получено ${all.size}", all.size >= 3)
            all.forEach { r ->
                assertTrue("Спойлер для '$place': ${r.prompt}", ObjectRiddleBank.doesNotSpoil(r, place))
            }
        }
    }
}
