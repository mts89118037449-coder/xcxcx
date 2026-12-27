package com.zagruzchik.app

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * DSP вокруг нейросети LavaSR: STFT, mel-спектр, ISTFT и подмешивание верха.
 * Сама сеть видит только mel до 8 кГц и генерирует спектр; всё остальное — здесь,
 * обычная математика без Android, поэтому проверяется юнит-тестами.
 * Параметры из официального конфига LavaSR: n_fft=2048, hop=512, mel=80, fmax=8000.
 * LavaSR: https://github.com/ysharma3501/LavaSR , лицензия Apache-2.0.
 */
object LavaDsp {
    const val N_FFT = 2048
    const val HOP = 512
    const val MELS = 80
    private const val BINS = N_FFT / 2 + 1

    // Периодическое окно Ханна, как в обучении модели.
    private val window = FloatArray(N_FFT) { (0.5 - 0.5 * cos(2 * PI * it / N_FFT)).toFloat() }

    // Mel-матрица 80x1025 считается один раз при первом включении.
    private val melFilter: Array<FloatArray> by lazy { buildMelFilter() }

    /** Итеративное FFT radix-2 на месте. Размер массивов — степень двойки. */
    fun fft(re: FloatArray, im: FloatArray, inverse: Boolean) {
        val n = re.size
        require(n > 0 && (n and (n - 1)) == 0) { "FFT: размер не степень двойки" }
        // Перестановка бит-реверсом.
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j or bit
            if (i < j) {
                var t = re[i]; re[i] = re[j]; re[j] = t
                t = im[i]; im[i] = im[j]; im[j] = t
            }
        }
        var len = 2
        while (len <= n) {
            val ang = 2 * PI / len * if (inverse) 1 else -1
            val wr = cos(ang).toFloat(); val wi = sin(ang).toFloat()
            var i = 0
            while (i < n) {
                var cwr = 1f; var cwi = 0f
                for (k in 0 until len / 2) {
                    val ur = re[i + k]; val ui = im[i + k]
                    val vr = re[i + k + len / 2] * cwr - im[i + k + len / 2] * cwi
                    val vi = re[i + k + len / 2] * cwi + im[i + k + len / 2] * cwr
                    re[i + k] = ur + vr; im[i + k] = ui + vi
                    re[i + k + len / 2] = ur - vr; im[i + k + len / 2] = ui - vi
                    val nwr = cwr * wr - cwi * wi; cwi = cwr * wi + cwi * wr; cwr = nwr
                }
                i += len
            }
            len = len shl 1
        }
        if (inverse) for (i in 0 until n) { re[i] /= n; im[i] /= n }
    }

    private fun hzToMel(f: Double): Double =
        if (f < 1000) f / (200.0 / 3) else 15 + ln(f / 1000) / (ln(6.4) / 27)

    private fun melToHz(m: Double): Double =
        if (m < 15) m * (200.0 / 3) else 1000 * exp((ln(6.4) / 27) * (m - 15))

    /** Slaney mel-фильтры, как в экстракторе Vocos/LavaSR. Sample rate экстрактора — всегда 44100. */
    private fun buildMelFilter(): Array<FloatArray> {
        val sr = 44100.0
        val melMin = hzToMel(0.0); val melMax = hzToMel(8000.0)
        val edges = DoubleArray(MELS + 2) { melToHz(melMin + (melMax - melMin) * it / (MELS + 1)) }
        return Array(MELS) { m ->
            val left = edges[m]; val center = edges[m + 1]; val right = edges[m + 2]
            FloatArray(BINS) { b ->
                val f = b * (sr / 2) / (BINS - 1)
                val up = (f - left) / (center - left)
                val down = (right - f) / (right - center)
                (max(0.0, minOf(up, down)) * 2.0 / (right - left)).toFloat()
            }
        }
    }

    /** Число STFT-кадров для волны длиной [samples] (паддинг по краям n_fft/2, как в обучении). */
    fun framesFor(samples: Int): Int = 1 + samples / HOP

    /**
     * Волна моно -> log-mel [80][frames], вход backbone-сети.
     * Края дополняются нулями на n_fft/2, окно Ханна, магнитуда без масштаба.
     */
    fun logMel(wave: FloatArray): Array<FloatArray> {
        val frames = framesFor(wave.size)
        val mel = Array(MELS) { FloatArray(frames) }
        val re = FloatArray(N_FFT); val im = FloatArray(N_FFT)
        val mag = FloatArray(BINS)
        for (t in 0 until frames) {
            val start = t * HOP - N_FFT / 2
            for (i in 0 until N_FFT) {
                val idx = start + i
                re[i] = (if (idx in wave.indices) wave[idx] else 0f) * window[i]
                im[i] = 0f
            }
            fft(re, im, inverse = false)
            for (b in 0 until BINS) mag[b] = sqrt(re[b] * re[b] + im[b] * im[b])
            for (m in 0 until MELS) {
                val row = melFilter[m]
                var sum = 0f
                for (b in 0 until BINS) if (row[b] != 0f) sum += row[b] * mag[b]
                mel[m][t] = ln(max(sum, 1e-5f))
            }
        }
        return mel
    }

    /**
     * Спектр сети [1025][frames] (real+imag) -> волна длиной [targetLen].
     * Overlap-add с делением на огибающую окна, края обрезаются как в обучении.
     */
    fun istft(real: Array<FloatArray>, imag: Array<FloatArray>, targetLen: Int): FloatArray {
        val frames = real[0].size
        val total = (frames - 1) * HOP + N_FFT
        val out = FloatArray(total); val env = FloatArray(total)
        val re = FloatArray(N_FFT); val im = FloatArray(N_FFT)
        for (t in 0 until frames) {
            for (b in 0 until BINS) { re[b] = real[b][t]; im[b] = imag[b][t] }
            // Достраиваем вторую половину спектра сопряжённой симметрией.
            for (b in 1 until N_FFT / 2) { re[N_FFT - b] = re[b]; im[N_FFT - b] = -im[b] }
            fft(re, im, inverse = true)
            val start = t * HOP
            for (i in 0 until N_FFT) {
                out[start + i] += re[i] * window[i]
                env[start + i] += window[i] * window[i]
            }
        }
        val result = FloatArray(targetLen)
        for (i in 0 until targetLen) {
            val idx = i + N_FFT / 2
            result[i] = if (idx < total && env[idx] > 1e-10f) out[idx] / env[idx] else 0f
        }
        return result
    }

    /**
     * Подмешивание сгенерированного верха к оригиналу без «металла».
     *
     * Речевой пресет LavaSR заменяет всё выше 4 кГц — для музыки это сносит
     * реальный верх. Здесь аддитивно и покадрово (STFT 2048/512, overlap-add):
     * оригинал целиком + сгенерированное только выше [cutoffHz].
     *
     * Металл речевой модели на музыке — это узкие резонансные пики, которых
     * нет в оригинале, некогерентная фаза модели и резкий шов на пороге.
     * Поэтому против него четыре приёма, все простым кодом:
     *  1) потолок пиков: магнитуда generated не выше сглаженного спектра
     *     (±1/12 октавы) + 5 дБ, а превышение над сглаженным сжимается ×0.6;
     *  2) плавный кроссовер raised-cosine шириной в октаву по log-частоте
     *     вместо ступеньки, и спад −6 дБ/окт выше 16 кГц, где модель шумит;
     *  3) фаза добавки — фаза оригинала (где он мёртв — фаза бина октавой
     *     ниже), а не фаза модели: нет гребёнки интерференции с оригиналом;
     *  4) добавка не громче 2.5× сглаженного верха оригинала в той же полосе
     *     и гейт в тихих кадрах — модель не перекрикивает оригинал и не звенит
     *     в хвостах, где её не маскирует музыка.
     * Плюс временное сглаживание магнитуд между кадрами против дребезга пиков.
     *
     * Сборка 233, главный косяк прежнего merge: верх добавлялся ПОВЕРХ уже
     * существующего. На MP3-320 верх почти весь на месте, добавка давала
     * +3.3 дБ лишней яркости и LSD к lossless-оригиналу хуже, чем сам MP3.
     * Теперь fill-only: добавка = только недостающее до цели
     * (capped generated × gain), где оригинал уже громче цели — добавки нет.
     * Цель адаптивно растёт, если в оригинале верх срезан (MP3-128 и ниже):
     * сравниваем энергию 14–20 кГц оригинала и generated.
     *
     * Заодно лёгкий DSP-пакет различимости (это не модель, честная эквализация):
     * бас-полка ниже 120 Гц, срез мути 250–450 Гц, presence-колокол ~2.8 кГц
     * для голоса, динамический де-эссер 5.5–8.5 кГц и подъём транзиентов.
     * Всё масштабируется силой и применяется разницей спектров, фаза оригинала.
     */
    /**
     * Единичный вектор фазы `2φ` для гармоники `2f`, вычисленный из комплексного бина `b/2`.
     * Обеспечивает фазовую когерентность достроенного верха там, где оригинал уже срезан.
     */
    internal fun doubledPhaseUnit(re: Float, im: Float): Pair<Float, Float> {
        val mag2 = re * re + im * im
        if (mag2 <= 1e-18f) return 1f to 0f
        return ((re * re - im * im) / mag2) to ((2f * re * im) / mag2)
    }

    /**
     * Детектор фактической частоты среза кодека (MP3 128 ≈ 14.5 кГц, 160–192 ≈ 16.5 кГц, 320/AAC/Opus ≈ 19.5 кГц)
     * по сравнению средней мощности в опоре 6–10 кГц с полосами 14–16 и 16–19 кГц.
     */
    internal fun detectSpectralCutoffHz(oSmooth: FloatArray, binHz: Double): Double {
        var refSum = 0.0; var refN = 0
        var b14Sum = 0.0; var b14N = 0
        var b16Sum = 0.0; var b16N = 0
        for (b in oSmooth.indices) {
            val f = b * binHz
            when {
                f in 6000.0..10000.0 -> { refSum += oSmooth[b]; refN++ }
                f in 14000.0..16000.0 -> { b14Sum += oSmooth[b]; b14N++ }
                f in 16000.0..19000.0 -> { b16Sum += oSmooth[b]; b16N++ }
            }
        }
        if (refN == 0) return 19500.0
        val refDb = 10.0 * log10(max(refSum / refN, 1e-18))
        if (b14N > 0) {
            val b14Db = 10.0 * log10(max(b14Sum / b14N, 1e-18))
            if (refDb - b14Db > 28.0) return 14500.0
        }
        if (b16N > 0) {
            val b16Db = 10.0 * log10(max(b16Sum / b16N, 1e-18))
            if (refDb - b16Db > 26.0) return 16500.0
        }
        return 19500.0
    }

    /**
     * Стерео-связанное подмешивание верха (build 264):
     * единые `frameRms`, `gate`, `detectedCutoff`, `missing` и `deEsserDb` для L и R
     * сохраняют устойчивую стерео-сцену без «плавания» панорамированных инструментов.
     */
    fun addGeneratedTopStereo(
        origL: FloatArray,
        origR: FloatArray,
        genL: FloatArray,
        genR: FloatArray,
        sampleRate: Int,
        cutoffHz: Double = 10000.0,
        gain: Float = 1f,
        strengthPercent: Int = 100,
    ): Pair<FloatArray, FloatArray> {
        val n = minOf(origL.size, origR.size, genL.size, genR.size)
        if (n == 0) return origL.copyOf() to origR.copyOf()
        val frames = framesFor(n)
        val total = (frames - 1) * HOP + N_FFT
        val outL = FloatArray(total); val outR = FloatArray(total)
        val env = FloatArray(total)
        val binHz = sampleRate.toDouble() / N_FFT
        val prevAddL = FloatArray(BINS); val prevAddR = FloatArray(BINS)
        val prevOMagL = FloatArray(BINS); val prevOMagR = FloatArray(BINS)
        var firstFrame = true

        val oReL = FloatArray(N_FFT); val oImL = FloatArray(N_FFT)
        val oReR = FloatArray(N_FFT); val oImR = FloatArray(N_FFT)
        val gReL = FloatArray(N_FFT); val gImL = FloatArray(N_FFT)
        val gReR = FloatArray(N_FFT); val gImR = FloatArray(N_FFT)
        val addReL = FloatArray(N_FFT); val addImL = FloatArray(N_FFT)
        val addReR = FloatArray(N_FFT); val addImR = FloatArray(N_FFT)
        val oMagL = FloatArray(BINS); val oMagR = FloatArray(BINS)
        val gMagL = FloatArray(BINS); val gMagR = FloatArray(BINS)
        val oSmoothL = FloatArray(BINS); val oSmoothR = FloatArray(BINS)
        val oSmoothSum = FloatArray(BINS)
        val gSmoothL = FloatArray(BINS); val gSmoothR = FloatArray(BINS)
        val prefix = DoubleArray(BINS + 1)
        val shapeScale = (strengthPercent / 100f).coerceIn(0f, 1.5f)
        val harmonic = BooleanArray(BINS)
        val harmonicBins = ArrayList<Int>(256)

        fun smoothedPower(mag: FloatArray, out: FloatArray) {
            for (b in 0 until BINS) prefix[b + 1] = prefix[b] + mag[b].toDouble() * mag[b]
            for (b in 0 until BINS) {
                val half = max(4, (0.06 * b).toInt())
                val lo = max(0, b - half); val hi = minOf(BINS, b + half + 1)
                out[b] = ((prefix[hi] - prefix[lo]) / (hi - lo)).toFloat()
            }
        }

        for (t in 0 until frames) {
            val start = t * HOP - N_FFT / 2
            var sumSq = 0.0
            for (i in 0 until N_FFT) {
                val idx = start + i
                val ol = if (idx in 0 until n) origL[idx] else 0f
                val or = if (idx in 0 until n) origR[idx] else 0f
                val gl = if (idx in 0 until n) genL[idx] else 0f
                val gr = if (idx in 0 until n) genR[idx] else 0f
                val w = window[i]
                oReL[i] = ol * w; oImL[i] = 0f
                oReR[i] = or * w; oImR[i] = 0f
                gReL[i] = gl * w; gImL[i] = 0f
                gReR[i] = gr * w; gImR[i] = 0f
                sumSq += 0.5 * (ol.toDouble() * ol + or.toDouble() * or)
            }
            val frameRms = sqrt(sumSq / N_FFT)
            fft(oReL, oImL, inverse = false)
            fft(oReR, oImR, inverse = false)
            fft(gReL, gImL, inverse = false)
            fft(gReR, gImR, inverse = false)

            var peakL = 1e-9f; var peakR = 1e-9f
            for (b in 0 until BINS) {
                oMagL[b] = sqrt(oReL[b] * oReL[b] + oImL[b] * oImL[b])
                oMagR[b] = sqrt(oReR[b] * oReR[b] + oImR[b] * oImR[b])
                gMagL[b] = sqrt(gReL[b] * gReL[b] + gImL[b] * gImL[b])
                gMagR[b] = sqrt(gReR[b] * gReR[b] + gImR[b] * gImR[b])
                if (oMagL[b] > peakL) peakL = oMagL[b]
                if (oMagR[b] > peakR) peakR = oMagR[b]
            }
            val peak = max(peakL, peakR)
            smoothedPower(oMagL, oSmoothL)
            smoothedPower(oMagR, oSmoothR)
            smoothedPower(gMagL, gSmoothL)
            smoothedPower(gMagR, gSmoothR)
            for (b in 0 until BINS) oSmoothSum[b] = (oSmoothL[b] + oSmoothR[b]) * 0.5f

            val gate = ((20 * log10(max(frameRms, 1e-9)) + 45) / 15).coerceIn(0.0, 1.0).toFloat()
            val detectedCutoff = detectSpectralCutoffHz(oSmoothSum, binHz)
            val isFullBand = detectedCutoff >= 19000.0
            val maxMissing = if (isFullBand) 1.15 else 2.6
            val maxBirdCut = if (isFullBand) 3.0 else 4.0

            var oTop = 0.0; var gTop = 0.0
            var airSum = 0.0; var refSum = 0.0
            for (b in 0 until BINS) {
                val f = b * binHz
                if (f in 14000.0..20000.0) {
                    oTop += oSmoothL[b] + oSmoothR[b]
                    gTop += gSmoothL[b] + gSmoothR[b]
                }
                if (f in 11500.0..18000.0) airSum += oSmoothSum[b]
                if (f in 2000.0..6000.0) refSum += oSmoothSum[b]
            }
            val missing = if (oTop > 1e-18) sqrt(gTop / oTop).coerceIn(1.0, maxMissing).toFloat() else maxMissing.toFloat()
            // На уже ярких треках деликатный воздух автоматически ослабляется.
            val airBright = if (refSum > 1e-18) (airSum / refSum).coerceIn(0.0, 1.5) else 0.0
            val airScale = (1.0 - airBright * 0.55).coerceIn(0.25, 1.0)

            for (b in harmonicBins) harmonic[b] = false
            harmonicBins.clear()
            for (b in 2 until BINS - 2) {
                val f = b * binHz
                if (f < 80.0 || f > 4000.0) continue
                val m = max(oMagL[b], oMagR[b])
                val mPrev = max(oMagL[b - 1], oMagR[b - 1])
                val mNext = max(oMagL[b + 1], oMagR[b + 1])
                if (m > peak * 0.06f && m > mPrev * 1.35f && m > mNext * 1.35f) {
                    for (mult in 2..4) {
                        val hb = b * mult
                        if (hb < BINS && !harmonic[hb]) { harmonic[hb] = true; harmonicBins += hb }
                    }
                }
            }

            for (b in 0 until BINS) {
                val f = b * binHz
                // Сбалансированная студийная кривая различимости (build 264).
                var baseShapeDb = 0.0
                if (f < 210.0) baseShapeDb += 1.8 * (1.0 - (log2(max(f, 20.0) / 95.0) + 0.4).coerceIn(0.0, 1.0))
                if (f in 180.0..540.0) baseShapeDb -= 1.2 * (0.5 - 0.5 * cos(PI * ((log2(f / 310.0) + 0.8) / 1.6).coerceIn(0.0, 1.0)))
                if (f in 1400.0..7000.0) {
                    val x = log2(f / 3200.0)
                    baseShapeDb += 1.3 * exp(-x * x / 0.55)
                }
                if (f > 11500.0) {
                    val tAir = ((log2(f / 11500.0)) / 0.75).coerceIn(0.0, 1.0)
                    baseShapeDb += 0.8 * airScale * tAir
                }
                // Единый стерео-связанный де-эссер (5.5–8.5 кГц).
                val oMagLink = max(oMagL[b], oMagR[b])
                if (f in 5500.0..8500.0 && oSmoothSum[b] > 0f) {
                    val excessDb = 20.0 * log10(max(oMagLink.toDouble(), 1e-9)) -
                        10.0 * log10(max(oSmoothSum[b].toDouble(), 1e-18)) - 6.0
                    if (excessDb > 0.0) baseShapeDb -= minOf(excessDb * 0.33, 4.0)
                }

                val ct = (log2(max(f, 1.0) / cutoffHz) + 0.5).coerceIn(0.0, 1.0)
                var mask = (0.5 - 0.5 * cos(PI * ct)).toFloat()
                if (f > 19000.0) mask *= 10.0.pow(-6.0 * log2(f / 19000.0) / 20.0).toFloat()

                fun processBin(
                    oRe: Float, oIm: Float, oMag: Float, oSmooth: Float, prevOMag: Float,
                    oReLow: Float, oImLow: Float,
                    gMag: Float, gSmooth: Float, prevAdd: Float,
                    leftNbr: Float, rightNbr: Float,
                ): Triple<Float, Float, Float> {
                    var shapeDb = baseShapeDb
                    var transient = 1f
                    if (!firstFrame && f in 1000.0..8000.0 && prevOMag > 1e-6f && oMag > prevOMag * 1.5f) {
                        transient = 1f + 0.06f * shapeScale
                    }
                    if (!firstFrame && f in 800.0..15000.0 && oSmooth > 0f && prevOMag > 1e-7f) {
                        val excessDb = 20.0 * log10(max(oMag.toDouble(), 1e-9)) -
                            10.0 * log10(max(oSmooth.toDouble(), 1e-18))
                        val flickerDb = abs(20.0 * log10(max(oMag.toDouble(), 1e-9) / max(prevOMag.toDouble(), 1e-9)))
                        val isolated = oMag > leftNbr * 1.8f && oMag > rightNbr * 1.8f
                        if (isolated && !harmonic[b] && ((excessDb > 8.0 && flickerDb > 7.0) || excessDb > 11.0)) {
                            shapeDb -= minOf((excessDb - 8.0) * 0.38 + max(flickerDb - 7.0, 0.0) * 0.22, maxBirdCut)
                        } else if (excessDb in -12.0..-3.0 && flickerDb < 3.0 && oMag > peak * 0.004f) {
                            shapeDb += if (harmonic[b]) 1.4 else 0.7
                        } else if (harmonic[b] && excessDb in -3.0..4.0 && flickerDb < 4.0) {
                            shapeDb += 0.6
                        }
                    }
                    val shapedMag = oMag * 10.0.pow(shapeDb * shapeScale / 20.0).toFloat() * transient
                    val diffMag = (shapedMag - oMag) * gate

                    var addMag = 0f
                    if (mask > 0f && gate > 0f) {
                        val smoothDb = 10.0 * log10(max(gSmooth.toDouble(), 1e-18))
                        var magDb = 20.0 * log10(max(gMag.toDouble(), 1e-9))
                        if (magDb > smoothDb) magDb = smoothDb + 0.45 * minOf(magDb - smoothDb, 5.0)
                        val target = 10.0.pow(magDb / 20.0).toFloat() * gain * missing
                        addMag = max(0f, target - oMag) * mask * gate
                        val cap = (2.5f * sqrt(oSmooth) + 0.01f * peak) * max(gain, 1f)
                        if (addMag > cap) addMag = cap
                        if (!firstFrame) {
                            val alpha = if (addMag > prevAdd) 0.4f else 0.15f
                            addMag = prevAdd + alpha * (addMag - prevAdd)
                        }
                    }
                    val totalAdd = addMag + diffMag
                    val (ux, uy) = if (oMag > peak * 0.0032f) {
                        val pm = max(oMag, 1e-9f)
                        (oRe / pm) to (oIm / pm)
                    } else {
                        doubledPhaseUnit(oReLow, oImLow)
                    }
                    return Triple(totalAdd * ux, totalAdd * uy, addMag)
                }

                val lowIdx = max(1, b / 2)
                val lNbr = max(0, b - 3); val rNbr = minOf(BINS - 1, b + 3)
                val (arL, aiL, amL) = processBin(
                    oReL[b], oImL[b], oMagL[b], oSmoothL[b], prevOMagL[b],
                    oReL[lowIdx], oImL[lowIdx],
                    gMagL[b], gSmoothL[b], prevAddL[b],
                    oMagL[lNbr], oMagL[rNbr],
                )
                val (arR, aiR, amR) = processBin(
                    oReR[b], oImR[b], oMagR[b], oSmoothR[b], prevOMagR[b],
                    oReR[lowIdx], oImR[lowIdx],
                    gMagR[b], gSmoothR[b], prevAddR[b],
                    oMagR[lNbr], oMagR[rNbr],
                )
                addReL[b] = arL; addImL[b] = aiL; prevAddL[b] = amL; prevOMagL[b] = oMagL[b]
                addReR[b] = arR; addImR[b] = aiR; prevAddR[b] = amR; prevOMagR[b] = oMagR[b]
            }
            firstFrame = false
            for (b in 1 until N_FFT / 2) {
                addReL[N_FFT - b] = addReL[b]; addImL[N_FFT - b] = -addImL[b]
                addReR[N_FFT - b] = addReR[b]; addImR[N_FFT - b] = -addImR[b]
            }
            addReL[0] = 0f; addImL[0] = 0f
            addReR[0] = 0f; addImR[0] = 0f
            fft(addReL, addImL, inverse = true)
            fft(addReR, addImR, inverse = true)
            val oStart = t * HOP
            for (i in 0 until N_FFT) {
                val w = window[i]
                outL[oStart + i] += addReL[i] * w
                outR[oStart + i] += addReR[i] * w
                env[oStart + i] += w * w
            }
        }
        val resL = FloatArray(origL.size) { i ->
            val idx = i + N_FFT / 2
            val top = if (idx < total && env[idx] > 1e-10f) outL[idx] / env[idx] else 0f
            origL[i] + top
        }
        val resR = FloatArray(origR.size) { i ->
            val idx = i + N_FFT / 2
            val top = if (idx < total && env[idx] > 1e-10f) outR[idx] / env[idx] else 0f
            origR[i] + top
        }
        return resL to resR
    }

    fun addGeneratedTop(
        original: FloatArray,
        generated: FloatArray,
        sampleRate: Int,
        cutoffHz: Double = 10000.0,
        gain: Float = 1f,
        strengthPercent: Int = 100,
    ): FloatArray {
        val n = minOf(original.size, generated.size)
        if (n == 0) return original.copyOf()
        val frames = framesFor(n)
        val total = (frames - 1) * HOP + N_FFT
        val out = FloatArray(total); val env = FloatArray(total)
        val binHz = sampleRate.toDouble() / N_FFT
        // Предыдущие магнитуды добавки для временного сглаживания.
        val prevAdd = FloatArray(BINS)
        var firstFrame = true

        val oRe = FloatArray(N_FFT); val oIm = FloatArray(N_FFT)
        val gRe = FloatArray(N_FFT); val gIm = FloatArray(N_FFT)
        val addRe = FloatArray(N_FFT); val addIm = FloatArray(N_FFT)
        // Буферы кадра — один раз на весь кусок, а не на каждый STFT-кадр:
        // раньше тут было ~6 аллокаций на кадр, ~100 кадров на кусок и канал.
        val oMag = FloatArray(BINS); val gMag = FloatArray(BINS)
        val prevOMag = FloatArray(BINS)  // для транзиентов: рост магнитуды кадр к кадру
        val shapeScale = (strengthPercent / 100f).coerceIn(0f, 1.5f)
        val gSmooth = FloatArray(BINS); val oSmooth = FloatArray(BINS)
        val prefix = DoubleArray(BINS + 1)
        // Гармоники нот текущего кадра: пики спектра 80-4000 Гц (ноты инструментов/голоса)
        // и их обертоны x2/x3/x4. Чистые обертоны можно чуть усилить, грязь между ними — приглушить.
        val harmonic = BooleanArray(BINS)
        val harmonicBins = ArrayList<Int>(256)

        for (t in 0 until frames) {
            val start = t * HOP - N_FFT / 2
            var frameRms = 0.0
            for (i in 0 until N_FFT) {
                val idx = start + i
                val o = if (idx in 0 until n) original[idx] else 0f
                val g = if (idx in 0 until n) generated[idx] else 0f
                oRe[i] = o * window[i]; oIm[i] = 0f
                gRe[i] = g * window[i]; gIm[i] = 0f
                frameRms += o.toDouble() * o
            }
            frameRms = sqrt(frameRms / N_FFT)
            fft(oRe, oIm, inverse = false)
            fft(gRe, gIm, inverse = false)

            // Магнитуды и мощность в дБ для сглаженной опорной кривой.
            var peak = 1e-9f
            for (b in 0 until BINS) {
                oMag[b] = sqrt(oRe[b] * oRe[b] + oIm[b] * oIm[b])
                gMag[b] = sqrt(gRe[b] * gRe[b] + gIm[b] * gIm[b])
                if (oMag[b] > peak) peak = oMag[b]
            }
            // Сглаживание мощности generated и оригинала по ±1/12 октавы:
            // префиксные суммы, окно в бинах растёт с частотой.
            fun smoothedPower(mag: FloatArray, out: FloatArray) {
                for (b in 0 until BINS) prefix[b + 1] = prefix[b] + mag[b].toDouble() * mag[b]
                for (b in 0 until BINS) {
                    val half = max(4, (0.06 * b).toInt())  // 0.06·f ≈ ±1/12 октавы
                    val lo = max(0, b - half); val hi = minOf(BINS, b + half + 1)
                    out[b] = ((prefix[hi] - prefix[lo]) / (hi - lo)).toFloat()
                }
            }
            smoothedPower(gMag, gSmooth)
            smoothedPower(oMag, oSmooth)

            // Гейт тихих кадров: ниже −45 дБFS добавки нет, выше −30 — полная.
            val gate = ((20 * log10(max(frameRms, 1e-9)) + 45) / 15).coerceIn(0.0, 1.0).toFloat()

            // Адаптив по срезу верха: если оригинал срезан (MP3-128), цель выше; на полнополосном — Hi-Fi Refine.
            val detectedCutoff = detectSpectralCutoffHz(oSmooth, binHz)
            val isFullBand = detectedCutoff >= 19000.0
            val maxMissing = if (isFullBand) 1.15 else 2.6
            val maxBirdCut = if (isFullBand) 3.0 else 4.0
            var oTop = 0.0; var gTop = 0.0
            var airSum = 0.0; var refSum = 0.0
            for (b in 0 until BINS) {
                val f = b * binHz
                if (f in 14000.0..20000.0) { oTop += oSmooth[b]; gTop += gSmooth[b] }
                if (f in 11500.0..18000.0) airSum += oSmooth[b]
                if (f in 2000.0..6000.0) refSum += oSmooth[b]
            }
            val missing = if (oTop > 1e-18) sqrt(gTop / oTop).coerceIn(1.0, maxMissing).toFloat() else maxMissing.toFloat()
            val airBright = if (refSum > 1e-18) (airSum / refSum).coerceIn(0.0, 1.5) else 0.0
            val airScale = (1.0 - airBright * 0.55).coerceIn(0.25, 1.0)

            // Ноты кадра: локальные пики спектра. Обертоны помечаем заранее одним проходом.
            for (b in harmonicBins) harmonic[b] = false
            harmonicBins.clear()
            for (b in 2 until BINS - 2) {
                val f = b * binHz
                if (f < 80.0 || f > 4000.0) continue
                if (oMag[b] > peak * 0.06f && oMag[b] > oMag[b - 1] * 1.35f && oMag[b] > oMag[b + 1] * 1.35f) {
                    for (mult in 2..4) {
                        val hb = b * mult
                        if (hb < BINS && !harmonic[hb]) { harmonic[hb] = true; harmonicBins += hb }
                    }
                }
            }

            for (b in 0 until BINS) {
                val f = b * binHz
                // Сбалансированная студийная кривая различимости (build 264):
                // суб-бас +1.8 дБ (<95 Гц), чистота 310 Гц (-1.2 дБ), разборчивость 3.2 кГц (+1.3 дБ), воздух +0.8 дБ.
                var shapeDb = 0.0
                if (f < 210) shapeDb += 1.8 * (1 - (log2(max(f, 20.0) / 95) + 0.4).coerceIn(0.0, 1.0))
                if (f in 180.0..540.0) shapeDb -= 1.2 * (0.5 - 0.5 * cos(PI * ((log2(f / 310.0) + 0.8) / 1.6).coerceIn(0.0, 1.0)))
                if (f in 1400.0..7000.0) {
                    val x = log2(f / 3200.0)
                    shapeDb += 1.3 * exp(-x * x / 0.55)
                }
                if (f > 11500.0) {
                    val tAir = ((log2(f / 11500.0)) / 0.75).coerceIn(0.0, 1.0)
                    shapeDb += 0.8 * airScale * tAir
                }
                // Де-эссер: сибилянт-пик 5.5-8.5 кГц выше сглаженного на 6+ дБ
                // прижимаем на треть превышения, голос не шипит и не звенит.
                if (f in 5500.0..8500.0 && oSmooth[b] > 0f) {
                    val excessDb = 20 * log10(max(oMag[b].toDouble(), 1e-9)) -
                        10 * log10(max(oSmooth[b].toDouble(), 1e-18)) - 6
                    if (excessDb > 0) shapeDb -= minOf(excessDb * 0.33, 4.0)
                }
                // Транзиенты: атака инструмента/голоса, +6% в 1-8 кГц для различимости.
                var transient = 1f
                if (!firstFrame && f in 1000.0..8000.0 && prevOMag[b] > 1e-6f &&
                    oMag[b] > prevOMag[b] * 1.5f) transient = 1f + 0.06f * shapeScale
                // --- Спектральный динамический апскейл по полосам/нотам ---
                if (!firstFrame && f in 800.0..15000.0 && oSmooth[b] > 0f && prevOMag[b] > 1e-7f) {
                    val excessDb = 20 * log10(max(oMag[b].toDouble(), 1e-9)) -
                        10 * log10(max(oSmooth[b].toDouble(), 1e-18))
                    val flickerDb = abs(20 * log10(max(oMag[b].toDouble(), 1e-9) / max(prevOMag[b].toDouble(), 1e-9)))
                    val isolated = oMag[b] > oMag[max(0, b - 3)] * 1.8f && oMag[b] > oMag[minOf(BINS - 1, b + 3)] * 1.8f
                    if (isolated && !harmonic[b] && ((excessDb > 8.0 && flickerDb > 7.0) || excessDb > 11.0)) {
                        shapeDb -= minOf((excessDb - 8.0) * 0.38 + max(flickerDb - 7.0, 0.0) * 0.22, maxBirdCut)
                    } else if (excessDb in -12.0..-3.0 && flickerDb < 3.0 && oMag[b] > peak * 0.004f) {
                        shapeDb += if (harmonic[b]) 1.4 else 0.7
                    } else if (harmonic[b] && excessDb in -3.0..4.0 && flickerDb < 4.0) {
                        shapeDb += 0.6
                    }
                }
                val shapedMag = oMag[b] * 10.0.pow(shapeDb * shapeScale / 20).toFloat() * transient
                var diffMag = (shapedMag - oMag[b]) * gate

                // --- Fill-only верх от модели ---
                val ct = (log2(max(f, 1.0) / cutoffHz) + 0.5).coerceIn(0.0, 1.0)
                var mask = (0.5 - 0.5 * cos(PI * ct)).toFloat()
                if (f > 19000) mask *= 10.0.pow(-6 * log2(f / 19000) / 20).toFloat()
                var addMag = 0f
                if (mask > 0f && gate > 0f) {
                    // Потолок резонансных пиков относительно сглаженного спектра.
                    val smoothDb = 10 * log10(max(gSmooth[b].toDouble(), 1e-18))
                    var magDb = 20 * log10(max(gMag[b].toDouble(), 1e-9))
                    if (magDb > smoothDb) magDb = smoothDb + 0.45 * minOf(magDb - smoothDb, 5.0)
                    // Цель, а не добавка поверх: заполняем только недостающее.
                    val target = 10.0.pow(magDb / 20).toFloat() * gain * missing
                    addMag = max(0f, target - oMag[b]) * mask * gate
                    val cap = (2.5f * sqrt(oSmooth[b]) + 0.01f * peak) * max(gain, 1f)
                    if (addMag > cap) addMag = cap
                    if (!firstFrame) {
                        val alpha = if (addMag > prevAdd[b]) 0.4f else 0.15f
                        addMag = prevAdd[b] + alpha * (addMag - prevAdd[b])
                    }
                }
                prevAdd[b] = addMag
                prevOMag[b] = oMag[b]
                val totalAdd = addMag + diffMag
                // Фаза оригинала, где он живой; где мёртв — удвоенная фаза `2φ` октавой ниже (когерентная гармоника 2f).
                val (ux, uy) = if (oMag[b] > peak * 0.0032f) {
                    val pm = max(oMag[b], 1e-9f)
                    (oRe[b] / pm) to (oIm[b] / pm)
                } else {
                    val lowIdx = max(1, b / 2)
                    doubledPhaseUnit(oRe[lowIdx], oIm[lowIdx])
                }
                addRe[b] = totalAdd * ux
                addIm[b] = totalAdd * uy
            }
            firstFrame = false
            // Сопряжённая симметрия и обратный FFT добавки.
            for (b in 1 until N_FFT / 2) { addRe[N_FFT - b] = addRe[b]; addIm[N_FFT - b] = -addIm[b] }
            addRe[0] = 0f; addIm[0] = 0f
            fft(addRe, addIm, inverse = true)
            val oStart = t * HOP
            for (i in 0 until N_FFT) {
                out[oStart + i] += addRe[i] * window[i]
                env[oStart + i] += window[i] * window[i]
            }
        }
        // Без двойного softLimit (build 260): единый true-peak ограничитель 0.95f
        // работает один раз в самом конце widenAndBassHarmonics.
        return FloatArray(original.size) { i ->
            val idx = i + N_FFT / 2
            val top = if (idx < total && env[idx] > 1e-10f) out[idx] / env[idx] else 0f
            original[i] + top
        }
    }

    /**
     * Стерео-ширина и гармоники баса, простой временной DSP после merge.
     * Ширина: side-сигнал выше ~300 Гц усиливается на 12%×сила — инструменты
     * расходятся, моно-совместимость и фаза не страдают (один side на оба канала).
     * Бас: мягкое насыщение низа моно-суммы даёт гармоники 120-400 Гц там, где
     * суб-бас срезан маленькими динамиками/кодеком, без бубнения: гармоники
     * проходят high-pass и подмешиваются тихо, 15%×сила.
     * Состояние фильтров на кусок своё, стыки прячет кроссфейд кусков в плеере.
     */
    /** Мягкий true-peak лимитер: выше 0.95 плавно загибает к 1.0, не сжимая обычные треки. */
    internal fun softLimit(x: Float): Float {
        val a = kotlin.math.abs(x)
        if (a <= 0.95f) return x
        val over = (a - 0.95f) / 0.05f
        val y = 0.95f + 0.05f * (over / (1f + over))
        return if (x < 0) -y else y
    }

    fun widenAndBassHarmonics(
        left: FloatArray,
        right: FloatArray,
        sampleRate: Int,
        strengthPercent: Int = 100,
        preserveFloatHeadroom: Boolean = false,
    ): Pair<FloatArray, FloatArray> {
        val scale = (strengthPercent / 100f).coerceIn(0f, 1.5f)
        if (scale <= 0f) return left to right
        val outL = FloatArray(left.size); val outR = FloatArray(right.size)
        // Коэффициенты однополюсных фильтров: alpha = 1-exp(-2πf/sr).
        fun alpha(freq: Double) = (1 - exp(-2 * PI * freq / sampleRate)).toFloat()
        val aSideSub = alpha(100.0)
        val aSide = alpha(260.0)
        val aBass = alpha(95.0)
        val aHarmHp = alpha(65.0)
        val aHarmLp = alpha(240.0)
        var sideSubLp = 0f; var sideLp = 0f
        var bassLp = 0f; var harmHpLp = 0f; var harmLp = 0f
        for (i in outL.indices) {
            val mid = (left[i] + right[i]) * 0.5f
            val side = (left[i] - right[i]) * 0.5f
            // Bass-Mono (<100 Гц): стягиваем низ к центру для плотности; выше 260 Гц мягко расширяем сцену.
            sideSubLp += aSideSub * (side - sideSubLp)
            sideLp += aSide * (side - sideLp)
            val sideHp = side - sideLp
            val sideAdj = sideHp * (0.14f * scale) - sideSubLp * (0.65f * scale.coerceAtMost(1f))

            // Психоакустическая 2-я (тёплая) + деликатная 3-я гармоника суб-баса в узкой полосе 75–240 Гц.
            bassLp += aBass * (mid - bassLp)
            val rawEven = bassLp * bassLp
            val rawOdd = kotlin.math.tanh(1.6f * bassLp) - bassLp
            val rawHarm = rawEven * 1.15f + rawOdd * 0.45f
            harmHpLp += aHarmHp * (rawHarm - harmHpLp)
            val harmClean = rawHarm - harmHpLp
            harmLp += aHarmLp * (harmClean - harmLp)
            val harmonics = harmLp * (0.18f * scale)

            val yL = left[i] + sideAdj + harmonics
            val yR = right[i] - sideAdj + harmonics
            if (preserveFloatHeadroom) {
                outL[i] = yL
                outR[i] = yR
            } else {
                outL[i] = softLimit(yL)
                outR[i] = softLimit(yR)
            }
        }
        return outL to outR
    }

    /**
     * Строгое выравнивание громкости (RMS gain-matching) между обработанным (wet)
     * и исходным (dry) окнами: убирает любые скачки громкости при переходе dry↔wet
     * или при троттлинге в фоне (разница обычно ≤ 0.2 дБ).
     */
    internal fun matchRmsStereo(
        origL: FloatArray,
        origR: FloatArray,
        wetL: FloatArray,
        wetR: FloatArray,
        minGain: Float = 0.72f,
        maxGain: Float = 1.18f,
    ): Pair<FloatArray, FloatArray> {
        val n = minOf(origL.size, origR.size, wetL.size, wetR.size)
        if (n <= 0) return wetL to wetR
        var oSum = 0.0
        var wSum = 0.0
        for (i in 0 until n) {
            oSum += origL[i].toDouble() * origL[i] + origR[i].toDouble() * origR[i]
            wSum += wetL[i].toDouble() * wetL[i] + wetR[i].toDouble() * wetR[i]
        }
        val oRms = sqrt(oSum / (n * 2.0))
        val wRms = sqrt(wSum / (n * 2.0))
        if (oRms <= 1e-5 || wRms <= 1e-5 || !oRms.isFinite() || !wRms.isFinite()) return wetL to wetR
        val g = (oRms / wRms).toFloat().coerceIn(minGain, maxGain)
        if (abs(g - 1f) < 0.004f) return wetL to wetR
        val outL = FloatArray(wetL.size) { wetL[it] * g }
        val outR = FloatArray(wetR.size) { wetR[it] * g }
        return outL to outR
    }
}
