package com.zagruzchik.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Тесты российских/СНГ источников (build 260) на реальных HTML/JSON-фрагментах,
 * фильтрации превью (< 45 с и preview/sample/30s URL), детектора битрейта Http.detectAudioBitrate
 * и живых исправлений OptionalSources (Mirlo v1).
 */
class RuSources260Test {

    @Test
    fun muzmoParsesRealHtmlAndPrefersOriginalMusicOverCuts() {
        val html = """
            <div class="item-song ajax-item" id="song62724451">
              <table><tr>
                <td class="play" data-file="/get/cuts/ca/a4/caa4a859f5909d8c4d54469e467ab32d/62724451/Kino_-_Gruppa_krovi_b128f0d240.mp3" data-title="Кино - Группа крови" id="62724451"></td>
                <td class="artist-title"><a class="block" href="/info?id=62724451"><b>Кино</b><br />Группа крови</a></td>
              </tr></table>
            </div>
            <div class="item-song ajax-item" id="song80948428">
              <table><tr>
                <td class="play" data-file="/get/music/20260227/Kino_ilm_-_Gruppa_krovi_80948428.mp3" data-title="Кино Фильм - Группа крови" id="80948428"></td>
                <td class="artist-title"><a class="block" href="/info?id=80948428"><b>Кино Фильм</b><br />Группа крови</a></td>
              </tr></table>
            </div>
            <div class="item-song ajax-item" id="song99">
              <table><tr>
                <td class="play" data-file="/get/music/20260101/track_sample_30s.mp3" data-title="Bad - Sample" id="99"></td>
                <td class="artist-title"><a class="block" href="/info?id=99"><b>Bad</b><br />Sample</a></td>
              </tr></table>
            </div>
        """.trimIndent()

        val list = MuzmoSource.parseHtml(html)
        assertEquals(2, list.size)
        // Оригинальный /get/music/ обязан идти раньше /get/cuts/
        assertEquals("https://rux.muzmo.cc/get/music/20260227/Kino_ilm_-_Gruppa_krovi_80948428.mp3", list[0].url)
        assertEquals("Кино Фильм", list[0].artist)
        assertEquals("Группа крови", list[0].title)
        assertEquals("https://rux.muzmo.cc/get/cuts/ca/a4/caa4a859f5909d8c4d54469e467ab32d/62724451/Kino_-_Gruppa_krovi_b128f0d240.mp3", list[1].url)
        assertEquals(128, list[1].bitrate)
    }

    @Test
    fun lmusicParsesRealHtmlAndDropsDefaultCoverAndShortPreview() {
        val html = """
            <div class="c-card-mp3 js-item-mp3" data-mp3_id="23455" data-artist_name="Кино &amp; Виктор Цой" data-song_name="Группа крови" data-cover_url="https://s3.rs-cont.ru/ruscontent/media/lmusic.kz/images/cover/kino-viktor-tsoi-gruppa-krovi.jpeg" data-src_url="/api/stream/23455">
              <div class="c-card-mp3__duration hidden-600"> 04:44 </div>
            </div>
            <div class="c-card-mp3 js-item-mp3" data-mp3_id="34731" data-artist_name="КИНО" data-song_name="Группа крови" data-cover_url="https://s3.rs-cont.ru/ruscontent/media/lmusic.kz/default_images/song_cover.webp" data-src_url="/api/stream/34731">
              <div class="c-card-mp3__duration hidden-600"> 04:00 </div>
            </div>
            <div class="c-card-mp3 js-item-mp3" data-mp3_id="5" data-artist_name="X" data-song_name="Intro" data-cover_url="" data-src_url="/api/stream/5">
              <div class="c-card-mp3__duration hidden-600"> 00:25 </div>
            </div>
        """.trimIndent()

        val list = LmusicSource.parseHtml(html)
        assertEquals(2, list.size)
        assertEquals("Кино & Виктор Цой", list[0].artist)
        assertEquals("Группа крови", list[0].title)
        assertEquals("https://lmusic.kz/api/stream/23455", list[0].url)
        assertEquals(284, list[0].durationSec)
        assertTrue(list[0].cover!!.endsWith("kino-viktor-tsoi-gruppa-krovi.jpeg"))
        assertNull(list[1].cover)
    }

