package com.questhorror.engine

import com.questhorror.model.ChoiceOption
import com.questhorror.model.Player
import kotlin.math.abs
import kotlin.math.min

/**
 * Сопоставление голосовых ответов v1.0.0:
 *  - синонимы, уменьшительные и падежи для 40+ бытовых предметов;
 *  - 40+ русских имён с разговорными вариантами;
 *  - русские числительные (1..20) для заданий COUNT;
 *  - последовательности слов для заданий SEQUENCE;
 *  - голосовая экстренная остановка.
 */
object AnswerMatcher {

    enum class Result { CORRECT, NEAR, WRONG }

    private val emergencyPhrases = listOf(
        "стоп игра", "экстренная остановка", "останови игру", "прервать игру", "хватит стоп", "закончи игру"
    )

    private val russianNumbers: Map<String, Int> = mapOf(
        "ноль" to 0, "нуль" to 0,
        "один" to 1, "одна" to 1, "одно" to 1, "раз" to 1, "первый" to 1,
        "два" to 2, "две" to 2, "пару" to 2, "пара" to 2,
        "три" to 3, "трое" to 3, "трижды" to 3,
        "четыре" to 4, "четверо" to 4,
        "пять" to 5, "пятеро" to 5,
        "шесть" to 6, "семь" to 7, "восемь" to 8, "девять" to 9, "десять" to 10,
        "одиннадцать" to 11, "двенадцать" to 12, "тринадцать" to 13, "четырнадцать" to 14,
        "пятнадцать" to 15, "шестнадцать" to 16, "семнадцать" to 17, "восемнадцать" to 18,
        "девятнадцать" to 19, "двадцать" to 20
    )

    /** Синонимы реальных звуков для звуковых головоломок AudioPuzzleBank. */
    val soundKeySynonyms: Map<String, List<String>> = mapOf(
        "water_drip" to listOf("капля", "капли", "вода", "кран", "капает"),
        "floor_creak" to listOf("скрип", "пол", "половица", "доска", "паркет"),
        "glass_touch" to listOf("стекло", "звон", "бокал", "зеркало", "стекла"),
        "wall_knock" to listOf("стук", "стена", "удар", "стуки", "постучали"),
        "steps_behind_door" to listOf("шаги", "шаг", "топот", "коридор", "ходьба"),
        "door_handle" to listOf("ручка", "замок", "щелчок", "поворот", "дверная ручка"),
        "clock_tick" to listOf("часы", "тик", "тиканье", "секунды", "будильник"),
        "string_snap" to listOf("струна", "разрыв", "лопнула", "рояль", "пианино"),
        "object_fall" to listOf("падение", "упало", "вещь", "грохот", "предмет"),
        "door_close" to listOf("хлопок", "закрылась", "захлопнулась", "дверь")
    )

    private val nameGroups: List<Set<String>> = listOf(
        setOf("данил", "даниил", "данила", "даня", "данек"),
        setOf("аня", "анна", "анюта", "анька", "анечка"),
        setOf("саша", "александр", "александра", "шура", "саня"),
        setOf("дима", "дмитрий", "димка", "димон"),
        setOf("маша", "мария", "машуля", "машка", "маруся"),
        setOf("катя", "екатерина", "катюша", "катька"),
        setOf("лена", "елена", "леночка"),
        setOf("настя", "анастасия", "настен"),
        setOf("вика", "виктория", "вик"),
        setOf("макс", "максим", "максимка"),
        setOf("артем", "тема", "темка"),
        setOf("илья", "илюха", "илюша"),
        setOf("никита", "никитос", "ник"),
        setOf("кирилл", "киря"),
        setOf("егор", "егорушка"),
        setOf("рома", "роман", "ромка"),
        setOf("влад", "владислав", "владик"),
        setOf("женя", "евгений", "евгения"),
        setOf("леша", "алексей", "алеша", "леха"),
        setOf("сережа", "сергей", "серый"),
        setOf("андрей", "андрюха"),
        setOf("миша", "михаил", "мишка"),
        setOf("ваня", "иван", "ванька"),
        setOf("даша", "дарья", "дашуля"),
        setOf("соня", "софия", "софья"),
        setOf("лиза", "елизавета", "лизонька"),
        setOf("алина", "алин"),
        setOf("оля", "ольга", "оленька"),
        setOf("юля", "юлия", "юлька"),
        setOf("таня", "татьяна", "танька"),
        setOf("паша", "павел", "пашка"),
        setOf("коля", "николай", "колька"),
        setOf("костя", "константин"),
        setOf("олег", "олежек"),
        setOf("денис", "денчик"),
        setOf("антон", "тоха"),
        setOf("глеб", "глебушка"),
        setOf("тимур", "тима"),
        setOf("полина", "поля"),
        setOf("ксюша", "ксения", "ксюха"),
        setOf("кристина", "кристя"),
        setOf("лера", "валерия", "валерий"),
        setOf("диана", "диан"),
        setOf("марина", "мариш")
    )

