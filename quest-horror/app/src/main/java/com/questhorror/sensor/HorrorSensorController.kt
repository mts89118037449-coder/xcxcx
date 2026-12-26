package com.questhorror.sensor

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlinx.coroutines.delay
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/** Интерфейс работы с физическими датчиками телефона (с безопасным fallback без датчиков). */
interface SensorMonitor {
    val hasProximity: Boolean
    val hasLight: Boolean
    val hasAccelerometer: Boolean

    suspend fun awaitNearEar(timeoutMs: Long = 20_000L, onState: (Boolean) -> Unit = {}): Boolean
    suspend fun monitorFaceDown(durationSec: Int, waitFlipTimeoutMs: Long = 15_000L, onStatus: (String) -> Unit = {}): Boolean
    suspend fun monitorDarkness(durationSec: Int, maxLux: Float = 25f, onStatus: (String) -> Unit = {}): Boolean
    suspend fun awaitLightFlash(timeoutMs: Long = 22_000L, deltaLux: Float = 25f, onStatus: (String) -> Unit = {}): Boolean
    suspend fun monitorStillSurface(durationSec: Int, onStatus: (String) -> Unit = {}): Boolean
    fun cancel()
}

/** Заглушка для JVM unit-тестов и устройств без нужных датчиков. */
class NoOpSensorMonitor : SensorMonitor {
    override val hasProximity: Boolean = false
    override val hasLight: Boolean = false
    override val hasAccelerometer: Boolean = false
    override suspend fun awaitNearEar(timeoutMs: Long, onState: (Boolean) -> Unit): Boolean = false
    override suspend fun monitorFaceDown(durationSec: Int, waitFlipTimeoutMs: Long, onStatus: (String) -> Unit): Boolean = true
    override suspend fun monitorDarkness(durationSec: Int, maxLux: Float, onStatus: (String) -> Unit): Boolean = true
    override suspend fun awaitLightFlash(timeoutMs: Long, deltaLux: Float, onStatus: (String) -> Unit): Boolean = true
    override suspend fun monitorStillSurface(durationSec: Int, onStatus: (String) -> Unit): Boolean = true
    override fun cancel() {}
}

/**
 * Контроллер реальных датчиков Android для физических хоррор-механик v2.0.0:
 *  - Proximity («Шёпот на ухо»)
 *  - Light («Абсолютная темнота» и «Проявление светом»)
 *  - Accelerometer («Экраном вниз» и «Неподвижный стол»)
 */
class HorrorSensorController(context: Context) : SensorMonitor {

    private val sensorManager = context.applicationContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val proximitySensor: Sensor? = sensorManager?.getDefaultSensor(Sensor.TYPE_PROXIMITY)
    private val lightSensor: Sensor? = sensorManager?.getDefaultSensor(Sensor.TYPE_LIGHT)
    private val accelSensor: Sensor? = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    private val cancelled = AtomicBoolean(false)

    override val hasProximity: Boolean get() = proximitySensor != null
    override val hasLight: Boolean get() = lightSensor != null
    override val hasAccelerometer: Boolean get() = accelSensor != null

    override fun cancel() {
        cancelled.set(true)
    }

