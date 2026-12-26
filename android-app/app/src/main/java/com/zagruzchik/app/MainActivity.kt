package com.zagruzchik.app

import android.Manifest
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.yausername.youtubedl_android.YoutubeDL
import kotlin.concurrent.thread
import com.google.android.material.R as M

class MainActivity : AppCompatActivity() {

    private lateinit var toolbar: MaterialToolbar
    private lateinit var nav: PillNav
    private lateinit var pages: Map<Int, View>
    private var auroraHeader: CosmicAuroraHeaderView? = null
    // Дым от наклона телефона; при экономии батареи датчик не слушаем (см. GyroSmoke).
    private var gyroLastTx = 0f
    private val gyroSmoke by lazy {
        GyroSmoke(this) { tx, ty ->
            // Сдвигаем камеру на ИЗМЕНЕНИЕ наклона: в 249 абсолютный наклон
            // прибавлялся на каждом замере, и камера уезжала даже на неподвижном телефоне.
            auroraHeader?.nudgeCamera((tx - gyroLastTx) * 0.18f)
            gyroLastTx = tx
            auroraHeader?.onTouchImpulse(0.5f + tx * 0.3f, 0.5f + ty * 0.3f, 0.22f, false)
        }
    }
    private var lastTouchX = 0f
    private var lastTouchY = 0f

    // Вкладка «Скачать»
    private lateinit var inputLayout: TextInputLayout
    private lateinit var input: TextInputEditText
    private lateinit var formats: MaterialButtonToggleGroup
    private lateinit var transferBtn: MaterialButton
    private lateinit var listenBtn: MaterialButton
    private lateinit var linkSection: View
    private lateinit var searchBox: View
    private lateinit var searchResults: LinearLayout
    private var searchSeq = 0
    private val searchRun = Runnable { runSearch() }
    private lateinit var activeCard: MaterialCardView
    private lateinit var activeTitle: TextView
    private lateinit var activeProgress: LinearProgressIndicator

    // Вкладка «Загрузки»
    private val adapter = JobsAdapter()
    private lateinit var jobsEmpty: View
    private lateinit var kinds: MaterialButtonToggleGroup
    private lateinit var sitePicker: TextView
    private lateinit var playAll: MaterialButton
    private var kindFilter: Kind? = null
    private var siteFilter: String? = null

    // Мини-проигрыватель
    private lateinit var mini: View
    private val miniTitle by lazy { findViewById<TextView>(R.id.miniTitle) }
    private val miniArtist by lazy { findViewById<TextView>(R.id.miniArtist) }
    private val miniLikeBadge by lazy { findViewById<ImageView>(R.id.miniLikeBadge) }
    private val miniPlay by lazy { findViewById<MaterialButton>(R.id.miniPlay) }
    private val miniNext by lazy { findViewById<View>(R.id.miniNext) }
    private val miniCover by lazy { findViewById<com.google.android.material.imageview.ShapeableImageView>(R.id.miniCover) }
    private val miniGlowView by lazy { findViewById<View>(R.id.miniGlow) }
    private val miniRing by lazy { findViewById<RingProgressView>(R.id.miniRing) }
    private val miniProgressLine by lazy { findViewById<AuraProgressLine>(R.id.miniProgressLine) }
    private val miniFill by lazy { findViewById<AuraMiniFillView>(R.id.miniFill) }
    private val miniProgressAnim = android.animation.ValueAnimator().apply {
        duration = 460L
        interpolator = android.view.animation.LinearInterpolator()
        addUpdateListener { anim ->
            if (!MiniBar.isScrubbing(mini)) {
                val p = anim.animatedValue as Float
                miniRing.progress = p
                miniProgressLine.progress = p
                miniFill.progress = p
            }
        }
    }
    private var lastMiniProgress = -1f
    private var miniProgressItem: androidx.media3.common.MediaItem? = null
    private var controller: androidx.media3.session.MediaController? = null
    private val hideMini=Runnable { if (!MiniBar.present(controller)) Ui.collapseToGone(mini) }
    private val miniTicker = object : Runnable {
        override fun run() {
            updateMiniProgress()
            if (controller?.isPlaying == true && mini.isShown) {
                val eco = runCatching { BatteryEcoMode.isEcoActive(this@MainActivity) }.getOrDefault(false)
                mini.postDelayed(this, if (eco) 1000L else 500L)
            }
        }
    }
    private val playerListener = object : androidx.media3.common.Player.Listener {
        override fun onEvents(player: androidx.media3.common.Player, events: androidx.media3.common.Player.Events) { if(MiniBar.relevant(events)) updateMini() }
    }

    // Вкладка «Настройки»
    private lateinit var sites: LinearLayout

    private val prefs by lazy { getSharedPreferences("app", MODE_PRIVATE) }

    /** Действие из ярлыка на значке: выполняется, когда окно получит фокус (иначе буфер обмена не прочитать). */
    private var pendingClipAction: String? = null

    private val listener: (Job?) -> Unit = { job ->
        if (job == null) { refreshJobs(); refreshLibrary() } else adapter.update(job)
        refreshSummary()
    }

    private val saveM3u = registerForActivityResult(ActivityResultContracts.CreateDocument("audio/x-mpegurl")) { uri ->
        if (uri != null) thread {
            val ok = runCatching {
                val songs = Library.favorites
                checkNotNull(contentResolver.openOutputStream(uri,"wt")).bufferedWriter().use { it.write(ProfileBackup.m3u(songs)) }
            }.isSuccess
            runOnUiThread { if (!isDestroyed) snack(if (ok) "Список сохранён" else "Не удалось записать M3U8") }
        }
    }

    private var statusBarTopPx = 0
    private var applyTopInsetsFn: (() -> Unit)? = null
    private val saveProfile = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@registerForActivityResult
        thread {
            val result = runCatching {
                val json = ProfileBackup.export(this)
                checkNotNull(contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use { it.write(json) }
            }
            runOnUiThread { if (!isDestroyed) snack(if (result.isSuccess) "Копия профиля сохранена" else "Не удалось сохранить файл") }
        }
    }

