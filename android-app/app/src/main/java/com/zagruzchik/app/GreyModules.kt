package com.zagruzchik.app

import android.content.Context
import android.content.SharedPreferences

/**
 * Реестр «серых» модулей: неофициальные клиенты чужих сервисов.
 *
 * Правила (решение Danil, ночной план 2026-12-22, блок 6):
 * - каждый модуль ВЫКЛЮЧЕН по умолчанию и включается только явным действием пользователя;
 * - перед включением интерфейс обязан показать [Module.warning] этого модуля;
 * - здесь только реестр и хранение переключателей. Сами источники живут в своих файлах
 *   (NewPipeSource, JioSaavnSource, Lyrics), а проверку «включён ли модуль» перед их
 *   вызовом встраивает главный код (MusicSearch / WebSearch / Downloader).
 * - чужие аккаунты и пулы токенов, lossless-реле через чужие подписки, утечки,
 *   KHInsider и Soulseek сюда не добавляются вообще.
 *
 * Хранение — как в Settings: SharedPreferences «app», ключ «greyModule_<id>», apply().
 */
object GreyModules {

    // Стабильные id модулей: они же часть ключа в SharedPreferences, не переименовывать.
    const val YOUTUBE_MUSIC = "youtube_music"
    const val SOUNDCLOUD = "soundcloud"
    const val JIOSAAVN_GAANA = "jiosaavn_gaana"
    const val ZVUK = "zvuk"
    const val YANDEX_MUSIC = "yandex_music"
    const val KION = "kion"
    const val LYRICS_GREY = "lyrics_grey"
    const val CANVAS = "canvas"

    /**
     * Один серый модуль.
     * [implemented] — код источника уже есть в приложении; false — модуль только
     * зарезервирован в реестре, включать пока нечего (интерфейс может показать «скоро»).
     */
    class Module(
        val id: String,
        val label: String,
        val hint: String,
        val warning: String,
        val implemented: Boolean,
    )

    /** Все серые модули, в порядке показа в настройках. */
    val modules: List<Module> = listOf(
        Module(
            id = YOUTUBE_MUSIC,
            label = "YouTube Music",
            hint = "Поиск и звук YouTube Music через NewPipeExtractor и зеркала Piped",
            warning = "Неофициальный клиент YouTube Music: может перестать работать в любой момент " +
                "(блокировки и замедление со стороны Google и провайдеров) и может нарушать условия " +
                "сервиса Google. Включайте на свой риск.",
            implemented = true, // NewPipeSource.searchSongs / onDevice / audio
        ),
        Module(
            id = SOUNDCLOUD,
            label = "SoundCloud",
            hint = "Поиск и звук SoundCloud через NewPipeExtractor",
            warning = "Неофициальный клиент SoundCloud: может перестать работать в любой момент, " +
                "часть треков может быть недоступна, и это может нарушать условия сервиса SoundCloud. " +
                "Включайте на свой риск.",
            implemented = true, // NewPipeSource.search(soundcloud = true) / soundcloudAudio
        ),
        Module(
            id = JIOSAAVN_GAANA,
            label = "JioSaavn / Gaana",
            hint = "Поиск и прямые ссылки JioSaavn и Gaana через открытый неофициальный JSON-эндпоинт",
            warning = "Неофициальный доступ к JioSaavn и Gaana через чужой открытый эндпоинт: может " +
                "перестать работать в любой момент, каталог ограничен гео-регионами и может нарушать " +
                "условия сервисов. Включайте на свой риск.",
            implemented = true, // JioSaavnSource.search; Gaana пока только в планах
        ),
        Module(
            id = YANDEX_MUSIC,
            label = "Яндекс Музыка · FLAC",
            hint = "Lossless FLAC из Яндекс Музыки только под свой аккаунт и подписку (скоро)",
            warning = "Неофициальный клиент Яндекс Музыки под ваш собственный аккаунт: может " +
                "перестать работать в любой момент и может нарушать условия сервиса, вплоть до " +
                "блокировки доступа. Чужие аккаунты и токены не используются. Включайте на свой риск.",
            implemented = false,
        ),
        Module(
            id = ZVUK,
            label = "Звук · FLAC",
            hint = "Lossless FLAC из сервиса «Звук» только под свой аккаунт и подписку (скоро)",
            warning = "Неофициальный клиент сервиса «Звук» под ваш собственный аккаунт: может " +
                "перестать работать в любой момент и может нарушать условия сервиса, вплоть до " +
                "блокировки доступа. Чужие аккаунты и токены не используются. Включайте на свой риск.",
            implemented = false,
        ),
        Module(
            id = KION,
            label = "KION Музыка",
            hint = "Каталог KION Музыки через неофициальный клиент",
            warning = "Неофициальный клиент KION Музыки: может перестать работать в любой момент " +
                "и может нарушать условия сервиса, вплоть до блокировки доступа. Включайте на свой риск.",
            implemented = false,
        ),
        Module(
            id = LYRICS_GREY,
            label = "Серые доноры текстов",
            hint = "Тексты песен с неофициальных источников, включая парсинг страниц",
            warning = "Тексты берутся с неофициальных источников парсингом страниц: донор может " +
                "перестать работать в любой момент, тексты могут быть неполными или с ошибками, " +
                "и это может нарушать условия сервисов-источников. Включайте на свой риск.",
            implemented = true, // Lyrics: парсинг Genius (LRCLIB — открытый, он не серый)
        ),
        Module(
            id = CANVAS,
            label = "Canvas",
            hint = "Короткие зацикленные видео-обложки из неофициального источника",
            warning = "Видео-обложки Canvas берутся из неофициального источника: может перестать " +
                "работать в любой момент и может нарушать условия сервиса, а ещё ест лишний трафик " +
                "и батарею. Включайте на свой риск.",
            implemented = false,
        ),
    )