    private val objectSynonyms: Map<String, Pair<List<String>, List<String>>> = mapOf(
        "зеркал" to (listOf("зеркало", "зеркальце", "зеркала", "трюмо") to listOf("отражение", "стекло", "двойник", "силуэт", "лицо")),
        "ключ" to (listOf("ключ", "ключик", "ключи", "связка") to listOf("замок", "скважина", "дверь", "брелок")),
        "холодильн" to (listOf("холодильник", "морозилка", "морозильник", "холодильничек") to listOf("холод", "лед", "магнит", "кухня", "гул")),
        "двер" to (listOf("дверь", "дверца", "дверка", "входная дверь", "вход") to listOf("глазок", "ручка", "замок", "порог", "щель", "стук")),
        "шкаф" to (listOf("шкаф", "шкафчик", "гардероб", "шифоньер", "купе") to listOf("полка", "вешалка", "дверца", "одежда", "темнота")),
        "стол" to (listOf("стол", "столик", "столешница") to listOf("стул", "тумба", "край", "скатерть", "тарелка")),
        "диван" to (listOf("диван", "диванчик", "софа", "кушетка") to listOf("подушка", "плед", "кресло", "спинка", "одеяло")),
        "подушк" to (listOf("подушка", "подушечка", "думка") to listOf("диван", "плед", "кровать", "чехол", "наволочка")),
        "ламп" to (listOf("лампа", "лампочка", "светильник", "торшер", "бра", "ночник", "люстра") to listOf("свет", "выключатель", "тень", "абажур")),
        "час" to (listOf("часы", "часики", "будильник", "циферблат") to listOf("стрелка", "время", "секунда", "тик", "минута")),
        "книг" to (listOf("книга", "книжка", "том", "учебник", "роман") to listOf("страница", "полка", "корешок", "закладка", "буква")),
        "полк" to (listOf("полка", "полочка", "стеллаж", "книжная полка") to listOf("книга", "шкаф", "пыль", "ряд", "корешок")),
        "раковин" to (listOf("раковина", "умывальник", "мойка") to listOf("кран", "вода", "капля", "слив", "ванна")),
        "картин" to (listOf("картина", "фото", "фотография", "портрет", "постер") to listOf("рамка", "стена", "стекло", "взгляд", "рисунок")),
        "ковер" to (listOf("ковер", "коврик", "палас", "дорожка") to listOf("пол", "ворс", "край", "шаги", "пыль")),
        "штор" to (listOf("штора", "занавеска", "тюль", "гардина") to listOf("ткань", "окно", "складка", "тень", "карниз")),
        "стул" to (listOf("стул", "стульчик", "табурет", "табуретка", "кресло") to listOf("спинка", "сиденье", "ножка", "стол")),
        "кроват" to (listOf("кровать", "кроватка", "постель", "койка") to listOf("подушка", "одеяло", "матрас", "плед")),
        "телевиз" to (listOf("телевизор", "телик", "экран", "монитор") to listOf("пульт", "шум", "помехи", "черный экран")),
        "микроволнов" to (listOf("микроволновка", "микроволновая печь", "свч") to listOf("печь", "кухня", "кнопка")),
        "стиральн" to (listOf("стиральная машина", "стиралка", "машинка") to listOf("барабан", "люк", "ванная")),
        "батаре" to (listOf("батарея", "радиатор", "отопление") to listOf("тепло", "труба", "стена")),
        "выключат" to (listOf("выключатель", "клавиша") to listOf("свет", "лампа", "стена")),
        "вешалк" to (listOf("вешалка", "крючки", "плечики") to listOf("куртка", "одежда", "шкаф")),
        "тумб" to (listOf("тумба", "тумбочка") to listOf("ящик", "кровать", "столик")),
        "комод" to (listOf("комод", "комодик") to listOf("ящик", "шкаф", "одежда")),
        "ваз" to (listOf("ваза", "цветок", "растение", "горшок") to listOf("лист", "земля", "окно")),
        "пульт" to (listOf("пульт", "пультик") to listOf("кнопки", "телевизор")),
        "плед" to (listOf("плед", "одеяло", "покрывало") to listOf("ткань", "диван", "кровать")),
        "обув" to (listOf("обувь", "полка для обуви", "обувница", "ботинки", "кроссовки") to listOf("прихожая", "порог")),
        "зонт" to (listOf("зонт", "зонтик", "трость") to listOf("дождь", "прихожая")),
        "рюкзак" to (listOf("рюкзак", "сумка", "портфель") to listOf("лямки", "вещи")),
        "чайник" to (listOf("чайник", "чайничек") to listOf("пар", "вода", "кухня")),
        "полотенц" to (listOf("полотенце", "полотенчико") to listOf("ванная", "ткань")),
        "календар" to (listOf("календарь", "календарик") to listOf("дата", "стена", "число")),
        "удлинител" to (listOf("удлинитель", "розетка", "тройник") to listOf("провод", "ток", "стена"))
    )

