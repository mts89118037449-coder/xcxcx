package com.zagruzchik.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * ВКонтакте как источник музыки. Вход — в свой аккаунт через встроенный браузер (Настройки → «Музыка из ВК»).
 * Ищем так же, как мобильный сайт ВК: внутренние запросы al_audio с куками этой сессии.
 * Чужих ключей нет — только сессия самого человека на его телефоне.
 * Только по нажатию (в фоновой подготовке не участвует): ВК ограничивает частые запросы.
 */
object VkSource {
    private const val UA = "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
    private const val KATE_UA = "KateMobileAndroid/109.1 lite-550 (Android 13; SDK 33; x86_64; Google Pixel 5; ru)"
    private const val VK_ANDROID_UA = "VKAndroidApp/8.143-40891 (Android 13; SDK 33; arm64-v8a; Pixel 5; ru; 1440x2891)"
    private const val API_VER = "5.131"
    private const val VK_ANDROID_VER = "8.143"
    private const val VK_ANDROID_CLIENT_ID = "2274003"
    private const val VK_ANDROID_CLIENT_SECRET = "hHbZxrka2uZ6jB1inYsH"
    const val TOKEN_TYPE_KATE = "kate"
    const val TOKEN_TYPE_VK_ANDROID = "vk_android"
    internal const val SOURCE_NAME = "VK Музыка"

    internal fun isSourceKey(value: String): Boolean =
        value.startsWith("vk:") || value.startsWith("vkapi:")

    private val HOSTS = listOf("vk.ru", "m.vk.ru", "vk.com", "m.vk.com")

    private lateinit var app: Context
    private val prefs by lazy { app.getSharedPreferences("vk", Context.MODE_PRIVATE) }

    @Volatile var userId: Long = 0; private set
    @Volatile private var accessToken: String = ""
    @Volatile var tokenType: String = TOKEN_TYPE_KATE; private set
    @Volatile private var apiDisabledForToken: Boolean = false
    /** ВК показал капчу или просил подождать — до этого времени к нему не ходим. */
    @Volatile var pausedUntil = 0L; private set
    /** Диагностика последнего поиска при 0 результатах (без токенов и кук). */
    @Volatile var lastSearchNote: String = ""; private set

    fun init(ctx: Context) {
        if (::app.isInitialized) return
        app = ctx.applicationContext
        userId = prefs.getLong("user_id", 0)
        accessToken = prefs.getString("token", null).orEmpty()
        tokenType = prefs.getString("token_type", null).orEmpty().ifBlank { TOKEN_TYPE_KATE }
        apiDisabledForToken = prefs.getBoolean("api_disabled", false)
    }

    private fun cookie(host: String): String = if (::app.isInitialized) prefs.getString("cookies_$host", null).orEmpty() else ""

    /** User-Agent сессии: ВК привязывает вход к браузеру — запросы тем же UA, что у встроенного браузера (журнал 24.11: «Сессия истекла»). */
    private fun ua(): String = if (::app.isInitialized) prefs.getString("ua", null) ?: UA else UA
    fun saveUa(value: String) { prefs.edit().putString("ua", value).apply() }

    private fun apiUserAgent(): String = if (tokenType == TOKEN_TYPE_VK_ANDROID) VK_ANDROID_UA else KATE_UA
    private fun apiVersion(): String = if (tokenType == TOKEN_TYPE_VK_ANDROID) VK_ANDROID_VER else API_VER

    val hasCookies: Boolean get() = HOSTS.any { cookie(it).contains("remixsid") }
    val hasToken: Boolean get() = accessToken.isNotBlank()
    val isApiUsable: Boolean get() = accessToken.isNotBlank() && !apiDisabledForToken
    /** Есть живая сессия (API token или куки входа; сдохшую заметим по ответу ВК). */
    val loggedIn: Boolean get() = isApiUsable || hasCookies
    val available: Boolean get() = loggedIn && System.currentTimeMillis() >= pausedUntil

    fun saveToken(token: String, uid: Long, type: String = TOKEN_TYPE_KATE) {
        accessToken = token.trim()
        tokenType = type.ifBlank { TOKEN_TYPE_KATE }
        apiDisabledForToken = false
        if (uid != 0L) userId = uid
        if (::app.isInitialized) {
            prefs.edit()
                .putString("token", accessToken)
                .putString("token_type", tokenType)
                .putBoolean("api_disabled", false)
                .apply {
                    if (uid != 0L) putLong("user_id", uid)
                }.apply()
        }
    }

    fun clearToken() {
        accessToken = ""
        tokenType = TOKEN_TYPE_KATE
        apiDisabledForToken = false
        if (::app.isInitialized) {
            prefs.edit()
                .remove("token")
                .remove("token_type")
                .remove("api_disabled")
                .apply()
        }
    }

    private fun markApiDisabled() {
        apiDisabledForToken = true
        if (::app.isInitialized) prefs.edit().putBoolean("api_disabled", true).apply()
    }

