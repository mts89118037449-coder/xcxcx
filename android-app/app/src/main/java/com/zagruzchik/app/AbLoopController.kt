package com.zagruzchik.app

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import androidx.media3.session.MediaController
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import java.util.Locale

/**
 * SoundAura 15.0 — Петля фрагмента A–B (A-B Loop).
 *
 * Позволяет зациклить выбранный участок текущего трека (припев, соло, фразу для разбора).
 * Автоматически привязывается к ключу трека и безопасно возвращает воспроизведение к [pointA],
 * когда позиция достигает [pointB].
 */
object AbLoopController {

    private const val MIN_LOOP_MS = 500L
    private const val SEEK_COOLDOWN_MS = 250L

    @Volatile
    var pointA: Long? = null
        private set

    @Volatile
    var pointB: Long? = null
        private set

    @Volatile
    var trackKey: String? = null
        private set

    @Volatile
    private var lastSeekAtMs: Long = 0L

    fun setA(key: String, posMs: Long) {
        val safePos = posMs.coerceAtLeast(0L)
        if (trackKey != key) {
            trackKey = key
            pointB = null
        }
        pointA = safePos
        val b = pointB
        if (b != null && b <= safePos + MIN_LOOP_MS) {
            pointB = null
        }
    }

    fun setB(key: String, posMs: Long) {
        val safePos = posMs.coerceAtLeast(0L)
        if (trackKey != key) {
            trackKey = key
            pointA = null
        }
        pointB = safePos
    }

    fun clear() {
        pointA = null
        pointB = null
        trackKey = null
        lastSeekAtMs = 0L
    }

    fun isActiveFor(key: String?): Boolean {
        if (key == null || trackKey != key) return false
        val a = pointA ?: return false
        val b = pointB ?: return false
        return b > a + MIN_LOOP_MS
    }

    fun statusLabel(key: String?): String? {
        if (key == null || trackKey != key) return null
        val a = pointA
        val b = pointB
        return when {
            a != null && b != null && b > a + MIN_LOOP_MS -> "A–B ${formatTime(a)}–${formatTime(b)}"
            a != null -> "A ${formatTime(a)} → …"
            b != null -> "… → B ${formatTime(b)}"
            else -> null
        }
    }

    internal fun shouldLoopBack(posMs: Long, a: Long?, b: Long?): Boolean =
        a != null && b != null && b > a + MIN_LOOP_MS && posMs >= b

    internal fun formatTime(ms: Long): String {
        val totalSec = ms.coerceAtLeast(0L) / 1000L
        val m = totalSec / 60L
        val s = totalSec % 60L
        return String.format(Locale.US, "%d:%02d", m, s)
    }

    fun checkAndLoop(c: MediaController, currentKey: String?) {
        if (currentKey == null || trackKey != currentKey) return
        val a = pointA
        val b = pointB
        val pos = Playback.position(c)
        if (!shouldLoopBack(pos, a, b)) return

        val now = SystemClock.uptimeMillis()
        if (now - lastSeekAtMs < SEEK_COOLDOWN_MS) return
        lastSeekAtMs = now
        Playback.seek(c, a!!)
    }

