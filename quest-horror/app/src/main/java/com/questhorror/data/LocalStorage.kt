package com.questhorror.data

import android.content.Context
import com.questhorror.model.PartyRecord
import com.questhorror.model.PartySettings
import com.questhorror.model.Player
import com.questhorror.model.PlayerFinale
import com.questhorror.model.QuestDuration
import com.questhorror.model.QuestPoint
import com.questhorror.model.Role
import com.questhorror.model.ScareLevel
import com.questhorror.model.ScenarioProgress
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Локальное хранилище приложения в приватном каталоге filesDir.
 * Голосовые профили и хроника ночей никогда не покидают устройство.
 */
class LocalStorage(context: Context) {

    private val rootDir = File(context.filesDir, "questhorror").apply { mkdirs() }
    private val playersFile = File(rootDir, "players.json")
    private val pointsFile = File(rootDir, "points.json")
    private val settingsFile = File(rootDir, "settings.json")
    private val sessionFile = File(rootDir, "session_meta.json")
    private val historyFile = File(rootDir, "history.json")
    private val flagsFile = File(rootDir, "flags.json")
    private val usedContentFile = File(rootDir, "used_content.json")

    data class SavedSession(
        val seed: Long,
        val scenarioId: String,
        val chapter: Int,
        val fearLevel: Int,
        val playerIds: List<String>,
        val pointIds: List<String>,
        val settings: PartySettings,
        val roles: Map<String, String>,
        val mistakes: Map<String, Int>,
        val violations: Map<String, Int>,
        val trust: Map<String, Int>,
        val choices: List<String>,
        val strangerEvents: Int
    )

    fun isOnboardingCompleted(): Boolean {
        if (!flagsFile.isFile) return false
        return runCatching {
            JSONObject(flagsFile.readText(Charsets.UTF_8)).optBoolean("onboardingCompleted", false)
        }.getOrDefault(false)
    }

    fun setOnboardingCompleted(completed: Boolean) {
        flagsFile.writeText(JSONObject().put("onboardingCompleted", completed).toString(2), Charsets.UTF_8)
    }

    fun loadPlayers(): List<Player> {
        if (!playersFile.isFile) return emptyList()
        return runCatching {
            val arr = JSONArray(playersFile.readText(Charsets.UTF_8))
            List(arr.length()) { i ->
                val obj = arr.getJSONObject(i)
                val embArr = obj.optJSONArray("voiceEmbedding")
                val emb = if (embArr != null && embArr.length() > 0) {
                    FloatArray(embArr.length()) { j -> embArr.getDouble(j).toFloat() }
                } else null
                Player(
                    id = obj.getString("id"),
                    name = obj.getString("name"),
                    voiceEmbedding = emb,
                    voiceSpread = obj.optDouble("voiceSpread", 0.14).toFloat(),
                    role = obj.optString("role").takeIf { it.isNotBlank() }?.let {
                        runCatching { Role.valueOf(it) }.getOrNull()
                    }
                )
            }
        }.getOrDefault(emptyList())
    }

    fun savePlayers(players: List<Player>) {
        val arr = JSONArray()
        for (p in players) {
            val obj = JSONObject()
                .put("id", p.id)
                .put("name", p.name)
                .put("voiceSpread", p.voiceSpread.toDouble())
            p.role?.let { obj.put("role", it.name) }
            p.voiceEmbedding?.let { emb ->
                val embArr = JSONArray()
                for (v in emb) embArr.put(v.toDouble())
                obj.put("voiceEmbedding", embArr)
            }
            arr.put(obj)
        }
        playersFile.writeText(arr.toString(2), Charsets.UTF_8)
    }

