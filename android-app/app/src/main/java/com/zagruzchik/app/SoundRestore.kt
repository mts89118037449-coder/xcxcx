package com.zagruzchik.app

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer

/**
 * «Восстановление звука» (сборка 246): динамика, деклиппинг, адаптив по отпечатку
 * трека, кроссфид для наушников и честный потолок верха под Bluetooth.
 * Сама математика — в SoundRestoreDsp (без Android, с тестами), здесь только
 * настройка, определение выхода и процессор в цепочке Media3.
 *
 * Режимы по правилу Danil «автоматика не отнимает выбор»:
 *  Авто — консервативно, чиним только то, что реально задавлено/срезано;
 *  Максимум — та же логика сильнее; Выкл — бит-в-бит оригинал.
 * Эко-режим при низком заряде урезает силу вдвое, кроссфид остаётся.
 */
object SoundRestore {
    enum class Mode(val label: String) { AUTO("Авто"), MAX("Максимум"), OFF("Выкл") }

    @Volatile var mode: Mode = Mode.AUTO
        private set

    fun init(ctx: Context) {
        val saved = ctx.getSharedPreferences("app", Context.MODE_PRIVATE)
            .getString("soundRestoreMode", Mode.AUTO.name)
        mode = Mode.entries.firstOrNull { it.name == saved } ?: Mode.AUTO
    }

    fun setMode(ctx: Context, newMode: Mode) {
        mode = newMode
        ctx.getSharedPreferences("app", Context.MODE_PRIVATE)
            .edit().putString("soundRestoreMode", newMode.name).apply()
    }

    /** Куда сейчас играет звук — от этого зависят кроссфид и потолок верха. */
    enum class Output { SPEAKER, WIRED_HEADPHONES, BLUETOOTH }

    // Имена, по которым Bluetooth-устройство почти наверняка колонка, а не наушники:
    // кроссфид колонке не нужен, ей и так оба канала слышно обоими ушами.
    private val SPEAKER_WORDS = listOf(
        "speaker", "колонк", "soundbar", "саундбар", "flip", "charge", "pulse",
        "boombox", "homepod", "echo", "nest", "станция", "boom",
    )

    internal fun looksLikeSpeaker(name: String): Boolean {
        val low = name.lowercase()
        return SPEAKER_WORDS.any { it in low }
    }

    fun currentOutput(ctx: Context): Pair<Output, String> {
        val am = ctx.getSystemService(AudioManager::class.java)
            ?: return Output.SPEAKER to "Динамик"
        val outs = runCatching { am.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }
            .getOrDefault(emptyArray())
        val bt = outs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER
        }
        if (bt != null) {
            val name = bt.productName?.toString()?.trim().orEmpty()
            // BLE-колонка — точно колонка; A2DP с «колоночным» именем — тоже.
            val speaker = bt.type == AudioDeviceInfo.TYPE_BLE_SPEAKER || looksLikeSpeaker(name)
            return Output.BLUETOOTH to (if (speaker) "speaker:$name" else name)
        }
        val wired = outs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                it.type == AudioDeviceInfo.TYPE_USB_HEADSET
        }
        if (wired != null) return Output.WIRED_HEADPHONES to "Проводные наушники"
        return Output.SPEAKER to "Динамик"
    }

    /**
     * Параметры DSP под текущий выход и режим.
     * Bluetooth: кодек приложению без разрешения BLUETOOTH_CONNECT Android не
     * отдаёт, а просить разрешение ради этого Danil не просил. Честно считаем
     * худший обычный случай SBC/AAC: верх выше ~14 кГц кодек срежет, поэтому
     * там ничего не усиливаем. Проводные наушники и динамик потолка не имеют.
     */
    internal fun paramsFor(mode: Mode, output: Output, btSpeaker: Boolean, eco: Boolean): SoundRestoreDsp.Params =
        paramsFor(mode, output, btSpeaker, eco, bypassSoftCeil = false, hiResBt = false)

    internal fun paramsFor(
        mode: Mode,
        output: Output,
        btSpeaker: Boolean,
        eco: Boolean,
        bypassSoftCeil: Boolean,
        hiResBt: Boolean = false,
        lavaActive: Boolean = false,
        sourceKbps: Int = 0,
        isLossless: Boolean = false,
    ): SoundRestoreDsp.Params {
        val baseStrength = (if (mode == Mode.MAX) 1.5f else 0.85f) * (if (eco) 0.5f else 1f)
        // Адаптивная сила под реальное качество источника: lossless почти не трогаем, 320 kbps смягчаем.
        val qualityFactor = when {
            isLossless -> 0.35f
            sourceKbps >= 320 -> 0.75f
            sourceKbps in 1..192 -> 1.0f
            else -> 1.0f
        }
        val lavaFactor = if (lavaActive && mode == Mode.AUTO) 0.55f else 1f
        val strength = baseStrength * qualityFactor * lavaFactor
        val headphones = output == Output.WIRED_HEADPHONES ||
            (output == Output.BLUETOOTH && !btSpeaker)
        return SoundRestoreDsp.Params(
            strength = strength,
            expander = 1f,
            declip = true,
            crossfeed = if (headphones && mode == Mode.MAX) 0.18f else 0f,
            // Современные BT-кодеки (AAC/aptX/LDAC/LHDC) передают воздух до 17.5–20 кГц.
            topCeilingHz = if (output == Output.BLUETOOTH && !hiResBt) 17500.0 else 20000.0,
            bypassSoftCeil = bypassSoftCeil,
        )
    }

    fun isHiResBluetooth(ctx: Context): Boolean = runCatching {
        val am = ctx.getSystemService(AudioManager::class.java) ?: return@runCatching false
        am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
            (it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET) &&
                it.sampleRates.any { sr -> sr > 48000 }
        }
    }.getOrDefault(false)
}

