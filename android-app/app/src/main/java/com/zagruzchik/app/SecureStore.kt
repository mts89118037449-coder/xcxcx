package com.zagruzchik.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Защищённое хранилище секретов поверх Android Keystore (AES-256-GCM).
 *
 * Особенности:
 * - Ключ создаётся внутри аппаратного/системного Android Keystore и не покидает его.
 * - Значения хранятся в SharedPreferences в формате `enc:v1:<base64(iv + ciphertext + tag)>`.
 * - При первом чтении старого plaintext-значения оно прозрачно перешифровывается и перезаписывается.
 * - В качестве AAD передаётся `<prefsName>:<key>`, чтобы нельзя было переставить шифротекст между ключами.
 * - Если Keystore недоступен (JVM юнит-тесты или сбойная прошивка), используется безопасный
 *   in-memory фолбэк — секрет НЕ сохраняется открытым текстом на диск.
 * - Используется собственный RFC 4648 Base64 без android.util.Base64 (совместимо с API 24 и чистыми JVM-тестами).
 */
object SecureStore {
    internal const val PREFIX = "enc:v1:"
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "soundaura_secrets_aes_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val IV_LEN = 12
    private const val TAG_BITS = 128

    private val random = SecureRandom()
    private val memoryFallback = ConcurrentHashMap<String, String>()
    @Volatile private var keystoreUnavailableLogged = false

    /** Минимальная абстракция key-value хранилища для чистых JVM-тестов. */
    internal interface BackingPrefs {
        fun getString(key: String): String?
        fun putString(key: String, value: String)
        fun remove(key: String)
        fun allKeys(): Set<String>
    }

    /** Адаптер над Android SharedPreferences. */
    private class AndroidBackingPrefs(
        private val prefs: android.content.SharedPreferences,
    ) : BackingPrefs {
        override fun getString(key: String): String? = prefs.getString(key, null)
        override fun putString(key: String, value: String) {
            prefs.edit().putString(key, value).apply()
        }
        override fun remove(key: String) {
            prefs.edit().remove(key).apply()
        }
        override fun allKeys(): Set<String> = prefs.all.keys.toSet()
    }

