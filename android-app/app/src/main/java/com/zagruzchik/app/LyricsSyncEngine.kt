package com.zagruzchik.app

import android.content.Context
import kotlin.math.abs
import kotlin.math.round

/**
 * SoundAura 14.0 — Движок авто-синхронизации текстов песен и индивидуального сдвига тайминга.
 *
 * - Если у трека нет LRC-таймкодов, [estimateSyncedLines] равномерно-пропорционально
 *   распределяет строки текста по длительности трека с учётом вступления, аутро и длины строк.
 * - Пользователь может подстроить синхронизацию каждого трека с шагом ±0.5 с в диапазоне ±15 с;
 *   смещение сохраняется в SharedPreferences("lyrics_offsets") по ключу [Library.key].
 */
object LyricsSyncEngine {

    private const val PREFS = "lyrics_offsets"
    private const val FALLBACK_DURATION_MS = 180_000L
    private const val MIN_VALID_DURATION_MS = 10_000L
    private const val MIN_OFFSET_MS = -15_000L
    private const val MAX_OFFSET_MS = 15_000L

    private val SECTION_HEADER_REGEX = Regex("^\\[[^\\]]{1,60}\\]$")

    /**
     * Генерирует псевдо-синхронизированные строки караоке из обычного текста песни.
     *
     * Отбрасывает пустые строки и заголовки секций вроде `[Verse 1]`, `[Chorus]`, `[Куплет]`, `[Припев]`.
     * Резервирует вступление (6%, 3..14 с) и аутро (7%, 4..16 с), а активный интервал
     * распределяет пропорционально весу каждой строки `maxOf(8, line.length)`.
     */
    /** Якорь: строка [lineIndex] реально звучит в [timeMs]. Кусочно-линейный темп между якорями. */
    data class Anchor(val lineIndex: Int, val timeMs: Long)

    fun estimateSyncedLines(plainText: String, durationMs: Long): List<Lyrics.Line> =
        estimateSyncedLines(plainText, durationMs, emptyList(), null)

