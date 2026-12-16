package com.zagruzchik.app

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.FileProvider
import org.json.JSONArray
import java.io.File
import java.net.URL
import java.security.MessageDigest
import kotlin.concurrent.thread

object ReleaseCheck {
    const val repo = "mts89118037449-coder/xcxcx"
    data class Asset(val name:String, val url:String, val digest:String, val size:Long, val notes:String)

    internal fun releases(json: JSONArray, beta: Boolean): List<Asset> = buildList {
        for (i in 0 until json.length()) {
            val r = json.getJSONObject(i)
            if (r.optBoolean("draft") || (!beta && r.optBoolean("prerelease"))) continue
            val tag=r.optString("tag_name")
            if(!tag.matches(Regex("soundaura-[0-9]+([.][0-9]+){1,2}(-[a-z0-9.]+)*",RegexOption.IGNORE_CASE))) continue
            val assets = r.optJSONArray("assets") ?: continue
            for (j in 0 until assets.length()) {
                val f = assets.getJSONObject(j)
                val url = f.optString("browser_download_url")
                val prefix="https://github.com/$repo/releases/download/$tag/"
                if(!url.startsWith(prefix) || !url.removePrefix(prefix).matches(Regex("SoundAura(-[a-z0-9.-]+)?[.]apk",RegexOption.IGNORE_CASE))) continue
                val hash = f.optString("digest").removePrefix("sha256:")
                if (!hash.matches(Regex("[a-fA-F0-9]{64}")) || f.optLong("size") !in 1L..400000000L) continue
                add(Asset(r.optString("tag_name"),url,hash,f.getLong("size"),r.optString("body").take(320)))
                break
            }
        }
    }

    internal fun newer(assets: List<Asset>, installed: Long): List<Asset> {
        fun build(asset: Asset) = Regex("-([0-9]{3,})(?:-fix)?[.]apk$", RegexOption.IGNORE_CASE)
            .find(asset.url)?.groupValues?.get(1)?.toLongOrNull()
        return assets.filter { (build(it) ?: Long.MAX_VALUE) > installed }
            .sortedByDescending { build(it) ?: 0L }
    }

    fun show(a:Activity) {
        val p = a.getSharedPreferences("releases",0)
        val beta = p.getBoolean("beta",false)
        showChoiceSheet(a,"Обновления",listOf(
            "Проверить GitHub Releases" to "Скачать с проверкой подписи и SHA-256",
            "Канал обновлений" to if (beta) "Включая тестовые" else "Стабильный",
            "История версий" to "Примечания к выпускам на GitHub",
            "Вернуть резервную копию" to "Объединить с текущей медиатекой"
        )) { i ->
            when(i) {
                0 -> {
                    a.auraSnack("Проверяю выпуски…")
                    thread {
                        val result = runCatching { releases(JSONArray(Http.get("https://api.github.com/repos/$repo/releases?per_page=20",timeoutMs=8000)),beta) }
                        a.runOnUiThread {
                            if (a.isDestroyed || a.isFinishing) return@runOnUiThread
                            val installed = a.packageManager.getPackageInfo(a.packageName, 0)
                            val items = newer(result.getOrNull().orEmpty(),
                                if (Build.VERSION.SDK_INT >= 28) installed.longVersionCode else installed.versionCode.toLong())
                            if (items.isEmpty()) a.auraSnack(if(result.isFailure) "GitHub не ответил" else "В этом канале нет подходящих новых APK")
                            else showChoiceSheet(a,"Выпуски · проверка перед установкой",items.map { it.name to (it.size/1048576).toString()+" МБ · "+it.notes }) { download(a,items[it]) }
                        }
                    }
                }
                1 -> { p.edit().putBoolean("beta",!beta).apply(); show(a) }
                2 -> runCatching { a.startActivity(Intent(Intent.ACTION_VIEW,android.net.Uri.parse("https://github.com/$repo/releases"))) }
                else -> {
                    val f = File(a.filesDir,"before-update.json")
                    if (!f.exists()) a.auraSnack("Копия появится перед обновлением") else
                    showChoiceSheet(a,"Восстановление",listOf("Восстановить профиль" to "Объединить медиатеку и вернуть сохранённые настройки")) {
                        thread {
                            val ok = runCatching { f.inputStream().use { ProfileBackup.restore(a,it) } }.isSuccess
                            a.runOnUiThread { a.auraSnack(if(ok) "Профиль восстановлен" else "Не удалось прочитать копию") }
                        }
                    }
                }
            }
        }
    }

