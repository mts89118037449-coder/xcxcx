package com.zagruzchik.app

import android.app.Activity
import android.app.job.*
import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.concurrent.Executors

class SoundJobs : JobService() {
    companion object {
        private const val RADAR = 23401
        private const val OFFLINE = 23402
        fun schedule(ctx: Context) = runCatching {
            val jobs = ctx.getSystemService(JobScheduler::class.java) ?: return@runCatching
            for (id in listOf(RADAR, OFFLINE)) {
                if (jobs.getPendingJob(id) != null) continue
                val job = JobInfo.Builder(id, ComponentName(ctx, SoundJobs::class.java))
                    .setPersisted(true).setPeriodic(6 * 3600000L)
                    .setRequiredNetworkType(if (id == OFFLINE) JobInfo.NETWORK_TYPE_UNMETERED else JobInfo.NETWORK_TYPE_ANY)
                if (id == OFFLINE) job.setRequiresCharging(true)
                jobs.schedule(job.build())
            }
        }
    }
    @Volatile private var offline: Thread? = null
    private var radar: JobParameters? = null
    override fun onStartJob(params: JobParameters): Boolean {
        if (params.jobId == RADAR) {
            radar = params
            ReleaseRadar.checkAsync(this, notify = true) {
                if (radar === params) { radar = null; jobFinished(params, false) }
            }
        } else {
            if (!SoundDesk.autoCache(this) || !Settings.saveLiked(this)) return false
            offline = Thread {
                try {
                    MediaCache.ensure()
                    val tracks = Library.favorites.take(120).filterNot(Taste::disliked)
                        .sortedByDescending { Taste.score(it) }.filter { !MediaCache.has(it) && Library.localFor(it) == null }
                    for (t in tracks.take(10)) {
                        if (Thread.currentThread().isInterrupted || !SoundDesk.autoCache(this) ||
                            !Settings.saveLiked(this) || !MediaCache.hasRoom(this) || SoundDesk.playing) break
                        runCatching {
                            val stream = Streams.cachedFor(t) ?: Streams.prefetch(t, full = true)?.get(20, java.util.concurrent.TimeUnit.SECONDS)
                            if (stream != null && Library.isSaved(t) && SoundDesk.autoCache(this) && offline === Thread.currentThread())
                                MediaCache.storeNow(this, t, stream, keep = false)
                        }
                    }
                } finally {
                    if (offline === Thread.currentThread()) { offline = null; jobFinished(params, false) }
                }
            }.also { it.name = "offline-likes" }
            offline?.start()
        }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean {
        if (params.jobId == RADAR) radar = null else { val worker = offline; offline = null; worker?.interrupt() }
        return false
    }
}

internal object AudioEvidence {
    fun rate(average: Int, peak: Int): String? = when {
        average >= 1000 -> "${average / 1000} кбит/с в среднем"
        peak >= 1000 -> "до ${peak / 1000} кбит/с"
        else -> null
    }
}

internal object SoundDesk {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("sounddesk", 0)
    fun autoCache(ctx: Context) = prefs(ctx).getBoolean("auto", false)
    fun toggleCache(ctx: Context) = prefs(ctx).edit().putBoolean("auto", !autoCache(ctx)).apply()
    @Volatile var playing = false
    @Volatile var activeSource = ""
    @Volatile var measuredKbps: Int? = null
    @Volatile var quality = ""
    fun displayedQuality(): String {
        val measured = measuredKbps ?: return quality
        val parts = quality.split(" · ").filter { it.isNotBlank() && "кбит/с" !in it }
        return (parts + "≈$measured кбит/с за 3 с").joinToString(" · ")
    }
    @Volatile var playingKey: String? = null
    private val io = Executors.newSingleThreadExecutor()
    private val active = java.util.concurrent.atomic.AtomicLong()
    private var started = -1L
    private var accumulated = 0L
    fun clock(active: Boolean, reset: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        if (reset) accumulated = 0L else if (started >= 0) accumulated += now - started
        started = if (active) now else -1L
    }
    fun elapsed() = accumulated + if (started >= 0) SystemClock.elapsedRealtime() - started else 0L

