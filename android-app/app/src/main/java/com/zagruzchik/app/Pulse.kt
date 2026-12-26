package com.zagruzchik.app

import android.app.Activity
import android.content.Context
import org.json.JSONObject
import java.util.concurrent.Executors
import kotlin.math.ln

internal object Pulse {
    private val io = Executors.newSingleThreadExecutor()
    data class Play(val track:Track,val ms:Long,val plays:Int)
    data class Period(val name:String,val tracks:List<Play>) {
        val total = tracks.sumOf { it.ms }
        val artists = run {
            val merged = LinkedHashMap<String, Long>()
            tracks.filter { it.track.artist.isNotBlank() }
                .groupBy { Library.artistGroupKey(it.track.artist).ifEmpty { it.track.artist.trim().lowercase() } }
                .values.forEach { rows ->
                    val display = Library.pickArtistDisplayName(
                        rows.map { Library.mainArtist(it.track.artist).ifBlank { it.track.artist.trim() } }
                    )
                    if (display.isNotEmpty()) merged[display] = (merged[display] ?: 0L) + rows.sumOf { it.ms }
                }
            merged.entries.sortedByDescending { it.value }
        }
    }
    fun periods(data:Map<String,*>,months:Boolean):List<Period> {
        val byDate = mutableMapOf<String,MutableMap<String,Play>>()
        data.forEach { (key,raw) ->
            if (!key.startsWith("day_") || key.length!=14 || raw !is String) return@forEach
            val doc=runCatching { JSONObject(raw) }.getOrNull() ?: return@forEach
            val rows=byDate.getOrPut(key.substring(4,if(months) 11 else 14)) { mutableMapOf() }
            for(id in doc.keys()) {
                val item=doc.optJSONObject(id) ?: continue
                val name=item.optString("name")
                val ms=item.optLong("time")
                if(name.isBlank() || ms<=0) continue
                val prev=rows[id]
                rows[id]=Play(Track(name,item.optString("artist")),ms+(prev?.ms?:0),item.optInt("plays")+(prev?.plays?:0))
            }
        }
        return byDate.map { (date,m) -> Period(date,m.values.sortedByDescending { it.ms }) }
            .filter { it.tracks.isNotEmpty() }.sortedByDescending { it.name }
    }

    fun diary(a:Activity,months:Boolean) {
        io.execute {
            val rows=periods(a.getSharedPreferences("sounddesk",0).all,months).take(if(months) 13 else 31)
            a.runOnUiThread {
                if(a.isFinishing || a.isDestroyed) return@runOnUiThread
                if(rows.isEmpty()) { a.auraSnack("Завершите прослушивание первой песни"); return@runOnUiThread }
                showChoiceSheet(a,if(months) "Машина времени" else "Музыкальный дневник",rows.mapIndexed { i,p ->
                    val past=rows.getOrNull(i+1)?.artists?.take(5)?.map { it.key }.orEmpty()
                    val leaders=p.artists.take(3).joinToString(", ") {
                        if(months && past.isNotEmpty() && it.key !in past) "↑ "+it.key else it.key
                    }
                    "${p.name}  ·  ${duration(p.total)}" to leaders.ifBlank { p.tracks.first().track.title }
                }) { i ->
                    val tracks=rows[i].tracks.take(60)
                    showChoiceSheet(a,rows[i].name,tracks.map { it.track.title to
                        "${it.track.artist} · ${duration(it.ms)} · от 30 с × ${it.plays}" }) { pos ->
                        Playback.playQueue(a,tracks.map { Playback.QItem(it.track, Library.localFor(it.track)) },pos)
                    }
                }
            }
        }
    }
    private fun duration(ms:Long)=if(ms<60000) "${ms/1000} с" else "${ms/60000} мин"

    fun recentWeight(days:Double,count:Int):Double =
        ln(1.0+count.coerceIn(0,8))*when { days<7 -> 1.0; days<30 -> 0.55; else -> 0.1 }

    fun latency(values:List<Long>):String {
        val s=values.filter { it>0 }.sorted()
        if(s.isEmpty()) return "Пока нет замеров"
        val median=(s[s.size/2]+s[(s.size-1)/2])/2
        return "Медиана ${median} мс · 90% до ${s[(s.size*9-1)/10]} мс · 95% до ${s[(s.size*19-1)/20]} мс · всего ${s.size}"
    }
    private fun times(ctx:Context,key:String)=ctx.getSharedPreferences("starts13",0)
        .getString(key,"").orEmpty().split(',').mapNotNull { it.toLongOrNull() }
    fun record(ctx:Context,ms:Long,cached:Boolean,vpn:Boolean) {
        if(ms !in 1L..120000L) return
        val key="$vpn-$cached"
        io.execute {
            val list=(times(ctx,key)+ms).takeLast(60)
            ctx.getSharedPreferences("starts13",0).edit().putString(key,list.joinToString(",")).apply()
        }
    }
    fun stats(a:Activity) {
        val rows=listOf(false,true).flatMap { vpn -> listOf(true,false).map { ready ->
            (if(vpn) "VPN" else "Без VPN")+" · "+(if(ready) "готовый трек" else "поиск") to latency(times(a,"$vpn-$ready"))
        } }
        showChoiceSheet(a,"Время до старта",rows+("Ответы источников" to "Успехи и время поиска")) {
            SoundDesk.showHealth(a,if(it<4) it>=2 else Net.vpnActive())
        }
    }
}
