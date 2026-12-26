package com.questhorror.model

/**
 * Основные модели игры.
 * Голосовой профиль отвечает за «кто говорит», роль — за «как рассказчик к нему относится».
 */

/** Роль игрока в истории. Перетасовывается каждую игру. */
enum class Role {
    TRUSTED,    // доверенный: рассказчик даёт подсказки
    SUSPECT,    // подозреваемый: его постоянно проверяют
    CHOSEN,     // избранный
    MARKED,     // помеченный: пугают именно его
    WITNESS,    // свидетель
    RETURNED,   // тот, кто уже был здесь
    LIAR,       // лжец
    KEEPER,     // хранитель
    VICTIM,     // жертва
    HEIR        // наследник
}

/** Игрок: имя, голосовой профиль (embedding, только локально) и роль в текущей партии. */
data class Player(
    val id: String,
    val name: String,
    /** Вектор голосового профиля. Не отправлять в облако. */
    val voiceEmbedding: FloatArray? = null,
    var role: Role? = null,
    var mistakes: Int = 0,
    var trust: Int = 0
)

/** Точка квартиры, отмеченная ведущим. Приложение не выходит за эти точки. */
data class QuestPoint(
    val id: String,
    val room: String,
    val place: String,          // предмет или место, например «зеркало в ванной»
    val canTouch: Boolean,
    val canBring: Boolean,
    val safeInDark: Boolean
)

/** Тип задания на точке. */
enum class TaskType {
    RIDDLE,     // загадка-описание
    FIND,       // найти и назвать
    BRING,      // принести к телефону
    COUNT,      // сосчитать
    SEQUENCE,   // запомнить последовательность
    CHOICE,     // выбор вслух
    RITUAL,     // безопасное действие: постучать, закрыть дверь
    PERSONAL,   // личное задание по роли
    SILENCE     // никто не говорит N секунд
}

/** Базовый сценарий-каркас. Хранится данными в assets/scenarios.json. */
data class Scenario(
    val id: String,
    val family: String,
    val title: String,
    val secret: String,
    val roles: List<Role>,
    val taskTypes: List<TaskType>,
    val soundPalette: List<String>,
    val narratorAttitude: String,
    val finals: List<String>
)

/** Одно задание сгенерированного квеста. */
data class QuestTask(
    val point: QuestPoint,
    val type: TaskType,
    val targetPlayerId: String?,        // null = задание для всех
    val expectedAnswers: List<String>,  // ответ + синонимы
    val nearAnswers: List<String>       // близкие ответы: уточнить шёпотом, не скримерить
)

/** Состояние партии. Seed нужен для воспроизводимости генерации и отладки. */
data class GameState(
    val seed: Long,
    val scenario: Scenario,
    val players: List<Player>,
    val tasks: List<QuestTask>,
    var chapter: Int = 0,
    var fearLevel: Int = 0,
    val choices: MutableList<String> = mutableListOf()
)