    /** Прочитать секрет с прозрачной миграцией старого plaintext-значения. */
    fun get(ctx: Context, prefsName: String, key: String): String {
        val memKey = "$prefsName:$key"
        val prefs = AndroidBackingPrefs(ctx.applicationContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE))
        val secretKey = getOrCreateKey()
        if (secretKey == null) {
            val raw = prefs.getString(key)
            if (raw != null && !raw.startsWith(PREFIX)) {
                // Мигрировать без Keystore некуда — переносим в память и не оставляем открытый текст на диске.
                memoryFallback[memKey] = raw
                prefs.remove(key)
                return raw
            }
            return memoryFallback[memKey].orEmpty()
        }
        return getInternal(prefs, prefsName, key, secretKey) ?: memoryFallback[memKey].orEmpty()
    }

    /** Сохранить секрет. Пустая строка удаляет ключ. */
    fun put(ctx: Context, prefsName: String, key: String, value: String) {
        val memKey = "$prefsName:$key"
        val prefs = AndroidBackingPrefs(ctx.applicationContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE))
        if (value.isEmpty()) {
            remove(ctx, prefsName, key)
            return
        }
        val secretKey = getOrCreateKey()
        if (secretKey == null) {
            // Без Keystore держим только в памяти процесса, не пишем plaintext в SharedPreferences.
            memoryFallback[memKey] = value
            prefs.remove(key)
            return
        }
        val ok = putInternal(prefs, prefsName, key, value, secretKey)
        if (ok) {
            memoryFallback.remove(memKey)
        } else {
            memoryFallback[memKey] = value
            prefs.remove(key)
        }
    }

    /** Удалить конкретный секрет из prefs и памяти. */
    fun remove(ctx: Context, prefsName: String, key: String) {
        memoryFallback.remove("$prefsName:$key")
        ctx.applicationContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
            .edit().remove(key).apply()
    }

    /** Удалить все зашифрованные секреты в указанном пространстве prefs (и из памяти). */
    fun clear(ctx: Context, prefsName: String) {
        val prefix = "$prefsName:"
        memoryFallback.keys.filter { it.startsWith(prefix) }.forEach { memoryFallback.remove(it) }
        val prefs = ctx.applicationContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val editor = prefs.edit()
        for ((k, v) in prefs.all) {
            if (v is String && v.startsWith(PREFIX)) editor.remove(k)
        }
        editor.apply()
    }

    /** Очистить только внутренний in-memory фолбэк (удобно в тестах). */
    internal fun clearMemoryFallback() {
        memoryFallback.clear()
    }

    internal fun getInternal(
        prefs: BackingPrefs,
        prefsName: String,
        key: String,
        secretKey: SecretKey,
    ): String? {
        val raw = prefs.getString(key) ?: return null
        if (raw.isEmpty()) return ""
        val aad = "$prefsName:$key".toByteArray(Charsets.UTF_8)
        if (raw.startsWith(PREFIX)) {
            val dec = decryptWithKey(raw, secretKey, aad)
            if (dec == null) {
                // Ключ сменился или запись повреждена — чистим битый шифротекст.
                prefs.remove(key)
                return null
            }
            return dec
        }
        // Прозрачная миграция старого открытого значения в enc:v1:...
        val enc = encryptWithKey(raw, secretKey, aad)
        if (enc != null) prefs.putString(key, enc)
        return raw
    }

    internal fun putInternal(
        prefs: BackingPrefs,
        prefsName: String,
        key: String,
        value: String,
        secretKey: SecretKey,
    ): Boolean {
        if (value.isEmpty()) {
            prefs.remove(key)
            return true
        }
        val aad = "$prefsName:$key".toByteArray(Charsets.UTF_8)
        val enc = encryptWithKey(value, secretKey, aad) ?: return false
        prefs.putString(key, enc)
        return true
    }

    internal fun encryptWithKey(plaintext: String, secretKey: SecretKey, aad: ByteArray = ByteArray(0)): String? =
        runCatching {
            val iv = ByteArray(IV_LEN).also { random.nextBytes(it) }
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(TAG_BITS, iv))
            if (aad.isNotEmpty()) cipher.updateAAD(aad)
            val ct = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
            val combined = ByteArray(iv.size + ct.size)
            System.arraycopy(iv, 0, combined, 0, iv.size)
            System.arraycopy(ct, 0, combined, iv.size, ct.size)
            PREFIX + base64Encode(combined)
        }.getOrNull()

    internal fun decryptWithKey(encoded: String, secretKey: SecretKey, aad: ByteArray = ByteArray(0)): String? {
        if (!encoded.startsWith(PREFIX)) return null
        return runCatching {
            val combined = base64Decode(encoded.removePrefix(PREFIX)) ?: return@runCatching null
            if (combined.size <= IV_LEN + TAG_BITS / 8) return@runCatching null
            val iv = combined.copyOfRange(0, IV_LEN)
            val ct = combined.copyOfRange(IV_LEN, combined.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(TAG_BITS, iv))
            if (aad.isNotEmpty()) cipher.updateAAD(aad)
            String(cipher.doFinal(ct), Charsets.UTF_8)
        }.getOrNull()
    }

    @Synchronized
    private fun getOrCreateKey(): SecretKey? {
        return try {
            val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
            (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
            val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            gen.init(spec)
            gen.generateKey()
        } catch (t: Throwable) {
            if (!keystoreUnavailableLogged) {
                keystoreUnavailableLogged = true
                runCatching { AppLog.add("SECURE-STORE: Android Keystore недоступен (${t.javaClass.simpleName}) — использую память сессии") }
            }
            null
        }
    }

    // Чистый Base64 (RFC 4648) без android.util.Base64 и API 26+, чтобы одинаково работать на API 24 и в JVM-тестах.
    private const val B64_ALPHA = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

    internal fun base64Encode(data: ByteArray): String {
        if (data.isEmpty()) return ""
        val out = StringBuilder((data.size + 2) / 3 * 4)
        var i = 0
        while (i < data.size) {
            val b0 = data[i].toInt() and 0xFF
            val has1 = i + 1 < data.size
            val has2 = i + 2 < data.size
            val b1 = if (has1) data[i + 1].toInt() and 0xFF else 0
            val b2 = if (has2) data[i + 2].toInt() and 0xFF else 0
            out.append(B64_ALPHA[b0 ushr 2])
            out.append(B64_ALPHA[((b0 and 0x03) shl 4) or (b1 ushr 4)])
            out.append(if (has1) B64_ALPHA[((b1 and 0x0F) shl 2) or (b2 ushr 6)] else '=')
            out.append(if (has2) B64_ALPHA[b2 and 0x3F] else '=')
            i += 3
        }
        return out.toString()
    }

    internal fun base64Decode(text: String): ByteArray? {
        val clean = text.trim()
        if (clean.isEmpty()) return ByteArray(0)
        if (clean.length % 4 != 0) return null
        val rev = IntArray(128) { -1 }
        for (i in B64_ALPHA.indices) rev[B64_ALPHA[i].code] = i
        var pad = 0
        if (clean.endsWith("==")) pad = 2 else if (clean.endsWith("=")) pad = 1
        val out = ByteArray(clean.length / 4 * 3 - pad)
        var oi = 0
        var i = 0
        while (i < clean.length) {
            val c0 = clean[i].code; val c1 = clean[i + 1].code
            val c2 = clean[i + 2]; val c3 = clean[i + 3]
            if (c0 >= 128 || c1 >= 128 || rev[c0] < 0 || rev[c1] < 0) return null
            val v0 = rev[c0]; val v1 = rev[c1]
            val v2 = if (c2 == '=') 0 else if (c2.code < 128 && rev[c2.code] >= 0) rev[c2.code] else return null
            val v3 = if (c3 == '=') 0 else if (c3.code < 128 && rev[c3.code] >= 0) rev[c3.code] else return null
            val n = (v0 shl 18) or (v1 shl 12) or (v2 shl 6) or v3
            if (oi < out.size) out[oi++] = ((n ushr 16) and 0xFF).toByte()
            if (oi < out.size) out[oi++] = ((n ushr 8) and 0xFF).toByte()
            if (oi < out.size) out[oi++] = (n and 0xFF).toByte()
            i += 4
        }
        return out
    }
}
