package com.questhorror.ui.screens

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import android.view.TextureView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.google.zxing.BinaryBitmap
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.questhorror.device.averageLuma
import com.questhorror.engine.GameSessionController
import com.questhorror.engine.QuestTimer
import com.questhorror.model.TaskType
import com.questhorror.ui.theme.HorrorCard
import com.questhorror.ui.theme.HorrorColors
import com.questhorror.ui.theme.HorrorGhostButton
import com.questhorror.ui.theme.HorrorPrimaryButton
import kotlin.math.cos
import kotlin.math.sin

/**
 * Оверлеи механик 2.1.0 и видимый таймер.
 * Крупный текст и цифры: видно издалека и при зрении −10.
 * Разрешения запрашиваются в понятный момент — перед механикой, с объяснением.
 */

/** Крупный обратный отсчёт с кольцом: название задания, время, пульс в конце. */
@Composable
fun QuestTimerRing(ui: GameSessionController.GameUiState) {
    if (ui.timerTotalSec <= 0 || ui.timerTitle.isBlank()) return
    val urgent = ui.timerPhase == QuestTimer.Phase.FINAL_30 || ui.timerPhase == QuestTimer.Phase.EXPIRED
    val ringColor = when (ui.timerPhase) {
        QuestTimer.Phase.CALM -> HorrorColors.Moss
        QuestTimer.Phase.TENSION -> HorrorColors.Amber
        else -> HorrorColors.BloodBright
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = ui.timerTitle.uppercase(),
            color = HorrorColors.Ash,
            fontFamily = FontFamily.Monospace,
            fontSize = 13.sp,
            letterSpacing = 2.sp
        )
        Spacer(modifier = Modifier.height(6.dp))
        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(168.dp)) {
            Canvas(modifier = Modifier.size(168.dp)) {
                val stroke = 10f
                drawArc(
                    color = HorrorColors.Panel,
                    startAngle = -90f, sweepAngle = 360f, useCenter = false,
                    style = Stroke(width = stroke)
                )
                drawArc(
                    color = ringColor,
                    startAngle = -90f,
                    sweepAngle = 360f * ui.timerFractionLeft.coerceIn(0f, 1f),
                    useCenter = false,
                    style = Stroke(width = stroke)
                )
            }
            Text(
                text = ui.timerFormatted,
                color = if (urgent) HorrorColors.BloodBright else HorrorColors.Bone,
                fontFamily = FontFamily.Monospace,
                fontSize = 44.sp
            )
        }
        if (urgent) {
            Text(
                text = "ВРЕМЯ ВЫХОДИТ",
                color = HorrorColors.BloodBright,
                fontFamily = FontFamily.Monospace,
                fontSize = 13.sp,
                letterSpacing = 2.sp
            )
        }
    }
}

@Composable
fun MechanicOverlay(
    ui: GameSessionController.GameUiState,
    onPhotoResult: (Float, Long) -> Unit,
    onQrCode: (String) -> Unit,
    onConfirmMechanic: (Boolean) -> Unit
) {
    val type = ui.currentTaskType ?: return
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = ui.currentTaskTitle,
            color = HorrorColors.Bone,
            fontFamily = FontFamily.Serif,
            fontSize = 20.sp,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(10.dp))
        when (type) {
            TaskType.PHOTO_PROOF -> PhotoProofBlock(onPhotoResult)
            TaskType.PHOTO_SWAP -> PhotoSwapBlock(ui, onConfirmMechanic)
            TaskType.QR_HUNT -> QrBlock(onQrCode)
            TaskType.MIRROR -> MirrorBlock(onConfirmMechanic)
            TaskType.COMPASS -> CompassBlock(ui, onConfirmMechanic)
            TaskType.KNOCK_RHYTHM -> KnockBlock(ui)
            TaskType.FAKE_MESSAGE -> FakeMessageBlock(ui)
            TaskType.DIAL_CODE -> DialerBlock(onQrCode)
            TaskType.PHANTOM_GALLERY -> PhantomGalleryBlock(ui, onQrCode)
            else -> Text(
                text = ui.statusLabel,
                color = HorrorColors.Ash,
                fontSize = 16.sp,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun CameraPermissionGate(
    explanation: String,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted = it }
    if (granted) {
        content()
    } else {
        HorrorCard(borderColor = HorrorColors.Blood.copy(alpha = 0.55f)) {
            Text(text = explanation, color = HorrorColors.Bone, fontSize = 16.sp, lineHeight = 23.sp)
            Spacer(modifier = Modifier.height(12.dp))
            HorrorPrimaryButton(
                text = "РАЗРЕШИТЬ КАМЕРУ",
                onClick = { launcher.launch(Manifest.permission.CAMERA) }
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Без камеры сцена не встанет: можно ответить голосом или кнопкой ведущего.",
                color = HorrorColors.Ash,
                fontSize = 13.sp
            )
        }
    }
}

@Composable
private fun PhotoProofBlock(onPhotoResult: (Float, Long) -> Unit) {
    var status by remember { mutableStateOf("Сфотографируйте отмеченное место из приложения.") }
    val startedAt = remember { System.currentTimeMillis() }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicturePreview()
    ) { bitmap: Bitmap? ->
        if (bitmap == null) {
            status = "Фото не получилось. Попробуйте ещё раз или скажите «готово» голосом."
        } else {
            val ageSec = (System.currentTimeMillis() - startedAt) / 1000L
            status = "Фото получено. Квартира проверяет…"
            onPhotoResult(bitmap.averageLuma(), ageSec)
        }
    }
    CameraPermissionGate("Для фото-доказательства нужна камера. Снимок не покидает телефон.") {
        Text(text = status, color = HorrorColors.Ash, fontSize = 16.sp, textAlign = TextAlign.Center)
        Spacer(modifier = Modifier.height(12.dp))
        HorrorPrimaryButton(text = "СФОТОГРАФИРОВАТЬ", onClick = { launcher.launch(null) })
    }
}

