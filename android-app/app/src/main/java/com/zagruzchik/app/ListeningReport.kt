package com.zagruzchik.app

import android.app.Activity

internal object ListeningReport {
    fun show(a: Activity) {
        val (index, queue) = Playback.queueSnapshot()
        val next = queue.drop(index+1).take(5)
        val ready = next.count { it.local != null || it.directUrl != null || Streams.cachedFor(it.track) != null }
        val gain = when {
            AudioFx.bypass(a) -> "Обработка отключена"
            !a.getSharedPreferences("app",0).getBoolean("fx_replay_gain",false) -> "Выключен"
            else -> ReplayGain.selected(a)?.let { "%+.1f дБ".format(it) } ?: "Нет тега в текущем потоке"
        }
        val vpn = Net.vpnActive()
        val rows = listOf(
            "Источник" to SoundDesk.activeSource.ifBlank { "Нет данных" },
            "Формат" to SoundDesk.quality.ifBlank { "Ожидание звука" },
            "Устройство" to AudioFx.currentOutputDevice(a),
            "ReplayGain" to gain,
            "Очередь" to "Файлы или ссылки готовы · $ready из ${next.size}",
            "Время до старта  ›" to (Playback.startInfo ?: "Сравнить кеш и поиск"),
            "Состояние источников  ›" to if (vpn) "С VPN" else "Без VPN"
        )
        showChoiceSheet(a,"Что сейчас звучит",rows) { if (it == rows.lastIndex) SoundDesk.showHealth(a,vpn) else if (it==rows.lastIndex-1) Pulse.stats(a) }
    }
}
