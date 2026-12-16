package com.zagruzchik.app

import java.nio.ByteBuffer
import kotlin.math.sqrt

internal object AudioMotion {
    fun sample(b: ByteBuffer, floating: Boolean): Float {
        if (!floating) return b.short / 32768f
        val value = b.float
        return if (value.isFinite()) value.coerceIn(-1f, 1f) else 0f
    }

    // Center-panned mids are a proxy for vocals, including other centered instruments.
    fun centerPresence(center: Float, mids: Float, total: Float): Float {
        if (mids <= 0f || total <= 0f || !center.isFinite()) return 0f
        return (sqrt(center.coerceAtLeast(0f)) * 5f * (center / mids).coerceIn(0f,1f) *
            (2f * mids / total).coerceIn(0f,1f)).coerceIn(0f,1f)
    }
}