    @Test
    fun muzskyParsesRealHtmlAndSkipsPreviewUrl() {
        val html = """
            <div class="nl">
              <div class="nl-row"><span class="nl-num">1</span><div class="nl-play"><div data-id="https://dl.muzsky.net/?h=ABC123" duration-minute="" class="list-songs"></div></div><img class="nl-cover" src="https://yt3.googleusercontent.com/cover1=w200-h200" alt=""><a class="nl-info" href="/handler/kino/0"><span class="nl-name">Группа Крови</span><span class="nl-artist">Кино</span></a></div>
              <div class="nl-row"><span class="nl-num">2</span><div class="nl-play"><div data-id="https://dl.muzsky.net/preview/clip.mp3" duration-minute="" class="list-songs"></div></div><a class="nl-info"><span class="nl-name">Preview</span><span class="nl-artist">Bad</span></a></div>
            </div>
        """.trimIndent()

        val list = MuzskySource.parseHtml(html)
        assertEquals(1, list.size)
        assertEquals("Группа Крови", list[0].title)
        assertEquals("Кино", list[0].artist)
        assertEquals("https://dl.muzsky.net/?h=ABC123", list[0].url)
        assertEquals("https://yt3.googleusercontent.com/cover1=w200-h200", list[0].cover)
    }

    @Test
    fun hitplayerParsesRealHlsHtmlAndSkipsShortTracks() {
        val html = """
            <li class="track" data-id="1" data-audio="https://d5.hotplayer.ru/12cc985d/3d7d1bb6d4/track.m3u8">
              <div class="track__cover"><img src="https://img.hotplayer.ru/c1.jpg" alt="" /></div>
              <div class="track__info"><a class="track__title" href="/?dl=1">группа Кино</a><div class="track__artists"><a class="track__artist" href="/?s=a">Биограф34</a></div></div>
              <span class="track__duration">3:47</span>
            </li>
            <li class="track" data-id="2" data-audio="https://d5.hotplayer.ru/short.m3u8">
              <div class="track__info"><a class="track__title">ТикТок</a><a class="track__artist">Clip</a></div>
              <span class="track__duration">0:30</span>
            </li>
        """.trimIndent()

        val list = HitplayerSource.parseHtml(html)
        assertEquals(1, list.size)
        assertEquals("группа Кино", list[0].title)
        assertEquals("Биограф34", list[0].artist)
        assertEquals(227, list[0].durationSec)
        assertEquals("https://d5.hotplayer.ru/12cc985d/3d7d1bb6d4/track.m3u8", list[0].url)
        assertEquals("https://img.hotplayer.ru/c1.jpg", list[0].cover)
    }

    @Test
    fun existingSourcesFilterPreviews() {
        val hitHtml = """
            data-musmeta='{"title":"Full","artist":"Kino","url":"/get/music/1.mp3","img":""}'<div class="track__fulltime">04:44</div>
            data-musmeta='{"title":"Short","artist":"Kino","url":"/get/music/2.mp3","img":""}'<div class="track__fulltime">00:30</div>
            data-musmeta='{"title":"Sample","artist":"Kino","url":"/preview/3.mp3","img":""}'<div class="track__fulltime">03:00</div>
        """.trimIndent()
        val hit = HitmotopSource.parseHtml(hitHtml)
        assertEquals(1, hit.size)
        assertEquals("Full", hit[0].title)

        val zaycevJson = """
            {"trackIds":[1,2],"tracksInfo":{
              "1":{"track":"Переплетено","artistName":"Oxxxymiron","duration":"04:51","bitrate":320,"playbackEnabled":true},
              "2":{"track":"Snippet","artistName":"X","duration":"00:30","bitrate":320,"playbackEnabled":true}
            }}
        """.trimIndent()
        val zay = ZaycevSource.parseSearchJson(zaycevJson)
        assertEquals(1, zay.size)
        assertEquals(1L, zay[0].id)
    }

