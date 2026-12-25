package com.zagruzchik.app

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.FileProvider
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

/**
 * «Карта вкуса» (SoundAura 30.0 — Музыкальная ДНК в реальном времени):
 * - Музыкальный архетип на основе разнообразия артистов, BPM/баса и свежести прослушиваний
 * - Жанры и звучание (5 жанров в процентах с неоновыми полосами)
 * - Средний темп (BPM), бас, индекс разнообразия (%) и блок «Темп и свежесть»
 * - Последние 5 добавленных треков (мгновенный запуск по тапу)
 * - Топ-5 исполнителей с долей от медиатеки и неоновыми полосами
 * - Персональный «Микс по моей ДНК» + экспорт карточки для Telegram / Stories
 */
object TasteMapSheet {

    internal const val GENRE_HIPHOP = "Хип-хоп / Рэп"
    internal const val GENRE_ROCK = "Рок / Альтернатива"
    internal const val GENRE_ELECTRO = "Электроника / Клуб"
    internal const val GENRE_POP = "Поп / Мейнстрим"
    internal const val GENRE_INDIE = "Инди / Чилл"

    internal data class GenreShare(
        val name: String,
        val percent: Int,
        val count: Int,
        val colorStart: Int,
        val colorEnd: Int,
    )

    internal data class ArtistStat(
        val name: String,
        val count: Int,
        val percent: Int,
    )

    internal data class TasteDna(
        val archetype: String,
        val archetypeDesc: String,
        val genres: List<GenreShare>,
        val avgBpm: Int,
        val avgBassPercent: Int,
        val diversityPercent: Int,
        val totalFavorites: Int,
        val totalHistory: Int,
        val uniqueArtists: Int,
        val freshSharePercent: Int,
        val totalHours: Double,
        val topArtists: List<ArtistStat>,
        val recentFavorites: List<Track>,
    )

    // Cosmic Neon Aura palette
    private const val COLOR_TEXT_PRIMARY = Ui.TEXT
    private const val COLOR_TEXT_MUTED = Ui.MUTED
    private const val COLOR_GRAD_START = 0xFF7C3AED.toInt()
    private const val COLOR_GRAD_END = Ui.PINK
    private const val COLOR_CARD_BG = 0x16FFFFFF
    private const val COLOR_CARD_STROKE = 0x26FFFFFF

    private val artistSplitRegex = Regex("""\s*(?:,|&|\bx\b|\bfeat\.?\b|\bft\.?\b)\s*""", RegexOption.IGNORE_CASE)
    private val normStripRegex = Regex("""[^\p{L}\p{N}\s]+""")

    private data class GenreSpec(
        val name: String,
        val colorStart: Int,
        val colorEnd: Int,
        val keywords: List<String>,
    )

