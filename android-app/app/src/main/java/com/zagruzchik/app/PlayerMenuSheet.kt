package com.zagruzchik.app

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import androidx.core.widget.NestedScrollView
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import com.google.android.material.imageview.ShapeableImageView
import com.google.android.material.shape.ShapeAppearanceModel

/**
 * Единое стеклянное меню плеера SoundAura (build 260, AuraDesign).
 * Компактная шапка трека с источником и кликабельными артистами,
 * полоска 4 быстрых действий и контрастные стеклянные группы без визуального шума.
 */
object PlayerMenuSheet {

    data class Callbacks(
        val onQueue: () -> Unit,
        val onTuner: () -> Unit,
        val onLyrics: () -> Unit,
        val onEqualizer: () -> Unit,
        val onSleep: () -> Unit,
        val onJam: () -> Unit,
        val onCarMode: () -> Unit,
        val onVisual: () -> Unit = {},
        val onShuffle: () -> Unit,
        val onRepeat: () -> Unit,
        val onRingtone: () -> Unit,
        val onShare: () -> Unit,
        val onDownload: () -> Unit,
        val onSource: () -> Unit,
        val onNotFound: (() -> Unit)? = null,
        val onTrackRadio: (() -> Unit)? = null,
        val onBookmarks: (() -> Unit)? = null,
        val onAbLoop: (() -> Unit)? = null,
        val onCoverStyle: (() -> Unit)? = null,
        val onVisualSelected: ((VisualMode) -> Unit)? = null,
        val onCoverStyleSelected: ((CoverStyle) -> Unit)? = null,
        val onVisualChanged: (() -> Unit)? = null,
    )

    internal fun repeatPillLabel(repeatMode: Int?): String = when (repeatMode) {
        Player.REPEAT_MODE_ALL -> "Повтор: Все"
        Player.REPEAT_MODE_ONE -> "Повтор: 1"
        else -> "Повтор"
    }

    internal fun isRepeatActive(repeatMode: Int?): Boolean =
        repeatMode == Player.REPEAT_MODE_ALL || repeatMode == Player.REPEAT_MODE_ONE

    internal fun visualModeSubtitle(mode: VisualMode): String = when (mode) {
        VisualMode.SMOKE -> "Спираль и мягкое свечение ауры трека"
        VisualMode.SPECTRUM -> "Живая аура в цветах обложки"
        VisualMode.BOTH -> "Живая аура в ритме трека"
        VisualMode.EDGE_GLOW -> "Пульсирующее свечение по краям экрана"
        VisualMode.SMOKE_EDGE -> "Спираль трека и свечение по краям"
    }

    internal fun liveAuraBadge(enabled: Boolean): String = if (enabled) "Вкл" else "Выкл"

    internal fun coverStyleSubtitle(style: CoverStyle): String = when (style) {
        CoverStyle.VINYL -> "Вращающаяся виниловая пластинка"
        CoverStyle.CD -> "Вращающийся компакт-диск с бликом"
        CoverStyle.CASSETTE -> "Ретро-кассета с анимацией катушек"
        CoverStyle.CLEAN -> "Минималистичная чистая обложка"
    }

    /** Выбор стиля обложки (все 4 стиля [CoverStyle.entries] с подсветкой и галочкой ✓). */
    fun showCoverStylePicker(a: Activity, onChosen: (CoverStyle) -> Unit) {
        if (a.isFinishing || a.isDestroyed) return
        val current = CoverStyle.current(a)
        showOptionSheet(
            a = a,
            title = "Стиль обложки",
            subtitle = "Оформление обложки на экране трека",
            items = CoverStyle.entries,
            current = current,
            labelOf = { it.label },
            subtitleOf = { coverStyleSubtitle(it) },
            onSelect = { chosen ->
                CoverStyle.set(a, chosen)
                onChosen(chosen)
            },
        )
    }