    /**
     * Синхрон без LRC якорями, а не равномерно: паузы между секциями сохраняются,
     * вес строки — по гласным (вокал), якоря держат темп между собой.
     * [energy] — RMS-столбцы трека (если есть): начало вокала притягивается к росту энергии рядом.
     * Честно: без локальной ASR-модели слова не слышим, угадываем строчку по структуре и энергии.
     */
    fun estimateSyncedLines(plainText: String, durationMs: Long, anchors: List<Anchor>,
                            energy: FloatArray?): List<Lyrics.Line> {
        val raw = plainText.replace("\r\n", "\n").replace('\r', '\n').split('\n').map { it.trim() }
        val lines = ArrayList<String>(); val pauseUnits = ArrayList<Double>()
        var pendingUnits = 0.0
        for (line in raw) {
            when {
                line.isEmpty() -> pendingUnits += 1.0
                isSectionHeader(line) -> pendingUnits += 1.4
                else -> { lines += line; pauseUnits += pendingUnits; pendingUnits = 0.0 }
            }
        }
        if (lines.isEmpty()) return emptyList()
        val dur = if (durationMs <= MIN_VALID_DURATION_MS) FALLBACK_DURATION_MS else durationMs
        val intro = (dur * 0.06).toLong().coerceIn(3_000L, 14_000L)
        val outro = (dur * 0.07).toLong().coerceIn(4_000L, 16_000L)
        // Для редких коротких текстов масштабируем паузу от среднего шага строки, чтобы секции не тонули в разнице гласных.
        val avgLineMs = (dur - intro - outro) / lines.size.coerceAtLeast(1)
        val pauseUnitMs = maxOf(1800L, (avgLineMs / 6L).coerceAtMost(7_500L))
        val pauseBefore = pauseUnits.map { (it * pauseUnitMs).toLong() }
        val vowels = "аеёиоуыэюяaeiouy"
        val weights = LongArray(lines.size) { i ->
            val v = lines[i].lowercase().count { it in vowels }
            maxOf(8L, v * 3L + lines[i].length / 2L)
        }
        val totalPause = pauseBefore.sum().coerceAtMost((dur - intro - outro) / 3)
        val pauseScale = if (pauseBefore.sum() > 0) totalPause.toDouble() / pauseBefore.sum() else 0.0
        val active = (dur - intro - outro - totalPause).coerceAtLeast(1_000L)
        val totalW = weights.sum().coerceAtLeast(1L)
        val times = LongArray(lines.size)
        var accW = 0L; var accP = 0L
        for (i in lines.indices) {
            accP += (pauseBefore[i] * pauseScale).toLong()
            times[i] = intro + accP + active * accW / totalW
            accW += weights[i]
        }
        // Энергетический снап первой строки: рост энергии рядом с ожидаемым интро.
        if (energy != null && energy.size >= 8) {
            val bucketMs = dur / energy.size
            val expect = (times[0] / bucketMs).toInt()
            var bestI = -1; var bestJump = 0f
            for (i in maxOf(1, expect - 2)..minOf(energy.size - 1, expect + 3)) {
                val jump = energy[i] - energy[i - 1]
                if (jump > bestJump) { bestJump = jump; bestI = i }
            }
            if (bestI > 0 && bestJump > 0.08f) {
                val shift = bestI * bucketMs - times[0]
                if (kotlin.math.abs(shift) <= 12_000L) for (i in times.indices) times[i] += shift
            }
        }
        // Якоря: между ними темп линейно тянется, вне — сдвиг ближайшего якоря.
        val sorted = anchors.filter { it.lineIndex in lines.indices }.sortedBy { it.lineIndex }
        if (sorted.isNotEmpty()) {
            val base = times.copyOf()
            for (i in times.indices) {
                val before = sorted.lastOrNull { it.lineIndex <= i }
                val after = sorted.firstOrNull { it.lineIndex >= i }
                times[i] = when {
                    before != null && after != null && before.lineIndex != after.lineIndex -> {
                        val spanBase = (base[after.lineIndex] - base[before.lineIndex]).coerceAtLeast(1L)
                        val f = (base[i] - base[before.lineIndex]).toDouble() / spanBase
                        before.timeMs + ((after.timeMs - before.timeMs) * f).toLong()
                    }
                    before != null -> base[i] + (before.timeMs - base[before.lineIndex])
                    after != null -> base[i] + (after.timeMs - base[after.lineIndex])
                    else -> base[i]
                }
            }
        }
        // Монотонность и границы.
        for (i in times.indices) {
            times[i] = times[i].coerceIn(0L, dur)
            if (i > 0 && times[i] <= times[i - 1]) times[i] = minOf(dur, times[i - 1] + 300L)
        }
        return lines.indices.map { Lyrics.Line(times[it], lines[it]) }
    }

    /** Возвращает сохранённое смещение тайминга (в мс) для [track]. */
    fun offsetMs(ctx: Context, track: Track): Long =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getLong(Library.key(track), 0L)
            .coerceIn(MIN_OFFSET_MS, MAX_OFFSET_MS)

    /** Сдвигает тайминг [track] на [deltaMs] (в пределах ±15 с), сохраняет и возвращает новое значение. */
    fun shiftOffsetMs(ctx: Context, track: Track, deltaMs: Long): Long {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val key = Library.key(track)
        val next = (prefs.getLong(key, 0L) + deltaMs).coerceIn(MIN_OFFSET_MS, MAX_OFFSET_MS)
        if (next == 0L) {
            prefs.edit().remove(key).apply()
        } else {
            prefs.edit().putLong(key, next).apply()
        }
        return next
    }

    /** Сбрасывает сохранённое смещение тайминга для [track]. */
    fun resetOffset(ctx: Context, track: Track) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(Library.key(track))
            .apply()
    }

    /** Проверяет, является ли строка чистым заголовком секции (`[Verse 1]`, `[Припев]` и т.п.). */
    internal fun isSectionHeader(line: String): Boolean =
        SECTION_HEADER_REGEX.matches(line.trim())

    /** Форматирует смещение в мс для отображения пользователю (`"0.0 с"`, `"+0.5 с"`, `"-1.0 с"`). */
    internal fun formatOffset(ms: Long): String {
        val tenths = round(ms / 100.0).toLong()
        if (tenths == 0L) return "0.0 с"
        val sign = if (tenths > 0L) "+" else "-"
        val absTenths = abs(tenths)
        return "$sign${absTenths / 10}.${absTenths % 10} с"
    }
}
