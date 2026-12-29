package com.zagruzchik.app

import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** Простые HTTP-запросы для открытых API музыкальных сервисов (с общим Keep-Alive / HTTP/2 пулом). */
object Http {
    const val MOBILE_UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124 Mobile Safari/537.36"
    const val DESKTOP_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/124 Safari/537.36"

    class HttpError(val code: Int, url: String) : Exception("HTTP $code: $url")

    private val defaultDns = CachingDns()

    private val client = OkHttpClient.Builder()
        .dns(defaultDns)
        .protocols(listOf(okhttp3.Protocol.HTTP_2, okhttp3.Protocol.HTTP_1_1))
        .connectionPool(ConnectionPool(10, 5, TimeUnit.MINUTES))
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val noRedirectClient = client.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private val VPN_BYPASS_HOSTS = listOf(
        "muzofond.fm",
        "ligaudio.ru",
        "lightaudio.ru",
        "ru.hitmos.site",
        "hitmotop.com",
        "hitmcdn.com",
        "deliciousoranges.com",
        "mp3uk.net",
        "mp3krol.com",
        "sunproxy.net",
        "hotplayer.ru",
        "box.hitplayer.ru",
        "muzmo.cc",
        "mzmdl.com",
        "lmusic.kz",
        "muzsky.net",
        "dl.muzsky.net",
        "muzstorage.org",
        "st.muzstorage.org",
        "muzrecord.com",
        "muzok.net",
        "cdn.muzok.net",
        "zaycev.net",
        "zaycev.fm",
        "vk.com",
        "vk.ru",
        "api.vk.com",
        "music.yandex.ru",
        "api.music.yandex.net",
        "avatars.yandex.net",
        "avatars.mds.yandex.net",
        "rutube.ru",
    )

    internal fun shouldBypassVpn(url: String): Boolean {
        val host = runCatching { java.net.URI(url).host?.lowercase()?.trimEnd('.') }.getOrNull()
            ?: runCatching { URL(url).host?.lowercase()?.trimEnd('.') }.getOrNull()
            ?: return false
        if (host.isEmpty()) return false
        return VPN_BYPASS_HOSTS.any { d -> host == d || host.endsWith(".$d") }
    }

    private val vpnBypassWorkedLogged = java.util.concurrent.atomic.AtomicBoolean(false)
    private val vpnBypassBlockedLogged = java.util.concurrent.atomic.AtomicBoolean(false)

    internal fun noteVpnBypassResult(ok: Boolean, err: Throwable? = null) {
        if (ok) {
            if (vpnBypassWorkedLogged.compareAndSet(false, true)) {
                runCatching { AppLog.add("SPLIT-ROUTING: прямой обход VPN для РФ-источников работает") }
            }
        } else {
            if (vpnBypassBlockedLogged.compareAndSet(false, true)) {
                val reason = err?.let { "${it.javaClass.simpleName}: ${it.message.orEmpty().take(80)}" } ?: "IOException"
                runCatching { AppLog.add("SPLIT-ROUTING: прямой обход VPN заблокирован системой ($reason) — использую fallback через VPN") }
            }
        }
    }

    private val directPools = java.util.concurrent.ConcurrentHashMap<android.net.Network, ConnectionPool>()
    private val directDnsMap = java.util.concurrent.ConcurrentHashMap<android.net.Network, CachingDns>()
    private val directClients = java.util.concurrent.ConcurrentHashMap<Pair<android.net.Network, Int>, OkHttpClient>()

