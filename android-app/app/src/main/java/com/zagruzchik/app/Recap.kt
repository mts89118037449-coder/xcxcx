package com.zagruzchik.app

import java.util.Locale

/**
 * Recap «Твоя аура за месяц», колода вкуса и бейджи.
 *
 * Чистая логика без Android UI и без сети: на вход — список прослушиваний
 * и «сейчас», на выход — честные счётчики и порядок кандидатов.
 * Бейджи выдаются только за уже случившиеся факты, без стриков и серий:
 * пропустил день — ничего не сгорело.
 *
 * Время считаем в UTC чистой арифметикой по epoch ms, без Calendar:
 * так результат детерминирован и одинаково работает в тестах и на устройстве.
 * UI при желании сам переведёт день недели и часы в локальную зону.
 */

// Одна запись прослушивания. Для кандидатов колоды вкуса timeMs игнорируется.
data class ListenEntry(val title: String, val artist: String, val timeMs: Long)

// Имя с честным счётчиком: артист и сколько раз его слушали.
data class CountedName(val name: String, val count: Int)

// Трек с честным счётчиком.
data class CountedTrack(val title: String, val artist: String, val count: Int)

// Бейдж-факт: id для кода, title для экрана, fact — реальная цифра за месяц.
data class RecapBadge(val id: String, val title: String, val fact: String)

// Итог месяца. mostActiveWeekday: 1 = понедельник … 7 = воскресенье (UTC),
// null, если за месяц ничего не слушали.
data class MonthRecap(
    val totalPlays: Int,
    val activeDays: Int,
    val distinctArtists: Int,
    val distinctTracks: Int,
    val topArtists: List<CountedName>,
    val topTracks: List<CountedTrack>,
    val mostActiveWeekday: Int?,
    val badges: List<RecapBadge>
)

object Recap {

    // Заголовок экрана Recap.
    const val TITLE = "Твоя аура за месяц"

    private const val DAY_MS = 24L * 60 * 60 * 1000
    private const val HOUR_MS = 60L * 60 * 1000

    // Окно «месяца»: последние 30 дней до nowMs включительно.
    private const val MONTH_WINDOW_MS = 30L * DAY_MS

    private const val UNKNOWN_ARTIST = "Неизвестный исполнитель"
    private const val TOP_LIMIT = 5

    /**
     * Месячный Recap по истории прослушиваний.
     * Записи вне окна, из будущего и с пустым названием игнорируются;
     * пустой исполнитель считается «Неизвестным исполнителем».
     * Имена сравниваются без учёта регистра и лишних пробелов,
     * показывается первая встреченная форма написания.
     */
    fun monthRecap(entries: List<ListenEntry>, nowMs: Long): MonthRecap {
        val month = normalizedInWindow(entries, nowMs)
        if (month.isEmpty()) {
            return MonthRecap(0, 0, 0, 0, emptyList(), emptyList(), null, emptyList())
        }

        // Счётчики артистов и треков по нормализованным ключам.
        val artistCounts = LinkedHashMap<String, Int>()
        val artistNames = HashMap<String, String>()
        val trackCounts = LinkedHashMap<String, Int>()
        val trackNames = HashMap<String, Pair<String, String>>()
        for (entry in month) {
            val artistKey = key(entry.artist)
            artistCounts[artistKey] = (artistCounts[artistKey] ?: 0) + 1
            if (artistKey !in artistNames) artistNames[artistKey] = entry.artist

            val trackKey = key(entry.title) + "|" + artistKey
            trackCounts[trackKey] = (trackCounts[trackKey] ?: 0) + 1
            if (trackKey !in trackNames) trackNames[trackKey] = entry.title to entry.artist
        }

        // Топ: сначала по счётчику, при равенстве — по алфавиту ключа.
        val topArtists = artistCounts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .take(TOP_LIMIT)
            .map { CountedName(artistNames.getValue(it.key), it.value) }
        val topTracks = trackCounts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .take(TOP_LIMIT)
            .map {
                val (title, artist) = trackNames.getValue(it.key)
                CountedTrack(title, artist, it.value)
            }

        // Активные дни и самый активный день недели (при равенстве — меньший номер).
        val activeDays = month.map { dayNumber(it.timeMs) }.toSet().size
        val weekdayCounts = IntArray(8)
        for (entry in month) weekdayCounts[weekday(entry.timeMs)]++
        var mostActiveWeekday = 1
        for (day in 2..7) {
            if (weekdayCounts[day] > weekdayCounts[mostActiveWeekday]) mostActiveWeekday = day
        }

        return MonthRecap(
            totalPlays = month.size,
            activeDays = activeDays,
            distinctArtists = artistCounts.size,
            distinctTracks = trackCounts.size,
            topArtists = topArtists,
            topTracks = topTracks,
            mostActiveWeekday = mostActiveWeekday,
            badges = badges(month, artistCounts, artistNames, trackCounts.size)
        )
    }

