package com.zagruzchik.app

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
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
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog

/**
 * Единая дизайн-система SoundAura (build 260).
 *
 * Главный приоритет — высокая читаемость (зрение −10, WCAG AAA на всех текстах),
 * цельный интерфейс без полос/обрезов и полная согласованность цветов от обложки.
 * Все новые и переделанные экраны, шторки и меню опираются только на эти токены.
 */
object AuraDesign {

    // Базовые фоновые поверхности (глубокий обсидиан, без грязной серости и резких швов).
    const val BG_DEEP: Int = 0xFF07060F.toInt()
    const val BG_DOCK: Int = 0xF207060F.toInt()
    const val SURFACE_GLASS: Int = 0xD9110E1E.toInt()
    const val SURFACE_ELEVATED: Int = 0xE618142B.toInt()
    const val SURFACE_SHEET: Int = 0xF5110E1E.toInt()
    const val SURFACE_PILL: Int = 0x24FFFFFF
    const val SURFACE_PILL_ACTIVE: Int = 0x3DFFFFFF

    // Тонкие разделители и мягкие обводки стеклянных групп.
    const val STROKE_SUBTLE: Int = 0x22FFFFFF
    const val STROKE_SOFT: Int = 0x1AFFFFFF
    const val STROKE_ACCENT: Int = 0x66C4B5FD
    const val DIVIDER: Int = 0x18FFFFFF

    // Контрастная типографика (WCAG AAA: основной > 15:1, вторичный > 10:1, подписи > 7:1).
    const val TEXT_PRIMARY: Int = 0xFFF8F7FC.toInt()
    const val TEXT_SECONDARY: Int = 0xFFD2CCE0.toInt()
    const val TEXT_TERTIARY: Int = 0xFFB0A9C4.toInt()
    const val TEXT_GROUP: Int = 0xFFDCD6EC.toInt()

    // Фирменный фолбэк акцента (когда нет активной обложки).
    const val FALLBACK_ACCENT: Int = 0xFF8B5CF6.toInt()
    const val FALLBACK_ACCENT_2: Int = 0xFFFF4F9A.toInt()
    const val ACCENT_LAVENDER: Int = 0xFFC4B5FD.toInt()

    // Геометрия и сетка (кратность 4/8dp).
    const val RADIUS_SHEET: Int = 28
    const val RADIUS_CARD: Int = 20
    const val RADIUS_ROW: Int = 16
    const val RADIUS_CONTROL: Int = 14
    const val RADIUS_PILL: Int = 999

    const val PAD_SCREEN: Int = 16
    const val PAD_CARD: Int = 14
    const val GAP_SECTION: Int = 20
    const val GAP_GROUP: Int = 16
    const val MIN_TOUCH: Int = 48
    const val MIN_ROW_HEIGHT: Int = 60

    // Типографическая шкала (sp).
    const val SIZE_SCREEN_TITLE: Float = 26f
    const val SIZE_SECTION_TITLE: Float = 18f
    const val SIZE_GROUP_LABEL: Float = 13f
    const val SIZE_ROW_TITLE: Float = 16f
    const val SIZE_ROW_VALUE: Float = 13.5f
    const val SIZE_CHIP: Float = 12.5f

    /** Активный главный цвет акцента из палитры текущей обложки (либо фирменный фиолетовый). */
    fun accent(ctx: Context): Int =
        runCatching { CosmicAuroraHeaderView.primaryCoverColor() }
            .getOrNull()
            ?.takeIf { it != 0 }
            ?: runCatching { AuraColors.c1(ctx) }.getOrDefault(FALLBACK_ACCENT)

    /** Второй цвет акцента из палитры обложки (либо фирменный розовый). */
    fun accent2(ctx: Context): Int =
        runCatching { CosmicAuroraHeaderView.secondaryCoverColor() }
            .getOrNull()
            ?.takeIf { it != 0 }
            ?: runCatching { AuraColors.c3(ctx) }.getOrDefault(FALLBACK_ACCENT_2)

