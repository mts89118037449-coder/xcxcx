package com.questhorror.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.questhorror.engine.GameSessionController
import com.questhorror.ui.theme.HorrorCard
import com.questhorror.ui.theme.HorrorColors
import com.questhorror.ui.theme.HorrorGhostButton
import com.questhorror.ui.theme.HorrorPrimaryButton
import com.questhorror.ui.theme.MuseEclipseCanvas

/**
 * Интерактивные экраны ОС «Найденного телефона» v2.0.0:
 *  - PinCrackOverlay (взлом 4-значного PIN по подсказкам);
 *  - IncomingCallOverlay (живой вызов Принять / Сбросить);
 *  - ChatDetectiveOverlay (переписка с ложью / EXIF-лог);
 *  - AudioPuzzleOverlay (диктофон-улика с повтором записи);
 *  - EarpieceSecretOverlay («Шёпот на ухо» через датчик приближения);
 *  - SensorTrialOverlay (испытание светом / переворотом / столом).
 */
@Composable
fun PinCrackOverlay(
    ui: GameSessionController.GameUiState,
    onSubmitPin: (String) -> Unit
) {
    val pin = ui.activePinData ?: return
    var entered by remember(pin.code, ui.pinErrorShake) { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "ВВЕДИТЕ КОД · ПОПЫТОК: ${ui.pinAttemptsLeft}",
            color = if (ui.pinAttemptsLeft <= 1) HorrorColors.BloodBright else HorrorColors.Ash,
            fontFamily = FontFamily.Monospace,
            fontSize = 10.sp,
            letterSpacing = 2.sp
        )
        Spacer(modifier = Modifier.height(10.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            repeat(4) { idx ->
                val ch = entered.getOrNull(idx)?.toString() ?: "·"
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .background(HorrorColors.Obsidian, RoundedCornerShape(4.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    androidx.compose.material3.Surface(
                        modifier = Modifier.size(48.dp),
                        shape = RoundedCornerShape(4.dp),
                        color = HorrorColors.Obsidian,
                        border = BorderStroke(1.dp, if (idx == entered.length) HorrorColors.BloodBright else HorrorColors.Hairline)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = ch,
                                color = HorrorColors.Bone,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 22.sp
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        HorrorCard(borderColor = HorrorColors.Hairline, backgroundColor = HorrorColors.Obsidian) {
            pin.clueLines.forEach { line ->
                Text(
                    text = line,
                    color = HorrorColors.Bone.copy(alpha = 0.88f),
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    modifier = Modifier.padding(vertical = 2.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("⌫", "0", "OK"))
        rows.forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                row.forEach { key ->
                    OutlinedButton(
                        onClick = {
                            when (key) {
                                "⌫" -> if (entered.isNotEmpty()) entered = entered.dropLast(1)
                                "OK" -> if (entered.length == 4) {
                                    onSubmitPin(entered)
                                    entered = ""
                                }
                                else -> if (entered.length < 4) {
                                    entered += key
                                }
                            }
                        },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        shape = RoundedCornerShape(4.dp),
                        border = BorderStroke(1.dp, if (key == "OK" && entered.length == 4) HorrorColors.BloodBright else HorrorColors.Hairline),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = if (key == "OK" && entered.length == 4) HorrorColors.BloodBright else HorrorColors.Bone
                        )
                    ) {
                        Text(key, fontFamily = FontFamily.Monospace, fontSize = 16.sp)
                    }
                }
            }
        }

        if (ui.statusLabel.isNotBlank()) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(ui.statusLabel, color = HorrorColors.Ash, fontSize = 12.sp, textAlign = TextAlign.Center)
        }
    }
}

@Composable
fun IncomingCallOverlay(
    ui: GameSessionController.GameUiState,
    onAnswerCall: (Boolean) -> Unit
) {
    val call = ui.activeCallData ?: return
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "ВХОДЯЩИЙ ВЫЗОВ",
            color = HorrorColors.BloodBright,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            letterSpacing = 2.4.sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = call.callerName,
            color = HorrorColors.Bone,
            fontFamily = FontFamily.Serif,
            fontSize = 26.sp,
            textAlign = TextAlign.Center
        )
        Text(
            text = call.callerSub,
            color = HorrorColors.Ash,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 4.dp)
        )
        Spacer(modifier = Modifier.height(14.dp))
        MuseEclipseCanvas(
            rms = ui.micRms.coerceAtLeast(0.18f),
            isSpeaking = true,
            isListening = false,
            isSilenceCheck = false,
            modifier = Modifier.size(160.dp)
        )
        Spacer(modifier = Modifier.height(18.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            HorrorGhostButton(
                text = "СБРОСИТЬ",
                onClick = { onAnswerCall(false) },
                modifier = Modifier.weight(1f),
                borderColor = HorrorColors.Blood,
                textColor = HorrorColors.BloodBright
            )
            HorrorPrimaryButton(
                text = "ПРИНЯТЬ",
                onClick = { onAnswerCall(true) },
                modifier = Modifier.weight(1f),
                accent = HorrorColors.Moss
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(ui.statusLabel, color = HorrorColors.Ash, fontSize = 11.sp)
    }
}

@Composable
fun ChatDetectiveOverlay(ui: GameSessionController.GameUiState) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        HorrorCard(borderColor = HorrorColors.Blood.copy(alpha = 0.5f), backgroundColor = HorrorColors.Obsidian) {
            Text(
                text = ui.activeChatHeader.ifBlank { "ВОССТАНОВЛЕННЫЙ ЖУРНАЛ" },
                color = HorrorColors.BloodBright,
                fontFamily = FontFamily.Monospace,
                fontSize = 10.sp,
                letterSpacing = 1.6.sp
            )
            Spacer(modifier = Modifier.height(8.dp))
            ui.activeChatLines.forEach { msg ->
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(msg.sender, color = HorrorColors.Bone, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                        Text(msg.time, color = HorrorColors.Ash, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
                    }
                    Text(
                        text = msg.text,
                        color = HorrorColors.Bone.copy(alpha = 0.85f),
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        MuseEclipseCanvas(
            rms = ui.micRms,
            isSpeaking = ui.phase == GameSessionController.Phase.NARRATING,
            isListening = ui.phase == GameSessionController.Phase.LISTENING,
            isSilenceCheck = false,
            modifier = Modifier.size(110.dp)
        )
        Text(
            text = ui.statusLabel,
            color = HorrorColors.Ash,
            fontFamily = FontFamily.Serif,
            fontSize = 13.sp,
            textAlign = TextAlign.Center
        )
        val echo = ui.partialHeard.ifBlank { ui.lastHeardText }
        if (echo.isNotBlank()) {
            Text("«$echo»", color = HorrorColors.Bone.copy(alpha = 0.4f), fontFamily = FontFamily.Monospace, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

@Composable
fun AudioPuzzleOverlay(
    ui: GameSessionController.GameUiState,
    onReplayAudioPuzzle: () -> Unit
) {
    val puzzle = ui.activeAudioPuzzle
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = puzzle?.recordingTitle ?: "ДИКТОФОН",
            color = HorrorColors.BloodBright,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            letterSpacing = 2.sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        MuseEclipseCanvas(
            rms = ui.micRms.coerceAtLeast(0.08f),
            isSpeaking = ui.phase == GameSessionController.Phase.NARRATING,
            isListening = ui.phase == GameSessionController.Phase.LISTENING,
            isSilenceCheck = false,
            modifier = Modifier.size(190.dp)
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = ui.statusLabel,
            color = HorrorColors.Bone.copy(alpha = 0.85f),
            fontFamily = FontFamily.Serif,
            fontSize = 14.sp,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(14.dp))
        HorrorGhostButton(
            text = "ПРОСЛУШАТЬ ЗАПИСЬ ЕЩЁ РАЗ",
            onClick = onReplayAudioPuzzle,
            borderColor = HorrorColors.Blood.copy(alpha = 0.7f)
        )
        val echo = ui.partialHeard.ifBlank { ui.lastHeardText }
        if (echo.isNotBlank()) {
            Spacer(modifier = Modifier.height(8.dp))
            Text("«$echo»", color = HorrorColors.Bone.copy(alpha = 0.4f), fontFamily = FontFamily.Monospace, fontSize = 11.sp)
        }
    }
}

@Composable
fun EarpieceSecretOverlay(
    ui: GameSessionController.GameUiState,
    onConfirmEarpieceManual: () -> Unit
) {
    val target = ui.activeEarpieceTarget ?: "ИГРОК"
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "ТОЛЬКО ДЛЯ ОДНОГО",
            color = HorrorColors.BloodBright,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            letterSpacing = 2.sp
        )
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = target.uppercase(),
            color = HorrorColors.Bone,
            fontFamily = FontFamily.Serif,
            fontSize = 30.sp,
            letterSpacing = 3.sp,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(12.dp))
        HorrorCard(borderColor = HorrorColors.Blood.copy(alpha = 0.6f), backgroundColor = HorrorColors.Obsidian) {
            Text(
                text = if (ui.earpieceNearState) {
                    "Телефон у уха. Слушай шёпот…"
                } else {
                    "Приложи телефон к уху (остальные отойдите на 3 шага). Звук уйдёт в тихий разговорный динамик."
                },
                color = HorrorColors.Bone.copy(alpha = 0.88f),
                fontSize = 13.sp,
                lineHeight = 20.sp,
                textAlign = TextAlign.Center
            )
        }
        Spacer(modifier = Modifier.height(14.dp))
        HorrorGhostButton(
            text = if (ui.sensorAvailable) "ПОДНЁС К УХУ (ВРУЧНУЮ)" else "ПРОСЛУШАТЬ ШЁПОТ",
            onClick = onConfirmEarpieceManual,
            borderColor = HorrorColors.Hairline
        )
    }
}

@Composable
fun SensorTrialOverlay(
    ui: GameSessionController.GameUiState,
    onConfirmSensorManual: () -> Unit
) {
    val sensor = ui.activeSensorData ?: return
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = sensor.kind.titleRu.uppercase(),
            color = HorrorColors.BloodBright,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            letterSpacing = 2.2.sp
        )
        Spacer(modifier = Modifier.height(12.dp))
        HorrorCard(borderColor = HorrorColors.Blood.copy(alpha = 0.55f), backgroundColor = HorrorColors.Obsidian) {
            Text(
                text = sensor.instruction,
                color = HorrorColors.Bone.copy(alpha = 0.9f),
                fontFamily = FontFamily.Serif,
                fontSize = 15.sp,
                lineHeight = 22.sp,
                textAlign = TextAlign.Center
            )
            if (ui.sensorProgressText.isNotBlank()) {
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = ui.sensorProgressText,
                    color = HorrorColors.Amber,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (ui.sensorRevealedText.isNotBlank()) {
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = ui.sensorRevealedText,
                    color = HorrorColors.Moss,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
        Spacer(modifier = Modifier.height(14.dp))
        HorrorGhostButton(
            text = "ВЫПОЛНИЛ (ПОДТВЕРДИТЬ)",
            onClick = onConfirmSensorManual,
            borderColor = HorrorColors.Hairline
        )
    }
}
