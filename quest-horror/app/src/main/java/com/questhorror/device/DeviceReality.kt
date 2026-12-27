package com.questhorror.device

import android.content.Context
import android.graphics.Bitmap
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import kotlinx.coroutines.delay

/**
 * Реальность устройства для механик 2.1.0: вспышка-фонарик и анализ кадра.
 * Всё честно: нет вспышки — говорим об этом, а не имитируем моргание экраном
 * (экранная вспышка — отдельный явный запасной путь в UI).
 */
class DeviceTorch(context: Context) {
    private val cameraManager =
        context.applicationContext.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
    private val torchCameraId: String? = runCatching {
        cameraManager?.cameraIdList?.firstOrNull { id ->
            cameraManager.getCameraCharacteristics(id)
                .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        }
    }.getOrNull()

    val hasTorch: Boolean get() = torchCameraId != null

    fun setTorch(on: Boolean): Boolean {
        val id = torchCameraId ?: return false
        return runCatching {
            cameraManager?.setTorchMode(id, on)
            true
        }.getOrDefault(false)
    }

    /** Проморгать код цифрами вспышкой. Возвращает false, если вспышки нет. */
    suspend fun blinkCode(code: String, sequence: List<Pair<Boolean, Long>>): Boolean {
        if (!hasTorch) return false
        try {
            for ((on, ms) in sequence) {
                setTorch(on)
                delay(ms)
            }
        } finally {
            setTorch(false)
        }
        return true
    }
}

/** Средняя яркость кадра 0..1 по уменьшенной копии (честный анализ фото). */
fun Bitmap.averageLuma(): Float {
    val small = Bitmap.createScaledBitmap(this, 32, 32, true)
    var sum = 0.0
    val pixels = IntArray(32 * 32)
    small.getPixels(pixels, 0, 32, 0, 0, 32, 32)
    for (px in pixels) {
        val r = (px shr 16) and 0xFF
        val g = (px shr 8) and 0xFF
        val b = px and 0xFF
        sum += (0.299 * r + 0.587 * g + 0.114 * b) / 255.0
    }
    if (small !== this) small.recycle()
    return (sum / pixels.size).toFloat()
}
