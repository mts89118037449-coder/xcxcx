package com.zagruzchik.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Тесты Фазы A (Этапы 1–2):
 * - непрерывная математика 2D-камеры «Главная ↔ Плеер» (`CameraFlowMath`);
 * - интерполяция палитры спирали при свайпе обложек (`blendPaletteColors`);
 * - структурный штамп Главной (`HomeStructureStamp`) — смена трека не вызывает полную пересборку.
 */
class GoalPhaseATest {

    @Test
    fun cameraFlowMathSmoothlyInterpolatesEndpointsAndClamps() {
        assertEquals(0.45f, CameraFlowMath.effectiveFilm(0.45f, 0f), 0.0001f)
        assertEquals(0f, CameraFlowMath.effectiveFilm(0.45f, 1f), 0.0001f)
        assertEquals(0.225f, CameraFlowMath.effectiveFilm(0.45f, 0.5f), 0.0001f)
        assertEquals(0.45f, CameraFlowMath.effectiveFilm(0.45f, -0.5f), 0.0001f)
        assertEquals(0f, CameraFlowMath.effectiveFilm(0.45f, 1.5f), 0.0001f)

        assertEquals(0.6f, CameraFlowMath.effectiveCoverWeight(0.6f, 0f), 0.0001f)
        assertEquals(0.8f, CameraFlowMath.effectiveCoverWeight(0.6f, 0.5f), 0.0001f)
        assertEquals(1f, CameraFlowMath.effectiveCoverWeight(0.6f, 1f), 0.0001f)

        assertEquals(0.32f, CameraFlowMath.cameraYShift(0.32f, 0f), 0.0001f)
        assertEquals(-0.18f, CameraFlowMath.cameraYShift(0.32f, 1f), 0.0001f)
        assertEquals(0.07f, CameraFlowMath.cameraYShift(0.32f, 0.5f), 0.0001f)

        assertEquals(1f, CameraFlowMath.mainLayerScale(0f), 0.0001f)
        assertEquals(0.955f, CameraFlowMath.mainLayerScale(1f), 0.0001f)
        assertTrue(CameraFlowMath.mainLayerScale(0.5f) in 0.955f..1f)

        assertEquals(1f, CameraFlowMath.mainLayerAlpha(0f), 0.0001f)
        assertEquals(0.12f, CameraFlowMath.mainLayerAlpha(1f), 0.0001f)
        assertEquals(0.56f, CameraFlowMath.mainLayerAlpha(0.5f), 0.0001f)
    }

    @Test
    fun blendPaletteColorsBlendsAllSixSlotsAndClampsFraction() {
        val from = intArrayOf(
            0xFFFF0000.toInt(),
            0xFF00FF00.toInt(),
            0xFF0000FF.toInt(),
            0xFFFFFFFF.toInt(),
            0xFF000000.toInt(),
            0xFF808080.toInt(),
        )
        val to = intArrayOf(
            0xFF0000FF.toInt(),
            0xFFFF0000.toInt(),
            0xFF00FF00.toInt(),
            0xFF000000.toInt(),
            0xFFFFFFFF.toInt(),
            0xFF202020.toInt(),
        )

        val atStart = CameraFlowMath.blendPaletteColors(from, to, -0.25f)
        assertEquals(6, atStart.size)
        for (i in 0 until 6) assertEquals(from[i], atStart[i])

        val atEnd = CameraFlowMath.blendPaletteColors(from, to, 1.4f)
        assertEquals(6, atEnd.size)
        for (i in 0 until 6) assertEquals(to[i], atEnd[i])

        val mid = CameraFlowMath.blendPaletteColors(from, to, 0.5f)
        assertEquals(6, mid.size)
        // Средняя точка между 0xFFFF0000 и 0xFF0000FF: R~127, G=0, B~127.
        assertEquals(0xFF, (mid[0] ushr 24) and 0xFF)
        assertEquals(127, (mid[0] ushr 16) and 0xFF)
        assertEquals(0, (mid[0] ushr 8) and 0xFF)
        assertEquals(127, mid[0] and 0xFF)
    }

    @Test
    fun homeStructureStampIgnoresTrackChangesAndDetectsStructuralEdits() {
        val base = HomeStructureStamp.of(
            pinnedCount = 4,
            stationCount = 2,
            chartCount = 50,
            albumsCount = 10,
            releasesCount = 6,
            hasFavorites = true,
            hasRecent = true,
        )
        val sameStructure = HomeStructureStamp.of(4, 2, 50, 10, 6, true, true)
        assertEquals(base, sameStructure)

        val newAlbum = HomeStructureStamp.of(4, 2, 50, 11, 6, true, true)
        val lostRecent = HomeStructureStamp.of(4, 2, 50, 10, 6, true, false)
        assertNotEquals(base, newAlbum)
        assertNotEquals(base, lostRecent)
    }
}
