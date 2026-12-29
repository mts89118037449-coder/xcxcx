package com.zagruzchik.app

import org.junit.Assert.*
import org.junit.Test

class SoundAuraV26Test {

    @Test
    fun jobsClassifyKindDeterministicallyByExtensionAndMime() {
        // Audio file with generic octet-stream MIME should still be MUSIC
        val m4a = listOf(SavedFile("content://media/1", "OBLADAET - ZIDANE.m4a", "application/octet-stream"))
        assertEquals(Kind.MUSIC, classifyKind(m4a, Format.BEST, "https://example.com/x"))

        val opus = listOf(SavedFile("content://media/2", "track.opus", ""))
        assertEquals(Kind.MUSIC, classifyKind(opus, Format.BEST, "https://example.com/y"))

        // Video file should always be VIDEO
        val mp4 = listOf(SavedFile("content://media/3", "clip.mp4", "video/mp4"))
        assertEquals(Kind.VIDEO, classifyKind(mp4, Format.BEST, "https://www.youtube.com/watch?v=123"))

        // Downloading MP3 job without files yet -> MUSIC
        assertEquals(Kind.MUSIC, classifyKind(emptyList(), Format.MP3, "https://www.youtube.com/watch?v=123"))

        // Downloading video job without files yet -> VIDEO
        assertEquals(Kind.VIDEO, classifyKind(emptyList(), Format.BEST, "https://www.youtube.com/watch?v=123"))
    }

    @Test
    fun auroraShaderHasReadabilityClamps() {
        val src = CosmicAuroraHeaderView.AGSL_AURORA_SHADER
        assertTrue(src.contains("titleMask"))
        assertTrue(src.contains("u_film"))
        assertFalse(src.contains("leftSafe"))
    }
}
