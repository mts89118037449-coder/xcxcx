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

    // Единая палитра AuraDesign (без legacy Ui.*)
    private const val COLOR_TEXT_PRIMARY = AuraDesign.TEXT_PRIMARY
    private const val COLOR_TEXT_MUTED = AuraDesign.TEXT_SECONDARY
    private const val COLOR_GRAD_START = AuraDesign.FALLBACK_ACCENT
    private const val COLOR_GRAD_END = AuraDesign.FALLBACK_ACCENT_2
    private const val COLOR_CARD_BG = AuraDesign.SURFACE_GLASS
    private const val COLOR_CARD_STROKE = AuraDesign.STROKE_SUBTLE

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
            val prev = artistDisplay[norm]
            artistDisplay[norm] = if (prev == null) main else Library.pickArtistDisplayName(listOf(prev, main))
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
        if (a.isFinishing || a.isDestroyed) return
        val fontBold = ResourcesCompat.getFont(a, R.font.onest_bold)
        val fontSemi = ResourcesCompat.getFont(a, R.font.onest_semibold)
        val fontMed = ResourcesCompat.getFont(a, R.font.onest_medium)
        val fontReg = ResourcesCompat.getFont(a, R.font.onest_regular)
        val accent = AuraDesign.accent(a)
        val accent2 = AuraDesign.accent2(a)

        val (dlg, shellContent) = AuraDesign.sheetShell(
            a = a,
            title = "Карта вкуса",
            subtitle = "Живая музыкальная ДНК по истории и лайкам",
            expandImmediately = true,
        )

        val midnight = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 0)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        val weekStarts = (0..6).map { back ->
            (midnight.clone() as java.util.Calendar).apply { add(java.util.Calendar.DAY_OF_YEAR, -back) }.timeInMillis
        }
        val tagsSnapshot = runCatching { Tags.backup() }.getOrNull()
        val tagsLookup: (Track) -> Pair<Int, Float>? = { t ->
            val obj = tagsSnapshot?.optJSONObject(Library.key(t))
            if (obj == null) null else {
                val bpm = obj.optInt("bpm", 0)
                val bass = if (obj.has("bass")) obj.optDouble("bass", 0.0).toFloat() else 0f
                if (bpm > 0 || bass > 0f) Pair(bpm, bass) else null
            }
        }

        // Периоды (без каких-либо кнопок сброса алгоритма/вкуса!).
        val periods = listOf("7 дней" to 7, "30 дней" to 30, "Всё время" to 3650)
        var selectedPeriod = 0

        val periodBar = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(a.dp(3), a.dp(3), a.dp(3), a.dp(3))
            background = AuraDesign.glassCard(a, AuraDesign.RADIUS_PILL, AuraDesign.SURFACE_GLASS, AuraDesign.STROKE_SUBTLE, 1f)
        }
        val periodViews = mutableListOf<TextView>()
        val body = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(a).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(body)
        }

        // Секция рендера под выбранный период.
        var lastDna: TasteDna? = null
        var lastTags: List<String> = emptyList()
        var lastFavs: List<Track> = emptyList()
        var lastHist: List<Track> = emptyList()

        fun renderPeriod(periodIdx: Int) {
            selectedPeriod = periodIdx
            periodViews.forEachIndexed { i, tv ->
                val on = i == periodIdx
                tv.setTextColor(if (on) Color.WHITE else AuraDesign.TEXT_SECONDARY)
                tv.background = if (on) {
                    AuraDesign.glassCard(
                        a,
                        AuraDesign.RADIUS_PILL,
                        ColorUtils.setAlphaComponent(accent, 0x70),
                        ColorUtils.setAlphaComponent(AuraDesign.ACCENT_LAVENDER, 0xAA),
                        1f,
                    )
                } else null
            }
            val days = periods[periodIdx].second
            val now = System.currentTimeMillis()
            val since = if (days >= 3650) 0L else now - days * 86_400_000L
            val histEntries = History.all.filter { it.kind == Kind.MUSIC && it.time >= since }.sortedByDescending { it.time }
            val histTracks = histEntries.map { it.track }.filterNot { Taste.disliked(it) }
            val recentKeys = histTracks.map(Library::key).toHashSet()
            val favs = if (days >= 3650) Library.favorites.take(120)
            else Library.favorites.filterIndexed { i, t -> i < 16 || Library.key(t) in recentKeys }.take(48)

            val hours = if (periodIdx == 0) SoundDesk.weeklyMs(a) / 3600000.0
            else histTracks.sumOf { if (it.durationSec > 0) it.durationSec.toLong() else 200L } / 3600.0
            val dna = analyzeDna(favs, histTracks, tagsLookup).copy(totalHours = hours)
            val topTags = runCatching {
                (histTracks + favs).flatMap { Tags.of(it) }.groupingBy { it }.eachCount().entries
                    .filter { it.key !in setOf("русский", "иностранный", "без цензуры") }
                    .sortedByDescending { it.value }.take(6).map { it.key }
            }.getOrDefault(emptyList())

            lastDna = dna
            lastTags = topTags
            lastFavs = favs
            lastHist = histTracks

            body.removeAllViews()

            // 1) Светящееся кольцо музыкальной ДНК (анимация 450 мс) + архетип в центре.
            val radarCard = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(a.dp(16), a.dp(18), a.dp(16), a.dp(16))
                background = AuraDesign.glassCard(a, AuraDesign.RADIUS_CARD, AuraDesign.SURFACE_ELEVATED, AuraDesign.STROKE_SUBTLE, 1f)
            }
            radarCard.addView(
                TasteRadarView(a, dna.genres.mapIndexed { idx, g ->
                    g.copy(colorStart = AuraDesign.coverTone(a, idx), colorEnd = AuraDesign.coverTone(a, idx + 1))
                }, dna.archetype, fontBold, fontMed),
                LinearLayout.LayoutParams(a.dp(248), a.dp(248)),
            )
            radarCard.addView(TextView(a).apply {
                text = dna.archetypeDesc
                textSize = 14f
                setTextColor(AuraDesign.TEXT_SECONDARY)
                typeface = fontReg
                gravity = Gravity.CENTER
                setPadding(a.dp(8), a.dp(8), a.dp(8), 0)
            })
            body.addView(radarCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = a.dp(12) })

            // 2) Bento-ряд из 3 крупных контрастных карточек (22sp bold / 13sp #D2CCE0).
            val bento = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
            val bpmVal = if (dna.avgBpm > 0) "${dna.avgBpm}" else "~${estimatedBpmFromGenres(dna.genres)}"
            val bentoItems = listOf(
                Triple(String.format(Locale.US, "%.1f ч", dna.totalHours), "Прослушано", AuraDesign.readableAccent(a)),
                Triple(bpmVal, "Средний BPM", AuraDesign.ensureReadableOnBg(ColorUtils.blendARGB(accent2, Color.WHITE, 0.40f))),
                Triple("${dna.diversityPercent}%", "Разнообразие", AuraDesign.ensureReadableOnBg(ColorUtils.blendARGB(AuraDesign.coverTone(a, 3), Color.WHITE, 0.45f))),
            )
            bentoItems.forEachIndexed { idx, (value, label, col) ->
                val tile = LinearLayout(a).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setPadding(a.dp(8), a.dp(14), a.dp(8), a.dp(14))
                    background = AuraDesign.glassCard(a, 18, AuraDesign.SURFACE_GLASS, AuraDesign.STROKE_SUBTLE, 1f)
                    addView(TextView(a).apply {
                        text = value
                        textSize = 22f
                        setTextColor(col)
                        typeface = fontBold
                        maxLines = 1
                    })
                    addView(TextView(a).apply {
                        text = label
                        textSize = 13f
                        setTextColor(AuraDesign.TEXT_SECONDARY)
                        typeface = fontMed
                        maxLines = 1
                        setPadding(0, a.dp(4), 0, 0)
                    })
                }
                bento.addView(tile, LinearLayout.LayoutParams(0, -2, 1f).apply { if (idx > 0) marginStart = a.dp(8) })
            }
            body.addView(bento, LinearLayout.LayoutParams(-1, -2).apply { topMargin = a.dp(12) })

            // 3) Пульс активности за 7 дней: скруглённые градиентные столбики + кривая тренда + подписи.
            val plays = Taste.weeklyPlays()
            val weekCounts = if (plays.isNotEmpty()) weekStarts.map { plays[Taste.dayKey(it)] ?: 0 }.reversed()
            else weekStarts.mapIndexed { i, start ->
                History.all.count { it.kind == Kind.MUSIC && it.time >= start && (i == 0 || it.time < weekStarts[i - 1]) }
            }.reversed()
            val dayFmt = java.text.SimpleDateFormat("EE", Locale("ru"))
            val dayLabels = weekStarts.reversed().map { dayFmt.format(java.util.Date(it)).replaceFirstChar(Char::uppercase) }

            body.addView(AuraDesign.sectionTitle(a, "Пульс недели"))
            val pulseCard = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(a.dp(14), a.dp(14), a.dp(14), a.dp(10))
                background = AuraDesign.glassCard(a, AuraDesign.RADIUS_CARD, AuraDesign.SURFACE_GLASS, AuraDesign.STROKE_SUBTLE, 1f)
            }
            pulseCard.addView(
                WeeklyPulseChartView(a, weekCounts, dayLabels, accent, accent2, fontMed, fontSemi),
                LinearLayout.LayoutParams(-1, a.dp(132)),
            )
            body.addView(pulseCard)

            // 4) Интерактивные строки жанров (тап запускает микс по жанру).
            body.addView(AuraDesign.sectionTitle(a, "Жанры и звучание"))
            val genreGroup = AuraDesign.groupContainer(a)
            val activeGenres = dna.genres.filter { it.percent > 0 }.ifEmpty { dna.genres.take(3) }
            activeGenres.forEachIndexed { idx, g ->
                val row = LinearLayout(a).apply {
                    orientation = LinearLayout.VERTICAL
                    minimumHeight = a.dp(56)
                    setPadding(a.dp(14), a.dp(10), a.dp(14), a.dp(10))
                    isClickable = true
                    isFocusable = true
                    background = AuraDesign.rowRipple(a, AuraDesign.RADIUS_ROW)
                    setOnClickListener {
                        it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        val matching = (favs + histTracks).distinctBy(Library::key)
                            .filter { tr -> GENRE_SPECS.getOrNull(classifyGenreIndex(tr, tagsLookup(tr)))?.name == g.name }
                        val pool = matching.ifEmpty { buildDnaMix(favs, histTracks) }
                        if (pool.isEmpty()) snack("Пока мало треков для микса «${g.name}»")
                        else {
                            Playback.playQueue(a, pool.map { tr -> Playback.QItem(tr, Library.localFor(tr)) }, 0, openScreen = true)
                            dlg.dismiss()
                        }
                    }
                    val topLine = LinearLayout(a).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    topLine.addView(TextView(a).apply {
                        text = g.name
                        textSize = 15.5f
                        setTextColor(AuraDesign.TEXT_PRIMARY)
                        typeface = fontSemi
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                    topLine.addView(TextView(a).apply {
                        text = "${g.percent}%  ›"
                        textSize = 14f
                        setTextColor(AuraDesign.readableAccent(a))
                        typeface = fontSemi
                    })
                    addView(topLine)
                    val trackBg = LinearLayout(a).apply {
                        orientation = LinearLayout.HORIZONTAL
                        background = AuraDesign.glassCard(a, 6, 0x20FFFFFF, Color.TRANSPARENT, 0f)
                    }
                    val frac = (g.percent / 100f).coerceIn(if (g.percent > 0) 0.08f else 0.02f, 1f)
                    val gStart = AuraDesign.coverTone(a, idx)
                    val gEnd = AuraDesign.coverTone(a, idx + 1)
                    trackBg.addView(View(a).apply {
                        background = neonGradientBg(a.dp(6).toFloat(), gStart, gEnd)
                    }, LinearLayout.LayoutParams(0, a.dp(6), frac))
                    if (frac < 1f) trackBg.addView(View(a), LinearLayout.LayoutParams(0, a.dp(6), 1f - frac))
                    addView(trackBg, LinearLayout.LayoutParams(-1, a.dp(6)).apply { topMargin = a.dp(8) })
                }
                genreGroup.addView(row)
                if (idx < activeGenres.lastIndex) genreGroup.addView(AuraDesign.divider(a, 14))
            }
            body.addView(genreGroup)

            // 5) Топ-5 исполнителей (тап открывает страницу артиста / запускает радио).
            if (dna.topArtists.isNotEmpty()) {
                body.addView(AuraDesign.sectionTitle(a, "Топ-5 исполнителей"))
                val artistGroup = AuraDesign.groupContainer(a)
                val maxCnt = dna.topArtists.first().count.coerceAtLeast(1)
                dna.topArtists.forEachIndexed { idx, artist ->
                    val row = LinearLayout(a).apply {
                        orientation = LinearLayout.VERTICAL
                        minimumHeight = a.dp(56)
                        setPadding(a.dp(14), a.dp(10), a.dp(14), a.dp(10))
                        isClickable = true
                        isFocusable = true
                        background = AuraDesign.rowRipple(a, AuraDesign.RADIUS_ROW)
                        setOnClickListener {
                            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            dlg.dismiss()
                            Rows.openArtist(a, artist.name)
                        }
                        val line = LinearLayout(a).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                        }
                        line.addView(TextView(a).apply {
                            text = "${idx + 1}.  ${artist.name}"
                            textSize = 15.5f
                            setTextColor(AuraDesign.TEXT_PRIMARY)
                            typeface = fontSemi
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                        }, LinearLayout.LayoutParams(0, -2, 1f))
                        line.addView(TextView(a).apply {
                            text = "${artist.percent}% · ${artist.count} тр.  ›"
                            textSize = 13f
                            setTextColor(AuraDesign.TEXT_SECONDARY)
                            typeface = fontMed
                        })
                        addView(line)
                        val barWrap = LinearLayout(a).apply {
                            orientation = LinearLayout.HORIZONTAL
                            background = AuraDesign.glassCard(a, 6, 0x20FFFFFF, Color.TRANSPARENT, 0f)
                        }
                        val frac = (artist.count.toFloat() / maxCnt).coerceIn(0.10f, 1f)
                        barWrap.addView(View(a).apply {
                            background = neonGradientBg(a.dp(6).toFloat(), accent, accent2)
                        }, LinearLayout.LayoutParams(0, a.dp(5), frac))
                        if (frac < 1f) barWrap.addView(View(a), LinearLayout.LayoutParams(0, a.dp(5), 1f - frac))
                        addView(barWrap, LinearLayout.LayoutParams(-1, a.dp(5)).apply { topMargin = a.dp(7) })
                    }
                    artistGroup.addView(row)
                    if (idx < dna.topArtists.lastIndex) artistGroup.addView(AuraDesign.divider(a, 14))
                }
                body.addView(artistGroup)
            }

            // 6) Созвездие связей исполнителей (улучшенный контраст).
            if (histTracks.map { Library.mainArtist(it.artist) }.filter { it.isNotBlank() }.distinct().size >= 2) {
                body.addView(AuraDesign.sectionTitle(a, "Связи исполнителей"))
                val skyWrap = AuraDesign.groupContainer(a).apply {
                    setPadding(a.dp(8), a.dp(8), a.dp(8), a.dp(8))
                    addView(ArtistSky(a, histTracks), LinearLayout.LayoutParams(-1, a.dp(276)))
                }
                body.addView(skyWrap)
            }

            if (topTags.isNotEmpty()) {
                body.addView(TextView(a).apply {
                    text = topTags.joinToString("   ") { "#$it" }
                    textSize = 13.5f
                    setTextColor(AuraDesign.readableAccent(a))
                    typeface = fontMed
                    setPadding(a.dp(4), a.dp(14), a.dp(4), a.dp(8))
                })
            }
        }

        periods.forEachIndexed { idx, (label, _) ->
            val tv = TextView(a).apply {
                text = label
                textSize = 13.5f
                typeface = fontSemi
                gravity = Gravity.CENTER
                minHeight = a.dp(44)
                setPadding(a.dp(8), a.dp(6), a.dp(8), a.dp(6))
                isClickable = true
                isFocusable = true
                setOnClickListener { renderPeriod(idx) }
            }
            periodViews += tv
            periodBar.addView(tv, LinearLayout.LayoutParams(0, -2, 1f))
        }
        shellContent.addView(periodBar, LinearLayout.LayoutParams(-1, -2))

        val maxH = (a.resources.displayMetrics.heightPixels * 0.60f).toInt()
        shellContent.addView(scroll, LinearLayout.LayoutParams(-1, maxH).apply { topMargin = a.dp(4) })

        // Две чистые кнопки внизу (кнопок сброса вкуса/алгоритма нет).
        val actions = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        actions.addView(
            AuraDesign.primaryButton(a, "Слушать микс по моей ДНК", R.drawable.ic_play_arrow) {
                val mix = buildDnaMix(lastFavs, lastHist)
                if (mix.isEmpty()) snack("Добавьте любимые треки, чтобы запустить микс ДНК")
                else {
                    Playback.playQueue(a, mix.map { Playback.QItem(it, Library.localFor(it)) }, 0, openScreen = true)
                    dlg.dismiss()
                }
            },
            LinearLayout.LayoutParams(-1, -2),
        )
        actions.addView(
            AuraDesign.pillButton(a, "Поделиться карточкой", R.drawable.ic_share) {
                val snap = lastDna ?: return@pillButton
                runCatching {
                    val file = renderShareCard(a, snap, lastTags)
                    val uri = FileProvider.getUriForFile(a, a.packageName + ".files", file)
                    val intent = Intent(Intent.ACTION_SEND)
                        .setType("image/png")
                        .putExtra(Intent.EXTRA_STREAM, uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    a.startActivity(Intent.createChooser(intent, "Поделиться картой вкуса"))
                }.onFailure { snack("Не удалось создать карточку") }
            },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = a.dp(8) },
        )
        shellContent.addView(actions, LinearLayout.LayoutParams(-1, -2).apply { topMargin = a.dp(12) })

        renderPeriod(selectedPeriod)
        dlg.show()
    }

    /** Светящееся многосегментное кольцо музыкальной ДНК с плавной 450мс анимацией. */
    private class TasteRadarView(
        ctx: android.content.Context,
        genres: List<GenreShare>,
        private val archetype: String,
        fontBold: Typeface?,
        fontMed: Typeface?,
    ) : View(ctx) {
        private val segs = genres.filter { it.percent > 0 }.ifEmpty {
            listOf(GenreShare("Ваш вкус", 100, 1, AuraDesign.FALLBACK_ACCENT, AuraDesign.FALLBACK_ACCENT_2))
        }
        private var sweepProgress = 0f
        private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = ctx.dp(14).toFloat()
        }
        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = ctx.dp(24).toFloat()
        }
        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = ctx.dp(14).toFloat()
            color = 0x1EFFFFFF
        }
        private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AuraDesign.TEXT_SECONDARY
            textSize = 12f * resources.displayMetrics.scaledDensity
            textAlign = Paint.Align.CENTER
            typeface = fontMed
        }
        private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AuraDesign.TEXT_PRIMARY
            textSize = 15.5f * resources.displayMetrics.scaledDensity
            textAlign = Paint.Align.CENTER
            typeface = fontBold
        }
        private val rect = RectF()
        private var anim: android.animation.ValueAnimator? = null

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            anim?.cancel()
            anim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 450L
                interpolator = android.view.animation.DecelerateInterpolator(2f)
                addUpdateListener { sweepProgress = it.animatedValue as Float; invalidate() }
                start()
            }
        }

        override fun onDetachedFromWindow() {
            anim?.cancel()
            anim = null
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            val pad = context.dp(24).toFloat()
            val side = minOf(width, height).toFloat() - pad * 2f
            val left = (width - side) / 2f
            val top = (height - side) / 2f
            rect.set(left, top, left + side, top + side)

            canvas.drawArc(rect, 0f, 360f, false, trackPaint)
            val totalPct = segs.sumOf { it.percent }.coerceAtLeast(1).toFloat()
            var start = -90f
            val gap = if (segs.size > 1) 7f else 0f
            for (g in segs) {
                val rawSweep = (g.percent / totalPct) * 360f * sweepProgress
                val drawSweep = (rawSweep - gap).coerceAtLeast(2f)
                glowPaint.color = ColorUtils.setAlphaComponent(g.colorStart, 0x30)
                canvas.drawArc(rect, start + gap / 2f, drawSweep, false, glowPaint)
                arcPaint.color = ColorUtils.blendARGB(g.colorStart, g.colorEnd, 0.45f)
                canvas.drawArc(rect, start + gap / 2f, drawSweep, false, arcPaint)
                start += rawSweep
            }

            val cx = width / 2f
            val cy = height / 2f
            val words = archetype.trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }
            if (words.size >= 2 && archetype.length > 12) {
                val mid = (words.size + 1) / 2
                val line1 = words.take(mid).joinToString(" ")
                val line2 = words.drop(mid).joinToString(" ")
                canvas.drawText("АРХЕТИП", cx, cy - context.dp(24), labelPaint)
                canvas.drawText(line1, cx, cy + context.dp(2), titlePaint)
                canvas.drawText(line2, cx, cy + context.dp(22), titlePaint)
            } else {
                canvas.drawText("АРХЕТИП", cx, cy - context.dp(14), labelPaint)
                canvas.drawText(archetype, cx, cy + context.dp(12), titlePaint)
            }
        }
    }

    /** График пульса недели: скруглённые градиентные столбики, плавная линия тренда и счётчики. */
    private class WeeklyPulseChartView(
        ctx: android.content.Context,
        private val counts: List<Int>,
        private val labels: List<String>,
        private val accent: Int,
        private val accent2: Int,
        fontMed: Typeface?,
        fontSemi: Typeface?,
    ) : View(ctx) {
        private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val trendPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = ctx.dp(2).toFloat()
            strokeCap = Paint.Cap.ROUND
            color = AuraDesign.ACCENT_LAVENDER
        }
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AuraDesign.TEXT_SECONDARY
            textSize = 12f * resources.displayMetrics.scaledDensity
            textAlign = Paint.Align.CENTER
            typeface = fontMed
        }
        private val countPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AuraDesign.TEXT_PRIMARY
            textSize = 12f * resources.displayMetrics.scaledDensity
            textAlign = Paint.Align.CENTER
            typeface = fontSemi
        }

        override fun onDraw(canvas: Canvas) {
            val n = counts.size.coerceAtLeast(1)
            val slotW = width.toFloat() / n
            val barW = (slotW * 0.44f).coerceAtMost(context.dp(26).toFloat())
            val topPad = context.dp(22).toFloat()
            val bottomPad = context.dp(26).toFloat()
            val chartH = (height - topPad - bottomPad).coerceAtLeast(context.dp(20).toFloat())
            val maxVal = (counts.maxOrNull() ?: 0).coerceAtLeast(1)
            val path = android.graphics.Path()

            for (i in 0 until n) {
                val c = counts.getOrElse(i) { 0 }
                val cx = slotW * (i + 0.5f)
                val barH = if (c == 0) context.dp(6).toFloat() else (chartH * c / maxVal).coerceAtLeast(context.dp(12).toFloat())
                val barTop = topPad + chartH - barH
                val barBottom = topPad + chartH
                barPaint.shader = LinearGradient(
                    0f, barTop, 0f, barBottom,
                    intArrayOf(if (i == n - 1) accent2 else AuraDesign.ACCENT_LAVENDER, if (c == 0) 0x26FFFFFF else accent),
                    null,
                    Shader.TileMode.CLAMP,
                )
                canvas.drawRoundRect(RectF(cx - barW / 2f, barTop, cx + barW / 2f, barBottom), barW / 2f, barW / 2f, barPaint)
                canvas.drawText(labels.getOrElse(i) { "" }, cx, height - context.dp(6).toFloat(), labelPaint)
                if (c > 0) canvas.drawText(c.toString(), cx, barTop - context.dp(6).toFloat(), countPaint)
                if (i == 0) path.moveTo(cx, barTop) else path.lineTo(cx, barTop)
            }
            if (counts.any { it > 0 }) {
                canvas.drawPath(path, trendPaint)
                for (i in 0 until n) {
                    val c = counts.getOrElse(i) { 0 }
                    if (c <= 0) continue
                    val cx = slotW * (i + 0.5f)
                    val barH = (chartH * c / maxVal).coerceAtLeast(context.dp(12).toFloat())
                    canvas.drawCircle(cx, topPad + chartH - barH, context.dp(3).toFloat(), dotPaint)
                }
            }
        }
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
        val accent = AuraDesign.accent(a)
        val accent2 = AuraDesign.accent2(a)
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w.toFloat(), h.toFloat(),
                intArrayOf(AuraDesign.BG_DEEP, ColorUtils.blendARGB(AuraDesign.BG_DEEP, accent, 0.35f), ColorUtils.blendARGB(AuraDesign.BG_DEEP, accent2, 0.25f)),
                null,
                Shader.TileMode.CLAMP,
            )
        }
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bg)

        val fontBold = ResourcesCompat.getFont(a, R.font.onest_bold) ?: Typeface.DEFAULT_BOLD
        val fontReg = ResourcesCompat.getFont(a, R.font.onest_regular) ?: Typeface.DEFAULT
        val pBrand = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = AuraDesign.ACCENT_LAVENDER; textSize = 30f; letterSpacing = 0.2f; typeface = fontBold }
        val pTitle = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = AuraDesign.TEXT_PRIMARY; textSize = 68f; typeface = fontBold }
        val pSub = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = AuraDesign.TEXT_SECONDARY; textSize = 34f; typeface = fontReg }
        val pSec = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = AuraDesign.ACCENT_LAVENDER; textSize = 44f; typeface = fontBold }
        val pItem = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = AuraDesign.TEXT_PRIMARY; textSize = 38f; typeface = fontBold }
        val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = AuraDesign.SURFACE_GLASS }

        c.drawText("SOUNDAURA · КАРТА ВКУСА", 80f, 120f, pBrand)
        c.drawText(dna.archetype, 80f, 208f, pTitle)
        val bpmDisp = if (dna.avgBpm > 0) "${dna.avgBpm} BPM" else "~${estimatedBpmFromGenres(dna.genres)} BPM"
        c.drawText(
            String.format(Locale.US, "%.1f ч  ·  %d ♥  ·  %s  ·  %d%% разн.", dna.totalHours, dna.totalFavorites, bpmDisp, dna.diversityPercent),
            80f, 274f, pSub,
        )

        c.drawRoundRect(RectF(72f, 326f, w - 72f, 646f), 40f, 40f, cardPaint)
        c.drawText("Жанры и звучание", 116f, 400f, pSec)
        dna.genres.take(3).forEachIndexed { idx, g ->
            val y = 474f + idx * 72f
            c.drawText(g.name, 116f, y, pItem)
            c.drawText("${g.percent}%", w - 210f, y, pSec)
        }

        c.drawRoundRect(RectF(72f, 678f, w - 72f, 1140f), 40f, 40f, cardPaint)
        c.drawText("Топ исполнителей", 116f, 750f, pSec)
        dna.topArtists.forEachIndexed { idx, artist ->
            val y = 824f + idx * 70f
            c.drawText("${idx + 1}. ${artist.name}", 116f, y, pItem)
            c.drawText("${artist.percent}%", w - 210f, y, pSub)
        }

        if (topTags.isNotEmpty()) {
            c.drawText(topTags.joinToString("  ") { "#$it" }, 80f, 1215f, pSec.apply { textSize = 34f })
        }
        c.drawText("SoundAura · Бесконечная музыка", 80f, 1285f, pSub)

        val dir = File(a.cacheDir, "share/cards").apply { mkdirs() }
        val out = File(dir, "taste_map.png")
        out.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 95, it) }
        bmp.recycle()
        return out
    }
}

