package com.zagruzchik.app

import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import kotlin.concurrent.thread

object PersonalMixes {
    enum class Mode(val title: String, val description: String, val artwork: Int) {
        MOOD("По настроению", "Музыка под ваше состояние", R.drawable.mix_mood),
        REDISCOVER("Давно не слушали", "Любимые песни, к которым пора вернуться", R.drawable.mix_rediscover),
        DISCOVER("Может понравиться", "Новые для вас треки и исполнители", R.drawable.mix_discover),
        LIKES("Из любимого", "Микс из лайков и того, что дослушиваете", R.drawable.mix_likes),
    }

    private enum class Mood(
        val title: String,
        val detail: String,
        val match: Set<String>,
        val exclude: Set<String> = emptySet(),
    ) {
        CALM("Спокойно", "Мягкая музыка и медленный темп", setOf("lo-fi", "акустика", "медленная", "slowed"), setOf("быстрая", "hardstyle")),
        ENERGY("Энергично", "Быстрый темп и плотное звучание", setOf("быстрая", "hardstyle", "jumpstyle", "speed up"), setOf("медленная", "slowed")),
        BASS("Басово", "Выраженные низкие частоты", setOf("басовая", "phonk")),
        FOCUS("В фокусе", "Инструментал, lo-fi и саундтреки", setOf("инструментал", "lo-fi", "саундтрек", "классика"), setOf("быстрая", "hardstyle")),
        EVENING("Вечер", "Джаз, соул и акустика", setOf("джаз", "соул", "акустика", "r&b"), setOf("быстрая", "hardstyle")),
        DANCE("Танцы", "Танцевальные треки и реггетон", setOf("танцевальная", "реггетон", "jumpstyle"), setOf("медленная", "slowed")),
    }

    fun collections(a: ComponentActivity) {
        val choices = listOf(
            "Сейчас на повторе" to "Повторные включения за последние две недели",
            "Твоё новое звучание" to "Новые песни с близкими тегами",
            "Похожие на последние любимые" to "По мотивам последних десяти лайков",
            "Забытое любимое" to "Давно не включали",
            "За пределами" to "Другие исполнители и жанры",
            "Вечерняя аура" to "Соул, джаз и акустика",
            "Открытия недели" to "Недавно вышедшие песни из радара",
            "Новые имена" to "Похожие по звучанию незнакомые артисты",
            "В твоём ритме" to "По последним прослушиваниям",
            "Продолжить вечер" to (SoundDesk.last(a) ?: "Очередь пока не сохранена"),
            "Мои итоги" to "Сегодня, неделя, месяц",
            "История очередей" to "Вернуться к прошлой сессии",
            "Капсула времени" to "Музыка месячной давности",
            "Ночной режим" to "Вечерняя подборка и таймер на 30 минут",
            "Глубже" to "Редкие в вашей истории песни любимых исполнителей",
            "Ночной поток" to "От ритмичных песен к акустике и спокойной музыке"
        )
        showChoiceSheet(a, "Персональные подборки", choices) { index ->
            if (index == 9) {
                if (SoundDesk.last(a) != null) SoundDesk.restore(a) else a.auraSnack("Сначала включите музыку")
                return@showChoiceSheet
            }
            if (index == 10) { FlowTools.recap(a); return@showChoiceSheet }
            if (index == 11) { SoundDesk.queues(a); return@showChoiceSheet }
            if (index == 13) {
                generate(a, Mode.MOOD, Mood.EVENING,night=true)
                return@showChoiceSheet
            }
            if (index == 3) { play(a, Mode.REDISCOVER); return@showChoiceSheet }
            if (index == 5) { generate(a, Mode.MOOD, Mood.EVENING); return@showChoiceSheet }
            val overlay = AuraOverlay.show(a, choices[index].first)
            thread {
                val list = runCatching {
                    val since = System.currentTimeMillis() - 14 * 86400000L
                    val recent = History.all.filter { it.kind == Kind.MUSIC && it.time >= since }.map { it.track }
                    val likes = Library.favorites
                    val seeds = likes.take(10)
                    // Семена с затуханием: первый лайк не важнее остальных в разы.
                    val tags = HashMap<String, Double>()
                    seeds.forEachIndexed { i, t -> Tags.of(t).forEach { tag ->
                        tags[tag] = minOf(3.0, (tags[tag] ?: 0.0) + Reco.sessionWeight(i)) } }
                    val tracks = when (index) {
                        0 -> recent.filter { Taste.repeats(it) >= 2 && Taste.playedSince(Library.key(it), since) }.sortedByDescending(Taste::repeats)
                        1 -> {
                            val profile = Tags.profile()
                            Recs.today(a).sortedByDescending { Tags.cosineScore(profile, Tags.of(it)) }
                        }
                        2 -> (Recs.today(a) + likes.drop(10) + recent).filter { it !in seeds }.map {
                            it to (Tags.cosineScore(tags, Tags.of(it)) + if (seeds.any { s -> s.artist.equals(it.artist, true) }) 0.3 else 0.0)
                        }.filter { it.second > 0 }.sortedByDescending { it.second }.map { it.first }
                        4 -> {
                            val familiar = Taste.favoriteArtists(15).map(Match::norm).toSet()
                            val profile = Tags.profile()
                            Recs.today(a).filter { Match.norm(it.artist) !in familiar }.sortedBy { Tags.cosineScore(profile, Tags.of(it)) }
                        }
                        14 -> {
                            val artists = Taste.favoriteArtists(12).map(Match::norm).toSet()
                            (Recs.today(a) + ReleaseRadar.weeklyTracks(a) + likes).filter {
                                Match.norm(Library.mainArtist(it.artist)) in artists &&
                                    !Taste.heardSince(Library.key(it),since) && Taste.repeats(it) <= 2
                            }.sortedBy(Taste::repeats)
                        }
                        15 -> {
                            val pool = (likes + recent + Recs.today(a)).distinctBy(Library::key)
                            val groups = pool.groupBy { t ->
                                val signals = Tags.of(t)
                                when {
                                    signals.any { it in Mood.CALM.match } -> 0
                                    signals.any { it in Mood.EVENING.match } -> 1
                                    signals.any { it in Mood.DANCE.match } -> 2
                                    signals.any { it in Mood.ENERGY.match } -> 3
                                    else -> -1
                                }
                            }
                            (3 downTo 0).flatMap { groups[it].orEmpty().shuffled().take(8) }
                        }
                        12 -> History.all.filter { it.kind == Kind.MUSIC &&
                            (System.currentTimeMillis()-it.time)/86400000L in 24L..38L }.map { it.track }
                        7 -> {
                            val known = (likes + recent).map { Match.norm(Library.mainArtist(it.artist)) }.toSet()
                            val profile = Tags.profile()
                            Recs.today(a).filter { Match.norm(Library.mainArtist(it.artist)) !in known }.sortedByDescending { Tags.cosineScore(profile, Tags.of(it)) }
                        }
                        8 -> {
                            // «В твоём ритме»: недавние с затуханием + половина веса — общий профиль вкуса,
                            // чтобы одна нетипичная песня не задавала весь микс.
                            val mood = HashMap<String, Double>()
                            recent.distinctBy(Library::key).take(10).forEachIndexed { i, t ->
                                Tags.of(t).forEach { tag -> mood[tag] = minOf(2.0, (mood[tag] ?: 0.0) + Reco.sessionWeight(i)) }
                            }
                            val profile = Tags.profile()
                            (Recs.today(a) + likes).filterNot { it in recent.take(6) }.sortedByDescending {
                                0.5 * Tags.cosineScore(mood, Tags.of(it)) + 0.5 * Tags.cosineScore(profile, Tags.of(it))
                            }
                        }
                        else -> ReleaseRadar.weeklyTracks(a)
                    }
                    tracks.distinctBy(Library::key).filterNot { Taste.disliked(it) || Taste.hidden(it,false) || Taste.hidden(it,true) }.take(35).map { Playback.QItem(it, Library.localFor(it), it.url) }
                }.getOrDefault(emptyList())
                a.runOnUiThread {
                    if (overlay.cancelled || a.isFinishing || a.isDestroyed) return@runOnUiThread
                    if (!a.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) { overlay.dismiss(now = true); return@runOnUiThread }
                    if (list.isEmpty()) { overlay.say("Пока недостаточно подходящих треков"); overlay.dismiss(1200) }
                    else { Playback.playQueue(a, list, 0); overlay.dismiss() }
                }
            }
        }
    }

