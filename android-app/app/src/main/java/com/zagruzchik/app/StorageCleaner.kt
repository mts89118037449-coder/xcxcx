package com.zagruzchik.app

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import com.google.android.material.bottomsheet.BottomSheetDialog
import java.io.File
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.max

/**
 * SoundAura 14.0 — Storage Cleaner Pro:
 * визуальная диаграмма занятого места (офлайн-кэш, загрузки, обложки)
 * и безопасная очистка устаревшего кэша (>30 дн) и кэша обложек.
 */
object StorageCleaner {
    private const val DAY_MS = 24L * 60L * 60L * 1000L
    private const val DEFAULT_STALE_DAYS = 30
    private const val COLOR_CYAN = 0xFF06B6D4.toInt()

    data class Stats(
        val cacheBytes: Long,
        val imageBytes: Long,
        val downloadBytes: Long,
        val staleCacheCount: Int,
        val staleCacheBytes: Long,
    ) {
        val totalBytes: Long get() = cacheBytes + imageBytes + downloadBytes
    }

    internal fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 Б"
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            bytes < 1024L -> "$bytes Б"
            bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f КБ", bytes / kb)
            bytes < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f МБ", bytes / mb)
            else -> String.format(Locale.US, "%.1f ГБ", bytes / gb)
        }
    }

    fun measure(ctx: Context): Stats {
        val app = ctx.applicationContext
        val now = System.currentTimeMillis()
        val staleCutoff = now - DEFAULT_STALE_DAYS * DAY_MS

        var cacheBytes = 0L
        var staleCount = 0
        var staleBytes = 0L
        val mediaDir = File(app.filesDir, "media_cache")
        if (mediaDir.exists() && mediaDir.isDirectory) {
            runCatching {
                mediaDir.listFiles().orEmpty().forEach { f ->
                    if (!f.isFile) return@forEach
                    val name = f.name
                    if (name == "index.json" || name.endsWith(".tmp")) return@forEach
                    val len = runCatching { f.length() }.getOrDefault(0L).coerceAtLeast(0L)
                    cacheBytes += len
                    val lm = runCatching { f.lastModified() }.getOrDefault(0L)
                    if (lm > 0L && lm < staleCutoff) {
                        staleCount++
                        staleBytes += len
                    }
                }
            }
        }

        val imageBytes = runCatching { dirSize(app.cacheDir) }.getOrDefault(0L)

        var downloadBytes = 0L
        val seenUris = HashSet<String>()
        val downloaded = runCatching { Library.downloaded() }.getOrDefault(emptyList())
        for ((_, sf) in downloaded) {
            val uriStr = sf.uri
            if (uriStr.isBlank() || !seenUris.add(uriStr)) continue
            downloadBytes += measureUriSize(app, uriStr)
        }

        return Stats(
            cacheBytes = cacheBytes,
            imageBytes = imageBytes,
            downloadBytes = downloadBytes,
            staleCacheCount = staleCount,
            staleCacheBytes = staleBytes,
        )
    }

    fun cleanStaleCache(ctx: Context, olderThanDays: Int = DEFAULT_STALE_DAYS): Pair<Int, Long> {
        val app = ctx.applicationContext
        val mediaDir = File(app.filesDir, "media_cache")
        if (!mediaDir.exists() || !mediaDir.isDirectory) return 0 to 0L
        val days = olderThanDays.coerceAtLeast(0)
        val cutoff = System.currentTimeMillis() - days * DAY_MS
        var deleted = 0
        var freed = 0L
        runCatching {
            mediaDir.listFiles().orEmpty().forEach { f ->
                if (!f.isFile) return@forEach
                val name = f.name
                if (name == "index.json" || name.endsWith(".tmp")) return@forEach
                val lm = runCatching { f.lastModified() }.getOrDefault(0L)
                if (lm > 0L && lm < cutoff) {
                    val len = runCatching { f.length() }.getOrDefault(0L).coerceAtLeast(0L)
                    if (runCatching { f.delete() }.getOrDefault(false)) {
                        deleted++
                        freed += len
                    }
                }
            }
        }
        return deleted to freed
    }

    fun cleanImageCache(ctx: Context): Long {
        val cacheDir = ctx.applicationContext.cacheDir ?: return 0L
        if (!cacheDir.exists() || !cacheDir.isDirectory) return 0L
        return runCatching { deleteChildren(cacheDir) }.getOrDefault(0L)
    }

    fun showSheet(a: Activity, snack: (String) -> Unit) {
        val dlg = BottomSheetDialog(a)
        val onSurface = 0xFFF4F4F5.toInt()
        val muted = 0xFFA8A4B8.toInt()
        val root = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(20), 0, a.dp(20), a.dp(24))
        }
        root.addView(glassDragHandle(a))
        root.addView(TextView(a).apply {
            text = "Очистка памяти"
            textSize = 21f
            setTextColor(onSurface)
            typeface = ResourcesCompat.getFont(a, R.font.onest_bold)
            setPadding(0, a.dp(6), 0, a.dp(4))
        })

        val subtitle = TextView(a).apply {
            text = "Считаем занятое место…"
            textSize = 13f
            setTextColor(muted)
            setPadding(0, 0, 0, a.dp(14))
        }
        root.addView(subtitle)

        // Многосегментная шкала: фиолетовый = офлайн-кэш, розовый = загрузки, бирюзовый = обложки
        val barContainer = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            background = GradientDrawable().apply {
                cornerRadius = a.dp(8).toFloat()
                setColor(0x1FFFFFFF)
            }
            clipToOutline = true
        }
        val segCache = View(a).apply { setBackgroundColor(Aura.VIOLET) }
        val segDownloads = View(a).apply { setBackgroundColor(Aura.PINK) }
        val segImages = View(a).apply { setBackgroundColor(COLOR_CYAN) }
        barContainer.addView(segCache, LinearLayout.LayoutParams(0, a.dp(14), 1f))
        barContainer.addView(segDownloads, LinearLayout.LayoutParams(0, a.dp(14), 0f))
        barContainer.addView(segImages, LinearLayout.LayoutParams(0, a.dp(14), 0f))
        root.addView(
            barContainer,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, a.dp(14)).apply {
                bottomMargin = a.dp(16)
            },
        )

        val legendBox = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(14), a.dp(12), a.dp(14), a.dp(12))
            background = GradientDrawable().apply {
                cornerRadius = a.dp(16).toFloat()
                setColor(0x14FFFFFF)
                setStroke(a.dp(1), 0x22FFFFFF)
            }
        }

        fun legendRow(color: Int, label: String): Pair<LinearLayout, TextView> {
            val row = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, a.dp(5), 0, a.dp(5))
            }
            row.addView(View(a).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(color)
                }
            }, LinearLayout.LayoutParams(a.dp(10), a.dp(10)).apply { rightMargin = a.dp(10) })
            row.addView(TextView(a).apply {
                text = label
                textSize = 14f
                setTextColor(onSurface)
                typeface = ResourcesCompat.getFont(a, R.font.onest_medium)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val valueTv = TextView(a).apply {
                text = "—"
                textSize = 14f
                setTextColor(muted)
                typeface = ResourcesCompat.getFont(a, R.font.onest_semibold)
            }
            row.addView(valueTv)
            return row to valueTv
        }

        val (rowCache, tvCache) = legendRow(Aura.VIOLET, "Офлайн-кэш")
        val (rowDl, tvDl) = legendRow(Aura.PINK, "Загрузки")
        val (rowImg, tvImg) = legendRow(COLOR_CYAN, "Обложки и кэш")
        legendBox.addView(rowCache)
        legendBox.addView(rowDl)
        legendBox.addView(rowImg)
        root.addView(
            legendBox,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = a.dp(16)
            },
        )

        val btnStale = TextView(a).apply {
            text = "Очистить старый кэш (>30 дн)"
            textSize = 15f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            typeface = ResourcesCompat.getFont(a, R.font.onest_semibold)
            setPadding(a.dp(16), a.dp(14), a.dp(16), a.dp(14))
            background = GradientDrawable().apply {
                cornerRadius = a.dp(16).toFloat()
                setColor(0x288B5CF6)
                setStroke(a.dp(1), 0x558B5CF6)
            }
            isClickable = true
            isFocusable = true
        }
        val btnImages = TextView(a).apply {
            text = "Очистить кэш обложек"
            textSize = 15f
            setTextColor(onSurface)
            gravity = Gravity.CENTER
            typeface = ResourcesCompat.getFont(a, R.font.onest_semibold)
            setPadding(a.dp(16), a.dp(14), a.dp(16), a.dp(14))
            background = GradientDrawable().apply {
                cornerRadius = a.dp(16).toFloat()
                setColor(0x18FFFFFF)
                setStroke(a.dp(1), 0x26FFFFFF)
            }
            isClickable = true
            isFocusable = true
        }

        root.addView(
            btnStale,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = a.dp(10)
            },
        )
        root.addView(
            btnImages,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )

        fun render(stats: Stats) {
            val total = stats.totalBytes
            subtitle.text = if (stats.staleCacheCount > 0) {
                "Всего занято: ${formatBytes(total)} · устаревшего кэша: ${stats.staleCacheCount} (${formatBytes(stats.staleCacheBytes)})"
            } else {
                "Всего занято: ${formatBytes(total)} · устаревшего кэша нет"
            }
            tvCache.text = formatBytes(stats.cacheBytes)
            tvDl.text = formatBytes(stats.downloadBytes)
            tvImg.text = formatBytes(stats.imageBytes)

            val denom = max(total, 1L).toFloat()
            val wCache = if (total == 0L) 0f else (stats.cacheBytes / denom).let { if (stats.cacheBytes > 0L) max(it, 0.04f) else 0f }
            val wDl = if (total == 0L) 0f else (stats.downloadBytes / denom).let { if (stats.downloadBytes > 0L) max(it, 0.04f) else 0f }
            val wImg = if (total == 0L) 0f else (stats.imageBytes / denom).let { if (stats.imageBytes > 0L) max(it, 0.04f) else 0f }
            (segCache.layoutParams as LinearLayout.LayoutParams).weight = wCache
            (segDownloads.layoutParams as LinearLayout.LayoutParams).weight = wDl
            (segImages.layoutParams as LinearLayout.LayoutParams).weight = wImg
            barContainer.requestLayout()

            btnStale.text = if (stats.staleCacheCount > 0) {
                "Очистить старый кэш (>30 дн) · ${formatBytes(stats.staleCacheBytes)}"
            } else {
                "Очистить старый кэш (>30 дн)"
            }
            btnImages.text = if (stats.imageBytes > 0L) {
                "Очистить кэш обложек · ${formatBytes(stats.imageBytes)}"
            } else {
                "Очистить кэш обложек"
            }
        }

        fun reload() {
            thread(name = "storage-cleaner-measure") {
                val stats = measure(a)
                a.runOnUiThread {
                    if (!a.isFinishing && dlg.isShowing) render(stats)
                }
            }
        }

        btnStale.setOnClickListener {
            btnStale.isEnabled = false
            thread(name = "storage-cleaner-stale") {
                val (count, freed) = cleanStaleCache(a, DEFAULT_STALE_DAYS)
                val stats = measure(a)
                a.runOnUiThread {
                    btnStale.isEnabled = true
                    if (!a.isFinishing && dlg.isShowing) render(stats)
                    val msg = if (count > 0) {
                        "Удалено $count старых файлов · освобождено ${formatBytes(freed)}"
                    } else {
                        "Старого кэша (>30 дн) не найдено"
                    }
                    snack(msg)
                }
            }
        }

        btnImages.setOnClickListener {
            btnImages.isEnabled = false
            thread(name = "storage-cleaner-images") {
                val freed = cleanImageCache(a)
                val stats = measure(a)
                a.runOnUiThread {
                    btnImages.isEnabled = true
                    if (!a.isFinishing && dlg.isShowing) render(stats)
                    val msg = if (freed > 0L) {
                        "Кэш обложек очищен · освобождено ${formatBytes(freed)}"
                    } else {
                        "Кэш обложек уже пуст"
                    }
                    snack(msg)
                }
            }
        }

        dlg.setContentView(root)
        dlg.makeGlassSheet(root)
        dlg.show()
        reload()
    }

    private fun dirSize(dir: File?): Long {
        if (dir == null || !dir.exists()) return 0L
        if (dir.isFile) return runCatching { dir.length() }.getOrDefault(0L).coerceAtLeast(0L)
        var total = 0L
        dir.listFiles().orEmpty().forEach { child ->
            total += dirSize(child)
        }
        return total
    }

    private fun deleteChildren(dir: File): Long {
        var freed = 0L
        dir.listFiles().orEmpty().forEach { child ->
            if (child.isDirectory) {
                freed += deleteChildren(child)
                runCatching { child.delete() }
            } else {
                val len = runCatching { child.length() }.getOrDefault(0L).coerceAtLeast(0L)
                if (runCatching { child.delete() }.getOrDefault(false)) {
                    freed += len
                }
            }
        }
        return freed
    }

    private fun measureUriSize(ctx: Context, uriStr: String): Long = runCatching {
        val uri = Uri.parse(uriStr)
        if (uri.scheme == "file" || uri.scheme.isNullOrEmpty()) {
            val path = uri.path ?: return@runCatching 0L
            return@runCatching File(path).takeIf { it.isFile }?.length()?.coerceAtLeast(0L) ?: 0L
        }
        val cr = ctx.contentResolver
        val afdLen = runCatching {
            cr.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        }.getOrDefault(-1L)
        if (afdLen >= 0L) return@runCatching afdLen

        cr.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.SIZE)
                if (idx >= 0 && !c.isNull(idx)) return@runCatching c.getLong(idx).coerceAtLeast(0L)
            }
        }
        0L
    }.getOrDefault(0L)
}
