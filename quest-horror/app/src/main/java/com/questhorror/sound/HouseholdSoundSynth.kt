package com.questhorror.sound

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * Процедурный синтезатор бытовых хоррор-звуков (44.1 кГц, моно PCM).
 * Все звуки строятся локально, без внешних аудиофайлов.
 */
object HouseholdSoundSynth {

    private const val SR = PianoSynthesizer.SAMPLE_RATE

    fun generate(id: String, random: Random = Random.Default): FloatArray = when (id) {
        "string_snap" -> stringSnap(random)
        "object_fall" -> objectFall(random)
        "wall_knock" -> wallKnock(random)
        "floor_creak" -> floorCreak(random)
        "water_drip" -> waterDrip(random)
        "fridge_hum_stop" -> fridgeHumStop()
        "steps_behind_door" -> stepsBehindDoor(random)
        "door_handle" -> doorHandle(random)
        else -> wallKnock(random)
    }

    /** Лопнувшая струна. */
    private fun stringSnap(random: Random): FloatArray {
        val len = (SR * 1.1).toInt()
        val out = FloatArray(len)
        var phase = 0.0
        for (i in 0 until len) {
            val t = i.toDouble() / SR
            val pitchDrop = 920.0 * exp(-t * 14.0) + 180.0
            phase += 2.0 * PI * pitchDrop / SR
            val whip = (random.nextDouble(-1.0, 1.0) * exp(-t * 55.0))
            val twang = sin(phase) * exp(-t * 6.5) * 0.65
            out[i] = ((whip * 0.7 + twang) * 0.85).toFloat().coerceIn(-0.98f, 0.98f)
        }
        return out
    }

    /** Что-то тяжёлое резко упало и откатилось. */
    private fun objectFall(random: Random): FloatArray {
        val len = (SR * 1.35).toInt()
        val out = FloatArray(len)
        val hits = listOf(0.03 to 0.95f, 0.24 to 0.36f, 0.39 to 0.16f)
        for ((timeSec, amp) in hits) {
            val start = (timeSec * SR).toInt()
            for (i in 0 until (SR * 0.26).toInt()) {
                val idx = start + i
                if (idx >= len) break
                val t = i.toDouble() / SR
                val thud = sin(2.0 * PI * (120.0 * exp(-t * 18.0) + 42.0) * t) * exp(-t * 14.0)
                val crack = random.nextDouble(-1.0, 1.0) * exp(-t * 48.0) * 0.48
                out[idx] = (out[idx] + ((thud + crack) * amp).toFloat()).coerceIn(-0.98f, 0.98f)
            }
        }
        return out
    }

    /** Глухие стуки в стену. */
    private fun wallKnock(random: Random): FloatArray {
        val len = (SR * 1.45).toInt()
        val out = FloatArray(len)
        val knocks = listOf(0.05, 0.36, 0.64)
        for ((k, timeSec) in knocks.withIndex()) {
            val start = (timeSec * SR + random.nextDouble(0.0, 0.03) * SR).toInt()
            val gain = 0.75f + k * 0.08f
            for (i in 0 until (SR * 0.16).toInt()) {
                val idx = start + i
                if (idx >= len) break
                val t = i.toDouble() / SR
                val body = sin(2.0 * PI * (165.0 - 40.0 * t) * t) * exp(-t * 28.0)
                val wood = sin(2.0 * PI * 420.0 * t) * exp(-t * 60.0) * 0.35
                val tap = random.nextDouble(-1.0, 1.0) * exp(-t * 85.0) * 0.22
                out[idx] = (out[idx] + ((body + wood + tap) * gain).toFloat()).coerceIn(-0.98f, 0.98f)
            }
        }
        return out
    }