@Composable
private fun PhotoSwapBlock(
    ui: GameSessionController.GameUiState,
    onConfirmMechanic: (Boolean) -> Unit
) {
    var photo by remember { mutableStateOf<Bitmap?>(null) }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicturePreview()
    ) { photo = it }
    CameraPermissionGate("Для фото с подменой нужна камера. Снимок не покидает телефон.") {
        val bmp = photo
        if (bmp == null) {
            Text(
                text = "Сфотографируйте комнату. Потом внимательно посмотрите на снимок.",
                color = HorrorColors.Ash, fontSize = 16.sp, textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(12.dp))
            HorrorPrimaryButton(text = "СФОТОГРАФИРОВАТЬ КОМНАТУ", onClick = { launcher.launch(null) })
        } else {
            Box {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "Фото комнаты с подменой",
                    modifier = Modifier.fillMaxWidth().height(280.dp)
                )
                // Подмена: тень-силуэт и надпись поверх снимка игрока.
                Canvas(modifier = Modifier.fillMaxWidth().height(280.dp)) {
                    val cx = size.width * 0.78f
                    val cy = size.height * 0.55f
                    drawCircle(color = Color.Black.copy(alpha = 0.55f), radius = size.minDimension * 0.09f, center = Offset(cx, cy - size.minDimension * 0.18f))
                    drawOval(
                        color = Color.Black.copy(alpha = 0.5f),
                        topLeft = Offset(cx - size.minDimension * 0.11f, cy - size.minDimension * 0.08f),
                        size = Size(size.minDimension * 0.22f, size.minDimension * 0.42f)
                    )
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "Что изменилось на снимке? Назовите вслух.",
                color = HorrorColors.Bone, fontSize = 17.sp, textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(8.dp))
            HorrorGhostButton(
                text = "Ведущий: ответ верный",
                onClick = { onConfirmMechanic(true) }
            )
        }
    }
}

@Composable
private fun QrBlock(onQrCode: (String) -> Unit) {
    var status by remember { mutableStateOf("Наведите камеру на код-карточку ведущего.") }
    var manualCode by remember { mutableStateOf("") }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicturePreview()
    ) { bitmap: Bitmap? ->
        if (bitmap == null) {
            status = "Фото не получилось. Введите код цифрами ниже."
        } else {
            val decoded = decodeQr(bitmap)
            if (decoded != null) {
                status = "Код считан."
                onQrCode(decoded)
            } else {
                status = "Код на снимке не распознался. Подойдите ближе или введите цифры вручную."
            }
        }
    }
    CameraPermissionGate("Для сканирования код-карточки нужна камера. Снимок не покидает телефон.") {
        Text(text = status, color = HorrorColors.Ash, fontSize = 16.sp, textAlign = TextAlign.Center)
        Spacer(modifier = Modifier.height(12.dp))
        HorrorPrimaryButton(text = "СКАНИРОВАТЬ КАРТОЧКУ", onClick = { launcher.launch(null) })
        Spacer(modifier = Modifier.height(14.dp))
        OutlinedTextField(
            value = manualCode,
            onValueChange = { manualCode = it.filter { ch -> ch.isDigit() } },
            label = { Text("Код цифрами") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = HorrorColors.Bone,
                unfocusedTextColor = HorrorColors.Bone,
                focusedBorderColor = HorrorColors.BloodBright,
                unfocusedBorderColor = HorrorColors.Hairline
            )
        )
        Spacer(modifier = Modifier.height(8.dp))
        HorrorGhostButton(
            text = "Отправить код",
            enabled = manualCode.isNotBlank(),
            onClick = { onQrCode(manualCode) }
        )
    }
}