    private fun directClientFor(net: android.net.Network, timeoutMs: Int): OkHttpClient {
        if (directClients.size > 16) directClients.clear()
        if (directPools.size > 4) directPools.clear()
        if (directDnsMap.size > 4) directDnsMap.clear()
        return directClients.getOrPut(net to timeoutMs) {
            val pool = directPools.getOrPut(net) { ConnectionPool(6, 3, TimeUnit.MINUTES) }
            val netDns = directDnsMap.getOrPut(net) {
                CachingDns(delegate = { host -> net.getAllByName(host).toList() })
            }
            client.newBuilder()
                .connectionPool(pool)
                .socketFactory(net.socketFactory)
                .dns(netDns)
                .connectTimeout(minOf(15_000, timeoutMs).toLong(), TimeUnit.MILLISECONDS)
                .readTimeout(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
                .apply {
                    if (timeoutMs != 20_000) callTimeout(timeoutMs.toLong() + 2000L, TimeUnit.MILLISECONDS)
                }
                .build()
        }
    }

    private fun activeDirectNetwork(url: String): android.net.Network? = runCatching {
        if (!shouldBypassVpn(url)) return null
        val app = App.instance
        if (!Net.vpnOn(app)) return null
        Net.directNetwork(app)
    }.getOrNull()

    fun directOrDefaultClient(timeoutMs: Int = 20_000): OkHttpClient {
        val net = runCatching {
            val app = App.instance
            if (Net.vpnOn(app)) Net.directNetwork(app) else null
        }.getOrNull()
        return if (net != null) directClientFor(net, timeoutMs) else clientFor(timeoutMs)
    }

    fun directOrDefaultCallFactory(timeoutMs: Int = 20_000): okhttp3.Call.Factory = okhttp3.Call.Factory { request ->
        val directNet = activeDirectNetwork(request.url.toString())
        if (directNet != null) {
            FallbackCall(
                primary = directClientFor(directNet, timeoutMs).newCall(request),
                fallbackFactory = { clientFor(timeoutMs).newCall(request) },
            )
        } else {
            clientFor(timeoutMs).newCall(request)
        }
    }

    private class FallbackCall(
        private val primary: okhttp3.Call,
        private val fallbackFactory: () -> okhttp3.Call,
    ) : okhttp3.Call {
        @Volatile private var active: okhttp3.Call = primary
        @Volatile private var canceled = false

        override fun request(): Request = primary.request()
        override fun timeout(): okio.Timeout = active.timeout()
        override fun isExecuted(): Boolean = primary.isExecuted()
        override fun isCanceled(): Boolean = canceled || active.isCanceled()
        override fun cancel() { canceled = true; active.cancel() }
        override fun clone(): okhttp3.Call = FallbackCall(primary.clone(), fallbackFactory)

        override fun execute(): okhttp3.Response {
            return try {
                primary.execute().also { noteVpnBypassResult(true) }
            } catch (e: java.io.IOException) {
                if (canceled) throw e
                noteVpnBypassResult(false, e)
                val fb = fallbackFactory()
                active = fb
                if (canceled) { fb.cancel(); throw e }
                fb.execute()
            }
        }

        override fun enqueue(responseCallback: okhttp3.Callback) {
            primary.enqueue(object : okhttp3.Callback {
                override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                    noteVpnBypassResult(true)
                    responseCallback.onResponse(this@FallbackCall, response)
                }

                override fun onFailure(call: okhttp3.Call, e: java.io.IOException) {
                    if (canceled) {
                        responseCallback.onFailure(this@FallbackCall, e)
                        return
                    }
                    noteVpnBypassResult(false, e)
                    val fb = fallbackFactory()
                    active = fb
                    if (canceled) {
                        fb.cancel()
                        responseCallback.onFailure(this@FallbackCall, e)
                        return
                    }
                    fb.enqueue(responseCallback)
                }
            })
        }
    }

