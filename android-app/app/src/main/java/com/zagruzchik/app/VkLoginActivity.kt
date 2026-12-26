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
    private lateinit var savedButton: Button
    private lateinit var libraryButton: Button
    private lateinit var checkAudio: Button
    private var checkingAudio = false
    private var nextOffset = 0
    private var loadedAt = 0L
    private var loadedAccount = 0L
    private var loaded = emptyList<VkSource.Found>()
    private var audioResult: String? = null
    private var web: WebView? = null
    private var useMirror = false

    private fun styledButton(label: String, accent: Boolean = false, onClick: Button.() -> Unit): Button =
        Button(this).apply {
            text = label
            textSize = 14f
            typeface = androidx.core.content.res.ResourcesCompat.getFont(context, R.font.onest_medium)
            isAllCaps = false
            gravity = android.view.Gravity.CENTER_VERTICAL
            minimumHeight = dp(52)
            setPadding(dp(16), dp(11), dp(16), dp(11))
            backgroundTintList = null
            val tint = when {
                label.startsWith("Выйти") -> 0xFFFF809B.toInt()
                label.startsWith("Добавить") -> 0xFF60E2CF.toInt()
                accent -> 0xFF9FCBFF.toInt()
                else -> 0xFFC9B4FF.toInt()
            }
            setTextColor(if (label.startsWith("Выйти")) tint else Color.WHITE)
            background = AuraDesign.rippleCard(
                ctx = context,
                radiusDp = AuraDesign.RADIUS_ROW,
                fill = if (accent) 0x332A88FF else AuraDesign.SURFACE_GLASS,
                stroke = if (accent) 0x6660A5FA else AuraDesign.STROKE_SUBTLE,
            )
            val icon = androidx.core.content.ContextCompat.getDrawable(context, when {
                label.startsWith("Добавить") -> R.drawable.ic_queue_music
                label.contains("трек") -> R.drawable.ic_music_note_white
                else -> R.drawable.ic_headphones
            })?.mutate()
            icon?.setTint(tint)
            icon?.setBounds(0,0,dp(22),dp(22))
            setCompoundDrawablesRelative(icon,null,null,null)
            compoundDrawablePadding = dp(14)
            setOnClickListener { onClick() }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        VkSource.init(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(if (AmoledTheme.isEnabled(context)) Color.BLACK else AuraDesign.BG_DEEP)
        }
        AuraDesign.applySystemBarsPadding(root, applyTop = true, applyBottom = false)
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(4))
        }
        header.addView(android.widget.ImageButton(this).apply {
            setImageResource(R.drawable.ic_arrow_back)
            setColorFilter(AuraDesign.TEXT_PRIMARY)
            setBackgroundResource(R.drawable.bg_glass_circle)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
            contentDescription = "Назад"
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        header.addView(TextView(this).apply {
            text = "Музыка ВК"
            textSize = 24f
            setTextColor(AuraDesign.TEXT_PRIMARY)
            typeface = androidx.core.content.res.ResourcesCompat.getFont(context, R.font.onest_bold)
            letterSpacing = -0.02f
            setPadding(dp(14), 0, 0, 0)
        })
        root.addView(header)
        status = TextView(this).apply {
            typeface = androidx.core.content.res.ResourcesCompat.getFont(context, R.font.onest_regular)
            textSize = 15f; setTextColor(0xFFDFE5FF.toInt())
            background = GradientDrawable().apply { setColor(0x182C83FF); cornerRadius = dp(Ui.RADIUS_L).toFloat() }
            setPadding(dp(16), dp(16), dp(16), dp(16))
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
        val siteBtn = styledButton("Войти на сайте ВК", accent = true) {
            audioResult = null
            progressBar.isIndeterminate = false
            progressBar.visibility = View.VISIBLE
            progressBar.progress = 10
            web?.visibility = View.VISIBLE
            web?.post { web?.requestRectangleOnScreen(android.graphics.Rect(0, 0, dp(100), dp(260))) }
            web?.loadUrl("https://m.vk.ru/audio")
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
        val primaryRow = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(6), dp(10), dp(4))
            addView(siteBtn, LinearLayout.LayoutParams(-1,-2))
            addView(vkApiBtn, LinearLayout.LayoutParams(-1,-2))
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
                    view.animate().alpha(1f).setDuration(Ui.FAST).setInterpolator(Ui.curve()).start()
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
        root.addView(status, LinearLayout.LayoutParams(-1,-2).apply { setMargins(dp(14),dp(16),dp(14),dp(12)) })
        root.addView(progressBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)))
        val options = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        actionsRow.visibility=View.GONE
        val advanced=styledButton("Другие способы входа  ⌄") {
            val expand=actionsRow.visibility!=View.VISIBLE
            actionsRow.visibility=if(expand) View.VISIBLE else View.GONE
            text=if(expand) "Скрыть способы входа  ⌃" else "Другие способы входа  ⌄"
        }
        val controls = styledButton("Управление подключением  ⌄") {
            options.visibility = if (options.visibility == View.GONE) View.VISIBLE else View.GONE
            text = if (options.visibility == View.VISIBLE) "Скрыть настройки  ⌃" else "Управление подключением  ⌄"
            if (options.visibility == View.GONE) { web?.visibility = View.GONE; progressBar.visibility = View.GONE }
        }
        root.addView(controls,LinearLayout.LayoutParams(-1,-2).apply { setMargins(dp(14),dp(8),dp(14),dp(4)) })
        root.addView(options)
        options.addView(primaryRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        options.addView(advanced,LinearLayout.LayoutParams(-1,-2).apply { setMargins(dp(14),0,dp(14),0) })
        options.addView(actionsRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        options.addView(webView, LinearLayout.LayoutParams(-1,dp(420)))
        libraryButton = styledButton("Мои треки ВК", accent = true) { showLibrary() }
        savedButton = styledButton("Сохранённые песни") {
            Library.playlist("vk-music-${VkSource.userId}")?.let {
                startActivity(CollectionActivity.playlist(this@VkLoginActivity,it.id))
            }
        }
        root.addView(savedButton,LinearLayout.LayoutParams(-1,-2).apply { setMargins(dp(14),dp(4),dp(14),dp(6)) })
        root.addView(libraryButton, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(14), dp(4), dp(14), 0) })
        options.addView(checkAudio)
        options.addView(styledButton("Обновить коллекцию") {
            if (VkSource.loggedIn) showLibrary(false) else status.text = "Сначала войдите в ВК"
        },LinearLayout.LayoutParams(-1,-2).apply { setMargins(dp(14),0,dp(14),dp(4)) })
        root.addView(styledButton("Открыть музыку на сайте ВК") {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://vk.ru/audio"))) }
                .onFailure { status.text = "Браузер недоступен" }
        }, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(14), dp(4), dp(14), dp(4)) })
        root.addView(styledButton("Добавить из TXT, M3U или текста") { importSongs() },
            LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(14), dp(4), dp(14), dp(4)) })

        options.addView(out, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        setContentView(android.widget.ScrollView(this).apply {
            isFillViewport = true
            addView(root)
        })
        render()
        if (VkSource.loggedIn) showLibrary(false) else controls.performClick()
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
                    showLibrary(false)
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
        val sid = listOf("m.vk.ru","vk.ru","m.vk.com","vk.com").any { host ->
            cm.getCookie("https://$host")?.split(';')?.any {
                it.trim().substringBefore('=') in setOf("remixsid","remixsid6") && it.substringAfter('=',"").isNotBlank()
            } == true
        }
        if (!sid) return
        VkSource.saveCookies(cm)
        // ВК привязывает сессию к браузеру: запоминаем UA браузера, запросы пойдут с ним же.
        VkSource.saveUa(web.settings.userAgentString)
        cm.flush()
        render()
        if (audioResult == null && ::libraryButton.isInitialized) showLibrary(false)
    }

    private fun render() {
        if (VkSource.loggedIn) {
            status.text = "●  Аккаунт подключён" + "\n" + (audioResult ?: "Проверяем доступ к коллекции…")
            out.visibility = View.VISIBLE
        } else {
            status.text = "Войдите на странице ВК. Доступ к личной музыке зависит от разрешений сервиса."
            out.visibility = View.GONE
        }
        if (::savedButton.isInitialized) {
            val saved = VkSource.userId.takeIf { it > 0 }?.let { Library.playlist("vk-music-$it") }
            savedButton.visibility = if (saved == null) View.GONE else View.VISIBLE
            savedButton.text = "Сохранённые песни · ${saved?.tracks?.size ?: 0}"
        }
        if (::libraryButton.isInitialized) {
            libraryButton.visibility = if (VkSource.loggedIn) View.VISIBLE else View.GONE
            libraryButton.isEnabled = !checkingAudio
            libraryButton.text = when {
                checkingAudio -> "Проверка…"
                loadedAccount==VkSource.userId && loaded.isNotEmpty() -> "Открыть коллекцию · ${loaded.size}"
                audioResult!=null -> "Запросить музыку повторно"
                else -> "Мои треки ВК"
            }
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

    @Deprecated("Activity result callback")
    override fun onActivityResult(requestCode:Int, resultCode:Int, data:Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        if (requestCode != 1017 || resultCode != RESULT_OK) return
        val uri = data?.data?.takeIf { it.scheme=="content" } ?: return
        Thread {
            val songs = runCatching {
                requireNotNull(contentResolver.openInputStream(uri)).bufferedReader().use { input ->
                    val buf=CharArray(1024*1024+1)
                    var count=0
                    while (count<buf.size) {
                        val n=input.read(buf,count,buf.size-count)
                        if (n<=0) break
                        count+=n
                    }
                    require(count < buf.size)
                    parseSongs(String(buf,0,count))
                }
            }.getOrNull()
            runOnUiThread {
                if (isDestroyed || isFinishing) return@runOnUiThread
                if (songs.isNullOrEmpty()) { auraSnack("Нужен TXT или M3U с названиями, до 1 млн символов");return@runOnUiThread }
                showChoiceSheet(this,"Импорт · "+songs.size,listOf(
                    "Сохранить плейлист" to "Только названия и исполнители. Ссылки из файла не открываются",
                    "Воспроизвести" to "Найти записи в доступных источниках")) { index ->
                    if (index==0) {
                        val existing = Library.playlists.firstOrNull { it.source=="ВК" && it.tracks==songs }
                        val playlist = existing ?: Library.addPlaylist("Импорт ВК","ВК",songs)
                        startActivity(CollectionActivity.playlist(this,playlist.id))
                    } else Playback.playQueue(this,songs.map { Playback.QItem(it,Library.localFor(it)) },0)
                }
            }
        }.start()
    }

    private fun importSongs() {
        val field = android.widget.EditText(this).apply {
            hint = "Исполнитель — Название"
            minLines = 4
            maxLines = 9
        }
        MaterialAlertDialogBuilder(this).setTitle("По одной песне в строке")
            .setView(field).setNegativeButton("Отмена", null)
            .setNeutralButton("Файл TXT / M3U") { _,_ ->
                runCatching { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),1017) }
                    .onFailure { auraSnack("Выбор файлов недоступен") }
            }
            .setPositiveButton("Открыть список") { _, _ ->
                val tracks = parseSongs(field.text.toString())
                if (tracks.isEmpty()) {
                    audioResult = "Нужен список в формате «Исполнитель — Название»"
                    render()
                } else MaterialAlertDialogBuilder(this).setTitle("Поиск в доступных источниках")
                    .setItems(tracks.map { it.label }.toTypedArray()) { _, i ->
                        Playback.playQueue(this, tracks.map { Playback.QItem(it, Library.localFor(it)) }, i)
                    }.setNeutralButton("В медиатеку") { _,_ ->
                        Library.addPlaylist("Импорт ВК", "ВК", tracks)
                        audioResult = "Добавлено в плейлисты · " + tracks.size
                        render()
                    }.setNegativeButton("Закрыть", null).show()
            }.show()
    }

    private fun showLibrary(open: Boolean = true, more:Boolean=false) {
        if (checkingAudio) return
        checkingAudio = true
        audioResult = "Загружаю личные аудиозаписи…"
        render()
        val account = VkSource.userId
        val offset=if(more) nextOffset else 0
        val prior=if(more) loaded else emptyList()
        val snapshot = loaded.takeIf { !more && open && account > 0 && account == loadedAccount &&
            android.os.SystemClock.elapsedRealtime() - loadedAt < 60000L && it.isNotEmpty() }
        Thread {
            val result = runCatching { snapshot?.let { VkSource.Page(it,nextOffset) } ?: VkSource.myTracks(offset) }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                checkingAudio = false
                if (!VkSource.loggedIn || (account != 0L && account != VkSource.userId)) {
                    audioResult = if (!VkSource.loggedIn) "Сессия истекла. Войдите снова." else "Профиль изменился. Откройте музыку заново."
                    render()
                    return@runOnUiThread
                }
                val page = result.getOrNull()?.records.orEmpty()
                val items = (prior+page).distinctBy { it.ownerId to it.id }
                if (snapshot == null && result.isSuccess) {
                    nextOffset = result.getOrThrow().next
                    loaded = items
                    loadedAt = android.os.SystemClock.elapsedRealtime()
                    loadedAccount = VkSource.userId
                }
                audioResult = when {
                    result.isFailure -> {
                        val reason = (result.exceptionOrNull() as? UserError)?.message
                        if (reason?.contains("(код 3)") == true)
                            "Личная музыка через этот API недоступна (код 3). Вход сохранён. Откройте сайт ВК или добавьте список песен."
                        else reason ?: "Не удалось получить ответ ВК."
                    }
                    items.isEmpty() -> "ВК сообщил, что личная коллекция пуста."
                    else -> "Доступно записей · ${items.size}"
                }
                render()
                web?.visibility = View.GONE
                progressBar.visibility = View.GONE
                if (items.isEmpty() || !open) return@runOnUiThread
                val filter = EditText(this).apply {
                    hint="Найти среди ${items.size} треков"
                    setSingleLine()
                    setPadding(dp(22),dp(10),dp(22),dp(10))
                }
                val visible = items.indices.toMutableList()
                val adapter=android.widget.ArrayAdapter<String>(this,android.R.layout.simple_list_item_1,
                    items.map { "${it.artist} — ${it.title}" }.toMutableList())
                filter.addTextChangedListener(object:android.text.TextWatcher {
                    override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int) {}
                    override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int) {}
                    override fun afterTextChanged(s:android.text.Editable?) {
                        val query=s.toString().trim()
                        visible.clear()
                        items.indices.filterTo(visible) { i -> "${items[i].artist} ${items[i].title}".contains(query,true) }
                        adapter.setNotifyOnChange(false)
                        adapter.clear()
                        adapter.addAll(visible.map { i -> "${items[i].artist} — ${items[i].title}" })
                        adapter.notifyDataSetChanged()
                    }
                })
                MaterialAlertDialogBuilder(this)
                    .setTitle("Мои треки ВК")
                    .setView(filter)
                    .setAdapter(adapter) { _, position ->
                        val index=visible[position]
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
                                val queue = items.mapIndexed { i, entry ->
                                    if (i == index) Playback.QItem(track, directUrl = stream?.url, directSource = stream?.source)
                                    else Playback.QItem(Track(entry.title,entry.artist,entry.durationSec,cover = entry.cover))
                                }
                                Playback.playQueue(this, queue, index)
                            }
                        }.start()
                    }.apply {
                        val owner = VkSource.userId
                        if (nextOffset>0) setPositiveButton("Ещё") { _,_ -> showLibrary(true,true) }
                        if (owner > 0) setNeutralButton("В медиатеку") { _,_ ->
                            if (VkSource.loggedIn && VkSource.userId == owner) {
                                checkingAudio = true
                                audioResult = "Сохраняю коллекцию…"
                                render()
                                kotlin.concurrent.thread {
                                    val n = runCatching { Library.syncVk(owner, items.map { Track(it.title,it.artist,it.durationSec,cover=it.cover) }) }
                                    runOnUiThread {
                                        if (!isFinishing && !isDestroyed) {
                                            checkingAudio = false
                                            audioResult = if (VkSource.userId != owner) null else n.fold(
                                                { "В плейлисте «Моя музыка ВК» · $it" }, { "Не удалось сохранить коллекцию" })
                                            render()
                                        }
                                    }
                                }
                            }
                        }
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
        val account = VkSource.userId
        Thread {
            val vpn = Net.vpnActive()
            val start = android.os.SystemClock.elapsedRealtime()
            var hits = 0
            var urls = 0
            val result = runCatching {
                val found = VkSource.search(query)
                hits = found.size
                if (found.isEmpty()) return@runCatching "ВК не вернул треки по этому запросу." to null
                for (candidate in found.take(3)) {
                    val track = Track(candidate.title, candidate.artist, candidate.durationSec, cover = candidate.cover)
                    val stream = VkSource.streamOf(track, listOf(candidate))?.second ?: continue
                    urls++
                    if (Http.canReadAudio(stream.url)) {
                        val message = "Аудио доступно: ${track.label}"
                        return@runCatching message to Playback.QItem(track, directUrl = stream.url, directSource = stream.source)
                    }
                }
                "ВК нашёл записи, но проверенные ссылки не отдали аудио." to null
            }.getOrElse { error ->
                ((error as? UserError)?.message ?: "ВК не ответил на проверку музыки.") to null
            }
            val elapsed = android.os.SystemClock.elapsedRealtime() - start
            val mode = if (vpn) "VPN" else "Без VPN"
            val report = "$mode · $elapsed мс\nНайдено · $hits   Проверено ссылок · $urls\n" + result.first
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                checkingAudio = false
                if (!VkSource.loggedIn || account != VkSource.userId) {
                    audioResult = "Сессия изменилась. Повторите проверку."
                    render()
                    return@runOnUiThread
                }
                audioResult = report
                render()
                result.second?.let { item ->
                    MaterialAlertDialogBuilder(this)
                        .setTitle("Трек из ВК")
                        .setMessage(report)
                        .setNegativeButton("Закрыть", null)
                        .setPositiveButton("Включить") { _, _ -> if (VkSource.loggedIn && account == VkSource.userId) Playback.playQueue(this, listOf(item), 0) }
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
        internal fun parseSongs(raw: String) = raw.removePrefix("\uFEFF").lineSequence().map { it.trim() }.mapNotNull { original ->
            val line = if (original.startsWith("#EXTINF:",true)) original.substringAfter(',',"") else original
            if (line.startsWith("#") || '/' in line || '\\' in line) return@mapNotNull null
            val parts = line.split(" — ", " – ", " - ", limit = 2).map { it.trim() }
            if (parts.size != 2 || parts.any { it.isBlank() || it.length > 180 } || "://" in line) null
            else Track(parts[1], parts[0])
        }.distinctBy { it.label.lowercase() }.take(2000).toList()

        fun open(a: Activity) = a.startActivity(Intent(a, VkLoginActivity::class.java))
    }
}
