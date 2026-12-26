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
import com.questhorror.engine.GameSessionController
import com.questhorror.ui.theme.HorrorCard
import com.questhorror.ui.theme.HorrorColors
import com.questhorror.ui.theme.HorrorGhostButton
import com.questhorror.ui.theme.HorrorGrainOverlay
import com.questhorror.ui.theme.HorrorPrimaryButton
import com.questhorror.ui.theme.HorrorScreenHeader

/** Экран финала: тёмное досье ночи с персональными исходами по каждому игроку. */
@Composable
fun FinaleScreen(
    ui: GameSessionController.GameUiState,
    onPlayAgain: () -> Unit,
    onBackToMenu: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(HorrorColors.PitchBlack)
    ) {
        HorrorGrainOverlay(vignetteStrength = 0.72f)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(20.dp)
        ) {
            HorrorScreenHeader(
                title = "Досье ночи",
                subtitle = ui.scenarioTitle
            )

            Spacer(modifier = Modifier.height(14.dp))

            HorrorCard(borderColor = HorrorColors.Blood.copy(alpha = 0.7f)) {
                Text(
                    text = "ЧТО ПРОИЗОШЛО",
                    color = HorrorColors.BloodBright,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    letterSpacing = 2.sp
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = ui.scenarioSecret,
                    color = HorrorColors.Bone,
                    fontFamily = FontFamily.Serif,
                    fontSize = 15.sp,
                    lineHeight = 23.sp
                )
                if (ui.strangerEvents > 0) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "ЧУЖИХ ГОЛОСОВ: ${ui.strangerEvents}",
                        color = HorrorColors.Amber,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp
                    )
                }
                Text(
                    text = "SEED: ${ui.seed}",
                    color = HorrorColors.Ash,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            ui.finales.forEach { fin ->
                HorrorCard(modifier = Modifier.padding(bottom = 12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = fin.playerName,
                            color = HorrorColors.Bone,
                            fontFamily = FontFamily.Serif,
                            fontSize = 20.sp
                        )
                        Text(
                            text = fin.role.titleRu.uppercase(),
                            color = HorrorColors.BloodBright,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            letterSpacing = 1.6.sp
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = fin.finalTitle,
                        color = HorrorColors.Amber,
                        fontFamily = FontFamily.Serif,
                        fontSize = 16.sp
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = fin.finalText,
                        color = HorrorColors.Bone.copy(alpha = 0.88f),
                        fontSize = 14.sp,
                        lineHeight = 21.sp
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "ОШИБОК: ${fin.mistakes} · НАРУШЕНИЙ: ${fin.violations} · ДОВЕРИЕ: ${fin.trust} · ОТВЕТ: ${fin.avgResponseSec}С",
                        color = HorrorColors.Ash,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            HorrorPrimaryButton(text = "НОВАЯ ГЕНЕРАЦИЯ", onClick = onPlayAgain)
            Spacer(modifier = Modifier.height(10.dp))
            HorrorGhostButton(text = "В МЕНЮ", onClick = onBackToMenu)
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}
