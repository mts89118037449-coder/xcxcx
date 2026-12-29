package com.zagruzchik.app

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Сборка 248, блок 6: реестр серых модулей.
 * Главное, что сторожит тест: все модули выключены по умолчанию, включаются только
 * явной записью, у каждого есть русское предупреждение про неофициальный клиент,
 * риск поломки и условия сервиса, а запрещённых модулей (чужие аккаунты, пулы
 * токенов, KHInsider, Soulseek) в реестре нет.
 */
class GreyModulesTest {

    @Test fun registryHasAllPlannedModules() {
        assertEquals(
            listOf(
                GreyModules.YOUTUBE_MUSIC,
                GreyModules.SOUNDCLOUD,
                GreyModules.JIOSAAVN_GAANA,
                GreyModules.YANDEX_MUSIC,
                GreyModules.ZVUK,
                GreyModules.KION,
                GreyModules.LYRICS_GREY,
                GreyModules.CANVAS,
            ),
            GreyModules.modules.map { it.id },
        )
        // Id уникальны: они часть ключа в SharedPreferences, дубль сломал бы переключатели.
        assertEquals(GreyModules.modules.size, GreyModules.modules.map { it.id }.toSet().size)
    }

    @Test fun allModulesAreOffByDefault() {
        val prefs = FakePrefs()
        GreyModules.modules.forEach { module ->
            assertFalse("модуль ${module.id} должен быть выключен по умолчанию",
                GreyModules.isEnabled(prefs, module.id))
        }
    }

    @Test fun enablingIsExplicitAndReversible() {
        val prefs = FakePrefs()
        assertTrue(GreyModules.setEnabled(prefs, GreyModules.JIOSAAVN_GAANA, true))
        assertTrue(GreyModules.isEnabled(prefs, GreyModules.JIOSAAVN_GAANA))
        // Включение одного модуля не включает соседние.
        assertFalse(GreyModules.isEnabled(prefs, GreyModules.YOUTUBE_MUSIC))
        assertTrue(GreyModules.setEnabled(prefs, GreyModules.JIOSAAVN_GAANA, false))
        assertFalse(GreyModules.isEnabled(prefs, GreyModules.JIOSAAVN_GAANA))
    }

    @Test fun unknownModuleIsNeverEnabledAndNotStored() {
        val prefs = FakePrefs()
        assertFalse(GreyModules.isEnabled(prefs, "no_such_module"))
        assertFalse(GreyModules.setEnabled(prefs, "no_such_module", true))
        assertTrue(prefs.values.isEmpty())
        // Предупреждение для неизвестного id всё равно есть — интерфейс не покажет пустоту.
        assertTrue(GreyModules.warning("no_such_module").isNotBlank())
    }

    @Test fun everyModuleHasRussianWarningAboutRisk() {
        GreyModules.modules.forEach { module ->
            val warning = GreyModules.warning(module.id)
            assertEquals(module.warning, warning)
            assertTrue("${module.id}: нет слова «неофициальн»", "неофициальн" in warning.lowercase())
            assertTrue("${module.id}: нет риска поломки", "перестать работать" in warning)
            assertTrue("${module.id}: нет про условия сервиса", "условия" in warning)
            assertTrue("${module.id}: нет «на свой риск»", "на свой риск" in warning)
            assertTrue("${module.id}: пустое название или подсказка",
                module.label.isNotBlank() && module.hint.isNotBlank())
        }
    }

    @Test fun forbiddenModulesAreAbsent() {
        // Чужие аккаунты/пулы токенов, lossless-реле, утечки, KHInsider, Soulseek — не делаем.
        val allText = GreyModules.modules.joinToString(" ") { "${it.id} ${it.label} ${it.hint}" }.lowercase()
        listOf("khinsider", "soulseek", "token", "токен", "реле", "чуж", "утечк").forEach { banned ->
            assertFalse("в реестре не должно быть «$banned»", banned in allText)
        }
    }

    @Test fun implementedFlagsMatchExistingSources() {
        // Код уже есть: NewPipeSource (YouTube Music, SoundCloud), JioSaavnSource, Lyrics.
        assertTrue(GreyModules.module(GreyModules.YOUTUBE_MUSIC)!!.implemented)
        assertTrue(GreyModules.module(GreyModules.SOUNDCLOUD)!!.implemented)
        assertTrue(GreyModules.module(GreyModules.JIOSAAVN_GAANA)!!.implemented)
        assertTrue(GreyModules.module(GreyModules.LYRICS_GREY)!!.implemented)
        // Кода пока нет: только зарезервированы в реестре.
        assertFalse(GreyModules.module(GreyModules.ZVUK)!!.implemented)
        assertFalse(GreyModules.module(GreyModules.KION)!!.implemented)
        assertFalse(GreyModules.module(GreyModules.CANVAS)!!.implemented)
    }

    /** Минимальный фейковый SharedPreferences: Robolectric в проекте нет. */
    private class FakePrefs : SharedPreferences {
        val values = HashMap<String, Any?>()

        override fun getAll(): MutableMap<String, *> = HashMap(values)
        override fun getString(key: String, defValue: String?): String? = values[key] as? String ?: defValue
        override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? = defValues
        override fun getInt(key: String, defValue: Int): Int = values[key] as? Int ?: defValue
        override fun getLong(key: String, defValue: Long): Long = values[key] as? Long ?: defValue
        override fun getFloat(key: String, defValue: Float): Float = values[key] as? Float ?: defValue
        override fun getBoolean(key: String, defValue: Boolean): Boolean = values[key] as? Boolean ?: defValue
        override fun contains(key: String): Boolean = key in values
        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = HashMap<String, Any?>()
            override fun putString(key: String, value: String?) = apply { pending[key] = value }
            override fun putStringSet(key: String, values: MutableSet<String>?) = apply { pending[key] = values }
            override fun putInt(key: String, value: Int) = apply { pending[key] = value }
            override fun putLong(key: String, value: Long) = apply { pending[key] = value }
            override fun putFloat(key: String, value: Float) = apply { pending[key] = value }
            override fun putBoolean(key: String, value: Boolean) = apply { pending[key] = value }
            override fun remove(key: String) = apply { pending[key] = null }
            override fun clear() = apply { pending.clear(); values.clear() }
            override fun commit(): Boolean { apply(); return true }
            override fun apply() { values.putAll(pending) }
        }
    }
}
