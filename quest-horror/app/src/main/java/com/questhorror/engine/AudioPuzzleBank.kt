package com.questhorror.engine

import com.questhorror.model.AudioPuzzleData
import com.questhorror.model.AudioPuzzleKind
import kotlin.random.Random

/**
 * Банк из 24 уникальных звуковых головоломок на реальных студийных ассетах из assets/sounds/.
 * 8 ORDER (порядок звуков) + 8 MORSE_CODE (азбука стуков) + 8 ODD_SOUND (найди лишний звук).
 */
object AudioPuzzleBank {

    data class AudioPuzzleEntry(
        val data: AudioPuzzleData,
        val prompt: String,
        val whisperHint: String,
        val expectedAnswerText: String,
        val correctLine: String,
        val nearLine: String,
        val wrongLine: String
    )

    private val readableName = mapOf(
        "water_drip" to "капля",
        "floor_creak" to "скрип",
        "glass_touch" to "стекло",
        "wall_knock" to "стук",
        "steps_behind_door" to "шаги",
        "door_handle" to "ручка",
        "clock_tick" to "часы",
        "string_snap" to "струна",
        "object_fall" to "падение",
        "door_close" to "хлопок"
    )

    private fun orderPuzzle(id: String, title: String, seq: List<String>): AudioPuzzleEntry {
        val names = seq.joinToString(", ") { readableName[it] ?: it }
        return AudioPuzzleEntry(
            data = AudioPuzzleData(
                id = id,
                kind = AudioPuzzleKind.ORDER,
                recordingTitle = title,
                soundSequence = seq,
                expectedSoundKeys = seq
            ),
            prompt = "На диктофоне короткая запись: три звука этой ночи. Слушайте внимательно и назовите их в точном порядке (например: «капля, скрип, стекло»).",
            whisperHint = "В записи звучали: ${seq.shuffled().joinToString(", ") { readableName[it] ?: it }} — назови в правильном порядке.",
            expectedAnswerText = names,
            correctLine = "Верно! Твой слух ещё тебя не подводит ($names).",
            nearLine = "Почти… Ты узнал звуки, но сбился с порядка или пропустил один.",
            wrongLine = "Неверно. Нажми «Прослушать ещё раз» и сосредоточься."
        )
    }

    private fun morsePuzzle(id: String, title: String, groups: List<Int>): AudioPuzzleEntry {
        val code = groups.joinToString("")
        return AudioPuzzleEntry(
            data = AudioPuzzleData(
                id = id,
                kind = AudioPuzzleKind.MORSE_CODE,
                recordingTitle = title,
                soundSequence = emptyList(),
                morseGroups = groups
            ),
            prompt = "Сейчас стена простучит трёхзначный код с длинными паузами между цифрами. Сосчитай каждую группу ударов и назови код вслух.",
            whisperHint = "Три группы ударов (всего 3 цифры, каждая от 1 до 5).",
            expectedAnswerText = code,
            correctLine = "Точно. Код $code принят — дверь в памяти телефона дрогнула.",
            nearLine = "Почти! Одна цифра сбилась. Послушай паузы ещё раз.",
            wrongLine = "Нет. Это не тот код. Считай именно между длинными паузами."
        )
    }

    private fun oddPuzzle(id: String, title: String, first: List<String>, oddKey: String): AudioPuzzleEntry {
        val second = (first + oddKey)
        val oddName = readableName[oddKey] ?: oddKey
        return AudioPuzzleEntry(
            data = AudioPuzzleData(
                id = id,
                kind = AudioPuzzleKind.ODD_SOUND,
                recordingTitle = title,
                soundSequence = first,
                secondSequence = second,
                expectedSoundKeys = listOf(oddKey)
            ),
            prompt = "Я включу две записи: сначала три звука, потом четыре. Назови один лишний звук, который появился только во второй записи.",
            whisperHint = "Ищи новый звук в самом конце второй серии (например: $oddName).",
            expectedAnswerText = oddName,
            correctLine = "Верно. Лишним звуком был: $oddName.",
            nearLine = "Почти — назови именно тот звук, которого не было в первой записи.",
            wrongLine = "Нет. Сравни первую и вторую записи внимательнее."
        )
    }

