package com.zagruzchik.app

import android.content.Context

/** Настройки приложения (вкладка «Настройки»). */
object Settings {
    enum class Quality(val label: String, val hint: String) {
        ORIGINAL("Оригинал", "Максимальное качество: звук как в источнике (Opus/AAC до 256 кбит/с), без перекодирования"),
        MP3("MP3", "Для старых плееров и машин. Перекодирование в MP3 (VBR ~245 кбит/с) — чуть хуже звук"),
    }

    enum class SourceOrder(val label: String, val hint: String) {
        AUTO("Быстрый выбор", "Сначала Hitmotop, потом Muzofond и SoundCloud, LightAudio в самом конце"),
        SOUNDCLOUD("Сначала SoundCloud", "Даёт SoundCloud чуть больше времени на ответ"),
    }

    /** Вид плеера: «Кольцо» — обложка-диск и кольцо прогресса; «Волна» — обложка и звуковая волна. */
    enum class PlayerStyle(val label: String, val hint: String) {
        RING("CD-диск", "Вращающийся компакт-диск с кольцом прогресса"),
        WAVE("Волна", "Большая обложка, перемотка — звуковая волна"),
    }

    fun playerStyle(ctx: Context) = runCatching { PlayerStyle.valueOf(prefs(ctx).getString("playerStyle", null)!!) }.getOrDefault(PlayerStyle.WAVE)
    fun setPlayerStyle(ctx: Context, s: PlayerStyle) = prefs(ctx).edit().putString("playerStyle", s.name).apply()

    /** С чего начинать песню, которой ещё нет под рукой. */
    enum class StartMode(val label: String, val hint: String) {
        FULL("Сразу полная", "Ищем и запускаем полную версию"),
        PREVIEW("Фрагмент сразу", "Мгновенно играет 30-секундный фрагмент, полная подхватывает"),
    }
    fun startMode(ctx: Context) = runCatching { StartMode.valueOf(prefs(ctx).getString("startMode", null)!!) }.getOrDefault(StartMode.FULL)
    fun setStartMode(ctx: Context, m: StartMode) = prefs(ctx).edit().putString("startMode", m.name).apply()

    /** Готовить медиатеку заранее (узнавать источник каждой любимой песни в фоне). */
    enum class Warm(val label: String, val hint: String) {
        WIFI("Zaycev — всегда, остальное по Wi‑Fi", "В фоне сохраняем начало полной версии каждой любимой песни (≈0,3 МБ) — по нажатию она играет мгновенно"),
        ALWAYS("Всегда", "То же и через мобильный интернет (примерно 1,5 МБ трафика на песню)"),
        OFF("Выключено", "Песня ищется и загружается в момент нажатия"),
    }
    fun warm(ctx: Context) = runCatching { Warm.valueOf(prefs(ctx).getString("warm", null)!!) }.getOrDefault(Warm.WIFI)
    fun setWarm(ctx: Context, m: Warm) = prefs(ctx).edit().putString("warm", m.name).apply()