    fun play(activity: ComponentActivity, mode: Mode) {
        if (mode == Mode.MOOD) {
            showChoiceSheet(activity, "Настроение", Mood.entries.map { it.title to it.detail }) {
                generate(activity, mode, Mood.entries[it])
            }
        } else generate(activity, mode)
    }

    private fun generate(activity: ComponentActivity, mode: Mode, mood: Mood = Mood.CALM, night:Boolean=false) {
        val ctx = activity.applicationContext
        val overlay = AuraOverlay.show(activity, if (mode == Mode.MOOD) mood.title else mode.title)
        thread {
            val favorites = Library.favorites.filterNot(Taste::disliked)
            val tracks = runCatching {
                when (mode) {
                    Mode.MOOD -> {
                        val recent = History.all.filter { it.kind == Kind.MUSIC }.map { it.track }
                        (favorites + recent).distinctBy(Library::key).filterNot(Taste::disliked)
                            .map { it to Tags.of(it) }
                            .filter { (_, tags) -> tags.any(mood.match::contains) && tags.none(mood.exclude::contains) }
                            .shuffled().sortedByDescending { (_, tags) -> tags.count(mood.match::contains) }
                            .map { (track, _) -> track }
                    }
                    Mode.REDISCOVER -> Taste.forgottenFavorites(35)
                    Mode.DISCOVER -> Recs.today(ctx)
                    Mode.LIKES -> Taste.smart(favorites.shuffled()) { it }
                }.take(35)
            }.getOrDefault(emptyList())
            val items = tracks.map { Playback.QItem(it, Library.localFor(it), it.url) }
            activity.runOnUiThread {
                if (overlay.cancelled || activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                if (!activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                    overlay.dismiss(now = true)
                    return@runOnUiThread
                }
                if (items.isEmpty()) {
                    overlay.say(when (mode) {
                        Mode.MOOD -> "Пока мало песен с таким темпом или настроением"
                        Mode.DISCOVER -> "Подборка пока недоступна"
                        else -> "Пока мало сохранённых песен для этой подборки"
                    })
                    overlay.dismiss(extraMs = 1500)
                } else {
                    if (night) {
                        SleepTimer.startMinutes(activity,30)
                        FlowTools.dimUntil=android.os.SystemClock.elapsedRealtime()+1800000L
                    }
                    Playback.playQueue(activity, items, 0)
                    overlay.dismiss(extraMs = 450)
                }
            }
        }
    }
}
