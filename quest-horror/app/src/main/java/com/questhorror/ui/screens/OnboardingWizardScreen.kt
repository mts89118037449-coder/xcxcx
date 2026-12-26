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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.questhorror.model.Player
import com.questhorror.model.QuestPoint
import com.questhorror.ui.theme.HorrorCard
import com.questhorror.ui.theme.HorrorColors
import com.questhorror.ui.theme.HorrorGhostButton
import com.questhorror.ui.theme.HorrorGrainOverlay
import com.questhorror.ui.theme.HorrorPrimaryButton
import com.questhorror.ui.theme.HorrorScreenHeader

/**
 * Пошаговый мастер настройки для новой квартиры (4 шага):
 *  1) Доступ к микрофону и проверка Vosk;
 *  2) Безопасная разметка точек квартиры;
 *  3) Игроки и локальная запись голосовых профилей;
 *  4) Проверка реального звука (рояль + Muse) и старт.
 */
@Composable
fun OnboardingWizardScreen(
    hasMicPermission: Boolean,
    modelStatus: String,
    points: List<QuestPoint>,
    players: List<Player>,
    onRequestMic: () -> Unit,
    onOpenPoints: () -> Unit,
    onOpenPlayers: () -> Unit,
    onTestSound: () -> Unit,
    onCompleteAndStart: () -> Unit,
    onBack: () -> Unit
) {
    var step by remember { mutableStateOf(0) }
    val titles = listOf(
        "Шаг 1 · Слух и микрофон",
        "Шаг 2 · Точки квартиры",
        "Шаг 3 · Игроки и голоса",
        "Шаг 4 · Проверка звука"
    )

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
                title = "Мастер квартиры",
                subtitle = titles[step],
                onBack = onBack
            )

            Spacer(modifier = Modifier.height(14.dp))

            // Тонкие шаговые деления.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                for (i in 0..3) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(2.dp)
                            .background(if (i <= step) HorrorColors.BloodBright else HorrorColors.Hairline)
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            when (step) {
                0 -> HorrorCard {
                    Text("МИКРОФОН И ОФЛАЙН-РАСПОЗНАВАНИЕ", color = HorrorColors.Ash, fontFamily = FontFamily.Monospace, fontSize = 10.sp, letterSpacing = 1.6.sp)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Телефон будет лежать на видном месте и слушать ответы вслух. Запись не уходит в облако — всё работает локально через Vosk.",
                        color = HorrorColors.Bone.copy(alpha = 0.88f),
                        fontSize = 14.sp,
                        lineHeight = 21.sp
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = if (hasMicPermission) "Микрофон: РАЗРЕШЁН · $modelStatus" else "Микрофон: НЕТ ДОСТУПА",
                        color = if (hasMicPermission) HorrorColors.Moss else HorrorColors.BloodBright,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp
                    )
                    if (!hasMicPermission) {
                        Spacer(modifier = Modifier.height(12.dp))
                        HorrorPrimaryButton("РАЗРЕШИТЬ МИКРОФОН", onClick = onRequestMic)
                    }
                }

                1 -> HorrorCard {
                    Text("БЕЗОПАСНЫЕ ТОЧКИ КВАРТИРЫ", color = HorrorColors.Ash, fontFamily = FontFamily.Monospace, fontSize = 10.sp, letterSpacing = 1.6.sp)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Отметьте минимум 5 безопасных мест (зеркало, холодильник, диван, шкаф, полка). Балконы, окна, лестницы и плита — запрещены.",
                        color = HorrorColors.Bone.copy(alpha = 0.88f),
                        fontSize = 14.sp,
                        lineHeight = 21.sp
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "Сейчас отмечено точек: ${points.size}",
                        color = if (points.size >= 5) HorrorColors.Moss else HorrorColors.Amber,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    HorrorGhostButton("Открыть редактор точек", onClick = onOpenPoints)
                }

                2 -> HorrorCard {
                    Text("ИГРОКИ И ГОЛОСОВЫЕ ПРОФИЛИ", color = HorrorColors.Ash, fontFamily = FontFamily.Monospace, fontSize = 10.sp, letterSpacing = 1.6.sp)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Добавьте от 2 игроков и запишите каждому 3 короткие фразы. Это позволит Muse узнавать, кто говорит — и замечать чужой голос в квартире.",
                        color = HorrorColors.Bone.copy(alpha = 0.88f),
                        fontSize = 14.sp,
                        lineHeight = 21.sp
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "Игроков: ${players.size} · С профилем голоса: ${players.count { it.hasVoiceProfile }}",
                        color = if (players.size >= 2) HorrorColors.Moss else HorrorColors.Amber,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    HorrorGhostButton("Добавить игроков и записать голос", onClick = onOpenPlayers)
                }

                3 -> HorrorCard {
                    Text("ЗВУК, ГРОМКОСТЬ И СТАРТ", color = HorrorColors.Ash, fontFamily = FontFamily.Monospace, fontSize = 10.sp, letterSpacing = 1.6.sp)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Перед тем как погасить свет, проверьте громкость стука, концертного рояля и голоса Muse. Экстренная остановка «СТОП» всегда внизу экрана.",
                        color = HorrorColors.Bone.copy(alpha = 0.88f),
                        fontSize = 14.sp,
                        lineHeight = 21.sp
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    HorrorGhostButton(
                        text = "Проверить звук (стук + рояль + Muse)",
                        onClick = onTestSound,
                        borderColor = HorrorColors.Blood.copy(alpha = 0.7f)
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (step > 0) {
                    HorrorGhostButton("НАЗАД", onClick = { step-- }, modifier = Modifier.weight(0.7f))
                }
                if (step < 3) {
                    HorrorPrimaryButton("ДАЛЕЕ", onClick = { step++ }, modifier = Modifier.weight(1f))
                } else {
                    HorrorPrimaryButton(
                        text = "ГОТОВО · К ПАРТИИ",
                        onClick = onCompleteAndStart,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}
