package com.zagruzchik.app

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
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
 * Компактное стеклянное меню плеера SoundAura 16.0.
 * Заменяет длинный системный PopupMenu: шапка трека + сетка 2×4 быстрых действий + нижний ряд пилюль,
 * а также визуальные листы выбора режима визуализации и стиля обложки вместо слепого перебора.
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

    internal fun coverStyleSubtitle(style: CoverStyle): String = when (style) {
        CoverStyle.VINYL -> "Вращающаяся виниловая пластинка"
        CoverStyle.CD -> "Вращающийся компакт-диск с бликом"
        CoverStyle.CASSETTE -> "Ретро-кассета с анимацией катушек"
        CoverStyle.CLEAN -> "Минималистичная чистая обложка"
    }

    /**
     * Стеклянный выбор режима визуализации (все 5 режимов [VisualMode.entries] с подсветкой и галочкой ✓).
     */
    fun showVisualPicker(a: Activity, onChosen: (VisualMode) -> Unit) {
        if (a.isFinishing || a.isDestroyed) return
        val current = VisualMode.currentMode(a)
        showOptionSheet(
            a = a,
            title = "Визуализация",
            subtitle = "Эффект вокруг обложки в плеере",
            items = VisualMode.entries,
            current = current,
            labelOf = { it.label },
            subtitleOf = { visualModeSubtitle(it) },
            onSelect = { chosen ->
                VisualMode.setMode(a, chosen)
                onChosen(chosen)
            },
        )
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
        visualLabel: String,
        eqSubtitle: String?,
        sleepLabel: String?,
        jamCode: String?,
        canDownload: Boolean,
        cb: Callbacks,
    ) {
        if (a.isFinishing || a.isDestroyed) return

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

        val row1 = listOf(
            TileSpec(R.drawable.ic_queue_music, "Очередь", enabled = c != null, onClick = cb.onQueue),
            TileSpec(R.drawable.ic_music_note, "Волна", enabled = track != null, onClick = cb.onTuner),
            TileSpec(R.drawable.ic_lyrics, "Текст", enabled = track != null, onClick = cb.onLyrics),
            TileSpec(
                R.drawable.ic_equalizer,
                "Эквалайзер",
                badge = eqSubtitle?.takeIf { it.isNotBlank() },
                active = !eqSubtitle.isNullOrBlank(),
                onClick = cb.onEqualizer,
            ),
        )
        val row2 = listOf(
            TileSpec(
                R.drawable.ic_schedule,
                "Таймер",
                badge = sleepLabel?.takeIf { it.isNotBlank() },
                active = !sleepLabel.isNullOrBlank(),
                onClick = cb.onSleep,
            ),
            TileSpec(R.drawable.ic_play_arrow, "За рулём", enabled = c != null, onClick = cb.onCarMode),
            TileSpec(
                R.drawable.ic_person_outline,
                "Зал Jam",
                badge = jamCode?.takeIf { it.isNotBlank() },
                active = !jamCode.isNullOrBlank(),
                onClick = cb.onJam,
            ),
            TileSpec(
                R.drawable.ic_movie,
                "Визуал",
                badge = visualLabel.takeIf { it.isNotBlank() },
                active = false,
                onClick = {
                    if (cb.onVisualSelected != null) {
                        showVisualPicker(a, cb.onVisualSelected)
                    } else {
                        showVisualPicker(a) { cb.onVisual() }
                    }
                },
            ),
        )

        fun buildTile(spec: TileSpec): View {
            val tile = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(a.dp(6), a.dp(10), a.dp(6), a.dp(8))
                isClickable = spec.enabled
                isFocusable = spec.enabled
                alpha = if (spec.enabled) 1f else 0.38f
                background = GradientDrawable().apply {
                    cornerRadius = a.dp(15).toFloat()
                    setColor(
                        if (spec.active) ColorUtils.setAlphaComponent(accent, 0x3C)
                        else CARD_BG,
                    )
                    setStroke(
                        a.dp(1).coerceAtLeast(1),
                        if (spec.active) ColorUtils.setAlphaComponent(ACCENT_LAVENDER, 0xD0)
                        else CARD_STROKE,
                    )
                }
            }
            tile.addView(ImageView(a).apply {
                setImageResource(spec.icon)
                setColorFilter(if (spec.active) ACCENT_PINK else ACCENT_LAVENDER)
            }, LinearLayout.LayoutParams(a.dp(22), a.dp(22)))

            tile.addView(TextView(a).apply {
                text = spec.label
                textSize = 11.5f
                setTextColor(if (spec.active) Color.WHITE else ON_SURFACE)
                if (fontMed != null) typeface = fontMed
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = a.dp(6)
            })

            if (!spec.badge.isNullOrBlank()) {
                tile.addView(TextView(a).apply {
                    text = spec.badge
                    textSize = 9.5f
                    setTextColor(if (spec.active) ColorUtils.blendARGB(accentPink, ACCENT_PINK, 0.5f) else MUTED)
                    if (fontReg != null) typeface = fontReg
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    gravity = Gravity.CENTER
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = a.dp(1)
                })
            }

            if (spec.enabled) {
                tile.setOnClickListener {
                    dlg.dismiss()
                    spec.onClick()
                }
            }
            return tile
        }

        fun buildRow(items: List<TileSpec>, topGapDp: Int): LinearLayout = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = a.dp(topGapDp)
            }
            items.forEachIndexed { idx, spec ->
                val lp = LinearLayout.LayoutParams(0, a.dp(74), 1f).apply {
                    if (idx > 0) leftMargin = a.dp(8)
                }
                addView(buildTile(spec), lp)
            }
        }

        root.addView(buildRow(row1, topGapDp = 6))
        root.addView(buildRow(row2, topGapDp = 8))

        // 3) Нижняя компактная горизонтальная полоса пилюль
        val pillsRow = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(a.dp(2), a.dp(12), a.dp(2), a.dp(2))
        }

        fun addPill(
            icon: Int,
            label: String,
            active: Boolean = false,
            enabled: Boolean = true,
            dismissOnTap: Boolean = true,
            onClick: () -> Unit,
        ) {
            val pill = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(a.dp(12), a.dp(8), a.dp(13), a.dp(8))
                isClickable = enabled
                isFocusable = enabled
                alpha = if (enabled) 1f else 0.38f
                background = GradientDrawable().apply {
                    cornerRadius = a.dp(20).toFloat()
                    setColor(
                        if (active) ColorUtils.setAlphaComponent(accent, 0x44)
                        else CARD_BG,
                    )
                    setStroke(
                        a.dp(1).coerceAtLeast(1),
                        if (active) ColorUtils.setAlphaComponent(ACCENT_PINK, 0xC4)
                        else CARD_STROKE,
                    )
                }
                addView(ImageView(a).apply {
                    setImageResource(icon)
                    setColorFilter(if (active) ACCENT_PINK else ACCENT_LAVENDER)
                }, LinearLayout.LayoutParams(a.dp(16), a.dp(16)))
                addView(TextView(a).apply {
                    text = label
                    textSize = 12.5f
                    setTextColor(if (active) Color.WHITE else ON_SURFACE)
                    if (fontMed != null) typeface = fontMed
                    maxLines = 1
                    setPadding(a.dp(6), 0, 0, 0)
                })
                if (enabled) {
                    setOnClickListener {
                        if (dismissOnTap) dlg.dismiss()
                        onClick()
                    }
                }
            }
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, a.dp(36)).apply {
                if (pillsRow.childCount > 0) leftMargin = a.dp(8)
            }
            pillsRow.addView(pill, lp)
        }

        cb.onTrackRadio?.let { trackRadioAction ->
            addPill(
                icon = R.drawable.ic_play_arrow,
                label = "Радио трека",
                enabled = track != null,
                onClick = trackRadioAction,
            )
        }
        cb.onBookmarks?.let { bookmarksAction ->
            addPill(
                icon = R.drawable.ic_favorite_border,
                label = "Закладки",
                enabled = track != null,
                onClick = bookmarksAction,
            )
        }
        cb.onAbLoop?.let { abAction ->
            val abKey = track?.let(Library::key)
            addPill(
                icon = R.drawable.ic_refresh,
                label = AbLoopController.statusLabel(abKey) ?: "Петля A–B",
                active = AbLoopController.isActiveFor(abKey),
                enabled = track != null,
                onClick = abAction,
            )
        }
        if (cb.onCoverStyleSelected != null || cb.onCoverStyle != null) {
            val st = CoverStyle.current(a)
            addPill(
                icon = R.drawable.ic_headphones,
                label = "Стиль: ${st.label}",
                active = st != CoverStyle.CLEAN,
                enabled = true,
                onClick = {
                    if (cb.onCoverStyleSelected != null) {
                        showCoverStylePicker(a, cb.onCoverStyleSelected)
                    } else {
                        showCoverStylePicker(a) { cb.onCoverStyle?.invoke() }
                    }
                },
            )
        }

        val shuffleOn = c?.shuffleModeEnabled == true
        val repeatMode = c?.repeatMode
        addPill(
            icon = R.drawable.ic_shuffle,
            label = "Перемешать",
            active = shuffleOn,
            enabled = c != null,
            onClick = cb.onShuffle,
        )
        addPill(
            icon = R.drawable.ic_refresh,
            label = repeatPillLabel(repeatMode),
            active = isRepeatActive(repeatMode),
            enabled = c != null,
            onClick = cb.onRepeat,
        )
        addPill(
            icon = R.drawable.ic_ringtone,
            label = "Рингтон",
            enabled = track != null,
            onClick = cb.onRingtone,
        )
        if (canDownload) {
            addPill(
                icon = R.drawable.ic_download,
                label = "Скачать",
                enabled = true,
                onClick = cb.onDownload,
            )
        }
        addPill(
            icon = R.drawable.ic_share,
            label = "Поделиться",
            enabled = track != null,
            onClick = cb.onShare,
        )
        addPill(
            icon = R.drawable.ic_headphones,
            label = "Источник",
            enabled = track != null,
            onClick = cb.onSource,
        )
        cb.onNotFound?.let { notFoundAction ->
            addPill(
                icon = R.drawable.ic_link,
                label = "Другой сервис",
                enabled = track != null,
                onClick = notFoundAction,
            )
        }

        val hScroll = HorizontalScrollView(a).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(pillsRow)
        }
        root.addView(hScroll)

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
}
