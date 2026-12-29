package com.zagruzchik.app

/**
 * Чистое ранжирование аудиопотоков по формату, битрейту, lossless-флагу и приоритету источников.
 * Вынесено из MusicSearch.kt ради читаемости и удобного тестирования.
 */
internal object StreamScoring {
    internal val providerPriority = linkedMapOf(
        "Hitmotop" to 50,       // самый приоритетный
        "Lmusic" to 44,         // РФ/СНГ без VPN, живой MP3 до 320 kbps
        "Muzmo" to 42,          // РФ без VPN, живой MP3 до 320 kbps (/get/music)
        "Muzofond" to 40,       // зеркало для сетей с прямым доступом
        "Muzsky" to 34,         // РФ без VPN, Range HTTP 206
        "Hitplayer" to 32,      // РФ без VPN, полные HLS треки
        "SoundCloud" to 30,     // с VPN / где доступен
        "Muzok" to 28,          // РФ без VPN, M4A/MP3 CDN
        "Zaycev" to 26,
        "Mp3uk" to 24,          // РФ без VPN, быстрые MP3
        "VK" to 24,
        "ВК" to 24,
        "Telegram" to 22,
        "YouTube Music" to 20,
        "YouTube" to 18,
        "Яндекс Музыка" to 16,
        "Yandex" to 16,
        "Mp3krol" to 15,        // резерв РФ (sunproxy)
        "Muzrecord" to 15,      // резерв РФ
        "JioSaavn" to 14,
        "Audius" to 12,
        "Jamendo" to 10,        // новый легальный источник, см. JamendoSource.kt
        // Новые источники 5+5: без VPN работают всегда, с VPN — только при включённом VPN.
        // Все ниже SoundCloud и выше LightAudio. Превью-источников нет: только полные треки и радио.
        "Incompetech" to 9,     // без VPN, полные MP3 Kevin MacLeod
        "Europeana" to 9,       // с VPN, архивный звук, нужен ключ
        "PixabayMusic" to 9,    // с VPN, полные треки, нужен ключ
        "Newgrounds" to 9,      // без VPN, полные MP3 независимых музыкантов
        "PeerTube" to 8,        // без VPN, аудио-файлы открытой платформы
        "OC ReMix" to 8,        // без VPN, полные ремиксы игровой музыки
        "Library of Congress" to 8, // без VPN, архивные записи, общественное достояние
        "RadioBrowser" to 7,    // без VPN, интернет-радио
        "SomaFM" to 7,          // без VPN, интернет-радио
        "NTS" to 7,             // с VPN, радио-mixtapes
        "LightAudio" to -20,    // последний при равном качестве; 320 перебивает штраф (qualityFirstBonus)
    )

    /** Вес источника из таблицы выше. Неизвестные запасные площадки получают небольшой вес 5. */
    internal fun providerWeight(source: String): Int =
        providerPriority[source.substringBefore(" ·").trim()] ?: 5

    /**
     * Оценка качества аудиопотока для выбора лучшего варианта среди нескольких готовых источников.
     * Чем выше число — тем лучше звук (FLAC / 320 / Opus / M4A / Telegram / VK / SoundCloud HQ > 128 MP3).
     */
    internal fun qualityScore(url: String, source: String): Int {
        val u = url.lowercase()
        val s = source.lowercase()
        var score = 0

        // 1. Формат / кодек
        when {
            "flac" in s || ".flac" in u || "alac" in s || "lossless" in s || ".wav" in u || s.endsWith(" · wav") -> score += 100
            "opus" in s || ".opus" in u || ("webm" in u && "audio" in u) -> score += 78
            "aac" in s || "m4a" in s || ".m4a" in u || ".aac" in u -> score += 72
            "ogg" in s || ".ogg" in u -> score += 68
            "mp3" in s || ".mp3" in u -> score += 50
            else -> score += 55
        }

        // 2. Битрейт (из подписи источника или URL)
        val kbps = Regex("""\b(320|256|192|160|128|96|64)\b""").find(s)?.groupValues?.get(1)?.toIntOrNull()
            ?: Regex("""(?:_|/|-)((?:320|256|192|160|128|96|64))(?:k|kbps)?(?:\.|_|-|/|$)""").find(u)?.groupValues?.get(1)?.toIntOrNull()
        if (kbps != null) {
            score += when {
                kbps >= 320 -> 45
                kbps >= 256 -> 36
                kbps >= 192 -> 24
                kbps >= 160 -> 16
                kbps >= 128 -> 8
                else -> 0
            }
        }

        // Availability is ranked separately. A provider name is not a codec.
        if (kbps != null && kbps < 128) score -= 30
        return score
    }

    /** Битрейт из подписи источника («LightAudio · MP3 320»), 0 — неизвестен. */
    internal fun kbpsOf(source: String): Int =
        Regex("(320|256|192|160|128|96|64)").find(source)?.groupValues?.get(1)?.toIntOrNull() ?: 0

    /**
     * Качество решает в самом начале (правило Danil): известный высокий битрейт
     * перебивает штраф провайдера. LightAudio 320 берём сразу, не ждём остальных
     * ради приоритета; LightAudio 128 и неизвестный — как раньше, в конце.
     * Числа менять здесь: 320 -> +80, 256 -> +40.
     */
    /** Честно ли поток lossless: по подписи/URL, а не по имени провайдера. */
    internal fun isLossless(url: String, source: String): Boolean {
        val u = url.lowercase(); val s = source.lowercase()
        return "flac" in s || ".flac" in u || "alac" in s || "lossless" in s ||
            ".wav" in u || s.endsWith(" · wav")
    }

    internal fun qualityFirstBonus(source: String): Int = when {
        kbpsOf(source) >= 320 -> 80
        kbpsOf(source) >= 256 -> 40
        else -> 0
    }

    /** Итоговая оценка готового потока: качество, потом приоритет Danil, потом здоровье сети. */
    internal fun streamScore(stream: StreamInfo, wanted: Track? = null, healthAdj: Int = 0): Int {
        var sc = qualityScore(stream.url, stream.source) + if (stream.confirmedFlac) 60 else 0
        // Build 257: lossless всегда выше любого lossy. Раньше MP3 320 с
        // бонусом качества (50+45+80) перебивал FLAC (100+60) — качество терялось.
        if (stream.confirmedFlac || isLossless(stream.url, stream.source)) sc += 160
        sc += qualityFirstBonus(stream.source)
        sc += providerWeight(stream.source)
        // LightAudio всегда с цензурой: при равном качестве проигрывает Hitmotop без цензуры.
        if (stream.source.startsWith("LightAudio")) sc -= 15
        // Память качества: источник стабильно давал этому артисту >=256 — небольшой бонус, без гонки.
        if (wanted != null && VpnSourceMemory.preferredSourceForArtist(wanted.artist)
                ?.equals(stream.source.substringBefore(" ·").trim(), true) == true) sc += 12
        sc += healthAdj.coerceIn(-5, 2) // здоровье сети не перебивает приоритет, только равенство
        if (wanted != null && !TrackMatcher.sameVersion(wanted.title, stream.title)) sc -= 80
        // Build 257: студийку и концерт не смешиваем. FLAC-live не выигрывает
        // у студийного MP3: концертная версия только когда трек сам live.
        if (wanted != null) {
            val wantedLive = "live" in TrackMatcher.extractVersionTags(wanted.title)
            val streamLive = "live" in TrackMatcher.extractVersionTags(stream.title) ||
                stream.source.startsWith("Live Music Archive")
            if (wantedLive != streamLive) sc -= 500
        }
        return sc
    }
}
