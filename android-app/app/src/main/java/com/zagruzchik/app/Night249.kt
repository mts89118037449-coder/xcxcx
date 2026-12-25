package com.zagruzchik.app

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import kotlin.math.abs
import kotlin.math.round

/**
 * Ночь 249: мелкие самостоятельные блоки поверх build 248.
 * Здесь только то, что не тянет за собой большие файлы: EQ-барабаны, коучмарки,
 * дым от наклона телефона и чистая математика жестов (её проверяют юнит-тесты).
 */

// ---------- Чистая математика жестов и барабанов ----------

object GestureMath {
    /** Сворачивание плеера: доля пути 0..1 по сдвигу пальца вниз. */
    fun collapseFraction(dyPx: Float, thresholdPx: Float): Float =
        if (thresholdPx <= 0f) 0f else (dyPx / thresholdPx).coerceIn(0f, 1f)

    /** Отпускание: свернуть, если прошли больше половины или был быстрый флинг вниз. */
    fun shouldCollapse(fraction: Float, velocityY: Float): Boolean =
        fraction > 0.5f || (fraction > 0.18f && velocityY > 900f)

    /** Свайп по строке трека: -1 влево (убрать), +1 вправо (следующим), 0 — ещё не свайп. */
    fun swipeDirection(dxPx: Float, dyPx: Float, thresholdPx: Float): Int = when {
        abs(dxPx) < thresholdPx || abs(dxPx) < abs(dyPx) * 1.6f -> 0
        dxPx > 0 -> 1
        else -> -1
    }

    /** Барабан EQ: сдвиг пальца вверх прибавляет дБ, шаг ровно 0,5 дБ, потолок ±12. */
    fun drumDb(startDb: Float, dyPx: Float, pxPerDb: Float): Float {
        if (pxPerDb <= 0f) return startDb
        val raw = startDb - dyPx / pxPerDb
        return (round(raw * 2f) / 2f).coerceIn(-12f, 12f)
    }

    /** Наклон телефона в сдвиг дыма -1..1 с мёртвой зоной, чтобы рука не дрожала дымом. */
    fun tiltShift(value: Float, deadZone: Float = 0.6f, full: Float = 4.5f): Float {
        val a = abs(value)
        if (a <= deadZone) return 0f
        val k = ((a - deadZone) / (full - deadZone)).coerceIn(0f, 1f)
        return if (value > 0) k else -k
    }
}

// ---------- EQ-барабаны: точная ручка на каждую полосу ----------

/**
 * Вертикальный барабан одной полосы эквалайзера: тянешь вверх/вниз — значение
 * меняется шагами 0,5 дБ, цифра видна всегда. Дополняет кривую, не заменяет её:
 * кривая — обзор, барабан — точная настройка пальцем без промахов по точкам.
 */
class EqDrumView(ctx: Context, val label: String) : View(ctx) {
    var db: Float = 0f
        set(v) { field = v.coerceIn(-12f, 12f); invalidate() }
    var onChange: ((Float, Boolean) -> Unit)? = null // значение, палец отпущен

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var downY = 0f
    private var startDb = 0f
    private var dragging = false

    init {
        isFocusable = true
        contentDescription = "Полоса $label, тяните вверх или вниз"
    }

    override fun onMeasure(w: Int, h: Int) {
        setMeasuredDimension(MeasureSpec.getSize(w), context.dp(150))
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val top = context.dp(26).toFloat()
        val bottom = height - context.dp(30).toFloat()
        val mid = (top + bottom) / 2f
        val half = (bottom - top) / 2f
        // Дорожка и ноль.
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = context.dp(2).toFloat()
        paint.color = 0x33FFFFFF
        canvas.drawLine(cx, top, cx, bottom, paint)
        paint.color = 0x66FFFFFF
        canvas.drawLine(cx - context.dp(10), mid, cx + context.dp(10), mid, paint)
        // Заполнение от нуля к значению и ручка.
        val y = mid - (db / 12f) * half
        paint.color = if (dragging) Aura.PINK else 0xFFAA86FF.toInt()
        paint.strokeWidth = context.dp(4).toFloat()
        canvas.drawLine(cx, mid, cx, y, paint)
        paint.style = Paint.Style.FILL
        canvas.drawCircle(cx, y, context.dp(if (dragging) 11 else 9).toFloat(), paint)
        // Цифра сверху, подпись полосы снизу: предсказуемо, что крутишь и на сколько.
        paint.color = Color.WHITE
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = context.dp(13).toFloat()
        paint.typeface = ResourcesCompat.getFont(context, R.font.onest_semibold)
        canvas.drawText(if (db == 0f) "0" else "%+.1f".format(db).replace('.', ','), cx, context.dp(16).toFloat(), paint)
        paint.color = 0xB8FFFFFF.toInt()
        paint.textSize = context.dp(11).toFloat()
        paint.typeface = ResourcesCompat.getFont(context, R.font.onest_medium)
        canvas.drawText(label, cx, height - context.dp(8).toFloat(), paint)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downY = e.y; startDb = db; dragging = true
                parent?.requestDisallowInterceptTouchEvent(true)
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                val next = GestureMath.drumDb(startDb, e.y - downY, context.dp(7).toFloat())
                if (next != db) {
                    db = next
                    performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                    onChange?.invoke(db, false)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = false
                invalidate()
                onChange?.invoke(db, true)
                if (e.actionMasked == MotionEvent.ACTION_UP) performClick()
            }
            else -> return false
        }
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }
}

