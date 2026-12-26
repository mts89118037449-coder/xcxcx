package com.zagruzchik.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

/**
 * Юнит-тесты Build 265: контрастность токенов AuraDesign (WCAG AAA),
 * защита от двойной стрелки в заголовках секций, компактные бейджи настроек
 * и видимость всех 6 вкладок Медиатеки.
 */
class UiDesign265Test {

    private fun linear(channel: Int): Double {
        val c = channel / 255.0
        return if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }

    private fun luminance(rgb: Int): Double {
        val r = (rgb ushr 16) and 0xFF
        val g = (rgb ushr 8) and 0xFF
        val b = rgb and 0xFF
        return 0.2126 * linear(r) + 0.7152 * linear(g) + 0.0722 * linear(b)
    }

    private fun wcagContrast(fg: Int, bg: Int): Double {
        val l1 = luminance(fg)
        val l2 = luminance(bg)
        return (maxOf(l1, l2) + 0.05) / (minOf(l1, l2) + 0.05)
    }

    private fun compositeOver(fgArgb: Int, bgRgb: Int): Int {
        val a = ((fgArgb ushr 24) and 0xFF) / 255.0
        fun mix(shift: Int): Int {
            val f = (fgArgb ushr shift) and 0xFF
            val b = (bgRgb ushr shift) and 0xFF
            return (b * (1.0 - a) + f * a).toInt().coerceIn(0, 255)
        }
        return (0xFF shl 24) or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
    }

    @Test
    fun auraDesignTokensMeetWcagAaaOnGlass() {
        val glassBg = compositeOver(AuraDesign.SURFACE_GLASS, AuraDesign.BG_DEEP)
        assertTrue("TEXT_PRIMARY", wcagContrast(AuraDesign.TEXT_PRIMARY, glassBg) >= 7.0)
        assertTrue("TEXT_SECONDARY", wcagContrast(AuraDesign.TEXT_SECONDARY, glassBg) >= 7.0)
        assertTrue("TEXT_GROUP", wcagContrast(AuraDesign.TEXT_GROUP, glassBg) >= 7.0)
        assertTrue("TEXT_TERTIARY", wcagContrast(AuraDesign.TEXT_TERTIARY, glassBg) >= 7.0)
    }

    @Test
    fun formatActionLabelAvoidsDoubleChevron() {
        assertEquals("Все миксы ›", Rows.formatActionLabel("Все миксы  ›"))
        assertEquals("Включить ›", Rows.formatActionLabel("Включить ›"))
        assertEquals("Все · 3 ›", Rows.formatActionLabel("Все · 3  ››"))
        assertEquals("Открыть ›", Rows.formatActionLabel("Открыть"))
        assertEquals("Слушать", Rows.formatActionLabel("Слушать"))
        assertEquals("", Rows.formatActionLabel("   "))
    }

    @Test
    fun isCompactBadgeValueSeparatesShortFromLong() {
        assertTrue(SettingsHub.isCompactBadgeValue("Включено"))
        assertTrue(SettingsHub.isCompactBadgeValue("3 из 3"))
        assertTrue(SettingsHub.isCompactBadgeValue("Без VPN"))
        assertFalse(SettingsHub.isCompactBadgeValue(""))
        assertFalse(SettingsHub.isCompactBadgeValue("   "))
        assertFalse(SettingsHub.isCompactBadgeValue("Нужно включить кэш и сохранение лайков"))
    }

    @Test
    fun libraryAllTabsContainsAllSixAndKeepsCompatHelpers() {
        val all = LibraryPage.allTabs()
        assertEquals(6, all.size)
        assertEquals(LibraryPage.Tab.entries.toList(), all)
        assertEquals(4, LibraryPage.primaryTabs().size)
        assertEquals(2, LibraryPage.secondaryTabs().size)
        assertEquals(all, LibraryPage.primaryTabs() + LibraryPage.secondaryTabs())
    }
}
