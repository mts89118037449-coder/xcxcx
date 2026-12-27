package com.questhorror.engine

import com.questhorror.model.AudioPuzzleKind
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
 * Генератор-режиссёр v2.0.0:
 *  - Форматы на 35–110+ минут (10 / 16 / 22 сцены, 5 актов);
 *  - Все 16 типов заданий (включая PIN-код, звонки, переписки, диктофон-пазлы, шёпот на ухо, датчики, блиц-допрос);
 *  - Anti-Repeat Director (глобальная память использованных ID + матрица чередования каналов);
 *  - Эволюция комнат при повторном посещении в длинной партии.
 */
class QuestGenerator(private val seed: Long = System.currentTimeMillis()) {

    private val random = Random(seed)

    private enum class InteractionChannel {
        SCREEN_LOGIC, ROOM_MOVE, AUDIO_MIC, PHONE_LIVE, SOCIAL_VOICE
    }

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
        unplayedScenarioIds: Set<String> = emptySet(),
        previouslyUsedIds: Set<String> = emptySet(),
        lastNightMemory: String? = null
    ): GameState {
        require(scenarios.isNotEmpty()) { "Нет сценариев" }
        require(players.isNotEmpty()) { "Нет игроков" }
        require(points.isNotEmpty()) { "Ведущий не отметил точки квартиры" }

        // Длительность реально укладывается в бюджет минут (15/30/60/случайные 60–90).
        val targetCount = (taskCountOverride ?: DurationPlanner.sceneCountFor(settings.duration, seed)).coerceAtLeast(1)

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
        val usedContentIds = mutableSetOf<String>()
        val globalExclude = previouslyUsedIds.toMutableSet()
        val visitedPointIds = mutableSetOf<String>()
        val usedObjectRiddlesByPoint = mutableMapOf<String, MutableSet<String>>()
        var deductionCount = 0
        var previousType: TaskType? = null
        var previousChannel: InteractionChannel? = null

        val plannedSequence = if (targetCount >= 10) {
            planSequenceForDuration(targetCount, scenario, route)
        } else null

        route.forEachIndexed { index, point ->
            val act = actForStep(index, route.size)
            val chosenType = if (plannedSequence != null) {
                plannedSequence[index]
            } else {
                val mechanicPool = listOf(
                    TaskType.PHOTO_PROOF, TaskType.KNOCK_RHYTHM, TaskType.FLASH_CODE,
                    TaskType.MIRROR, TaskType.REVERSE_VOICE, TaskType.QR_HUNT
                )
                val allowedTypes = (scenario.taskTypes + mechanicPool).filter { isSafeForPoint(it, point) }
                    .ifEmpty { listOf(TaskType.RIDDLE, TaskType.FIND, TaskType.SILENCE) }
                pickTypeForStepCompact(
                    index = index,
                    total = route.size,
                    act = act,
                    allowed = allowedTypes,
                    previous = previousType,
                    previousChannel = previousChannel,
                    isExtraPlayer = scenario.id == "extra_player"
                )
            }
            previousType = chosenType
            previousChannel = channelOf(chosenType)

            val targetPlayer = chooseTargetPlayer(chosenType, players, index)
            val otherPlayer = players.firstOrNull { it.id != targetPlayer?.id } ?: players.first()
            val isRevisit = !visitedPointIds.add(point.id)

            val excludePool = globalExclude + usedContentIds
            val useDeduction = chosenType == TaskType.RIDDLE &&
                (deductionCount == 0 || (targetCount >= 10 && deductionCount < 3) || (deductionCount < 2 && random.nextBoolean()))

            val task = buildTask(
                scenario = scenario,
                point = point,
                type = chosenType,
                act = act,
                stepIndex = index,
                targetPlayer = targetPlayer,
                otherPlayer = otherPlayer,
                settings = settings,
                usedTemplateKeys = usedTemplateKeys,
                excludeContentIds = excludePool,
                useDeductionRiddle = useDeduction,
                isRevisit = isRevisit,
                usedObjectRiddles = usedObjectRiddlesByPoint.getOrPut(point.id) { mutableSetOf() }
            )
            if (task.isDeductionRiddle) deductionCount++
            if (task.contentId.isNotBlank()) {
                usedContentIds += task.contentId
                globalExclude += task.contentId
            }
            tasks += task
        }

        // Связность: каждая сцена вытекает из предыстории и предыдущей сцены.
        val backstory = BackstoryGenerator.generate(scenario, points, players.map { it.name }, random)
        val linkedTasks = tasks.mapIndexed { index, task ->
            val beat = when {
                index == 0 -> "завязка: " + backstory.title
                index == tasks.lastIndex -> "развязка истории «" + backstory.title + "»"
                task.act == DramaAct.FALSE_FINALE -> "ложный финал: квартира притворяется тихой"
                task.act == DramaAct.CLIMAX -> "кульминация: следствие всех прошлых ходов"
                else -> "следствие предыдущей сцены в «" + tasks[index - 1].point.room + "»"
            }
            val link = when {
                index == 0 -> ""
                index % 4 == 3 && backstory.layers.isNotEmpty() ->
                    backstory.layers[(index / 4).coerceAtMost(backstory.layers.lastIndex)]
                else -> "После «" + tasks[index - 1].title + "» квартира изменилась. Теперь — «" + task.point.room + "»."
            }
            task.copy(
                storyBeat = beat,
                linkLine = link,
                timeLimitSec = if (task.timeLimitSec > 0) task.timeLimitSec else when (task.type) {
                    TaskType.SILENCE -> task.silenceDurationSec.coerceAtLeast(6)
                    TaskType.INCOMING_CALL -> 25
                    TaskType.SENSOR_TRIAL -> (task.sensorData?.durationSec ?: 20) + 15
                    TaskType.EARPIECE_SECRET -> 60
                    else -> 0
                }
            )
        }

        return GameState(
            seed = seed,
            scenario = scenario,
            players = players,
            tasks = linkedTasks,
            settings = settings,
            backstoryTitle = backstory.title,
            backstoryOpening = backstory.opening,
            backstoryLayers = backstory.layers.toMutableList(),
            fearLevel = when {
                settings.teenSafeMode -> 0
                settings.scareLevel == ScareLevel.HARD -> 2
                settings.scareLevel == ScareLevel.NORMAL -> 1
                else -> 0
            },
            usedContentIds = usedContentIds.toMutableList(),
            lastNightMemory = lastNightMemory
        )
    }

    private fun channelOf(type: TaskType): InteractionChannel = when (type) {
        TaskType.PIN_CRACK, TaskType.CHAT_DETECTIVE, TaskType.RIDDLE -> InteractionChannel.SCREEN_LOGIC
        TaskType.FIND, TaskType.BRING, TaskType.RITUAL -> InteractionChannel.ROOM_MOVE
        TaskType.AUDIO_PUZZLE, TaskType.COUNT, TaskType.SILENCE, TaskType.SEQUENCE -> InteractionChannel.AUDIO_MIC
        TaskType.INCOMING_CALL, TaskType.SENSOR_TRIAL, TaskType.MIRROR, TaskType.FLASH_CODE,
        TaskType.COMPASS, TaskType.FAKE_MESSAGE, TaskType.DIAL_CODE, TaskType.PHANTOM_GALLERY -> InteractionChannel.PHONE_LIVE
        TaskType.PHOTO_PROOF, TaskType.PHOTO_SWAP, TaskType.QR_HUNT -> InteractionChannel.ROOM_MOVE
        TaskType.KNOCK_RHYTHM, TaskType.REVERSE_VOICE -> InteractionChannel.AUDIO_MIC
        TaskType.EARPIECE_SECRET, TaskType.BLITZ_INTERROGATION, TaskType.CHOICE, TaskType.PERSONAL -> InteractionChannel.SOCIAL_VOICE
    }

    /**
     * Формирует 5-актную программу без подряд повторяющихся типов и с максимальным чередованием каналов.
     */
    private fun planSequenceForDuration(total: Int, scenario: Scenario, route: List<QuestPoint>): List<TaskType> {
        val coreBase: MutableList<TaskType> = when {
            total <= 10 -> mutableListOf(
                TaskType.PIN_CRACK,
                TaskType.FIND,
                TaskType.PHOTO_PROOF,
                TaskType.EARPIECE_SECRET,
                TaskType.KNOCK_RHYTHM,
                TaskType.SENSOR_TRIAL,
                TaskType.INCOMING_CALL,
                TaskType.SILENCE,
                TaskType.CHOICE,
                TaskType.RIDDLE
            )
            total <= 16 -> mutableListOf(
                TaskType.PIN_CRACK,
                TaskType.FIND,
                TaskType.AUDIO_PUZZLE,
                TaskType.EARPIECE_SECRET,
                TaskType.RIDDLE,
                TaskType.INCOMING_CALL,
                TaskType.CHAT_DETECTIVE,
                TaskType.SENSOR_TRIAL,
                TaskType.PERSONAL,
                TaskType.PHOTO_SWAP,
                TaskType.BLITZ_INTERROGATION,
                TaskType.SILENCE,
                TaskType.QR_HUNT,
                TaskType.DIAL_CODE,
                TaskType.REVERSE_VOICE,
                TaskType.CHOICE
            )
            else -> mutableListOf(
                TaskType.PIN_CRACK,
                TaskType.FIND,
                TaskType.AUDIO_PUZZLE,
                TaskType.EARPIECE_SECRET,
                TaskType.RIDDLE,
                TaskType.INCOMING_CALL,
                TaskType.CHAT_DETECTIVE,
                TaskType.SENSOR_TRIAL,
                TaskType.PERSONAL,
                TaskType.COUNT,
                TaskType.EARPIECE_SECRET,
                TaskType.BRING,
                TaskType.BLITZ_INTERROGATION,
                TaskType.AUDIO_PUZZLE,
                TaskType.SILENCE,
                TaskType.COMPASS,
                TaskType.INCOMING_CALL,
                TaskType.PHANTOM_GALLERY,
                TaskType.SENSOR_TRIAL,
                TaskType.FAKE_MESSAGE,
                TaskType.RIDDLE,
                TaskType.CHOICE
            )
        }

        // Подгоняем к точному total, если пришёл нестандартный override >= 10.
        val fillerPool = listOf(
            TaskType.RIDDLE, TaskType.FIND, TaskType.AUDIO_PUZZLE, TaskType.CHAT_DETECTIVE,
            TaskType.PERSONAL, TaskType.SENSOR_TRIAL, TaskType.SILENCE, TaskType.COUNT
        )
        while (coreBase.size < total) coreBase.add(coreBase.size - 1, fillerPool.random(random))
        val trimmed = coreBase.take(total).toMutableList()

        // Слегка перемешиваем внутренние акты, не трогая первый PIN_CRACK и финальный CHOICE/RIDDLE.
        if (trimmed.size >= 12) {
            val mid = trimmed.subList(2, trimmed.size - 2)
            repeat(8) {
                val a = random.nextInt(mid.size)
                val b = random.nextInt(mid.size)
                val tmp = mid[a]; mid[a] = mid[b]; mid[b] = tmp
            }
        }

        // Безопасность точек квартиры: не ставим BRING/RITUAL на недоступную точку и исключаем одинаковые типы подряд.
        for (i in trimmed.indices) {
            val pt = route[i]
            if (!isSafeForPoint(trimmed[i], pt)) {
                trimmed[i] = if (i == 0 || trimmed[i - 1] != TaskType.FIND) TaskType.FIND else TaskType.RIDDLE
            }
            if (i > 0 && trimmed[i] == trimmed[i - 1]) {
                val swapIdx = (i + 1 until trimmed.size).firstOrNull { j ->
                    trimmed[j] != trimmed[i - 1] && isSafeForPoint(trimmed[j], pt) && isSafeForPoint(trimmed[i], route[j])
                }
                if (swapIdx != null) {
                    val tmp = trimmed[i]; trimmed[i] = trimmed[swapIdx]; trimmed[swapIdx] = tmp
                } else {
                    val fallback = (scenario.taskTypes + TaskType.RIDDLE + TaskType.FIND + TaskType.SILENCE)
                        .firstOrNull { it != trimmed[i - 1] && isSafeForPoint(it, pt) } ?: TaskType.RIDDLE
                    trimmed[i] = fallback
                }
            }
        }
        return trimmed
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
        total >= 10 -> {
            val ratio = index.toFloat() / total.toFloat()
            when {
                ratio < 0.20f -> DramaAct.INTRO
                ratio < 0.68f -> DramaAct.RISING
                ratio < 0.85f -> DramaAct.FALSE_FINALE
                else -> DramaAct.CLIMAX
            }
        }
        index == 0 -> DramaAct.INTRO
        index == total - 1 -> DramaAct.CLIMAX
        index == total - 2 && total >= 4 -> DramaAct.FALSE_FINALE
        else -> DramaAct.RISING
    }

    private fun pickTypeForStepCompact(
        index: Int,
        total: Int,
        act: DramaAct,
        allowed: List<TaskType>,
        previous: TaskType?,
        previousChannel: InteractionChannel?,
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
        val diffChannel = candidates.filter { channelOf(it) != previousChannel }.ifEmpty { candidates }
        val preferred = when (act) {
            DramaAct.INTRO -> listOf(TaskType.RIDDLE, TaskType.FIND)
            DramaAct.RISING -> listOf(TaskType.PERSONAL, TaskType.SILENCE, TaskType.COUNT, TaskType.SEQUENCE, TaskType.RITUAL, TaskType.BRING, TaskType.RIDDLE)
            DramaAct.FALSE_FINALE -> listOf(TaskType.CHOICE, TaskType.SILENCE)
            DramaAct.CLIMAX -> listOf(TaskType.RIDDLE, TaskType.PERSONAL, TaskType.CHOICE, TaskType.SEQUENCE)
            DramaAct.FINALE -> listOf(TaskType.CHOICE)
        }
        val match = preferred.filter { it in diffChannel && it != previous }
        return if (match.isNotEmpty()) match.random(random) else diffChannel.random(random)
    }

    private fun chooseTargetPlayer(type: TaskType, players: List<Player>, stepIndex: Int): Player? {
        if (type in listOf(
                TaskType.SILENCE, TaskType.CHOICE, TaskType.PIN_CRACK,
                TaskType.INCOMING_CALL, TaskType.CHAT_DETECTIVE,
                TaskType.AUDIO_PUZZLE, TaskType.SENSOR_TRIAL, TaskType.PHOTO_PROOF,
                TaskType.PHOTO_SWAP, TaskType.QR_HUNT, TaskType.KNOCK_RHYTHM,
                TaskType.FLASH_CODE, TaskType.COMPASS, TaskType.FAKE_MESSAGE
            )
        ) return null
        if (type == TaskType.PERSONAL || type == TaskType.EARPIECE_SECRET || type == TaskType.BLITZ_INTERROGATION ||
            type == TaskType.MIRROR || type == TaskType.REVERSE_VOICE) {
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
        stepIndex: Int,
        targetPlayer: Player?,
        otherPlayer: Player,
        settings: PartySettings,
        usedTemplateKeys: MutableSet<String>,
        excludeContentIds: Set<String>,
        useDeductionRiddle: Boolean,
        isRevisit: Boolean,
        usedObjectRiddles: MutableSet<String>
    ): QuestTask {
        // --- 7 НОВЫХ ИНТЕРАКТИВНЫХ ТИПОВ v2.0.0 ---
        when (type) {
            TaskType.PIN_CRACK -> {
                val (cid, pin) = PhoneInteractionBank.generatePinCrack(random, if (act == DramaAct.INTRO) 0 else 2, excludeContentIds)
                return QuestTask(
                    point = point,
                    type = type,
                    targetPlayerId = null,
                    expectedAnswers = listOf(pin.code),
                    nearAnswers = emptyList(),
                    act = act,
                    title = if (act == DramaAct.INTRO) "Взлом найденного телефона" else "Аварийный код перехвата",
                    prompt = if (act == DramaAct.INTRO) {
                        "Чтобы открыть журнал владельца, подберите 4-значный PIN-код по четырём подсказкам на экране."
                    } else {
                        "Телефон снова заблокирован перехватом! Разгадайте новый 4-значный код."
                    },
                    whisperHint = "Все четыре цифры выводятся из строк на экране.",
                    correctLine = pin.unlockedLine,
                    nearLine = "Одна или две цифры рядом… Попробуйте ещё раз.",
                    wrongLine = "Неверный код. Экран вздрогнул.",
                    phoneArtifactLabel = if (act == DramaAct.INTRO) "ЭКРАН БЛОКИРОВКИ · PIN" else "ПЕРЕХВАТ · PIN",
                    contentId = cid,
                    pinData = pin
                )
            }
            TaskType.INCOMING_CALL -> {
                val call = PhoneInteractionBank.pickCall(random, excludeContentIds)
                return QuestTask(
                    point = point,
                    type = type,
                    targetPlayerId = null,
                    expectedAnswers = call.acceptExpected,
                    nearAnswers = call.acceptNear,
                    act = act,
                    title = "Вызов: ${call.callerName}",
                    prompt = "На найденном телефоне звонит «${call.callerName}». Принять вызов или сбросить?",
                    whisperHint = call.acceptQuestion,
                    correctLine = call.acceptCorrectLine,
                    nearLine = "Почти… Повтори слово из трубки точнее.",
                    wrongLine = "Линия шумит. Ответь короче.",
                    phoneArtifactLabel = "ВЫЗОВ · ${call.callerName}",
                    contentId = call.id,
                    callData = call
                )
            }
            TaskType.CHAT_DETECTIVE -> {
                val chat = ChatDetectiveBank.pick(random, excludeContentIds)
                return QuestTask(
                    point = point,
                    type = type,
                    targetPlayerId = null,
                    expectedAnswers = chat.expectedAnswers,
                    nearAnswers = chat.nearAnswers,
                    act = act,
                    title = chat.title,
                    prompt = "Изучите журнал на экране. ${chat.question}",
                    whisperHint = chat.whisperHint,
                    correctLine = chat.correctLine,
                    nearLine = chat.nearLine,
                    wrongLine = chat.wrongLine,
                    phoneArtifactLabel = chat.appHeader,
                    contentId = chat.id,
                    chatLines = chat.lines
                )
            }
            TaskType.AUDIO_PUZZLE -> {
                val entry = AudioPuzzleBank.pick(random, excludeContentIds)
                return QuestTask(
                    point = point,
                    type = type,
                    targetPlayerId = null,
                    expectedAnswers = when (entry.data.kind) {
                        AudioPuzzleKind.MORSE_CODE -> listOf(entry.data.morseGroups.joinToString(""))
                        AudioPuzzleKind.ODD_SOUND -> entry.data.expectedSoundKeys.map { AudioPuzzleBank.readableLabel(it) }
                        AudioPuzzleKind.ORDER -> entry.data.expectedSoundKeys.map { AudioPuzzleBank.readableLabel(it) }
                    },
                    nearAnswers = emptyList(),
                    act = act,
                    title = entry.data.recordingTitle,
                    prompt = entry.prompt,
                    whisperHint = entry.whisperHint,
                    correctLine = entry.correctLine,
                    nearLine = entry.nearLine,
                    wrongLine = entry.wrongLine,
                    phoneArtifactLabel = "ДИКТОФОН · УЛИКА",
                    contentId = entry.data.id,
                    audioPuzzle = entry.data
                )
            }
            TaskType.EARPIECE_SECRET -> {
                val ear = PhoneInteractionBank.pickEarpieceSecret(random, excludeContentIds)
                val pName = targetPlayer?.name ?: otherPlayer.name
                return QuestTask(
                    point = point,
                    type = type,
                    targetPlayerId = targetPlayer?.id,
                    expectedAnswers = ear.expectedAnswers,
                    nearAnswers = ear.nearAnswers,
                    act = act,
                    title = "Шёпот для $pName",
                    prompt = "$pName, подойди и приложи телефон к уху. Остальные — отойдите на три шага и не подслушивайте.",
                    whisperHint = "Поднеси телефон к уху или нажми кнопку на экране.",
                    correctLine = ear.correctLine,
                    nearLine = "Близко… Скажи тайное слово точнее.",
                    wrongLine = ear.wrongLine,
                    phoneArtifactLabel = "ЛИЧНЫЙ ШЁПОТ · $pName",
                    contentId = ear.id,
                    earpieceData = ear
                )
            }
            TaskType.SENSOR_TRIAL -> {
                val (sid, sensor) = PhoneInteractionBank.pickSensorTrial(random, excludeContentIds)
                return QuestTask(
                    point = point,
                    type = type,
                    targetPlayerId = null,
                    expectedAnswers = emptyList(),
                    nearAnswers = emptyList(),
                    act = act,
                    title = sensor.kind.titleRu,
                    prompt = sensor.instruction,
                    whisperHint = "Следуйте инструкции на экране.",
                    correctLine = sensor.successLine,
                    wrongLine = sensor.failLine,
                    phoneArtifactLabel = "ДАТЧИК · ${sensor.kind.titleRu.uppercase()}",
                    contentId = sid,
                    sensorData = sensor
                )
            }
            TaskType.BLITZ_INTERROGATION -> {
                val (bid, questions) = PhoneInteractionBank.pickBlitz(random, excludeContentIds)
                val pName = targetPlayer?.name ?: otherPlayer.name
                return QuestTask(
                    point = point,
                    type = type,
                    targetPlayerId = targetPlayer?.id,
                    expectedAnswers = emptyList(),
                    nearAnswers = emptyList(),
                    act = act,
                    title = "Блиц-допрос: $pName",
                    prompt = "$pName, три быстрых вопроса подряд. Отвечай мгновенно — я замеряю каждую паузу.",
                    whisperHint = "Говори сразу, без пауз дольше 4 секунд.",
                    phoneArtifactLabel = "ДЕТЕКТОР ПАУЗ · $pName",
                    contentId = bid,
                    blitzQuestions = questions
                )
            }
            TaskType.PHOTO_PROOF, TaskType.PHOTO_SWAP, TaskType.MIRROR, TaskType.QR_HUNT,
            TaskType.KNOCK_RHYTHM, TaskType.FLASH_CODE, TaskType.COMPASS,
            TaskType.REVERSE_VOICE, TaskType.FAKE_MESSAGE,
            TaskType.DIAL_CODE, TaskType.PHANTOM_GALLERY -> {
                val data = MechanicsBank.buildData(type, point, random)
                val pName = targetPlayer?.name ?: otherPlayer.name
                return QuestTask(
                    point = point,
                    type = type,
                    targetPlayerId = targetPlayer?.id,
                    expectedAnswers = when (type) {
                        TaskType.QR_HUNT, TaskType.FLASH_CODE, TaskType.DIAL_CODE,
                        TaskType.PHANTOM_GALLERY -> listOf(data.code)
                        TaskType.PHOTO_SWAP -> data.swapExpected
                        TaskType.REVERSE_VOICE -> listOf(data.reversePhrase)
                        TaskType.COMPASS -> listOf("здесь", "тут", "на месте", "пришли")
                        else -> emptyList()
                    },
                    nearAnswers = emptyList(),
                    act = act,
                    title = type.titleRu + ": " + point.room,
                    prompt = MechanicsBank.promptFor(type, point, data, pName),
                    whisperHint = when (type) {
                        TaskType.QR_HUNT -> "Код можно назвать вслух, если камера не видит карточку."
                        TaskType.FLASH_CODE -> "Считайте вспышки группами: цифра, пауза, цифра."
                                                TaskType.COMPASS -> "Стрелка иногда врёт. Проверяйте её здравым смыслом."
                        TaskType.DIAL_CODE -> "Цифры связаны с комнатой «${point.room}»: считайте, смотрите, слушайте."
                        TaskType.PHANTOM_GALLERY -> "Листайте галерею до конца. Последнее фото — не ваше." 
                        TaskType.PHOTO_SWAP -> "Сравнивайте снимок с комнатой деталь за деталью."
                        else -> "Следуйте инструкции на экране."
                    },
                    correctLine = "Хорошо. Квартира это заметила — и запомнила вас ещё лучше.",
                    nearLine = "Близко… Посмотрите ещё раз, внимательнее.",
                    wrongLine = "Нет. Это было не то. Я запомню.",
                    phoneArtifactLabel = "МЕХАНИКА · " + type.titleRu.uppercase(),
                    contentId = "mech_${type.name.lowercase()}_${point.id}_$stepIndex",
                    timeLimitSec = MechanicsBank.timeLimitFor(type),
                    mechanic = data
                )
            }
            else -> Unit
        }

        // --- КЛАССИЧЕСКИЕ 9 ТИПОВ (с улучшением Anti-Repeat и эволюцией комнат) ---
        val (autoExpected, autoNear) = AnswerMatcher.expandObjectAnswers(point.place, point.room)
        val templates = scenario.script.taskTemplates[type].orEmpty()
        val unused = templates.filter { "${type.name}:${it.title}" !in usedTemplateKeys }
        val template = (unused.ifEmpty { templates }).randomOrNull(random)
        if (template != null) usedTemplateKeys += "${type.name}:${template.title}"

        if (useDeductionRiddle) {
            val deduction = DeductionRiddleBank.pick(random, excludeContentIds)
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
                phoneArtifactLabel = deduction.phoneArtifactLabel,
                contentId = "ded_${deduction.id}",
                requireWhisper = stepIndex % 5 == 4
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
        val riddle = if (useRiddleBank) {
            val allVars = ObjectRiddleBank.allRiddlesFor(point)
            val fresh = allVars.filter { it.title !in usedObjectRiddles }.ifEmpty { allVars }
            val chosen = fresh.random(random)
            usedObjectRiddles += chosen.title
            chosen
        } else null

        val revisitPrefix = if (isRevisit && useRiddleBank) {
            "Вы уже проверяли «${point.room}» раньше — вернитесь туда, там изменилась одна деталь. "
        } else ""
        val needWhisper = type == TaskType.FIND && act == DramaAct.RISING && random.nextBoolean()
        val whisperCue = if (needWhisper) " Отвечай строго шёпотом!" else ""

        val promptText = when {
            type == TaskType.PERSONAL && riddle != null ->
                "$revisitPrefix$playerName, теперь отвечаешь только ты. ${otherPlayer.name} — молчи. ${riddle.prompt}"
            type == TaskType.RIDDLE && riddle != null -> "$revisitPrefix${riddle.prompt}$whisperCue"
            type == TaskType.FIND && riddle != null -> {
                val prefix = if (targetPlayer != null) "$playerName, твоя очередь. " else ""
                "$revisitPrefix$prefix${riddle.prompt}$whisperCue"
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
            ritualKeywords = ritualWords,
            contentId = if (riddle != null) "obj_${point.id}_${riddle.title.hashCode()}" else "",
            requireWhisper = needWhisper
        )
    }
}
