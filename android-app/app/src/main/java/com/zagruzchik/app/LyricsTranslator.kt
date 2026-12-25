package com.zagruzchik.app

import android.content.Context
import org.json.JSONArray
import java.util.concurrent.ConcurrentHashMap

/**
 * Переводчик синхронных (LRCLIB) и обычных текстов песен на русский язык.
 *
 * Использует Google Translate (`client=gtx`), переводит синхронные строки пачками по 25 штук
 * с сохранением точных таймкодов `Lyrics.Line.timeMs`, и кэширует переводы в LRU-кэше в памяти
 * для мгновенного отображения как в [LyricsSheet], так и в [NowPlayingActivity].
 */
object LyricsTranslator {

    private const val PREFS = "soundaura_lyrics"
    private const val KEY_IN_PLAYER = "translate_in_player"
    private const val MAX_CACHE_ENTRIES = 48
    private const val SYNCED_BATCH_SIZE = 50
    private const val PLAIN_CHUNK_MAX_CHARS = 1600
    private const val HTTP_TIMEOUT_MS = 6_000

    private val cache = ConcurrentHashMap<String, List<Lyrics.Line>>()
    private val lruOrder = ArrayDeque<String>()
    private val lruLock = Any()

    /** Включён ли перевод синхронных строк прямо в плеере (NowPlayingActivity). */
    fun isEnabledInPlayer(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_IN_PLAYER, false)