// ---------- Коучмарки первого запуска ----------

/**
 * Подсказки первого запуска по одной: что где лежит. «Пропустить» всегда на виду,
 * показывается один раз; повторный показ — только если сбросить флаг вручную.
 */
object CoachMarks {
    private const val KEY = "coach_marks_249_done"

    fun maybeShow(a: Activity) {
        val prefs = a.getSharedPreferences("app", 0)
        if (prefs.getBoolean(KEY, false)) return
        val steps = listOf(
            "Музыка" to "Главная: чарты, популярные альбомы и исполнители. Потяните список вниз — обновится.",
            "Строка песни" to "Свайп вправо — играть следующим, влево — убрать с отменой. Долгое нажатие — быстрые действия.",
            "Плеер" to "Тяните обложку вниз — плеер свернётся за пальцем. Сегменты сверху: Плеер, Очередь, Текст.",
            "Медиатека" to "Любимое, скачанное и история. Дым на главном экране дышит в такт музыке и наклону телефона.",
        )
        var idx = 0
        val host = a.findViewById<ViewGroup>(android.R.id.content)
        val root = FrameLayout(a).apply {
            setBackgroundColor(0xB306040D.toInt())
            isClickable = true
        }
        val card = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(22), a.dp(20), a.dp(22), a.dp(16))
            background = GradientDrawable().apply {
                cornerRadius = a.dp(Ui.RADIUS_L).toFloat()
                setColor(0xF0161624.toInt())
                setStroke(a.dp(1), 0x38A03EE0)
            }
        }
        val title = TextView(a).apply {
            textSize = 20f; setTextColor(Color.WHITE)
            typeface = ResourcesCompat.getFont(a, R.font.onest_bold)
        }
        val body = TextView(a).apply {
            textSize = 15f; setTextColor(0xD9FFFFFF.toInt())
            typeface = ResourcesCompat.getFont(a, R.font.onest_medium)
            setPadding(0, a.dp(8), 0, a.dp(16))
        }
        val buttons = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
        fun pill(text: String, primary: Boolean, click: () -> Unit) = TextView(a).apply {
            this.text = text; textSize = 15f; gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            typeface = ResourcesCompat.getFont(a, R.font.onest_semibold)
            setPadding(a.dp(18), a.dp(10), a.dp(18), a.dp(10))
            background = GradientDrawable().apply {
                cornerRadius = a.dp(20).toFloat()
                setColor(if (primary) 0xFF7C3AED.toInt() else 0x26FFFFFF)
            }
            isClickable = true; isFocusable = true
            setOnClickListener { click() }
        }
        fun finish() {
            prefs.edit().putBoolean(KEY, true).apply()
            root.animate().alpha(0f).setDuration(220).withEndAction { host.removeView(root) }.start()
        }
        lateinit var nextBtn: TextView
        fun render() {
            title.text = steps[idx].first
            body.text = steps[idx].second
            nextBtn.text = if (idx == steps.lastIndex) "Понятно" else "Дальше"
        }
        nextBtn = pill("Дальше", true) {
            if (idx == steps.lastIndex) finish() else { idx++; render() }
        }
        buttons.addView(pill("Пропустить", false) { finish() })
        buttons.addView(View(a), LinearLayout.LayoutParams(0, 1, 1f))
        buttons.addView(nextBtn)
        card.addView(title); card.addView(body); card.addView(buttons)
        root.addView(card, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM,
        ).apply { setMargins(a.dp(16), 0, a.dp(16), a.dp(96)) })
        host.addView(root, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.alpha = 0f
        root.animate().alpha(1f).setDuration(260).start()
        render()
    }
}

// ---------- Дым от наклона телефона ----------

/**
 * Наклон телефона слегка сдвигает дым/аврору. При экономии батареи не работает:
 * датчик не слушаем вообще, а не «слушаем, но игнорируем».
 */
class GyroSmoke(private val ctx: Context, private val onTilt: (Float, Float) -> Unit) : SensorEventListener {
    private val sm = ctx.getSystemService(SensorManager::class.java)
    private var registered = false
    private var lastAt = 0L
    private var ecoCheckedAt = 0L
    private var baseX = Float.NaN
    private var baseY = Float.NaN
    private var lastTx = 0f
    private var lastTy = 0f

    fun start() {
        if (registered || BatteryEcoMode.isEcoActive(ctx)) return
        val sensor = sm?.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        baseX = Float.NaN; baseY = Float.NaN
        lastTx = 0f; lastTy = 0f
        ecoCheckedAt = SystemClock.uptimeMillis()
        // Дыму хватает редких замеров: NORMAL вместо UI, меньше пробуждений датчика.
        registered = sm.registerListener(this, sensor, SensorManager.SENSOR_DELAY_NORMAL)
    }