/** Настоящее декодирование QR/штрихкода из снимка (ZXing, офлайн). */
fun decodeQr(bitmap: Bitmap): String? = runCatching {
    val width = bitmap.width
    val height = bitmap.height
    val pixels = IntArray(width * height)
    bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
    val source = RGBLuminanceSource(width, height, pixels)
    val binary = BinaryBitmap(HybridBinarizer(source))
    MultiFormatReader().decode(binary).text
}.getOrNull()

@Composable
private fun MirrorBlock(onConfirmMechanic: (Boolean) -> Unit) {
    CameraPermissionGate("Для «зеркала» нужна фронтальная камера. Видео никуда не передаётся.") {
        MirrorPreview()
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = "Смотрите в зеркало. Не отводите взгляд, пока Muse не скажет.",
            color = HorrorColors.Bone, fontSize = 16.sp, textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(10.dp))
        HorrorPrimaryButton(text = "Я ВЫДЕРЖАЛ(А) ВЗГЛЯД", onClick = { onConfirmMechanic(true) })
    }
}

/** Фронтальная камера как зеркало (Camera2 preview, без записи). */
@Composable
private fun MirrorPreview() {
    val context = LocalContext.current
    var cameraDevice by remember { mutableStateOf<CameraDevice?>(null) }
    var thread by remember { mutableStateOf<HandlerThread?>(null) }
    DisposableEffect(Unit) {
        onDispose {
            runCatching { cameraDevice?.close() }
            runCatching { thread?.quitSafely() }
        }
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(300.dp)
            .background(HorrorColors.Obsidian)
    ) {
        AndroidView(
            factory = { ctx ->
                TextureView(ctx).apply {
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        override fun onSurfaceTextureAvailable(surface: SurfaceTexture, w: Int, h: Int) {
                            val manager = ctx.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return
                            val frontId = runCatching {
                                manager.cameraIdList.firstOrNull { id ->
                                    manager.getCameraCharacteristics(id)
                                        .get(CameraCharacteristics.LENS_FACING) ==
                                        CameraCharacteristics.LENS_FACING_FRONT
                                }
                            }.getOrNull() ?: return
                            val bgThread = HandlerThread("mirror-camera").apply { start() }
                            thread = bgThread
                            val handler = Handler(bgThread.looper)
                            if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) !=
                                PackageManager.PERMISSION_GRANTED
                            ) return
                            runCatching {
                                manager.openCamera(frontId, object : CameraDevice.StateCallback() {
                                    override fun onOpened(camera: CameraDevice) {
                                        cameraDevice = camera
                                        val previewSurface = Surface(surface)
                                        runCatching {
                                            camera.createCaptureSession(
                                                listOf(previewSurface),
                                                object : android.hardware.camera2.CameraCaptureSession.StateCallback() {
                                                    override fun onConfigured(
                                                        session: android.hardware.camera2.CameraCaptureSession
                                                    ) {
                                                        val request = camera.createCaptureRequest(
                                                            CameraDevice.TEMPLATE_PREVIEW
                                                        ).apply { addTarget(previewSurface) }
                                                        runCatching {
                                                            session.setRepeatingRequest(request.build(), null, handler)
                                                        }
                                                    }

                                                    override fun onConfigureFailed(
                                                        session: android.hardware.camera2.CameraCaptureSession
                                                    ) = Unit
                                                },
                                                handler
                                            )
                                        }
                                    }

                                    override fun onDisconnected(camera: CameraDevice) {
                                        camera.close()
                                    }

                                    override fun onError(camera: CameraDevice, error: Int) {
                                        camera.close()
                                    }
                                }, handler)
                            }
                        }

                        override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, w: Int, h: Int) = Unit
                        override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean = true
                        override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
                    }
                }
            },
            modifier = Modifier.fillMaxWidth().height(300.dp)
        )
        // Искажение «зеркала»: тёмная вуаль и силуэт на долю кадра.
        Canvas(modifier = Modifier.fillMaxWidth().height(300.dp)) {
            drawRect(color = Color.Black.copy(alpha = 0.18f))
            val cx = size.width * 0.82f
            drawCircle(
                color = Color.Black.copy(alpha = 0.35f),
                radius = size.minDimension * 0.07f,
                center = Offset(cx, size.height * 0.3f)
            )
        }
    }
}

