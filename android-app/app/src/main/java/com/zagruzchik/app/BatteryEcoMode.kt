package com.zagruzchik.app

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager

/**
 * SoundAura 15.0 — автоматический режим энергосбережения при низком заряде (< 15%).
 */
object BatteryEcoMode {
    private const val PREFS = "soundaura_eco"
    private const val KEY_AUTO_ENABLED = "auto_enabled"

    fun isAutoEnabled(ctx: Context): Boolean = runCatching {
        ctx.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_AUTO_ENABLED, true)
    }.getOrDefault(true)

    fun setAutoEnabled(ctx: Context, on: Boolean) {
        runCatching {
            ctx.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_AUTO_ENABLED, on)
                .apply()
        }
    }

    fun batteryStatus(ctx: Context): Pair<Int, Boolean> = runCatching {
        val intent = ctx.applicationContext.registerReceiver(
            null,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        ) ?: return Pair(-1, false)

        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val pct = if (level >= 0 && scale > 0) {
            ((level * 100f) / scale).toInt().coerceIn(0, 100)
        } else {
            -1
        }
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL ||
            plugged != 0

        Pair(pct, isCharging)
    }.getOrDefault(Pair(-1, false))

    fun isEcoActive(ctx: Context): Boolean {
        val (pct, charging) = batteryStatus(ctx)
        return shouldActivateEco(isAutoEnabled(ctx), pct, charging)
    }

    internal fun shouldActivateEco(
        autoEnabled: Boolean,
        levelPct: Int,
        isCharging: Boolean
    ): Boolean = autoEnabled && !isCharging && levelPct in 1..15
}
