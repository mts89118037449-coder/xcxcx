package com.zagruzchik.app

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.transition.TransitionManager
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.imageview.ShapeableImageView
import com.google.android.material.shape.ShapeAppearanceModel
import kotlin.concurrent.thread
import kotlin.math.min

/** Элемент быстрой сетки 2×2 на главном экране (Spotify / Apple Music style). */
data class QuickTile(
    val title: String,
    val subtitle: String,
    val coverUrl: String?,
    val accentColor: Int,
    val coverTracks: List<Track> = emptyList(),
    val onClick: () -> Unit,
)

/** Главная SoundAura: 2×2 быстрый доступ, «Моя аура», вертикальные раскрывающиеся списки и миксы. */
object HomeViews {

    private fun font(a: Activity, resId: Int) =
        androidx.core.content.res.ResourcesCompat.getFont(a, resId)

    private fun text(a: Activity, s: String, sizeSp: Float, bold: Boolean, color: Int) = TextView(a).apply {
        text = s
        textSize = sizeSp
        setTextColor(color)
        includeFontPadding = false
        typeface = font(a, if (bold) R.font.onest_semibold else R.font.onest_medium)
    }

    private fun regularText(a: Activity, s: String, sizeSp: Float, color: Int) = TextView(a).apply {
        text = s
        textSize = sizeSp
        setTextColor(color)
        includeFontPadding = false
        typeface = font(a, R.font.onest_regular)
    }

    private fun boldText(a: Activity, s: String, sizeSp: Float, color: Int) = TextView(a).apply {
        text = s
        textSize = sizeSp
        setTextColor(color)
        includeFontPadding = false
        typeface = font(a, R.font.onest_bold)
    }

    private fun applyRippleForeground(a: Activity, view: View) {
        runCatching {
            val tv = TypedValue()
            if (a.theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true) && tv.resourceId != 0) {
                view.foreground = a.getDrawable(tv.resourceId)
            }
        }
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        (alpha.coerceIn(0, 255) shl 24) or (color and 0x00FFFFFF)

    private fun darken(color: Int, factor: Float): Int {
        val r = (Color.red(color) * factor).toInt().coerceIn(0, 255)
        val g = (Color.green(color) * factor).toInt().coerceIn(0, 255)
        val b = (Color.blue(color) * factor).toInt().coerceIn(0, 255)
        return Color.argb(255, r, g, b)
    }

    /** Чистая JVM-тестируемая подпись для плитки быстрого доступа («12 треков» или [fallback]). */
    internal fun formatQuickSubtitle(count: Int, fallback: String): String {
        if (count <= 0) return fallback
        val mod100 = count % 100
        val mod10 = count % 10
        val word = when {
            mod100 in 11..14 -> "треков"
            mod10 == 1 -> "трек"
            mod10 in 2..4 -> "трека"
            else -> "треков"
        }
        return "$count $word"
    }

    /** Чистая JVM-тестируемая подпись для кнопки раскрытия списка. */
    internal fun formatListExpandLabel(expandWord: String, remainingCount: Int, expanded: Boolean): String =
        if (expanded) "Свернуть ↑" else "$expandWord (ещё $remainingCount) ↓"

    /** Чистая JVM-тестируемая подпись для кнопки раскрытия сетки. */
    internal fun formatGridExpandLabel(expandWord: String, totalCount: Int, expanded: Boolean): String =
        if (expanded) "Свернуть ↑" else "$expandWord ($totalCount) ↓"