    @Test
    fun detectAudioBitrateRecognizesRealFormatsFake320AndHtml() {
        // HTML / ошибка антибота (включая 'failed to get file' от mp3party) -> -1
        assertEquals(-1, Http.detectAudioBitrate("<!DOCTYPE html><html>blocked".toByteArray(), 5000, 180))
        assertEquals(-1, Http.detectAudioBitrate("{\"error\":\"forbidden\"}".toByteArray(), 100, 180))
        assertEquals(-1, Http.detectAudioBitrate("failed to get file info".toByteArray(), 23, 180))

        // FLAC magic
        assertEquals(1000, Http.detectAudioBitrate("fLaC\u0000\u0000\u0000\u0022".toByteArray(), 0L, 0))
        // Ogg / OpusHead
        assertEquals(160, Http.detectAudioBitrate("OggS\u0000\u0002\u0000\u0000OpusHead".toByteArray(), 0L, 0))
        // M4A / ftyp
        assertEquals(256, Http.detectAudioBitrate("\u0000\u0000\u0000\u0018ftypM4A ".toByteArray(), 0L, 0))

        // MP3 с ID3v2-тегом (16 байт тега) + настоящий кадр MPEG1 Layer III 320 kbps (FF FB E0 00)
        val mp3WithId3 = ByteArray(40)
        mp3WithId3[0] = 'I'.code.toByte(); mp3WithId3[1] = 'D'.code.toByte(); mp3WithId3[2] = '3'.code.toByte()
        mp3WithId3[9] = 16 // syncsafe размер тега = 16 -> фрейм на смещении 26
        mp3WithId3[26] = 0xFF.toByte(); mp3WithId3[27] = 0xFB.toByte(); mp3WithId3[28] = 0xE0.toByte()
        assertEquals(320, Http.detectAudioBitrate(mp3WithId3, 0L, 0))

        // Фейковый 320: фрейм заявляет 320, но размер 2.88 МБ на 180 с = 128 kbps -> верим размеру!
        assertEquals(128, Http.detectAudioBitrate(mp3WithId3, 2_880_000L, 180))

        // Большой ID3v2 (> 8 КБ, как на ru.hitmos.site: 87040 байт) -> не падает и оценивает по размеру
        val hugeId3 = ByteArray(64)
        hugeId3[0] = 'I'.code.toByte(); hugeId3[1] = 'D'.code.toByte(); hugeId3[2] = '3'.code.toByte()
        hugeId3[7] = 5 // size = 5 * 16384 = 81920 > 64
        assertEquals(192, Http.detectAudioBitrate(hugeId3, 5_843_719L, 240))
    }

    @Test
    fun optionalSourcesMirloV1FixAndPreviewSkip() {
        val url = OptionalSources.mirloSearchUrl("jazz")
        assertEquals("https://mirlo.space/v1/tracks?search=jazz", url)
        assertFalse(url!!.contains("/api/v1/"))

        val mirloJson = """
            {"results":[
              {"id":74,"title":"Preview Track","isPreview":true,"metadata":{"duration":187},"trackArtists":[{"artistName":"MOWUKIS"}],"streamUrl":"https://cdn.mirlo.space/1.mp3"},
              {"id":75,"title":"Full Track","isPreview":false,"metadata":{"duration":215},"trackArtists":[{"artistName":"Real Artist"}],"streamUrl":"https://cdn.mirlo.space/2.mp3"}
            ]}
        """.trimIndent()
        val parsed = OptionalSources.parseMirlo(mirloJson)
        assertEquals(1, parsed.size)
        assertEquals("Full Track", parsed[0].title)
        assertEquals("Real Artist", parsed[0].artist)
        assertEquals(215, parsed[0].durationSec)
    }

    @Test
    fun httpVpnBypassAndRefererCoverNewRuSources() {
        for (u in listOf(
            "https://rux.muzmo.cc/search?q=test",
            "https://nc3.mzmdl.com/n1/get/music/1.mp3",
            "https://lmusic.kz/api/stream/23455",
            "https://muzsky.net/search/test",
            "https://st.muzstorage.org/a/1.mp3",
            "https://box.hitplayer.ru/?s=test",
        )) {
            assertTrue("Ожидался обход VPN для $u", Http.shouldBypassVpn(u))
            assertTrue("Ожидался Referer для $u", Http.refererFor(u) != null)
        }
    }
}