    fun checkpoint(ctx: Context, t: Track, pos: Long, queue: List<Playback.QItem>, index: Int) {
        if (pos < 0L || queue.isEmpty()) return
        val key = Library.key(t)
        val current = if (queue.getOrNull(index)?.track?.let(Library::key) == key) index
            else queue.indexOfFirst { Library.key(it.track) == key }
        if (current < 0) return
        val start = (current - 12).coerceAtLeast(0)
        val ticket = active.incrementAndGet()
        val items = queue.subList(start, minOf(queue.size, current + 80)).toList()
        io.execute {
            if (ticket != active.get()) return@execute
            val arr = JSONArray()
            items.forEach { q ->
                val x = q.track
                arr.put(JSONObject().put("title", x.title).put("artist", x.artist).put("duration", x.durationSec)
                    .put("cover", x.cover?.takeIf { it.startsWith("https://") && '?' !in it }))
            }
            val p = prefs(ctx)
            val signature = Http.sha1(items.map { Library.key(it.track) }.sorted().joinToString("|"))
            val history = runCatching { JSONArray(p.getString("archive","[]") ?: "[]") }.getOrDefault(JSONArray())
            val entry = JSONObject().put("items",arr).put("signature",signature).put("label",t.label)
                .put("index",current-start).put("position",pos)
            val recent = JSONArray().put(entry)
            for (j in 0 until history.length()) {
                val previous = history.optJSONObject(j) ?: continue
                if (previous.optString("signature")!=signature && recent.length()<6) recent.put(previous)
            }
            p.edit().putString("archive",recent.toString()).putString("queue", arr.toString()).putString("label", t.label)
                .putLong("position", pos).putInt("idx", current - start).apply()
        }
    }
    fun last(ctx: Context) = prefs(ctx).getString("label", null)
    fun queues(a:Activity) {
        val history = runCatching { JSONArray(prefs(a).getString("archive","[]") ?: "[]") }.getOrDefault(JSONArray())
        if (history.length()==0) { a.auraSnack("После прослушивания здесь появятся очереди"); return }
        val list = (0 until history.length()).mapNotNull { history.optJSONObject(it) }
        showChoiceSheet(a,"Последние очереди",list.map { it.optString("label") to
            ("Трек "+(it.optInt("index")+1)+" из "+it.getJSONArray("items").length()) }) { restore(a,list[it]) }
    }

    fun restore(a: Activity, saved:JSONObject?=null) {
        val p = prefs(a)
        val items = runCatching {
            val arr = saved?.optJSONArray("items") ?: JSONArray(p.getString("queue", "[]") ?: "[]")
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val t = Track(o.getString("title"), o.getString("artist"), o.optInt("duration"), cover = o.optString("cover").ifBlank { null })
                Playback.QItem(t, Library.localFor(t))
            }
        }.getOrDefault(emptyList())
        val index = saved?.optInt("index") ?: p.getInt("idx", 0)
        if (index in items.indices) Playback.restoreSaved(a, items, index, saved?.optLong("position") ?: p.getLong("position", 0L))
    }

    fun record(t: Track, ms: Long, end: Long = System.currentTimeMillis()) {
        if (ms <= 0) return
        io.execute {
            val p = prefs(App.instance)
            val cutoff = "day_" + Taste.dayKey(end - 365 * 86400000L)
            val today = Taste.dayKey(end)
            if (p.getString("purged", null) != today) {
                val editor = p.edit().putString("purged", today)
                p.all.keys.filter { it.startsWith("day_") && it < cutoff }.forEach { editor.remove(it) }
                editor.apply()
            }
            var until = end
            var left = ms.coerceAtMost(86400000L)
            while (left > 0) {
                val c = Calendar.getInstance().apply { timeInMillis = until - 1 }
                val part = minOf(left, 1L + c.get(Calendar.MINUTE)*60000L + c.get(Calendar.SECOND)*1000L + c.get(Calendar.MILLISECOND))
                if (part <= 0) break
                val k = "day_" + Taste.dayKey(until - 1)
                val data = runCatching { JSONObject(p.getString(k, "{}") ?: "{}") }.getOrDefault(JSONObject())
                val id = Http.sha1(Library.key(t))
                val row = data.optJSONObject(id) ?: JSONObject().put("artist", t.artist).put("name", t.title)
                val hour = Calendar.getInstance().apply { timeInMillis = until-1 }.get(Calendar.HOUR_OF_DAY)
                row.put("h$hour",row.optLong("h$hour")+part)
                row.put("time", row.optLong("time") + part)
                if (ms >= 30000 && until == end) row.put("plays", row.optInt("plays") + 1)
                data.put(id, row)
                p.edit().putString(k, data.toString()).apply()
                left -= part
                until -= part
            }
        }
    }