    /** Сохранить куки из встроенного браузера после входа. */
    fun saveCookies(manager: android.webkit.CookieManager) {
        val e = prefs.edit()
        HOSTS.forEach { h -> manager.getCookie("https://$h")?.takeIf { it.isNotBlank() }?.let { e.putString("cookies_$h", it) } }
        e.apply()
    }

    fun setUserId(id: Long) { userId = id; prefs.edit().putLong("user_id", id).apply() }

    fun logout() {
        if (::app.isInitialized) prefs.edit().clear().apply()
        accessToken = ""
        tokenType = TOKEN_TYPE_KATE
        apiDisabledForToken = false
        userId = 0
        pausedUntil = 0
    }

    class Found(val id: String, val ownerId: String, val h1: String, val h2: String,
                val title: String, val artist: String, val durationSec: Int, val cover: String?,
                val directUrl: String = "", val accessKey: String = "") {
        private val usesApi: Boolean get() = h1.isEmpty() && h2.isEmpty()
        val apiId: String get() = "${ownerId}_${id}" + accessKey.takeIf { it.isNotBlank() }?.let { "_$it" }.orEmpty()
        val key: String get() = if (usesApi) "vkapi:$apiId" else "vk:${ownerId}_${id}_${h1}_${h2}"
    }

    sealed class VkAndroidAuthResult {
        data class Success(val accessToken: String, val userId: Long) : VkAndroidAuthResult()
        data class NeedOtp(val sid: String, val anonymToken: String, val description: String) : VkAndroidAuthResult()
    }

    private class ApiMethodUnavailableError : Exception()

    internal fun parseOAuthRedirect(url: String): Pair<String, Long>? {
        val trimmed = url.trim()
        val frag = trimmed.substringAfter('#', "")
            .ifBlank { trimmed.substringAfter('?', "") }
            .ifBlank { if (trimmed.contains("access_token=")) trimmed else "" }
        if (frag.isBlank()) return null
        var token = ""
        var uid = 0L
        for (part in frag.split('&')) {
            val eq = part.indexOf('=')
            if (eq <= 0) continue
            val k = part.substring(0, eq)
            val raw = part.substring(eq + 1)
            val v = runCatching { java.net.URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)
            if (k == "access_token") token = v
            else if (k == "user_id") uid = v.toLongOrNull() ?: 0L
        }
        return token.takeIf { it.isNotBlank() }?.let { it to uid }
    }

    private fun checkApiError(json: JSONObject) {
        val err = json.optJSONObject("error") ?: return
        val code = err.optInt("error_code", 0)
        when (code) {
            3, 15 -> {
                if (hasCookies) {
                    markApiDisabled()
                    throw ApiMethodUnavailableError()
                } else {
                    clearToken()
                    throw UserError("Этот токен ВК без доступа к музыке — войдите через «Логин ВК (API)» или «Сайт m.vk.ru»")
                }
            }
            5 -> {
                clearToken()
                throw UserError("Сессия ВК истекла — войдите заново: Настройки → «Музыка из ВК»")
            }
            6, 9, 14 -> {
                pausedUntil = System.currentTimeMillis() + 5 * 60_000L
                throw UserError("ВК просит подождать (слишком частые запросы или капча)")
            }
            else -> throw UserError("ВК API: ${err.optString("error_msg").ifBlank { "ошибка $code" }}")
        }
    }

    internal fun parseApiSearch(raw: String): List<Found> {
        val json = JSONObject(raw)
        checkApiError(json)
        val items = json.optJSONObject("response")?.optJSONArray("items")
            ?: json.optJSONArray("response")
            ?: return emptyList()
        val out = ArrayList<Found>(items.length())
        for (i in 0 until items.length()) {
            val o = items.optJSONObject(i) ?: continue
            val id = o.opt("id")?.toString().orEmpty()
            val owner = o.opt("owner_id")?.toString().orEmpty()
            val title = o.optString("title").trim()
            val artist = o.optString("artist").trim()
            if (id.isEmpty() || owner.isEmpty() || title.isEmpty()) continue
            val dur = o.optInt("duration", 0)
            val direct = o.optString("url").takeIf { it.startsWith("http") }.orEmpty()
            val accessKey = o.optString("access_key")
            val thumb = o.optJSONObject("album")?.optJSONObject("thumb")
            val cover = thumb?.optString("photo_600")?.takeIf { it.startsWith("http") }
                ?: thumb?.optString("photo_300")?.takeIf { it.startsWith("http") }
            out += Found(id, owner, "", "", title, artist, dur, cover, direct, accessKey)
        }
        return out
    }

