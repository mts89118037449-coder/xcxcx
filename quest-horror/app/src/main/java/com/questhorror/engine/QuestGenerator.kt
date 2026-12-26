package com.questhorror.engine

import com.questhorror.model.ChoiceOption
import com.questhorror.model.DramaAct
import com.questhorror.model.GameState
import com.questhorror.model.PartySettings
import com.questhorror.model.Player
import com.questhorror.model.QuestPoint
import com.questhorror.model.QuestTask
import com.questhorror.model.Role
import com.questhorror.model.Scenario
import com.questhorror.model.ScareLevel
import com.questhorror.model.TaskType
import kotlin.random.Random

/**
 * Генератор-режиссёр v1.0.0.
 * Поддерживает все 60 сценариев, все 9 типов заданий, безопасные флаги точек квартиры,
 * неигранные сценарии, дедуктивные загадки-артефакты найденного телефона и 5-актную драматургию без спойлеров.
 */
class QuestGenerator(private val seed: Long = System.currentTimeMillis()) {

    private val random = Random(seed)

    private val sequenceWordBank = listOf(
        "тень", "ключ", "порог", "стекло", "шёпот", "свеча", "замок", "стена",
        "шаги", "холод", "зеркало", "дыхание", "пепел", "скрип", "дверь", "тишина"
    )

    fun generate(
        scenarios: List<Scenario>,
        players: List<Player>,
        points: List<QuestPoint>,
        taskCount: Int = 5
    ): GameState = generate(
        scenarios = scenarios,
        players = players,
        points = points,
        settings = PartySettings(scenarioId = null),
        taskCountOverride = taskCount
    )

    fun generate(
        scenarios: List<Scenario>,
        players: List<Player>,
        points: List<QuestPoint>,
        settings: PartySettings,
        taskCountOverride: Int? = null,
        unplayedScenarioIds: Set<String> = emptySet()
    ): GameState {
        require(scenarios.isNotEmpty()) { "Нет сценариев" }
        require(players.isNotEmpty()) { "Нет игроков" }
        require(points.isNotEmpty()) { "Ведущий не отметил точки квартиры" }

        val targetCount = (taskCountOverride ?: settings.duration.taskCount).coerceAtLeast(1)

        val scenario = when {
            settings.scenarioId != null -> scenarios.firstOrNull { it.id == settings.scenarioId } ?: scenarios.random(random)
            unplayedScenarioIds.isNotEmpty() -> scenarios.filter { it.id in unplayedScenarioIds }.ifEmpty { scenarios }.random(random)
            else -> scenarios.random(random)
        }

        val rolePool = scenario.roles.shuffled(random)
        players.forEachIndexed { index, player ->
            player.role = rolePool[index % rolePool.size]
            player.mistakes = 0
            player.violations = 0
            player.trust = 0
            player.totalResponseMs = 0L
            player.answeredCount = 0
        }

        val route = buildRoute(points, targetCount)
        val tasks = mutableListOf<QuestTask>()
        val usedTemplateKeys = mutableSetOf<String>()
        val usedDeductionIds = mutableSetOf<String>()
        var deductionCount = 0
        var previousType: TaskType? = null

        route.forEachIndexed { index, point ->
            val act = actForStep(index, route.size)
            val allowedTypes = scenario.taskTypes.filter { isSafeForPoint(it, point) }
                .ifEmpty { listOf(TaskType.RIDDLE, TaskType.FIND, TaskType.SILENCE) }

            val chosenType = pickTypeForStep(
                index = index,
                total = route.size,
                act = act,
                allowed = allowedTypes,
                previous = previousType,
                isExtraPlayer = scenario.id == "extra_player"
            )
            previousType = chosenType

            val targetPlayer = chooseTargetPlayer(chosenType, players, index)
            val otherPlayer = players.firstOrNull { it.id != targetPlayer?.id } ?: players.first()

            val useDeduction = chosenType == TaskType.RIDDLE &&
                (deductionCount == 0 || (deductionCount < 2 && random.nextBoolean()))
            val task = buildTask(
                scenario = scenario,
                point = point,
                type = chosenType,
                act = act,
                targetPlayer = targetPlayer,
                otherPlayer = otherPlayer,
                settings = settings,
                usedTemplateKeys = usedTemplateKeys,
                usedDeductionIds = usedDeductionIds,
                useDeductionRiddle = useDeduction
            )
            if (task.isDeductionRiddle) deductionCount++
            tasks += task
        }

        return GameState(
            seed = seed,
            scenario = scenario,
            players = players,
            tasks = tasks,
            settings = settings,
            fearLevel = when {
                settings.teenSafeMode -> 0
                settings.scareLevel == ScareLevel.HARD -> 2
                settings.scareLevel == ScareLevel.NORMAL -> 1
                else -> 0
            }
        )
    }

