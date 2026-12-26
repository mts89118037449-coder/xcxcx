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
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import com.questhorror.model.QuestPoint
import com.questhorror.ui.theme.HorrorCard
import com.questhorror.ui.theme.HorrorColors
import com.questhorror.ui.theme.HorrorGhostButton
import com.questhorror.ui.theme.HorrorGrainOverlay
import com.questhorror.ui.theme.HorrorPrimaryButton
import com.questhorror.ui.theme.HorrorScreenHeader
import java.util.UUID

private val SAFE_PRESETS = listOf(
    Triple("Прихожая", "Зеркало", false),
    Triple("Кухня", "Холодильник", false),
    Triple("Гостиная", "Диван и подушка", true),
    Triple("Спальня", "Шкаф", false),
    Triple("Комната", "Книжная полка", true),
    Triple("Кухня", "Стол", true),
    Triple("Коридор", "Картина", false),
    Triple("Гостиная", "Настольная лампа", false)
)

/** Экран безопасных точек квартиры. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PointsScreen(
    points: List<QuestPoint>,
    onSavePoints: (List<QuestPoint>) -> Unit,
    onBack: () -> Unit
) {
    var room by remember { mutableStateOf("") }
    var place by remember { mutableStateOf("") }
    var canTouch by remember { mutableStateOf(true) }
    var canBring by remember { mutableStateOf(false) }
    var safeInDark by remember { mutableStateOf(true) }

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
                title = "Точки квартиры",
                subtitle = "Muse не выведет игроков за отмеченные вами места. Загадки не спойлят названия предметов.",
                onBack = onBack
            )

            Spacer(modifier = Modifier.height(14.dp))

            HorrorCard(borderColor = HorrorColors.Amber.copy(alpha = 0.6f)) {
                Text(
                    text = "БЕЗОПАСНОСТЬ",
                    color = HorrorColors.Amber,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    letterSpacing = 1.8.sp
                )
                Text(
                    text = "Не отмечайте балконы, окна, лестницы, плиту, острые или горячие предметы.",
                    color = HorrorColors.Bone.copy(alpha = 0.85f),
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            HorrorCard {
                Text("БЫСТРЫЕ ПРЕСЕТЫ", color = HorrorColors.Ash, fontFamily = FontFamily.Monospace, fontSize = 10.sp, letterSpacing = 1.6.sp)
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SAFE_PRESETS.forEach { (r, p, bring) ->
                        AssistChip(
                            onClick = {
                                if (points.none { it.room.equals(r, true) && it.place.equals(p, true) }) {
                                    onSavePoints(
                                        points + QuestPoint(
                                            id = "pt_${UUID.randomUUID().toString().take(8)}",
                                            room = r,
                                            place = p,
                                            canTouch = true,
                                            canBring = bring,
                                            safeInDark = true
                                        )
                                    )
                                }
                            },
                            label = { Text("$r · $p", color = HorrorColors.Bone, fontSize = 11.sp) },
                            colors = AssistChipDefaults.assistChipColors(containerColor = HorrorColors.Panel)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            HorrorCard {
                OutlinedTextField(
                    value = room,
                    onValueChange = { room = it },
                    label = { Text("Комната (например, Ванная)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = pointFieldColors()
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = place,
                    onValueChange = { place = it },
                    label = { Text("Предмет / место (например, Зеркало)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = pointFieldColors()
                )
                Spacer(modifier = Modifier.height(10.dp))
                FlagRow("Можно трогать", canTouch) { canTouch = it }
                FlagRow("Можно принести к телефону", canBring) { canBring = it }
                FlagRow("Безопасно в темноте", safeInDark) { safeInDark = it }
                Spacer(modifier = Modifier.height(10.dp))
                HorrorPrimaryButton(
                    text = "Добавить точку",
                    enabled = room.trim().isNotEmpty() && place.trim().isNotEmpty(),
                    onClick = {
                        onSavePoints(
                            points + QuestPoint(
                                id = "pt_${UUID.randomUUID().toString().take(8)}",
                                room = room.trim(),
                                place = place.trim(),
                                canTouch = canTouch,
                                canBring = canBring,
                                safeInDark = safeInDark
                            )
                        )
                        room = ""
                        place = ""
                    }
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            points.forEach { pt ->
                HorrorCard(modifier = Modifier.padding(bottom = 10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${pt.room} — ${pt.place}",
                                color = HorrorColors.Bone,
                                fontFamily = FontFamily.Serif,
                                fontSize = 16.sp
                            )
                            val tags = buildList {
                                if (pt.canTouch) add("трогать")
                                if (pt.canBring) add("приносить")
                                if (pt.safeInDark) add("в темноте OK") else add("нужен свет")
                            }.joinToString(" · ")
                            Text(
                                text = tags,
                                color = HorrorColors.Ash,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                        HorrorGhostButton(
                            text = "Убрать",
                            modifier = Modifier.padding(start = 10.dp),
                            onClick = { onSavePoints(points.filterNot { it.id == pt.id }) }
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun FlagRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = label, color = HorrorColors.Bone.copy(alpha = 0.88f), fontSize = 13.sp)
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
private fun pointFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = HorrorColors.Bone,
    unfocusedTextColor = HorrorColors.Bone,
    focusedBorderColor = HorrorColors.BloodBright,
    unfocusedBorderColor = HorrorColors.Hairline,
    focusedLabelColor = HorrorColors.Bone,
    unfocusedLabelColor = HorrorColors.Ash
)
