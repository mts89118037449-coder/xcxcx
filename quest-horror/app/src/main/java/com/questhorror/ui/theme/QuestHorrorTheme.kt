package com.questhorror.ui.theme

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** Палитра кино-хоррора OLED: абсолютный чёрный, костяной, кровь, 1dp hairline рамки. */
object HorrorColors {
    val PitchBlack = Color(0xFF000000)
    val VoidBlack = Color(0xFF020203)
    val Obsidian = Color(0xFF070709)
    val Surface = Color(0xFF0C0C10)
    val Panel = Color(0xFF111116)
    val Hairline = Color(0xFF232024)
    val Bone = Color(0xFFE6E0D4)
    val Ash = Color(0xFF7B756D)
    val DeepCrimson = Color(0xFF4E080F)
    val Blood = Color(0xFF9B111E)
    val BloodBright = Color(0xFFC4202F)
    val Moss = Color(0xFF4A7862)
    val Amber = Color(0xFFB58642)
}

private val QuestColorScheme = darkColorScheme(
    primary = HorrorColors.Blood,
    onPrimary = HorrorColors.Bone,
    secondary = HorrorColors.Moss,
    onSecondary = HorrorColors.Bone,
    background = HorrorColors.PitchBlack,
    onBackground = HorrorColors.Bone,
    surface = HorrorColors.Surface,
    onSurface = HorrorColors.Bone,
    surfaceVariant = HorrorColors.Panel,
    onSurfaceVariant = HorrorColors.Ash,
    outline = HorrorColors.Hairline,
    error = HorrorColors.BloodBright
)

@Composable
fun QuestHorrorTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = QuestColorScheme,
        content = content
    )
}

/** Тонкое плёночное зерно и глубокая виньетка по краям экрана (не мешает кликам). */
@Composable
fun HorrorGrainOverlay(modifier: Modifier = Modifier, vignetteStrength: Float = 0.72f) {
    val grainPoints = remember {
        val rng = Random(42)
        List(260) {
            Triple(rng.nextFloat(), rng.nextFloat(), rng.nextFloat())
        }
    }
    Canvas(modifier = modifier.fillMaxSize()) {
        // Глубокая радиальная виньетка.
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(
                    Color.Transparent,
                    HorrorColors.PitchBlack.copy(alpha = vignetteStrength * 0.55f),
                    HorrorColors.PitchBlack.copy(alpha = vignetteStrength)
                ),
                center = Offset(size.width / 2f, size.height * 0.42f),
                radius = size.maxDimension * 0.72f
            )
        )
        // Едва заметное плёночное зерно.
        for ((rx, ry, a) in grainPoints) {
            drawCircle(
                color = HorrorColors.Bone.copy(alpha = 0.015f + a * 0.025f),
                radius = 1.2f,
                center = Offset(rx * size.width, ry * size.height)
            )
        }
    }
}

/** Строгая остроугольная панель с 1dp границей (без пухлых Material-карточек). */
@Composable
fun HorrorCard(
    modifier: Modifier = Modifier,
    borderColor: Color = HorrorColors.Hairline,
    backgroundColor: Color = HorrorColors.Surface.copy(alpha = 0.92f),
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(4.dp),
        color = backgroundColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Column(modifier = Modifier.padding(16.dp), content = content)
    }
}

/** Строгая акцентная кнопка в духе кинопостера. */
@Composable
fun HorrorPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    accent: Color = HorrorColors.Blood
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp),
        shape = RoundedCornerShape(4.dp),
        border = BorderStroke(
            1.dp,
            if (enabled) HorrorColors.BloodBright.copy(alpha = 0.75f) else HorrorColors.Hairline
        ),
        colors = ButtonDefaults.buttonColors(
            containerColor = accent,
            contentColor = HorrorColors.Bone,
            disabledContainerColor = HorrorColors.Panel,
            disabledContentColor = HorrorColors.Ash
        ),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp)
    ) {
        Text(
            text = text,
            fontFamily = FontFamily.Serif,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = 2.sp
        )
    }
}

/** Тонкая контурная кнопка без лишнего веса. */
@Composable
fun HorrorGhostButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    borderColor: Color = HorrorColors.Hairline,
    textColor: Color = HorrorColors.Bone
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 46.dp),
        shape = RoundedCornerShape(4.dp),
        border = BorderStroke(1.dp, if (enabled) borderColor else HorrorColors.Hairline.copy(alpha = 0.35f)),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = textColor)
    ) {
        Text(
            text = text,
            fontFamily = FontFamily.Serif,
            fontSize = 13.sp,
            letterSpacing = 1.1.sp
        )
    }
}

