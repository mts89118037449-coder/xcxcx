package com.zagruzchik.app

import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.yausername.youtubedl_android.YoutubeDL
import kotlin.concurrent.thread

/**
 * Контроллер вкладки «Настройки» главного экрана SoundAura.
 * Вынесен из MainActivity.kt в виде internal extension-функций без смены внешнего API.
 */
// ---------------- Настройки ----------------

internal fun MainActivity.engineVersion() = runCatching { YoutubeDL.getInstance().versionName(this) }.getOrNull() ?: "встроенная версия"

internal fun MainActivity.setupSettingsPage() {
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

internal fun MainActivity.refreshMusicSettings() {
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
        badgeColor = 0xFF818CF8.toInt(),
    ) { startActivity(Intent(this, EqualizerActivity::class.java)) }

    val playbackSummary = SettingsHub.summarizeStatus(
        if (PlayerGestures.autoResumeEnabled(this)) "Авто-старт" else null,
        if (ShakeToSkip.isEnabled(this)) "Тряска" else null,
        if (AuraAlarm.isEnabled(this)) "Будильник ${AuraAlarm.timeLabel(this)}" else null,
        Settings.quality(this).label,
    )
    settingRow(
        playerGroup, R.drawable.ic_play_arrow, "Воспроизведение и жесты", playbackSummary, "",
        badgeColor = 0xFF38BDF8.toInt(),
    ) { SettingsHub.openPlaybackCategory(this, ::snack) { refreshMusicSettings() } }

    val appearanceSummary = SettingsHub.summarizeStatus(
        if (AmoledTheme.isEnabled(this)) "AMOLED" else Settings.theme(this).label,
        CoverStyle.current(this).label,
        VisualMode.currentMode(this).label,
    )
    settingRow(
        playerGroup, R.drawable.ic_headphones, "Оформление и плеер", appearanceSummary, "",
        badgeColor = 0xFFF472B6.toInt(),
    ) { SettingsHub.openAppearanceCategory(this, ::snack) { refreshMusicSettings() } }

    // Настройки Ауры — единственный дом бывшего раздела «Студия» (build 252).
    val auraSummary = SettingsHub.summarizeStatus(
        listOf("Тихое движение", "Обычное движение", "Живое движение")
            .getOrElse(getSharedPreferences("app", 0).getInt("motion12", 1)) { "Обычное движение" },
        if (Settings.coverSmoke(this)) "Живая аура" else null,
    )
    settingRow(
        playerGroup, R.drawable.ic_headphones, "Настройки Ауры", auraSummary, "",
        badgeColor = 0xFFA78BFA.toInt(),
    ) { AuraSettings.show(this) { refreshMusicSettings() } }

    // --- Группа 2: МЕДИАТЕКА И ОФЛАЙН ---
    val smartSummary = SettingsHub.summarizeStatus(
        AuraJam.roomCode()?.let { "Зал $it" },
        "${Library.favorites.size} любимых · ${History.all.size} в истории",
    )
    settingRow(
        libGroup, R.drawable.ic_favorite, "Умные функции и друзья", smartSummary, "",
        badgeColor = 0xFFFB923C.toInt(),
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
        badgeColor = 0xFF34D399.toInt(),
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
        badgeColor = 0xFFC084FC.toInt(),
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
        badgeColor = 0xFFFBBF24.toInt(),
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
        badgeColor = 0xFFF59E0B.toInt(),
    ) {
        choose("Приоритет источников", Settings.SourceOrder.entries.map { "${it.label} — ${it.hint}" }, src.ordinal) {
            Settings.setSourceOrder(this, Settings.SourceOrder.entries[it]); refreshMusicSettings()
        }
    }

    // Выбор Danil: качество звука Rutube (видео не качается, только звуковые сегменты).
    val rtq = Settings.rutubeQuality(this)
    settingRow(
        sources, R.drawable.ic_music_note, "Звук с Rutube", rtq.label, "",
        badgeColor = 0xFFFB7185.toInt(),
    ) {
        choose("Звук с Rutube", Settings.RutubeQuality.entries.map { "${it.label} — ${it.hint}" }, rtq.ordinal) {
            Settings.setRutubeQuality(this, Settings.RutubeQuality.entries[it]); refreshMusicSettings()
        }
    }

    val appVer = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull().orEmpty()
    settingRow(
        sources, R.drawable.ic_settings, "О приложении и файлы",
        SettingsHub.summarizeStatus(appVer.takeIf { it.isNotBlank() }?.let { "v$it" }, "Загрузки · Движок · Журнал"), "",
        badgeColor = 0xFF94A3B8.toInt(),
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

internal fun MainActivity.settingRow(
    box: LinearLayout,
    icon: Int,
    title: String,
    value: String,
    hint: String,
    badgeColor: Int = AuraDesign.accent(this),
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
        colorOverride = badgeColor,
    )
    v.findViewById<TextView>(R.id.title).text = title
    v.findViewById<TextView>(R.id.value).text = value
    v.findViewById<TextView>(R.id.hint).text = hint
    v.setOnClickListener { onClick() }
    box.addView(v)
}

internal fun MainActivity.chooseMyService(installed: Set<Service>) {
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

internal fun MainActivity.choose(title: String, items: List<String>, checked: Int, onPick: (Int) -> Unit) {
    showChoiceSheet(this, title, items.map {
        it.substringBefore(" — ") to it.substringAfter(" — ", "")
    }, checked, onPick)
}

internal fun MainActivity.runDiagnostics() {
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
internal fun MainActivity.openSyncDialog() {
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

internal fun MainActivity.refreshSites() {
    // Аккаунты соцсетей перенесены в категорию SettingsHub.openAccountsCategory; не тратим UI-поток на скрытый список.
    if (shownPage == R.id.nav_settings) refreshMusicSettings()
}

internal fun MainActivity.cookiesHelp() {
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
