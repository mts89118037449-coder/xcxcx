package com.questhorror.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.questhorror.model.Scenario
import com.questhorror.model.ScenarioProgress
import com.questhorror.ui.theme.HorrorCard
import com.questhorror.ui.theme.HorrorColors
import com.questhorror.ui.theme.HorrorGhostButton
import com.questhorror.ui.theme.HorrorGrainOverlay
import com.questhorror.ui.theme.HorrorPrimaryButton
import com.questhorror.ui.theme.HorrorScreenHeader

private val FAMILY_LABELS = listOf(
    "all" to "Все (60)",
    "found_phone" to "Телефон",
    "night_apartment" to "Ночь",
    "supernatural" to "Сверхъестеств.",
    "human_threat" to "Угроза",
    "house_space" to "Дом",
    "cursed_objects" to "Предметы",
    "time_memory" to "Время",
    "experiments_tech" to "Техно",
    "rituals" to "Ритуалы",
    "psychological" to "Психо"
)

/** Каталог всех 60 сценариев (10 семейств × 6) с метками пройденных и входом «Найденный телефон». */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ScenariosScreen(
    scenarios: List<Scenario>,
    selectedScenarioId: String?,
    progress: Map<String, ScenarioProgress>,
    onSelectScenario: (String?) -> Unit,
    onPickRandomUnplayed: () -> Unit,
    onBack: () -> Unit
) {
    var activeFamily by remember { mutableStateOf("all") }
    val filtered = if (activeFamily == "all") scenarios else scenarios.filter { it.family == activeFamily }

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
                title = "${scenarios.size} сценариев",
                subtitle = "Пройдено историй: ${progress.size} из ${scenarios.size}. У каждого сценария свой вход «Найденный телефон», загадки и роли.",
                onBack = onBack
            )

            Spacer(modifier = Modifier.height(14.dp))

            HorrorPrimaryButton(
                text = "СЛУЧАЙНЫЙ НЕИГРАННЫЙ",
                onClick = onPickRandomUnplayed
            )

            Spacer(modifier = Modifier.height(12.dp))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FAMILY_LABELS.forEach { (key, label) ->
                    FilterChip(
                        selected = activeFamily == key,
                        onClick = { activeFamily = key },
                        label = { Text(label, fontSize = 11.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = HorrorColors.Blood,
                            selectedLabelColor = HorrorColors.Bone,
                            containerColor = HorrorColors.Panel,
                            labelColor = HorrorColors.Ash
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            filtered.forEach { sc ->
                val isSelected = selectedScenarioId == sc.id
                val pr = progress[sc.id]
                HorrorCard(
                    modifier = Modifier.padding(bottom = 10.dp),
                    borderColor = when {
                        isSelected -> HorrorColors.BloodBright
                        pr != null -> HorrorColors.Moss.copy(alpha = 0.65f)
                        else -> HorrorColors.Hairline
                    }
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = sc.title,
                            color = HorrorColors.Bone,
                            fontFamily = FontFamily.Serif,
                            fontSize = 17.sp,
                            modifier = Modifier.weight(1f)
                        )
                        if (pr != null) {
                            Text(
                                text = "ПРОЙДЕНО ×${pr.playCount}",
                                color = HorrorColors.Moss,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp
                            )
                        }
                    }
                    Text(
                        text = sc.secret,
                        color = HorrorColors.Ash,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                    Text(
                        text = "Вход: ${sc.script.foundPhoneHook.callerOrApp} · ${sc.script.foundPhoneHook.lockTime}",
                        color = HorrorColors.BloodBright.copy(alpha = 0.72f),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                    Text(
                        text = "Задания: ${sc.taskTypes.joinToString(" · ") { it.titleRu }}",
                        color = HorrorColors.Ash.copy(alpha = 0.72f),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    HorrorGhostButton(
                        text = if (isSelected) "ВЫБРАН ДЛЯ СЛЕДУЮЩЕЙ НОЧИ" else "Выбрать сценарий",
                        borderColor = if (isSelected) HorrorColors.BloodBright else HorrorColors.Hairline,
                        onClick = { onSelectScenario(sc.id) }
                    )
                }
            }
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}
