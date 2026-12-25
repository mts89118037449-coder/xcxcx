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

    /** Сила живого эффекта, %: 30/60/100/150, по умолчанию 100. */
    @Volatile var strengthPercent: Int = 100
        private set
    @Volatile var strengthGeneration = 0
        private set

    /** Человеческий статус для меню плеера: что реально происходит со звуком. */
    @Volatile var status: String = "Выключено"
        private set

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
        val saved = ctx.getSharedPreferences("app", Context.MODE_PRIVATE)
            .getString("liveUpscaleMode", Mode.OFF.name)
        mode = Mode.entries.firstOrNull { it.name == saved } ?: Mode.OFF
        strengthPercent = ctx.getSharedPreferences("app", Context.MODE_PRIVATE)
            .getInt("liveUpscaleStrength", 100)
        if (mode != Mode.OFF) { startLoading(mode) }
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
            startLoading(newMode)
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

    /** Загрузка модели отдельным потоком сразу при включении, а не при первом куске звука. */
    private fun startLoading(m: Mode) {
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
            try {
                ensureLoaded(m)
                if (mode == m) status = "Работает"
            } catch (e: Exception) {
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
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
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
class LiveUpscaleProcessor(private val ctx: Context) : BaseAudioProcessor() {

    private companion object {
        // Кольцевой буфер ~12 секунд при 44.1 кГц: задержка выхода 1.2 с,
        // кусок 0.5 с — запаса хватает, а памяти в 4 раза меньше (40 -> 10 МБ).
        const val RING = 1 shl 19
        const val RING_MASK = RING - 1
    }

    private var channels = 2
    private var sampleRate = 44100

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
    private var worker: Thread? = null
    private var hasFed = false

    // Сессии нейросетей живут в LiveUpscale (кэш между открытиями меню и плеерами).

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        channels = inputAudioFormat.channelCount
        sampleRate = inputAudioFormat.sampleRate.coerceAtLeast(8000)
        resetStream()
        return inputAudioFormat
    }

    private fun resetStream() {
        generation++
        inputPos = 0; outputPos = 0; nextProcess = 0
        if (ringReady) procW.fill(0f)
        seenMode = LiveUpscale.mode
    }

    override fun onFlush() = resetStream()
    override fun onReset() = resetStream()

    /**
     * Задержка выхода при включённом апскейле, кадров.
     * ГЛАВНЫЙ БАГ сборок до 227: выход отдавался в том же queueInput, что и вход,
     * поэтому обработанные куски писались в кольцо уже ПОСЛЕ того, как те же кадры
     * ушли в колонки оригиналом. Статус писал «работает», а играл всегда оригинал.
     * Теперь выход отстаёт от входа на 1.2 с: рабочему потоку есть куда успеть.
     */
    private fun delayFrames(): Long =
        if (LiveUpscale.mode == LiveUpscale.Mode.OFF) 0 else sampleRate * 12L / 10

    /** Отдаёт кадры из кольца до позиции [until]: обработанные, где успели, иначе оригинал. */
    private fun emit(until: Long) {
        val count = (until - outputPos).coerceAtLeast(0)
        val out = replaceOutputBuffer(maxOf(1, (count * 2 * channels).toInt()))
        val mode = LiveUpscale.mode
        val wetAllowed = mode != LiveUpscale.Mode.OFF
        var oPos = outputPos
        repeat(count.toInt()) {
            val i = (oPos and RING_MASK.toLong()).toInt()
            val w = procW[i]
            val useWet = wetAllowed && w > 0.01f
            val l = if (useWet) procL[i] / w else origL[i]
            val r = if (useWet) procR[i] / w else origR[i]
            out.putShort(kotlin.math.round(l.coerceIn(-1f, 1f) * 32768f).toInt().coerceIn(-32768, 32767).toShort())
            if (channels == 2) out.putShort(kotlin.math.round(r.coerceIn(-1f, 1f) * 32768f).toInt().coerceIn(-32768, 32767).toShort())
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
        // Трек закончился: отдаём задержанный хвост целиком, иначе потеряем 1.2 с.
        if (channels <= 2) emit(inputPos)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val frames = inputBuffer.remaining() / (2 * channels)
        if (frames == 0) return
        hasFed = true
        val mode = LiveUpscale.mode

        // Смена режима или силы на ходу: обработанное выбрасываем, начинаем с выхода.
        if (mode != seenMode || LiveUpscale.strengthGeneration != seenStrengthGen) {
            seenMode = mode
            seenStrengthGen = LiveUpscale.strengthGeneration
            generation++
            if (ringReady) procW.fill(0f)
                nextProcess = outputPos
            if (mode != LiveUpscale.Mode.OFF) ensureWorker()
        }

        // 1) Пишем оригинал в кольцо — рабочий поток берёт его оттуда.
        var pos = inputPos
        if (channels == 2) {
            repeat(frames) {
                val i = (pos and RING_MASK.toLong()).toInt()
                origL[i] = inputBuffer.short / 32768f
                origR[i] = inputBuffer.short / 32768f
                pos++
            }
        } else if (channels == 1) {
            repeat(frames) {
                val i = (pos and RING_MASK.toLong()).toInt()
                origL[i] = inputBuffer.short / 32768f
                origR[i] = origL[i]
                pos++
            }
        } else {
            // Больше двух каналов нейросети не трогают: звук как есть.
            val out = replaceOutputBuffer(frames * 2 * channels)
            out.put(inputBuffer); out.flip(); return
        }
        inputPos = pos

        // 2) Отдаём кадры с задержкой: рабочий поток успевает обработать впереди.
        emit(maxOf(outputPos, inputPos - delayFrames()))
        if (mode != LiveUpscale.Mode.OFF) ensureWorker()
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
        while (true) {
            val mode = LiveUpscale.mode
            if (mode == LiveUpscale.Mode.OFF) { Thread.sleep(3000); continue } // выкл — не будим CPU
            val sr = sampleRate
            // Hop 0.5 c, контекст 0.25 c с краёв: LavaSR успевает на ~100%,
            // а кроссфейд краёв прячет стыки соседних кусков.
            val hop = sr / 2
            val context = sr / 4
            // Отстали за выход — бросаем старые куски, догоняем воспроизведение.
            if (nextProcess < outputPos) {
                nextProcess = outputPos
            }
            if (inputPos < nextProcess + hop + context) { Thread.sleep(80); continue } // ждём звук: кусок 0,5 с, буфер 1,2 с — 80 мс сна безопасны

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
            val wet = try {
                LiveUpscale.ensureLoaded(mode)  // обычно уже загружена предзагрузкой
                runLava(winL, winR) // режим здесь всегда LavaSR: OFF отсечён выше
            } catch (e: Exception) {
                LiveUpscale.setStatus("Не загрузилась, играет оригинал")
                Thread.sleep(2000)  // повтор загрузки сам ограничит LiveUpscale (30 с)
                null
            }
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
            nextProcess = start + hop
            // Подпись человеческая: работает, и всё. Цифры Danil убрал.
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

        val melL = LavaDsp.logMel(winL); val melR = LavaDsp.logMel(winR)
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
        val genL = LavaDsp.istft(real[0], imag[0], winL.size)
        val genR = LavaDsp.istft(real[1], imag[1], winR.size)
        fun rms(x: FloatArray) = kotlin.math.sqrt(x.sumOf { (it * it).toDouble() } / x.size)
        val origRms = kotlin.math.sqrt((rms(winL) * rms(winL) + rms(winR) * rms(winR)) / 2)
        val genRms = kotlin.math.sqrt((rms(genL) * rms(genL) + rms(genR) * rms(genR)) / 2)
        val norm = if (genRms > 1e-9) (origRms / genRms).coerceIn(0.5, 2.5).toFloat() else 1f
        for (i in genL.indices) { genL[i] *= norm; genR[i] *= norm }
        val wetL = LavaDsp.addGeneratedTop(winL, genL, sampleRate, cutoffHz = cutoff, gain = gain, strengthPercent = strength)
        val wetR = LavaDsp.addGeneratedTop(winR, genR, sampleRate, cutoffHz = cutoff, gain = gain, strengthPercent = strength)
        // Ширина и гармоники баса — лёгкий DSP поверх, сила та же.
        return LavaDsp.widenAndBassHarmonics(wetL, wetR, sampleRate, strength)
    }
}
