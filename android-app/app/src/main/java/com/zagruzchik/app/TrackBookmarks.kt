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
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Закладки любимых моментов трека (SoundAura 14.0):
 * сохранение припевов, дропов и ключевых таймкодов с мгновенным переходом.
 */
object TrackBookmarks {

    private const val FILE_NAME = "track_bookmarks.json"

    data class Bookmark(
        val posMs: Long,
        val label: String,
    )

    private val lock = Any()
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "sa-bookmarks-io") }

    @Volatile
    private var cache: MutableMap<String, List<Bookmark>>? = null

    internal fun parseJson(raw: String): Map<String, List<Bookmark>> {
        if (raw.isBlank()) return emptyMap()
        return runCatching {
            val root = JSONObject(raw)
            val result = LinkedHashMap<String, List<Bookmark>>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val trackKey = keys.next()
                if (trackKey.isBlank()) continue
                val arr = root.optJSONArray(trackKey) ?: continue
                val byPos = LinkedHashMap<Long, Bookmark>()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val posMs = o.optLong("posMs", -1L)
                    if (posMs < 0L) continue
                    val label = o.optString("label", "").trim().ifEmpty { "Момент" }
                    byPos[posMs] = Bookmark(posMs = posMs, label = label)
                }
                if (byPos.isNotEmpty()) {
                    result[trackKey] = byPos.values.sortedBy { it.posMs }
                }
            }
            result
        }.getOrDefault(emptyMap())
    }

    internal fun toJson(map: Map<String, List<Bookmark>>): String {
        val root = JSONObject()
        for ((trackKey, list) in map) {
            if (trackKey.isBlank() || list.isEmpty()) continue
            val arr = JSONArray()
            list.sortedBy { it.posMs }.forEach { bm ->
                val o = JSONObject().apply {
                    put("posMs", bm.posMs.coerceAtLeast(0L))
                    put("label", bm.label.trim().ifEmpty { "Момент" })
                }
                arr.put(o)
            }
            if (arr.length() > 0) {
                root.put(trackKey, arr)
            }
        }
        return root.toString()
    }

    internal fun formatPos(ms: Long): String {
        val totalSec = ms.coerceAtLeast(0L) / 1000L
        val m = totalSec / 60L
        val s = totalSec % 60L
        return String.format(Locale.US, "%d:%02d", m, s)
    }

    private fun storeFile(ctx: Context): File {
        val appCtx = ctx.applicationContext ?: ctx
        return File(appCtx.filesDir, FILE_NAME)
    }

    private fun ensureLoadedLocked(ctx: Context): MutableMap<String, List<Bookmark>> {
        cache?.let { return it }
        val loaded = runCatching {
            val f = storeFile(ctx)
            if (f.exists()) parseJson(f.readText()) else emptyMap()
        }.getOrDefault(emptyMap())
        return LinkedHashMap(loaded).also { cache = it }
    }

    private fun persistAsync(ctx: Context, snapshot: Map<String, List<Bookmark>>) {
        val appCtx = ctx.applicationContext ?: ctx
        io.execute {
            runCatching {
                val target = storeFile(appCtx)
                val tmp = File(target.parentFile, "$FILE_NAME.tmp")
                tmp.writeText(toJson(snapshot))
                if (!tmp.renameTo(target)) {
                    target.writeText(toJson(snapshot))
                    tmp.delete()
                }
            }
        }
    }

    fun forTrack(ctx: Context, t: Track): List<Bookmark> {
        val key = Library.key(t)
        return synchronized(lock) {
            ensureLoadedLocked(ctx)[key]?.toList().orEmpty()
        }
    }

    fun add(ctx: Context, t: Track, posMs: Long, label: String) {
        val key = Library.key(t)
        val safePos = posMs.coerceAtLeast(0L)
        val safeLabel = label.trim().ifEmpty { "Момент" }
        val snapshot: Map<String, List<Bookmark>> = synchronized(lock) {
            val map = ensureLoadedLocked(ctx)
            val current = map[key].orEmpty().filterNot { it.posMs == safePos }
            val updated = (current + Bookmark(posMs = safePos, label = safeLabel)).sortedBy { it.posMs }
            map[key] = updated
            LinkedHashMap(map)
        }
        persistAsync(ctx, snapshot)
    }

    fun remove(ctx: Context, t: Track, posMs: Long) {
        val key = Library.key(t)
        val snapshot: Map<String, List<Bookmark>> = synchronized(lock) {
            val map = ensureLoadedLocked(ctx)
            val current = map[key].orEmpty()
            val updated = current.filterNot { it.posMs == posMs }
            if (updated.isEmpty()) map.remove(key) else map[key] = updated
            LinkedHashMap(map)
        }
        persistAsync(ctx, snapshot)
    }

    fun showSheet(
        a: Activity,
        track: Track,
        currentPosMs: Long,
        onSeek: (Long) -> Unit,
        snack: (String) -> Unit,
    ) {
        if (a.isFinishing || a.isDestroyed) return

        val dlg = BottomSheetDialog(a)
        val onSurface = 0xFFF4F4F5.toInt()
        val muted = 0xFFA8A4B8.toInt()
        val accent = runCatching { AuraColors.c1(a) }.getOrDefault(Aura.VIOLET)
        val accentPink = runCatching { AuraColors.c2(a) }.getOrDefault(Aura.PINK)
        val fontBold = ResourcesCompat.getFont(a, R.font.onest_bold)
        val fontSemi = ResourcesCompat.getFont(a, R.font.onest_semibold)
        val fontMed = ResourcesCompat.getFont(a, R.font.onest_medium)
        val fontReg = ResourcesCompat.getFont(a, R.font.onest_regular)

        val safePosMs = currentPosMs.coerceAtLeast(0L)
        val formattedNow = formatPos(safePosMs)

        val root = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(16), 0, a.dp(16), a.dp(20))
        }
        root.addView(glassDragHandle(a))

        // Шапка
        val header = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(a.dp(4), 0, a.dp(4), a.dp(10))
        }
        val titleCol = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(a).apply {
            text = "Закладки моментов"
            textSize = 18f
            setTextColor(onSurface)
            if (fontBold != null) typeface = fontBold
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        titleCol.addView(TextView(a).apply {
            text = track.title.ifBlank { "Текущий трек" }
            textSize = 13f
            setTextColor(muted)
            if (fontReg != null) typeface = fontReg
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = a.dp(2)
        })
        header.addView(titleCol)

        header.addView(TextView(a).apply {
            text = formattedNow
            textSize = 12.5f
            setTextColor(Color.WHITE)
            if (fontSemi != null) typeface = fontSemi
            setPadding(a.dp(10), a.dp(5), a.dp(10), a.dp(5))
            background = GradientDrawable().apply {
                cornerRadius = a.dp(Ui.RADIUS_M).toFloat()
                setColor(ColorUtils.setAlphaComponent(accent, 0x45))
                setStroke(a.dp(1), ColorUtils.setAlphaComponent(accent, 0xCC))
            }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            leftMargin = a.dp(10)
        })
        root.addView(header)
        root.addView(glassDivider(a))

        // Быстрое добавление: 3 пресет-чипа в один тап
        root.addView(TextView(a).apply {
            text = "Сохранить $formattedNow как:"
            textSize = 12f
            setTextColor(muted)
            if (fontMed != null) typeface = fontMed
            setPadding(a.dp(4), a.dp(10), a.dp(4), a.dp(8))
        })

        val quickRow = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }

        val listContainer = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, a.dp(4), 0, a.dp(4))
        }

        fun rebuildList() {
            listContainer.removeAllViews()
            val items = forTrack(a, track)
            if (items.isEmpty()) {
                listContainer.addView(TextView(a).apply {
                    text = "Пока нет закладок — нажми на кнопку выше, чтобы отметить любимый момент"
                    textSize = 13f
                    setTextColor(muted)
                    if (fontReg != null) typeface = fontReg
                    gravity = Gravity.CENTER
                    setPadding(a.dp(12), a.dp(18), a.dp(12), a.dp(14))
                })
                return
            }

            items.forEachIndexed { idx, bm ->
                val row = LinearLayout(a).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(a.dp(12), a.dp(10), a.dp(8), a.dp(10))
                    isClickable = true
                    isFocusable = true
                    background = GradientDrawable().apply {
                        cornerRadius = a.dp(Ui.RADIUS_M).toFloat()
                        setColor(0x16FFFFFF)
                        setStroke(a.dp(1), 0x1EFFFFFF)
                    }
                    setOnClickListener {
                        dlg.dismiss()
                        onSeek(bm.posMs)
                    }
                }

                row.addView(TextView(a).apply {
                    text = formatPos(bm.posMs)
                    textSize = 12.5f
                    setTextColor(Color.WHITE)
                    if (fontSemi != null) typeface = fontSemi
                    gravity = Gravity.CENTER
                    setPadding(a.dp(9), a.dp(4), a.dp(9), a.dp(4))
                    background = GradientDrawable().apply {
                        cornerRadius = a.dp(10).toFloat()
                        setColor(ColorUtils.setAlphaComponent(accent, 0x48))
                        setStroke(a.dp(1), ColorUtils.setAlphaComponent(accentPink, 0x80))
                    }
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))

                row.addView(TextView(a).apply {
                    text = bm.label
                    textSize = 14f
                    setTextColor(onSurface)
                    if (fontMed != null) typeface = fontMed
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(a.dp(12), 0, a.dp(8), 0)
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

                row.addView(TextView(a).apply {
                    text = "✕"
                    textSize = 14f
                    setTextColor(muted)
                    if (fontSemi != null) typeface = fontSemi
                    gravity = Gravity.CENTER
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { v ->
                        v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        remove(a, track, bm.posMs)
                        rebuildList()
                        snack("Закладка удалена")
                    }
                }, LinearLayout.LayoutParams(a.dp(34), a.dp(34)))

                val rowLp = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    if (idx > 0) topMargin = a.dp(8)
                }
                listContainer.addView(row, rowLp)
            }
        }

        val presets = listOf(
            "+ Припев" to "Припев",
            "+ Дроп" to "Дроп",
            "+ Момент" to "Момент",
        )
        presets.forEachIndexed { idx, (chipTitle, presetLabel) ->
            val chip = TextView(a).apply {
                text = chipTitle
                textSize = 13f
                setTextColor(Color.WHITE)
                if (fontSemi != null) typeface = fontSemi
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(a.dp(10), a.dp(9), a.dp(10), a.dp(9))
                isClickable = true
                isFocusable = true
                background = GradientDrawable().apply {
                    cornerRadius = a.dp(Ui.RADIUS_L).toFloat()
                    setColor(ColorUtils.setAlphaComponent(accent, 0x3A))
                    setStroke(a.dp(1), ColorUtils.setAlphaComponent(accent, 0xCC))
                }
                setOnClickListener { v ->
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    add(a, track, safePosMs, presetLabel)
                    rebuildList()
                    snack("Закладка «$presetLabel» на $formattedNow")
                }
            }
            val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (idx > 0) leftMargin = a.dp(8)
            }
            quickRow.addView(chip, lp)
        }
        root.addView(quickRow)

        val scroll = ScrollView(a).apply {
            overScrollMode = View.OVER_SCROLL_NEVER
            isVerticalScrollBarEnabled = false
            addView(listContainer)
        }
        root.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply {
            topMargin = a.dp(12)
        })

        rebuildList()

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