    fun match(spoken: String, expected: List<String>, near: List<String>): Result {
        val text = normalize(spoken)
        if (text.isBlank()) return Result.WRONG
        val words = tokenize(text)
        if (expected.any { matchesPhraseOrFuzzy(text, words, it) }) return Result.CORRECT
        if (near.any { matchesPhraseOrFuzzy(text, words, it) }) return Result.NEAR
        return Result.WRONG
    }

    /** Извлечь целое число (1..20) из сказанной фразы цифрами или русскими числительными. */
    fun extractNumber(spoken: String): Int? {
        val words = tokenize(normalize(spoken))
        for (w in words) {
            w.toIntOrNull()?.let { if (it in 1..20) return it }
            russianNumbers[w]?.let { return it }
            val fuzzy = russianNumbers.entries.firstOrNull { (k, _) ->
                k.length >= 4 && damerauLevenshtein(w, k) <= 1
            }
            if (fuzzy != null) return fuzzy.value
        }
        return null
    }

    /** Проверка задания SEQUENCE: все слова по порядку -> CORRECT; порядок сбит или >=2 совпало -> NEAR. */
    fun matchSequence(spoken: String, expected: List<String>): Result {
        if (expected.isEmpty()) return Result.CORRECT
        val words = tokenize(normalize(spoken))
        if (words.isEmpty()) return Result.WRONG

        val foundPositions = expected.map { target ->
            val tNorm = normalize(target)
            words.indexOfFirst { fuzzyWordMatch(it, tNorm) }
        }
        val matchedCount = foundPositions.count { it >= 0 }
        if (matchedCount == expected.size) {
            val strictlyIncreasing = foundPositions.zipWithNext().all { (a, b) -> a < b }
            return if (strictlyIncreasing) Result.CORRECT else Result.NEAR
        }
        return if (matchedCount >= (expected.size - 1).coerceAtLeast(1) && expected.size >= 2 && matchedCount >= 2) {
            Result.NEAR
        } else {
            Result.WRONG
        }
    }

