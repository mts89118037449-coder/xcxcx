package com.zagruzchik.app

/** Counts compressed sample payload, excluding the last packet until its duration is known. */
internal class PacketRate {
    private var lastUs = -1L
    private var lastSize = 0
    private var bytes = 0L
    private var elapsedUs = 0L

    fun reset() {
        lastUs = -1L
        lastSize = 0
        bytes = 0
        elapsedUs = 0
    }

    fun accept(timeUs: Long, size: Int): Int? {
        val delta = timeUs - lastUs
        if (size <= 0 || timeUs < 0) { reset(); return null }
        if (lastUs < 0 || delta !in 1L..500_000L) reset()
        else {
            elapsedUs += delta
            bytes += lastSize
        }
        lastUs = timeUs
        lastSize = size
        if (elapsedUs < 3_000_000L) return null
        val kbps = (bytes * 8000.0 / elapsedUs + .5).toInt()
        bytes = 0
        elapsedUs = 0
        return kbps.takeIf { it > 0 }
    }
}
