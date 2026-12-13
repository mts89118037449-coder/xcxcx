package com.zagruzchik.app

import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Честное описание качества аудиопотока (кодек, битрейт, частота, разрядность, lossless).
 */
data class StreamQuality(
    val codec: String,
    val bitrateKbps: Int,
    val sampleRateHz: Int = 44100,
    val bitDepth: Int = 16,
    val lossless: Boolean = false,
)

/**
 * Профиль выбора потока:
 * - [PLAYBACK_FAST]: приоритет точности совпадения + стабильное хорошее качество (>= 192 kbps).
 * - [DOWNLOAD_BEST]: среди точных совпадений (matchScore >= 65) вознаграждает lossless / 320 kbps / Opus 256.
 */
enum class ResolutionProfile {
    PLAYBACK_FAST,
    DOWNLOAD_BEST,
}

/**
 * Audio Engine 2.0 — точное сопоставление кандидатов, защита от slowed/reverb/flip/remix/live-ловушек
 * и честная оценка качества потока.
 */
object TrackMatcher {
    private val NON_ALNUM_RE = Regex("""[^\p{L}\p{N}]+""")
    private val BRACKETS_RE = Regex("""\s*[(\[].*?[)\]]""")
    private val FEAT_TAIL_RE = Regex("""\s+(?:feat|ft)\.?\s.*$""", RegexOption.IGNORE_CASE)
    private val ARTIST_NOISE_RE = Regex("""\b(?:topic|vevo|official|music|records|feat|ft|and|x)\b""", RegexOption.IGNORE_CASE)
    private val TITLE_NOISE_TOKENS = setOf(
        "official", "audio", "video", "lyrics", "lyric", "visualizer", "hd", "hq",
        "4k", "mv", "explicit", "original", "mix", "single", "version", "album",
        "премьера", "трека", "клип", "лирик", "видео",
    )

    private val VERSION_TAG_PATTERNS: List<Pair<String, Regex>> = listOf(
        "sped up" to Regex("""(?:^|\s)(?:ускоренная|ускорено|ускоренный|ускоренная версия|спидап)(?:\s|$)"""),
        "slowed" to Regex("""(?:^|\s)(?:замедленная|замедлено|замедленный)(?:\s|$)"""),
        "acoustic" to Regex("""(?:^|\s)(?:акустика|акустическая|акустический)(?:\s|$)"""),
        "live" to Regex("""(?:^|\s)(?:лайв|живое выступление)(?:\s|$)"""),
        "sped up" to Regex("""(?:^|\s)sped\s+up(?:\s|$)"""),
        "speed up" to Regex("""(?:^|\s)speed\s*up(?:\s|$)"""),
        "live" to Regex("""(?:^|\s)live(?:\s|$)"""),
        "remix" to Regex("""(?:^|\s)(?:remix|rmx)(?:\s|$)"""),
        "flip" to Regex("""(?:^|\s)flip(?:\s|$)"""),
        "slowed" to Regex("""(?:^|\s)slowed(?:\s|$)"""),
        "reverb" to Regex("""(?:^|\s)reverb(?:\s|$)"""),
        "nightcore" to Regex("""(?:^|\s)nightcore(?:\s|$)"""),
        "cover" to Regex("""(?:^|\s)cover(?:\s|$)"""),
        "karaoke" to Regex("""(?:^|\s)karaoke(?:\s|$)"""),
        "instrumental" to Regex("""(?:^|\s)instrumental(?:\s|$)"""),
        "8d" to Regex("""(?:^|\s)8d(?:\s|$)"""),
        "acoustic" to Regex("""(?:^|\s)acoustic(?:\s|$)"""),
        "mashup" to Regex("""(?:^|\s)mashup(?:\s|$)"""),
        "edit" to Regex("""(?:^|\s)(?:radio edit|short edit|обрезанная|отрывок|фрагмент|snippet|preview)(?:\s|$)"""),
        "sped up" to Regex("""(?:^|\s)(?:spedup|ускоренное)(?:\s|$)"""),
        "slowed" to Regex("""(?:^|\s)(?:замедленная версия|замедленное|slower)(?:\s|$)"""),
        "bootleg" to Regex("""(?:^|\s)bootleg(?:\s|$)"""),
        "tribute" to Regex("""(?:^|\s)tribute(?:\s|$)"""),
        "vip" to Regex("""(?:^|\s)vip(?:\s|$)"""),
        "концерт" to Regex("""(?:^|\s)концерт\p{L}*(?:\s|$)"""),
        "минус" to Regex("""(?:^|\s)минус\p{L}*(?:\s|$)"""),
        "караоке" to Regex("""(?:^|\s)караоке(?:\s|$)"""),
        "кавер" to Regex("""(?:^|\s)кавер\p{L}*(?:\s|$)"""),
        "ремикс" to Regex("""(?:^|\s)ремикс\p{L}*(?:\s|$)"""),
    )