    private fun clientFor(timeoutMs: Int, url: String? = null): OkHttpClient {
        if (url != null) {
            activeDirectNetwork(url)?.let { return directClientFor(it, timeoutMs) }
        }
        return if (timeoutMs == 20_000) client
        else client.newBuilder()
            .connectTimeout(minOf(15_000, timeoutMs).toLong(), TimeUnit.MILLISECONDS)
            .readTimeout(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
            .callTimeout(timeoutMs.toLong() + 2000L, TimeUnit.MILLISECONDS)
            .build()
    }

    private val activeThreadCalls = java.util.concurrent.ConcurrentHashMap<Long, MutableSet<okhttp3.Call>>()

    /** Регистрирует активный HTTP-вызов за текущим потоком, чтобы его можно было мгновенно оборвать при быстром протапе. */
    internal fun registerCall(call: okhttp3.Call) {
        val tid = Thread.currentThread().id
        val set = activeThreadCalls.computeIfAbsent(tid) { java.util.concurrent.ConcurrentHashMap.newKeySet() }
        set += call
    }

    internal fun unregisterCall(call: okhttp3.Call) {
        val tid = Thread.currentThread().id
        activeThreadCalls[tid]?.let { set ->
            set -= call
            if (set.isEmpty()) activeThreadCalls.remove(tid, set)
        }
    }

    /** Немедленно отменяет все активные OkHttp-вызовы, привязанные к потоку [threadId]. */
    internal fun cancelThreadCalls(threadId: Long) {
        activeThreadCalls.remove(threadId)?.forEach { call ->
            runCatching { call.cancel() }
        }
    }

    private fun <T> withTrackedCall(call: okhttp3.Call, block: (okhttp3.Call) -> T): T {
        registerCall(call)
        return try {
            block(call)
        } finally {
            unregisterCall(call)
        }
    }

    private fun <T> executeWithBypass(
        url: String,
        timeoutMs: Int,
        req: Request,
        fallbackClient: OkHttpClient = clientFor(timeoutMs),
        use: (okhttp3.Response) -> T,
    ): T {
        val directNet = activeDirectNetwork(url)
        if (directNet != null) {
            val primaryCall = directClientFor(directNet, timeoutMs).newCall(req)
            try {
                return withTrackedCall(primaryCall) { c ->
                    c.execute().use { resp ->
                        noteVpnBypassResult(true)
                        use(resp)
                    }
                }
            } catch (e: java.io.IOException) {
                if (primaryCall.isCanceled() || Thread.currentThread().isInterrupted) throw e
                noteVpnBypassResult(false, e)
            }
        }
        val fbCall = fallbackClient.newCall(req)
        return withTrackedCall(fbCall) { c ->
            c.execute().use { resp -> use(resp) }
        }
    }

    fun get(url: String, ua: String = MOBILE_UA, timeoutMs: Int = 20_000, headers: Map<String, String> = emptyMap()): String {
        val req = Request.Builder().url(url)
            .header("User-Agent", ua)
            .header("Accept-Language", "ru,en;q=0.8")
            .apply { headers.forEach { (k, v) -> header(k, v) } }
            .build()
        return executeWithBypass(url, timeoutMs, req) { resp ->
            if (!resp.isSuccessful) throw HttpError(resp.code, url)
            resp.body?.string().orEmpty()
        }
    }

    fun isDirectAudio(url: String): Boolean = runCatching {
        val uri = java.net.URI(url)
        uri.scheme?.lowercase() in setOf("http", "https") && uri.host != null &&
            uri.path.substringAfterLast('.').lowercase() in setOf("mp3", "flac", "m4a", "ogg", "oga", "opus", "wav", "aac")
    }.getOrDefault(false)

    fun refererFor(url: String): String? {
        val lower = url.lowercase()
        return when {
            "rus.hitmotop" in lower -> "https://rus.hitmotop.com/"
            "eu.hitmotop" in lower -> "https://eu.hitmotop.com/"
            "hitmos.site" in lower || "hitmotop" in lower || "hitmcdn" in lower || "deliciousoranges" in lower -> "https://ru.hitmos.site/"
            "muzofond" in lower -> "https://muzofond.fm/"
            "lightaudio" in lower || "ligaudio" in lower -> "https://web.ligaudio.ru/"
            "mp3uk.net" in lower -> "https://mp3uk.net/"
            "sunproxy.net" in lower || "mp3krol.com" in lower -> "https://mp3krol.com/"
            "hotplayer.ru" in lower || "hitplayer.ru" in lower -> "https://box.hitplayer.ru/"
            "muzmo.cc" in lower || "mzmdl.com" in lower -> "https://rux.muzmo.cc/"
            "lmusic.kz" in lower -> "https://lmusic.kz/"
            "muzsky" in lower || "muzstorage" in lower || "dl.muzsky.net" in lower || "st.muzstorage.org" in lower -> "https://muzsky.net/"
            "muzrecord.com" in lower -> "https://muzrecord.com/"
            "muzok.net" in lower || "cdn.muzok.net" in lower -> "https://muzok.net/"
            else -> null
        }
    }

    private val probeClient = client.newBuilder()
        .connectTimeout(4_000, TimeUnit.MILLISECONDS)
        .readTimeout(5_000, TimeUnit.MILLISECONDS)
        .callTimeout(6_000, TimeUnit.MILLISECONDS)
        .build()

    internal fun estimateKbps(totalBytes: Long, durationSec: Int): Int {
        if (totalBytes <= 0L || durationSec <= 0) return 0
        val raw = ((totalBytes * 8L) / (durationSec * 1000L)).toInt()
        return when {
            raw >= 285 -> 320
            raw >= 220 -> 256
            raw >= 165 -> 192
            raw >= 105 -> 128
            raw >= 64 -> 96
            else -> 0
        }
    }

    /**
     * Проверяет, что ссылка отдаёт аудио, и заодно оценивает битрейт (kbps) по Content-Range/Content-Length.
     * Возвращает -1, если поток недоступен; 0 — доступен, но битрейт неизвестен; >0 — оценка kbps (128/192/256/320).
     */
    fun probeAudio(url: String, durationSec: Int = 0, referer: String? = refererFor(url)): Int =
        inspectAudio(url, durationSec, referer)?.estimatedKbps ?: -1

    internal data class AudioProbe(val contentType: String, val estimatedKbps: Int, val frameKbps: Int = 0) {
        val isFlac: Boolean get() = contentType == "audio/flac" || contentType == "audio/x-flac"
        // Фейковое качество: кадр MP3 заявляет 320, а размер файла на длительность даёт сильно меньше
        // (пережатый 128, завёрнутый в 320). Верим размеру, а не заголовку кадра.
        val fakeQuality: Boolean get() = isFakeQuality(frameKbps, estimatedKbps)
    }

    internal fun isFakeQuality(frameKbps: Int, estimatedKbps: Int): Boolean =
        frameKbps >= 256 && estimatedKbps in 1..160

    // Битрейт первого кадра MP3 (MPEG1 Layer III) из первых байтов, 0 — не нашли.
    internal fun mp3FrameKbps(bytes: ByteArray): Int {
        var i = 0
        if (bytes.size > 10 && bytes[0] == 'I'.code.toByte() && bytes[1] == 'D'.code.toByte() && bytes[2] == '3'.code.toByte()) {
            val size = ((bytes[6].toInt() and 0x7f) shl 21) or ((bytes[7].toInt() and 0x7f) shl 14) or
                ((bytes[8].toInt() and 0x7f) shl 7) or (bytes[9].toInt() and 0x7f)
            i = 10 + size
        }
        if (i < 0 || i + 3 >= bytes.size) return 0
        val table = intArrayOf(0,32,40,48,56,64,80,96,112,128,160,192,224,256,320,0)
        val end = minOf(bytes.size - 3, i + 8192)
        while (i < end) {
            val b0 = bytes[i].toInt() and 0xff; val b1 = bytes[i+1].toInt() and 0xff; val b2 = bytes[i+2].toInt() and 0xff
            if (b0 == 0xff && (b1 and 0xe0) == 0xe0 && (b1 and 0x18) == 0x18 && (b1 and 0x06) == 0x02) {
                val kbps = table[(b2 shr 4) and 0x0f]
                if (kbps > 0) return kbps
            }
            i++
        }
        return 0
    }

    /**
     * Универсальный детектор реального битрейта и формата по первым байтам файла (без сети — тестируется юнит-тестами).
     * Распознаёт FLAC (`fLaC`), Ogg/Opus (`OggS`/`OpusHead`), M4A/MP4 (`ftyp`) и первый валидный MP3-фрейм после ID3v2.
     * Для HTML/JSON-заглушек и мусора (вроде `fail` от антибота) возвращает -1.
     */
    internal fun detectAudioBitrate(bytes: ByteArray, contentLength: Long, durationSec: Int): Int {
        if (bytes.isEmpty()) return if (contentLength > 100_000L) estimateKbps(contentLength, durationSec) else -1
        // Проверка на HTML/XML/JSON-ошибку или текстовую заглушку вместо аудио.
        val headAscii = String(bytes, 0, minOf(bytes.size, 64), Charsets.ISO_8859_1).trimStart().lowercase()
        if (headAscii.startsWith("fail") || headAscii.startsWith("<!doc") || headAscii.startsWith("<html") ||
            headAscii.startsWith("<head") || headAscii.startsWith("<script") || headAscii.startsWith("<?xml") ||
            headAscii.startsWith("{\"er") || headAscii.startsWith("error")
        ) {
            return -1
        }
        // HLS-плейлист (например Hitplayer .m3u8)
        if (headAscii.startsWith("#extm3u")) return 192
        // WAV / RIFF lossless (PCM 16-bit stereo 44.1 kHz ≈ 1411 kbps)
        if (bytes.size >= 12 &&
            bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() && bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() && bytes[9] == 'A'.code.toByte() && bytes[10] == 'V'.code.toByte() && bytes[11] == 'E'.code.toByte()
        ) {
            return 1411
        }
        // FLAC lossless
        if (bytes.size >= 4 && bytes[0] == 'f'.code.toByte() && bytes[1] == 'L'.code.toByte() && bytes[2] == 'a'.code.toByte() && bytes[3] == 'C'.code.toByte()) {
            val est = estimateKbps(contentLength, durationSec)
            return if (est >= 500) est else 1000
        }
        // Ogg / Opus (отдельно проверяем заголовок OpusHead)
        if (bytes.size >= 4 && bytes[0] == 'O'.code.toByte() && bytes[1] == 'g'.code.toByte() && bytes[2] == 'g'.code.toByte() && bytes[3] == 'S'.code.toByte()) {
            val est = estimateKbps(contentLength, durationSec)
            val oggHead = String(bytes, 0, minOf(bytes.size, 128), Charsets.ISO_8859_1)
            return when {
                est > 0 -> est
                "OpusHead" in oggHead -> 160
                else -> 0
            }
        }
        // MP4 / M4A / AAC (ftyp box)
        if (bytes.size >= 8 && bytes[4] == 'f'.code.toByte() && bytes[5] == 't'.code.toByte() && bytes[6] == 'y'.code.toByte() && bytes[7] == 'p'.code.toByte()) {
            val est = estimateKbps(contentLength, durationSec)
            return if (est > 0) est else 256
        }
        // MP3: реальный битрейт считаем по размеру/длительности; при фейковом 320 верим размеру.
        val frame = mp3FrameKbps(bytes)
        val est = estimateKbps(contentLength, durationSec)
        return when {
            isFakeQuality(frame, est) -> est
            est > 0 -> est
            frame > 0 -> frame
            else -> 0
        }
    }

    @Volatile private var warmedAt = 0L
    /** Прогрев соединений к самым быстрым РФ-источникам: первый настоящий запрос не платит за DNS+TLS. */
    fun warmConnections() {
        val now = System.currentTimeMillis()
        if (now - warmedAt < 5 * 60_000L) return
        warmedAt = now
        Thread({
            for (base in listOf(
                "https://ru.hitmos.site/",
                "https://rux.muzmo.cc/",
                "https://lmusic.kz/",
                "https://muzsky.net/",
                "https://box.hitplayer.ru/",
                "https://zaycev.net/",
                "https://mp3krol.com/",
            )) {
                runCatching {
                    val req = Request.Builder().url(base).header("User-Agent", DESKTOP_UA).header("Range", "bytes=0-0").build()
                    executeWithBypass(base, 4000, req, fallbackClient = probeClient) { it.code }
                }
            }
        }, "warm-connections").apply { isDaemon = true }.start()
    }

    internal fun inspectAudio(url: String, durationSec: Int = 0, referer: String? = refererFor(url)): AudioProbe? = runCatching {
        val request = Request.Builder().url(url).header("User-Agent", DESKTOP_UA)
            .header("Accept-Language", "ru,en;q=0.8")
            .header("Range", "bytes=0-8191")
            .apply { if (referer != null) header("Referer", referer) }
            .build()
        executeWithBypass(url, 5500, request, fallbackClient = probeClient) { response ->
            val type = response.header("Content-Type").orEmpty().substringBefore(';').lowercase()
            val looksHls = ".m3u8" in url.lowercase()
            val ok = response.isSuccessful && (type.startsWith("audio/") || type.startsWith("video/") ||
                type.isEmpty() || type == "application/octet-stream" || type == "application/ogg" ||
                type == "application/vnd.apple.mpegurl" || type == "application/x-mpegurl" ||
                type == "application/mpegurl" || (looksHls && type == "text/plain")) &&
                response.body?.source()?.exhausted() == false
            if (!ok) return@executeWithBypass null
            val totalBytes = response.header("Content-Range")?.substringAfter('/')?.toLongOrNull()
                ?: response.header("Content-Length")?.toLongOrNull()?.takeIf { response.code == 200 }
                ?: -1L
            // Первые байты для проверки формата/заголовка; если сервер проигнорировал Range, не качаем файл целиком.
            val head = runCatching {
                val src = response.body!!.source(); val buf = okio.Buffer()
                src.read(buf, 8192L); buf.readByteArray()
            }.getOrNull() ?: ByteArray(0)
            if (looksHls && type == "text/plain") {
                val headAscii = String(head, 0, minOf(head.size, 64), Charsets.ISO_8859_1).trimStart().lowercase()
                if (!headAscii.startsWith("#extm3u")) return@executeWithBypass null
            }
            val detected = detectAudioBitrate(head, totalBytes, durationSec)
            if (detected < 0) return@executeWithBypass null
            val frame = mp3FrameKbps(head)
            val isRiffWav = head.size >= 12 &&
                head[0] == 'R'.code.toByte() && head[1] == 'I'.code.toByte() && head[2] == 'F'.code.toByte() && head[3] == 'F'.code.toByte() &&
                head[8] == 'W'.code.toByte() && head[9] == 'A'.code.toByte() && head[10] == 'V'.code.toByte() && head[11] == 'E'.code.toByte()
            val normType = when {
                type.isEmpty() && isRiffWav -> "audio/wav"
                type.isEmpty() && detected >= 1000 -> "audio/flac"
                else -> type
            }
            AudioProbe(normType, if (detected >= 1400 && isRiffWav) 1411 else if (detected >= 1000) 1000 else detected, frame)
        }
    }.getOrNull()

    fun canReadAudio(url: String, referer: String? = refererFor(url)): Boolean = probeAudio(url, 0, referer) >= 0

    fun bytes(url: String, ua: String = MOBILE_UA, timeoutMs: Int = 15_000, maxBytes: Long = Long.MAX_VALUE): ByteArray {
        val req = Request.Builder().url(url)
            .header("User-Agent", ua)
            .build()
        return executeWithBypass(url, timeoutMs, req) { resp ->
            if (!resp.isSuccessful) throw HttpError(resp.code, url)
            val source = resp.body?.source() ?: return@executeWithBypass ByteArray(0)
            if (maxBytes != Long.MAX_VALUE && source.request(maxBytes + 1)) {
                throw java.io.IOException("Изображение слишком большое")
            }
            source.readByteArray()
        }
    }

    fun post(
        url: String,
        body: String,
        contentType: String = "application/json",
        ua: String = DESKTOP_UA,
        timeoutMs: Int = 15_000,
        headers: Map<String, String> = emptyMap(),
    ): String {
        val req = Request.Builder().url(url)
            .post(body.toRequestBody(contentType.toMediaType()))
            .header("User-Agent", ua)
            .header("Accept-Language", "ru,en;q=0.8")
            .apply { headers.forEach { (k, v) -> header(k, v) } }
            .build()
        return executeWithBypass(url, timeoutMs, req) { resp ->
            if (!resp.isSuccessful) throw HttpError(resp.code, url)
            resp.body?.string().orEmpty()
        }
    }

    /**
     * Отправка application/x-www-form-urlencoded POST (например для безопасной передачи VK-токена в теле).
     * При [allowErrorBody] = true непустое тело ответа с ошибкой (например JSON ошибки VK API) возвращается вместо исключения.
     */
    fun postForm(
        url: String,
        params: List<Pair<String, String>>,
        ua: String = DESKTOP_UA,
        timeoutMs: Int = 15_000,
        headers: Map<String, String> = emptyMap(),
        allowErrorBody: Boolean = false,
    ): String {
        val body = params.joinToString("&") { (k, v) -> "${enc(k)}=${enc(v)}" }
        val req = Request.Builder().url(url)
            .post(body.toRequestBody("application/x-www-form-urlencoded; charset=utf-8".toMediaType()))
            .header("User-Agent", ua)
            .header("Accept-Language", "ru,en;q=0.8")
            .apply { headers.forEach { (k, v) -> header(k, v) } }
            .build()
        return executeWithBypass(url, timeoutMs, req) { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful && !(allowErrorBody && text.isNotBlank())) throw HttpError(resp.code, url)
            text
        }
    }

