package com.zagruzchik.app

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import com.google.android.material.bottomsheet.BottomSheetDialog
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Smart Offline 2.0 («Запас в дорогу»):
 * одним нажатием скачивает в кэш 30 / 50 / 100 свежих треков из «Моей ауры» и любимых,
 * которых ещё нет в офлайне — для самолёта, метро и дороги без сети.
 */
object TripCache {
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val running = AtomicBoolean(false)
    @Volatile private var total = 0
    @Volatile private var done = 0
    @Volatile private var saved = 0

    fun isRunning(): Boolean = running.get()

    fun stop() {
        running.set(false)
    }

    fun start(ctx: Context, targetCount: Int, onUpdate: ((String) -> Unit)? = null) {
        if (!running.compareAndSet(false, true)) {
            onUpdate?.invoke("Загрузка в дорогу уже идёт ($done/$total)")
            return
        }
        val appCtx = ctx.applicationContext
        done = 0; saved = 0; total = targetCount
        thread(name = "trip-cache") {
            try {
                // Собираем кандидатов: сначала свежая «Моя аура», затем любимые, которых ещё нет в кэше
                val pool = LinkedHashMap<String, Track>()
                fun addAll(list: List<Track>) {
                    for (t in list) {
                        if (pool.size >= targetCount) break
                        if (t.title.isBlank() || MediaCache.has(t)) continue
                        pool.putIfAbsent(Library.key(t), t)
                    }
                }
                addAll(runCatching { AuraDay.build(appCtx) }.getOrDefault(emptyList()))
                addAll(Taste.smart(Library.favorites) { it })
                val targets = pool.values.take(targetCount)
                total = targets.size
                if (targets.isEmpty()) {
                    onUpdate?.invoke("Все подходящие треки уже сохранены для офлайна")
                    return@thread
                }
                onUpdate?.invoke("Готовлю в дорогу: $total треков…")
                for (t in targets) {
                    if (!running.get()) break
                    if (!MediaCache.hasRoom(appCtx)) {
                        onUpdate?.invoke("Достигнут лимит кэша — сохранено $saved треков")
                        break
                    }
                    val info = runCatching { Streams.resolve(t) }.getOrNull()
                    if (info != null && MediaCache.storeNow(appCtx, t, info, keep = true)) {
                        saved++
                    }
                    done++
                }
                if (running.get()) {
                    onUpdate?.invoke("Готово! В дорогу сохранено $saved треков")
                }
            } finally {
                running.set(false)
            }
        }
    }

    fun showSheet(a: Activity, snack: (String) -> Unit) {
        val dlg = BottomSheetDialog(a)
        val onSurface = 0xFFF4F4F5.toInt()
        val muted = 0xFFA8A4B8.toInt()
        val root = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(20), 0, a.dp(20), a.dp(24))
        }
        root.addView(glassDragHandle(a))
        root.addView(TextView(a).apply {
            text = "Запас в дорогу"
            textSize = 21f
            setTextColor(onSurface)
            typeface = ResourcesCompat.getFont(a, R.font.onest_bold)
            setPadding(0, a.dp(6), 0, a.dp(4))
        })

        fun buildStatusText(): String {
            val mb = MediaCache.sizeBytes / (1024L * 1024L)
            return if (running.get()) {
                "Сейчас скачивается: $done из $total (готово: $saved) · в памяти $mb МБ"
            } else {
                "Заранее сохранит треки из «Моей ауры» и любимых в кэш без сети · сейчас $mb МБ"
            }
        }

        val statusView = TextView(a).apply {
            text = buildStatusText()
            textSize = 13f
            setTextColor(muted)
            setPadding(0, 0, 0, a.dp(16))
        }
        root.addView(statusView)

        val progressTicker = object : Runnable {
            override fun run() {
                if (!dlg.isShowing || a.isFinishing || a.isDestroyed) return
                statusView.text = buildStatusText()
                if (running.get()) {
                    main.postDelayed(this, 1000L)
                }
            }
        }

        if (running.get()) {
            root.addView(TextView(a).apply {
                text = "Остановить загрузку"
                textSize = 15f
                setTextColor(0xFFFF7A9A.toInt())
                gravity = Gravity.CENTER
                typeface = ResourcesCompat.getFont(a, R.font.onest_semibold)
                setPadding(a.dp(16), a.dp(14), a.dp(16), a.dp(14))
                background = GradientDrawable().apply {
                    cornerRadius = a.dp(16).toFloat()
                    setColor(0x22FF4D7A)
                    setStroke(a.dp(1), 0x44FF4D7A)
                }
                setOnClickListener {
                    stop()
                    snack("Загрузка в дорогу остановлена")
                    dlg.dismiss()
                }
            })
        } else {
            val presets = listOf(
                Triple(30, "30 треков", "~120 МБ · короткая поездка или метро"),
                Triple(50, "50 треков", "~200 МБ · перелёт или загород"),
                Triple(100, "100 треков", "~400 МБ · долгий путь без интернета"),
            )
            presets.forEach { (count, title, sub) ->
                val card = LinearLayout(a).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(a.dp(16), a.dp(14), a.dp(16), a.dp(14))
                    background = GradientDrawable().apply {
                        cornerRadius = a.dp(16).toFloat()
                        setColor(0x16FFFFFF)
                        setStroke(a.dp(1), 0x24FFFFFF)
                    }
                    isClickable = true; isFocusable = true
                    setOnClickListener {
                        dlg.dismiss()
                        start(a, count) { msg -> a.runOnUiThread { snack(msg) } }
                    }
                }
                card.addView(TextView(a).apply {
                    text = title
                    textSize = 16f
                    setTextColor(Color.WHITE)
                    typeface = ResourcesCompat.getFont(a, R.font.onest_semibold)
                })
                card.addView(TextView(a).apply {
                    text = sub
                    textSize = 12.5f
                    setTextColor(muted)
                    setPadding(0, a.dp(2), 0, 0)
                })
                root.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = a.dp(10)
                })
            }
        }

        dlg.setOnDismissListener {
            main.removeCallbacks(progressTicker)
        }
        dlg.setContentView(root)
        dlg.makeGlassSheet(root)
        dlg.show()

        if (running.get()) {
            main.postDelayed(progressTicker, 1000L)
        }
    }
}
