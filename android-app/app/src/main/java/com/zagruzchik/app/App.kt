package com.zagruzchik.app

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.util.Log
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

class App : Application() {

    override fun onCreate() {
        super.onCreate()
        instance = this
        PlaybackReport.install(this)
        AuraTuner.restore(this)
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            private var started = 0
            override fun onActivityStarted(activity: Activity) {
                val wasBg = started == 0
                started++
                isForeground = true
                UiWatchdog.visible(true)
                if (wasBg) PlaybackService.onAppVisibilityChanged(true)
            }
            override fun onActivityStopped(activity: Activity) {
                started = (started - 1).coerceAtLeast(0)
                val nowFg = started > 0
                isForeground = nowFg
                UiWatchdog.visible(nowFg)
                if (!nowFg) {
                    PlaybackService.onAppVisibilityChanged(false)
                    LocalSnapshots.schedule(this@App)
                }
            }
            // Build 257: мы медиаплеер. Кнопки громкости на любом экране
            // крутят медиа, а не звонок (как в Spotify/Apple Music).
            override fun onActivityCreated(activity: Activity, state: Bundle?) {
                activity.volumeControlStream = android.media.AudioManager.STREAM_MUSIC
            }
            override fun onActivityResumed(activity: Activity) {
                activity.volumeControlStream = android.media.AudioManager.STREAM_MUSIC
                AudioFocusGuard.onAppForegrounded()
            }
            override fun onActivityPaused(activity: Activity) {
                PlaybackService.onAppWillPause()
            }
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
        val t0 = android.os.SystemClock.uptimeMillis()
        // Журнал: прошлые запуски без сбоев убираем (в фоне — файл бывает до 400 КБ).
        Thread({
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            AppLog.startSession(runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull())
            Cookies.repair(this)
        }, "journal").start()
        // Material You: на Android 12+ цвета приложения подстраиваются под обои.
        // Свои фирменные цвета SoundAura (фиолетово-розовая аура), а не цвета обоев.
        androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(Settings.theme(this).mode)
        Notifications.createChannels(this)
        MiniBar.install(this)
        Jobs.init(this)
        Library.init(this)
        Library.listen { AuraWidgetProvider.refreshLike(this); LocalSnapshots.schedule(this) }
        History.init(this)
        Taste.init(this)
        RecoAdapt.init(this) // память стратегий рекомендаций между запусками
        News.init(this)
        LocalSnapshots.schedule(this)
        SoundJobs.schedule(this)
        // Всё, что не нужно в первую секунду, — не в главном потоке: окно открывается быстрее.
        Thread({
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND) // окно — первым
            // Индексы памяти прослушанного и начал песен читаются с диска — не в главном потоке.
            MediaCache.init(this@App)
            HeadCache.init(this@App) // начала песен для мгновенного старта
            Tags.init(this)
            runCatching { Telegram.start(this) } // если аккаунт Telegram уже подключён — поднимаем его (нативная библиотека)
            runCatching { VkSource.init(this) } // сессия ВК — просто настройки, поднимается мгновенно
            AuraDay.prepare(this@App, delayMs = 1_500L) // прогреваем горячую колоду «Моя AURA» для мгновенного старта
            Shortcuts.publish(this)
        }, "startup").apply { priority = Thread.NORM_PRIORITY - 1 }.start()
        UiWatchdog.start()     // зависания интерфейса — в журнал, с местом в коде
        val startMs = android.os.SystemClock.uptimeMillis() - t0
        Thread { Thread.sleep(1500); AppLog.add("ЗАПУСК ПРИЛОЖЕНИЯ: подготовка ${startMs} мс") }.start()
        // Первый запуск распаковывает Python и ffmpeg — делаем это в фоне.
        thread(name = "ytdl-init") {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND) // окно и звук — первыми
            try {
                YoutubeDL.getInstance().init(this)
                FFmpeg.getInstance().init(this)
            } catch (t: Throwable) {
                Log.e(TAG, "init failed", t)
                initError = t
            }
            // Движок доступен сразу; обновление — потом и отдельно (раньше всё ждало его и могло зависнуть).
            ready.countDown()
            if (initError == null) {
                LibrarySync.start(this) // «Медиатека на телефоне», если включена
            }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Памяти мало — первыми отдаём кэши обложек, они легко перекачаются.
        if (level >= TRIM_MEMORY_RUNNING_LOW) { Images.trimMemory(); Covers.trimMemory() }
    }

    companion object {
        lateinit var instance: App
            private set

        @Volatile var isForeground: Boolean = false
            private set

        private const val TAG = "Zagruzchik"
        private val ready = CountDownLatch(1)
        @Volatile private var initError: Throwable? = null

        /** То же, но без ошибки: null, если движок не запустился. */
        fun awaitReadyOrNull(): Unit? = runCatching { awaitReady() }.getOrNull()

        fun awaitReady() {
            ready.await()
            initError?.let { throw IllegalStateException("Не удалось запустить движок: ${it.message}", it) }
        }
    }
}