    private val voiceSearch = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val spoken = res.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim()
        if (!spoken.isNullOrEmpty() && ::musicSearch.isInitialized) {
            setMusicSearchOpen(true)
            musicSearch.setText(spoken)
            musicSearch.setSelection(spoken.length)
        }
    }

    private fun startVoiceSearch() {
        val intent = Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "Назовите песню или строчку из текста")
        }
        runCatching { voiceSearch.launch(intent) }.onFailure { snack("Голосовой ввод недоступен на этом устройстве") }
    }

    private val restoreProfile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        thread {
            val result = runCatching { checkNotNull(contentResolver.openInputStream(uri)).use { ProfileBackup.restore(this, it) } }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                result.onSuccess {
                    libraryStamp = null
                    refreshLibrary()
                    refreshMusicSettings()
                    AudioFx.apply(this)
                    if (homeData.size == 4) renderHomeAgain()
                    snack("Профиль восстановлен · добавлено песен: ${it.added}")
                    androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(Settings.theme(this).mode)
                }.onFailure { snack("Не удалось прочитать файл профиля") }
            }
        }
    }

    private val pickCookies = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        val n = runCatching { contentResolver.openInputStream(uri)!!.bufferedReader().use { Cookies.import(this, it.readText()) } }.getOrDefault(0)
        snack(if (n > 0) "Вход сохранён" else "В файле нет данных для входа")
        refreshSites()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        androidx.core.view.WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        VisiblePrefetch.install(this) // всё, что видно на экране, готовится к мгновенному старту
        setContentView(R.layout.activity_main)
        window.decorView.post { CosmicAuroraHeaderView.warmUp(this) } // build 259: прогрев шейдера
        toolbar = findViewById(R.id.toolbar)
        nav = findViewById(R.id.bottomNav)
        // Build 260: edge-to-edge — спираль живёт под статус-баром, а фон PillNav
        // доходит до самого физического низа за жестовой полосой (никакого обреза!).
        val rootView = findViewById<View>(R.id.root)
        val toolbarBaseTop = toolbar.paddingTop
        val pagesBaseTop = findViewById<View>(R.id.pages).paddingTop
        val pagesView = findViewById<View>(R.id.pages)
        applyTopInsetsFn = {
            toolbar.setPadding(toolbar.paddingLeft, toolbarBaseTop + statusBarTopPx, toolbar.paddingRight, toolbar.paddingBottom)
            pagesView.setPadding(0, pagesBaseTop + if (toolbar.isVisible) 0 else statusBarTopPx, 0, 0)
        }
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(rootView) { _, insets ->
            val bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            statusBarTopPx = bars.top
            applyTopInsetsFn?.invoke()
            nav.applyBottomInset(bars.bottom)
            insets
        }
        pages = mapOf(
            R.id.nav_download to findViewById(R.id.pageDownload),
            R.id.nav_music to findViewById(R.id.pageMusic),
            R.id.nav_library to findViewById(R.id.pageLibrary),
            R.id.nav_jobs to findViewById(R.id.pageJobs),
            R.id.nav_settings to findViewById(R.id.pageSettings),
        )
        auroraHeader = findViewById(R.id.cosmicAuroraHeader)
        val libraryScroll = findViewById<androidx.core.widget.NestedScrollView>(R.id.libScroll)
        libraryScroll?.let(::clipListViewport)
        libraryScroll?.setOnScrollChangeListener(
            androidx.core.widget.NestedScrollView.OnScrollChangeListener { _, _, scrollY, _, _ ->
                auroraHeader?.setScrollOffset(scrollY)
            }
        )
        val jobsList = findViewById<RecyclerView>(R.id.jobsList)
        jobsList?.let(::clipListViewport)
        jobsList?.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                auroraHeader?.setScrollOffset(rv.computeVerticalScrollOffset())
            }
        })
        attachScrollParallax(pages[R.id.nav_music])
        attachScrollParallax(pages[R.id.nav_download])
        attachScrollParallax(pages[R.id.nav_settings])
        nav.setItems(navItems(), intent?.getIntExtra(EXTRA_PAGE,savedInstanceState?.getInt("page") ?: R.id.nav_music) ?: R.id.nav_music)
        nav.listener = { id ->
            applyPage(id)
        }
        nav.onReselect = { id -> if (id == R.id.nav_music) returnToMusicHome() }
        toolbar.setOnMenuItemClickListener {
            if (it.itemId == R.id.action_clear) Jobs.clearFinished()
            true
        }

        setupMiniPlayer()
        // Остальные вкладки достраиваются при первом открытии, а не все разом при запуске.
        val requested = intent?.getIntExtra(EXTRA_PAGE, 0)?.takeIf(pages::containsKey)
        val initial = requested ?: savedInstanceState?.getInt("page") ?: R.id.nav_music
        showPage(initial) // приложение открывается на музыке
        attachPullToRefresh()
        window.decorView.post { CoachMarks.maybeShow(this) }
        handleIntent(intent)
        if (savedInstanceState == null) askNotificationPermission()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("page", nav.selectedItemId)
    }

    private fun clipListViewport(view: ViewGroup) {
        view.clipChildren = true
        view.clipToPadding = true
        view.addOnLayoutChangeListener { v, left, top, right, bottom, _, _, _, _ ->
            v.clipBounds = android.graphics.Rect(0, 0, right - left, bottom - top)
        }
    }

    private fun attachScrollParallax(container: View?): Boolean {
        if (container == null) return false
        if (container is androidx.core.widget.NestedScrollView) {
            clipListViewport(container)
            container.setOnScrollChangeListener(
                androidx.core.widget.NestedScrollView.OnScrollChangeListener { _, _, scrollY, _, _ ->
                    auroraHeader?.setScrollOffset(scrollY)
                }
            )
            return true
        }
        if (container is ViewGroup) {
            for (i in 0 until container.childCount) {
                if (attachScrollParallax(container.getChildAt(i))) return true
            }
        }
        return false
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        val header = auroraHeader
        if (header != null) {
            val w = window.decorView.width.coerceAtLeast(1).toFloat()
            val h = window.decorView.height.coerceAtLeast(1).toFloat()
            val normX = (ev.rawX / w).coerceIn(0f, 1f)
            val normY = (ev.rawY / h).coerceIn(0f, 1f)
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    lastTouchX = ev.rawX
                    lastTouchY = ev.rawY
                    header.onTouchImpulse(normX, normY, 0.45f, true)
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val dist = kotlin.math.hypot(ev.rawX - lastTouchX, ev.rawY - lastTouchY)
                    val force = (0.35f + dist / 45f).coerceIn(0.35f, 1f)
                    lastTouchX = ev.rawX
                    lastTouchY = ev.rawY
                    header.onTouchImpulse(normX, normY, force, true)
                }
                android.view.MotionEvent.ACTION_UP,
                android.view.MotionEvent.ACTION_CANCEL -> {
                    header.onTouchImpulse(normX, normY, 0.2f, false)
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    /** Вкладки строим по первому требованию: при запуске собирается только видимая. */
    private val builtPages = mutableSetOf<Int>()
    private fun ensurePage(id: Int) {
        if (!builtPages.add(id)) return
        when (id) {
            R.id.nav_music -> setupMusicPage()
            R.id.nav_download -> { setupDownloadPage(); refreshSummary(); pasteFromClipboard(force = false) }
            R.id.nav_jobs -> { setupJobsPage(); refreshJobs() }
            R.id.nav_settings -> { setupSettingsPage(); refreshSites() }
            R.id.nav_library -> setupLibraryPage()
        }
    }

    override fun onStart() {
        super.onStart()
        installedCache = null // могли поставить/удалить приложение или сменить «мой сервис»
        Library.listen(libraryListener)
        History.listen(libraryListener)
        News.listen(newsListener)
        Jobs.listen(listener)
        refreshJobs()
        refreshLibrary()
        refreshSummary()
        Playback.controller(this) { c ->
            if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) return@controller
            controller = c
            c.addListener(playerListener)
            updateMini()
        }
        refreshSites()
    }

    fun updateReleaseBadge() {
        ReleaseRadar.unreadAsync(this) { count ->
            if (isFinishing || isDestroyed) return@unreadAsync
            findViewById<View?>(R.id.releaseCenter)?.apply {
                contentDescription = "Новых релизов · $count"
                (parent as? android.view.ViewGroup)?.findViewWithTag<TextView>("releaseCount")?.apply {
                    text = count.toString()
                    visibility = if (count == 0) View.GONE else View.VISIBLE
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        gyroSmoke.start()
        PlaybackReport.offer(this)
        AmoledTheme.applyToActivity(this)
        resumeMusicWork()
        ReleaseRadar.checkDue(applicationContext) { if (!isFinishing && !isDestroyed) updateReleaseBadge() }
        updateReleaseBadge()
    }

    override fun onPause() {
        gyroSmoke.stop()
        super.onPause()
    }

    override fun onStop() {
        gyroSmoke.stop()
        suspendMusicWork()
        Streams.prefetchMany(emptyList())
        Library.unlisten(libraryListener)
        History.unlisten(libraryListener)
        News.unlisten(newsListener)
        Jobs.unlisten(listener)
        window.decorView.removeCallbacks(libraryRefresh)
        controller?.removeListener(playerListener)
        controller = null
        miniProgressAnim.cancel()
        mini.removeCallbacks(miniTicker)
        mini.removeCallbacks(hideMini)
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.getBooleanExtra("release_center", false) == true) {
            intent.removeExtra("release_center")
            ReleaseRadar.showSheet(this, ::snack, true)
        }
        intent?.getStringExtra("open_music_url")?.let { url ->
            intent.removeExtra("open_music_url")
            showPage(R.id.nav_music)
            OpenMusic.show(this, url, intent.getStringExtra("open_music_hint"))
            intent.removeExtra("open_music_hint")
        }
        // Вкладка нижнего меню, нажатая на другом экране (подборка, эквалайзер…).
        intent?.getIntExtra(EXTRA_PAGE, 0)?.takeIf(pages::containsKey)?.let { id ->
            showPage(id)
            intent.removeExtra(EXTRA_PAGE)
        }
        when (intent?.action) {
            ACTION_PASTE_DOWNLOAD, ACTION_PASTE_LINKS -> pendingClipAction = intent.action
        }
        intent?.getStringExtra(DownloadService.EXTRA_URL)?.let {
            ensurePage(R.id.nav_download)
            input.setText(it)
            showPage(R.id.nav_download)
        }
        if (intent?.getBooleanExtra(EXTRA_SHOW_JOBS, false) == true) showPage(R.id.nav_jobs)
    }

    /** Переключить вкладку из кода: нижняя панель сама вызовет [applyPage]. */
    private fun showPage(id: Int) {
        if (nav.selectedItemId != id) nav.selectedItemId = id else applyPage(id)
    }

    private var shownPage: Int? = null

    /** Сохраняем содержимое и позицию прокрутки при переключении вкладок. */
    private fun applyPage(id: Int) {
        val incoming = pages[id] ?: return
        val previous = shownPage
        if (previous == id) return
        val outgoing = previous?.let(pages::get)
        shownPage = id
        currentPage = id
        fun tabIndex(pageId: Int?) = when (pageId) {
            R.id.nav_music -> 0
            R.id.nav_library -> 1
            R.id.nav_download -> 2
            R.id.nav_jobs -> 3
            R.id.nav_settings -> 4
            else -> 0
        }
        val tabIdx = tabIndex(id)
        // Направление сдвига страниц — по порядку вкладок в нижнем меню.
        val direction = if (previous == null) 0 else (tabIdx - tabIndex(previous)).coerceIn(-1, 1)
        // Build 257: поток едет к разделу направленно; параллакс сбрасывает
        // сам переход внутри авроры, отдельного мгновенного сброса нет.
        auroraHeader?.setTab(tabIdx)
        // Build 254: подложка несёт палитру вкладки, плёнка читаемости —
        // по балансу Danil: главная почти без неё, медиатека небольшая,
        // инструменты/настройки сильнее. Переход плавный, как страницы.
        // Build 256: плёнка внутри единого фона, сила едет в setTab.
        ensurePage(id)
        if (id == R.id.nav_library && libraryDirty) refreshLibrary()

        if (previous != null) Streams.prefetchMany(emptyList())
        if (previous == R.id.nav_music) {
            suspendMusicWork()
            hideKeyboard()
        }
        if (id == R.id.nav_music) resumeMusicWork()
        if (outgoing?.hasFocus() == true) nav.focusSelected()
        val animate = outgoing != null && outgoing !== incoming && (android.os.Build.VERSION.SDK_INT < 26 ||
            android.animation.ValueAnimator.areAnimatorsEnabled())
        pages.values.forEach { page ->
            // withEndAction(null) до cancel: прерванная анимация не прячет страницу задним числом.
            page.animate().withEndAction(null).cancel()
            page.importantForAccessibility = if (page === incoming) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            if (page !== incoming && page !== outgoing) {
                page.visibility = View.GONE
                page.alpha = 1f
                page.translationX = 0f
                page.translationY = 0f
            }
        }
        incoming.bringToFront()
        if (animate && outgoing != null) {
            // Build 257: контент едет в сторону раздела тем же временем и той
            // же кривой, что камера авроры, — переход чувствуется как одно
            // перемещение потока, а не fade на месте за 210 мс.
            val shift = dp(FlowTransition.CONTENT_SHIFT_DP).toFloat() * direction
            val duration = FlowTransition.durationMs(tabIndex(previous), tabIdx)
            val interpolator = android.view.animation.PathInterpolator(0.65f, 0f, 0.35f, 1f)
            outgoing.visibility = View.VISIBLE
            outgoing.animate().alpha(0f).translationX(-shift * 0.65f)
                .setDuration(duration).setInterpolator(interpolator).withLayer()
                .withEndAction {
                    outgoing.visibility = View.GONE
                    outgoing.alpha = 1f
                    outgoing.translationX = 0f
                }.start()
            // Если страница уже была видна (быстрые переключения) — продолжаем с текущего состояния.
            if (incoming.visibility != View.VISIBLE) {
                incoming.alpha = 0f
                incoming.translationX = shift
            }
            incoming.translationY = 0f
            incoming.visibility = View.VISIBLE
            incoming.animate().alpha(1f).translationX(0f)
                .setDuration(duration).setInterpolator(interpolator).withLayer().start()
        } else {
            outgoing?.apply {
                visibility = View.GONE; alpha = 1f; translationX = 0f; translationY = 0f
            }
            incoming.alpha = 1f
            incoming.translationX = 0f
            incoming.translationY = 0f
            incoming.visibility = View.VISIBLE
        }
        toolbar.title = when (id) {
            R.id.nav_music -> "Музыка"
            R.id.nav_library -> "Медиатека"
            R.id.nav_jobs -> "Загрузки"
            R.id.nav_settings -> "Настройки"
            R.id.nav_download -> "Инструменты"
            else -> "SoundAura"
        }
        toolbar.menu.clear()
        // На «Музыке» своя шапка с логотипом SoundAura — обычный заголовок не нужен.
        toolbar.isVisible = false
        applyTopInsetsFn?.invoke()
        if (id == R.id.nav_jobs) toolbar.inflateMenu(R.menu.jobs)
        refreshSummary()
    }

    // ---------------- Скачать ----------------

    private fun setupDownloadPage() {
        inputLayout = findViewById(R.id.inputLayout)
        input = findViewById(R.id.input)
        formats = findViewById(R.id.formats)
        transferBtn = findViewById(R.id.transfer)
        listenBtn = findViewById(R.id.listen)
        linkSection = findViewById(R.id.linkSection)
        searchBox = findViewById(R.id.searchBox)
        searchResults = findViewById(R.id.searchResults)
        listenBtn.setOnClickListener {
            Links.extract(input.text.toString())?.let { Playback.playLink(this, it, input.text.toString()) }
        }
        activeCard = findViewById(R.id.activeCard)
        activeTitle = findViewById(R.id.activeTitle)
        activeProgress = findViewById(R.id.activeProgress)

        FormatPicker.setup(formats, null)
        input.doAfterTextChanged { onLinkChanged() }
        input.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_GO) {
                if (Links.extract(input.text.toString()) != null) download() else hideKeyboard()
            }
            true
        }
        // Крестик в поле: запоминаем ссылку, чтобы она не подставлялась из буфера снова.
        inputLayout.setEndIconOnClickListener {
            Links.extract(input.text.toString())?.let { prefs.edit().putString("dismissed", it).apply() }
            input.setText("")
        }
        findViewById<View>(R.id.paste).setOnClickListener { pasteFromClipboard(force = true) }
        findViewById<View>(R.id.download).setOnClickListener { download() }
        transferBtn.setOnClickListener {
            Links.extract(input.text.toString())?.let { TransferActivity.open(this, it, input.text.toString()) }
        }
        activeCard.setOnClickListener { showPage(R.id.nav_jobs) }
        // SoundAura 22.0: быстрый доступ к 8 умным инструментам прямо со вкладки загрузок
        findViewById<View?>(R.id.toolShazam)?.setOnClickListener {
            MusicRecognizer.showSheet(
                this,
                onFound = { t -> Playback.playQueue(this, listOf(Playback.QItem(t, Library.localFor(t), t.url)), 0) },
                onFallbackVoice = { startVoiceSearch() },
                snack = ::snack,
            )
        }
        findViewById<View?>(R.id.releaseCenter)?.setOnClickListener { ReleaseRadar.showSheet(this, ::snack, true) }
        findViewById<View?>(R.id.toolRadar)?.setOnClickListener { ReleaseRadar.showSheet(this, ::snack) }
        findViewById<View?>(R.id.toolBlend)?.setOnClickListener { AuraBlend.showSheet(this, ::snack) }
        findViewById<View?>(R.id.toolJam)?.setOnClickListener { AuraJam.showSheet(this) { snack(it); if (shownPage == R.id.nav_settings) refreshMusicSettings() } }
        findViewById<View?>(R.id.toolTasteMap)?.setOnClickListener { TasteMapSheet.show(this, ::snack) }
        findViewById<View?>(R.id.toolQrSync)?.setOnClickListener {
            QrSync.showSheet(this, snack = ::snack, onRestored = {
                libraryStamp = null; refreshLibrary(); AudioFx.apply(this)
            })
        }
        findViewById<View?>(R.id.toolAlarm)?.setOnClickListener { AuraAlarm.showSheet(this, ::snack) }
        findViewById<View?>(R.id.toolTripCache)?.setOnClickListener { TripCache.showSheet(this, ::snack) }
    }

    /**
     * Поле одно на всё: ссылка — показываем, что это, и кнопки «Скачать»/«Слушать»;
     * просто текст — ищем песни по названию.
     */
    private fun onLinkChanged() {
        val text = input.text?.toString().orEmpty()
        val url = Links.extract(text)
        inputLayout.error = null
        val searching = url == null && text.trim().length >= 2
        linkSection.isVisible = !searching
        searchBox.isVisible = searching
        input.removeCallbacks(searchRun)
        inputLayout.helperText = when {
            url != null -> Describe.of(url)
            else -> null
        }
        if (searching) {
            findViewById<View>(R.id.searchProgress).isVisible = true
            input.postDelayed(searchRun, 450) // ждём, пока человек допечатает
            return
        }
        FormatPicker.setup(formats, url)
        val music = url != null && (Music.isMusic(url) || Service.of(url) == Service.YOUTUBE)
        transferBtn.isVisible = music
        listenBtn.isVisible = url != null && Music.isMusic(url)
        if (url != null && Music.isMusic(url)) Playback.prefetchLink(url, text) // к нажатию «Слушать» уже готово
    }

    private fun runSearch() {
        val q = input.text?.toString()?.trim().orEmpty()
        val seq = ++searchSeq
        thread {
            val found = runCatching { MusicSearch.search(q) }.getOrDefault(emptyList())
            catalogKeys = found.map { Match.searchKey(it) }.toSet()
            runOnUiThread { if (seq == searchSeq) showResults(q, found) }
        }
    }

    private fun showResults(q: String, found: List<Track>) {
        findViewById<View>(R.id.searchProgress).isVisible = false
        val empty = findViewById<TextView>(R.id.searchEmpty)
        empty.isVisible = found.isEmpty()
        empty.text = "Ничего не нашлось по «$q». Попробуйте иначе или вставьте ссылку."
        searchResults.removeAllViews()
        // Первые три — начинаем готовить заранее, чтобы ▶ срабатывал быстро.
        Streams.prefetchMany(found, 3)
        found.forEach { t -> searchResults.addView(trackRow(searchResults, t)) }
    }

    // ---------------- Музыка: поиск и библиотека ----------------

    private lateinit var musicSearch: TextInputEditText
    @Volatile private var musicSeq = 0
    private var library: LibraryPage? = null
    private val musicSearchRun = Runnable { runMusicSearch() }
    private var webTasks = emptyList<java.util.concurrent.Future<*>>()
    private var catalogTasks = emptyList<java.util.concurrent.Future<*>>()
    private var searchInterrupted = false
    private var searchInProgress = false
    private var catalogLoading = false
    private var webLoading = false

    private fun musicIsActive() = shownPage == R.id.nav_music &&
        lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)

    private fun suspendMusicWork() {
        if (!::musicSearch.isInitialized) return
        musicSearch.removeCallbacks(musicSearchRun)
        homeGeneration++
        homeRequests.forEach { it.cancel(true) }
        homeRequests = emptyList()
        homeLoading = false
        searchInterrupted = searchInterrupted || searchInProgress
        searchInProgress = false
        musicSeq++
        catalogTasks.forEach { it.cancel(true) }
        catalogTasks = emptyList()
        webTasks.forEach { it.cancel(true) }
        if (webTasks.isNotEmpty()) WebSearch.cancelSearch()
        webTasks = emptyList()
    }

    private fun resumeMusicWork() {
        if (!::musicSearch.isInitialized || !musicIsActive()) return
        if ((musicSearch.text?.length ?: 0) < 2) {
            News.checkOnLaunch()
            if (homeData.size == 4 && (homeNeedsRender || lastPins != pinnedIds())) renderHomeAgain()
            loadHome()
        } else if (searchInterrupted) {
            searchInterrupted = false
            searchInProgress = true
            musicSearch.post(musicSearchRun)
        }
    }
    // Изменения сыплются пачками (перенос, обложки в фоне) — перерисовываем один раз, а не на каждое.
    private val libraryRefresh = Runnable { refreshLibrary() }
    private val libraryListener: () -> Unit = {
        window.decorView.removeCallbacks(libraryRefresh)
        window.decorView.postDelayed(libraryRefresh, 400)
    }

    private fun setMusicSearchOpen(open: Boolean) {
        // Поиск вырастает из шапки плавно, а не срезается isVisible; клавиатура — синхронно с раскрытием.
        val actions = findViewById<View>(R.id.musicLinkActions)
        val box = actions // build 258: поле и кнопка ссылки — одна строка
        if (open) {
            Ui.expand(actions)
            box.post { showSearchHints() }
            musicSearch.requestFocus()
            musicSearch.post {
                getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                    ?.showSoftInput(musicSearch, 0)
            }
        } else {
            hideKeyboard()
            musicSearch.clearFocus()
            findViewById<View?>(R.id.searchHints)?.isVisible = false
            Ui.collapse(actions) { actions.isVisible = false; musicSearch.setText("") }
        }
    }

    /**
     * Подсказки до ввода: недавние запросы и любимые исполнители чипами,
     * тип подписан («запрос» / «исполнитель»), тап подставляет в поле.
     */
    private fun showSearchHints() {
        val box = findViewById<LinearLayout?>(R.id.searchHints) ?: return
        if (!findViewById<View>(R.id.musicLinkActions).isVisible) { box.isVisible = false; return }
        box.removeAllViews()
        val recent = RecentSearches.all(this)
        val artists = runCatching { Taste.favoriteArtistsFast(4) }.getOrDefault(emptyList())
        if (recent.isEmpty() && artists.isEmpty()) { box.isVisible = false; return }
        fun chip(label: String, value: String) {
            box.addView(TextView(this).apply {
                text = label
                textSize = 14f
                setTextColor(AuraDesign.TEXT_PRIMARY)
                setPadding(dp(16), dp(12), dp(16), dp(12)); minHeight = dp(48); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                isClickable = true; isFocusable = true
                background = AuraDesign.rippleCard(this@MainActivity, AuraDesign.RADIUS_ROW, AuraDesign.SURFACE_GLASS, AuraDesign.STROKE_SUBTLE)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = dp(8) }
                setOnClickListener { musicSearch.setText(value); musicSearch.setSelection(value.length) }
            })
        }
        recent.forEach { chip("↺  $it", it) }
        artists.filter { a -> recent.none { it.equals(a, true) } }
            .forEach { chip("♪  $it", it) }
        box.isVisible = true
    }

    private fun returnToMusicHome() {
        if (!::musicSearch.isInitialized) return
        if (findViewById<View>(R.id.musicLinkActions).isVisible || !musicSearch.text.isNullOrEmpty()) {
            setMusicSearchOpen(false)
        }
        val scroll = pages[R.id.nav_music] as? androidx.core.widget.NestedScrollView ?: return
        if (scroll.scrollY != 0) scroll.post { if (shownPage == R.id.nav_music) scroll.scrollTo(0, 0) }
    }

    private fun setupMusicPage() {
        musicSearch = findViewById(R.id.musicSearch)
        musicSearch.hint = "Песня, артист или ссылка…"
        findViewById<TextView>(R.id.brandGreeting).text = Aura.greeting()
        val searchBox = findViewById<View>(R.id.musicLinkActions)
        findViewById<View>(R.id.searchOpen).apply {
            setOnClickListener { setMusicSearchOpen(!searchBox.isVisible) }
            setOnLongClickListener { startVoiceSearch(); true }
        }
        findViewById<View?>(R.id.searchVoiceBtn)?.apply {
            setOnClickListener {
                MusicRecognizer.showSheet(
                    this@MainActivity,
                    onFound = { t -> Playback.playQueue(this@MainActivity, listOf(Playback.QItem(t, Library.localFor(t), t.url)), 0) },
                    onFallbackVoice = { startVoiceSearch() },
                    snack = { snack(it) },
                )
            }
            setOnLongClickListener { startVoiceSearch(); true }
        }
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (nav.selectedItemId == R.id.nav_music && searchBox.isVisible) returnToMusicHome()
                else { isEnabled = false; onBackPressedDispatcher.onBackPressed(); isEnabled = true }
            }
        })
        musicSearch.doAfterTextChanged {
            val q = it?.toString()?.trim().orEmpty()
            if (q.length < 2) showSearchHints() else findViewById<View?>(R.id.searchHints)?.isVisible = false
            findViewById<View>(R.id.musicResults).isVisible = q.length >= 2
            findViewById<View>(R.id.homeSection).isVisible = q.length < 2
            suspendMusicWork()
            searchInterrupted = q.length >= 2 && !musicIsActive()
            if (q.length >= 2) {
                searchInProgress = musicIsActive()
                // Одна загрузка везде: скелетоны вместо линейного прогресса.
                AuraSkeleton.fill(findViewById(R.id.catalogList), 5)
                if (musicIsActive()) musicSearch.postDelayed(musicSearchRun, 300)
            } else if (musicIsActive()) {
                resumeMusicWork()
            }
        }
        musicSearch.setOnEditorActionListener { _, _, _ ->
            val input = musicSearch.text?.toString()?.trim().orEmpty()
            if (ProfileBackup.publicUrl(input) != null) {
                musicSearch.removeCallbacks(musicSearchRun)
                musicSeq++
                returnToMusicHome()
                OpenMusic.show(this, input)
            }
            hideKeyboard()
            true
        }
        findViewById<View>(R.id.addMusicLink).setOnClickListener { OpenMusic.show(this) }
    }

    private fun setupLibraryPage() {
        library = LibraryPage(this, ::snack) { parent, t, local, status, video, onPlay ->
            trackRow(parent, t, local = local, status = status, video = video, onPlay = onPlay)
        }
        findViewById<View?>(R.id.libNewPlaylist)?.setOnClickListener {
            val input = android.widget.EditText(this).apply {
                hint = "Название плейлиста"
                setSingleLine(true)
                setPadding(dp(20), dp(14), dp(20), dp(14))
            }
            com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle("Новый плейлист")
                .setView(input)
                .setPositiveButton("Создать") { _, _ ->
                    val name = input.text?.toString()?.trim().orEmpty()
                    if (name.isNotEmpty()) {
                        Library.addPlaylist(name, "SoundAura", emptyList())
                        libraryStamp = null
                        refreshLibrary()
                        snack("Плейлист «$name» создан")
                    }
                }
                .setNegativeButton("Отмена", null)
                .show()
        }
    }

    private var homeLoaded = false
    private var homeLoading = false
    private var homeGeneration = 0
    private var homeRequests = emptyList<java.util.concurrent.Future<*>>()
    private var homeNeedsRender = false
    private var lastPins = emptySet<String>()
    private fun pinnedIds() = getSharedPreferences("library_ui",0).getStringSet("pins",emptySet()).orEmpty().toSet()

    /** Главная как в стриминговом сервисе: чарт России, популярные альбомы и исполнители. */
    /** Потянул главную вниз — честно перечитываем чарты и «Популярное», а не показываем кэш. */
    private fun refreshHome() {
        if (!musicIsActive()) return
        homeLoaded = false
        homeLoading = false
        homeGeneration++
        snack("Обновляю главную…")
        loadHome()
    }

    private fun attachPullToRefresh() {
        val page = pages[R.id.nav_music] ?: return
        val scroll = findScroll(page) ?: return
        var downY = 0f
        var armed = false
        scroll.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> { downY = e.rawY; armed = scroll.scrollY == 0 }
                android.view.MotionEvent.ACTION_MOVE -> {
                    if (armed && scroll.scrollY == 0 && e.rawY - downY > dp(110)) {
                        armed = false
                        scroll.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                        refreshHome()
                    }
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> armed = false
            }
            false // прокрутку не перехватываем: жест только добавляет обновление
        }
    }

    private fun findScroll(v: View): androidx.core.widget.NestedScrollView? {
        if (v is androidx.core.widget.NestedScrollView) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) findScroll(v.getChildAt(i))?.let { return it }
        return null
    }

    private fun loadHome() {
        if (homeLoaded || homeLoading || !musicIsActive()) return
        homeLoading = true
        val home = findViewById<LinearLayout>(R.id.homeSection)
        if (home.childCount == 0) renderHome(home, emptyList(), emptyList(), emptyList(), emptyList(), last = false) // каркас сразу
        loadHomePhase(home, ++homeGeneration, offline = true)
    }

    private fun loadHomePhase(home: LinearLayout, generation: Int, offline: Boolean) {
        fun <T> load(f: () -> T) = pool { if (offline) Http.fromDisk(f) else f() }
        val chart = load { Catalog.chartRu() }
        val world = load { Catalog.chartWorld() }
        val albums = load { Catalog.topAlbums() }
        val artists = load { Catalog.topArtists() }
        homeRequests = listOf(chart, world, albums, artists)
        thread {
            val c = runCatching { chart.get() }.getOrDefault(emptyList())
            val w = runCatching { world.get() }.getOrDefault(emptyList())
            val al = runCatching { albums.get() }.getOrDefault(emptyList())
            val ar = runCatching { artists.get() }.getOrDefault(emptyList())
            runOnUiThread {
                if (generation != homeGeneration || !musicIsActive()) return@runOnUiThread
                homeRequests = emptyList()
                if (!offline || c.isNotEmpty() || w.isNotEmpty() || al.isNotEmpty() || ar.isNotEmpty()) {
                    renderHome(home, c, w, al, ar, last = !offline)
                }
                if (offline) loadHomePhase(home, generation, offline = false)
            }
        }
    }

    // Последние данные главной — чтобы перерисовать её, когда пришли новинки.
    private var homeData: List<Any> = emptyList()
    private val newsListener: () -> Unit = { homeData.takeIf { it.size == 4 }?.let { renderHomeAgain() } }

    @Suppress("UNCHECKED_CAST")
    private fun renderHomeAgain() {
        if (!musicIsActive() || (musicSearch.text?.length ?: 0) >= 2) {
            homeNeedsRender = true
            return
        }
        homeNeedsRender = false
        val d = homeData
        renderHome(findViewById(R.id.homeSection), d[0] as List<Track>, d[1] as List<Track>, d[2] as List<Album>, d[3] as List<Artist>, last = false)
    }

    /** Полка карточек с заголовком раздела (с мягким правым fading edge). */
    private fun shelf(home: LinearLayout, title: String, action: String? = null, onAction: (() -> Unit)? = null, fill: (LinearLayout) -> Unit) {
        home.addView(sectionHeader(title, action, onAction))
        val (scroll, inner) = HomeViews.shelf(this)
        fill(inner)
        home.addView(scroll)
    }

    /**
     * Главная SoundAura: «Аура дня», плитки разделов (чарт России, новинки, мировой чарт, радио),
     * недавно слушали, ваши исполнители, популярное.
     */
    private fun renderHome(home: LinearLayout, c: List<Track>, w: List<Track>, al: List<Album>, ar: List<Artist>, last: Boolean) {
        if (last) homeLoading = false
        if (isDestroyed) return
        homeData = listOf(c, w, al, ar)
        home.removeAllViews()

        // 1. Флагманская «Моя волна» — главный центр экрана
        val fav = Taste.favoriteArtistsFast(3) { if (!isDestroyed && homeData.size == 4) renderHomeAgain() }
        home.addView(HomeViews.hero(
            this,
            if (fav.isEmpty()) "Бесконечный поток музыки под ваш вкус"
            else fav.joinToString(", ") + " и новое по вашим тегам",
            onCreateStation = { CustomStations.showBuilderSheet(this, ::snack) { renderHomeAgain() } },
        ) { HomeViews.playAura(this) })

        // 2. Компактные быстрые капсулы 2×2 (без рамок и разномастных квадратов)
        val favs = Library.favorites
        val recent = History.all.filter { it.kind == Kind.MUSIC }.distinctBy { Library.looseKey(it.track) }.take(16)
        val releases = News.releases
        val quickTiles = listOf(
            QuickTile(
                title = "Любимое",
                subtitle = HomeViews.formatQuickSubtitle(favs.size, "Ваши треки"),
                coverUrl = favs.firstOrNull()?.cover,
                accentColor = 0xFFE04098.toInt(),
            ) {
                if (favs.isNotEmpty()) Playback.playQueue(this, favs.map { Playback.QItem(it, Library.localFor(it), it.url) }, 0)
                else showPage(R.id.nav_library)
            },
            QuickTile(
                title = "Недавнее",
                subtitle = recent.firstOrNull()?.track?.artist?.ifBlank { "История" } ?: "История",
                coverUrl = recent.firstOrNull()?.track?.cover,
                accentColor = 0xFF7C3AED.toInt(),
            ) {
                if (recent.isNotEmpty()) Playback.playQueue(this, recent.map { r -> Playback.QItem(r.track, r.local ?: Library.localFor(r.track), r.sourceUrl, r.pageUrl) }, 0)
                else showPage(R.id.nav_library)
            },
            QuickTile(
                title = "Чарт России",
                subtitle = HomeViews.formatQuickSubtitle(c.size, "Топ дня"),
                coverUrl = c.firstOrNull()?.cover,
                accentColor = 0xFF3B82F6.toInt(),
            ) { startFadeActivity(CollectionActivity.list(this, CollectionActivity.LIST_RU)) },
            QuickTile(
                title = "Новинки",
                subtitle = ReleaseRadar.homeSectionModel(this).subtitle,
                coverUrl = releases.firstOrNull()?.album?.cover,
                accentColor = 0xFF8B5CF6.toInt(),
            ) { ReleaseRadar.showSheet(this, ::snack, true) },
        )
        val sections = linkedMapOf<String,List<View>>()
        var sectionStart = home.childCount
        fun finishSection(key:String) {
            sections[key] = (sectionStart until home.childCount).map { home.getChildAt(it) }
            sectionStart = home.childCount
        }
        home.addView(HomeViews.compactQuickPills(this, quickTiles))

        finishSection("quick")
        lastPins = pinnedIds()
        val pinned = Library.playlists.filter { it.id in lastPins }
        if (pinned.isNotEmpty()) {
            home.addView(sectionHeader("Закреплено", "Все · ${pinned.size}") {
                showChoiceSheet(this,"Закреплённые плейлисты",pinned.map { it.name to "Треков · ${it.tracks.size}" }) {
                    startActivity(CollectionActivity.playlist(this,pinned[it].id))
                }
            })
            pinned.take(3).forEach { list ->
                val activity = this
                val row = LinearLayout(activity).apply {
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    minimumHeight = dp(68)
                    setPadding(dp(12), dp(10), dp(8), dp(10))
                    isClickable = true
                    isFocusable = true
                    background = AuraDesign.rippleCard(activity, AuraDesign.RADIUS_CARD, AuraDesign.SURFACE_GLASS, AuraDesign.STROKE_SUBTLE)
                    setOnClickListener { Rows.openPlaylist(activity, list.id, getChildAt(0)) }
                }
                row.addView(com.google.android.material.imageview.ShapeableImageView(activity).apply {
                    scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                    shapeAppearanceModel = com.google.android.material.shape.ShapeAppearanceModel.builder()
                        .setAllCornerSizes(dp(12).toFloat()).build()
                    Images.into(this, list.tracks.firstOrNull()?.cover, R.drawable.ph_cover)
                }, LinearLayout.LayoutParams(dp(50), dp(50)))
                row.addView(TextView(activity).apply {
                    text = list.name
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    typeface = androidx.core.content.res.ResourcesCompat.getFont(activity, R.font.onest_semibold)
                    textSize = 15.5f
                    setTextColor(AuraDesign.TEXT_PRIMARY)
                    setPadding(dp(12), 0, dp(8), 0)
                }, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(android.widget.ImageButton(activity).apply {
                    setImageResource(R.drawable.ic_play_arrow)
                    setColorFilter(AuraDesign.readableAccent(activity))
                    setBackgroundResource(R.drawable.bg_icon_ghost)
                    contentDescription = "Слушать ${list.name}"
                    isEnabled = list.tracks.isNotEmpty()
                    setOnClickListener {
                        Playback.playQueue(activity, list.tracks.map { Playback.QItem(it, Library.localFor(it), it.url) }, 0)
                    }
                }, LinearLayout.LayoutParams(dp(48), dp(48)))
                home.addView(row, LinearLayout.LayoutParams(-1, -2).apply {
                    bottomMargin = dp(8)
                })
            }
        }
        finishSection("pins")
        if (CustomStations.all(this).isNotEmpty()) {
            home.addView(sectionHeader("Свои волны"))
            home.addView(CustomStations.buildHomeStrip(this, ::snack) { renderHomeAgain() })
        }

        finishSection("stations")
        // 3. Подборки дня — чистый вертикальный список без обрезанного текста
        if (Playback.nowPlayingKey == null) SoundDesk.last(this)?.let { label ->
            home.addView(sectionHeader("Продолжить слушать", "Включить") { SoundDesk.restore(this) })
            home.addView(LinearLayout(this).apply {
                gravity = android.view.Gravity.CENTER_VERTICAL
                minimumHeight = dp(52)
                setPadding(dp(14), dp(10), dp(14), dp(10))
                isClickable = true
                isFocusable = true
                background = AuraDesign.rippleCard(this@MainActivity, AuraDesign.RADIUS_ROW, AuraDesign.SURFACE_GLASS, AuraDesign.STROKE_SUBTLE)
                setOnClickListener { SoundDesk.restore(this@MainActivity) }
                addView(TextView(this@MainActivity).apply {
                    text = label
                    setTextColor(AuraDesign.TEXT_PRIMARY)
                    typeface = androidx.core.content.res.ResourcesCompat.getFont(this@MainActivity, R.font.onest_medium)
                    textSize = 15f
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(TextView(this@MainActivity).apply {
                    text = "›"
                    textSize = 20f
                    setTextColor(AuraDesign.TEXT_TERTIARY)
                    setPadding(dp(8), 0, 0, 0)
                })
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
        finishSection("resume")
        home.addView(sectionHeader("Подборки дня", "Все миксы") { PersonalMixes.collections(this) })
        val mixList = AuraDesign.groupContainer(this)
        val mixModes = listOf(
            PersonalMixes.Mode.MOOD,
            PersonalMixes.Mode.REDISCOVER,
            PersonalMixes.Mode.DISCOVER,
            PersonalMixes.Mode.LIKES,
        )
        mixModes.forEachIndexed { idx, mode ->
            mixList.addView(HomeViews.mixRow(this, mode) { PersonalMixes.play(this, mode) })
            if (idx < mixModes.lastIndex) mixList.addView(AuraDesign.divider(this, 70))
        }
        home.addView(mixList)
        finishSection("mix")

        // 4. Недавно слушали — разворачивающийся вертикальный список (0 горизонтальной прокрутки!)
        if (recent.isNotEmpty()) {
            home.addView(sectionHeader("Недавно слушали", "Вся история") { showPage(R.id.nav_library) })
            val recQueue = recent.map { r -> Playback.QItem(r.track, r.local ?: Library.localFor(r.track), r.sourceUrl, r.pageUrl) }
            val recViews = recent.mapIndexed { idx, e ->
                trackRow(home, e.track, local = e.local ?: Library.localFor(e.track), onPlay = {
                    Playback.playQueue(this, recQueue, idx)
                })
            }
            home.addView(HomeViews.expandableList(this, 4, recViews, "Показать ещё"))
        }

        finishSection("recent")
        // 5. Чарт России — разворачивающийся вертикальный список (сразу топ-5 + кнопка раскрытия)
        if (c.isNotEmpty()) {
            home.addView(sectionHeader("Чарт России", "Открыть") { startFadeActivity(CollectionActivity.list(this, CollectionActivity.LIST_RU)) })
            val chartQueue = c.map { Playback.QItem(it, Library.localFor(it), it.url) }
            val chartViews = c.take(20).mapIndexed { idx, tr ->
                trackRow(home, tr, local = Library.localFor(tr), onPlay = {
                    Playback.playQueue(this, chartQueue, idx)
                })
            }
            home.addView(HomeViews.expandableList(this, 5, chartViews, "Показать ещё"))
        }

        finishSection("ru")
        // 6. Ваши исполнители — разворачивающаяся вертикальная сетка 3×2 (без свайпов вбок!)
        val mine = Taste.favoriteArtistsFast(12)
        if (mine.isNotEmpty()) {
            home.addView(sectionHeader("Ваши исполнители"))
            val artistViews = mine.map { name ->
                val card = Rows.card(this, home, name, null, null, true) { v -> Rows.openArtist(this, name, v.findViewById(R.id.cardImage)) }
                pool {
                    val a = runCatching { Catalog.artistByName(name) }.getOrNull()
                    a?.picture?.let { pic ->
                        runOnUiThread { if (!isDestroyed) Images.into(card.findViewById(R.id.cardImage), pic, R.drawable.ph_artist) }
                    }
                }
                card
            }
            home.addView(HomeViews.expandableGrid(this, 3, 2, artistViews, "Все исполнители")) // 3 колонки: квадратные карточки, не полуовалы
        }

        finishSection("mine")
        // 7. Мировой чарт — разворачивающийся вертикальный список
        if (w.isNotEmpty()) {
            home.addView(sectionHeader("Мировой чарт", "Открыть") { startFadeActivity(CollectionActivity.list(this, CollectionActivity.LIST_WORLD)) })
            val worldQueue = w.map { Playback.QItem(it, Library.localFor(it), it.url) }
            val worldViews = w.take(15).mapIndexed { idx, tr ->
                trackRow(home, tr, local = Library.localFor(tr), onPlay = {
                    Playback.playQueue(this, worldQueue, idx)
                })
            }
            home.addView(HomeViews.expandableList(this, 4, worldViews, "Показать ещё"))
        }

        finishSection("world")
        // 8. Популярные альбомы — разворачивающаяся вертикальная сетка 2×2
        if (al.isNotEmpty()) {
            home.addView(sectionHeader("Популярные альбомы"))
            val albumViews = al.take(10).map { Rows.albumCard(this, home, it) }
            home.addView(HomeViews.expandableGrid(this, 2, 2, albumViews, "Все альбомы"))
        }

        finishSection("albums")
        FlowTools.layout(this,home,sections) { renderHomeAgain() }
        if (last) {
            homeLoaded = c.isNotEmpty() || al.isNotEmpty()
        }
    }

    private val homePool = java.util.concurrent.Executors.newCachedThreadPool()
    private fun <T> pool(f: () -> T) = homePool.submit<T> { f() }

    /** Заголовок раздела, справа — необязательная кнопка. */
    private fun sectionHeader(title: String, action: String? = null, onAction: (() -> Unit)? = null): View =
        Rows.sectionHeader(this, title, action, onAction)

    /** Поиск: каталоги (быстро, с обложками) + SoundCloud и YouTube (дольше, но там есть всё). */
    private fun runMusicSearch() {
        val q = musicSearch.text?.toString()?.trim().orEmpty()
        if (!musicIsActive() || q.length < 2) return
        RecentSearches.remember(this, q)
        val seq = ++musicSeq
        catalogLoading = true
        val catalog = findViewById<LinearLayout>(R.id.catalogList)
        val web = findViewById<LinearLayout>(R.id.webList)
        web.removeAllViews()
        webDrawn = emptyList()
        webQueue = emptyList()
        webLoading = true
        val shelves = findViewById<LinearLayout>(R.id.searchShelves)
        shelves.removeAllViews()
        val shelvesTask = pool {
            // Исполнители и альбомы — как в стриминговом сервисе.
            val artists = runCatching { Catalog.searchArtists(q) }.getOrDefault(emptyList())
                .filter { WebSearch.relevance(q, WebResult("", it.name, it.name, 0, "")) >= 0.5 }
                .distinctBy { Match.norm(it.name) }.take(6)
            if (seq != musicSeq) return@pool
            val albums = runCatching { Catalog.searchAlbums(q) }.getOrDefault(emptyList())
                .distinctBy { Match.norm(it.title + " " + it.artist) }.take(12)
            runOnUiThread {
                if (seq != musicSeq) return@runOnUiThread
                shelves.removeAllViews()
                if (artists.isNotEmpty()) {
                    shelves.addView(sectionHeader("Исполнители"))
                    val (scroll, inner) = Rows.shelf(this)
                    artists.forEach { inner.addView(Rows.artistCard(this, inner, it)) }
                    shelves.addView(scroll)
                }
                if (albums.isNotEmpty()) {
                    shelves.addView(sectionHeader("Альбомы"))
                    val (scroll, inner) = Rows.shelf(this)
                    albums.forEach { inner.addView(Rows.albumCard(this, inner, it)) }
                    shelves.addView(scroll)
                }
            }
        }
        val songsTask = pool {
            val found = runCatching { MusicSearch.search(q) }.getOrDefault(emptyList())
            catalogKeys = found.map { Match.searchKey(it) }.toSet()
            runOnUiThread {
                if (seq != musicSeq) return@runOnUiThread
                catalogLoading = false
                if (!webLoading) searchInProgress = false
                findViewById<View>(R.id.catalogEmpty).isVisible = found.isEmpty()
                Rows.cancelChunked(catalog)
                catalog.removeAllViews()
                // Результаты — это список: дальше играют следующие песни из него (и свайп по плееру).
                val items = found.map { Playback.QItem(it, Library.localFor(it), it.url) }
                Rows.fillChunked(catalog, found, firstChunk = 12, chunkSize = 12) { i, t ->
                    trackRow(catalog, t, onPlay = { Playback.playQueue(this, items, i) })
                }
                Streams.prefetchMany(found, 4) // к нажатию ▶ полная версия уже готова
            }
        }
        catalogTasks = listOf(shelvesTask, songsTask)
        val collected = mutableListOf<Pair<WebResult, Double>>()
        val failed = mutableListOf<String>()
        var answered = 0
        webTasks = WebSearch.searchAll(q, onResults = { src, results, err ->
            val scored = results.map { it to WebSearch.relevance(q, it) }.filter { it.second >= 0.34 }
            synchronized(collected) {
                collected += scored
                if (err != null) failed += "$src ($err)"
                answered++
                postWeb(seq, q, rankWeb(collected), answered, done = false, failed.toList())
            }
        }, onDone = {
            synchronized(collected) {
                postWeb(seq, q, rankWeb(collected), answered, done = true, failed.toList())
            }
        })
    }

    private class WebState(val seq: Int, val q: String, val shown: List<WebResult>, val answered: Int, val done: Boolean, val failed: List<String>)
    @Volatile private var webPending: WebState? = null
    private var webScheduled = false
    private var webLastDraw = 0L
    private var webDrawn: List<WebResult> = emptyList()
    @Volatile private var catalogKeys: Set<String> = emptySet() // build 258: веб не дублирует каталог
    private var webQueue: List<Playback.QItem> = emptyList()

    private fun postWeb(seq: Int, q: String, shown: List<WebResult>, answered: Int, done: Boolean, failed: List<String>) {
        runOnUiThread {
            if (seq != musicSeq) return@runOnUiThread
            webPending = WebState(seq, q, shown, answered, done, failed)
            if (webScheduled) return@runOnUiThread
            webScheduled = true
            val wait = (350 - (System.currentTimeMillis() - webLastDraw)).coerceAtLeast(0)
            musicSearch.postDelayed({
                webScheduled = false
                val st = webPending ?: return@postDelayed
                if (st.seq != musicSeq) return@postDelayed
                webLastDraw = System.currentTimeMillis()
                showWeb(st.q, st.shown, st.answered, st.done, st.failed)
            }, wait)
        }
    }

    /** Похожие на запрос — выше; совсем непохожие не показываем; одна песня с разных сайтов — одной карточкой. */
    private fun rankWeb(all: List<Pair<WebResult, Double>>): List<WebResult> {
        val seenUrl = HashSet<String>()
        val seenTrack = HashSet<String>()
        return all
            .sortedByDescending { it.second }
            .map { it.first }
            .filter { w ->
                val tk = Match.searchKey(w.track())
                seenUrl.add(w.url.substringBefore('?').trimEnd('/')) && tk !in catalogKeys && (tk.isBlank() || seenTrack.add(tk))
            }
            .let { sorted ->
                val perSource = HashMap<String, Int>()
                val (head, tail) = sorted.partition { (perSource.merge(it.source, 1, Int::plus) ?: 0) <= 4 }
                head + tail
            }
            .take(40)
    }

    private fun showWeb(q: String, shown: List<WebResult>, answered: Int, done: Boolean, failed: List<String> = emptyList()) {
        val web = findViewById<LinearLayout>(R.id.webList)
        webLoading = !done
        if (done && !catalogLoading) searchInProgress = false
        val hint = findViewById<TextView>(R.id.webHint)
        hint.isVisible = shown.isEmpty()
        hint.text = if (done) "Ничего не найдено" else "Поиск…"
        if (shown == webDrawn) return
        val previous = webDrawn.mapIndexed { i, result -> result to web.getChildAt(i) }.toMap()
        val wanted = shown.toHashSet()
        previous.forEach { (result, row) -> if (result !in wanted) web.removeView(row) }
        webDrawn = shown
        webQueue = shown.map { w ->
            Playback.QItem(w.track(), null, null, if (w.direct) null else w.url, if (w.direct) w.url else null, w.source)
        }
        // Оставляем общий префикс на месте, затем выстраиваем хвост, сохраняя готовые строки и обложки.
        var moving = false
        shown.forEachIndexed { index, result ->
            val row = previous[result]
            if (row == null) {
                val item = webQueue[index]
                web.addView(trackRow(web, item.track, pageUrl = item.pageUrl, directUrl = item.directUrl,
                    directSource = result.source, subtitle = listOf(result.source, result.artist)
                        .filter { it.isNotBlank() }.joinToString(" · "),
                    onPlay = {
                        val position = webDrawn.indexOf(result)
                        if (position >= 0) Playback.playQueue(this, webQueue, position)
                    }))
            } else if (moving || web.getChildAt(index) !== row) {
                moving = true
                web.bringChildToFront(row)
            }
            if (row == null && index < web.childCount - 1) moving = true
        }
    }

    private fun statusOf(t: Track, local: SavedFile?) = Rows.statusOf(t, local)

    // Медиатека не на экране — не пересобираем её зря (тысячи песен), обновим при открытии вкладки.
    private var libraryDirty = true
    private var libraryStamp: Triple<Long, Long, Int>? = null
    private fun refreshLibrary() {
        val libraryPage = library
        if (shownPage != R.id.nav_library || libraryPage == null) { libraryDirty = true; return }
        libraryDirty = false
        // Пересобираем, только если данные действительно изменились: раньше список строился заново при каждом входе во вкладку.
        val stamp = Triple(Library.version, History.version, Jobs.version)
        if (stamp == libraryStamp) return
        libraryStamp = stamp
        libraryPage.refresh()
    }

    /** Строка песни — общая с экранами исполнителя и альбома. */
    private fun trackRow(
        parent: ViewGroup, t: Track, pageUrl: String? = null, local: SavedFile? = null,
        subtitle: String? = null, onPlay: (() -> Unit)? = null,
        directUrl: String? = null, directSource: String? = null,
        status: String? = null, video: Boolean = false, number: Int? = null,
    ): View = Rows.track(this, parent, t, ::snack, pageUrl, local, subtitle, onPlay, directUrl, directSource, status, video, number,
        beforePlay = { hideKeyboard() })

    private fun hideKeyboard() {
        getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.hideSoftInputFromWindow(window.decorView.windowToken, 0)
    }

    // Android разрешает читать буфер обмена, только когда окно в фокусе.
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) return
        pendingClipAction?.let { action ->
            pendingClipAction = null
            runClipAction(action)
            return
        }
        if (::input.isInitialized && input.text.isNullOrBlank()) pasteFromClipboard(force = false)
    }

    private fun runClipAction(action: String) {
        val clip = getSystemService(ClipboardManager::class.java).primaryClip
        val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
        val url = Links.extract(text)
        if (url == null) {
            showPage(R.id.nav_download)
            snack("В буфере обмена нет ссылки — скопируйте её и попробуйте снова")
            return
        }
        if (action == ACTION_PASTE_LINKS) {
            TransferActivity.open(this, url, text)
        } else {
            DownloadService.enqueue(this, url, Links.defaultFormat(url), text)
            showPage(R.id.nav_jobs)
        }
    }

    /** Сам подставляет только новые ссылки: уже скачанные и стёртые крестиком — нет. */
    private fun pasteFromClipboard(force: Boolean) {
        if (!::input.isInitialized) return
        val clip = runCatching { getSystemService(ClipboardManager::class.java).primaryClip }.getOrNull()
        val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
        val url = Links.extract(text)
        if (url == null) {
            if (force) snack("В буфере обмена нет ссылки")
            return
        }
        if (!force && (url == prefs.getString("dismissed", null) || Jobs.all.any { it.url == url })) return
        input.setText(url)
        input.setSelection(url.length)
    }

    private fun download() {
        val url = Links.extract(input.text.toString())
        if (url == null) {
            inputLayout.error = "Вставьте ссылку или выберите песню из поиска"
            return
        }
        DownloadService.enqueue(this, url, FormatPicker.selected(formats), input.text.toString())
        input.setText("")
        showPage(R.id.nav_jobs)
    }

    private fun refreshSummary() {
        val all = Jobs.all
        val active = all.filter { it.active }
        nav.setBadge(R.id.nav_jobs, active.size)
        if (::activeCard.isInitialized) {
            activeCard.isVisible = active.isNotEmpty()
            if (active.isNotEmpty()) {
                val running = active.firstOrNull { it.status == Status.RUNNING }
                activeTitle.text = when {
                    running == null -> "В очереди: ${active.size}"
                    active.size == 1 -> "Скачиваю: ${running.title}"
                    else -> "Скачиваю ${active.size}: ${running.title}"
                }
                val p = running?.progress ?: 0f
                if (activeProgress.isIndeterminate != (p <= 0f)) {
                    activeProgress.isVisible = false
                    activeProgress.isIndeterminate = p <= 0f
                    activeProgress.isVisible = true
                }
                if (p > 0f) activeProgress.setProgressCompat((p * 10).toInt(), true)
            }
        }
        val hasFinished = all.any { !it.active }
        toolbar.menu.findItem(R.id.action_clear)?.isVisible = hasFinished
        findViewById<View?>(R.id.jobsClearBtn)?.isVisible = hasFinished
    }

    // ---------------- Загрузки ----------------

    private fun setupJobsPage() {
        jobsEmpty = findViewById(R.id.jobsEmpty)
        kinds = findViewById(R.id.kinds)
        sitePicker = findViewById(R.id.jobsSource)
        sitePicker.setOnClickListener {
            val items=Jobs.all.filter { kindFilter==null || it.kind==kindFilter }
            val sources=items.groupingBy { it.site }.eachCount().toList().sortedByDescending { it.second }
            val choices=listOf("Все сервисы" to items.size.toString()) + sources.map { it.first to it.second.toString() }
            showChoiceSheet(this,"Источник загрузки",choices,1+sources.indexOfFirst { it.first==siteFilter }) { pos ->
                siteFilter=sources.getOrNull(pos-1)?.first
                refreshJobs()
            }
        }
        playAll = findViewById(R.id.playAll)
        findViewById<View?>(R.id.jobsClearBtn)?.setOnClickListener { Jobs.clearFinished() }
        kinds.check(R.id.kindAll)
        kinds.addOnButtonCheckedListener { _, id, checked ->
            if (!checked) return@addOnButtonCheckedListener
            kindFilter = when (id) {
                R.id.kindMusic -> Kind.MUSIC
                R.id.kindVideo -> Kind.VIDEO
                else -> null
            }
            siteFilter = null
            refreshJobs()
        }
        playAll.setOnClickListener {
            val queue = adapter.items.filter { it.status == Status.DONE && it.kind == Kind.MUSIC }
                .flatMap { j -> j.files.map { it to j.album } }
            Playback.play(this, queue, 0)
        }
        findViewById<android.widget.EditText>(R.id.jobsQuery).doAfterTextChanged { refreshJobs() }
        val list = findViewById<RecyclerView>(R.id.jobsList)
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = adapter
        list.itemAnimator?.changeDuration = 0 // без мигания при обновлении прогресса

        // Смахнуть завершённую загрузку — убрать из списка (файл остаётся). С возможностью вернуть.
        ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(0, ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT) {
            override fun onMove(rv: RecyclerView, vh: RecyclerView.ViewHolder, t: RecyclerView.ViewHolder) = false
            override fun getSwipeDirs(rv: RecyclerView, vh: RecyclerView.ViewHolder): Int {
                val job = adapter.items.getOrNull(vh.bindingAdapterPosition) ?: return 0
                return if (job.active) 0 else super.getSwipeDirs(rv, vh)
            }
            override fun onSwiped(vh: RecyclerView.ViewHolder, direction: Int) {
                val job = adapter.items.getOrNull(vh.bindingAdapterPosition) ?: return
                val pos = Jobs.all.indexOfFirst { it.id == job.id }
                Jobs.remove(job.id)
                auraSnack("Убрано из списка", Snackbar.LENGTH_LONG, "Вернуть") {
                    Jobs.restore(job, pos)
                }
            }
        }).attachToRecyclerView(list)
    }

    /** Пересобрать список с учётом фильтров «Музыка/Видео» и сервиса. */
    private fun refreshJobs() {
        if (!::jobsEmpty.isInitialized) return
        val all = Jobs.all
        val byKind = all.filter { kindFilter == null || it.kind == kindFilter }
        val sites=byKind.mapTo(hashSetOf()) { it.site }
        if(sites.none { it==siteFilter } || sites.size<2) siteFilter=null
        sitePicker.isVisible=sites.size>1
        val filterLabel=(siteFilter ?: "Все сервисы")+"  ▾"
        if (sitePicker.text.toString()!=filterLabel) sitePicker.text=filterLabel

        val query = findViewById<android.widget.EditText>(R.id.jobsQuery).text.toString().trim()
        val shown = byKind.filter { j ->
            (siteFilter == null || j.site == siteFilter) && (query.isEmpty() || j.title.contains(query, true) ||
                j.album.orEmpty().contains(query, true) || j.files.any { it.name.contains(query, true) })
        }
        adapter.submit(shown)
        playAll.isVisible = kindFilter == Kind.MUSIC && shown.any { it.status == Status.DONE }
        jobsEmpty.isVisible = shown.isEmpty()
        findViewById<TextView>(R.id.emptyTitle).text = when {
            query.isNotEmpty() -> "Ничего не найдено"
            all.isEmpty() -> "Пока ничего не скачано"
            kindFilter == Kind.MUSIC -> "Музыки пока нет"
            kindFilter == Kind.VIDEO -> "Видео пока нет"
            else -> "Ничего не найдено"
        }
        findViewById<ImageView>(R.id.emptyIcon).setImageResource(
            when (kindFilter) { Kind.MUSIC -> R.drawable.ic_library_music; Kind.VIDEO -> R.drawable.ic_video_library; else -> R.drawable.ic_download }
        )
    }

    inner class JobsAdapter : RecyclerView.Adapter<JobHolder>() {
        var items: List<Job> = emptyList()
            private set

        @android.annotation.SuppressLint("NotifyDataSetChanged")
        fun submit(list: List<Job>) {
            items = list
            notifyDataSetChanged()
        }

        fun update(job: Job) {
            val i = items.indexOfFirst { it.id == job.id }
            if (i >= 0) notifyItemChanged(i) else refreshJobs()
        }

        override fun getItemCount() = items.size
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            JobHolder(LayoutInflater.from(parent.context).inflate(R.layout.item_job, parent, false))
        override fun onBindViewHolder(holder: JobHolder, position: Int) = holder.bind(items[position])
    }

    inner class JobHolder(v: View) : RecyclerView.ViewHolder(v) {
        private val card: MaterialCardView = v.findViewById(R.id.card)
        private val iconBox: View = v.findViewById(R.id.iconBox)
        private val icon: ImageView = v.findViewById(R.id.icon)
        private val cover: ImageView = v.findViewById(R.id.cover)
        private val coverBadge: ImageView = v.findViewById(R.id.coverBadge)
        private val title: TextView = v.findViewById(R.id.title)
        private val subtitle: TextView = v.findViewById(R.id.subtitle)
        private val progress: LinearProgressIndicator = v.findViewById(R.id.progress)
        private val btnOpen: View = v.findViewById(R.id.btnOpen)
        private val btnRetry: View = v.findViewById(R.id.btnRetry)
        private val btnCancel: View = v.findViewById(R.id.btnCancel)
        private val btnShare: View = v.findViewById(R.id.btnShare)
        private val btnDelete: View = v.findViewById(R.id.btnDelete)
        private val btnRemove: View = v.findViewById(R.id.btnRemove)
        private val btnExternal: View = v.findViewById(R.id.btnExternal)
        // ChipGroup переносит «таблетки» на следующую строку, если не влезают.
        private val servicesRow: ViewGroup = v.findViewById(R.id.servicesRow)

        fun bind(job: Job) {
            title.text = job.title
            val media = if (job.format == Format.MP3) R.drawable.ic_music_note else R.drawable.ic_movie
            val (iconRes, bg, fg) = when (job.status) {
                Status.FAILED -> Triple(R.drawable.ic_error_outline, M.attr.colorErrorContainer, M.attr.colorOnErrorContainer)
                Status.CANCELLED -> Triple(R.drawable.ic_close, M.attr.colorSurfaceContainerHighest, M.attr.colorOnSurfaceVariant)
                Status.DONE -> Triple(media, M.attr.colorPrimary, M.attr.colorOnPrimary)
                Status.QUEUED -> Triple(R.drawable.ic_schedule, M.attr.colorSecondaryContainer, M.attr.colorOnSecondaryContainer)
                Status.RUNNING -> Triple(media, M.attr.colorPrimaryContainer, M.attr.colorOnPrimaryContainer)
            }
            icon.setImageResource(iconRes)
            iconBox.backgroundTintList = ColorStateList.valueOf(MaterialColors.getColor(iconBox, bg))
            icon.imageTintList = ColorStateList.valueOf(MaterialColors.getColor(icon, fg))

            // Обложка: из файла или превью источника. Пока грузится — значок.
            val pos = bindingAdapterPosition
            val bmp = Covers.get(this@MainActivity, job) { if (pos != RecyclerView.NO_POSITION) adapter.notifyItemChanged(pos) }
            cover.isVisible = bmp != null
            icon.isVisible = bmp == null
            if (bmp != null) cover.setImageBitmap(bmp)
            // На обложке — маленький значок состояния (ошибка, отмена, очередь).
            val badge = when (job.status) {
                Status.FAILED -> Triple(R.drawable.ic_error_outline, M.attr.colorErrorContainer, M.attr.colorOnErrorContainer)
                Status.CANCELLED -> Triple(R.drawable.ic_close, M.attr.colorSurfaceContainerHighest, M.attr.colorOnSurfaceVariant)
                Status.QUEUED -> Triple(R.drawable.ic_schedule, M.attr.colorSecondaryContainer, M.attr.colorOnSecondaryContainer)
                else -> null
            }
            coverBadge.isVisible = bmp != null && badge != null
            if (badge != null) {
                coverBadge.setImageResource(badge.first)
                coverBadge.backgroundTintList = ColorStateList.valueOf(MaterialColors.getColor(coverBadge, badge.second))
                coverBadge.imageTintList = ColorStateList.valueOf(MaterialColors.getColor(coverBadge, badge.third))
            }

            subtitle.text = when (job.status) {
                Status.QUEUED -> "${job.format.label} · в очереди"
                Status.RUNNING -> listOf(if (job.progress > 0) "${job.progress.toInt()}%" else "", job.detail)
                    .filter { it.isNotEmpty() }.joinToString(" · ").ifEmpty { "Подключаюсь…" }
                Status.DONE -> job.detail.ifEmpty { "Готово" }
                Status.FAILED -> job.error
                Status.CANCELLED -> "Отменено"
            }
            subtitle.setTextColor(MaterialColors.getColor(subtitle, if (job.status == Status.FAILED) M.attr.colorError else M.attr.colorOnSurfaceVariant))

            progress.isVisible = job.active
            if (job.active) {
                val indeterminate = job.status == Status.QUEUED || job.progress <= 0f
                if (progress.isIndeterminate != indeterminate) {
                    progress.isVisible = false // индикатор меняет режим только скрытым
                    progress.isIndeterminate = indeterminate
                    progress.isVisible = true
                }
                if (!indeterminate) progress.setProgressCompat((job.progress * 10).toInt(), true)
            }

            bindServices(job)

            val finished = job.status == Status.FAILED || job.status == Status.CANCELLED
            btnCancel.isVisible = job.active
            // Слушать/смотреть можно уже во время загрузки: по ссылке на поток или готовые треки альбома.
            val canPlayNow = job.status == Status.RUNNING && job.playable
            btnOpen.isVisible = job.status == Status.DONE || canPlayNow
            btnExternal.isVisible = job.status == Status.DONE
            btnOpen.contentDescription = when {
                canPlayNow && job.kind == Kind.MUSIC -> if (job.files.isNotEmpty()) "Слушать готовое" else "Слушать сейчас"
                canPlayNow -> "Смотреть сейчас"
                job.kind == Kind.MUSIC -> "Слушать"
                else -> "Смотреть"
            }
            btnShare.isVisible = job.status == Status.DONE
            btnDelete.isVisible = job.status == Status.DONE
            btnRetry.isVisible = finished
            btnRemove.isVisible = finished

            btnCancel.setOnClickListener { Jobs.cancel(job.id) }
            btnOpen.setOnClickListener { play(job) }
            btnExternal.setOnClickListener { open(job) }
            btnShare.setOnClickListener { share(job) }
            btnDelete.setOnClickListener { confirmDelete(job) }
            btnRetry.setOnClickListener {
                Jobs.remove(job.id)
                DownloadService.enqueue(this@MainActivity, job.url, job.format, job.hint)
            }
            btnRemove.setOnClickListener { Jobs.remove(job.id) }
            card.setOnClickListener { if (job.status == Status.DONE || canPlayNow) play(job) }
        }

        /**
         * «Слушать в:» для скачанной музыки. Установленные приложения — первыми и выделены цветом,
         * дальше «Все сервисы» — полный экран «Где послушать».
         */
        private fun bindServices(job: Job) {
            val show = job.status == Status.DONE && job.kind == Kind.MUSIC
            servicesRow.isVisible = show
            servicesRow.removeAllViews()
            if (!show) return
            servicesRow.addView(TextView(this@MainActivity).apply {
                text = "Слушать в:"
                setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelMedium)
                setTextColor(MaterialColors.getColor(this, M.attr.colorOnSurfaceVariant))
                setPadding(0, dp(9), dp(2), 0)
            })
            installedOrder().take(4).forEach { s ->
                servicesRow.addView(servicePill(s.short, s, highlighted = true) { openIn(job, s) })
            }
            servicesRow.addView(servicePill("Ещё", null, highlighted = false) {
                if (job.files.size > 1) TransferActivity.open(this@MainActivity, job.url, job.hint)
                else TransferActivity.openTrack(this@MainActivity, job.track(), job.url.takeIf { Music.isMusic(it) || Service.of(it) != null })
            })
        }
    }

    /** Мой сервис первым, потом остальные установленные. Считаем один раз при открытии экрана. */
    private var installedCache: List<Service>? = null
    private fun installedOrder(): List<Service> = installedCache ?: run {
        val mine = Installed.preferred(this)
        Installed.all(this).filter { it in Transfer.ORDER }.sortedBy { if (it == mine) 0 else Transfer.ORDER.indexOf(it) + 1 }
    }.also { installedCache = it }

    /** Кнопка-«таблетка» сервиса: кружок с буквой и название. Установленные — с заливкой. */
    private fun servicePill(label: String, service: Service?, highlighted: Boolean, onClick: () -> Unit): View {
        val pill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(if (service != null) 6 else 14), dp(4), dp(14), dp(4))
            background = AuraDesign.rippleCard(
                ctx = this@MainActivity,
                radiusDp = AuraDesign.RADIUS_PILL,
                fill = if (highlighted) androidx.core.graphics.ColorUtils.setAlphaComponent(AuraDesign.accent(this@MainActivity), 0x45) else AuraDesign.SURFACE_GLASS,
                stroke = if (highlighted) 0xAAC4B5FD.toInt() else AuraDesign.STROKE_SUBTLE,
            )
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
        if (service != null) {
            pill.addView(TextView(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginEnd = dp(6) }
                gravity = android.view.Gravity.CENTER
                textSize = 11.5f
                typeface = androidx.core.content.res.ResourcesCompat.getFont(this@MainActivity, R.font.onest_bold)
                setBackgroundResource(R.drawable.bg_circle)
                showBadge(service.badge)
            })
        }
        pill.addView(TextView(this).apply {
            text = label
            textSize = 13f
            typeface = androidx.core.content.res.ResourcesCompat.getFont(this@MainActivity, R.font.onest_semibold)
            setTextColor(AuraDesign.TEXT_PRIMARY)
        })
        return pill
    }

    /**
     * Открыть песню из загрузок в сервисе. Ссылку ищем один раз (точную, если сервис позволяет)
     * и запоминаем в загрузке, второй раз открывается сразу.
     */
    private fun openIn(job: Job, s: Service) {
        job.links[s.name]?.let { Installed.open(this, s, it); return }
        if (job.files.size > 1) { // альбом — открываем поиск альбома в сервисе
            Installed.open(this, s, s.searchUrl(job.album ?: job.title))
            return
        }
        if (Service.of(job.url) == s) { // скачано из этого же сервиса — исходная ссылка
            Installed.open(this, s, job.url)
            return
        }
        snack("Ищу в ${s.inTitle}…")
        thread {
            val t = runCatching { Transfer.enrich(job.track()) }.getOrDefault(job.track())
            val link = Transfer.find(s, t, Downloader::youtubeId)
            runOnUiThread {
                Jobs.update(job.id, save = true) { links = links + (s.name to link.url) }
                if (!isDestroyed) Installed.open(this, s, link.url)
            }
        }
    }

    /**
     * Играть в приложении. Музыка: очередь — вся готовая музыка в текущем списке, начиная с этой.
     * Видео: только это видео, сразу на весь экран.
     */
    private fun play(job: Job) {
        if (job.status == Status.RUNNING) {
            // Альбом: играем уже скачанные треки. Одиночный трек/видео: поток из интернета.
            if (job.files.isNotEmpty()) Playback.play(this, job.files.map { it to job.album }, 0)
            else Playback.playStream(this, job)
            return
        }
        if (job.kind == Kind.VIDEO) {
            Playback.play(this, job.files.map { it to null }, 0)
            return
        }
        val music = adapter.items.filter { it.status == Status.DONE && it.kind == Kind.MUSIC }
        val queue = music.flatMap { j -> j.files.map { it to j.album } }
        val start = music.takeWhile { it.id != job.id }.sumOf { it.files.size }
        Playback.play(this, queue, start)
    }

    // ---------------- Мини-проигрыватель ----------------

    private fun setupMiniPlayer() {
        mini = findViewById(R.id.miniPlayer)
        mini.clipToOutline = true
        findViewById<RingProgressView>(R.id.miniRing).apply {
            stroke = dp(2).toFloat(); knob = false; seekable = false
            trackColor(androidx.core.content.ContextCompat.getColor(this@MainActivity, R.color.line))
        }
        mini.setOnClickListener { MiniBar.openPlayer(this,findViewById(R.id.miniCover)) }
        // Разворачивание за пальцем: тянем мини-плеер вверх — он едет следом,
        // отпустили далеко или быстро — открылся полный плеер, иначе вернулся.
        var miniDownY = 0f; var miniDownAt = 0L; var miniDragging = false
        mini.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    miniDownY = e.rawY; miniDownAt = e.eventTime; miniDragging = false; false
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val dy = e.rawY - miniDownY
                    if (dy < -dp(18)) {
                        miniDragging = true
                        v.translationY = dy.coerceAtLeast(-dp(120).toFloat())
                        v.alpha = 1f + dy / dp(400)
                        true
                    } else false
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    if (miniDragging) {
                        val dy = e.rawY - miniDownY
                        val velocity = dy * 1000f / (e.eventTime - miniDownAt).coerceAtLeast(1)
                        v.animate().translationY(0f).alpha(1f).setDuration(Ui.FAST).start()
                        if (e.actionMasked == android.view.MotionEvent.ACTION_UP &&
                            (dy < -dp(64) || velocity < -900f)) {
                            MiniBar.openPlayer(this, findViewById(R.id.miniCover))
                        }
                        true
                    } else false
                }
                else -> false
            }
        }
        findViewById<View>(R.id.miniPlay).setOnClickListener {
            controller?.let { if (it.isPlaying) it.pause() else it.play() }
        }
        // build 257: лайк — клик по обложке (сердечко нарисовано поверх неё), отдельной кнопки нет.
        findViewById<View>(R.id.miniCoverWrap).setOnClickListener { v ->
            val m = controller?.mediaMetadata ?: return@setOnClickListener
            val title = m.title?.toString()?.trim().orEmpty()
            if (title.isEmpty()) return@setOnClickListener
            val x = m.extras
            val track = Track(title, m.artist?.toString().orEmpty(), cover = m.artworkUri?.toString())
            val saved = Library.like(this, track, x?.getString(Playback.X_PAGE_URL), x?.getString(Playback.X_SOURCE_URL))
            v.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
            v.announceForAccessibility(TrackActions.favoriteMessage(saved))
            val badge = findViewById<View>(R.id.miniLikeBadge)
            badge.animate().cancel()
            badge.scaleX=1.35f; badge.scaleY=1.35f
            badge.animate().scaleX(1f).scaleY(1f).setDuration(Ui.FAST)
                .setInterpolator(android.view.animation.OvershootInterpolator(2f)).start()
            updateMini()
        }
        findViewById<View>(R.id.miniPrev).setOnClickListener { Playback.previous(this) }
        findViewById<View>(R.id.miniNext).setOnClickListener { Playback.next(this) }
        // Перемотка пальцем прямо по мини-плееру: вся заливка окрашивается до пальца, куда отвёл — с того места и играет.
        MiniBar.attachScrub(
            bar = mini,
            progressLine = findViewById(R.id.miniProgressLine),
            artistView = findViewById(R.id.miniArtist),
            ring = findViewById(R.id.miniRing),
            fillView = findViewById(R.id.miniFill),
            getController = { controller },
            restoreArtist = { updateMini() },
        )
    }

    private fun startFadeActivity(intent: Intent) {
        startActivity(intent)
        // Системный fade не нужен: плавность даёт CoverMotion.enter на следующем экране,
        // а два fade подряд давали тёмный провал яркости посередине перехода.
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    private fun updateMini() {
        mini.removeCallbacks(miniTicker)
        val c = controller
        val has = MiniBar.present(c)
        mini.removeCallbacks(hideMini)
        // Появление сдвигом по высоте: страницы над мини-плеером не прыгают.
        if (has) Ui.expandTo(mini, 62) else if (mini.isVisible) mini.postDelayed(hideMini, 180)
        if (!has || c == null) return
        val m = c.mediaMetadata
        miniTitle.apply {
            val name=m.title ?: "Без названия"
            if(!android.text.TextUtils.equals(text,name)) text=name
        }
        if (!MiniBar.isScrubbing(mini)) {
            val sub=listOfNotNull(m.artist,m.albumTitle).joinToString(" · ")
            miniArtist.apply { if(text.toString()!=sub) text=sub }
        }
        miniLikeBadge.apply {
            val t = Track(m.title?.toString().orEmpty(), m.artist?.toString().orEmpty(), cover = m.artworkUri?.toString())
            val saved = t.title.isNotBlank() && Library.isSaved(t)
            setImageResource(if (saved) R.drawable.ic_favorite else R.drawable.ic_favorite_border)
            imageTintList = android.content.res.ColorStateList.valueOf(if (saved) Aura.PINK else 0xFFFFFFFF.toInt())
        }
        miniPlay.apply {
            setIconResource(if (c.isPlaying) R.drawable.ic_pause else R.drawable.ic_play_arrow)
            contentDescription = if (c.isPlaying) "Пауза" else "Играть"
        }
        miniNext.visibility = if(Playback.hasNext(c)) View.VISIBLE else View.INVISIBLE
        val cover = miniCover
        // Обложка LightAudio с логотипом не показывается: донор или плейсхолдер.
        val isLightAudio = m.extras?.getString(Playback.X_SOURCE)?.startsWith("LightAudio") == true
        val art = if (isLightAudio) null else m.artworkData
        val url = m.artworkUri?.toString()?.takeUnless { Images.isLogoCover(it) }
        val key = art?.let { "${it.size}:${it.contentHashCode()}" } ?: url
        if (key != miniCoverKey) {
            miniCoverKey = key
            cover.tag = null
            if (art != null) Images.loadArtwork(art, dp(48)) { bmp ->
                if (miniCoverKey == key) {
                    if (bmp != null) cover.setImageBitmap(bmp) else cover.setImageResource(R.drawable.ph_cover)
                    miniGlow(bmp)
                }
            } else {
                miniGlow(null)
                val miniTrack = Track(m.title?.toString().orEmpty(), m.artist?.toString().orEmpty(), cover = url)
                Images.intoTrack(cover, miniTrack, R.drawable.ph_cover) { bmp -> if (miniCoverKey == key) miniGlow(bmp) }
            }
        }
        updateMiniProgress()
        if (c.isPlaying && mini.isShown) {
            val eco = runCatching { BatteryEcoMode.isEcoActive(this) }.getOrDefault(false)
            mini.postDelayed(miniTicker, if (eco) 1000L else 500L)
        } else {
            miniProgressAnim.cancel()
        }
    }

    private var miniCoverKey: String? = null

    /** Слева в мини-плеере — мягкое свечение в цвет обложки + синхронизация палитры верхней авроры. */
    private fun miniGlow(b: android.graphics.Bitmap?) {
        val glow = miniGlowView
        if (b == null) { glow.background = null; return }
        fun applyPalette(palette: IntArray) {
            CosmicAuroraHeaderView.setActiveCoverColors(palette)
            val c = androidx.core.graphics.ColorUtils.setAlphaComponent(palette[0], 0x80)
            glow.background = android.graphics.drawable.GradientDrawable().apply {
                gradientType = android.graphics.drawable.GradientDrawable.RADIAL_GRADIENT
                gradientRadius = dp(110).toFloat()
                setGradientCenter(0.15f, 0.5f)
                colors = intArrayOf(c, android.graphics.Color.TRANSPARENT)
            }
        }
        Images.cachedAuroraPalette(b)?.let { applyPalette(it); return }
        val expectedKey = miniCoverKey
        thread(name = "mini-palette") {
            val palette = runCatching { Images.auroraPalette(b) }.getOrNull() ?: return@thread
            runOnUiThread {
                if (!isDestroyed && !isFinishing && miniCoverKey == expectedKey) applyPalette(palette)
            }
        }
    }

    private fun updateMiniProgress() {
        if (MiniBar.isScrubbing(mini)) return
        val c = controller ?: return
        val d = Playback.duration(c)
        val p = if (d > 0) (Playback.position(c).toFloat() / d).coerceIn(0f, 1f) else 0f
        val item = c.currentMediaItem
        val smooth = c.isPlaying && item == miniProgressItem && p > lastMiniProgress && (p - lastMiniProgress) < 0.08f
        miniProgressItem = item
        lastMiniProgress = p
        miniProgressAnim.cancel()
        if (smooth) {
            miniProgressAnim.setFloatValues(miniProgressLine.progress, p)
            miniProgressAnim.start()
        } else {
            miniRing.progress = p
            miniProgressLine.progress = p
            miniFill.progress = p
        }
    }

    private fun open(job: Job) {
        val f = job.files.firstOrNull() ?: return
        try {
            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(f.uri), f.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } catch (e: Exception) {
            snack("Нет приложения, чтобы открыть этот файл")
        }
    }

    private fun share(job: Job) {
        val uris = ArrayList(job.files.map { Uri.parse(it.uri) })
        if (uris.isEmpty()) return
        val mime = job.files.map { it.mime }.distinct().singleOrNull() ?: "*/*"
        val send = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris.first())
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        }
        send.setType(mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(send, "Поделиться"))
    }

    private fun confirmDelete(job: Job) {
        val what = if (job.files.size == 1) "«${job.files.first().name}»" else "${job.files.size} файл(ов)"
        MaterialAlertDialogBuilder(this)
            .setTitle("Удалить с телефона?")
            .setMessage("Файл $what будет удалён из «Загрузок».")
            .setIcon(R.drawable.ic_delete_outline)
            .setPositiveButton("Удалить") { _, _ ->
                val n = Jobs.deleteFiles(this, job)
                snack(if (n < job.files.size) "Часть файлов уже удалена или недоступна" else "Удалено")
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    // ---------------- Настройки ----------------

    private fun engineVersion() = runCatching { YoutubeDL.getInstance().versionName(this) }.getOrNull() ?: "встроенная версия"

    private fun setupSettingsPage() {
        sites = findViewById(R.id.sites)
        findViewById<View>(R.id.exportProfile).setOnClickListener {
            runCatching { saveProfile.launch("SoundAura-profile.json") }.onFailure { snack("Файловое приложение недоступно") }
        }
        findViewById<View>(R.id.importProfile).setOnClickListener {
            MaterialAlertDialogBuilder(this).setTitle("Восстановить профиль?")
                .setMessage("Песни, альбомы и плейлисты объединятся с текущими. Настройки из файла применятся на этом устройстве.")
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Выбрать файл") { _, _ ->
                    runCatching { restoreProfile.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }
                        .onFailure { snack("Файловое приложение недоступно") }
                }
                .show()
        }
        refreshMusicSettings()
        findViewById<View>(R.id.importCookies).setOnClickListener { cookiesHelp() }
        findViewById<View>(R.id.logoutAll).setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle("Выйти из всех аккаунтов?")
                .setMessage("Сохранённые входы будут удалены с этого телефона.")
                .setPositiveButton("Выйти") { _, _ -> Cookies.clear(this); refreshSites() }
                .setNegativeButton("Отмена", null)
                .show()
        }
        findViewById<TextView>(R.id.folderText).text = "Загрузки / ${Storage.FOLDER}\nАльбомы — в отдельных папках"
        val info = packageManager.getPackageInfo(packageName, 0)
        findViewById<TextView>(R.id.versionText).text = "SoundAura ${info.versionName}"
        val engine = findViewById<TextView>(R.id.engineText)
        engine.text = "Движок yt-dlp: ${engineVersion()}. Доступно ручное обновление."
        findViewById<MaterialButton>(R.id.checkSources).setOnClickListener { runDiagnostics() }
        findViewById<MaterialButton>(R.id.updateEngine).setOnClickListener { btn ->
            btn.isEnabled = false
            snack("Обновляю движок…")
            thread {
                val result = runCatching {
                    App.awaitReady()
                    YoutubeDL.getInstance().updateYoutubeDL(this, YoutubeDL.UpdateChannel.STABLE)
                        .also { YtdlpDaemon.restart() }
                }
                runOnUiThread {
                    btn.isEnabled = true
                    snack(
                        when {
                            result.isFailure -> "Не удалось обновить: проверьте интернет"
                            result.getOrNull() == YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE -> "Уже последняя версия"
                            else -> "Движок обновлён"
                        }
                    )
                    engine.text = "Движок yt-dlp: ${engineVersion()}. Доступно ручное обновление."
                }
            }
        }
    }

    private fun refreshMusicSettings() {
        val playerGroup = findViewById<LinearLayout>(R.id.musicSettings)
        playerGroup.removeAllViews()
        val libGroup = findViewById<LinearLayout?>(R.id.settingsLibraryGroup) ?: playerGroup
        if (libGroup !== playerGroup) libGroup.removeAllViews()
        val sources = findViewById<LinearLayout>(R.id.sourceSettings)
        sources.removeAllViews()
        findViewById<LinearLayout?>(R.id.appearanceSettings)?.removeAllViews()
        LibrarySync.countAsync()

        // --- Группа 1: ЗВУК И ПЛЕЕР ---
        val smode = SoundModes.current()
        val eqSummary = SettingsHub.summarizeStatus(
            if (AudioFx.enabled(this)) AudioFx.preset(this) else null,
            if (smode != SoundModes.Mode.NORMAL) smode.label else null,
            if (SoundModes.isVocalReduce()) "Минус" else null,
            Settings.crossfadeSec(this).takeIf { it > 0 }?.let { "Кроссфейд ${it}с" },
        ).ifBlank { AudioFx.currentOutputDevice(this) }
        settingRow(
            playerGroup, R.drawable.ic_equalizer, "Звук и эквалайзер", eqSummary, "",
            badgeColor = 0xFF7C3AED.toInt(),
        ) { startActivity(Intent(this, EqualizerActivity::class.java)) }

        val playbackSummary = SettingsHub.summarizeStatus(
            if (PlayerGestures.autoResumeEnabled(this)) "Авто-старт" else null,
            if (ShakeToSkip.isEnabled(this)) "Тряска" else null,
            if (AuraAlarm.isEnabled(this)) "Будильник ${AuraAlarm.timeLabel(this)}" else null,
            Settings.quality(this).label,
        )
        settingRow(
            playerGroup, R.drawable.ic_play_arrow, "Воспроизведение и жесты", playbackSummary, "",
            badgeColor = 0xFF2563EB.toInt(),
        ) { SettingsHub.openPlaybackCategory(this, ::snack) { refreshMusicSettings() } }

        val appearanceSummary = SettingsHub.summarizeStatus(
            if (AmoledTheme.isEnabled(this)) "AMOLED" else Settings.theme(this).label,
            CoverStyle.current(this).label,
            VisualMode.currentMode(this).label,
        )
        settingRow(
            playerGroup, R.drawable.ic_headphones, "Оформление и плеер", appearanceSummary, "",
            badgeColor = 0xFFDB2777.toInt(),
        ) { SettingsHub.openAppearanceCategory(this, ::snack) { refreshMusicSettings() } }

        // Настройки Ауры — единственный дом бывшего раздела «Студия» (build 252).
        val auraSummary = SettingsHub.summarizeStatus(
            listOf("Тихое движение", "Обычное движение", "Живое движение")
                .getOrElse(getSharedPreferences("app", 0).getInt("motion12", 1)) { "Обычное движение" },
            if (Settings.coverSmoke(this)) "Живая аура" else null,
        )
        settingRow(
            playerGroup, R.drawable.ic_headphones, "Настройки Ауры", auraSummary, "",
            badgeColor = 0xFF8B5CF6.toInt(),
        ) { AuraSettings.show(this) { refreshMusicSettings() } }

        // --- Группа 2: МЕДИАТЕКА И ОФЛАЙН ---
        val smartSummary = SettingsHub.summarizeStatus(
            AuraJam.roomCode()?.let { "Зал $it" },
            "${Library.favorites.size} любимых · ${History.all.size} в истории",
        )
        settingRow(
            libGroup, R.drawable.ic_favorite, "Умные функции и друзья", smartSummary, "",
            badgeColor = 0xFFEA580C.toInt(),
        ) {
            SettingsHub.openSmartCategory(
                this,
                ::snack,
                onRefresh = { refreshMusicSettings() },
                onFallbackVoice = { startVoiceSearch() },
            )
        }

        val cacheMb = Settings.cacheLimitMb(this)
        val offlineSummary = SettingsHub.summarizeStatus(
            StorageCleaner.formatBytes(MediaCache.sizeBytes),
            if (TripCache.isRunning()) "Скачивается…" else null,
            if (Settings.saveLiked(this)) "Авто-офлайн" else null,
        )
        settingRow(
            libGroup, R.drawable.ic_download, "Офлайн и память", offlineSummary, "",
            badgeColor = 0xFF059669.toInt(),
        ) {
            SettingsHub.openOfflineCategory(
                this,
                ::snack,
                onRefresh = { refreshMusicSettings() },
                onSyncDialog = { syncDialog() },
                onCacheDialog = {
                    val labels = Settings.CACHE_OPTIONS.map {
                        if (it == 0) "Не запоминать" else if (it >= 1024) "${it / 1024} ГБ" else "$it МБ"
                    } + "Очистить память сейчас"
                    choose("Память прослушанного", labels, Settings.CACHE_OPTIONS.indexOf(cacheMb).coerceAtLeast(0)) { i ->
                        if (i == Settings.CACHE_OPTIONS.size) { MediaCache.clear(); snack("Память очищена") }
                        else Settings.setCacheLimitMb(this, Settings.CACHE_OPTIONS[i])
                        refreshMusicSettings()
                    }
                },
            )
        }

        settingRow(
            libGroup, R.drawable.ic_send, "Профиль и перенос", "QR · Импорт · Копия", "",
            badgeColor = 0xFF0284C7.toInt(),
        ) {
            SettingsHub.openProfileCategory(
                this,
                ::snack,
                onQrRestored = { libraryStamp = null; refreshLibrary(); refreshMusicSettings(); AudioFx.apply(this) },
                onImportServices = { ImportActivity.open(this) },
                onExportFile = { findViewById<View>(R.id.exportProfile).performClick() },
                onImportFile = { findViewById<View>(R.id.importProfile).performClick() },
            )
        }

        settingRow(libGroup,R.drawable.ic_queue_music,"Экспорт любимых","Список M3U8","",badgeColor = 0xFF0D9488.toInt()) {
            saveM3u.launch("SoundAura.m3u8")
        }

        // --- Группа 3: ИСТОЧНИКИ И СИСТЕМА ---
        settingRow(
            sources, R.drawable.ic_send, "Музыка из Telegram",
            when {
                !Telegram.hasKeys(this) -> "Не подключён"
                Telegram.ready -> "Подключён" + (Telegram.me.takeIf { it.isNotBlank() }?.let { " · $it" } ?: "")
                else -> "Нужно закончить вход"
            },
            "",
            badgeColor = 0xFF0EA5E9.toInt(),
        ) { TelegramActivity.open(this) }

        settingRow(
            sources, R.drawable.ic_play_arrow, "Музыка из ВК",
            when {
                !VkSource.loggedIn -> "Не подключён"
                VkSource.available -> "Вход выполнен · проверить музыку"
                else -> "Пауза — ВК просил подождать"
            },
            "",
            badgeColor = 0xFF3B82F6.toInt(),
        ) { VkLoginActivity.open(this) }

        val loggedSites = runCatching { Cookies.loggedInSites(this).toSet() }.getOrDefault(emptySet())
        val accountsSummary = if (loggedSites.isEmpty()) "Не подключены"
        else loggedSites.take(2).joinToString(" · ") + if (loggedSites.size > 2) " +${loggedSites.size - 2}" else ""
        settingRow(
            sources, R.drawable.ic_person_outline, "Аккаунты и соцсети", accountsSummary, "",
            badgeColor = 0xFF6366F1.toInt(),
        ) {
            val freshLogged = runCatching { Cookies.loggedInSites(this).toSet() }.getOrDefault(emptySet())
            val accountRows = Cookies.SITES.mapIndexed { idx, site ->
                val ok = site.name in freshLogged
                SettingsHub.RowItem(
                    icon = if (ok) R.drawable.ic_check_circle else R.drawable.ic_person_outline,
                    title = site.name,
                    value = if (ok) "Вход выполнен" else "Нажмите, чтобы войти",
                    hint = if (ok) "Аккаунт подключён для загрузок" else "Войти во встроенном браузере",
                ) {
                    startActivity(Intent(this, LoginActivity::class.java).putExtra(LoginActivity.EXTRA_SITE, idx))
                }
            }
            SettingsHub.openAccountsCategory(
                this,
                accounts = accountRows,
                onLoadCookies = { cookiesHelp() },
                onLogoutAll = { findViewById<View>(R.id.logoutAll).performClick() },
            )
        }

        val installed = Installed.all(this).toSet()
        val mine = Settings.myService(this)
        val auto = Installed.preferred(this)
        settingRow(
            sources, R.drawable.ic_music_note, "Мой сервис",
            mine?.title ?: auto?.let { "Авто: ${it.title}" } ?: "Авто", "",
            badgeColor = 0xFF8B5CF6.toInt(),
        ) { chooseMyService(installed) }

        val systemNetwork = Settings.followSystemNetwork(this)
        settingRow(
            sources, R.drawable.ic_link, "Сеть",
            if (systemNetwork) "Системное подключение (VPN)" else "Автоматический маршрут", "",
            badgeColor = 0xFF14B8A6.toInt(),
        ) {
            Settings.setFollowSystemNetwork(this, !systemNetwork)
            refreshMusicSettings()
        }

        val src = Settings.sourceOrder(this)
        settingRow(
            sources, R.drawable.ic_link, "Приоритет источников", src.label, "",
            badgeColor = 0xFF64748B.toInt(),
        ) {
            choose("Приоритет источников", Settings.SourceOrder.entries.map { "${it.label} — ${it.hint}" }, src.ordinal) {
                Settings.setSourceOrder(this, Settings.SourceOrder.entries[it]); refreshMusicSettings()
            }
        }

        // Выбор Danil: качество звука Rutube (видео не качается, только звуковые сегменты).
        val rtq = Settings.rutubeQuality(this)
        settingRow(
            sources, R.drawable.ic_music_note, "Звук с Rutube", rtq.label, "",
            badgeColor = 0xFF64748B.toInt(),
        ) {
            choose("Звук с Rutube", Settings.RutubeQuality.entries.map { "${it.label} — ${it.hint}" }, rtq.ordinal) {
                Settings.setRutubeQuality(this, Settings.RutubeQuality.entries[it]); refreshMusicSettings()
            }
        }

        val appVer = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull().orEmpty()
        settingRow(
            sources, R.drawable.ic_settings, "О приложении и файлы",
            SettingsHub.summarizeStatus(appVer.takeIf { it.isNotBlank() }?.let { "v$it" }, "Загрузки · Движок · Журнал"), "",
            badgeColor = 0xFF475569.toInt(),
        ) {
            SettingsHub.openAboutCategory(
                this,
                versionSummary = "SoundAura ${appVer.ifBlank { "19.0" }}",
                engineSummary = engineVersion(),
                onOpenFolder = { snack("Папка: Загрузки / ${Storage.FOLDER}") },
                onCheckUpdates = { runDiagnostics() },
                onUpdateEngine = { findViewById<View>(R.id.updateEngine).performClick() },
                onCopyLog = { AppLog.copy(this) },
            )
        }
    }

    private fun settingRow(
        box: LinearLayout,
        icon: Int,
        title: String,
        value: String,
        hint: String,
        badgeColor: Int = 0xFF7C3AED.toInt(),
        onClick: () -> Unit,
    ) {
        if (box.childCount > 0) {
            box.addView(View(this).apply {
                setBackgroundColor(AuraDesign.DIVIDER)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1)).apply {
                marginStart = dp(66)
                marginEnd = dp(14)
            })
        }
        val v = layoutInflater.inflate(R.layout.item_setting, box, false)
        v.background = AuraDesign.rowRipple(this, AuraDesign.RADIUS_ROW)
        SettingsHub.applyNeonBadge(
            this,
            v.findViewById(R.id.iconBadge),
            v.findViewById(R.id.icon),
            icon,
            title,
        )
        v.findViewById<TextView>(R.id.title).text = title
        v.findViewById<TextView>(R.id.value).text = value
        v.findViewById<TextView>(R.id.hint).text = hint
        v.setOnClickListener { onClick() }
        box.addView(v)
    }

    private fun chooseMyService(installed: Set<Service>) {
        // Установленные — первыми и с пометкой.
        val options = listOf<Service?>(null) + Transfer.ORDER.sortedBy { if (it in installed) 0 else 1 }
        val labels = options.map { s ->
            when {
                s == null -> "Авто — первый установленный"
                s in installed -> "${s.title} · установлен"
                else -> s.title
            }
        }
        choose("Мой музыкальный сервис", labels, options.indexOf(Settings.myService(this)).coerceAtLeast(0)) {
            Settings.setMyService(this, options[it]); refreshMusicSettings()
        }
    }

    private fun choose(title: String, items: List<String>, checked: Int, onPick: (Int) -> Unit) {
        showChoiceSheet(this, title, items.map {
            it.substringBefore(" — ") to it.substringAfter(" — ", "")
        }, checked, onPick)
    }

    private fun runDiagnostics() {
        val text = TextView(this).apply {
            setPadding(dp(24), dp(12), dp(24), dp(8))
            setTextIsSelectable(true)
            text = "Проверяю на этом телефоне каждое звено: сеть, поиск, ссылку и сам звук… (1–3 минуты)"
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Проверка и журнал")
            .setView(android.widget.ScrollView(this).apply { addView(text) })
            .setPositiveButton("Закрыть", null)
            .setNeutralButton("Скопировать журнал") { _, _ -> AppLog.copy(this) }
            .show()
        val lines = mutableListOf<String>()
        thread {
            Diagnostics.run(this) { l -> runOnUiThread { lines += l; text.text = lines.joinToString("\n") } }
        }
    }

    /** «Медиатека на телефоне»: включить/выключить, сеть, место. */
    fun syncDialog() {
        val sy = Settings.sync(this)
        val fav = Library.favorites.size
        val needGb = "%.0f".format(fav * 6 / 1024.0 + 0.5)
        choose("Медиатека на телефоне · ${LibrarySync.status(this)}",
            Settings.Sync.entries.map { "${it.label} — ${it.hint}" }, sy.ordinal) { i ->
            val m = Settings.Sync.entries[i]
            Settings.setSync(this, m)
            if (m != Settings.Sync.OFF) {
                // Места должно хватать на всю медиатеку: поднимаем лимит памяти, если он меньше нужного.
                val needMb = fav * 7
                val limit = Settings.CACHE_OPTIONS.firstOrNull { it >= needMb } ?: Settings.CACHE_OPTIONS.last()
                if (Settings.cacheLimitMb(this) < limit) Settings.setCacheLimitMb(this, limit)
                LibrarySync.start(this)
                snack("Скачиваю медиатеку: $fav песен, примерно $needGb ГБ. Идёт, пока приложение открыто или играет музыка.")
            }
            refreshMusicSettings()
        }
    }

    private fun refreshSites() {
        // Аккаунты соцсетей перенесены в категорию SettingsHub.openAccountsCategory; не тратим UI-поток на скрытый список.
        if (shownPage == R.id.nav_settings) refreshMusicSettings()
    }

    private fun cookiesHelp() {
        MaterialAlertDialogBuilder(this)
            .setTitle("Файл cookies.txt")
            .setIcon(R.drawable.ic_upload_file)
            .setMessage(
                "Если Google не пускает во встроенном окне входа:\n\n" +
                    "1. Установите Firefox и дополнение «Get cookies.txt LOCALLY».\n" +
                    "2. Войдите на сайт в Firefox (можно через Google).\n" +
                    "3. Нажмите значок дополнения → Export.\n" +
                    "4. Выберите сохранённый файл.\n\n" +
                    "Потом удалите файл из «Загрузок»: по нему можно войти в ваш аккаунт."
            )
            .setPositiveButton("Выбрать файл") { _, _ -> pickCookies.launch(arrayOf("text/*")) }
            .setNegativeButton("Отмена", null)
            .show()
    }

    // ---------------- Общее ----------------

    private fun snack(text: String) {
        auraSnack(text)
    }

    private fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    companion object {
        /** Нижнее меню — одно на всё приложение (оно же показывается на других экранах, см. MiniBar). */
        fun navItems() = listOf(
            PillNav.Item(R.id.nav_music, "Музыка", R.drawable.ic_headphones),
            PillNav.Item(R.id.nav_library, "Медиатека", R.drawable.ic_library_music),
            PillNav.Item(R.id.nav_download, "Инструменты", R.drawable.ic_equalizer),
            PillNav.Item(R.id.nav_jobs, "Загрузки", R.drawable.ic_download),
            PillNav.Item(R.id.nav_settings, "Настройки", R.drawable.ic_settings),
        )
        const val EXTRA_PAGE = "page_tab"
        /** Вкладка, открытая на главном экране сейчас. */
        @Volatile var currentPage = R.id.nav_music

        const val EXTRA_SHOW_JOBS = "showJobs"
        const val ACTION_PASTE_DOWNLOAD = "com.zagruzchik.app.PASTE_DOWNLOAD"
        const val ACTION_PASTE_LINKS = "com.zagruzchik.app.PASTE_LINKS"
    }
}
