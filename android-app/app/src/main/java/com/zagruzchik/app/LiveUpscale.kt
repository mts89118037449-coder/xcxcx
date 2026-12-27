package com.zagruzchik.app

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.nio.ByteBuffer
import java.nio.FloatBuffer
import java.security.MessageDigest
import kotlin.math.PI
import kotlin.math.cos

/**
 * Живой ИИ-апскейл LavaSR прямо во время воспроизведения: Выкл / LavaSR.
 * Переключается из меню плеера по трём точкам, рядом с эквалайзером, на ходу.
 *
 * Как устроено, простыми словами:
 *  - процессор стоит первым в цепочке звука Media3, перед эквалайзером;
 *  - оригинал пишется в кольцевой буфер, отдельный поток обрабатывает куски
 *    нейросетью чуть впереди воспроизведения;
 *  - если обработанный кусок успел — играет он, если нет — оригинал.
 *    Поэтому нет пауз и рассинхрона: если кусок опоздал, честно играет
 *    оригинал, без пауз.
 * Всё локально на телефоне, серверов нет. Это не оригинал и не lossless.
 *
 * Модель LavaSR (Apache-2.0, обучена на речи — на музыке возможны артефакты
 * верха, поэтому DSP в LavaDsp специально давит «металл»: см. addGeneratedTop).
 */
object LiveUpscale {
    enum class Mode(val label: String) { OFF("Выкл"), LAVASR("LavaSR") }

    // Файлы моделей и их хэши (проверяются при первой распаковке из assets).
    internal const val LAVA_BACKBONE = "lavasr_backbone.onnx"
    internal const val LAVA_HEAD = "lavasr_spec_head.onnx"
    private const val LAVA_BACKBONE_SHA = "0bc915649f765d40ca52bd3a2272a28e8f7636b09c2ee3148662a69041f28cd9"
    private const val LAVA_HEAD_SHA = "a54a5d5d652aceb76b2f48cf9f0ab3f4def0d44427dc7af641fd24284342a48a"
    // Размеры файлов моделей: нужны для проверки полной распаковки. Спрашивать размер
    // через assets.openFd нельзя — модели в APK сжаты, и Android на сжатом
    // asset падает с "This file cannot be opened as a file descriptor".
    private val MODEL_SIZES = mapOf(
        LAVA_BACKBONE to 51_761_958L,
        LAVA_HEAD to 4_208_522L,
    )
    private const val LOAD_TIMEOUT_MS = 45_000L   // дольше — подпись «не загрузилась»
    private const val RETRY_AFTER_MS = 30_000L    // после ошибки не долбим загрузку каждую секунду

    @Volatile var mode: Mode = Mode.OFF
        private set

    /**
     * true, когда текущий трек подтверждённо lossless (FLAC/ALAC/WAV):
     * LavaSR прозрачно пропускает студийный мастер без синтетической достройки верхов.
     */
    @Volatile var isCurrentSourceLossless: Boolean = false

    /** Сила живого эффекта, %: 30/60/75/100/150, по умолчанию 75 (чистый верх без металла). */
    @Volatile var strengthPercent: Int = 75
        private set
    @Volatile var strengthGeneration = 0
        private set

    /** Человеческий статус для меню плеера: что реально происходит со звуком. */
    @Volatile var status: String = "Выключено"
        private set

    // Живая телеметрия реально обработанных окон (доказывает, что нейросеть действительно работает, а не идёт dry).
    @Volatile var processedWindows: Long = 0L
        internal set
    @Volatile var wetFramesEmitted: Long = 0L
        internal set
    @Volatile var dryFramesEmitted: Long = 0L
        internal set
    @Volatile var lastInferMs: Long = 0L
        internal set

    /** True, если LavaSR действительно обработал хотя бы одно окно текущего трека. */
    val isActivelyUpscaling: Boolean
        get() = mode != Mode.OFF && !isCurrentSourceLossless && processedWindows > 0L

    internal fun resetMetrics() {
        processedWindows = 0L
        wetFramesEmitted = 0L
        dryFramesEmitted = 0L
        lastInferMs = 0L
    }

    internal fun setModeForTest(newMode: Mode, strength: Int = 75) {
        mode = newMode
        strengthPercent = strength
        strengthGeneration++
        isCurrentSourceLossless = false
        resetMetrics()
    }

