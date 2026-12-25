package com.zagruzchik.app

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils

/**
 * Умные плейлисты SoundAura 11.0 (автоматические подборки на основе медиатеки, истории и офлайн-кэша):
 * 1. «На повторе» — топ-30 за последние 7 дней (или за всю историю)
 * 2. «Забытые любимые» — любимые треки, которых не было в последних 80 прослушиваниях
 * 3. «Свежие находки» — последние 40 добавленных в избранное
 * 4. «Готово без сети» — до 60 треков из медиатеки и истории, доступных офлайн
 */
object SmartPlaylists {

    data class SmartMix(
        val id: String,
        val title: String,
        val subtitle: String,
        val accent: Int,
        val tracks: List<Track>,
    )

    private const val WEEK_MS = 7L * 24L * 60L * 60L * 1000L
    private const val COLOR_REPEAT = 0xFFFF4F9A.toInt()
    private const val COLOR_FORGOTTEN = 0xFF7C3AED.toInt()
    private const val COLOR_FRESH = 0xFF00D4B4.toInt()
    private const val COLOR_OFFLINE = 0xFFFF9F43.toInt()

    /**
     * Чистая функция сборки умных плейлистов (без Android-зависимостей, покрывается JVM-тестами).
     */
    internal fun buildFrom(
        favorites: List<Track>,
        historyTracks: List<Pair<Track, Long>>,
        offlineCheck: (Track) -> Boolean,
        nowMs: Long,
    ): List<SmartMix> {
        val sortedHistory = historyTracks.sortedByDescending { it.second }

        // 1. «На повторе»: топ-30 самых частых за 7 дней (fallback на всю историю)
        val weekEntries = sortedHistory.filter { nowMs - it.second in 0L..WEEK_MS }
        val repeatSource = if (weekEntries.isNotEmpty()) weekEntries else sortedHistory
        val counts = LinkedHashMap<String, Int>()
        val latestTrack = HashMap<String, Track>()
        val latestTime = HashMap<String, Long>()
        for ((track, ts) in repeatSource) {
            if (track.title.isBlank()) continue
            val k = Library.key(track)
            counts[k] = (counts[k] ?: 0) + 1
            if (k !in latestTrack) {
                latestTrack[k] = track
                latestTime[k] = ts
            }
        }
        val onRepeat = counts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenByDescending { latestTime[it.key] ?: 0L })
            .take(30)
            .mapNotNull { latestTrack[it.key] }
        val repeatSub = when {
            onRepeat.isEmpty() -> "Послушайте пару треков"
            weekEntries.isNotEmpty() -> "${tracksWord(onRepeat.size)} за неделю"
            else -> "${tracksWord(onRepeat.size)} в истории"
        }

        // 2. «Забытые любимые»: избранное, отсутствующее в последних 80 записях истории (до 40)
        val recent80Keys = sortedHistory.take(80).map { Library.key(it.first) }.toHashSet()
        val forgotten = favorites
            .filter { it.title.isNotBlank() && Library.key(it) !in recent80Keys }
            .distinctBy { Library.key(it) }
            .take(40)
        val forgottenSub = if (forgotten.isEmpty()) "Всё слушали недавно" else "${tracksWord(forgotten.size)} давно не звучали"

        // 3. «Свежие находки»: первые 40 из избранного (самые недавно добавленные)
        val fresh = favorites
            .filter { it.title.isNotBlank() }
            .distinctBy { Library.key(it) }
            .take(40)
        val freshSub = if (fresh.isEmpty()) "Добавьте любимые ♥" else "Последние ♥ · ${fresh.size}"

        // 4. «Готово без сети»: уникальные из избранного + истории, прошедшие offlineCheck (до 60)
        val offlineSeen = HashSet<String>()
        val offline = ArrayList<Track>(60)
        fun collectOffline(list: Iterable<Track>) {
            for (t in list) {
                if (offline.size >= 60) break
                if (t.title.isBlank()) continue
                val k = Library.key(t)
                if (k !in offlineSeen && offlineCheck(t)) {
                    offlineSeen += k
                    offline += t
                }
            }
        }
        collectOffline(favorites)
        collectOffline(sortedHistory.map { it.first })
        val offlineSub = if (offline.isEmpty()) "Кэш пока пуст" else "${tracksWord(offline.size)} офлайн"

