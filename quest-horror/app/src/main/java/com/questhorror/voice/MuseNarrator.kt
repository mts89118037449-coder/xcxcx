package com.questhorror.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.util.LinkedHashMap
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

interface NarratorEngine {
    suspend fun speak(text: String, whisper: Boolean = false, fearLevel: Int = 0, earpiece: Boolean = false)
    /** Персона голоса под сценарий (высота/темп от режиссёра). */
    fun setPersona(pitch: Float, rate: Float) {}
    /** Фраза наоборот: реальный реверс синтезированной записи, пониженный тон. */
    suspend fun speakReversed(text: String, fearLevel: Int = 0) {
        speak(text.reversed(), whisper = true, fearLevel = fearLevel)
    }
    suspend fun prefetch(text: String, whisper: Boolean = false, fearLevel: Int = 0) {}
    fun stopImmediately()
    fun updateVolumeLimit(percent: Int)
}

/**
 * Голос рассказчика Muse v2.0.0:
 *  - Системный русский TTS + чистый DSP;
 *  - Режим «Шёпот на ухо» через разговорный динамик (earpiece = true);
 *  - LRU-кэш обработанных PCM-реплик (до 12 записей) + фоновый prefetch;
 *  - Корректный запрос AudioFocus (API 26+).
 */
class MuseNarrator(private val context: Context) : NarratorEngine {

    private var tts: TextToSpeech? = null
    private val ready = AtomicBoolean(false)
    private val stopped = AtomicBoolean(false)
    @Volatile private var volumeLimitPercent: Int = 85
    @Volatile private var activeTrack: AudioTrack? = null
    @Volatile private var personaPitch: Float = 1f
    @Volatile private var personaRate: Float = 1f

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val focusRequest: AudioFocusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
        .build()

