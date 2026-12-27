package com.questhorror.model

/**
 * Основные модели игры Quest Horror.
 * Голосовой профиль отвечает за «кто говорит», роль — за «как рассказчик к нему относится».
 */

/** Роль игрока в истории. Перетасовывается каждую партию. */
enum class Role(val titleRu: String, val shortNote: String) {
    TRUSTED("Доверенный", "Muse говорит с ним мягче и иногда шепчет подсказки."),
    SUSPECT("Подозреваемый", "Его слова и паузы проверяют чаще остальных."),
    CHOSEN("Избранный", "Именно от его выбора зависит перелом истории."),
    MARKED("Помеченный", "Скримеры и взгляды квартиры тянутся к нему."),
    WITNESS("Свидетель", "Он замечает лишние детали, которых не видят другие."),
    RETURNED("Тот, кто уже был здесь", "Квартира словно помнит его с прошлой ночи."),
    LIAR("Лжец", "Muse не верит ему на слово, даже если он прав."),
    KEEPER("Хранитель", "Ему доверяют хранить тишину и предметы."),
    VICTIM("Жертва", "Первым попадает под удар, но может вырваться."),
    HEIR("Наследник", "Дом ждёт, что именно он останется здесь.")
}

/** Игрок: имя, локальный голосовой профиль и роль в текущей партии. */
data class Player(
    val id: String,
    val name: String,
    /** Вектор голосового профиля (speaker embedding). Хранится только на телефоне. */
    val voiceEmbedding: FloatArray? = null,
    /** Разброс между контрольными фразами при записи профиля. */
    var voiceSpread: Float = 0.14f,
    var role: Role? = null,
    var mistakes: Int = 0,
    var trust: Int = 0,
    /** Сколько раз ответил вместо другого игрока. */
    var violations: Int = 0,
    var totalResponseMs: Long = 0L,
    var answeredCount: Int = 0
) {
    /** Готов ли локальный голосовой профиль. */
    val hasVoiceProfile: Boolean
        get() = voiceEmbedding != null && voiceEmbedding.isNotEmpty()

    /** Среднее время ответа в секундах. */
    val avgResponseSec: Int
        get() = if (answeredCount <= 0) 0 else (totalResponseMs / answeredCount / 1000L).toInt()
}

/** Безопасная точка квартиры, отмеченная ведущим. Игра не выходит за эти точки. */
data class QuestPoint(
    val id: String,
    val room: String,
    val place: String,
    val canTouch: Boolean,
    val canBring: Boolean,
    val safeInDark: Boolean
)

/** Тип задания на точке маршрута (16 типов в v2.0.0). */
enum class TaskType(val titleRu: String) {
    RIDDLE("Загадка"),
    FIND("Найти предмет"),
    BRING("Принести к телефону"),
    COUNT("Сосчитать"),
    SEQUENCE("Последовательность"),
    CHOICE("Выбор вслух"),
    RITUAL("Ритуал"),
    PERSONAL("Личное задание"),
    SILENCE("Тишина"),
    PIN_CRACK("Взлом PIN-кода"),
    INCOMING_CALL("Входящий звонок"),
    CHAT_DETECTIVE("Переписка с ложью"),
    AUDIO_PUZZLE("Диктофон-улика"),
    EARPIECE_SECRET("Шёпот на ухо"),
    SENSOR_TRIAL("Испытание датчиком"),
    BLITZ_INTERROGATION("Детектор пауз"),
    // Механики пакета 2.1.0 (офлайн, внутри приложения).
    PHOTO_PROOF("Фото-доказательство"),
    PHOTO_SWAP("Фото с подменой"),
    MIRROR("Зеркало"),
    QR_HUNT("Код-карточка"),
    KNOCK_RHYTHM("Стук и ритм"),
    FLASH_CODE("Фонарик-код"),
    COMPASS("Лживый компас"),
    REVERSE_VOICE("Голос наоборот"),
    FAKE_MESSAGE("Чужое сообщение"),
    // Телефон как участник квеста: приложения найденного телефона несут задачи.
    DIAL_CODE("Набрать номер"),
    PHANTOM_GALLERY("Фантомная галерея")
}

