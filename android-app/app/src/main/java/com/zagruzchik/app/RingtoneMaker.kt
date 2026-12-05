package com.zagruzchik.app

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings as AndroidSettings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.imageview.ShapeableImageView
import com.google.android.material.shape.ShapeAppearanceModel
import com.google.android.material.slider.RangeSlider
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Создание мелодии звонка, будильника или уведомления прямо из любого трека в приложении.
 * Поддерживает как весь трек, так и вырезку фрагмента (с плавным входом/выходом через встроенный ffmpeg).
 */
object RingtoneMaker {

    enum class Kind(
        val chipLabel: String,
        val genitive: String,
        val doneText: String,
        val rmType: Int,
        val folderName: String,
    ) {
        RINGTONE(
            chipLabel = "Звонок",
            genitive = "мелодию звонка",
            doneText = "Установлено на звонок",
            rmType = RingtoneManager.TYPE_RINGTONE,
            folderName = "Ringtones",
        ),
        ALARM(
            chipLabel = "Будильник",
            genitive = "мелодию будильника",
            doneText = "Установлено на будильник",
            rmType = RingtoneManager.TYPE_ALARM,
            folderName = "Alarms",
        ),
        NOTIFICATION(
            chipLabel = "Уведомление",
            genitive = "звук уведомления",
            doneText = "Установлено на уведомление",
            rmType = RingtoneManager.TYPE_NOTIFICATION,
            folderName = "Notifications",
        );

        val dir: String
            get() = when (this) {
                RINGTONE -> Environment.DIRECTORY_RINGTONES ?: "Ringtones"
                ALARM -> Environment.DIRECTORY_ALARMS ?: "Alarms"
                NOTIFICATION -> Environment.DIRECTORY_NOTIFICATIONS ?: "Notifications"
            }
    }

    @Volatile private var busy = false

    internal fun safeName(t: Track): String =
        t.label.replace('—', '-').replace('–', '-')
            .filter { it.isLetterOrDigit() || it in " -_()" }
            .replace(Regex("\\s+"), " ")
            .take(52).trim().ifEmpty { "SoundAura_Tone" }

    internal fun formatSec(sec: Int): String {
        val s = sec.coerceAtLeast(0)
        return String.format(Locale.US, "%d:%02d", s / 60, s % 60)
    }

    internal fun defaultRange(totalSec: Int, currentPosSec: Int, kind: Kind): Pair<Int, Int> {
        val maxSec = totalSec.coerceAtLeast(10)
        val clipLen = if (kind == Kind.NOTIFICATION) 8 else 30
        val start = if (currentPosSec in 1 until (maxSec - 4)) currentPosSec else 0
        val end = (start + clipLen).coerceAtMost(maxSec)
        val adjStart = if (end - start < 4) (end - 4).coerceAtLeast(0) else start
        return adjStart to end
    }

