package com.zagruzchik.app

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Восстановление звука (сборка 246, блок Danil «я за всё», но не сыро):
 * чистая математика без Android, поэтому проверяется юнит-тестами и офлайн-замерами.
 *
 * Что внутри, по пунктам одобренного блока:
 *  1) динамика — мягкий экспандер по трём полосам, только когда динамика реально
 *     задавлена (низкий crest), потолок усиления, медленные атака/релиз без накачки;
 *  2) деклиппинг — плоские срезанные пики достраиваются плавной верхушкой,
 *     остальной сигнал не трогаем вообще;
 *  3) адаптив по отпечатку трека — скрытый портрет из BeatSink/Tags (доли полос,
 *     вокал в центре, динамика) двигает силу полос, второго анализатора нет;
 *  4) кроссфид для наушников — подмесь противоположного канала с задержкой
 *     ~0.25 мс и low-pass ~700 Гц (идея Bauer/BS2B), на динамик не применяется;
 *  5) потолок верха под Bluetooth — выше частоты, которую кодек всё равно срежет
 *     (SBC/AAC ~14 кГц), ничего не усиливаем: честно, а не вид улучшения.
 *
 * Обработка лёгкая: несколько однополюсных фильтров на кадр, без FFT и аллокаций
 * в горячем цикле. Задержка выхода ~23 мс (lookahead нужен деклиппингу).
 */
class SoundRestoreDsp(private val sampleRate: Int) {

    /** Настройки одного прохода. Все силы — множители 0..1.5, 0 = выключено. */
    data class Params(
        val strength: Float = 1f,          // общая сила: Авто 1.0, Максимум 1.5, эко 0.5
        val expander: Float = 1f,          // сила экспандера динамики
        val declip: Boolean = true,        // достраивать срезанные пики
        val crossfeed: Float = 0f,         // 0 = нет (динамик), ~0.18 = наушники
        val topCeilingHz: Double = 20000.0, // выше этой частоты верх не усиливаем (Bluetooth)
        val bypassSoftCeil: Boolean = false, // true в float-тракте (пики ловит MasteringLimiter)
    )

    @Volatile var params: Params = Params()

    // --- Отпечаток трека (скрытый портрет BeatSink: mid/high/center/вокал/динамика) ---
    // null = трек ещё не слушали: нейтральные параметры, решает живой crest ниже.
    @Volatile var portrait: FloatArray? = null

    companion object {
        const val DELAY = 1024              // lookahead, кадров (~23 мс при 44.1 кГц)
        private const val CLIP_LEVEL = 0.98f // плоский пик от этого уровня = клиппинг
        private const val MAX_CLIP_RUN = 512 // длиннее — уже не пик, а стена, не трогаем
        private const val MAX_RESTORE = 1.30f // потолок достроенной верхушки
    }

    // Кольцевой буфер задержки: пишем вход, читаем на DELAY кадров позади.
    // Деклиппинг успевает переписать срезанные пики до того, как они уйдут в выход.
    private val ringL = FloatArray(DELAY * 4)
    private val ringR = FloatArray(DELAY * 4)
    private var writePos = 0L
    private var readPos = 0L

    // Состояние клип-серий по каналам: где началась серия плоских пиков и её знак.
    private val clipStart = longArrayOf(-1L, -1L)
    private val clipSign = FloatArray(2)
    private val prevSample = FloatArray(2)

    // Однополюсные фильтры полос: низ <250 Гц, верх >4 кГц, середина — остаток.
    // Верх дополнительно делится потолком Bluetooth: presence усиливаем, «воздух»
    // выше потолка кодека пропускаем как есть.
    private fun alpha(freq: Double) = (1 - exp(-2 * PI * freq / sampleRate)).toFloat()
    private val aLow = alpha(250.0)
    private val aHigh = alpha(4000.0)
    private val aCross = alpha(700.0)
    private var aCeiling = alpha(20000.0)
    private var ceilingSeen = 20000.0

