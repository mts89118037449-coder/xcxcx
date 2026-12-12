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


/**
 * Пульт живой настройки «Ауры дня»: характер, новизна, язык и эпоха (Машина времени).
 * Изменения мгновенно перестраивают текущую бесконечную ауру со следующего трека.
 */
object AuraTuner {
    enum class Mood(val label: String) {
        ANY("Любое"),
        CALM("Спокойно"),
        ENERGY("Бодро"),
        DARK("Грустно"),
        BRIGHT("Драйв"),
    }

    enum class Novelty(val label: String) {
        BALANCED("Баланс"),
        FAMILIAR("Любимое"),
        DISCOVERY("Открытия"),
    }

    enum class Lang(val label: String) {
        ANY("Любой"),
        RU("Русское"),
        FOREIGN("Иностранное"),
        INSTRUMENTAL("Без слов"),
    }

    enum class Era(val id: String, val label: String) {
        ANY("any", "Любая"),
        E90("90s", "90-е"),
        E00("00s", "2000-е"),
        E10("10s", "2010-е"),
        E20("20s", "2020-е"),
    }

    data class Config(
        val mood: Mood = Mood.ANY,
        val novelty: Novelty = Novelty.BALANCED,
        val lang: Lang = Lang.ANY,
        val era: Era = Era.ANY,
    ) {
        fun isDefault(): Boolean =
            mood == Mood.ANY && novelty == Novelty.BALANCED && lang == Lang.ANY && era == Era.ANY

        fun summary(): String {
            val parts = mutableListOf<String>()
            if (mood != Mood.ANY) parts += mood.label
            if (novelty != Novelty.BALANCED) parts += novelty.label
            if (lang != Lang.ANY) parts += lang.label
            if (era != Era.ANY) parts += era.label
            return if (parts.isEmpty()) "Настроить ауру" else parts.joinToString(" · ")
        }
    }

    @Volatile var current: Config = Config()
        private set