    /**
     * Колода вкуса: ранжирует кандидатов по совпадению с историей за месяц.
     * Балл = частота артиста * 2 + частота именно этого трека * 3.
     * Дубли кандидатов схлопываются до первого, пустые названия отбрасываются,
     * при равенстве балла сохраняется исходный порядок. Это только порядок:
     * ни превью, ни сети, UI потом сам решает, как показать колоду.
     */
    fun tasteDeck(
        candidates: List<ListenEntry>,
        history: List<ListenEntry>,
        nowMs: Long,
        limit: Int = 20
    ): List<ListenEntry> {
        if (limit <= 0) return emptyList()

        // Частоты из истории за то же месячное окно, что и Recap.
        val artistFreq = HashMap<String, Int>()
        val trackFreq = HashMap<String, Int>()
        for (entry in normalizedInWindow(history, nowMs)) {
            val artistKey = key(entry.artist)
            artistFreq[artistKey] = (artistFreq[artistKey] ?: 0) + 1
            val trackKey = key(entry.title) + "|" + artistKey
            trackFreq[trackKey] = (trackFreq[trackKey] ?: 0) + 1
        }

        // Кандидаты: без пустых названий и без дублей, с баллом и исходным порядком.
        val seen = HashSet<String>()
        val scored = ArrayList<Triple<ListenEntry, Int, Int>>()
        for ((index, raw) in candidates.withIndex()) {
            val title = clean(raw.title)
            if (title.isEmpty()) continue
            val artist = cleanArtist(raw.artist)
            val artistKey = key(artist)
            val trackKey = key(title) + "|" + artistKey
            if (!seen.add(trackKey)) continue
            val score = (artistFreq[artistKey] ?: 0) * 2 + (trackFreq[trackKey] ?: 0) * 3
            scored.add(Triple(raw, score, index))
        }

        return scored
            .sortedWith(compareByDescending<Triple<ListenEntry, Int, Int>> { it.second }.thenBy { it.third })
            .take(limit)
            .map { it.first }
    }

    // Бейджи только фактами задним числом. Никаких серий дней подряд.
    private fun badges(
        month: List<ListenEntry>,
        artistCounts: Map<String, Int>,
        artistNames: Map<String, String>,
        distinctTracks: Int
    ): List<RecapBadge> {
        val total = month.size
        val result = ArrayList<RecapBadge>()

        if (total >= 50) result.add(RecapBadge("plays_50", "50 прослушиваний", "$total прослушиваний за месяц"))
        if (total >= 200) result.add(RecapBadge("plays_200", "200 прослушиваний", "$total прослушиваний за месяц"))

        if (artistCounts.size >= 10) {
            result.add(RecapBadge("artists_10", "10 разных исполнителей", "${artistCounts.size} исполнителей за месяц"))
        }
        if (artistCounts.size >= 30) {
            result.add(RecapBadge("artists_30", "30 разных исполнителей", "${artistCounts.size} исполнителей за месяц"))
        }

        // Ночные и ранние часы — по UTC, как и весь Recap.
        val night = month.count { hourUtc(it.timeMs) in 0..4 }
        if (night >= 10) result.add(RecapBadge("night_owl", "Ночной слушатель", "$night прослушиваний ночью"))
        val early = month.count { hourUtc(it.timeMs) in 5..7 }
        if (early >= 10) result.add(RecapBadge("early_bird", "Ранняя птица", "$early прослушиваний рано утром"))

        if (distinctTracks >= 20) {
            result.add(RecapBadge("explorer", "Исследователь", "$distinctTracks разных треков за месяц"))
        }

        // Верность одному артисту: от 30% всех прослушиваний и не на пустом месте.
        val top = artistCounts.maxByOrNull { it.value }
        if (top != null && total >= 20 && top.value * 100 >= total * 30) {
            val percent = top.value * 100 / total
            result.add(
                RecapBadge(
                    "loyal",
                    "Верный слушатель",
                    "${artistNames.getValue(top.key)} — ${top.value} из $total прослушиваний ($percent%)"
                )
            )
        }

        return result
    }

    // Записи внутри месячного окна, с почищенными именами.
    private fun normalizedInWindow(entries: List<ListenEntry>, nowMs: Long): List<ListenEntry> {
        val windowStart = nowMs - MONTH_WINDOW_MS
        val result = ArrayList<ListenEntry>()
        for (entry in entries) {
            if (entry.timeMs <= windowStart || entry.timeMs > nowMs) continue
            val title = clean(entry.title)
            if (title.isEmpty()) continue
            result.add(ListenEntry(title, cleanArtist(entry.artist), entry.timeMs))
        }
        return result
    }

    // Обрезать края и схлопнуть повторные пробелы.
    private fun clean(text: String): String = text.trim().replace(Regex("\\s+"), " ")

    private fun cleanArtist(artist: String): String {
        val cleaned = clean(artist)
        return if (cleaned.isEmpty()) UNKNOWN_ARTIST else cleaned
    }

    // Ключ сравнения: без регистра и лишних пробелов, локаль не влияет.
    private fun key(text: String): String = clean(text).lowercase(Locale.ROOT)

    // Номер календарного дня UTC от эпохи. floorDiv честен и для отрицательных ms.
    private fun dayNumber(timeMs: Long): Long = Math.floorDiv(timeMs, DAY_MS)

    // День недели UTC: 1 = понедельник … 7 = воскресенье.
    // 1970-01-01 (день 0) был четвергом, отсюда сдвиг +3.
    private fun weekday(timeMs: Long): Int =
        (Math.floorMod(dayNumber(timeMs) + 3, 7L) + 1).toInt()

    // Час UTC, 0..23.
    private fun hourUtc(timeMs: Long): Int =
        (Math.floorMod(timeMs, DAY_MS) / HOUR_MS).toInt()
}