    fun stop() {
        if (!registered) return
        registered = false
        sm?.unregisterListener(this)
    }

    override fun onSensorChanged(e: SensorEvent) {
        val now = SystemClock.uptimeMillis()
        if (now - lastAt < 160) return // дым не дёргается на каждый замер
        lastAt = now
        // Эко-режим проверяем раз в 5 секунд, а не на каждый замер датчика.
        if (now - ecoCheckedAt >= 5_000) {
            ecoCheckedAt = now
            if (BatteryEcoMode.isEcoActive(ctx)) { stop(); return }
        }
        // База — поза, в которой открыли экран: сдвиг считаем от неё, а не от горизонта.
        if (baseX.isNaN()) { baseX = e.values[0]; baseY = e.values[1]; return }
        val tx = GestureMath.tiltShift(e.values[0] - baseX)
        val ty = GestureMath.tiltShift(e.values[1] - baseY)
        // Неподвижный телефон не будит дым: импульс только при заметном изменении наклона.
        if (abs(tx - lastTx) < 0.03f && abs(ty - lastTy) < 0.03f) return
        lastTx = tx; lastTy = ty
        onTilt(tx, ty)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}

// ---------- Recap, колода вкуса и бейджи ----------

/**
 * «Твоя аура за месяц» по истории прослушиваний: только факты, без стриков.
 * Время сдвигаем в локальный пояс телефона, чистая логика считает в UTC.
 */
object RecapUi {
    fun show(a: Activity, snack: (String) -> Unit) {
        val offset = java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis()).toLong()
        val entries = History.all.map {
            ListenEntry(it.track.title, it.track.artist, it.time + offset)
        }
        val now = System.currentTimeMillis() + offset
        val recap = Recap.monthRecap(entries, now)
        val week = listOf("", "понедельник", "вторник", "среда", "четверг", "пятница", "суббота", "воскресенье")
        val text = buildString {
            if (recap.totalPlays == 0) {
                append("За последние 30 дней истории пока нет. Послушайте что-нибудь — аура соберётся сама.")
            } else {
                append("Прослушиваний: ${recap.totalPlays} · активных дней: ${recap.activeDays}\n")
                append("Исполнителей: ${recap.distinctArtists} · треков: ${recap.distinctTracks}\n")
                recap.mostActiveWeekday?.let { append("Самый музыкальный день: ${week.getOrElse(it) { "" }}\n") }
                if (recap.topArtists.isNotEmpty()) {
                    append("\nТоп исполнителей:\n")
                    recap.topArtists.forEach { append("• ${it.name} — ${it.count}\n") }
                }
                if (recap.topTracks.isNotEmpty()) {
                    append("\nТоп треков:\n")
                    recap.topTracks.forEach { append("• ${it.artist} — ${it.title} (${it.count})\n") }
                }
                if (recap.badges.isNotEmpty()) {
                    append("\nБейджи по фактам:\n")
                    recap.badges.forEach { append("• ${it.title}: ${it.fact}\n") }
                }
            }
        }
        com.google.android.material.dialog.MaterialAlertDialogBuilder(a)
            .setTitle(Recap.TITLE)
            .setMessage(text)
            .setPositiveButton("Колода вкуса") { _, _ -> tasteDeck(a, snack, entries, now) }
            .setNegativeButton("Закрыть", null)
            .show()
    }

    /** Колода вкуса: любимые треки в порядке близости к вкусу месяца, свайп — следующий. */
    private fun tasteDeck(a: Activity, snack: (String) -> Unit, history: List<ListenEntry>, now: Long) {
        val candidates = Library.favorites.map { ListenEntry(it.title, it.artist, 0L) }
        val deck = Recap.tasteDeck(candidates, history, now, limit = 20)
        if (deck.isEmpty()) { snack("Колода пуста: поставьте ♥ нескольким песням"); return }
        var idx = 0
        val dlg = com.google.android.material.dialog.MaterialAlertDialogBuilder(a)
            .setTitle("Колода вкуса")
            .setMessage("")
            .setPositiveButton("Играть", null)
            .setNeutralButton("Следующая", null)
            .setNegativeButton("Закрыть", null)
            .create()
        fun render() {
            val t = deck[idx]
            dlg.setMessage("${idx + 1} из ${deck.size}\n\n${t.artist}\n${t.title}\n\nПорядок — по близости к вашему вкусу за месяц, только полные треки.")
        }
        dlg.setOnShowListener {
            render()
            dlg.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val t = deck[idx]
                val track = Library.favorites.firstOrNull {
                    it.title.equals(t.title, true) && it.artist.equals(t.artist, true)
                }
                if (track != null) {
                    Playback.playQueue(a, listOf(Playback.QItem(track, Library.localFor(track), track.url)), 0)
                    dlg.dismiss()
                } else snack("Трек не нашёлся в любимом")
            }
            dlg.getButton(androidx.appcompat.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                idx = (idx + 1) % deck.size
                render()
            }
        }
        dlg.show()
    }
}
