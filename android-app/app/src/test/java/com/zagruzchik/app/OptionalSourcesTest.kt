package com.zagruzchik.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Опциональные источники: парсеры на синтетических примерах.
 * Живые сервисы здесь не дёргаем: форматы Audiomack/Mirlo/Dogmazic ещё
 * предстоит проверить вживую перед включением, IA и Subsonic — по спецификации.
 */
class OptionalSourcesTest {

    @Test fun audiomackParsesAndSkipsPreviewAndUrlless() {
        val json = """
            {"results":[
              {"title":"Song A","artist":{"name":"Artist A"},
               "stream_url":"https://a.example/stream.mp3","url":"https://a.example/page",
               "image":"https://a.example/img.jpg","duration":180},
              {"title":"Preview","artist":"B","is_preview":true,
               "stream_url":"https://b.example/preview.mp3"},
              {"title":"No Url","artist":"C"}
            ]}
        """.trimIndent()
        val list = OptionalSources.parseAudiomack(json)
        assertEquals(1, list.size)
        assertEquals("Song A", list[0].title)
        assertEquals("Artist A", list[0].artist)
        assertEquals("https://a.example/stream.mp3", list[0].streamUrl)
        assertEquals(180, list[0].durationSec)
    }

    @Test fun audiomackUrlNeedsOwnKey() {
        assertNull(OptionalSources.audiomackSearchUrl("beat", ""))
        assertNull(OptionalSources.audiomackSearchUrl("", "key"))
        val url = OptionalSources.audiomackSearchUrl("кино", "my key")
        assertTrue(url!!.startsWith("https://api.audiomack.com/v1/search?q="))
        assertTrue(url.contains("api_key=my+key"))
    }

    @Test fun mirloParsesRootArrayAndDurationText() {
        val json = """
            [{"title":"Track M","artistName":"Artist M",
              "streamUrl":"https://m.example/track.ogg","url":"https://m.example/page",
              "coverUrl":"https://m.example/cover.jpg","duration":"3:15"}]
        """.trimIndent()
        val list = OptionalSources.parseMirlo(json)
        assertEquals(1, list.size)
        assertEquals("Artist M", list[0].artist)
        assertEquals("https://m.example/track.ogg", list[0].streamUrl)
        assertEquals("https://m.example/page", list[0].pageUrl)
        assertEquals(195, list[0].durationSec)
        assertNull(OptionalSources.mirloSearchUrl("  "))
    }

    @Test fun dogmazicParsesJsonAndXml() {
        val fromJson = OptionalSources.parseDogmazic(
            """{"tracks":[{"title":"Track X","artist":"Artist X",
               "streamUrl":"https://x.example/s.mp3","duration":"03:15"}]}"""
        )
        assertEquals(1, fromJson.size)
        assertEquals(195, fromJson[0].durationSec)

        val xml = """
            <response>
              <track><title>Rock &amp; Roll</title><artist>Artist Y</artist>
                <url>https://y.example/song.flac</url><cover>https://y.example/c.jpg</cover>
                <duration>4:20</duration></track>
              <track><title>Only Page</title><artist>Z</artist>
                <url>https://z.example/page</url></track>
            </response>
        """.trimIndent()
        val fromXml = OptionalSources.parseDogmazic(xml)
        assertEquals(2, fromXml.size)
        assertEquals("Rock & Roll", fromXml[0].title)
        assertEquals("https://y.example/song.flac", fromXml[0].streamUrl)
        assertEquals(260, fromXml[0].durationSec)
        // URL без аудио-расширения честно считаем страницей, а не потоком.
        assertNull(fromXml[1].streamUrl)
        assertEquals("https://z.example/page", fromXml[1].pageUrl)
    }

