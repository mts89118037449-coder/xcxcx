package com.questhorror.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.questhorror.model.Player
import com.questhorror.ui.theme.HorrorCard
import com.questhorror.ui.theme.HorrorColors
import com.questhorror.ui.theme.HorrorGhostButton
import com.questhorror.ui.theme.HorrorGrainOverlay
import com.questhorror.ui.theme.HorrorPrimaryButton
import com.questhorror.ui.theme.HorrorScreenHeader
import com.questhorror.ui.theme.MuseEclipseCanvas
import com.questhorror.voice.Identification
import com.questhorror.voice.LocalSpeakerIdentifier
import com.questhorror.voice.QuestVoiceEngine
import kotlinx.coroutines.launch
import java.util.UUID

private val CONTROL_PHRASES = listOf(
    "Я здесь, я слышу тебя и готов к игре.",
    "Квартира тихая, но я назову своё имя рядом с телефоном.",
    "Запомни мой голос, рассказчик. Это говорю именно я."
)

/**
 * Экран игроков v0.3.0:
 *  - Живой тест микрофона и офлайн-Vosk прямо наверху (полоса громкости + текст в реальном времени).
 *  - Запись 3 контрольных фраз с индикацией «ГОВОРИ СЕЙЧАС».
 */
@Composable
fun PlayersScreen(
    players: List<Player>,
    voiceEngine: QuestVoiceEngine,
    hasMicPermission: Boolean,
    onRequestMicPermission: (() -> Unit) -> Unit,
    onOpenAppSettings: () -> Unit,
    onSavePlayers: (List<Player>) -> Unit,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var newName by remember { mutableStateOf("") }
    var enrollingPlayerId by remember { mutableStateOf<String?>(null) }
    var enrollStep by remember { mutableStateOf(0) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var testResult by remember { mutableStateOf<String?>(null) }
    var livePartial by remember { mutableStateOf("") }
    var isTestingVoice by remember { mutableStateOf(false) }
    var liveRms by remember { mutableStateOf(0f) }

    fun runMicTest() {
        scope.launch {
            isTestingVoice = true
            livePartial = ""
            testResult = null
            statusMessage = "ГОВОРИ СЕЙЧАС рядом с телефоном…"
            try {
                val heard = voiceEngine.testMicAndSpeech(
                    onRms = { liveRms = it },
                    onPartial = { livePartial = it }
                )
                val id: Identification? = if (players.any { it.hasVoiceProfile } && heard.audio.isNotEmpty()) {
                    voiceEngine.identify(heard.audio, players)
                } else null

                val heardText = heard.text.ifBlank { livePartial }.trim()
                val sb = StringBuilder()
                if (heardText.isNotBlank()) {
                    sb.append("Услышано: «$heardText»")
                } else if (heard.audio.isEmpty()) {
                    sb.append("Микрофон не открылся: ${voiceEngine.lastError ?: "проверьте разрешение"}")
                } else {
                    sb.append("Сигнал записан (пик ${(heard.peakRms * 100).toInt()}%), но слова не распознаны.")
                }
                if (id != null) {
                    val pct = (id.confidence * 100).toInt()
                    sb.append(
                        when {
                            id.isConfident -> "\nГолос: узнала ${id.player!!.name} ($pct%)."
                            id.isStranger -> "\nГолос: ЧУЖОЙ ($pct%) — событие «лишний человек»!"
                            else -> "\nГолос: не уверена ($pct%). Muse переспросит по имени."
                        }
                    )
                }
                testResult = sb.toString()
                statusMessage = null
            } finally {
                isTestingVoice = false
                liveRms = 0f
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(HorrorColors.PitchBlack)
    ) {
        HorrorGrainOverlay(vignetteStrength = 0.65f)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(20.dp)
        ) {
            HorrorScreenHeader(
                title = "Игроки",
                subtitle = "Голосовые профили считаются локально на телефоне и никогда не уходят в облако.",
                onBack = onBack
            )

            Spacer(modifier = Modifier.height(14.dp))

            // Живой блок проверки микрофона и офлайн Vosk.
            HorrorCard(borderColor = if (hasMicPermission) HorrorColors.Hairline else HorrorColors.BloodBright) {
                Text(
                    text = "ТЕСТ МИКРОФОНА И СЛУХА",
                    color = if (hasMicPermission) HorrorColors.Ash else HorrorColors.BloodBright,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    letterSpacing = 1.8.sp
                )
                Text(
                    text = if (hasMicPermission) "Режим: ${voiceEngine.diagnosticMessage}" else "Доступ к микрофону запрещён.",
                    color = HorrorColors.Bone.copy(alpha = 0.85f),
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 4.dp)
                )

                // Живая шкала громкости.
                Spacer(modifier = Modifier.height(10.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .background(HorrorColors.Panel)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(liveRms.coerceIn(0f, 1f))
                            .background(if (isTestingVoice || enrollingPlayerId != null) HorrorColors.BloodBright else HorrorColors.Moss)
                    )
                }

                if (livePartial.isNotBlank()) {
                    Text(
                        text = "«$livePartial»",
                        color = HorrorColors.Bone,
                        fontFamily = FontFamily.Serif,
                        fontSize = 14.sp,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))
                if (hasMicPermission) {
                    HorrorGhostButton(
                        text = if (isTestingVoice) "СЛУШАЮ…" else "Проверить микрофон и речь",
                        enabled = !isTestingVoice && enrollingPlayerId == null,
                        borderColor = HorrorColors.Moss.copy(alpha = 0.8f),
                        onClick = { runMicTest() }
                    )
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        HorrorPrimaryButton(
                            text = "Разрешить",
                            modifier = Modifier.weight(1f),
                            onClick = { onRequestMicPermission { runMicTest() } }
                        )
                        HorrorGhostButton(
                            text = "Настройки",
                            modifier = Modifier.weight(0.7f),
                            onClick = onOpenAppSettings
                        )
                    }
                }

                testResult?.let { msg ->
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(text = msg, color = HorrorColors.Bone, fontSize = 13.sp, lineHeight = 19.sp)
                }
            }

            if (enrollingPlayerId != null || isTestingVoice) {
                Spacer(modifier = Modifier.height(12.dp))
                HorrorCard(borderColor = HorrorColors.BloodBright) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        MuseEclipseCanvas(
                            rms = liveRms,
                            isSpeaking = false,
                            isListening = true,
                            isSilenceCheck = false,
                            modifier = Modifier.size(66.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (isTestingVoice) "ГОВОРИ СЕЙЧАС (ТЕСТ)" else "ГОВОРИ СЕЙЧАС · ФРАЗА ${enrollStep + 1}/3",
                                color = HorrorColors.BloodBright,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                letterSpacing = 1.4.sp
                            )
                            Text(
                                text = if (isTestingVoice) {
                                    "«Я, имя, проверяю зеркало»"
                                } else {
                                    "«${CONTROL_PHRASES[enrollStep.coerceIn(0, CONTROL_PHRASES.lastIndex)]}»"
                                },
                                color = HorrorColors.Bone,
                                fontFamily = FontFamily.Serif,
                                fontSize = 14.sp,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                    }
                }
            }

            statusMessage?.let { msg ->
                Spacer(modifier = Modifier.height(10.dp))
                Text(text = msg, color = HorrorColors.Amber, fontSize = 13.sp)
            }

            Spacer(modifier = Modifier.height(14.dp))

            HorrorCard {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text("Имя игрока (например, Данил)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = HorrorColors.Bone,
                        unfocusedTextColor = HorrorColors.Bone,
                        focusedBorderColor = HorrorColors.BloodBright,
                        unfocusedBorderColor = HorrorColors.Hairline,
                        focusedLabelColor = HorrorColors.Bone,
                        unfocusedLabelColor = HorrorColors.Ash
                    )
                )
                Spacer(modifier = Modifier.height(10.dp))
                HorrorPrimaryButton(
                    text = "Добавить игрока",
                    enabled = newName.trim().isNotEmpty(),
                    onClick = {
                        val clean = newName.trim()
                        onSavePlayers(players + Player(id = "p_${UUID.randomUUID().toString().take(8)}", name = clean))
                        newName = ""
                        statusMessage = "Добавлен игрок «$clean». Теперь запишите 3 контрольные фразы."
                    }
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            players.forEach { player ->
                HorrorCard(
                    modifier = Modifier.padding(bottom = 12.dp),
                    borderColor = if (player.hasVoiceProfile) HorrorColors.Moss.copy(alpha = 0.7f) else HorrorColors.Hairline
                ) {
                    Text(
                        text = player.name,
                        color = HorrorColors.Bone,
                        fontFamily = FontFamily.Serif,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Normal
                    )
                    Text(
                        text = if (player.hasVoiceProfile) {
                            "Профиль записан (разброс ${(player.voiceSpread * 100).toInt()}%)"
                        } else {
                            "Профиль не записан — запишите 3 фразы"
                        },
                        color = if (player.hasVoiceProfile) HorrorColors.Moss else HorrorColors.Amber,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(top = 4.dp)
                    )

                    Spacer(modifier = Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        HorrorPrimaryButton(
                            text = if (player.hasVoiceProfile) "Перезаписать" else "Записать голос",
                            enabled = enrollingPlayerId == null && !isTestingVoice,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                val startEnroll = {
                                    scope.launch {
                                        enrollingPlayerId = player.id
                                        testResult = null
                                        val samples = mutableListOf<FloatArray>()
                                        try {
                                            for (i in CONTROL_PHRASES.indices) {
                                                enrollStep = i
                                                statusMessage = "${player.name}: произнесите фразу ${i + 1} из 3"
                                                val (emb, _, quality) = voiceEngine.enrollSinglePhraseWithQuality(onRms = { liveRms = it })
                                                if (emb != null && quality == LocalSpeakerIdentifier.SampleQuality.OK) {
                                                    samples += emb
                                                    statusMessage = "Фраза ${i + 1}/3: ${quality.labelRu}"
                                                } else if (emb != null) {
                                                    samples += emb
                                                    statusMessage = "Фраза ${i + 1}/3 принята (${quality.labelRu})"
                                                } else {
                                                    statusMessage = "Фраза ${i + 1}/3: ${quality.labelRu}"
                                                }
                                            }
                                            if (samples.isNotEmpty()) {
                                                val (merged, spread) = LocalSpeakerIdentifier.mergeEnrollmentSamples(samples)
                                                onSavePlayers(
                                                    players.map {
                                                        if (it.id == player.id) it.copy(voiceEmbedding = merged, voiceSpread = spread)
                                                        else it
                                                    }
                                                )
                                                statusMessage = "Голос «${player.name}» сохранён (${samples.size}/3 фраз)."
                                            } else {
                                                statusMessage = "Речь не уловлена. Проверьте микрофон кнопкой выше."
                                            }
                                        } finally {
                                            enrollingPlayerId = null
                                            liveRms = 0f
                                        }
                                    }
                                    Unit
                                }
                                if (hasMicPermission) startEnroll() else onRequestMicPermission(startEnroll)
                            }
                        )
                        HorrorGhostButton(
                            text = "Удалить",
                            modifier = Modifier.weight(0.55f),
                            enabled = enrollingPlayerId == null && !isTestingVoice,
                            onClick = { onSavePlayers(players.filterNot { it.id == player.id }) }
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}