@Composable
private fun CompassBlock(
    ui: GameSessionController.GameUiState,
    onConfirmMechanic: (Boolean) -> Unit
) {
    if (!ui.compassAvailable) {
        Text(
            text = "Компаса у этого телефона нет. Идите по инструкции Muse и нажмите кнопку на месте.",
            color = HorrorColors.Amber, fontSize = 16.sp, textAlign = TextAlign.Center
        )
    } else {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(200.dp)) {
            Canvas(modifier = Modifier.size(200.dp)) {
                val c = Offset(size.width / 2f, size.height / 2f)
                drawCircle(color = HorrorColors.Panel, radius = size.minDimension / 2f, center = c)
                val angleRad = Math.toRadians((ui.compassErrorDeg - 90f).toDouble())
                val len = size.minDimension * 0.42f
                val tip = Offset(
                    c.x + (cos(angleRad) * len).toFloat(),
                    c.y + (sin(angleRad) * len).toFloat()
                )
                drawLine(color = HorrorColors.BloodBright, start = c, end = tip, strokeWidth = 8f)
                drawCircle(color = HorrorColors.Bone, radius = 10f, center = c)
            }
        }
        Text(
            text = when {
                kotlin.math.abs(ui.compassErrorDeg) <= 18f -> "Стрелка ровно. Вы на месте."
                ui.compassErrorDeg > 0 -> "Поворачивайте телефон вправо и идите за стрелкой."
                else -> "Поворачивайте телефон влево и идите за стрелкой."
            },
            color = HorrorColors.Bone, fontSize = 16.sp, textAlign = TextAlign.Center
        )
    }
    Spacer(modifier = Modifier.height(12.dp))
    HorrorPrimaryButton(text = "Я ЗДЕСЬ", onClick = { onConfirmMechanic(true) })
}

@Composable
private fun KnockBlock(ui: GameSessionController.GameUiState) {
    Text(
        text = "Повторите ритм стуком по столу рядом с телефоном.",
        color = HorrorColors.Bone, fontSize = 17.sp, textAlign = TextAlign.Center
    )
    Spacer(modifier = Modifier.height(12.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        repeat(ui.knockBeatsTotal.coerceAtLeast(1)) { i ->
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .background(
                        if (i < ui.knockBeatsHeard) HorrorColors.BloodBright else HorrorColors.Panel
                    )
            )
        }
    }
    Spacer(modifier = Modifier.height(8.dp))
    Text(
        text = "Услышано ударов: ${ui.knockBeatsHeard} из ${ui.knockBeatsTotal}",
        color = HorrorColors.Ash, fontSize = 15.sp
    )
}

@Composable
private fun FakeMessageBlock(ui: GameSessionController.GameUiState) {
    HorrorCard(borderColor = HorrorColors.Blood.copy(alpha = 0.6f)) {
        Text(
            text = ui.fakeMessageSender.ifBlank { "Неизвестный" },
            color = HorrorColors.BloodBright,
            fontFamily = FontFamily.Monospace,
            fontSize = 14.sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = ui.fakeMessageText,
            color = HorrorColors.Bone,
            fontSize = 18.sp,
            lineHeight = 26.sp
        )
    }
    Spacer(modifier = Modifier.height(10.dp))
    Text(
        text = "Ответьте вслух: кто мог это написать?",
        color = HorrorColors.Ash, fontSize = 16.sp, textAlign = TextAlign.Center
    )
}