    fun timeTravel(ctx:Context):List<Track> {
        val p = prefs(ctx)
        val today = Calendar.getInstance()
        val matches = mutableListOf<Track>()
        for (months in 1..12) {
            val date = (today.clone() as Calendar).apply { add(Calendar.MONTH,-months) }
            if (date.get(Calendar.DAY_OF_MONTH) != today.get(Calendar.DAY_OF_MONTH)) continue
            val data = runCatching { JSONObject(p.getString("day_"+Taste.dayKey(date.timeInMillis),"{}") ?: "{}") }.getOrNull() ?: continue
            data.keys().forEach { key ->
                val row = data.optJSONObject(key)
                if (row != null && row.optLong("time") >= 30000 && row.optString("name").isNotBlank())
                    matches += Track(row.optString("name"),row.optString("artist"))
            }
        }
        return matches
    }

    fun weeklyMs(ctx: Context): Long {
        val date = Calendar.getInstance()
        var sum = 0L
        repeat(7) {
            val data = runCatching { JSONObject(prefs(ctx).getString("day_" + Taste.dayKey(date.timeInMillis), "{}") ?: "{}") }.getOrDefault(JSONObject())
            data.keys().forEach { key -> sum += data.optJSONObject(key)?.optLong("time") ?: 0L }
            date.add(Calendar.DAY_OF_YEAR, -1)
        }
        return sum
    }

    fun summary(ctx: Context, days: Int): String {
        val p = prefs(ctx)
        val artists = mutableMapOf<String, Long>()
        val songs = mutableMapOf<String, Long>()
        val previous = mutableSetOf<String>()
        val earlierSongs = mutableMapOf<String,Long>()
        val moods = mutableMapOf<String, Long>()
        val hours = LongArray(24)
        val repeats = mutableMapOf<String,Int>()
        var total = 0L
        var last = 0L
        var plays = 0
        val date = Calendar.getInstance()
        repeat(if(days<=30) days*2 else days) { i ->
            val data = runCatching { JSONObject(p.getString("day_" + Taste.dayKey(date.timeInMillis), "{}") ?: "{}") }.getOrDefault(JSONObject())
            data.keys().forEach { key ->
                val row = data.getJSONObject(key)
                val artist = row.optString("artist")
                val time = row.optLong("time")
                if (i < days) {
                    total += time
                    plays += row.optInt("plays")
                    for (hour in hours.indices) hours[hour] += row.optLong("h$hour")
                    val label = row.optString("name")+" · "+artist
                    repeats[label] = (repeats[label] ?: 0) + row.optInt("plays")
                    val tags = Tags.of(Track(row.optString("name"), artist))
                    val mood = when {
                        tags.any { it in setOf("быстрая", "танцевальная", "hardstyle", "speed up") } -> "Энергичное"
                        tags.any { it in setOf("акустика", "медленная", "lo-fi", "slowed") } -> "Спокойное"
                        tags.any { it in setOf("джаз", "соул", "r&b") } -> "Мягкое"
                        else -> null
                    }
                    if (mood != null) moods.merge(mood, time, Long::plus)
                    if (artist.isNotBlank()) artists.merge(artist, time, Long::plus)
                    songs.merge(row.optString("name") + " · " + artist, time, Long::plus)
                }
                if (i>=days) {
                    last += time
                    if(artist.isNotBlank()) previous += artist
                    earlierSongs.merge(row.optString("name")+" · "+artist,time,Long::plus)
                }
            }
            date.add(Calendar.DAY_OF_YEAR, -1)
        }
        if (total == 0L) return "После первой завершённой песни здесь появится статистика."
        val top = artists.maxByOrNull { it.value }?.key
        val song = songs.maxByOrNull { it.value }?.key
        val artistTime = artists.values.sum().toDouble()
        val diversity = if (artistTime > 0) 100 * (1 - artists.values.sumOf { val share = it / artistTime; share * share }) else null
        return listOfNotNull(
            "${total / 60000} мин ${total / 1000 % 60} с  ·  от 30 с — $plays",
            "Треков · ${songs.size}   Исполнителей · ${artists.size}",
            diversity?.let { "Разнообразие · %.0f%%".format(it) },
            moods.maxByOrNull { it.value }?.let { "Настроение · ${it.key}" },
            hours.indices.maxByOrNull { hours[it] }?.takeIf { hours[it]>0 }?.let { "Пик прослушивания · %02d:00".format(it) },
            repeats.maxByOrNull { it.value }?.takeIf { it.value>1 }?.let { "На повторе · "+it.key+" × "+it.value },
            top?.let { "Исполнитель · $it" }, song?.let { "Трек · $it" },
            if (last > 0) "К предыдущему периоду · %+.0f%%".format((total.toDouble() / last - 1) * 100) else null,
            if(previous.isNotEmpty() && artists.isNotEmpty()) "Новые относительно прошлого периода · ${100*artists.keys.count { it !in previous }/artists.size}% артистов" else null,
            if(last>0) songs.entries.filter { it.key in earlierSongs }.map { it.key to it.value-earlierSongs.getValue(it.key) }
                .maxByOrNull { it.second }?.takeIf { it.second>=60000 }?.let { "Рост · ${it.first} (+${it.second/60000} мин)" } else null,
            if (days == 7 && previous.isNotEmpty()) artists.entries.filter { it.key !in previous }.maxByOrNull { it.value }?.let { "Открытие недели · ${it.key}" } else null
        ).joinToString("\n")
    }

