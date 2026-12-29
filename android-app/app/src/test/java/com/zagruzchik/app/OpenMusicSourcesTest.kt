package com.zagruzchik.app

import java.util.concurrent.CompletableFuture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenMusicSourcesTest {
    @Test
    fun unresolvedFirstCandidateDoesNotHoldUpReadyStream() {
        val workers = java.util.concurrent.Executors.newFixedThreadPool(2)
        val waiter = java.util.concurrent.Executors.newSingleThreadExecutor()
        val gate = java.util.concurrent.CountDownLatch(1)
        val ready = StreamInfo("https://example.org/song.mp3", "", "Openverse", null, "Song")
        try {
            val completed = java.util.concurrent.ExecutorCompletionService<StreamInfo?>(workers)
            completed.submit(java.util.concurrent.Callable<StreamInfo?> { gate.await(); null })
            completed.submit(java.util.concurrent.Callable<StreamInfo?> { ready })
            val selected = waiter.submit(java.util.concurrent.Callable { Streams.firstReadyStream(completed, 2) })
            assertEquals(ready, selected.get(2, java.util.concurrent.TimeUnit.SECONDS))
        } finally {
            gate.countDown()
            waiter.shutdownNow()
            workers.shutdownNow()
        }
    }

    @Test
    fun confirmedFlacWinsForTheSameVersion() {
        val lossy = StreamInfo("https://example.org/song.mp3", "", "Preferred", null, "Song")
        val flac = StreamInfo("https://example.org/opaque", "", "Openverse · FLAC", null, "Song",
            confirmedFlac = Http.AudioProbe("audio/x-flac", 0).isFlac)

        val selected = Streams.awaitStream(
            started = System.currentTimeMillis(),
            graceMs = 0,
            fastPriority = listOf(CompletableFuture.completedFuture<StreamInfo?>(lossy)),
            fallback = listOf(CompletableFuture.completedFuture<StreamInfo?>(flac)),
            wanted = Track("Song", "Artist"),
        )

        assertEquals(flac, selected)
    }

    @Test
    fun bandcampSearchKeepsPublicTrackPages() {
        val results = WebSearch.parseBandcamp(
            """
            <ul>
                <li class="searchresult">
                    <div class="heading"><a href="https://artist.bandcamp.com/track/song?from=search">Song</a></div>
                    <div class="subhead">from Album by Artist</div>
                </li>
                <li class="searchresult">
                    <div class="heading"><a href="https://artist.bandcamp.com/album/album">Album</a></div>
                </li>
                <li class="searchresult">
                    <div class="heading"><a href="https://artist.bandcamp.com.example.org/track/fake">Fake</a></div>
                </li>
            </ul>
            """.trimIndent()
        )

        assertEquals(1, results.size)
        assertEquals("https://artist.bandcamp.com/track/song", results.single().url)
        assertEquals("Artist", results.single().artist)
    }

    @Test
    fun openverseKeepsOriginalRecordingAndLosslessAlternative() {
        val results = WebSearch.parseOpenverse(
            """
            {"results":[
                {"title":"Song","creator":"Artist","provider":"jamendo","license":"by",
                 "foreign_landing_url":"https://www.jamendo.com/track/1",
                 "url":"https://example.org/song.mp3","filetype":"mp3","duration":175000,
                 "alt_files":[{"url":"https://example.org/song.flac","filetype":"flac"}]},
                {"title":"Missing license","foreign_landing_url":"https://example.org/track/2",
                 "url":"https://example.org/other.mp3","filetype":"mp3"}
            ]}
            """.trimIndent()
        )

        assertEquals(listOf("Openverse / Jamendo · MP3", "Openverse / Jamendo · FLAC"), results.map { it.source })
        assertEquals(175, results.first().duration)
        assertEquals("https://www.jamendo.com/track/1", results.last().pageUrl)
    }

    @Test
    fun matchingVersionBeatsPriorityRemix() {
        val remix = StreamInfo("https://example.org/remix.flac", "", "Preferred", null, "Song (Remix)")
        val original = StreamInfo("https://example.org/song.mp3", "", "Openverse", null, "Song")

        val selected = Streams.awaitStream(
            started = System.currentTimeMillis(),
            graceMs = 0,
            fastPriority = listOf(CompletableFuture.completedFuture<StreamInfo?>(remix)),
            fallback = listOf(CompletableFuture.completedFuture<StreamInfo?>(original)),
            wanted = Track("Song", "Artist"),
        )

        assertEquals(original, selected)
    }

    @Test
    fun providerPriorityFollowsDanilOrder() {
        // При равном качестве звука порядок такой:
        // Hitmotop выше Muzofond, Muzofond выше SoundCloud, LightAudio ниже всех.
        assertTrue(Streams.providerWeight("Hitmotop") > Streams.providerWeight("Muzofond"))
        assertTrue(Streams.providerWeight("Muzofond") > Streams.providerWeight("SoundCloud"))
        assertTrue(Streams.providerWeight("SoundCloud") > Streams.providerWeight("Zaycev"))
        assertTrue(Streams.providerWeight("Audius") > Streams.providerWeight("Jamendo"))
        assertTrue(Streams.providerWeight("Jamendo") > Streams.providerWeight("LightAudio"))
        // Подпись с форматом («Hitmotop · MP3») даёт тот же вес, что и чистое имя.
        assertEquals(Streams.providerWeight("Hitmotop"), Streams.providerWeight("Hitmotop · MP3"))
    }

    @Test
    fun deadWithoutVpnDeferredButPrioritiesUnchanged() {
        // Аудит 2026-12-20: без VPN мертвы/ограничены — уходят во второй проход, не удаляются.
        for (name in listOf("YouTube", "YouTube Music", "SoundCloud", "JioSaavn", "Dailymotion", "Internet Archive"))
            assertTrue(name, name in Streams.needsVpnInRussia)
        // Русские живые и приоритетные Danil в первом проходе без VPN.
        for (name in listOf("Hitmotop", "Muzofond", "Zaycev", "VK", "Telegram", "LightAudio", "Rutube", "PROMODJ"))
            assertTrue(name, name !in Streams.needsVpnInRussia)
        assertEquals(listOf("Rutube", "PROMODJ", "Википедия RU"), Streams.russianSpareFirst)
    }

    @Test
    fun artistMemoryBlocksAfterThreeBrokenResults() {
        VpnSourceMemory.resetForTests()
        val t0 = 1_000_000L
        repeat(VpnSourceMemory.ARTIST_FAIL_LIMIT - 1) { VpnSourceMemory.recordArtistFailure(null, "Кино", "Hitmotop", t0 + it) }
        assertTrue(!VpnSourceMemory.isArtistBlocked("Кино", "Hitmotop", t0 + 10))
        VpnSourceMemory.recordArtistFailure(null, "Кино", "Hitmotop", t0 + VpnSourceMemory.ARTIST_FAIL_LIMIT)
        assertTrue(VpnSourceMemory.isArtistBlocked("Кино", "Hitmotop", t0 + 10))
        // Другой артист и другой источник не страдают.
        assertTrue(!VpnSourceMemory.isArtistBlocked("Ария", "Hitmotop", t0 + 10))
        assertTrue(!VpnSourceMemory.isArtistBlocked("Кино", "Muzofond", t0 + 10))
        // Успех сбрасывает серию, пауза не вечная.
        VpnSourceMemory.recordArtistSuccess(null, "Кино", "Hitmotop")
        assertTrue(!VpnSourceMemory.isArtistBlocked("Кино", "Hitmotop", t0 + 10))
        VpnSourceMemory.resetForTests()
    }

    @Test
    fun jamendoParserKeepsPlayableTracks() {
        val results = JamendoSource.parseSearchJson(
            """
            {"headers":{"status":"success"},"results":[
                {"id":"123","name":"Song","duration":175,"artist_name":"Artist",
                 "audio":"https://example.org/song.mp3","album_image":"https://example.org/cover.jpg"},
                {"id":"","name":"No id","duration":10,"artist_name":"Artist",
                 "audio":"https://example.org/other.mp3"},
                {"id":"124","name":"No audio","duration":10,"artist_name":"Artist","audio":""}
            ]}
            """.trimIndent()
        )

        assertEquals(1, results.size)
        assertEquals("Song", results.single().title)
        assertEquals("Artist", results.single().artist)
        assertEquals(175, results.single().durationSec)
        assertEquals("https://example.org/song.mp3", results.single().url)
        assertEquals("Jamendo", results.single().source)
    }

    @Test
    fun newSourcesWeightsBelowSoundCloudAboveLightAudio() {
        // Все новые источники ниже SoundCloud и выше LightAudio. Превью-источников в списке нет.
        val names = listOf("Incompetech", "Europeana", "PixabayMusic", "PeerTube",
            "RadioBrowser", "SomaFM", "NTS", "Newgrounds", "OC ReMix", "Library of Congress")
        for (name in names) {
            assertTrue(name, Streams.providerWeight(name) < Streams.providerWeight("SoundCloud"))
            assertTrue(name, Streams.providerWeight(name) > Streams.providerWeight("LightAudio"))
        }
    }

    @Test
    fun noPreviewSourcesRegistered() {
        // Правило Danil: превью-треки не добавляем вообще, только полные.
        for (name in listOf("DeezerPreview", "ApplePreview", "Magnatune")) {
            assertTrue(name, name !in Streams.providerPriority)
        }
    }

    @Test
    fun incompetechCatalogSearchFindsByWords() {
        val results = IncompetechSource.parseCatalogJson(
            """[{"title":"Carefree","filename":"Carefree.mp3","length":"00:03:28",
                "description":"Light and happy","feel":"Calm"},
                {"title":"Dark Times","filename":"Dark Times.mp3","length":"00:02:00",
                "description":"Scary","feel":"Dark"}]""",
            "carefree",
        )
        assertEquals(1, results.size)
        assertEquals(208, results.single().durationSec)
        assertTrue(results.single().url.endsWith("Carefree.mp3"))
    }

    @Test
    fun peerTubeParserKeepsUuidUntilFileResolved() {
        val results = PeerTubeSource.parseSearchJson(
            """{"data":[{"name":"Live Song","uuid":"abc-123","duration":273,
                "account":{"name":"band","displayName":"The Band"}}]}"""
        )
        assertEquals(1, results.size)
        assertEquals("abc-123", results.single().url)
        assertEquals("The Band", results.single().artist)
    }

    @Test
    fun radioBrowserParserKeepsStations() {
        val results = RadioBrowserSource.parseSearchJson(
            """[{"name":"Jazz FM","url_resolved":"https://example.org/stream.mp3",
                "tags":"jazz,smooth","bitrate":128,"favicon":"https://example.org/logo.png"},
                {"name":"Broken","url_resolved":""}]"""
        )
        assertEquals(1, results.size)
        assertEquals(128, results.single().bitrateKbps)
        assertEquals(0, results.single().durationSec)
    }

    @Test
    fun somaFmParserFiltersByGenreWords() {
        val results = SomaFmSource.parseChannelsJson(
            """{"channels":[
                {"id":"groovesalad","title":"Groove Salad","genre":"ambient",
                 "description":"chilled ambient beats","image":"https://example.org/i.png",
                 "lastPlaying":"Artist - Song"},
                {"id":"metal","title":"Metal Detector","genre":"metal","description":"loud"}]}""",
            "ambient",
        )
        assertEquals(1, results.size)
        assertEquals("https://ice1.somafm.com/groovesalad-128-mp3", results.single().url)
    }

    @Test
    fun europeanaParserKeepsDirectFiles() {
        val results = EuropeanaSource.parseSearchJson(
            """{"items":[{"title":["Old Song"],"dcCreator":["Singer"],
                "edmIsShownBy":["https://example.org/song.mp3"],
                "edmPreview":["https://example.org/c.jpg"]},
                {"title":["No file"],"edmIsShownBy":[]}]}"""
        )
        assertEquals(1, results.size)
        assertEquals("Singer", results.single().artist)
    }

    @Test
    fun pixabayParserToleratesFieldNames() {
        val results = PixabayMusicSource.parseSearchJson(
            """{"hits":[{"title":"Calm Piano","duration":120,"user":"composer",
                "audio":"https://example.org/song.mp3"}]}"""
        )
        assertEquals(1, results.size)
        assertEquals(120, results.single().durationSec)
    }

    @Test
    fun ntsParserFiltersByWords() {
        val results = NtsMixtapesSource.parseMixtapesJson(
            """{"results":[
                {"title":"Jazz Hands","subtitle":"smooth jazz","description":"",
                 "audio_stream_endpoint":"https://example.org/jazz"},
                {"title":"Techno Time","subtitle":"club","description":"",
                 "audio_stream_endpoint":"https://example.org/techno"}]}""",
            "jazz",
        )
        assertEquals(1, results.size)
        assertEquals("Jazz Hands", results.single().title)
    }

    @Test
    fun newgroundsParserKeepsFullTracks() {
        val results = NewgroundsSource.parseSearchHtml(
            """
            <a href="https://www.newgrounds.com/audio/listen/1158273" class="item-audiosubmission " title="chilly chill">
            <div>by <strong>wondered</strong></div></a>
            <a href="https://www.newgrounds.com/audio/listen/1158273" title="chilly chill">
            <div>by <strong>wondered</strong></div></a>
            """.trimIndent()
        )
        assertEquals(1, results.size)
        assertEquals("chilly chill", results.single().title)
        assertEquals("wondered", results.single().artist)
        assertEquals("https://www.newgrounds.com/audio/download/1158273", results.single().url)
    }

    @Test
    fun libraryOfCongressParserKeepsDirectMp3() {
        val results = LibraryOfCongressSource.parseSearchJson(
            """{"results":[
                {"title":"Prelude in C sharp minor","item":{"contributors":["Rachmaninoff, Sergei"]},
                 "resources":[{"media":"https://tile.loc.gov/example/full/default.mp3",
                               "image":"https://tile.loc.gov/cover.jpg"}]},
                {"title":"No file","resources":[]}]}"""
        )
        assertEquals(1, results.size)
        assertEquals("Rachmaninoff, Sergei", results.single().artist)
        assertTrue(results.single().url.endsWith(".mp3"))
    }

    @Test
    fun ocRemixParsersFindIdAndMp3() {
        val found = OcRemixSource.parseSearchHtml(
            """<a href="/remix/OCR01452" title="ReMix: Chrono Trigger 'At the End of All Things' ">x</a>"""
        )
        assertEquals(listOf("OCR01452" to "Chrono Trigger 'At the End of All Things'"), found)
        val mp3 = OcRemixSource.parseTrackPageMp3(
            """<a href="https://ocremix.org/files/music/remixes/Chrono_Trigger_At_the_End_of_All_Things_OC_ReMix.mp3">mp3</a>"""
        )
        assertTrue(mp3!!.endsWith("_OC_ReMix.mp3"))
    }
}