    private fun <T> showOptionSheet(
        a: Activity,
        title: String,
        subtitle: String,
        items: List<T>,
        current: T,
        labelOf: (T) -> String,
        subtitleOf: (T) -> String,
        onSelect: (T) -> Unit,
    ) {
        val (dlg, content) = AuraDesign.sheetShell(a, title, subtitle)
        val group = AuraDesign.groupContainer(a)
        val accent = AuraDesign.accent(a)
        val fontSemi = ResourcesCompat.getFont(a, R.font.onest_semibold)
        val fontMed = ResourcesCompat.getFont(a, R.font.onest_medium)
        val fontReg = ResourcesCompat.getFont(a, R.font.onest_regular)

        items.forEachIndexed { idx, item ->
            val selected = item == current
            val row = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = a.dp(60)
                setPadding(a.dp(14), a.dp(12), a.dp(14), a.dp(12))
                isClickable = true
                isFocusable = true
                background = if (selected) {
                    AuraDesign.rippleCard(
                        a,
                        radiusDp = AuraDesign.RADIUS_ROW,
                        fill = ColorUtils.setAlphaComponent(accent, 0x38),
                        stroke = ColorUtils.setAlphaComponent(AuraDesign.ACCENT_LAVENDER, 0x88),
                    )
                } else {
                    AuraDesign.rowRipple(a, AuraDesign.RADIUS_ROW)
                }
                setOnClickListener {
                    dlg.dismiss()
                    onSelect(item)
                }
            }

            val textCol = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            textCol.addView(TextView(a).apply {
                text = labelOf(item)
                textSize = 16f
                setTextColor(if (selected) Color.WHITE else AuraDesign.TEXT_PRIMARY)
                typeface = if (selected) fontSemi else fontMed
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            textCol.addView(TextView(a).apply {
                text = subtitleOf(item)
                textSize = 13.5f
                setTextColor(if (selected) ColorUtils.blendARGB(AuraDesign.TEXT_SECONDARY, Color.WHITE, 0.35f) else AuraDesign.TEXT_SECONDARY)
                typeface = fontReg
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, a.dp(2), 0, 0)
            })
            row.addView(textCol)

            if (selected) {
                row.addView(TextView(a).apply {
                    text = "✓"
                    textSize = 18f
                    setTextColor(AuraDesign.readableAccent(a))
                    typeface = fontSemi
                    gravity = Gravity.CENTER
                    setPadding(a.dp(12), 0, a.dp(2), 0)
                })
            }

            group.addView(row)
            if (idx < items.lastIndex) group.addView(AuraDesign.divider(a, 16))
        }

        content.addView(group)
        dlg.show()
    }

    fun show(
        a: Activity,
        track: Track?,
        c: MediaController?,
        visualLabel: String = "",
        eqSubtitle: String?,
        sleepLabel: String?,
        jamCode: String?,
        canDownload: Boolean,
        cb: Callbacks,
    ) {
        if (a.isFinishing || a.isDestroyed) return

        val accent = AuraDesign.accent(a)
        val fontBold = ResourcesCompat.getFont(a, R.font.onest_bold)
        val fontSemi = ResourcesCompat.getFont(a, R.font.onest_semibold)
        val fontMed = ResourcesCompat.getFont(a, R.font.onest_medium)
        val fontReg = ResourcesCompat.getFont(a, R.font.onest_regular)

        val (dlg, content) = AuraDesign.sheetShell(
            a = a,
            title = track?.title?.ifBlank { "Сейчас играет" } ?: "Плеер SoundAura",
            subtitle = null,
            expandImmediately = true,
        )

        val scrollBody = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
        }