    /** Модуль по id, null — такого модуля в реестре нет. */
    fun module(id: String): Module? = modules.firstOrNull { it.id == id }

    /** Предупреждение модуля для диалога перед включением. Неизвестный id — общий текст. */
    fun warning(id: String): String = module(id)?.warning
        ?: "Неофициальный модуль: может перестать работать в любой момент и может нарушать " +
            "условия сервиса. Включайте на свой риск."

    /** Включён ли модуль. По умолчанию всегда false; неизвестный id — тоже false. */
    fun isEnabled(ctx: Context, id: String): Boolean = isEnabled(prefs(ctx), id)

    /**
     * Включить или выключить модуль. Вызывать только из явного действия пользователя
     * (переключатель в настройках после показа [warning]), не автоматически.
     * Возвращает false, если такого модуля в реестре нет и ничего не записано.
     */
    fun setEnabled(ctx: Context, id: String, on: Boolean): Boolean = setEnabled(prefs(ctx), id, on)

    /** Id всех включённых сейчас модулей. */
    fun enabledIds(ctx: Context): Set<String> =
        modules.filter { isEnabled(ctx, it.id) }.map { it.id }.toSet()

    /** Выключить все серые модули разом (например, кнопка «выключить всё серое»). */
    fun disableAll(ctx: Context) {
        val editor = prefs(ctx).edit()
        modules.forEach { editor.putBoolean(key(it.id), false) }
        editor.apply()
    }

    /** Какой серый модуль отвечает за источник с таким именем в поиске; null — источник не серый. */
    internal fun idForSourceName(name: String): String? = when (name.substringBefore(" ·").trim()) {
        "YouTube Music", "YouTube" -> YOUTUBE_MUSIC
        "SoundCloud" -> SOUNDCLOUD
        "JioSaavn", "Gaana" -> JIOSAAVN_GAANA
        "Звук", "Zvuk" -> ZVUK
        "Яндекс Музыка", "Yandex Music" -> YANDEX_MUSIC
        "KION", "Kion" -> KION
        "Genius" -> LYRICS_GREY
        else -> null
    }

    /** Можно ли сейчас пользоваться источником: не серый — можно, серый — только если включён пользователем. */
    fun isSourceEnabled(ctx: Context?, name: String): Boolean {
        val id = idForSourceName(name) ?: return true
        return ctx != null && isEnabled(ctx, id)
    }

    // ---- Внутреннее: та же логика поверх SharedPreferences, чтобы тестировать без Android ----

    internal fun key(id: String) = "greyModule_$id"

    internal fun isEnabled(prefs: SharedPreferences, id: String): Boolean =
        module(id) != null && prefs.getBoolean(key(id), false)

    internal fun setEnabled(prefs: SharedPreferences, id: String, on: Boolean): Boolean {
        if (module(id) == null) return false
        prefs.edit().putBoolean(key(id), on).apply()
        return true
    }

    // Тот же файл настроек, что и у Settings.
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("app", Context.MODE_PRIVATE)
}