    private val pcmCache = object : LinkedHashMap<String, MuseVoiceDsp.WavPcm>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MuseVoiceDsp.WavPcm>?): Boolean = size > 12
    }

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                configureRussianVoice()
                ready.set(true)
            }
        }
    }

    private fun configureRussianVoice() {
        val engine = tts ?: return
        engine.language = Locale("ru", "RU")
        val ruVoices = runCatching {
            engine.voices.orEmpty().filter { it.locale.language.equals("ru", ignoreCase = true) }
        }.getOrDefault(emptyList())
        val preferred = ruVoices.firstOrNull {
            !it.isNetworkConnectionRequired && (
                it.name.contains("female", ignoreCase = true) ||
                    it.name.contains("milena", ignoreCase = true) ||
                    it.name.contains("katya", ignoreCase = true) ||
                    it.name.contains("ru-ru-x-ruf", ignoreCase = true) ||
                    it.name.contains("ruc", ignoreCase = true) ||
                    it.name.contains("dfc", ignoreCase = true)
                )
        } ?: ruVoices.firstOrNull { !it.isNetworkConnectionRequired }
            ?: ruVoices.firstOrNull()
        if (preferred != null) runCatching { engine.voice = preferred }
    }

    override fun updateVolumeLimit(percent: Int) {
        volumeLimitPercent = percent.coerceIn(40, 100)
    }

    override fun stopImmediately() {
        stopped.set(true)
        runCatching { tts?.stop() }
        val track = activeTrack
        activeTrack = null
        runCatching {
            track?.pause()
            track?.flush()
            track?.stop()
            track?.release()
        }
        runCatching { audioManager?.abandonAudioFocusRequest(focusRequest) }
        restoreNormalAudioRoute()
    }

    private fun restoreNormalAudioRoute() {
        val am = audioManager ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                am.clearCommunicationDevice()
            } else {
                @Suppress("DEPRECATION")
                am.isSpeakerphoneOn = true
            }
            am.mode = AudioManager.MODE_NORMAL
        }
    }

    fun release() {
        stopImmediately()
        synchronized(pcmCache) { pcmCache.clear() }
        runCatching { tts?.shutdown() }
        tts = null
    }

    override suspend fun prefetch(text: String, whisper: Boolean, fearLevel: Int) {
        if (text.isBlank() || !ready.get()) return
        val key = "$whisper|$volumeLimitPercent|$text"
        val cached = synchronized(pcmCache) { pcmCache.containsKey(key) }
        if (cached) return
        renderClip(text, whisper, fearLevel)?.let { clip ->
            synchronized(pcmCache) { pcmCache[key] = clip }
        }
    }

    override suspend fun speak(text: String, whisper: Boolean, fearLevel: Int, earpiece: Boolean) {
        if (text.isBlank()) return
        stopped.set(false)
        var waited = 0
        while (!ready.get() && waited < 2500 && !stopped.get()) {
            delay(100L)
            waited += 100
        }
        val engine = tts
        if (engine == null || !ready.get()) {
            delay(600L)
            return
        }

        val key = "$whisper|$volumeLimitPercent|$text"
        val cached = synchronized(pcmCache) { pcmCache[key] }
        runCatching { audioManager?.requestAudioFocus(focusRequest) }
        try {
            if (cached != null) {
                if (!stopped.get()) playPcm(cached.samples, cached.sampleRate, earpiece)
                return
            }
            val rendered = renderClip(text, whisper, fearLevel)
            if (stopped.get()) return
            if (rendered != null) {
                synchronized(pcmCache) { pcmCache[key] = rendered }
                playPcm(rendered.samples, rendered.sampleRate, earpiece)
            } else {
                speakDirectFallback(engine, text, whisper)
            }
        } finally {
            runCatching { audioManager?.abandonAudioFocusRequest(focusRequest) }
        }
    }

    override fun setPersona(pitch: Float, rate: Float) {
        personaPitch = pitch.coerceIn(0.7f, 1.3f)
        personaRate = rate.coerceIn(0.7f, 1.2f)
        synchronized(pcmCache) { pcmCache.clear() }
    }

    override suspend fun speakReversed(text: String, fearLevel: Int) {
        if (text.isBlank()) return
        stopped.set(false)
        val clip = renderClip(text, whisper = false, fearLevel = fearLevel)
        if (clip == null) {
            speak(text.reversed(), whisper = true, fearLevel = fearLevel)
            return
        }
        // Настоящий реверс записи + понижение тона скоростью воспроизведения.
        val reversed = clip.samples.reversedArray()
        playPcm(reversed, (clip.sampleRate * 0.82f).toInt().coerceAtLeast(8000), earpiece = false)
    }

    private suspend fun renderClip(text: String, whisper: Boolean, fearLevel: Int): MuseVoiceDsp.WavPcm? {
        val engine = tts ?: return null
        val tempWav = File(context.cacheDir, "muse_${UUID.randomUUID()}.wav")
        return try {
            val ok = synthesizeToWav(engine, text, tempWav, whisper)
            if (!ok || !tempWav.isFile || tempWav.length() <= 128L) return null
            val decoded = withContext(Dispatchers.IO) { MuseVoiceDsp.decodeWav(tempWav.readBytes()) } ?: return null
            val processed = withContext(Dispatchers.Default) {
                MuseVoiceDsp.processMuse(
                    input = decoded.samples,
                    sampleRate = decoded.sampleRate,
                    whisper = whisper,
                    fearLevel = fearLevel,
                    volumeLimitPercent = volumeLimitPercent
                )
            }
            MuseVoiceDsp.WavPcm(processed, decoded.sampleRate)
        } finally {
            runCatching { if (tempWav.exists()) tempWav.delete() }
        }
    }

    private suspend fun synthesizeToWav(engine: TextToSpeech, text: String, outFile: File, whisper: Boolean): Boolean =
        suspendCancellableCoroutine { cont ->
            val utteranceId = "utt_${UUID.randomUUID()}"
            engine.setPitch((if (whisper) 0.98f else 0.94f) * personaPitch)
            engine.setSpeechRate((if (whisper) 0.82f else 0.87f) * personaRate)
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) { if (id == utteranceId && cont.isActive) cont.resume(true) }
                @Deprecated("Deprecated in Java")
                override fun onError(id: String?) { if (id == utteranceId && cont.isActive) cont.resume(false) }
                override fun onError(id: String?, errorCode: Int) { if (id == utteranceId && cont.isActive) cont.resume(false) }
            })
            cont.invokeOnCancellation { runCatching { engine.stop() } }
            val params = Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f) }
            val code = runCatching { engine.synthesizeToFile(text, params, outFile, utteranceId) }.getOrDefault(TextToSpeech.ERROR)
            if (code != TextToSpeech.SUCCESS && cont.isActive) cont.resume(false)
        }

    private suspend fun speakDirectFallback(engine: TextToSpeech, text: String, whisper: Boolean) =
        suspendCancellableCoroutine<Unit> { cont ->
            val utteranceId = "fb_${UUID.randomUUID()}"
            engine.setPitch((if (whisper) 0.97f else 0.92f) * personaPitch)
            engine.setSpeechRate((if (whisper) 0.82f else 0.87f) * personaRate)
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) { if (id == utteranceId && cont.isActive) cont.resume(Unit) }
                @Deprecated("Deprecated in Java")
                override fun onError(id: String?) { if (id == utteranceId && cont.isActive) cont.resume(Unit) }
            })
            cont.invokeOnCancellation { runCatching { engine.stop() } }
            val params = Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, if (whisper) 0.72f else 0.95f) }
            val code = runCatching { engine.speak(text, TextToSpeech.QUEUE_FLUSH, params, utteranceId) }.getOrDefault(TextToSpeech.ERROR)
            if (code != TextToSpeech.SUCCESS && cont.isActive) cont.resume(Unit)
        }

    private suspend fun playPcm(samples: FloatArray, sampleRate: Int, earpiece: Boolean = false) = withContext(Dispatchers.IO) {
        val am = audioManager
        if (earpiece && am != null) {
            runCatching {
                am.mode = AudioManager.MODE_IN_COMMUNICATION
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val earDevice = am.availableCommunicationDevices.firstOrNull {
                        it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
                    }
                    if (earDevice != null) am.setCommunicationDevice(earDevice)
                } else {
                    @Suppress("DEPRECATION")
                    am.isSpeakerphoneOn = false
                }
            }
        }
        val gain = if (earpiece) 0.55f else 1.0f
        val pcm16 = ShortArray(samples.size) { i -> (samples[i].coerceIn(-1f, 1f) * gain * 32767f).toInt().toShort() }
        val minBuf = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(4096)
        val usage = if (earpiece) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_MEDIA
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(usage)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(minBuf * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        activeTrack = track
        try {
            track.play()
            var offset = 0
            while (offset < pcm16.size && !stopped.get()) {
                val count = (pcm16.size - offset).coerceAtMost(2048)
                val written = track.write(pcm16, offset, count)
                if (written <= 0) break
                offset += written
            }
            if (!stopped.get()) delay(180L)
        } finally {
            if (activeTrack === track) activeTrack = null
            runCatching { track.stop(); track.release() }
            if (earpiece) restoreNormalAudioRoute()
        }
    }
}