    fun loadPoints(): List<QuestPoint> {
        if (!pointsFile.isFile) {
            val defaults = defaultSafePoints()
            savePoints(defaults)
            return defaults
        }
        return runCatching {
            val arr = JSONArray(pointsFile.readText(Charsets.UTF_8))
            List(arr.length()) { i ->
                val obj = arr.getJSONObject(i)
                QuestPoint(
                    id = obj.getString("id"),
                    room = obj.getString("room"),
                    place = obj.getString("place"),
                    canTouch = obj.optBoolean("canTouch", true),
                    canBring = obj.optBoolean("canBring", false),
                    safeInDark = obj.optBoolean("safeInDark", true)
                )
            }
        }.getOrDefault(defaultSafePoints())
    }

    fun savePoints(points: List<QuestPoint>) {
        val arr = JSONArray()
        for (pt in points) {
            arr.put(
                JSONObject()
                    .put("id", pt.id)
                    .put("room", pt.room)
                    .put("place", pt.place)
                    .put("canTouch", pt.canTouch)
                    .put("canBring", pt.canBring)
                    .put("safeInDark", pt.safeInDark)
            )
        }
        pointsFile.writeText(arr.toString(2), Charsets.UTF_8)
    }

    fun loadSettings(): PartySettings {
        if (!settingsFile.isFile) return PartySettings()
        return runCatching {
            parseSettings(JSONObject(settingsFile.readText(Charsets.UTF_8)))
        }.getOrDefault(PartySettings())
    }

    fun saveSettings(settings: PartySettings) {
        settingsFile.writeText(serializeSettings(settings).toString(2), Charsets.UTF_8)
    }

