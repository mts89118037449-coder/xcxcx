package com.zagruzchik.app

import java.util.concurrent.CompletableFuture
import org.junit.Assert.*
import org.junit.Test

class Release225Test {
    private fun song(title: String) = StreamInfo("https://example.org/test.mp3","https://example.org/test","MP3",null,title)

    @Test fun fallbackIsReadOnceWhilePriorityIsPending() {
        val pending = CompletableFuture<StreamInfo?>()
        val ready = object : CompletableFuture<StreamInfo?>() {
            var reads = 0
            override fun get(): StreamInfo? { reads++; return super.get() }
        }
        ready.complete(song("Song"))
        val result = Streams.awaitStream(System.currentTimeMillis(),60,500,listOf(pending),listOf(ready))
        assertEquals("Song", result?.title)
        assertEquals(1, ready.reads)
        assertTrue(pending.isCancelled)
    }

    @Test fun studioRequestPrefersStudioFallbackOverConcert() {
        fun ready(title: String) = CompletableFuture.completedFuture<StreamInfo?>(song(title))
        val result = Streams.awaitStream(System.currentTimeMillis(),0,500,
            listOf(ready("Song (Live)")),listOf(ready("Song")),wanted=Track("Song","Band"))
        assertEquals("Song",result?.title)
    }
}
