package com.zagruzchik.app

import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.extractor.metadata.id3.InternalFrame
import androidx.media3.extractor.metadata.vorbis.VorbisComment
import kotlin.math.log10

internal object ReplayGain {
    @Volatile var trackDb: Float? = null
    internal fun calculate(tags: Map<String,String>): Float? {
        fun number(name: String) = tags[name]?.trim()?.substringBefore(' ')?.replace(',','.')
            ?.toDoubleOrNull()?.takeIf { it.isFinite() }
        val gain = number("REPLAYGAIN_TRACK_GAIN")?.coerceIn(-24.0, 9.0) ?: return null
        val peak = number("REPLAYGAIN_TRACK_PEAK")?.takeIf { it in 0.00001..32.0 }
        return minOf(gain, if (peak == null) 0.0 else -20.0 * log10(peak)).toFloat()
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun read(metadata: androidx.media3.common.Metadata?): Float? {
        if (metadata == null) return null
        val tags = mutableMapOf<String,String>()
        for (i in 0 until metadata.length()) {
            when (val entry = metadata[i]) {
                is VorbisComment -> tags[entry.key.uppercase()] = entry.value
                is androidx.media3.extractor.metadata.flac.VorbisComment -> tags[entry.key.uppercase()] = entry.value
                is TextInformationFrame -> entry.description?.let { tags[it.uppercase()] = entry.value }
                is InternalFrame -> tags[entry.description.uppercase()] = entry.text
            }
        }
        return calculate(tags)
    }
}