    override suspend fun awaitNearEar(timeoutMs: Long, onState: (Boolean) -> Unit): Boolean {
        val sm = sensorManager ?: return false
        val sensor = proximitySensor ?: return false
        cancelled.set(false)
        val threshold = sensor.maximumRange.coerceAtMost(5f).coerceAtLeast(0.5f)
        val isNear = AtomicBoolean(false)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val dist = event.values.firstOrNull() ?: return
                val near = dist < threshold
                if (isNear.getAndSet(near) != near) {
                    onState(near)
                }
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        return try {
            sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline && !cancelled.get()) {
                if (isNear.get()) {
                    delay(250L)
                    if (isNear.get()) return true
                }
                delay(100L)
            }
            false
        } finally {
            runCatching { sm.unregisterListener(listener) }
        }
    }

    override suspend fun monitorFaceDown(durationSec: Int, waitFlipTimeoutMs: Long, onStatus: (String) -> Unit): Boolean {
        val sm = sensorManager ?: return true
        val sensor = accelSensor ?: return true
        cancelled.set(false)
        val zValue = AtomicReference(9.8f)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                if (event.values.size >= 3) zValue.set(event.values[2])
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        return try {
            sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)
            val flipDeadline = System.currentTimeMillis() + waitFlipTimeoutMs
            onStatus("Переверни телефон экраном вниз…")
            while (System.currentTimeMillis() < flipDeadline && !cancelled.get()) {
                if (zValue.get() < -7.5f) break
                delay(100L)
            }
            if (cancelled.get()) return false
            if (zValue.get() >= -7.5f) {
                onStatus("Телефон не перевернули вовремя")
                return false
            }

            val holdEnd = System.currentTimeMillis() + durationSec * 1000L
            while (System.currentTimeMillis() < holdEnd && !cancelled.get()) {
                val left = ((holdEnd - System.currentTimeMillis()) / 1000L).toInt().coerceAtLeast(1)
                onStatus("Не подглядывай… $left с")
                if (zValue.get() > -5.0f) {
                    onStatus("Экран подняли слишком рано!")
                    return false
                }
                delay(120L)
            }
            !cancelled.get()
        } finally {
            runCatching { sm.unregisterListener(listener) }
        }
    }

    override suspend fun monitorDarkness(durationSec: Int, maxLux: Float, onStatus: (String) -> Unit): Boolean {
        val sm = sensorManager ?: return true
        val sensor = lightSensor ?: return true
        cancelled.set(false)
        val luxRef = AtomicReference(0f)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                event.values.firstOrNull()?.let { luxRef.set(it) }
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        return try {
            sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
            var sum = 0f
            var cnt = 0
            val calibEnd = System.currentTimeMillis() + 400L
            while (System.currentTimeMillis() < calibEnd && !cancelled.get()) {
                sum += luxRef.get()
                cnt++
                delay(80L)
            }
            val baseline = if (cnt > 0) sum / cnt else 0f
            val limit = max(maxLux, baseline + 20f)
            var brightMs = 0L
            val endMs = System.currentTimeMillis() + durationSec * 1000L
            while (System.currentTimeMillis() < endMs && !cancelled.get()) {
                val lux = luxRef.get()
                val left = ((endMs - System.currentTimeMillis()) / 1000L).toInt().coerceAtLeast(1)
                onStatus("Оставайтесь в темноте… $left с (${lux.toInt()} лк)")
                if (lux > limit) {
                    brightMs += 100L
                    if (brightMs > 500L) {
                        onStatus("Зафиксирован свет (${lux.toInt()} лк)")
                        return false
                    }
                } else {
                    brightMs = 0L
                }
                delay(100L)
            }
            !cancelled.get()
        } finally {
            runCatching { sm.unregisterListener(listener) }
        }
    }

    override suspend fun awaitLightFlash(timeoutMs: Long, deltaLux: Float, onStatus: (String) -> Unit): Boolean {
        val sm = sensorManager ?: return true
        val sensor = lightSensor ?: return true
        cancelled.set(false)
        val luxRef = AtomicReference(0f)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                event.values.firstOrNull()?.let { luxRef.set(it) }
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        return try {
            sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
            var sum = 0f
            var cnt = 0
            val calibEnd = System.currentTimeMillis() + 400L
            while (System.currentTimeMillis() < calibEnd && !cancelled.get()) {
                sum += luxRef.get()
                cnt++
                delay(80L)
            }
            val baseline = if (cnt > 0) sum / cnt else 0f
            val targetLux = (baseline + deltaLux).coerceAtLeast(40f)
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline && !cancelled.get()) {
                val lux = luxRef.get()
                val left = ((deadline - System.currentTimeMillis()) / 1000L).toInt().coerceAtLeast(1)
                onStatus("Посвети на верхний край экрана… (${lux.toInt()}/${targetLux.toInt()} лк, $left с)")
                if (lux >= targetLux) return true
                delay(100L)
            }
            false
        } finally {
            runCatching { sm.unregisterListener(listener) }
        }
    }

    override suspend fun monitorStillSurface(durationSec: Int, onStatus: (String) -> Unit): Boolean {
        val sm = sensorManager ?: return true
        val sensor = accelSensor ?: return true
        cancelled.set(false)
        val magnitudeRef = AtomicReference(9.81f)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                if (event.values.size >= 3) {
                    val x = event.values[0]
                    val y = event.values[1]
                    val z = event.values[2]
                    magnitudeRef.set(sqrt(x * x + y * y + z * z))
                }
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        return try {
            sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)
            var sum = 0f
            var cnt = 0
            val calibEnd = System.currentTimeMillis() + 400L
            while (System.currentTimeMillis() < calibEnd && !cancelled.get()) {
                sum += magnitudeRef.get()
                cnt++
                delay(80L)
            }
            val baseline = if (cnt > 0) sum / cnt else 9.81f
            var joltStreak = 0
            val endMs = System.currentTimeMillis() + durationSec * 1000L
            while (System.currentTimeMillis() < endMs && !cancelled.get()) {
                val left = ((endMs - System.currentTimeMillis()) / 1000L).toInt().coerceAtLeast(1)
                onStatus("Не касайтесь стола и телефона… $left с")
                if (abs(magnitudeRef.get() - baseline) > 0.85f) {
                    joltStreak++
                    if (joltStreak >= 2) {
                        onStatus("Стол или телефон сдвинули!")
                        return false
                    }
                } else {
                    joltStreak = 0
                }
                delay(120L)
            }
            !cancelled.get()
        } finally {
            runCatching { sm.unregisterListener(listener) }
        }
    }
}
