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
 * Шапка трека + сетка 2×4 быстрых действий (включая живой переключатель «Живая аура») + нижний ряд пилюль,
 * а также визуальный лист выбора стиля обложки.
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
        VisualMode.SPECTRUM -> "Живой круговой спектр вокруг обложки"
        VisualMode.BOTH -> "Аура трека и круговой спектр"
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

        // 2) Сетка 2×4 быстрых действий
        data class TileSpec(
            val icon: Int,
            val label: String,
            val badge: String? = null,
            val active: Boolean = false,
            val enabled: Boolean = true,
            val onClick: () -> Unit,
        )

        val auraOn = Settings.coverSmoke(a)

        fun actionRow(spec: TileSpec, dismiss: Boolean = true): LinearLayout = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = a.dp(48)
            setPadding(a.dp(12), a.dp(8), a.dp(10), a.dp(8))
            background = GradientDrawable().apply {
                cornerRadius = a.dp(13).toFloat()
                setColor(CARD_BG)
            }
            addView(ImageView(a).apply {
                setImageResource(spec.icon)
                setColorFilter(if (spec.active) ACCENT_PINK else ACCENT_LAVENDER)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(a.dp(20), a.dp(20)))
            val labels = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(a.dp(12), 0, 0, 0)
                addView(TextView(a).apply {
                    text = spec.label
                    textSize = 15f
                    typeface = fontMed
                    setTextColor(ON_SURFACE)
                })
                spec.badge?.takeIf { it.isNotBlank() }?.let { badge ->
                    addView(TextView(a).apply { text = badge; textSize = 13f; setTextColor(MUTED) })
                }
            }
            addView(labels, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            isFocusable = true
            setOnClickListener {
                if (dismiss) dlg.dismiss()
                spec.onClick()
            }
        }

        fun section(label: String, icon: Int, actions: List<TileSpec>, expanded: Boolean = false) {
            val available = actions.filter { it.enabled }
            if (available.isEmpty()) return
            val items = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                visibility = if (expanded) View.VISIBLE else View.GONE
            }
            val indicator = TextView(a).apply {
                textSize = 18f
                setTextColor(ACCENT_LAVENDER)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            val header = actionRow(TileSpec(icon, label, onClick = {}), dismiss = false)
            header.addView(indicator)
            fun updateHeader() {
                val open = items.visibility == View.VISIBLE
                indicator.text = if (open) "−" else "+"
                header.contentDescription = if (open) "$label, развёрнуто" else "$label, свёрнуто"
            }
            updateHeader()
            header.setOnClickListener {
                items.visibility = if (items.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                updateHeader()
            }
            root.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = a.dp(10)
            })
            available.forEach { spec ->
                items.addView(actionRow(spec), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = a.dp(4)
                })
            }
            root.addView(items)
        }

        section("Воспроизведение", R.drawable.ic_queue_music, listOf(
            TileSpec(R.drawable.ic_queue_music, "Очередь", enabled = c != null, onClick = cb.onQueue),
            TileSpec(R.drawable.ic_music_note, "Волна", enabled = track != null, onClick = cb.onTuner),
            TileSpec(R.drawable.ic_shuffle, "Перемешать", if (c?.shuffleModeEnabled == true) "Включено" else "Выключено", enabled = c != null, onClick = cb.onShuffle),
            TileSpec(R.drawable.ic_refresh, repeatPillLabel(c?.repeatMode), enabled = c != null, onClick = cb.onRepeat),
            TileSpec(R.drawable.ic_schedule, "Таймер сна", sleepLabel, onClick = cb.onSleep),
        ), expanded = true)

        section("Трек", R.drawable.ic_music_note, buildList {
            add(TileSpec(R.drawable.ic_lyrics, "Текст песни", enabled = track != null, onClick = cb.onLyrics))
            add(TileSpec(R.drawable.ic_headphones, "Источник", enabled = track != null, onClick = cb.onSource))
            add(TileSpec(R.drawable.ic_download, "Скачать", enabled = canDownload, onClick = cb.onDownload))
            add(TileSpec(R.drawable.ic_share, "Поделиться", enabled = track != null, onClick = cb.onShare))
            cb.onTrackRadio?.let { add(TileSpec(R.drawable.ic_play_arrow, "Радио трека", enabled = track != null, onClick = it)) }
            cb.onNotFound?.let { add(TileSpec(R.drawable.ic_link, "Найти в другом сервисе", enabled = track != null, onClick = it)) }
        })

        section("Звук и оформление", R.drawable.ic_equalizer, buildList {
            add(TileSpec(R.drawable.ic_equalizer, "Эквалайзер", eqSubtitle, onClick = cb.onEqualizer))
            add(TileSpec(R.drawable.ic_movie, "Живая аура", liveAuraBadge(auraOn), active = auraOn) {
                Settings.setCoverSmoke(a, !auraOn)
                when {
                    cb.onVisualChanged != null -> cb.onVisualChanged.invoke()
                    cb.onVisualSelected != null -> cb.onVisualSelected.invoke(VisualMode.currentMode(a))
                    else -> cb.onVisual()
                }
            })
            if (cb.onCoverStyleSelected != null || cb.onCoverStyle != null) {
                add(TileSpec(R.drawable.ic_headphones, "Стиль обложки", CoverStyle.current(a).label) {
                    if (cb.onCoverStyleSelected != null) showCoverStylePicker(a, cb.onCoverStyleSelected)
                    else showCoverStylePicker(a) { cb.onCoverStyle?.invoke() }
                })
            }
        })

        section("Дополнительно", R.drawable.ic_link, buildList {
            cb.onBookmarks?.let { add(TileSpec(R.drawable.ic_favorite_border, "Закладки", enabled = track != null, onClick = it)) }
            cb.onAbLoop?.let {
                add(TileSpec(R.drawable.ic_refresh, AbLoopController.statusLabel(track?.let(Library::key)) ?: "Петля A–B", enabled = track != null, onClick = it))
            }
            add(TileSpec(R.drawable.ic_ringtone, "Сделать рингтон", enabled = track != null, onClick = cb.onRingtone))
            add(TileSpec(R.drawable.ic_play_arrow, "За рулём", enabled = c != null, onClick = cb.onCarMode))
            add(TileSpec(R.drawable.ic_person_outline, "Зал Jam", jamCode, onClick = cb.onJam))
        })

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
