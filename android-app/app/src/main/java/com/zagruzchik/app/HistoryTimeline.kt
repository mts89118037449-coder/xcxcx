package com.zagruzchik.app

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Календарь прослушиваний SoundAura 11.0 («История по дням»):
 * - Группирует музыкальную историю по дням: «Сегодня», «Вчера», «d MMMM»
 * - Считает число треков и минуты прослушивания за каждый день
 * - Показывает превью первых 3 треков и кнопку «▶ Повторить день»
 */
object HistoryTimeline {

    data class DayBucket(
        val label: String,
        val dayKey: String,
        val tracks: List<Track>,
        val totalMin: Int,
    )

    private const val FALLBACK_TRACK_SEC = 200

    /**
     * Чистая функция группировки истории по календарным дням (покрывается JVM-тестами).
     */
    internal fun groupByDay(items: List<Pair<Track, Long>>, nowMs: Long): List<DayBucket> {
        if (items.isEmpty()) return emptyList()

        val keyFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val ruFmt = SimpleDateFormat("d MMMM", Locale("ru"))

        val todayKey = keyFmt.format(Date(nowMs))
        val yesterdayCal = Calendar.getInstance().apply {
            timeInMillis = nowMs
            add(Calendar.DAY_OF_YEAR, -1)
        }
        val yesterdayKey = keyFmt.format(yesterdayCal.time)

        val grouped = LinkedHashMap<String, MutableList<Pair<Track, Long>>>()
        val sorted = items
            .filter { it.second > 0L && it.first.title.isNotBlank() }
            .sortedByDescending { it.second }

        for (entry in sorted) {
            val dk = keyFmt.format(Date(entry.second))
            grouped.getOrPut(dk) { ArrayList() }.add(entry)
        }

        return grouped.entries.map { (dayKey, entries) ->
            val repTs = entries.first().second
            val label = when (dayKey) {
                todayKey -> "Сегодня"
                yesterdayKey -> "Вчера"
                else -> ruFmt.format(Date(repTs))
            }
            val totalSec = entries.sumOf { (t, _) ->
                if (t.durationSec > 0) t.durationSec else FALLBACK_TRACK_SEC
            }
            val totalMin = (totalSec / 60).coerceAtLeast(1)
            val distinctTracks = entries.map { it.first }.distinctBy { Library.key(it) }
            DayBucket(label = label, dayKey = dayKey, tracks = distinctTracks, totalMin = totalMin)
        }
    }