    private val lowLp = FloatArray(2)
    private val highLp = FloatArray(2)
    private val ceilLp = FloatArray(2)
    private val ceilLp2 = FloatArray(2)  // каскад полюсов: граница потолка Bluetooth круче,
    private val ceilLp3 = FloatArray(2)  // иначе верх выше потолка протекает в presence
    private val ceilLp4 = FloatArray(2)  // и усиливается вопреки честному потолку

    // Огибающие полос: быстрая (атака/релиз) и медленное среднее за ~2 с.
    // Экспандер сравнивает их: громче среднего — чуть громче, тише — чуть тише.
    private val bandEnv = Array(3) { FloatArray(2) }    // [полоса][канал], RMS-оценка
    private val bandAvg = Array(3) { FloatArray(2) }
    private val bandGain = Array(3) { FloatArray(2) { 1f } }
    private val aEnvAttack = alpha(1.0 / 0.015)   // атака ~15 мс
    private val aEnvRelease = alpha(1.0 / 0.180)  // релиз ~180 мс: без накачки
    private val aAvg = alpha(1.0 / 2.0)           // среднее ~2 с
    private val aGain = alpha(1.0 / 0.060)        // усиление ползёт за ~60 мс, без щелчков

    // Живой crest: пик за ~1 с против RMS за ~2 с. Низкий crest = задавленная
    // динамика (громкий мастеринг), экспандеру есть что восстанавливать.
    private var peakEnv = 0f
    private var rmsAvg = 0f
    private var squashed = 0f   // 0 = динамика живая, 1 = задавлена; ползёт медленно
    private val aPeak = alpha(1.0 / 1.0)
    private val aSquash = alpha(1.0 / 3.0)

    // Запас громкости под достроенные пики: если деклиппинг поднял пик до 1.25,
    // общий уровень плавно опускается, чтобы верхушка не срезалась обратно
    // мягким потолком. Без клиппинга запас обычный 0.97, громкость не теряем.
    private var restoredPeak = 0f
    private var makeup = 1.0f // build 259: без клипа громкость не режем
    private val aMakeupAttack = alpha(1.0 / 0.05)
    private val aMakeupRelease = alpha(1.0 / 2.0)

    // Разброс громкости (std RMS в дБ за ~4 с): отличает живую динамику
    // (тихий куплет / громкий припев) от задавленной записи с тем же crest.
    private var rmsSmooth = 0f  // RMS сглажен на ~50 мс: статистика динамики по огибающей, не по несущей
    private var rmsDbMean = -20f
    private var rmsDbVar = 0f
    private val aDyn = alpha(1.0 / 4.0)
    private val aRmsSmooth = alpha(1.0 / 0.05)

    // Кроссфид: задержка противоположного канала ~0.25 мс + low-pass.
    private val crossDelay = max(1, (sampleRate * 0.00025).toInt())
    private val crossBufL = FloatArray(64)
    private val crossBufR = FloatArray(64)
    private var crossPos = 0
    private val crossLp = FloatArray(2)

    private var controlTick = 0  // управляющие логарифмы — раз в 16 кадров, батарея дороже точности
    private val scratchIn = FloatArray(2)
    private val scratchOut = FloatArray(2)
    private val scratchBands = FloatArray(3)

    // Счётчики для честной проверки «обработанное доходит до выхода» (тесты/замеры).
    var declippedSamples = 0L; private set
    var processedFrames = 0L; private set

    fun reset() {
        ringL.fill(0f); ringR.fill(0f)
        writePos = 0; readPos = 0
        clipStart[0] = -1; clipStart[1] = -1
        prevSample.fill(0f); lowLp.fill(0f); highLp.fill(0f); ceilLp.fill(0f)
        bandEnv.forEach { it.fill(0f) }; bandAvg.forEach { it.fill(0f) }
        bandGain.forEach { it.fill(1f) }
        peakEnv = 0f; rmsAvg = 0f; squashed = 0f
        restoredPeak = 0f; makeup = 1.0f; rmsDbMean = -20f; rmsDbVar = 0f; ceilLp2.fill(0f); ceilLp3.fill(0f); ceilLp4.fill(0f)
        crossBufL.fill(0f); crossBufR.fill(0f); crossLp.fill(0f); crossPos = 0
        declippedSamples = 0; processedFrames = 0
    }

