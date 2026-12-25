package com.zagruzchik.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** Build 258: поиск без дублей, история без префиксов. */
class Build258Test {
    @Test fun searchKeyCollapsesCleanAndFeat() {
        val a = Track("Song (Clean)", "Artist feat. Guest")
        val b = Track("Song", "Artist")
        assertEquals(Match.searchKey(a), Match.searchKey(b))
    }

    @Test fun searchKeyKeepsRemixSeparate() {
        val a = Track("Song (Remix)", "Artist")
        val b = Track("Song", "Artist")
        assertNotEquals(Match.searchKey(a), Match.searchKey(b))
    }

    @Test fun recentPrefixesCollapse() {
        var list = emptyList<String>()
        for (q in listOf("met", "meta", "metallica")) list = RecentSearches.merge(list, q)
        assertEquals(listOf("metallica"), list)
    }

    @Test fun recentNormDedup() {
        val list = RecentSearches.merge(listOf("Кино!"), "кино")
        assertEquals(1, list.size)
    }
}