    private fun channelLuminance(channel: Int): Double {
        val c = (channel and 0xFF) / 255.0
        return if (c <= 0.03928) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)
    }

    private fun pureLuminance(argb: Int): Double =
        0.2126 * channelLuminance(argb ushr 16) +
            0.7152 * channelLuminance(argb ushr 8) +
            0.0722 * channelLuminance(argb)

    private fun pureBlendArgb(c1: Int, c2: Int, ratio: Float): Int {
        val r = ratio.coerceIn(0f, 1f)
        val ir = 1f - r
        val a = (((c1 ushr 24) and 0xFF) * ir + ((c2 ushr 24) and 0xFF) * r).toInt().coerceIn(0, 255)
        val cr = (((c1 ushr 16) and 0xFF) * ir + ((c2 ushr 16) and 0xFF) * r).toInt().coerceIn(0, 255)
        val cg = (((c1 ushr 8) and 0xFF) * ir + ((c2 ushr 8) and 0xFF) * r).toInt().coerceIn(0, 255)
        val cb = ((c1 and 0xFF) * ir + (c2 and 0xFF) * r).toInt().coerceIn(0, 255)
        return (a shl 24) or (cr shl 16) or (cg shl 8) or cb
    }

    /** Вычисляет коэффициент контрастности WCAG 2.x между передним и фоновым цветом (чистая JVM без Android Color). */
    internal fun contrastRatio(fg: Int, bg: Int): Double {
        val l1 = pureLuminance(fg)
        val l2 = pureLuminance(bg)
        val hi = maxOf(l1, l2)
        val lo = minOf(l1, l2)
        return (hi + 0.05) / (lo + 0.05)
    }

    /**
     * Гармонизированный тон из палитры текущей обложки (без случайного «светофора»).
     * slot 0 — главный акцент, 1 — второй акцент, 2 — мягкий светлый оттенок, 3 — глубокая смесь акцентов.
     */
    fun coverTone(ctx: Context, slot: Int): Int {
        val c1 = accent(ctx)
        val c2 = accent2(ctx)
        return when (((slot % 4) + 4) % 4) {
            0 -> c1
            1 -> c2
            2 -> pureBlendArgb(c1, 0xFFFFFFFF.toInt(), 0.36f)
            else -> pureBlendArgb(c1, c2, 0.50f)
        }
    }

    /** Поднимает светлоту цвета до гарантированного контраста WCAG AAA (≥ 7:1) на [bg]. */
    internal fun ensureReadableOnBg(color: Int, bg: Int = BG_DEEP, minRatio: Double = 7.0): Int {
        val cur = color or (0xFF shl 24)
        if (contrastRatio(cur, bg) >= minRatio) return cur
        for (step in 1..12) {
            val blended = pureBlendArgb(cur, 0xFFFFFFFF.toInt(), step / 12f)
            if (contrastRatio(blended, bg) >= minRatio) return blended
        }
        return TEXT_PRIMARY
    }

    /** Светлая, гарантированно читаемая (WCAG AAA ≥ 7:1) версия акцента обложки для текста/значений. */
    fun readableAccent(ctx: Context): Int =
        ensureReadableOnBg(pureBlendArgb(accent(ctx), 0xFFFFFFFF.toInt(), 0.38f), BG_DEEP, 7.0)

    /** Основной Drawable стеклянной карточки/группы с мягкой обводкой. */
    fun glassCard(
        ctx: Context,
        radiusDp: Int = RADIUS_CARD,
        fill: Int = SURFACE_GLASS,
        stroke: Int = STROKE_SUBTLE,
        strokeWidthDp: Float = 1f,
    ): GradientDrawable = GradientDrawable().apply {
        cornerRadius = if (radiusDp >= RADIUS_PILL) ctx.dp(40).toFloat() else ctx.dp(radiusDp).toFloat()
        setColor(fill)
        if (strokeWidthDp > 0f && Color.alpha(stroke) > 0) {
            setStroke((strokeWidthDp * ctx.resources.displayMetrics.density).toInt().coerceAtLeast(1), stroke)
        }
    }

    /** Кликабельный фон с мягкой рябью поверх стеклянной карточки. */
    fun rippleCard(
        ctx: Context,
        radiusDp: Int = RADIUS_ROW,
        fill: Int = SURFACE_GLASS,
        stroke: Int = STROKE_SUBTLE,
    ): RippleDrawable {
        val content = glassCard(ctx, radiusDp, fill, stroke)
        val mask = glassCard(ctx, radiusDp, Color.WHITE, Color.TRANSPARENT, 0f)
        return RippleDrawable(ColorStateList.valueOf(0x28FFFFFF), content, mask)
    }

    /** Прозрачный рябящий фон для строк внутри уже оформленной стеклянной группы. */
    fun rowRipple(ctx: Context, radiusDp: Int = RADIUS_ROW): RippleDrawable {
        val mask = glassCard(ctx, radiusDp, Color.WHITE, Color.TRANSPARENT, 0f)
        return RippleDrawable(ColorStateList.valueOf(0x22FFFFFF), null, mask)
    }

    /** Фон для нижней шторки: глубокий обсидиан + мягкое верхнее свечение от обложки. */
    fun sheetBackground(ctx: Context): LayerDrawable {
        val r = ctx.dp(RADIUS_SHEET).toFloat()
        val radii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        val base = GradientDrawable().apply {
            cornerRadii = radii
            setColor(SURFACE_SHEET)
            setStroke(ctx.dp(1).coerceAtLeast(1), STROKE_SOFT)
        }
        val glowColor = ColorUtils.setAlphaComponent(accent(ctx), 0x22)
        val glow = GradientDrawable().apply {
            cornerRadii = radii
            gradientType = GradientDrawable.RADIAL_GRADIENT
            setGradientCenter(0.5f, 0f)
            gradientRadius = ctx.dp(240).toFloat()
            colors = intArrayOf(glowColor, Color.TRANSPARENT)
        }
        return LayerDrawable(arrayOf(base, glow))
    }

    /** Полоска-хваталка в верхней части нижней шторки. */
    fun dragHandle(ctx: Context): View = View(ctx).apply {
        background = glassCard(ctx, RADIUS_PILL, 0x4DFFFFFF, Color.TRANSPARENT, 0f)
        layoutParams = LinearLayout.LayoutParams(ctx.dp(40), ctx.dp(4)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = ctx.dp(10)
            bottomMargin = ctx.dp(14)
        }
    }

    /**
     * Обёртка нижней шторки с единой шапкой, фоном и учётом жестовой полосы (navigationBars).
     * Возвращает `(dialog, contentContainer)` — добавляй секции и группы прямо в `contentContainer`.
     */
    fun sheetShell(
        a: Activity,
        title: String,
        subtitle: String? = null,
        expandImmediately: Boolean = true,
    ): Pair<BottomSheetDialog, LinearLayout> {
        val dlg = BottomSheetDialog(a)
        val outer = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            background = sheetBackground(a)
            setPadding(a.dp(PAD_SCREEN), 0, a.dp(PAD_SCREEN), a.dp(20))
        }
        outer.addView(dragHandle(a))

        val fontBold = ResourcesCompat.getFont(a, R.font.onest_bold)
        val fontReg = ResourcesCompat.getFont(a, R.font.onest_regular)

        outer.addView(TextView(a).apply {
            text = title
            textSize = 22f
            setTextColor(TEXT_PRIMARY)
            typeface = fontBold
            letterSpacing = -0.02f
            setPadding(a.dp(4), 0, a.dp(4), 0)
        })
        if (!subtitle.isNullOrBlank()) {
            outer.addView(TextView(a).apply {
                text = subtitle
                textSize = SIZE_ROW_VALUE
                setTextColor(TEXT_SECONDARY)
                typeface = fontReg
                setPadding(a.dp(4), a.dp(4), a.dp(4), a.dp(14))
            })
        } else {
            outer.addView(View(a), LinearLayout.LayoutParams(1, a.dp(12)))
        }

        val content = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
        }
        outer.addView(content, LinearLayout.LayoutParams(-1, -2))

        // Учитываем нижнюю жестовую полосу, чтобы кнопки шторки никогда не обрезались.
        val baseBottom = a.dp(20)
        ViewCompat.setOnApplyWindowInsetsListener(outer) { v, insets ->
            val navBottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            v.setPadding(v.paddingLeft, v.paddingTop, v.paddingRight, baseBottom + navBottom)
            insets
        }

        dlg.setContentView(outer)
        dlg.setOnShowListener {
            val sheet = dlg.findViewById<FrameLayout>(com.google.android.material.R.id.design_bottom_sheet)
            sheet?.setBackgroundColor(Color.TRANSPARENT)
            if (Build.VERSION.SDK_INT >= 29) {
                dlg.window?.isNavigationBarContrastEnforced = false
            }
            dlg.window?.navigationBarColor = Color.TRANSPARENT
            if (expandImmediately && sheet != null) {
                BottomSheetBehavior.from(sheet).apply {
                    state = BottomSheetBehavior.STATE_EXPANDED
                    skipCollapsed = true
                }
            }
        }
        return dlg to content
    }

    /** Единый заголовок секции экрана с опциональной кнопкой действия справа. */
    fun sectionTitle(
        ctx: Context,
        text: String,
        actionText: String? = null,
        onAction: (() -> Unit)? = null,
    ): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(ctx.dp(4), ctx.dp(GAP_SECTION), ctx.dp(2), ctx.dp(10))

        addView(TextView(ctx).apply {
            this.text = text
            textSize = SIZE_SECTION_TITLE
            setTextColor(TEXT_PRIMARY)
            typeface = ResourcesCompat.getFont(ctx, R.font.onest_bold)
            letterSpacing = -0.02f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, -2, 1f))

        if (!actionText.isNullOrBlank() && onAction != null) {
            addView(TextView(ctx).apply {
                this.text = actionText
                textSize = SIZE_ROW_VALUE
                setTextColor(readableAccent(ctx))
                typeface = ResourcesCompat.getFont(ctx, R.font.onest_semibold)
                minHeight = ctx.dp(MIN_TOUCH)
                gravity = Gravity.CENTER
                setPadding(ctx.dp(12), 0, ctx.dp(8), 0)
                isClickable = true
                isFocusable = true
                background = rowRipple(ctx, RADIUS_PILL)
                setOnClickListener { onAction() }
            })
        }
    }

    /** Читаемый заголовок группы настроек/меню (верхний регистр, высокий контраст). */
    fun groupLabel(ctx: Context, text: String): TextView = TextView(ctx).apply {
        this.text = text.uppercase()
        textSize = SIZE_GROUP_LABEL
        setTextColor(TEXT_GROUP)
        typeface = ResourcesCompat.getFont(ctx, R.font.onest_semibold)
        letterSpacing = 0.06f
        setPadding(ctx.dp(6), ctx.dp(GAP_GROUP), ctx.dp(6), ctx.dp(8))
        setShadowLayer(4f, 0f, 1f, 0xD906040D.toInt())
    }

    /** Контрастная стеклянная карточка-контейнер для группы строк. */
    fun groupContainer(ctx: Context, fill: Int = SURFACE_GLASS): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = glassCard(ctx, RADIUS_CARD, fill, STROKE_SUBTLE, 1f)
        clipToOutline = true
        setPadding(0, ctx.dp(4), 0, ctx.dp(4))
    }

    /** Мягкий разделитель между пунктами внутри [groupContainer]. */
    fun divider(ctx: Context, startInsetDp: Int = 66): View = View(ctx).apply {
        setBackgroundColor(DIVIDER)
        layoutParams = LinearLayout.LayoutParams(-1, ctx.dp(1).coerceAtLeast(1)).apply {
            marginStart = ctx.dp(startInsetDp)
            marginEnd = ctx.dp(14)
        }
    }

    /** Стеклянный квадратный бейдж под иконку (тонирован в гармонии с палитрой). */
    fun iconBadge(
        ctx: Context,
        iconRes: Int,
        tint: Int = accent(ctx),
        sizeDp: Int = 38,
        iconDp: Int = 20,
    ): FrameLayout = FrameLayout(ctx).apply {
        val softBg = ColorUtils.setAlphaComponent(tint, 0x30)
        val softStroke = ColorUtils.setAlphaComponent(tint, 0x55)
        background = glassCard(ctx, 12, softBg, softStroke, 1f)
        addView(ImageView(ctx).apply {
            setImageResource(iconRes)
            imageTintList = ColorStateList.valueOf(ColorUtils.blendARGB(tint, Color.WHITE, 0.45f))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, FrameLayout.LayoutParams(ctx.dp(iconDp), ctx.dp(iconDp), Gravity.CENTER))
        layoutParams = LinearLayout.LayoutParams(ctx.dp(sizeDp), ctx.dp(sizeDp))
    }

    /** Единая строка настройки/действия с иконкой, заголовком, значением/статусом и стрелкой. */
    fun settingRow(
        ctx: Context,
        iconRes: Int,
        title: String,
        value: String? = null,
        hint: String? = null,
        accentTint: Int = accent(ctx),
        active: Boolean = false,
        showChevron: Boolean = true,
        onClick: () -> Unit,
    ): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = ctx.dp(MIN_ROW_HEIGHT)
        setPadding(ctx.dp(PAD_CARD), ctx.dp(10), ctx.dp(PAD_CARD), ctx.dp(10))
        isClickable = true
        isFocusable = true
        background = rowRipple(ctx, RADIUS_ROW)
        setOnClickListener { onClick() }

        addView(iconBadge(ctx, iconRes, if (active) accent2(ctx) else accentTint))

        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ctx.dp(14), 0, ctx.dp(10), 0)
        }
        col.addView(TextView(ctx).apply {
            text = title
            textSize = SIZE_ROW_TITLE
            setTextColor(TEXT_PRIMARY)
            typeface = ResourcesCompat.getFont(ctx, R.font.onest_medium)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        if (!value.isNullOrBlank()) {
            col.addView(TextView(ctx).apply {
                text = value
                textSize = SIZE_ROW_VALUE
                setTextColor(if (active) readableAccent(ctx) else TEXT_SECONDARY)
                typeface = ResourcesCompat.getFont(ctx, if (active) R.font.onest_medium else R.font.onest_regular)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, ctx.dp(2), 0, 0)
            })
        }
        if (!hint.isNullOrBlank()) {
            col.addView(TextView(ctx).apply {
                text = hint
                textSize = 12f
                setTextColor(TEXT_TERTIARY)
                typeface = ResourcesCompat.getFont(ctx, R.font.onest_regular)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, ctx.dp(2), 0, 0)
            })
        }
        addView(col, LinearLayout.LayoutParams(0, -2, 1f))

        if (showChevron) {
            addView(TextView(ctx).apply {
                text = "›"
                textSize = 22f
                setTextColor(TEXT_TERTIARY)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                setPadding(ctx.dp(4), 0, ctx.dp(2), 0)
            })
        }
    }

    /** Вторичная стеклянная кнопка-пилюля (`minHeight = 48dp`). */
    fun pillButton(
        ctx: Context,
        text: String,
        iconRes: Int = 0,
        active: Boolean = false,
        onClick: () -> Unit,
    ): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        minimumHeight = ctx.dp(MIN_TOUCH)
        setPadding(ctx.dp(16), ctx.dp(10), ctx.dp(16), ctx.dp(10))
        isClickable = true
        isFocusable = true
        val tint = accent(ctx)
        background = rippleCard(
            ctx = ctx,
            radiusDp = RADIUS_PILL,
            fill = if (active) ColorUtils.setAlphaComponent(tint, 0x45) else SURFACE_PILL,
            stroke = if (active) ColorUtils.setAlphaComponent(tint, 0xAA) else STROKE_SUBTLE,
        )
        if (iconRes != 0) {
            addView(ImageView(ctx).apply {
                setImageResource(iconRes)
                imageTintList = ColorStateList.valueOf(TEXT_PRIMARY)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(ctx.dp(18), ctx.dp(18)).apply { marginEnd = ctx.dp(8) })
        }
        addView(TextView(ctx).apply {
            this.text = text
            textSize = 14.5f
            setTextColor(TEXT_PRIMARY)
            typeface = ResourcesCompat.getFont(ctx, R.font.onest_semibold)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        setOnClickListener { onClick() }
    }

    /** Главная градиентная кнопка действия в цветах Ауры (`minHeight = 52dp`). */
    fun primaryButton(
        ctx: Context,
        text: String,
        iconRes: Int = 0,
        onClick: () -> Unit,
    ): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        minimumHeight = ctx.dp(52)
        setPadding(ctx.dp(20), ctx.dp(12), ctx.dp(20), ctx.dp(12))
        isClickable = true
        isFocusable = true
        val grad = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(accent(ctx), ColorUtils.blendARGB(accent(ctx), accent2(ctx), 0.72f)),
        ).apply {
            cornerRadius = ctx.dp(RADIUS_PILL).toFloat()
        }
        val mask = glassCard(ctx, RADIUS_PILL, Color.WHITE, Color.TRANSPARENT, 0f)
        background = RippleDrawable(ColorStateList.valueOf(0x38FFFFFF), grad, mask)
        if (iconRes != 0) {
            addView(ImageView(ctx).apply {
                setImageResource(iconRes)
                imageTintList = ColorStateList.valueOf(Color.WHITE)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(ctx.dp(20), ctx.dp(20)).apply { marginEnd = ctx.dp(8) })
        }
        addView(TextView(ctx).apply {
            this.text = text
            textSize = 15.5f
            setTextColor(Color.WHITE)
            typeface = ResourcesCompat.getFont(ctx, R.font.onest_bold)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        setOnClickListener { onClick() }
    }

    /** Безопасно добавляет отступ [top] и [bottom] к view для edge-to-edge режимов. */
    fun applySystemBarsPadding(view: View, applyTop: Boolean = false, applyBottom: Boolean = false) {
        val baseL = view.paddingLeft
        val baseT = view.paddingTop
        val baseR = view.paddingRight
        val baseB = view.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(
                baseL,
                if (applyTop) baseT + bars.top else baseT,
                baseR,
                if (applyBottom) baseB + bars.bottom else baseB,
            )
            insets
        }
    }
}
