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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.questhorror.model.PartySettings
import com.questhorror.model.Player
import com.questhorror.model.QuestDuration
import com.questhorror.model.QuestPoint
import com.questhorror.model.ScareLevel
import com.questhorror.model.Scenario
import com.questhorror.ui.theme.HorrorCard
import com.questhorror.ui.theme.HorrorColors
import com.questhorror.ui.theme.HorrorGhostButton
import com.questhorror.ui.theme.HorrorGrainOverlay
import com.questhorror.ui.theme.HorrorPrimaryButton
import com.questhorror.ui.theme.HorrorScreenHeader

/** Экран настройки партии с проверкой микрофона и кнопкой «Тест звука (рояль + голос Muse)». */
@Composable
fun PartySetupScreen(
    settings: PartySettings,
    scenarios: List<Scenario>,
    players: List<Player>,
    points: List<QuestPoint>,
    hasMicPermission: Boolean,
    showStartButton: Boolean,
    onSettingsChange: (PartySettings) -> Unit,
    onRequestMicPermission: () -> Unit,
    onTestSound: () -> Unit,
    onOpenPlayers: () -> Unit,
    onOpenPoints: () -> Unit,
    onStartGame: () -> Unit,
    onBack: () -> Unit
) {
    val activeScenario = scenarios.firstOrNull { it.id == settings.scenarioId }
    val canStart = players.size >= 2 && points.size >= 3
    var testingSound by remember { mutableStateOf(false) }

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
                title = "Настройка партии",
                subtitle = "Положите найденный телефон на видное место, выключите свет — и слушайте.",
                onBack = onBack
            )

            Spacer(modifier = Modifier.height(14.dp))

            HorrorCard {
                Text("СЦЕНАРИЙ", color = HorrorColors.Ash, fontFamily = FontFamily.Monospace, fontSize = 10.sp, letterSpacing = 1.8.sp)
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = activeScenario?.title ?: "Случайный из ${scenarios.size}",
                    color = HorrorColors.Bone,
                    fontFamily = FontFamily.Serif,
                    fontSize = 18.sp
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = settings.scenarioId == "extra_player",
                        onClick = { onSettingsChange(settings.copy(scenarioId = "extra_player")) },
                        label = { Text("Лишний игрок (MVP)") },
                        colors = chipColors()
                    )
                    FilterChip(
                        selected = settings.scenarioId == null,
                        onClick = { onSettingsChange(settings.copy(scenarioId = null)) },
                        label = { Text("Случайный (${scenarios.size})") },
                        colors = chipColors()
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            HorrorCard {
                Text("ДЛИТЕЛЬНОСТЬ", color = HorrorColors.Ash, fontFamily = FontFamily.Monospace, fontSize = 10.sp, letterSpacing = 1.8.sp)
                Spacer(modifier = Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QuestDuration.entries.forEach { d ->
                        FilterChip(
                            selected = settings.duration == d,
                            onClick = { onSettingsChange(settings.copy(duration = d)) },
                            label = { Text(d.titleRu) },
                            colors = chipColors()
                        )
                    }
                }
                Text(text = settings.duration.subtitle, color = HorrorColors.Ash, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                Text(
                    text = "Анти-повтор активен · 7 классов загадок, ОС найденного телефона и живые датчики.",
                    color = HorrorColors.Moss,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            HorrorCard {
                Text("ЗВУК И СТРАШНОСТЬ", color = HorrorColors.Ash, fontFamily = FontFamily.Monospace, fontSize = 10.sp, letterSpacing = 1.8.sp)
                Spacer(modifier = Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ScareLevel.entries.forEach { lvl ->
                        FilterChip(
                            selected = settings.scareLevel == lvl,
                            onClick = { onSettingsChange(settings.copy(scareLevel = lvl)) },
                            label = { Text(lvl.titleRu) },
                            colors = chipColors()
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                ToggleLine("Щадящий режим (для подростков)", settings.teenSafeMode) {
                    onSettingsChange(settings.copy(teenSafeMode = it))
                }
                ToggleLine("Приглушённая вспышка экрана", settings.flashEnabled) {
                    onSettingsChange(settings.copy(flashEnabled = it))
                }
                ToggleLine("Вибрация при скримерах", settings.vibrationEnabled) {
                    onSettingsChange(settings.copy(vibrationEnabled = it))
                }
                ToggleLine("Телефон-база (лежит в одном месте, зовёт игроков)", settings.phoneBaseMode) {
                    onSettingsChange(settings.copy(phoneBaseMode = it))
                }
                ToggleLine("Субтитры реплик всегда на экране", settings.subtitlesAlways) {
                    onSettingsChange(settings.copy(subtitlesAlways = it))
                }

                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "Лимит громкости: ${settings.volumeLimitPercent}%",
                    color = HorrorColors.Bone,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp
                )
                Slider(
                    value = settings.volumeLimitPercent.toFloat(),
                    onValueChange = { onSettingsChange(settings.copy(volumeLimitPercent = it.toInt())) },
                    valueRange = 40f..100f,
                    colors = SliderDefaults.colors(
                        thumbColor = HorrorColors.BloodBright,
                        activeTrackColor = HorrorColors.Blood
                    )
                )

                Spacer(modifier = Modifier.height(6.dp))
                HorrorGhostButton(
                    text = "Проверить звук (стук + рояль + Muse)",
                    enabled = !testingSound,
                    borderColor = HorrorColors.Blood.copy(alpha = 0.7f),
                    onClick = {
                        testingSound = true
                        onTestSound()
                        testingSound = false
                    }
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            HorrorCard {
                Text("ПРОВЕРКА ПЕРЕД СТАРТОМ", color = HorrorColors.Ash, fontFamily = FontFamily.Monospace, fontSize = 10.sp, letterSpacing = 1.8.sp)
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Микрофон: ${if (hasMicPermission) "разрешён" else "НЕТ ДОСТУПА"}",
                    color = if (hasMicPermission) HorrorColors.Moss else HorrorColors.BloodBright,
                    fontSize = 13.sp
                )
                Text(
                    text = "Игроки: ${players.size} (с голосом: ${players.count { it.hasVoiceProfile }})",
                    color = if (players.size >= 2) HorrorColors.Moss else HorrorColors.Amber,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(top = 4.dp)
                )
                Text(
                    text = "Безопасные точки: ${points.size}",
                    color = if (points.size >= 5) HorrorColors.Moss else HorrorColors.Amber,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(top = 4.dp)
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HorrorGhostButton("К игрокам", onOpenPlayers, Modifier.weight(1f))
                    HorrorGhostButton("К точкам", onOpenPoints, Modifier.weight(1f))
                }
                if (!hasMicPermission) {
                    Spacer(modifier = Modifier.height(8.dp))
                    HorrorPrimaryButton("РАЗРЕШИТЬ МИКРОФОН", onClick = onRequestMicPermission)
                }
            }

            if (showStartButton) {
                Spacer(modifier = Modifier.height(18.dp))
                HorrorPrimaryButton(
                    text = when {
                        !canStart -> "НУЖНО ≥ 2 ИГРОКОВ И ≥ 3 ТОЧЕК"
                        !hasMicPermission -> "РАЗРЕШИТЬ МИКРОФОН И НАЧАТЬ"
                        else -> "НАЧАТЬ НОЧЬ"
                    },
                    enabled = canStart,
                    onClick = onStartGame
                )
                Text(
                    text = "Экстренная остановка работает всегда: кнопка «СТОП» внизу экрана или фраза «стоп игра».",
                    color = HorrorColors.Ash,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(top = 10.dp)
                )
            }
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun ToggleLine(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = label, color = HorrorColors.Bone.copy(alpha = 0.9f), fontSize = 13.sp)
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = HorrorColors.Bone,
                checkedTrackColor = HorrorColors.Blood
            )
        )
    }
}

@Composable
private fun chipColors() = FilterChipDefaults.filterChipColors(
    selectedContainerColor = HorrorColors.Blood,
    selectedLabelColor = HorrorColors.Bone,
    containerColor = HorrorColors.Panel,
    labelColor = HorrorColors.Ash
)
