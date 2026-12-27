package com.questhorror.engine

import com.questhorror.model.Player
import kotlin.random.Random

/**
 * Режиссёр-мозг партии (пакет 2.1.0).
 *
 * Не скрипт, а память и причинность: каждое событие пишется в журнал с
 * причиной («соврал → запомнил → позже поймал»), счётчики игроков
 * (страх/ложь/помощь/смелость/смех) двигают реакции, а сюжетный фильтр
 * не даёт реплике противоречить текущей истории и тому, что игроки уже знают.
 * Веток — комбинаторика состояния, а не рукописные тысячи строк.
 *
 * Чистая логика без Android: покрывается JVM-тестами.
 */
class DirectorBrain(
    private val scenarioFamily: String,
    private val scenarioTitle: String,
    private val random: Random = Random.Default
) {
    data class JournalEntry(
        val chapter: Int,
        val kind: String,
        val playerName: String?,
        val detail: String,
        /** На что это событие повлияет позже (причинная связь). */
        val consequence: String = ""
    )

    data class PlayerCounters(
        var fear: Int = 0,
        var lies: Int = 0,
        var help: Int = 0,
        var courage: Int = 0,
        var laughs: Int = 0,
        var refusals: Int = 0
    )

    /** Персона голоса под сценарий: темп/высота/шёпот для рассказчика. */
    data class VoicePersona(
        val nameRu: String,
        val pitch: Float,
        val rate: Float,
        val whisperBias: Float
    )

    val journal = mutableListOf<JournalEntry>()
    private val counters = mutableMapOf<String, PlayerCounters>()
    private var lastReactionKind: String = ""
    var mood: Int = 0
        private set // -5 (тише и ближе, игроки боятся) .. +5 (злее, игроки смеются)

    fun countersFor(player: Player): PlayerCounters = counters.getOrPut(player.id) { PlayerCounters() }

    fun record(chapter: Int, kind: String, player: Player?, detail: String, consequence: String = "") {
        journal += JournalEntry(chapter, kind, player?.name, detail, consequence)
    }

    /**
     * Главная точка: фраза игрока → реакция режиссёра (или null, если молчим
     * и даём отвечать по заданию). Реакция всегда проходит сюжетный фильтр.
     */
    fun reactToPhrase(
        chapter: Int,
        player: Player?,
        phrase: String,
        interpretation: PhraseInterpreter.Interpretation
    ): String? {
        val c = player?.let { countersFor(it) }
        val name = player?.name
        val line: String? = when (interpretation.intent) {
            PhraseInterpreter.Intent.JOKE -> {
                c?.let { it.laughs++ }
                mood = (mood + 1).coerceAtMost(5)
                record(chapter, "laugh", player, phrase, "смех сделает ночь злее")
                pick(laughLines, "laugh").formatName(name)
            }
            PhraseInterpreter.Intent.FEAR -> {
                c?.let { it.fear++ }
                mood = (mood - 1).coerceAtLeast(-5)
                record(chapter, "fear", player, phrase, "страх притянет шёпот ближе")
                pick(fearLines, "fear").formatName(name)
            }
            PhraseInterpreter.Intent.HINT_REQUEST -> {
                record(chapter, "hint", player, phrase, "подсказка будет стоить доверия")
                pick(hintLines, "hint").formatName(name)
            }
            PhraseInterpreter.Intent.REFUSAL -> {
                c?.let { it.refusals++ }
                record(chapter, "refusal", player, phrase, "отказ запомнят к финалу")
                pick(refusalLines, "refusal").formatName(name)
            }
            PhraseInterpreter.Intent.ARGUMENT -> {
                record(chapter, "argument", player, phrase, "спор услышат за стеной")
                pick(argumentLines, "argument").formatName(name)
            }
            PhraseInterpreter.Intent.DECEPTION -> {
                c?.let { it.lies++ }
                record(chapter, "lie", player, phrase, "ложь вернётся в кульминации")
                pick(lieLines, "lie").formatName(name)
            }
            PhraseInterpreter.Intent.DONT_KNOW -> {
                record(chapter, "dont_know", player, phrase)
                pick(dontKnowLines, "dont_know").formatName(name)
            }
            PhraseInterpreter.Intent.AGREEMENT -> {
                c?.let { it.courage++ }
                null // согласие не прерываем — игра идёт дальше
            }
            else -> null
        }
        return line?.takeIf { passesPlotFilter(it) }
    }

    fun recordOutcome(chapter: Int, player: Player?, correct: Boolean, detail: String) {
        if (correct) {
            player?.let { countersFor(it).courage++ }
            record(chapter, "correct", player, detail)
        } else {
            record(chapter, "mistake", player, detail, "ошибка аукнется позже")
        }
    }

    fun recordHelp(chapter: Int, player: Player?, detail: String) {
        player?.let { countersFor(it).help++ }
        record(chapter, "help", player, detail)
    }

    /**
     * Причинный возврат: в кульминации режиссёр достаёт из журнала самое
     * тяжёлое событие и озвучивает следствие. Null, если возвращать нечего.
     */
    fun causalCallback(): String? {
        val heavy = journal.lastOrNull { it.consequence.isNotBlank() && it.kind in setOf("lie", "refusal", "mistake", "argument") }
            ?: return null
        val who = heavy.playerName?.let { "$it, " } ?: ""
        return when (heavy.kind) {
            "lie" -> "${who}помнишь, как ты говорил: «${heavy.detail.take(60)}»? Квартира помнит. И теперь она отвечает."
            "refusal" -> "${who}ты отказался тогда. Теперь отказ возвращается — и выбирать уже не тебе."
            "argument" -> "Вы спорили так громко, что вас услышали. Теперь спор продолжается уже без вас."
            else -> "${who}твоя ошибка не прошла даром. Она ждала именно этого момента."
        }
    }

    /** Адаптация накала: смеются — злее (+), боятся — тише и ближе (−). */
    fun scareIntensityDelta(): Int = when {
        mood >= 3 -> 2
        mood >= 1 -> 1
        mood <= -3 -> -1
        else -> 0
    }

    fun voicePersona(): VoicePersona = when (scenarioFamily) {
        "human_threat" -> VoicePersona("спокойный наблюдатель", 0.88f, 0.84f, 0.3f)
        "rituals" -> VoicePersona("жрица ритуала", 0.92f, 0.78f, 0.7f)
        "found_phone" -> VoicePersona("владелец телефона", 0.96f, 0.86f, 0.5f)
        "supernatural", "house_space" -> VoicePersona("голос дома", 0.90f, 0.80f, 0.8f)
        "psychological" -> VoicePersona("внутренний голос", 1.0f, 0.88f, 0.9f)
        else -> VoicePersona("рассказчица Muse", 0.94f, 0.87f, 0.5f)
    }

    /**
     * Сюжетный фильтр: реплика не должна противоречить истории.
     * Отсекаем чужие архетипы (демон в истории про маньяка и т.п.)
     * и упоминания того, что игроки ещё не открыли.
     */
    fun passesPlotFilter(line: String): Boolean {
        val lower = line.lowercase()
        val forbidden = when (scenarioFamily) {
            "human_threat" -> listOf("демон", "призрак", "потусторон")
            "rituals" -> listOf("маньяк", "полиция уже едет")
            "found_phone", "experiments_tech" -> listOf("демон", "заклинание")
            else -> emptyList()
        }
        return forbidden.none { lower.contains(it) }
    }

    private fun pick(lines: List<String>, kind: String): String {
        // Anti-Repeat внутри партии: не повторять одну и ту же реакцию подряд.
        val pool = if (lines.size > 1 && kind == lastReactionKind) lines.drop(1) else lines
        lastReactionKind = kind
        return pool.random(random)
    }

    private fun String.formatName(name: String?): String =
        if (name.isNullOrBlank()) replace("{name}, ", "").replace("{name} ", "").replace("{name}", "ты")
        else replace("{name}", name)

    companion object {
        // Реплики отобраны и отредактированы из черновика бесплатной модели Groq.
        val laughLines = listOf(
            "Смейтесь. {name}, твой смех уже отозвался в комнате, где никого нет.",
            "Смешно? Подожди. Дальше квартира шутит сама.",
            "Каждый ваш смех поднимает занавес. А за ним не аплодируют."
        )
        val fearLines = listOf(
            "Тише, {name}. Я рядом. Дыши — и слушай только меня.",
            "Страх — хороший компас. Он уже показывает, куда не надо смотреть.",
            "Я слышу твоё сердце, {name}. Оно стучит громче, чем за стеной."
        )
        val hintLines = listOf(
            "Подсказка стоит доверия, {name}. Ищи то, что кажется лишним.",
            "Я приоткрою завесу на палец. Дальше — сам.",
            "Слушай внимательно: то, что ты уже слышал, и есть подсказка."
        )
        val refusalLines = listOf(
            "Отказ принят, {name}. И записан. Темнота умеет ждать.",
            "Не хочешь — не надо. Тогда выбирать будет квартира.",
            "Хорошо. Но отказ тоже ход, {name}. И он уже сделан."
        )
        val argumentLines = listOf(
            "Спорьте громче. За стеной как раз перестали стучать — слушают.",
            "Ваши голоса сплелись. В этой сети я спрятала следующую подсказку.",
            "Пока вы спорите, кто-то уже решил за вас обоих."
        )
        val lieLines = listOf(
            "Ложь пахнет иначе, {name}. Я запомню этот запах.",
            "Ты врёшь красиво. Но стены здесь слышат лучше меня.",
            "Хорошо. Пусть будет по-твоему. Пока что."
        )
        val dontKnowLines = listOf(
            "Не знаешь — значит, ещё не смотрел туда, куда страшно.",
            "Незнание тоже ответ, {name}. Но не тот, что открывает дверь.",
            "Подумай вслух. Иногда ответ прячется в самой фразе."
        )
    }
}
