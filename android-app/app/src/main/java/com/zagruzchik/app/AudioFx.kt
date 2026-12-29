package com.zagruzchik.app

import android.content.Context
import android.content.SharedPreferences
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.Virtualizer
import android.util.Log
import kotlin.math.ln

/**
 * Эквалайзер, усиление баса и объём (3D) — встроенные эффекты Android, подключённые к проигрывателю.
 * Кривая хранится в децибелах на 5 опорных частотах и раскладывается на полосы конкретного телефона
 * (их бывает 5, 6 или 10 — с разными частотами), поэтому пресеты звучат одинаково на любом устройстве.
 */
object AudioFx {
    /** Опорные частоты кривой, Гц (5-полосный режим по умолчанию). */
    val FREQS = floatArrayOf(60f, 230f, 910f, 3600f, 14000f)
    val LABELS = listOf("60 Гц", "230 Гц", "910 Гц", "3,6 кГц", "14 кГц")
    /** Октавные частоты расширенного 10-полосного режима, Гц. */
    val FREQS_10 = floatArrayOf(31f, 62f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f)
    val LABELS_10 = listOf("31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k")
    const val MAX_DB = 12f

    /** Интерполирует кривую эквалайзера между наборами частот (например, 5 ↔ 10 полос) по шкале ln(Hz). */
    internal fun resampleGains(srcGains: FloatArray, srcFreqs: FloatArray, dstFreqs: FloatArray): FloatArray {
        if (srcGains.isEmpty() || srcFreqs.isEmpty() || dstFreqs.isEmpty()) return FloatArray(dstFreqs.size)
        val n = minOf(srcGains.size, srcFreqs.size)
        return FloatArray(dstFreqs.size) { j ->
            val x = ln(dstFreqs[j].coerceAtLeast(1f))
            val firstX = ln(srcFreqs[0].coerceAtLeast(1f))
            val lastX = ln(srcFreqs[n - 1].coerceAtLeast(1f))
            val db = when {
                x <= firstX -> srcGains[0]
                x >= lastX -> srcGains[n - 1]
                else -> {
                    var res = srcGains[n - 1]
                    for (i in 1 until n) {
                        val rx = ln(srcFreqs[i].coerceAtLeast(1f))
                        if (x <= rx) {
                            val lx = ln(srcFreqs[i - 1].coerceAtLeast(1f))
                            val t = if (rx > lx) (x - lx) / (rx - lx) else 0f
                            res = srcGains[i - 1] + (srcGains[i] - srcGains[i - 1]) * t
                            break
                        }
                    }
                    res
                }
            }
            db.coerceIn(-MAX_DB, MAX_DB)
        }
    }

    class Preset(val name: String, val gains: FloatArray, val bass: Int, val virt: Int)

    val PRESETS = listOf(
        Preset("Обычный", floatArrayOf(0f, 0f, 0f, 0f, 0f), 0, 0),
        Preset("Hi-Fi Студия", floatArrayOf(2.5f, -0.5f, 0.5f, 1.5f, 2.5f), 150, 180),
        Preset("Глубокий бас", floatArrayOf(5.5f, 2.0f, -0.5f, 1.0f, 2.5f), 550, 120),
        Preset("Чистый воздух", floatArrayOf(1.5f, -1.0f, 1.0f, 2.0f, 4.0f), 100, 320),
        Preset("Бас", floatArrayOf(6f, 4f, 0f, 0f, 1f), 500, 0),
        Preset("Рэп", floatArrayOf(5f, 3f, -1f, 1f, 3f), 400, 150),
        Preset("Рок", floatArrayOf(4f, 2f, -2f, 2f, 4f), 200, 200),
        Preset("Поп", floatArrayOf(-1f, 2f, 4f, 2f, -1f), 100, 100),
        Preset("Электро", floatArrayOf(5f, 2f, 0f, 2f, 5f), 450, 300),
        Preset("Вокал", floatArrayOf(-2f, 0f, 4f, 3f, 1f), 0, 0),
        Preset("Акустика", floatArrayOf(3f, 1f, 1f, 2f, 3f), 100, 150),
        Preset("Классика", floatArrayOf(3f, 2f, -1f, 1f, 4f), 0, 250),
        Preset("Наушники", floatArrayOf(2f, 1f, 0f, 1f, 2f), 200, 500),
        Preset("Bass Punch", floatArrayOf(8f, 5f, -1f, 1f, 3f), 750, 150),
        Preset("Ночной режим", floatArrayOf(-3f, 2f, 3f, 1f, -3f), 0, 100),
        Preset("Концертный зал", floatArrayOf(4f, 2f, -1f, 3f, 5f), 300, 800),
        Preset("Машина", floatArrayOf(5f, 3f, 1f, 3f, 2f), 450, 200),
    )
    const val CUSTOM = "Свой"

