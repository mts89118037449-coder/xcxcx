package com.zagruzchik.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * Юнит-тесты SecureStore: AES-256-GCM шифрование, AAD-привязка,
 * прозрачная миграция plaintext, удаление битых записей, RFC 4648 Base64 и скрытие VK-токена из URL.
 */
class SecureStoreTest {

    private class FakePrefs : SecureStore.BackingPrefs {
        val map = LinkedHashMap<String, String>()
        override fun getString(key: String): String? = map[key]
        override fun putString(key: String, value: String) { map[key] = value }
        override fun remove(key: String) { map.remove(key) }
        override fun allKeys(): Set<String> = map.keys.toSet()
    }

    private fun newAesKey(): SecretKey =
        KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test
    fun base64RoundTripAllLengths() {
        for (len in listOf(0, 1, 2, 3, 4, 5, 16, 17, 31, 64, 255)) {
            val data = ByteArray(len) { ((it * 37 + 13) and 0xFF).toByte() }
            val enc = SecureStore.base64Encode(data)
            val dec = SecureStore.base64Decode(enc)
            assertNotNull("len=$len", dec)
            assertArrayEquals("len=$len", data, dec)
        }
        assertNull(SecureStore.base64Decode("abc"))
        assertNull(SecureStore.base64Decode("ab!d"))
    }

    @Test
    fun encryptDecryptUsesRandomIvAndProtectsPlaintext() {
        val key = newAesKey()
        val secret = "vk1.a.super-secret-token-12345"
        val aad = "vk:token".toByteArray(Charsets.UTF_8)

        val enc1 = SecureStore.encryptWithKey(secret, key, aad)
        val enc2 = SecureStore.encryptWithKey(secret, key, aad)
        assertNotNull(enc1)
        assertNotNull(enc2)
        assertTrue(enc1!!.startsWith(SecureStore.PREFIX))
        assertFalse(enc1.contains(secret))
        assertNotEquals("Два шифрования обязаны давать разный IV/шифротекст", enc1, enc2)

        assertEquals(secret, SecureStore.decryptWithKey(enc1, key, aad))
        assertEquals(secret, SecureStore.decryptWithKey(enc2!!, key, aad))
    }

    @Test
    fun tamperedCiphertextOrWrongAadFails() {
        val key = newAesKey()
        val otherKey = newAesKey()
        val enc = SecureStore.encryptWithKey("api_hash_abcdef123456", key, "telegram:api_hash".toByteArray())!!

        assertNull(SecureStore.decryptWithKey(enc, key, "app:discord_token".toByteArray()))
        assertNull(SecureStore.decryptWithKey(enc, otherKey, "telegram:api_hash".toByteArray()))
        val last = enc.last()
        val badChar = if (last == 'A') 'B' else 'A'
        val tampered = enc.dropLast(1) + badChar
        assertNull(SecureStore.decryptWithKey(tampered, key, "telegram:api_hash".toByteArray()))
    }

    @Test
    fun migratesLegacyPlaintextTransparently() {
        val key = newAesKey()
        val prefs = FakePrefs()
        prefs.map["discord_token"] = "mfa.legacy_plaintext_token"

        val first = SecureStore.getInternal(prefs, "app", "discord_token", key)
        assertEquals("mfa.legacy_plaintext_token", first)

        val stored = prefs.map["discord_token"]
        assertNotNull(stored)
        assertTrue(stored!!.startsWith(SecureStore.PREFIX))
        assertFalse(stored.contains("legacy_plaintext_token"))

        assertEquals("mfa.legacy_plaintext_token", SecureStore.getInternal(prefs, "app", "discord_token", key))
    }

    @Test
    fun corruptedRecordRemovedOnRead() {
        val key = newAesKey()
        val prefs = FakePrefs()
        prefs.map["token"] = "${SecureStore.PREFIX}QUJDREVGR0hJSktMTU5PUFFSU1RVVldYWVo="

        assertNull(SecureStore.getInternal(prefs, "vk", "token", key))
        assertFalse(prefs.map.containsKey("token"))
    }

    @Test
    fun putEmptyRemovesKeyAndVkBuildApiUrlHidesToken() {
        val key = newAesKey()
        val prefs = FakePrefs()
        assertTrue(SecureStore.putInternal(prefs, "vk", "token", "secret_tok", key))
        assertTrue(prefs.map["token"]!!.startsWith(SecureStore.PREFIX))
        assertTrue(SecureStore.putInternal(prefs, "vk", "token", "", key))
        assertFalse(prefs.map.containsKey("token"))

        val url = VkSource.buildApiUrl(
            method = "audio.search",
            params = listOf("q" to "кино", "count" to "5"),
            token = "vk1.a.top_secret",
            tokenType = VkSource.TOKEN_TYPE_KATE,
            deviceId = "dev000",
        )
        assertFalse("Токен не должен попадать в query URL", url.contains("top_secret"))
        assertFalse("access_token не должен быть в query URL", url.contains("access_token"))
        assertTrue(url.contains("v=5.131"))

        val form = VkSource.buildApiFormFields(listOf("q" to "кино", "count" to "5"), "vk1.a.top_secret")
        assertEquals("vk1.a.top_secret", form["access_token"])
        assertEquals("5.131", form["v"])
        assertEquals("кино", form["q"])
    }

    @Test
    fun migratesAllSettingsApiKeysAndSubsonicPass() {
        val key = newAesKey()
        val prefs = FakePrefs()
        val secrets = mapOf(
            "europeanaApiKey" to "eu_demo_123",
            "pixabayApiKey" to "px_demo_456",
            "audiomackKey" to "am_demo_789",
            "mirloKey" to "ml_demo_abc",
            "subsonicPass" to "sub_pass_!@#",
        )
        // Старые открытые значения должны прозрачно мигрировать в AES-256-GCM с привязкой к ключу через AAD.
        secrets.forEach { (k, v) -> prefs.map[k] = v }
        secrets.forEach { (k, expected) ->
            assertEquals(expected, SecureStore.getInternal(prefs, "app", k, key))
            val enc = prefs.map[k]
            assertNotNull(enc)
            assertTrue("$k должен быть зашифрован", enc!!.startsWith(SecureStore.PREFIX))
            assertFalse("$k не должен содержать открытый текст", enc.contains(expected))
            // Подстановка шифротекста под другой ключ AAD обязана отклоняться.
            val wrongKey = if (k == "subsonicPass") "mirloKey" else "subsonicPass"
            assertNull(SecureStore.decryptWithKey(enc, key, "app:$wrongKey".toByteArray(Charsets.UTF_8)))
        }
        // Повторное чтение расшифровывает уже зашифрованные записи.
        secrets.forEach { (k, expected) ->
            assertEquals(expected, SecureStore.getInternal(prefs, "app", k, key))
        }
    }
}