    fun showHealth(a: Activity, vpn: Boolean = Net.vpnActive()) {
        VpnSourceMemory.warmUp(a)
        val names = (WebSearch.playbackSources.keys + listOf("Zaycev","Hitmotop","Muzofond","LightAudio","JioSaavn","Audius","VK","Yandex","Telegram","SoundCloud","YouTube","YouTube Music")).distinct()
        val sorted = VpnSourceMemory.orderSources(vpn, names, skipCoolingDown=false)
        val rows = sorted.map { name ->
            val h = VpnSourceMemory.health(vpn,name)
            val rate = when {
                h == null || h.totalCount == 0 -> "Нет замеров"
                h.okCount == 0 -> "Нет успешных ответов · попыток ${h.totalCount}"
                else -> "${(100*h.successRate).toInt()}% · ${h.okCount} из ${h.totalCount} · ${h.avgMs} мс"
            } + if (VpnSourceMemory.isCoolingDown(vpn,name)) " · пауза" else ""
            val observed = prefs(a).getString("format_${vpn}_$name", null)
            name to listOfNotNull(rate, observed).joinToString(" · ")
        }
        showChoiceSheet(a, if (vpn) "Источники · VPN" else "Источники · без VPN",
            listOf((if (vpn) "Показать без VPN" else "Показать с VPN") to "Успешные ответы и среднее время") + rows) {
            if (it == 0) showHealth(a, !vpn)
            else {
                val name = sorted[it - 1]
                val details = listOf(false, true).map { mode ->
                    val h = VpnSourceMemory.health(mode, name)
                    val label = if (mode) "С VPN" else "Без VPN"
                    label to buildList {
                        if (h == null || h.totalCount == 0) add("Нет замеров")
                        else {
                            add("Успешно ${h.okCount} из ${h.totalCount}")
                            if (h.okCount > 0) add("В среднем ${h.avgMs} мс")
                            if (h.updated > 0) add("Замер · " + java.text.DateFormat.getDateTimeInstance().format(java.util.Date(h.updated)))
                        }
                        prefs(a).getString("format_${mode}_$name", null)?.let { add("Последний формат · $it") }
                    }.joinToString("\n")
                }
                showChoiceSheet(a, name, details + ("К списку источников" to "По данным этого устройства")) { showHealth(a, vpn) }
            }
        }
    }
}
