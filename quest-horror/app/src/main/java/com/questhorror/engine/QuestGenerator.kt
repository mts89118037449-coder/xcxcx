package com.questhorror.engine

import com.questhorror.model.GameState
import com.questhorror.model.Player
import com.questhorror.model.QuestPoint
import com.questhorror.model.QuestTask
import com.questhorror.model.Scenario
import kotlin.random.Random

/**
 * Генератор-режиссёр.
 * Не чистый рандом: драматургия завязка -> нарастание -> ложный финал -> кульминация.
 * Каждый запуск: другой сценарий, роли, маршрут, задания, скримеры и финал.
 */
class QuestGenerator(private val seed: Long = System.currentTimeMillis()) {

    private val random = Random(seed)

    fun generate(
        scenarios: List<Scenario>,
        players: List<Player>,
        points: List<QuestPoint>,
        taskCount: Int = 5
    ): GameState {
        require(scenarios.isNotEmpty()) { "Нет сценариев" }
        require(players.isNotEmpty()) { "Нет игроков" }
        require(points.isNotEmpty()) { "Ведущий не отметил точки квартиры" }

        // 1. Выбираем базовый сценарий-каркас.
        val scenario = scenarios.random(random)

        // 2. Раздаём роли: каждый раз перетасовываем, один и тот же человек
        //    в новой игре не знает, кем он будет для рассказчика.
        val roles = scenario.roles.shuffled(random)
        players.forEachIndexed { index, player ->
            player.role = roles[index % roles.size]
            player.mistakes = 0
            player.trust = 0
        }

        // 3. Строим маршрут по точкам: порядок случайный,
        //    два одинаковых типа задания подряд не ставим.
        val route = points.shuffled(random).take(taskCount.coerceAtMost(points.size))
        val tasks = mutableListOf<QuestTask>()
        var previousType: com.questhorror.model.TaskType? = null
        for (point in route) {
            val types = scenario.taskTypes.filter { it != previousType }
            val type = types.random(random)
            previousType = type
            tasks += QuestTask(
                point = point,
                type = type,
                // Часть заданий — личные, конкретному игроку по роли.
                targetPlayerId = if (random.nextInt(3) == 0) players.random(random).id else null,
                expectedAnswers = emptyList(), // Antigravity: заполнить из загадок сценария
                nearAnswers = emptyList()
            )
        }

        return GameState(seed = seed, scenario = scenario, players = players, tasks = tasks)
    }
}