    private val busy = java.util.concurrent.atomic.AtomicBoolean()
    @Suppress("DEPRECATION")
    private fun download(a:Activity, file:Asset) {
        if (!busy.compareAndSet(false,true)) { a.auraSnack("Загрузка уже идёт"); return }
        val bar = android.widget.ProgressBar(a,null,android.R.attr.progressBarStyleHorizontal)
        val cancel = java.util.concurrent.atomic.AtomicBoolean()
        val dlg = com.google.android.material.dialog.MaterialAlertDialogBuilder(a).setTitle("Загрузка APK").setView(bar)
            .setNegativeButton("Отмена") { _,_ -> cancel.set(true) }.setOnCancelListener { cancel.set(true) }.show()
        thread {
            val temp = File(a.cacheDir,"release-pending.apk")
            val result = runCatching {
                val md = MessageDigest.getInstance("SHA-256")
                val conn = URL(file.url).openConnection().apply { connectTimeout=10000; readTimeout=15000 }
                var bytes = 0L
                var percent = -1
                conn.getInputStream().use { input -> temp.outputStream().use { out ->
                    val buf = ByteArray(65536)
                    while (true) {
                        check(!cancel.get())
                        val n = input.read(buf)
                        if (n<0) break
                        bytes += n
                        check(bytes<=file.size)
                        out.write(buf,0,n)
                        md.update(buf,0,n)
                        val next = (100*bytes/file.size).toInt()
                        if (next != percent) { percent=next; a.runOnUiThread { bar.progress=next } }
                    }
                } }
                require(bytes==file.size && md.digest().joinToString("") { "%02x".format(it) }.equals(file.digest,true)) { "Контрольная сумма не совпадает" }
                val pm = a.packageManager
                val installed = pm.getPackageInfo(a.packageName,PackageManager.GET_SIGNATURES)
                val apk = requireNotNull(pm.getPackageArchiveInfo(temp.path,PackageManager.GET_SIGNATURES)) { "Файл APK не распознан" }
                require(apk.packageName==a.packageName && !apk.signatures.isNullOrEmpty() && apk.signatures?.toSet()==installed.signatures?.toSet()) { "Подпись приложения не совпадает" }
                fun code(p:android.content.pm.PackageInfo) = if(Build.VERSION.SDK_INT>=28) p.longVersionCode else p.versionCode.toLong()
                require(code(apk)>code(installed)) { "Этот выпуск не новее установленного" }
                check(!cancel.get())
                val update = File(a.cacheDir,"share/update.apk")
                update.parentFile?.mkdirs()
                check(temp.renameTo(update))
                val backup = android.util.AtomicFile(File(a.filesDir,"before-update.json"))
                val data = ProfileBackup.export(a).toByteArray()
                val stream = backup.startWrite()
                try { stream.write(data); backup.finishWrite(stream) }
                catch(e:Exception) { backup.failWrite(stream); throw e }
                FileProvider.getUriForFile(a,a.packageName+".files",update)
            }
            temp.delete()
            busy.set(false)
            a.runOnUiThread {
                if (a.isFinishing || a.isDestroyed) return@runOnUiThread
                dlg.dismiss()
                if (cancel.get()) return@runOnUiThread
                val uri = result.getOrNull()
                if (uri==null) a.auraSnack((result.exceptionOrNull() as? IllegalArgumentException)?.message ?: "Не удалось подготовить обновление")
                else showChoiceSheet(a,"Подпись проверена",listOf("Открыть APK" to "Резервная копия создана. Установку подтвердит Android")) {
                    runCatching { a.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri,"application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
                        .onFailure { a.auraSnack("Установщик недоступен") }
                }
            }
        }
    }
}
