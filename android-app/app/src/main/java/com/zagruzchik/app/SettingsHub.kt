package com.zagruzchik.app

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog

/**
 * SoundAura 21.0 — Категоризированный центр настроек (Settings Hub).
 *
 * Заменяет длинную стену из 20+ разрозненных строк и громоздких карточек
 * на аккуратные категории со стеклянными BottomSheet-листами и единой типографикой Onest,
 * включая «Аккаунты и соцсети» и «О приложении и файлы».
 */
object SettingsHub {

    data class RowItem(
        val icon: Int,
        val title: String,
        val value: String,
        val hint: String,
        val onClick: () -> Unit,
    )

    internal fun categoryCount(): Int = 6

    internal fun extendedCategoryCount(): Int = 8

    internal fun summarizeStatus(vararg parts: String?): String =
        parts.asSequence()
            .mapNotNull { it?.trim()?.takeIf(String::isNotEmpty) }
            .joinToString(" · ")

    internal fun isActiveValue(value: String): Boolean {
        val v = value.trim().lowercase()
        if (v.isEmpty()) return false
        return v == "включён" ||
            v == "включена" ||
            v == "включено" ||
            v == "да" ||
            v == "показывать" ||
            v == "на русском" ||
            v == "вошли" ||
            v == "подключён" ||
            v == "вход выполнен" ||
            v.startsWith("активен") ||
            v.startsWith("в комнате") ||
            v.startsWith("скачивается")
    }

    /**
     * Закрывает родительский BottomSheet и открывает дочерний через 160 мс,
     * чтобы MIUI / Android 13 не теряли второе окно BottomSheetDialog.
     */
    private fun openChildSheet(a: Activity, dismiss: () -> Unit, open: () -> Unit) {
        dismiss()
        val decor = a.window?.decorView
        if (decor != null) {
            decor.postDelayed({
                if (!a.isFinishing && !a.isDestroyed) open()
            }, 160L)
        } else if (!a.isFinishing && !a.isDestroyed) {
            open()
        }
    }

    /**
     * Показывает стеклянный BottomSheet категории настроек со списком [items].
     */
    fun showCategorySheet(
        a: Activity,
        title: String,
        subtitle: String,
        items: List<RowItem>,
    ) {
        showDynamicCategorySheet(a, title, subtitle) { _, _ -> items }
    }

    /** Подбирает фирменный неоновый оттенок для иконки настройки по иконке и названию. */
    internal fun neonColorFor(icon: Int, title: String): Int {
        val t = title.trim().lowercase()
        return when {
            "telegram" in t || "телеграм" in t -> 0xFF22D3EE.toInt()
            "вк" in t || "vk" in t -> 0xFF818CF8.toInt()
            "звук" in t || "эквалайзер" in t || icon == R.drawable.ic_equalizer -> 0xFFA855F7.toInt()
            "воспроизведение" in t || icon == R.drawable.ic_play_arrow -> 0xFFE040FB.toInt()
            "оформление" in t || icon == R.drawable.ic_headphones -> 0xFF22D3EE.toInt()
            "умные" in t || "вкус" in t || "любим" in t || icon == R.drawable.ic_favorite || icon == R.drawable.ic_favorite_border -> 0xFFFF4D94.toInt()
            "офлайн" in t || "память" in t || "запас" in t || "резервн" in t || icon == R.drawable.ic_download -> 0xFF38BDF8.toInt()
            "профиль" in t || "перенос" in t || icon == R.drawable.ic_send -> 0xFF6366F1.toInt()
            "аккаунт" in t || icon == R.drawable.ic_person_outline || icon == R.drawable.ic_check_circle -> 0xFF818CF8.toInt()
            "discord" in t || icon == R.drawable.ic_share -> 0xFF60A5FA.toInt()
            "сеть" in t || "источник" in t || icon == R.drawable.ic_link -> 0xFF2DD4BF.toInt()
            "будильник" in t || "эко" in t || icon == R.drawable.ic_ringtone || icon == R.drawable.ic_schedule -> 0xFFF59E0B.toInt()
            "выйти" in t || icon == R.drawable.ic_logout -> 0xFFF43F5E.toInt()
            icon == R.drawable.ic_search -> 0xFF22D3EE.toInt()
            icon == R.drawable.ic_music_note || icon == R.drawable.ic_queue_music || icon == R.drawable.ic_lyrics -> 0xFFC084FC.toInt()
            icon == R.drawable.ic_upload_file || icon == R.drawable.ic_folder_open -> 0xFF38BDF8.toInt()
            icon == R.drawable.ic_refresh || icon == R.drawable.ic_skip_next -> 0xFFE040FB.toInt()
            else -> 0xFFA855F7.toInt()
        }
    }

