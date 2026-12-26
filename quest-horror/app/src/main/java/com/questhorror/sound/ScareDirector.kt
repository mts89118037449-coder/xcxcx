package com.questhorror.sound

import kotlin.random.Random

/**
 * Режиссёр скримеров.
 * Скримеры не только за ошибку, но и сами по времени, с неровными интервалами.
 * В каждом скримере обязательно мерзопакостная игра на пианино.
 * Звуки бытовые: лопнувшая струна, что-то резко упало, стук, скрип.
 */
class ScareDirector(private val random: Random = Random.Default) {

    enum class Kind { RANDOM_TIME, MISTAKE, SILENCE, WRONG_PLAYER, BEFORE_FINAL, STRANGER_VOICE }

    data class Scare(val kind: Kind, val sounds: List<String>, val intensity: Int)

    private val householdSounds = listOf(
        "string_snap", "object_fall", "wall_knock", "floor_creak",
        "water_drip", "fridge_hum_stop", "steps_behind_door", "door_handle"
    )

    /** Собрать скример: бытовой звук + обязательное кривое пианино. */
    fun makeScare(kind: Kind, fearLevel: Int): Scare {
        val sounds = mutableListOf(householdSounds.random(random), "piano_dissonant")
        if (fearLevel >= 5) sounds += "piano_wrong_arpeggio"
        return Scare(kind, sounds, intensity = (fearLevel + 1).coerceAtMost(10))
    }

    /** Следующий случайный скример по времени: интервал неровный, 45–180 секунд. */
    fun nextRandomScareDelayMs(): Long = random.nextLong(45_000, 180_000)
}
