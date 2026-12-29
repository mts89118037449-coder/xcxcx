package com.zagruzchik.app

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import com.google.android.material.bottomsheet.BottomSheetDialog

/**
 * SoundAura 14.0 — Smart Duplicate Finder & Merger:
 * находит дубликаты треков из Spotify / VK / Яндекс / Deezer в медиатеке,
 * выбирает лучшую версию (обложка, длительность, explicit, ссылка) и удаляет лишние копии.
 */
object DuplicateCleaner {
    private val BRACKET_TAG_RE = Regex(
        """\s*[(\[]\s*(?:(?:feat|ft|featuring)\.?\b[^)\]]*|official\b[^)\]]*|remaster(?:ed)?\b[^)\]]*)[)\]]""",
        RegexOption.IGNORE_CASE,
    )
    private val TRAILING_FEAT_RE = Regex(
        """\s+(?:feat|ft|featuring)\.?\s+.*$""",
        RegexOption.IGNORE_CASE,
    )
    private val MULTI_SPACE_RE = Regex("""\s+""")

    private fun cleanPart(raw: String): String {
        val stripped = raw
            .replace(BRACKET_TAG_RE, " ")
            .replace(TRAILING_FEAT_RE, " ")
        return Match.norm(stripped)
            .replace(MULTI_SPACE_RE, " ")
            .trim()
    }

    internal fun canonicalKey(t: Track): String {
        val title = cleanPart(t.title)
        val artist = cleanPart(t.artist)
        if (title.isEmpty() && artist.isEmpty()) return ""
        return "$title|$artist"
    }

    private fun qualityScore(t: Track): Int {
        var score = 0
        if (!t.cover.isNullOrBlank()) score += 8
        if (t.durationSec > 0) score += 4
        if (t.explicit) score += 2
        if (!t.url.isNullOrBlank()) score += 1
        return score
    }

    internal fun findDuplicateGroups(tracks: List<Track>): List<List<Track>> {
        val grouped = LinkedHashMap<String, MutableList<Track>>()
        for (t in tracks) {
            val k = canonicalKey(t)
            if (k.isBlank()) continue
            grouped.getOrPut(k) { mutableListOf() }.add(t)
        }
        return grouped.values
            .filter { it.size >= 2 }
            .map { group -> group.sortedByDescending(::qualityScore) }
    }

    fun showSheet(a: Activity, snack: (String) -> Unit, onCleaned: () -> Unit = {}) {
        val dlg = BottomSheetDialog(a)
        val onSurface = 0xFFF4F4F5.toInt()
        val muted = 0xFFA8A4B8.toInt()
        val groups = findDuplicateGroups(Library.favorites)
        val extraCount = groups.sumOf { it.size - 1 }

        val root = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(20), 0, a.dp(20), a.dp(24))
        }
        root.addView(glassDragHandle(a))
        root.addView(TextView(a).apply {
            text = "Поиск дубликатов"
            textSize = 21f
            setTextColor(onSurface)
            typeface = ResourcesCompat.getFont(a, R.font.onest_bold)
            setPadding(0, a.dp(6), 0, a.dp(4))
        })

        if (groups.isEmpty()) {
            root.addView(TextView(a).apply {
                text = "Дубликаты не найдены — в вашей медиатеке всё чисто."
                textSize = 14f
                setTextColor(muted)
                setPadding(0, a.dp(4), 0, a.dp(18))
            })
            root.addView(TextView(a).apply {
                text = "Готово"
                textSize = 15f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                typeface = ResourcesCompat.getFont(a, R.font.onest_semibold)
                setPadding(a.dp(16), a.dp(14), a.dp(16), a.dp(14))
                background = GradientDrawable().apply {
                    cornerRadius = a.dp(16).toFloat()
                    setColor(0x20FFFFFF)
                    setStroke(a.dp(1), 0x2AFFFFFF)
                }
                setOnClickListener { dlg.dismiss() }
            })
        } else {
            root.addView(TextView(a).apply {
                text = "Найдено групп: ${groups.size} · лишних копий: $extraCount"
                textSize = 13.5f
                setTextColor(muted)
                setPadding(0, 0, 0, a.dp(14))
            })

            val previewList = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
            }
            groups.take(6).forEach { group ->
                val best = group.first()
                val row = LinearLayout(a).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(a.dp(14), a.dp(10), a.dp(14), a.dp(10))
                    background = GradientDrawable().apply {
                        cornerRadius = a.dp(Ui.RADIUS_M).toFloat()
                        setColor(0x14FFFFFF)
                        setStroke(a.dp(1), 0x20FFFFFF)
                    }
                }
                val textCol = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
                textCol.addView(TextView(a).apply {
                    text = best.title.ifBlank { "Без названия" }
                    textSize = 14.5f
                    setTextColor(onSurface)
                    typeface = ResourcesCompat.getFont(a, R.font.onest_semibold)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                textCol.addView(TextView(a).apply {
                    text = best.artist.ifBlank { "Неизвестный исполнитель" }
                    textSize = 12.5f
                    setTextColor(muted)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                row.addView(textCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    rightMargin = a.dp(10)
                })
                row.addView(TextView(a).apply {
                    text = "×${group.size}"
                    textSize = 12.5f
                    setTextColor(Color.WHITE)
                    typeface = ResourcesCompat.getFont(a, R.font.onest_bold)
                    setPadding(a.dp(9), a.dp(4), a.dp(9), a.dp(4))
                    background = GradientDrawable().apply {
                        cornerRadius = a.dp(10).toFloat()
                        setColor(0x38EC4899)
                    }
                })
                previewList.addView(
                    row,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = a.dp(8)
                    },
                )
            }
            if (groups.size > 6) {
                previewList.addView(TextView(a).apply {
                    text = "И ещё ${groups.size - 6} групп…"
                    textSize = 12.5f
                    setTextColor(muted)
                    setPadding(a.dp(4), a.dp(2), 0, a.dp(8))
                })
            }
            root.addView(
                previewList,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = a.dp(10)
                },
            )

            root.addView(TextView(a).apply {
                text = "Удалить дубликаты (оставить лучшие)"
                textSize = 15f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                typeface = ResourcesCompat.getFont(a, R.font.onest_semibold)
                setPadding(a.dp(16), a.dp(14), a.dp(16), a.dp(14))
                background = GradientDrawable().apply {
                    val acc = AuraDesign.accent(a)
                    cornerRadius = a.dp(16).toFloat()
                    setColor(androidx.core.graphics.ColorUtils.setAlphaComponent(acc, 0x33))
                    setStroke(a.dp(1), androidx.core.graphics.ColorUtils.setAlphaComponent(acc, 0x66))
                }
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    var removed = 0
                    for (group in groups) {
                        val best = group[0]
                        for (i in 1 until group.size) {
                            val dup = group[i]
                            if (Library.isSaved(dup)) {
                                Library.toggle(dup)
                                removed++
                            }
                        }
                        // Если Library.looseKey у дубликата совпал с лучшей версией — возвращаем лучшую.
                        if (!Library.isSaved(best)) {
                            Library.toggle(best)
                        }
                    }
                    dlg.dismiss()
                    onCleaned()
                    snack("Удалено дубликатов: $removed")
                }
            })
        }

        dlg.setContentView(root)
        dlg.makeGlassSheet(root)
        dlg.show()
    }
}
