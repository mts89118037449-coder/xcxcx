package com.zagruzchik.app

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlin.math.sqrt

/**
 * SoundAura 15.0 — переключение трека встряхиванием телефона
 * с защитой от ложных срабатываний в кармане (2 пика за 650 мс + кулдаун 1800 мс).
 */
object ShakeToSkip {
    private const val PREFS = "soundaura_shake"
    private const val KEY_ENABLED = "enabled"
    private const val GRAVITY_EARTH = 9.80665f
    private const val MIN_PEAK_GAP_MS = 120L
    private const val DOUBLE_PEAK_WINDOW_MS = 650L
    private const val SKIP_COOLDOWN_MS = 1800L

    private val lock = Any()
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    private var sensorManager: SensorManager? = null
    private var activeListener: SensorEventListener? = null
    private var firstPeakMs: Long = 0L
    private var lastSkipMs: Long = 0L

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
        if (on) {
            startIfEnabled(ctx)
        } else {
            stop()
        }
    }

    internal fun isShakePeak(
        ax: Float,
        ay: Float,
        az: Float,
        thresholdG: Float = 2.65f
    ): Boolean {
        val magnitude = sqrt(
            ax.toDouble() * ax.toDouble() +
                ay.toDouble() * ay.toDouble() +
                az.toDouble() * az.toDouble()
        ).toFloat()
        return magnitude / GRAVITY_EARTH >= thresholdG
    }

    fun startIfEnabled(ctx: Context) {
        if (!isEnabled(ctx)) {
            stop()
            return
        }
        val appCtx = ctx.applicationContext
        synchronized(lock) {
            if (activeListener != null) return
            runCatching {
                val sm = appCtx.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
                    ?: return
                val accel = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
                firstPeakMs = 0L
                val listener = object : SensorEventListener {
                    override fun onSensorChanged(event: SensorEvent?) {
                        val values = event?.values ?: return
                        if (values.size < 3) return
                        if (!isShakePeak(values[0], values[1], values[2])) return

                        val now = SystemClock.elapsedRealtime()
                        val shouldSkip = synchronized(lock) {
                            if (now - lastSkipMs < SKIP_COOLDOWN_MS) {
                                false
                            } else if (firstPeakMs == 0L || now - firstPeakMs > DOUBLE_PEAK_WINDOW_MS) {
                                firstPeakMs = now
                                false
                            } else if (now - firstPeakMs >= MIN_PEAK_GAP_MS) {
                                firstPeakMs = 0L
                                lastSkipMs = now
                                true
                            } else {
                                false
                            }
                        }
                        if (shouldSkip) {
                            mainHandler.post {
                                runCatching { Playback.next(appCtx) }
                            }
                        }
                    }

                    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
                }
                if (sm.registerListener(listener, accel, SensorManager.SENSOR_DELAY_UI)) {
                    sensorManager = sm
                    activeListener = listener
                }
            }
        }
    }

    fun stop() {
        synchronized(lock) {
            val listener = activeListener
            val sm = sensorManager
            activeListener = null
            sensorManager = null
            firstPeakMs = 0L
            if (listener != null && sm != null) {
                runCatching { sm.unregisterListener(listener) }
            }
        }
    }
}
