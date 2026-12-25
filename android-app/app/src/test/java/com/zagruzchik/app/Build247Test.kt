package com.zagruzchik.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Сборка 247, швы интерфейса: один ритм анимаций и токены вместо разбросанных чисел.
 * Анимации без устройства не проверить, поэтому тест сторожит сами константы ритма:
 * если кто-то вернёт длительность мимо шкалы 140/210/260, это будет видно в ревью, а не на телефоне.
 */
class Build247Test {
    @Test fun motionRhythmIsOneScale() {
        assertEquals(140L, Ui.FAST)
        assertEquals(210L, Ui.NORMAL)
        assertEquals(260L, Ui.SLOW)
        assertTrue(Ui.FAST < Ui.NORMAL && Ui.NORMAL < Ui.SLOW)
    }

    @Test fun radiusScaleIsOrdered() {
        assertEquals(listOf(12, 16, 22, 28), listOf(Ui.RADIUS_S, Ui.RADIUS_M, Ui.RADIUS_L, Ui.RADIUS_XL))
        assertEquals(16, Ui.PAD)
    }

    @Test fun colorsAreSingleTokens() {
        // Розовый один на всё приложение: варианты FF4D94/EC4899 сведены к Aura.PINK.
        assertEquals(0xFFFF4F9A.toInt(), Ui.PINK)
        assertEquals(0xFFF8F7FC.toInt(), Ui.TEXT)
        assertEquals(0xFFB8B3C8.toInt(), Ui.MUTED)
    }
}