    fun loadHistory(): List<PartyRecord> {
        if (!historyFile.isFile) return emptyList()
        return runCatching {
            val arr = JSONArray(historyFile.readText(Charsets.UTF_8))
            List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                val finArr = o.optJSONArray("finales") ?: JSONArray()
                val finales = List(finArr.length()) { j ->
                    val fo = finArr.getJSONObject(j)
                    PlayerFinale(
                        playerId = fo.optString("playerId"),
                        playerName = fo.optString("playerName"),
                        role = runCatching { Role.valueOf(fo.optString("role", "WITNESS")) }.getOrDefault(Role.WITNESS),
                        finalId = fo.optString("finalId"),
                        finalTitle = fo.optString("finalTitle"),
                        finalText = fo.optString("finalText"),
                        mistakes = fo.optInt("mistakes", 0),
                        violations = fo.optInt("violations", 0),
                        trust = fo.optInt("trust", 0),
                        avgResponseSec = fo.optInt("avgResponseSec", 0)
                    )
                }
                PartyRecord(
                    id = o.getString("id"),
                    timestampMs = o.optLong("timestampMs", 0L),
                    seed = o.optLong("seed", 0L),
                    scenarioId = o.optString("scenarioId"),
                    scenarioTitle = o.optString("scenarioTitle"),
                    durationName = o.optString("durationName"),
                    scareLevelName = o.optString("scareLevelName"),
                    strangerEvents = o.optInt("strangerEvents", 0),
                    finales = finales
                )
            }.sortedByDescending { it.timestampMs }
        }.getOrDefault(emptyList())
    }

    fun addPartyRecord(record: PartyRecord) {
        val updated = (listOf(record) + loadHistory()).take(100)
        val arr = JSONArray()
        for (r in updated) {
            val finArr = JSONArray()
            for (f in r.finales) {
                finArr.put(
                    JSONObject()
                        .put("playerId", f.playerId)
                        .put("playerName", f.playerName)
                        .put("role", f.role.name)
                        .put("finalId", f.finalId)
                        .put("finalTitle", f.finalTitle)
                        .put("finalText", f.finalText)
                        .put("mistakes", f.mistakes)
                        .put("violations", f.violations)
                        .put("trust", f.trust)
                        .put("avgResponseSec", f.avgResponseSec)
                )
            }
            arr.put(
                JSONObject()
                    .put("id", r.id)
                    .put("timestampMs", r.timestampMs)
                    .put("seed", r.seed)
                    .put("scenarioId", r.scenarioId)
                    .put("scenarioTitle", r.scenarioTitle)
                    .put("durationName", r.durationName)
                    .put("scareLevelName", r.scareLevelName)
                    .put("strangerEvents", r.strangerEvents)
                    .put("finales", finArr)
            )
        }
        historyFile.writeText(arr.toString(2), Charsets.UTF_8)
    }

    fun loadUsedContentIds(): Set<String> {
        if (!usedContentFile.isFile) return emptySet()
        return runCatching {
            val arr = JSONArray(usedContentFile.readText(Charsets.UTF_8))
            buildSet {
                for (i in 0 until arr.length()) {
                    val v = arr.optString(i).trim()
                    if (v.isNotEmpty()) add(v)
                }
            }
        }.getOrDefault(emptySet())
    }

    fun addUsedContentIds(ids: Collection<String>, maxTracked: Int = 260) {
        val cleanNew = ids.map { it.trim() }.filter { it.isNotEmpty() }
        if (cleanNew.isEmpty()) return
        val existingList = if (usedContentFile.isFile) {
            runCatching {
                val arr = JSONArray(usedContentFile.readText(Charsets.UTF_8))
                List(arr.length()) { arr.optString(it).trim() }.filter { it.isNotEmpty() }
            }.getOrDefault(emptyList())
        } else emptyList()
        val merged = (existingList.filter { it !in cleanNew } + cleanNew).takeLast(maxTracked)
        usedContentFile.writeText(JSONArray(merged).toString(), Charsets.UTF_8)
    }

    fun loadLastNightMemory(): String? {
        val last = loadHistory().firstOrNull() ?: return null
        val worst = last.finales.maxByOrNull { it.mistakes + it.violations * 2 } ?: return null
        return if (worst.mistakes > 0 || worst.violations > 0) {
            "В прошлую ночь в истории «${last.scenarioTitle}» ${worst.playerName} ошибся чаще остальных. Посмотрим, как он справится сегодня."
        } else {
            "Я всё ещё помню прошлую ночь в истории «${last.scenarioTitle}». Сегодня будет сложнее."
        }
    }

    fun loadScenarioProgress(): Map<String, ScenarioProgress> {
        val history = loadHistory()
        val grouped = history.groupBy { it.scenarioId }
        return grouped.mapValues { (sid, list) ->
            ScenarioProgress(
                scenarioId = sid,
                playCount = list.size,
                unlockedFinals = list.flatMap { r -> r.finales.map { it.finalId } }.toSet()
            )
        }
    }

    fun loadSavedSession(): SavedSession? {
        if (!sessionFile.isFile) return null
        return runCatching {
            val obj = JSONObject(sessionFile.readText(Charsets.UTF_8))
            SavedSession(
                seed = obj.getLong("seed"),
                scenarioId = obj.getString("scenarioId"),
                chapter = obj.getInt("chapter"),
                fearLevel = obj.optInt("fearLevel", 0),
                playerIds = obj.getJSONArray("playerIds").let { a -> List(a.length()) { a.getString(it) } },
                pointIds = obj.getJSONArray("pointIds").let { a -> List(a.length()) { a.getString(it) } },
                settings = parseSettings(obj.getJSONObject("settings")),
                roles = obj.optJSONObject("roles").toStringMap(),
                mistakes = obj.optJSONObject("mistakes").toIntMap(),
                violations = obj.optJSONObject("violations").toIntMap(),
                trust = obj.optJSONObject("trust").toIntMap(),
                choices = obj.optJSONArray("choices")?.let { a -> List(a.length()) { a.getString(it) } }.orEmpty(),
                strangerEvents = obj.optInt("strangerEvents", 0)
            )
        }.getOrNull()
    }

    fun saveSession(session: SavedSession) {
        val obj = JSONObject()
            .put("seed", session.seed)
            .put("scenarioId", session.scenarioId)
            .put("chapter", session.chapter)
            .put("fearLevel", session.fearLevel)
            .put("playerIds", JSONArray(session.playerIds))
            .put("pointIds", JSONArray(session.pointIds))
            .put("settings", serializeSettings(session.settings))
            .put("roles", JSONObject(session.roles))
            .put("mistakes", JSONObject(session.mistakes))
            .put("violations", JSONObject(session.violations))
            .put("trust", JSONObject(session.trust))
            .put("choices", JSONArray(session.choices))
            .put("strangerEvents", session.strangerEvents)
        sessionFile.writeText(obj.toString(2), Charsets.UTF_8)
    }

    fun clearSession() {
        if (sessionFile.exists()) sessionFile.delete()
    }

    private fun serializeSettings(s: PartySettings): JSONObject =
        JSONObject()
            .put("duration", s.duration.name)
            .put("scareLevel", s.scareLevel.name)
            .put("teenSafeMode", s.teenSafeMode)
            .put("volumeLimitPercent", s.volumeLimitPercent)
            .put("flashEnabled", s.flashEnabled)
            .put("vibrationEnabled", s.vibrationEnabled)
            .put("scenarioId", s.scenarioId ?: "")
            .put("phoneBaseMode", s.phoneBaseMode)
            .put("subtitlesAlways", s.subtitlesAlways)
            .apply { s.customSeed?.let { put("customSeed", it) } }

    private fun parseSettings(obj: JSONObject): PartySettings = PartySettings(
        duration = runCatching { QuestDuration.valueOf(obj.optString("duration", "NORMAL")) }
            .getOrDefault(QuestDuration.NORMAL),
        scareLevel = runCatching { ScareLevel.valueOf(obj.optString("scareLevel", "NORMAL")) }
            .getOrDefault(ScareLevel.NORMAL),
        teenSafeMode = obj.optBoolean("teenSafeMode", false),
        volumeLimitPercent = obj.optInt("volumeLimitPercent", 85).coerceIn(40, 100),
        flashEnabled = obj.optBoolean("flashEnabled", true),
        vibrationEnabled = obj.optBoolean("vibrationEnabled", true),
        scenarioId = obj.optString("scenarioId", "extra_player").takeIf { it.isNotBlank() },
        customSeed = if (obj.has("customSeed")) obj.optLong("customSeed") else null,
        phoneBaseMode = obj.optBoolean("phoneBaseMode", true),
        subtitlesAlways = obj.optBoolean("subtitlesAlways", true)
    )

    private fun JSONObject?.toStringMap(): Map<String, String> {
        if (this == null) return emptyMap()
        val map = mutableMapOf<String, String>()
        keys().forEach { k -> map[k] = optString(k) }
        return map
    }

    private fun JSONObject?.toIntMap(): Map<String, Int> {
        if (this == null) return emptyMap()
        val map = mutableMapOf<String, Int>()
        keys().forEach { k -> map[k] = optInt(k, 0) }
        return map
    }

    companion object {
        fun defaultSafePoints(): List<QuestPoint> = listOf(
            QuestPoint("pt_mirror", "Прихожая", "Зеркало", canTouch = true, canBring = false, safeInDark = true),
            QuestPoint("pt_fridge", "Кухня", "Холодильник", canTouch = true, canBring = false, safeInDark = true),
            QuestPoint("pt_sofa", "Гостиная", "Диван и подушка", canTouch = true, canBring = true, safeInDark = true),
            QuestPoint("pt_wardrobe", "Спальня", "Шкаф", canTouch = true, canBring = false, safeInDark = true),
            QuestPoint("pt_bookshelf", "Комната", "Книжная полка", canTouch = true, canBring = true, safeInDark = true),
            QuestPoint("pt_door", "Прихожая", "Входная дверь (изнутри)", canTouch = true, canBring = false, safeInDark = true),
            QuestPoint("pt_table", "Кухня", "Обеденный стол", canTouch = true, canBring = true, safeInDark = true)
        )
    }
}