    fun json(url: String): JSONObject = JSONObject(get(url))

    // ---------------- Ответы на телефоне (главная открывается мгновенно) ----------------

    private val offline = ThreadLocal<Boolean>()

    /** Выполнить [block], беря ответы только с телефона (что сохранено в прошлый раз), без сети. */
    fun <T> fromDisk(block: () -> T): T {
        offline.set(true)
        try { return block() } finally { offline.set(false) }
    }

    val isOffline get() = offline.get() == true

    private val sha1Digest = ThreadLocal.withInitial { java.security.MessageDigest.getInstance("SHA-1") }

    internal fun sha1(s: String): String {
        val bytes = sha1Digest.get()!!.apply { reset() }.digest(s.toByteArray())
        val hex = CharArray(bytes.size * 2)
        val digits = "0123456789abcdef"
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            hex[i * 2] = digits[v ushr 4]
            hex[i * 2 + 1] = digits[v and 0x0F]
        }
        return String(hex)
    }

    private fun diskFile(url: String): java.io.File =
        java.io.File(App.instance.cacheDir, "http/${sha1(url)}").apply { parentFile?.mkdirs() }

    /**
     * JSON с сохранением на телефон. В режиме [fromDisk] — только сохранённое (любой давности);
     * иначе из сети, а если сеть не ответила — последнее сохранённое.
     */
    fun cachedJson(url: String, timeoutMs: Int = 20_000): JSONObject {
        val f = diskFile(url)
        if (isOffline) return JSONObject(f.readText())
        return try {
            val text = get(url, timeoutMs = timeoutMs)
            val json = JSONObject(text)
            runCatching {
                val tmp = java.io.File(f.parentFile, "${f.name}.tmp.${Thread.currentThread().id}")
                tmp.writeText(text)
                if (!tmp.renameTo(f)) tmp.delete()
            }
            json
        } catch (e: Exception) {
            if (f.exists()) {
                runCatching { JSONObject(f.readText()) }.getOrElse {
                    f.delete()
                    throw e
                }
            } else throw e
        }
    }

    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    fun encPath(s: String): String = enc(s).replace("+", "%20")

    /**
     * Раскрывает короткую ссылку (spotify.link, deezer.page.link и т.п.), не переходя в приложения:
     * притворяемся компьютером, иначе сервисы отправляют телефон по intent://.
     * Возвращает первый адрес, на котором сработал [done], или последний адрес / тело страницы.
     */
    fun expand(url: String, done: (String) -> Boolean): String {
        var current = url
        repeat(6) {
            val req = Request.Builder().url(current).header("User-Agent", DESKTOP_UA).build()
            noRedirectClient.newCall(req).execute().use { resp ->
                val location = resp.header("Location")
                    ?: return runCatching { resp.body?.string().orEmpty() }.getOrDefault(current)
                if (done(location)) return location
                val next = runCatching { URL(URL(current), location).toString() }.getOrNull() ?: return location
                if (!next.startsWith("http")) return location
                current = next
            }
        }
        return current
    }
}