/** Набор номера как механика: угадал цифры — набираешь их в телефоне. */
@Composable
private fun DialerBlock(onDialCode: (String) -> Unit) {
    var entered by remember { mutableStateOf("") }
    Text(
        text = if (entered.isEmpty()) "— — —" else entered.padEnd(3, '·'),
        color = HorrorColors.Bone,
        fontFamily = FontFamily.Monospace,
        fontSize = 40.sp,
        letterSpacing = 6.sp,
        textAlign = TextAlign.Center
    )
    Spacer(modifier = Modifier.height(14.dp))
    val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "⌫", "0", "☎")
    keys.chunked(3).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            row.forEach { key ->
                HorrorGhostButton(
                    text = key,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        when (key) {
                            "⌫" -> entered = entered.dropLast(1)
                            "☎" -> if (entered.isNotBlank()) onDialCode(entered)
                            else -> if (entered.length < 6) entered += key
                        }
                    }
                )
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
    }
    Text(
        text = "Наберите угаданные цифры и нажмите трубку. Или назовите код вслух.",
        color = HorrorColors.Ash, fontSize = 14.sp, textAlign = TextAlign.Center
    )
}

/**
 * Фантомная галерея: приложения «Галерея» у владельца не было, а фото есть.
 * Одно фото — пугалка, последнее — улика с кодом для следующей задачи.
 */
@Composable
private fun PhantomGalleryBlock(
    ui: GameSessionController.GameUiState,
    onCode: (String) -> Unit
) {
    val data = ui.activeMechanic
    var opened by remember { mutableStateOf<Int?>(null) }
    var code by remember { mutableStateOf("") }
    val captions = listOf(
        "Коридор. 03:11", "Кухня. 03:12", "Дверь. 03:12",
        "Комната. 03:13", "Окно. 03:13", "Вы. Только что"
    )
    if (opened == null) {
        Text(
            text = "Галерея владельца. Фото: ${captions.size}. Такого приложения здесь не было.",
            color = HorrorColors.Ash, fontSize = 15.sp, textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(12.dp))
        captions.chunked(3).forEachIndexed { rowIdx, row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEachIndexed { colIdx, caption ->
                    val index = rowIdx * 3 + colIdx
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(96.dp)
                            .background(HorrorColors.Obsidian)
                            .padding(6.dp)
                    ) {
                        Column {
                            Canvas(modifier = Modifier.fillMaxWidth().height(56.dp)) {
                                drawRect(color = Color(0xFF141419))
                                if (index == (data?.galleryScareIndex ?: -1)) {
                                    drawCircle(
                                        color = Color.Black.copy(alpha = 0.8f),
                                        radius = size.minDimension * 0.18f,
                                        center = Offset(size.width * 0.7f, size.height * 0.45f)
                                    )
                                }
                                drawLine(
                                    color = HorrorColors.Hairline,
                                    start = Offset(0f, size.height * 0.8f),
                                    end = Offset(size.width, size.height * 0.8f),
                                    strokeWidth = 2f
                                )
                            }
                            Text(text = caption, color = HorrorColors.Ash, fontSize = 11.sp)
                        }
                        HorrorGhostButton(
                            text = "Открыть",
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { opened = index }
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
        }
    } else {
        val index = opened!!
        val isScare = index == (data?.galleryScareIndex ?: -1)
        val isLast = index == captions.lastIndex
        HorrorCard(borderColor = if (isScare) HorrorColors.BloodBright else HorrorColors.Hairline) {
            Text(text = captions[index], color = HorrorColors.Bone, fontSize = 18.sp)
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = when {
                    isScare -> "На фото кто-то стоит за вами. Вы оборачиваетесь — никого. А на снимке он уже ближе."
                    isLast -> (data?.galleryClue ?: "") +
                        " В углу снимка цифры: ${data?.code ?: ""}. Это код для следующего шага."
                    else -> "Обычное фото пустой комнаты. Слишком пустой."
                },
                color = if (isScare) HorrorColors.BloodBright else HorrorColors.Ash,
                fontSize = 16.sp,
                lineHeight = 23.sp
            )
        }
        Spacer(modifier = Modifier.height(12.dp))
        HorrorGhostButton(text = "Назад в галерею", onClick = { opened = null })
        if (isLast) {
            Spacer(modifier = Modifier.height(12.dp))
            OutlinedTextField(
                value = code,
                onValueChange = { code = it.filter { ch -> ch.isDigit() } },
                label = { Text("Код со снимка") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = HorrorColors.Bone,
                    unfocusedTextColor = HorrorColors.Bone,
                    focusedBorderColor = HorrorColors.BloodBright,
                    unfocusedBorderColor = HorrorColors.Hairline
                )
            )
            Spacer(modifier = Modifier.height(8.dp))
            HorrorPrimaryButton(
                text = "ВВЕСТИ КОД",
                onClick = { if (code.isNotBlank()) onCode(code) }
            )
        }
    }
}
