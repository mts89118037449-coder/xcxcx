package com.zagruzchik.app

import org.junit.Test
import org.junit.Assert.*
import org.json.JSONObject

class Release12Test {
    private fun sample(name:String,bpm:Int,bass:Float)=AuraSettings.Sound(Track(name,name),bpm,bass,setOf("рок"))
    @Test fun similarSound() {
        val a=sample("A",100,0.2f)
        assertTrue(AuraSettings.similarity(a,sample("B",101,0.22f))>AuraSettings.similarity(a,sample("C",157,0.8f)))
    }
    @Test fun djOrder() {
        val a=sample("A",101,0.2f)
        val b=sample("B",104,0.25f)
        val c=sample("C",160,0.7f)
        assertEquals(listOf(b.song,c.song),AuraSettings.sequence(a,listOf(c,b,b,a),true))
    }
    @Test fun privatePlaylist() {
        val song=Track("Title","Artist",url="https://example.org/?secret=123",cover="https://example.org/private")
        val raw=ProfileBackup.playlistOnly(Library.Playlist("p","Music","local",listOf(song),1L))
        assertFalse(raw.contains("example.org"))
        assertFalse(JSONObject(raw).has("taste"))
        assertEquals(0,JSONObject(raw).getJSONObject("settings").length())
        assertTrue(ProfileBackup.preview(raw.toByteArray()).contains("Music"))
    }
    @Test fun serverUrl() {
        assertEquals("https://example.org/music",PersonalServer.base("https://example.org/music/"))
        for (v in listOf("http://example.org","https://me@example.org","https://example.org/?x=1"))
            assertTrue(runCatching { PersonalServer.base(v) }.isFailure)
    }
    @Test fun navidromeResults() {
        val raw="""{"subsonic-response":{"status":"ok","searchResult3":{"song":[{"id":"song123","artist":"A","title":"Snow","duration":201}]}}}"""
        assertEquals(201,PersonalServer.songs(raw).single().second.durationSec)
        assertTrue(runCatching { PersonalServer.songs(raw.replace("ok","failed")) }.isFailure)
    }
    @Test fun vkMissingIds() {
        val raw="""{"response":{"items":[{"owner_id":2,"id":null,"title":"Invalid"},{"owner_id":-5,"id":32,"title":"Ok"}]}}"""
        assertEquals("Ok",VkSource.parseApiSearch(raw).single().title)
    }
}