/** Данные механик 2.1.0: всё, что нужно сцене, одним объектом (честные локальные проверки). */
data class MechanicData(
    /** Код для QR-карточки / фонарика / стука (цифры или буквы). */
    val code: String = "",
    /** Ритм стуков: паузы между ударами в мс. */
    val knockGapsMs: List<Long> = emptyList(),
    /** Ожидаемая яркость фото: "dark" / "bright" / "any". */
    val photoBrightness: String = "any",
    /** Что подменили на фото (для вопроса «что изменилось»). */
    val swapWhat: String = "",
    val swapExpected: List<String> = emptyList(),
    /** Целевой азимут компаса в градусах и врёт ли стрелка. */
    val compassBearingDeg: Int = 0,
    val compassLies: Boolean = false,
    /** Фраза для «голоса наоборот» и ожидаемый повтор. */
    val reversePhrase: String = "",
    /** Ложное сообщение: отправитель и текст (с реальной фразой игрока). */
    val fakeSender: String = "",
    val fakeText: String = "",
    /** Фантомная галерея: подпись-улика и индекс фото-пугалки. */
    val galleryClue: String = "",
    val galleryScareIndex: Int = 0
)

/** Вид испытания физическим датчиком телефона. */
enum class SensorTrialKind(val titleRu: String) {
    FACE_DOWN("Экраном вниз"),
    DARKNESS_CHECK("Абсолютная темнота"),
    LIGHT_REVEAL("Проявление светом"),
    STILL_TABLE("Неподвижный стол")
}

/** Вид звуковой головоломки на диктофоне найденного телефона. */
enum class AudioPuzzleKind { ORDER, MORSE_CODE, ODD_SOUND }

/** Строка переписки или EXIF-журнала для детективных задач. */
data class ChatClueLine(
    val sender: String,
    val time: String,
    val text: String
)

/** Данные сцены «Входящий звонок» с двумя ветками: принять / сбросить. */
data class IncomingCallData(
    val id: String,
    val callerName: String,
    val callerSub: String,
    val acceptWhisper: String,
    val acceptQuestion: String,
    val acceptExpected: List<String>,
    val acceptNear: List<String>,
    val acceptCorrectLine: String,
    val rejectReaction: String,
    val fearDeltaOnReject: Int = 2
)

/** Данные тайной сцены «Шёпот на ухо» через датчик приближения и разговорный динамик. */
data class EarpieceSecretData(
    val id: String,
    val secretInstruction: String,
    val publicPromptAfter: String,
    val expectedAnswers: List<String>,
    val nearAnswers: List<String>,
    val correctLine: String,
    val wrongLine: String
)

/** Вопрос блиц-допроса с детектором пауз. */
data class BlitzQuestion(
    val prompt: String,
    val fastReaction: String,
    val slowReaction: String
)

/** Данные сцены взлома 4-значного PIN-кода найденного телефона. */
data class PinCrackData(
    val code: String,
    val clueLines: List<String>,
    val unlockedLine: String,
    val failedLine: String
)

/** Данные звуковой головоломки (порядок, азбука стуков, лишний звук). */
data class AudioPuzzleData(
    val id: String,
    val kind: AudioPuzzleKind,
    val recordingTitle: String,
    val soundSequence: List<String>,
    val secondSequence: List<String> = emptyList(),
    val morseGroups: List<Int> = emptyList(),
    val expectedSoundKeys: List<String> = emptyList()
)

/** Данные физического испытания датчиком (свет / приближение / акселерометр). */
data class SensorTrialData(
    val kind: SensorTrialKind,
    val durationSec: Int,
    val instruction: String,
    val revealedText: String = "",
    val successLine: String,
    val failLine: String
)

/** Длительность партии (число сцен): формат полной ночи — 65–110+ минут. */
enum class QuestDuration(val taskCount: Int, val titleRu: String, val subtitle: String, val targetMinutes: Int) {
    SHORT(4, "Короткая", "15 минут", 15),
    HALF_HOUR(8, "Полчаса", "30 минут", 30),
    NORMAL(16, "Полная ночь", "около часа", 60),
    /** Случайная длина от часа до полутора: точная цель выбирается по seed партии (60..90). */
    LONG(20, "Долгая ночь", "случайно: от часа до 90 минут", 75)
}