    private val GENRE_SPECS = listOf(
        GenreSpec(
            name = GENRE_HIPHOP,
            colorStart = 0xFF8B5CF6.toInt(),
            colorEnd = Ui.PINK,
            keywords = listOf(
                "rap", "рэп", "hip-hop", "hip hop", "trap", "трэп", "drill", "дрилл",
                "phonk", "фонк", "freestyle", "фристайл", "cypher", "lil ", "young ",
                "kizaru", "morgenshtern", "моргенштерн", "скриптонит", "miyagi", "мияги",
                "эндшпиль", "andy panda", "oxxxymiron", "оксимирон", "баста", "basta",
                "гуф", "guf", "каста", "face", "фейс", "pharaoh", "фараон", "mayot",
                "og buda", "soda luv", "macan", "макан", "a.v.g", "friendly thug",
                "alblak", "markul", "маркул", "obladaet", "saluki", "boulevard depo",
                "lizer", "pyrokinesis", "kanye", "drake", "kendrick", "eminem",
                "travis scott", "playboi carti", "future", "21 savage", "metro boomin",
                "50 cent", "2pac", "tupac", "snoop", "a\$ap", "asap", "xxxtentacion",
                "juice wrld", "pop smoke", "yeat", "central cee", "tyler, the creator",
                "nicki minaj", "cardi b", "j. cole", "post malone", "suicideboys",
                "ghostemane", "bones", "scarlxrd", "каспийский груз", "тимати", "мот",
                "элджей", "feduk", "федук", "t-fest", "gone.fludd", "платина",
                "thrill pill", "instasamka", "инстасамка", "bushido zho", "lovv66",
                "heronwater", "scally milano", "toxi\$", "kai angel", "9mice",
                "big baby tape", "хаски", "atl", "лсп", "lsp", "макс корж", "корж",
            ),
        ),
        GenreSpec(
            name = GENRE_ROCK,
            colorStart = 0xFFF97316.toInt(),
            colorEnd = 0xFFEF4444.toInt(),
            keywords = listOf(
                "rock", "рок", "metal", "метал", "punk", "панк", "grunge", "гранж",
                "альтернатив", "alternative", "hardcore", "хардкор", "post-punk",
                "пост-панк", "post punk", "emo", "эмо", "guitar", "гитар",
                "linkin park", "nirvana", "metallica", "rammstein", "system of a down",
                "green day", "radiohead", "muse", "arctic monkeys", "queen", "ac/dc",
                "acdc", "red hot chili", "foo fighters", "slipknot", "bring me the horizon",
                "three days grace", "skillet", "evanescence", "korn", "deftones",
                "my chemical romance", "fall out boy", "twenty one pilots",
                "imagine dragons", "måneskin", "maneskin", "кино", "виктор цой", "цой",
                "король и шут", "киш", "сплин", "би-2", "би 2", "земфира", "ддт",
                "ария", "кипелов", "агата кристи", "наутилус", "мумий тролль", "звери",
                "нервы", "пошлая молли", "три дня дождя", "молчат дома", "molchat doma",
                "кишлак", "валентин стрыкало", "порнофильмы", "дайте танк", "слот",
                "lumen", "люмен", "кукрыниксы", "сектор газа", "гражданская оборона",
                "летов", "полматери", "перемотка", "буерак", "электрофорез", "ploho",
            ),
        ),
        GenreSpec(
            name = GENRE_ELECTRO,
            colorStart = 0xFF06B6D4.toInt(),
            colorEnd = 0xFF6366F1.toInt(),
            keywords = listOf(
                "remix", "ремикс", "club", "клуб", "edm", "house", "хаус", "techno",
                "техно", "trance", "транс", "dnb", "drum and bass", "dubstep", "дабстеп",
                "electro", "электро", "synthwave", "синтвейв", "retrowave", "hardstyle",
                "jumpstyle", "hyperpop", "гиперпоп", "bass boosted", "nightcore",
                "speed up", "sped up", "rave", "рейв", "vip edit", "radio edit", "dj ",
                "calvin harris", "david guetta", "avicii", "martin garrix", "tiesto",
                "tiësto", "armin van buuren", "skrillex", "marshmello", "alan walker",
                "kygo", "daft punk", "prodigy", "pendulum", "deadmau5", "zedd", "alesso",
                "major lazer", "disclosure", "flume", "odesza", "fred again", "peggy gou",
                "fisher", "charlotte de witte", "amelie lens", "anyma", "boris brejcha",
                "kordhell", "dvrst", "interworld", "hensonn", "filatov", "karas",
                "rompasso", "imanbek", "crystal castles", "ic3peak", "cream soda",
                "little big", "gspd", "dead blonde", "cmh", "lida",
            ),
        ),
        GenreSpec(
            name = GENRE_POP,
            colorStart = Ui.PINK,
            colorEnd = 0xFFF59E0B.toInt(),
            keywords = listOf(
                "pop", "поп", "dance", "танц", "the weeknd", "taylor swift", "dua lipa",
                "ariana grande", "justin bieber", "ed sheeran", "harry styles",
                "olivia rodrigo", "sabrina carpenter", "doja cat", "rihanna", "beyonce",
                "beyoncé", "lady gaga", "katy perry", "bruno mars", "adele", "sam smith",
                "shawn mendes", "charlie puth", "selena gomez", "miley cyrus", "sia",
                "maroon 5", "coldplay", "onerepublic", "bts", "blackpink", "stray kids",
                "newjeans", "zivert", "зиверт", "анна асти", "anna asti", "jony", "джони",
                "егор крид", "крид", "клава кока", "мари краймбрери", "люся чеботина",
                "hammali", "navai", "rauf", "faik", "artik & asti", "полина гагарина",
                "дима билан", "сергей лазарев", "лобода", "loboda", "нюша", "моя мишель",
                "dabro", "дабро", "niletto", "нилетто", "ваня дмитриенко", "хабиб",
                "gayazov", "ислам итляшев", "султан лагучев", "максим", "руки вверх",
                "винтаж", "серебро", "serebro", "t.a.t.u", "тату", "ёлка", "меладзе",
                "лепс", "shaman", "тима белорусских", "xolidayboy", "монеточка",
            ),
        ),
        GenreSpec(
            name = GENRE_INDIE,
            colorStart = 0xFF10B981.toInt(),
            colorEnd = 0xFF38BDF8.toInt(),
            keywords = listOf(
                "lo-fi", "lofi", "chill", "чилл", "ambient", "эмбиент", "acoustic",
                "акустик", "slowed", "reverb", "indie", "инди", "dream", "sleep",
                "relax", "piano", "фортепиано", "instrumental", "инструментал", "jazz",
                "джаз", "soul", "соул", "folk", "фолк", "bossa", "study", "rain",
                "lana del rey", "billie eilish", "cigarettes after sex",
                "the neighbourhood", "tame impala", "mac demarco", "frank ocean", "sza",
                "daniel caesar", "clairo", "beabadoobee", "men i trust", "mitski",
                "phoebe bridgers", "bon iver", "hozier", "lord huron", "glass animals",
                "alt-j", "joji", "keshi", "lauv", "jeremy zucker", "conan gray",
                "girl in red", "tv girl", "c418", "ludovico einaudi", "hans zimmer",
                "max richter", "yiruma", "сироткин", "sirotkin", "луна", "luna",
                "тося чайкина", "кедр ливанский", "свидание", "аигел", "aigel",
                "shortparis", "zoloto", "золото", "m'dee", "dequine", "эрика лундмоен",
            ),
        ),
    )

    private fun normalizeToken(raw: String): String = raw
        .lowercase(Locale.ROOT)
        .replace('ё', 'е')
        .replace(normStripRegex, " ")
        .replace(Regex("""\s+"""), " ")
        .trim()

    private fun primaryArtist(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        return artistSplitRegex.split(trimmed).firstOrNull()?.trim().orEmpty()
    }

    private fun trackKey(t: Track): String = "${normalizeToken(t.artist)}|${normalizeToken(t.title)}"

    /**
     * Классифицирует один трек в индекс жанра [0..4] (соответствует [GENRE_SPECS])
     * на основе двуязычного RU/EN словаря артистов/ключевых слов и аудио-метрик (BPM, bassShare).
     */
    internal fun classifyGenreIndex(track: Track, audio: Pair<Int, Float>?): Int {
        val text = "${track.artist} ${track.title}".lowercase(Locale.ROOT)
        val scores = DoubleArray(GENRE_SPECS.size)

        for (i in GENRE_SPECS.indices) {
            for (kw in GENRE_SPECS[i].keywords) {
                if (text.contains(kw)) {
                    scores[i] += if (kw.length >= 6) 2.4 else 1.7
                }
            }
        }

        val bpm = audio?.first ?: 0
        val bass = audio?.second ?: 0f
        if (bpm > 0) {
            when {
                bpm >= 126 && bass >= 0.42f -> {
                    scores[2] += 2.1 // Электроника / Клуб
                    scores[0] += 0.8 // Хип-хоп / Рэп
                }
                bpm >= 132 && bass < 0.42f -> {
                    scores[1] += 1.7 // Рок / Альтернатива
                    scores[2] += 1.0 // Электроника / Клуб
                }
                bpm in 82..112 && bass >= 0.36f -> {
                    scores[0] += 2.1 // Хип-хоп / Рэп
                }
                bpm < 92 && bass < 0.36f -> {
                    scores[4] += 2.1 // Инди / Чилл
                }
                bpm in 104..128 -> {
                    scores[3] += 1.5 // Поп / Мейнстрим
                }
            }
        }
        if (bass >= 0.50f) {
            scores[0] += 1.0
            scores[2] += 1.0
        } else if (bass in 0.01f..0.24f) {
            scores[4] += 0.8
            scores[1] += 0.4
        }

        var bestIdx = -1
        var bestScore = 0.0
        for (i in scores.indices) {
            if (scores[i] > bestScore) {
                bestScore = scores[i]
                bestIdx = i
            }
        }
        if (bestIdx >= 0) return bestIdx

        // Фолбэк-эвристика, если не совпал ни словарь, ни аудио-метрики
        return when {
            track.explicit -> 0 // Хип-хоп / Рэп
            track.durationSec in 1..155 -> 2 // Электроника / Клуб
            track.durationSec >= 275 -> 1 // Рок / Альтернатива
            else -> 3 // Поп / Мейнстрим
        }
    }

