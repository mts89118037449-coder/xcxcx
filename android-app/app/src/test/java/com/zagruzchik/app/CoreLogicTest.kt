package com.zagruzchik.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreLogicTest {
    @Test fun languageEquivalentVersionsAreAllowed() {
        assertTrue(TrackMatcher.sameVersion("Лето (Remix)", "Лето — Ремикс"))
        assertFalse(TrackMatcher.sameVersion("Лето", "Лето (Cover)"))
        assertFalse(TrackMatcher.sameVersion("Лето", "Лето (Sped Up)"))
    }

    @Test fun dailyMixWeightsAreBounded() {
        assertEquals(1.0, Taste.mixScore(1.0, 12.0, 1.0, 1.0, 1.0), 0.00001)
        assertEquals(0.10, Taste.mixScore(0.0, 0.0, 0.0, 0.0, 1.0), 0.00001)
        assertTrue(Taste.mixScore(1.0, 0.0, 0.0, 0.0, 0.0) > Taste.mixScore(0.0, 0.0, 1.0, 0.0, 0.0))
    }
    @Test fun listImportIgnoresLinksAndDuplicates() {
        val rows = VkLoginActivity.parseSongs("Артист — Трек\nАртист - Трек\nhttps://example.org - Song\nСтрока")
        assertEquals("Трек", rows.single().title)
    }
    @Test fun excludingRemixDoesNotExcludeOriginal() {
        assertFalse(Taste.exclusionKey(Track("Лето (Remix)", "Группа"), true) ==
            Taste.exclusionKey(Track("Лето", "Группа"), true))
    }

    @Test fun promoDjOnlyUsesPublishedDownloadsAndMatchesDuration() {
        val html = """<div class="title"><a class="invert" href="https://promodj.com/band/tracks/123/song">Группа - Лето</a></div>
            <span class="player_standard_tool__time">3:23</span>
            <a class="player_standard_tool__downloads" href="https://promodj.com/download/123/song.mp3">10</a>
            <a class="player_standard_tool__bitrate">320</a>"""
        fun parse(value: String) = WebSearch.parsePromoDj(org.json.JSONObject().put("results",
            org.json.JSONArray().put(org.json.JSONObject().put("kind", "file").put("kindID", "123").put("html", value))).toString())
        val item = parse(html).single()
        assertEquals("Лето", item.title)
        assertEquals("Группа", item.artist)
        assertEquals(203, item.duration)
        assertTrue(item.direct)
        assertTrue(WebSearch.fitsPromoDj(Track("Лето", "Группа", 201), item))
        assertFalse(WebSearch.fitsPromoDj(Track("Лето", "Группа", 201), item.copy(duration = 3600)))
        assertTrue(parse(html.replace("/download/", "/source/")).isEmpty())
    }

    @Test fun vkLibraryKeepsMetadataWithoutDirectAudio() {
        val rows = VkSource.parseApiSearch("""{"response":{"count":1,"items":[{"id":88,"owner_id":5,"artist":"Артист","title":"Трек","duration":210}]}}""")
        assertEquals("Трек", rows.single().title)
        assertEquals(210, rows.single().durationSec)
    }

    @Test fun equivalentReleaseLabelsKeepRemixesDistinct() {
        val song = ReleaseRadar.dedupeKey("Алёна", "Трек")
        assertEquals(song, ReleaseRadar.dedupeKey(" АЛЕНА ", "Трек – Single"))
        assertEquals(song, ReleaseRadar.dedupeKey("Алёна", "Трек (EP)"))
        assertFalse(song == ReleaseRadar.dedupeKey("Алёна", "Трек (Remix)"))
    }

    @Test fun oldLikesFadeUnlessRecentlyPlayed() {
        assertTrue(Taste.affinityWeight(120, false) < 0.1)
        assertEquals(1.0, Taste.affinityWeight(120, true), 0.0)
    }

    @Test fun onlyCurrentFavoriteReleasesReachCenter() {
        fun release(name: String, date: String) = ReleaseRadar.ReleaseItem("Song", name, null, date, Track("Song", name))
        val valid = release("Artist", "2026-12-10")
        val items = listOf(valid, release("Artist", "2026-12-15"), release("Other", "2026-12-10"), release("Artist", "2026-01-01"))
        assertEquals(listOf(valid), ReleaseRadar.recentFavorites(items, setOf("artist"), "2026-12-06", "2026-12-12"))
    }


    @Test
    fun consecutiveSkipsMovePastUnpreparedTracks() {
        val first = Playback.nextUnpreparedIndex(3, null, 8)
        val second = Playback.nextUnpreparedIndex(3, first, 8)
        assertEquals(3, first)
        assertEquals(4, second)
        assertEquals(5, Playback.nextUnpreparedIndex(3, second, 8))
        assertEquals(8, Playback.nextUnpreparedIndex(7, 8, 8))
        assertNull(Playback.nextUnpreparedIndex(9, null, 8))
    }

    @Test
    fun requestedRecordingKeepsItsEditionAndCacheKey() {
        val original = Track("Northern Lights", "Artist", 180)
        val remix = original.copy(title = "Northern Lights (Remix)")
        val clean = original.copy(title = "Northern Lights (Clean)")
        assertNull(Match.score(remix, original.title, original.artist, 180))
        assertNull(Match.score(clean, original.title, original.artist, 180))
        assertNull(Match.score(original, "Northern Lights (Preview)", original.artist, 180))
        assertTrue((Match.score(remix, remix.title, remix.artist, 180) ?: -1) >= 0)
        assertTrue(Match.streamKey(original) != Match.streamKey(remix))
        assertTrue(Match.streamKey(original) != Match.streamKey(clean))
        assertEquals("northern lights|artist", Match.streamKey(original))
    }

    @Test
    fun shorterSourceStartsAtBeginningRatherThanSkippingTrack() {
        assertEquals(80_000L, Playback.sourceResumePosition(80_000L, 180_000L))
        assertEquals(0L, Playback.sourceResumePosition(80_000L, 72_000L))
        assertEquals(0L, Playback.sourceResumePosition(80_000L, 81_000L))
        assertEquals(0L, Playback.sourceResumePosition(80_000L, -1L))
    }


    @Test
    fun portableProfileDoesNotAcceptDeviceOrCredentialLinks() {
        assertEquals("https://example.com/song.mp3", ProfileBackup.publicUrl("https://example.com/song.mp3"))
        assertNull(ProfileBackup.publicUrl("content://music/local/12"))
        assertNull(ProfileBackup.publicUrl("https://user:password@example.com/song"))
        assertNull(ProfileBackup.publicUrl("http://127.0.0.1:8800/song"))
    }


    @Test
    fun stallRecoveryKeepsPausedAndPreviewTracks() {
        assertTrue(Playback.shouldRecoverStall(true, false, 0))
        assertTrue(!Playback.shouldRecoverStall(false, false, 0))
        assertTrue(!Playback.shouldRecoverStall(true, true, 0))
        assertTrue(!Playback.shouldRecoverStall(true, false, 1200))
    }


    @Test
    fun telegramPublicPostAndAudio() {
        assertEquals("https://t.me/music_channel/42", PublicTelegram.canonical("https://t.me/s/music_channel/42?embed=1"))
        assertNull(PublicTelegram.canonical("https://t.me/c/12345/42"))
        assertNull(PublicTelegram.canonical("https://example.com/music_channel/42"))
        val html = """<audio src="//cdn4.telesco.pe/file/track.mp3?a=1&amp;b=2"></audio>"""
        assertEquals("https://cdn4.telesco.pe/file/track.mp3?a=1&b=2", PublicTelegram.audioUrl(html))
        assertNull(PublicTelegram.audioUrl("""<audio src="https://example.com/track.mp3"></audio>"""))
    }

    @Test
    fun protectsPeaksOnlyWhenBoosting() {
        assertEquals(0f, AudioFx.headroom(floatArrayOf(-2f, -1f), 0), 0.01f)
        assertEquals(4.35f, AudioFx.headroom(floatArrayOf(-2f, 6f), 500), 0.01f)
    }

    @Test
    fun explicitTrackRejectsMarkedCleanEdition() {
        val original = Track("A Night in the City", "Artist", 180, explicit = true)
        assertNull(Match.score(original, "A Night in the City (Clean)", "Artist", 180))
        assertTrue((Match.score(original, "A Night in the City (Uncensored)", "Artist", 180) ?: -1) >= 0)
    }


    @Test
    fun matchNormAndBase() {
        assertEquals("елка прованс", Match.norm("Ёлка — Прованс!"))
        assertEquals("еще один день 2025", Match.norm("Ещё один день (2025)"))
        assertEquals("еще один день", Match.base("Ещё один день (2025)"))
        assertEquals("moonlight on the river", Match.base("Moonlight on the River (Official Audio)"))
        assertEquals("kahlil gibran", Match.base("Kahlil Gibran – Single Version"))
        assertEquals("ждать ее", Match.base("Ждать её (feat. Кто-то) [Remix]"))
        assertEquals("темная ночь", Match.base("Тёмная ночь [Live] ft. Кто-то"))
    }

    @Test
    fun matchScoreAndVersionPenalty() {
        val src = Track("Ждать её", "Playingtheangel", 185)
        assertTrue((Match.score(src, "Ждать ее", "Playingtheangel", 185) ?: 0) > 0)
        assertNull(Match.score(src, "Ждать ее (Slowed + Reverb)", "Other", 185))
        assertTrue(Match.versionPenaltyWords("Song (Original Mix)", "Song").isEmpty())
        assertTrue(Match.versionPenaltyWords("Song (Remix)", "Song").isNotEmpty())
    }

    @Test
    fun hitmotopParseHtml() {
        val html = """
            <div data-musmeta='{"url":"https://rus.hitmotop.com/get/music/1.mp3","title":"Ждать ее","artist":"Playingtheangel","img":"https://rus.hitmotop.com/covers/1.jpg"}'>
                <div class="track__fulltime">03:05</div>
            </div>
        """.trimIndent()
        val res = HitmotopSource.parseHtml(html)
        assertEquals(1, res.size)
        assertEquals("Ждать ее", res[0].title)
        assertEquals("Playingtheangel", res[0].artist)
        assertEquals(185, res[0].durationSec)
        assertEquals("https://rus.hitmotop.com/get/music/1.mp3", res[0].url)
    }

    @Test
    fun hearthisParseJson() {
        val json = """
            [
              {
                "title": "Moonlight on the River",
                "stream_url": "https://hearthis.at/stream/123.mp3",
                "duration": "240",
                "playback_count": "1500",
                "artwork_url": "https://hearthis.at/art/123.jpg",
                "user": {"username": "Mac DeMarco"}
              }
            ]
        """.trimIndent()
        val res = HearthisSource.parseJson(json)
        assertEquals(1, res.size)
        assertEquals("Moonlight on the River", res[0].title)
        assertEquals("Mac DeMarco", res[0].artist)
        assertEquals(240, res[0].durationSec)
        assertEquals(1500L, res[0].views)
    }

    @Test
    fun streamsBlacklistAndBreaker() {
        val url = "https://example.com/test-track-${System.nanoTime()}.mp3"
        assertTrue(!Streams.isBlacklisted(url))
        Streams.blacklist("direct:$url")
        assertTrue(Streams.isBlacklisted(url))
        assertTrue(Streams.isBlacklisted("direct:$url"))

        val b = Streams.Breaker()
        assertTrue(!b.open)
        b.fail()
        assertTrue(!b.open)
        b.ok()
        b.fail()
        assertTrue(!b.open)
        b.fail()
        assertTrue(b.open)
    }

    @Test
    fun zaycevParseAndWebRelevance() {
        val json = """
            {
              "trackIds": [101, 102],
              "tracksInfo": {
                "101": {"playbackEnabled": true, "track": "Ждать её", "artistName": "Playingtheangel", "duration": "03:05", "bitrate": 320, "imageJpg": "//cdn.zaycev.net/101.jpg", "explicit": true},
                "102": {"playbackEnabled": false, "track": "Blocked", "artistName": "X", "duration": "02:00", "bitrate": 128}
              }
            }
        """.trimIndent()
        val z = ZaycevSource.parseSearchJson(json)
        assertEquals(1, z.size)
        assertEquals(101L, z[0].id)
        assertEquals(185, z[0].durationSec)
        assertEquals(320, z[0].bitrate)
        assertEquals("https://cdn.zaycev.net/101.jpg", z[0].cover)
        assertTrue(z[0].explicit)

        // Translit & lookalike matching
        val src = Track("Метеоритный дождь", "Скриптонит", 200)
        assertTrue((Match.score(src, "Meteoritnyj dozhd", "Skriptonit", 200) ?: 0) > 0)
        assertNull(Match.score(src, "Метеоритный дождь", "Скриптонит", 30))

        val orig = WebResult("https://a/1.mp3", "Kahlil Gibran", "STRFKR", 220, "Hearthis", views = 10000)
        val remix = WebResult("https://a/2.mp3", "Kahlil Gibran (Remix)", "STRFKR", 220, "Hearthis", views = 100)
        assertTrue(WebSearch.relevance("STRFKR Kahlil Gibran", orig) > WebSearch.relevance("STRFKR Kahlil Gibran", remix))
    }

    @Test
    fun awaitStreamPriorityOverFallback() {
        val pool = java.util.concurrent.Executors.newFixedThreadPool(4)
        try {
            val ytmStream = StreamInfo("https://yt/1", "https://yt/1", "YouTube Music", null, "Song")
            val hitStream = StreamInfo("https://hm/1.mp3", "https://hm/1.mp3", "Hitmotop · MP3", null, "Song")

            // 1) Fallback finishes in 10ms, priority (ytm) finishes in 120ms (< graceMs 600ms) -> priority wins
            val fHit1 = pool.submit<StreamInfo?> { Thread.sleep(10); hitStream }
            val fYtm1 = pool.submit<StreamInfo?> { Thread.sleep(120); ytmStream }
            val picked1 = Streams.awaitStream(System.currentTimeMillis(), graceMs = 600L, fastPriority = listOf(fYtm1), fallback = listOf(fHit1))
            assertEquals("YouTube Music", picked1?.source)

            // 2) Fallback finishes in 10ms, priority hangs past graceMs 150ms -> fallback wins & cancels priority
            val fHit2 = pool.submit<StreamInfo?> { Thread.sleep(10); hitStream }
            val fSlow2 = pool.submit<StreamInfo?> { Thread.sleep(2000); ytmStream }
            val picked2 = Streams.awaitStream(System.currentTimeMillis(), graceMs = 150L, fastPriority = listOf(fSlow2), fallback = listOf(fHit2))
            assertEquals("Hitmotop · MP3", picked2?.source)
            assertTrue(fSlow2.isCancelled || fSlow2.isDone)

            // 3) Priority finishes null quickly -> fallback returns immediately without waiting for full graceMs
            val fHit3 = pool.submit<StreamInfo?> { Thread.sleep(10); hitStream }
            val fNull3 = pool.submit<StreamInfo?> { Thread.sleep(20); null }
            val t0 = System.currentTimeMillis()
            val picked3 = Streams.awaitStream(t0, graceMs = 2000L, fastPriority = listOf(fNull3), fallback = listOf(fHit3))
            assertEquals("Hitmotop · MP3", picked3?.source)
            assertTrue(System.currentTimeMillis() - t0 < 1000L)
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun vkKateOAuthAndApiParsing() {
        val parsed = VkSource.parseOAuthRedirect("https://oauth.vk.com/blank.html#access_token=vk1.a.test_tok&expires_in=0&user_id=12345678")
        assertEquals("vk1.a.test_tok", parsed?.first)
        assertEquals(12345678L, parsed?.second)
        val parsedMirror = VkSource.parseOAuthRedirect("https://oauth.vk.ru/blank.html#access_token=vk1.a.mirror_tok&expires_in=0&user_id=87654321")
        assertEquals("vk1.a.mirror_tok", parsedMirror?.first)
        assertEquals(87654321L, parsedMirror?.second)
        val parsedDirect = VkSource.parseOAuthRedirect("access_token=vk1.a.direct_tok&expires_in=0&user_id=112233")
        assertEquals("vk1.a.direct_tok", parsedDirect?.first)
        assertEquals(112233L, parsedDirect?.second)
        assertNull(VkSource.parseOAuthRedirect("https://oauth.vk.com/blank.html#error=access_denied"))

        val okJson = """
            {
              "response": {
                "count": 1,
                "items": [
                  {
                    "id": 999,
                    "owner_id": 12345,
                    "title": "Ждать её",
                    "artist": "Playingtheangel",
                    "duration": 185,
                    "url": "https://cs9.vkuseraudio.net/p1/test.mp3",
                    "access_key": "abc",
                    "album": {"thumb": {"photo_600": "https://sun9.userapi.com/600.jpg"}}
                  }
                ]
              }
            }
        """.trimIndent()
        val list = VkSource.parseApiSearch(okJson)
        assertEquals(1, list.size)
        assertEquals("vkapi:12345_999_abc", list[0].key)
        assertTrue(VkSource.isSourceKey(list[0].key))
        assertTrue(VkSource.isSourceKey("vk:12345_999_hash1_hash2"))
        assertTrue(VkSource.isSourceKey("vkapi:12345_999"))
        assertTrue(!VkSource.isSourceKey("https://vk.ru/audio"))
        assertEquals("https://cs9.vkuseraudio.net/p1/test.mp3", list[0].directUrl)
        assertEquals("https://sun9.userapi.com/600.jpg", list[0].cover)

        var err14 = false
        try {
            VkSource.parseApiSearch("""{"error":{"error_code":14,"error_msg":"Captcha needed"}}""")
        } catch (e: UserError) {
            err14 = true
            assertTrue(VkSource.pausedUntil > System.currentTimeMillis())
        }
        assertTrue(err14)

        var err5 = false
        try {
            VkSource.parseApiSearch("""{"error":{"error_code":5,"error_msg":"User authorization failed"}}""")
        } catch (e: UserError) {
            err5 = true
        }
        assertTrue(err5)

        VkSource.saveToken("stale_kate_tok", 123L, VkSource.TOKEN_TYPE_KATE)
        assertTrue(VkSource.hasToken)
        var err3Msg = ""
        try {
            VkSource.parseApiSearch("""{"error":{"error_code":3,"error_msg":"Unknown method passed"}}""")
        } catch (e: UserError) {
            err3Msg = e.message.orEmpty()
        }
        assertTrue(err3Msg.contains("код 3"))
        assertTrue(VkSource.hasToken)
        runCatching { VkSource.parseApiSearch("""{"error":{"error_code":5}}""") }
        assertTrue(!VkSource.hasToken)
    }

    @Test
    fun vkAndroidAuthResponseParsing() {
        assertEquals("anon_tok_1", VkSource.parseAnonymTokenResponse("""{"token":"anon_tok_1"}"""))
        assertEquals("anon_tok_2", VkSource.parseAnonymTokenResponse("""{"response":{"token":"anon_tok_2"}}"""))
        assertEquals("sid_abc", VkSource.parseValidateAccountResponse("""{"response":{"sid":"sid_abc"}}"""))
        assertEquals("sid_otp", VkSource.parseCheckOtpResponse("""{"response":{"sid":"sid_otp"}}""", "sid_abc"))
        assertEquals("sid_abc", VkSource.parseCheckOtpResponse("""{"response":{}}""", "sid_abc"))

        val otp = VkSource.parseOAuthTokenResponse(
            """{"error":"need_validation","error_description":"Enter code from app","validation_sid":"vsid_99"}""",
            "sid_abc",
            "anon_tok_1"
        )
        assertTrue(otp is VkSource.VkAndroidAuthResult.NeedOtp)
        val otpRes = otp as VkSource.VkAndroidAuthResult.NeedOtp
        assertEquals("vsid_99", otpRes.sid)
        assertEquals("anon_tok_1", otpRes.anonymToken)

        val ok = VkSource.parseOAuthTokenResponse(
            """{"access_token":"vk1.a.android_tok","user_id":555777}""",
            "sid_abc",
            "anon_tok_1"
        )
        assertTrue(ok is VkSource.VkAndroidAuthResult.Success)
        val okRes = ok as VkSource.VkAndroidAuthResult.Success
        assertEquals("vk1.a.android_tok", okRes.accessToken)
        assertEquals(555777L, okRes.userId)

        assertEquals("vk1.a.refreshed", VkSource.parseRefreshTokenResponse("""{"response":{"token":"vk1.a.refreshed"}}""", "vk1.a.android_tok"))
        assertEquals("vk1.a.android_tok", VkSource.parseRefreshTokenResponse("""{"error":{"error_code":5}}""", "vk1.a.android_tok"))
    }

    @Test
    fun zaycevSanitizeQueryAndImmediateFallback() {
        val longQ = "Justice, Tame Impala, SZA & King Gizzard & The Lizard Wizard Neverender [From Arcane Season 2] (feat. Someone)"
        val clean = ZaycevSource.sanitizeQuery(longQ)
        assertTrue(clean.length <= 60)
        assertTrue(!clean.contains("["))
        assertTrue(!clean.contains("feat."))
        assertTrue(clean.startsWith("Justice Tame Impala SZA"))

        val pool = java.util.concurrent.Executors.newFixedThreadPool(3)
        try {
            val hitStream = StreamInfo("https://hm/fast.mp3", "https://hm/fast.mp3", "Hitmotop · MP3", null, "Song")
            val fPriorityNull = pool.submit<StreamInfo?> { Thread.sleep(15); null }
            val fFallback = pool.submit<StreamInfo?> { Thread.sleep(15); hitStream }
            val t0 = System.currentTimeMillis()
            val picked = Streams.awaitStream(
                started = t0,
                graceMs = 4500L,
                fastPriority = listOf(fPriorityNull),
                fallback = listOf(fFallback),
                startSlow = null,
            )
            assertEquals("Hitmotop · MP3", picked?.source)
            assertTrue(System.currentTimeMillis() - t0 < 1000L)
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun tasteDaySlotsAndTimeDecay() {
        // Утро 5..11 -> 0, День 12..17 -> 1, Вечер 18..22 -> 2, Ночь остальное -> 3
        assertEquals(0, Taste.daySlotOf(5))
        assertEquals(0, Taste.daySlotOf(11))
        assertEquals(1, Taste.daySlotOf(12))
        assertEquals(1, Taste.daySlotOf(17))
        assertEquals(2, Taste.daySlotOf(18))
        assertEquals(2, Taste.daySlotOf(22))
        assertEquals(3, Taste.daySlotOf(23))
        assertEquals(3, Taste.daySlotOf(0))
        assertEquals(3, Taste.daySlotOf(4))

        val dayMs = 86_400_000L
        assertEquals(1.0, Taste.timeDecay(0L), 1e-6)
        assertEquals(0.5, Taste.timeDecay(21L * dayMs), 1e-6)
        assertEquals(0.25, Taste.timeDecay(42L * dayMs), 1e-6)
        assertTrue(Taste.timeDecay(7L * dayMs) > Taste.timeDecay(14L * dayMs))
        assertTrue(Taste.timeDecay(14L * dayMs) > Taste.timeDecay(30L * dayMs))
    }

    @Test
    fun tagsCosineScore() {
        val profile = mapOf("рок" to 1.0, "русский" to 0.5)
        // Полное совпадение с единственным тегом профиля
        assertEquals(1.0, Tags.cosineScore(mapOf("рок" to 1.0), listOf("рок")), 1e-6)
        // Частичное совпадение
        val partial = Tags.cosineScore(profile, listOf("рок", "быстрая"))
        assertTrue(partial > 0.5 && partial < 1.0)
        // Ортогональные теги
        assertEquals(0.0, Tags.cosineScore(profile, listOf("джаз", "инструментал")), 1e-6)
        // Пустые входные данные
        assertEquals(0.0, Tags.cosineScore(emptyMap(), listOf("рок")), 1e-6)
        assertEquals(0.0, Tags.cosineScore(profile, emptyList()), 1e-6)
    }

    @Test
    fun auraDaySequenceWithSpacing() {
        val input = listOf(
            Track("A1", "Artist A"),
            Track("A2", "Artist A"),
            Track("A3", "Artist A"),
            Track("A4", "Artist A"),
            Track("B1", "Artist B"),
            Track("C1", "Artist C"),
            Track("D1", "Artist D"),
            Track("E1", "Artist E"),
            Track("F1", "Artist F"),
            Track("G1", "Artist G"),
            Track("H1", "Artist H"),
            Track("I1", "Artist I"),
            Track("J1", "Artist J"),
        )
        val spaced = AuraDay.sequenceWithSpacing(input, minGap = 4)
        assertEquals(input.size, spaced.size)
        val aPositions = spaced.mapIndexedNotNull { idx, t -> if (t.artist == "Artist A") idx else null }
        assertEquals(4, aPositions.size)
        for (i in 1 until aPositions.size) {
            val gap = aPositions[i] - aPositions[i - 1]
            assertTrue("Expected gap >= 4, got $gap at $aPositions", gap >= 4)
        }
        // Не идут подряд
        for (i in 1 until spaced.size) {
            assertTrue(spaced[i].artist != spaced[i - 1].artist)
        }
    }

    @Test
    fun smokeViewLandscapeVisualRadius() {
        // В альбомном виде на ТВ (1920x1080) при сжатой обложке (r = 140) дым не схлопывается в мелкие точки
        val tvR = SmokeView.computeVisualRadius(1920, 1080, 140f)
        assertTrue("Expected visualR >= 280f on 1920x1080, got $tvR", tvR >= 280f)
        // В портрете (1080x2400) радиус остаётся без изменений
        assertEquals(370f, SmokeView.computeVisualRadius(1080, 2400, 370f), 1e-4f)
    }

    @Test
    fun playbackBackStack() {
        Playback.clearBackStack()
        val t1 = Playback.QItem(Track("Song 1", "Artist 1"))
        val t2 = Playback.QItem(Track("Song 2", "Artist 2"))
        val t3 = Playback.QItem(Track("Song 3", "Artist 3"))

        // Нет дубликатов подряд
        Playback.pushBack(t1)
        Playback.pushBack(t1)
        Playback.pushBack(t2)
        Playback.pushBack(t3)

        // Пропускает текущий трек (t3) и возвращает t2 (LIFO)
        val p1 = Playback.popBack(Library.key(t3.track))
        assertEquals("Song 2", p1?.track?.title)

        val p2 = Playback.popBack(null)
        assertEquals("Song 1", p2?.track?.title)
        assertNull(Playback.popBack(null))

        // Лимит 50 треков
        Playback.clearBackStack()
        for (i in 1..60) {
            Playback.pushBack(Playback.QItem(Track("Track $i", "Artist $i")))
        }
        var count = 0
        var lastTitle: String? = null
        var firstPopped: String? = null
        while (true) {
            val item = Playback.popBack(null) ?: break
            if (firstPopped == null) firstPopped = item.track.title
            lastTitle = item.track.title
            count++
        }
        assertEquals(50, count)
        assertEquals("Track 60", firstPopped)
        assertEquals("Track 11", lastTitle)
    }

    @Test
    fun hitmotopRelativeUrlAndRefererResolution() {
        val html = """
            <div data-musmeta='{"url":"/get/music/20261015/Kishlak_-_Koshka_82522870.mp3","title":"Кошка","artist":"Кишлак","img":"/covers/1.jpg"}'>
                <div class="track__fulltime">04:25</div>
            </div>
        """.trimIndent()
        val res = HitmotopSource.parseHtml(html, base = "https://ru.hitmos.site")
        assertEquals(1, res.size)
        assertEquals("Кошка", res[0].title)
        assertEquals("Кишлак", res[0].artist)
        assertEquals(265, res[0].durationSec)
        assertEquals("https://ru.hitmos.site/get/music/20261015/Kishlak_-_Koshka_82522870.mp3", res[0].url)
        assertEquals("https://ru.hitmos.site/covers/1.jpg", res[0].cover)

        assertEquals("https://ru.hitmos.site/", Http.refererFor("https://ru.hitmos.site/get/music/1.mp3"))
        assertEquals("https://eu.hitmotop.com/", Http.refererFor("https://eu.hitmotop.com/get/music/1.mp3"))
        assertEquals("https://muzofond.fm/", Http.refererFor("https://dl3s4.muzofond.fm/abc"))
        assertEquals("https://web.ligaudio.ru/", Http.refererFor("https://storage6.lightaudio.ru/dm/a.mp3"))
    }

    @Test
    fun muzofondParseHtml() {
        val html = """
            <ul class="mainSongs">
              <li class="item" data-id="4760342" data-duration="264" data-img="/img/albums/376422_small.jpg">
                <div class="actions"><ul><li class="play" data-id="4760342" data-url="https://dl3s4.muzofond.fm/aHR0cDovL3Rlc3QubXAz"></li></ul></div>
                <div class="desc"><h3><span class="artist">Кишлак</span><span class="track">Кошка &amp; 11:11</span></h3></div>
              </li>
            </ul>
        """.trimIndent()
        val res = MuzofondSource.parseHtml(html)
        assertEquals(1, res.size)
        assertEquals("Кишлак", res[0].artist)
        assertEquals("Кошка & 11:11", res[0].title)
        assertEquals(264, res[0].durationSec)
        assertEquals("https://dl3s4.muzofond.fm/aHR0cDovL3Rlc3QubXAz", res[0].url)
        assertEquals("https://muzofond.fm/img/albums/376422_small.jpg", res[0].cover)
    }

    @Test
    fun lightAudioParseHtml() {
        val html = """
            <div class="item" id="id-1" itemprop="track">
              <div class="title"><span class="title" itemprop="name">El Manana</span><i class="m"> &mdash; </i><span class="autor" itemprop="byArtist"><a href="/mp3/gorillaz">Gorillaz</a></span></div>
              <span class="d">4:09</span>
              <a class="down" href="//storage6.lightaudio.ru/dm/39923ead/b77e033/Gorillaz%20El%20Manana.mp3?d=249" itemprop="url"></a>
            </div>
        """.trimIndent()
        val res = LightAudioSource.parseHtml(html)
        assertEquals(1, res.size)
        assertEquals("Gorillaz", res[0].artist)
        assertEquals("El Manana", res[0].title)
        assertEquals(249, res[0].durationSec)
        assertEquals("https://storage6.lightaudio.ru/dm/39923ead/b77e033/Gorillaz%20El%20Manana.mp3?d=249", res[0].url)

        val encodedPath = Http.encPath("Playingtheangel ждать ее")
        assertTrue(!encodedPath.contains("+"))
        assertTrue(encodedPath.contains("%20"))
        assertTrue(encodedPath.startsWith("Playingtheangel%20"))
    }

    @Test
    fun jioSaavnParseJsonSelects320kbps() {
        val json = """
            {
              "success": true,
              "data": {
                "results": [
                  {
                    "name": "The Less I Know The Better",
                    "duration": 216,
                    "artists": { "primary": [{ "name": "Tame Impala" }] },
                    "image": [
                      { "quality": "150x150", "url": "https://c.saavncdn.com/150.jpg" },
                      { "quality": "500x500", "url": "https://c.saavncdn.com/500.jpg" }
                    ],
                    "downloadUrl": [
                      { "quality": "96kbps", "url": "https://aac.saavncdn.com/song_96.mp4" },
                      { "quality": "320kbps", "url": "https://aac.saavncdn.com/song_320.mp4" },
                      { "quality": "160kbps", "url": "https://aac.saavncdn.com/song_160.mp4" }
                    ]
                  }
                ]
              }
            }
        """.trimIndent()
        val res = JioSaavnSource.parseJson(json)
        assertEquals(1, res.size)
        assertEquals("Tame Impala", res[0].artist)
        assertEquals("The Less I Know The Better", res[0].title)
        assertEquals(216, res[0].durationSec)
        assertEquals(320, res[0].bitrate)
        assertEquals("https://aac.saavncdn.com/song_320.mp4", res[0].url)
        assertEquals("https://c.saavncdn.com/500.jpg", res[0].cover)
    }

    @Test
    fun httpShouldBypassVpnRouting() {
        // РФ-источники и их поддомены -> bypass VPN (true)
        assertTrue(Http.shouldBypassVpn("https://muzofond.fm/search/test"))
        assertTrue(Http.shouldBypassVpn("https://dl3s4.muzofond.fm/aHR0cDovL3Rlc3QubXAz"))
        assertTrue(Http.shouldBypassVpn("https://web.ligaudio.ru/mp3/gorillaz"))
        assertTrue(Http.shouldBypassVpn("https://storage6.lightaudio.ru/dm/a.mp3"))
        assertTrue(Http.shouldBypassVpn("https://ru.hitmos.site/get/music/1.mp3"))
        assertTrue(Http.shouldBypassVpn("https://zaycev.net/api/external/track/search"))
        assertTrue(Http.shouldBypassVpn("https://cdn.zaycev.net/1.mp3"))
        assertTrue(Http.shouldBypassVpn("https://vk.com/audios123"))
        assertTrue(Http.shouldBypassVpn("https://vk.ru/audios123"))
        assertTrue(Http.shouldBypassVpn("https://api.vk.com/method/audio.search"))
        assertTrue(Http.shouldBypassVpn("https://music.yandex.ru/album/1/track/2"))
        assertTrue(Http.shouldBypassVpn("https://api.music.yandex.net/tracks/1"))
        assertTrue(Http.shouldBypassVpn("https://rutube.ru/video/123"))

        // Зарубежные источники -> через VPN (false); CDN/зеркала Hitmotop и Muzok/Muzsky -> bypass (build 268)
        assertTrue(!Http.shouldBypassVpn("https://www.youtube.com/watch?v=123"))
        assertTrue(!Http.shouldBypassVpn("https://soundcloud.com/artist/track"))
        assertTrue(Http.shouldBypassVpn("https://rus.hitmotop.com/get/music/1.mp3"))
        assertTrue(Http.shouldBypassVpn("https://eu.hitmotop.com/get/music/1.mp3"))
        assertTrue(Http.shouldBypassVpn("https://cdn15.deliciousoranges.com/s1/1.mp3"))
        assertTrue(Http.shouldBypassVpn("https://cdn.muzok.net/?h=abc"))
        assertTrue(Http.shouldBypassVpn("https://st.muzstorage.org/a/1.mp3"))
        assertTrue(!Http.shouldBypassVpn("https://saavn.sumit.co/api/search/songs"))
        assertTrue(!Http.shouldBypassVpn("https://notvk.com/test"))

        // Hitmotop: ru.hitmos.site идёт первым в обоих режимах (прямой split-routing обход VPN)
        assertEquals(
            listOf("https://ru.hitmos.site", "https://rus.hitmotop.com", "https://eu.hitmotop.com"),
            HitmotopSource.orderedBases(vpnOn = false),
        )
        assertEquals(
            listOf("https://ru.hitmos.site", "https://rus.hitmotop.com", "https://eu.hitmotop.com"),
            HitmotopSource.orderedBases(vpnOn = true),
        )
        assertEquals("https://rus.hitmotop.com/", Http.refererFor("https://rus.hitmotop.com/get/music/1.mp3"))
    }

    @Test
    fun unsupportedLegacyClientNeverBuildsSignedUrl() {
        assertEquals("5d41402abc4b2a76b9719d911017c592", VkSource.md5Hex("hello"))

        val params = listOf("q" to "Кишлак Кошка", "count" to "15", "auto_complete" to "1")
        val token = "vk1.a.test_tok"
        val devId = "dev1234567890abc"

        assertTrue(runCatching {
            VkSource.buildApiUrl("audio.search", params, token, VkSource.TOKEN_TYPE_VK_ANDROID, devId)
        }.exceptionOrNull() is UserError)
        val kateUrl = VkSource.buildApiUrl(
            method = "audio.search",
            params = params,
            token = token,
            tokenType = VkSource.TOKEN_TYPE_KATE,
            deviceId = devId,
        )
        assertTrue(kateUrl.contains("v=5.131"))
        assertTrue(!kateUrl.contains("sig="))
        assertTrue(!kateUrl.contains("device_id="))
    }

    @Test
    fun vkWebSearchFlexibleParsing() {
        // 1) Стандартный playlist.list с префиксом <!--
        val standardRaw = """<!--{"payload":[0,["",{"playlist":{"list":[[101,-200,"","Тентакли","Oxxxymiron",215,0,0,"",0,0,"",0,"a/b/h1_std/d/e/h2_std","https://img.vk/1.jpg,https://img.vk/2.jpg"]]}}]]}"""
        val std = VkSource.parseWebSearch(standardRaw)
        assertEquals(1, std.size)
        assertEquals("101", std[0].id)
        assertEquals("-200", std[0].ownerId)
        assertEquals("Тентакли", std[0].title)
        assertEquals("Oxxxymiron", std[0].artist)
        assertEquals(215, std[0].durationSec)
        assertEquals("h1_std", std[0].h1)
        assertEquals("h2_std", std[0].h2)
        assertEquals("https://img.vk/1.jpg", std[0].cover)

        // 2) Вложенные playlists[*].list и произвольный блок payload с аудио-кортежем
        val nestedRaw = """
            <!--{
              "payload": [
                0,
                [
                  "html",
                  {
                    "playlists": [
                      {"list": [[201, 300, "", "Девочка", "Ноггано", 240, 0, 0, "", 0, 0, "", 0, "x/y/h1_p0/m/n/h2_p0", ""]]},
                      {"list": [[202, 301, "", "Застрахуй", "Ноггано", 198, 0, 0, "", 0, 0, "", 0, "x/y/h1_p1/m/n/h2_p1", ""]]}
                    ],
                    "blocks": {
                      "search_results": {
                        "items": [
                          [203, -400, "", "Кошка &amp; 11:11", "Кишлак", 264, 0, 0, "", 0, 0, "", 0, "x/y/h1_blk/m/n/h2_blk", "https://img.vk/3.jpg"]
                        ]
                      }
                    }
                  }
                ]
              ]
            }
        """.trimIndent()
        val nested = VkSource.parseWebSearch(nestedRaw)
        assertEquals(3, nested.size)
        assertEquals("Девочка", nested[0].title)
        assertEquals("Застрахуй", nested[1].title)
        assertEquals("Кошка & 11:11", nested[2].title)
        assertEquals("vk:-400_203_h1_blk_h2_blk", nested[2].key)

        // 3) Истёкшая веб-сессия: payload[0] == "3"
        var expiredP3 = ""
        try {
            VkSource.parseWebSearch("""<!--{"payload":["3",["/login?act=blocked"]]}""")
        } catch (e: UserError) {
            expiredP3 = e.message.orEmpty()
        }
        assertTrue("Expected UserError for payload[0]==3, got '$expiredP3'", expiredP3.contains("истекла"))

        // 4) Истёкшая веб-сессия: security_check
        var expiredSec = ""
        try {
            VkSource.parseWebSearch("""<!--{"payload":[0,["security_check"]]}""")
        } catch (e: UserError) {
            expiredSec = e.message.orEmpty()
        }
        assertTrue("Expected UserError for security_check, got '$expiredSec'", expiredSec.contains("истекла"))

        // 5) parseApiSearch: response как JSONArray
        val arrApiRaw = """{"response":[1,{"id":777,"owner_id":888,"title":"Тентакли","artist":"Oxxxymiron","duration":215,"url":"https://cs9.vkuseraudio.net/1.mp3"}]}"""
        val arrApi = VkSource.parseApiSearch(arrApiRaw)
        assertEquals(1, arrApi.size)
        assertEquals("vkapi:888_777", arrApi[0].key)
        assertEquals("Тентакли", arrApi[0].title)
    }

    @Test
    fun match_splitsMultiArtistsInAnyOrder_andMuzofondSanitizesQuery() {
        val collab = Track("Делим", "YADDAY, Azzi", 165)
        assertTrue(
            "Expected reversed multi-artist 'Azzi & YADDAY' to match 'YADDAY, Azzi'",
            Match.score(collab, "Делим", "Azzi   &  YADDAY", 164) != null,
        )
        assertTrue(
            "Expected single artist 'YADDAY' to match 'YADDAY, Azzi'",
            Match.score(collab, "Делим", "YADDAY", 165) != null,
        )
        val featTrack = Track("Я в моменте", "Джарахов feat. Markul", 200)
        assertTrue(
            "Expected 'Markul & Джарахов' to match 'Джарахов feat. Markul'",
            Match.score(featTrack, "Я в моменте", "Markul & Джарахов", 200) != null,
        )
        assertEquals(
            "Баста — Страшно так жить Из к ф Текст",
            MuzofondSource.sanitizeQuery("""Баста — Страшно так жить (Из к/ф "Текст")"""),
        )
    }

    @Test
    fun taste_artistDisliked_bansAfterTwoSkipsWithoutLikes() {
        val artist = "ТестовыйНелюбимыйАртист999"
        val t1 = Track("Песня 1", artist, 180)
        val t2 = Track("Песня 2", artist, 190)
        val t3 = Track("Совсем Другая Песня 3", artist, 200)
        assertFalse(Taste.artistDisliked(artist))
        Taste.skipped(t1)
        assertFalse(Taste.artistDisliked(artist))
        Taste.skipped(t2)
        assertTrue("Expected artist to be banned after 2 skips", Taste.artistDisliked(artist))
        assertTrue("Expected any track by banned artist to be disliked", Taste.disliked(t3))
        Taste.played(t3)
        assertFalse("Expected artist to be unbanned once user listens to a track", Taste.artistDisliked(artist))
    }

    @Test
    fun http_estimateKbps_bucketsStandardMp3Bitrates() {
        // 320 kbps * 200s = 8,000,000 bytes
        assertEquals(320, Http.estimateKbps(8_000_000L, 200))
        // 256 kbps * 200s = 6,400,000 bytes
        assertEquals(256, Http.estimateKbps(6_400_000L, 200))
        // 192 kbps * 200s = 4,800,000 bytes
        assertEquals(192, Http.estimateKbps(4_800_000L, 200))
        // 128 kbps * 200s = 3,200,000 bytes
        assertEquals(128, Http.estimateKbps(3_200_000L, 200))
        assertEquals(0, Http.estimateKbps(-1L, 200))
        assertEquals(0, Http.estimateKbps(8_000_000L, 0))
    }

    @Test
    fun auraSession_adaptsToFeedback_mutesSkippedArtist_andPivotsMood() {
        val session = AuraSession()
        val rock1 = Track("Numb", "Linkin Park", 185)
        val rock2 = Track("Faint", "Linkin Park", 162)
        val pop1 = Track("Поп Хит 1", "НелюбимыйПоп", 180)
        val pop2 = Track("Поп Хит 2", "НелюбимыйПоп", 190)
        val pop3 = Track("Поп Хит 3", "НелюбимыйПоп", 200)
        val rap1 = Track("Тентакли", "Oxxxymiron", 210)

        session.putFeatures(rock1, listOf("иностранный", "рок", "быстрая"), baseTaste = 1.0, bpm = 140, bass = 0.5f)
        session.putFeatures(rock2, listOf("иностранный", "рок", "быстрая"), baseTaste = 1.0, bpm = 138, bass = 0.5f)
        session.putFeatures(pop1, listOf("русский", "поп", "медленная"), baseTaste = 1.2, bpm = 85, bass = 0.2f)
        session.putFeatures(pop2, listOf("русский", "поп", "медленная"), baseTaste = 1.2, bpm = 85, bass = 0.2f)
        session.putFeatures(pop3, listOf("русский", "поп", "медленная"), baseTaste = 1.2, bpm = 85, bass = 0.2f)
        session.putFeatures(rap1, listOf("русский", "рэп", "быстрая"), baseTaste = 1.0, bpm = 135, bass = 0.6f)

        // 1) Дослушали рок -> буст рока и Linkin Park
        assertFalse(session.onFeedback(rock1, skipped = false, listenedMs = 120_000L, bpm = 140, bass = 0.5f))
        assertTrue("Rock should outscore pop after listening to rock", session.score(rock2) > session.score(pop1))

        // 2) Два быстрых скипа подряд поп-артиста -> Mood Pivot + бан артиста на всю сессию
        assertFalse(session.onFeedback(pop1, skipped = true, listenedMs = 4_000L))
        assertTrue("Second consecutive skip must trigger mood pivot", session.onFeedback(pop2, skipped = true, listenedMs = 5_000L))
        assertTrue("Artist with 2 session skips and 0 plays must be muted", session.isMuted(pop3))

        // 3) Rebalance выкидывает замьюченного артиста и поднимает треки под текущее настроение
        val rebalanced = session.rebalance(listOf(pop3, rap1, rock2)) { it }
        assertFalse("Muted artist track must be removed from queue tail", rebalanced.any { it.title == pop3.title })
        assertEquals(2, rebalanced.size)
        assertTrue("Contrasting high-energy track should remain", rebalanced.any { it.title == rap1.title })
    }

    @Test
    fun ringtoneMaker_helpersFormatAndClampRange() {
        assertEquals("Linkin Park - Numb", RingtoneMaker.safeName(Track("Numb", "Linkin Park", 185)))
        assertEquals("0:05", RingtoneMaker.formatSec(5))
        assertEquals("1:30", RingtoneMaker.formatSec(90))
        assertEquals(60 to 90, RingtoneMaker.defaultRange(200, 60, RingtoneMaker.Kind.RINGTONE))
        assertEquals(60 to 68, RingtoneMaker.defaultRange(200, 60, RingtoneMaker.Kind.NOTIFICATION))
        assertEquals(195 to 200, RingtoneMaker.defaultRange(200, 195, RingtoneMaker.Kind.ALARM))
    }

    @Test
    fun coverPalette_proportionalGreenAndOrange_preservesDominantArea() {
        // 70% тёмно-изумрудный зелёный + 30% ярко-оранжевый (как обложка Oxxxymiron — Грязь)
        val green = (0xFF shl 24) or (36 shl 16) or (126 shl 8) or 52
        val orange = (0xFF shl 24) or (235 shl 16) or (72 shl 8) or 22
        val px = IntArray(100) { i -> if (i < 70) green else orange }
        val pal = extractCoverPalette(px)
        assertEquals(2, pal.size)
        val primary = pal[0].first
        val secondary = pal[1].first
        // Основной цвет обязан быть зелёным (G > R), а второй — оранжевым (R > G)
        assertTrue("Primary color must be green", ((primary ushr 8) and 0xFF) > ((primary ushr 16) and 0xFF))
        assertTrue("Secondary color must be orange", ((secondary ushr 16) and 0xFF) > ((secondary ushr 8) and 0xFF))
        assertTrue("Green share should be >= 60%", pal[0].second >= 0.60f)
        assertTrue("Orange share should be between 20% and 40%", pal[1].second in 0.20f..0.40f)

        val slots = SmokeView.distributePalette(pal, 12)
        val greenSlots = slots.count { it == primary }
        val orangeSlots = slots.count { it == secondary }
        assertTrue("Green should get 7..9 of 12 smoke slots, got $greenSlots", greenSlots in 7..9)
        assertTrue("Orange should get 3..5 of 12 smoke slots, got $orangeSlots", orangeSlots in 3..5)

        // 98% ч/б + 2% бежевой кожи -> палитра пустая (чистый серебристый дым, не коричневый!)
        val grey = (0xFF shl 24) or (70 shl 16) or (70 shl 8) or 70
        val skin = (0xFF shl 24) or (160 shl 16) or (125 shl 8) or 110
        val bwPx = IntArray(100) { i -> if (i < 98) grey else skin }
        assertTrue("Monochrome cover with 2% skin pixels must stay neutral", extractCoverPalette(bwPx).isEmpty())

        // 97% чёрный + 3% яркий неон (как ЛСП — Коктейль) -> неон сохраняется!
        val black = (0xFF shl 24) or (8 shl 16) or (8 shl 8) or 8
        val neon = (0xFF shl 24) or (20 shl 16) or (230 shl 8) or 130
        val neonPx = IntArray(100) { i -> if (i < 97) black else neon }
        assertEquals("Black cover with vivid neon accent must keep neon color", 1, extractCoverPalette(neonPx).size)
    }

    @Test
    fun taste_blockArtist_matchesCyrillicAndLatin_andCatalogArtistGuard() {
        val cyr = Track("Малый повзрослел", "Макс Корж", 210)
        val lat = Track("Malyy povzroslel", "Max Korzh", 210)
        try {
            Taste.blockArtist(null, "Макс Корж")
            assertTrue("Cyrillic artist must be blocked", Taste.disliked(cyr))
            assertTrue("Latin translit of blocked artist must also be blocked", Taste.disliked(lat))
            Taste.unblockArtist("Макс Корж")
            assertFalse("Unblocked artist should no longer be blocked", Taste.isArtistBlocked("Max Korzh"))
        } finally {
            Taste.unblockArtist("Макс Корж")
        }
        assertFalse("Lida must never match unrelated artist LISA", Catalog.artistMatchesQuery("Lida", "LISA"))
        assertTrue("Cyrillic and Latin artist names must match", Catalog.artistMatchesQuery("Макс Корж", "Max Korzh"))
    }

    @Test
    fun auraTuner_moodAndLanguage_reordersSessionScores() {
        val sess = AuraSession()
        val calmRu = Track("Тихая ночь", "Артист1", 200)
        val hardEn = Track("Rage Mode", "Artist2", 180)
        sess.putFeatures(calmRu, listOf("русский", "медленная", "акустика"), baseTaste = 0.0, bpm = 85)
        sess.putFeatures(hardEn, listOf("иностранный", "быстрая", "phonk"), baseTaste = 0.0, bpm = 148)

        sess.setTuning(AuraTuner.Config(mood = AuraTuner.Mood.CALM, lang = AuraTuner.Lang.RU))
        assertTrue("Calm+RU tuning must score calm Russian track higher", sess.score(calmRu) > sess.score(hardEn))

        sess.setTuning(AuraTuner.Config(mood = AuraTuner.Mood.ENERGY, lang = AuraTuner.Lang.FOREIGN))
        assertTrue("Energy+Foreign tuning must score energetic English track higher", sess.score(hardEn) > sess.score(calmRu))
    }

    @Test
    fun musicSearch_parseLrclibSearch_dedupsAndParsesTracks() {
        val raw = """
            [
              {"trackName":"Города","artistName":"Артист","albumName":"Альбом 1","duration":215.4},
              {"trackName":"Города","artistName":"Артист","albumName":"Альбом 1","duration":215.4},
              {"trackName":"","artistName":"Broken"},
              {"trackName":"Ночной рейс","artistName":"Группа","duration":184}
            ]
        """.trimIndent()
        val tracks = MusicSearch.parseLrclibSearch(raw, limit = 5)
        assertEquals(2, tracks.size)
        assertEquals("Города", tracks[0].title)
        assertEquals("Артист", tracks[0].artist)
        assertEquals(215, tracks[0].durationSec)
        assertEquals("Ночной рейс", tracks[1].title)
    }

    @Test
    fun audioFx_containsProPresets() {
        val names = AudioFx.PRESETS.map { it.name }
        assertTrue("Pro preset Bass Punch must exist", "Bass Punch" in names)
        assertTrue("Pro preset Ночной режим must exist", "Ночной режим" in names)
        assertTrue("Pro preset Концертный зал must exist", "Концертный зал" in names)
        assertTrue("Pro preset Машина must exist", "Машина" in names)
    }

    @Test
    fun soundAura11_pureModules_workOnJvm() {
        // 1. SpectrumView & VisualMode
        assertEquals(VisualMode.BOTH, VisualMode.fromKey("both"))
        assertEquals(VisualMode.SMOKE, VisualMode.fromKey("unknown"))
        val bars = SpectrumView.syntheticBars(1.5f, 48)
        assertEquals(48, bars.size)
        assertTrue(bars.all { it in 0f..1f })

        // 2. SoundModes
        val (slowSpeed, slowPitch) = SoundModes.paramsFor(SoundModes.Mode.SLOWED)
        assertEquals(0.85f, slowSpeed, 0.001f)
        assertEquals(0.88f, slowPitch, 0.001f)
        assertEquals(SoundModes.Mode.NIGHTCORE, SoundModes.modeById("nightcore"))

        // 3. SmartPlaylists
        val now = 1_700_000_000_000L
        val t1 = Track("Хит", "Артист", 200)
        val t2 = Track("Забытый", "Артист2", 180)
        val mixes = SmartPlaylists.buildFrom(
            favorites = listOf(t1, t2),
            historyTracks = listOf(t1 to (now - 3600_000L), t1 to (now - 7200_000L)),
            offlineCheck = { it.title == "Хит" },
            nowMs = now,
        )
        assertEquals(4, mixes.size)
        assertTrue(mixes.first { it.id == "forgotten" }.tracks.any { it.title == "Забытый" })
        assertTrue(mixes.first { it.id == "offline_ready" }.tracks.any { it.title == "Хит" })

        // 4. AuraAlarm
        val next = AuraAlarm.nextTriggerMillis(now, 7, 30)
        assertTrue("Next alarm trigger must be in the future", next > now)

        // 5. PlayerGestures
        assertEquals(PlayerGestures.TapZone.LEFT, PlayerGestures.tapZone(10f, 100))
        assertEquals(PlayerGestures.TapZone.CENTER, PlayerGestures.tapZone(50f, 100))
        assertEquals(PlayerGestures.TapZone.RIGHT, PlayerGestures.tapZone(90f, 100))
        assertTrue(PlayerGestures.isSwipeDown(10f, 200f, 100f))

        // 6. HistoryTimeline
        val days = HistoryTimeline.groupByDay(listOf(t1 to now, t2 to (now - 86_400_000L)), now)
        assertEquals(2, days.size)
        assertEquals("Сегодня", days[0].label)
        assertEquals("Вчера", days[1].label)

        // 7. TagEditor
        val ov = TagEditor.Override("Новое имя", "Новый артист", "https://example.com/c.jpg")
        val patched = TagEditor.applyOverride(t1, ov)
        assertEquals("Новое имя", patched.title)
        assertEquals("Новый артист", patched.artist)

        // 8. MusicRecognizer
        val wav = MusicRecognizer.encodeWav(ByteArray(320), 16000)
        assertEquals(364, wav.size)
        val rec = MusicRecognizer.parseRecognitionJson("""{"status":"success","result":{"title":"Песня","artist":"Певец"}}""")
        assertEquals("Песня", rec?.title)
        assertEquals("Певец", rec?.artist)

        // 9. QrSync
        assertEquals("ABC123", QrSync.normalizeCode("https://dpaste.com/ABC123.txt"))

        // 10. AuraJam 2.0 (ntfy.sh)
        val st = AuraJam.JamState("Host", "Track", "Artist", null, null, 12_000L, true, now)
        val parsed = AuraJam.JamState.fromJson(st.toJson())
        assertEquals("Track", parsed?.title)
        assertEquals(12_000L, parsed?.positionMs)
        assertEquals("A7K9P2", AuraJam.normalizeRoomCode(" https://ntfy.sh/soundaura-jam-a7k9p2 "))
        val ndjson = """{"id":"1","event":"message","message":"{\"type\":\"react\",\"emoji\":\"🔥\"}"}"""
        assertEquals(1, AuraJam.parseNtfyNdjson(ndjson).size)
    }

    @Test
    fun soundAura12_pureModules_workOnJvm() {
        // 1. LyricsTranslator synced 1-to-1 merge
        val orig = listOf(Lyrics.Line(1000L, "Hello world"), Lyrics.Line(4000L, "Goodbye"))
        val merged = LyricsTranslator.mergeTranslatedLines(orig, "Привет мир\nДо свидания")
        assertEquals(2, merged.size)
        assertEquals(1000L, merged[0].timeMs)
        assertEquals("Привет мир", merged[0].text)
        assertEquals(4000L, merged[1].timeMs)
        assertEquals("До свидания", merged[1].text)

        // 2. Vocal Reducer gain curve
        assertTrue("Vocal frequencies must be attenuated", SoundModes.vocalReduceGainDb(1200f) < -6f)
        assertTrue("Sub-bass must stay intact", SoundModes.vocalReduceGainDb(60f) >= -1f)

        // 3. Time Machine era scoring
        assertTrue(AuraTuner.eraScoreDelta(AuraTuner.Era.E90, "Track 1995", setOf("90s")) > 0.0)

        // 4. CustomStations JSON round-trip
        val stList = listOf(CustomStations.Station("id1", "Ночной вайб", listOf("Кишлак"), AuraTuner.Mood.DARK, AuraTuner.Lang.RU))
        val back = CustomStations.parseJson(CustomStations.toJson(stList))
        assertEquals(1, back.size)
        assertEquals("Ночной вайб", back[0].name)
        assertEquals(AuraTuner.Mood.DARK, back[0].mood)

        // 5. ReleaseRadar Deezer album parser
        val radarJson = """{"data":[{"title":"Новый альбом","release_date":"2026-12-01","cover_xl":"https://img/1.jpg"},{"title":"Старый","release_date":"2020-01-01"}]}"""
        val fresh = ReleaseRadar.parseRecentDeezerAlbums(radarJson, "Артист", "2026-11-15")
        assertEquals(1, fresh.size)
        assertEquals("Новый альбом", fresh[0].title)

        // 6. Artist 2.0 blank avatar guard & Equalizer crossfade formatting
        assertTrue(CollectionActivity.isBlankArtistAvatar("https://e-cdns-images.dzcdn.net/images/artist//500x500.jpg"))
        assertFalse(CollectionActivity.isBlankArtistAvatar("https://e-cdns-images.dzcdn.net/images/artist/abc123/500x500.jpg"))
        assertEquals("Выкл", EqualizerActivity.formatCrossfadeOption(0))
        assertEquals("4 с", EqualizerActivity.formatCrossfadeOption(4))
    }

    @Test
    fun soundAura13_batteryVpnArtistAndQuality_workOnJvm() {
        // 1. Battery: smart crossfade sleep & 30fps smoke limiter
        assertTrue("Crossfade monitor must sleep long before track end", Playback.computeCrossfadeSleepMs(180_000L, 10_000L, 4_000L, false) >= 5_000L)
        assertEquals(180L, Playback.computeCrossfadeSleepMs(180_000L, 177_000L, 4_000L, false))
        assertTrue(SmokeView.computeNextFrameDelayMs(8L) >= 24L)

        // 2. VPN Source Memory (separate VPN ON vs OFF health & cooldown)
        VpnSourceMemory.resetForTests()
        val t0 = 1_000_000L
        VpnSourceMemory.recordFailure(null, vpnOn = false, source = "YouTube", nowMs = t0)
        VpnSourceMemory.recordFailure(null, vpnOn = false, source = "YouTube", nowMs = t0 + 1000)
        assertTrue("2 consecutive fails without VPN must cool down YouTube", VpnSourceMemory.isCoolingDown(false, "YouTube", t0 + 5000))
        assertFalse("VPN=ON state must stay independent", VpnSourceMemory.isCoolingDown(true, "YouTube", t0 + 5000))
        val ordered = VpnSourceMemory.orderSources(false, listOf("YouTube", "VK", "Hitmotop"), t0 + 5000)
        assertEquals("YouTube", ordered.last())

        // 3. Artist CJK sanitizer & feat splitter
        assertEquals("Макс Корж", ArtistUtils.sanitizeArtist("Макс Корж (麦克斯)", "Малый повзрослел"))
        assertEquals("Кишлак", ArtistUtils.sanitizeArtist("Кишлак 中文", "Слезы"))
        val feat = ArtistUtils.splitFeatArtists("Кишлак, Семьсот Семь feat. АПФС & Автостопом по фазе сна")
        assertEquals(listOf("Кишлак", "Семьсот Семь", "АПФС", "Автостопом по фазе сна"), feat)

        // 4. Tunable SoundModes clamp
        assertEquals(0.65f, SoundModes.clampSpeed(0.2f), 0.001f)
        assertEquals(1.45f, SoundModes.clampSpeed(3.0f), 0.001f)
        assertEquals(0.70f, SoundModes.clampPitch(0.1f), 0.001f)

        // 5. HQ quality scoring & compact repeat label
        assertTrue(Streams.qualityScore("https://cdn/track_320.mp3", "VK") > Streams.qualityScore("https://cdn/track_128.mp3", "Hitmotop"))
        assertEquals("Повтор", PlayerMenuSheet.repeatPillLabel(0))
    }

    @Test
    fun soundAura14_lyricsSyncBookmarksStorageDuplicates_workOnJvm() {
        // 1. LyricsSyncEngine auto-sync & offset formatting
        val plain = "[Куплет 1]\nПервая строка песни\n\nВторая очень длинная строка песни для проверки веса\n[Припев]\nТретья строка"
        val est = LyricsSyncEngine.estimateSyncedLines(plain, 180_000L)
        assertEquals(3, est.size)
        assertTrue("Timestamps must strictly increase", est[0].timeMs < est[1].timeMs && est[1].timeMs < est[2].timeMs)
        assertEquals("+0.5 с", LyricsSyncEngine.formatOffset(500L))
        assertEquals("-1.0 с", LyricsSyncEngine.formatOffset(-1000L))

        // 2. EdgeGlowView pulse & VisualMode new entries
        val p = EdgeGlowView.edgePulse(1.2f, 0f)
        assertTrue(p in 0f..1f)
        assertEquals(VisualMode.EDGE_GLOW, VisualMode.fromKey("edge"))

        // 3. TrackBookmarks JSON round-trip & time format
        val bMap = mapOf("k1" to listOf(TrackBookmarks.Bookmark(84_000L, "Дроп")))
        val bBack = TrackBookmarks.parseJson(TrackBookmarks.toJson(bMap))
        assertEquals(1, bBack["k1"]?.size)
        assertEquals("Дроп", bBack["k1"]?.first()?.label)
        assertEquals("1:24", TrackBookmarks.formatPos(84_000L))

        // 4. StorageCleaner formatBytes
        assertEquals("0 Б", StorageCleaner.formatBytes(0L))
        assertTrue(StorageCleaner.formatBytes(1_500_000L).contains("МБ"))

        // 5. DuplicateCleaner canonicalKey & grouping
        val a = Track("Песня (feat. Друг)", "Артист", 200, cover = "https://img/1.jpg")
        val b = Track("Песня", "Артист", 0, cover = null)
        val c = Track("Другой трек", "Артист", 180)
        val groups = DuplicateCleaner.findDuplicateGroups(listOf(b, a, c))
        assertEquals(1, groups.size)
        assertEquals(2, groups[0].size)
        assertEquals("https://img/1.jpg", groups[0][0].cover)

        // 6. LightAudio seekable proxy routing
        assertTrue(SeekableStreamDataSource.needsSeekableProxy("https://storage6.lightaudio.ru/dm/track.mp3"))
        assertTrue(SeekableStreamDataSource.needsSeekableProxy("https://web.ligaudio.ru/mp3/test.mp3"))
        assertTrue(SeekableStreamDataSource.needsSeekableProxy("https://rus.hitmotop.com/get/music/1.mp3"))
        assertFalse(SeekableStreamDataSource.needsSeekableProxy("https://example.com/track.mp3"))

        // 7. Clicking a track must never auto-skip to the next track during fill()
        assertFalse("STATE_IDLE must never skip clicked track", Playback.shouldAutoAdvanceOnFill(1, 0, 2, 10_000L))
        assertFalse("Fresh tap (<2s) must never skip clicked track on stale STATE_ENDED", Playback.shouldAutoAdvanceOnFill(4, 0, 2, 300L))
        assertTrue("Real end of last track (>=2s) should advance to newly added track", Playback.shouldAutoAdvanceOnFill(4, 0, 2, 10_000L))
    }

    @Test
    fun soundAura15_allModules_workOnJvm() {
        // 1. Quick Settings Tile subtitle
        assertEquals("Моя волна", AuraTileService.resolveSubtitle(null))
        assertEquals("Трек", AuraTileService.resolveSubtitle("Трек"))

        // 2. CoverStyle enum
        assertEquals(CoverStyle.CASSETTE, CoverStyle.fromKey("cassette"))
        assertTrue(CoverStyle.VINYL.rotatesDisc)
        assertTrue(CoverStyle.CLEAN.rotatesDisc)
        assertFalse(CoverStyle.CASSETTE.rotatesDisc)

        // 3. A-B Loop
        assertTrue(AbLoopController.shouldLoopBack(45_000L, 15_000L, 45_000L))
        assertFalse(AbLoopController.shouldLoopBack(30_000L, 15_000L, 45_000L))
        assertEquals("1:24", AbLoopController.formatTime(84_000L))

        // 4. ResumeStore for long tracks >= 10 min
        assertTrue(ResumeStore.shouldPersistPosition(120_000L, 900_000L))
        assertFalse("Short 3-min track should not persist resume pos", ResumeStore.shouldPersistPosition(60_000L, 180_000L))
        assertFalse("Near end should clear, not persist", ResumeStore.shouldPersistPosition(890_000L, 900_000L))

        // 5. BatteryEcoMode
        assertTrue(BatteryEcoMode.shouldActivateEco(true, 12, false))
        assertFalse(BatteryEcoMode.shouldActivateEco(true, 12, true))
        assertFalse(BatteryEcoMode.shouldActivateEco(true, 50, false))

        // 6. ShakeToSkip peak detection
        assertTrue(ShakeToSkip.isShakePeak(28f, 0f, 0f))
        assertFalse(ShakeToSkip.isShakePeak(0f, 9.8f, 0f))

        // 7. AuraBlend compatibility & 50/50 mix
        val t1 = Track("Песня 1", "Кишлак", 200)
        val t2 = Track("Песня 2", "Макс Корж", 210)
        val t3 = Track("Песня 3", "Кишлак", 190)
        val blend = AuraBlend.computeBlend(listOf(t1, t2), listOf(t1, t3))
        assertTrue(blend.percent in 15..99)
        assertTrue(blend.commonArtists.any { it.equals("Кишлак", ignoreCase = true) })
        assertTrue(blend.mixedTracks.size >= 3)

        // 8. TrackTags JSON round-trip
        val tagMap = mapOf("k1" to setOf("car", "night"))
        val tagBack = TrackTags.parseJson(TrackTags.toJson(tagMap))
        assertEquals(setOf("car", "night"), tagBack["k1"])

        // 9. PlaylistExporter text & M3U
        val txt = PlaylistExporter.toTextList("Мой микс", listOf(t1, t2))
        assertTrue(txt.contains("Кишлак"))
        val m3u = PlaylistExporter.toM3u("Мой микс", listOf(t1))
        assertTrue(m3u.startsWith("#EXTM3U"))
    }

    @Test
    fun soundAura16_uxArchitecture_workOnJvm() {
        assertEquals(6, SettingsHub.categoryCount())
        assertEquals("Вкл · 3с", SettingsHub.summarizeStatus("Вкл", null, "", "3с"))
        assertEquals("Ваши треки", HomeViews.formatQuickSubtitle(0, "Ваши треки"))
        assertEquals("21 трек", HomeViews.formatQuickSubtitle(21, "Ваши треки"))
        assertEquals("5 треков", HomeViews.formatQuickSubtitle(5, "Ваши треки"))
        assertTrue(PlayerMenuSheet.visualModeSubtitle(VisualMode.SPECTRUM).isNotBlank())
        assertTrue(PlayerMenuSheet.coverStyleSubtitle(CoverStyle.CASSETTE).isNotBlank())
    }
}
