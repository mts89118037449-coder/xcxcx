package com.questhorror.voice

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat
import com.questhorror.model.Player
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Основной голосовой движок Quest Horror.
 *
 * Исправления v0.3.0:
 *  - Устранена гонка инициализации Vosk (CompletableDeferred вместо initAttempted-флага).
 *  - Жёсткая проверка RECORD_AUDIO перед открытием микрофона.
 *  - MediaRecorder.AudioSource.MIC (лучше работает на POCO/HyperOS, чем VOICE_RECOGNITION).
 *  - Адаптивный порог тишины + мягкое автоусиление тихой речи перед Vosk (слышит с 1.5–2 м).
 *  - Сохраняет lastPartial, чтобы фразы не терялись, если finalResult пустой.
 *  - Адекватное ожидание возврата игрока из комнаты (до 45 секунд).
 */
class QuestVoiceEngine(private val context: Context) : VoiceEngine {

    enum class EngineMode { LOADING, VOSK_OFFLINE, SYSTEM_FALLBACK, NO_PERMISSION }

    private val sampleRate = LocalSpeakerIdentifier.SAMPLE_RATE
    @Volatile private var voskModel: Model? = null
    private val initStarted = AtomicBoolean(false)
    private val modelDeferred = CompletableDeferred<Model?>()
    private val listenCancelled = AtomicBoolean(false)

    @Volatile var mode: EngineMode = EngineMode.LOADING
        private set
    @Volatile var diagnosticMessage: String = "Подготовка офлайн-слуха…"
        private set
    @Volatile var lastError: String? = null
        private set

    @Volatile var onRmsChanged: ((Float) -> Unit)? = null
    @Volatile var onPartialText: ((String) -> Unit)? = null

    val isOfflineModelReady: Boolean get() = voskModel != null

    fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    /** Безопасно дождаться распаковки и загрузки офлайн-модели Vosk (без гонок). */
    suspend fun ensureModelReady(onStatus: (String) -> Unit = {}): Boolean {
        if (!hasMicPermission()) {
            mode = EngineMode.NO_PERMISSION
            diagnosticMessage = "Нет доступа к микрофону"
        }
        if (initStarted.compareAndSet(false, true)) {
            val loaded = withContext(Dispatchers.IO) {
                val dir = VoskModelUnpacker.ensureUnpacked(context) { msg ->
                    diagnosticMessage = msg
                    onStatus(msg)
                }
                if (dir == null) {
                    diagnosticMessage = "Ошибка распаковки модели, резерв: SpeechRecognizer"
                    onStatus(diagnosticMessage)
                    mode = if (hasMicPermission()) EngineMode.SYSTEM_FALLBACK else EngineMode.NO_PERMISSION
                    return@withContext null
                }
                runCatching {
                    diagnosticMessage = "Загрузка модели Vosk…"
                    onStatus(diagnosticMessage)
                    val m = Model(dir.absolutePath)
                    voskModel = m
                    mode = if (hasMicPermission()) EngineMode.VOSK_OFFLINE else EngineMode.NO_PERMISSION
                    diagnosticMessage = "Офлайн Vosk готов"
                    onStatus(diagnosticMessage)
                    m
                }.getOrElse { e ->
                    lastError = e.message
                    mode = EngineMode.SYSTEM_FALLBACK
                    diagnosticMessage = "Резерв: системное распознавание"
                    onStatus(diagnosticMessage)
                    null
                }
            }
            modelDeferred.complete(loaded)
        }
        val m = modelDeferred.await()
        return m != null
    }

    override suspend fun enroll(playerName: String): FloatArray {
        val (embedding, _) = enrollSinglePhrase()
        return embedding ?: FloatArray(0)
    }

    /** Запись одной контрольной фразы с оценкой качества SampleQuality. */
    suspend fun enrollSinglePhraseWithQuality(
        maxWaitMs: Long = 7_500L,
        onRms: (Float) -> Unit = {}
    ): Triple<FloatArray?, Float, LocalSpeakerIdentifier.SampleQuality> {
        val heard = recordPcmPhrase(
            maxWaitBeforeSpeechMs = maxWaitMs,
            maxSpeechDurationMs = 6_000L,
            silenceEndMs = 1_150L,
            feedVosk = false,
            onRms = onRms
        )
        val quality = LocalSpeakerIdentifier.evaluateSampleQuality(heard.audio)
        val features = LocalSpeakerIdentifier.extractEmbedding(heard.audio)
        return Triple(features?.embedding, features?.activeSpeechSec ?: 0f, quality)
    }