    /**
     * Чистая JVM-тестируемая аналитика музыкальной ДНК.
     *
     * @param favorites список любимых треков (свежайшие в начале списка)
     * @param history список треков из истории прослушиваний
     * @param tagsLookup опциональный поиск измеренных аудио-метрик `Pair(bpm, bassShare)` для трека
     */
    internal fun analyzeDna(
        favorites: List<Track>,
        history: List<Track>,
        tagsLookup: (Track) -> Pair<Int, Float>? = { null },
    ): TasteDna {
        val validFavs = favorites.filter { it.title.isNotBlank() }
        val validHist = history.filter { it.title.isNotBlank() }

        val totalSec = validHist.sumOf { if (it.durationSec > 0) it.durationSec.toLong() else 200L }
        val totalHours = totalSec / 3600.0

        // Уникальный пул треков для жанровой и аудио-аналитики
        val uniqueTracks = ArrayList<Track>(validFavs.size + validHist.size)
        val seenTrackKeys = HashSet<String>()
        for (t in validFavs) {
            if (seenTrackKeys.add(trackKey(t))) uniqueTracks += t
        }
        for (t in validHist) {
            if (seenTrackKeys.add(trackKey(t))) uniqueTracks += t
        }

        // Подсчёт исполнителей и индекса разнообразия
        val artistCounts = LinkedHashMap<String, Int>()
        val artistDisplay = LinkedHashMap<String, String>()
        var tracksWithArtist = 0
        for (t in validFavs + validHist) {
            val main = primaryArtist(t.artist)
            if (main.isBlank() || main.equals("Скачано", ignoreCase = true)) continue
            val norm = normalizeToken(main)
            if (norm.isEmpty()) continue
            tracksWithArtist++
            artistCounts[norm] = (artistCounts[norm] ?: 0) + 1
            artistDisplay.putIfAbsent(norm, main)
        }

        val uniqueArtists = artistCounts.size
        val diversityPercent = if (tracksWithArtist == 0) {
            0
        } else {
            ((uniqueArtists * 100.0) / tracksWithArtist.toDouble()).roundToInt().coerceIn(0, 100)
        }

        // Топ-5 исполнителей с долей (%) от всей медиатеки
        val topArtists = artistCounts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .take(5)
            .map { (norm, cnt) ->
                val pct = if (tracksWithArtist == 0) 0 else ((cnt * 100.0) / tracksWithArtist.toDouble()).roundToInt().coerceIn(1, 100)
                ArtistStat(
                    name = artistDisplay[norm] ?: norm,
                    count = cnt,
                    percent = pct,
                )
            }

        // Жанры + средний BPM и бас
        val genreCounts = IntArray(GENRE_SPECS.size)
        var bpmSum = 0L
        var bpmCount = 0
        var bassSum = 0.0
        var bassCount = 0

        for (t in uniqueTracks) {
            val audio = runCatching { tagsLookup(t) }.getOrNull()
            if (audio != null) {
                if (audio.first in 40..260) {
                    bpmSum += audio.first
                    bpmCount++
                }
                if (audio.second > 0f && audio.second <= 1f) {
                    bassSum += audio.second
                    bassCount++
                }
            }
            val gIdx = classifyGenreIndex(t, audio)
            genreCounts[gIdx]++
        }

        val avgBpm = if (bpmCount > 0) (bpmSum.toDouble() / bpmCount).roundToInt() else 0
        val avgBassPercent = if (bassCount > 0) ((bassSum / bassCount) * 100.0).roundToInt().coerceIn(0, 100) else 0

        // Проценты жанров с точным суммированием до 100% (метод наибольших остатков)
        val totalClassified = uniqueTracks.size
        val genres = if (totalClassified == 0) {
            GENRE_SPECS.map { spec ->
                GenreShare(spec.name, 0, 0, spec.colorStart, spec.colorEnd)
            }
        } else {
            val rawExact = DoubleArray(GENRE_SPECS.size) { i -> genreCounts[i] * 100.0 / totalClassified }
            val floors = IntArray(GENRE_SPECS.size) { i -> rawExact[i].toInt() }
            var remainder = 100 - floors.sum()
            val orderByFrac = GENRE_SPECS.indices.sortedByDescending { i -> rawExact[i] - floors[i] }
            var k = 0
            while (remainder > 0 && k < orderByFrac.size) {
                floors[orderByFrac[k++]]++
                remainder--
            }
            GENRE_SPECS.indices
                .map { i ->
                    GenreShare(
                        name = GENRE_SPECS[i].name,
                        percent = floors[i],
                        count = genreCounts[i],
                        colorStart = GENRE_SPECS[i].colorStart,
                        colorEnd = GENRE_SPECS[i].colorEnd,
                    )
                }
                .sortedWith(compareByDescending<GenreShare> { it.percent }.thenByDescending { it.count })
        }

        // Свежесть и разнообразие последних добавлений / прослушиваний
        val freshWindow = (validFavs.take(10) + validHist.take(15))
        val freshArtists = freshWindow
            .mapNotNull { normalizeToken(primaryArtist(it.artist)).takeIf { s -> s.isNotEmpty() } }
            .toSet()
        val freshSharePercent = if (uniqueArtists == 0) {
            0
        } else {
            ((freshArtists.size * 100.0) / uniqueArtists.toDouble()).roundToInt().coerceIn(0, 100)
        }

        val topGenreName = genres.firstOrNull { it.percent > 0 }?.name.orEmpty()
        val (archetype, archetypeDesc) = resolveArchetype(
            totalTracks = uniqueTracks.size,
            diversityPercent = diversityPercent,
            uniqueArtists = uniqueArtists,
            avgBpm = avgBpm,
            avgBassPercent = avgBassPercent,
            topGenreName = topGenreName,
            freshSharePercent = freshSharePercent,
        )

        return TasteDna(
            archetype = archetype,
            archetypeDesc = archetypeDesc,
            genres = genres,
            avgBpm = avgBpm,
            avgBassPercent = avgBassPercent,
            diversityPercent = diversityPercent,
            totalFavorites = validFavs.size,
            totalHistory = validHist.size,
            uniqueArtists = uniqueArtists,
            freshSharePercent = freshSharePercent,
            totalHours = totalHours,
            topArtists = topArtists,
            recentFavorites = validFavs.take(5),
        )
    }

