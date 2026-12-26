package com.questhorror.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.questhorror.ui.theme.HorrorGrainOverlay
import com.questhorror.ui.theme.HorrorPrimaryButton
import com.questhorror.ui.theme.MuseEclipseCanvas

/**
 * Экран игры: абсолютный чёрный OLED без прогресс-баров и системных плашек.
 * При старте — вход «Найденный телефон» (тёмный экран блокировки с уведомлением и разблокировкой).
 * По тапу — приглушённый текст последней реплики Muse.
 */
@Composable
fun GameScreen(
    ui: GameSessionController.GameUiState,
    onUnlockFoundPhone: () -> Unit,
    onSubmitPin: (String) -> Unit = {},
    onAnswerCall: (Boolean) -> Unit = {},
    onReplayAudioPuzzle: () -> Unit = {},
    onConfirmEarpieceManual: () -> Unit = {},
    onConfirmSensorManual: () -> Unit = {},
    onPause: () -> Unit,
    onResume: () -> Unit,
    onEmergencyStop: () -> Unit,
    onManualSubmit: (playerId: String?, text: String) -> Unit,
    onExitToMenu: () -> Unit
) {
    var showTextHint by remember { mutableStateOf(false) }
    var showStopDialog by remember { mutableStateOf(false) }
    var manualText by remember { mutableStateOf("") }
    var manualPlayerId by remember(ui.players) { mutableStateOf(ui.players.firstOrNull()?.id) }

    val interaction = remember { MutableInteractionSource() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(HorrorColors.PitchBlack)
            .clickable(interactionSource = interaction, indication = null) {
                if (ui.phase != GameSessionController.Phase.FOUND_PHONE_ENTRY) {
                    showTextHint = !showTextHint
                }
            }
    ) {
        HorrorGrainOverlay(vignetteStrength = 0.88f)

        // Приглушённая вспышка экрана при скримере.
        if (ui.flashAlpha > 0.01f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(HorrorColors.Bone.copy(alpha = ui.flashAlpha))
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            if (ui.phase == GameSessionController.Phase.FOUND_PHONE_ENTRY) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "НЕТ СЕТИ · СИМ НЕ НАЙДЕНА",
                        color = HorrorColors.Ash.copy(alpha = 0.55f),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        letterSpacing = 1.6.sp
                    )
                    Text(
                        text = "${ui.foundPhoneHook.batteryPercent}%",
                        color = if (ui.foundPhoneHook.batteryPercent <= 10) HorrorColors.BloodBright else HorrorColors.Ash.copy(alpha = 0.65f),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        letterSpacing = 1.4.sp
                    )
                }
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "ГЛАВА ${ui.chapterIndex + 1}/${ui.totalChapters.coerceAtLeast(1)} · ${ui.actTitle.uppercase()}",
                            color = HorrorColors.Ash.copy(alpha = 0.45f),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            letterSpacing = 1.6.sp
                        )
                        Text(
                            text = "${ui.batteryPercentDisplay}%",
                            color = if (ui.batteryPercentDisplay <= 5) HorrorColors.BloodBright else HorrorColors.Ash.copy(alpha = 0.55f),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            letterSpacing = 1.2.sp
                        )
                    }
                    if (ui.currentArtifactLabel.isNotBlank()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = ui.currentArtifactLabel.uppercase(),
                            color = HorrorColors.BloodBright.copy(alpha = 0.62f),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            letterSpacing = 2.sp
                        )
                    }
                }
            }

            // Центр: тёмный экран блокировки найденного телефона или зрачок Muse.
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (ui.phase == GameSessionController.Phase.FOUND_PHONE_ENTRY) {
                    Text(
                        text = ui.foundPhoneHook.lockTime,
                        color = HorrorColors.Bone,
                        fontFamily = FontFamily.Serif,
                        fontSize = 64.sp,
                        letterSpacing = 4.sp
                    )
                    Text(
                        text = "НАЙДЕННЫЙ ТЕЛЕФОН · ВЛАДЕЛЕЦ НЕИЗВЕСТЕН",
                        color = HorrorColors.Ash.copy(alpha = 0.52f),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        letterSpacing = 1.8.sp,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(24.dp))
                    HorrorCard(
                        borderColor = HorrorColors.Blood.copy(alpha = 0.72f),
                        backgroundColor = HorrorColors.Obsidian
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = ui.foundPhoneHook.callerOrApp.uppercase(),
                                color = HorrorColors.BloodBright,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                letterSpacing = 1.6.sp
                            )
                            Text(
                                text = "только что",
                                color = HorrorColors.Ash,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = ui.foundPhoneHook.notificationTitle,
                            color = HorrorColors.Bone,
                            fontFamily = FontFamily.Serif,
                            fontSize = 17.sp
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = ui.foundPhoneHook.messagePreview,
                            color = HorrorColors.Ash,
                            fontSize = 13.sp,
                            lineHeight = 20.sp
                        )
                    }
                    Spacer(modifier = Modifier.height(18.dp))
                    Text(
                        text = "Выключите свет и положите найденный телефон на видное место.\nАвтозапуск через ${ui.ritualSecondsLeft} с",
                        color = HorrorColors.Ash.copy(alpha = 0.72f),
                        fontSize = 12.sp,
                        lineHeight = 19.sp,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(18.dp))
                    HorrorPrimaryButton(
                        text = "РАЗБЛОКИРОВАТЬ ТЕЛЕФОН",
                        onClick = onUnlockFoundPhone
                    )
                } else if (ui.phase == GameSessionController.Phase.PIN_CRACK) {
                    PinCrackOverlay(ui = ui, onSubmitPin = onSubmitPin)
                } else if (ui.phase == GameSessionController.Phase.INCOMING_CALL) {
                    IncomingCallOverlay(ui = ui, onAnswerCall = onAnswerCall)
                } else if (ui.phase == GameSessionController.Phase.CHAT_DETECTIVE) {
                    ChatDetectiveOverlay(ui = ui)
                } else if (ui.phase == GameSessionController.Phase.AUDIO_PUZZLE) {
                    AudioPuzzleOverlay(ui = ui, onReplayAudioPuzzle = onReplayAudioPuzzle)
                } else if (ui.phase == GameSessionController.Phase.EARPIECE_SECRET) {
                    EarpieceSecretOverlay(ui = ui, onConfirmEarpieceManual = onConfirmEarpieceManual)
                } else if (ui.phase == GameSessionController.Phase.SENSOR_TRIAL) {
                    SensorTrialOverlay(ui = ui, onConfirmSensorManual = onConfirmSensorManual)
                } else {
                    MuseEclipseCanvas(
                        rms = ui.micRms,
                        isSpeaking = ui.phase == GameSessionController.Phase.NARRATING,
                        isListening = ui.phase == GameSessionController.Phase.LISTENING,
                        isSilenceCheck = ui.phase == GameSessionController.Phase.SILENCE_CHECK,
                        modifier = Modifier.size(258.dp)
                    )

                    Text(
                        text = ui.statusLabel,
                        color = HorrorColors.Ash.copy(alpha = 0.62f),
                        fontFamily = FontFamily.Serif,
                        fontSize = 14.sp,
                        letterSpacing = 1.4.sp,
                        textAlign = TextAlign.Center
                    )

                    if (ui.phase == GameSessionController.Phase.SILENCE_CHECK) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.55f)
                                .height(3.dp)
                                .background(HorrorColors.Panel)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(ui.micRms.coerceIn(0.03f, 1f))
                                    .height(3.dp)
                                    .background(if (ui.micRms > 0.35f) HorrorColors.BloodBright else HorrorColors.Moss.copy(alpha = 0.7f))
                            )
                        }
                    }

                    val echo = ui.partialHeard.ifBlank { ui.lastHeardText }
                    if (echo.isNotBlank() && ui.phase == GameSessionController.Phase.LISTENING) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "«$echo»",
                            color = HorrorColors.Bone.copy(alpha = 0.36f),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            textAlign = TextAlign.Center
                        )
                    }

                    ui.micError?.let { err ->
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = err,
                            color = HorrorColors.BloodBright,
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center
                        )
                    }

                    if (showTextHint && ui.lastLine.isNotBlank()) {
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = ui.lastLine,
                            color = HorrorColors.Bone.copy(alpha = 0.66f),
                            fontFamily = FontFamily.Serif,
                            fontSize = 14.sp,
                            textAlign = TextAlign.Center,
                            lineHeight = 22.sp,
                            modifier = Modifier.padding(horizontal = 8.dp)
                        )
                    }
                }
            }

            // Едва заметные кнопки у нижнего края.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                HorrorGhostButton(
                    text = if (ui.isPaused) "ДАЛЬШЕ" else "ПАУЗА",
                    onClick = { if (ui.isPaused) onResume() else onPause() },
                    modifier = Modifier.weight(1f),
                    borderColor = HorrorColors.Hairline.copy(alpha = 0.45f),
                    textColor = HorrorColors.Ash.copy(alpha = 0.65f)
                )
                HorrorGhostButton(
                    text = "СТОП",
                    onClick = {
                        onEmergencyStop()
                        showStopDialog = true
                    },
                    modifier = Modifier.weight(1f),
                    borderColor = HorrorColors.Blood.copy(alpha = 0.45f),
                    textColor = HorrorColors.BloodBright.copy(alpha = 0.72f)
                )
            }
        }

        // Панель паузы: подсказка + резервный текстовый ввод.
        if (ui.isPaused) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(HorrorColors.PitchBlack.copy(alpha = 0.90f))
                    .safeDrawingPadding()
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                HorrorCard(borderColor = HorrorColors.Blood.copy(alpha = 0.55f)) {
                    Text(
                        text = "ПАУЗА",
                        color = HorrorColors.Bone,
                        fontFamily = FontFamily.Serif,
                        fontSize = 20.sp,
                        letterSpacing = 3.sp
                    )
                    if (ui.whisperHint.isNotBlank()) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "Шёпот-подсказка: ${ui.whisperHint}",
                            color = HorrorColors.Ash,
                            fontSize = 13.sp
                        )
                    }
                    ui.micError?.let { err ->
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(text = err, color = HorrorColors.BloodBright, fontSize = 12.sp)
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "Резервный ввод ответа (если в комнате очень шумно):",
                        color = HorrorColors.Ash,
                        fontSize = 12.sp
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ui.players.forEach { p ->
                            HorrorGhostButton(
                                text = p.name,
                                onClick = { manualPlayerId = p.id },
                                modifier = Modifier.weight(1f),
                                borderColor = if (manualPlayerId == p.id) HorrorColors.BloodBright else HorrorColors.Hairline
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = manualText,
                        onValueChange = { manualText = it },
                        label = { Text("Ответ") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = HorrorColors.Bone,
                            unfocusedTextColor = HorrorColors.Bone,
                            focusedBorderColor = HorrorColors.BloodBright,
                            unfocusedBorderColor = HorrorColors.Hairline
                        )
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    HorrorGhostButton(
                        text = "Отправить ответ",
                        enabled = manualText.isNotBlank(),
                        onClick = {
                            onManualSubmit(manualPlayerId, manualText.trim())
                            manualText = ""
                        }
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    HorrorPrimaryButton(text = "ПРОДОЛЖИТЬ", onClick = onResume)
                }
            }
        }

        if (showStopDialog || ui.isStopped) {
            AlertDialog(
                onDismissRequest = {},
                containerColor = HorrorColors.Surface,
                title = { Text("Игра остановлена", color = HorrorColors.Bone, fontFamily = FontFamily.Serif) },
                text = {
                    Text(
                        "Звук, эмбиент, микрофон и вибрация отключены. Можно вернуться в меню.",
                        color = HorrorColors.Ash
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        showStopDialog = false
                        onExitToMenu()
                    }) {
                        Text("В МЕНЮ", color = HorrorColors.Bone, fontFamily = FontFamily.Monospace)
                    }
                }
            )
        }
    }
}
