package com.zagruzchik.app

import org.junit.Test
import org.junit.Assert.*
import com.google.zxing.*
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader

class ElevenTest {
    private val song = Track("Звезда","Артист")
    @Test fun qrIsReadableByScanner() {
        val code = "SA2" + "A1".repeat(22)
        val matrix = QrSync.encodeQrMatrix(code)
        val w = 370
        val pixels = IntArray(w*w) { i ->
            if (matrix.getOrNull(i/w/10-4)?.getOrNull(i%w/10-4)==true) 0xff000000.toInt() else -1
        }
        assertEquals(code, QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(w,w,pixels)))).text)
    }
    @Test fun importIsAdditiveAndIdempotent() {
        val more = listOf(song,Track("Новая","Артист"),song.copy(explicit=true))
        val merged = Library.mergeTracks(listOf(song),more)
        assertEquals(more,merged)
        assertEquals(merged,Library.mergeTracks(merged,more))
    }
    @Test fun playlistSanitizesLineBreaksAndQuerySecrets() {
        val list = ProfileBackup.m3u(listOf(song.copy(title="Title\n#EXTINF",url="https://example.org/file?token=secret")))
        assertFalse("secret" in list)
        assertEquals(1,list.lines().count { it.startsWith("#EXTINF") })
    }
    @Test fun previewRequiresFullFormat() {
        val json = """{"format":"soundaura-profile","version":1,"favorites":[{}],"playlists":[],"albums":[],"settings":{}}"""
        assertTrue("Лайки · 1" in ProfileBackup.preview(json.toByteArray()))
        assertTrue(runCatching { ProfileBackup.preview("{}".toByteArray()) }.isFailure)
    }
    @Test fun typoAndTransliteration() {
        assertTrue(MusicSearch.tokenMatches("звезза",listOf("звезда")))
        assertTrue(MusicSearch.tokenMatches("zvezda",listOf("звезда")))
        assertFalse(MusicSearch.tokenMatches("зима",listOf("зина")))
    }
    @Test fun slowCatalogDoesNotBlockResults() {
        val start = System.nanoTime()
        val found = MusicSearch.parallelCatalogs(listOf({ Thread.sleep(6000); emptyList() },{List(8){song}},{ error("offline") }))
        assertEquals(8,found[1].size)
        assertTrue(System.nanoTime()-start < 3000000000L)
    }
    @Test fun noProviderBonusForLowBitrate() {
        assertTrue(Streams.qualityScore("a.mp3","MP3 320") > Streams.qualityScore("a.aac","Telegram AAC 64"))
    }
    @Test fun collaborationsIncluded() {
        val item = ReleaseRadar.ReleaseItem("Song","Друг feat. Артист",null,"2026-12-01",song)
        assertEquals(listOf(item),ReleaseRadar.recentFavorites(listOf(item),setOf("артист"),"2026-12-01","2026-12-12"))
    }

    @Test fun archiveArtRejectsOtherRecordings() {
        val id = "5b7fe147-49ac-44b3-a202-07fba3c823e6"
        val json = """{"recordings":[{"title":"Звезда","artist-credit":[{"name":"Артист"}],"releases":[{"status":"Official","id":"$id"}]}]}"""
        assertEquals(id,ArchiveArtwork.release(json,song))
        assertNull(ArchiveArtwork.release(json,song.copy(title="Другая мелодия")))
    }
    @Test fun encryptedProgressEndsAfterAuthentication() {
        val ip = java.net.NetworkInterface.getNetworkInterfaces().toList().flatMap { it.inetAddresses.toList() }
            .filterIsInstance<java.net.Inet4Address>().first { it.isSiteLocalAddress }
        val text = "Текст".repeat(50000)
        val confirmed=java.util.concurrent.CountDownLatch(1)
        ProfileLink.serve(ip,text) { confirmed.countDown() }.use { session ->
            val updates = mutableListOf<Int>()
            val data = ProfileLink.receive(session.code,java.net.Socket()) { updates.add(it) }
            assertEquals(text,String(data))
            assertTrue(confirmed.await(3,java.util.concurrent.TimeUnit.SECONDS))
            assertEquals(100,updates.last())
            assertTrue(updates.zipWithNext().all { it.first < it.second })
        }
    }
}