    val all: List<AudioPuzzleEntry> = listOf(
        // 8 ORDER
        orderPuzzle("aud_ord_1", "ЗАПИСЬ 01 · КУХНЯ", listOf("water_drip", "floor_creak", "glass_touch")),
        orderPuzzle("aud_ord_2", "ЗАПИСЬ 02 · ПРИХОЖАЯ", listOf("wall_knock", "door_handle", "steps_behind_door")),
        orderPuzzle("aud_ord_3", "ЗАПИСЬ 03 · КОРИДОР", listOf("clock_tick", "floor_creak", "door_close")),
        orderPuzzle("aud_ord_4", "ЗАПИСЬ 04 · ГОСТИНАЯ", listOf("string_snap", "object_fall", "water_drip")),
        orderPuzzle("aud_ord_5", "ЗАПИСЬ 05 · СПАЛЬНЯ", listOf("steps_behind_door", "clock_tick", "glass_touch")),
        orderPuzzle("aud_ord_6", "ЗАПИСЬ 06 · ЛЕСТНИЦА", listOf("door_handle", "wall_knock", "door_close")),
        orderPuzzle("aud_ord_7", "ЗАПИСЬ 07 · ВАННАЯ", listOf("water_drip", "glass_touch", "object_fall")),
        orderPuzzle("aud_ord_8", "ЗАПИСЬ 08 · ЗАЛ", listOf("floor_creak", "string_snap", "steps_behind_door")),

        // 8 MORSE_CODE
        morsePuzzle("aud_morse_1", "СТУКИ 01 · СТЕНА", listOf(2, 4, 1)),
        morsePuzzle("aud_morse_2", "СТУКИ 02 · ПОТОЛОК", listOf(3, 1, 4)),
        morsePuzzle("aud_morse_3", "СТУКИ 03 · ТРУБА", listOf(1, 5, 2)),
        morsePuzzle("aud_morse_4", "СТУКИ 04 · ДВЕРЬ", listOf(4, 2, 3)),
        morsePuzzle("aud_morse_5", "СТУКИ 05 · КОРИДОР", listOf(2, 2, 5)),
        morsePuzzle("aud_morse_6", "СТУКИ 06 · ПОДВАЛ", listOf(3, 4, 1)),
        morsePuzzle("aud_morse_7", "СТУКИ 07 · ШКАФ", listOf(1, 3, 4)),
        morsePuzzle("aud_morse_8", "СТУКИ 08 · ПОРОГ", listOf(5, 1, 2)),

        // 8 ODD_SOUND
        oddPuzzle("aud_odd_1", "СРАВНЕНИЕ 01 · УЛИКА", listOf("water_drip", "floor_creak", "clock_tick"), "glass_touch"),
        oddPuzzle("aud_odd_2", "СРАВНЕНИЕ 02 · КОРИДОР", listOf("wall_knock", "steps_behind_door", "door_handle"), "door_close"),
        oddPuzzle("aud_odd_3", "СРАВНЕНИЕ 03 · ТИШИНА", listOf("clock_tick", "glass_touch", "water_drip"), "string_snap"),
        oddPuzzle("aud_odd_4", "СРАВНЕНИЕ 04 · КУХНЯ", listOf("floor_creak", "water_drip", "door_handle"), "object_fall"),
        oddPuzzle("aud_odd_5", "СРАВНЕНИЕ 05 · ШКАФ", listOf("door_close", "clock_tick", "floor_creak"), "wall_knock"),
        oddPuzzle("aud_odd_6", "СРАВНЕНИЕ 06 · НОЧЬ", listOf("glass_touch", "object_fall", "wall_knock"), "steps_behind_door"),
        oddPuzzle("aud_odd_7", "СРАВНЕНИЕ 07 · ПОРОГ", listOf("string_snap", "floor_creak", "water_drip"), "door_handle"),
        oddPuzzle("aud_odd_8", "СРАВНЕНИЕ 08 · ЗАЛ", listOf("steps_behind_door", "wall_knock", "glass_touch"), "clock_tick")
    )

    fun pick(random: Random = Random.Default, excludeIds: Set<String> = emptySet()): AudioPuzzleEntry {
        val pool = all.filter { it.data.id !in excludeIds }.ifEmpty { all }
        return pool.random(random)
    }

    fun readableLabel(key: String): String = readableName[key] ?: key
}
