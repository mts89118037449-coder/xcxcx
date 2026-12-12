package com.zagruzchik.app

import android.app.Activity
import kotlin.math.abs
import kotlin.math.min

internal object AuraStudio {
    data class Sound(val song:Track, val bpm:Int, val bass:Float, val tags:Set<String>)
    private val worker = java.util.concurrent.Executors.newSingleThreadExecutor()
    internal fun similarity(a:Sound,b:Sound):Double {
        val common = a.tags.intersect(b.tags).size
        var score = 4.0 * common / a.tags.union(b.tags).size.coerceAtLeast(1)
        if (a.bpm > 0 && b.bpm > 0) {
            val diff = min(abs(a.bpm-b.bpm), min(abs(a.bpm*2-b.bpm),abs(a.bpm-b.bpm*2))+6)
            score += 3.0 * (1.0-diff/35.0).coerceAtLeast(0.0)
        }
        if (a.bass > 0 && b.bass > 0) score += 2.0*(1.0-abs(a.bass-b.bass)*4).coerceAtLeast(0.0)
        return score
    }
    internal fun sequence(seed:Sound, pool:List<Sound>, dj:Boolean):List<Track> {
        val candidates = pool.distinctBy { Match.streamKey(it.song) }
            .filterNot { Match.streamKey(it.song)==Match.streamKey(seed.song) }.toMutableList()
        val result = mutableListOf<Track>()
        var last = seed
        val artists = mutableListOf(seed.song.artist.lowercase())
        while (result.size < 30 && candidates.isNotEmpty()) {
            val next = candidates.maxByOrNull {
                similarity(last,it) + (if (dj) 0.3*similarity(seed,it) else 0.0) -
                    (if (it.song.artist.lowercase() in artists.takeLast(3)) 1.5 else 0.0)
            } ?: break
            candidates.remove(next)
            if (similarity(last,next) <= 0) continue
            result.add(next.song)
            artists.add(next.song.artist.lowercase())
            if (dj) last = next
        }
        return result
    }

    private fun sound(t:Track):Sound {
        val (bpm,bass) = Tags.audio(t)
        return Sound(t,bpm,bass,Tags.of(t).toSet()-setOf("русский","иностранный","средний темп"))
    }
    fun show(a:Activity) {
        val (index,queue) = Playback.queueSnapshot()
        val seed = queue.getOrNull(index)?.track ?: History.all.firstOrNull { it.kind==Kind.MUSIC }?.track
        val snack:(String)->Unit = { a.auraSnack(it) }
        showChoiceSheet(a,"Студия Ауры",listOf(
            "Похожее звучание" to (seed?.label ?: "Сначала включите трек"),
            "Aura DJ" to "Плавно менять темп и характер подборки",
            "Фокус" to "Без слов, акустика и спокойный ритм",
            "Тренировка" to "Быстрый темп и танцевальные треки",
            "Удиви меня" to "Редко звучавшие песни из вашей коллекции",
            "Капсула дня" to "Сохранить текущую очередь в плейлист",
            "Музыкальная ДНК" to "Жанры, характер и статистика",
            "Совместимость" to "Сравнить музыкальные вкусы",
            "Зал Jam" to "Слушать вместе",
            "Движение Ауры" to "Скорость и реакция на музыку",
            "Ваш сервер" to "Navidrome или Subsonic по HTTPS"
        )) { mode ->
            when(mode) {
                6 -> TasteMapSheet.show(a,snack)
                7 -> AuraBlend.showSheet(a,snack)
                8 -> AuraJam.showSheet(a,snack)
                9 -> motion(a)
                10 -> PersonalServer.show(a)
                else -> worker.execute {
                    val pool = (Library.favorites + Library.playlists.flatMap { it.tracks } + Library.downloaded().map { it.first })
                        .distinctBy(Match::streamKey).filterNot(Taste::disliked).take(600)
                    val songs = when(mode) {
                        0,1 -> seed?.let { sequence(sound(it),pool.map(::sound),mode==1) }.orEmpty()
                        2 -> pool.shuffled().filter { t -> Tags.of(t).any { it in setOf("инструментал","акустика","lo-fi","медленная") } }.take(35)
                        3 -> pool.shuffled().filter { t -> Tags.audio(t).first >= 125 || Tags.of(t).any { it in setOf("танцевальная","быстрая") } }.take(35)
                        4 -> pool.shuffled().filter { Taste.repeats(it)<3 }.take(30)
                        else -> queue.map { it.track }
                    }
                    if (mode==5 && songs.isNotEmpty()) Library.addPlaylist("Капсула · "+Taste.dayKey(System.currentTimeMillis()),"Аура",songs)
                    a.runOnUiThread {
                        if (a.isFinishing || a.isDestroyed) return@runOnUiThread
                        if (songs.isEmpty()) snack("Недостаточно данных. Послушайте больше песен или добавьте плейлист.")
                        else if (mode==5) snack("Сохранено в плейлисты · ${songs.size}")
                        else showChoiceSheet(a,"Начать с трека",songs.map { it.title to it.artist }) { pos ->
                            Playback.playQueue(a,songs.map { Playback.QItem(it,Library.localFor(it),it.url) },pos)
                        }
                    }
                }
            }
        }
    }
    private fun motion(a:Activity) {
        val prefs = a.getSharedPreferences("app",0)
        showChoiceSheet(a,"Движение Ауры",listOf("Тихое" to "Медленное дыхание","Обычное" to "Исходная скорость","Живое" to "Быстрее и выразительнее"),prefs.getInt("motion12",1)) {
            prefs.edit().putInt("motion12",it).apply()
        }
    }
}
