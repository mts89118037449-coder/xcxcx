package com.zagruzchik.app

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import java.util.Locale

/**
 * Утилиты очистки имён артистов от посторонних CJK-алиасов и разбора совместных треков (feat / x / & / ,)
 * с выбором исполнителя в стеклянном bottom sheet.
 */
object ArtistUtils {

    private val LATIN_OR_CYRILLIC = Regex("[A-Za-z\\u0400-\\u04FF]")
    private val CJK_CHAR_CLASS = "\\u4E00-\\u9FFF\\u3400-\\u4DBF\\u3040-\\u30FF\\uAC00-\\uD7AF"
    private val PAREN_CJK = Regex("[(\\[（【][^)\\]）】]*[$CJK_CHAR_CLASS][^)\\]）】]*[)\\]）】]")
    private val STANDALONE_CJK = Regex("[$CJK_CHAR_CLASS]+")
    private val MULTI_SPACE = Regex("\\s+")
    private val ORPHAN_SEP = Regex("^[/·•|\\-,\\s]+|[/·•|\\-,\\s]+$")

    // Разделители совместных исполнителей (кроме " x ", который обрабатывается с проверкой длины сторон).
    private val PRIMARY_SPLIT = Regex(
        """(?i)(?:\s*,\s*|\s*&\s*|\s*×\s*|\s+(?:feat\.?|ft\.?|featuring|при\s+уч\.?)\s+|\(\s*(?:feat\.?|ft\.?|featuring|при\s+уч\.?)\s+|\[\s*(?:feat\.?|ft\.?|featuring|при\s+уч\.?)\s+)"""
    )
    private val SPACE_X_SPACE = Regex("""(?i)\s+x\s+""")

    /** Проверяет, содержит ли строка символы CJK (китайские, японские или корейские). */
    internal fun containsCjk(s: String): Boolean {
        for (ch in s) {
            val code = ch.code
            if (
                code in 0x4E00..0x9FFF ||
                code in 0x3400..0x4DBF ||
                code in 0x3040..0x30FF ||
                code in 0xAC00..0xD7AF
            ) {
                return true
            }
        }
        return false
    }