/** Уровень страшности и частоты скримеров. */
enum class ScareLevel(val titleRu: String) {
    LIGHT("Лёгкий"),
    NORMAL("Обычный"),
    HARD("Хард")
}

/** Настройки партии, которые выбирает ведущий перед стартом. */
data class PartySettings(
    val duration: QuestDuration = QuestDuration.NORMAL,
    val scareLevel: ScareLevel = ScareLevel.NORMAL,
    val teenSafeMode: Boolean = false,
    val volumeLimitPercent: Int = 85,
    val flashEnabled: Boolean = true,
    val vibrationEnabled: Boolean = true,
    val scenarioId: String? = "extra_player",
    val customSeed: Long? = null,
    /** Телефон-база: лежит в одном месте, игроки подходят отвечать; игра не встаёт без голосов. */
    val phoneBaseMode: Boolean = true,
    /** Субтитры реплик видны всегда (синхронно с озвучкой), а не только по тапу. */
    val subtitlesAlways: Boolean = true
)

/** Акты драматургии, по которым режиссёр выстраивает партию. */
enum class DramaAct(val titleRu: String) {
    INTRO("Завязка"),
    RISING("Нарастание"),
    FALSE_FINALE("Ложный финал"),
    CLIMAX("Кульминация"),
    FINALE("Финал")
}

/** Вариант ответа в задании на выбор вслух (CHOICE). */
data class ChoiceOption(
    val id: String,
    val label: String,
    val keywords: List<String>,
    val reactionLine: String,
    val trustDelta: Int = 0,
    val fearDelta: Int = 0
)

/** Шаблон финала сценария. */
data class FinalTemplate(
    val id: String,
    val title: String,
    val text: String
)

/** Шаблон задания внутри сценария с плейсхолдерами {room}, {place}, {player}, {otherPlayer}. */
data class ScenarioTaskTemplate(
    val title: String,
    val prompt: String,
    val whisperHint: String,
    val expectedAnswers: List<String> = emptyList(),
    val nearAnswers: List<String> = emptyList(),
    val correctLine: String = "Хорошо. Ты ответил правильно… Пока я тебе верю.",
    val nearLine: String = "Почти… Назови это точнее, шёпотом.",
    val wrongLine: String = "Нет. Это было не то слово. Я запомню твою ошибку.",
    val silenceDurationSec: Int = 0,
    val choiceOptions: List<ChoiceOption> = emptyList()
)

/** Сюжетный вход «Найденный телефон» на экране блокировки в начале каждой партии. */
data class FoundPhoneHook(
    val lockTime: String = "03:13",
    val batteryPercent: Int = 13,
    val callerOrApp: String = "ПРОПУЩЕННЫЙ ВЫЗОВ",
    val notificationTitle: String = "Неизвестный владелец",
    val messagePreview: String = "Если вы нашли этот телефон в квартире — не выключайте экран. Она уже знает ваши имена.",
    val openingWhisper: String = "Вы зря разблокировали чужой телефон… Он уже запомнил каждого, кто сейчас рядом: {players}."
)

/** Подробный сценарный скрипт (полностью заполнен для всех 60 сценариев). */
data class ScenarioScript(
    val foundPhoneHook: FoundPhoneHook = FoundPhoneHook(),
    val introLines: List<String> = emptyList(),
    val falseFinaleLine: String = "",
    val climaxLine: String = "",
    val roleWhispers: Map<Role, String> = emptyMap(),
    val taskTemplates: Map<TaskType, List<ScenarioTaskTemplate>> = emptyMap(),
    val finalTexts: Map<String, FinalTemplate> = emptyMap()
)

/** Базовый сценарий-каркас. Загружается из assets/scenarios.json. */
data class Scenario(
    val id: String,
    val family: String,
    val title: String,
    val secret: String,
    val roles: List<Role>,
    val taskTypes: List<TaskType>,
    val soundPalette: List<String>,
    val narratorAttitude: String,
    val finals: List<String>,
    val script: ScenarioScript = ScenarioScript()
)