    fun showSheet(
        a: Activity,
        track: Track,
        currentPosMs: Long,
        snack: (String) -> Unit,
    ) {
        if (a.isFinishing || a.isDestroyed) return

        val key = Library.key(track)
        val safePos = currentPosMs.coerceAtLeast(0L)
        val formattedNow = formatTime(safePos)

        val dlg = BottomSheetDialog(a)
        val onSurface = 0xFFF4F4F5.toInt()
        val muted = 0xFFA8A4B8.toInt()
        val accent = runCatching { AuraColors.c1(a) }.getOrDefault(Aura.VIOLET)
        val accentPink = runCatching { AuraColors.c2(a) }.getOrDefault(Aura.PINK)
        val fontBold = ResourcesCompat.getFont(a, R.font.onest_bold)
        val fontSemi = ResourcesCompat.getFont(a, R.font.onest_semibold)
        val fontMed = ResourcesCompat.getFont(a, R.font.onest_medium)
        val fontReg = ResourcesCompat.getFont(a, R.font.onest_regular)

        val root = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(16), 0, a.dp(16), a.dp(20))
        }
        root.addView(glassDragHandle(a))

        // Header
        val header = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(a.dp(4), 0, a.dp(4), a.dp(10))
        }
        val titleCol = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(a).apply {
            text = "Петля A–B"
            textSize = 18f
            setTextColor(onSurface)
            if (fontBold != null) typeface = fontBold
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        titleCol.addView(TextView(a).apply {
            text = track.title.ifBlank { "Текущий трек" }
            textSize = 13f
            setTextColor(muted)
            if (fontReg != null) typeface = fontReg
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = a.dp(2)
        })
        header.addView(titleCol)

        header.addView(TextView(a).apply {
            text = formattedNow
            textSize = 12.5f
            setTextColor(Color.WHITE)
            if (fontSemi != null) typeface = fontSemi
            setPadding(a.dp(10), a.dp(5), a.dp(10), a.dp(5))
            background = GradientDrawable().apply {
                cornerRadius = a.dp(Ui.RADIUS_M).toFloat()
                setColor(ColorUtils.setAlphaComponent(accent, 0x45))
                setStroke(a.dp(1), ColorUtils.setAlphaComponent(accent, 0xCC))
            }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            leftMargin = a.dp(10)
        })
        root.addView(header)
        root.addView(glassDivider(a))

        // Current A–B status card
        val statusText = TextView(a).apply {
            textSize = 14f
            setTextColor(onSurface)
            if (fontMed != null) typeface = fontMed
            gravity = Gravity.CENTER
            setPadding(a.dp(14), a.dp(12), a.dp(14), a.dp(12))
            background = GradientDrawable().apply {
                cornerRadius = a.dp(16).toFloat()
                setColor(0x14FFFFFF)
                setStroke(a.dp(1), 0x24FFFFFF)
            }
        }
        root.addView(statusText, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply {
            topMargin = a.dp(12)
        })

        // Row with "Точка A" and "Точка B"
        val abRow = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        fun makeActionButton(
            label: String,
            tint: Int,
            onClick: (View) -> Unit,
        ): TextView = TextView(a).apply {
            text = label
            textSize = 14f
            setTextColor(Color.WHITE)
            if (fontSemi != null) typeface = fontSemi
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(a.dp(12), a.dp(13), a.dp(12), a.dp(13))
            isClickable = true
            isFocusable = true
            background = GradientDrawable().apply {
                cornerRadius = a.dp(Ui.RADIUS_L).toFloat()
                setColor(ColorUtils.setAlphaComponent(tint, 0x3D))
                setStroke(a.dp(1), ColorUtils.setAlphaComponent(tint, 0xCC))
            }
            setOnClickListener { v ->
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                onClick(v)
            }
        }

        val resetBtn = TextView(a).apply {
            text = "Сбросить петлю A–B"
            textSize = 14f
            setTextColor(0xFFFF8AA8.toInt())
            if (fontSemi != null) typeface = fontSemi
            gravity = Gravity.CENTER
            setPadding(a.dp(14), a.dp(12), a.dp(14), a.dp(12))
            isClickable = true
            isFocusable = true
            background = GradientDrawable().apply {
                cornerRadius = a.dp(Ui.RADIUS_L).toFloat()
                setColor(0x1EFF4F7B)
                setStroke(a.dp(1), 0x55FF4F7B)
            }
        }

        fun refreshStatus() {
            val label = statusLabel(key)
            statusText.text = when {
                isActiveFor(key) -> "Активна петля: $label"
                label != null -> "Задано: $label (выберите вторую точку)"
                else -> "Петля не задана · текущая позиция $formattedNow"
            }
            val hasAny = trackKey == key && (pointA != null || pointB != null)
            resetBtn.alpha = if (hasAny) 1f else 0.45f
            resetBtn.isEnabled = hasAny
        }

        val btnA = makeActionButton("Точка A ($formattedNow)", accent) {
            setA(key, safePos)
            refreshStatus()
            snack("Точка A установлена на $formattedNow")
        }
        val btnB = makeActionButton("Точка B ($formattedNow)", accentPink) {
            val curA = if (trackKey == key) pointA else null
            if (curA != null && safePos <= curA + MIN_LOOP_MS) {
                snack("Точка B должна быть позже точки A (${formatTime(curA)})")
                return@makeActionButton
            }
            if (curA == null) {
                setA(key, 0L)
            }
            setB(key, safePos)
            refreshStatus()
            val lbl = statusLabel(key) ?: "A–B"
            snack("Петля включена: $lbl")
        }

        abRow.addView(btnA, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        abRow.addView(btnB, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            leftMargin = a.dp(10)
        })
        root.addView(abRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply {
            topMargin = a.dp(12)
        })

        resetBtn.setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            clear()
            refreshStatus()
            snack("Петля A–B сброшена")
            dlg.dismiss()
        }
        root.addView(resetBtn, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply {
            topMargin = a.dp(10)
        })

        refreshStatus()

        dlg.setContentView(root)
        dlg.makeGlassSheet(root) {
            val sheet = dlg.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            if (sheet != null) {
                BottomSheetBehavior.from(sheet).apply {
                    skipCollapsed = true
                    state = BottomSheetBehavior.STATE_EXPANDED
                }
            }
        }
        dlg.show()
    }
}
