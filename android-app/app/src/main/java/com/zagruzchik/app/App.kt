package com.zagruzchik.app

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.util.Log
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class App : Application() {

    override fun onCreate() {
        super.onCreate()
        instance = this
        // Нефатальный StrictMode только в debug-сборках: логирует случайный I/O и сеть на main-thread.
        if ((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            android.os.StrictMode.setThreadPolicy(
                android.os.StrictMode.ThreadPolicy.Builder()
                    .detectDiskReads()
                    .detectDiskWrites()
                    .detectNetwork()
                    .penaltyLog()
                    .build()
            )
        }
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
        // Журнал: прошлые запуски без сбоев убираем в общем IO-пуле.
        AppExecutors.io.execute {
            AppLog.startSession(runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull())
            Cookies.repair(this)
        }
        // Material You: на Android 12+ цвета приложения подстраиваются под обои.
        // Свои фирменные цвета SoundAura (фиолетово-розовая аура), а не цвета обоев.
        androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(Settings.theme(this).mode)
        Notifications.createChannels(this)
        MiniBar.install(this)
        Jobs.init(this)
        Library.init(this)
        Library.listen { AuraWidgetProvider.refreshLike(this); LocalSnapshots.schedule(this) }
        // Zero-IO старт: History, Taste и News читаются с диска асинхронно в AppExecutors.io.
        History.initAsync(this)
        Taste.initAsync(this)
        RecoAdapt.init(this) // память стратегий рекомендаций между запусками
        LocalSnapshots.schedule(this)
        SoundJobs.schedule(this)
        // Индексы кэша прослушанного и начал песен грузим отдельным быстрым IO-заданием раньше News/Telegram.
        AppExecutors.io.execute {
            runCatching { MediaCache.init(this@App) }
            runCatching { HeadCache.init(this@App) }
        }
        AppExecutors.io.execute {
            runCatching { News.init(this@App) }
            Tags.init(this)
            // Ленивый TDLib: поднимаем только если пользователь уже задал ключи Telegram.
            if (Telegram.hasKeys(this@App)) {
                runCatching { Telegram.start(this@App) }
            }
            runCatching { VkSource.init(this) } // сессия ВК — просто настройки, поднимается мгновенно
            AuraDay.prepare(this@App, delayMs = 1_500L) // прогреваем горячую колоду «Моя AURA» для мгновенного старта
            Shortcuts.publish(this)
        }
        UiWatchdog.start()     // зависания интерфейса — в журнал, с местом в коде
        val startMs = android.os.SystemClock.uptimeMillis() - t0
        AppExecutors.scheduled.schedule({ AppLog.add("ЗАПУСК ПРИЛОЖЕНИЯ: подготовка ${startMs} мс") }, 1500L, TimeUnit.MILLISECONDS)
        // Ленивый yt-dlp/FFmpeg: при обычном старте не распаковывается; греем сразу лишь при включённой синхронизации.
        if (Settings.sync(this) != Settings.Sync.OFF) {
            ensureEngineStarted()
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
        private val engineStarted = AtomicBoolean(false)
        @Volatile private var initError: Throwable? = null

        /** Ленивый запуск YoutubeDL и FFmpeg — выполняется ровно один раз по первому требованию. */
        fun ensureEngineStarted() {
            if (!engineStarted.compareAndSet(false, true)) return
            val app = instance
            AppExecutors.io.execute {
                try {
                    YoutubeDL.getInstance().init(app)
                    FFmpeg.getInstance().init(app)
                } catch (t: Throwable) {
                    Log.e(TAG, "init failed", t)
                    initError = t
                }
                ready.countDown()
                if (initError == null) {
                    LibrarySync.start(app) // «Медиатека на телефоне», если включена
                }
            }
        }

        /** То же, но без ошибки: null, если движок не запустился. */
        fun awaitReadyOrNull(): Unit? = runCatching { awaitReady() }.getOrNull()

        fun awaitReady() {
            ensureEngineStarted()
            ready.await()
            initError?.let { throw IllegalStateException("Не удалось запустить движок: ${it.message}", it) }
        }
    }
}
