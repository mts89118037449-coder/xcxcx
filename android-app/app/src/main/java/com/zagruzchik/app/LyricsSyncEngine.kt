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
    fun estimateSyncedLines(plainText: String, durationMs: Long): List<Lyrics.Line> {
        val lines = plainText
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .split('\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() && !isSectionHeader(it) }

        if (lines.isEmpty()) return emptyList()

        val effectiveDuration = if (durationMs <= MIN_VALID_DURATION_MS) {
            FALLBACK_DURATION_MS
        } else {
            durationMs
        }

        val introMs = ((effectiveDuration * 0.06).toLong()).coerceIn(3_000L, 14_000L)
        val outroMs = ((effectiveDuration * 0.07).toLong()).coerceIn(4_000L, 16_000L)
        val activeSpan = (effectiveDuration - introMs - outroMs).coerceAtLeast(1_000L)

        val weights = LongArray(lines.size) { i -> maxOf(8, lines[i].length).toLong() }
        var totalWeight = 0L
        for (w in weights) totalWeight += w
        if (totalWeight <= 0L) totalWeight = 1L

        val result = ArrayList<Lyrics.Line>(lines.size)
        var accWeight = 0L
        for (i in lines.indices) {
            val timeMs = introMs + (activeSpan * accWeight) / totalWeight
            result += Lyrics.Line(timeMs, lines[i])
            accWeight += weights[i]
        }
        return result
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