    /** Запись одной контрольной фразы с ожиданием начала речи до 7 секунд. */
    suspend fun enrollSinglePhrase(
        maxWaitMs: Long = 7_500L,
        onRms: (Float) -> Unit = {}
    ): Pair<FloatArray?, Float> {
        val (emb, sec, _) = enrollSinglePhraseWithQuality(maxWaitMs, onRms)
        return emb to sec
    }

    /** Живой тест микрофона и Vosk для экрана игроков (ждёт речь до 9 секунд). */
    suspend fun testMicAndSpeech(
        onRms: (Float) -> Unit = {},
        onPartial: (String) -> Unit = {}
    ): HeardAnswer {
        if (!hasMicPermission()) {
            lastError = "Нет доступа к микрофону"
            return HeardAnswer("", FloatArray(0), 0f)
        }
        val model = modelDeferredAwaitOrInit()
        return if (model != null) {
            recordPcmPhrase(
                maxWaitBeforeSpeechMs = 9_000L,
                maxSpeechDurationMs = 7_500L,
                silenceEndMs = 1_300L,
                feedVosk = true,
                onRms = onRms,
                onPartial = onPartial
            )
        } else {
            listenWithSystemRecognizerFallback(onRms, onPartial)
        }
    }

    /** Слушать игровой ответ: ждёт до 45 секунд, пока игрок вернётся из комнаты. */
    override suspend fun listenAnswer(): HeardAnswer {
        if (!hasMicPermission()) {
            lastError = "Нет доступа к микрофону"
            return HeardAnswer("", FloatArray(0), 0f)
        }
        val model = modelDeferredAwaitOrInit()
        return if (model != null) {
            recordPcmPhrase(
                maxWaitBeforeSpeechMs = 45_000L,
                maxSpeechDurationMs = 10_000L,
                silenceEndMs = 1_500L,
                feedVosk = true,
                onRms = { onRmsChanged?.invoke(it) },
                onPartial = { onPartialText?.invoke(it) }
            )
        } else {
            listenWithSystemRecognizerFallback(
                onRms = { onRmsChanged?.invoke(it) },
                onPartial = { onPartialText?.invoke(it) }
            )
        }
    }

    override fun identify(audio: FloatArray, players: List<Player>): Identification =
        LocalSpeakerIdentifier.identify(audio, players)

    override suspend fun monitorSilence(durationSec: Int, onRms: (Float) -> Unit): Boolean =
        withContext(Dispatchers.IO) {
            if (!hasMicPermission()) return@withContext true
            listenCancelled.set(false)
            val recorder = createAudioRecord() ?: return@withContext true
            val buf = ShortArray(1600) // 100 мс
            try {
                recorder.startRecording()
                var baseline = 0.010f
                var calibSum = 0f
                var calibCount = 0
                val calibEnd = System.currentTimeMillis() + 600L
                while (System.currentTimeMillis() < calibEnd && !listenCancelled.get()) {
                    val read = recorder.read(buf, 0, buf.size)
                    if (read > 0) {
                        calibSum += calcRms(buf, read)
                        calibCount++
                    }
                }
                if (calibCount > 0) baseline = (calibSum / calibCount).coerceAtLeast(0.008f)
                val noiseLimit = (baseline * 4.2f).coerceIn(0.06f, 0.25f)
                var loudStreak = 0
                val endMs = System.currentTimeMillis() + durationSec * 1000L

                while (System.currentTimeMillis() < endMs && !listenCancelled.get()) {
                    val read = recorder.read(buf, 0, buf.size)
                    if (read <= 0) continue
                    val rms = calcRms(buf, read)
                    onRms(rms)
                    onRmsChanged?.invoke(rms)
                    if (rms > noiseLimit) {
                        loudStreak++
                        if (loudStreak >= 3) return@withContext false
                    } else {
                        loudStreak = 0
                    }
                }
                true
            } finally {
                runCatching {
                    recorder.stop()
                    recorder.release()
                }
            }
        }

