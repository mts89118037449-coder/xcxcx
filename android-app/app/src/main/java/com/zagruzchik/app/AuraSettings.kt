package com.zagruzchik.app

import android.app.Activity
import kotlin.math.abs
import kotlin.math.min

internal object AuraSettings {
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
        val artistCount = HashMap<String, Int>()
        while (result.size < 30 && candidates.isNotEmpty()) {
            // Якорь — исходная песня и плавность перехода, а не только предыдущий трек:
            // иначе цепочка уезжает за последним выбранным далеко от старта.
            val next = candidates.maxByOrNull {
                val ak = it.song.artist.lowercase()
                0.55 * similarity(seed, it) + 0.45 * similarity(last, it) -
                    (if (ak in artists.takeLast(3)) 2.5 else 0.0) -
                    (artistCount[ak] ?: 0) * 1.2
            } ?: break
            candidates.remove(next)
            if (similarity(last,next) <= 0) continue
            result.add(next.song)
            artists.add(next.song.artist.lowercase())
            artistCount[next.song.artist.lowercase()] = (artistCount[next.song.artist.lowercase()] ?: 0) + 1
            if (dj) last = next
        }
        return result
    }

    private fun sound(t:Track):Sound {
        val (bpm,bass) = Tags.audio(t)
        return Sound(t,bpm,bass,Tags.of(t).toSet()-setOf("русский","иностранный","средний темп"))
    }
    private fun library() = (Library.favorites + Library.playlists.flatMap { it.tracks } + Library.downloaded().map { it.first })
        .distinctBy(Match::streamKey).filterNot(Taste::disliked).take(600)

    fun extend(a:Activity,album:List<Track>) {
        worker.execute {
            val keys=album.mapTo(hashSetOf(),Match::streamKey)
            val tail=sequence(sound(album.last()),library().filterNot { Match.streamKey(it) in keys }.map(::sound),true)
            a.runOnUiThread {
                if(a.isDestroyed || a.isFinishing) return@runOnUiThread
                if(tail.isEmpty()) a.auraSnack("Не нашлось близких треков в медиатеке")
                else Playback.playQueue(a,(album+tail).map { Playback.QItem(it,Library.localFor(it),it.url) },0)
            }
        }
    }

    internal fun explain(a:Sound,b:Sound):String {
        val tags=a.tags.intersect(b.tags).take(2)
        val tempo=if(a.bpm>0 && b.bpm>0 && min(abs(a.bpm-b.bpm),min(abs(a.bpm*2-b.bpm),abs(a.bpm-b.bpm*2))+6)<35)
            "${a.bpm} → ${b.bpm} BPM" else null
        val bass=if(a.bass>0 && b.bass>0 && abs(a.bass-b.bass)<0.25f) "близкий бас" else null
        return (tags+listOfNotNull(tempo,bass)).joinToString(" · ")
    }

    // Группы настроек Ауры от частого к редкому. Отдельной «Студии» больше нет:
    // Danil, build 252 — она только занимала место, всё это обычные настройки.
    internal val groups: List<Pair<String, List<Int>>> = listOf(
        "Поток и подбор" to listOf(16, 0, 1, 2, 3, 4, 11),
        "Вид и движение" to listOf(9, 17),
        "История и вкус" to listOf(12, 13, 6, 5),
        "Слушать вместе" to listOf(7, 8),
        "Сервер и диагностика" to listOf(10, 14, 15)
    )

    fun show(a:Activity, onTuned: (() -> Unit)? = null) {
        // Единственный дом настроек Ауры: сюда ведут шестерёнка на главной,
        // строка в настройках и пункт «Аура» в меню плеера.
        val sections=listOf(
            "Поток и подбор" to "Характер, похожее звучание, DJ и второй шанс",
            "Вид и движение" to "Движение спирали и живая аура в цветах обложки",
            "История и вкус" to "Дневник, месяцы, ДНК и капсула дня",
            "Слушать вместе" to "Совместимость и Зал Jam",
            "Сервер и диагностика" to "Ваш сервер, скорость и состояние источников"
        )
        showChoiceSheet(a,"Настройки Ауры",sections) { section ->
            group(a,sections[section].first,groups[section].second,onTuned)
        }
    }
    private fun group(a:Activity,title:String,ids:List<Int>,onTuned: (() -> Unit)? = null) {
        val (index,queue) = Playback.queueSnapshot()
        val seed = queue.getOrNull(index)?.track ?: History.all.firstOrNull { it.kind==Kind.MUSIC }?.track
        val snack:(String)->Unit = { a.auraSnack(it) }
        val options=listOf(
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
            "Ваш сервер" to "Navidrome или Subsonic по HTTPS",
            "Второй шанс" to "Лайки, которые не звучали две недели",
            "Музыкальный дневник" to "Время прослушивания и треки по дням",
            "Машина времени" to "По месяцам · ↑ новые лидеры среди артистов",
            "Время до старта" to "Сравнение кеша и поиска",
            "Состояние источников" to "Скорость и доступность",
            "Характер потока" to "Настроение, новизна, язык и эпоха",
            "Живая аура" to if (Settings.coverSmoke(a)) "Включена · спираль и свечение в цветах обложки" else "Выключена"
        )
        showChoiceSheet(a,title,ids.map { options[it] }) { selected ->
            val mode=ids[selected]
            when(mode) {
                6 -> TasteMapSheet.show(a,snack)
                7 -> AuraBlend.showSheet(a,snack)
                8 -> AuraJam.showSheet(a,snack)
                9 -> motion(a)
                16 -> AuraTuner.show(a, { msg -> a.auraSnack(msg) }) { onTuned?.invoke() }
                17 -> {
                    Settings.setCoverSmoke(a, !Settings.coverSmoke(a))
                    snack(if (Settings.coverSmoke(a)) "Живая аура включена" else "Живая аура выключена")
                }
                10 -> PersonalServer.show(a)
                12 -> Pulse.diary(a,false)
                13 -> Pulse.diary(a,true)
                14 -> Pulse.stats(a)
                15 -> SoundDesk.showHealth(a)
                else -> worker.execute {
                    val pool = if(mode==5 || mode==11) emptyList() else library()
                    val songs = when(mode) {
                        0,1 -> seed?.let { sequence(sound(it),pool.map(::sound),mode==1) }.orEmpty()
                        2 -> pool.shuffled().filter { t -> Tags.of(t).any { it in setOf("инструментал","акустика","lo-fi","медленная") } }.take(35)
                        3 -> pool.shuffled().filter { t -> Tags.audio(t).first >= 125 || Tags.of(t).any { it in setOf("танцевальная","быстрая") } }.take(35)
                        4 -> pool.shuffled().filter { Taste.repeats(it)<3 }.take(30)
                        11 -> Taste.forgottenFavorites(35)
                        else -> queue.map { it.track }
                    }
                    if (mode==5 && songs.isNotEmpty()) Library.addPlaylist("Капсула · "+Taste.dayKey(System.currentTimeMillis()),"Аура",songs)
                    val choices=if(mode==5) emptyList() else songs.mapIndexed { i,t ->
                        val ref=if(mode==1 && i>0) songs[i-1] else seed
                        val why=if(mode in 0..1 && ref!=null) explain(sound(ref),sound(t)) else ""
                        t.title to listOf(t.artist,why).filter { it.isNotBlank() }.joinToString(" · ")
                    }
                    a.runOnUiThread {
                        if (a.isFinishing || a.isDestroyed) return@runOnUiThread
                        if (songs.isEmpty()) snack("Недостаточно данных. Послушайте больше песен или добавьте плейлист.")
                        else if (mode==5) snack("Сохранено в плейлисты · ${songs.size}")
                        else showChoiceSheet(a,"Начать с трека",choices) { pos ->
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