    private fun apiRequest(url: String): String {
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000; readTimeout = 15_000
            setRequestProperty("User-Agent", apiUserAgent())
        }
        try {
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader(Charsets.UTF_8)?.readText().orEmpty()
            if (code !in 200..299 && text.isBlank()) throw UserError("ВК API ответил кодом $code")
            return text
        } finally {
            c.disconnect()
        }
    }

    private fun apiPost(url: String, params: Map<String, String>): String {
        val body = params.entries.joinToString("&") { "${Http.enc(it.key)}=${Http.enc(it.value)}" }
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000; readTimeout = 15_000
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("User-Agent", VK_ANDROID_UA)
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        }
        try {
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader(Charsets.UTF_8)?.readText().orEmpty()
            if (code !in 200..299 && text.isBlank()) throw UserError("ВК API ответил кодом $code")
            return text
        } finally {
            c.disconnect()
        }
    }

    private fun deviceId(): String {
        if (!::app.isInitialized) return "1234567890abcdef"
        val saved = prefs.getString("device_id", null)
        if (!saved.isNullOrBlank()) return saved
        val generated = java.util.UUID.randomUUID().toString().replace("-", "").take(16)
        prefs.edit().putString("device_id", generated).apply()
        return generated
    }

    internal fun parseAnonymTokenResponse(raw: String): String {
        val json = JSONObject(raw)
        val err = json.optJSONObject("error")
        if (err != null) throw UserError("ВК: ${err.optString("error_msg").ifBlank { "ошибка получения анонимного токена" }}")
        val errStr = json.optString("error")
        if (errStr.isNotBlank()) throw UserError("ВК: ${json.optString("error_description").ifBlank { errStr }}")
        val tok = json.optString("token").ifBlank { json.optJSONObject("response")?.optString("token").orEmpty() }
        if (tok.isBlank()) throw UserError("ВК: не удалось получить анонимный токен")
        return tok
    }

    internal fun parseValidateAccountResponse(raw: String): String {
        val json = JSONObject(raw)
        val err = json.optJSONObject("error")
        if (err != null) throw UserError("ВК: ${err.optString("error_msg").ifBlank { "ошибка проверки аккаунта" }}")
        val sid = json.optJSONObject("response")?.optString("sid").orEmpty().ifBlank { json.optString("sid") }
        if (sid.isBlank()) throw UserError("ВК: не получен sid для входа")
        return sid
    }

    internal fun parseCheckOtpResponse(raw: String, fallbackSid: String): String {
        val json = JSONObject(raw)
        val err = json.optJSONObject("error")
        if (err != null) throw UserError("ВК: ${err.optString("error_msg").ifBlank { "неверный код подтверждения" }}")
        return json.optJSONObject("response")?.optString("sid").orEmpty().ifBlank { fallbackSid }
    }

    internal fun parseOAuthTokenResponse(raw: String, fallbackSid: String, anonymToken: String): VkAndroidAuthResult {
        val json = JSONObject(raw)
        val err = json.optString("error")
        if (err.isNotBlank()) {
            if (err == "need_validation" || err.contains("2fa", ignoreCase = true)) {
                val vsid = json.optString("validation_sid").ifBlank { fallbackSid }
                val desc = json.optString("error_description").ifBlank { "Требуется код подтверждения (2FA)" }
                return VkAndroidAuthResult.NeedOtp(vsid, anonymToken, desc)
            }
            val desc = json.optString("error_description").ifBlank { err }
            throw UserError("ВК: $desc")
        }
        val errObj = json.optJSONObject("error")
        if (errObj != null) throw UserError("ВК: ${errObj.optString("error_msg").ifBlank { "ошибка авторизации" }}")
        val tok = json.optString("access_token")
        if (tok.isBlank()) throw UserError("ВК: не получен access_token")
        val uid = json.optLong("user_id", 0L)
        return VkAndroidAuthResult.Success(tok, uid)
    }

    internal fun parseRefreshTokenResponse(raw: String, fallbackToken: String): String {
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return fallbackToken
        val tok = json.optJSONObject("response")?.optString("token").orEmpty()
        return tok.ifBlank { fallbackToken }
    }

    fun loginVkAndroid(login: String, password: String): VkAndroidAuthResult {
        val devId = deviceId()
        val anonRaw = apiPost("https://api.vk.com/oauth/get_anonym_token", mapOf(
            "client_id" to VK_ANDROID_CLIENT_ID,
            "client_secret" to VK_ANDROID_CLIENT_SECRET,
            "v" to VK_ANDROID_VER,
            "api_id" to VK_ANDROID_CLIENT_ID,
            "https" to "1",
            "lang" to "ru",
            "device_id" to devId
        ))
        val anonymToken = parseAnonymTokenResponse(anonRaw)
        val valRaw = apiPost("https://api.vk.com/method/auth.validateAccount", mapOf(
            "access_token" to anonymToken,
            "login" to login.trim(),
            "supported_ways" to "push,email,sms,callreset,password,reserve_code,codegen,passkey",
            "force_password" to "0",
            "flow_type" to "auth_without_password",
            "api_id" to VK_ANDROID_CLIENT_ID,
            "v" to VK_ANDROID_VER
        ))
        val sid = parseValidateAccountResponse(valRaw)
        return exchangeSidForToken(sid, anonymToken, login.trim(), password, devId)
    }

    fun completeVkAndroidOtp(sid: String, anonymToken: String, login: String, password: String, code: String): VkAndroidAuthResult {
        val devId = deviceId()
        val otpRaw = apiPost("https://api.vk.com/method/ecosystem.checkOtp", mapOf(
            "sid" to sid,
            "code" to code.trim(),
            "verification_method" to "codegen",
            "access_token" to anonymToken,
            "api_id" to VK_ANDROID_CLIENT_ID,
            "v" to VK_ANDROID_VER
        ))
        val nextSid = parseCheckOtpResponse(otpRaw, sid)
        return exchangeSidForToken(nextSid, anonymToken, login.trim(), password, devId)
    }

    private fun exchangeSidForToken(sid: String, anonymToken: String, login: String, password: String, devId: String): VkAndroidAuthResult {
        val tokRaw = apiPost("https://api.vk.com/oauth/token", mapOf(
            "grant_type" to "phone_confirmation_sid",
            "sid" to sid,
            "username" to login,
            "password" to password,
            "anonymous_token" to anonymToken,
            "client_id" to VK_ANDROID_CLIENT_ID,
            "client_secret" to VK_ANDROID_CLIENT_SECRET,
            "2fa_supported" to "1",
            "supported_ways" to "push,email",
            "flow_type" to "tg_flow",
            "api_id" to VK_ANDROID_CLIENT_ID,
            "v" to VK_ANDROID_VER
        ))
        val res = parseOAuthTokenResponse(tokRaw, sid, anonymToken)
        if (res !is VkAndroidAuthResult.Success) return res
        val refreshRaw = runCatching {
            apiPost("https://api.vk.com/method/auth.refreshToken", mapOf(
                "access_token" to res.accessToken,
                "device_id" to devId,
                "v" to VK_ANDROID_VER
            ))
        }.getOrDefault("")
        val finalToken = parseRefreshTokenResponse(refreshRaw, res.accessToken)
        saveToken(finalToken, res.userId, TOKEN_TYPE_VK_ANDROID)
        return VkAndroidAuthResult.Success(finalToken, res.userId)
    }

    internal fun md5Hex(input: String): String {
        val digest = java.security.MessageDigest.getInstance("MD5").digest(input.toByteArray(Charsets.UTF_8))
        val hex = CharArray(digest.size * 2)
        val digits = "0123456789abcdef"
        for (i in digest.indices) {
            val v = digest[i].toInt() and 0xFF
            hex[i * 2] = digits[v ushr 4]
            hex[i * 2 + 1] = digits[v and 0x0F]
        }
        return String(hex)
    }

    internal fun buildApiUrl(
        method: String,
        params: List<Pair<String, String>>,
        token: String,
        tokenType: String = this.tokenType,
        deviceId: String = deviceId(),
    ): String {
        val encodedParams = if (params.isNotEmpty()) {
            "&" + params.joinToString("&") { "${Http.enc(it.first)}=${Http.enc(it.second)}" }
        } else ""
        if (tokenType == TOKEN_TYPE_VK_ANDROID) {
            val v = VK_ANDROID_VER
            val rawParams = if (params.isNotEmpty()) "&" + params.joinToString("&") { "${it.first}=${it.second}" } else ""
            val signBase = "/method/$method?v=$v&access_token=$token&device_id=$deviceId$rawParams"
            val sig = md5Hex(signBase + VK_ANDROID_CLIENT_SECRET)
            return "https://api.vk.com/method/$method?v=${Http.enc(v)}&access_token=${Http.enc(token)}&device_id=${Http.enc(deviceId)}&sig=$sig$encodedParams"
        }
        val v = API_VER
        return "https://api.vk.com/method/$method?v=${Http.enc(v)}&access_token=${Http.enc(token)}$encodedParams"
    }

    private fun apiGetById(audios: List<String>, tok: String): Map<String, String> {
        if (audios.isEmpty()) return emptyMap()
        val url = buildApiUrl("audio.getById", listOf("audios" to audios.joinToString(",")), tok, tokenType, deviceId())
        val raw = apiRequest(url)
        val json = JSONObject(raw)
        checkApiError(json)
        val arr = json.optJSONArray("response") ?: json.optJSONObject("response")?.optJSONArray("items")
            ?: return emptyMap()
        val out = HashMap<String, String>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val u = o.optString("url").takeIf { it.startsWith("http") } ?: continue
            val id = o.opt("id")?.toString().orEmpty()
            val owner = o.opt("owner_id")?.toString().orEmpty()
            if (id.isNotEmpty() && owner.isNotEmpty()) out["${owner}_$id"] = u
        }
        return out
    }

    // ---------------- Поиск (VK API или fallback на сайт m.vk.ru) ----------------

    private val SENSITIVE_RE = Regex(
        """(access_token|remixsid|token|cookie|sid|password|secret)([=:"'\s]+)[^&"'\s,;}\]]+""",
        RegexOption.IGNORE_CASE,
    )

    private fun safeSnippet(raw: String, maxLen: Int = 120): String {
        val compact = raw.replace(Regex("""\s+"""), " ").trim()
        val redacted = SENSITIVE_RE.replace(compact) { "${it.groupValues[1]}${it.groupValues[2]}***" }
        return if (redacted.length > maxLen) redacted.take(maxLen) + "…" else redacted
    }

    private fun apiResponseSummary(raw: String): String {
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return "non-json=${safeSnippet(raw)}"
        val respObj = json.optJSONObject("response")
        if (respObj != null) {
            val keys = buildList {
                val it = respObj.keys()
                while (it.hasNext()) add(it.next())
            }
            val count = if (respObj.has("count")) " count=${respObj.optInt("count", -1)}" else ""
            return "respKeys=$keys$count"
        }
        val respArr = json.optJSONArray("response")
        if (respArr != null) return "resp=array(${respArr.length()})"
        return "resp=${safeSnippet(raw)}"
    }

    private fun webResponseSummary(raw: String): String {
        val cleaned = raw.trim().removePrefix("<!--").trim()
        val json = runCatching { JSONObject(cleaned) }.getOrNull() ?: return "non-json=${safeSnippet(cleaned)}"
        val payload = json.optJSONArray("payload") ?: return "no-payload ${safeSnippet(cleaned)}"
        val p0 = payload.opt(0)?.toString().orEmpty()
        val p1 = payload.optJSONArray(1)
        val p1Info = when {
            p1 == null -> "p1=${payload.opt(1)?.javaClass?.simpleName}"
            p1.optJSONObject(1) != null -> {
                val keys = buildList {
                    val it = p1.optJSONObject(1)!!.keys()
                    while (it.hasNext()) add(it.next())
                }
                "p1[1]Keys=$keys"
            }
            else -> "p1.len=${p1.length()}"
        }
        return "payload[0]=$p0 $p1Info · ${safeSnippet(cleaned)}"
    }

    private fun parseWebAudioTuple(a: JSONArray): Found? {
        if (a.length() < 14) return null
        val hashField = a.optString(13)
        if ('/' !in hashField) return null
        val hashes = hashField.split("/")
        val h1 = hashes.getOrNull(2).orEmpty()
        val h2 = hashes.getOrNull(5).orEmpty()
        val id = a.opt(0)?.toString().orEmpty()
        val owner = a.opt(1)?.toString().orEmpty()
        if (id.toLongOrNull() == null || owner.toLongOrNull() == null || h1.isEmpty() || h2.isEmpty()) return null
        val title = stripHtml(a.optString(3))
        val artist = stripHtml(a.optString(4))
        if (title.isEmpty()) return null
        val dur = a.optInt(5, 0)
        val cover = a.optString(14).split(',').firstOrNull()?.takeIf { it.startsWith("http") }
        return Found(id, owner, h1, h2, title, artist, dur, cover)
    }

    private fun addAudioList(list: JSONArray?, out: LinkedHashMap<String, Found>) {
        if (list == null) return
        for (i in 0 until list.length()) {
            val a = list.optJSONArray(i) ?: continue
            val f = parseWebAudioTuple(a) ?: continue
            val k = "${f.ownerId}_${f.id}"
            if (k !in out) out[k] = f
        }
    }

    private fun collectWebAudios(node: Any?, out: LinkedHashMap<String, Found>, depth: Int = 0) {
        if (node == null || depth > 12) return
        when (node) {
            is JSONArray -> {
                val asTrack = parseWebAudioTuple(node)
                if (asTrack != null) {
                    val k = "${asTrack.ownerId}_${asTrack.id}"
                    if (k !in out) out[k] = asTrack
                    return
                }
                for (i in 0 until node.length()) {
                    collectWebAudios(node.opt(i), out, depth + 1)
                }
            }
            is JSONObject -> {
                addAudioList(node.optJSONArray("list"), out)
                val it = node.keys()
                while (it.hasNext()) {
                    val k = it.next()
                    if (k == "list") continue
                    collectWebAudios(node.opt(k), out, depth + 1)
                }
            }
        }
    }

    internal fun parseWebSearch(raw: String): List<Found> {
        val cleaned = raw.trim().removePrefix("<!--").trim()
        val expiredMsg = "Сессия ВК (веб) истекла — войдите через «Логин ВК (API)» или «Сайт m.vk.ru»"
        val json = runCatching { JSONObject(cleaned) }.getOrNull()
        if (json == null) {
            if (cleaned.contains("login", ignoreCase = true) || cleaned.contains("security_check", ignoreCase = true)) {
                throw UserError(expiredMsg)
            }
            return emptyList()
        }
        val payload = json.optJSONArray("payload")
        if (payload?.opt(0)?.toString() == "3") {
            throw UserError(expiredMsg)
        }
        val out = LinkedHashMap<String, Found>()
        val section = payload?.opt(1)?.let { it as? JSONArray }?.optJSONObject(1)
        addAudioList(section?.optJSONObject("playlist")?.optJSONArray("list"), out)
        val playlists = section?.optJSONArray("playlists")
        if (playlists != null) {
            for (i in 0 until playlists.length()) {
                addAudioList(playlists.optJSONObject(i)?.optJSONArray("list"), out)
            }
        }
        collectWebAudios(payload ?: json, out)
        if (out.isEmpty() && (cleaned.contains("login", ignoreCase = true) || cleaned.contains("security_check", ignoreCase = true))) {
            throw UserError(expiredMsg)
        }
        return out.values.toList()
    }

    /** Только записи текущего пользователя. Поиск по всему каталогу сюда не подмешиваем. */
    fun myTracks(): List<Found> {
        if (!available) throw UserError("Доступ к ВК временно недоступен")
        if (isApiUsable) {
            val url = buildApiUrl("audio.get", listOf("count" to "100"), accessToken, tokenType, deviceId())
            val raw = apiRequest(url)
            val json = JSONObject(raw)
            val error = json.optJSONObject("error")?.optInt("error_code")
            if (error == 3 || error == 15 || error == 7 || error == 600) {
                throw UserError("ВК не разрешил читать личную музыку (код $error). Вход в аккаунт сохранён.")
            }
            val records = parseApiSearch(raw)
            if (records.isEmpty() && json.optJSONObject("response")?.optInt("count", -1) != 0)
                throw UserError("ВК не вернул список личных аудиозаписей.")
            return records.distinctBy { it.ownerId to it.id }
        }
        val uid = ensureUserId()
        if (uid <= 0L) throw UserError("ВК не подтвердил профиль. Проверьте вход на сайте.")
        val raw = request("https://vk.ru/al_audio.php", "al=1&act=section&owner_id=$uid&section=my", xrw = true)
        return parseWebSearch(raw).ifEmpty { throw UserError("На сайте ВК не удалось прочитать «Мою музыку». Проверьте доступ в профиле.") }
    }

    fun search(query: String): List<Found> {
        lastSearchNote = ""
        if (isApiUsable) {
            val mode = if (tokenType == TOKEN_TYPE_VK_ANDROID) "API vk_android" else "API kate"
            try {
                val url = buildApiUrl(
                    "audio.search",
                    listOf("q" to query, "count" to "15", "auto_complete" to "1"),
                    accessToken,
                    tokenType,
                    deviceId(),
                )
                val raw = apiRequest(url)
                val list = parseApiSearch(raw)
                if (list.isEmpty()) {
                    lastSearchNote = "$mode · uid=${userId != 0L} · ${apiResponseSummary(raw)}"
                }
                if (list.isNotEmpty() || !hasCookies) return list
            } catch (_: ApiMethodUnavailableError) {
                // Повтор через веб-сессию ниже.
            } catch (e: UserError) {
                if (isApiUsable || !hasCookies) throw e
            }
        }
        val uid = runCatching { ensureUserId() }.getOrElse { e ->
            lastSearchNote = "Web al_audio · uid=false · ${(e as? UserError)?.message ?: e.message}"
            throw e
        }
        if (uid == 0L) {
            lastSearchNote = "Web al_audio · uid=false · userId=0"
            return emptyList()
        }
        val body = "al=1&act=section&claim=0&is_layer=0&owner_id=$uid&section=search&q=" + Http.enc(query)
        val raw = request("https://vk.ru/al_audio.php", body, xrw = true)
        val out = parseWebSearch(raw)
        if (out.isEmpty()) {
            lastSearchNote = "Web al_audio · uid=${userId != 0L} · ${webResponseSummary(raw)}"
        }
        return out
    }

    /** Свежая ссылка на звук для запомненного ключа «vkapi:owner_id» или «vk:owner_id_h1_h2». */
    fun streamOf(t: Track, where: String): StreamInfo? {
        if (!available || !isSourceKey(where)) throw UserError("Музыка ВК сейчас недоступна")
        if (where.startsWith("vkapi:")) {
            if (!isApiUsable) return null
            val oidId = where.removePrefix("vkapi:")
            val parts = oidId.split('_', limit = 3)
            if (parts.size < 2 || parts[0].toLongOrNull() == null || parts[1].toLongOrNull() == null) return null
            val trackId = "${parts[0]}_${parts[1]}"
            val u = try { apiGetById(listOf(oidId), accessToken)[trackId] } catch (_: ApiMethodUnavailableError) { null } ?: return null
            return StreamInfo(u, "https://vk.ru/audio", SOURCE_NAME, t.cover, t.title)
        }
        ensureUserId()
        val p = where.removePrefix("vk:").split('_')
        if (p.size < 4) return null
        val urls = reload(listOf(Found(p[1], p[0], p[2], p[3], t.title, t.artist, t.durationSec, null)))
        val u = urls[p[0] + "_" + p[1]] ?: return null
        return StreamInfo(u, "https://vk.ru/audio", SOURCE_NAME, t.cover, t.title)
    }

    /** Из подходящих вариантов — первый, для которого ВК отдал играющую ссылку. */
    fun streamOf(t: Track, candidates: List<Found>): Pair<String, StreamInfo>? {
        if (candidates.isEmpty()) return null
        val api = candidates.filter { it.key.startsWith("vkapi:") }
        val web = candidates.filter { it.key.startsWith("vk:") }
        if (isApiUsable && api.isNotEmpty()) {
            api.firstOrNull { it.directUrl.startsWith("https://") }?.let { c ->
                return c.key to StreamInfo(c.directUrl, "https://vk.ru/audio", SOURCE_NAME, t.cover ?: c.cover, c.title)
            }
            val urls = try { apiGetById(api.take(10).map(Found::apiId), accessToken) }
                catch (_: ApiMethodUnavailableError) { emptyMap() }
            for (c in api) {
                val url = urls["${c.ownerId}_${c.id}"] ?: continue
                return c.key to StreamInfo(url, "https://vk.ru/audio", SOURCE_NAME, t.cover ?: c.cover, c.title)
            }
        }
        if (web.isEmpty()) return null
        ensureUserId()
        val urls = reload(web.take(10))
        for (c in web) {
            val url = urls["${c.ownerId}_${c.id}"] ?: continue
            return c.key to StreamInfo(url, "https://vk.ru/audio", SOURCE_NAME, t.cover ?: c.cover, c.title)
        }
        return null
    }

    /** Пакетное получение ссылок (до 10 за запрос) — как сайт при нажатии «играть». */
    private fun reload(list: List<Found>): Map<String, String> {
        if (list.isEmpty()) return emptyMap()
        val ids = list.joinToString(",") { "${it.ownerId}_${it.id}_${it.h1}_${it.h2}" }
        val raw = request("https://m.vk.ru/audio", "act=reload_audio&ids=" + Http.enc(ids), xrw = true)
        val json = JSONObject(raw.removePrefix("<!--"))
        val data = json.optJSONArray("data")?.optJSONArray(0) ?: return emptyMap()
        val out = HashMap<String, String>(data.length())
        for (i in 0 until data.length()) {
            val a = data.optJSONArray(i) ?: continue
            var link = a.optString(2)
            if (link.isBlank()) continue
            if ("audio_api_unavailable" in link) link = runCatching { decode(link, userId) }.getOrNull() ?: continue
            link = M3U8_TO_MP3.replace(link, "$1/$2.mp3")
            if (link.startsWith("http")) out[a.opt(1).toString() + "_" + a.opt(0).toString()] = link
        }
        return out
    }

    // ---------------- Вход: id пользователя ----------------

    fun ensureUserId(): Long {
        if (userId != 0L) return userId
        if (!loggedIn) throw UserError("ВК не подключён: Настройки → «Музыка из ВК»")
        val html = request("https://m.vk.ru/audio", null, xrw = false)
        val patterns = listOf("""/audios(\d+)""", """"owner_id":(\d+)""", """/id(\d+)""")
        for (p in patterns) {
            val m = Regex(p).find(html) ?: continue
            val id = m.groupValues[1].toLongOrNull() ?: continue
            setUserId(id)
            return id
        }
        throw UserError("ВК: не удалось узнать id аккаунта")
    }

    // ---------------- HTTP ----------------

    private fun cookieFor(url: String): String {
        val host = runCatching { URL(url).host }.getOrDefault("")
        val direct = cookie(host)
        if (direct.isNotBlank()) return direct
        return HOSTS.mapNotNull { cookie(it).takeIf { c -> c.isNotBlank() } }.joinToString("; ")
    }

    private fun request(url: String, post: String?, xrw: Boolean): String {
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000; readTimeout = 15_000
            instanceFollowRedirects = false
            setRequestProperty("User-Agent", ua())
            setRequestProperty("Cookie", cookieFor(url))
            if (xrw) setRequestProperty("X-Requested-With", "XMLHttpRequest")
            setRequestProperty("Referer", "https://vk.ru/audio")
            if (post != null) {
                doOutput = true; requestMethod = "POST"
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                outputStream.use { it.write(post.toByteArray(Charsets.UTF_8)) }
            }
        }
        try {
            val code = c.responseCode
            // ВК обновляет куки сессии в ответах — сохраняем, иначе через час-два «сессия истекла».
            c.headerFields["Set-Cookie"]?.takeIf { it.isNotEmpty() }?.let { mergeCookies(URL(url).host, it) }
            if (code == 429) { pausedUntil = System.currentTimeMillis() + 5 * 60_000L; throw UserError("ВК просит подождать пару минут — слишком частые запросы") }
            if (code in 300..399) { pausedUntil = System.currentTimeMillis() + 60_000L; throw UserError("Сессия ВК истекла — войдите заново: Настройки → «Музыка из ВК»") }
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader(Charsets.UTF_8)?.readText().orEmpty()
            if ("captcha" in text) { pausedUntil = System.currentTimeMillis() + 5 * 60_000L; throw UserError("ВК просит капчу — откройте Настройки → «Музыка из ВК» и пройдите её в браузере") }
            if (code !in 200..299) throw UserError("ВК ответил кодом $code")
            return text
        } finally {
            c.disconnect()
        }
    }

    private fun stripHtml(s: String): String = s.replace(Regex("<[^>]+>"), "")
        .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&#39;", "'").replace("&nbsp;", " ").trim()

    // ---------------- Расшифровка ссылок «audio_api_unavailable» (как у сайта) ----------------

    private val M3U8_TO_MP3 = Regex("/[0-9a-f]+(/audios)?/([0-9a-f]+)/index\\.m3u8")
    private const val VK_STR = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMN0PQRSTUVWXYZO123456789+/="

    private fun decode(string: String, uid: Long): String {
        val vals = string.split("?extra=", limit = 2)[1].split("#")
        var tstr = vkO(vals[0])
        val ops = vkO(vals[1]).split('\t').reversed()
        for (op in ops) {
            val parts = op.split('\u000B')
            val cmd = parts[0]; val arg = parts.getOrNull(1)
            tstr = when (cmd) {
                "v" -> tstr.reversed()
                "r" -> vkR(tstr, arg!!)
                "x" -> vkXor(tstr, arg!!)
                "s" -> vkS(tstr, arg!!.toInt())
                "i" -> vkS(tstr, arg!!.toInt() xor uid.toInt())
                else -> throw UserError("ВК: неизвестная команда расшифровки «$cmd»")
            }
        }
        return tstr
    }

    private fun vkO(string: String): String {
        val result = StringBuilder()
        var index2 = 0; var i = 0
        for (s in string) {
            val sym = VK_STR.indexOf(s)
            if (sym == -1) continue
            if (index2 % 4 != 0) {
                index2++
                i = (i shl 6) + sym
                result.append((0xFF and (i shr (-2 * index2 and 6))).toChar())
            } else {
                i = sym; index2++
            }
        }
        return result.toString()
    }

    private fun vkR(string: String, i: String): String {
        val vk2 = VK_STR + VK_STR
        return string.map { s ->
            val idx = vk2.indexOf(s)
            if (idx == -1) s else {
                var off = idx - i.toInt()
                if (off < 0) off += vk2.length
                vk2[off]
            }
        }.joinToString("")
    }

    private fun vkXor(string: String, i: String): String {
        val x = i[0].code
        return string.map { (it.code xor x).toChar() }.joinToString("")
    }

    private fun vkSChild(len: Int, e0: Int): IntArray {
        if (len == 0) return IntArray(0)
        val o = IntArray(len); var e = e0
        for (a in len - 1 downTo 0) {
            e = (len * (a + 1) xor (e + a)) % len // как на сайте: «+» до «xor»
            o[len - 1 - a] = e
        }
        return o
    }

    private fun vkS(t: String, e: Int): String {
        val len = t.length
        if (len == 0) return t
        val o = vkSChild(len, e)
        val a = t.toCharArray()
        for (i in 1 until len) {
            val pos = o[len - 1 - i]
            val tmp = a[i]; a[i] = a[pos]; a[pos] = tmp
        }
        return String(a)
    }

    /** Обновить сохранённые куки хоста из заголовков Set-Cookie (ротация remixsid и т.п.). */
    @Synchronized
    private fun mergeCookies(host: String, setCookies: List<String>) {
        val cur = LinkedHashMap<String, String>()
        cookie(host).split("; ").filter { it.isNotBlank() }.forEach {
            val i = it.indexOf('='); if (i > 0) cur[it.substring(0, i)] = it.substring(i + 1)
        }
        var changed = false
        for (sc in setCookies) {
            val pair = sc.substringBefore(';').trim()
            val i = pair.indexOf('='); if (i <= 0) continue
            val name = pair.substring(0, i); val value = pair.substring(i + 1)
            if (value.isEmpty() || value.equals("deleted", true)) { if (cur.remove(name) != null) changed = true }
            else if (cur.put(name, value) != value) changed = true
        }
        if (changed) prefs.edit().putString("cookies_$host", cur.entries.joinToString("; ") { "${it.key}=${it.value}" }).apply()
    }

}