    /** Протяжный скрип половицы. */
    private fun floorCreak(random: Random): FloatArray {
        val len = (SR * 1.6).toInt()
        val out = FloatArray(len)
        var phase = 0.0
        for (i in 0 until len) {
            val t = i.toDouble() / SR
            val env = sin(PI * (i.toDouble() / len)).coerceAtLeast(0.0)
            val wobble = 410.0 + 180.0 * sin(2.0 * PI * 2.1 * t) + 55.0 * sin(2.0 * PI * 19.0 * t)
            phase += 2.0 * PI * wobble / SR
            val grain = if (sin(2.0 * PI * 38.0 * t) > 0.15) 1.0 else 0.35
            val rasp = (sin(phase) * 0.55 + sin(phase * 2.3) * 0.3 + random.nextDouble(-0.15, 0.15)) * grain
            out[i] = (rasp * env * 0.55).toFloat().coerceIn(-0.98f, 0.98f)
        }
        return out
    }

    /** Одинокие капли воды с гулким отзвуком. */
    private fun waterDrip(random: Random): FloatArray {
        val len = (SR * 1.7).toInt()
        val out = FloatArray(len)
        listOf(0.08, 0.88).forEach { timeSec ->
            val start = (timeSec * SR + random.nextDouble(0.0, 0.04) * SR).toInt()
            for (i in 0 until (SR * 0.25).toInt()) {
                val idx = start + i
                if (idx >= len) break
                val t = i.toDouble() / SR
                val f = 780.0 + 1650.0 * (1.0 - exp(-t * 28.0))
                out[idx] = (out[idx] + (sin(2.0 * PI * f * t) * exp(-t * 22.0) * 0.65).toFloat())
                    .coerceIn(-0.98f, 0.98f)
            }
        }
        return out
    }

    /** Гул холодильника, который внезапно обрывается в мёртвую тишину. */
    private fun fridgeHumStop(): FloatArray {
        val len = (SR * 1.9).toInt()
        val cut = (SR * 1.25).toInt()
        val out = FloatArray(len)
        for (i in 0 until cut) {
            val t = i.toDouble() / SR
            val hum = sin(2.0 * PI * 50.0 * t) * 0.35 + sin(2.0 * PI * 100.0 * t) * 0.22 + sin(2.0 * PI * 150.0 * t) * 0.1
            val windDown = if (i > cut - (SR * 0.22).toInt()) {
                val p = (cut - i).toDouble() / (SR * 0.22)
                p
            } else 1.0
            out[i] = (hum * windDown).toFloat()
        }
        // Короткий щелчок реле перед полной тишиной.
        for (i in cut until (cut + (SR * 0.04).toInt()).coerceAtMost(len)) {
            val t = (i - cut).toDouble() / SR
            out[i] = (sin(2.0 * PI * 1100.0 * t) * exp(-t * 140.0) * 0.55).toFloat()
        }
        return out
    }

    /** Медленные шаги за дверью. */
    private fun stepsBehindDoor(random: Random): FloatArray {
        val len = (SR * 2.1).toInt()
        val out = FloatArray(len)
        listOf(0.08, 0.66, 1.24, 1.72).forEach { timeSec ->
            val start = (timeSec * SR + random.nextDouble(-0.02, 0.03) * SR).toInt().coerceAtLeast(0)
            for (i in 0 until (SR * 0.2).toInt()) {
                val idx = start + i
                if (idx >= len) break
                val t = i.toDouble() / SR
                val step = sin(2.0 * PI * 76.0 * t) * exp(-t * 22.0) * 0.72
                val scrape = random.nextDouble(-1.0, 1.0) * exp(-t * 36.0) * 0.2
                out[idx] = (out[idx] + (step + scrape).toFloat()).coerceIn(-0.98f, 0.98f)
            }
        }
        return out
    }

    /** Резкий щелчок и поворот дверной ручки. */
    private fun doorHandle(random: Random): FloatArray {
        val len = (SR * 1.1).toInt()
        val out = FloatArray(len)
        listOf(0.12 to 680.0, 0.42 to 540.0).forEach { (timeSec, freq) ->
            val start = (timeSec * SR).toInt()
            for (i in 0 until (SR * 0.14).toInt()) {
                val idx = start + i
                if (idx >= len) break
                val t = i.toDouble() / SR
                val clack = sin(2.0 * PI * freq * t) * exp(-t * 40.0) * 0.55 +
                    random.nextDouble(-1.0, 1.0) * exp(-t * 68.0) * 0.35
                out[idx] = (out[idx] + clack.toFloat()).coerceIn(-0.98f, 0.98f)
            }
        }
        return out
    }
}
