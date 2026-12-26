package com.questhorror.ui.screens

import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.questhorror.ui.theme.HorrorCard
import com.questhorror.ui.theme.HorrorColors
import com.questhorror.ui.theme.HorrorGhostButton
import com.questhorror.ui.theme.HorrorGrainOverlay
import com.questhorror.ui.theme.HorrorPrimaryButton
import com.questhorror.ui.theme.MuseEclipseCanvas

/** Главный экран v1.0.0: доступ ко всем 60 сценариям, мастеру квартиры и хронике ночей. */
@Composable
fun HomeScreen(
    modelStatus: String,
    modelReady: Boolean,
    hasMicPermission: Boolean,
    playersCount: Int,
    enrolledCount: Int,
    pointsCount: Int,
    playedScenariosCount: Int,
    totalScenariosCount: Int,
    hasSavedSession: Boolean,
    showOnboardingPrompt: Boolean,
    onRequestMicPermission: () -> Unit,
    onNewGame: () -> Unit,
    onContinue: () -> Unit,
    onOpenOnboarding: () -> Unit,
    onOpenScenarios: () -> Unit,
    onOpenStats: () -> Unit,
    onOpenPlayers: () -> Unit,
    onOpenPoints: () -> Unit,
    onOpenSettings: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(HorrorColors.PitchBlack)
    ) {
        HorrorGrainOverlay(vignetteStrength = 0.80f)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "КВАРТИРА · БЕЗ АКТЁРОВ · v2.0",
                color = HorrorColors.Ash.copy(alpha = 0.65f),
                fontFamily = FontFamily.Monospace,
                fontSize = 10.sp,
                letterSpacing = 2.4.sp
            )

            Spacer(modifier = Modifier.height(6.dp))

            MuseEclipseCanvas(
                rms = 0.04f,
                isSpeaking = false,
                isListening = false,
                isSilenceCheck = false,
                modifier = Modifier.size(180.dp)
            )

            Text(
                text = "QUEST HORROR",
                color = HorrorColors.Bone,
                fontFamily = FontFamily.Serif,
                fontSize = 31.sp,
                fontWeight = FontWeight.Light,
                letterSpacing = 6.sp,
                textAlign = TextAlign.Center
            )
            Text(
                text = "Найденный телефон на видном месте. Она уже слушает.",
                color = HorrorColors.Ash,
                fontFamily = FontFamily.Serif,
                fontSize = 13.sp,
                letterSpacing = 1.4.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 6.dp)
            )

            Spacer(modifier = Modifier.height(18.dp))

            if (!hasMicPermission) {
                HorrorCard(
                    borderColor = HorrorColors.BloodBright,
                    backgroundColor = HorrorColors.DeepCrimson.copy(alpha = 0.35f)
                ) {
                    Text("НЕТ ДОСТУПА К МИКРОФОНУ", color = HorrorColors.BloodBright, fontFamily = FontFamily.Monospace, fontSize = 11.sp, letterSpacing = 1.6.sp)
                    Text("Без микрофона игра не услышит ответы и тишину.", color = HorrorColors.Bone.copy(alpha = 0.9f), fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                    Spacer(modifier = Modifier.height(10.dp))
                    HorrorPrimaryButton("РАЗРЕШИТЬ МИКРОФОН", onClick = onRequestMicPermission)
                }
                Spacer(modifier = Modifier.height(12.dp))
            }

            if (showOnboardingPrompt) {
                HorrorCard(borderColor = HorrorColors.Amber.copy(alpha = 0.7f)) {
                    Text("ПЕРВЫЙ ЗАПУСК", color = HorrorColors.Amber, fontFamily = FontFamily.Monospace, fontSize = 10.sp, letterSpacing = 1.6.sp)
                    Text("Пройдите мастер квартиры за 2 минуты: микрофон, безопасные точки, голоса игроков и тест звука.", color = HorrorColors.Bone.copy(alpha = 0.88f), fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                    Spacer(modifier = Modifier.height(8.dp))
                    HorrorGhostButton("Запустить мастер квартиры", onClick = onOpenOnboarding, borderColor = HorrorColors.Amber.copy(alpha = 0.7f))
                }
                Spacer(modifier = Modifier.height(12.dp))
            }

            HorrorPrimaryButton(text = "НАЧАТЬ НОЧЬ", onClick = onNewGame)

            if (hasSavedSession) {
                Spacer(modifier = Modifier.height(10.dp))
                HorrorGhostButton("ПРОДОЛЖИТЬ ПАРТИЮ", onClick = onContinue, borderColor = HorrorColors.Blood.copy(alpha = 0.7f))
            }

            Spacer(modifier = Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                HorrorGhostButton("Игроки ($playersCount)", onClick = onOpenPlayers, modifier = Modifier.weight(1f))
                HorrorGhostButton("Точки ($pointsCount)", onClick = onOpenPoints, modifier = Modifier.weight(1f))
            }

            Spacer(modifier = Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                HorrorGhostButton("Сценарии ($playedScenariosCount/$totalScenariosCount)", onClick = onOpenScenarios, modifier = Modifier.weight(1f))
                HorrorGhostButton("Хроника", onClick = onOpenStats, modifier = Modifier.weight(0.75f))
            }

            Spacer(modifier = Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                HorrorGhostButton("Мастер", onClick = onOpenOnboarding, modifier = Modifier.weight(0.75f))
                HorrorGhostButton("Настройки и звук", onClick = onOpenSettings, modifier = Modifier.weight(1f))
            }

            Spacer(modifier = Modifier.height(18.dp))

            HorrorCard(backgroundColor = HorrorColors.Obsidian) {
                Text("ПРОТОКОЛ ГОТОВНОСТИ", color = HorrorColors.Ash, fontFamily = FontFamily.Monospace, fontSize = 10.sp, letterSpacing = 2.sp)
                Spacer(modifier = Modifier.height(8.dp))
                StatusLine("Микрофон", if (hasMicPermission) "Разрешён" else "Нет доступа", hasMicPermission)
                Spacer(modifier = Modifier.height(5.dp))
                StatusLine("Голоса игроков", "$enrolledCount из $playersCount", enrolledCount >= 2)
                Spacer(modifier = Modifier.height(5.dp))
                StatusLine("Точки квартиры", "$pointsCount отмечено", pointsCount >= 5)
                Spacer(modifier = Modifier.height(5.dp))
                StatusLine("Офлайн-слух Vosk", modelStatus, modelReady)
            }
            Spacer(modifier = Modifier.height(14.dp))
        }
    }
}

@Composable
private fun StatusLine(label: String, value: String, ok: Boolean) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(text = label, color = HorrorColors.Bone.copy(alpha = 0.80f), fontSize = 12.sp)
        Text(text = value, color = if (ok) HorrorColors.Moss else HorrorColors.Amber, fontFamily = FontFamily.Monospace, fontSize = 11.sp, textAlign = TextAlign.End)
    }
}