    /**
     * Сила экспандера по полосам из отпечатка трека (пункт 3).
     * Портрет: [mid, high, center, lowVocal, highVocal, dynamics] — доли 0..1.
     * Возвращает множители [низ, середина, верх] около 1.0.
     */
    internal fun portraitBandScale(p: FloatArray?): FloatArray {
        if (p == null || p.size < 6) return floatArrayOf(1f, 1f, 1f)
        val high = p[1]; val center = p[2]; val dynamics = p[5]
        // Тёмный трек (верха мало) — верху можно чуть больше; яркий — не добавляем.
        val top = (1.25f - high * 1.2f).coerceIn(0.55f, 1.25f)
        // Вокал в центре — середину трогаем бережнее, накачка голоса слышнее всего.
        val mid = (1.1f - center * 0.7f).coerceIn(0.6f, 1.1f)
        // Уже динамичная запись — экспандер почти выкл; ровная громкость — полная сила.
        val dyn = (1.15f - dynamics * 0.9f).coerceIn(0.25f, 1.15f)
        return floatArrayOf(dyn, mid * dyn, top * dyn)
    }

    /** Записать кадр входа в кольцо и, если серия клипа закончилась, достроить пик. */
    private fun pushFrame(l: Float, r: Float) {
        val i = (writePos and (ringL.size - 1).toLong()).toInt()
        ringL[i] = l; ringR[i] = r
        if (params.declip) {
            trackClip(0, l, ringL); trackClip(1, r, ringR)
        }
        prevSample[0] = l; prevSample[1] = r
        writePos++
    }

    /**
     * Деклиппинг одного канала: серия сэмплов у потолка (>=0.98, один знак) —
     * срезанная верхушка. Когда серия кончилась, достраиваем её плавным горбом:
     * высота оценивается по наклону входа в клип (чем круче входили, тем выше
     * был настоящий пик), форма — sin^1.5, края сшиваются с соседями без щелчка.
     * Серии длиннее MAX_CLIP_RUN не трогаем: это уже не пик, а стена/искажение,
     * честно оставляем как есть.
     */
    private fun trackClip(ch: Int, x: Float, ring: FloatArray) {
        val clipped = abs(x) >= CLIP_LEVEL
        if (clipped && clipStart[ch] < 0) {
            clipStart[ch] = writePos
            clipSign[ch] = if (x >= 0) 1f else -1f
        } else if (!clipped && clipStart[ch] >= 0) {
            val start = clipStart[ch]
            val len = (writePos - start).toInt()
            clipStart[ch] = -1
            if (len in 2..MAX_CLIP_RUN && start > 0) {
                // Наклон перед клипом: по двум сэмплам до серии.
                val mask = (ring.size - 1).toLong()
                val before = ring[((start - 1) and mask).toInt()]
                val before2 = ring[((start - 2) and mask).toInt()]
                val slopeIn = abs(before - before2)
                val slopeOut = abs(x - prevSample[ch])
                // Высота горба: наклон × половина длины, с потолком. У синуса,
                // срезанного на 0.98 при амплитуде 1.2, это даёт пик ~1.15-1.25.
                val height = min(0.30f, max(slopeIn, slopeOut) * len * 0.55f)
                if (height > 0.01f) {
                    for (k in 0 until len) {
                        val t = (k + 0.5f) / len
                        val bump = sin(PI * t).pow(1.5).toFloat()
                        val idx = ((start + k) and mask).toInt()
                        val restored = clipSign[ch] * min(MAX_RESTORE, CLIP_LEVEL + height * bump)
                        // Только вверх от среза: ниже оригинала не опускаемся.
                        if (abs(restored) > abs(ring[idx])) ring[idx] = restored
                    }
                    declippedSamples += len
                }
            }
        }
    }

