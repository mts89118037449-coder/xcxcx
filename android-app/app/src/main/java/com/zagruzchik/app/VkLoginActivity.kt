package com.zagruzchik.app

import android.app.Activity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast

/**
 * Вход в ВК через нативный VK Android API, встроенный браузер (m.vk.ru / OAuth) или внешний браузер.
 * Приложение сохраняет только токен доступа (или куки сессии), пароль не сохраняется.
 */
class VkLoginActivity : Activity() {

    private lateinit var status: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var mirrorBtn: Button
    private lateinit var out: Button
    private lateinit var libraryButton: Button
    private lateinit var checkAudio: Button
    private var checkingAudio = false
    private var audioResult: String? = null
    private var web: WebView? = null
    private var useMirror = false

    private fun styledButton(label: String, accent: Boolean = false, onClick: Button.() -> Unit): Button =
        Button(this).apply {
            text = label
            textSize = 14f
            typeface = androidx.core.content.res.ResourcesCompat.getFont(context, R.font.onest_medium)
            isAllCaps = false
            setTextColor(Color.WHITE)
            minHeight = 0
            minimumHeight = dp(48)
            setPadding(dp(10), dp(9), dp(10), dp(9))
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                if (accent) {
                    setColor(Color.parseColor("#7C4DFF"))
                } else {
                    setColor(Color.parseColor("#26262E"))
                    setStroke(dp(1), Color.parseColor("#383844"))
                }
            }
            setOnClickListener { onClick() }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        VkSource.init(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(if (AmoledTheme.isEnabled(context)) Color.BLACK else 0xFF08070E.toInt())
        }
        root.addView(TextView(this).apply {
            text = "Музыка ВК"
            textSize = 24f
            setTextColor(Color.WHITE)
            typeface = androidx.core.content.res.ResourcesCompat.getFont(context, R.font.onest_semibold)
            setPadding(dp(18), dp(16), dp(18), 0)
        })
        status = TextView(this).apply {
            typeface = androidx.core.content.res.ResourcesCompat.getFont(context, R.font.onest_regular)
            textSize = 14f; setTextColor(Color.WHITE)
            setPadding(dp(16), dp(14), dp(16), dp(6))
            setLineSpacing(dp(2).toFloat(), 1f)
        }
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            isIndeterminate = false
            visibility = View.GONE
        }
        val vkApiBtn = styledButton("Вход через ВК", accent = true) {
            web?.visibility = View.VISIBLE
            web?.post { web?.requestRectangleOnScreen(android.graphics.Rect(0, 0, dp(100), dp(260))) }
            web?.loadUrl(currentOAuthUrl())
        }
        val siteBtn = styledButton("Сайт m.vk.ru") {
            progressBar.isIndeterminate = false
            progressBar.visibility = View.VISIBLE
            progressBar.progress = 10
            web?.visibility = View.VISIBLE
            web?.post { web?.requestRectangleOnScreen(android.graphics.Rect(0, 0, dp(100), dp(260))) }
            web?.loadUrl("https://m.vk.ru/")
        }
        mirrorBtn = styledButton("Зеркало vk.ru") {
            useMirror = !useMirror
            text = if (useMirror) "Основной vk.com" else "Зеркало vk.ru"
            progressBar.isIndeterminate = false
            progressBar.visibility = View.VISIBLE
            render()
            web?.visibility = View.VISIBLE
            web?.post { web?.requestRectangleOnScreen(android.graphics.Rect(0, 0, dp(100), dp(260))) }
            web?.loadUrl(currentOAuthUrl())
        }
        val browserBtn = styledButton("Через браузер") {
            runCatching {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(currentOAuthUrl())))
            }.onFailure {
                Toast.makeText(this@VkLoginActivity, "Не удалось открыть браузер", Toast.LENGTH_SHORT).show()
            }
        }
        val pasteBtn = styledButton("Вставить ссылку") {
            showPasteDialog()
        }
        val rowWeightLp = {
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(4); marginEnd = dp(4)
            }
        }
        val primaryRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(10), dp(6), dp(10), dp(4))
            addView(vkApiBtn, rowWeightLp())
            addView(siteBtn, rowWeightLp())
        }
        val actionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(2), dp(10), dp(8))
            listOf(mirrorBtn, browserBtn, pasteBtn).forEach { button ->
                addView(button, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(4), dp(5), dp(4), 0) })
            }
        }
        out = styledButton("Выйти из ВК") {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
            VkSource.logout()
            finish()
        }.apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(dp(14), dp(8), dp(14), dp(12))
            }
        }
        checkAudio = styledButton("Проверить трек ВК") { showAudioCheck() }.apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(dp(14), dp(4), dp(14), dp(4))
            }
        }
        val webView = WebView(this).apply {
            visibility = View.GONE
            setBackgroundColor(if (AmoledTheme.isEnabled(context)) Color.BLACK else 0xFF08070E.toInt())
            alpha = 0f
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                javaScriptCanOpenWindowsAutomatically = true
                useWideViewPort = true
                loadWithOverviewMode = true
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                userAgentString = UA
            }
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    progressBar.progress = newProgress
                    if (newProgress >= 100) progressBar.visibility = View.GONE
                }
            }
            webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    progressBar.isIndeterminate = false
                    progressBar.visibility = View.VISIBLE
                    progressBar.progress = 10
                }

                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val url = request.url.toString()
                    if (handleOAuthUrl(url, view)) return true
                    val lower = url.lowercase()
                    if (!lower.startsWith("http://") && !lower.startsWith("https://")) return true
                    return false
                }

                override fun onPageCommitVisible(view: WebView, url: String) {
                    view.animate().alpha(1f).setDuration(180).start()
                }
                override fun onPageFinished(view: WebView, url: String) {
                    if (view.alpha == 0f) view.alpha = 1f
                    progressBar.visibility = View.GONE
                    if (!handleOAuthUrl(url, view)) checkLogin(view)
                }

                override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                    if (request?.isForMainFrame != true) return
                    progressBar.visibility = View.GONE
                    val desc = error?.description?.toString()?.takeIf { it.isNotBlank() } ?: "сеть/VPN недоступны"
                    status.text = "Ошибка загрузки (${error?.errorCode ?: -1}): $desc\nПопробуйте «Вход через ВК», «Сайт m.vk.ru» или «Зеркало vk.ru»."
                }

                override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, errorResponse: WebResourceResponse?) {
                    if (request?.isForMainFrame != true) return
                    val code = errorResponse?.statusCode ?: return
                    if (code < 400) return
                    progressBar.visibility = View.GONE
                    status.text = "Ошибка HTTP $code: ${errorResponse.reasonPhrase.orEmpty()}\nПопробуйте «Вход через ВК», «Сайт m.vk.ru» или «Зеркало vk.ru»."
                }
            }
        }
        web = webView
        root.addView(status, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(progressBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)))
        val options = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        root.addView(styledButton("Способы входа  ⌄") {
            options.visibility = if (options.visibility == View.GONE) View.VISIBLE else View.GONE
            text = if (options.visibility == View.VISIBLE) "Скрыть способы входа" else "Способы входа  ⌄"
            if (options.visibility == View.GONE) { web?.visibility = View.GONE; progressBar.visibility = View.GONE }
        }, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(14), dp(8), dp(14), dp(4)) })
        root.addView(options)
        options.addView(primaryRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        options.addView(actionsRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        libraryButton = styledButton("Мои треки ВК", accent = true) { showLibrary() }
        root.addView(libraryButton, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(14), dp(4), dp(14), 0) })
        root.addView(checkAudio)
        root.addView(styledButton("Открыть музыку на сайте ВК") {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://vk.ru/audio"))) }
                .onFailure { status.text = "Браузер недоступен" }
        }, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(14), dp(4), dp(14), dp(4)) })
        root.addView(styledButton("Добавить список песен") { importSongs() },
            LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(14), dp(4), dp(14), dp(4)) })
        root.addView(webView, LinearLayout.LayoutParams(-1, dp(480)))
        root.addView(out, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        setContentView(android.widget.ScrollView(this).apply {
            isFillViewport = true
            addView(root)
        })
        render()
        if (VkSource.loggedIn) showLibrary(false) else options.visibility = View.VISIBLE
    }

    private fun currentOAuthUrl(): String = if (useMirror) OAUTH_URL_MIRROR else OAUTH_URL

    private fun showPasteDialog() {
        val input = EditText(this).apply {
            hint = "https://oauth.vk.com/blank.html#access_token=... или токен"
            setSingleLine(false)
            maxLines = 4
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Вставить ссылку или токен")
            .setMessage("После входа в браузере скопируйте адресную строку (blank.html#access_token=...) и вставьте сюда:")
            .setView(input)
            .setPositiveButton("Сохранить") { _, _ ->
                val raw = input.text?.toString()?.trim().orEmpty()
                val parsed = VkSource.parseOAuthRedirect(raw)
                    ?: raw.takeIf { it.isNotBlank() && !it.contains(' ') && !it.contains("://") && !it.contains("error=") }?.let { it to 0L }
                if (parsed == null) {
                    Toast.makeText(this, "Не найден access_token в ссылке", Toast.LENGTH_SHORT).show()
                } else {
                    VkSource.saveToken(parsed.first, parsed.second)
                    render()
                    if (VkSource.userId == 0L) {
                        Thread {
                            runCatching { VkSource.ensureUserId() }
                            runOnUiThread { render() }
                        }.start()
                    }
                    Toast.makeText(this, "Токен ВК сохранён", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun handleOAuthUrl(url: String, view: WebView? = web): Boolean {
        val uri = Uri.parse(url)
        if (uri.scheme != "https" || uri.host !in setOf("oauth.vk.com", "oauth.vk.ru") || uri.path != "/blank.html") return false
        val parsed = VkSource.parseOAuthRedirect(url) ?: return false
        VkSource.saveToken(parsed.first, parsed.second)
        view?.visibility = View.GONE
        view?.let { checkLogin(it) }
        render()
        if (::libraryButton.isInitialized) showLibrary(false)
        return true
    }

    private fun checkLogin(web: WebView) {
        val cm = CookieManager.getInstance()
        val sid = cm.getCookie("https://m.vk.ru")?.contains("remixsid") == true ||
            cm.getCookie("https://vk.ru")?.contains("remixsid") == true
        if (!sid) return
        VkSource.saveCookies(cm)
        // ВК привязывает сессию к браузеру: запоминаем UA браузера, запросы пойдут с ним же.
        VkSource.saveUa(web.settings.userAgentString)
        cm.flush()
        render()
        // id аккаунта — в фоне, страницу не держим
        Thread {
            runCatching { VkSource.ensureUserId() }
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    render()
                    if (audioResult == null && ::libraryButton.isInitialized) showLibrary(false)
                }
            }
        }.start()
    }

    private fun render() {
        if (VkSource.loggedIn) {
            val mode = when {
                VkSource.isApiUsable && VkSource.tokenType == VkSource.TOKEN_TYPE_VK_ANDROID -> "VK Android API"
                VkSource.isApiUsable -> "Kate API"
                else -> "Web"
            }
            status.text = "Вход выполнен · $mode" +
                "\n" + (audioResult ?: "Доступ к музыке ещё не проверен.")
            out.visibility = View.VISIBLE
        } else {
            status.text = "Войдите на странице ВК. Доступ к личной музыке зависит от разрешений сервиса."
            out.visibility = View.GONE
        }
        if (::libraryButton.isInitialized) {
            libraryButton.visibility = if (VkSource.loggedIn) View.VISIBLE else View.GONE
            libraryButton.isEnabled = !checkingAudio
        }
        checkAudio.visibility = if (VkSource.loggedIn || audioResult != null) View.VISIBLE else View.GONE
        checkAudio.isEnabled = !checkingAudio && VkSource.loggedIn
        if (!VkSource.loggedIn && !audioResult.isNullOrBlank()) {
            status.append("\n" + audioResult.orEmpty())
        }
    }

    private fun showAudioCheck() {
        val field = EditText(this).apply {
            hint = "Исполнитель и название"
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        val form = LinearLayout(this).apply {
            setPadding(dp(22), dp(8), dp(22), 0)
            addView(field, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Проверить трек ВК")
            .setView(form)
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Проверить") { _, _ ->
                field.text.toString().trim().takeIf { it.isNotBlank() }?.let(::checkVkAudio)
            }
            .show()
    }

    private fun importSongs() {
        val field = android.widget.EditText(this).apply {
            hint = "Исполнитель — Название"
            minLines = 4
            maxLines = 9
        }
        MaterialAlertDialogBuilder(this).setTitle("По одной песне в строке")
            .setView(field).setNegativeButton("Отмена", null)
            .setPositiveButton("Открыть список") { _, _ ->
                val tracks = parseSongs(field.text.toString())
                if (tracks.isEmpty()) {
                    audioResult = "Нужен список в формате «Исполнитель — Название»"
                    render()
                } else MaterialAlertDialogBuilder(this).setTitle("Поиск в доступных источниках")
                    .setItems(tracks.map { it.label }.toTypedArray()) { _, i ->
                        Playback.playQueue(this, tracks.map { Playback.QItem(it, Library.localFor(it)) }, i)
                    }.setNegativeButton("Закрыть", null).show()
            }.show()
    }

    private fun showLibrary(open: Boolean = true) {
        if (checkingAudio) return
        checkingAudio = true
        audioResult = "Загружаю личные аудиозаписи…"
        render()
        val account = VkSource.userId
        Thread {
            val result = runCatching { VkSource.myTracks() }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                checkingAudio = false
                if (!VkSource.loggedIn || (account != 0L && account != VkSource.userId)) {
                    audioResult = "Профиль изменился. Откройте музыку заново."
                    render()
                    return@runOnUiThread
                }
                val items = result.getOrNull().orEmpty()
                audioResult = when {
                    result.isFailure -> {
                        val reason = (result.exceptionOrNull() as? UserError)?.message
                        if (reason?.contains("(код 3)") == true)
                            "Личная музыка через этот API недоступна (код 3). Вход сохранён. Откройте сайт ВК или добавьте список песен."
                        else reason ?: "Не удалось получить ответ ВК."
                    }
                    items.isEmpty() -> "ВК сообщил, что личная коллекция пуста."
                    else -> "ВК вернул треков · ${items.size}"
                }
                render()
                if (items.isEmpty() || !open) return@runOnUiThread
                MaterialAlertDialogBuilder(this)
                    .setTitle("Мои треки ВК")
                    .setItems(items.map { "${it.artist} — ${it.title}" }.toTypedArray()) { _, index ->
                        val item = items[index]
                        val track = Track(item.title, item.artist, item.durationSec, cover = item.cover)
                        checkingAudio = true
                        audioResult = "Проверяю запись…"
                        render()
                        Thread {
                            val stream = runCatching { VkSource.streamOf(track, listOf(item))?.second?.takeIf { Http.canReadAudio(it.url) } }.getOrNull()
                            runOnUiThread play@{
                                if (isFinishing || isDestroyed) return@play
                                checkingAudio = false
                                if (!VkSource.loggedIn || (account != 0L && account != VkSource.userId)) { render(); return@play }
                                audioResult = if (stream != null) "Воспроизведение из ВК" else "ВК не отдал звук. Ищу трек в других источниках."
                                render()
                                Playback.playQueue(this, listOf(Playback.QItem(track, directUrl = stream?.url, directSource = stream?.source)), 0)
                            }
                        }.start()
                    }.setNegativeButton("Закрыть", null).show()
            }
        }.start()
    }

    private fun checkVkAudio(query: String) {
        if (checkingAudio) return
        if (!VkSource.available) {
            audioResult = "ВК временно приостановил запросы к музыке. Повторите проверку позже."
            render()
            return
        }
        checkingAudio = true
        audioResult = "Проверяю поиск и загрузку аудио…"
        render()
        Thread {
            val result = runCatching {
                val found = VkSource.search(query)
                if (found.isEmpty()) return@runCatching "ВК не вернул треки по этому запросу." to null
                for (candidate in found.take(3)) {
                    val track = Track(candidate.title, candidate.artist, candidate.durationSec, cover = candidate.cover)
                    val stream = VkSource.streamOf(track, listOf(candidate))?.second ?: continue
                    if (Http.canReadAudio(stream.url)) {
                        val message = "Аудио доступно: ${track.label}"
                        return@runCatching message to Playback.QItem(track, directUrl = stream.url, directSource = stream.source)
                    }
                }
                "ВК нашёл записи, но проверенные ссылки не отдали аудио." to null
            }.getOrElse { error ->
                ((error as? UserError)?.message ?: "ВК не ответил на проверку музыки.") to null
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                checkingAudio = false
                audioResult = result.first
                render()
                result.second?.let { item ->
                    MaterialAlertDialogBuilder(this)
                        .setTitle("Трек из ВК")
                        .setMessage(result.first)
                        .setNegativeButton("Закрыть", null)
                        .setPositiveButton("Включить") { _, _ -> Playback.playQueue(this, listOf(item), 0) }
                        .show()
                }
            }
        }.start()
    }

    override fun onDestroy() {
        (web?.parent as? ViewGroup)?.removeView(web)
        web?.destroy()
        web = null
        super.onDestroy()
    }

    companion object {
        private const val UA = "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
        private const val OAUTH_URL = "https://oauth.vk.com/authorize?client_id=2685278&scope=65544&redirect_uri=https://oauth.vk.com/blank.html&display=page&response_type=token&revoke=1"
        private const val OAUTH_URL_MIRROR = "https://oauth.vk.ru/authorize?client_id=2685278&scope=65544&redirect_uri=https://oauth.vk.ru/blank.html&display=page&response_type=token&revoke=1"
        internal fun parseSongs(raw: String) = raw.lineSequence().take(500).mapNotNull { line ->
            val parts = line.split(" — ", " – ", " - ", limit = 2).map { it.trim() }
            if (parts.size != 2 || parts.any { it.isBlank() || it.length > 180 } || "://" in line) null
            else Track(parts[1], parts[0])
        }.distinctBy { it.label.lowercase() }.toList()

        fun open(a: Activity) = a.startActivity(Intent(a, VkLoginActivity::class.java))
    }
}