    private fun buildRoute(points: List<QuestPoint>, targetCount: Int): List<QuestPoint> {
        val shuffled = points.shuffled(random)
        if (targetCount <= shuffled.size) return shuffled.take(targetCount)
        val result = mutableListOf<QuestPoint>()
        while (result.size < targetCount) {
            for (pt in points.shuffled(random)) {
                if (result.isEmpty() || result.last().id != pt.id || points.size == 1) {
                    result += pt
                    if (result.size == targetCount) break
                }
            }
        }
        return result
    }

    private fun isSafeForPoint(type: TaskType, point: QuestPoint): Boolean = when (type) {
        TaskType.BRING -> point.canBring
        TaskType.RITUAL -> point.canTouch
        else -> true
    }

    private fun actForStep(index: Int, total: Int): DramaAct = when {
        total <= 1 -> DramaAct.CLIMAX
        index == 0 -> DramaAct.INTRO
        index == total - 1 -> DramaAct.CLIMAX
        index == total - 2 && total >= 4 -> DramaAct.FALSE_FINALE
        else -> DramaAct.RISING
    }

    private fun pickTypeForStep(
        index: Int,
        total: Int,
        act: DramaAct,
        allowed: List<TaskType>,
        previous: TaskType?,
        isExtraPlayer: Boolean
    ): TaskType {
        if (isExtraPlayer && total == 5) {
            val scripted = listOf(
                TaskType.RIDDLE,
                TaskType.PERSONAL,
                TaskType.SILENCE,
                TaskType.CHOICE,
                TaskType.RIDDLE
            )[index]
            if (scripted in allowed && scripted != previous) return scripted
        }

        val candidates = allowed.filter { it != previous }.ifEmpty { allowed }
        val preferred = when (act) {
            DramaAct.INTRO -> listOf(TaskType.RIDDLE, TaskType.FIND)
            DramaAct.RISING -> listOf(TaskType.PERSONAL, TaskType.SILENCE, TaskType.COUNT, TaskType.SEQUENCE, TaskType.RITUAL, TaskType.BRING, TaskType.RIDDLE)
            DramaAct.FALSE_FINALE -> listOf(TaskType.CHOICE, TaskType.SILENCE)
            DramaAct.CLIMAX -> listOf(TaskType.RIDDLE, TaskType.PERSONAL, TaskType.CHOICE, TaskType.SEQUENCE)
            DramaAct.FINALE -> listOf(TaskType.CHOICE)
        }
        val match = preferred.filter { it in candidates && it != previous }
        return if (match.isNotEmpty()) match.random(random) else candidates.random(random)
    }

    private fun chooseTargetPlayer(type: TaskType, players: List<Player>, stepIndex: Int): Player? {
        if (type == TaskType.SILENCE || type == TaskType.CHOICE) return null
        if (type == TaskType.PERSONAL) {
            val prioritized = players.filter { it.role == Role.SUSPECT || it.role == Role.MARKED || it.role == Role.LIAR }
            return if (prioritized.isNotEmpty()) prioritized.random(random)
            else players[stepIndex % players.size]
        }
        return if (random.nextInt(3) == 0) players.random(random) else null
    }

