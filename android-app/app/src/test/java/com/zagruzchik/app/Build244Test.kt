package com.zagruzchik.app

import org.junit.Assert.assertEquals
import org.junit.Test

/** Популярное в карточке исполнителя: порядок по популярности, без рандома и дублей. */
class Build244Test {
    @Test fun popularSortedByRankNotResponseOrder() {
        val list = listOf(
            Track("Случайная", "Кино", popularity = 10),
            Track("Группа крови", "Кино", popularity = 900),
            Track("Звезда по имени Солнце", "Кино", popularity = 800),
            Track("Группа крови", "Кино", explicit = true, popularity = 850),
            Track("Чужая", "Другой", popularity = 999),
        )
        val top = Catalog.popularOrder(list, "Кино")
        assertEquals(listOf("Группа крови", "Звезда по имени Солнце", "Случайная"), top.map { it.title })
        assertEquals(true, top[0].explicit)
    }

    @Test fun yandexOrderWinsDeezerFillsCover() {
        val yandex = listOf(Track("Хит", "Артист"), Track("Второй", "Артист"))
        val deezer = listOf(
            Track("Второй", "Артист", cover = "c2", popularity = 999),
            Track("Хит", "Артист", cover = "c1", preview = "p", popularity = 1),
        )
        val merged = Catalog.mergePopular(yandex, deezer)
        assertEquals(listOf("Хит", "Второй"), merged.map { it.title })
        assertEquals("c1", merged[0].cover)
        assertEquals("p", merged[0].preview)
    }
}
