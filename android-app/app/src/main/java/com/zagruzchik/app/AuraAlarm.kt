package com.zagruzchik.app

import android.app.Activity
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.TimePicker
import androidx.core.content.res.ResourcesCompat
import com.google.android.material.bottomsheet.BottomSheetDialog
import java.util.Calendar
import java.util.Locale
import kotlin.concurrent.thread

/**
 * Музыкальный будильник SoundAura с «Моей аурой»:
 * - Будит персональной аурой AuraDay (с офлайн-подстраховкой из кэша и любимых)
 * - Плавно наращивает громкость с 5% до 100% за 30 секунд
 * - Безопасно работает на MIUI и Android 12–15 через setAlarmClock без требования SCHEDULE_EXACT_ALARM
 */
object AuraAlarm {
    private const val PREFS = "aura_alarm"
    private const val KEY_HOUR = "hour"
    private const val KEY_MINUTE = "minute"
    private const val KEY_ENABLED = "enabled"
    private const val REQ_CODE = 11040
    internal const val ACTION_TRIGGER = "com.zagruzchik.app.ACTION_AURA_ALARM"

    private const val RAMP_DURATION_MS = 30_000L
    private const val RAMP_STEP_MS = 500L
    private const val RAMP_START_VOL = 0.05f

    private val main by lazy { Handler(Looper.getMainLooper()) }
    private var rampTask: Runnable? = null

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isEnabled(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_ENABLED, false)

    fun savedHour(ctx: Context): Int = prefs(ctx).getInt(KEY_HOUR, 7).coerceIn(0, 23)

    fun savedMinute(ctx: Context): Int = prefs(ctx).getInt(KEY_MINUTE, 30).coerceIn(0, 59)

    fun timeLabel(ctx: Context): String =
        String.format(Locale.US, "%02d:%02d", savedHour(ctx), savedMinute(ctx))

