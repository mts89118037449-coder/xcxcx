package com.questhorror.engine

import com.questhorror.model.GameState
import com.questhorror.model.Player
import com.questhorror.model.PlayerFinale
import com.questhorror.model.Role

/**
 * Расчёт индивидуальных финалов по каждому игроку.
 * Учитывает роль, ошибки, нарушения («ответил не тот»), доверие Muse и чужие голоса.
 */
object FinaleCalculator {

    fun computeFinales(state: GameState): List<PlayerFinale> {
        val finalsPool = state.scenario.finals.ifEmpty { listOf("expelled", "accepted", "replaced") }
        val usedFinals = mutableSetOf<String>()

        return state.players.map { player ->
            val role = player.role ?: Role.WITNESS
            val otherName = state.players.firstOrNull { it.id != player.id }?.name ?: "тень"
            val chosenId = pickFinalId(player, role, state, finalsPool, usedFinals)
            usedFinals += chosenId

            val template = state.scenario.script.finalTexts[chosenId]
            val title = template?.title ?: defaultTitle(chosenId)
            val rawText = template?.text ?: defaultText(chosenId)
            val text = rawText
                .replace("{name}", player.name)
                .replace("{role}", role.titleRu)
                .replace("{mistakes}", player.mistakes.toString())
                .replace("{violations}", player.violations.toString())
                .replace("{otherName}", otherName)

            PlayerFinale(
                playerId = player.id,
                playerName = player.name,
                role = role,
                finalId = chosenId,
                finalTitle = title,
                finalText = text,
                mistakes = player.mistakes,
                violations = player.violations,
                trust = player.trust,
                avgResponseSec = player.avgResponseSec
            )
        }
    }

    private fun pickFinalId(
        player: Player,
        role: Role,
        state: GameState,
        pool: List<String>,
        usedFinals: Set<String>
    ): String {
        val ranked = when {
            player.violations >= 1 || player.mistakes >= 3 ->
                listOf("replaced", "accepted", "expelled", "escaped")
            role == Role.TRUSTED || (player.trust >= 2 && player.mistakes == 0) ->
                listOf("expelled", "escaped", "accepted", "replaced")
            role == Role.MARKED || state.strangerEvents >= 2 ->
                listOf("replaced", "accepted", "expelled", "escaped")
            role == Role.SUSPECT ->
                listOf("accepted", "replaced", "expelled", "escaped")
            role == Role.WITNESS ->
                listOf("escaped", "expelled", "accepted", "replaced")
            else ->
                listOf("accepted", "expelled", "replaced", "escaped")
        }.filter { it in pool || state.scenario.script.finalTexts.containsKey(it) }

        // Стараемся дать разным игрокам разные финалы, если есть свободные.
        return ranked.firstOrNull { it !in usedFinals }
            ?: ranked.firstOrNull()
            ?: pool.first()
    }

    private fun defaultTitle(finalId: String): String = when (finalId) {
        "expelled" -> "Выгнали лишнего"
        "accepted" -> "Принят квартирой"
        "replaced" -> "Подменён"
        "escaped" -> "Вырвался до рассвета"
        else -> "Финал"
    }

    private fun defaultText(finalId: String): String = when (finalId) {
        "expelled" -> "{name}, ты удержал свой голос. Квартира нехотя отпускает тебя — но дверь за тобой закроется последней."
        "accepted" -> "{name}, твоя роль «{role}» оказалась правдой. Квартира запомнила твои шаги и теперь ждёт возвращения."
        "replaced" -> "{name}, ошибок было {mistakes}. Пока ты отвечал за других, кто-то выучил твой голос лучше тебя самого."
        "escaped" -> "{name}, ты заметил то, чего не видели остальные. Уходи, пока имя в телефоне ещё твоё."
        else -> "{name}, ночь закончилась. Но игра запомнила тебя."
    }
}