    /** Текст песни прямо в плеере (идёт вместе с музыкой). */
    /** Цветной дым вокруг обложки в плеере (цвета — с краёв обложки). */
    fun coverSmoke(ctx: Context) = prefs(ctx).getBoolean("coverSmoke", true)
    fun setCoverSmoke(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean("coverSmoke", on).apply()

    fun lyricsInPlayer(ctx: Context) = prefs(ctx).getBoolean("lyricsInPlayer", true)
    fun setLyricsInPlayer(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean("lyricsInPlayer", on).apply()

    /** Как играть медиатеку. */
    enum class PlayMode(val hint: String) {
        ORDER("Подряд, как в списке"),
        RANDOM("Вперемешку"),
        SMART("По вашему вкусу: любимое, часто слушаемое и любимые исполнители — выше, пропускаемое — ниже"),
    }

    enum class Theme(val label: String, val mode: Int) {
        DARK("Тёмная", androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES),
        LIGHT("Светлая", androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO),
        SYSTEM("Как в системе", androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM),
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("app", Context.MODE_PRIVATE)

    /** Тема по умолчанию — тёмная. */
    fun theme(ctx: Context) = runCatching { Theme.valueOf(prefs(ctx).getString("theme", null)!!) }.getOrDefault(Theme.DARK)

    fun setTheme(ctx: Context, t: Theme) {
        prefs(ctx).edit().putString("theme", t.name).apply()
        androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(t.mode) // экраны перерисуются сами
    }

    fun playMode(ctx: Context) = runCatching { PlayMode.valueOf(prefs(ctx).getString("playMode", null)!!) }.getOrDefault(PlayMode.SMART)
    fun setPlayMode(ctx: Context, m: PlayMode) = prefs(ctx).edit().putString("playMode", m.name).apply()

    /** Когда очередь закончилась — продолжать похожей музыкой. */
    fun radio(ctx: Context) = prefs(ctx).getBoolean("radio", true)
    fun setRadio(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean("radio", on).apply()

    /** Плавные DJ-переходы между треками (секунды, 0 — выключено). */
    val CROSSFADE_OPTIONS = listOf(0, 2, 4, 6, 8)
    fun crossfadeSec(ctx: Context) = prefs(ctx).getInt("crossfadeSec", 3)
    fun setCrossfadeSec(ctx: Context, sec: Int) = prefs(ctx).edit().putInt("crossfadeSec", sec.coerceIn(0, 8)).apply()

    /** Кривая громкости кроссфейда (Equal-Power по умолчанию — без провала в середине). */
    fun crossfadeCurve(ctx: Context): CrossfadeCurve =
        CrossfadeCurve.fromKey(prefs(ctx).getString("crossfadeCurve", CrossfadeCurve.EQUAL_POWER.key))
    fun setCrossfadeCurve(ctx: Context, curve: CrossfadeCurve) =
        prefs(ctx).edit().putString("crossfadeCurve", curve.key).apply()

    /** Скачивать песню на телефон, когда ставишь ♥. */
    fun saveLiked(ctx: Context) = prefs(ctx).getBoolean("saveLiked", true)
    fun setSaveLiked(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean("saveLiked", on).apply()

    /** Сколько места под память прослушанного (МБ). 0 — не запоминать. */
    val CACHE_OPTIONS = listOf(0, 500, 1024, 2048, 5120, 10240, 20480, 40960)

    /** «Медиатека на телефоне»: скачивать любимые песни целиком, чтобы играли с телефона — сразу и без сети. */
    enum class Sync(val label: String, val hint: String) {
        OFF("Выключено", "Песни ищутся и загружаются при нажатии"),
        WIFI("Только по Wi‑Fi", "Любимые песни скачиваются на телефон, когда есть Wi‑Fi"),
        ALWAYS("Любая сеть", "Скачиваются и через мобильный интернет (5–8 МБ на песню)"),
    }
    fun sync(ctx: Context) = runCatching { Sync.valueOf(prefs(ctx).getString("sync", null)!!) }.getOrDefault(Sync.OFF)
    fun setSync(ctx: Context, m: Sync) = prefs(ctx).edit().putString("sync", m.name).apply()
    fun cacheLimitMb(ctx: Context) = prefs(ctx).getInt("cacheMb", 2048)
    fun setCacheLimitMb(ctx: Context, mb: Int) = prefs(ctx).edit().putInt("cacheMb", mb).apply()

    fun quality(ctx: Context) = runCatching { Quality.valueOf(prefs(ctx).getString("quality", null)!!) }.getOrDefault(Quality.ORIGINAL)
    fun setQuality(ctx: Context, q: Quality) = prefs(ctx).edit().putString("quality", q.name).apply()

    fun followSystemNetwork(ctx: Context) = prefs(ctx).getBoolean("followSystemNetwork", true)
    fun setFollowSystemNetwork(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean("followSystemNetwork", on).apply()
        if (on) Net.youtubeDirect = false
    }

    /** Приглушать ли музыку при уведомлениях (CAN_DUCK). По умолчанию false — стабильная громкость без провалов. */
    fun duckOnFocus(ctx: Context): Boolean = prefs(ctx).getBoolean("duckOnFocus", false)
    fun setDuckOnFocus(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean("duckOnFocus", on).apply()

    /** Передавать ли аудиосессию системным эффектам (MiSound/Dolby). По умолчанию false — исключает скачки громкости на HyperOS. */
    fun systemAudioEffects(ctx: Context): Boolean = prefs(ctx).getBoolean("fx_system_effects", false)
    fun setSystemAudioEffects(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean("fx_system_effects", on).apply()

    fun sourceOrder(ctx: Context) = runCatching { SourceOrder.valueOf(prefs(ctx).getString("source", null)!!) }.getOrDefault(SourceOrder.AUTO)

    /**
     * Качество звука с Rutube. Отдельной аудиодорожки у Rutube нет, звук привязан к разрешению видео:
     * 720p — AAC 192 кбит/с, 476p — 128. Видео при этом не качаем: плеер тянет только звуковые
     * HLS-сегменты (segment-N-a1.ts), поэтому трафик — только сам звук.
     */
    enum class RutubeQuality(val label: String, val hint: String) {
        AUTO("Авто", "По Wi-Fi — максимум звука (192), на мобильной сети — экономия (128)"),
        MAX("Максимум звука", "Всегда 192 кбит/с, трафик только звука ≈0,21 Мбит/с"),
        ECONOMY("Экономия трафика", "128 кбит/с, трафик только звука ≈0,15 Мбит/с"),
    }
    fun rutubeQuality(ctx: Context) = runCatching { RutubeQuality.valueOf(prefs(ctx).getString("rutubeQuality", null)!!) }.getOrDefault(RutubeQuality.AUTO)
    fun setRutubeQuality(ctx: Context, q: RutubeQuality) = prefs(ctx).edit().putString("rutubeQuality", q.name).apply()

    /**
     * Ключ Jamendo (client_id с devportal.jamendo.com).
     * Пустая строка — источник Jamendo выключен. Ключ хранится только на телефоне,
     * в репозиторий его не коммитим.
     */
    fun jamendoClientId(ctx: Context): String = prefs(ctx).getString("jamendoClientId", "").orEmpty().trim()
    fun setJamendoClientId(ctx: Context, id: String) = prefs(ctx).edit().putString("jamendoClientId", id.trim()).apply()
    fun setSourceOrder(ctx: Context, s: SourceOrder) = prefs(ctx).edit().putString("source", s.name).apply()

    /**
     * Ключи новых источников с VPN. Пустая строка — источник выключен.
     * Ключи хранятся только на телефоне, в репозиторий их не коммитим.
     * Europeana: pro.europeana.eu, Pixabay: pixabay.com/api/docs.
     */
    fun europeanaApiKey(ctx: Context): String = SecureStore.get(ctx, "app", "europeanaApiKey").trim()
    fun setEuropeanaApiKey(ctx: Context, key: String) = SecureStore.put(ctx, "app", "europeanaApiKey", key.trim())
    fun pixabayApiKey(ctx: Context): String = SecureStore.get(ctx, "app", "pixabayApiKey").trim()
    fun setPixabayApiKey(ctx: Context, key: String) = SecureStore.put(ctx, "app", "pixabayApiKey", key.trim())

    /**
     * Опциональные источники ночи 249, все ВЫКЛЮЧЕНЫ по умолчанию:
     * Audiomack — только со своим ключом, Mirlo — со своим ключом по email,
     * Dogmazic и Internet Archive — явным тумблером, OpenSubsonic — только
     * свой сервер пользователя с его логином и паролем. Чужих аккаунтов нет.
     */
    fun audiomackKey(ctx: Context): String = SecureStore.get(ctx, "app", "audiomackKey").trim()
    fun setAudiomackKey(ctx: Context, key: String) = SecureStore.put(ctx, "app", "audiomackKey", key.trim())
    fun mirloKey(ctx: Context): String = SecureStore.get(ctx, "app", "mirloKey").trim()
    fun setMirloKey(ctx: Context, key: String) = SecureStore.put(ctx, "app", "mirloKey", key.trim())
    fun dogmazicOn(ctx: Context): Boolean = prefs(ctx).getBoolean("dogmazicOn", false)
    fun setDogmazicOn(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean("dogmazicOn", on).apply()
    fun internetArchiveOn(ctx: Context): Boolean = prefs(ctx).getBoolean("internetArchiveOn", false)
    fun setInternetArchiveOn(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean("internetArchiveOn", on).apply()
    fun subsonicBase(ctx: Context): String = prefs(ctx).getString("subsonicBase", "").orEmpty().trim()
    fun setSubsonicBase(ctx: Context, v: String) = prefs(ctx).edit().putString("subsonicBase", v.trim()).apply()
    fun subsonicUser(ctx: Context): String = prefs(ctx).getString("subsonicUser", "").orEmpty().trim()
    fun setSubsonicUser(ctx: Context, v: String) = prefs(ctx).edit().putString("subsonicUser", v.trim()).apply()
    fun subsonicPass(ctx: Context): String = SecureStore.get(ctx, "app", "subsonicPass")
    fun setSubsonicPass(ctx: Context, v: String) = SecureStore.put(ctx, "app", "subsonicPass", v)

    /** Мой музыкальный сервис: его ссылка показывается первой, кнопка «Открыть в …». null — выбрать автоматически. */
    fun myService(ctx: Context) = prefs(ctx).getString("myService", null)?.let { runCatching { Service.valueOf(it) }.getOrNull() }
    fun setMyService(ctx: Context, s: Service?) = prefs(ctx).edit().putString("myService", s?.name).apply()
}
