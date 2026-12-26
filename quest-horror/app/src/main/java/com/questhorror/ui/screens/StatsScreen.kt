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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.questhorror.model.PartyRecord
import com.questhorror.ui.theme.HorrorCard
import com.questhorror.ui.theme.HorrorColors
import com.questhorror.ui.theme.HorrorGhostButton
import com.questhorror.ui.theme.HorrorGrainOverlay
import com.questhorror.ui.theme.HorrorScreenHeader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Экран хроники ночей и статистики финалов (всё хранится локально на телефоне). */
@Composable
fun StatsScreen(
    history: List<PartyRecord>,
    totalScenarios: Int,
    onReplaySeed: (scenarioId: String, seed: Long) -> Unit,
    onBack: () -> Unit
) {
    val dateFmt = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale("ru", "RU"))
    val uniqueScenarios = history.map { it.scenarioId }.toSet().size
    val uniqueFinals = history.flatMap { r -> r.finales.map { it.finalId } }.toSet().size
    val totalStrangers = history.sumOf { it.strangerEvents }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(HorrorColors.PitchBlack)
    ) {
        HorrorGrainOverlay(vignetteStrength = 0.68f)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(20.dp)
        ) {
            HorrorScreenHeader(
                title = "Хроника ночей",
                subtitle = "Локальная история всех сыгранных партий и открытых финалов.",
                onBack = onBack
            )

            Spacer(modifier = Modifier.height(14.dp))

            HorrorCard(borderColor = HorrorColors.Blood.copy(alpha = 0.55f)) {
                Text("СВОДКА", color = HorrorColors.Ash, fontFamily = FontFamily.Monospace, fontSize = 10.sp, letterSpacing = 1.8.sp)
                Spacer(modifier = Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    StatCell("ПАРТИЙ", history.size.toString())
                    StatCell("СЦЕНАРИЕВ", "$uniqueScenarios/$totalScenarios")
                    StatCell("ФИНАЛОВ", uniqueFinals.toString())
                    StatCell("ЧУЖАКОВ", totalStrangers.toString())
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            if (history.isEmpty()) {
                HorrorCard {
                    Text(
                        text = "Архив пока пуст. Завершите первую ночь — здесь появятся роли, ошибки и финалы каждого игрока.",
                        color = HorrorColors.Ash,
                        fontSize = 13.sp,
                        lineHeight = 20.sp
                    )
                }
            } else {
                history.forEach { rec ->
                    HorrorCard(modifier = Modifier.padding(bottom = 12.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(rec.scenarioTitle, color = HorrorColors.Bone, fontFamily = FontFamily.Serif, fontSize = 17.sp, modifier = Modifier.weight(1f))
                            Text(dateFmt.format(Date(rec.timestampMs)), color = HorrorColors.Ash, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
                        }
                        Text(
                            text = "${rec.durationName} · ${rec.scareLevelName} · SEED ${rec.seed}" +
                                if (rec.strangerEvents > 0) " · чужих голосов: ${rec.strangerEvents}" else "",
                            color = HorrorColors.Ash,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        rec.finales.forEach { f ->
                            Text(
                                text = "• ${f.playerName} (${f.role.titleRu}) → ${f.finalTitle} · ошибок: ${f.mistakes}, нарушений: ${f.violations}",
                                color = HorrorColors.Bone.copy(alpha = 0.86f),
                                fontSize = 12.sp,
                                modifier = Modifier.padding(vertical = 2.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        HorrorGhostButton(
                            text = "Повторить эту ночь (тот же SEED)",
                            onClick = { onReplaySeed(rec.scenarioId, rec.seed) }
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun StatCell(label: String, value: String) {
    Column {
        Text(value, color = HorrorColors.Bone, fontFamily = FontFamily.Serif, fontSize = 20.sp)
        Text(label, color = HorrorColors.Ash, fontFamily = FontFamily.Monospace, fontSize = 9.sp, letterSpacing = 1.2.sp)
    }
}
