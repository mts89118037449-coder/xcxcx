package com.zagruzchik.app

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Цветные теги настроения для треков в медиатеке (SoundAura 15.0).
 * Лениво сохраняет привязки `trackKey -> Set<tagId>` в `filesDir/track_tags.json`.
 */
object TrackTags {

    enum class MoodTag(val id: String, val label: String, val color: Int) {
        CAR("car", "Машина", 0xFF38BDF8.toInt()),
        GYM("gym", "Спорт", 0xFFF97316.toInt()),
        NIGHT("night", "Ночь", 0xFF8B5CF6.toInt()),
        WORK("work", "Работа", 0xFF10B981.toInt()),
        CHILL("chill", "Чилл", 0xFFEC4899.toInt());

        companion object {
            fun byId(id: String): MoodTag? = entries.firstOrNull { it.id == id }
        }
    }

    private const val FILE_NAME = "track_tags.json"
    private val lock = Any()
    private var loaded = false
    private val store = LinkedHashMap<String, MutableSet<String>>()

    private fun storageFile(ctx: Context): File = File(ctx.applicationContext.filesDir, FILE_NAME)

    private fun ensureLoaded(ctx: Context) {
        if (loaded) return
        val file = storageFile(ctx)
        if (file.exists()) {
            runCatching {
                val parsed = parseJson(file.readText(Charsets.UTF_8))
                store.clear()
                for ((k, v) in parsed) {
                    if (v.isNotEmpty()) store[k] = v.toMutableSet()
                }
            }
        }
        loaded = true
    }

