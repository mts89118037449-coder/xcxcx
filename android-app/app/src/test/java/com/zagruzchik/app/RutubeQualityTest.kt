package com.zagruzchik.app

import org.junit.Assert.*
import org.junit.Test

class RutubeQualityTest {
    @Test fun rutubePicksBestAudioNotLightestVideo() {
        // Замер 20.12.2026: у Rutube звук привязан к разрешению — 144–360p: 64, 476p: 128, 720p+: 192.
        // Формат должен брать самое лёгкое видео с максимальным звуком (720p), а не worst (144p, звук 64).
        // Воспроизведение в максимуме: лучший вариант целиком (1080p) — у части клипов звук 192
        // только там, на 720p бывает 128. Видео не качается: плеер тянет звуковые сегменты.
        val f = Downloader.streamFormatFor("https://rutube.ru/video/abc/", "Rutube")
        assertTrue(f.contains("best[acodec!=none]"))
        assertFalse(f.contains("worst"))
        // Скачивание: 720p, там видео качается целиком ради вырезания звука.
        assertTrue(Downloader.RUTUBE_FORMAT.contains("worst[acodec!=none][height>=720]"))
    }

    @Test fun economyPicks476With128() {
        // Экономия трафика: вариант 476p (звук 128), а не 720p (192); хуже 476 не берём.
        val f = Downloader.RUTUBE_ECONOMY_FORMAT
        assertTrue(f.startsWith("worst[acodec!=none][height>=476][height<720]"))
    }

    @Test fun audioOnlySegmentRewrite() {
        // Видео не качаем: segment-N-v1-a1.ts (видео+звук) -> segment-N-a1.ts (только звук, тот же AAC).
        assertEquals(
            "/hls-vod/x/abc.mp4/segment-3-a1.ts",
            rutubeAudioSegmentPath("river-1.rutube.ru", "/hls-vod/x/abc.mp4/segment-3-v1-a1.ts"),
        )
        assertEquals(
            "/hls-vod/x/abc.mp4/segment-12-a1.ts",
            rutubeAudioSegmentPath("river-4-441.rtbcdn.ru", "/hls-vod/x/abc.mp4/segment-12-v1-a1.ts"),
        )
        // Чужие хосты и не-сегменты не трогаем.
        assertNull(rutubeAudioSegmentPath("example.com", "/x/segment-3-v1-a1.ts"))
        assertNull(rutubeAudioSegmentPath("river-1.rutube.ru", "/hls-vod/x/abc.mp4.m3u8"))
        assertNull(rutubeAudioSegmentPath("river-1.rutube.ru", "/hls-vod/x/abc.mp4/segment-3-a1.ts"))
    }

    @Test fun otherSourcesKeepOldFormat() {
        val f = Downloader.streamFormatFor("https://soundcloud.com/x/y", "SoundCloud")
        assertNotEquals(Downloader.RUTUBE_FORMAT, f)
        assertTrue(f.startsWith("bestaudio"))
    }
}