        return listOf(
            SmartMix("on_repeat", "На повторе", repeatSub, COLOR_REPEAT, onRepeat),
            SmartMix("forgotten", "Забытые любимые", forgottenSub, COLOR_FORGOTTEN, forgotten),
            SmartMix("fresh_finds", "Свежие находки", freshSub, COLOR_FRESH, fresh),
            SmartMix("offline_ready", "Готово без сети", offlineSub, COLOR_OFFLINE, offline),
        )
    }

    fun all(): List<SmartMix> {
        val history = History.all
            .filter { it.kind == Kind.MUSIC }
            .map { it.track to it.time }
        return buildFrom(
            favorites = Library.favorites,
            historyTracks = history,
            offlineCheck = { MediaCache.has(it) || Library.localFor(it) != null },
            nowMs = System.currentTimeMillis(),
        )
    }

    /**
     * Горизонтальная лента из 4 стеклянных градиентных карточек для экрана Медиатеки.
     */
    fun buildStrip(a: Activity, snack: (String) -> Unit): View {
        val mixes = all()
        val fontBold = ResourcesCompat.getFont(a, R.font.onest_bold)
        val fontMedium = ResourcesCompat.getFont(a, R.font.onest_medium)

        val row = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(a.dp(2), a.dp(4), a.dp(2), a.dp(8))
        }

        val badges = mapOf(
            "on_repeat" to "↻",
            "forgotten" to "✦",
            "fresh_finds" to "♥",
            "offline_ready" to "✈",
        )

        mixes.forEachIndexed { idx, mix ->
            val card = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(a.dp(14), a.dp(12), a.dp(14), a.dp(12))
                isClickable = true
                isFocusable = true
                val startColor = ColorUtils.setAlphaComponent(mix.accent, 0x44)
                val endColor = 0xCC161626.toInt()
                val strokeColor = ColorUtils.setAlphaComponent(mix.accent, 0x66)
                background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(startColor, endColor),
                ).apply {
                    cornerRadius = a.dp(Ui.RADIUS_L).toFloat()
                    setStroke(a.dp(1), strokeColor)
                }
                setOnClickListener {
                    if (mix.tracks.isEmpty()) {
                        snack("Подборка «${mix.title}» пока пуста")
                    } else {
                        val items = mix.tracks.map { Playback.QItem(it, Library.localFor(it), it.url) }
                        Playback.playQueue(a, items, 0)
                    }
                }
            }

            val topRow = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            topRow.addView(TextView(a).apply {
                text = badges[mix.id] ?: "♪"
                textSize = 14f
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(ColorUtils.setAlphaComponent(mix.accent, 0xCC))
                }
            }, LinearLayout.LayoutParams(a.dp(26), a.dp(26)))

            topRow.addView(View(a), LinearLayout.LayoutParams(0, 1, 1f))

            topRow.addView(TextView(a).apply {
                text = if (mix.tracks.isEmpty()) "—" else "▶ ${mix.tracks.size}"
                textSize = 11f
                setTextColor(0xE6FFFFFF.toInt())
                typeface = fontMedium
                setPadding(a.dp(8), a.dp(3), a.dp(8), a.dp(3))
                background = GradientDrawable().apply {
                    cornerRadius = a.dp(10).toFloat()
                    setColor(0x28FFFFFF)
                }
            })
            card.addView(topRow)

            card.addView(TextView(a).apply {
                text = mix.title
                textSize = 14.5f
                setTextColor(Color.WHITE)
                typeface = fontBold
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, a.dp(10), 0, a.dp(2))
            })

            card.addView(TextView(a).apply {
                text = mix.subtitle
                textSize = 11.5f
                setTextColor(0xB8E4E2F0.toInt())
                typeface = fontMedium
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })

            val lp = LinearLayout.LayoutParams(a.dp(168), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                if (idx > 0) marginStart = a.dp(10)
            }
            row.addView(card, lp)
        }

        return HorizontalScrollView(a).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(row)
        }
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
}
