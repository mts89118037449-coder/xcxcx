package com.zagruzchik.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import androidx.core.graphics.ColorUtils
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Цветной дым из обложки: клубы рождаются у её края, расплываются по всему экрану, растут и тают — как пар.
 * Каждый клуб — цвета того края обложки, откуда вышел. Яркость «дышит» в ритме пульса. Пока музыка играет — дым идёт,
 * на паузе — замирает и тускнеет. Тема приложения сохраняется: без обложки и на серых краях дым — цветов ауры.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class SmokeView(ctx: Context) : View(ctx) {
    private var edge = IntArray(EDGES)                    // цвета по краю обложки, по кругу
    private var halo: Shader? = null
    // «Экран»: клубы, наложенные друг на друга, складываются в свет — дым яркий, но не выгорает в белое.
    // Обычное наложение, не «экран»: при сложении яркостей облака сливались в белую кашу. Теперь каждое облако — слой
    // поверх предыдущих: плотное тело, светлый ободок и тонкий тёмный контур, под ним — тень. Слои видно отдельно.
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)


    /** Струя: на каждый удар из обложки вырывается быстрый поток дыма в одну сторону. */
    /**
     * Клуб от ноты: широкое облако, которое выкатывается из обложки и тает. Бас — самые большие и медленные,
     * середина — средние, верх — поменьше и быстрее. Чем больше полос звучит разом, тем клубы шире и их больше —
     * они накладываются друг на друга.
     */
    private class Billow(val at: Long, val dir: Float, val power: Float, val bend: Float, val band: Int, val width: Float, val seed: Int) {
        /** Сколько живёт: короткая нота (полоса быстро стихла) — облако тает быстро. */
        val life = when (band) { 0 -> 1200f; 1 -> 950f; else -> 650f }
        /** Дополнительное угасание 1 → 0: короткая нота или лишнее облако тают плавно, а не исчезают и не «перескакивают». */
        var fade = 1f
        var fading = false
    }
    private val billows = ArrayDeque<Billow>()
    private var timeline = -1L
    private var splash = false
    private var lastNote = Long.MIN_VALUE
    private var billowNo = 0
    private val bandShown = FloatArray(3)
    private val lastSpawn = LongArray(3)

    private var cx = 0f; private var cy = 0f; private var radius = 0f
    private var clock = 0f          // «время дыма»: идёт только пока играет музыка
    private var last = 0L
    private var level = 0f          // общая яркость: плавно растёт при игре и гаснет на паузе
    private var shown = 0f          // текущая сила пульса на экране
    private var speed = 1f          // скорость течения дыма — меняется плавно (раньше рывком на каждом ударе)
    var playing = false
        set(v) { if (field != v) { field = v; last = SystemClock.uptimeMillis(); invalidate() } }

    init { setCover(null); isClickable = false }


    /** Дым сразу в полную силу и уже клубится (для заставки): без разгона с нуля. */
    fun warmStart() { splash = true; level = 1f; clock = 6f; playing = true; invalidate() }

    /** Где обложка (центр и половина стороны) — в координатах этого слоя. */
    fun place(x: Float, y: Float, r: Float) {
        if (x != cx || y != cy || r != radius) { cx = x; cy = y; radius = r; invalidate() }
    }

    /** Цвета дыма распределяются строго пропорционально площади цветов на обложке (например, 70% зелёный + 30% оранжевый). */
    fun setCover(b: Bitmap?) {
        val pal = b?.let { Images.palette(it) }.orEmpty()
        if (pal.isEmpty()) {
            val lum = b?.let { averageLuma(it) } ?: 0.5f
            val base = Color.HSVToColor(floatArrayOf(0f, 0f, (0.64f + 0.28f * lum).coerceIn(0.64f, 0.92f)))
            val alt = Color.HSVToColor(floatArrayOf(0f, 0f, (0.54f + 0.26f * lum).coerceIn(0.54f, 0.84f)))
            for (i in 0 until EDGES) edge[i] = if (i % 2 == 0) base else alt
            halo = RadialGradient(0f, 0f, 1f, intArrayOf(ColorUtils.setAlphaComponent(base, 0xC4), ColorUtils.setAlphaComponent(base, 0x50), Color.TRANSPARENT),
                floatArrayOf(0.35f, 0.62f, 1f), Shader.TileMode.CLAMP)
            invalidate()
            return
        }
        val boosted = pal.map { (rgb, share) -> liftForSmoke(rgb) to share }
        edge = distributePalette(boosted, EDGES)
        val primary = boosted.first().first
        halo = RadialGradient(0f, 0f, 1f, intArrayOf(ColorUtils.setAlphaComponent(primary, 0xCC), ColorUtils.setAlphaComponent(primary, 0x58), Color.TRANSPARENT),
            floatArrayOf(0.35f, 0.62f, 1f), Shader.TileMode.CLAMP)
        invalidate()
    }

    private fun liftForSmoke(rgb: Int): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(rgb, hsv)
        hsv[1] = (hsv[1] * 1.1f).coerceIn(0f, 1f)
        hsv[2] = hsv[2].coerceIn(0.68f, 0.96f)
        return Color.HSVToColor(hsv)
    }

    private fun averageLuma(b: Bitmap): Float {
        val s = runCatching { Bitmap.createScaledBitmap(b, 1, 1, true) }.getOrNull() ?: return 0.5f
        val p = s.getPixel(0, 0).also { if (s !== b) s.recycle() }
        return (Color.red(p) * 0.3f + Color.green(p) * 0.59f + Color.blue(p) * 0.11f) / 255f
    }

    /** Псевдослучайное число 0..1 по номеру клуба и номеру его «жизни» — каждый новый клуб летит по-своему. */
    private fun rnd(i: Int, life: Int, salt: Int): Float {
        var h = i * 374761393 + life * 668265263 + salt * 1274126177
        h = (h xor (h ushr 13)) * 1274126177
        return ((h xor (h ushr 16)) and 0xFFFF) / 65535f
    }

    private val visibleBounds = android.graphics.Rect()
    private var lastDrawMs = 0L
    private var tickScheduled = false
    private val nextFrame = Runnable {
        tickScheduled = false
        if (isShown && windowVisibility == VISIBLE && hasWindowFocus()) {
            invalidate()
        }
    }

    private var ecoCheckedAt = 0L
    private var ecoValue = false
    /** Эко-режим с кэшем на 5 секунд: проверка батареи каждый кадр не нужна. */
    private fun ecoCached(): Boolean {
        val now = SystemClock.uptimeMillis()
        if (now - ecoCheckedAt > 5_000L) {
            ecoCheckedAt = now
            ecoValue = runCatching { BatteryEcoMode.isEcoActive(context) }.getOrDefault(false)
        }
        return ecoValue
    }

    private fun stopTicks() {
        removeCallbacks(nextFrame)
        tickScheduled = false
        last = 0L
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (!isVisible) stopTicks() else { last = 0L; invalidate() }
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility != VISIBLE) stopTicks() else { last = 0L; invalidate() }
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (!hasWindowFocus) stopTicks() else { last = 0L; invalidate() }
    }

    override fun onDetachedFromWindow() {
        stopTicks()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        if (radius <= 0f || !isShown || windowVisibility != VISIBLE || !getLocalVisibleRect(visibleBounds)) return
        val now = SystemClock.uptimeMillis()
        lastDrawMs = now
        val dt = if (last == 0L) 0f else minOf(64L, now - last) / 1000f
        last = now
        // Дым течёт в такт: между ударами еле плывёт, на ударе — рывком расходится от обложки.
        speed += ((0.6f + 1.6f * shown) - speed) * minOf(1f, dt * 4f)
        if (playing) clock += dt * speed
        val target = if (playing) 1f else 0.4f
        level += (target - level) * minOf(1f, dt * 2.2f)
        val t = clock
        if (timeline != BeatSink.timeline) {
            timeline = BeatSink.timeline
            lastNote = Long.MIN_VALUE
            lastSpawn.fill(0L)
            billows.clear()
            bandShown.fill(0f)
            shown = 0f
        }
        val beat = if (splash) (0.5f + 0.5f * sin(t * 4.8f)) else if (playing) Exciter.beatNow() ?: 0f else 0f
        // Сглаживаем вспышку, чтобы яркость не дёргалась: быстрый подъём, плавный спад.
        // Удар баса — чёткий толчок: подъём ~35 мс, спад ~150 мс (не дёргано, но и не размазано).
        shown += (beat - shown) * (if (beat > shown) minOf(1f, dt * 50f) else minOf(1f, dt * 12f))
        // Сколько полос звучит сейчас (бас, середина, верх): от этого — ширина и густота дыма.
        val bands = if (playing) Exciter.bandsNow() else null
        for (i in 0..2) { val v = bands?.get(i) ?: 0f; bandShown[i] += (v - bandShown[i]) * minOf(1f, dt * (if (v > bandShown[i]) 32f else 8f)) }
        val instrumental = maxOf(bandShown[1], bandShown[2]).coerceIn(0f, 1f)
        val pulse = 0.94f + 0.35f * shown
        val fullness = (2f * bandShown[0] + bandShown[1] + bandShown[2]) / 4f // бас весит вдвое
        // Новые ноты — новые клубы.
        if (playing && bands != null) {
            val fresh = Exciter.notesAfter(lastNote)
            val newest = fresh.lastOrNull()?.first ?: 0L
            for ((at, band, power) in fresh) {
                lastNote = maxOf(lastNote, at)
                if (newest - at > 300_000) continue // старые ноты (после паузы, первого кадра) — не выпускаем пачкой разом
                val gap = when (band) { 0 -> 180L; 1 -> 145L; else -> 110L }
                if (now - lastSpawn[band] < gap) continue
                lastSpawn[band] = now
                // Каждому диапазону своя область и свой запас клубов.
                if (billows.count { it.band == band && !it.fading } >= 3) {
                    billows.first { it.band == band && !it.fading }.fading = true
                }
                billowNo++
                val direction = when (band) { 0 -> PI / 2; 1 -> PI * 7 / 6; else -> PI * 11 / 6 }.toFloat()
                val spread = (rnd(billowNo, 1, 11) - 0.5f) * 0.85f
                val width = when (band) { 0 -> 0.7f; 1 -> 0.5f; else -> 0.32f }
                billows += Billow(now, direction + spread, 0.6f + 0.4f * power,
                    (rnd(billowNo, 2, 12) - 0.5f) * 0.35f, band, width, billowNo)
            }
        }

        val landscape = width > height
        val minDim = minOf(width, height).toFloat()
        val visualR = computeVisualRadius(width, height, radius)
        val farX = if (landscape) width * 0.56f else maxOf(width, height) * 0.62f
        val farY = if (landscape) height * 0.58f else maxOf(width, height) * 0.62f
        val stretchX = if (landscape) 1.15f else 1f

        // Ореол вплотную к обложке — из него «выходит» дым.
        halo?.let { h ->
            paint.shader = h
            paint.alpha = (255 * (0.54f + 0.46f * maxOf(shown, instrumental)) * level).toInt().coerceIn(0, 255)
            canvas.save(); canvas.translate(cx, cy)
            val haloR = maxOf(radius, visualR * 0.9f)
            val hs = haloR * (1.55f + 0.7f * shown + 0.2f * bandShown[0])
            canvas.scale(hs, hs); canvas.drawCircle(0f, 0f, 1f, paint); canvas.restore()
        }

        // Как далеко уплывает дым: эллиптический разлёт на широком экране ТВ и круглый в портрете.
        val startR = radius * 0.85f
        val maxMainSize = if (landscape) minDim * 0.58f else width * 0.45f
        val mainRiseCap = minOf(visualR * 1.4f, height * 0.20f)
        for (i in 0 until COUNT) {
            val lifeSec = 7f + 5f * rnd(i, 0, 1)                    // сколько живёт клуб
            val shifted = t + rnd(i, 0, 2) * lifeSec                 // клубы рождаются вразнобой
            val life = (shifted / lifeSec).toInt()
            val age = shifted / lifeSec - life                       // 0 — только вышел из обложки, 1 — растаял
            val dir = rnd(i, life, 3) * 2 * PI.toFloat()             // откуда вышел
            val drift = (rnd(i, life, 4) - 0.5f) * 1.3f              // закручивание в сторону
            val rise = 0.25f + 0.35f * rnd(i, life, 5)               // пар тянется вверх
            // Путь: от края обложки наружу, с замедлением, петляя и поднимаясь.
            val out = 1f - (1f - age) * (1f - age)
            val factor = out * (0.55f + 0.45f * rnd(i, life, 6))
            val distX = startR + (farX - startR) * factor
            val distY = startR + (farY - startR) * factor
            val a = dir + drift * out + 0.25f * sin(age * 6.3f + i)
            val x = cx + cos(a) * distX
            val y = cy + sin(a) * distY - rise * mainRiseCap * out
            // Растёт и тает.
            val size = minOf(maxMainSize, visualR * (0.5f + 0.9f * out) * (0.85f + 0.3f * rnd(i, life, 7)) * (0.9f + 0.3f * fullness))
            val fade = minOf(1f, age * 7f) * (1f - age) * (1f - age * 0.35f)
            val alpha = minOf(0.9f, fade * 1.1f * level * pulse * (0.85f + 0.3f * fullness))
            if (alpha <= 0.01f) continue
            val idx = ((dir / (2 * PI.toFloat()) * EDGES).toInt() % EDGES + EDGES) % EDGES
            // Клуб — два смещённых вытянутых пятна: неровная форма, как у дыма, а не ровный круг.
            val turn = Math.toDegrees(a.toDouble()).toFloat() + 90f + 40f * sin(age * 3f + i)
            // Клуб — рваное облако, медленно закручивается, пока летит.
            // На ударе баса весь дым толкается наружу и светлеет.
            val kick = 1f + 0.15f * shown
            layer(canvas, idx, alpha, x, y, turn + age * 70f, size * 1.25f * kick * stretchX, size * 1.05f * kick, i * 7 + life, 0.12f + 0.3f * shown, shade = false)
        }
        // Клубы от нот: несколько мягких облаков веером, растут и расплываются, накладываясь друг на друга.
        val maxBillowSize = minDim * 0.65f
        val billowRiseCap = minOf(visualR * 0.35f, height * 0.08f)
        val it = billows.iterator()
        while (it.hasNext()) {
            val j = it.next()
            val age = now - j.at
            // Нота коротко прозвучала и стихла — облако плавно тает быстрее; тянется — живёт весь срок.
            if (age in 150..600 && bandShown[j.band] < 0.22f) j.fading = true
            if (j.fading) j.fade = maxOf(0f, j.fade - dt / 0.22f)
            val p = age / j.life
            if (p >= 1f || j.fade <= 0f) { it.remove(); continue }
            val out = 1f - (1f - p) * (1f - p)
            val pMul = j.power * (if (j.band == 2) 0.9f else 0.75f)
            val reachX = (farX - radius) * pMul
            val reachY = (farY - radius) * pMul
            val scale = when (j.band) { 0 -> 1.15f; 1 -> 0.85f; else -> 0.6f } * (0.85f + 0.3f * fullness) * (if (j.band == 0) 1f else 0.6f + 0.4f * j.power)
            val parts = if (j.band == 0) 4 else 3
            for (k in 0 until parts) {
                val spread = (k / (parts - 1f) - 0.5f) * j.width * (0.6f + 0.6f * out)   // веер расходится по мере полёта
                val a = j.dir + spread + j.bend * out + 0.15f * sin(p * 5f + j.seed + k)
                val dFactor = out * (0.8f + 0.25f * rnd(j.seed, k, 13))
                val dx = startR + reachX * dFactor
                val dy = startR + reachY * dFactor
                val size = minOf(maxBillowSize, visualR * scale * (0.45f + 1.35f * out) * (0.8f + 0.4f * rnd(j.seed, k, 14)))
                val alpha = minOf(if (j.band == 0) 0.95f else 0.88f, minOf(1f, (age + 16) / 45f) * (1f - p) * (1f - p * 0.5f) * (if (j.band == 0) 1.2f else (0.9f + 0.4f * bandShown[j.band]) * j.power) * level) * j.fade
                if (alpha <= 0.01f) continue
                val idx = ((a / (2 * PI.toFloat()) * EDGES).toInt() % EDGES + EDGES) % EDGES
                layer(canvas, idx, alpha, cx + cos(a) * dx, cy + sin(a) * dy - billowRiseCap * out,
                    Math.toDegrees(a.toDouble()).toFloat() + 60f * p + k * 90f, size * 1.3f * stretchX, size * 1.1f, j.seed * 3 + k,
                    if (j.band == 0) 0.3f * (1f - p) + 0.25f * shown else 0.28f + 0.22f * bandShown[j.band])
            }
        }
        if (hasWindowFocus() && (playing || kotlin.math.abs(level - target) > 0.01f)) {
            val elapsed = SystemClock.uptimeMillis() - lastDrawMs
            // Батарея: при низком заряде дым идёт на 20 fps вместо 30, вид тот же.
            val delayMs = computeNextFrameDelayMs(elapsed, ecoCached())
            if (!tickScheduled) {
                tickScheduled = true
                postDelayed(nextFrame, delayMs)
            }
        }
    }

    private val spritePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    /**
     * Один клуб дыма: рваная текстура в цвет края обложки. Сначала лёгкая тень чуть ниже — она отделяет новый слой от
     * того, что под ним, — затем сам дым. Обычное наложение: новые клубы ложатся поверх старых, а не сливаются в белое.
     */
    @Suppress("DEPRECATION")
    private fun layer(canvas: Canvas, idx: Int, alpha: Float, x: Float, y: Float, rot: Float, sx: Float, sy: Float, seed: Int = idx, glow: Float = 0f,
                      shade: Boolean = true) {
        // Квадрат с запасом на поворот и смещённую тень.
        val extent = (sx + sy) * 1.25f
        if (canvas.quickReject(x - extent, y - extent, x + extent, y + extent, Canvas.EdgeType.AA)) return
        val sprite = SmokeSprites.all[(seed and 0x7fffffff) % 4]
        val k = SmokeSprites.HALF
        if (shade) drawShade(canvas, sprite, k, alpha, x, y, rot, sx, sy)
        spritePaint.color = if (glow > 0f) ColorUtils.blendARGB(edge[idx], Color.WHITE, glow.coerceAtMost(0.5f)) else edge[idx]
        spritePaint.alpha = (alpha * 255).toInt().coerceIn(0, 255)
        canvas.save(); canvas.translate(x, y); canvas.rotate(rot); canvas.scale(sx / k, sy / k)
        canvas.drawBitmap(sprite, -k, -k, spritePaint); canvas.restore()
    }

    private fun drawShade(canvas: Canvas, sprite: Bitmap, k: Float, alpha: Float, x: Float, y: Float, rot: Float, sx: Float, sy: Float) {
        spritePaint.color = Color.BLACK
        spritePaint.alpha = (alpha * 0.33f * 255).toInt().coerceIn(0, 255)
        canvas.save(); canvas.translate(x + sx * 0.06f, y + sy * 0.12f); canvas.rotate(rot); canvas.scale(sx / k * 1.05f, sy / k * 1.05f)
        canvas.drawBitmap(sprite, -k, -k, spritePaint); canvas.restore()
    }

    companion object {
        @JvmStatic internal fun computeVisualRadius(w: Int, h: Int, r: Float): Float {
            val minDim = minOf(w, h).toFloat()
            return if (w > h) maxOf(r, minDim * 0.28f) else r
        }

        /**
         * Раскладывает цвета палитры по [slots] секторам строго пропорционально их доле площади,
         * равномерно перемешивая акценты по кругу (например, 9 зелёных + 3 оранжевых).
         */
        @JvmStatic internal fun distributePalette(palette: List<Pair<Int, Float>>, slots: Int): IntArray {
            if (palette.isEmpty() || slots <= 0) return IntArray(slots.coerceAtLeast(0)) { 0xFFC9CAD6.toInt() }
            if (palette.size == 1) return IntArray(slots) { palette[0].first }
            val counts = IntArray(palette.size)
            var assigned = 0
            for (i in palette.indices) {
                val c = if (i == 0) kotlin.math.round(palette[i].second * slots).toInt().coerceAtLeast(1)
                else kotlin.math.round(palette[i].second * slots).toInt()
                counts[i] = c.coerceAtMost(slots - assigned)
                assigned += counts[i]
            }
            if (assigned < slots) counts[0] += (slots - assigned)
            // Распределяем каждый цвет равномерно по кругу, начиная с менее частых акцентов.
            val out = IntArray(slots) { palette[0].first }
            val taken = BooleanArray(slots)
            for (ci in palette.size - 1 downTo 1) {
                val cnt = counts[ci]
                if (cnt <= 0) continue
                val color = palette[ci].first
                val step = slots.toFloat() / cnt
                for (k in 0 until cnt) {
                    var pos = ((k + 0.5f) * step).toInt() % slots
                    var tries = 0
                    while (taken[pos] && tries < slots) { pos = (pos + 1) % slots; tries++ }
                    if (!taken[pos]) { out[pos] = color; taken[pos] = true }
                }
            }
            return out
        }

        // Меньше и мельче клубов: каждый — слой поверх всего экрана, и десятки таких слоёв на кадр давали зависания
        // при переходе в плеер (журнал 17.11: «ЗАВИСАНИЕ ИНТЕРФЕЙСА 2,5–7 с: HardwareRenderer»).
        @JvmStatic internal fun computeNextFrameDelayMs(elapsedMs: Long, eco: Boolean = false): Long {
            val frameMs = if (eco) ECO_FRAME_MS else MIN_FRAME_MS
            return (frameMs - elapsedMs).coerceIn(1L, frameMs)
        }

        private const val MIN_FRAME_MS = 32L
        private const val ECO_FRAME_MS = 50L
        private const val COUNT = 16
        private const val EDGES = 12
    }
}
