package com.zagruzchik.app

import android.content.Context
import android.os.Handler
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class MeteredRenderer(
    context: Context, selector: MediaCodecSelector, fallback: Boolean,
    private val main: Handler, listener: AudioRendererEventListener, sink: AudioSink,
    private val publish: (Any, Int) -> Unit
) : MediaCodecAudioRenderer(context, selector, fallback, main, listener, sink) {
    private val meter = PacketRate()
    private var period: Any? = null

    override fun onPositionReset(positionUs: Long, joining: Boolean) {
        super.onPositionReset(positionUs, joining)
        meter.reset()
    }

    override fun onQueueInputBuffer(buffer: DecoderInputBuffer) {
        super.onQueueInputBuffer(buffer)
        val id = mediaPeriodId?.periodUid ?: return
        if (period != id) {
            meter.reset()
            period = id
        }
        val rate = meter.accept(buffer.timeUs, buffer.data?.remaining() ?: 0) ?: return
        main.post { publish(id, rate) }
    }
}
