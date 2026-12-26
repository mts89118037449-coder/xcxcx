package com.questhorror.engine

/**
 * Сопоставление голосового ответа.
 * Ответ игрока может быть схожим, а не точным: принимаем синонимы и формы слова,
 * близкий ответ уточняем шёпотом, а не скримерим сразу.
 */
object AnswerMatcher {

    enum class Result { CORRECT, NEAR, WRONG }

    fun match(spoken: String, expected: List<String>, near: List<String>): Result {
        val text = normalize(spoken)
        if (expected.any { normalize(it) in text }) return Result.CORRECT
        if (near.any { normalize(it) in text }) return Result.NEAR
        return Result.WRONG
    }

    /** Нижний регистр, ё -> е, без пунктуации. */
    private fun normalize(s: String): String =
        s.lowercase().replace('ё', 'е').replace(Regex("[^a-zа-я0-9 ]"), " ").trim()
}
