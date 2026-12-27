package com.questhorror.engine

/**
 * Понимание целых фраз игроков, а не одного кодового слова (пакет 2.1.0).
 *
 * Телефон слушает смысл: намерение (ответ, просьба подсказки, отказ, спор…),
 * эмоцию (страх, смех, злость) и уверенность. Синонимы смысла засчитываются:
 * «там, где вода течёт, когда никто не смотрит» — это кран, даже если
 * кодовое слово было другим. Отрицание («не кран, а раковина») не засчитывает
 * отвергнутый вариант.
 *
 * Чистая логика без Android: покрывается JVM-тестами.
 */
object PhraseInterpreter {

    enum class Intent {
        ANSWER, HINT_REQUEST, REFUSAL, FEAR, JOKE, ARGUMENT,
        DECEPTION, AGREEMENT, DONT_KNOW, QUESTION, UNKNOWN
    }

    data class Interpretation(
        val intent: Intent,
        /** 0..1 — насколько уверенно поняли фразу. */
        val confidence: Float,
        /** Эмоциональный накал 0..1 (страх/смех/спор). */
        val emotion: Float,
        /** Смысловые группы, найденные во фразе (вода, зеркало, дверь…). */
        val semanticGroups: Set<String> = emptySet()
    )

    private val markers: Map<Intent, List<String>> = mapOf(
        Intent.HINT_REQUEST to listOf(
            "подсказ", "подскажи", "намекни", "намёк", "помоги", "помощь",
            "дай совет", "что делать", "как быть", "не понимаю загад"
        ),
        Intent.REFUSAL to listOf(
            "не буду", "не хочу", "отказыва", "не пойду", "не полезу", "без меня",
            "я пас", "пропусти", "давай без", "не стану"
        ),
        Intent.FEAR to listOf(
            "страшно", "боюсь", "боишься", "жутко", "мурашки", "сердце колотится",
            "не по себе", "холодно стало", "дрожу", "паника", "ужас"
        ),
        Intent.JOKE to listOf(
            "ха ха", "хаха", "смешно", "прикол", "шутк", "ржу", "угора",
            "ага конечно", "ну да конечно", "серьёзно что ли"
        ),
        Intent.ARGUMENT to listOf(
            "нет ты", "сам такой", "это ты виноват", "не спорь", "замолчи",
            "отстань", "достал", "хватит спорить", "я же говорил"
        ),
        Intent.DECEPTION to listOf(
            "честно честно", "я не брал", "я не трогал", "это не я", "клянусь",
            "поверь мне", "я ничего не делал", "меня там не было"
        ),
        Intent.AGREEMENT to listOf(
            "согласен", "согласна", "давай", "хорошо", "ладно", "идём", "пошли",
            "готов", "готова", "сделаем"
        ),
        Intent.DONT_KNOW to listOf(
            "не знаю", "без понятия", "не помню", "не в курсе", "забыл",
            "забыла", "понятия не имею", "хз"
        )
    )

    /**
     * Смысловые группы бытовых понятий: фраза-описание засчитывается как ответ,
     * если попадает в ту же группу, что и ожидаемый ответ.
     */
    val semanticGroups: Map<String, List<String>> = mapOf(
        "вода" to listOf("вода", "кран", "капает", "течёт", "течет", "струя", "раковина", "слив", "капля"),
        "зеркало" to listOf("зеркало", "отражение", "отражается", "двойник", "стекло в котором"),
        "дверь" to listOf("дверь", "дверца", "вход", "порог", "ручка двери", "замок"),
        "свет" to listOf("свет", "лампа", "лампочка", "фонарь", "свеча", "горит", "светится"),
        "часы" to listOf("часы", "тикает", "стрелки", "время идёт", "циферблат"),
        "холодильник" to listOf("холодильник", "морозилка", "холод внутри", "гудит на кухне"),
        "окно" to listOf("окно", "стекло", "подоконник", "штора", "занавеска"),
        "кровать" to listOf("кровать", "постель", "подушка", "одеяло", "спят"),
        "телефон" to listOf("телефон", "экран", "звонит", "сообщение", "батарея"),
        "ключ" to listOf("ключ", "ключи", "открывает замок", "связка"),
        "книга" to listOf("книга", "страницы", "читают", "том", "полка с книгами"),
        "стук" to listOf("стук", "стучит", "стучат", "постучали", "удар в стену")
    )

