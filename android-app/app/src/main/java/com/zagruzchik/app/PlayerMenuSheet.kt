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

    private const val ON_SURFACE = 0xFFF8F7FC.toInt()
    private const val MUTED = 0xFFB8B3C8.toInt()
    private const val CARD_BG = 0xE0141024.toInt()
    private const val CARD_STROKE = 0x289D4EDD
    private const val ACCENT_LAVENDER = 0xFFC4B5FD.toInt()
    private const val ACCENT_PINK = 0xFFFF4D94.toInt()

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
                    cornerRadius = a.dp(15).toFloat()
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
        val artistRaw = track?.artist?.trim().orEmpty()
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

        data class Subgroup(val title: String, val actions: List<Action>)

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
        val shortcuts = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        fun actionRow(action: Action, prominent: Boolean = false) = LinearLayout(a).apply {
            val color = SettingsHub.neonColorFor(action.icon, action.title)
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = a.dp(56)
            setPadding(a.dp(9), a.dp(6), a.dp(13), a.dp(6))
            background = surface(color, action.active)
            addView(badge(action.icon, color), LinearLayout.LayoutParams(a.dp(40), a.dp(40)))
            val labels = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(a.dp(10), 0, a.dp(8), 0)
                addView(text(action.title, 15.5f, ON_SURFACE, prominent || action.active))
                action.value?.takeIf { it.isNotBlank() }?.let {
                    addView(text(it, 13f, if (action.active) ColorUtils.blendARGB(color, Color.WHITE, 0.62f) else 0xFFD2CCE1.toInt()))
                }
            }
            addView(labels, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(text(if (action.active) "✓" else "›", 19f, ColorUtils.blendARGB(color, Color.WHITE, 0.49f)).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            })
            contentDescription = listOfNotNull(action.title, action.value?.takeIf { it.isNotBlank() }).joinToString(", ")
            isSelected = action.active
            isFocusable = true
            setOnClickListener { dlg.dismiss(); action.onClick() }
            if (!prominent || action.title in pinned) setOnLongClickListener {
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

        var closeSection: (() -> Unit)? = null
        fun section(title: String, summary: String, icon: Int, color: Int, groups: List<Subgroup>) {
            val sections = groups.map { it.copy(actions = it.actions.filter(Action::enabled)) }.filter { it.actions.isNotEmpty() }
            if (sections.isEmpty()) return
            sections.flatMap { it.actions }.filter { it.title in pinned }.forEach {
                addRow(shortcuts,actionRow(it,true),5)
            }
            val body = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                visibility = View.GONE
                setPadding(a.dp(8), 0, a.dp(2), a.dp(2))
                sections.forEach { group ->
                    addRow(this, text(group.title, 13f, ColorUtils.blendARGB(color, Color.WHITE, 0.46f), true).apply {
                        setPadding(a.dp(8), a.dp(3), 0, a.dp(2))
                    }, 8)
                    group.actions.forEach { addRow(this, actionRow(it), 4) }
                }
            }
            val indicator = text("+", 22f, ColorUtils.blendARGB(color, Color.WHITE, 0.47f)).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            val header = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = a.dp(62)
                setPadding(a.dp(9), a.dp(7), a.dp(13), a.dp(7))
                isFocusable = true
                addView(badge(icon, color), LinearLayout.LayoutParams(a.dp(40), a.dp(40)))
                addView(LinearLayout(a).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(a.dp(10), 0, a.dp(8), 0)
                    addView(text(title, 16f, ON_SURFACE, true))
                    addView(text(summary, 13f, 0xFFCBC5DB.toInt()))
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(indicator)
            }

            fun update(open: Boolean) {
                body.visibility = if (open) View.VISIBLE else View.GONE
                indicator.text = if (open) "⌃" else "⌄"
                header.background = surface(color, highlighted = open, section = true)
                header.isSelected = open
                header.contentDescription = "$title, $summary, ${if (open) "развёрнуто" else "свёрнуто"}"
            }
            update(false)
            header.setOnClickListener {
                val wasOpen = body.visibility == View.VISIBLE
                closeSection?.invoke()
                closeSection = null
                if (!wasOpen) {
                    update(true)
                    closeSection = { update(false) }
                    header.post { header.requestRectangleOnScreen(android.graphics.Rect(0, 0, header.width, header.height + a.dp(54))) }
                }
            }
            addRow(root, header, 4)
            addRow(root, body, 0)
        }

        val auraOn = Settings.coverSmoke(a)
        val shuffleOn = c?.shuffleModeEnabled == true
        val repeatMode = c?.repeatMode
        

        val quick = listOf(
            Action(R.drawable.ic_headphones, "Студия Ауры", "DJ, похожее звучание и капсулы") { AuraStudio.show(a) },
            Action(R.drawable.ic_queue_music, "Очередь", enabled = c != null, onClick = cb.onQueue),

        ).filter(Action::enabled)
        quick.forEach { addRow(root, actionRow(it, prominent = true), 6) }

        addRow(root,shortcuts,0)
        if (pinned.isEmpty()) addRow(root,text("Удерживайте действие в разделе, чтобы закрепить",12.5f,0xFFC8BFD9.toInt()),8)
        val playbackSummary = listOfNotNull(
            "Перемешивание".takeIf { shuffleOn },
            "Повтор".takeIf { isRepeatActive(repeatMode) },
            "Таймер".takeIf { !sleepLabel.isNullOrBlank() },
        ).joinToString(" · ").ifBlank { "Порядок треков, волна и таймер" }
        section("Воспроизведение", playbackSummary, R.drawable.ic_queue_music, 0xFFC084FC.toInt(), listOf(
            Subgroup("Порядок треков", listOf(
                Action(R.drawable.ic_shuffle, "Перемешать", if (shuffleOn) "Включено" else "Выключено", shuffleOn, c != null, cb.onShuffle),
                Action(R.drawable.ic_refresh, "Повтор", when (repeatMode) {
                    Player.REPEAT_MODE_ALL -> "Вся очередь"
                    Player.REPEAT_MODE_ONE -> "Один трек"
                    else -> "Выключен"
                }, isRepeatActive(repeatMode), c != null, cb.onRepeat),
            )),
            Subgroup("Продолжение и таймер", buildList {
                add(Action(R.drawable.ic_headphones, "Мои миксы", "9 подборок из медиатеки") { LibraryMixes.show(a) })
                add(Action(R.drawable.ic_music_note, "Настроить Ауру", enabled = track != null, onClick = cb.onTuner))
                cb.onTrackRadio?.let { add(Action(R.drawable.ic_play_arrow, "Радио трека", enabled = track != null, onClick = it)) }
                add(Action(R.drawable.ic_schedule, "Таймер сна", sleepLabel ?: "Выключен", !sleepLabel.isNullOrBlank(), onClick = cb.onSleep))
            }),
        ))

        section("Медиатека", "Плейлисты, текст, закладки и загрузка", R.drawable.ic_lyrics, 0xFF2DD4BF.toInt(), listOf(
            Subgroup("Ваша музыка", buildList {
                if (track != null) {
                    add(Action(R.drawable.ic_queue_music,"Добавить в плейлист") {
                        val lists = Library.playlists
                        val options = listOf("Создать плейлист" to track.title) + lists.map { it.name to "Треков · ${it.tracks.size}" }
                        showChoiceSheet(a,"Добавить в плейлист",options) { index ->
                            if (index > 0) {
                                val list = lists[index-1]
                                kotlin.concurrent.thread {
                                    val added = Library.appendTrack(list.id,track)
                                    a.runOnUiThread {
                                        if (!a.isDestroyed) a.auraSnack(if (added) "Добавлено в «${list.name}»" else "Песня уже добавлена или плейлист удалён")
                                    }
                                }
                                return@showChoiceSheet
                            }
                            val name = android.widget.EditText(a).apply { hint = "Название"; isSingleLine = true }
                            com.google.android.material.dialog.MaterialAlertDialogBuilder(a)
                                .setTitle("Новый плейлист").setView(name).setNegativeButton("Отмена",null)
                                .setPositiveButton("Создать") { _,_ ->
                                    Library.addPlaylist(name.text.toString().trim().ifBlank { track.title },"Мои треки",listOf(track))
                                    a.auraSnack("Плейлист создан")
                                }.show()
                        }
                    })
                    if (track.artist.isNotBlank()) add(Action(R.drawable.ic_person_outline, "Исполнитель", track.artist) { Rows.openArtist(a,track.artist) })
                }
            }),
            Subgroup("Во время прослушивания", buildList {
                add(Action(R.drawable.ic_lyrics, "Текст песни", enabled = track != null, onClick = cb.onLyrics))
                cb.onBookmarks?.let { add(Action(R.drawable.ic_favorite_border, "Закладки", enabled = track != null, onClick = it)) }
                cb.onAbLoop?.let {
                    val key = track?.let(Library::key)
                    add(Action(R.drawable.ic_refresh, "Повтор фрагмента A–B", AbLoopController.statusLabel(key), AbLoopController.isActiveFor(key), track != null, it))
                }
            }),
            Subgroup("Файлы и ссылки", buildList {
                add(Action(R.drawable.ic_download, "Скачать", enabled = canDownload, onClick = cb.onDownload))
                add(Action(R.drawable.ic_share, "Поделиться", enabled = track != null, onClick = cb.onShare))
                cb.onNotFound?.let { add(Action(R.drawable.ic_search, "Найти в другом сервисе", enabled = track != null, onClick = it)) }
                add(Action(R.drawable.ic_ringtone, "Сделать рингтон", enabled = track != null, onClick = cb.onRingtone))
            }),
        ))

        section("Звук и оформление", "Эквалайзер и живая аура", R.drawable.ic_equalizer, 0xFFF472B6.toInt(), listOf(
            Subgroup("Диагностика",listOf(Action(R.drawable.ic_headphones,"Что сейчас звучит",
                SoundDesk.activeSource.ifBlank { "Проверить звук и сеть" }) { ListeningReport.show(a) })),
            Subgroup("Поток", listOf(Action(R.drawable.ic_link, "Источник и качество",
                SoundDesk.displayedQuality().ifBlank { "Выбрать источник" }, enabled = track != null, onClick = cb.onSource))),
            Subgroup("Звук", listOf(Action(R.drawable.ic_equalizer, "Эквалайзер", eqSubtitle ?: "Выключен", !eqSubtitle.isNullOrBlank(), onClick = cb.onEqualizer))),
            Subgroup("Внешний вид плеера", buildList {
                add(Action(R.drawable.ic_movie, "Живая аура", if (auraOn) "Включена" else "Выключена", auraOn) {
                    Settings.setCoverSmoke(a, !auraOn)
                    when {
                        cb.onVisualChanged != null -> cb.onVisualChanged.invoke()
                        cb.onVisualSelected != null -> cb.onVisualSelected.invoke(VisualMode.currentMode(a))
                        else -> cb.onVisual()
                    }
                })
            }),
        ))

        section("Дополнительно", "Рекомендации, за рулём и Jam", R.drawable.ic_person_outline, 0xFFFBBF24.toInt(), listOf(
            Subgroup("Рекомендации", buildList {
                if (track != null) {
                    add(Action(R.drawable.ic_favorite_border,"Больше похожего") { FlowTools.feedback(a,track,0) })
                    add(Action(R.drawable.ic_schedule,"Не предлагать неделю") { FlowTools.feedback(a,track,3) })
                }
            }),
            Subgroup("Режим плеера", listOf(Action(R.drawable.ic_play_arrow, "За рулём", enabled = c != null, onClick = cb.onCarMode))),
            Subgroup("Совместное прослушивание", listOf(Action(R.drawable.ic_person_outline, "Зал Jam", jamCode, !jamCode.isNullOrBlank(), onClick = cb.onJam))),
        ))

        val scroll = androidx.core.widget.NestedScrollView(a).apply {
            isFillViewport = true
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