    private fun resolveArchetype(
        totalTracks: Int,
        diversityPercent: Int,
        uniqueArtists: Int,
        avgBpm: Int,
        avgBassPercent: Int,
        topGenreName: String,
        freshSharePercent: Int,
    ): Pair<String, String> = when {
        totalTracks == 0 ->
            "Новый слушатель" to "Добавьте любимые треки — здесь мгновенно оживёт ваша музыкальная ДНК"
        avgBassPercent >= 44 ->
            "Глубокий бас-гурман" to "Плотный бас и качающий грув задают характер вашей медиатеки"
        avgBpm >= 128 ->
            "Энергичный драйв" to "Высокий темп ($avgBpm BPM) и максимум энергии в каждом плейлисте"
        diversityPercent >= 70 && uniqueArtists >= 6 ->
            "Открыватель новых имён" to "Разнообразие $diversityPercent% — вы постоянно находите свежие голоса"
        diversityPercent <= 38 && totalTracks >= 5 ->
            "Верный фанат" to "Глубокая преданность любимым артистам и проверенным хитам"
        avgBpm in 1..96 || topGenreName == GENRE_INDIE ->
            "Ночной меломан" to "Атмосферный вайб, спокойный ритм и идеальный саундтрек для вечера"
        topGenreName == GENRE_ROCK ->
            "Рок-бунтарь" to "Живые гитары, сильный вокал и честная энергия без компромиссов"
        topGenreName == GENRE_ELECTRO ->
            "Ночной рейвер" to "Пульсирующие синтезаторы, клубный грув и бесконечный поток битов"
        freshSharePercent >= 65 && totalTracks >= 8 ->
            "Охотник за новинками" to "Свежие релизы и быстрая смена настроений — ваш главный ритм"
        else ->
            "Меломан-универсал" to "Гармоничный баланс жанров, настроений и ярких хитов на каждый день"
    }

    /**
     * Собирает персональный микс по ДНК пользователя: чередует разных исполнителей
     * из свежих любимых и истории без дубликатов.
     */
    internal fun buildDnaMix(
        favorites: List<Track>,
        history: List<Track>,
        limit: Int = 35,
    ): List<Track> {
        val pool = ArrayList<Track>(favorites.size + history.size)
        val seen = HashSet<String>()
        for (t in favorites) {
            if (t.title.isNotBlank() && seen.add(trackKey(t))) pool += t
        }
        for (t in history) {
            if (t.title.isNotBlank() && seen.add(trackKey(t))) pool += t
        }
        if (pool.isEmpty()) return emptyList()

        // Группируем по основному исполнителю и чередуем (round-robin), чтобы артисты не шли подряд
        val buckets = LinkedHashMap<String, ArrayDeque<Track>>()
        for (t in pool) {
            val ak = normalizeToken(primaryArtist(t.artist)).ifEmpty { "_other" }
            buckets.getOrPut(ak) { ArrayDeque() }.addLast(t)
        }

        val orderedQueues = buckets.values.sortedByDescending { it.size }.toMutableList()
        val out = ArrayList<Track>(minOf(limit, pool.size))
        while (out.size < limit && orderedQueues.isNotEmpty()) {
            val iter = orderedQueues.iterator()
            while (iter.hasNext() && out.size < limit) {
                val q = iter.next()
                val next = q.removeFirstOrNull()
                if (next != null) out += next
                if (q.isEmpty()) iter.remove()
            }
        }
        return out
    }

    private fun formatDuration(sec: Int): String {
        if (sec <= 0) return ""
        val m = sec / 60
        val s = sec % 60
        return String.format(Locale.US, "%d:%02d", m, s)
    }

    private fun estimatedBpmFromGenres(genres: List<GenreShare>): Int {
        val top = genres.firstOrNull { it.percent > 0 }?.name ?: return 116
        return when (top) {
            GENRE_ELECTRO -> 128
            GENRE_ROCK -> 124
            GENRE_POP -> 118
            GENRE_HIPHOP -> 104
            GENRE_INDIE -> 94
            else -> 116
        }
    }