/**
 * In-memory DNS-кэш с TTL, ограничением размера и stale-фолбэком при временном сбое сети.
 * Ускоряет повторные запросы к РФ-зеркалам и CDN без зависимости от Android API.
 */
internal class CachingDns(
    private val ttlMs: Long = 5 * 60_000L,
    private val maxEntries: Int = 256,
    private val clock: () -> Long = System::currentTimeMillis,
    private val delegate: (String) -> List<java.net.InetAddress> = { host -> okhttp3.Dns.SYSTEM.lookup(host) },
) : okhttp3.Dns {
    private data class Entry(val addresses: List<java.net.InetAddress>, val expiresAtMs: Long)

    private val lock = Any()
    private val cache = LinkedHashMap<String, Entry>(64, 0.75f, true)

    override fun lookup(hostname: String): List<java.net.InetAddress> {
        val key = hostname.trim().lowercase()
        val now = clock()
        val cached = synchronized(lock) { cache[key] }
        if (cached != null && now < cached.expiresAtMs && cached.addresses.isNotEmpty()) {
            return cached.addresses
        }
        return try {
            val fresh = delegate(hostname)
            if (fresh.isNotEmpty()) {
                synchronized(lock) {
                    cache[key] = Entry(fresh, now + ttlMs)
                    while (cache.size > maxEntries) {
                        val it = cache.entries.iterator()
                        if (it.hasNext()) { it.next(); it.remove() } else break
                    }
                }
            }
            fresh
        } catch (err: Exception) {
            if (cached != null && cached.addresses.isNotEmpty()) cached.addresses else throw err
        }
    }
}