/**
 * Процессор в цепочке: после LavaSR, перед эквалайзером и эксайтером.
 * Работает и без LavaSR. Выкл (или «Звук без обработки») — бит-в-бит, без задержки.
 * Включён — задержка ~23 мс, хвост трека отдаётся в onQueueEndOfStream.
 * Выход, эко-режим и отпечаток трека перечитываются раз в ~2 секунды звука:
 * дёшево и без отдельных слушателей.
 */
@UnstableApi
class SoundRestoreProcessor(private val ctx: Context) : BaseAudioProcessor() {
    private var channels = 2
    private var sampleRate = 44100
    private var isFloat = false
    private var dsp: SoundRestoreDsp? = null
    private var framesSincePoll = Long.MAX_VALUE / 2  // первый блок — сразу опрос
    private var active = false

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT && inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        isFloat = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        channels = inputAudioFormat.channelCount
        sampleRate = inputAudioFormat.sampleRate.coerceAtLeast(8000)
        dsp = SoundRestoreDsp(sampleRate)
        framesSincePoll = Long.MAX_VALUE / 2
        return inputAudioFormat
    }

    override fun onFlush() { dsp?.reset(); framesSincePoll = Long.MAX_VALUE / 2 }
    override fun onReset() { dsp?.reset() }

    /** Перечитать режим/выход/эко/отпечаток. Зовётся редко, не на каждый блок. */
    private fun poll() {
        framesSincePoll = 0
        val engine = dsp ?: return
        active = SoundRestore.mode != SoundRestore.Mode.OFF && !AudioFx.bypass(ctx)
        if (!active) return
        val (output, name) = SoundRestore.currentOutput(ctx)
        val eco = runCatching { BatteryEcoMode.isEcoActive(ctx) }.getOrDefault(false)
        val hiResBt = output == SoundRestore.Output.BLUETOOTH && SoundRestore.isHiResBluetooth(ctx)
        engine.params = SoundRestore.paramsFor(
            SoundRestore.mode, output, name.startsWith("speaker:"), eco,
            bypassSoftCeil = isFloat, hiResBt = hiResBt,
            lavaActive = LiveUpscale.isActivelyUpscaling,
            sourceKbps = SoundDesk.measuredKbps ?: 0,
            isLossless = LiveUpscale.isCurrentSourceLossless,
        )
        // Отпечаток текущего трека из скрытых тегов (BeatSink -> Tags), если уже слушали.
        engine.portrait = Playback.nowPlayingKey?.let { key ->
            runCatching { Tags.hiddenPortrait(key) }.getOrNull()
        }
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val bytesPerSample = if (isFloat) 4 else 2
        val frames = inputBuffer.remaining() / (bytesPerSample * channels)
        if (frames == 0) return
        if (channels > 2) {  // многоканал не трогаем
            val out = replaceOutputBuffer(inputBuffer.remaining())
            if (out !== inputBuffer) out.put(inputBuffer)
            out.flip(); return
        }
        framesSincePoll += frames
        if (framesSincePoll > sampleRate * 2L) poll()
        val engine = dsp
        if (!active || engine == null) {
            val out = replaceOutputBuffer(inputBuffer.remaining())
            if (out !== inputBuffer) out.put(inputBuffer)
            out.flip(); return
        }
        val left = FloatArray(frames); val right = FloatArray(frames)
        if (channels == 2) {
            if (isFloat) {
                for (i in 0 until frames) {
                    left[i] = inputBuffer.float
                    right[i] = inputBuffer.float
                }
            } else {
                for (i in 0 until frames) {
                    left[i] = inputBuffer.short / 32768f
                    right[i] = inputBuffer.short / 32768f
                }
            }
        } else {
            if (isFloat) {
                for (i in 0 until frames) {
                    left[i] = inputBuffer.float
                    right[i] = left[i]
                }
            } else {
                for (i in 0 until frames) {
                    left[i] = inputBuffer.short / 32768f
                    right[i] = left[i]
                }
            }
        }
        engine.process(left, right)
        val out = replaceOutputBuffer(frames * bytesPerSample * channels)
        for (i in 0 until frames) {
            if (isFloat) {
                out.putFloat(if (left[i].isFinite()) left[i].coerceIn(-4f, 4f) else 0f)
                if (channels == 2) out.putFloat(if (right[i].isFinite()) right[i].coerceIn(-4f, 4f) else 0f)
            } else {
                out.putShort((left[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort())
                if (channels == 2) out.putShort((right[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort())
            }
        }
        out.flip()
    }

    override fun onQueueEndOfStream() {
        val engine = dsp ?: return
        if (!active || channels > 2) return
        // Отдаём задержанный хвост, иначе конец трека потеряет ~23 мс.
        val (left, right) = engine.flushTail()
        val bytesPerSample = if (isFloat) 4 else 2
        val out = replaceOutputBuffer(left.size * bytesPerSample * channels)
        for (i in left.indices) {
            if (isFloat) {
                out.putFloat(if (left[i].isFinite()) left[i].coerceIn(-4f, 4f) else 0f)
                if (channels == 2) out.putFloat(if (right[i].isFinite()) right[i].coerceIn(-4f, 4f) else 0f)
            } else {
                out.putShort((left[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort())
                if (channels == 2) out.putShort((right[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort())
            }
        }
        out.flip()
    }
}