    private fun buildTask(
        scenario: Scenario,
        point: QuestPoint,
        type: TaskType,
        act: DramaAct,
        targetPlayer: Player?,
        otherPlayer: Player,
        settings: PartySettings,
        usedTemplateKeys: MutableSet<String>,
        usedDeductionIds: MutableSet<String>,
        useDeductionRiddle: Boolean
    ): QuestTask {
        val (autoExpected, autoNear) = AnswerMatcher.expandObjectAnswers(point.place, point.room)
        val templates = scenario.script.taskTemplates[type].orEmpty()
        val unused = templates.filter { "${type.name}:${it.title}" !in usedTemplateKeys }
        val template = (unused.ifEmpty { templates }).randomOrNull(random)
        if (template != null) usedTemplateKeys += "${type.name}:${template.title}"

        if (useDeductionRiddle) {
            val deduction = DeductionRiddleBank.pick(random, usedDeductionIds)
            usedDeductionIds += deduction.id
            val promptPrefix = if (targetPlayer != null) "${targetPlayer.name}, это сообщение адресовано тебе. " else ""
            return QuestTask(
                point = point,
                type = type,
                targetPlayerId = targetPlayer?.id,
                expectedAnswers = deduction.expectedAnswers,
                nearAnswers = deduction.nearAnswers,
                act = act,
                title = deduction.title,
                prompt = promptPrefix + deduction.prompt,
                whisperHint = deduction.whisperHint,
                correctLine = deduction.correctLine,
                nearLine = deduction.nearLine,
                wrongLine = deduction.wrongLine,
                isDeductionRiddle = true,
                phoneArtifactLabel = deduction.phoneArtifactLabel
            )
        }

        val countValue = if (type == TaskType.COUNT) random.nextInt(3, 8) else 0
        val seqWords = if (type == TaskType.SEQUENCE) sequenceWordBank.shuffled(random).take(3) else emptyList()
        val seqDisplay = seqWords.joinToString(", ")
        val ritualWords = if (type == TaskType.RITUAL) {
            listOf("готово", "готов", "готова", "сделал", "сделала", "сделали", "выполнил", "выполнила", "выполнили", "постучал", "постучала", "закрыл", "закрыла", "встал", "встала")
        } else emptyList()

        val playerName = targetPlayer?.name ?: otherPlayer.name
        fun fill(raw: String): String = raw
            .replace("{room}", point.room)
            .replace("{place}", point.place)
            .replace("{player}", playerName)
            .replace("{otherPlayer}", otherPlayer.name)
            .replace("{role}", targetPlayer?.role?.titleRu ?: "Гость")
            .replace("{seq}", seqDisplay)

        val useRiddleBank = type == TaskType.RIDDLE || type == TaskType.FIND || type == TaskType.PERSONAL
        val riddle = if (useRiddleBank) ObjectRiddleBank.riddleFor(point, random) else null

        val promptText = when {
            type == TaskType.PERSONAL && riddle != null ->
                "$playerName, теперь отвечаешь только ты. ${otherPlayer.name} — молчи. ${riddle.prompt}"
            type == TaskType.RIDDLE && riddle != null -> riddle.prompt
            type == TaskType.FIND && riddle != null -> {
                val prefix = if (targetPlayer != null) "$playerName, твоя очередь. " else ""
                "$prefix${riddle.prompt}"
            }
            type == TaskType.COUNT -> template?.prompt?.let(::fill)
                ?: "Стой ровно. Я простучу в стену несколько раз — сосчитай все удары и назови число вслух."
            type == TaskType.SEQUENCE -> template?.prompt?.let(::fill)
                ?: "Запомни три слова этой ночи: $seqDisplay. Дойди до комнаты «${point.room}», вернись и повтори их в том же порядке."
            type == TaskType.RITUAL -> template?.prompt?.let(::fill)
                ?: "Подойди в «${point.room}», тихо постучи дважды рядом с выбранным местом, вернись и скажи «готово»."
            type == TaskType.BRING -> template?.prompt?.let(::fill)
                ?: "Иди в «${point.room}», осторожно принеси ко мне предмет из отмеченной точки и назови его."
            template != null -> fill(template.prompt)
            type == TaskType.SILENCE -> "Замрите рядом со мной. Ни звука двенадцать секунд."
            type == TaskType.CHOICE -> "Отвечайте вслух: остаёмся в темноте или включаем свет?"
            else -> "Проверьте комнату «${point.room}» и вернитесь с ответом."
        }

        val titleText = when {
            riddle != null && type != TaskType.PERSONAL -> riddle.title
            template != null -> fill(template.title)
            else -> "${act.titleRu}: ${type.titleRu}"
        }

        val hintText = when {
            type == TaskType.COUNT -> "Сосчитай стуки (от 3 до 7) и назови число."
            type == TaskType.SEQUENCE -> "Повтори три слова по порядку: $seqDisplay."
            type == TaskType.RITUAL -> "Выполни безопасное действие в «${point.room}» и скажи «готово»."
            riddle != null -> riddle.whisperHint
            template != null -> fill(template.whisperHint)
            else -> "Ищите в комнате «${point.room}»."
        }

        val expected = when (type) {
            TaskType.COUNT -> listOf(countValue.toString())
            TaskType.SEQUENCE -> seqWords
            TaskType.RITUAL -> ritualWords
            else -> ((template?.expectedAnswers?.map(::fill).orEmpty()) + autoExpected)
                .map { it.trim() }.filter { it.isNotBlank() }.distinct()
        }
        val near = if (type == TaskType.COUNT || type == TaskType.SEQUENCE || type == TaskType.RITUAL) {
            emptyList()
        } else {
            ((template?.nearAnswers?.map(::fill).orEmpty()) + autoNear)
                .map { it.trim() }.filter { it.isNotBlank() && it !in expected }.distinct()
        }

        val silenceSec = when {
            type != TaskType.SILENCE -> 0
            settings.teenSafeMode || settings.scareLevel == ScareLevel.LIGHT -> 9
            template != null && template.silenceDurationSec > 0 -> template.silenceDurationSec
            else -> 12
        }

        val choices = if (type == TaskType.CHOICE) {
            template?.choiceOptions?.map { opt ->
                ChoiceOption(
                    id = opt.id,
                    label = fill(opt.label),
                    keywords = opt.keywords.map(::fill),
                    reactionLine = fill(opt.reactionLine),
                    trustDelta = opt.trustDelta,
                    fearDelta = opt.fearDelta
                )
            }?.takeIf { it.isNotEmpty() } ?: listOf(
                ChoiceOption("dark", "Остаться в темноте", listOf("темнот", "тьма", "остаем", "без света"), "Смело. Темнота тоже вас выбрала.", 1, 1),
                ChoiceOption("light", "Секунда света", listOf("свет", "включ", "лампа"), "Вы боитесь… Это мне нравится.", -1, 1)
            )
        } else emptyList()

        return QuestTask(
            point = point,
            type = type,
            targetPlayerId = targetPlayer?.id,
            expectedAnswers = expected,
            nearAnswers = near,
            act = act,
            title = titleText,
            prompt = promptText,
            whisperHint = hintText,
            correctLine = template?.correctLine?.let(::fill) ?: "Хорошо. Пока я тебе верю.",
            nearLine = template?.nearLine?.let(::fill) ?: "Близко… Скажи точнее.",
            wrongLine = template?.wrongLine?.let(::fill) ?: "Неверно. Я запомню эту ошибку.",
            silenceDurationSec = silenceSec,
            choiceOptions = choices,
            expectedCount = countValue,
            expectedSequence = seqWords,
            ritualKeywords = ritualWords
        )
    }
}