        // 1) Компактная карточка-шапка трека: обложка + кликабельные артисты + строка источника/качества.
        val headCard = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(a.dp(12), a.dp(12), a.dp(12), a.dp(12))
            background = AuraDesign.glassCard(a, AuraDesign.RADIUS_CARD, AuraDesign.SURFACE_ELEVATED, AuraDesign.STROKE_SUBTLE, 1f)
        }
        headCard.addView(ShapeableImageView(a).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            shapeAppearanceModel = ShapeAppearanceModel.builder()
                .setAllCornerSizes(a.dp(12).toFloat())
                .build()
            if (track != null) Images.intoTrack(this, track, R.drawable.ph_cover)
            else setImageResource(R.drawable.ph_cover)
        }, LinearLayout.LayoutParams(a.dp(52), a.dp(52)))

        val names = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(12), 0, a.dp(6), 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val artistRaw = track?.let { ArtistUtils.displayArtists(it.artist, it.title) }.orEmpty()
        val artistList = artistRaw.split(Regex("""\s*(?:,|&|\bfeat\.?\b|\bft\.?\b)\s*""", RegexOption.IGNORE_CASE))
            .map { it.trim() }.filter { it.isNotEmpty() && it != "Скачано" }.distinct()
        if (artistList.isNotEmpty()) {
            val artistsRow = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            artistList.take(2).forEachIndexed { idx, name ->
                if (idx > 0) {
                    artistsRow.addView(TextView(a).apply {
                        text = " · "
                        textSize = 14.5f
                        setTextColor(AuraDesign.TEXT_TERTIARY)
                        typeface = fontReg
                    })
                }
                artistsRow.addView(TextView(a).apply {
                    text = name
                    textSize = 14.5f
                    setTextColor(AuraDesign.readableAccent(a))
                    typeface = fontSemi
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        dlg.dismiss()
                        ArtistUtils.openArtistOrPicker(a, name)
                    }
                })
            }
            names.addView(artistsRow)
        } else {
            names.addView(TextView(a).apply {
                text = artistRaw.ifBlank { "Быстрые действия" }
                textSize = 14.5f
                setTextColor(AuraDesign.TEXT_SECONDARY)
                typeface = fontReg
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
        }
        val sourceLine = c?.mediaMetadata?.extras?.getString(Playback.X_SOURCE)
            ?.takeIf { it.isNotBlank() }
            ?: if (track != null && Library.localFor(track) != null) "Файл на телефоне"
            else if (LiveUpscale.isCurrentSourceLossless) "Lossless"
            else "Прямой поток"
        names.addView(TextView(a).apply {
            text = sourceLine
            textSize = 13f
            setTextColor(AuraDesign.TEXT_SECONDARY)
            typeface = fontReg
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, a.dp(3), 0, 0)
        })
        headCard.addView(names)
        scrollBody.addView(headCard, LinearLayout.LayoutParams(-1, -2))

        // 2) Полоска 4 быстрых стеклянных пилюль (Очередь / Источник / Эквалайзер / Текст).
        val quickRow = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        data class QuickItem(val icon: Int, val label: String, val enabled: Boolean, val active: Boolean = false, val onClick: () -> Unit)
        val quickItems = listOf(
            QuickItem(R.drawable.ic_queue_music, "Очередь", c != null, false, cb.onQueue),
            QuickItem(R.drawable.ic_link, "Источник", track != null, false, cb.onSource),
            QuickItem(R.drawable.ic_equalizer, "Звук", true, !eqSubtitle.isNullOrBlank(), cb.onEqualizer),
            QuickItem(R.drawable.ic_lyrics, "Текст", track != null, false, cb.onLyrics),
        )
        quickItems.forEachIndexed { idx, q ->
            val pill = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                minimumHeight = a.dp(62)
                setPadding(a.dp(4), a.dp(8), a.dp(4), a.dp(8))
                alpha = if (q.enabled) 1f else 0.40f
                isClickable = q.enabled
                isFocusable = q.enabled
                background = AuraDesign.rippleCard(
                    a,
                    radiusDp = 16,
                    fill = if (q.active) ColorUtils.setAlphaComponent(accent, 0x3D) else AuraDesign.SURFACE_GLASS,
                    stroke = if (q.active) ColorUtils.setAlphaComponent(AuraDesign.ACCENT_LAVENDER, 0x88) else AuraDesign.STROKE_SUBTLE,
                )
                setOnClickListener { if (q.enabled) { dlg.dismiss(); q.onClick() } }
                addView(ImageView(a).apply {
                    setImageResource(q.icon)
                    imageTintList = ColorStateList.valueOf(if (q.active) Color.WHITE else AuraDesign.TEXT_PRIMARY)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LinearLayout.LayoutParams(a.dp(20), a.dp(20)))
                addView(TextView(a).apply {
                    text = q.label
                    textSize = 12.5f
                    setTextColor(if (q.active) Color.WHITE else AuraDesign.TEXT_SECONDARY)
                    typeface = fontMed
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, a.dp(5), 0, 0)
                })
            }
            quickRow.addView(pill, LinearLayout.LayoutParams(0, -2, 1f).apply {
                if (idx > 0) marginStart = a.dp(8)
            })
        }
        scrollBody.addView(quickRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = a.dp(12) })

        data class Action(
            val icon: Int,
            val title: String,
            val value: String? = null,
            val active: Boolean = false,
            val enabled: Boolean = true,
            val onClick: () -> Unit,
        )

        val pins = a.getSharedPreferences("player_pins", 0)
        val pinned = pins.getStringSet("items", emptySet()).orEmpty().toMutableSet()

        fun actionRow(action: Action): View = LinearLayout(a).apply {
            val tint = if (action.active) accent else SettingsHub.neonColorFor(action.icon, action.title)
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = a.dp(56)
            setPadding(a.dp(12), a.dp(9), a.dp(14), a.dp(9))
            alpha = if (action.enabled) 1f else 0.42f
            isClickable = action.enabled
            isFocusable = action.enabled
            background = AuraDesign.rowRipple(a, AuraDesign.RADIUS_ROW)
            addView(AuraDesign.iconBadge(a, action.icon, tint, 36, 19))
            val labels = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(a.dp(12), 0, a.dp(8), 0)
                addView(TextView(a).apply {
                    text = action.title
                    textSize = 15.5f
                    setTextColor(AuraDesign.TEXT_PRIMARY)
                    typeface = if (action.active) fontSemi else fontMed
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                action.value?.takeIf { it.isNotBlank() }?.let {
                    addView(TextView(a).apply {
                        text = it
                        textSize = 13f
                        setTextColor(if (action.active) AuraDesign.readableAccent(a) else AuraDesign.TEXT_SECONDARY)
                        typeface = fontReg
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        setPadding(0, a.dp(2), 0, 0)
                    })
                }
            }
            addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
            addView(TextView(a).apply {
                text = if (action.active) "✓" else "›"
                textSize = if (action.active) 17f else 21f
                setTextColor(if (action.active) AuraDesign.readableAccent(a) else AuraDesign.TEXT_TERTIARY)
                typeface = fontBold
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            })
            contentDescription = listOfNotNull(action.title, action.value?.takeIf { it.isNotBlank() }).joinToString(", ")
            setOnClickListener { if (action.enabled) { dlg.dismiss(); action.onClick() } }
            setOnLongClickListener {
                val removed = pinned.remove(action.title)
                if (!removed && pinned.size >= 3) a.auraSnack("Можно закрепить до трёх действий")
                else {
                    if (!removed) pinned.add(action.title)
                    pins.edit().putStringSet("items", pinned.toSet()).apply()
                    dlg.dismiss()
                    a.auraSnack(if (removed) "Убрано из закреплённых" else "Закреплено в меню плеера")
                }
                true
            }
        }

        // Компактный переключатель живого ИИ-апскейла LavaSR внутри стеклянной группы «Звук и поток».
        fun buildUpscaleBlock(): View {
            val box = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(a.dp(12), a.dp(10), a.dp(12), a.dp(12))
            }
            val headRow = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = a.dp(44)
            }
            headRow.addView(AuraDesign.iconBadge(a, R.drawable.ic_equalizer, accent, 36, 19))
            val labels = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(a.dp(12), 0, a.dp(8), 0)
            }
            labels.addView(TextView(a).apply {
                text = "ИИ-апскейл LavaSR"
                textSize = 15.5f
                setTextColor(AuraDesign.TEXT_PRIMARY)
                typeface = if (LiveUpscale.mode != LiveUpscale.Mode.OFF) fontSemi else fontMed
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            val liveChainStatus = {
                when {
                    LiveUpscale.isCurrentSourceLossless -> "Lossless · оригинал без обработки"
                    LiveUpscale.isActivelyUpscaling -> "Активен · ${LiveUpscale.processedWindows} окон (${LiveUpscale.lastInferMs} мс)"
                    else -> LiveUpscale.statusForUi()
                }
            }
            val statusView = TextView(a).apply {
                text = liveChainStatus()
                textSize = 13f
                setTextColor(AuraDesign.TEXT_SECONDARY)
                typeface = fontReg
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }
            labels.addView(statusView)
            headRow.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
            val spinner = android.widget.ProgressBar(a).apply {
                visibility = if (LiveUpscale.isLoading()) View.VISIBLE else View.GONE
            }
            headRow.addView(spinner, LinearLayout.LayoutParams(a.dp(20), a.dp(20)))
            box.addView(headRow)

            fun segContainer() = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(a.dp(3), a.dp(3), a.dp(3), a.dp(3))
                background = AuraDesign.glassCard(a, 14, 0x1AFFFFFF, AuraDesign.STROKE_SOFT, 1f)
            }
            val modeChips = segContainer()
            val modeViews = mutableListOf<Pair<LiveUpscale.Mode, TextView>>()
            val strengthChips = segContainer()
            val strengthViews = mutableListOf<Pair<Int, TextView>>()

            fun paint() {
                modeViews.forEach { (mode, chip) ->
                    val on = LiveUpscale.mode == mode
                    chip.setTextColor(if (on) Color.WHITE else AuraDesign.TEXT_SECONDARY)
                    chip.background = if (on) {
                        AuraDesign.glassCard(a, 11, ColorUtils.setAlphaComponent(accent, 0x60), ColorUtils.setAlphaComponent(AuraDesign.ACCENT_LAVENDER, 0xAA), 1f)
                    } else null
                }
                strengthViews.forEach { (value, chip) ->
                    val on = LiveUpscale.strengthPercent == value
                    chip.setTextColor(if (on) Color.WHITE else AuraDesign.TEXT_SECONDARY)
                    chip.background = if (on) {
                        AuraDesign.glassCard(a, 11, ColorUtils.setAlphaComponent(accent, 0x60), ColorUtils.setAlphaComponent(AuraDesign.ACCENT_LAVENDER, 0xAA), 1f)
                    } else null
                }
                statusView.text = liveChainStatus()
                spinner.visibility = if (LiveUpscale.isLoading()) View.VISIBLE else View.GONE
            }

            LiveUpscale.Mode.entries.forEach { mode ->
                val chip = TextView(a).apply {
                    text = mode.label
                    textSize = 13.5f
                    typeface = fontSemi
                    gravity = Gravity.CENTER
                    minHeight = a.dp(42)
                    setPadding(a.dp(14), a.dp(8), a.dp(14), a.dp(8))
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { LiveUpscale.setMode(a, mode); paint() }
                }
                modeViews += mode to chip
                modeChips.addView(chip, LinearLayout.LayoutParams(0, -2, 1f))
            }
            listOf(30, 60, 75, 100, 150).forEach { value ->
                val chip = TextView(a).apply {
                    text = "$value%"
                    textSize = 13f
                    typeface = fontMed
                    gravity = Gravity.CENTER
                    minHeight = a.dp(42)
                    setPadding(a.dp(6), a.dp(8), a.dp(6), a.dp(8))
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { LiveUpscale.setStrength(a, value); paint() }
                }
                strengthViews += value to chip
                strengthChips.addView(chip, LinearLayout.LayoutParams(0, -2, 1f))
            }
            box.addView(modeChips, LinearLayout.LayoutParams(-1, -2).apply { topMargin = a.dp(8) })
            box.addView(strengthChips, LinearLayout.LayoutParams(-1, -2).apply { topMargin = a.dp(6) })
            paint()

            val ticker = object : Runnable {
                override fun run() {
                    if (!box.isAttachedToWindow) return
                    paint()
                    box.postDelayed(this, 600L)
                }
            }
            box.postDelayed(ticker, 600L)
            return box
        }

        // Быстрый 1-tap блок «Восстановление звука» (выход, деклиппинг, потолок Bluetooth, лимитер -0.3 дБ).
        fun buildRestoreBlock(): View {
            val box = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(a.dp(14), a.dp(12), a.dp(14), a.dp(12))
            }
            val headRow = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = a.dp(40)
            }
            headRow.addView(AuraDesign.iconBadge(a, R.drawable.ic_headphones, accent, 36, 19))
            val labels = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(a.dp(12), 0, a.dp(8), 0)
            }
            labels.addView(TextView(a).apply {
                text = "Восстановление звука"
                textSize = 15.5f
                setTextColor(AuraDesign.TEXT_PRIMARY)
                typeface = if (SoundRestore.mode != SoundRestore.Mode.OFF) fontSemi else fontMed
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            val statusView = TextView(a).apply {
                textSize = 13f
                setTextColor(AuraDesign.TEXT_SECONDARY)
                typeface = fontReg
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }
            labels.addView(statusView)
            headRow.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
            box.addView(headRow)

            val seg = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(a.dp(3), a.dp(3), a.dp(3), a.dp(3))
                background = AuraDesign.glassCard(a, 14, 0x1AFFFFFF, AuraDesign.STROKE_SOFT, 1f)
            }
            val chips = mutableListOf<Pair<SoundRestore.Mode, TextView>>()
            val orderedModes = listOf(SoundRestore.Mode.OFF, SoundRestore.Mode.AUTO, SoundRestore.Mode.MAX)

            fun describeRestore(): String {
                if (AudioFx.bypass(a)) return "Без обработки (бит-в-бит)"
                val cur = SoundRestore.mode
                if (cur == SoundRestore.Mode.OFF) return "Выключено · лимитер -0.3 дБ"
                val (out, name) = SoundRestore.currentOutput(a)
                val outLabel = when {
                    out == SoundRestore.Output.BLUETOOTH && SoundRestore.isHiResBluetooth(a) -> "BT Hi-Res"
                    out == SoundRestore.Output.BLUETOOTH && name.startsWith("speaker:") -> "BT-колонка"
                    out == SoundRestore.Output.BLUETOOTH -> "Bluetooth"
                    out == SoundRestore.Output.WIRED_HEADPHONES -> "Наушники"
                    else -> "Динамик"
                }
                val suffix = if (cur == SoundRestore.Mode.MAX && out != SoundRestore.Output.SPEAKER && !name.startsWith("speaker:")) {
                    "Кроссфид"
                } else {
                    "Лимитер -0.3 дБ"
                }
                return "${cur.label} · $outLabel · $suffix"
            }

            fun paint() {
                chips.forEach { (m, chip) ->
                    val on = SoundRestore.mode == m
                    chip.setTextColor(if (on) Color.WHITE else AuraDesign.TEXT_SECONDARY)
                    chip.background = if (on) {
                        AuraDesign.glassCard(a, 11, ColorUtils.setAlphaComponent(accent, 0x60), ColorUtils.setAlphaComponent(AuraDesign.ACCENT_LAVENDER, 0xAA), 1f)
                    } else null
                }
                statusView.text = describeRestore()
            }

            orderedModes.forEach { m ->
                val chip = TextView(a).apply {
                    text = if (m == SoundRestore.Mode.MAX) "Макс" else m.label
                    textSize = 13.5f
                    typeface = fontSemi
                    gravity = Gravity.CENTER
                    minHeight = a.dp(42)
                    setPadding(a.dp(14), a.dp(8), a.dp(14), a.dp(8))
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        it.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                        SoundRestore.setMode(a, m)
                        paint()
                    }
                }
                chips += m to chip
                seg.addView(chip, LinearLayout.LayoutParams(0, -2, 1f))
            }
            box.addView(seg, LinearLayout.LayoutParams(-1, -2).apply { topMargin = a.dp(8) })
            paint()
            return box
        }

        val auraOn = Settings.coverSmoke(a)
        val shuffleOn = c?.shuffleModeEnabled == true
        val repeatMode = c?.repeatMode

        val playlistAction = if (track == null) null else Action(R.drawable.ic_queue_music, "Добавить в плейлист") {
            val lists = Library.playlists
            val options = listOf("Создать плейлист" to track.title) + lists.map { it.name to "Треков · ${it.tracks.size}" }
            showChoiceSheet(a, "Добавить в плейлист", options) { index ->
                if (index > 0) {
                    val list = lists[index - 1]
                    kotlin.concurrent.thread {
                        val added = Library.appendTrack(list.id, track)
                        a.runOnUiThread {
                            if (!a.isDestroyed) a.auraSnack(if (added) "Добавлено в «${list.name}»" else "Песня уже добавлена или плейлист удалён")
                        }
                    }
                    return@showChoiceSheet
                }
                val name = android.widget.EditText(a).apply { hint = "Название"; isSingleLine = true }
                com.google.android.material.dialog.MaterialAlertDialogBuilder(a)
                    .setTitle("Новый плейлист").setView(name).setNegativeButton("Отмена", null)
                    .setPositiveButton("Создать") { _, _ ->
                        Library.addPlaylist(name.text.toString().trim().ifBlank { track.title }, "Мои треки", listOf(track))
                        a.auraSnack("Плейлист создан")
                    }.show()
            }
        }

        // 3 компактные стеклянные группы вместо 7 раздробленных секций.
        val groups: List<Pair<String, List<Action>>> = listOf(
            "Звук и поток" to buildList {
                add(Action(R.drawable.ic_equalizer, "Эквалайзер", eqSubtitle ?: "Выключен", !eqSubtitle.isNullOrBlank(), onClick = cb.onEqualizer))
                add(Action(R.drawable.ic_shuffle, "Перемешать", if (shuffleOn) "Включено" else "Выключено", shuffleOn, c != null, cb.onShuffle))
                add(Action(R.drawable.ic_refresh, "Повтор", when (repeatMode) {
                    Player.REPEAT_MODE_ALL -> "Вся очередь"
                    Player.REPEAT_MODE_ONE -> "Один трек"
                    else -> "Выключен"
                }, isRepeatActive(repeatMode), c != null, cb.onRepeat))
                cb.onAbLoop?.let {
                    val key = track?.let(Library::key)
                    add(Action(R.drawable.ic_refresh, "Повтор фрагмента A–B", AbLoopController.statusLabel(key), AbLoopController.isActiveFor(key), track != null, it))
                }
                add(Action(R.drawable.ic_schedule, "Таймер сна", sleepLabel ?: "Выключен", !sleepLabel.isNullOrBlank(), onClick = cb.onSleep))
            },
            "Трек и похожее" to buildList {
                cb.onTrackRadio?.let { add(Action(R.drawable.ic_play_arrow, "Радио трека", enabled = track != null, onClick = it)) }
                playlistAction?.let { add(it) }
                add(Action(R.drawable.ic_download, "Скачать", enabled = canDownload, onClick = cb.onDownload))
                add(Action(R.drawable.ic_share, "Поделиться", enabled = track != null, onClick = cb.onShare))
                cb.onBookmarks?.let { add(Action(R.drawable.ic_favorite_border, "Закладки", enabled = track != null, onClick = it)) }
                if (track != null) {
                    add(Action(R.drawable.ic_favorite_border, "Больше похожего") { FlowTools.feedback(a, track, 0) })
                    add(Action(R.drawable.ic_schedule, "Не предлагать неделю") { FlowTools.feedback(a, track, 3) })
                }
                cb.onNotFound?.let { add(Action(R.drawable.ic_search, "Найти в другом сервисе", enabled = track != null, onClick = it)) }
                add(Action(R.drawable.ic_ringtone, "Сделать рингтон", enabled = track != null, onClick = cb.onRingtone))
            },
            "Вид и режимы" to buildList {
                add(Action(R.drawable.ic_movie, "Живая аура", if (auraOn) "Включена · спираль" else "Выключена", auraOn) {
                    Settings.setCoverSmoke(a, !auraOn)
                    when {
                        cb.onVisualChanged != null -> cb.onVisualChanged.invoke()
                        cb.onVisualSelected != null -> cb.onVisualSelected.invoke(VisualMode.currentMode(a))
                        else -> cb.onVisual()
                    }
                })
                cb.onCoverStyle?.let { add(Action(R.drawable.ic_movie, "Стиль обложки", CoverStyle.current(a).label, onClick = it)) }
                add(Action(R.drawable.ic_headphones, "Мои миксы", "9 подборок из медиатеки") { LibraryMixes.show(a) })
                add(Action(R.drawable.ic_headphones, "Настройки Ауры", "Поток, подбор и история") { AuraSettings.show(a) })
                add(Action(R.drawable.ic_play_arrow, "За рулём", enabled = c != null, onClick = cb.onCarMode))
                add(Action(R.drawable.ic_person_outline, "Зал Jam", jamCode, !jamCode.isNullOrBlank(), onClick = cb.onJam))
            },
        )

        val allActions = groups.flatMap { it.second }
        val pinnedActions = allActions.filter { it.title in pinned }
        if (pinnedActions.isNotEmpty()) {
            scrollBody.addView(AuraDesign.groupLabel(a, "Закреплённое"))
            val pinGroup = AuraDesign.groupContainer(a)
            pinnedActions.forEachIndexed { idx, act ->
                pinGroup.addView(actionRow(act))
                if (idx < pinnedActions.lastIndex) pinGroup.addView(AuraDesign.divider(a, 60))
            }
            scrollBody.addView(pinGroup)
        }

        groups.forEach { (title, actions) ->
            scrollBody.addView(AuraDesign.groupLabel(a, title))
            val group = AuraDesign.groupContainer(a)
            if (title == "Звук и поток") {
                group.addView(buildUpscaleBlock())
                group.addView(AuraDesign.divider(a, 14))
                group.addView(buildRestoreBlock())
                if (actions.isNotEmpty()) group.addView(AuraDesign.divider(a, 14))
            }
            actions.forEachIndexed { idx, act ->
                group.addView(actionRow(act))
                if (idx < actions.lastIndex) group.addView(AuraDesign.divider(a, 60))
            }
            scrollBody.addView(group)
        }

        val maxH = (a.resources.displayMetrics.heightPixels * 0.72f).toInt()
        val scroll = NestedScrollView(a).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(scrollBody)
        }
        content.addView(scroll, LinearLayout.LayoutParams(-1, maxH))
        dlg.show()
    }
}
