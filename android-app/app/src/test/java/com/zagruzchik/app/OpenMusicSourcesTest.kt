package com.zagruzchik.app

import java.util.concurrent.CompletableFuture
import org.junit.Assert.assertEquals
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
}