    /** Светящийся радиальный неоновый ореол для иконок настроек (Cosmic Neon Aura). */
    fun neonBadgeDrawable(a: Activity, neonColor: Int, sizeDp: Int = 40): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            gradientType = GradientDrawable.RADIAL_GRADIENT
            gradientRadius = a.dp(sizeDp) * 0.56f
            colors = intArrayOf(
                ColorUtils.setAlphaComponent(neonColor, 0x9E),
                ColorUtils.setAlphaComponent(neonColor, 0x36),
                Color.TRANSPARENT,
            )
        }

    /** Применяет неоновый радиальный ореол и яркий тинт к бейджу и иконке строки настроек. */
    fun applyNeonBadge(
        a: Activity,
        badgeView: View?,
        iconView: ImageView?,
        icon: Int,
        title: String,
    ) {
        val neon = neonColorFor(icon, title)
        badgeView?.background = neonBadgeDrawable(a, neon, 40)
        iconView?.apply {
            setImageResource(icon)
            imageTintList = ColorStateList.valueOf(ColorUtils.blendARGB(neon, Color.WHITE, 0.48f))
        }
    }

    /** Создаёт строку категории настроек с неоновым радиальным бейджем и опциональным тонким разделителем. */
    fun categoryRow(
        a: Activity,
        item: RowItem,
        showBottomDivider: Boolean = false,
        selectableBg: Int = 0,
    ): View {
        val onSurface = 0xFFF8F7FC.toInt()
        val muted = 0xFFB8B3C8.toInt()
        val valueColor = 0xFFE9D5FF.toInt()
        val fontSemi = ResourcesCompat.getFont(a, R.font.onest_semibold)
        val fontMed = ResourcesCompat.getFont(a, R.font.onest_medium)
        val fontReg = ResourcesCompat.getFont(a, R.font.onest_regular)
        val neon = neonColorFor(item.icon, item.title)
        val active = isActiveValue(item.value)

        val wrapper = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
        }

        val row = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = a.dp(62)
            setPadding(a.dp(4), a.dp(11), a.dp(6), a.dp(11))
            isClickable = true
            isFocusable = true
            if (selectableBg != 0) setBackgroundResource(selectableBg)
            setOnClickListener { item.onClick() }
        }

        val badge = LinearLayout(a).apply {
            gravity = Gravity.CENTER
            background = neonBadgeDrawable(a, neon, 40)
            addView(ImageView(a).apply {
                setImageResource(item.icon)
                imageTintList = ColorStateList.valueOf(
                    ColorUtils.blendARGB(neon, Color.WHITE, if (active) 0.35f else 0.50f)
                )
            }, LinearLayout.LayoutParams(a.dp(20), a.dp(20)))
        }
        row.addView(badge, LinearLayout.LayoutParams(a.dp(40), a.dp(40)))

        val textCol = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(12), 0, 0, 0)
        }

        val topLine = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topLine.addView(TextView(a).apply {
            text = item.title
            textSize = 15.5f
            setTextColor(onSurface)
            if (fontSemi != null) typeface = fontSemi
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        if (item.value.isNotBlank()) {
            val pillBg = GradientDrawable().apply {
                cornerRadius = a.dp(12).toFloat()
                setColor(
                    if (active) ColorUtils.setAlphaComponent(neon, 0x38)
                    else 0x18FFFFFF
                )
                setStroke(
                    a.dp(1).coerceAtLeast(1),
                    if (active) ColorUtils.setAlphaComponent(neon, 0x7A)
                    else 0x2EFFFFFF,
                )
            }
            topLine.addView(TextView(a).apply {
                text = item.value
                textSize = 12f
                setTextColor(
                    if (active) ColorUtils.blendARGB(neon, Color.WHITE, 0.65f)
                    else valueColor
                )
                if (fontMed != null) typeface = fontMed
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                background = pillBg
                setPadding(a.dp(10), a.dp(4), a.dp(10), a.dp(4))
            }, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                leftMargin = a.dp(8)
            })
        }

        textCol.addView(topLine)

        if (item.hint.isNotBlank()) {
            textCol.addView(TextView(a).apply {
                text = item.hint
                textSize = 12.5f
                setTextColor(muted)
                if (fontReg != null) typeface = fontReg
                setPadding(0, a.dp(3), 0, 0)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            })
        }

        row.addView(
            textCol,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        wrapper.addView(row)

        if (showBottomDivider) {
            wrapper.addView(View(a).apply {
                setBackgroundColor(0x1CFFFFFF)
            }, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                a.dp(1).coerceAtLeast(1),
            ).apply {
                leftMargin = a.dp(56)
                rightMargin = a.dp(6)
            })
        }
        return wrapper
    }

    private fun showDynamicCategorySheet(
        a: Activity,
        title: String,
        subtitle: String,
        buildItems: (refreshSheet: () -> Unit, dismiss: () -> Unit) -> List<RowItem>,
    ) {
        if (a.isFinishing || a.isDestroyed) return

        val dlg = BottomSheetDialog(a)
        val onSurface = 0xFFF8F7FC.toInt()
        val muted = 0xFFB8B3C8.toInt()
        val fontBold = ResourcesCompat.getFont(a, R.font.onest_bold)
        val fontReg = ResourcesCompat.getFont(a, R.font.onest_regular)

        val root = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(16), 0, a.dp(16), a.dp(20))
        }
        root.addView(glassDragHandle(a))

        val header = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(6), a.dp(2), a.dp(6), a.dp(12))
        }
        header.addView(TextView(a).apply {
            text = title
            textSize = 21f
            setTextColor(onSurface)
            if (fontBold != null) typeface = fontBold
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        if (subtitle.isNotBlank()) {
            header.addView(TextView(a).apply {
                text = subtitle
                textSize = 13.5f
                setTextColor(muted)
                if (fontReg != null) typeface = fontReg
                setPadding(0, a.dp(3), 0, 0)
            })
        }
        root.addView(header)

        val listBox = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
        }

        val selectableBg = runCatching {
            val ta = a.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground))
            try {
                ta.getResourceId(0, 0)
            } finally {
                ta.recycle()
            }
        }.getOrDefault(0)

        fun renderRows() {
            listBox.removeAllViews()
            val rows = buildItems({ renderRows() }, { if (dlg.isShowing) dlg.dismiss() })
            rows.forEachIndexed { idx, item ->
                val card = LinearLayout(a).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(a.dp(10), a.dp(2), a.dp(10), a.dp(2))
                    background = GradientDrawable().apply {
                        cornerRadius = a.dp(16).toFloat()
                        setColor(0xCC120E21.toInt())
                        setStroke(a.dp(1).coerceAtLeast(1), 0x339D4EDD)
                    }
                    addView(
                        categoryRow(
                            a = a,
                            item = item,
                            showBottomDivider = false,
                            selectableBg = selectableBg,
                        )
                    )
                }
                listBox.addView(
                    card,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        if (idx > 0) topMargin = a.dp(8)
                    },
                )
            }
        }

        renderRows()

        val scroll = ScrollView(a).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(listBox)
        }
        root.addView(
            scroll,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )

        dlg.setContentView(root)
        dlg.makeGlassSheet(root) {
            val sheet = dlg.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            if (sheet != null) {
                BottomSheetBehavior.from(sheet).apply {
                    skipCollapsed = true
                    state = BottomSheetBehavior.STATE_EXPANDED
                }
            }
        }
        dlg.show()
    }

    /**
     * Категория #2: Воспроизведение и жесты.
     */
    fun openPlaybackCategory(
        a: Activity,
        snack: (String) -> Unit,
        onRefresh: () -> Unit,
    ) {
        showDynamicCategorySheet(
            a = a,
            title = "Воспроизведение",
            subtitle = "Авто-старт, жесты, будильник, скорость старта и качество звука",
        ) { refreshSheet, dismiss ->
            val autoBt = PlayerGestures.autoResumeEnabled(a)
            val btCount = BtScenarios.all(a).size
            val cfCurve = Settings.crossfadeCurve(a)
            val discordStatus = DiscordPresence.statusLabel(a)
            val shakeOn = ShakeToSkip.isEnabled(a)
            val ecoOn = BatteryEcoMode.isAutoEnabled(a)
            val alarmOn = AuraAlarm.isEnabled(a)
            val sm = Settings.startMode(a)
            val wm = Settings.warm(a)
            val radio = Settings.radio(a)
            val q = Settings.quality(a)

            listOf(
                RowItem(
                    icon = R.drawable.ic_headphones,
                    title = "Звук без обработки",
                    value = if (AudioFx.bypass(a)) "Включено" else "Выключено",
                    hint = "Приостановить эквалайзер, усиление, выравнивание и пропуск тишины. Профиль сохраняется.",
                ) {
                    AudioFx.setBypass(a, !AudioFx.bypass(a))
                    refreshSheet(); onRefresh()
                },
                RowItem(
                    icon = R.drawable.ic_link,
                    title = "Состояние источников",
                    value = if (Net.vpnActive()) "VPN" else "Без VPN",
                    hint = "Замеры на этом телефоне · скорость, успешные ответы, временные отключения",
                ) { openChildSheet(a, dismiss) { SoundDesk.showHealth(a) } },
                RowItem(
                    icon = R.drawable.ic_headphones,
                    title = "Авто-старт при наушниках",
                    value = if (autoBt) "Включён" else "Выключен",
                    hint = "Автоматически продолжать музыку при подключении Bluetooth-наушников",
                ) {
                    PlayerGestures.setAutoResumeEnabled(a, !autoBt)
                    refreshSheet(); onRefresh()
                },
                RowItem(
                    icon = R.drawable.ic_equalizer,
                    title = "Bluetooth-сценарии",
                    value = if (btCount > 0) "$btCount устр." else "Настроить",
                    hint = "Свой пресет эквалайзера, авто-старт и «Моя аура» для каждой гарнитуры или машины",
                ) {
                    openChildSheet(a, dismiss) {
                        BtScenarios.showSheet(a) { snack(it); onRefresh() }
                    }
                },
                RowItem(
                    icon = R.drawable.ic_music_note,
                    title = "Кривая кроссфейда",
                    value = cfCurve.label,
                    hint = cfCurve.hint,
                ) {
                    showChoiceSheet(
                        a,
                        "Кривая кроссфейда",
                        CrossfadeCurve.entries.map { it.label to it.hint },
                        cfCurve.ordinal,
                    ) { i ->
                        Settings.setCrossfadeCurve(a, CrossfadeCurve.entries[i])
                        refreshSheet(); onRefresh()
                    }
                },
                RowItem(
                    icon = R.drawable.ic_share,
                    title = "Discord Rich Presence",
                    value = discordStatus,
                    hint = "Показывать текущий трек, таймер и строку текста в статусе Discord",
                ) {
                    openChildSheet(a, dismiss) {
                        DiscordPresence.showSheet(a) { snack(it); onRefresh() }
                    }
                },
                RowItem(
                    icon = R.drawable.ic_skip_next,
                    title = "Встряхнуть — следующий трек",
                    value = if (shakeOn) "Включено" else "Выключено",
                    hint = "Двойное встряхивание телефона переключает трек (с защитой от кармана)",
                ) {
                    ShakeToSkip.setEnabled(a, !shakeOn)
                    refreshSheet(); onRefresh()
                },
                RowItem(
                    icon = R.drawable.ic_schedule,
                    title = "Эко-режим при заряде < 15%",
                    value = if (ecoOn) "Включён" else "Выключен",
                    hint = "При низком заряде отключает живую ауру и подсветку, оставляя чистый звук",
                ) {
                    BatteryEcoMode.setAutoEnabled(a, !ecoOn)
                    refreshSheet(); onRefresh()
                },
                RowItem(
                    icon = R.drawable.ic_ringtone,
                    title = "Музыкальный будильник",
                    value = if (alarmOn) AuraAlarm.timeLabel(a) else "Выключен",
                    hint = "Плавное пробуждение под «Мою ауру» с нарастанием громкости",
                ) {
                    openChildSheet(a, dismiss) {
                        AuraAlarm.showSheet(a) { snack(it); onRefresh() }
                    }
                },
                RowItem(
                    icon = R.drawable.ic_play_arrow,
                    title = "Начало песни",
                    value = sm.label,
                    hint = sm.hint,
                ) {
                    showChoiceSheet(
                        a,
                        "Начало песни",
                        Settings.StartMode.entries.map { it.label to it.hint },
                        sm.ordinal,
                    ) { i ->
                        Settings.setStartMode(a, Settings.StartMode.entries[i])
                        refreshSheet(); onRefresh()
                    }
                },
                RowItem(
                    icon = R.drawable.ic_download,
                    title = "Мгновенный старт",
                    value = summarizeStatus(
                        wm.label,
                        "готово ${HeadCache.count}" + (Warm.left.takeIf { it > 0 }?.let { ", ост. $it" } ?: ""),
                    ),
                    hint = wm.hint,
                ) {
                    showChoiceSheet(
                        a,
                        "Мгновенный старт",
                        Settings.Warm.entries.map { it.label to it.hint },
                        wm.ordinal,
                    ) { i ->
                        Settings.setWarm(a, Settings.Warm.entries[i])
                        Warm.start(a)
                        refreshSheet(); onRefresh()
                    }
                },
                RowItem(
                    icon = R.drawable.ic_queue_music,
                    title = "Радио после очереди",
                    value = if (radio) "Да" else "Нет",
                    hint = "Когда песни закончились — дальше играет похожая музыка",
                ) {
                    Settings.setRadio(a, !radio)
                    refreshSheet(); onRefresh()
                },
                RowItem(
                    icon = R.drawable.ic_equalizer,
                    title = "Качество музыки",
                    value = q.label,
                    hint = q.hint,
                ) {
                    showChoiceSheet(
                        a,
                        "Качество музыки",
                        Settings.Quality.entries.map { it.label to it.hint },
                        q.ordinal,
                    ) { i ->
                        Settings.setQuality(a, Settings.Quality.entries[i])
                        refreshSheet(); onRefresh()
                    }
                },
            )
        }
    }

    /**
     * Категория #3: Оформление и плеер.
     */
    fun openAppearanceCategory(
        a: Activity,
        snack: (String) -> Unit,
        onRefresh: () -> Unit,
    ) {
        showDynamicCategorySheet(
            a = a,
            title = "Оформление",
            subtitle = "AMOLED, живая аура и текст в плеере",
        ) { refreshSheet, dismiss ->
            val amoled = AmoledTheme.isEnabled(a)
            val theme = Settings.theme(a)
            val smokeOn = Settings.coverSmoke(a)
            val ly = Settings.lyricsInPlayer(a)
            val lyRu = LyricsTranslator.isEnabledInPlayer(a)
            val ps = Settings.playerStyle(a)

            listOf(
                RowItem(
                    icon = R.drawable.ic_settings,
                    title = "AMOLED-чёрный (Ночной режим)",
                    value = if (amoled) "Включён" else "Выключен",
                    hint = "Глубокий чёрный #000000 фон вкладок — экономит батарею на OLED-экранах",
                ) {
                    dismiss()
                    AmoledTheme.setEnabled(a, !amoled)
                    a.recreate()
                },
                RowItem(
                    icon = R.drawable.ic_settings,
                    title = "Тема приложения",
                    value = theme.label,
                    hint = "Тёмная бережёт глаза и батарею на AMOLED-экранах",
                ) {
                    showChoiceSheet(
                        a,
                        "Тема",
                        Settings.Theme.entries.map { it.label to "" },
                        theme.ordinal,
                    ) { i ->
                        dismiss()
                        Settings.setTheme(a, Settings.Theme.entries[i])
                        onRefresh()
                    }
                },
                RowItem(
                    icon = R.drawable.ic_headphones,
                    title = "Живая аура в плеере",
                    value = if (smokeOn) "Включена" else "Выключена",
                    hint = "Полноэкранный неоновый поток в цветах обложки, реагирующий на бас, вокал и ноты",
                ) {
                    Settings.setCoverSmoke(a, !smokeOn)
                    refreshSheet(); onRefresh()
                },
                RowItem(
                    icon = R.drawable.ic_lyrics,
                    title = "Текст песни в плеере",
                    value = if (ly) "Показывать" else "Скрыт",
                    hint = "Строки идут вместе с музыкой; нажмите — весь текст",
                ) {
                    Settings.setLyricsInPlayer(a, !ly)
                    refreshSheet(); onRefresh()
                },
                RowItem(
                    icon = R.drawable.ic_lyrics,
                    title = "Перевод строк в плеере",
                    value = if (lyRu) "На русском" else "Оригинал",
                    hint = "Подставлять переведённые на русский синхронные строки прямо на экране плеера",
                ) {
                    LyricsTranslator.setEnabledInPlayer(a, !lyRu)
                    refreshSheet(); onRefresh()
                },
                RowItem(
                    icon = R.drawable.ic_music_note,
                    title = "Вид плеера",
                    value = ps.label,
                    hint = ps.hint,
                ) {
                    showChoiceSheet(
                        a,
                        "Вид плеера",
                        Settings.PlayerStyle.entries.map { it.label to it.hint },
                        ps.ordinal,
                    ) { i ->
                        Settings.setPlayerStyle(a, Settings.PlayerStyle.entries[i])
                        refreshSheet(); onRefresh()
                    }
                },
            )
        }
    }

    /**
     * Категория #4: Умные функции и социализация.
     */
    fun openSmartCategory(
        a: Activity,
        snack: (String) -> Unit,
        onRefresh: () -> Unit,
        onFallbackVoice: () -> Unit = {},
    ) {
        showDynamicCategorySheet(
            a = a,
            title = "Умные функции",
            subtitle = "Карта вкуса, Aura Blend, совместный зал, Shazam и радар новинок",
        ) { _, dismiss ->
            listOf(
                RowItem(
                    icon = R.drawable.ic_favorite,
                    title = "Карта вкуса (Wrapped)",
                    value = "${Library.favorites.size} ♥ · ${History.all.size} ист.",
                    hint = "Топ-5 артистов, музыкальная ДНК и карточка для соцсетей",
                ) {
                    openChildSheet(a, dismiss) {
                        TasteMapSheet.show(a) { snack(it) }
                    }
                },
                RowItem(
                    icon = R.drawable.ic_favorite_border,
                    title = "Совместимость с другом (Aura Blend)",
                    value = "Микс 50/50",
                    hint = "Сравни музыкальные вкусы по коду и собери общий плейлист с другом",
                ) {
                    openChildSheet(a, dismiss) {
                        AuraBlend.showSheet(a) { snack(it) }
                    }
                },
                RowItem(
                    icon = R.drawable.ic_queue_music,
                    title = "Совместный зал (Aura Jam)",
                    value = AuraJam.roomCode()?.let { "В комнате · $it" } ?: "Создать зал",
                    hint = "Синхронное прослушивание, реакции и общая очередь по коду комнаты",
                ) {
                    openChildSheet(a, dismiss) {
                        AuraJam.showSheet(a) { snack(it); onRefresh() }
                    }
                },
                RowItem(
                    icon = R.drawable.ic_search,
                    title = "Что играет рядом?",
                    value = "Распознать",
                    hint = "Послушать 6 секунд вокруг и найти трек (как Shazam)",
                ) {
                    openChildSheet(a, dismiss) {
                        MusicRecognizer.showSheet(
                            a,
                            onFound = { t ->
                                Playback.playQueue(a, listOf(Playback.QItem(t, Library.localFor(t), t.url)), 0)
                            },
                            onFallbackVoice = onFallbackVoice,
                            snack = snack,
                        )
                    }
                },
                RowItem(
                    icon = R.drawable.ic_ringtone,
                    title = "Радар новинок",
                    value = "Релизы",
                    hint = "Свежие альбомы и синглы ваших любимых исполнителей за последний месяц",
                ) {
                    openChildSheet(a, dismiss) {
                        ReleaseRadar.showSheet(a) { snack(it) }
                    }
                },
            )
        }
    }

    /**
     * Категория #5: Офлайн и память.
     */
    fun openOfflineCategory(
        a: Activity,
        snack: (String) -> Unit,
        onRefresh: () -> Unit,
        onSyncDialog: () -> Unit,
        onCacheDialog: () -> Unit,
    ) {
        LibrarySync.countAsync()
        showDynamicCategorySheet(
            a = a,
            title = "Офлайн и память",
            subtitle = "Запас в дорогу, очистка кэша, офлайн-синхронизация и экспорт",
        ) { refreshSheet, dismiss ->
            val saveLiked = Settings.saveLiked(a)
            val cacheMb = Settings.cacheLimitMb(a)
            val usedMb = MediaCache.sizeBytes / 1024 / 1024
            val cacheLabel = if (cacheMb == 0) {
                "Выключена"
            } else {
                val lim = if (cacheMb >= 1024) "${cacheMb / 1024} ГБ" else "$cacheMb МБ"
                "$usedMb МБ / $lim"
            }

            listOf(
                RowItem(
                    icon = R.drawable.ic_download,
                    title = "Запас в дорогу (Smart Offline)",
                    value = if (TripCache.isRunning()) "Скачивается…" else "30 / 50 / 100",
                    hint = "Заранее скачать свежие треки из «Моей ауры» и любимых без сети",
                ) {
                    openChildSheet(a, dismiss) {
                        TripCache.showSheet(a) { snack(it) }
                    }
                },
                RowItem(
                    icon = R.drawable.ic_schedule,
                    title = "Умный офлайн",
                    value = when {
                        !SoundDesk.autoCache(a) -> "Выключено"
                        !saveLiked || cacheMb == 0 -> "Нужно включить кэш и сохранение лайков"
                        else -> "Включено"
                    },
                    hint = "До десяти любимых треков за проверку на зарядке в безлимитной сети. Лимит общий с кэшем.",
                ) { SoundDesk.toggleCache(a); refreshSheet(); onRefresh() },
                RowItem(
                    icon = R.drawable.ic_schedule,
                    title = "Центр памяти (Очистка)",
                    value = StorageCleaner.formatBytes(MediaCache.sizeBytes),
                    hint = "Аналитика кэша, обложек и удаление старого кэша (>30 дн) без потери любимых",
                ) {
                    openChildSheet(a, dismiss) {
                        StorageCleaner.showSheet(a) { snack(it); onRefresh() }
                    }
                },
                RowItem(
                    icon = R.drawable.ic_favorite,
                    title = "Сохранять любимое на телефон",
                    value = if (saveLiked) "Да" else "Нет",
                    hint = "♥ — песня скачивается и играет без интернета",
                ) {
                    Settings.setSaveLiked(a, !saveLiked)
                    refreshSheet(); onRefresh()
                },
                RowItem(
                    icon = R.drawable.ic_download,
                    title = "Медиатека на телефоне",
                    value = LibrarySync.status(a),
                    hint = "Любимые песни скачиваются целиком и играют с телефона без сети и пауз",
                ) {
                    openChildSheet(a, dismiss) { onSyncDialog() }
                },
                RowItem(
                    icon = R.drawable.ic_schedule,
                    title = "Лимит памяти прослушанного",
                    value = cacheLabel,
                    hint = "Прослушанное включается снова мгновенно и без интернета",
                ) {
                    openChildSheet(a, dismiss) { onCacheDialog() }
                },
                RowItem(
                    icon = R.drawable.ic_share,
                    title = "Экспорт медиатеки (Telegram / M3U)",
                    value = "${Library.favorites.size} треков",
                    hint = "Поделиться списком текстом, файлом .m3u или графической карточкой-постером",
                ) {
                    openChildSheet(a, dismiss) {
                        PlaylistExporter.showSheet(a, "Любимые треки", Library.favorites) { snack(it) }
                    }
                },
            )
        }
    }

    /**
     * Категория #6: Профиль, перенос и резервные копии.
     */
    fun openProfileCategory(
        a: Activity,
        snack: (String) -> Unit,
        onQrRestored: () -> Unit,
        onImportServices: () -> Unit,
        onExportFile: () -> Unit,
        onImportFile: () -> Unit,
    ) {
        showDynamicCategorySheet(
            a = a,
            title = "Профиль и перенос",
            subtitle = "Синхронизация по QR/коду, импорт из сервисов и резервная копия JSON",
        ) { _, dismiss ->
            listOf(
                RowItem(
                    icon = R.drawable.ic_send,
                    title = "Перенос по коду / QR",
                    value = "Wi-Fi",
                    hint = "Перенести лайки, плейлисты и настройки по общей сети Wi-Fi",
                ) {
                    openChildSheet(a, dismiss) {
                        QrSync.showSheet(a, snack = snack, onRestored = onQrRestored)
                    }
                },
                RowItem(
                    icon = R.drawable.ic_upload_file,
                    title = "Импорт из сервисов",
                    value = "Spotify / Яндекс / Apple",
                    hint = "Плейлисты и любимое из других сервисов — по ссылке или файлом",
                ) {
                    openChildSheet(a, dismiss) { onImportServices() }
                },
                RowItem(
                    icon = R.drawable.ic_download,
                    title = "Сохранить резервную копию",
                    value = "JSON-файл",
                    hint = "Песни, плейлисты и настройки в одном локальном файле",
                ) {
                    dismiss()
                    onExportFile()
                },
                RowItem(
                    icon = R.drawable.ic_refresh,
                    title = "Восстановить из копии",
                    value = "JSON-файл",
                    hint = "Загрузить ранее сохранённый профиль SoundAura с устройства",
                ) {
                    dismiss()
                    onImportFile()
                },
                RowItem(icon = R.drawable.ic_schedule, title = "Автокопии профиля",
                    value = "На устройстве", hint = "После изменений медиатеки и выхода из приложения. Удаляются вместе с приложением.") {
                    openChildSheet(a, dismiss) { LocalSnapshots.show(a, onQrRestored) }
                },
                RowItem(icon = R.drawable.ic_schedule, title = "Копия перед импортом",
                    value = "На устройстве", hint = "Вернуть настройки и добавить недостающие записи без удаления новых") {
                    dismiss()
                    val file = ProfileBackup.previous(a)
                    if (!file.exists()) snack("Копия появится после первого импорта")
                    else com.google.android.material.dialog.MaterialAlertDialogBuilder(a)
                        .setTitle("Применить предыдущую копию?")
                        .setMessage("Текущие настройки и медиатека сохранятся в новой копии.")
                        .setNegativeButton("Отмена",null)
                        .setPositiveButton("Применить") { _,_ ->
                            kotlin.concurrent.thread {
                                val restored = runCatching { file.inputStream().use { ProfileBackup.restore(a,it) } }
                                a.runOnUiThread {
                                    if (!a.isDestroyed) restored.onSuccess { onQrRestored(); snack("Копия применена") }
                                        .onFailure { snack("Не удалось применить копию") }
                                }
                            }
                        }.show()
                },
            )
        }
    }

    /**
     * Категория #7: Аккаунты и соцсети (YouTube, Instagram, TikTok, X, ВКонтакте, Facebook + cookies.txt).
     */
    fun openAccountsCategory(
        a: Activity,
        accounts: List<RowItem>,
        onLoadCookies: () -> Unit,
        onLogoutAll: () -> Unit,
    ) {
        showDynamicCategorySheet(
            a = a,
            title = "Аккаунты и соцсети",
            subtitle = "YouTube, Instagram, TikTok, X, ВКонтакте, Facebook и cookies.txt",
        ) { _, dismiss ->
            buildList {
                accounts.forEach { acc ->
                    add(
                        acc.copy(
                            onClick = {
                                dismiss()
                                acc.onClick()
                            }
                        )
                    )
                }
                add(
                    RowItem(
                        icon = R.drawable.ic_share,
                        title = "Discord Rich Presence",
                        value = DiscordPresence.statusLabel(a),
                        hint = "Показывать играющий трек и строку текста в профиле Discord",
                    ) {
                        openChildSheet(a, dismiss) {
                            DiscordPresence.showSheet(a) { }
                        }
                    }
                )
                add(
                    RowItem(
                        icon = R.drawable.ic_upload_file,
                        title = "Загрузить файл cookies.txt",
                        value = "Файл",
                        hint = "Импортировать cookies вручную для закрытых видео и возрастных ограничений",
                    ) {
                        dismiss()
                        onLoadCookies()
                    }
                )
                add(
                    RowItem(
                        icon = R.drawable.ic_logout,
                        title = "Выйти из всех аккаунтов",
                        value = "Сбросить",
                        hint = "Удалить все сохранённые входы и cookies с этого устройства",
                    ) {
                        dismiss()
                        onLogoutAll()
                    }
                )
            }
        }
    }

    /**
     * Категория #8: О приложении и файлы (папка загрузок, обновления, движок yt-dlp, диагностический лог).
     */
    fun openAboutCategory(
        a: Activity,
        versionSummary: String,
        engineSummary: String,
        onOpenFolder: () -> Unit,
        onCheckUpdates: () -> Unit,
        onUpdateEngine: () -> Unit,
        onCopyLog: () -> Unit,
    ) {
        showDynamicCategorySheet(
            a = a,
            title = "О приложении и файлы",
            subtitle = summarizeStatus(versionSummary, engineSummary).ifBlank {
                "Папка загрузок, версия SoundAura, движок yt-dlp и диагностика"
            },
        ) { _, dismiss ->
            listOf(
                RowItem(
                    icon = R.drawable.ic_folder_open,
                    title = "Папка загрузок",
                    value = "Открыть",
                    hint = "Загрузки / ${Storage.FOLDER} — альбомы сохраняются в отдельных папках",
                ) {
                    dismiss()
                    onOpenFolder()
                },
                RowItem(
                    icon = R.drawable.ic_search,
                    title = "Обновления SoundAura",
                    value = "10.1",
                    hint = "Канал, история выпусков, копия профиля",
                ) { openChildSheet(a,dismiss) { ReleaseCheck.show(a) } },
                RowItem(
                    icon = R.drawable.ic_headphones,
                    title = "Диагностика источников",
                    value = versionSummary.ifBlank { "Версия" },
                    hint = "Состояние музыкальных источников и подключения",
                ) {
                    dismiss()
                    onCheckUpdates()
                },
                RowItem(
                    icon = R.drawable.ic_refresh,
                    title = "Обновить движок yt-dlp",
                    value = engineSummary.ifBlank { "Движок" },
                    hint = "Ручное обновление встроенного движка стриминга и загрузки",
                ) {
                    dismiss()
                    onUpdateEngine()
                },
                RowItem(
                    icon = R.drawable.ic_share,
                    title = "Скопировать диагностический лог",
                    value = "Лог",
                    hint = "Скопировать технический отчёт в буфер обмена для отладки и поддержки",
                ) {
                    dismiss()
                    onCopyLog()
                },
            )
        }
    }
}