/** Конкретное задание сгенерированной партии. */
data class QuestTask(
    val point: QuestPoint,
    val type: TaskType,
    /** null = задание для всех, иначе личное задание конкретному игроку. */
    val targetPlayerId: String?,
    val expectedAnswers: List<String>,
    val nearAnswers: List<String>,
    val act: DramaAct = DramaAct.RISING,
    val title: String = type.titleRu,
    val prompt: String = "",
    val whisperHint: String = "",
    val correctLine: String = "Хорошо. Идём дальше.",
    val nearLine: String = "Близко… Скажи точнее.",
    val wrongLine: String = "Неверно. Я запомню это.",
    val silenceDurationSec: Int = 0,
    val choiceOptions: List<ChoiceOption> = emptyList(),
    /** Ожидаемое число стуков/предметов для заданий COUNT. */
    val expectedCount: Int = 0,
    /** Ожидаемая последовательность слов для заданий SEQUENCE. */
    val expectedSequence: List<String> = emptyList(),
    /** Ключевые слова подтверждения для безопасных заданий RITUAL. */
    val ritualKeywords: List<String> = emptyList(),
    /** true = дедуктивная/логическая загадка-артефакт с найденного телефона (DeductionRiddleBank). */
    val isDeductionRiddle: Boolean = false,
    /** Короткая метка артефакта телефона (например, «ЗАМЕТКА · 03:04»), отображается приглушённо вверху экрана. */
    val phoneArtifactLabel: String = "",
    /** Уникальный ID контента для журнала Anti-Repeat (used_content.json). */
    val contentId: String = "",
    val pinData: PinCrackData? = null,
    val callData: IncomingCallData? = null,
    val chatLines: List<ChatClueLine> = emptyList(),
    val audioPuzzle: AudioPuzzleData? = null,
    val earpieceData: EarpieceSecretData? = null,
    val sensorData: SensorTrialData? = null,
    val blitzQuestions: List<BlitzQuestion> = emptyList(),
    /** true = Muse требует отвечать шёпотом и реагирует, если RMS слишком высокий. */
    val requireWhisper: Boolean = false,
    /** Ограничение времени сцены в секундах; 0 = без таймера. Таймер всегда виден на экране. */
    val timeLimitSec: Int = 0,
    /** Сюжетный бит сцены: как она вытекает из предыстории и предыдущей сцены. */
    val storyBeat: String = "",
    /** Связующая реплика перед сценой (ссылка на прошлый исход/точку/слой истории). */
    val linkLine: String = "",
    /** Данные механик 2.1.0, если сцена их использует. */
    val mechanic: MechanicData? = null
)

/** Итоговый результат и финал конкретного игрока. */
data class PlayerFinale(
    val playerId: String,
    val playerName: String,
    val role: Role,
    val finalId: String,
    val finalTitle: String,
    val finalText: String,
    val mistakes: Int,
    val violations: Int,
    val trust: Int,
    val avgResponseSec: Int
)

/** Архивная запись завершённой партии для экрана хроники и статистики. */
data class PartyRecord(
    val id: String,
    val timestampMs: Long,
    val seed: Long,
    val scenarioId: String,
    val scenarioTitle: String,
    val durationName: String,
    val scareLevelName: String,
    val strangerEvents: Int,
    val finales: List<PlayerFinale>
)

/** Прогресс по конкретному сценарию из каталога 60 историй. */
data class ScenarioProgress(
    val scenarioId: String,
    val playCount: Int,
    val unlockedFinals: Set<String>
)

/** Состояние текущей партии. Seed позволяет точно воспроизвести генерацию. */
data class GameState(
    val seed: Long,
    val scenario: Scenario,
    val players: List<Player>,
    val tasks: List<QuestTask>,
    var chapter: Int = 0,
    var fearLevel: Int = 0,
    val choices: MutableList<String> = mutableListOf(),
    val settings: PartySettings = PartySettings(),
    var strangerEvents: Int = 0,
    var isCompleted: Boolean = false,
    val finales: MutableList<PlayerFinale> = mutableListOf(),
    val history: MutableList<String> = mutableListOf(),
    val usedContentIds: MutableList<String> = mutableListOf(),
    val collectedPinDigits: MutableList<String> = mutableListOf(),
    val lastNightMemory: String? = null,
    /** Сгенерированная предыстория партии (завязка + слои раскрытия). */
    var backstoryTitle: String = "",
    var backstoryOpening: String = "",
    val backstoryLayers: MutableList<String> = mutableListOf()
)