    override fun stopListening() {
        listenCancelled.set(true)
    }

    fun release() {
        stopListening()
        runCatching { voskModel?.close() }
        voskModel = null
    }

    private suspend fun modelDeferredAwaitOrInit(): Model? {
        if (!initStarted.get()) {
            ensureModelReady()
        }
        return modelDeferred.await()
    }

    private suspend fun recordPcmPhrase(
        maxWaitBeforeSpeechMs: Long,
        maxSpeechDurationMs: Long,
        silenceEndMs: Long,
        feedVosk: Boolean,
        onRms: (Float) -> Unit,
        onPartial: (String) -> Unit = {}
    ): HeardAnswer = withContext(Dispatchers.IO) {
        if (!hasMicPermission()) {
            lastError = "Нет доступа к микрофону"
            return@withContext HeardAnswer("", FloatArray(0), 0f)
        }
        lastError = null
        listenCancelled.set(false)

        val recorder = createAudioRecord() ?: run {
            lastError = "Не удалось открыть микрофон устройства"
            return@withContext HeardAnswer("", FloatArray(0), 0f)
        }
        val model = voskModel
        val recognizer = if (feedVosk && model != null) {
            runCatching { Recognizer(model, sampleRate.toFloat()) }.getOrNull()
        } else null

        val chunk = ShortArray(2048)
        val boostedChunk = ShortArray(2048)
        val collected = ArrayList<Float>(sampleRate * 6)
        val textParts = mutableListOf<String>()
        var lastPartial = ""
        var peakRms = 0f
        var speechStarted = false
        var speechStartMs = 0L
        var lastSpeechMs = 0L
        val startMs = System.currentTimeMillis()
        var noiseSum = 0f
        var noiseCount = 0
        var noiseFloor = 0.008f

        var readErrors = 0
        try {
            recorder.startRecording()
            while (!listenCancelled.get()) {
                val now = System.currentTimeMillis()
                if (!speechStarted && (now - startMs) >= maxWaitBeforeSpeechMs) break
                if (speechStarted && (now - speechStartMs) >= maxSpeechDurationMs) break

                val read = recorder.read(chunk, 0, chunk.size)
                if (read <= 0) {
                    readErrors++
                    if (readErrors >= 5) break
                    continue
                }
                readErrors = 0

                val rms = calcRms(chunk, read)
                if (rms > peakRms) peakRms = rms
                // Масштабируем RMS для плавной визуализации кольца/полосы.
                onRms((rms * 4.5f).coerceIn(0f, 1f))

                // Первые ~260 мс замеряем реальный шум комнаты.
                if (noiseCount < 3) {
                    noiseSum += rms
                    noiseCount++
                    noiseFloor = (noiseSum / noiseCount).coerceIn(0.003f, 0.025f)
                }

                val speechThreshold = max(0.009f, noiseFloor * 2.2f)
                if (rms >= speechThreshold) {
                    if (!speechStarted) {
                        speechStarted = true
                        speechStartMs = now
                    }
                    lastSpeechMs = now
                }

                // Сырое аудио для Speaker ID (храним только после/во время речи, ограничивая память ~14с).
                if (collected.size < sampleRate * 14) {
                    for (i in 0 until read) {
                        collected += chunk[i] / 32768f
                    }
                } else if (!speechStarted) {
                    // Кольцевая очистка тихого ожидания, чтобы не съесть память за 45 секунд.
                    collected.clear()
                }

                if (recognizer != null) {
                    // Мягкое автоусиление тихой речи (с расстояния 1.5–2 метра от телефона).
                    val boost = when {
                        rms < 0.004f -> 1.0f
                        rms < 0.015f -> 4.0f
                        rms < 0.035f -> 2.8f
                        rms < 0.070f -> 1.8f
                        else -> 1.0f
                    }
                    for (i in 0 until read) {
                        boostedChunk[i] = (chunk[i] * boost).toInt().coerceIn(-32000, 32000).toShort()
                    }
                    if (recognizer.acceptWaveForm(boostedChunk, read)) {
                        val txt = extractVoskText(recognizer.result, "text")
                        if (txt.isNotBlank()) {
                            textParts += txt
                            lastPartial = ""
                            onPartial(textParts.joinToString(" "))
                            speechStarted = true
                            if (speechStartMs == 0L) speechStartMs = now
                            lastSpeechMs = now
                        }
                    } else {
                        val partial = extractVoskText(recognizer.partialResult, "partial")
                        if (partial.isNotBlank()) {
                            lastPartial = partial
                            val combined = (textParts + partial).joinToString(" ")
                            onPartial(combined)
                            if (!speechStarted) {
                                speechStarted = true
                                speechStartMs = now
                            }
                            lastSpeechMs = now
                        }
                    }
                }

                if (speechStarted && (now - lastSpeechMs) >= silenceEndMs) {
                    break
                }
            }

            if (recognizer != null) {
                val tail = extractVoskText(recognizer.finalResult, "text")
                if (tail.isNotBlank()) textParts += tail
                else if (lastPartial.isNotBlank()) textParts += lastPartial
            }

            val fullText = textParts.joinToString(" ").replace(Regex("\\s+"), " ").trim()
            HeardAnswer(fullText, collected.toFloatArray(), peakRms)
        } finally {
            runCatching { recognizer?.close() }
            runCatching {
                recorder.stop()
                recorder.release()
            }
        }
    }