    /**
     * Чистая функция расчёта ближайшего времени срабатывания будильника (покрывается JVM-тестами).
     */
    internal fun nextTriggerMillis(nowMs: Long, hour: Int, minute: Int): Long {
        val h = hour.coerceIn(0, 23)
        val m = minute.coerceIn(0, 59)
        val cal = Calendar.getInstance().apply {
            timeInMillis = nowMs
            set(Calendar.HOUR_OF_DAY, h)
            set(Calendar.MINUTE, m)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= nowMs) {
                add(Calendar.DAY_OF_YEAR, 1)
            }
        }
        return cal.timeInMillis
    }

    internal fun formatRemaining(deltaMs: Long): String {
        val totalMin = ((deltaMs + 59_999L) / 60_000L).coerceAtLeast(1L)
        val hours = totalMin / 60L
        val mins = totalMin % 60L
        return when {
            hours == 0L -> "через $mins мин"
            mins == 0L -> "через $hours ч"
            else -> "через $hours ч $mins мин"
        }
    }

    private fun pendingIntent(ctx: Context): PendingIntent {
        val appCtx = ctx.applicationContext
        val intent = Intent(appCtx, AuraAlarmReceiver::class.java).setAction(ACTION_TRIGGER)
        return PendingIntent.getBroadcast(
            appCtx,
            REQ_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    fun schedule(ctx: Context, hour: Int, minute: Int) {
        val appCtx = ctx.applicationContext
        val h = hour.coerceIn(0, 23)
        val m = minute.coerceIn(0, 59)
        prefs(appCtx).edit()
            .putInt(KEY_HOUR, h)
            .putInt(KEY_MINUTE, m)
            .putBoolean(KEY_ENABLED, true)
            .apply()

        val triggerAt = nextTriggerMillis(System.currentTimeMillis(), h, m)
        val am = appCtx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pi = pendingIntent(appCtx)

        val scheduledWithAlarmClock = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            runCatching {
                am.setAlarmClock(AlarmManager.AlarmClockInfo(triggerAt, pi), pi)
                true
            }.getOrDefault(false)
        } else {
            false
        }
        if (scheduledWithAlarmClock) return

        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            } else {
                am.setExact(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            }
        }.onFailure {
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
                } else {
                    am.set(AlarmManager.RTC_WAKEUP, triggerAt, pi)
                }
            }.onFailure {
                runCatching { am.set(AlarmManager.RTC_WAKEUP, triggerAt, pi) }
            }
        }
    }

    fun cancel(ctx: Context) {
        val appCtx = ctx.applicationContext
        prefs(appCtx).edit().putBoolean(KEY_ENABLED, false).apply()
        val am = appCtx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
        runCatching { am?.cancel(pendingIntent(appCtx)) }
        stopVolumeRamp()
    }

    internal fun markFired(ctx: Context) {
        prefs(ctx.applicationContext).edit().putBoolean(KEY_ENABLED, false).apply()
    }

    internal fun startVolumeRamp(ctx: Context) {
        val appCtx = ctx.applicationContext
        stopVolumeRamp()
        val startElapsed = SystemClock.elapsedRealtime()
        val task = object : Runnable {
            override fun run() {
                val elapsed = SystemClock.elapsedRealtime() - startElapsed
                val frac = (elapsed.toFloat() / RAMP_DURATION_MS.toFloat()).coerceIn(0f, 1f)
                val vol = RAMP_START_VOL + (1f - RAMP_START_VOL) * frac
                Playback.controller(appCtx) { c -> c.volume = vol }
                if (frac < 1f) {
                    main.postDelayed(this, RAMP_STEP_MS)
                } else {
                    rampTask = null
                }
            }
        }
        rampTask = task
        main.post(task)
    }

    private fun stopVolumeRamp() {
        rampTask?.let { main.removeCallbacks(it) }
        rampTask = null
    }

    fun showSheet(a: Activity, snack: (String) -> Unit) {
        val dlg = BottomSheetDialog(a)
        val onSurface = Ui.TEXT
        val muted = Ui.MUTED
        val fontBold = ResourcesCompat.getFont(a, R.font.onest_bold)
        val fontSemi = ResourcesCompat.getFont(a, R.font.onest_semibold)
        val fontMedium = ResourcesCompat.getFont(a, R.font.onest_medium)

        val root = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(20), 0, a.dp(20), a.dp(24))
        }
        root.addView(glassDragHandle(a))

        root.addView(TextView(a).apply {
            text = "Будильник с Моей аурой"
            textSize = 21f
            setTextColor(onSurface)
            typeface = fontBold
            setPadding(0, a.dp(4), 0, a.dp(4))
        })

        val enabledNow = isEnabled(a)
        val initH = savedHour(a)
        val initM = savedMinute(a)

        val subtitle = TextView(a).apply {
            textSize = 13.5f
            setTextColor(muted)
            typeface = fontMedium
            setPadding(0, 0, 0, a.dp(14))
        }

        fun updateSubtitle(h: Int, m: Int) {
            val delta = nextTriggerMillis(System.currentTimeMillis(), h, m) - System.currentTimeMillis()
            val prefix = if (enabledNow) "Активен на ${timeLabel(a)} · " else "Плавное пробуждение за 30 с · "
            subtitle.text = prefix + formatRemaining(delta)
        }
        updateSubtitle(initH, initM)
        root.addView(subtitle)

        val pickerHolder = FrameLayout(a).apply {
            setPadding(a.dp(12), a.dp(10), a.dp(12), a.dp(10))
            background = GradientDrawable().apply {
                cornerRadius = a.dp(Ui.RADIUS_L).toFloat()
                setColor(AuraDesign.SURFACE_GLASS)
                setStroke(a.dp(1).coerceAtLeast(1), androidx.core.graphics.ColorUtils.setAlphaComponent(AuraDesign.accent(a), 0x40))
            }
        }

        // Светящаяся горизонтальная неоновая полоса выделения за активной строкой выбора времени
        val highlightBand = FrameLayout(a).apply {
            background = GradientDrawable().apply {
                cornerRadius = a.dp(12).toFloat()
                setColor(androidx.core.graphics.ColorUtils.setAlphaComponent(AuraDesign.accent(a), 0x26))
            }
            addView(
                View(a).apply { setBackgroundColor(0x55C4B5FD) },
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    a.dp(1).coerceAtLeast(1),
                    Gravity.TOP,
                ),
            )
            addView(
                View(a).apply { setBackgroundColor(0x55C4B5FD) },
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    a.dp(1).coerceAtLeast(1),
                    Gravity.BOTTOM,
                ),
            )
        }
        pickerHolder.addView(
            highlightBand,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                a.dp(46),
                Gravity.CENTER,
            ).apply {
                marginStart = a.dp(8)
                marginEnd = a.dp(8)
            },
        )

        val picker = runCatching {
            TimePicker(ContextThemeWrapper(a, android.R.style.Theme_Holo_Dialog_NoActionBar))
        }.getOrElse { TimePicker(a) }.apply {
            setIs24HourView(true)
            hour = initH
            minute = initM
            setOnTimeChangedListener { _, h, m -> updateSubtitle(h, m) }
        }
        pickerHolder.addView(
            picker,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER,
            ),
        )
        root.addView(
            pickerHolder,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = a.dp(16)
            },
        )

        val enableBtn = TextView(a).apply {
            text = if (enabledNow) "Обновить будильник" else "Включить будильник"
            textSize = 15.5f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            typeface = fontSemi
            setPadding(a.dp(16), a.dp(14), a.dp(16), a.dp(14))
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(AuraDesign.accent(a), AuraDesign.accent2(a)),
            ).apply { cornerRadius = a.dp(22).toFloat() }
            setOnClickListener {
                val h = picker.hour
                val m = picker.minute
                schedule(a, h, m)
                val delta = nextTriggerMillis(System.currentTimeMillis(), h, m) - System.currentTimeMillis()
                snack("Будильник на ${String.format(Locale.US, "%02d:%02d", h, m)} (${formatRemaining(delta)})")
                dlg.dismiss()
            }
        }
        root.addView(
            enableBtn,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )

        if (enabledNow) {
            val disableBtn = TextView(a).apply {
                text = "Выключить"
                textSize = 14.5f
                setTextColor(0xFFFCA5A5.toInt())
                gravity = Gravity.CENTER
                typeface = fontSemi
                setPadding(a.dp(16), a.dp(12), a.dp(16), a.dp(12))
                background = GradientDrawable().apply {
                    cornerRadius = a.dp(Ui.RADIUS_L).toFloat()
                    setColor(0x26EF4444)
                    setStroke(a.dp(1).coerceAtLeast(1), 0x44FF4D7A)
                }
                setOnClickListener {
                    cancel(a)
                    snack("Будильник выключен")
                    dlg.dismiss()
                }
            }
            root.addView(
                disableBtn,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = a.dp(10)
                },
            )
        }

        dlg.setContentView(root)
        dlg.makeGlassSheet(root)
        dlg.show()
    }
}

class AuraAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val appCtx = context.applicationContext
        if (intent?.action == Intent.ACTION_BOOT_COMPLETED) {
            if (AuraAlarm.isEnabled(appCtx)) {
                AuraAlarm.schedule(appCtx, AuraAlarm.savedHour(appCtx), AuraAlarm.savedMinute(appCtx))
            }
            return
        }

        AuraAlarm.markFired(appCtx)
        val pending = goAsync()
        thread(name = "aura-alarm-fire") {
            try {
                val auraTracks = runCatching { AuraDay.build(appCtx) }.getOrDefault(emptyList())
                val tracks = when {
                    auraTracks.isNotEmpty() -> {
                        runCatching { AuraDay.played(appCtx, auraTracks) }
                        auraTracks
                    }
                    else -> {
                        val offlineFavs = Library.favorites.filter { MediaCache.has(it) || Library.localFor(it) != null }
                        when {
                            offlineFavs.isNotEmpty() -> offlineFavs.shuffled()
                            else -> Library.downloaded().map { it.first }.ifEmpty { Library.favorites }.shuffled()
                        }
                    }
                }
                if (tracks.isEmpty()) return@thread

                val items = tracks.map { Playback.QItem(it, Library.localFor(it), it.url) }
                Handler(Looper.getMainLooper()).post {
                    runCatching {
                        Playback.controller(appCtx) { c -> c.volume = 0.05f }
                        Playback.playQueue(appCtx, items, 0, openScreen = false)
                        AuraAlarm.startVolumeRamp(appCtx)
                    }
                }
            } finally {
                runCatching { pending.finish() }
            }
        }
    }
}
