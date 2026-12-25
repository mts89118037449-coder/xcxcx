package com.zagruzchik.app

import android.app.Activity
import kotlin.concurrent.thread

internal object LibraryMixes {
    fun show(a: Activity) {
        showChoiceSheet(a,"Из вашей медиатеки",listOf(
            "На повторе" to "Часто слушали и включали в последние 30 дней",
            "Забытое любимое" to "Не включали хотя бы две недели",
            "Новые имена" to "Редко звучавшие исполнители в плейлистах",
            "Без интернета" to "Скачано на телефон",
            "Ночная поездка" to "Спокойные треки из любимых",
            "Утренний поток" to "Бодрые треки из любимых",
            "Машина времени" to "В этот день прошлых месяцев и годов",
            "Похожие по звучанию" to "Общие теги с текущим треком",
            "Недавние открытия" to "Из истории, ещё не в любимых"
        )) { mode ->
            val snapshot = Playback.queueSnapshot()
            thread {
                val favorites = Library.favorites
                val raw = when (mode) {
                    6 -> SoundDesk.timeTravel(a)
                    7 -> {
                        val (index,queue) = snapshot
                        val seed = queue.getOrNull(index)?.track
                        val tags = seed?.let { Tags.of(it) }.orEmpty() - setOf("русский","иностранный")
                        val profile = Tags.profile()
                        favorites.filter { it != seed }.map {
                            it to (Tags.of(it).intersect(tags).size + 1.5 * Tags.cosineScore(profile, Tags.of(it)))
                        }.filter { it.second > 0 }.sortedByDescending { it.second }.map { it.first }
                    }
                    8 -> History.all.filter { it.kind == Kind.MUSIC && !Library.isSaved(it.track) }.map { it.track }
                    0 -> favorites.filter { Taste.playedSince(Library.key(it), System.currentTimeMillis()-30*86400000L) }
                        .sortedByDescending(Taste::repeats)
                    1 -> Taste.forgottenFavorites(100)
                    2 -> {
                        val familiar = Taste.favoriteArtists(20).map { Match.norm(it) }.toSet()
                        Library.playlists.flatMap { it.tracks }.filter { it.artist.isNotBlank() &&
                            Match.norm(Library.mainArtist(it.artist)) !in familiar && Taste.repeats(it) <= 1 }
                    }
                    3 -> Library.downloaded().map { it.first }.shuffled()
                    else -> {
                        val target = if (mode == 4) setOf("медленная","акустика","lo-fi","slowed","ambient")
                            else setOf("быстрая","танцевальная","dance","house","speed up")
                        favorites.filter { t -> Tags.of(t).any { it in target } }.shuffled()
                    }
                }
                val tracks = raw.distinctBy(Match::streamKey).filterNot(Taste::disliked).take(120)
                val items = AuraDay.sequenceWithSpacing(tracks,minGap=3).take(40)
                    .map { Playback.QItem(it,Library.localFor(it),it.url) }.filter { mode != 3 || it.local != null }
                a.runOnUiThread {
                    if (!a.isDestroyed && !a.isFinishing) {
                        if (items.isEmpty()) a.auraSnack("Пока нет подходящих треков в медиатеке")
                        else Playback.playQueue(a,items,0)
                    }
                }
            }
        }
    }
}