    private fun saveLocked(ctx: Context) {
        runCatching {
            val file = storageFile(ctx)
            val payload = toJson(store)
            val tmp = File(file.parentFile, "$FILE_NAME.tmp")
            tmp.writeText(payload, Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(payload, Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    /**
     * Чистая JVM-тестируемая десериализация JSON `{"trackKey": ["car", "night"]}`.
     */
    internal fun parseJson(raw: String): Map<String, Set<String>> {
        val out = LinkedHashMap<String, Set<String>>()
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return out
        val root = runCatching { JSONObject(trimmed) }.getOrNull() ?: return out
        val keys = root.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (k.isBlank()) continue
            val arr = root.optJSONArray(k) ?: continue
            val ids = LinkedHashSet<String>()
            for (i in 0 until arr.length()) {
                val id = arr.optString(i, "").trim()
                if (id.isNotEmpty()) ids += id
            }
            if (ids.isNotEmpty()) out[k] = ids
        }
        return out
    }

    /**
     * Чистая JVM-тестируемая сериализация карты тегов в JSON.
     */
    internal fun toJson(map: Map<String, Set<String>>): String {
        val root = JSONObject()
        for ((k, ids) in map) {
            if (k.isBlank() || ids.isEmpty()) continue
            val arr = JSONArray()
            for (id in ids) {
                val clean = id.trim()
                if (clean.isNotEmpty()) arr.put(clean)
            }
            if (arr.length() > 0) root.put(k, arr)
        }
        return root.toString()
    }

    /** Возвращает набор тегов для трека. */
    fun tagsFor(ctx: Context, t: Track): Set<MoodTag> = synchronized(lock) {
        ensureLoaded(ctx)
        val ids = store[Library.key(t)] ?: return emptySet()
        ids.mapNotNull { MoodTag.byId(it) }.toCollection(LinkedHashSet())
    }

    /**
     * Переключает тег на треке.
     * Возвращает `true`, если тег теперь активен, и `false`, если снят.
     */
    fun toggleTag(ctx: Context, t: Track, tag: MoodTag): Boolean = synchronized(lock) {
        ensureLoaded(ctx)
        val key = Library.key(t)
        val set = store.getOrPut(key) { LinkedHashSet() }
        val added = if (tag.id in set) {
            set.remove(tag.id)
            false
        } else {
            set.add(tag.id)
            true
        }
        if (set.isEmpty()) store.remove(key)
        saveLocked(ctx)
        added
    }

    /** Фильтрует список треков по заданному цветному тегу. */
    fun filterByTag(ctx: Context, tag: MoodTag, items: List<Track>): List<Track> = synchronized(lock) {
        ensureLoaded(ctx)
        items.filter { t ->
            val ids = store[Library.key(t)]
            ids != null && tag.id in ids
        }
    }

    /**
     * Стеклянная панель выбора цветных тегов для трека.
     */
    fun showPickerSheet(a: Activity, track: Track, snack: (String) -> Unit) {
        val dlg = BottomSheetDialog(a)
        val muted = 0xFFA8A4B8.toInt()
        val fontSemi = ResourcesCompat.getFont(a, R.font.onest_semibold)
        val fontMed = ResourcesCompat.getFont(a, R.font.onest_medium)
        val fontReg = ResourcesCompat.getFont(a, R.font.onest_regular)

        val root = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(20), 0, a.dp(20), a.dp(24))
        }
        root.addView(glassDragHandle(a))

        root.addView(TextView(a).apply {
            text = "Цветные теги"
            textSize = 20f
            setTextColor(Color.WHITE)
            typeface = fontSemi
        })
        root.addView(TextView(a).apply {
            text = track.label
            textSize = 13f
            setTextColor(muted)
            typeface = fontReg
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, a.dp(3), 0, a.dp(16))
        })

        val activeTags = tagsFor(a, track).toMutableSet()

        for (tag in MoodTag.entries) {
            val row = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(a.dp(14), a.dp(12), a.dp(14), a.dp(12))
            }

            val dot = View(a).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(tag.color)
                }
            }
            val labelView = TextView(a).apply {
                text = tag.label
                textSize = 15f
                setTextColor(Color.WHITE)
                typeface = fontMed
            }
            val statusView = TextView(a).apply {
                textSize = 13f
                typeface = fontSemi
            }

            fun applyRowStyle(selected: Boolean) {
                row.background = GradientDrawable().apply {
                    cornerRadius = a.dp(16).toFloat()
                    if (selected) {
                        setColor(ColorUtils.setAlphaComponent(tag.color, 44))
                        setStroke(a.dp(1), ColorUtils.setAlphaComponent(tag.color, 180))
                    } else {
                        setColor(0x14FFFFFF)
                        setStroke(a.dp(1), 0x1FFFFFFF)
                    }
                }
                statusView.text = if (selected) "✓ Выбран" else "Добавить"
                statusView.setTextColor(if (selected) tag.color else muted)
            }

            applyRowStyle(tag in activeTags)

            row.addView(dot, LinearLayout.LayoutParams(a.dp(14), a.dp(14)).apply {
                marginEnd = a.dp(12)
            })
            row.addView(labelView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(statusView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))

            row.setOnClickListener { v ->
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                val nowActive = toggleTag(a, track, tag)
                if (nowActive) {
                    activeTags += tag
                    snack("Тег «${tag.label}» добавлен")
                } else {
                    activeTags -= tag
                    snack("Тег «${tag.label}» снят")
                }
                applyRowStyle(nowActive)
            }

            root.addView(
                row,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = a.dp(9)
                },
            )
        }

        val doneBtn = TextView(a).apply {
            text = "Готово"
            textSize = 15f
            typeface = fontSemi
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(a.dp(18), a.dp(13), a.dp(18), a.dp(13))
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Aura.VIOLET, Aura.PINK),
            ).apply {
                cornerRadius = a.dp(16).toFloat()
            }
            setOnClickListener { dlg.dismiss() }
        }
        root.addView(
            doneBtn,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = a.dp(8)
            },
        )

        dlg.makeGlassSheet(root) {
            dlg.behavior.state = BottomSheetBehavior.STATE_EXPANDED
            dlg.behavior.skipCollapsed = true
        }
        dlg.show()
    }
}
