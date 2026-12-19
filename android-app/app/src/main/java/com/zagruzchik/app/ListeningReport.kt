package com.zagruzchik.app

import android.app.Activity

internal object ListeningReport {
    fun show(a: Activity) {
        val (index, queue) = Playback.queueSnapshot()
        val next = queue.drop(index+1).take(5)
        val waiting = next.filterNot(Playback::hasStart)
        val links = waiting.count(Playback::hasLink)
        val gain = when {
            AudioFx.bypass(a) -> "Обработка отключена"
            !a.getSharedPreferences("app",0).getBoolean("fx_replay_gain",false) -> "Выключен"
            else -> ReplayGain.selected(a)?.let { "%+.1f дБ".format(it) } ?: "Нет тега в текущем потоке"
        }
        val vpn = Net.vpnActive()
        val rows = listOf(
            "Источник" to SoundDesk.activeSource.ifBlank { "Нет данных" },
            "Формат" to SoundDesk.displayedQuality().ifBlank { "Ожидание звука" },
            "Устройство" to AudioFx.currentOutputDevice(a),
            "ReplayGain" to gain,
            "Очередь" to if (next.isEmpty()) "Нет следующих треков" else
                "Начало на устройстве · ${next.size - waiting.size}\nТолько ссылка · $links\nИдёт поиск или нет ответа · ${waiting.size - links}",
            "Время до старта  ›" to (Playback.startInfo ?: "Сравнить кеш и поиск"),
            "Состояние источников  ›" to if (vpn) "С VPN" else "Без VPN"
        )
        showChoiceSheet(a,"Что сейчас звучит",rows) { if (it == rows.lastIndex) SoundDesk.showHealth(a,vpn) else if (it==rows.lastIndex-1) Pulse.stats(a) }
    }
}