    @Volatile private var appCtx: Context? = null
    @Volatile private var loadingSince = 0L       // когда началась текущая загрузка, 0 = не грузимся
    // Сессии живут в объекте, а не в процессоре: переживают пересоздание плеера
    // и повторные открытия меню, второй раз модель не грузится.
    private val loadLock = Any()
    private val sessions = HashMap<String, OrtSession>()
    private val failures = HashMap<Mode, Pair<Long, String>>()  // режим -> (когда, ошибка)
    @Volatile private var preloading: Mode? = null

    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
        val prefs = ctx.getSharedPreferences("app", Context.MODE_PRIVATE)
        val hasModels = runCatching {
            val list = ctx.assets.list("") ?: emptyArray()
            LAVA_BACKBONE in list && LAVA_HEAD in list
        }.getOrDefault(false)
        // По умолчанию включаем LavaSR, если модели вшиты и пользователь явно не отключал режим.
        val defaultMode = if (hasModels) Mode.LAVASR.name else Mode.OFF.name
        val saved = prefs.getString("liveUpscaleMode", null) ?: defaultMode
        mode = Mode.entries.firstOrNull { it.name == saved } ?: Mode.OFF
        strengthPercent = prefs.getInt("liveUpscaleStrength", 75)
        if (mode != Mode.OFF) { startLoading(mode, delayMs = 3_000L) }
    }

    fun setStrength(ctx: Context, percent: Int) {
        appCtx = ctx.applicationContext
        strengthPercent = percent
        strengthGeneration++  // процессор выбросит куски со старой силой
        ctx.getSharedPreferences("app", Context.MODE_PRIVATE)
            .edit().putInt("liveUpscaleStrength", percent).apply()
    }

    fun setMode(ctx: Context, newMode: Mode) {
        appCtx = ctx.applicationContext
        mode = newMode
        ctx.getSharedPreferences("app", Context.MODE_PRIVATE)
            .edit().putString("liveUpscaleMode", newMode.name).apply()
        if (newMode == Mode.OFF) {
            loadingSince = 0
            status = "Выключено"
        } else {
            failures.remove(newMode)  // ручной выбор = пробуем заново сразу
            startLoading(newMode, delayMs = 0L)
        }
    }

    internal fun setStatus(text: String) { status = text }

    /** Подпись для меню: только человеческие состояния, без техники. */
    fun statusForUi(): String {
        val since = loadingSince
        if (since != 0L && System.currentTimeMillis() - since > LOAD_TIMEOUT_MS)
            return "Не загрузилась, играет оригинал"
        return status
    }

    fun isLoading() = loadingSince != 0L

    /** Загрузка модели отдельным потоком: при старте сервиса ждём [delayMs], чтобы не мешать первому треку. */
    private fun startLoading(m: Mode, delayMs: Long = 0L) {
        if (isLoaded(m)) {
            loadingSince = 0
            status = "Работает"
            return
        }
        loadingSince = System.currentTimeMillis()
        status = "Загрузка…"
        if (preloading == m) return
        preloading = m
        Thread({
            runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND) }
            try {
                if (delayMs > 0L) Thread.sleep(delayMs)
                if (mode != m) return@Thread
                ensureLoaded(m)
                if (mode == m) status = "Работает"
            } catch (e: Throwable) {
                if (mode == m) status = "Не загрузилась, играет оригинал"
            } finally {
                if (preloading == m) preloading = null
                if (mode == m) loadingSince = 0
            }
        }, "live-upscale-load").apply { isDaemon = true; start() }
    }

    private fun assetsFor(m: Mode): List<Pair<String, String>> =
        if (m == Mode.LAVASR) listOf(LAVA_BACKBONE to LAVA_BACKBONE_SHA, LAVA_HEAD to LAVA_HEAD_SHA)
        else emptyList()

    fun isLoaded(m: Mode): Boolean = synchronized(loadLock) {
        assetsFor(m).all { sessions.containsKey(it.first) }
    }

    internal fun sessionFor(asset: String): OrtSession? = synchronized(loadLock) { sessions[asset] }

    /**
     * Грузит сессии режима (если ещё нет) со стадиями в статусе.
     * После ошибки повтор не раньше чем через 30 с — иначе битая загрузка
     * крутилась бы по кругу и жрала процессор.
     */
    internal fun ensureLoaded(m: Mode) {
        val ctx = appCtx ?: error("LiveUpscale не инициализирован")
        synchronized(loadLock) {
            failures[m]?.let { (at, msg) ->
                if (System.currentTimeMillis() - at < RETRY_AFTER_MS) error(msg)
                failures.remove(m)
            }
            try {
                for ((asset, sha) in assetsFor(m)) {
                    if (sessions.containsKey(asset)) continue
                    val file = modelFile(ctx, asset, sha) { stage ->
                        if (mode == m) status = "Загрузка…"
                    }
                    sessions[asset] = createSession(ctx, file, asset) { stage ->
                        if (mode == m) status = "Загрузка…"
                    }
                }
            } catch (e: Exception) {
                failures[m] = System.currentTimeMillis() to (e.message ?: e.javaClass.simpleName)
                throw e
            }
        }
    }

    /** Сессия ONNX LavaSR: XNNPACK, не вышло — CPU (работает 100%, не трогаем). */
    private fun createSession(ctx: Context, file: File, asset: String, stage: (String) -> Unit): OrtSession {
        val env = OrtEnvironment.getEnvironment()
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        fun options(basicOpt: Boolean, configure: OrtSession.SessionOptions.() -> Unit) =
            OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(threads)
                // Для XNNPACK полная оптимизация графа на большой модели компилируется
                // очень долго — там базовая, она почти не влияет на скорость счёта.
                setOptimizationLevel(
                    if (basicOpt) OrtSession.SessionOptions.OptLevel.BASIC_OPT
                    else OrtSession.SessionOptions.OptLevel.ALL_OPT
                )
                configure()
            }
        try {
            stage("загрузка")
            val s = env.createSession(file.absolutePath, options(true) {
                addXnnpack(mapOf("intra_op_num_threads" to threads.toString()))
            })
            return s
        } catch (e: Exception) { /* и XNNPACK нет — чистый CPU */ }
        stage("загрузка")
        return env.createSession(file.absolutePath, options(false) {})
    }

    /**
     * Модель из assets в приватную папку. Копирование с процентами в статусе,
     * хэш считается потоком (не readBytes на 50–70 МБ), повторная проверка
     * пропускается по маркеру рядом с файлом.
     */
    internal fun modelFile(ctx: Context, asset: String, sha256: String, stage: (String) -> Unit): File {
        val dir = File(ctx.filesDir, "ai_models").apply { mkdirs() }
        val file = File(dir, asset)
        val marker = File(dir, "$asset.verified")
        if (file.isFile && marker.isFile &&
            marker.readText().trim() == "$sha256:${file.length()}"
        ) return file

        // Распаковываем потоком из assets. Сюда попадаем и если файл уже есть,
        // но маркер не совпал (битая/частичная распаковка): перезаписываем,
        // а не падаем на проверке хэша по кругу.
        stage("загрузка")
        val tmp = File(dir, "$asset.tmp")
        val total = (MODEL_SIZES[asset] ?: 1L).coerceAtLeast(1)
        var done = 0L
        ctx.assets.open(asset).use { input ->
            tmp.outputStream().use { out ->
                val buf = ByteArray(256 * 1024)
                var lastPct = -1
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    done += n
                    val pct = (done * 100 / total).toInt().coerceAtMost(100)
                    if (pct != lastPct) { lastPct = pct; stage("загрузка") }
                }
            }
        }
        check(done == total) { "Модель $asset распаковалась не полностью: $done из $total байт" }
        if (file.exists()) file.delete()
        check(tmp.renameTo(file)) { "Не удалось распаковать модель $asset" }
        stage("загрузка")
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(256 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        val hash = digest.digest().joinToString("") { "%02x".format(it) }
        check(hash == sha256) { "Файл модели $asset повреждён" }
        marker.writeText("$sha256:${file.length()}")
        return file
    }
}

