package com.zagruzchik.app

/**
 * Чистые JVM-политики очереди, предзагрузки, автопродолжения и защиты от зависаний Playback.
 * Вынесены из Playback.kt для простоты чтения и независимых модульных тестов.
 */
internal object PlaybackQueuePolicy {
    internal const val RAPID_SKIP_DEBOUNCE_MS = 240L
    internal val CONNECT_RETRY_DELAYS_MS = longArrayOf(150L, 300L, 500L, 800L, 1200L)

    fun connectRetryDelayMs(attempt: Int): Long? = CONNECT_RETRY_DELAYS_MS.getOrNull(attempt)

    fun shouldRecoverStall(playRequested: Boolean, waitingForFull: Boolean, bufferedAhead: Long): Boolean =
        playRequested && !waitingForFull && bufferedAhead < 1_000L

    fun sourceResumePosition(position: Long, duration: Long): Long =
        if (duration > 2_000L && position in 0L until duration - 2_000L) position else 0L

    fun skipDelayMs(trackReady: Boolean, msSinceLastSkip: Long): Long =
        if (trackReady && msSinceLastSkip >= RAPID_SKIP_DEBOUNCE_MS) 0L else RAPID_SKIP_DEBOUNCE_MS

    fun nextUnpreparedIndex(next: Int, pending: Int?, last: Int): Int? =
        if (pending != null) (pending + 1).coerceAtMost(last).takeIf { it >= 0 } else next.takeIf { it in 0..last }

    fun pendingBack(pending: Int?, first: Int, active: Boolean): Int? =
        (pending ?: first.takeUnless { active })?.let { (it - 1).coerceAtLeast(0) }

    fun aheadCount(metered: Boolean, kbps: Int, lowRam: Boolean, eco: Boolean = false): Int = when {
        eco -> 2
        lowRam || metered || kbps < 4000 -> 3
        kbps >= 30000 -> 5
        else -> 4
    }

    fun transitionMs(seconds: Int, duration: Long, ready: Boolean, preview: Boolean): Long =
        if (!ready || preview || duration < 15000L) 0L
        else minOf(seconds.coerceIn(0, 8) * 1000L, duration / 12)

    fun computeCrossfadeSleepMs(durMs: Long, posMs: Long, cfMs: Long, rampingIn: Boolean): Long {
        if (rampingIn || cfMs <= 0L) return 180L
        if (durMs <= 0L) return 2_000L
        val rem = durMs - posMs
        return if (rem > cfMs + 1500L) {
            (rem - cfMs - 800L).coerceIn(500L, 15_000L)
        } else {
            180L
        }
    }

    fun shouldAutoAdvanceOnFill(
        playbackState: Int,
        currentIndex: Int,
        newMediaItemCount: Int,
        elapsedSinceTapMs: Long,
    ): Boolean =
        playbackState == androidx.media3.common.Player.STATE_ENDED &&
            newMediaItemCount >= 2 &&
            currentIndex < newMediaItemCount - 1 &&
            elapsedSinceTapMs >= 1_500L
}