    /** Резервный путь через системный SpeechRecognizer (без жёсткого EXTRA_PREFER_OFFLINE). */
    private suspend fun listenWithSystemRecognizerFallback(
        onRms: (Float) -> Unit,
        onPartial: (String) -> Unit
    ): HeardAnswer = withContext(Dispatchers.Main) {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            lastError = "На устройстве недоступен SpeechRecognizer"
            return@withContext HeardAnswer("", FloatArray(0), 0f)
        }
        suspendCancellableCoroutine { cont ->
            val sr = SpeechRecognizer.createSpeechRecognizer(context)
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            }
            var bestPartial = ""
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {
                    onRms(((rmsdB + 2f) / 12f).coerceIn(0f, 1f))
                }
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onError(error: Int) {
                    lastError = "SpeechRecognizer error=$error"
                    sr.destroy()
                    if (cont.isActive) {
                        val fallbackText = bestPartial
                        cont.resume(HeardAnswer(fallbackText, FloatArray(0), if (fallbackText.isNotBlank()) 0.25f else 0f))
                    }
                }
                override fun onResults(results: Bundle?) {
                    val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull().orEmpty().ifBlank { bestPartial }
                    sr.destroy()
                    if (cont.isActive) cont.resume(HeardAnswer(text, FloatArray(0), if (text.isNotBlank()) 0.25f else 0f))
                }
                override fun onPartialResults(partialResults: Bundle?) {
                    val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull().orEmpty()
                    if (partial.isNotBlank()) {
                        bestPartial = partial
                        onPartial(partial)
                    }
                }
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
            cont.invokeOnCancellation {
                runCatching {
                    sr.cancel()
                    sr.destroy()
                }
            }
            runCatching { sr.startListening(intent) }.onFailure {
                lastError = it.message
                sr.destroy()
                if (cont.isActive) cont.resume(HeardAnswer("", FloatArray(0), 0f))
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun createAudioRecord(): AudioRecord? {
        if (!hasMicPermission()) return null
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)

        // Сначала MIC (стабильнее на HyperOS/MIUI), потом VOICE_RECOGNITION как резерв.
        val sources = intArrayOf(MediaRecorder.AudioSource.MIC, MediaRecorder.AudioSource.VOICE_RECOGNITION)
        for (src in sources) {
            val rec = runCatching {
                val r = AudioRecord(
                    src,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 2
                )
                if (r.state == AudioRecord.STATE_INITIALIZED) r else {
                    r.release()
                    null
                }
            }.getOrNull()
            if (rec != null) return rec
        }
        return null
    }

    private fun calcRms(buf: ShortArray, count: Int): Float {
        var sum = 0.0
        for (i in 0 until count) {
            val v = buf[i] / 32768.0
            sum += v * v
        }
        return sqrt(sum / count).toFloat()
    }

    private fun extractVoskText(json: String, field: String): String =
        runCatching { JSONObject(json).optString(field, "").trim() }.getOrDefault("")
}