    fun show(a: Activity, snack: (String) -> Unit, onApplied: (() -> Unit)? = null) {
        var mood = current.mood
        var novelty = current.novelty
        var lang = current.lang
        var era = current.era

        val dlg = BottomSheetDialog(a)
        val muted = 0xFFA8A4B8.toInt()
        val root = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(20), 0, a.dp(20), a.dp(24))
        }
        root.addView(glassDragHandle(a))
        root.addView(TextView(a).apply {
            text = "Настройка ауры"
            textSize = 21f
            setTextColor(Color.WHITE)
            typeface = ResourcesCompat.getFont(a, R.font.onest_semibold)
        })
        root.addView(TextView(a).apply {
            text = "Аура дня подстроится со следующего трека"
            textSize = 13f
            setTextColor(muted)
            setPadding(0, a.dp(3), 0, a.dp(14))
        })

        val icons = listOf(R.drawable.ic_favorite, R.drawable.ic_queue_music, R.drawable.ic_music_note_white, R.drawable.ic_schedule)
        val colors = listOf(Aura.PINK, 0xFF71E0EF.toInt(), 0xFFB69AFF.toInt(), 0xFFFFC26B.toInt())
        var index = 0
        fun <T> addSection(title: String, items: Array<T>, labelOf: (T) -> String, get: () -> T, set: (T) -> Unit) {
            val i = index++
            val tint = colors[i]
            if (i % 2 == 0) root.addView(TextView(a).apply {
                text = if (i == 0) "ЗВУЧАНИЕ" else "ОТБОР ТРЕКОВ"
                setTextColor(muted)
                textSize = 11f
                letterSpacing = 0.09f
                setPadding(0, a.dp(10), 0, a.dp(6))
            })
            fun row(label: String, value: String, active: Boolean) = TextView(a).apply {
                text = label
                textSize = 16f
                typeface = ResourcesCompat.getFont(a, R.font.onest_semibold)
                gravity = Gravity.CENTER_VERTICAL
                setTextColor(if (active) tint else Color.WHITE)
                setPadding(a.dp(16), a.dp(15), a.dp(16), a.dp(15))
                background = GradientDrawable().apply {
                    cornerRadius = a.dp(16).toFloat()
                    setColor(if (active) (tint and 0xffffff) or 0x27000000 else 0x12ffffff)
                    if (active) setStroke(a.dp(1), tint)
                }
                if (value.isNotEmpty()) {
                    val icon = androidx.core.content.ContextCompat.getDrawable(a, icons[i])?.mutate()
                    icon?.setTint(tint)
                    icon?.setBounds(0, 0, a.dp(22), a.dp(22))
                    setCompoundDrawablesRelative(icon, null, null, null)
                    compoundDrawablePadding = a.dp(14)
                }
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = a.dp(6) }
            }
            val summary = row(title, title, false)
            fun refresh() {
                val line = android.text.SpannableString("$title    " + labelOf(get()) + "  ›")
                line.setSpan(android.text.style.ForegroundColorSpan(tint), title.length, line.length, 0)
                summary.text = line
            }
            refresh()
            summary.setOnClickListener {
                val picker = BottomSheetDialog(a)
                val list = LinearLayout(a).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(a.dp(20), 0, a.dp(20), a.dp(24))
                    addView(glassDragHandle(a))
                    addView(TextView(a).apply {
                        text = title
                        textSize = 21f
                        setTextColor(Color.WHITE)
                        setPadding(0, 0, 0, a.dp(16))
                    })
                }
                items.forEach { item ->
                    val active = item == get()
                    list.addView(row(labelOf(item) + if (active) "   ✓" else "", "", active).apply {
                        isSelected = active
                        setOnClickListener { set(item); refresh(); picker.dismiss() }
                    })
                }
                val pane = androidx.core.widget.NestedScrollView(a).apply { addView(list) }
                picker.setContentView(pane)
                picker.makeGlassSheet(pane) {
                    picker.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)?.let {
                        BottomSheetBehavior.from(it).state = BottomSheetBehavior.STATE_EXPANDED
                    }
                }
                picker.show()
            }
            root.addView(summary)
        }

        addSection("Характер", Mood.values(), { it.label }, { mood }, { mood = it })
        addSection("Новизна", Novelty.values(), { it.label }, { novelty }, { novelty = it })
        addSection("Язык", Lang.values(), { it.label }, { lang }, { lang = it })
        addSection("Эпоха", Era.values(), { it.label }, { era }, { era = it })

        val applyBtn = TextView(a).apply {
            text = "Применить к ауре"
            textSize = 15.5f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            typeface = ResourcesCompat.getFont(a, R.font.onest_semibold)
            setPadding(a.dp(16), a.dp(14), a.dp(16), a.dp(14))
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Aura.VIOLET, Aura.PINK),
            ).apply { cornerRadius = a.dp(18).toFloat() }
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                current = Config(mood, novelty, lang, era)
                Playback.applyAuraTuning(a.applicationContext, current)
                dlg.dismiss()
                a.window.decorView.announceForAccessibility(current.summary())
                onApplied?.invoke()
            }
        }
        root.addView(applyBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = a.dp(20)
        })

        val scroll = androidx.core.widget.NestedScrollView(a).apply { addView(root) }
        dlg.setContentView(scroll)
        dlg.makeGlassSheet(scroll) {
            val sheet = dlg.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            if (sheet != null) BottomSheetBehavior.from(sheet).state = BottomSheetBehavior.STATE_EXPANDED
        }
        dlg.show()
    }

    /** Чистая функция скоринга трека по выбранной эпохе (для AuraSession и юнит-тестов). */
    internal fun eraScoreDelta(era: Era, text: String, tags: Set<String>): Double {
        if (era == Era.ANY) return 0.0
        val low = text.lowercase()
        val lowTags = tags.mapTo(HashSet()) { it.lowercase() }
        val detected = detectEra(low, lowTags) ?: return 0.0
        return if (detected == era) 2.4 else -1.4
    }

    /** Поисковая подсказка эпохи для догрузки ауры в режиме «Машина времени». */
    internal fun eraQueryHint(era: Era): String = when (era) {
        Era.ANY -> ""
        Era.E90 -> "хиты 90-х"
        Era.E00 -> "хиты 2000-х"
        Era.E10 -> "хиты 2010-х"
        Era.E20 -> "хиты 2020-х"
    }

    private val YEAR_REGEX = Regex("\\b(199\\d|20[0-2]\\d)\\b")

    internal fun detectEra(lowText: String, lowTags: Set<String>): Era? {
        YEAR_REGEX.find(lowText)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { yr ->
            return when (yr) {
                in 1990..1999 -> Era.E90
                in 2000..2009 -> Era.E00
                in 2010..2019 -> Era.E10
                in 2020..2029 -> Era.E20
                else -> null
            }
        }
        return when {
            lowTags.any { it in setOf("90s", "90-е", "90е", "ретро", "retro", "евродэнс", "eurodance", "гранж", "grunge") } ||
                "90-е" in lowText || "90s" in lowText -> Era.E90
            lowTags.any { it in setOf("00s", "2000s", "2000-е", "нулевые", "rnb 2000", "эмо", "ню-метал", "nu-metal") } ||
                "2000-е" in lowText || "2000s" in lowText -> Era.E00
            lowTags.any { it in setOf("10s", "2010s", "2010-е", "edm", "дабстеп", "dubstep", "трэп", "trap") } ||
                "2010-е" in lowText || "2010s" in lowText -> Era.E10
            lowTags.any { it in setOf("20s", "2020s", "2020-е", "phonk", "drill", "hyperpop", "новинка", "fresh", "speed up", "slowed") } ||
                "2020-е" in lowText || "2020s" in lowText -> Era.E20
            else -> null
        }
    }
}
