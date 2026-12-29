package com.zagruzchik.app

import android.media.AudioManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Регрессионные тесты Build 271 (по отчёту с реального POCO X8 Pro):
 * - отсутствие deadlock между AppExecutors.network и AppExecutors.probe;
 * - прогрессивные повторы подключения MediaController при холодном старте;
 * - стабильная громкость без приглушения и жёсткий потолок автовосстановления;
 * - различимые семантические цвета категорий настроек (не монохром).
 */
class Build271Test {

    @Test
    fun appExecutorsNestedProbesNeverDeadlock() {
        val parents = 12
        val childrenPerParent = 3
        val completed = AtomicInteger(0)
        val latch = CountDownLatch(parents)

        repeat(parents) {
            AppExecutors.network.execute {
                try {
                    val childFutures = (0 until childrenPerParent).map {
                        AppExecutors.probe.submit<Int> {
                            Thread.sleep(25L)
                            1
                        }
                    }
                    childFutures.forEach { completed.addAndGet(it.get(2, TimeUnit.SECONDS)) }
                } finally {
                    latch.countDown()
                }
            }
        }

        assertTrue("Вложенные зонды должны завершиться без deadlock", latch.await(5, TimeUnit.SECONDS))
        assertEquals(parents * childrenPerParent, completed.get())
    }

    @Test
    fun connectRetryPolicyProvidesProgressiveBackoff() {
        assertEquals(150L, PlaybackQueuePolicy.connectRetryDelayMs(0))
        assertEquals(300L, PlaybackQueuePolicy.connectRetryDelayMs(1))
        assertEquals(500L, PlaybackQueuePolicy.connectRetryDelayMs(2))
        assertEquals(800L, PlaybackQueuePolicy.connectRetryDelayMs(3))
        assertEquals(1200L, PlaybackQueuePolicy.connectRetryDelayMs(4))
        assertNull(PlaybackQueuePolicy.connectRetryDelayMs(5))
    }

    @Test
    fun audioFocusSteadyVolumeIgnoresDuckAndHardCapRestoresStuckDuck() {
        val steady = AudioFocusPolicy.onFocusChange(
            state = AudioFocusPolicy.State(hasFocus = true),
            focusChange = AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK,
            isPlayWhenReady = true,
            manualPause = false,
            allowDucking = false,
        )
        assertFalse(steady.state.ducked)
        assertEquals(AudioFocusPolicy.Action.SET_VOLUME, steady.action)
        assertEquals(1f, steady.targetVolume)
        assertFalse(steady.scheduleDuckWatchdog)

        val ducked = AudioFocusPolicy.State(hasFocus = true, ducked = true)
        assertTrue(
            AudioFocusPolicy.shouldAutoRestoreDuck(
                state = ducked,
                otherActiveAudioCount = 3,
                elapsedSinceDuckMs = AudioFocusPolicy.MAX_DUCK_DURATION_MS,
            ),
        )
        assertFalse(
            AudioFocusPolicy.shouldAutoRestoreDuck(
                state = ducked,
                otherActiveAudioCount = 3,
                elapsedSinceDuckMs = AudioFocusPolicy.MAX_DUCK_DURATION_MS - 1L,
            ),
        )
    }

    @Test
    fun settingsHubUsesDistinctSemanticCategoryColors() {
        val titles = listOf(
            "Звук и эквалайзер",
            "Воспроизведение и жесты",
            "Оформление и плеер",
            "Настройки Ауры",
            "Умные функции и друзья",
            "Офлайн и память",
            "Экспорт любимых",
            "Музыка из Telegram",
            "Сеть",
            "О приложении и файлы",
            "Выйти из всех аккаунтов",
        )
        val distinctColors = titles.map { SettingsHub.neonColorFor(0, it) }.toSet()
        assertTrue(
            "Категории настроек должны быть различимы по цвету, получено: ${distinctColors.size}",
            distinctColors.size >= 9,
        )
    }
}