    /** Проверка порядка звуков в задании AudioPuzzleKind.ORDER. */
    fun matchSoundOrder(spoken: String, expectedSoundKeys: List<String>): Result {
        if (expectedSoundKeys.isEmpty()) return Result.CORRECT
        val text = normalize(spoken)
        if (text.isBlank()) return Result.WRONG
        val words = tokenize(text)
        val usedWordIndices = mutableSetOf<Int>()
        val foundPositions = expectedSoundKeys.map { key ->
            val syns = soundKeySynonyms[key] ?: listOf(key)
            val idx = words.indices.firstOrNull { wi ->
                wi !in usedWordIndices && syns.any { syn ->
                    val sn = normalize(syn)
                    !sn.contains(' ') && fuzzyWordMatch(words[wi], sn)
                }
            } ?: -1
            if (idx >= 0) usedWordIndices += idx
            idx
        }
        val matched = foundPositions.count { it >= 0 }
        if (matched == expectedSoundKeys.size) {
            val strictlyIncreasing = foundPositions.zipWithNext().all { (a, b) -> a < b }
            return if (strictlyIncreasing) Result.CORRECT else Result.NEAR
        }
        return if (matched >= 2 && matched >= expectedSoundKeys.size - 1) Result.NEAR else Result.WRONG
    }

    /** Проверка одиночного лишнего звука в задании AudioPuzzleKind.ODD_SOUND. */
    fun matchSoundSingle(spoken: String, soundKey: String): Result {
        val syns = soundKeySynonyms[soundKey] ?: listOf(soundKey)
        return match(spoken, syns, emptyList())
    }

    /** Проверка цифрового кода (например, "241", "два четыре один", "2 4 1"). */
    fun matchDigitsCode(spoken: String, expectedCode: String): Result {
        val target = expectedCode.filter { it.isDigit() }
        if (target.isEmpty()) return Result.WRONG
        val text = normalize(spoken)
        if (text.isBlank()) return Result.WRONG
        val digitsOnly = text.filter { it.isDigit() }
        if (digitsOnly == target) return Result.CORRECT
        if (target in digitsOnly) return Result.CORRECT

        val extracted = mutableListOf<Char>()
        for (w in tokenize(text)) {
            if (w.all { it.isDigit() }) {
                w.forEach { extracted += it }
            } else {
                val n = russianNumbers[w]
                if (n != null && n in 0..9) {
                    extracted += ('0' + n)
                } else {
                    val fuzzy = russianNumbers.entries.firstOrNull { (k, v) ->
                        v in 0..9 && k.length >= 4 && damerauLevenshtein(w, k) <= 1
                    }
                    if (fuzzy != null) extracted += ('0' + fuzzy.value)
                }
            }
        }
        val joined = extracted.joinToString("")
        if (joined == target || target in joined) return Result.CORRECT
        val overlap = target.zip(joined).count { (a, b) -> a == b }
        val commonCount = target.count { it in joined }
        return if (overlap >= (target.length - 1).coerceAtLeast(2) || (target.length >= 3 && commonCount >= 2)) {
            Result.NEAR
        } else {
            Result.WRONG
        }
    }

    fun expandObjectAnswers(place: String, room: String): Pair<List<String>, List<String>> {
        val placeNorm = normalize(place)
        val roomNorm = normalize(room)
        val expected = linkedSetOf(placeNorm)
        val near = linkedSetOf<String>()
        tokenize(placeNorm).filter { it.length >= 3 }.forEach { expected += it }
        tokenize(roomNorm).filter { it.length >= 4 }.forEach { near += it }

        for ((stem, pair) in objectSynonyms) {
            if (stem in placeNorm || pair.first.any { stemOf(normalize(it)) == stemOf(placeNorm) }) {
                pair.first.forEach { expected += normalize(it) }
                pair.second.forEach { near += normalize(it) }
            }
        }
        return expected.toList() to (near - expected).toList()
    }