    private val CANONICAL_TAG_MAP = mapOf(
        "speed up" to "sped up",
        "концерт" to "live",
        "минус" to "instrumental",
        "караоке" to "karaoke",
        "кавер" to "cover",
        "ремикс" to "remix",
    )

    private val SOURCE_BITRATE_RE = Regex("""\b(1411|1000|960|900|320|256|192|160|128|96|64)\b""")
    private val URL_BITRATE_RE = Regex("""(?:_|/|-)((?:320|256|192|160|128|96|64))(?:k|kbps)?(?:\.|_|-|/|\?|$)""")
    private val ITAG_RE = Regex("""[?&]itag=(\d+)""")

    private fun norm(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFKC)
            .lowercase()
            .replace('ё', 'е')
            .replace(NON_ALNUM_RE, " ")
            .trim()

    private fun normIsrc(isrc: String?): String? =
        isrc?.replace("-", "")?.replace(" ", "")?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }

    /**
     * Обнаруживает модификаторы версии (`live`, `remix`, `flip`, `slowed`, `reverb`, `sped up`,
     * `speed up`, `nightcore`, `cover`, `karaoke`, `instrumental`, `8d`, `acoustic`, `mashup`,
     * `bootleg`, `tribute`, `vip`, `концерт`, `минус`, `караоке`, `кавер`, `ремикс`).
     */
    internal fun extractVersionTags(text: String): Set<String> {
        if (text.isBlank()) return emptySet()
        val n = norm(text)
        if (n.isEmpty()) return emptySet()
        val found = LinkedHashSet<String>()
        for ((tag, regex) in VERSION_TAG_PATTERNS) {
            if (regex.containsMatchIn(n)) found += tag
        }
        return found
    }

    internal fun fullLength(expected:Int,actual:Int):Boolean =
        expected < 60 || actual <= 0 || actual >= expected - maxOf(12,expected/10)

    internal fun sameVersion(a: String, b: String): Boolean =
        canonicalTags(extractVersionTags(a)) == canonicalTags(extractVersionTags(b))

    private fun canonicalTags(tags: Set<String>): Set<String> =
        tags.mapTo(HashSet(tags.size)) { CANONICAL_TAG_MAP[it] ?: it }

    private fun titleTokens(title: String): Set<String> {
        val stripped = title
            .replace(BRACKETS_RE, " ")
            .replace(FEAT_TAIL_RE, "")
        val tokens = norm(stripped).split(' ').filter { it.isNotEmpty() && it !in TITLE_NOISE_TOKENS }
        if (tokens.isNotEmpty()) return tokens.toSet()
        return norm(title).split(' ').filter { it.isNotEmpty() }.toSet()
    }

    private fun artistTokens(artist: String): Set<String> {
        val cleaned = norm(artist.replace(ARTIST_NOISE_RE, " "))
        val tokens = cleaned.split(' ').filter { it.length > 1 }
        if (tokens.isNotEmpty()) return tokens.toSet()
        return norm(artist).split(' ').filter { it.isNotEmpty() }.toSet()
    }

    private fun tokenOverlap(wanted: Set<String>, candidate: Set<String>): Double {
        if (wanted.isEmpty() || candidate.isEmpty()) return 0.0
        var matched = 0
        for (w in wanted) {
            if (w in candidate || (w.length >= 4 && candidate.any { it.startsWith(w) || w.startsWith(it) })) {
                matched++
            }
        }
        val recall = matched.toDouble() / wanted.size
        val precision = matched.toDouble() / candidate.size
        return 0.72 * recall + 0.28 * precision
    }

    /**
     * Вычисляет оценку совпадения кандидата с искомым треком (0..100).
     *
     * - Точное совпадение непустого ISRC -> 100.
     * - Совпадение названия (0..55) + исполнителя (0..30).
     * - Длительность (если известны обе): <=6 с -> +15, 7..18 с -> +4, 19..40 с -> -22, >40 с -> -40.
     * - Несовпадение тегов версии (slowed/reverb/flip/remix/live/...) -> -38.
     */
    fun matchScore(
        wanted: Track,
        candTitle: String,
        candArtist: String,
        candDurSec: Int = 0,
        candIsrc: String? = null,
        wantedIsrc: String? = null,
    ): Int {
        val wIsrc = normIsrc(wantedIsrc) ?: normIsrc(wanted.isrc)
        val cIsrc = normIsrc(candIsrc)
        if (wIsrc != null && cIsrc != null && wIsrc == cIsrc) return 100

        val wantedTitleToks = titleTokens(wanted.title)
        val candDashSplit = candTitle.split(Regex("""\s+[-–—]\s+"""), limit = 2)
        val fullCandTitleToks = titleTokens(candTitle)
        val rightCandTitleToks = if (candDashSplit.size == 2) titleTokens(candDashSplit[1]) else emptySet()

        val titleRatio = maxOf(
            tokenOverlap(wantedTitleToks, fullCandTitleToks),
            if (rightCandTitleToks.isNotEmpty()) tokenOverlap(wantedTitleToks, rightCandTitleToks) else 0.0,
        )
        val titlePoints = (titleRatio * 55.0).roundToInt().coerceIn(0, 55)

        val wantedArtistToks = artistTokens(wanted.artist)
        val artistPoints = if (wantedArtistToks.isEmpty()) {
            15
        } else {
            val directRatio = tokenOverlap(wantedArtistToks, artistTokens(candArtist))
            val inTitleRatio = tokenOverlap(wantedArtistToks, artistTokens(candTitle))
            val directPts = (directRatio * 30.0).roundToInt().coerceIn(0, 30)
            val titlePts = (inTitleRatio * 24.0).roundToInt().coerceIn(0, 24)
            maxOf(directPts, titlePts)
        }

        val durationPoints = if (wanted.durationSec > 0 && candDurSec > 0) {
            val diff = abs(wanted.durationSec - candDurSec)
            when {
                diff <= 6 -> 15
                diff <= 18 -> 4
                diff <= 40 -> -22
                else -> -40
            }
        } else {
            0
        }

        val wantedTags = canonicalTags(extractVersionTags(wanted.title))
        val candTags = canonicalTags(extractVersionTags(candTitle))
        val versionPenalty = if (wantedTags != candTags) -38 else 0

        return (titlePoints + artistPoints + durationPoints + versionPenalty).coerceIn(0, 100)
    }

    /**
     * Честное определение кодека и битрейта по URL и метке источника.
     * Не ведётся на слово "lossless" в названии трека внутри URL.
     */
    fun parseQuality(url: String, source: String, bitrateHintKbps: Int = 0): StreamQuality {
        val u = url.lowercase()
        val pathOnly = u.substringBefore('?').substringBefore('#')
        val s = source.lowercase()

        val itag = ITAG_RE.find(u)?.groupValues?.get(1)?.toIntOrNull()
        val parsedBitrate = when {
            bitrateHintKbps > 0 -> bitrateHintKbps
            else -> SOURCE_BITRATE_RE.find(s)?.groupValues?.get(1)?.toIntOrNull()
                ?: URL_BITRATE_RE.find(u)?.groupValues?.get(1)?.toIntOrNull()
                ?: when (itag) {
                    251 -> 160
                    250 -> 70
                    249 -> 50
                    141 -> 256
                    140 -> 128
                    else -> 0
                }
        }

        val isFlac = Regex("""\bflac\b""").containsMatchIn(s) ||
            pathOnly.endsWith(".flac") ||
            u.contains("format=flac") ||
            u.contains("codec=flac") ||
            u.contains("mime=audio%2fflac") ||
            u.contains("mime=audio/flac")

        val isAlac = Regex("""\balac\b""").containsMatchIn(s) || pathOnly.endsWith(".alac")
        val isWav = Regex("""\bwav\b""").containsMatchIn(s) || pathOnly.endsWith(".wav")
        val isSourceLossless = Regex("""\blossless\b""").containsMatchIn(s)

        if (isFlac || isAlac || isWav || isSourceLossless) {
            val codec = when {
                isAlac -> "ALAC"
                isWav -> "WAV"
                else -> "FLAC"
            }
            val hiRes = "24bit" in s || "24-bit" in s || "96khz" in s || "hi-res" in s
            val defaultKbps = if (codec == "WAV") 1411 else 950
            return StreamQuality(
                codec = codec,
                bitrateKbps = if (parsedBitrate > 0) parsedBitrate else defaultKbps,
                sampleRateHz = if (hiRes) 96000 else 44100,
                bitDepth = if (hiRes) 24 else 16,
                lossless = true,
            )
        }

        val isOpus = Regex("""\bopus\b""").containsMatchIn(s) ||
            pathOnly.endsWith(".opus") ||
            itag in setOf(249, 250, 251) ||
            ("webm" in u && ("audio" in u || "opus" in u))

        val isAac = Regex("""\b(?:aac|m4a)\b""").containsMatchIn(s) ||
            pathOnly.endsWith(".m4a") ||
            pathOnly.endsWith(".aac") ||
            itag in setOf(140, 141) ||
            "jiosaavn" in s

        val isOgg = Regex("""\bogg\b""").containsMatchIn(s) || pathOnly.endsWith(".ogg")
        val isMp3 = Regex("""\bmp3\b""").containsMatchIn(s) || pathOnly.endsWith(".mp3")

        return when {
            isOpus -> StreamQuality(
                codec = "OPUS",
                bitrateKbps = if (parsedBitrate > 0) parsedBitrate else if ("hq" in s) 256 else 160,
                sampleRateHz = 48000,
                bitDepth = 16,
                lossless = false,
            )
            isAac -> StreamQuality(
                codec = "AAC",
                bitrateKbps = if (parsedBitrate > 0) parsedBitrate else if ("hq" in s || "jiosaavn" in s) 256 else 160,
                sampleRateHz = 44100,
                bitDepth = 16,
                lossless = false,
            )
            isOgg -> StreamQuality(
                codec = "OGG",
                bitrateKbps = if (parsedBitrate > 0) parsedBitrate else 160,
                sampleRateHz = 44100,
                bitDepth = 16,
                lossless = false,
            )
            isMp3 -> StreamQuality(
                codec = "MP3",
                bitrateKbps = if (parsedBitrate > 0) parsedBitrate else defaultBitrateForSource(s),
                sampleRateHz = 44100,
                bitDepth = 16,
                lossless = false,
            )
            else -> StreamQuality(
                codec = defaultCodecForSource(s),
                bitrateKbps = if (parsedBitrate > 0) parsedBitrate else defaultBitrateForSource(s),
                sampleRateHz = 44100,
                bitDepth = 16,
                lossless = false,
            )
        }
    }

    private fun defaultCodecForSource(sourceLower: String): String = when {
        "youtube" in sourceLower -> "OPUS"
        "jiosaavn" in sourceLower -> "AAC"
        else -> "MP3"
    }

    private fun defaultBitrateForSource(sourceLower: String): Int = when {
        "audius" in sourceLower -> 320
        "telegram" in sourceLower -> 320
        "vk" in sourceLower || "вк" in sourceLower -> 256
        "zaycev" in sourceLower -> 192
        "youtube" in sourceLower -> 160
        "soundcloud" in sourceLower -> 160
        "hearthis" in sourceLower -> 128
        else -> 192
    }

    /**
     * Итоговый ранг кандидата с учётом точности совпадения, качества потока и профиля разрешения.
     *
     * Если [matchScore] < 55, кандидат жёстко понижается, чтобы неправильный remix/flip/live
     * НИКОГДА не победил настоящий студийный оригинал даже при более высоком битрейте.
     */
    fun combinedRank(
        matchScore: Int,
        quality: StreamQuality,
        profile: ResolutionProfile = ResolutionProfile.PLAYBACK_FAST,
    ): Int {
        val m = matchScore.coerceIn(0, 100)
        if (m < 55) {
            return m * 2 - 500
        }

        val codec = quality.codec.uppercase()
        val kbps = quality.bitrateKbps

        val qualityBonus = when (profile) {
            ResolutionProfile.PLAYBACK_FAST -> when {
                quality.lossless -> 85
                codec == "OPUS" && kbps >= 160 -> 80
                codec == "OPUS" && kbps >= 128 -> 68
                codec == "AAC" && kbps >= 256 -> 80
                codec == "AAC" && kbps >= 192 -> 68
                codec == "AAC" && kbps >= 128 -> 52
                kbps >= 320 -> 76
                kbps >= 256 -> 66
                kbps >= 192 -> 56
                kbps >= 128 -> 34
                else -> 15
            }
            ResolutionProfile.DOWNLOAD_BEST -> {
                if (m >= 65) {
                    val hiResExtra = if (quality.lossless && (quality.bitDepth >= 24 || quality.sampleRateHz >= 48000)) 20 else 0
                    when {
                        quality.lossless -> 260 + hiResExtra
                        codec == "OPUS" && kbps >= 256 -> 190
                        codec == "AAC" && kbps >= 320 -> 195
                        kbps >= 320 -> 180
                        codec == "AAC" && kbps >= 256 -> 170
                        codec == "OPUS" && kbps >= 160 -> 145
                        kbps >= 256 -> 135
                        codec == "AAC" && kbps >= 192 -> 120
                        kbps >= 192 -> 95
                        kbps >= 128 -> 45
                        else -> 15
                    }
                } else {
                    when {
                        quality.lossless -> 45
                        kbps >= 320 -> 38
                        kbps >= 192 -> 28
                        else -> 12
                    }
                }
            }
        }

        return m * 10 + qualityBonus
    }
}

