package com.questhorror.data

import android.content.Context
import com.questhorror.model.ChoiceOption
import com.questhorror.model.FinalTemplate
import com.questhorror.model.FoundPhoneHook
import com.questhorror.model.Role
import com.questhorror.model.Scenario
import com.questhorror.model.ScenarioScript
import com.questhorror.model.ScenarioTaskTemplate
import com.questhorror.model.TaskType
import org.json.JSONArray
import org.json.JSONObject

/**
 * Загрузчик и парсер сценариев из JSON.
 * Метод parseScenarios работает без Android-контекста (удобно для JVM unit-тестов).
 */
object ScenarioRepository {

    private const val ASSETS_FILE = "scenarios.json"

    fun loadFromAssets(context: Context): List<Scenario> {
        val raw = context.assets.open(ASSETS_FILE).bufferedReader(Charsets.UTF_8).use { it.readText() }
        return parseScenarios(raw)
    }

    fun parseScenarios(json: String): List<Scenario> {
        val array = JSONArray(json)
        val result = ArrayList<Scenario>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.getJSONObject(i)
            result += parseScenario(obj)
        }
        // Каталог 2.1.0: 60 авторских + 60 генерируемых = 120 сценариев (>100 по ТЗ Danil).
        return ScenarioExpansion.expand(result)
    }

    private fun parseScenario(obj: JSONObject): Scenario {
        val roles = obj.getJSONArray("roles").toStringList().mapNotNull { name ->
            runCatching { Role.valueOf(name.uppercase()) }.getOrNull()
        }
        val taskTypes = obj.getJSONArray("taskTypes").toStringList().mapNotNull { name ->
            runCatching { TaskType.valueOf(name.uppercase()) }.getOrNull()
        }
        val scriptObj = obj.optJSONObject("script")
        return Scenario(
            id = obj.getString("id"),
            family = obj.getString("family"),
            title = obj.getString("title"),
            secret = obj.getString("secret"),
            roles = roles.ifEmpty { listOf(Role.TRUSTED, Role.SUSPECT, Role.MARKED, Role.WITNESS) },
            taskTypes = taskTypes.ifEmpty { listOf(TaskType.RIDDLE, TaskType.FIND, TaskType.SILENCE, TaskType.CHOICE, TaskType.PERSONAL) },
            soundPalette = obj.optJSONArray("soundPalette")?.toStringList().orEmpty(),
            narratorAttitude = obj.optString("narratorAttitude", "knows_more_than_says"),
            finals = obj.optJSONArray("finals")?.toStringList().orEmpty(),
            script = if (scriptObj != null) parseScript(scriptObj) else ScenarioScript()
        )
    }

    private fun parseScript(obj: JSONObject): ScenarioScript {
        val defaultHook = FoundPhoneHook()
        val foundPhoneHook = obj.optJSONObject("foundPhoneHook")?.let { h ->
            FoundPhoneHook(
                lockTime = h.optString("lockTime", defaultHook.lockTime).ifBlank { defaultHook.lockTime },
                batteryPercent = h.optInt("batteryPercent", defaultHook.batteryPercent).coerceIn(1, 100),
                callerOrApp = h.optString("callerOrApp", defaultHook.callerOrApp).ifBlank { defaultHook.callerOrApp },
                notificationTitle = h.optString("notificationTitle", defaultHook.notificationTitle).ifBlank { defaultHook.notificationTitle },
                messagePreview = h.optString("messagePreview", defaultHook.messagePreview).ifBlank { defaultHook.messagePreview },
                openingWhisper = h.optString("openingWhisper", defaultHook.openingWhisper).ifBlank { defaultHook.openingWhisper }
            )
        } ?: defaultHook

        val introLines = obj.optJSONArray("introLines")?.toStringList().orEmpty()
        val falseFinaleLine = obj.optString("falseFinaleLine", "")
        val climaxLine = obj.optString("climaxLine", "")

        val roleWhispers = mutableMapOf<Role, String>()
        obj.optJSONObject("roleWhispers")?.let { mapObj ->
            val keys = mapObj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val role = runCatching { Role.valueOf(key.uppercase()) }.getOrNull() ?: continue
                roleWhispers[role] = mapObj.getString(key)
            }
        }

        val taskTemplates = mutableMapOf<TaskType, List<ScenarioTaskTemplate>>()
        obj.optJSONObject("taskTemplates")?.let { templatesObj ->
            val keys = templatesObj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val type = runCatching { TaskType.valueOf(key.uppercase()) }.getOrNull() ?: continue
                val arr = templatesObj.getJSONArray(key)
                val list = mutableListOf<ScenarioTaskTemplate>()
                for (i in 0 until arr.length()) {
                    list += parseTaskTemplate(arr.getJSONObject(i))
                }
                if (list.isNotEmpty()) taskTemplates[type] = list
            }
        }

        val finalTexts = mutableMapOf<String, FinalTemplate>()
        obj.optJSONObject("finalTexts")?.let { finalsObj ->
            val keys = finalsObj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val item = finalsObj.getJSONObject(key)
                finalTexts[key] = FinalTemplate(
                    id = key,
                    title = item.optString("title", key),
                    text = item.optString("text", "")
                )
            }
        }

        return ScenarioScript(
            foundPhoneHook = foundPhoneHook,
            introLines = introLines,
            falseFinaleLine = falseFinaleLine,
            climaxLine = climaxLine,
            roleWhispers = roleWhispers,
            taskTemplates = taskTemplates,
            finalTexts = finalTexts
        )
    }

    private fun parseTaskTemplate(obj: JSONObject): ScenarioTaskTemplate {
        val choicesArr = obj.optJSONArray("choiceOptions")
        val choices = mutableListOf<ChoiceOption>()
        if (choicesArr != null) {
            for (i in 0 until choicesArr.length()) {
                val c = choicesArr.getJSONObject(i)
                choices += ChoiceOption(
                    id = c.getString("id"),
                    label = c.getString("label"),
                    keywords = c.optJSONArray("keywords")?.toStringList().orEmpty(),
                    reactionLine = c.optString("reactionLine", ""),
                    trustDelta = c.optInt("trustDelta", 0),
                    fearDelta = c.optInt("fearDelta", 0)
                )
            }
        }
        return ScenarioTaskTemplate(
            title = obj.optString("title", "Глава"),
            prompt = obj.optString("prompt", ""),
            whisperHint = obj.optString("whisperHint", ""),
            expectedAnswers = obj.optJSONArray("expectedAnswers")?.toStringList().orEmpty(),
            nearAnswers = obj.optJSONArray("nearAnswers")?.toStringList().orEmpty(),
            correctLine = obj.optString("correctLine", "Хорошо. Идём дальше."),
            nearLine = obj.optString("nearLine", "Близко… Скажи точнее."),
            wrongLine = obj.optString("wrongLine", "Неверно. Я запомню это."),
            silenceDurationSec = obj.optInt("silenceDurationSec", 0),
            choiceOptions = choices
        )
    }

    private fun JSONArray.toStringList(): List<String> =
        List(length()) { idx -> optString(idx) }.filter { it.isNotBlank() }
}