    /**
     * Убирает посторонние CJK-алиасы (например, `Max Korzh (麦克斯)` -> `Max Korzh`),
     * если в имени есть латиница или кириллица, а в [titleHint] нет CJK.
     */
    fun sanitizeArtist(raw: String, titleHint: String = ""): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        if (!containsCjk(trimmed) || containsCjk(titleHint) || !LATIN_OR_CYRILLIC.containsMatchIn(trimmed)) {
            return trimmed
        }
        var cleaned = PAREN_CJK.replace(trimmed, " ")
        cleaned = STANDALONE_CJK.replace(cleaned, " ")
        cleaned = cleaned.replace(Regex("""\s*[/·•|]\s*"""), " ")
        cleaned = MULTI_SPACE.replace(cleaned, " ").trim()
        cleaned = ORPHAN_SEP.replace(cleaned, "").trim()
        return cleaned.ifEmpty { trimmed }
    }

    /**
     * Разбивает строку с несколькими исполнителями (`feat.`, `ft.`, `featuring`, `при уч.`, `,`, `&`, `×`, ` x `)
     * на чистый список без дубликатов (без учёта регистра).
     * Аккуратно сохраняет имена вроде `Lil Nas X` или `X Ambassadors`.
     */
    fun splitFeatArtists(raw: String): List<String> {
        val base = raw.trim()
        if (base.isEmpty()) return emptyList()

        val primaryParts = PRIMARY_SPLIT.split(base)
        val expanded = mutableListOf<String>()
        for (part in primaryParts) {
            val cleanedPart = stripOuterBrackets(part.trim())
            if (cleanedPart.isEmpty()) continue
            expanded.addAll(splitBySpaceX(cleanedPart))
        }

        val seen = HashSet<String>()
        val result = mutableListOf<String>()
        for (item in expanded) {
            val clean = sanitizeArtist(stripOuterBrackets(item.trim()))
                .replace(MULTI_SPACE, " ")
                .trim()
            if (clean.isEmpty()) continue
            val key = clean.lowercase(Locale.ROOT)
            if (seen.add(key)) {
                result.add(clean)
            }
        }
        return result
    }

    private fun splitBySpaceX(segment: String): List<String> {
        val matches = SPACE_X_SPACE.findAll(segment).toList()
        if (matches.isEmpty()) return listOf(segment)

        val out = mutableListOf<String>()
        var start = 0
        for (m in matches) {
            val left = segment.substring(start, m.range.first).trim()
            val right = segment.substring(m.range.last + 1).trim()
            if (left.length >= 2 && right.length >= 2) {
                out.add(left)
                start = m.range.last + 1
            }
        }
        val tail = segment.substring(start).trim()
        if (tail.isNotEmpty()) out.add(tail)
        return out
    }

    private fun stripOuterBrackets(s: String): String {
        var r = s.trim()
        while (r.startsWith("(") && !r.contains(")")) r = r.removePrefix("(").trim()
        while (r.endsWith(")") && !r.contains("(")) r = r.removeSuffix(")").trim()
        while (r.startsWith("[") && !r.contains("]")) r = r.removePrefix("[").trim()
        while (r.endsWith("]") && !r.contains("[")) r = r.removeSuffix("]").trim()
        return r
    }

    /**
     * Открывает страницу исполнителя напрямую (если он один) или показывает
     * тёмно-стеклянный bottom sheet «Выберите исполнителя» для фитов.
     */
    fun openArtistOrPicker(a: Activity, rawArtist: String, titleHint: String = "") {
        val artists = splitFeatArtists(sanitizeArtist(rawArtist, titleHint))
        if (artists.isEmpty()) return
        if (artists.size == 1) {
            Rows.openArtist(a, artists[0])
            return
        }

        val dlg = BottomSheetDialog(a)
        val muted = 0xFFA8A4B8.toInt()
        val fontBold = ResourcesCompat.getFont(a, R.font.onest_semibold)
        val fontReg = ResourcesCompat.getFont(a, R.font.onest_regular)

        val root = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(20), 0, a.dp(20), a.dp(24))
        }
        root.addView(glassDragHandle(a))
        root.addView(TextView(a).apply {
            text = "Выберите исполнителя"
            textSize = 20f
            setTextColor(Color.WHITE)
            typeface = fontBold
        })
        root.addView(TextView(a).apply {
            text = "Совместный трек · ${artists.size} исполнителя"
            textSize = 13f
            setTextColor(muted)
            typeface = fontReg
            setPadding(0, a.dp(3), 0, a.dp(14))
        })

        artists.forEachIndexed { idx, name ->
            val card = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(a.dp(14), a.dp(12), a.dp(14), a.dp(12))
                background = GradientDrawable().apply {
                    cornerRadius = a.dp(18).toFloat()
                    setColor(0x16FFFFFF)
                    setStroke(a.dp(1), 0x20FFFFFF)
                }
            }

            val initial = name.firstOrNull()?.uppercaseChar()?.toString() ?: "♪"
            val avatar = TextView(a).apply {
                text = initial
                textSize = 15f
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                typeface = fontBold
                background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(Aura.VIOLET, Aura.PINK),
                ).apply { cornerRadius = a.dp(19).toFloat() }
            }
            card.addView(avatar, LinearLayout.LayoutParams(a.dp(38), a.dp(38)))

            card.addView(TextView(a).apply {
                text = name
                textSize = 15.5f
                setTextColor(Color.WHITE)
                typeface = fontBold
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(a.dp(12), 0, a.dp(8), 0)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

            card.addView(TextView(a).apply {
                text = "›"
                textSize = 20f
                setTextColor(muted)
            })

            card.setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                dlg.dismiss()
                Rows.openArtist(a, name)
            }

            root.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                if (idx > 0) topMargin = a.dp(10)
            })
        }

        dlg.setContentView(root)
        dlg.makeGlassSheet(root) {
            val sheet = dlg.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            if (sheet != null) BottomSheetBehavior.from(sheet).state = BottomSheetBehavior.STATE_EXPANDED
        }
        dlg.show()
    }
}
