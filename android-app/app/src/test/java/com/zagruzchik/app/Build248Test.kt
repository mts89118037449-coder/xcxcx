package com.zagruzchik.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Сборка 248, ночной план: серые источники гейтятся реестром, недавние запросы
 * не плодят дубли, LightAudio по-прежнему идёт через seekable-прокси.
 */
class Build248Test {
    @Test fun greySourceNamesMapToModules() {
        assertEquals(GreyModules.YOUTUBE_MUSIC, GreyModules.idForSourceName("YouTube Music"))
        assertEquals(GreyModules.YOUTUBE_MUSIC, GreyModules.idForSourceName("YouTube"))
        assertEquals(GreyModules.SOUNDCLOUD, GreyModules.idForSourceName("SoundCloud"))
        assertEquals(GreyModules.JIOSAAVN_GAANA, GreyModules.idForSourceName("JioSaavn"))
        assertEquals(GreyModules.LYRICS_GREY, GreyModules.idForSourceName("Genius"))
        // Чистые источники серыми не считаются и не гейтятся.
        assertNull(GreyModules.idForSourceName("Hitmotop"))
        assertNull(GreyModules.idForSourceName("LightAudio"))
        assertNull(GreyModules.idForSourceName("LRCLIB"))
    }

    @Test fun greySourceWithoutContextIsOff() {
        // Без явного включения пользователем серый источник недоступен.
        assertFalse(GreyModules.isSourceEnabled(null, "SoundCloud"))
        assertTrue(GreyModules.isSourceEnabled(null, "Hitmotop"))
    }

    @Test fun recentSearchesMerge() {
        val merged = RecentSearches.merge(listOf("кино", "ария"), "Кино")
        assertEquals(listOf("Кино", "ария"), merged)
        assertEquals(listOf("ария"), RecentSearches.merge(listOf("ария"), "я"))
        val many = (1..20).map { "запрос $it" }
        assertEquals(6, RecentSearches.merge(many, "новый запрос").size)
    }

    @Test fun lightAudioStillSeekableProxy() {
        assertTrue(SeekableStreamDataSource.needsSeekableProxy("https://storage6.lightaudio.ru/dm/track.mp3"))
        assertTrue(SeekableStreamDataSource.needsSeekableProxy("https://rus.hitmotop.com/get/music/1.mp3"))
        assertFalse(SeekableStreamDataSource.needsSeekableProxy("https://example.com/track.mp3"))
    }
}
