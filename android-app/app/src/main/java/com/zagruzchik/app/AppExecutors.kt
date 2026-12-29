package com.zagruzchik.app

import android.os.Process
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Единые ограниченные демон-пулы приложения (Этап 5):
 * заменяют разрозненные `newCachedThreadPool()` и одноразовые `Thread { ... }.start()`,
 * исключая неконтролируемый рост числа потоков и просадки батареи/памяти.
 */
object AppExecutors {
    private fun daemonFactory(prefix: String, androidPriority: Int): ThreadFactory {
        val seq = AtomicInteger(1)
        return ThreadFactory { r ->
            Thread({
                runCatching { Process.setThreadPriority(androidPriority) }
                r.run()
            }, "$prefix-${seq.getAndIncrement()}").apply {
                isDaemon = true
            }
        }
    }

    /** Дисковые операции, чтение/запись JSON, обслуживание кэша. */
    val io: ExecutorService = ThreadPoolExecutor(
        4,
        8,
        30L,
        TimeUnit.SECONDS,
        LinkedBlockingQueue(128),
        daemonFactory("sa-io", Process.THREAD_PRIORITY_BACKGROUND),
        ThreadPoolExecutor.CallerRunsPolicy(),
    ).apply { allowCoreThreadTimeOut(true) }

    /** Параллельные сетевые запросы поиска, текстов, обложек, диагностики и прокси. */
    val network: ExecutorService = ThreadPoolExecutor(
        16,
        24,
        30L,
        TimeUnit.SECONDS,
        LinkedBlockingQueue(128),
        daemonFactory("sa-net", Process.THREAD_PRIORITY_DEFAULT),
        ThreadPoolExecutor.CallerRunsPolicy(),
    ).apply { allowCoreThreadTimeOut(true) }

    /** Отдельный пул дочерних зондов качества и зеркал: исключает взаимную блокировку с network. */
    val probe: ExecutorService = ThreadPoolExecutor(
        16,
        32,
        30L,
        TimeUnit.SECONDS,
        LinkedBlockingQueue(128),
        daemonFactory("sa-probe", Process.THREAD_PRIORITY_DEFAULT),
        ThreadPoolExecutor.CallerRunsPolicy(),
    ).apply { allowCoreThreadTimeOut(true) }

    /** Вычислительные задачи (анализ звука, пересортировка больших списков, DSP). */
    val compute: ExecutorService = ThreadPoolExecutor(
        2,
        maxOf(2, Runtime.getRuntime().availableProcessors() - 1),
        30L,
        TimeUnit.SECONDS,
        LinkedBlockingQueue(64),
        daemonFactory("sa-cpu", Process.THREAD_PRIORITY_DEFAULT + 1),
        ThreadPoolExecutor.CallerRunsPolicy(),
    ).apply { allowCoreThreadTimeOut(true) }

    /** Отложенные фоновые задачи (без `Thread { Thread.sleep(...) }.start()`). */
    val scheduled: ScheduledExecutorService = Executors.newScheduledThreadPool(
        1,
        daemonFactory("sa-sched", Process.THREAD_PRIORITY_BACKGROUND),
    )
}