    fun showSheet(a: Activity, snack: (String) -> Unit) {
        val history = History.all
            .filter { it.kind == Kind.MUSIC }
            .map { it.track to it.time }
        val buckets = groupByDay(history, System.currentTimeMillis())

        val dlg = BottomSheetDialog(a)
        val onSurface = 0xFFF4F4F5.toInt()
        val muted = 0xFFA8A4B8.toInt()
        val fontBold = ResourcesCompat.getFont(a, R.font.onest_bold)
        val fontSemi = ResourcesCompat.getFont(a, R.font.onest_semibold)
        val fontMedium = ResourcesCompat.getFont(a, R.font.onest_medium)

        val root = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(20), 0, a.dp(20), a.dp(20))
        }
        root.addView(glassDragHandle(a))

        root.addView(TextView(a).apply {
            text = "История по дням"
            textSize = 22f
            setTextColor(Color.WHITE)
            typeface = fontBold
            setPadding(0, a.dp(2), 0, a.dp(2))
        })

        val totalTracks = buckets.sumOf { it.tracks.size }
        val totalMins = buckets.sumOf { it.totalMin }
        root.addView(TextView(a).apply {
            text = if (buckets.isEmpty()) "Пока нет прослушанных треков"
            else "${daysWord(buckets.size)} · ${tracksWord(totalTracks)} · $totalMins мин"
            textSize = 13f
            setTextColor(muted)
            typeface = fontMedium
            setPadding(0, 0, 0, a.dp(14))
        })

        if (buckets.isEmpty()) {
            root.addView(TextView(a).apply {
                text = "Включите любую песню — и здесь появится ваш музыкальный календарь."
                textSize = 14f
                setTextColor(muted)
                gravity = Gravity.CENTER
                setPadding(a.dp(16), a.dp(28), a.dp(16), a.dp(36))
            })
        } else {
            val list = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
            buckets.forEachIndexed { idx, bucket ->
                val card = LinearLayout(a).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(a.dp(14), a.dp(12), a.dp(14), a.dp(12))
                    background = GradientDrawable().apply {
                        cornerRadius = a.dp(16).toFloat()
                        setColor(0x16FFFFFF)
                        setStroke(a.dp(1), 0x24FFFFFF)
                    }
                }

                val head = LinearLayout(a).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }

                val leftCol = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
                leftCol.addView(TextView(a).apply {
                    text = bucket.label
                    textSize = 16.5f
                    setTextColor(onSurface)
                    typeface = fontBold
                })
                leftCol.addView(TextView(a).apply {
                    text = "${tracksWord(bucket.tracks.size)} · ${bucket.totalMin} мин"
                    textSize = 12f
                    setTextColor(muted)
                    typeface = fontMedium
                })
                head.addView(leftCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

                val replayBtn = TextView(a).apply {
                    text = "▶ Повторить день"
                    textSize = 12f
                    setTextColor(Color.WHITE)
                    typeface = fontSemi
                    setPadding(a.dp(12), a.dp(7), a.dp(12), a.dp(7))
                    background = GradientDrawable(
                        GradientDrawable.Orientation.LEFT_RIGHT,
                        intArrayOf(Aura.VIOLET, Aura.PINK),
                    ).apply { cornerRadius = a.dp(Ui.RADIUS_M).toFloat() }
                    setOnClickListener {
                        val items = bucket.tracks.map { Playback.QItem(it, Library.localFor(it), it.url) }
                        if (items.isEmpty()) {
                            snack("В этом дне нет доступных треков")
                        } else {
                            Playback.playQueue(a, items, 0)
                            snack("Повторяем: ${bucket.label}")
                            dlg.dismiss()
                        }
                    }
                }
                head.addView(replayBtn)
                card.addView(head)

                val preview = bucket.tracks.take(3)
                if (preview.isNotEmpty()) {
                    card.addView(View(a).apply {
                        setBackgroundColor(0x18FFFFFF)
                    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, a.dp(1)).apply {
                        topMargin = a.dp(10)
                        bottomMargin = a.dp(8)
                    })

                    preview.forEachIndexed { tIdx, t ->
                        card.addView(TextView(a).apply {
                            text = "${tIdx + 1}. ${t.label}"
                            textSize = 13f
                            setTextColor(0xDDF4F4F5.toInt())
                            typeface = fontMedium
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                            setPadding(0, a.dp(3), 0, a.dp(3))
                            setOnClickListener {
                                val items = bucket.tracks.map { Playback.QItem(it, Library.localFor(it), it.url) }
                                Playback.playQueue(a, items, tIdx)
                                dlg.dismiss()
                            }
                        })
                    }
                    if (bucket.tracks.size > 3) {
                        card.addView(TextView(a).apply {
                            text = "+ ещё ${tracksWord(bucket.tracks.size - 3)}"
                            textSize = 11.5f
                            setTextColor(muted)
                            setPadding(0, a.dp(4), 0, 0)
                        })
                    }
                }

                list.addView(
                    card,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        if (idx > 0) topMargin = a.dp(10)
                    },
                )
            }

            val maxHeight = (a.resources.displayMetrics.heightPixels * 0.68f).toInt()
            val scroll = ScrollView(a).apply {
                isVerticalScrollBarEnabled = false
                addView(list)
            }
            root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxHeight))
        }

        dlg.setContentView(root)
        dlg.makeGlassSheet(root) {
            dlg.behavior.state = BottomSheetBehavior.STATE_EXPANDED
            dlg.behavior.skipCollapsed = true
        }
        dlg.show()
    }

    private fun tracksWord(n: Int): String {
        val m10 = n % 10
        val m100 = n % 100
        val w = when {
            m100 in 11..14 -> "треков"
            m10 == 1 -> "трек"
            m10 in 2..4 -> "трека"
            else -> "треков"
        }
        return "$n $w"
    }

    private fun daysWord(n: Int): String {
        val m10 = n % 10
        val m100 = n % 100
        val w = when {
            m100 in 11..14 -> "дней"
            m10 == 1 -> "день"
            m10 in 2..4 -> "дня"
            else -> "дней"
        }
        return "$n $w"
    }
}
