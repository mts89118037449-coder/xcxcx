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

    fun play(activity: ComponentActivity, mode: Mode) {
        if (mode == Mode.MOOD) {
            showChoiceSheet(activity, "Настроение", Mood.entries.map { it.title to it.detail }) {
                generate(activity, mode, Mood.entries[it])
            }
        } else generate(activity, mode)
    }

    private fun generate(activity: ComponentActivity, mode: Mode, mood: Mood = Mood.CALM) {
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
                    Mode.DISCOVER -> Recs.today(ctx).shuffled()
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
                    Playback.playQueue(activity, items, 0)
                    overlay.dismiss(extraMs = 450)
                }
            }
        }
    }
}