    fun show(
        a: Activity,
        t: Track,
        snack: (String) -> Unit,
        local: SavedFile? = null,
        directUrl: String? = null,
        currentPosSec: Int = 0,
        durationSec: Int = 0,
    ) {
        if (busy) {
            snack("Уже готовлю мелодию, подождите пару секунд…")
            return
        }
        val totalSec = maxOf(durationSec, t.durationSec)
        val canTrim = totalSec >= 10
        var selectedKind = Kind.RINGTONE
        var trimMode = canTrim && currentPosSec > 0
        var (startSec, endSec) = if (canTrim) defaultRange(totalSec, currentPosSec, selectedKind) else (0 to 0)

        val dlg = BottomSheetDialog(a)
        val onSurface = 0xFFF4F4F5.toInt()
        val muted = 0xFFA8A4B8.toInt()
        val root = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(20), 0, a.dp(20), a.dp(24))
        }
        root.addView(glassDragHandle(a))

        // Заголовок с обложкой трека
        val head = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, a.dp(14))
        }
        head.addView(ShapeableImageView(a).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            shapeAppearanceModel = ShapeAppearanceModel.builder().setAllCornerSizes(a.dp(12).toFloat()).build()
            Images.intoTrack(this, t, R.drawable.ph_cover)
        }, LinearLayout.LayoutParams(a.dp(52), a.dp(52)))
        val names = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(a.dp(14), 0, 0, 0) }
        names.addView(TextView(a).apply {
            text = "Сделать мелодию"
            textSize = 18f
            setTextColor(onSurface)
            typeface = ResourcesCompat.getFont(a, R.font.onest_semibold)
        })
        names.addView(TextView(a).apply {
            text = "${t.title} · ${t.artist}".trim(' ', '·')
            textSize = 13f
            setTextColor(muted)
            maxLines = 1
        })
        head.addView(names)
        root.addView(head)
        root.addView(glassDivider(a))

        fun styleChip(tv: TextView, active: Boolean) {
            tv.background = GradientDrawable().apply {
                cornerRadius = a.dp(14).toFloat()
                if (active) {
                    setColor(0x448B5CF6)
                    setStroke(a.dp(1), 0xCC9D7AFF.toInt())
                } else {
                    setColor(0x16FFFFFF)
                    setStroke(a.dp(1), 0x22FFFFFF)
                }
            }
            tv.setTextColor(if (active) Color.WHITE else muted)
        }

        // 1. Выбор типа: Звонок / Будильник / Уведомление
        root.addView(TextView(a).apply {
            text = "Куда поставить"
            textSize = 13f
            setTextColor(muted)
            setPadding(a.dp(2), a.dp(6), 0, a.dp(8))
        })
        val kindRow = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
        val kindViews = mutableListOf<Pair<Kind, TextView>>()
        var updateTrimUi: (() -> Unit)? = null
        Kind.values().forEachIndexed { i, kind ->
            val chip = TextView(a).apply {
                text = kind.chipLabel
                textSize = 14f
                gravity = Gravity.CENTER
                typeface = ResourcesCompat.getFont(a, R.font.onest_medium)
                setPadding(a.dp(10), a.dp(11), a.dp(10), a.dp(11))
            }
            val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (i > 0) marginStart = a.dp(8)
            }
            kindRow.addView(chip, lp)
            kindViews += kind to chip
            chip.setOnClickListener {
                selectedKind = kind
                kindViews.forEach { (k, v) -> styleChip(v, k == selectedKind) }
                if (canTrim && trimMode) {
                    val (ns, ne) = defaultRange(totalSec, startSec, selectedKind)
                    startSec = ns
                    endSec = ne
                    updateTrimUi?.invoke()
                }
            }
        }
        kindViews.forEach { (k, v) -> styleChip(v, k == selectedKind) }
        root.addView(kindRow)

        // 2. Выбор фрагмента (Весь трек / Вырезать)
        if (canTrim) {
            root.addView(TextView(a).apply {
                text = "Длительность"
                textSize = 13f
                setTextColor(muted)
                setPadding(a.dp(2), a.dp(14), 0, a.dp(8))
            })
            val modeRow = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
            val fullChip = TextView(a).apply {
                text = "Весь трек"
                textSize = 14f
                gravity = Gravity.CENTER
                typeface = ResourcesCompat.getFont(a, R.font.onest_medium)
                setPadding(a.dp(10), a.dp(10), a.dp(10), a.dp(10))
            }
            val trimChip = TextView(a).apply {
                text = if (currentPosSec > 0) "Фрагмент · с ${formatSec(currentPosSec)}" else "Вырезать фрагмент"
                textSize = 14f
                gravity = Gravity.CENTER
                typeface = ResourcesCompat.getFont(a, R.font.onest_medium)
                setPadding(a.dp(10), a.dp(10), a.dp(10), a.dp(10))
            }
            modeRow.addView(fullChip, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            modeRow.addView(trimChip, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = a.dp(8) })
            root.addView(modeRow)

            val trimBox = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, a.dp(10), 0, 0)
            }
            val rangeLabel = TextView(a).apply {
                textSize = 13f
                setTextColor(0xFFD7BFFF.toInt())
                typeface = ResourcesCompat.getFont(a, R.font.onest_medium)
            }
            val slider = RangeSlider(a).apply {
                valueFrom = 0f
                valueTo = totalSec.toFloat()
                stepSize = 1f
                setMinSeparationValue(3f)
                values = listOf(startSec.toFloat(), endSec.toFloat())
                addOnChangeListener { s, _, _ ->
                    val vals = s.values
                    if (vals.size >= 2) {
                        startSec = vals[0].toInt()
                        endSec = vals[1].toInt()
                        val dur = (endSec - startSec).coerceAtLeast(1)
                        rangeLabel.text = "${formatSec(startSec)} — ${formatSec(endSec)} (${dur} с) · плавный вход и выход"
                    }
                }
            }
            trimBox.addView(rangeLabel)
            trimBox.addView(slider)
            root.addView(trimBox)

            val syncMode = {
                styleChip(fullChip, !trimMode)
                styleChip(trimChip, trimMode)
                trimBox.visibility = if (trimMode) View.VISIBLE else View.GONE
                val clampedStart = startSec.coerceIn(0, (totalSec - 3).coerceAtLeast(0))
                val clampedEnd = endSec.coerceIn(clampedStart + 3, totalSec)
                startSec = clampedStart
                endSec = clampedEnd
                slider.values = listOf(startSec.toFloat(), endSec.toFloat())
                val dur = (endSec - startSec).coerceAtLeast(1)
                rangeLabel.text = "${formatSec(startSec)} — ${formatSec(endSec)} (${dur} с) · плавный вход и выход"
            }
            updateTrimUi = syncMode
            fullChip.setOnClickListener { trimMode = false; syncMode() }
            trimChip.setOnClickListener { trimMode = true; syncMode() }
            syncMode()
        }

        // Кнопка «Установить»
        val applyBtn = TextView(a).apply {
            text = "Установить"
            textSize = 16f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            typeface = ResourcesCompat.getFont(a, R.font.onest_semibold)
            setPadding(a.dp(16), a.dp(14), a.dp(16), a.dp(14))
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Aura.VIOLET, Aura.PINK),
            ).apply { cornerRadius = a.dp(18).toFloat() }
            setOnClickListener {
                dlg.dismiss()
                val trimRange = if (canTrim && trimMode && endSec - startSec >= 3) (startSec to endSec) else null
                runInstall(a, t, selectedKind, trimRange, local, directUrl, snack)
            }
        }
        root.addView(applyBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = a.dp(18)
        })

        if (!AndroidSettings.System.canWrite(a)) {
            root.addView(TextView(a).apply {
                text = "Для автоматической установки понадобится разрешение «Изменение системных настроек»"
                textSize = 12f
                setTextColor(muted)
                gravity = Gravity.CENTER
                setPadding(a.dp(8), a.dp(10), a.dp(8), 0)
            })
        }

        dlg.setContentView(root)
        dlg.makeGlassSheet(root) {
            val sheet = dlg.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            if (sheet != null) BottomSheetBehavior.from(sheet).state = BottomSheetBehavior.STATE_EXPANDED
        }
        dlg.show()
    }

    private fun runInstall(
        a: Activity,
        t: Track,
        kind: Kind,
        trimRange: Pair<Int, Int>?,
        local: SavedFile?,
        directUrl: String?,
        snack: (String) -> Unit,
    ) {
        busy = true
        snack("Готовлю ${kind.genitive} · ${t.title}…")
        val appCtx = a.applicationContext
        Thread({
            try {
                val uri = buildAndPublish(appCtx, t, kind, trimRange, local, directUrl)
                val canWrite = AndroidSettings.System.canWrite(appCtx)
                val applied = canWrite && runCatching {
                    RingtoneManager.setActualDefaultRingtoneUri(appCtx, kind.rmType, uri)
                    true
                }.getOrDefault(false)
                a.runOnUiThread {
                    if (a.isDestroyed || a.isFinishing) return@runOnUiThread
                    when {
                        applied -> snack("${kind.doneText}: «${t.title}»")
                        !canWrite -> askWriteSettings(a, t, kind)
                        else -> snack("Сохранено в ${kind.folderName}: «${t.title}» — выберите в настройках звука")
                    }
                }
            } catch (e: Throwable) {
                AppLog.error("Рингтон «${t.title}»", e)
                a.runOnUiThread {
                    if (a.isDestroyed || a.isFinishing) return@runOnUiThread
                    snack("Не удалось подготовить мелодию: ${e.message ?: "ошибка"}")
                }
            } finally {
                busy = false
            }
        }, "ringtone-maker").start()
    }

    private fun askWriteSettings(a: Activity, t: Track, kind: Kind) {
        MaterialAlertDialogBuilder(a)
            .setTitle("Сохранено в ${kind.folderName}")
            .setMessage("«${t.title}» уже сохранён в папке ${kind.folderName}. Чтобы SoundAura ставил мелодию сам, разрешите «Изменение системных настроек» и повторите нажатие.")
            .setPositiveButton("Разрешить") { _, _ ->
                runCatching {
                    a.startActivity(
                        Intent(AndroidSettings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${a.packageName}"))
                    )
                }
            }
            .setNegativeButton("Готово", null)
            .show()
    }

    private fun buildAndPublish(
        ctx: Context,
        t: Track,
        kind: Kind,
        trimRange: Pair<Int, Int>?,
        local: SavedFile?,
        directUrl: String?,
    ): Uri {
        val workDir = File(ctx.cacheDir, "ringtone/${UUID.randomUUID()}").apply { mkdirs() }
        val tempIn = File(workDir, "input.tmp")
        try {
            val resolvedSource: String =
                local?.uri
                    ?: Library.localFor(t)?.uri
                    ?: MediaCache.fileFor(t)?.absolutePath
                    ?: directUrl?.takeIf { it.startsWith("http") && !it.contains(".m3u8") }
                    ?: Streams.resolve(t).url

            val localInputFile: File? = when {
                resolvedSource.startsWith("content://") -> {
                    requireNotNull(ctx.contentResolver.openInputStream(Uri.parse(resolvedSource))).use { inp ->
                        tempIn.outputStream().use { inp.copyTo(it) }
                    }
                    tempIn
                }
                resolvedSource.startsWith("file://") -> File(requireNotNull(Uri.parse(resolvedSource).path))
                resolvedSource.startsWith("http") -> downloadHttpToFile(resolvedSource, tempIn)
                else -> File(resolvedSource)
            }

            val baseName = safeName(t)
            val suffix = trimRange?.let { (s, e) -> "_${s}-${e}s" }.orEmpty()
            val fileName = "$baseName$suffix"

            // Если обрезка не нужна и файл уже локальный MP3/M4A — пишем напрямую в MediaStore без ffmpeg (мгновенно).
            val directExt = localInputFile?.extension?.lowercase(Locale.US)
            val readyFile: File
            val mime: String
            val outExt: String
            if (trimRange == null && localInputFile != null && localInputFile.exists() && localInputFile.length() > 16_384 &&
                (directExt == "mp3" || directExt == "m4a")
            ) {
                readyFile = localInputFile
                outExt = directExt
                mime = if (directExt == "m4a") "audio/mp4" else "audio/mpeg"
            } else {
                val inputArg = localInputFile?.takeIf { it.exists() && it.length() > 0 }?.absolutePath ?: resolvedSource
                val outMp3 = File(workDir, "$fileName.mp3")
                transcodeWithFfmpeg(ctx, inputArg, outMp3, trimRange)
                readyFile = outMp3
                outExt = "mp3"
                mime = "audio/mpeg"
            }

            return insertIntoMediaStore(ctx, readyFile, "$fileName.$outExt", t, kind, mime, trimRange != null)
        } finally {
            workDir.deleteRecursively()
        }
    }

    /** Скачиваем прямой HTTP-поток через OkHttp (с Split-Routing и правильными заголовками) для быстрой локальной обработки. */
    private fun downloadHttpToFile(url: String, dst: File): File? {
        if (url.contains(".m3u8", ignoreCase = true)) return null
        return runCatching {
            val req = okhttp3.Request.Builder()
                .url(url)
                .header("User-Agent", Http.DESKTOP_UA)
                .header("Accept-Language", "ru,en;q=0.8")
                .apply { Http.refererFor(url)?.let { header("Referer", it) } }
                .build()
            Http.directOrDefaultCallFactory().newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val body = resp.body ?: return@runCatching null
                body.byteStream().use { inp -> dst.outputStream().use { inp.copyTo(it) } }
            }
            dst.takeIf { it.exists() && it.length() > 16_384 }
        }.getOrNull()
    }

    private fun transcodeWithFfmpeg(ctx: Context, input: String, output: File, trimRange: Pair<Int, Int>?) {
        App.awaitReady()
        val pkgs = File(ctx.noBackupFilesDir, "youtubedl-android/packages")
        val args = mutableListOf(
            File(ctx.applicationInfo.nativeLibraryDir, "libffmpeg.so").absolutePath,
            "-nostdin",
            "-loglevel", "error",
            "-y",
        )
        if (input.startsWith("http")) {
            args.addAll(listOf("-rw_timeout", "20000000", "-user_agent", Http.DESKTOP_UA))
            Http.refererFor(input)?.let { args.addAll(listOf("-headers", "Referer: $it\r\n")) }
        }
        if (trimRange != null) {
            args.addAll(listOf("-ss", trimRange.first.toString()))
        }
        args.addAll(listOf("-i", input))
        if (trimRange != null) {
            val clipSec = (trimRange.second - trimRange.first).coerceAtLeast(3)
            args.addAll(listOf("-t", clipSec.toString()))
            if (clipSec >= 4) {
                val fadeOutStart = (clipSec - 1.2).coerceAtLeast(0.5)
                args.addAll(listOf("-af", String.format(Locale.US, "afade=t=in:st=0:d=0.5,afade=t=out:st=%.2f:d=1.2", fadeOutStart)))
            }
        }
        args.addAll(listOf("-map", "0:a:0", "-c:a", "libmp3lame", "-q:a", "2", output.absolutePath))

        val process = ProcessBuilder(args).apply {
            environment()["LD_LIBRARY_PATH"] = "$pkgs/ffmpeg/usr/lib:$pkgs/python/usr/lib"
            environment()["SSL_CERT_FILE"] = "$pkgs/python/usr/etc/tls/cert.pem"
        }.startWithSilentStderr()
        try {
            if (!process.waitFor(120, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                error("превышено время обработки")
            }
            check(process.exitValue() == 0 && output.length() > 0) { "ffmpeg код ${process.exitValue()}" }
        } finally {
            process.destroy()
        }
    }

    private fun insertIntoMediaStore(
        ctx: Context,
        src: File,
        displayName: String,
        t: Track,
        kind: Kind,
        mime: String,
        trimmed: Boolean,
    ): Uri {
        val resolver = ctx.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Audio.Media.TITLE, if (trimmed) "${t.title} (${kind.chipLabel})" else t.title)
            put(MediaStore.Audio.Media.ARTIST, t.artist.ifBlank { "SoundAura" })
            put(MediaStore.Audio.Media.MIME_TYPE, mime)
            put(MediaStore.Audio.Media.IS_RINGTONE, if (kind == Kind.RINGTONE) 1 else 0)
            put(MediaStore.Audio.Media.IS_ALARM, if (kind == Kind.ALARM) 1 else 0)
            put(MediaStore.Audio.Media.IS_NOTIFICATION, if (kind == Kind.NOTIFICATION) 1 else 0)
            put(MediaStore.Audio.Media.IS_MUSIC, 0)
            if (Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.Audio.Media.RELATIVE_PATH, kind.dir)
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
        }
        val uri = requireNotNull(resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)) {
            "не удалось создать запись в MediaStore"
        }
        try {
            requireNotNull(resolver.openOutputStream(uri)).use { out ->
                src.inputStream().use { inp -> inp.copyTo(out) }
            }
            if (Build.VERSION.SDK_INT >= 29) {
                resolver.update(uri, ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
            }
            return uri
        } catch (e: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
    }
}
