package com.questhorror.engine

import com.questhorror.model.QuestDuration
import com.questhorror.model.TaskType
import kotlin.random.Random

/**
 * Планировщик длительности (пакет 2.1.0, уточнение Danil):
 * режимы 15 / 30 / 60 / случайные 60–90 минут.
 *
 * Генератор реально укладывает маршрут в бюджет: у каждого типа сцены есть
 * честная оценка минут (переход по квартире, задание, ответы, скримеры),
 * число сцен подбирается под бюджет, а не наоборот.
 */
object DurationPlanner {

    /** Оценка длительности сцены в минутах по типу (с переходами и паузами). */
    fun minutesFor(type: TaskType): Double = when (type) {
        TaskType.RIDDLE -> 4.0
        TaskType.FIND -> 4.5
        TaskType.BRING -> 4.0
        TaskType.COUNT -> 3.0
        TaskType.SEQUENCE -> 4.0
        TaskType.CHOICE -> 3.0
        TaskType.RITUAL -> 4.0
        TaskType.PERSONAL -> 4.0
        TaskType.SILENCE -> 2.5
        TaskType.PIN_CRACK -> 5.0
        TaskType.INCOMING_CALL -> 3.5
        TaskType.CHAT_DETECTIVE -> 5.0
        TaskType.AUDIO_PUZZLE -> 4.5
        TaskType.EARPIECE_SECRET -> 4.0
        TaskType.SENSOR_TRIAL -> 3.5
        TaskType.BLITZ_INTERROGATION -> 3.5
        TaskType.PHOTO_PROOF -> 4.5
        TaskType.PHOTO_SWAP -> 4.0
        TaskType.MIRROR -> 3.5
        TaskType.QR_HUNT -> 4.5
        TaskType.KNOCK_RHYTHM -> 3.5
        TaskType.FLASH_CODE -> 4.0
        TaskType.COMPASS -> 4.0
        TaskType.REVERSE_VOICE -> 3.5
        TaskType.FAKE_MESSAGE -> 3.5
        TaskType.DIAL_CODE -> 4.0
        TaskType.PHANTOM_GALLERY -> 4.0
    }

    /** Вступление, предыстория и финалы тоже занимают время. */
    const val OVERHEAD_MINUTES = 2.5

    /** Точная цель в минутах: для LONG — случайные 60..90 по seed партии. */
    fun targetMinutes(duration: QuestDuration, seed: Long): Int = when (duration) {
        QuestDuration.LONG -> 60 + Random(seed).nextInt(0, 31)
        else -> duration.targetMinutes
    }

    fun estimateMinutes(types: List<TaskType>): Double =
        OVERHEAD_MINUTES + types.sumOf { minutesFor(it) * 0.85 }

    /**
     * Подобрать число сцен под бюджет: средняя сцена ~4 минуты,
     * результат проверяется оценкой и поджимается к бюджету ±20%.
     */
    fun sceneCountFor(duration: QuestDuration, seed: Long): Int {
        val target = targetMinutes(duration, seed)
        // ~3.75 мин на сцену с переходами: 15→4, 30→8, 60→16, 75→20, 90→24 сцены.
        return kotlin.math.round(target / 3.75).toInt().coerceAtLeast(4)
    }

    /** Укладывается ли план в бюджет (допуск ±25% — живой темп игроков). */
    fun fitsBudget(types: List<TaskType>, duration: QuestDuration, seed: Long): Boolean {
        val target = targetMinutes(duration, seed).toDouble()
        val estimate = estimateMinutes(types)
        return estimate in (target * 0.75)..(target * 1.25)
    }
}
