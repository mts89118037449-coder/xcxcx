package com.zagruzchik.app

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.view.ViewGroup

/**
 * SoundAura 14.0 — AMOLED Pure Black Mode:
 * переводит фон окна, системные бары и корневой контейнер в чистый #000000
 * для экономии заряда и максимального контраста на OLED-экранах.
 */
object AmoledTheme {
    private const val PREFS = "soundaura_amoled"
    private const val KEY_ENABLED = "enabled"

    fun isEnabled(ctx: Context): Boolean = runCatching {
        ctx.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, false)
    }.getOrDefault(false)

    fun setEnabled(ctx: Context, on: Boolean) {
        runCatching {
            ctx.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_ENABLED, on)
                .apply()
        }
    }

    @Suppress("DEPRECATION")
    fun applyToActivity(a: Activity) {
        if (!isEnabled(a)) return
        runCatching {
            a.window?.let { w ->
                w.decorView.setBackgroundColor(Color.BLACK)
                w.statusBarColor = Color.BLACK
                w.navigationBarColor = Color.BLACK
            }
            a.findViewById<ViewGroup>(android.R.id.content)
                ?.getChildAt(0)
                ?.setBackgroundColor(Color.BLACK)
        }
    }
}