    private fun neonGradientBg(radiusPx: Float, start: Int = COLOR_GRAD_START, end: Int = COLOR_GRAD_END): GradientDrawable =
        GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(start, end),
        ).apply {
            cornerRadius = radiusPx
        }

    fun show(a: Activity, snack: (String) -> Unit) {
        val dlg = BottomSheetDialog(a)
        val fontBold = ResourcesCompat.getFont(a, R.font.onest_bold)
        val fontSemi = ResourcesCompat.getFont(a, R.font.onest_semibold)
        val fontMed = ResourcesCompat.getFont(a, R.font.onest_medium)
        val fontReg = ResourcesCompat.getFont(a, R.font.onest_regular)

        val midnight = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 0)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        val today = midnight.timeInMillis
        val now = System.currentTimeMillis()
        val week = (0..6).map { back ->
            (midnight.clone() as java.util.Calendar).apply { add(java.util.Calendar.DAY_OF_YEAR, -back) }.timeInMillis
        }
        val historyEntries = History.all.filter { it.kind == Kind.MUSIC && it.time in week.last()..now }.sortedByDescending { it.time }
        val historyTracks = historyEntries.map { it.track }.filterNot { Taste.disliked(it) }
        val daily = historyEntries.takeWhile { it.time >= today }
        val dailyArtists = daily.map { primaryArtist(it.track.artist) }.filter { it.isNotBlank() }.groupingBy { it }.eachCount()
        val leader = dailyArtists.maxByOrNull { it.value }
        val recentKeys = historyTracks.map(Library::key).toHashSet()
        val favs = Library.favorites.filterIndexed { i, t -> i < 12 || Library.key(t) in recentKeys }.take(32)

        // Считываем измеренные BPM и bass из локального хранилища Tags (если доступны)
        val tagsSnapshot = runCatching { Tags.backup() }.getOrNull()
        val tagsLookup: (Track) -> Pair<Int, Float>? = { t ->
            val obj = tagsSnapshot?.optJSONObject(Library.key(t))
            if (obj == null) {
                null
            } else {
                val bpm = obj.optInt("bpm", 0)
                val bass = if (obj.has("bass")) obj.optDouble("bass", 0.0).toFloat() else 0f
                if (bpm > 0 || bass > 0f) Pair(bpm, bass) else null
            }
        }

        val dna = analyzeDna(favs, historyTracks, tagsLookup).copy(totalHours = SoundDesk.weeklyMs(a) / 3600000.0)
        val topTags = runCatching {
            (historyTracks + favs).flatMap { Tags.of(it) }.groupingBy { it }.eachCount().entries
                .filter { it.key !in setOf("русский", "иностранный", "без цензуры") }
                .sortedByDescending { it.value }
                .take(6)
                .map { it.key }
        }.getOrDefault(emptyList())

        // Опциональные теги настроения из TrackTags (если пользователь их расставлял)
        val moodCounts = LinkedHashMap<TrackTags.MoodTag, Int>()
        runCatching {
            for (t in favs.take(120)) {
                for (mt in TrackTags.tagsFor(a, t)) {
                    moodCounts[mt] = (moodCounts[mt] ?: 0) + 1
                }
            }
        }

        val root = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(20), 0, a.dp(20), a.dp(24))
        }
        root.addView(glassDragHandle(a))

        // Заголовок + кнопка «Поделиться»
        val head = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, a.dp(12))
        }
        val titleCol = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(TextView(a).apply {
            text = "Карта вкуса"
            textSize = 23f
            setTextColor(COLOR_TEXT_PRIMARY)
            typeface = fontBold
        })
        titleCol.addView(TextView(a).apply {
            text = "Последние 7 дней и свежие лайки"
            textSize = 13f
            setTextColor(COLOR_TEXT_MUTED)
            typeface = fontReg
        })
        head.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val shareBtn = TextView(a).apply {
            text = "Поделиться"
            textSize = 13f
            setTextColor(COLOR_TEXT_PRIMARY)
            typeface = fontSemi
            setPadding(a.dp(14), a.dp(8), a.dp(14), a.dp(8))
            background = neonGradientBg(a.dp(16).toFloat())
            setOnClickListener { v ->
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                runCatching {
                    val file = renderShareCard(a, dna, topTags)
                    val uri = FileProvider.getUriForFile(a, a.packageName + ".files", file)
                    val intent = Intent(Intent.ACTION_SEND)
                        .setType("image/png")
                        .putExtra(Intent.EXTRA_STREAM, uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    a.startActivity(Intent.createChooser(intent, "Поделиться картой вкуса"))
                }.onFailure { snack("Не удалось создать карточку") }
            }
        }
        head.addView(shareBtn)
        root.addView(head)

        val content = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(a).apply {
            isVerticalScrollBarEnabled = false
            addView(content)
        }

        val period = TextView(a).apply {
            setTextColor(0xFFDACBFF.toInt())
            textSize = 15f
            typeface = fontSemi
            setPadding(a.dp(16), a.dp(14), a.dp(16), a.dp(6))
        }
        val stats = TextView(a).apply {
            textSize = 15f
            typeface = fontMed
            setTextColor(Color.WHITE)
            setLineSpacing(a.dp(4).toFloat(), 1f)
            setPadding(a.dp(16), 0, a.dp(16), a.dp(16))
        }
        val periods = listOf("Сегодня" to 1, "За неделю" to 7, "За 30 дней" to 30, "За 365 дней" to 365)
        var request = 0
        fun updatePeriod(i: Int) {
            val gen = ++request
            period.text = periods[i].first + "  ⌄"
            stats.text = "Считаем время…"
            kotlin.concurrent.thread {
                val result = runCatching { SoundDesk.summary(a, periods[i].second) }.getOrDefault("Статистика пока недоступна")
                a.runOnUiThread { if (!a.isDestroyed && request == gen) stats.text = result }
            }
        }
        content.addView(LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF312051.toInt(), 0xFF151322.toInt())).apply { cornerRadius = a.dp(Ui.RADIUS_L).toFloat() }
            addView(period)
            addView(stats)
            setOnClickListener { showChoiceSheet(a, "Период", periods.map { it.first to "Время и лидеры" }) { updatePeriod(it) } }
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = a.dp(16) })
        updatePeriod(0)
        if(historyTracks.map { Library.mainArtist(it.artist) }.filter { it.isNotBlank() }.distinct().size>=2) {
            content.addView(TextView(a).apply {
                text="Связи за неделю"
                textSize=18f
                typeface=fontBold
                setTextColor(COLOR_TEXT_PRIMARY)
            })
            content.addView(TextView(a).apply {
                text="Линии соединяют исполнителей с общими тегами. Нажмите на имя, чтобы выбрать трек."
                textSize=14f
                typeface=fontReg
                setTextColor(COLOR_TEXT_MUTED)
            })
            content.addView(ArtistSky(a,historyTracks), LinearLayout.LayoutParams(-1,a.dp(292)))
        }
        val plays = Taste.weeklyPlays()
        val counts = if (plays.isNotEmpty()) week.map { plays[Taste.dayKey(it)] ?: 0 } else week.mapIndexed { i, start ->
            historyEntries.count { it.time >= start && (i == 0 || it.time < week[i - 1]) }
        }
        content.addView(TextView(a).apply {
            text = "Сегодня   ·   Треки  ${daily.size}   /   Артисты  ${dailyArtists.size}"
            setTextColor(COLOR_TEXT_PRIMARY)
            typeface = fontBold
            textSize = 17f
        })
        val bars = LinearLayout(a).apply { gravity = Gravity.BOTTOM }
        val peak = counts.maxOrNull()?.coerceAtLeast(1) ?: 1
        for (i in counts.indices.reversed()) {
            val label = java.text.SimpleDateFormat("EE", Locale("ru")).format(java.util.Date(week[i]))
            bars.addView(TextView(a).apply {
                text = label
                gravity = Gravity.CENTER
                textSize = 12f
                setTextColor(Color.WHITE)
                contentDescription = "$label · ${counts[i]}"
                background = GradientDrawable().apply {
                    cornerRadius = a.dp(9).toFloat()
                    setColor(if (i == 0) Aura.PINK else if (counts[i] > 0) Aura.VIOLET else 0x18ffffff)
                }
            }, LinearLayout.LayoutParams(0, a.dp(26 + 48 * counts[i] / peak), 1f).apply { setMargins(3, 0, 3, 0) })
        }
        content.addView(bars, LinearLayout.LayoutParams(-1, a.dp(86)))
        content.addView(TextView(a).apply {
            text = (if (leader != null) "Больше разных треков · ${leader.key}  ×${leader.value}\n" else "") +
                if (plays.isEmpty()) "Треки по дате последнего включения" else
                    "За сегодня · ${counts.first()}   /   За неделю · ${counts.sum()}\nУчтены повторы от 30 секунд с момента обновления."
            setTextColor(COLOR_TEXT_MUTED)
            textSize = 13f
            setPadding(0, a.dp(8), 0, a.dp(18))
        })

        // 1. Карточка музыкального архетипа
        val archetypeCard = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(16), a.dp(16), a.dp(16), a.dp(16))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(
                    ColorUtils.setAlphaComponent(COLOR_GRAD_START, 96),
                    ColorUtils.setAlphaComponent(COLOR_GRAD_END, 76),
                ),
            ).apply {
                cornerRadius = a.dp(Ui.RADIUS_L).toFloat()
                setStroke(a.dp(1), 0x42FFFFFF)
            }
        }
        archetypeCard.addView(TextView(a).apply {
            text = "МУЗЫКАЛЬНЫЙ АРХЕТИП"
            textSize = 10.5f
            letterSpacing = 0.12f
            setTextColor(0xFFE9DDFF.toInt())
            typeface = fontSemi
        })
        archetypeCard.addView(TextView(a).apply {
            text = dna.archetype
            textSize = 21f
            setTextColor(COLOR_TEXT_PRIMARY)
            typeface = fontBold
            setPadding(0, a.dp(4), 0, a.dp(4))
        })
        archetypeCard.addView(TextView(a).apply {
            text = dna.archetypeDesc
            textSize = 13f
            setTextColor(0xE6F8F7FC.toInt())
            typeface = fontReg
        })
        content.addView(archetypeCard, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = a.dp(12)
        })

        // 2. Главная CTA-кнопка «▶ Запустить микс по моей ДНК»
        val dnaMixBtn = TextView(a).apply {
            text = "▶ Запустить микс по моей ДНК"
            textSize = 15f
            setTextColor(COLOR_TEXT_PRIMARY)
            typeface = fontSemi
            gravity = Gravity.CENTER
            setPadding(a.dp(18), a.dp(14), a.dp(18), a.dp(14))
            background = neonGradientBg(a.dp(16).toFloat())
            setOnClickListener { v ->
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                val mix = buildDnaMix(favs, historyTracks)
                if (mix.isEmpty()) {
                    snack("Добавьте любимые треки, чтобы запустить микс ДНК")
                    return@setOnClickListener
                }
                val qItems = mix.map { Playback.QItem(it, Library.localFor(it)) }
                Playback.playQueue(a, qItems, 0, openScreen = true)
                dlg.dismiss()
            }
        }
        content.addView(dnaMixBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = a.dp(14)
        })

        // 3. Звуковой профиль: Средний темп (BPM), Бас, Индекс разнообразия (%)
        val audioRow = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
        fun metricCard(value: String, label: String, accentColor: Int, marginStartDp: Int = 0) {
            val card = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(a.dp(10), a.dp(13), a.dp(10), a.dp(13))
                background = GradientDrawable().apply {
                    cornerRadius = a.dp(Ui.RADIUS_L).toFloat()
                    setColor(COLOR_CARD_BG)
                    setStroke(a.dp(1), COLOR_CARD_STROKE)
                }
                addView(TextView(a).apply {
                    text = value
                    textSize = 19f
                    setTextColor(accentColor)
                    typeface = fontBold
                    maxLines = 1
                })
                addView(TextView(a).apply {
                    text = label
                    textSize = 11f
                    setTextColor(COLOR_TEXT_MUTED)
                    typeface = fontMed
                    gravity = Gravity.CENTER
                    setPadding(0, a.dp(3), 0, 0)
                })
            }
            audioRow.addView(card, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (marginStartDp > 0) marginStart = a.dp(marginStartDp)
            })
        }
        val bpmText = if (dna.avgBpm > 0) "${dna.avgBpm}" else "~${estimatedBpmFromGenres(dna.genres)}"
        val bassText = if (dna.avgBassPercent > 0) "${dna.avgBassPercent}%" else "Баланс"
        metricCard(bpmText, "Темп · BPM", 0xFFF472B6.toInt())
        metricCard(bassText, "Глубина баса", 0xFFA78BFA.toInt(), 8)
        metricCard("${dna.diversityPercent}%", "Разнообразие", 0xFF38BDF8.toInt(), 8)
        content.addView(audioRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = a.dp(14)
        })

        // 4. Жанры и звучание (5 жанров с неоновыми полосами)
        content.addView(TextView(a).apply {
            text = "Жанры и звучание"
            textSize = 16f
            setTextColor(COLOR_TEXT_PRIMARY)
            typeface = fontSemi
            setPadding(a.dp(2), a.dp(4), 0, a.dp(10))
        })
        val genreCard = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(14), a.dp(14), a.dp(14), a.dp(8))
            background = GradientDrawable().apply {
                cornerRadius = a.dp(Ui.RADIUS_L).toFloat()
                setColor(COLOR_CARD_BG)
                setStroke(a.dp(1), COLOR_CARD_STROKE)
            }
        }
        dna.genres.forEach { g ->
            val gRow = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
            val line = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            line.addView(TextView(a).apply {
                text = g.name
                textSize = 13.5f
                setTextColor(COLOR_TEXT_PRIMARY)
                typeface = fontMed
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            line.addView(TextView(a).apply {
                text = "${g.percent}%"
                textSize = 13f
                setTextColor(0xFFE9DDFF.toInt())
                typeface = fontSemi
            })
            gRow.addView(line)

            val barWrap = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                background = GradientDrawable().apply {
                    cornerRadius = a.dp(4).toFloat()
                    setColor(0x1CFFFFFF)
                }
            }
            val frac = (g.percent / 100f).coerceIn(if (g.percent > 0) 0.06f else 0f, 1f)
            if (frac > 0f) {
                barWrap.addView(View(a).apply {
                    background = neonGradientBg(a.dp(4).toFloat(), g.colorStart, g.colorEnd)
                }, LinearLayout.LayoutParams(0, a.dp(6), frac))
            }
            if (frac < 1f) {
                barWrap.addView(View(a), LinearLayout.LayoutParams(0, a.dp(6), 1f - frac))
            }
            gRow.addView(barWrap, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, a.dp(6)).apply {
                topMargin = a.dp(6)
            })
            genreCard.addView(gRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = a.dp(10)
            })
        }
        content.addView(genreCard, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = a.dp(14)
        })

        // 5. Темп и свежесть (4 ключевых счётчика)
        content.addView(TextView(a).apply {
            text = "Темп и свежесть"
            textSize = 16f
            setTextColor(COLOR_TEXT_PRIMARY)
            typeface = fontSemi
            setPadding(a.dp(2), a.dp(2), 0, a.dp(10))
        })
        fun makeStatGridRow(v1: String, l1: String, v2: String, l2: String): LinearLayout {
            val row = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
            fun tile(v: String, l: String, ms: Int) {
                val box = LinearLayout(a).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(a.dp(14), a.dp(12), a.dp(14), a.dp(12))
                    background = GradientDrawable().apply {
                        cornerRadius = a.dp(16).toFloat()
                        setColor(COLOR_CARD_BG)
                        setStroke(a.dp(1), COLOR_CARD_STROKE)
                    }
                    addView(TextView(a).apply {
                        text = v
                        textSize = 19f
                        setTextColor(COLOR_TEXT_PRIMARY)
                        typeface = fontBold
                    })
                    addView(TextView(a).apply {
                        text = l
                        textSize = 11.5f
                        setTextColor(COLOR_TEXT_MUTED)
                        typeface = fontReg
                        setPadding(0, a.dp(2), 0, 0)
                    })
                }
                row.addView(box, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (ms > 0) marginStart = a.dp(ms)
                })
            }
            tile(v1, l1, 0)
            tile(v2, l2, 8)
            return row
        }
        content.addView(
            makeStatGridRow(
                dna.totalFavorites.toString(),
                "Лайков в подборке",
                "${dna.totalHistory} · ${String.format(Locale.US, "%.1f ч", dna.totalHours)}",
                "Треки и время за 7 дней",
            ),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = a.dp(8)
            },
        )
        content.addView(
            makeStatGridRow(
                dna.uniqueArtists.toString(),
                "Уникальных артистов",
                "${dna.freshSharePercent}%",
                "Доля свежих открытий",
            ),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = a.dp(14)
            },
        )

        // 6. Топ-5 исполнителей с % от медиатеки и неоновыми полосками
        if (dna.topArtists.isNotEmpty()) {
            content.addView(TextView(a).apply {
                text = "Топ-5 исполнителей"
                textSize = 16f
                setTextColor(COLOR_TEXT_PRIMARY)
                typeface = fontSemi
                setPadding(a.dp(2), a.dp(2), 0, a.dp(10))
            })
            val maxCnt = dna.topArtists.first().count.coerceAtLeast(1)
            dna.topArtists.forEachIndexed { idx, artist ->
                val row = LinearLayout(a).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(a.dp(13), a.dp(11), a.dp(13), a.dp(11))
                    background = GradientDrawable().apply {
                        cornerRadius = a.dp(Ui.RADIUS_M).toFloat()
                        setColor(COLOR_CARD_BG)
                        setStroke(a.dp(1), 0x1EFFFFFF)
                    }
                    setOnClickListener { v ->
                        v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        dlg.dismiss()
                        Rows.openArtist(a, artist.name)
                    }
                }
                val topLine = LinearLayout(a).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                topLine.addView(TextView(a).apply {
                    text = "${idx + 1}.  ${artist.name}"
                    textSize = 14.5f
                    setTextColor(COLOR_TEXT_PRIMARY)
                    typeface = fontSemi
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                topLine.addView(TextView(a).apply {
                    text = "${artist.percent}% · ${artist.count} тр."
                    textSize = 12f
                    setTextColor(0xFFD7BFFF.toInt())
                    typeface = fontMed
                })
                row.addView(topLine)

                val barWrap = LinearLayout(a).apply {
                    orientation = LinearLayout.HORIZONTAL
                    background = GradientDrawable().apply {
                        cornerRadius = a.dp(4).toFloat()
                        setColor(0x1CFFFFFF)
                    }
                }
                val frac = (artist.count.toFloat() / maxCnt).coerceIn(0.12f, 1f)
                barWrap.addView(View(a).apply {
                    background = neonGradientBg(a.dp(4).toFloat())
                }, LinearLayout.LayoutParams(0, a.dp(5), frac))
                if (frac < 1f) barWrap.addView(View(a), LinearLayout.LayoutParams(0, a.dp(5), 1f - frac))
                row.addView(barWrap, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, a.dp(5)).apply {
                    topMargin = a.dp(8)
                })
                content.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = a.dp(8)
                })
            }
        }

        // 7. Последние добавленные треки (5 свежайших — по тапу сразу играют)
        if (dna.recentFavorites.isNotEmpty()) {
            content.addView(TextView(a).apply {
                text = "Последние добавленные треки"
                textSize = 16f
                setTextColor(COLOR_TEXT_PRIMARY)
                typeface = fontSemi
                setPadding(a.dp(2), a.dp(10), 0, a.dp(10))
            })
            val recentQueue = dna.recentFavorites.map { Playback.QItem(it, Library.localFor(it)) }
            dna.recentFavorites.forEachIndexed { idx, track ->
                val row = LinearLayout(a).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(a.dp(12), a.dp(10), a.dp(12), a.dp(10))
                    background = GradientDrawable().apply {
                        cornerRadius = a.dp(Ui.RADIUS_M).toFloat()
                        setColor(COLOR_CARD_BG)
                        setStroke(a.dp(1), 0x1EFFFFFF)
                    }
                    setOnClickListener { v ->
                        v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        Playback.playQueue(a, recentQueue, idx, openScreen = true)
                        dlg.dismiss()
                    }
                }
                val playBadge = TextView(a).apply {
                    text = "▶"
                    textSize = 11f
                    setTextColor(COLOR_TEXT_PRIMARY)
                    gravity = Gravity.CENTER
                    background = neonGradientBg(a.dp(12).toFloat())
                }
                row.addView(playBadge, LinearLayout.LayoutParams(a.dp(32), a.dp(32)).apply {
                    marginEnd = a.dp(11)
                })

                val infoCol = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
                infoCol.addView(TextView(a).apply {
                    text = track.title
                    textSize = 14f
                    setTextColor(COLOR_TEXT_PRIMARY)
                    typeface = fontSemi
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                infoCol.addView(TextView(a).apply {
                    text = track.artist.ifBlank { "Неизвестный исполнитель" }
                    textSize = 12f
                    setTextColor(COLOR_TEXT_MUTED)
                    typeface = fontReg
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                row.addView(infoCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

                val dur = formatDuration(track.durationSec)
                if (dur.isNotEmpty()) {
                    row.addView(TextView(a).apply {
                        text = dur
                        textSize = 12f
                        setTextColor(COLOR_TEXT_MUTED)
                        typeface = fontMed
                        setPadding(a.dp(8), 0, 0, 0)
                    })
                }
                content.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = a.dp(7)
                })
            }
        }

        // 8. Теги настроения / музыкальные теги
        val chips = ArrayList<Pair<String, Int>>()
        moodCounts.entries.sortedByDescending { it.value }.forEach { (mt, cnt) ->
            chips += "${mt.label} · $cnt" to mt.color
        }
        topTags.forEach { tag ->
            chips += "#$tag" to COLOR_GRAD_START
        }
        if (chips.isNotEmpty()) {
            content.addView(TextView(a).apply {
                text = "Отпечаток настроения"
                textSize = 15.5f
                setTextColor(COLOR_TEXT_PRIMARY)
                typeface = fontSemi
                setPadding(a.dp(2), a.dp(10), 0, a.dp(8))
            })
            val tagGroup = com.google.android.material.chip.ChipGroup(a).apply {
                isSingleLine = false
                chipSpacingHorizontal = a.dp(8)
                chipSpacingVertical = a.dp(8)
            }
            chips.take(8).forEach { (label, color) ->
                tagGroup.addView(TextView(a).apply {
                    text = label
                    textSize = 12.5f
                    setTextColor(COLOR_TEXT_PRIMARY)
                    typeface = fontMed
                    setPadding(a.dp(12), a.dp(7), a.dp(12), a.dp(7))
                    background = GradientDrawable().apply {
                        cornerRadius = a.dp(Ui.RADIUS_M).toFloat()
                        setColor(ColorUtils.setAlphaComponent(color, 56))
                        setStroke(a.dp(1), ColorUtils.setAlphaComponent(color, 130))
                    }
                }, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            content.addView(tagGroup, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        val maxH = (a.resources.displayMetrics.heightPixels * 0.76f).toInt()
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxH))

        dlg.setContentView(root)
        dlg.makeGlassSheet(root) {
            val sheet = dlg.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            if (sheet != null) {
                val bh = BottomSheetBehavior.from(sheet)
                bh.state = BottomSheetBehavior.STATE_EXPANDED
                bh.skipCollapsed = true
            }
        }
        dlg.show()
    }

    private fun renderShareCard(
        a: Activity,
        dna: TasteDna,
        topTags: List<String>,
    ): File {
        val w = 1080
        val h = 1350
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w.toFloat(), h.toFloat(),
                intArrayOf(0xFF0E0B1A.toInt(), 0xFF1F1238.toInt(), 0xFF2E1030.toInt()),
                null,
                Shader.TileMode.CLAMP,
            )
        }
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bg)

        val pBrand = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFB896FF.toInt()
            textSize = 30f
            letterSpacing = 0.2f
            typeface = Typeface.DEFAULT_BOLD
        }
        val pTitle = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 68f; typeface = Typeface.DEFAULT_BOLD }
        val pSub = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xC8F8F7FC.toInt(); textSize = 34f }
        val pSec = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFD9B8FF.toInt(); textSize = 44f; typeface = Typeface.DEFAULT_BOLD }
        val pItem = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 38f; typeface = Typeface.DEFAULT_BOLD }
        val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x20FFFFFF }

        c.drawText("SOUNDAURA · МУЗЫКАЛЬНАЯ ДНК", 80f, 120f, pBrand)
        c.drawText(dna.archetype, 80f, 208f, pTitle)
        val bpmDisp = if (dna.avgBpm > 0) "${dna.avgBpm} BPM" else "~${estimatedBpmFromGenres(dna.genres)} BPM"
        c.drawText(
            String.format(Locale.US, "%.1f ч  ·  %d ♥  ·  %s  ·  %d%% разн.", dna.totalHours, dna.totalFavorites, bpmDisp, dna.diversityPercent),
            80f,
            274f,
            pSub,
        )

        // Топ-3 жанра
        c.drawRoundRect(RectF(72f, 326f, w - 72f, 646f), 36f, 36f, cardPaint)
        c.drawText("Жанры и звучание", 116f, 400f, pSec)
        dna.genres.take(3).forEachIndexed { idx, g ->
            val y = 474f + idx * 72f
            c.drawText(g.name, 116f, y, pItem)
            c.drawText("${g.percent}%", w - 210f, y, pSec)
        }

        // Топ-5 исполнителей
        c.drawRoundRect(RectF(72f, 678f, w - 72f, 1140f), 36f, 36f, cardPaint)
        c.drawText("Топ исполнителей", 116f, 750f, pSec)
        dna.topArtists.forEachIndexed { idx, artist ->
            val y = 824f + idx * 70f
            c.drawText("${idx + 1}. ${artist.name}", 116f, y, pItem)
            c.drawText("${artist.percent}%", w - 210f, y, pSub)
        }

        if (topTags.isNotEmpty()) {
            c.drawText(
                topTags.joinToString("  ") { "#$it" },
                80f,
                1215f,
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = 0xFFE9DDFF.toInt()
                    textSize = 34f
                    typeface = Typeface.DEFAULT_BOLD
                },
            )
        }
        c.drawText("SoundAura · Бесконечная музыка", 80f, 1285f, pSub)

        val dir = File(a.cacheDir, "share/cards").apply { mkdirs() }
        val out = File(dir, "taste_map.png")
        out.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 95, it) }
        bmp.recycle()
        return out
    }
}
