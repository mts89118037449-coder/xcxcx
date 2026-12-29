package com.zagruzchik.app

import org.junit.Assert.assertTrue
import org.junit.Test

/** Build 255: цельный тёмный фон без розово-голубой заливки и без границы полосой. */
class Build255Test {

    private val shader = CosmicAuroraHeaderView.AGSL_AURORA_SHADER

    private fun channels(argb: Int) = Triple(
        (argb ushr 16) and 0xFF, (argb ushr 8) and 0xFF, argb and 0xFF
    )

    @Test fun brightCoverStaysDarkToneNotFlood() {
        // Худший случай превью: яркие розовый/голубой/фиолетовый/оранжевый.
        // Фон на всех высотах тёмный (каналы низкие), тон едва чувствуется.
        val bright = intArrayOf(0xFFE0115F.toInt(), 0xFF00F5D4.toInt(), 0xFF9D4EDD.toInt(), 0xFFFF7A00.toInt())
        for (c in bright) for (strength in AuraTone.STRENGTHS) {
            val (r, g, b) = channels(AuraTone.tone(c, strength))
            assertTrue("канал слишком яркий: $r,$g,$b", maxOf(r, g, b) <= 0x2E)
            assertTrue("фон ушёл в чёрный провал", maxOf(r, g, b) >= 0x10)
        }
        // Сверху тон заметнее, чем снизу, но разница мягкая, без ступени.
        val top = channels(AuraTone.tone(bright[2], AuraTone.STRENGTHS[0])).third
        val bottom = channels(AuraTone.tone(bright[2], AuraTone.STRENGTHS[3])).third
        assertTrue(top > bottom && top - bottom <= 0x14)
    }

    @Test fun spiralDissolvesLongIntoSameTone() {
        // Растворение длинное, хвост — малая доля палитры, как подложка.
        // Build 256: растворение внутри единого полноэкранного фона.
        assertTrue(shader.contains("smoothstep(mix(0.32, 0.0, u_player_mode), mix(0.84, 0.45, u_player_mode), uv.y)"))
        assertTrue(shader.contains("float toneStrength = mix(0.03, 0.075, uv.y);"))
        // Дым и спираль из build 268: тончайший след дыма и яркие нити спирали.
        assertTrue(shader.contains("mix(0.005, 0.010, u_player_mode)"))
        assertTrue(shader.contains("mix(1.04, 0.92, u_player_mode)"))
    }
}