    @Test fun internetArchiveSearchAndFiles() {
        val search = OptionalSources.parseInternetArchiveSearch(
            """{"response":{"docs":[
              {"identifier":"my album","title":"Album","creator":["A One","A Two"]}
            ]}}"""
        )
        assertEquals(1, search.size)
        assertEquals("A One, A Two", search[0].artist)
        assertEquals("https://archive.org/details/my%20album", search[0].pageUrl)
        assertNull(search[0].streamUrl)

        val files = OptionalSources.parseInternetArchiveFiles(
            "my album",
            """{"metadata":{"creator":"Album Artist"},"files":[
              {"name":"01 Song.mp3","title":"Song","length":"210.5"},
              {"name":"02.flac","length":"1:02:03"},
              {"name":"cover.jpg"},{"name":"notes.txt"},
              {"name":"03_preview.mp3","title":"Preview"}
            ]}"""
        )
        // Только полные mp3/flac: картинка, текст и preview отброшены.
        assertEquals(2, files.size)
        assertEquals("https://archive.org/download/my%20album/01%20Song.mp3", files[0].streamUrl)
        assertEquals("Album Artist", files[0].artist)
        assertEquals(210, files[0].durationSec)
        assertEquals(3723, files[1].durationSec)

        assertNull(OptionalSources.internetArchiveSearchUrl(""))
        assertTrue(OptionalSources.internetArchiveSearchUrl("jazz")!!.contains("mediatype"))
        assertEquals(
            "https://archive.org/metadata/my%20album",
            OptionalSources.internetArchiveMetadataUrl("my album"),
        )
    }

    @Test fun subsonicTokenMatchesSpecExample() {
        // Пример из спецификации Subsonic: пароль sesame, соль c19b2d.
        assertEquals(
            "26719a1196d2a940705a59634eb18eab",
            OptionalSources.subsonicToken("sesame", "c19b2d"),
        )
    }

    @Test fun openSubsonicUrlHasTokenNotPassword() {
        val url = OptionalSources.openSubsonicSearchUrl(
            "https://music.example.com/", "john", "secret", "abcd1234", "rock",
        )
        assertTrue(url!!.startsWith("https://music.example.com/rest/search3.view?query=rock&"))
        assertTrue(url.contains("t=" + OptionalSources.subsonicToken("secret", "abcd1234")))
        assertFalse(url.contains("secret"))
        assertNull(OptionalSources.openSubsonicSearchUrl("", "john", "secret", "s", "rock"))
        assertNull(OptionalSources.openSubsonicSearchUrl("ftp://x", "john", "secret", "s", "rock"))
    }

    @Test fun openSubsonicParsesSongs() {
        val json = """
            {"subsonic-response":{"status":"ok","searchResult3":{"song":[
              {"id":"123","title":"Test","artist":"Tester","duration":120,"coverArt":"cover123"},
              {"title":"No Id","artist":"Tester"}
            ]}}}
        """.trimIndent()
        val list = OptionalSources.parseOpenSubsonicSearch(
            json, "https://music.example.com/", "user", "pass", "salt",
        )
        assertEquals(1, list.size)
        assertTrue(list[0].streamUrl!!.startsWith("https://music.example.com/rest/stream.view?id=123&"))
        assertTrue(list[0].coverUrl!!.contains("/rest/getCoverArt.view?id=cover123&"))
        assertFalse(list[0].streamUrl!!.contains("pass"))
    }

    @Test fun garbageInputReturnsEmptyEverywhere() {
        assertTrue(OptionalSources.parseAudiomack("not json").isEmpty())
        assertTrue(OptionalSources.parseMirlo("").isEmpty())
        assertTrue(OptionalSources.parseDogmazic("<broken").isEmpty())
        assertTrue(OptionalSources.parseInternetArchiveSearch("{}").isEmpty())
        assertTrue(OptionalSources.parseInternetArchiveFiles("id", "[]").isEmpty())
        assertTrue(
            OptionalSources.parseOpenSubsonicSearch("", "https://s.example", "u", "p", "s").isEmpty()
        )
    }
}