    /**
     * Обработать блок стерео на месте: на входе оригинал, на выходе тот же блок
     * после обработки, задержанный на DELAY кадров. Хвост после конца трека —
     * через [flushTail]. Моно вызывающий код дублирует в оба канала сам.
     */
    fun process(left: FloatArray, right: FloatArray) {
        val p = params
        if (p.topCeilingHz != ceilingSeen) { ceilingSeen = p.topCeilingHz; aCeiling = alpha(p.topCeilingHz) }
        val bandScale = portraitBandScale(portrait)
        // Потолок экспандера: Авто +3 дБ, Максимум (strength 1.5) +4.5 дБ.
        val maxGainDb = 3.0f * p.strength
        val expandK = 0.28f * p.strength * p.expander  // доля отклонения от среднего

        for (n in left.indices) {
            pushFrame(left[n], right[n])
            // Читаем кадр, который уже прошёл lookahead (в начале — тишину).
            val readIdx = readPos - DELAY
            var l = 0f; var r = 0f
            if (readIdx >= 0) {
                val i = (readIdx and (ringL.size - 1).toLong()).toInt()
                l = ringL[i]; r = ringR[i]
            }
            readPos++

            // --- Живой crest и степень задавленности ---
            val peak = max(abs(l), abs(r))
            peakEnv += (peak - peakEnv) * if (peak > peakEnv) aEnvAttack else aPeak
            val rms = sqrt((l * l + r * r) * 0.5f)
            rmsAvg += (rms - rmsAvg) * aAvg
            rmsSmooth += (rms - rmsSmooth) * aRmsSmooth
            val tick = (controlTick++ and 15) == 0
            if (tick && rmsSmooth > 0.003f) {
                val rmsDb = 20 * log10(rmsSmooth)
                val d = rmsDb - rmsDbMean
                rmsDbMean += d * aDyn * 16
                rmsDbVar += (d * d - rmsDbVar) * aDyn * 16
            }
            if (tick && rmsAvg > 0.01f) {
                val crestDb = 20 * log10(max(peakEnv, 1e-6f) / max(rmsAvg, 1e-6f))
                // Crest <6 дБ — задавлено, >12 дБ — живо. Но тихий куплет с громким
                // припевом тоже даёт низкий crest: его выдаёт большой разброс
                // громкости, и там экспандер почти выключаем.
                val dynStdDb = sqrt(max(rmsDbVar, 0f))
                val dynFactor = ((8f - dynStdDb) / 5f).coerceIn(0.15f, 1f)
                val target = ((12f - crestDb) / 6f).coerceIn(0f, 1f) * dynFactor
                squashed += (target - squashed) * aSquash * 16
            }

            // --- Полосы и экспандер ---
            val out = scratchOut
            val input = scratchIn; input[0] = l; input[1] = r
            for (ch in 0..1) {
                val x = input[ch]
                lowLp[ch] += aLow * (x - lowLp[ch])
                highLp[ch] += aHigh * (x - highLp[ch])
                ceilLp[ch] += aCeiling * (x - ceilLp[ch])
                ceilLp2[ch] += aCeiling * (ceilLp[ch] - ceilLp2[ch])
                ceilLp3[ch] += aCeiling * (ceilLp2[ch] - ceilLp3[ch])
                ceilLp4[ch] += aCeiling * (ceilLp3[ch] - ceilLp4[ch])
                val low = lowLp[ch]
                val highAll = x - highLp[ch]
                // Верх делим потолком Bluetooth: presence (4к..потолок) расширяем,
                // воздух выше потолка — как есть, кодек его всё равно срежет.
                val air = x - ceilLp4[ch]
                val presence = highAll - air
                val mid = x - low - highAll
                val bands = scratchBands; bands[0] = low; bands[1] = mid; bands[2] = presence
                var y = air
                for (b in 0..2) {
                    val env = sqrt(bands[b] * bands[b] + 1e-12f)
                    val a = if (env > bandEnv[b][ch]) aEnvAttack else aEnvRelease
                    bandEnv[b][ch] += (env - bandEnv[b][ch]) * a
                    bandAvg[b][ch] += (bandEnv[b][ch] - bandAvg[b][ch]) * aAvg
                    // Усиление: отклонение огибающей от среднего в дБ × сила.
                    // В тишине (<-45 дБ) усиление замораживаем — шум не накачиваем.
                    if (tick && bandEnv[b][ch] > 0.0056f && bandAvg[b][ch] > 1e-6f) {
                        val devDb = 20 * log10(bandEnv[b][ch] / bandAvg[b][ch])
                        val gainDb = (devDb * expandK * squashed * bandScale[b])
                            .coerceIn(-maxGainDb * 0.8f, maxGainDb)
                        val targetGain = 10.0.pow(gainDb.toDouble() / 20).toFloat()
                        bandGain[b][ch] += (targetGain - bandGain[b][ch]) * aGain * 16
                    }
                    y += bands[b] * bandGain[b][ch]
                }
                out[ch] = y
            }
            l = out[0]; r = out[1]

            // --- Кроссфид для наушников ---
            // Противоположный канал, задержанный на ~0.25 мс и обрезанный low-pass
            // 700 Гц: голова в реальной жизни так и слышит — дальнее ухо тише,
            // позже и без верха. Коэффициент умеренный, сцена не схлопывается.
            val cf = p.crossfeed * min(p.strength, 1f)
            if (cf > 0.001f) {
                val dIdx = (crossPos - crossDelay) and 63
                crossLp[0] += aCross * (crossBufR[dIdx] - crossLp[0])
                crossLp[1] += aCross * (crossBufL[dIdx] - crossLp[1])
                val nl = l + cf * crossLp[0]
                val nr = r + cf * crossLp[1]
                // Компенсация громкости: подмесь добавляет энергии, особенно в моно.
                val makeup = 1f / (1f + cf * 0.45f)
                l = nl * makeup; r = nr * makeup
            }
            crossBufL[crossPos and 63] = l
            crossBufR[crossPos and 63] = r
            crossPos++

            // Запас под достроенные пики + мягкий потолок вместо жёсткого клипа.
            val framePeak = max(abs(l), abs(r))
            restoredPeak += (framePeak - restoredPeak) *
                if (framePeak > restoredPeak) aEnvAttack else aPeak
            val makeupTarget = if (restoredPeak > 1.0f)
                (0.98f / restoredPeak).coerceIn(0.75f, 1.0f) else 1.0f
            makeup += (makeupTarget - makeup) *
                if (makeupTarget < makeup) aMakeupAttack else aMakeupRelease
            val outL = l * makeup
            val outR = r * makeup
            left[n] = if (p.bypassSoftCeil) outL else softCeil(outL)
            right[n] = if (p.bypassSoftCeil) outR else softCeil(outR)
            processedFrames++
        }
    }

    /** Хвост задержки после конца трека: DELAY кадров, чтобы не потерять конец. */
    fun flushTail(): Pair<FloatArray, FloatArray> {
        val l = FloatArray(DELAY); val r = FloatArray(DELAY)
        process(l, r)
        return l to r
    }

    private fun softCeil(x: Float): Float {
        val ax = abs(x)
        if (ax <= 0.97f) return x // build 259: knee как у DspEq/Exciter
        val over = ax - 0.97f
        val y = 0.97f + 0.03f * (over / (over + 0.03f))
        return if (x >= 0) y else -y
    }

    /** Текущая степень задавленности 0..1 — для тестов и замеров. */
    fun squashedNow(): Float = squashed

    /** Текущие усиления полос [низ, середина, верх] левого канала — для замеров. */
    fun bandGainsNow(): FloatArray = floatArrayOf(bandGain[0][0], bandGain[1][0], bandGain[2][0])
}