    private const val TAG = "AudioFx"
    private var eq: Equalizer? = null
    private var bass: BassBoost? = null
    private var virt: Virtualizer? = null
    private var dyn: android.media.audiofx.AudioEffect? = null
    private var session = 0
    @Volatile private var controlSessionId = 0
    private var app: Context? = null
    private var deviceCallbackRegistered = false

    internal fun shouldOpenControlSession(
        audioSessionId: Int,
        bypass: Boolean,
        systemEffectsEnabled: Boolean = false,
    ): Boolean = audioSessionId > 0 && !bypass && systemEffectsEnabled

    fun isControlSessionOpen(): Boolean = controlSessionId > 0

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("app", Context.MODE_PRIVATE)

    /** Текущее устройство вывода звука (имя Bluetooth-гарнитуры/колонки или «Динамик» / «Наушники»). */
    fun currentOutputDevice(ctx: Context): String {
        val am = ctx.getSystemService(android.media.AudioManager::class.java) ?: return "Динамик"
        val outs = am.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS)
        val bt = outs.firstOrNull {
            it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                it.type == android.media.AudioDeviceInfo.TYPE_BLE_HEADSET ||
                it.type == android.media.AudioDeviceInfo.TYPE_BLE_SPEAKER
        }
        if (bt != null) return bt.productName?.toString()?.trim()?.ifEmpty { "Bluetooth" } ?: "Bluetooth"
        val wired = outs.firstOrNull {
            it.type == android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                it.type == android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                it.type == android.media.AudioDeviceInfo.TYPE_USB_HEADSET
        }
        if (wired != null) return "Проводные"
        return "Динамик"
    }

    private fun saveDeviceProfile(ctx: Context, presetName: String) {
        val dev = currentOutputDevice(ctx)
        prefs(ctx).edit().putString("fx_dev_$dev", presetName).apply()
    }

    private fun saveManual(ctx: Context) {
        val device = currentOutputDevice(ctx)
        val p = prefs(ctx)
        p.edit().putString("fx_dev_$device",preset(ctx))
            .putBoolean("fx_10_$device", bandMode10(ctx))
            .putString("curve_$device",gains(ctx).joinToString(","))
            .putString("curve10_$device",gains10(ctx).joinToString(","))
            .putInt("bass_$device",bass(ctx)).putInt("virt_$device",virt(ctx)).apply()
    }

    private fun restoreDeviceProfile(ctx: Context) {
        val dev = currentOutputDevice(ctx)
        val pref = prefs(ctx)
        val saved = pref.getString("fx_dev_$dev", null) ?: return
        val saved10 = pref.getBoolean("fx_10_$dev", false)
        if (saved == CUSTOM) {
            val curve = pref.getString("curve_$dev", null) ?: return
            val edit = pref.edit()
                .putString("fx_gains", curve)
                .putBoolean("fx_mode10", saved10)
                .putString("fx_preset", CUSTOM)
                .putInt("fx_bass", pref.getInt("bass_$dev", 0))
                .putInt("fx_virt", pref.getInt("virt_$dev", 0))
            pref.getString("curve10_$dev", null)?.let { edit.putString("fx_gains10", it) }
            edit.apply()
            return
        }
        val p = PRESETS.firstOrNull { it.name == saved } ?: return
        if (preset(ctx) != p.name || bandMode10(ctx) != saved10) {
            val g10 = resampleGains(p.gains, FREQS, FREQS_10)
            pref.edit().putString("fx_gains", p.gains.joinToString(","))
                .putString("fx_gains10", g10.joinToString(","))
                .putBoolean("fx_mode10", saved10)
                .putInt("fx_bass", p.bass)
                .putInt("fx_virt", p.virt).putString("fx_preset", p.name).putBoolean("fx_on", true).apply()
            AppLog.add("ЭКВАЛАЙЗЕР: автопрофиль «${p.name}» для $dev")
        }
    }

    // ---------------- Настройки ----------------

    fun bypass(ctx: Context) = prefs(ctx).getBoolean("fx_bypass", false)
    fun setBypass(ctx: Context, bypass: Boolean) = prefs(ctx).edit().putBoolean("fx_bypass", bypass).apply()
    fun enabled(ctx: Context) = prefs(ctx).getBoolean("fx_on", false)
    fun preset(ctx: Context) = prefs(ctx).getString("fx_preset", "Обычный")!!
    fun gains(ctx: Context): FloatArray =
        prefs(ctx).getString("fx_gains", null)?.split(',')?.mapNotNull { it.toFloatOrNull() }?.takeIf { it.size == 5 }?.toFloatArray()
            ?: (PRESETS.firstOrNull { it.name == preset(ctx) } ?: PRESETS.first { it.name == "Обычный" }).gains.copyOf()
    fun bandMode10(ctx: Context): Boolean = prefs(ctx).getBoolean("fx_mode10", false)
    fun setBandMode10(ctx: Context, enable10: Boolean) {
        if (bandMode10(ctx) == enable10) return
        val p = prefs(ctx)
        val edit = p.edit().putBoolean("fx_mode10", enable10)
        if (enable10) {
            edit.putString("fx_gains10", resampleGains(gains(ctx), FREQS, FREQS_10).joinToString(","))
        } else {
            edit.putString("fx_gains", resampleGains(gains10(ctx), FREQS_10, FREQS).joinToString(","))
        }
        edit.apply()
        saveManual(ctx)
    }
    fun gains10(ctx: Context): FloatArray =
        prefs(ctx).getString("fx_gains10", null)?.split(',')?.mapNotNull { it.toFloatOrNull() }?.takeIf { it.size == 10 }?.toFloatArray()
            ?: resampleGains(gains(ctx), FREQS, FREQS_10)
    fun protectPeaks(ctx: Context) = prefs(ctx).getBoolean("fx_protect_peaks", true)
    fun setProtectPeaks(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean("fx_protect_peaks", on).apply()

    internal fun headroom(gains: FloatArray, bass: Int): Float =
        0.6f * (gains.maxOrNull() ?: 0f).coerceAtLeast(0f) + 1.5f * bass.coerceIn(0, 1000) / 1000f // build 258: полный запас делал плеер заметно тише записи экрана

    fun bass(ctx: Context) = prefs(ctx).getInt("fx_bass", 0)
    fun virt(ctx: Context) = prefs(ctx).getInt("fx_virt", 0)

    // ---- Отдельно от эквалайзера: громкость, верхи, тишина на стыках ----
    /** Выравнивание громкости: тихие песни подтягиваются, громкие прижимаются — не надо крутить громкость между песнями. */
    const val MAX_QUIET_BOOST_DB = 3
    fun quietBoost(ctx: Context) = prefs(ctx).getInt("fx_quiet_boost", 0).coerceIn(0, MAX_QUIET_BOOST_DB)
    fun setQuietBoost(ctx: Context, db: Int) =
        prefs(ctx).edit().putInt("fx_quiet_boost", db.coerceIn(0, MAX_QUIET_BOOST_DB)).apply()
    @Synchronized fun quietBoostAvailable() = true

    fun leveling(ctx: Context) = prefs(ctx).getBoolean("fx_level", false)
    fun setLeveling(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean("fx_level", on).apply()
    /** Восстановление верхов: 0 — выкл, 1 — легко, 2 — сильнее. */
    fun exciter(ctx: Context) = prefs(ctx).getInt("fx_exciter", 0) // build 258: по умолчанию выкл, гармоники+лимитер портили чистый звук
    fun setExciter(ctx: Context, v: Int) = prefs(ctx).edit().putInt("fx_exciter", v.coerceIn(0, 2)).apply()
    /** Вырезать тишину — переходы без пауз. По умолчанию выключено: проигрыватель режет тишину и внутри песни тоже. */
    fun skipSilence(ctx: Context) = prefs(ctx).getBoolean("fx_skip_silence", false)
    fun setSkipSilence(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean("fx_skip_silence", on).apply()
    /** Проигрыватель подписывается сюда, чтобы применять «тишину» сразу. */
    @Volatile var onSkipSilence: ((Boolean) -> Unit)? = null

    fun setEnabled(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean("fx_on", on).apply()
    fun setGains(ctx: Context, g: FloatArray, presetName: String = CUSTOM) {
        val g10 = resampleGains(g, FREQS, FREQS_10)
        prefs(ctx).edit().putString("fx_gains", g.joinToString(","))
            .putString("fx_gains10", g10.joinToString(","))
            .putString("fx_preset", presetName).apply()
        saveManual(ctx)
    }
    fun setGains10(ctx: Context, g: FloatArray, presetName: String = CUSTOM) {
        val clamped = FloatArray(10) { i -> g.getOrElse(i) { 0f }.coerceIn(-MAX_DB, MAX_DB) }
        val g5 = resampleGains(clamped, FREQS_10, FREQS)
        prefs(ctx).edit().putString("fx_gains10", clamped.joinToString(","))
            .putString("fx_gains", g5.joinToString(","))
            .putString("fx_preset", presetName).apply()
        saveManual(ctx)
    }
    fun setBass(ctx: Context, v: Int) {
        prefs(ctx).edit().putInt("fx_bass",v.coerceIn(0,1000)).putString("fx_preset",CUSTOM).apply()
        saveManual(ctx)
    }
    fun setVirt(ctx: Context, v: Int) {
        prefs(ctx).edit().putInt("fx_virt",v.coerceIn(0,1000)).putString("fx_preset",CUSTOM).apply()
        saveManual(ctx)
    }

    fun applyPreset(ctx: Context, p: Preset) {
        val g10 = resampleGains(p.gains, FREQS, FREQS_10)
        prefs(ctx).edit().putString("fx_gains", p.gains.joinToString(","))
            .putString("fx_gains10", g10.joinToString(","))
            .putInt("fx_bass", p.bass).putInt("fx_virt", p.virt)
            .putString("fx_preset", p.name).putBoolean("fx_on", true).apply()
        saveDeviceProfile(ctx, p.name)
    }

    /** Есть ли на телефоне эффекты вообще (на некоторых прошивках их вырезают). */
    var available = true; private set

    // ---------------- Подключение к проигрывателю ----------------

    // Настройки поменяли (экран эквалайзера) — сразу слышно, без перезапуска.
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key != null && key.startsWith("fx_")) app?.let { apply(it) }
    }

    @Synchronized fun attach(ctx: Context, audioSession: Int) {
        if (audioSession == 0 || audioSession == session) return
        release()
        session = audioSession
        if (app == null) {
            app = ctx.applicationContext
            prefs(ctx).registerOnSharedPreferenceChangeListener(listener)
        }
        if (!deviceCallbackRegistered) {
            deviceCallbackRegistered = true
            runCatching {
                val am = ctx.getSystemService(android.media.AudioManager::class.java)
                am?.registerAudioDeviceCallback(object : android.media.AudioDeviceCallback() {
                    override fun onAudioDevicesAdded(added: Array<out android.media.AudioDeviceInfo>?) {
                        app?.let {
                            val dev = currentOutputDevice(it)
                            if (BtScenarios.forDevice(it, dev) != null) BtScenarios.onOutputDeviceConnected(it, dev)
                            else restoreDeviceProfile(it)
                            apply(it)
                        }
                    }
                    override fun onAudioDevicesRemoved(removed: Array<out android.media.AudioDeviceInfo>?) {
                        app?.let { restoreDeviceProfile(it); apply(it) }
                    }
                }, null)
            }
        }
        // Программный PCM DSP-эквалайзер (DspEqProcessor) работает на всех устройствах без сбоев OEM AudioEffect.
        available = true
        eq = null
        bass = null
        virt = null
        // DynamicsProcessing создаём лениво только при включённом системном выравнивании,
        // иначе AudioFlinger сбрасывает поток с прямого 32-bit float пути.
        dyn = null
        apply(ctx)
    }

    @androidx.annotation.RequiresApi(28)
    private fun createDynamics(audioSession: Int): android.media.audiofx.AudioEffect {
        val cfg = android.media.audiofx.DynamicsProcessing.Config.Builder(
            android.media.audiofx.DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2, false, 0, true, 1, false, 0, true).build()
        return android.media.audiofx.DynamicsProcessing(0, audioSession, cfg).apply {
            setLimiterAllChannelsTo(android.media.audiofx.DynamicsProcessing.Limiter(true, true, 0, 1f, 80f, 12f, -1.5f, 0f))
        }
    }

    @Synchronized fun ensureControlSession(ctx: Context) {
        syncControlSession(ctx, session, bypass(ctx), Settings.systemAudioEffects(ctx))
    }

    private fun syncControlSession(ctx: Context, audioSessionId: Int, bypass: Boolean, systemEffectsEnabled: Boolean) {
        val appCtx = ctx.applicationContext
        if (shouldOpenControlSession(audioSessionId, bypass, systemEffectsEnabled)) {
            if (controlSessionId != 0 && controlSessionId != audioSessionId) {
                val oldId = controlSessionId
                controlSessionId = 0
                runCatching {
                    appCtx.sendBroadcast(
                        android.content.Intent(android.media.audiofx.AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION).apply {
                            putExtra(android.media.audiofx.AudioEffect.EXTRA_AUDIO_SESSION, oldId)
                            putExtra(android.media.audiofx.AudioEffect.EXTRA_PACKAGE_NAME, appCtx.packageName)
                        }
                    )
                }
            }
            if (controlSessionId != audioSessionId) {
                controlSessionId = audioSessionId
                runCatching {
                    appCtx.sendBroadcast(
                        android.content.Intent(android.media.audiofx.AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION).apply {
                            putExtra(android.media.audiofx.AudioEffect.EXTRA_AUDIO_SESSION, audioSessionId)
                            putExtra(android.media.audiofx.AudioEffect.EXTRA_PACKAGE_NAME, appCtx.packageName)
                            putExtra(
                                android.media.audiofx.AudioEffect.EXTRA_CONTENT_TYPE,
                                android.media.audiofx.AudioEffect.CONTENT_TYPE_MUSIC,
                            )
                        }
                    )
                }
            }
        } else if (controlSessionId != 0) {
            val oldId = controlSessionId
            controlSessionId = 0
            runCatching {
                appCtx.sendBroadcast(
                    android.content.Intent(android.media.audiofx.AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION).apply {
                        putExtra(android.media.audiofx.AudioEffect.EXTRA_AUDIO_SESSION, oldId)
                        putExtra(android.media.audiofx.AudioEffect.EXTRA_PACKAGE_NAME, appCtx.packageName)
                    }
                )
            }
        }
    }

    @Synchronized fun release() {
        app?.let { syncControlSession(it, 0, true, false) }
        runCatching { eq?.release() }; runCatching { bass?.release() }; runCatching { virt?.release() }; runCatching { dyn?.release() }
        eq = null; bass = null; virt = null; dyn = null; session = 0
    }

    /** Кривая в дБ на частоте [hz]: плавно между опорными точками (по логарифму частоты). */
    fun gainAt(g: FloatArray, hz: Float): Float {
        val x = ln(hz.coerceIn(FREQS.first(), FREQS.last()))
        for (i in 0 until FREQS.size - 1) {
            val a = ln(FREQS[i]); val b = ln(FREQS[i + 1])
            if (x <= b) { val t = (x - a) / (b - a); return g[i] + (g[i + 1] - g[i]) * t }
        }
        return g.last()
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    @Synchronized fun apply(ctx: Context) {
        val bypass = bypass(ctx)
        val on = !bypass && enabled(ctx)
        val gNow = if (bandMode10(ctx)) gains10(ctx) else gains(ctx)
        val bassNow = bass(ctx)
        val virtNow = virt(ctx)
        val protectNow = protectPeaks(ctx)
        val replay = ReplayGain.selected(ctx)?.takeIf { !bypass && prefs(ctx).getBoolean("fx_replay_gain",false) }
        val levelNow = !bypass && replay == null && leveling(ctx)
        val boostNow = if (bypass) 0 else quietBoost(ctx)
        DspEqProcessor.configure(
            enabled = on,
            gainsDb = gNow,
            bands = Parametric.bands(ctx),
            bass = bassNow,
            virt = virtNow,
            protectPeaks = protectNow,
            leveling = levelNow,
            quietBoostDb = if (replay == null) boostNow else 0,
            replayDb = replay ?: 0f,
            preamp = Parametric.preampDb(ctx),
        )
        eq?.let { e ->
            runCatching {
                e.enabled = on
                val g = gains(ctx)
                val reserve = if (protectPeaks(ctx)) headroom(g, bass(ctx)) else 0f
                val (min, max) = e.bandLevelRange.let { it[0].toInt() to it[1].toInt() }
                for (i in 0 until e.numberOfBands) {
                    val hz = e.getCenterFreq(i.toShort()) / 1000f
                    val mb = ((gainAt(g, hz) - reserve) * 100).toInt().coerceIn(min, max)
                    e.setBandLevel(i.toShort(), mb.toShort())
                }
            }.onFailure { Log.w(TAG, "eq apply", it) }
        }
        bass?.let { b -> runCatching { b.enabled = on && bass(ctx) > 0; if (b.strengthSupported) b.setStrength(bass(ctx).toShort()) } }
        virt?.let { v -> runCatching { v.enabled = on && virt(ctx) > 0; if (v.strengthSupported) v.setStrength(virt(ctx).toShort()) } }
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            if (levelNow && session != 0) {
                if (dyn == null) {
                    dyn = runCatching { createDynamics(session) }
                        .onFailure { Log.w(TAG, "no dynamics", it) }.getOrNull()
                }
                (dyn as? android.media.audiofx.DynamicsProcessing)?.let { dynamics ->
                    runCatching {
                        dynamics.setMbcBandAllChannelsTo(0, android.media.audiofx.DynamicsProcessing.MbcBand(
                            true, 20_000f, 40f, 350f, 2.5f, -19f, 6f, -70f, 1f, 0f, 3f,
                        ))
                        dynamics.setInputGainAllChannelsTo(0f) // build 259: QuietBoost только в DspEq, был двойной (+6 дБ)
                        dynamics.enabled = true
                    }.onFailure { Log.w(TAG, "dynamics apply", it) }
                }
            } else if (dyn != null) {
                // Выключено — освобождаем эффект, чтобы AudioFlinger держал прямой float-тракт.
                runCatching { dyn?.release() }
                dyn = null
            }
        }
        runCatching { Exciter.level = if (bypass) 0 else exciter(ctx) }
        onSkipSilence?.invoke(!bypass && skipSilence(ctx))
        // По умолчанию контрольную сессию не открываем, чтобы MiSound/Dolby на HyperOS не менял громкость в фоне.
        syncControlSession(ctx, session, bypass, Settings.systemAudioEffects(ctx))
    }
}
