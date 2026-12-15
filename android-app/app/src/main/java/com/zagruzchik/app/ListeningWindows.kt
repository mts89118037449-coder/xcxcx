package com.zagruzchik.app

import org.json.JSONArray
import kotlin.math.ln

/** Timestamp is the completion time. Replay of a profile must not duplicate evidence. */
internal class ListeningWindows {
    private data class Event(val key:String, val at:Long)
    private val events = LinkedHashSet<Event>()
    private var cached = emptyMap<String,Double>()
    private var validUntil = 0L
    private var calculated = 0L
    private val day = 86_400_000L
    private fun add(e:Event) {
        if (events.add(e)) validUntil = 0
        if (events.size > 12000) events.iterator().run { next(); remove() }
    }
    fun record(key:String, now:Long) = add(Event(key,now))
    fun merge(rows:JSONArray?, now:Long) {
        if (rows == null) return
        val merged = events.toMutableSet()
        for (i in maxOf(0,rows.length()-12000) until rows.length()) {
            val row = rows.optJSONArray(i) ?: continue
            val key = row.optString(0)
            val at = row.optLong(1)
            if (key.length in 1..512 && at in (now-366*day)..now) merged.add(Event(key,at))
        }
        events.clear()
        merged.sortedBy { it.at }.takeLast(12000).forEach(::add)
        validUntil = 0
    }
    fun export() = JSONArray().apply {
        events.forEach { put(JSONArray().put(it.key).put(it.at)) }
    }
    fun profile(now:Long):Map<String,Double> {
        if (now >= calculated && now < validUntil) return cached
        val counts = Array(3) { HashMap<String,Int>() }
        val limits = longArrayOf(3*day,30*day,366*day)
        calculated = now
        validUntil = now + 3600000
        for (event in events) {
            val age = now-event.at
            if (age < 0) continue
            val bucket = limits.indexOfFirst { age < it }
            if (bucket < 0) continue
            validUntil = minOf(validUntil,event.at+limits[bucket])
            counts[bucket].merge(event.key,1,Int::plus)
        }
        val weights = doubleArrayOf(.45,.35,.20)
        val active = counts.indices.sumOf { if(counts[it].isEmpty()) 0.0 else weights[it] }
        val result = HashMap<String,Double>()
        counts.forEachIndexed { i, c ->
            val scaled = c.mapValues { ln(1.0+it.value.coerceAtMost(12)) }
            val total = scaled.values.sum()
            scaled.forEach { (key,value) -> result.merge(key,weights[i]/active*value/total,Double::plus) }
        }
        cached = result
        return cached
    }
}