    fun extractSpokenName(spoken: String, players: List<Player>): Player? {
        val words = tokenize(normalize(spoken))
        if (words.isEmpty()) return null

        var bestPlayer: Player? = null
        var bestScore = 0.0
        for (player in players) {
            val keyName = tokenize(normalize(player.name)).firstOrNull() ?: continue
            val variants = nameVariants(keyName)
            for (word in words) {
                for (variant in variants) {
                    val vStem = stemOf(variant)
                    val score = when {
                        word == variant -> 1.0
                        vStem.length >= 3 && stemOf(word) == vStem -> 0.94
                        variant.length >= 4 && damerauLevenshtein(word, variant) <= 1 -> 0.85
                        variant.length >= 6 && damerauLevenshtein(word, variant) <= 2 -> 0.76
                        else -> 0.0
                    }
                    if (score > bestScore) {
                        bestScore = score
                        bestPlayer = player
                    }
                }
            }
        }
        return if (bestScore >= 0.76) bestPlayer else null
    }

    private fun nameVariants(name: String): Set<String> {
        val stem = stemOf(name)
        val group = nameGroups.firstOrNull { g -> name in g || g.any { stemOf(it) == stem } }
        return if (group != null) group + name else setOf(name)
    }

    fun matchChoice(spoken: String, options: List<ChoiceOption>): ChoiceOption? {
        val text = normalize(spoken)
        if (text.isBlank()) return null
        val words = tokenize(text)
        return options.firstOrNull { opt ->
            opt.keywords.any { matchesPhraseOrFuzzy(text, words, it) } ||
                matchesPhraseOrFuzzy(text, words, opt.label)
        }
    }

    fun isEmergencyStopPhrase(spoken: String): Boolean {
        val text = normalize(spoken)
        return text.isNotBlank() && emergencyPhrases.any { it in text }
    }

    fun normalize(s: String): String =
        s.lowercase()
            .replace('ё', 'е')
            .replace(Regex("[^a-zа-я0-9 ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun tokenize(normalized: String): List<String> =
        normalized.split(' ').filter { it.isNotBlank() }

    private fun matchesPhraseOrFuzzy(text: String, words: List<String>, candidateRaw: String): Boolean {
        val candidate = normalize(candidateRaw)
        if (candidate.isBlank()) return false
        if (candidate in text) return true
        val candWords = tokenize(candidate)
        if (candWords.size > 1) {
            return candWords.all { cw -> words.any { w -> fuzzyWordMatch(w, cw) } }
        }
        val cw = candWords.first()
        return words.any { w -> fuzzyWordMatch(w, cw) }
    }

    private fun fuzzyWordMatch(spokenWord: String, targetWord: String): Boolean {
        if (spokenWord == targetWord) return true
        val spokenStem = stemOf(spokenWord)
        val targetStem = stemOf(targetWord)
        if (targetStem.length >= 3 && spokenStem == targetStem) return true
        if (targetWord.length >= 4 && spokenWord.startsWith(targetStem) && abs(spokenWord.length - targetWord.length) <= 3) {
            return true
        }
        val maxDist = when {
            targetWord.length >= 7 -> 2
            targetWord.length >= 4 -> 1
            else -> 0
        }
        return maxDist > 0 && damerauLevenshtein(spokenWord, targetWord) <= maxDist
    }

    private fun stemOf(word: String): String {
        if (word.length <= 4) return word
        val suffixes = listOf(
            "ями", "ами", "ого", "его", "ому", "ему", "ыми", "ими", "ией", "иям", "иях",
            "ом", "ем", "ой", "ей", "ую", "юю", "ая", "яя", "ое", "ее", "ые", "ие",
            "ов", "ев", "ам", "ям", "ах", "ях", "ы", "и", "а", "я", "у", "ю", "е", "о"
        )
        for (suf in suffixes) {
            if (word.endsWith(suf) && word.length - suf.length >= 3) {
                return word.removeSuffix(suf)
            }
        }
        return word
    }

    fun damerauLevenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        val dp = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) dp[i][0] = i
        for (j in 0..b.length) dp[0][j] = j
        for (i in 1..a.length) {
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                var best = min(min(dp[i - 1][j] + 1, dp[i][j - 1] + 1), dp[i - 1][j - 1] + cost)
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
                    best = min(best, dp[i - 2][j - 2] + 1)
                }
                dp[i][j] = best
            }
        }
        return dp[a.length][b.length]
    }
}
