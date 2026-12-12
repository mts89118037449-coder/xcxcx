package com.zagruzchik.app

import android.app.Activity
import android.widget.EditText
import android.widget.LinearLayout
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONObject
import java.net.URL
import java.io.File
import javax.net.ssl.HttpsURLConnection
import kotlin.concurrent.thread

internal object PersonalServer {
    internal fun base(raw:String):String {
        val uri = java.net.URI(raw.trim())
        require(uri.scheme=="https" && !uri.host.isNullOrEmpty() && uri.userInfo==null && uri.query==null && uri.fragment==null)
        return uri.toASCIIString().trimEnd('/')
    }
    internal fun songs(json:String):List<Pair<String,Track>> {
        val response = JSONObject(json).getJSONObject("subsonic-response")
        require(response.optString("status")=="ok")
        val arr = response.optJSONObject("searchResult3")?.optJSONArray("song") ?: return emptyList()
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            o.getString("id") to Track(o.getString("title"),o.optString("artist"),o.optInt("duration"))
        }
    }
    private fun <T> request(url:String, read:(java.io.InputStream)->T):T {
        val conn = URL(url).openConnection() as HttpsURLConnection
        try {
            conn.instanceFollowRedirects=false
            conn.connectTimeout=8000
            conn.readTimeout=20000
            conn.useCaches=false
            check(conn.responseCode==200)
            return conn.inputStream.use(read)
        } finally { conn.disconnect() }
    }
    fun show(a:Activity) {
        val fields = LinearLayout(a).apply { orientation=LinearLayout.VERTICAL; setPadding(a.dp(20),0,a.dp(20),0) }
        fun field(label:String) = EditText(a).apply { hint=label; isSingleLine=true; fields.addView(this) }
        val server=field("https://music.example.org")
        val user=field("Пользователь")
        val password=field("Пароль сервера").apply { inputType=129; isSaveEnabled=false }
        val query=field("Артист или трек")
        MaterialAlertDialogBuilder(a).setTitle("Navidrome / Subsonic")
            .setMessage("Вводите данные только своего сервера. Выбранный файл загрузится в кеш приложения перед воспроизведением. Лимит 100 МиБ.")
            .setView(fields).setNegativeButton("Отмена",null).setPositiveButton("Найти") { _,_ ->
                val host=runCatching { base(server.text.toString()) }.getOrNull()
                val q=query.text.toString().trim()
                if(host==null || q.isEmpty() || user.text.isBlank() || password.text.isBlank()) {
                    a.auraSnack("Проверьте адрес HTTPS и заполните все поля")
                    return@setPositiveButton
                }
                val salt=java.util.UUID.randomUUID().toString().replace("-","")
                val token=java.security.MessageDigest.getInstance("MD5").digest((password.text.toString()+salt).toByteArray()).joinToString("") { "%02x".format(it) }
                password.text.clear()
                val auth="u=${Http.enc(user.text.toString())}&t=$token&s=$salt&v=1.16.1&c=SoundAura&f=json"
                a.auraSnack("Ищу музыку на сервере…")
                thread {
                    val result=runCatching {
                        request("$host/rest/search3.view?$auth&songCount=30&artistCount=0&albumCount=0&query="+Http.enc(q)) {
                            val reader=it.bufferedReader()
                            val raw=buildString {
                                val chars=CharArray(8192)
                                while(true) {
                                    val count=reader.read(chars)
                                    if(count<0) break
                                    require(length+count<=2097152)
                                    append(chars,0,count)
                                }
                            }
                            songs(raw)
                        }
                    }
                    a.runOnUiThread {
                        if (a.isDestroyed || a.isFinishing) return@runOnUiThread
                        val rows=result.getOrNull().orEmpty()
                        if (rows.isEmpty()) a.auraSnack(if (result.isFailure) "Проверьте сервер и доступ к музыке" else "Совпадений нет")
                        else showChoiceSheet(a,"На вашем сервере",rows.map { it.second.title to it.second.artist }) { pos ->
                            val (id,t)=rows[pos]
                            a.auraSnack("Загружаю трек…")
                            thread {
                                val file=runCatching {
                                    val dir=File(a.cacheDir,"server-audio").apply { mkdirs() }
                                    dir.listFiles()?.filter { System.currentTimeMillis()-it.lastModified()>86400000 }?.forEach { it.delete() }
                                    val f=File.createTempFile("track-", ".audio",dir)
                                    try {
                                        request("$host/rest/stream.view?$auth&id="+Http.enc(id)) { input ->
                                            f.outputStream().use { out ->
                                                val buffer=ByteArray(65536)
                                                var total=0
                                                while(true) {
                                                    val n=input.read(buffer)
                                                    if(n<0) break
                                                    total+=n
                                                    require(total<=104857600)
                                                    out.write(buffer,0,n)
                                                }
                                                require(total>1024)
                                            }
                                        }
                                        f
                                    } catch (e:Exception) { f.delete(); throw e }
                                }.getOrNull()
                                a.runOnUiThread {
                                    if (!a.isDestroyed && !a.isFinishing) {
                                        if(file==null) a.auraSnack("Сервер не отдал доступный аудиофайл")
                                        else Playback.playQueue(a,listOf(Playback.QItem(t,SavedFile(android.net.Uri.fromFile(file).toString(),t.label,"audio/*"))),0)
                                    }
                                }
                            }
                        }
                    }
                }
            }.show()
    }
}
