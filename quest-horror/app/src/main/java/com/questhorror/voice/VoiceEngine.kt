package com.questhorror.voice

import com.questhorror.model.Player

/**
 * Голосовой движок: распознавание речи + определение говорящего.
 *
 * Игрок отвечает короткой фразой: «Я, Данил, нашёл зеркало».
 * В фразе есть ответ, голосовой отпечаток и имя как страховка.
 * По одному кодовому слову голос опознать ненадёжно.
 */
interface VoiceEngine {

    /** Записать контрольные фразы и построить голосовой профиль игрока локально. */
    suspend fun enroll(playerName: String): FloatArray

    /** Слушать ответ у телефона. Возвращает распознанный текст и аудио для speaker ID. */
    suspend fun listenAnswer(): HeardAnswer

    /**
     * Определить, кто говорит, по голосовому профилю.
     * Низкая уверенность -> рассказчик переспрашивает по имени, а не гадает.
     * Чужой голос -> событие «лишний человек в квартире».
     */
    fun identify(audio: FloatArray, players: List<Player>): Identification
}

data class HeardAnswer(val text: String, val audio: FloatArray)

data class Identification(
    val player: Player?,       // null = чужой или неопределённый голос
    val confidence: Float      // 0..1
) {
    val isConfident: Boolean get() = player != null && confidence >= 0.7f
    val isStranger: Boolean get() = player == null && confidence >= 0.7f
}
