package com.zagruzchik.app

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.isVisible
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.progressindicator.CircularProgressIndicator
import kotlin.concurrent.thread

/**
 * Текст песни снизу. Если у песни есть строки с временем — режим «Караоке»:
 * текущая строка подсвечивается и сама прокручивается, нажатие на строку — перемотка к ней.
 *
 * SoundAura 12.0:
 * - Синхронное караоке с переводом на русский (активная русская строка + оригинал снизу).
 * - Переключатель «В плеере: РУС / ОРИГ» для отображения перевода прямо в NowPlayingActivity.
 * - Быстрая кнопка «Минус (без вокала)» для режима караоке через [SoundModes.toggleVocalReduce].
 */
object LyricsSheet {
    fun show(act: Activity, t: Track, position: () -> Long, seek: (Long) -> Unit, onVisibilityChanged: () -> Unit) {
        val dlg = BottomSheetDialog(act)
        val pad = act.dp(20)
        val onSurface = 0xFFF4F4F5.toInt()
        val muted = 0xFFA8A4B8.toInt()
        val root = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, 0, pad, 0) }
        root.addView(glassDragHandle(act))
        val head = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val titles = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        titles.addView(TextView(act).apply {
            text = t.title; setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleLarge)
            setTextColor(onSurface)
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        })
        val sub = TextView(act).apply {
            text = t.artist; setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
            setTextColor(muted)
        }
        titles.addView(sub)
        head.addView(titles, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val karaoke = MaterialButton(act, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Караоке"; isCheckable = true; isVisible = false
            setTextColor(onSurface)
        }
        head.addView(karaoke)
        root.addView(head)

        // Панель действий в горизонтальном скролле: Перевод + В плеере РУС/ОРИГ + Минус + Цитата + Показ в плеере
        val actionScroll = HorizontalScrollView(act).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, act.dp(8), 0, act.dp(4))
        }
        val actionBar = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        fun stylePill(tv: TextView, active: Boolean) {
            tv.background = GradientDrawable().apply {
                cornerRadius = act.dp(14).toFloat()
                if (active) {
                    setColor(0x428B5CF6)
                    setStroke(act.dp(1), 0xCC9D7AFF.toInt())
                } else {
                    setColor(0x1CFFFFFF)
                    setStroke(act.dp(1), 0x22FFFFFF)
                }
            }
        }
        fun pillAction(label: String, active: Boolean = false): TextView = TextView(act).apply {
            text = label
            textSize = 12.5f
            setTextColor(Color.WHITE)
            typeface = ResourcesCompat.getFont(act, R.font.onest_medium)
            gravity = Gravity.CENTER
            setPadding(act.dp(12), act.dp(7), act.dp(12), act.dp(7))
            stylePill(this, active)
        }

        val translateBtn = pillAction("Перевести")
        val playerLangBtn = pillAction(
            if (LyricsTranslator.isEnabledInPlayer(act)) "В плеере: РУС" else "В плеере: ОРИГ",
            active = LyricsTranslator.isEnabledInPlayer(act),
        )
        val vocalBtn = pillAction("Минус (без вокала)", active = SoundModes.isVocalReduce())
        val quoteBtn = pillAction("Цитата")
        val toggleInPlayerBtn = pillAction(if (Settings.lyricsInPlayer(act)) "Скрыть в плеере" else "В плеере")

        toggleInPlayerBtn.setOnClickListener {
            val visible = Settings.lyricsInPlayer(act)
            Settings.setLyricsInPlayer(act, !visible)
            onVisibilityChanged()
            dlg.dismiss()
        }

        vocalBtn.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            val on = SoundModes.toggleVocalReduce(act)
            stylePill(vocalBtn, on)
            act.auraSnack(if (on) "Минус включён — вокал приглушён" else "Оригинальный звук")
        }

        val pillParams = { isFirst: Boolean ->
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                if (!isFirst) marginStart = act.dp(8)
            }
        }
        actionBar.addView(translateBtn, pillParams(true))
        actionBar.addView(playerLangBtn, pillParams(false))
        actionBar.addView(vocalBtn, pillParams(false))
        actionBar.addView(quoteBtn, pillParams(false))
        actionBar.addView(toggleInPlayerBtn, pillParams(false))
        actionScroll.addView(actionBar)
        root.addView(actionScroll)
        root.addView(glassDivider(act))

        val progress = CircularProgressIndicator(act).apply { isIndeterminate = true }
        root.addView(progress, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.CENTER_HORIZONTAL; topMargin = act.dp(40); bottomMargin = act.dp(40)
        })
        val scroll = ScrollView(act).apply { isVerticalScrollBarEnabled = false }
        val body = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(0, act.dp(14), 0, act.dp(40)) }
        scroll.addView(body)
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, act.resources.displayMetrics.heightPixels * 2 / 3))
        dlg.setContentView(root)
        dlg.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dlg.behavior.skipCollapsed = true

        val normal = 0x6EFFFFFF
        val active = Color.WHITE
        val subNormal = 0x4EFFFFFF
        val subActive = 0x99FFFFFF.toInt()

        var lineRows: List<View> = emptyList()
        var linePrimary: List<TextView> = emptyList()
        var lineSub: List<TextView?> = emptyList()
        var activeSynced: List<Lyrics.Line> = emptyList()
        var synced: List<Lyrics.Line> = emptyList()
        var translatedSynced: List<Lyrics.Line>? = null
        var plainText: String = ""
        var translatedText: String? = null
        var showingTranslated = false
        var lastActive = -1

        val ticker = object : Runnable {
            override fun run() {
                if (!dlg.isShowing) return
                if (karaoke.isChecked && activeSynced.isNotEmpty()) {
                    val pos = position() + 300
                    val i = activeSynced.indexOfLast { it.timeMs <= pos }
                    if (i != lastActive) {
                        linePrimary.getOrNull(lastActive)?.apply {
                            setTextColor(normal)
                            setTypeface(null, Typeface.NORMAL)
                            animate().scaleX(1f).scaleY(1f).setDuration(180L).start()
                        }
                        lineSub.getOrNull(lastActive)?.setTextColor(subNormal)

                        val row = lineRows.getOrNull(i)
                        val prim = linePrimary.getOrNull(i)
                        if (row != null && prim != null) {
                            prim.setTextColor(active)
                            prim.setTypeface(null, Typeface.BOLD)
                            prim.pivotX = 0f
                            prim.animate().scaleX(1.04f).scaleY(1.04f).setDuration(180L).start()
                            lineSub.getOrNull(i)?.setTextColor(subActive)
                            scroll.smoothScrollTo(0, (row.top - scroll.height / 3).coerceAtLeast(0))
                        }
                        lastActive = i
                    }
                }
                scroll.postDelayed(this, 220)
            }
        }

        fun showPlain(text: String) {
            body.removeAllViews()
            lineRows = emptyList()
            linePrimary = emptyList()
            lineSub = emptyList()
            activeSynced = emptyList()
            lastActive = -1
            body.addView(TextView(act).apply {
                this.text = text; setTextIsSelectable(true)
                setTextColor(onSurface)
                textSize = 17f
                setLineSpacing(0f, 1.32f)
            })
        }

        fun showSyncedOriginal() {
            body.removeAllViews()
            lastActive = -1
            activeSynced = synced
            val rows = ArrayList<View>(synced.size)
            val prims = ArrayList<TextView>(synced.size)
            val subs = ArrayList<TextView?>(synced.size)
            for (l in synced) {
                val tv = TextView(act).apply {
                    text = l.text.ifEmpty { "♪" }
                    textSize = 20f
                    setTextColor(normal)
                    setPadding(0, act.dp(8), 0, act.dp(8))
                    setOnClickListener { seek(l.timeMs) }
                }
                body.addView(tv)
                rows += tv
                prims += tv
                subs += null
            }
            lineRows = rows
            linePrimary = prims
            lineSub = subs
        }

        fun showSyncedTranslated(trLines: List<Lyrics.Line>) {
            body.removeAllViews()
            lastActive = -1
            activeSynced = trLines
            val rows = ArrayList<View>(trLines.size)
            val prims = ArrayList<TextView>(trLines.size)
            val subs = ArrayList<TextView?>(trLines.size)
            trLines.forEachIndexed { idx, l ->
                val origText = synced.getOrNull(idx)?.text.orEmpty().trim()
                val trText = l.text.ifEmpty { "♪" }
                val container = LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(0, act.dp(8), 0, act.dp(8))
                    setOnClickListener { seek(l.timeMs) }
                }
                val prim = TextView(act).apply {
                    text = trText
                    textSize = 20f
                    setTextColor(normal)
                }
                container.addView(prim)
                val subView = if (origText.isNotBlank() && !origText.equals(trText.trim(), ignoreCase = true)) {
                    TextView(act).apply {
                        text = origText
                        textSize = 13f
                        setTextColor(subNormal)
                        setPadding(0, act.dp(2), 0, 0)
                    }.also { container.addView(it) }
                } else {
                    null
                }
                body.addView(container)
                rows += container
                prims += prim
                subs += subView
            }
            lineRows = rows
            linePrimary = prims
            lineSub = subs
        }

        fun renderCurrentView() {
            if (showingTranslated) {
                val trSync = translatedSynced
                if (karaoke.isChecked && trSync != null && trSync.isNotEmpty()) {
                    showSyncedTranslated(trSync)
                } else {
                    val plain = translatedText
                        ?: trSync?.joinToString("\n") { it.text }
                        ?: plainText
                    showPlain(plain)
                }
            } else {
                if (karaoke.isChecked && synced.isNotEmpty()) showSyncedOriginal() else showPlain(plainText)
            }
        }

        playerLangBtn.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            val next = !LyricsTranslator.isEnabledInPlayer(act)
            LyricsTranslator.setEnabledInPlayer(act, next)
            playerLangBtn.text = if (next) "В плеере: РУС" else "В плеере: ОРИГ"
            stylePill(playerLangBtn, next)
            onVisibilityChanged()
            if (next && synced.isNotEmpty() && LyricsTranslator.cached(t) == null) {
                thread {
                    val tr = LyricsTranslator.translateSynced(t, synced)
                    act.runOnUiThread {
                        if (act.isFinishing || act.isDestroyed) return@runOnUiThread
                        if (tr != null) {
                            translatedSynced = tr
                            onVisibilityChanged()
                        }
                    }
                }
            }
        }

        translateBtn.setOnClickListener {
            if (plainText.isBlank() && synced.isEmpty()) return@setOnClickListener
            if (showingTranslated) {
                showingTranslated = false
                translateBtn.text = "Перевести"
                stylePill(translateBtn, false)
                renderCurrentView()
                return@setOnClickListener
            }

            if (synced.isNotEmpty()) {
                val cached = translatedSynced ?: LyricsTranslator.cached(t)?.takeIf { it.size == synced.size }
                if (cached != null) {
                    translatedSynced = cached
                    showingTranslated = true
                    translateBtn.text = "Оригинал"
                    stylePill(translateBtn, true)
                    renderCurrentView()
                    return@setOnClickListener
                }
                translateBtn.text = "Перевожу…"
                thread {
                    val tr = LyricsTranslator.translateSynced(t, synced)
                    act.runOnUiThread {
                        if (act.isFinishing || act.isDestroyed || !dlg.isShowing) return@runOnUiThread
                        if (!tr.isNullOrEmpty()) {
                            translatedSynced = tr
                            showingTranslated = true
                            translateBtn.text = "Оригинал"
                            stylePill(translateBtn, true)
                            renderCurrentView()
                            if (LyricsTranslator.isEnabledInPlayer(act)) onVisibilityChanged()
                        } else {
                            translateBtn.text = "Перевести"
                            stylePill(translateBtn, false)
                            act.auraSnack("Не удалось перевести текст")
                        }
                    }
                }
                return@setOnClickListener
            }

            translatedText?.let {
                showingTranslated = true
                translateBtn.text = "Оригинал"
                stylePill(translateBtn, true)
                renderCurrentView()
                return@setOnClickListener
            }
            translateBtn.text = "Перевожу…"
            thread {
                val tr = LyricsTranslator.translatePlain(plainText)
                act.runOnUiThread {
                    if (act.isFinishing || act.isDestroyed || !dlg.isShowing) return@runOnUiThread
                    if (!tr.isNullOrBlank()) {
                        translatedText = tr
                        showingTranslated = true
                        translateBtn.text = "Оригинал"
                        stylePill(translateBtn, true)
                        renderCurrentView()
                    } else {
                        translateBtn.text = "Перевести"
                        stylePill(translateBtn, false)
                        act.auraSnack("Не удалось перевести текст")
                    }
                }
            }
        }

        quoteBtn.setOnClickListener {
            val sourceLines = if (showingTranslated && !translatedSynced.isNullOrEmpty()) translatedSynced!! else synced
            val snippet = if (sourceLines.isNotEmpty()) {
                val start = lastActive.coerceAtLeast(0)
                sourceLines.drop(start).take(4).map { it.text }.filter { it.isNotBlank() }.joinToString("\n")
            } else {
                val srcPlain = if (showingTranslated && !translatedText.isNullOrBlank()) translatedText!! else plainText
                srcPlain.lines().filter { it.isNotBlank() }.take(4).joinToString("\n")
            }
            if (snippet.isBlank()) return@setOnClickListener
            runCatching {
                val file = renderQuoteCard(act, t, snippet)
                val uri = androidx.core.content.FileProvider.getUriForFile(act, act.packageName + ".files", file)
                val intent = android.content.Intent(android.content.Intent.ACTION_SEND)
                    .setType("image/png")
                    .putExtra(android.content.Intent.EXTRA_STREAM, uri)
                    .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                act.startActivity(android.content.Intent.createChooser(intent, "Поделиться цитатой"))
            }.onFailure { act.auraSnack("Не удалось создать карточку") }
        }

        dlg.makeGlassSheet(root) { scroll.post(ticker) }
        dlg.setOnDismissListener { scroll.removeCallbacks(ticker) }
        dlg.show()

        thread {
            val r = runCatching { Lyrics.find(t) }.getOrNull()
            act.runOnUiThread {
                if (act.isFinishing || act.isDestroyed || !dlg.isShowing) return@runOnUiThread
                progress.isVisible = false
                if (r == null) {
                    showPlain("Текст не нашёлся.")
                    return@runOnUiThread
                }
                sub.text = t.artist
                synced = r.synced
                plainText = r.text.ifBlank { synced.joinToString("\n") { it.text } }
                translatedSynced = LyricsTranslator.cached(t)?.takeIf { it.size == synced.size }
                karaoke.isVisible = synced.isNotEmpty()
                karaoke.addOnCheckedChangeListener { _, _ ->
                    renderCurrentView()
                }
                if (synced.isNotEmpty()) karaoke.isChecked = true else showPlain(plainText)
            }
        }
    }

    private fun renderQuoteCard(act: Activity, t: Track, quote: String): java.io.File {
        val w = 1080
        val h = 1350
        val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        val coverBmp = Images.cached(t.cover)
        val dom = coverBmp?.let { Images.dominant(it) } ?: 0xFF281845.toInt()
        val bg = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            shader = android.graphics.LinearGradient(
                0f, 0f, w.toFloat(), h.toFloat(),
                intArrayOf(dom, 0xFF100E1B.toInt(), 0xFF0A0912.toInt()), null, android.graphics.Shader.TileMode.CLAMP,
            )
        }
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bg)

        val cardPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = 0x26000000 }
        c.drawRoundRect(android.graphics.RectF(64f, 160f, w - 64f, 1180f), 44f, 44f, cardPaint)

        // Обложка и название трека
        if (coverBmp != null) {
            val dst = android.graphics.RectF(112f, 215f, 252f, 355f)
            val path = android.graphics.Path().apply { addRoundRect(dst, 24f, 24f, android.graphics.Path.Direction.CW) }
            c.save(); c.clipPath(path)
            c.drawBitmap(coverBmp, null, dst, android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
            c.restore()
        }
        val titleX = if (coverBmp != null) 284f else 112f
        val pTitle = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE; textSize = 44f; typeface = Typeface.DEFAULT_BOLD
        }
        val pArtist = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xB8FFFFFF.toInt(); textSize = 34f
        }
        c.drawText(t.title.take(28), titleX, 276f, pTitle)
        c.drawText(t.artist.take(32), titleX, 330f, pArtist)

        // Цитата (перенос строк)
        val pQuote = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE; textSize = 54f; typeface = Typeface.DEFAULT_BOLD
        }
        var y = 480f
        for (rawLine in quote.lines().take(5)) {
            val words = rawLine.trim().split(" ")
            var cur = ""
            for (word in words) {
                val cand = if (cur.isEmpty()) word else "$cur $word"
                if (pQuote.measureText(cand) > w - 224f && cur.isNotEmpty()) {
                    c.drawText(cur, 112f, y, pQuote); y += 74f; cur = word
                } else cur = cand
            }
            if (cur.isNotEmpty()) { c.drawText(cur, 112f, y, pQuote); y += 84f }
            if (y > 1060f) break
        }

        c.drawText(
            "SoundAura",
            112f,
            1130f,
            android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = 0x88FFFFFF.toInt(); textSize = 30f; typeface = Typeface.DEFAULT_BOLD
            },
        )
        val dir = java.io.File(act.cacheDir, "share/cards").apply { mkdirs() }
        val out = java.io.File(dir, "quote.png")
        out.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 95, it) }
        return out
    }
}
