package com.zagruzchik.app

import android.app.Activity
import android.content.Context
import java.io.File
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

internal object LocalSnapshots {
    private val io = ScheduledThreadPoolExecutor(1).apply { removeOnCancelPolicy = true }
    private var pending: java.util.concurrent.Future<*>? = null
    private fun dir(ctx: Context) = File(ctx.noBackupFilesDir, "profile-history")
    private fun list(ctx: Context) = dir(ctx).listFiles().orEmpty()
        .filter { it.name.matches(Regex("[0-9]+[.]json")) }.sortedByDescending { it.nameWithoutExtension.toLong() }

    @Synchronized fun schedule(ctx: Context) {
        val app = ctx.applicationContext
        pending?.cancel(false)
        pending = io.schedule({
            runCatching { save(app) }.onFailure {
                AppLog.add("ОШИБКА автокопии профиля · " + it.javaClass.simpleName)
            }
        }, 5, TimeUnit.SECONDS)
    }

    internal fun retain(times: List<Long>): Set<Long> {
        val sorted = times.distinct().sortedDescending()
        return (sorted.take(2) + sorted.distinctBy { it / 86400000L }.take(3)).toSet()
    }

    private fun save(ctx: Context) {
        val files = list(ctx)
        val data = synchronized(ProfileBackup) { ProfileBackup.export(ctx).toByteArray() }
        ProfileBackup.preview(data)
        if (files.firstOrNull()?.let { it.length() == data.size.toLong() && it.readBytes().contentEquals(data) } == true) return
        val time = maxOf(System.currentTimeMillis(), (files.firstOrNull()?.nameWithoutExtension?.toLong() ?: 0L) + 1)
        val folder = dir(ctx)
        folder.mkdirs()
        val tmp = File(folder, "writing.tmp")
        try {
            tmp.outputStream().use { it.write(data); it.fd.sync() }
            check(tmp.readBytes().contentEquals(data))
            check(tmp.renameTo(File(folder, "$time.json")))
        } finally { tmp.delete() }
        val keep = retain(files.map { it.nameWithoutExtension.toLong() } + time)
        files.filter { it.nameWithoutExtension.toLong() !in keep }.forEach { it.delete() }
    }

    fun show(a: Activity, restored: () -> Unit) {
        io.execute {
            val files = list(a)
            val fmt = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.MEDIUM)
            val rows = files.map { file ->
                fmt.format(java.util.Date(file.lastModified())) to runCatching {
                    ProfileBackup.preview(file.readBytes())
                }.getOrDefault("Повреждённая копия")
            }
            a.runOnUiThread {
                if (a.isDestroyed || a.isFinishing) return@runOnUiThread
                if (rows.isEmpty()) { a.auraSnack("Копий пока нет"); schedule(a); return@runOnUiThread }
                showChoiceSheet(a, "Автокопии на этом устройстве", rows) { index ->
                    val chosen = files[index]
                    com.google.android.material.dialog.MaterialAlertDialogBuilder(a)
                        .setTitle("Восстановить профиль?")
                        .setMessage(rows[index].second + "\n\nМедиатеки объединятся. Настройки из копии заменят текущие. Перед восстановлением сохраним текущий профиль.")
                        .setNegativeButton("Отмена", null)
                        .setPositiveButton("Восстановить") { _, _ ->
                            io.execute {
                                val result = runCatching { chosen.inputStream().use { ProfileBackup.restore(a.applicationContext, it) } }
                                a.runOnUiThread done@{
                                    if (a.isDestroyed || a.isFinishing) return@done
                                    result.onSuccess { restored(); a.auraSnack("Профиль восстановлен") }
                                        .onFailure { a.auraSnack("Копия недоступна. Выберите другую дату") }
                                }
                            }
                        }.show()
                }
            }
        }
    }
}