    /** Переключает отображение переведённых синхронных строк в плеере. */
    fun setEnabledInPlayer(ctx: Context, on: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_IN_PLAYER, on)
            .apply()
    }

    /** Возвращает закэшированный перевод синхронных строк для [track], либо null. */
    fun cached(track: Track): List<Lyrics.Line>? {
        val key = Library.key(track)
        val hit = cache[key] ?: return null
        touchLru(key)
        return hit
    }

    /**
     * Переводит синхронные строки караоке на русский язык пачками по 25 непустых строк,
     * сохраняя точный `timeMs` каждой строки. Возвращает null, если сеть недоступна.
     */
    /**
     * build 257: перевод был медленным — пачки по 25 строк шли строго
     * последовательно, каждая с таймаутом 10 с. Теперь пачки по 50,
     * четыре параллельно, а [onProgress] отдаёт частичный результат
     * сразу после первой готовой пачки: нажал кнопку — перевод уже
     * виден, остальные строки догоняют на ходу.
     */
    fun translateSynced(
        track: Track,
        lines: List<Lyrics.Line>,
        onProgress: ((List<Lyrics.Line>) -> Unit)? = null,
    ): List<Lyrics.Line>? {
        if (lines.isEmpty()) return emptyList()
        val key = Library.key(track)
        cache[key]?.takeIf { it.size == lines.size }?.let {
            touchLru(key)
            return it
        }

        val result = lines.toMutableList()
        val nonBlankIndices = lines.indices.filter { lines[it].text.isNotBlank() }
        if (nonBlankIndices.isEmpty()) {
            putCache(key, result)
            return result
        }

        var anyBatchSucceeded = false
        val chunks = nonBlankIndices.chunked(SYNCED_BATCH_SIZE)
        val pool = java.util.concurrent.Executors.newFixedThreadPool(4)
        try {
            val futures = chunks.map { chunk ->
                pool.submit<Pair<List<Int>, List<Lyrics.Line>>?> {
                    val batch = chunk.map { lines[it] }
                    val payload = batch.joinToString("\n") { it.text.replace('\r', ' ').replace('\n', ' ').trim() }
                    val translatedBlock = requestTranslate(payload) ?: return@submit null
                    chunk to mergeTranslatedLines(batch, translatedBlock)
                }
            }
            for (f in futures) {
                val done = runCatching { f.get() }.getOrNull() ?: continue
                anyBatchSucceeded = true
                val (chunk, merged) = done
                for (j in chunk.indices) result[chunk[j]] = merged[j]
                onProgress?.invoke(result.toList())
            }
        } finally {
            pool.shutdownNow()
        }

        if (!anyBatchSucceeded) return null
        val immutable = result.toList()
        putCache(key, immutable)
        return immutable
    }

    /** Переводит обычный (несинхронный) текст песни на русский язык. */
    fun translatePlain(text: String): String? {
        if (text.isBlank()) return null
        val chunks = splitPlainIntoChunks(text, PLAIN_CHUNK_MAX_CHARS)
        if (chunks.isEmpty()) return null
        val pool = java.util.concurrent.Executors.newFixedThreadPool(4)
        val translated = try {
            chunks.map { chunk -> pool.submit<String?> { requestTranslate(chunk) } }
                .map { runCatching { it.get() }.getOrNull() }
        } finally { pool.shutdownNow() }
        val out = ArrayList<String>(chunks.size)
        var anyOk = false
        chunks.forEachIndexed { i, chunk ->
            val tr = translated[i]
            if (!tr.isNullOrBlank()) { anyOk = true; out += tr.trim() } else out += chunk
        }
        return if (anyOk) out.joinToString("\n").trim().ifEmpty { null } else null
    }

    /**
     * Чистая функция 1-к-1 сопоставления переведённого блока строкам оригинала
     * с сохранением точных `timeMs`. Если переведённая строка пуста или отсутствует —
     * используется оригинальный текст.
     */
    internal fun mergeTranslatedLines(
        original: List<Lyrics.Line>,
        translatedBlock: String,
    ): List<Lyrics.Line> {
        if (original.isEmpty()) return emptyList()
        val normalized = translatedBlock.replace("\r\n", "\n").replace('\r', '\n')
        val translatedLines = normalized.split('\n')
        return original.mapIndexed { idx, line ->
            if (line.text.isBlank()) {
                Lyrics.Line(line.timeMs, line.text)
            } else {
                val tr = translatedLines.getOrNull(idx)?.trim()
                Lyrics.Line(line.timeMs, if (tr.isNullOrBlank()) line.text else tr)
            }
        }
    }

    internal fun parseGoogleTranslateJson(raw: String): String? = runCatching {
        val outer = JSONArray(raw)
        val sentences = outer.optJSONArray(0) ?: return@runCatching null
        buildString {
            for (i in 0 until sentences.length()) {
                sentences.optJSONArray(i)?.optString(0)?.let { append(it) }
            }
        }.ifBlank { null }
    }.getOrNull()

    internal fun splitPlainIntoChunks(text: String, maxChars: Int): List<String> {
        if (text.isBlank() || maxChars <= 0) return emptyList()
        val lines = text.replace("\r\n", "\n").split('\n')
        val chunks = ArrayList<String>()
        val sb = StringBuilder()
        for (rawLine in lines) {
            val line = rawLine.trimEnd()
            if (sb.isNotEmpty() && sb.length + 1 + line.length > maxChars) {
                chunks += sb.toString()
                sb.setLength(0)
            }
            if (line.length > maxChars) {
                if (sb.isNotEmpty()) {
                    chunks += sb.toString()
                    sb.setLength(0)
                }
                var pos = 0
                while (pos < line.length) {
                    val end = (pos + maxChars).coerceAtMost(line.length)
                    chunks += line.substring(pos, end)
                    pos = end
                }
            } else {
                if (sb.isNotEmpty()) sb.append('\n')
                sb.append(line)
            }
        }
        if (sb.isNotEmpty()) chunks += sb.toString()
        return chunks
    }

    private fun requestTranslate(text: String): String? = runCatching {
        val url = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=ru&dt=t&q=" + Http.enc(text)
        val raw = Http.get(url, timeoutMs = HTTP_TIMEOUT_MS)
        parseGoogleTranslateJson(raw)
    }.getOrNull()

    private fun putCache(key: String, value: List<Lyrics.Line>) {
        cache[key] = value
        synchronized(lruLock) {
            lruOrder.remove(key)
            lruOrder.addLast(key)
            while (lruOrder.size > MAX_CACHE_ENTRIES) {
                val evicted = lruOrder.removeFirstOrNull() ?: break
                cache.remove(evicted)
            }
        }
    }

    private fun touchLru(key: String) {
        synchronized(lruLock) {
            if (lruOrder.remove(key)) {
                lruOrder.addLast(key)
            }
        }
    }
}
