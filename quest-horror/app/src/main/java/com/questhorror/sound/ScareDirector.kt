package com.questhorror.sound

import com.questhorror.model.PartySettings
import com.questhorror.model.ScareLevel
import kotlin.random.Random

/** Режиссёр скримеров v1.0.0: 5 клипов реального рояля + 11 реальных CC0 бытовых звуков. */
class ScareDirector(
    private val random: Random = Random.Default,
    private var settings: PartySettings = PartySettings()
) {

    enum class Kind { RANDOM_TIME, MISTAKE, SILENCE, WRONG_PLAYER, BEFORE_FINAL, STRANGER_VOICE }

    data class Scare(val kind: Kind, val sounds: List<String>, val intensity: Int)

    private val householdSounds = listOf(
        "string_snap", "object_fall", "wall_knock", "floor_creak", "creak_2",
        "water_drip", "fridge_hum_stop", "steps_behind_door", "step_wood_2",
        "door_handle", "door_close", "glass_touch", "clock_tick"
    )

    private val pianoSounds = listOf(
        "piano_dissonant", "piano_wrong_arpeggio", "piano_lone_false_note",
        "piano_low_toll", "piano_cluster_stinger"
    )

    fun updateSettings(newSettings: PartySettings) {
        settings = newSettings
    }

    fun makeScare(kind: Kind, fearLevel: Int, palette: List<String> = emptyList()): Scare {
        val preferredHousehold = palette.filter { it in householdSounds }.ifEmpty { householdSounds }
        val chosenHousehold = preferredHousehold.random(random)
        val piano = when (kind) {
            Kind.RANDOM_TIME -> if (fearLevel >= 4) pianoSounds.random(random) else listOf("piano_lone_false_note", "piano_low_toll").random(random)
            Kind.BEFORE_FINAL -> "piano_cluster_stinger"
            Kind.STRANGER_VOICE -> "piano_dissonant"
            Kind.WRONG_PLAYER -> "piano_wrong_arpeggio"
            else -> listOf("piano_dissonant", "piano_cluster_stinger").random(random)
        }

        val sounds = mutableListOf(chosenHousehold, piano)
        if ((fearLevel >= 5 || kind == Kind.BEFORE_FINAL) && piano != "piano_wrong_arpeggio") {
            sounds += "piano_wrong_arpeggio"
        }

        val cap = when {
            settings.teenSafeMode || settings.scareLevel == ScareLevel.LIGHT -> 6
            settings.scareLevel == ScareLevel.NORMAL -> 9
            else -> 10
        }
        val baseIntensity = when (kind) {
            Kind.BEFORE_FINAL -> fearLevel + 4
            Kind.STRANGER_VOICE, Kind.WRONG_PLAYER -> fearLevel + 3
            Kind.MISTAKE, Kind.SILENCE -> fearLevel + 2
            Kind.RANDOM_TIME -> fearLevel + 1
        }
        return Scare(kind, sounds, intensity = baseIntensity.coerceIn(1, cap))
    }

    fun nextRandomScareDelayMs(): Long = when {
        settings.teenSafeMode || settings.scareLevel == ScareLevel.LIGHT -> random.nextLong(90_000, 210_000)
        settings.scareLevel == ScareLevel.NORMAL -> random.nextLong(55_000, 160_000)
        else -> random.nextLong(35_000, 115_000)
    }
}
