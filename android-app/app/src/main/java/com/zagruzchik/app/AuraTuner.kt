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
 * Пульт живой настройки «Ауры дня»: характер, новизна и язык потока.
 * Изменения мгновенно перестраивают текущую бесконечную волну со следующего трека.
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

    data class Config(
        val mood: Mood = Mood.ANY,
        val novelty: Novelty = Novelty.BALANCED,
        val lang: Lang = Lang.ANY,
    ) {
        fun isDefault(): Boolean = mood == Mood.ANY && novelty == Novelty.BALANCED && lang == Lang.ANY
        fun summary(): String {
            val parts = mutableListOf<String>()
            if (mood != Mood.ANY) parts += mood.label
            if (novelty != Novelty.BALANCED) parts += novelty.label
            if (lang != Lang.ANY) parts += lang.label
            return if (parts.isEmpty()) "Настроить волну" else parts.joinToString(" · ")
        }
    }

    @Volatile var current: Config = Config()
        private set

    fun show(a: Activity, snack: (String) -> Unit, onApplied: (() -> Unit)? = null) {
        var mood = current.mood
        var novelty = current.novelty
        var lang = current.lang

        val dlg = BottomSheetDialog(a)
        val muted = 0xFFA8A4B8.toInt()
        val root = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(20), 0, a.dp(20), a.dp(24))
        }
        root.addView(glassDragHandle(a))
        root.addView(TextView(a).apply {
            text = "Настройка волны"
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

        fun styleChip(tv: TextView, active: Boolean) {
            tv.background = GradientDrawable().apply {
                cornerRadius = a.dp(14).toFloat()
                if (active) {
                    setColor(0x428B5CF6)
                    setStroke(a.dp(1), 0xCC9D7AFF.toInt())
                } else {
                    setColor(0x14FFFFFF)
                    setStroke(a.dp(1), 0x1EFFFFFF)
                }
            }
            tv.setTextColor(if (active) Color.WHITE else muted)
        }

        fun <T> addSection(title: String, items: Array<T>, labelOf: (T) -> String, get: () -> T, set: (T) -> Unit) {
            root.addView(TextView(a).apply {
                text = title
                textSize = 13f
                setTextColor(muted)
                setPadding(a.dp(2), a.dp(10), 0, a.dp(8))
            })
            val scroll = android.widget.HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false }
            val row = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
            val views = mutableListOf<Pair<T, TextView>>()
            items.forEachIndexed { idx, item ->
                val chip = TextView(a).apply {
                    text = labelOf(item)
                    textSize = 13.5f
                    typeface = ResourcesCompat.getFont(a, R.font.onest_medium)
                    setPadding(a.dp(14), a.dp(9), a.dp(14), a.dp(9))
                }
                row.addView(chip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    if (idx > 0) marginStart = a.dp(8)
                })
                views += item to chip
                chip.setOnClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    set(item)
                    views.forEach { (k, v) -> styleChip(v, k == get()) }
                }
            }
            views.forEach { (k, v) -> styleChip(v, k == get()) }
            scroll.addView(row)
            root.addView(scroll)
        }

        addSection("Характер", Mood.values(), { it.label }, { mood }, { mood = it })
        addSection("Новизна", Novelty.values(), { it.label }, { novelty }, { novelty = it })
        addSection("Язык", Lang.values(), { it.label }, { lang }, { lang = it })

        val applyBtn = TextView(a).apply {
            text = "Применить к волне"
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
                current = Config(mood, novelty, lang)
                Playback.applyAuraTuning(a.applicationContext, current)
                dlg.dismiss()
                snack("Волна: ${current.summary()}")
                onApplied?.invoke()
            }
        }
        root.addView(applyBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = a.dp(20)
        })

        dlg.setContentView(root)
        dlg.makeGlassSheet(root) {
            val sheet = dlg.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            if (sheet != null) BottomSheetBehavior.from(sheet).state = BottomSheetBehavior.STATE_EXPANDED
        }
        dlg.show()
    }
}