    fun interpret(raw: String): Interpretation {
        val text = AnswerMatcher.normalize(raw)
        if (text.isBlank()) return Interpretation(Intent.UNKNOWN, 0f, 0f)
        val groups = semanticGroups.filterValues { words ->
            words.any { w -> containsStem(text, AnswerMatcher.normalize(w)) }
        }.keys

        var best = Intent.UNKNOWN
        var bestScore = 0
        var emotion = 0f
        for ((intent, words) in markers) {
            val hits = words.count { w -> containsStem(text, AnswerMatcher.normalize(w)) }
            if (hits > 0) {
                val weighted = hits * 2 + if (intent == Intent.HINT_REQUEST || intent == Intent.REFUSAL) 1 else 0
                if (weighted > bestScore) {
                    bestScore = weighted
                    best = intent
                }
                if (intent == Intent.FEAR || intent == Intent.JOKE || intent == Intent.ARGUMENT) {
                    emotion = maxOf(emotion, (0.4f + 0.25f * hits).coerceAtMost(1f))
                }
            }
        }
        if (best == Intent.UNKNOWN && text.contains("?")) best = Intent.QUESTION
        val confidence = when {
            bestScore >= 4 -> 0.92f
            bestScore >= 2 -> 0.78f
            bestScore == 1 -> 0.6f
            groups.isNotEmpty() -> 0.55f
            else -> 0.3f
        }
        return Interpretation(
            intent = if (best == Intent.UNKNOWN && groups.isNotEmpty()) Intent.ANSWER else best,
            confidence = confidence,
            emotion = emotion,
            semanticGroups = groups
        )
    }

    /**
     * Смысловой матч ответа: точный/нечёткий матч AnswerMatcher ИЛИ попадание
     * фразы-описания в смысловую группу ожидаемого ответа. Отрицание перед
     * ожидаемым словом («не кран») отменяет совпадение.
     */
    fun matchMeaning(spoken: String, expected: List<String>, near: List<String>): AnswerMatcher.Result {
        val text = AnswerMatcher.normalize(spoken)
        if (text.isBlank()) return AnswerMatcher.Result.WRONG
        val negated = expected.filter { isNegated(text, AnswerMatcher.normalize(it)) }
        val effectiveExpected = expected.filter { it !in negated }
        val base = AnswerMatcher.match(spoken, effectiveExpected, near)
        if (base == AnswerMatcher.Result.CORRECT) return base

        val spokenGroups = interpret(spoken).semanticGroups
        if (spokenGroups.isNotEmpty()) {
            val expectedGroups = effectiveExpected.flatMap { exp ->
                val e = AnswerMatcher.normalize(exp)
                semanticGroups.filterValues { words ->
                    words.any { w -> containsStem(e, AnswerMatcher.normalize(w)) || containsStem(AnswerMatcher.normalize(w), e) }
                }.keys
            }.toSet()
            if (spokenGroups.intersect(expectedGroups).isNotEmpty()) return AnswerMatcher.Result.CORRECT
            val nearGroups = near.flatMap { n ->
                val e = AnswerMatcher.normalize(n)
                semanticGroups.filterValues { words ->
                    words.any { w -> containsStem(e, AnswerMatcher.normalize(w)) }
                }.keys
            }.toSet()
            if (base != AnswerMatcher.Result.NEAR && spokenGroups.intersect(nearGroups).isNotEmpty()) {
                return AnswerMatcher.Result.NEAR
            }
        }
        return base
    }

    private fun isNegated(text: String, target: String): Boolean {
        if (target.isBlank()) return false
        val idx = text.indexOf(target.substringBefore(' '))
        if (idx <= 0) return false
        val before = text.substring(maxOf(0, idx - 12), idx)
        return before.contains("не ") || before.endsWith("не") || before.contains("нет ")
    }

    private fun containsStem(text: String, stem: String): Boolean {
        if (stem.isBlank()) return false
        if (text.contains(stem)) return true
        // Лёгкая морфология: совпадение по первым 5 буквам длинных слов.
        if (stem.length >= 6 && !stem.contains(' ')) {
            val root = stem.take(5)
            return text.split(' ').any { it.startsWith(root) }
        }
        return false
    }
}
