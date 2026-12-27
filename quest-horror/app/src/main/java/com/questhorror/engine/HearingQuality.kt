package com.questhorror.engine

/**
 * Честная оценка слышимости (пакет 2.1.0, режим «телефон-база»).
 *
 * Телефон лежит в одном месте, игроки могут уйти в другую комнату.
 * Приложение не притворяется, что услышало: по пиковому RMS и распознанному
 * тексту классифицирует сигнал и выбирает действие — продолжить, позвать
 * ближе, предложить ввод тапом. Игра при этом не встаёт.
 */
object HearingQuality {

    enum class Level { GOOD, WEAK, INAUDIBLE, NO_MIC }

    enum class Action { CONTINUE, CALL_CLOSER, OFFER_TAP_INPUT, PAUSE_AND_EXPLAIN }

    data class Assessment(val level: Level, val action: Action, val labelRu: String)

    /**
     * @param peakRms пиковая громкость фрагмента 0..1 (0 = микрофон молчит/нет звука)
     * @param recognizedText что реально распозналось (пусто = не расслышали)
     * @param weakStreak сколько слабых попыток подряд уже было
     */
    fun assess(peakRms: Float, recognizedText: String, weakStreak: Int = 0): Assessment {
        val hasText = recognizedText.isNotBlank()
        return when {
            peakRms <= 0.001f && !hasText -> Assessment(
                Level.NO_MIC,
                if (weakStreak >= 1) Action.PAUSE_AND_EXPLAIN else Action.CALL_CLOSER,
                "Микрофон не передаёт звук"
            )
            hasText && peakRms >= 0.08f -> Assessment(Level.GOOD, Action.CONTINUE, "Слышу хорошо")
            hasText -> Assessment(Level.WEAK, Action.CONTINUE, "Слышу тихо, но разобрала")
            peakRms >= 0.05f -> Assessment(
                Level.WEAK,
                if (weakStreak >= 2) Action.OFFER_TAP_INPUT else Action.CALL_CLOSER,
                "Голос есть, слов не разобрать — подойдите ближе"
            )
            else -> Assessment(
                Level.INAUDIBLE,
                if (weakStreak >= 2) Action.OFFER_TAP_INPUT else Action.CALL_CLOSER,
                "Почти не слышу — подойдите к телефону"
            )
        }
    }

    /** Реплики зова игроков к телефону-базе (громко, с вибрацией и вспышкой). */
    val callLines = listOf(
        "Подойдите ко мне. Я не слышу вас из другой комнаты… А вы должны слышать меня.",
        "Вернитесь к телефону. Дальше — только рядом со мной.",
        "Я зову вас. Подойдите ближе, пока я не позвала кого-то другого."
    )

    fun callLine(streak: Int): String = callLines[streak.coerceIn(0, callLines.lastIndex)]
}
