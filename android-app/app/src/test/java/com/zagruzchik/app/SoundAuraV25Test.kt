package com.zagruzchik.app

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SoundAuraV25Test {

    @Test
    fun qrMatrixIsRealVersion3WithFinderPatterns() {
        val m = QrSync.encodeQrMatrix("https://ntfy.sh/soundaura_qr_a7k9m2")
        assertEquals(29, m.size)
        assertEquals(29, m[0].size)
        // Top-left 7x7 finder outer border + 3x3 center
        assertTrue(m[0][0])
        assertTrue(m[0][6])
        assertTrue(m[6][0])
        assertTrue(m[3][3])
        assertFalse(m[1][1])
        // Top-right finder
        assertTrue(m[0][22])
        assertTrue(m[0][28])
        assertTrue(m[3][25])
        // Bottom-left finder
        assertTrue(m[22][0])
        assertTrue(m[28][0])
        assertTrue(m[25][3])
        // Dark module at (21, 8)
        assertTrue(m[21][8])
    }

    @Test
    fun qrTransfersFullLibraryAndRejectsWrongKey() {
        val favs = JSONArray()
        for (i in 0 until 1400) {
            favs.put(JSONObject().apply {
                put("title", "Track Number $i With Long Title")
                put("artist", "Artist Name $i")
                put("cover", "https://example.com/covers/$i.jpg")
            })
        }
        val root = JSONObject().apply {
            put("favorites", favs)
            put("taste", JSONObject().apply {
                for (i in 0 until 200) put("artist_$i", i * 3)
            })
        }
        root.put("playlists", JSONArray().put(JSONObject().put("tracks", favs)))
        root.put("settings", JSONObject().put("theme","amoled"))
        val ip = java.net.NetworkInterface.getNetworkInterfaces().toList()
            .flatMap { it.inetAddresses.toList() }.filterIsInstance<java.net.Inet4Address>().first { it.isSiteLocalAddress }
        ProfileLink.serve(ip, root.toString()).use { session ->
            val code = session.code
            assertTrue(code.length <= 53)
            val bad = code.dropLast(1) + if (code.last() == 'A') "B" else "A"
            assertTrue(runCatching { ProfileLink.receive(bad, java.net.Socket()) }.exceptionOrNull() is java.security.GeneralSecurityException)
            assertEquals(root.toString(), String(ProfileLink.receive(code, java.net.Socket())))
        }
    }

    @Test
    fun cosmicAuroraShaderAndTimingHelpersAreValid() {
        assertTrue(CosmicAuroraHeaderView.AGSL_AURORA_SHADER.contains("fbm"))
        assertTrue(CosmicAuroraHeaderView.AGSL_AURORA_SHADER.contains("u_bass"))
        assertEquals(0.05f, CosmicAuroraHeaderView.computeDeltaSeconds(1_000_000_000L, 1_500_000_000L), 1e-4f)
        val alpha = CosmicAuroraHeaderView.smoothingFactor(0.016f)
        assertTrue(alpha in 0.05f..0.3f)
    }
}