@Composable
fun HorrorScreenHeader(
    title: String,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        if (onBack != null) {
            OutlinedButton(
                onClick = onBack,
                shape = RoundedCornerShape(4.dp),
                border = BorderStroke(1.dp, HorrorColors.Hairline),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = HorrorColors.Ash)
            ) {
                Text("← НАЗАД", fontFamily = FontFamily.Monospace, fontSize = 11.sp, letterSpacing = 1.4.sp)
            }
        }
        Text(
            text = title.uppercase(),
            color = HorrorColors.Bone,
            fontFamily = FontFamily.Serif,
            fontSize = 25.sp,
            fontWeight = FontWeight.Light,
            letterSpacing = 4.sp,
            modifier = Modifier.padding(top = if (onBack != null) 14.dp else 4.dp)
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                color = HorrorColors.Ash,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                modifier = Modifier.padding(top = 6.dp)
            )
        }
    }
}

/**
 * Центральный визуальный символ Muse: тёмное затмение / зрачок с живым акустическим кольцом.
 * Во время прослушивания пульсирует по реальному RMS микрофона,
 * во время SILENCE_CHECK превращается в холодный тревожный сейсмограф.
 */
@Composable
fun MuseEclipseCanvas(
    rms: Float,
    isSpeaking: Boolean,
    isListening: Boolean,
    isSilenceCheck: Boolean,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "muse_eclipse")
    val breath by transition.animateFloat(
        initialValue = 0.92f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(
            animation = tween(if (isSilenceCheck) 2100 else 3400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "breath"
    )
    val rotation by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(18_000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "rot"
    )

    val ringColor = when {
        isSilenceCheck -> Color(0xFF5A7280)
        isSpeaking -> HorrorColors.BloodBright
        isListening -> HorrorColors.Bone.copy(alpha = 0.85f)
        else -> HorrorColors.Blood.copy(alpha = 0.72f)
    }

    Box(modifier = modifier.background(Color.Transparent)) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val c = Offset(size.width / 2f, size.height / 2f)
            val minDim = size.minDimension
            val baseR = minDim * 0.25f
            val rmsBoost = rms.coerceIn(0f, 1f) * minDim * 0.14f

            // Кровавая корона затмения.
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        ringColor.copy(alpha = if (isSpeaking || isListening) 0.44f else 0.24f),
                        HorrorColors.DeepCrimson.copy(alpha = 0.16f),
                        Color.Transparent
                    ),
                    center = c,
                    radius = (baseR * 2.15f * breath + rmsBoost).coerceAtLeast(10f)
                ),
                radius = (baseR * 2.15f * breath + rmsBoost).coerceAtLeast(10f),
                center = c
            )

            // Внешнее тонкое разорванное кольцо-осциллограф.
            val segments = 64
            val waveR = baseR * 1.48f * breath + rmsBoost * 0.5f
            for (i in 0 until segments) {
                val angle = (i.toDouble() / segments) * 2.0 * PI + Math.toRadians(rotation.toDouble())
                val jitter = if (isListening || isSpeaking || isSilenceCheck) {
                    (sin(angle * 7.0 + rotation * 0.08) * (2.5 + rms * 22.0)).toFloat()
                } else {
                    (sin(angle * 5.0) * 1.8).toFloat()
                }
                val r1 = waveR - jitter
                val r2 = waveR + jitter
                val p1 = Offset(c.x + (cos(angle) * r1).toFloat(), c.y + (sin(angle) * r1).toFloat())
                val p2 = Offset(c.x + (cos(angle) * r2).toFloat(), c.y + (sin(angle) * r2).toFloat())
                drawLine(
                    color = ringColor.copy(alpha = if (i % 4 == 0) 0.55f else 0.22f),
                    start = p1,
                    end = p2,
                    strokeWidth = 1.5f
                )
            }

            // Тонкая дуга окружности.
            drawCircle(
                color = ringColor.copy(alpha = 0.65f),
                radius = baseR * 1.12f * breath,
                center = c,
                style = Stroke(width = 1.6f)
            )

            // Тёмный диск-зрачок в центре (затмение).
            drawCircle(
                color = HorrorColors.PitchBlack,
                radius = baseR * 0.94f,
                center = c
            )
            drawCircle(
                color = ringColor.copy(alpha = if (isListening) 0.55f else 0.28f),
                radius = baseR * 0.94f,
                center = c,
                style = Stroke(width = 1.2f)
            )

            // Тонкая вертикальная щель зрачка, еле заметная во тьме.
            val slitHalfH = baseR * 0.42f * breath
            val slitHalfW = (baseR * (if (isSpeaking) 0.14f else 0.045f) + rmsBoost * 0.15f)
            drawOval(
                color = if (isSilenceCheck) Color(0xFF7B93A0).copy(alpha = 0.5f)
                else HorrorColors.Bone.copy(alpha = if (isSpeaking || isListening) 0.48f else 0.16f),
                topLeft = Offset(c.x - slitHalfW, c.y - slitHalfH),
                size = androidx.compose.ui.geometry.Size(slitHalfW * 2f, slitHalfH * 2f)
            )
        }
    }
}
