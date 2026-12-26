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

/** Тип задания на точке маршрута. */
enum class TaskType(val titleRu: String) {
    RIDDLE("Загадка"),
    FIND("Найти предмет"),
    BRING("Принести к телефону"),
    COUNT("Сосчитать"),
    SEQUENCE("Последовательность"),
    CHOICE("Выбор вслух"),
    RITUAL("Ритуал"),
    PERSONAL("Личное задание"),
    SILENCE("Тишина")
}

/** Длительность партии (число глав-заданий). */
enum class QuestDuration(val taskCount: Int, val titleRu: String, val subtitle: String) {
    SHORT(3, "Короткая", "3 главы · ~10 минут"),
    NORMAL(5, "Обычная", "5 глав · ~18 минут"),
    LONG(7, "Длинная", "7 глав · ~28 минут")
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
    val customSeed: Long? = null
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
    val phoneArtifactLabel: String = ""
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
    val history: MutableList<String> = mutableListOf()
)
