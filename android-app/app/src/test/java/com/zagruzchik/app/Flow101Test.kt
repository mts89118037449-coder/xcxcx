package com.zagruzchik.app
import org.junit.Assert.*
import org.junit.Test
import org.json.JSONArray
import org.json.JSONObject

class Flow101Test {
    @Test fun adaptiveTransitions() {
        assertEquals(0L,Playback.transitionMs(5,180000,false,false))
        assertEquals(0L,Playback.transitionMs(5,30000,true,true))
        assertEquals(2500L,Playback.transitionMs(5,30000,true,false))
        assertEquals(5000L,Playback.transitionMs(5,180000,true,false))
    }
    @Test fun adaptiveWindow() {
        assertEquals(3,Playback.aheadCount(true,90000,false))
        assertEquals(3,Playback.aheadCount(false,90000,true))
        assertEquals(4,Playback.aheadCount(false,5000,false))
        assertEquals(5,Playback.aheadCount(false,30000,false))
        assertEquals(5,Playback.aheadCount(false,90000,false))
        assertEquals(2,Playback.aheadCount(false,90000,false,eco=true))
    }
    @Test fun homeMigrates() {
        val items=FlowTools.order("mix,old,mix,ru")
        assertEquals(listOf("mix","ru"),items.take(2))
        assertEquals(FlowTools.sections.size,items.size)
    }
    @Test fun importPlaylistWithoutUrls() {
        val data = "#EXTM3U\n#EXTINF:120,Группа - Лето\nhttps://x.test/Artist - Other.mp3\nГруппа — Лето\n/path/Other - Song.mp3"
        val result=VkLoginActivity.parseSongs(data)
        assertEquals("Лето",result.single().title)
        assertEquals("Группа",result.single().artist)
        assertNull(result.single().url)
    }

    @Test fun pk() {
        val b=Parametric.parse("Filter 1: ON PK Fc 120 Hz Gain -2 dB Q 1.0").single()
        assertEquals(120.0,b.hz,0.001)
        assertEquals(-2.0,b.db,0.001)
        assertTrue(Parametric.parse("").isEmpty())
    }
    @Test fun pkRejectsUnsafe() {
        assertTrue(runCatching { Parametric.parse("PK Fc 800 Hz Gain 55 dB Q 1") }.isFailure)
        assertTrue(runCatching { Parametric.parse("PK Fc 80 Hz Gain -2 dB Q 0") }.isFailure)
        assertTrue(runCatching { Parametric.parse("PK Fc 200 Hz Gain -2 dB Q 1\n".repeat(11)) }.isFailure)
    }
    @Test fun releaseFiltering() {
        val url="https://github.com/"+ReleaseCheck.repo+"/releases/download/soundaura-14.0-beta/SoundAura.apk"
        fun item(link:String,digest:String,pre:Boolean)=JSONObject().put("tag_name","soundaura-14.0-beta").put("prerelease",pre).put("assets",JSONArray().put(
            JSONObject().put("browser_download_url",link).put("size",12000).put("digest",digest)))
        val hash="sha256:"+"f".repeat(64)
        val feed=JSONArray().put(item(url,hash,true)).put(item(url,"",false)).put(item("https://example.org/x.apk",hash,false)).put(JSONObject())
        assertTrue(ReleaseCheck.releases(feed,false).isEmpty())
        assertEquals(url,ReleaseCheck.releases(feed,true).single().url)
    }
}
