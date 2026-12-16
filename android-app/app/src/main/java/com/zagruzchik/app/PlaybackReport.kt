package com.zagruzchik.app

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import java.io.File

internal object PlaybackReport {
    private const val NAME = "last-failure.txt"
    private var shown = false
    @Volatile private var stage = "startup"

    enum class Stage { OPEN_PLAYER, RESOLVE, PREPARE, PLAYING, PAUSE }
    fun mark(value: Stage) { stage = value.name }

    // Never include messages, paths, URLs, queue contents or account identifiers.
    fun describe(error: Throwable): String = buildString {
        var cause: Throwable? = error
        repeat(5) {
            val current = cause ?: return@buildString
            appendLine(current.javaClass.name)
            val frames = current.stackTrace
            (frames.take(6) + frames.filter { it.className.startsWith("com.zagruzchik.app.") }.take(6))
                .distinct().forEach { appendLine("${it.className}.${it.methodName}:${it.lineNumber}") }
            cause = current.cause
        }
    }.take(6000)

    fun install(app: Context) {
        val previous = Thread.getDefaultUncaughtExceptionHandler() ?: return
        val file = File(app.noBackupFilesDir, NAME)
        val version = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull()
        Thread.setDefaultUncaughtExceptionHandler { thread, failure ->
            try {
                runCatching {
                    file.writeText("SoundAura $version / API ${android.os.Build.VERSION.SDK_INT} / $stage\n" + describe(failure))
                }
            } finally {
                previous.uncaughtException(thread, failure)
            }
        }
    }

    fun offer(activity: Activity) {
        if (shown || activity.isFinishing || activity.isDestroyed) return
        val file = File(activity.noBackupFilesDir, NAME)
        val report = runCatching { if (file.isFile) file.readText() else null }.getOrNull() ?: return
        shown = true
        android.app.AlertDialog.Builder(activity)
            .setTitle("При прошлом запуске произошёл сбой")
            .setMessage("Можно скопировать технический отчёт. В нём есть версии приложения и Android, тип ошибки и строки кода. Он никуда не отправляется автоматически.")
            .setPositiveButton("Скопировать") { _, _ ->
                activity.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("SoundAura", report))
                file.delete()
            }
            .setNegativeButton("Удалить отчёт") { _, _ -> file.delete() }
            .show()
    }
}