@UnstableApi
class LiveUpscaleProcessor(private val ctx: Context?) : BaseAudioProcessor() {

    private companion object {
        // Кольцевой буфер ~12 секунд при 44.1 кГц: задержка выхода 1.2 с,
        // кусок 0.5 с — запаса хватает, а памяти в 4 раза меньше (40 -> 10 МБ).
        const val RING = 1 shl 19
        const val RING_MASK = RING - 1
    }

    private var channels = 2
    private var sampleRate = 44100
    private var isFloat = false
    private var firstWindowDone = false
    private var wetFadeLeft = 0
    private var wetFadeTotal = 1

    // Оригинал и обработанный звук по номерам кадров; вес — для кроссфейда кусков.
    // Лениво: запасной процессор и выключенный апскейл память не едят.
    private var ringReady = false
    private val origL by lazy { ringReady = true; FloatArray(RING) }
    private val origR by lazy { FloatArray(RING) }
    private val procL by lazy { FloatArray(RING) }
    private val procR by lazy { FloatArray(RING) }
    private val procW by lazy { FloatArray(RING) }

    @Volatile private var inputPos = 0L    // сколько кадров уже пришло от декодера
    @Volatile private var outputPos = 0L   // сколько кадров уже ушло в колонки
    @Volatile private var generation = 0   // растёт при перемотке/смене режима: старые куски не пишем
    private var nextProcess = 0L           // следующий кадр, который обработает рабочий поток
    private var seenMode = LiveUpscale.Mode.OFF
    private var seenStrengthGen = LiveUpscale.strengthGeneration
    private val workLock = Object()
    @Volatile private var ecoBypass = false
    private var lastEcoCheckMs = 0L
    private var lastWakePos = 0L
    private var worker: Thread? = null
    private var hasFed = false

