package com.zagruzchik.app

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.imageview.ShapeableImageView
import com.google.android.material.shape.ShapeAppearanceModel

/**
 * Компактное стеклянное меню плеера SoundAura.
 * Быстрый доступ к очереди и источнику, разделы настроек трека и плеера.
 */
object PlayerMenuSheet {

    private const val ON_SURFACE = Ui.TEXT
    private const val MUTED = Ui.MUTED
    private const val CARD_BG = 0xE0141024.toInt()
    private const val CARD_STROKE = 0x288B5CF6
    private const val ACCENT_LAVENDER = 0xFFC4B5FD.toInt()
    private const val ACCENT_PINK = Ui.PINK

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
        VisualMode.SMOKE -> "Мягкое свечение ауры трека"
        VisualMode.SPECTRUM -> "Живая аура в цветах обложки"
        VisualMode.BOTH -> "Живая аура в ритме трека"
        VisualMode.EDGE_GLOW -> "Пульсирующее свечение по краям экрана"
        VisualMode.SMOKE_EDGE -> "Аура трека и свечение по краям"
    }

    internal fun liveAuraBadge(enabled: Boolean): String = if (enabled) "Вкл" else "Выкл"

    internal fun coverStyleSubtitle(style: CoverStyle): String = when (style) {
        CoverStyle.VINYL -> "Вращающаяся виниловая пластинка"
        CoverStyle.CD -> "Вращающийся компакт-диск с бликом"
        CoverStyle.CASSETTE -> "Ретро-кассета с анимацией катушек"
        CoverStyle.CLEAN -> "Минималистичная чистая обложка"
    }

    /**
     * Стеклянный выбор стиля обложки (все 4 стиля [CoverStyle.entries] с подсветкой и галочкой ✓).
     */
    fun showCoverStylePicker(a: Activity, onChosen: (CoverStyle) -> Unit) {
        if (a.isFinishing || a.isDestroyed) return
        val current = CoverStyle.current(a)
        showOptionSheet(
            a = a,
            title = "Стиль обложки",
            subtitle = "Оформление обложки на экране трека",
            items = listOf(CoverStyle.CD),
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
        val dlg = BottomSheetDialog(a)
        val accent = runCatching { AuraColors.c1(a) }.getOrDefault(Aura.VIOLET)
        val accentPink = runCatching { AuraColors.c2(a) }.getOrDefault(ACCENT_PINK)
        val fontSemi = ResourcesCompat.getFont(a, R.font.onest_semibold)
        val fontMed = ResourcesCompat.getFont(a, R.font.onest_medium)
        val fontReg = ResourcesCompat.getFont(a, R.font.onest_regular)

        val root = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(16), 0, a.dp(16), a.dp(20))
        }
        root.addView(glassDragHandle(a))

        root.addView(TextView(a).apply {
            text = title
            textSize = 18f
            setTextColor(ON_SURFACE)
            if (fontSemi != null) typeface = fontSemi
            setPadding(a.dp(4), 0, a.dp(4), a.dp(2))
        })
        root.addView(TextView(a).apply {
            text = subtitle
            textSize = 13f
            setTextColor(MUTED)
            if (fontReg != null) typeface = fontReg
            setPadding(a.dp(4), 0, a.dp(4), a.dp(12))
        })

        items.forEachIndexed { idx, item ->
            val selected = item == current
            val row = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(a.dp(14), a.dp(12), a.dp(14), a.dp(12))
                isClickable = true
                isFocusable = true
                background = GradientDrawable().apply {
                    cornerRadius = a.dp(Ui.RADIUS_M).toFloat()
                    setColor(
                        if (selected) ColorUtils.setAlphaComponent(accent, 0x3C)
                        else CARD_BG,
                    )
                    setStroke(
                        a.dp(1).coerceAtLeast(1),
                        if (selected) ColorUtils.setAlphaComponent(ACCENT_LAVENDER, 0xCC)
                        else CARD_STROKE,
                    )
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
                textSize = 14.5f
                setTextColor(if (selected) Color.WHITE else ON_SURFACE)
                if (selected && fontSemi != null) typeface = fontSemi
                else if (fontMed != null) typeface = fontMed
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            textCol.addView(TextView(a).apply {
                text = subtitleOf(item)
                textSize = 12.5f
                setTextColor(if (selected) ColorUtils.blendARGB(MUTED, Color.WHITE, 0.35f) else MUTED)
                if (fontReg != null) typeface = fontReg
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, a.dp(2), 0, 0)
            })
            row.addView(textCol)

            if (selected) {
                row.addView(TextView(a).apply {
                    text = "✓"
                    textSize = 16f
                    setTextColor(ColorUtils.blendARGB(accentPink, ACCENT_PINK, 0.45f))
                    if (fontSemi != null) typeface = fontSemi
                    gravity = Gravity.CENTER
                    setPadding(a.dp(12), 0, a.dp(2), 0)
                })
            }

            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                if (idx > 0) topMargin = a.dp(8)
            }
            root.addView(row, lp)
        }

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

        val dlg = BottomSheetDialog(a)
        val fontSemi = ResourcesCompat.getFont(a, R.font.onest_semibold)
        val fontMed = ResourcesCompat.getFont(a, R.font.onest_medium)
        val fontReg = ResourcesCompat.getFont(a, R.font.onest_regular)

        val root = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(16), 0, a.dp(16), a.dp(20))
        }
        root.addView(glassDragHandle(a))

        // 1) Компактная шапка трека (обложка + название + кликабельный исполнитель)
        val head = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(a.dp(4), 0, a.dp(4), a.dp(10))
        }
        head.addView(ShapeableImageView(a).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            shapeAppearanceModel = ShapeAppearanceModel.builder()
                .setAllCornerSizes(a.dp(10).toFloat())
                .build()
            if (track != null) Images.intoTrack(this, track, R.drawable.ph_cover)
            else setImageResource(R.drawable.ph_cover)
        }, LinearLayout.LayoutParams(a.dp(44), a.dp(44)))

        val names = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(12), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        names.addView(TextView(a).apply {
            text = track?.title?.ifBlank { "Сейчас играет" } ?: "Плеер SoundAura"
            textSize = 15.5f
            setTextColor(ON_SURFACE)
            if (fontSemi != null) typeface = fontSemi
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        val artistRaw = track?.let { ArtistUtils.displayArtists(it.artist, it.title) }.orEmpty()
        val artistClickable = artistRaw.isNotBlank() && artistRaw != "Скачано"
        names.addView(TextView(a).apply {
            text = if (artistClickable) "$artistRaw  ›" else artistRaw.ifBlank { "Быстрые действия" }
            textSize = 13f
            setTextColor(if (artistClickable) ACCENT_LAVENDER else MUTED)
            if (fontReg != null) typeface = fontReg
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            if (artistClickable) {
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    dlg.dismiss()
                    ArtistUtils.openArtistOrPicker(a, artistRaw)
                }
            }
        })
        head.addView(names)
        root.addView(head)
        root.addView(glassDivider(a))

        data class Action(
            val icon: Int,
            val title: String,
            val value: String? = null,
            val active: Boolean = false,
            val enabled: Boolean = true,
            val onClick: () -> Unit,
        )

        fun text(label: String, size: Float, color: Int, bold: Boolean = false): TextView = TextView(a).apply {
            this.text = label
            textSize = size
            setTextColor(color)
            typeface = if (bold) fontSemi else fontMed
        }

        fun surface(color: Int, highlighted: Boolean, section: Boolean = false) = GradientDrawable().apply {
            cornerRadius = a.dp(if (section) 18 else 14).toFloat()
            setColor(when {
                highlighted -> ColorUtils.setAlphaComponent(color, 0x33)
                section -> 0x16FFFFFF
                else -> Color.TRANSPARENT
            })
        }

        fun addRow(parent: LinearLayout, view: View, gap: Int) {
            parent.addView(view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = a.dp(gap)
            })
        }

        fun badge(icon: Int, color: Int) = android.widget.FrameLayout(a).apply {
            background = GradientDrawable().apply { cornerRadius = a.dp(12).toFloat(); setColor(ColorUtils.setAlphaComponent(color, 0x1C)) }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            addView(ImageView(a).apply {
                setImageResource(icon)
                setColorFilter(ColorUtils.blendARGB(color, Color.WHITE, 0.46f))
            }, android.widget.FrameLayout.LayoutParams(a.dp(20), a.dp(20), Gravity.CENTER))
        }

        val pins = a.getSharedPreferences("player_pins",0)
        val pinned = pins.getStringSet("items",emptySet()).orEmpty().toMutableSet()
        fun actionRow(action: Action, prominent: Boolean = false) = LinearLayout(a).apply {
            val color = SettingsHub.neonColorFor(action.icon, action.title)
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            // build 257: высота строки фиксированная — меню не скачет
            // от наличия подписи, закреплений и доступности пунктов.
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, a.dp(58))
            alpha = if (action.enabled) 1f else 0.38f
            setPadding(a.dp(9), a.dp(6), a.dp(13), a.dp(6))
            background = surface(color, action.active)
            addView(badge(action.icon, color), LinearLayout.LayoutParams(a.dp(40), a.dp(40)))
            val labels = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(a.dp(10), 0, a.dp(8), 0)
                addView(text(action.title, 15.5f, ON_SURFACE, prominent || action.active).apply {
                    maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                })
                action.value?.takeIf { it.isNotBlank() }?.let {
                    addView(text(it, 13f, if (action.active) ColorUtils.blendARGB(color, Color.WHITE, 0.62f) else 0xFFD2CCE1.toInt()).apply {
                        maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                    })
                }
            }
            addView(labels, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(text(if (action.active) "✓" else "›", 19f, ColorUtils.blendARGB(color, Color.WHITE, 0.49f)).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            })
            contentDescription = listOfNotNull(action.title, action.value?.takeIf { it.isNotBlank() }).joinToString(", ")
            isSelected = action.active
            isFocusable = true
            setOnClickListener { if (action.enabled) { dlg.dismiss(); action.onClick() } }
            setOnLongClickListener {
                val removed = pinned.remove(action.title)
                if (!removed && pinned.size>=3) a.auraSnack("Можно закрепить до трёх действий")
                else {
                    if (!removed) pinned.add(action.title)
                    pins.edit().putStringSet("items",pinned.toSet()).apply()
                    dlg.dismiss()
                    a.auraSnack(if(removed) "Убрано из избранного" else "Закреплено в меню плеера")
                }
                true
            }
        }

        // Плоские группы с заголовками вместо свёрнутых разделов-аккордеонов:
        // всё видно сразу, ничего не спрятано за лишним нажатием.
        fun groupHeader(title: String) {
            addRow(root, text(title.uppercase(), 12.5f, 0xFF9D94B8.toInt(), true).apply {
                setPadding(a.dp(10), a.dp(6), 0, a.dp(2))
            }, 10)
        }

        // Переключатель живого ИИ-апскейла LavaSR: Выкл / LavaSR.
        // Оформлен как обычный пункт меню (бейдж + заголовок + подпись),
        // сегмент под подписью в фирменном фиолетовом, без отдельной карточки.
        // Шит не закрывается — слышно разницу сразу, подпись обновляется по таймеру.
        fun upscaleRow() {
            val color = SettingsHub.neonColorFor(R.drawable.ic_equalizer, "звук")
            val box = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(a.dp(9), a.dp(6), a.dp(13), a.dp(8))
            }
            val headRow = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = a.dp(48)
            }
            headRow.addView(badge(R.drawable.ic_equalizer, color), LinearLayout.LayoutParams(a.dp(40), a.dp(40)))
            val labels = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(a.dp(10), 0, a.dp(8), 0)
            }
            labels.addView(text("ИИ-апскейл вживую", 15.5f, ON_SURFACE, LiveUpscale.mode != LiveUpscale.Mode.OFF).apply {
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            })
            val statusView = text(LiveUpscale.statusForUi(), 13f, 0xFFD2CCE1.toInt()).apply {
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            }
            labels.addView(statusView)
            headRow.addView(labels, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            // Маленький спиннер загрузки справа, виден только пока грузится модель.
            val spinner = android.widget.ProgressBar(a).apply {
                visibility = if (LiveUpscale.isLoading()) View.VISIBLE else View.GONE
            }
            headRow.addView(spinner, LinearLayout.LayoutParams(a.dp(20), a.dp(20)))
            box.addView(headRow)

            // Сегмент-контрол: общая подложка как у поверхностей меню,
            // выбранный — полупрозрачный фиолетовый с лавандовой обводкой.
            val chips = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(a.dp(3), a.dp(3), a.dp(3), a.dp(3))
                background = GradientDrawable().apply {
                    cornerRadius = a.dp(12).toFloat()
                    setColor(0x16FFFFFF)
                }
            }
            val chipViews = mutableListOf<Pair<LiveUpscale.Mode, TextView>>()
            fun paintChips() {
                chipViews.forEach { (mode, chip) ->
                    val selected = LiveUpscale.mode == mode
                    chip.setTextColor(if (selected) Color.WHITE else MUTED)
                    chip.background = GradientDrawable().apply {
                        cornerRadius = a.dp(9).toFloat()
                        setColor(if (selected) ColorUtils.setAlphaComponent(color, 0x59) else Color.TRANSPARENT)
                        if (selected) setStroke(a.dp(1).coerceAtLeast(1), ColorUtils.setAlphaComponent(ACCENT_LAVENDER, 0x99))
                    }
                }
                statusView.text = LiveUpscale.statusForUi()
                spinner.visibility = if (LiveUpscale.isLoading()) View.VISIBLE else View.GONE
            }
            LiveUpscale.Mode.entries.forEach { mode ->
                val chip = text(mode.label, 13.5f, MUTED, true).apply {
                    gravity = Gravity.CENTER
                    setPadding(a.dp(6), a.dp(7), a.dp(6), a.dp(7))
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        LiveUpscale.setMode(a, mode)
                        paintChips()
                    }
                }
                chipViews += mode to chip
                chips.addView(chip, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            // Сегмент выравниваем по текстовой колонке, а не по бейджу.
            box.addView(chips, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = a.dp(50); topMargin = a.dp(4) })

            // Сила эффекта: тот же сегмент-стиль, применяется на ходу.
            // Короткая подпись целиком: длинная обрезалась многоточием.
            val strengthLabel = text("Сила эффекта", 12.5f, MUTED).apply {
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            }
            box.addView(strengthLabel, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = a.dp(50); topMargin = a.dp(8) })
            val strengthChips = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(a.dp(3), a.dp(3), a.dp(3), a.dp(3))
                background = GradientDrawable().apply {
                    cornerRadius = a.dp(12).toFloat()
                    setColor(0x16FFFFFF)
                }
            }
            val strengthViews = mutableListOf<Pair<Int, TextView>>()
            fun paintStrength() {
                strengthLabel.text = "Сила эффекта"
                strengthViews.forEach { (value, chip) ->
                    val selected = LiveUpscale.strengthPercent == value
                    chip.setTextColor(if (selected) Color.WHITE else MUTED)
                    chip.background = GradientDrawable().apply {
                        cornerRadius = a.dp(9).toFloat()
                        setColor(if (selected) ColorUtils.setAlphaComponent(color, 0x59) else Color.TRANSPARENT)
                        if (selected) setStroke(a.dp(1).coerceAtLeast(1), ColorUtils.setAlphaComponent(ACCENT_LAVENDER, 0x99))
                    }
                }
            }
            listOf(30, 60, 100, 150).forEach { value ->
                val chip = text("$value", 13.5f, MUTED, true).apply {
                    gravity = Gravity.CENTER
                    setPadding(a.dp(6), a.dp(7), a.dp(6), a.dp(7))
                    isClickable = true; isFocusable = true
                    setOnClickListener { LiveUpscale.setStrength(a, value); paintStrength() }
                }
                strengthViews += value to chip
                strengthChips.addView(chip, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            box.addView(strengthChips, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = a.dp(50); topMargin = a.dp(4) })
            paintStrength()

            paintChips()
            addRow(root, box, 6)

            // Подпись человеческая: загрузка / работает / ошибка. Никаких
            // провайдеров, миллисекунд и процентов — Danil убрал техническую
            // информацию, когда она объективно не нужна (сборка 234).
            val ticker = object : Runnable {
                override fun run() {
                    if (!box.isAttachedToWindow) return
                    paintChips()
                    box.postDelayed(this, 500)
                }
            }
            box.postDelayed(ticker, 500)
        }

        val auraOn = Settings.coverSmoke(a)
        val shuffleOn = c?.shuffleModeEnabled == true
        val repeatMode = c?.repeatMode
        

        // Все действия одним списком по группам. Закреплённые показываются сверху
        // и не дублируются в своей группе. Исполнитель — в шапке шита, пунктом не нужен.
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

        // build 257: группы по смыслу вопроса пользователя, а не условные:
        // что играет сейчас / как звучит / как играет дальше / что похоже /
        // что сделать с треком / как выглядит. Состав групп стабильный:
        // недоступные пункты видны приглушёнными, а не пропадают.
        val groups: List<Pair<String, List<Action>>> = listOf(
            "Сейчас играет" to listOf(
                Action(R.drawable.ic_queue_music, "Очередь", enabled = c != null, onClick = cb.onQueue),
                Action(R.drawable.ic_lyrics, "Текст песни", enabled = track != null, onClick = cb.onLyrics),
                Action(R.drawable.ic_link, "Сменить источник", enabled = track != null, onClick = cb.onSource),
                Action(R.drawable.ic_download, "Скачать", enabled = canDownload, onClick = cb.onDownload),
            ),
            "Звук" to listOf(
                Action(R.drawable.ic_equalizer, "Эквалайзер", eqSubtitle ?: "Выключен", !eqSubtitle.isNullOrBlank(), onClick = cb.onEqualizer),
                Action(R.drawable.ic_headphones, "Настройки Ауры", "Поток, подбор, вид и история") { AuraSettings.show(a) },
            ),
            "Как играет дальше" to buildList {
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
                cb.onBookmarks?.let { add(Action(R.drawable.ic_favorite_border, "Закладки", enabled = track != null, onClick = it)) }
                add(Action(R.drawable.ic_schedule, "Таймер сна", sleepLabel ?: "Выключен", !sleepLabel.isNullOrBlank(), onClick = cb.onSleep))
            },
            "Похожее" to buildList {
                cb.onTrackRadio?.let { add(Action(R.drawable.ic_play_arrow, "Радио трека", enabled = track != null, onClick = it)) }
                if (track != null) {
                    add(Action(R.drawable.ic_favorite_border, "Больше похожего") { FlowTools.feedback(a, track, 0) })
                    add(Action(R.drawable.ic_schedule, "Не предлагать неделю") { FlowTools.feedback(a, track, 3) })
                }
                add(Action(R.drawable.ic_headphones, "Мои миксы", "9 подборок из медиатеки") { LibraryMixes.show(a) })
            },
            "С треком" to buildList {
                playlistAction?.let { add(it) }
                add(Action(R.drawable.ic_share, "Поделиться", enabled = track != null, onClick = cb.onShare))
                cb.onNotFound?.let { add(Action(R.drawable.ic_search, "Найти в другом сервисе", enabled = track != null, onClick = it)) }
                add(Action(R.drawable.ic_ringtone, "Сделать рингтон", enabled = track != null, onClick = cb.onRingtone))
            },
            "Вид и режимы" to listOf(
                Action(R.drawable.ic_movie, "Живая аура", if (auraOn) "Включена" else "Выключена", auraOn) {
                    Settings.setCoverSmoke(a, !auraOn)
                    when {
                        cb.onVisualChanged != null -> cb.onVisualChanged.invoke()
                        cb.onVisualSelected != null -> cb.onVisualSelected.invoke(VisualMode.currentMode(a))
                        else -> cb.onVisual()
                    }
                },
                Action(R.drawable.ic_play_arrow, "За рулём", enabled = c != null, onClick = cb.onCarMode),
                Action(R.drawable.ic_person_outline, "Зал Jam", jamCode, !jamCode.isNullOrBlank(), onClick = cb.onJam),
            ),
        )

        // build 257: закреплённые — копия сверху, из своих групп НЕ
        // убираются: раньше закрепление перестраивало всё меню и оно
        // скакало. Секция есть всегда, высота предсказуемая.
        val allActions = groups.flatMap { it.second }
        val pinnedActions = allActions.filter { it.title in pinned }
        groupHeader("Закреплённое")
        if (pinnedActions.isEmpty()) {
            addRow(root, text("Удерживайте действие, чтобы закрепить его здесь", 12.5f, 0xFFC8BFD9.toInt()).apply {
                setPadding(a.dp(10), a.dp(8), 0, a.dp(8))
                minimumHeight = a.dp(40)
            }, 4)
        } else {
            pinnedActions.forEach { addRow(root, actionRow(it, prominent = true), 4) }
        }

        groups.forEach { (title, actions) ->
            if (actions.isEmpty() && title != "Звук") return@forEach
            groupHeader(title)
            if (title == "Звук") upscaleRow()  // переключатель апскейла — над эквалайзером
            actions.forEach { addRow(root, actionRow(it), 4) }
        }

        val scroll = androidx.core.widget.NestedScrollView(a).apply {
            isFillViewport = true
            // build 257: высота шита стабильная, меню не прыгает при
            // открытии и не меняет размер от состава пунктов.
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (a.resources.displayMetrics.heightPixels * 0.84f).toInt(),
            )
            addView(root)
        }
        dlg.setContentView(scroll)
        dlg.makeGlassSheet(scroll) {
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
}