/**
 * Потокобезопасная телеметрия источников: сколько раз искали, нашли поток и успешно проиграли.
 */
object SourceTelemetry {
    data class Stats(
        val searched: Int = 0,
        val streamFound: Int = 0,
        val playedOk: Int = 0,
    )

    private class MutableStats {
        val searched = AtomicInteger(0)
        val streamFound = AtomicInteger(0)
        val playedOk = AtomicInteger(0)
        fun toImmutable() = Stats(searched.get(), streamFound.get(), playedOk.get())
    }

    private val counters = ConcurrentHashMap<String, MutableStats>()

    private fun key(src: String): String =
        src.substringBefore(" ·").trim().ifEmpty { "Unknown" }

    private fun bucket(src: String): MutableStats =
        counters.computeIfAbsent(key(src)) { MutableStats() }

    fun recordSearched(src: String) {
        bucket(src).searched.incrementAndGet()
    }

    fun recordStreamFound(src: String) {
        bucket(src).streamFound.incrementAndGet()
    }

    fun recordPlayedOk(src: String) {
        bucket(src).playedOk.incrementAndGet()
    }

    fun statsOf(src: String): Stats = counters[key(src)]?.toImmutable() ?: Stats()

    fun snapshot(): Map<String, Stats> =
        counters.entries.associate { it.key to it.value.toImmutable() }

    fun reset() {
        counters.clear()
    }

    fun summary(): String {
        val snap = snapshot()
        if (snap.isEmpty()) return "Нет данных телеметрии"
        return snap.entries
            .sortedWith(compareByDescending<Map.Entry<String, Stats>> { it.value.streamFound }.thenByDescending { it.value.searched }.thenBy { it.key })
            .joinToString(" | ") { (name, st) ->
                "$name: ${st.streamFound}/${st.searched} found, ${st.playedOk} ok"
            }
    }
}