    internal fun shouldBypassForEco(eco: Boolean): Boolean = eco

    /** Тестовый хук для детерминированной JVM-проверки реального Media3 AudioProcessingPipeline без native .so. */
    internal var testRunHook: ((FloatArray, FloatArray) -> Pair<FloatArray, FloatArray>)? = null

    /** Размер шага обработки (кадров): первое окно короче (250 мс), дальше 350 мс. */
    internal fun hopFrames(sr: Int, firstDone: Boolean): Int =
        if (!firstDone) sr / 4 else (sr * 35) / 100

    /** Размер перекрытия с каждой стороны (кадров): 125 мс (> 2.5 окна STFT при 44.1 кГц). */
    internal fun contextFrames(sr: Int): Int = sr / 8

    private fun wakeWorker() {
        synchronized(workLock) { workLock.notifyAll() }
    }

    // Сессии нейросетей живут в LiveUpscale (кэш между открытиями меню и плеерами).

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT && inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        isFloat = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        channels = inputAudioFormat.channelCount
        sampleRate = inputAudioFormat.sampleRate.coerceAtLeast(8000)
        resetStream()
        return inputAudioFormat
    }

    private fun resetStream() {
        generation++
        inputPos = 0; outputPos = 0; nextProcess = 0
        firstWindowDone = false
        wetFadeLeft = 0
        wetFadeTotal = maxOf(1, (sampleRate * 6) / 100) // 60 мс плавного raised-cosine входа wet
        LiveUpscale.resetMetrics()
        if (ringReady) procW.fill(0f)
        seenMode = LiveUpscale.mode
        lastWakePos = 0L
        wakeWorker()
    }

    override fun onFlush() = resetStream()
    override fun onReset() = resetStream()

    /**
     * Задержка буфера lookahead при включённом апскейле, кадров.
     * Инвариант: delayFrames (680 мс) > steadyHop (350 мс) + context (125 мс) = 475 мс,
     * что даёт +205 мс запаса для стабильной работы LavaSR на каждом окне (без dry-дедлока build 260–267).
     * Декодер MediaCodec опережает реальное время в 50–100×, поэтому буфер заполняется за ~10–15 мс.
     */
    internal fun delayFrames(): Long =
        if (LiveUpscale.mode == LiveUpscale.Mode.OFF || LiveUpscale.isCurrentSourceLossless || ecoBypass) 0L
        else sampleRate * 68L / 100L

    /** Отдаёт кадры из кольца до позиции [until]: обработанные, где успели, иначе оригинал. */
    private fun emit(until: Long) {
        val count = (until - outputPos).coerceAtLeast(0L)
        if (count == 0L) return
        val bytesPerSample = if (isFloat) 4 else 2
        val out = replaceOutputBuffer(maxOf(1, (count * bytesPerSample * channels).toInt()))
        val mode = LiveUpscale.mode
        val wetAllowed = mode != LiveUpscale.Mode.OFF && !LiveUpscale.isCurrentSourceLossless && !ecoBypass
        var oPos = outputPos
        repeat(count.toInt()) {
            val i = (oPos and RING_MASK.toLong()).toInt()
            val w = procW[i]
            val useWet = wetAllowed && w > 0.01f
            var l = origL[i]
            var r = origR[i]
            if (useWet) {
                LiveUpscale.wetFramesEmitted++
                val wl = procL[i] / w
                val wr = procR[i] / w
                if (wetFadeLeft > 0) {
                    val t = 1f - (wetFadeLeft.toFloat() / wetFadeTotal.toFloat())
                    val fade = 0.5f - 0.5f * cos(PI * t).toFloat()
                    l += (wl - l) * fade
                    r += (wr - r) * fade
                    wetFadeLeft--
                } else {
                    l = wl
                    r = wr
                }
            } else {
                LiveUpscale.dryFramesEmitted++
            }
            if (isFloat) {
                out.putFloat(if (l.isFinite()) l.coerceIn(-4f, 4f) else 0f)
                if (channels == 2) out.putFloat(if (r.isFinite()) r.coerceIn(-4f, 4f) else 0f)
            } else {
                out.putShort(kotlin.math.round(l.coerceIn(-1f, 1f) * 32768f).toInt().coerceIn(-32768, 32767).toShort())
                if (channels == 2) out.putShort(kotlin.math.round(r.coerceIn(-1f, 1f) * 32768f).toInt().coerceIn(-32768, 32767).toShort())
            }
            // Кадр выдан — ячейку кольца очищаем. Без этого через ~47 с кольцо
            // оборачивалось, и новый обработанный кусок складывался со старым:
            // звучала одна песня в двух местах одновременно (эхо LavaSR).
            procW[i] = 0f; procL[i] = 0f; procR[i] = 0f
            oPos++
        }
        outputPos = oPos
        out.flip()
    }

    override fun onQueueEndOfStream() {
        // Трек закончился: отдаём задержанный хвост целиком, иначе потеряем ~140 мс.
        if (channels <= 2) emit(inputPos)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val bytesPerSample = if (isFloat) 4 else 2
        val frames = inputBuffer.remaining() / (bytesPerSample * channels)
        if (frames == 0) return
        hasFed = true
        val mode = LiveUpscale.mode
        val lossless = LiveUpscale.isCurrentSourceLossless
        val nowMs = runCatching { android.os.SystemClock.uptimeMillis() }.getOrDefault(0L)
        if (lastEcoCheckMs == 0L || nowMs - lastEcoCheckMs > 5_000L) {
            lastEcoCheckMs = nowMs
            val nextEco = shouldBypassForEco(ctx?.let { c -> runCatching { BatteryEcoMode.isEcoActive(c) }.getOrDefault(false) } ?: false)
            if (nextEco != ecoBypass) {
                ecoBypass = nextEco
                wakeWorker()
            }
        }
        val skipForEco = ecoBypass

        // На подтверждённом lossless (FLAC/WAV) или в эко-режиме прозрачно пропускаем без задержки.
        if (lossless && mode != LiveUpscale.Mode.OFF) {
            LiveUpscale.setStatus("Lossless · без обработки")
        } else if (skipForEco && mode != LiveUpscale.Mode.OFF) {
            LiveUpscale.setStatus("Эко-режим · оригинал")
        }

        // Смена режима или силы на ходу: обработанное выбрасываем, начинаем с выхода.
        if (mode != seenMode || LiveUpscale.strengthGeneration != seenStrengthGen) {
            seenMode = mode
            seenStrengthGen = LiveUpscale.strengthGeneration
            generation++
            firstWindowDone = false
            wetFadeLeft = 0
            if (ringReady) procW.fill(0f)
            nextProcess = outputPos
            lastWakePos = 0L
            if (mode != LiveUpscale.Mode.OFF && !lossless && !skipForEco) {
                ensureWorker()
                wakeWorker()
            }
        }

        // 1) Пишем оригинал в кольцо — рабочий поток берёт его оттуда.
        var pos = inputPos
        if (channels == 2) {
            if (isFloat) {
                repeat(frames) {
                    val i = (pos and RING_MASK.toLong()).toInt()
                    origL[i] = inputBuffer.float
                    origR[i] = inputBuffer.float
                    pos++
                }
            } else {
                repeat(frames) {
                    val i = (pos and RING_MASK.toLong()).toInt()
                    origL[i] = inputBuffer.short / 32768f
                    origR[i] = inputBuffer.short / 32768f
                    pos++
                }
            }
        } else if (channels == 1) {
            if (isFloat) {
                repeat(frames) {
                    val i = (pos and RING_MASK.toLong()).toInt()
                    val v = inputBuffer.float
                    origL[i] = v
                    origR[i] = v
                    pos++
                }
            } else {
                repeat(frames) {
                    val i = (pos and RING_MASK.toLong()).toInt()
                    val v = inputBuffer.short / 32768f
                    origL[i] = v
                    origR[i] = v
                    pos++
                }
            }
        } else {
            // Больше двух каналов нейросети не трогают: звук как есть.
            val out = replaceOutputBuffer(frames * bytesPerSample * channels)
            if (out !== inputBuffer) out.put(inputBuffer)
            out.flip(); return
        }
        inputPos = pos

        // 2) Отдаём кадры с запасом lookahead (680 мс), чтобы рабочий поток успевал обрабатывать 100% окон.
        emit(maxOf(outputPos, inputPos - delayFrames()))
        if (mode != LiveUpscale.Mode.OFF && !lossless && !skipForEco) {
            ensureWorker()
            val hop = hopFrames(sampleRate, firstWindowDone)
            val ctxF = contextFrames(sampleRate)
            if (pos >= nextProcess + hop + ctxF || pos - lastWakePos >= sampleRate / 12) {
                lastWakePos = pos
                wakeWorker()
            }
        }
    }

    private fun ensureWorker() {
        if (worker?.isAlive == true) return
        worker = Thread({ workerLoop() }, "live-upscale").apply {
            isDaemon = true
            priority = Thread.MAX_PRIORITY - 1  // звуку нельзя голодать за UI и декодером
            start()
        }
    }

    /**
     * Рабочий поток: берёт куски оригинала чуть впереди воспроизведения,
     * гоняет через нейросеть и пишет результат в кольцо с кроссфейдом.
     * Кусок = hop новых кадров + context контекста с каждой стороны.
     */
    private fun workerLoop() {
        runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO) }
        while (true) {
            val mode = LiveUpscale.mode
            if (mode == LiveUpscale.Mode.OFF || LiveUpscale.isCurrentSourceLossless || ecoBypass) {
                synchronized(workLock) {
                    if (LiveUpscale.mode == LiveUpscale.Mode.OFF || LiveUpscale.isCurrentSourceLossless || ecoBypass) {
                        runCatching { workLock.wait() }
                    }
                }
                continue
            }
            val sr = sampleRate
            // Первое окно короче (250 мс), дальше 350 мс + контекст 125 мс — всегда укладывается в буфер 680 мс.
            val hop = hopFrames(sr, firstWindowDone)
            val context = contextFrames(sr)
            // Отстали за выход — бросаем старые куски, догоняем воспроизведение.
            if (nextProcess < outputPos) {
                nextProcess = outputPos
            }
            if (inputPos < nextProcess + hop + context) {
                if (!firstWindowDone && LiveUpscale.processedWindows == 0L) {
                    LiveUpscale.setStatus("Разогрев…")
                }
                synchronized(workLock) {
                    if (inputPos < nextProcess + hop + context &&
                        LiveUpscale.mode != LiveUpscale.Mode.OFF &&
                        !LiveUpscale.isCurrentSourceLossless &&
                        !ecoBypass
                    ) {
                        runCatching { workLock.wait(250L) }
                    }
                }
                continue
            }

            val gen = generation
            val start = nextProcess
            val windowLen = hop + 2 * context
            val winL = FloatArray(windowLen); val winR = FloatArray(windowLen)
            for (k in 0 until windowLen) {
                val p = start - context + k
                if (p >= 0) {
                    val i = (p and RING_MASK.toLong()).toInt()
                    winL[k] = origL[i]; winR[k] = origR[i]
                }
            }
            val tInfer0 = System.nanoTime()
            val wet = try {
                val hook = testRunHook
                if (hook != null) {
                    hook(winL, winR)
                } else {
                    LiveUpscale.ensureLoaded(mode)  // обычно уже загружена предзагрузкой
                    runLava(winL, winR) // режим здесь всегда LavaSR: OFF отсечён выше
                }
            } catch (e: Throwable) {
                LiveUpscale.setStatus("Не загрузилась, играет оригинал")
                Thread.sleep(2000)  // повтор загрузки сам ограничит LiveUpscale (30 с)
                null
            }
            val inferMs = (System.nanoTime() - tInfer0) / 1_000_000L
            if (wet == null || gen != generation || LiveUpscale.mode != mode) {
                continue
            }

            // Пишем кусок с перекрытием: края плавно нарастают/затухают (кроссфейд соседних кусков).
            val overlap = context
            val writeFrom = start - overlap / 2
            val writeLen = hop + overlap
            for (k in 0 until writeLen) {
                if (gen != generation) break  // перемотка/смена режима посреди куска
                val p = writeFrom + k
                if (p < 0) continue
                // За выход не пишем: эти кадры уже сыграли, а запись оставила бы
                // мусор в кольце, который всплыл бы через оборот (~47 с) эхом.
                if (p < outputPos) continue
                val wIdx = (p - (start - context)).toInt()
                if (wIdx !in 0 until windowLen) continue
                val ramp = when {
                    k < overlap -> 0.5f - 0.5f * cos(PI * k / overlap).toFloat()
                    k >= writeLen - overlap -> 0.5f + 0.5f * cos(PI * (k - (writeLen - overlap)) / overlap).toFloat()
                    else -> 1f
                }
                val i = (p and RING_MASK.toLong()).toInt()
                if (procW[i] == 0f) { procL[i] = 0f; procR[i] = 0f }
                procL[i] += wet.first[wIdx] * ramp
                procR[i] += wet.second[wIdx] * ramp
                procW[i] += ramp
            }
            if (!firstWindowDone) {
                firstWindowDone = true
                wetFadeLeft = wetFadeTotal // плавный 60 мс вход обработанного звука без щелчка
            }
            nextProcess = start + hop
            LiveUpscale.processedWindows++
            LiveUpscale.lastInferMs = inferMs
            // Честный статус: нейросеть реально отработала окно.
            LiveUpscale.setStatus("Работает")
        }
    }

    /**
     * LavaSR: mel обоих каналов одним батчем -> backbone -> spec_head -> ISTFT,
     * затем сгенерированный верх добавляется к оригиналу (см. LavaDsp: там же
     * подавление «металла» речевой модели — пики, фаза, плавный кроссовер).
     * Речевой пресет с заменой выше 4 кГц музыке вредит, поэтому так.
     */
    private fun runLava(winL: FloatArray, winR: FloatArray): Pair<FloatArray, FloatArray> {
        val env = OrtEnvironment.getEnvironment()
        val backbone = LiveUpscale.sessionFor(LiveUpscale.LAVA_BACKBONE) ?: error("Модель LavaSR не загружена")
        val head = LiveUpscale.sessionFor(LiveUpscale.LAVA_HEAD) ?: error("Модель LavaSR не загружена")

        // Модель LavaSR обучена строго на 44 100 Гц (Slaney mel + STFT 2048/512).
        // Если поток 48 кГц (Opus/AAC/Rutube), ресемплируем до входа в сеть и обратно
        // перед addGeneratedTop на родном sampleRate — тональность и компенсация сохраняются.
        val modelRate = 44100
        val needsResample = sampleRate != modelRate
        val inL = if (needsResample) LavaResampler.resample(winL, sampleRate, modelRate) else winL
        val inR = if (needsResample) LavaResampler.resample(winR, sampleRate, modelRate) else winR

        val melL = LavaDsp.logMel(inL); val melR = LavaDsp.logMel(inR)
        val frames = melL[0].size
        val melFlat = FloatArray(2 * LavaDsp.MELS * frames)
        var p = 0
        for (mel in listOf(melL, melR)) for (m in 0 until LavaDsp.MELS) {
            mel[m].copyInto(melFlat, p); p += frames
        }
        val melTensor = OnnxTensor.createTensor(
            env, FloatBuffer.wrap(melFlat), longArrayOf(2, LavaDsp.MELS.toLong(), frames.toLong())
        )
        val hiddenResult = backbone.run(mapOf("mel" to melTensor))
        @Suppress("UNCHECKED_CAST")
        val hidden = hiddenResult[0].value as Array<Array<FloatArray>>  // [2][frames][512]
        melTensor.close(); hiddenResult.close()

        val hiddenFlat = FloatArray(2 * frames * 512)
        p = 0
        for (ch in 0..1) for (t in 0 until frames) {
            hidden[ch][t].copyInto(hiddenFlat, p); p += 512
        }
        val hiddenTensor = OnnxTensor.createTensor(
            env, FloatBuffer.wrap(hiddenFlat), longArrayOf(2, frames.toLong(), 512)
        )
        val headResult = head.run(mapOf("hidden" to hiddenTensor))
        @Suppress("UNCHECKED_CAST")
        val real = headResult[0].value as Array<Array<FloatArray>>  // [2][1025][frames]
        @Suppress("UNCHECKED_CAST")
        val imag = headResult[1].value as Array<Array<FloatArray>>
        hiddenTensor.close(); headResult.close()

        // Сила эффекта расширяет полосу достройки и её усиление. Пороги выше,
        // чем в сборке 230 (там 100 = 8 кГц): зона 6-8 кГц — максимальная
        // чувствительность слуха, куда речевая модель тащит сибилянты и металл.
        // Яркость добираем усилением, а не снижением порога; сам металл давит
        // LavaDsp.addGeneratedTop (потолок пиков, фаза оригинала, кроссовер).
        // Нормализация generated к RMS оригинала — как в 230: сеть отдаёт
        // сгенерированное примерно на 3 дБ тише, без неё эффекта не слышно.
        val strength = LiveUpscale.strengthPercent
        val cutoff = when {
            strength <= 30 -> 12000.0
            strength <= 60 -> 11000.0
            strength <= 100 -> 10000.0
            else -> 9000.0
        }
        // Сборка 233: gain — множитель ЦЕЛИ заполнения верха, а не добавки
        // поверх (см. fill-only в LavaDsp). Замер против lossless: на MP3-320
        // цель x1.0 ближе всего к оригиналу, на MP3-128 адаптив в LavaDsp
        // сам поднимает цель до x2.2 по срезу верха. Сила двигает цель мягко.
        val gain = when {
            strength <= 30 -> 0.6f
            strength <= 60 -> 0.85f
            strength <= 100 -> 1.1f
            else -> 1.5f
        }
        val rawGenL = LavaDsp.istft(real[0], imag[0], inL.size)
        val rawGenR = LavaDsp.istft(real[1], imag[1], inR.size)
        val genL = if (needsResample) LavaResampler.resample(rawGenL, modelRate, sampleRate, winL.size) else rawGenL
        val genR = if (needsResample) LavaResampler.resample(rawGenR, modelRate, sampleRate, winR.size) else rawGenR
        fun rms(x: FloatArray) = kotlin.math.sqrt(x.sumOf { (it * it).toDouble() } / x.size)
        val origRms = kotlin.math.sqrt((rms(winL) * rms(winL) + rms(winR) * rms(winR)) / 2)
        val genRms = kotlin.math.sqrt((rms(genL) * rms(genL) + rms(genR) * rms(genR)) / 2)
        val norm = if (genRms > 1e-9) (origRms / genRms).coerceIn(0.5, 2.5).toFloat() else 1f
        for (i in genL.indices) { genL[i] *= norm; genR[i] *= norm }
        val (wetL, wetR) = LavaDsp.addGeneratedTopStereo(winL, winR, genL, genR, sampleRate, cutoffHz = cutoff, gain = gain, strengthPercent = strength)
        // Ширина и гармоники баса — лёгкий DSP поверх; в float-тракте пики ловит финальный MasteringLimiterProcessor.
        val (widenedL, widenedR) = LavaDsp.widenAndBassHarmonics(wetL, wetR, sampleRate, strength, preserveFloatHeadroom = isFloat)
        // Строгое RMS-выравнивание с оригиналом: при любом переходе dry↔wet громкость совпадает (±0.2 дБ).
        return LavaDsp.matchRmsStereo(winL, winR, widenedL, widenedR)
    }
}
