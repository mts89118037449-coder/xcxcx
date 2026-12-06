package com.zagruzchik.app

import android.content.Context

/**
 * SoundAura 15.0 — автосохранение позиции для длинных миксов и подкастов (>= 10 мин).
 */
object ResumeStore {
    private const val PREFS = "soundaura_resume"
    private const val MAX_ENTRIES = 40
    private const val START_MARGIN_MS = 15_000L
    private const val END_MARGIN_MS = 20_000L

    internal const val MIN_LONG_DURATION_MS = 10 * 60_000L

    internal fun shouldPersistPosition(posMs: Long, durMs: Long): Boolean =
        durMs >= MIN_LONG_DURATION_MS &&
            posMs >= START_MARGIN_MS &&
            posMs <= durMs - END_MARGIN_MS

    internal fun parseStoredPosition(raw: Any?): Long = when (raw) {
        is Long -> raw.coerceAtLeast(0L)
        is String -> raw.substringBefore('|').toLongOrNull()?.coerceAtLeast(0L) ?: 0L
        else -> 0L
    }

    internal fun parseStoredTimestamp(raw: Any?): Long = when (raw) {
        is String -> raw.substringAfter('|', "0").toLongOrNull() ?: 0L
        else -> 0L
    }

    fun saveIfLong(ctx: Context, track: Track, posMs: Long, durMs: Long) {
        if (durMs < MIN_LONG_DURATION_MS) return
        val key = Library.key(track)
        if (key.isBlank()) return

        runCatching {
            val prefs = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (posMs > durMs - END_MARGIN_MS) {
                prefs.edit().remove(key).apply()
                return
            }
            if (!shouldPersistPosition(posMs, durMs)) return

            val now = System.currentTimeMillis()
            val editor = prefs.edit().putString(key, "$posMs|$now")

            val all = prefs.all
            val existingCount = if (all.containsKey(key)) all.size else all.size + 1
            if (existingCount > MAX_ENTRIES) {
                val overflow = existingCount - MAX_ENTRIES
                all.entries
                    .asSequence()
                    .filter { it.key != key }
                    .sortedBy { parseStoredTimestamp(it.value) }
                    .take(overflow)
                    .forEach { editor.remove(it.key) }
            }
            editor.apply()
        }
    }

    fun savedPosition(ctx: Context, track: Track): Long {
        val key = Library.key(track)
        if (key.isBlank()) return 0L
        return runCatching {
            val prefs = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            parseStoredPosition(prefs.all[key])
        }.getOrDefault(0L)
    }

    fun clear(ctx: Context, track: Track) {
        val key = Library.key(track)
        if (key.isBlank()) return
        runCatching {
            ctx.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .remove(key)
                .apply()
        }
    }
}