    /** Горизонтальная полка с мягким затуханием краёв (сохранена для обратной совместимости). */
    fun shelf(a: Activity): Pair<HorizontalScrollView, LinearLayout> {
        val scroll = HorizontalScrollView(a).apply {
            isHorizontalScrollBarEnabled = false
            isHorizontalFadingEdgeEnabled = true
            setFadingEdgeLength(a.dp(32))
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val inner = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        scroll.addView(inner)
        return scroll to inner
    }

    private fun buildExpandPill(a: Activity, initialLabel: String, onClick: (TextView) -> Unit): TextView {
        return text(a, initialLabel, 13.5f, true, AuraDesign.TEXT_PRIMARY).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = a.dp(Ui.RADIUS_M).toFloat()
                setColor(0x14FFFFFF)
                setStroke(a.dp(1), 0x22FFFFFF)
            }
            clipToOutline = true
            isClickable = true
            isFocusable = true
            applyRippleForeground(a, this)
            setPadding(a.dp(14), a.dp(10), a.dp(14), a.dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                a.dp(44),
            ).apply {
                topMargin = a.dp(8)
            }
            setOnClickListener { onClick(this) }
        }
    }

    /**
     * Вертикальный раскрывающийся список без горизонтальной прокрутки:
     * сразу показывает [initialCount] элементов, а остальные плавно раскрывает по нажатию стеклянной кнопки.
     */
    fun expandableList(
        a: Activity,
        initialCount: Int,
        items: List<View>,
        expandWord: String = "Показать ещё",
    ): LinearLayout {
        val container = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        if (items.isEmpty()) return container

        val visibleCount = initialCount.coerceAtLeast(1)
        items.take(visibleCount).forEach { container.addView(it) }

        val remaining = items.drop(visibleCount)
        if (remaining.isNotEmpty()) {
            val extra = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                visibility = View.GONE
            }
            remaining.forEach { extra.addView(it) }
            container.addView(
                extra,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
            var expanded = false
            val toggleBtn = buildExpandPill(
                a,
                formatListExpandLabel(expandWord, remaining.size, expanded = false),
            ) { btn ->
                expanded = !expanded
                runCatching { TransitionManager.beginDelayedTransition(container) }
                extra.visibility = if (expanded) View.VISIBLE else View.GONE
                btn.text = formatListExpandLabel(expandWord, remaining.size, expanded)
            }
            container.addView(toggleBtn)
        }
        return container
    }

    internal const val ARTIST_AVATAR_DP = 68
    internal const val GRID_COL_GAP_DP = 8

    /**
     * Карточка исполнителя для сетки на Главной:
     * аватар 68dp той же формы, что обложки (скругление 16dp, без блика), без обрезки и наложения.
     */
    fun artistCard(
        a: Activity,
        name: String,
        pictureUrl: String? = null,
        onClick: () -> Unit,
    ): View {
        val density = a.resources.displayMetrics.density
        val avatarPx = a.dp(ARTIST_AVATAR_DP)
        val cell = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            clipChildren = false
            clipToPadding = false
            setPadding(a.dp(2), a.dp(8), a.dp(2), a.dp(8))
            isClickable = true
            isFocusable = true
            contentDescription = name
            applyRippleForeground(a, this)
            setOnClickListener { onClick() }
        }
        val avatar = ShapeableImageView(a).apply {
            id = R.id.cardImage
            scaleType = ImageView.ScaleType.CENTER_CROP
            // Та же форма, что у обложек альбомов: скруглённый квадрат 16dp.
            // Раньше был полуовал с белым бликом по контуру — выглядел инородно (Danil).
            shapeAppearanceModel = ShapeAppearanceModel.builder()
                .setAllCornerSizes(a.dp(16).toFloat())
                .build()
            strokeWidth = 0f
            if (!pictureUrl.isNullOrBlank()) {
                Images.into(this, pictureUrl, R.drawable.ph_artist)
            } else {
                setImageResource(R.drawable.ph_artist)
            }
        }
        cell.addView(
            avatar,
            LinearLayout.LayoutParams(avatarPx, avatarPx).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            },
        )
        cell.addView(
            text(a, name, 13f, true, Color.WHITE).apply {
                id = R.id.cardTitle
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.CENTER_HORIZONTAL
                textAlignment = View.TEXT_ALIGNMENT_CENTER
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = a.dp(8)
            },
        )
        return cell
    }

    /** Псевдоним [artistCard] для совместимости вызовов. */
    fun artistItem(
        a: Activity,
        name: String,
        pictureUrl: String? = null,
        onClick: () -> Unit,
    ): View = artistCard(a, name, pictureUrl, onClick)

    /**
     * Нормализует ячейку сетки (в том числе карточки из `Rows.card` / `item_card.xml`),
     * чтобы в 3-колоночной сетке артистов аватары были ровно 68dp единой формы
     * и подписями по центру без обрезки и наложения.
     */
    private fun normalizeGridCell(a: Activity, item: View, cols: Int) {
        if (item is ViewGroup) {
            item.clipChildren = false
            item.clipToPadding = false
        }
        val img = item.findViewById<ShapeableImageView?>(R.id.cardImage)
        val title = item.findViewById<TextView?>(R.id.cardTitle)
        val sub = item.findViewById<TextView?>(R.id.cardSub)
        if (cols >= 3) {
            val density = a.resources.displayMetrics.density
            val cellWidth = (a.resources.configuration.screenWidthDp - 44) / cols
            val avatarPx = a.dp(cellWidth.coerceIn(56, 88))
            (item as? LinearLayout)?.apply {
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(a.dp(2), a.dp(3), a.dp(2), a.dp(3))
            }
            img?.apply {
                layoutParams = LinearLayout.LayoutParams(avatarPx, avatarPx).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                }
                scaleType = ImageView.ScaleType.CENTER_CROP
                // Единая форма с обложками, без белого блика по контуру.
                shapeAppearanceModel = ShapeAppearanceModel.builder()
                    .setAllCornerSizes(a.dp(16).toFloat())
                    .build()
                strokeWidth = 0f
            }
            title?.apply {
                maxLines = if (sub == null || sub.visibility == View.GONE) 2 else 1
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.CENTER_HORIZONTAL
                textAlignment = View.TEXT_ALIGNMENT_CENTER
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    topMargin = a.dp(4)
                }
            }
            sub?.apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.CENTER_HORIZONTAL
                textAlignment = View.TEXT_ALIGNMENT_CENTER
            }
        } else if (cols == 2) {
            (item as? LinearLayout)?.setPadding(0, a.dp(4), 0, a.dp(6))
            img?.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    a.dp(152),
                )
            }
            title?.apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            sub?.apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
        }
    }

    /**
     * Вертикальная раскрывающаяся сетка [columns]×N с равными колонками и отступом 8dp:
     * сразу показывает [initialRows] рядов, а остальные плавно раскрывает по нажатию стеклянной кнопки.
     */
    fun expandableGrid(
        a: Activity,
        columns: Int,
        initialRows: Int,
        items: List<View>,
        expandWord: String = "Показать всех",
    ): LinearLayout {
        val container = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(0, a.dp(4), 0, a.dp(4))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        if (items.isEmpty()) return container

        val cols = columns.coerceAtLeast(1)
        val initRows = initialRows.coerceAtLeast(1)
        val colGap = a.dp(if (cols == 3) 4 else GRID_COL_GAP_DP)
        val rowGap = a.dp(if (cols == 3) 3 else 8)
        val rows = items.chunked(cols)

        fun buildRow(rowItems: List<View>, addBottomGap: Boolean): LinearLayout {
            val row = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                clipChildren = false
                clipToPadding = false
                setPadding(0, a.dp(4), 0, a.dp(4))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    if (addBottomGap) bottomMargin = rowGap
                }
            }
            rowItems.forEachIndexed { colIndex, item ->
                normalizeGridCell(a, item, cols)
                val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (colIndex > 0) marginStart = colGap
                }
                row.addView(item, lp)
            }
            for (pad in rowItems.size until cols) {
                val spacerLp = LinearLayout.LayoutParams(0, 1, 1f).apply {
                    if (pad > 0) marginStart = colGap
                }
                row.addView(View(a).apply { visibility = View.INVISIBLE }, spacerLp)
            }
            return row
        }

        val initialPart = rows.take(initRows)
        val hiddenPart = rows.drop(initRows)

        initialPart.forEachIndexed { idx, rowItems ->
            val hasNext = idx < initialPart.lastIndex
            container.addView(buildRow(rowItems, addBottomGap = hasNext))
        }

        if (hiddenPart.isNotEmpty()) {
            val extra = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                visibility = View.GONE
                clipChildren = false
                clipToPadding = false
                setPadding(0, rowGap, 0, 0)
            }
            hiddenPart.forEachIndexed { idx, rowItems ->
                extra.addView(buildRow(rowItems, addBottomGap = idx < hiddenPart.lastIndex))
            }
            container.addView(
                extra,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
            var expanded = false
            val toggleBtn = buildExpandPill(
                a,
                formatGridExpandLabel(expandWord, items.size, expanded = false),
            ) { btn ->
                expanded = !expanded
                runCatching { TransitionManager.beginDelayedTransition(container) }
                extra.visibility = if (expanded) View.VISIBLE else View.GONE
                btn.text = formatGridExpandLabel(expandWord, items.size, expanded)
            }
            container.addView(toggleBtn)
        }
        return container
    }

    /** Чистая JVM-тестируемая функция подписи для пилюли потока в баннере «Моя AURA». */
    internal fun flowPillLabel(tunerSummary: String?, hourOfDay: Int): String {
        val custom = tunerSummary?.trim().orEmpty()
        if (custom.isNotEmpty()) return "● $custom"
        val flow = when (hourOfDay) {
            in 5..11 -> "Утренний поток"
            in 12..17 -> "Дневной поток"
            in 18..22 -> "Вечерний поток"
            else -> "Ночной поток"
        }
        return "● $flow"
    }

    /** Единая палитра быстрых плиток 2×2 от цвета активной обложки (без случайного «светофора»). */
    internal fun neonQuickColor(title: String, fallback: Int): Int {
        val cover = CosmicAuroraHeaderView.primaryCoverColor()
        val cover2 = CosmicAuroraHeaderView.secondaryCoverColor()
        val t = title.trim().lowercase()
        val c1 = if (cover != 0) cover else fallback
        val c2 = if (cover2 != 0) cover2 else fallback
        return when {
            "любим" in t -> c1
            "недавн" in t -> androidx.core.graphics.ColorUtils.blendARGB(c1, Color.WHITE, 0.28f)
            "чарт" in t -> c2
            "новинк" in t -> androidx.core.graphics.ColorUtils.blendARGB(c1, c2, 0.52f)
            else -> fallback
        }
    }

    private fun neonQuickIcon(title: String): Int {
        val t = title.trim().lowercase()
        return when {
            "любим" in t -> R.drawable.ic_favorite
            "недавн" in t -> R.drawable.ic_schedule
            "чарт" in t -> R.drawable.ic_equalizer
            "новинк" in t -> R.drawable.ic_ringtone
            else -> R.drawable.ic_play_arrow
        }
    }

    private fun mixNeonColor(mode: PersonalMixes.Mode): Int {
        val c1 = CosmicAuroraHeaderView.primaryCoverColor().takeIf { it != 0 } ?: AuraDesign.FALLBACK_ACCENT
        val c2 = CosmicAuroraHeaderView.secondaryCoverColor().takeIf { it != 0 } ?: AuraDesign.FALLBACK_ACCENT_2
        return when (mode) {
            PersonalMixes.Mode.MOOD -> c1
            PersonalMixes.Mode.REDISCOVER -> androidx.core.graphics.ColorUtils.blendARGB(c1, Color.WHITE, 0.30f)
            PersonalMixes.Mode.DISCOVER -> androidx.core.graphics.ColorUtils.blendARGB(c1, c2, 0.50f)
            PersonalMixes.Mode.LIKES -> c2
        }
    }

    private fun mixNeonIcon(mode: PersonalMixes.Mode): Int = when (mode) {
        PersonalMixes.Mode.MOOD -> R.drawable.ic_music_note
        PersonalMixes.Mode.REDISCOVER -> R.drawable.ic_refresh
        PersonalMixes.Mode.DISCOVER -> R.drawable.ic_headphones
        PersonalMixes.Mode.LIKES -> R.drawable.ic_favorite
    }

    /** Светящийся радиальный неоновый бейдж без рамки (Cosmic Neon Aura). */
    private fun buildNeonIconBadge(
        a: Activity,
        iconRes: Int,
        neonColor: Int,
        sizeDp: Int = 44,
        iconDp: Int = 20,
    ): FrameLayout {
        val sizePx = a.dp(sizeDp)
        val badge = FrameLayout(a).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                gradientType = GradientDrawable.RADIAL_GRADIENT
                gradientRadius = sizePx * 0.56f
                colors = intArrayOf(
                    withAlpha(neonColor, 0xA8),
                    withAlpha(neonColor, 0x3A),
                    Color.TRANSPARENT,
                )
            }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val iconTint = androidx.core.graphics.ColorUtils.blendARGB(neonColor, Color.WHITE, 0.52f)
        badge.addView(
            ImageView(a).apply {
                setImageResource(iconRes)
                setColorFilter(iconTint)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            },
            FrameLayout.LayoutParams(a.dp(iconDp), a.dp(iconDp), Gravity.CENTER),
        )
        return badge
    }

    /**
     * Чистая безрамочная строка персонального микса («Подборки дня»):
     * слева живая обложка/мозаика 2×2 (или неоновый бейдж, если треков нет), по центру заголовок и подпись,
     * справа матовая стеклянная круглая кнопка ▶.
     */
    fun mixRow(a: Activity, mode: PersonalMixes.Mode, onClick: () -> Unit): View =
        mixRow(a, mode, emptyList(), onClick)

    fun mixRow(a: Activity, mode: PersonalMixes.Mode, previewTracks: List<Track>, onClick: () -> Unit): View {
        val row = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = a.dp(62)
            background = AuraDesign.rowRipple(a, AuraDesign.RADIUS_ROW)
            setPadding(a.dp(2), a.dp(7), a.dp(2), a.dp(7))
            isClickable = true
            isFocusable = true
            contentDescription = "${mode.title}. ${mode.description}"
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                a.dp(62),
            )
        }

        val badgeSize = a.dp(48)
        val badge = if (previewTracks.isNotEmpty()) {
            FrameLayout(a).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                Images.intoMosaic(
                    host = this,
                    tracks = previewTracks,
                    sizeDp = 48,
                    cornerDp = 12,
                    fallbackIcon = mixNeonIcon(mode),
                    accentColor = mixNeonColor(mode),
                )
            }
        } else {
            buildNeonIconBadge(a, mixNeonIcon(mode), mixNeonColor(mode), sizeDp = 46, iconDp = 21)
        }
        row.addView(badge, LinearLayout.LayoutParams(badgeSize, badgeSize))

        val labels = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        labels.addView(
            text(a, mode.title, 15.5f, true, AuraDesign.TEXT_PRIMARY).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            },
        )
        labels.addView(
            regularText(a, mode.description, 13f, AuraDesign.TEXT_SECONDARY).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, a.dp(2), 0, 0)
            },
        )
        row.addView(
            labels,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = a.dp(12)
                marginEnd = a.dp(10)
            },
        )

        val playCircleSize = a.dp(36)
        val playCircle = FrameLayout(a).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0x20FFFFFF)
                setStroke(a.dp(1), 0x32FFFFFF)
            }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        playCircle.addView(
            ImageView(a).apply {
                setImageResource(R.drawable.ic_play_arrow)
                setColorFilter(0xF2FFFFFF.toInt())
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            },
            FrameLayout.LayoutParams(a.dp(16), a.dp(16), Gravity.CENTER),
        )
        row.addView(playCircle, LinearLayout.LayoutParams(playCircleSize, playCircleSize))

        return row
    }

    /**
     * Безрамочная 2×2 сетка быстрого доступа (Cosmic Neon Aura):
     * прозрачный фон, светящиеся радиальные неоновые иконки, белый заголовок и подпись #9895A8.
     */
    fun compactQuickPills(a: Activity, items: List<QuickTile>): View {
        val visible = items.take(4)
        if (visible.isEmpty()) {
            return LinearLayout(a).apply { visibility = View.GONE }
        }
        val col = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = a.dp(14)
            }
        }
        val gapHalf = a.dp(6)
        val pillHeight = a.dp(58)
        val rows = visible.chunked(2)
        rows.forEachIndexed { rowIndex, pair ->
            val row = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            pair.forEachIndexed { colIndex, item ->
                val pill = buildCompactQuickPill(a, item)
                val lp = LinearLayout.LayoutParams(0, pillHeight, 1f).apply {
                    if (colIndex == 0) marginEnd = gapHalf else marginStart = gapHalf
                }
                row.addView(pill, lp)
            }
            if (pair.size == 1) {
                row.addView(
                    View(a),
                    LinearLayout.LayoutParams(0, pillHeight, 1f).apply { marginStart = gapHalf },
                )
            }
            col.addView(
                row,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    if (rowIndex < rows.lastIndex) bottomMargin = a.dp(8)
                },
            )
        }
        return col
    }

    private fun buildCompactQuickPill(a: Activity, item: QuickTile): View {
        val pill = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = AuraDesign.rowRipple(a, AuraDesign.RADIUS_ROW)
            setPadding(a.dp(2), a.dp(6), a.dp(4), a.dp(6))
            isClickable = true
            isFocusable = true
            contentDescription = if (item.subtitle.isNotBlank()) "${item.title}, ${item.subtitle}" else item.title
            setOnClickListener { item.onClick() }
        }

        val neon = neonQuickColor(item.title, item.accentColor)
        val badgeSize = a.dp(46)
        val hasArtwork = item.coverTracks.isNotEmpty() || !item.coverUrl.isNullOrBlank()
        val badge: View = if (hasArtwork) {
            FrameLayout(a).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                val artHost = FrameLayout(a)
                if (item.coverTracks.isNotEmpty()) {
                    Images.intoMosaic(
                        host = artHost,
                        tracks = item.coverTracks,
                        sizeDp = 46,
                        cornerDp = 12,
                        fallbackIcon = neonQuickIcon(item.title),
                        accentColor = neon,
                    )
                } else {
                    val img = ShapeableImageView(a).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        shapeAppearanceModel = ShapeAppearanceModel.builder()
                            .setAllCornerSizes(a.dp(12).toFloat()).build()
                    }
                    Images.into(img, item.coverUrl, R.drawable.ph_cover)
                    artHost.addView(img, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                }
                addView(artHost, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                // Маленький акцентный значок-индикатор в углу обложки.
                addView(
                    ImageView(a).apply {
                        setImageResource(neonQuickIcon(item.title))
                        setColorFilter(Color.WHITE)
                        setPadding(a.dp(3), a.dp(3), a.dp(3), a.dp(3))
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(androidx.core.graphics.ColorUtils.setAlphaComponent(neon, 0xE6))
                        }
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    },
                    FrameLayout.LayoutParams(a.dp(18), a.dp(18), Gravity.BOTTOM or Gravity.END).apply {
                        marginEnd = -a.dp(1)
                        bottomMargin = -a.dp(1)
                    },
                )
            }
        } else {
            buildNeonIconBadge(a, neonQuickIcon(item.title), neon, sizeDp = 44, iconDp = 20)
        }
        pill.addView(badge, LinearLayout.LayoutParams(badgeSize, badgeSize))

        val labels = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        labels.addView(
            boldText(a, item.title, 14.5f, AuraDesign.TEXT_PRIMARY).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            },
        )
        if (item.subtitle.isNotBlank()) {
            labels.addView(
                regularText(a, item.subtitle, 12.5f, AuraDesign.TEXT_SECONDARY).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, a.dp(2), 0, 0)
                },
            )
        }
        pill.addView(
            labels,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = a.dp(10)
            },
        )
        return pill
    }

    /**
     * Компактная сетка 2×2 быстрого доступа (сохранена для обратной совместимости).
     */
    fun quickAccessGrid(a: Activity, items: List<QuickTile>): View =
        compactQuickPills(a, items)

    /** Флагманская безрамочная секция «Моя AURA»: бесконечный адаптивный поток по вашему вкусу. */
    fun hero(a: Activity, subtitle: String, onPlay: () -> Unit): View =
        hero(a, subtitle, null, onPlay)

    /** Флагманский безрамочный баннер «Моя AURA», парящий над шёлковыми лентами Cosmic Aurora. */
    fun hero(
        a: Activity,
        subtitle: String,
        onCreateStation: (() -> Unit)?,
        onPlay: () -> Unit,
    ): View {
        val container = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.TRANSPARENT)
            setPadding(a.dp(4), a.dp(14), a.dp(4), a.dp(18))
            isClickable = true
            isFocusable = true
            contentDescription = if (subtitle.isNotBlank()) "Моя AURA. $subtitle" else "Моя AURA"
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = a.dp(10)
            }
        }

        container.addView(
            boldText(a, "Моя AURA", 28f, Color.WHITE).apply {
                letterSpacing = -0.025f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )

        fun buildFlowText(): CharSequence {
            val summary = if (AuraTuner.current.isDefault()) null else AuraTuner.current.summary()
            val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
            val raw = flowPillLabel(summary, hour)
            return android.text.SpannableString(raw).apply {
                setSpan(
                    android.text.style.ForegroundColorSpan(AuraDesign.readableAccent(a)),
                    0,
                    1,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
            }
        }

        // Матовая стеклянная пилюля текущего потока без лишней жёсткой обводки
        val flowPill = text(a, "", 13f, false, AuraDesign.TEXT_PRIMARY).apply {
            text = buildFlowText()
            background = GradientDrawable().apply {
                cornerRadius = a.dp(Ui.RADIUS_M).toFloat()
                setColor(0x22FFFFFF)
            }
            setPadding(a.dp(13), a.dp(7), a.dp(14), a.dp(7))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        container.addView(
            flowPill,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = a.dp(10)
            },
        )

        val actionsRow = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val pillHeight = a.dp(48)
        val pillRadius = a.dp(24).toFloat()

        // 1) Контрастная белая пилюля «▶ Слушать» (#FFFFFF fill, #120E1E dark text)
        val cta = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = pillRadius
                setColor(0xFFFFFFFF.toInt())
            }
            clipToOutline = true
            elevation = a.dp(4).toFloat()
            setPadding(a.dp(18), 0, a.dp(20), 0)
            isClickable = true
            isFocusable = true
            contentDescription = "Слушать «Мою AURA»"
            applyRippleForeground(a, this)
            addView(
                ImageView(a).apply {
                    setImageResource(R.drawable.ic_play_arrow)
                    setColorFilter(0xFF120E1E.toInt())
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                LinearLayout.LayoutParams(a.dp(18), a.dp(18)),
            )
            addView(
                boldText(a, "Слушать", 14.5f, 0xFF120E1E.toInt()).apply {
                    setPadding(a.dp(7), 0, 0, 0)
                },
            )
            setOnClickListener { onPlay() }
        }

        // 2) Матовая стеклянная круглая кнопка ⚙ для настройки потока
        val tuneBtn = FrameLayout(a).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0x26FFFFFF)
                setStroke(a.dp(1), 0x42FFFFFF)
            }
            clipToOutline = true
            isClickable = true
            isFocusable = true
            contentDescription = "Настройки Ауры"
            applyRippleForeground(a, this)
            addView(
                ImageView(a).apply {
                    setImageResource(R.drawable.ic_settings)
                    setColorFilter(Color.WHITE)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                FrameLayout.LayoutParams(a.dp(20), a.dp(20), Gravity.CENTER),
            )
            setOnClickListener {
                // Шестерёнка ведёт в Настройки Ауры — единственный дом этих параметров.
                AuraSettings.show(a) { flowPill.text = buildFlowText() }
            }
            if (onCreateStation != null) {
                setOnLongClickListener {
                    onCreateStation()
                    true
                }
            }
        }

        actionsRow.addView(
            cta,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                pillHeight,
            ),
        )
        actionsRow.addView(
            tuneBtn,
            LinearLayout.LayoutParams(pillHeight, pillHeight).apply {
                marginStart = a.dp(12)
            },
        )

        container.addView(
            actionsRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = a.dp(16)
            },
        )
        container.setOnClickListener { onPlay() }
        return container
    }

    /** Плитка раздела: заголовок, подпись, обложки-превью, необязательная плашка («3 новых»). */
    fun tile(
        a: Activity,
        title: String,
        sub: String,
        covers: List<String?>,
        badge: String?,
        foot: String?,
        tall: Boolean,
        accentColor: Int = 0x24FFFFFF,
        onClick: () -> Unit,
    ): View {
        val onSurface = com.google.android.material.color.MaterialColors.getColor(
            a, com.google.android.material.R.attr.colorOnSurface, Color.WHITE,
        )
        val muted = com.google.android.material.color.MaterialColors.getColor(
            a, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY,
        )
        val v = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(accentColor, 0xE0131320.toInt(), 0xEE0E0E17.toInt()),
            ).apply {
                cornerRadius = a.dp(Ui.RADIUS_L).toFloat()
                setStroke(a.dp(1), 0x1DFFFFFF)
            }
            clipToOutline = true
            setPadding(a.dp(15), a.dp(13), a.dp(15), a.dp(13))
            isClickable = true
            isFocusable = true
            applyRippleForeground(a, this)
            setOnClickListener { onClick() }
        }
        val head = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(
            boldText(a, title, if (tall) 16f else 15f, onSurface).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                letterSpacing = -0.015f
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        if (badge != null) {
            head.addView(
                text(a, badge, 10.5f, true, Color.WHITE).apply {
                    background = AuraColors.drawable(a, a.dp(10).toFloat(), GradientDrawable.Orientation.LEFT_RIGHT)
                    setPadding(a.dp(8), a.dp(3), a.dp(8), a.dp(3))
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = a.dp(6)
                },
            )
        }
        v.addView(head)
        v.addView(
            text(a, sub, 12.5f, false, muted).apply {
                setPadding(0, a.dp(4), 0, 0)
                maxLines = if (tall) 1 else 2
                ellipsize = TextUtils.TruncateAt.END
            },
        )
        if (tall) {
            v.addView(View(a), LinearLayout.LayoutParams(1, 0, 1f))
            val strip = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
            covers.take(3).forEachIndexed { i, url ->
                val img = ShapeableImageView(a).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    shapeAppearanceModel = ShapeAppearanceModel.builder()
                        .setAllCornerSizes(a.dp(10).toFloat())
                        .build()
                    strokeColor = android.content.res.ColorStateList.valueOf(0xFF12121C.toInt())
                    strokeWidth = a.dp(2).toFloat()
                    setPadding(a.dp(1), a.dp(1), a.dp(1), a.dp(1))
                    elevation = (3 - i).toFloat()
                }
                Images.into(img, url, R.drawable.ph_cover)
                strip.addView(
                    img,
                    LinearLayout.LayoutParams(a.dp(50), a.dp(50)).apply {
                        if (i > 0) leftMargin = -a.dp(14)
                    },
                )
            }
            v.addView(strip)
            if (foot != null) {
                v.addView(
                    text(a, foot, 12.5f, true, onSurface).apply {
                        setPadding(0, a.dp(8), 0, 0)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    },
                )
            }
        } else {
            v.addView(View(a), LinearLayout.LayoutParams(1, 0, 1f))
        }
        return v
    }

    fun mixCover(a: Activity, mode: PersonalMixes.Mode, onClick: () -> Unit): View {
        val radius = a.dp(18).toFloat()
        val card = FrameLayout(a).apply {
            minimumHeight = a.dp(132)
            background = GradientDrawable().apply {
                cornerRadius = radius
                setColor(0xFF1E192D.toInt())
            }
            clipToOutline = true
            foreground = a.getDrawable(R.drawable.bg_mix_focus)
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
        card.addView(
            ImageView(a).apply {
                setImageResource(mode.artwork)
                scaleType = ImageView.ScaleType.CENTER_CROP
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            },
            FrameLayout.LayoutParams(-1, -1),
        )
        // Smooth bottom-heavy editorial contrast scrim so typography is always legible over any artwork.
        card.addView(
            View(a).apply {
                background = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(0x14080710, 0x6E080710, 0xEB080710.toInt()),
                ).apply {
                    cornerRadius = radius
                    setStroke(a.dp(1), 0x16FFFFFF)
                }
            },
            FrameLayout.LayoutParams(-1, -1),
        )
        val labels = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(14), a.dp(10), a.dp(14), a.dp(12))
            addView(
                boldText(a, mode.title, 15f, Color.WHITE).apply {
                    letterSpacing = -0.015f
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    setLineSpacing(0f, 1.05f)
                },
            )
            addView(
                text(a, mode.description, 11.5f, false, 0xD0FFFFFF.toInt()).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, a.dp(4), 0, 0)
                },
            )
        }
        card.addView(labels, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        return card
    }

    /** Сетка 2×N плиток. */
    fun grid(a: Activity, rows: List<Pair<View, View>>, heightsDp: List<Int>): View {
        val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        rows.forEachIndexed { i, (l, r) ->
            val row = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
            val h = maxOf(a.dp(heightsDp[i]), l.minimumHeight, r.minimumHeight)
            row.addView(l, LinearLayout.LayoutParams(0, h, 1f).apply { rightMargin = a.dp(6) })
            row.addView(r, LinearLayout.LayoutParams(0, h, 1f).apply { leftMargin = a.dp(6) })
            col.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = a.dp(12) })
        }
        return col
    }

    /**
     * «Аура дня»: каждое нажатие — новая подборка (радио любимых исполнителей + новые песни по вашим тегам), а не перемешанная
     * прошлая. Следующая готовится заранее, сразу после нажатия, — поэтому играет мгновенно.
     */
    @Volatile private var auraLaunching = false

    fun playAura(a: androidx.activity.ComponentActivity) {
        if (auraLaunching) return
        // Build 260: мгновенный старт — если горячая колода (или офлайн-треки) уже готовы,
        // играем СРАЗУ (<150 мс) без блокирующего оверлея и обновляем следующую колоду в фоне.
        val hotDeck = AuraDay.takeReadyDeck(a.applicationContext)
        if (hotDeck.size >= 2) {
            val session = AuraSession(Taste.favoriteArtists(4)).also { it.registerFeatures(hotDeck) }
            thread { AuraDay.played(a.applicationContext, hotDeck); AuraDay.prepare(a.applicationContext, delayMs = 500L) }
            Playback.playAura(a, hotDeck.map { Playback.QItem(it, Library.localFor(it), it.url) }, session)
            return
        }
        val instantLocal = (Library.downloaded().map { it.first } + Library.favorites.filter { MediaCache.has(it) })
            .distinctBy { Library.key(it) }.shuffled()
        if (instantLocal.isNotEmpty()) {
            val session = AuraSession(Taste.favoriteArtists(4)).also { it.registerFeatures(instantLocal.take(20)) }
            Playback.playAura(a, instantLocal.take(6).map { Playback.QItem(it, Library.localFor(it), it.url) }, session)
            thread {
                val tail = runCatching { AuraDay.build(a.applicationContext) {} }.getOrDefault(emptyList())
                if (tail.isNotEmpty()) {
                    AuraDay.played(a.applicationContext, instantLocal.take(6) + tail)
                    a.runOnUiThread {
                        if (!a.isFinishing && !a.isDestroyed) {
                            Playback.appendQueue(a, tail.map { Playback.QItem(it, Library.localFor(it), it.url) })
                        }
                    }
                }
            }
            return
        }
        auraLaunching = true
        val overlay = AuraOverlay.show(a)
        thread {
            try {
                val proposed = runCatching {
                    AuraDay.build(a.applicationContext) { msg ->
                        a.runOnUiThread { if (!overlay.cancelled && !a.isFinishing && !a.isDestroyed) overlay.say(msg) }
                    }
                }.getOrDefault(emptyList())
                val mixed = if (proposed.size >= 2) proposed else {
                    (proposed + Library.downloaded().map { it.first }.shuffled() + Library.favorites.shuffled())
                        .distinctBy { Library.key(it) }.take(30)
                }
                val session = AuraSession(Taste.favoriteArtists(4))
                if (mixed.isNotEmpty()) session.registerFeatures(mixed)
                a.runOnUiThread {
                    auraLaunching = false
                    if (overlay.cancelled || a.isFinishing || a.isDestroyed) return@runOnUiThread
                    if (!a.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
                        overlay.dismiss(0, now = true)
                        return@runOnUiThread
                    }
                    if (mixed.isEmpty()) {
                        overlay.say("Нет связи — попробуйте ещё раз")
                        overlay.dismiss(1500)
                    } else {
                        thread { AuraDay.played(a.applicationContext, mixed) }
                        Playback.playAura(a, mixed.map { Playback.QItem(it, Library.localFor(it), it.url) }, session)
                        overlay.dismiss(extraMs = 450, now = false)
                    }
                }
            } catch (t: Throwable) {
                auraLaunching = false
                a.runOnUiThread {
                    if (!a.isFinishing && !a.isDestroyed) overlay.dismiss(0, now = true)
                }
            }
        }
    }

    /** Радио от последней песни (или любимого исполнителя): мгновенный старт из локальных/кэш треков + добор сети в хвост. */
    fun playRadio(a: Activity, snack: (String) -> Unit) {
        val seed = History.all.firstOrNull { it.kind == Kind.MUSIC && it.track.artist.isNotBlank() }?.track
            ?: Taste.favoriteArtists(1).firstOrNull()?.let { Track(it, it) }
            ?: return snack("Включите любую песню — радио подберёт похожее")
        snack("Радио: похоже на «${seed.artist}»")
        val quickLocal = (Library.favorites + Library.downloaded().map { it.first })
            .distinctBy { Library.key(it) }
            .filter { !Taste.disliked(it) && (it.artist.equals(seed.artist, true) || MediaCache.has(it) || Library.localFor(it) != null) }
            .shuffled()
            .take(4)
        if (quickLocal.isNotEmpty()) {
            Playback.playQueue(a, quickLocal.map { Playback.QItem(it, Library.localFor(it), it.url) }, 0)
        }
        thread {
            val fromSeed = runCatching { Catalog.radio(seed, emptyList()) }.getOrDefault(emptyList())
            val fav = Taste.favoriteArtists(6).firstOrNull { !it.equals(seed.artist, true) }
            val fromFav = fav?.let { runCatching { Catalog.radio(Track(it, it), emptyList()) }.getOrDefault(emptyList()) }.orEmpty()
            val discoveries = runCatching { Recs.today(a.applicationContext, 30) }.getOrDefault(emptyList()).shuffled()
            val list = Reco.spacedCap(
                Reco.blend(listOf(fromSeed to 9, fromFav to 4, discoveries to 2), limit = 15, maxPerArtist = 2),
                maxPerArtist = 2, minGap = 3,
            ).filter { !Taste.disliked(it) }
            a.runOnUiThread {
                if (a.isFinishing || a.isDestroyed) return@runOnUiThread
                if (quickLocal.isNotEmpty()) {
                    if (list.isNotEmpty()) Playback.appendQueue(a, list.map { Playback.QItem(it, Library.localFor(it), it.url) })
                } else if (list.isEmpty()) snack("Радио сейчас недоступно")
                else Playback.playQueue(a, list.map { Playback.QItem(it, Library.localFor(it), it.url) }, 0)
            }
        }
    }
}
