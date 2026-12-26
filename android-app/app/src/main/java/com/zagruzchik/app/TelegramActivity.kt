package com.zagruzchik.app

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.res.ResourcesCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import kotlin.concurrent.thread

/** Подключение Telegram как источника музыки: ключи приложения → номер → код → (пароль) → готово. */
class TelegramActivity : AppCompatActivity() {
    private lateinit var box: LinearLayout
    private val onSurface by lazy { MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface, Color.WHITE) }
    private val muted by lazy { MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY) }
    private val listener: () -> Unit = { render() }
    private var shown: Telegram.State? = null
    private var shownError: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            runCatching {
                overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, android.R.anim.fade_in, android.R.anim.fade_out)
                overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, android.R.anim.fade_in, android.R.anim.fade_out)
            }
        } else {
            @Suppress("DEPRECATION")
            runCatching { overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out) }
        }
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(32)) }
        AuraDesign.applySystemBarsPadding(root, applyTop = true, applyBottom = false)
        root.addView(ImageButton(this).apply {
            setImageResource(R.drawable.ic_arrow_back); setColorFilter(AuraDesign.TEXT_PRIMARY)
            setBackgroundResource(R.drawable.bg_glass_circle)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
            contentDescription = "Назад"; setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        root.addView(TextView(this).apply {
            text = "Музыка\nиз Telegram"; textSize = 26f; setTextColor(AuraDesign.TEXT_PRIMARY); typeface = ResourcesCompat.getFont(this@TelegramActivity, R.font.onest_bold)
            letterSpacing = -0.02f
            setPadding(0, dp(16), 0, dp(10)); setLineSpacing(0f, 1.08f)
        })
        box = AuraDesign.groupContainer(this).apply {
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }
        val publicGroup = AuraDesign.groupContainer(this).apply {
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }
        val publicLink = EditText(this).apply {
            hint = "https://t.me/канал/123"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine()
        }.also { it.auraField() }
        publicGroup.addView(TextView(this).apply {
            text = "Публичный пост"
            textSize = 16f
            typeface = ResourcesCompat.getFont(this@TelegramActivity, R.font.onest_semibold)
            setTextColor(AuraDesign.TEXT_PRIMARY)
            setPadding(0, 0, 0, dp(8))
        })
        publicGroup.addView(publicLink, LinearLayout.LayoutParams(-1, -2))
        publicGroup.addView(AuraDesign.primaryButton(this, "Слушать без входа", R.drawable.ic_play_arrow) {
            val url = publicLink.text.toString().trim()
            if (PublicTelegram.canonical(url) == null) publicLink.error = "Введите ссылку на публичный пост с аудио"
            else Playback.playLink(this@TelegramActivity, url, null)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        root.addView(publicGroup, LinearLayout.LayoutParams(-1, -2))
        root.addView(AuraDesign.groupLabel(this, "Поиск через аккаунт"))
        root.addView(box, LinearLayout.LayoutParams(-1, -2))
        setContentView(ScrollView(this).apply {
            setBackgroundColor(if (AmoledTheme.isEnabled(this@TelegramActivity)) Color.BLACK else AuraDesign.BG_DEEP)
            addView(root)
        })
        Telegram.start(this)
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        runCatching { overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out) }
    }

    override fun onResume() { super.onResume(); Telegram.listen(listener); shown = null; render() }
    override fun onPause() { Telegram.unlisten(listener); super.onPause() }

    private fun text(s: String, size: Float = 14f, color: Int = muted) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color); setLineSpacing(0f, 1.25f); setPadding(0, dp(8), 0, dp(4)); setTextIsSelectable(false)
    }.also { box.addView(it) }

    private fun field(hint: String, type: Int, value: String = "") = EditText(this).apply {
        this.hint = hint; inputType = type; setSingleLine(); setText(value)
    }.also {
        it.auraField()
        box.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
    }

    private fun button(label: String, primary: Boolean = true, click: () -> Unit) = (if (primary) MaterialButton(this) else
        MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle)).apply {
        text = label; if (primary) Aura.primaryButton(this); insetTop = 0; insetBottom = 0; setOnClickListener { click() }
    }.also { box.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)).apply { topMargin = dp(12) }) }

    private fun render() {
        val st = if (!Telegram.hasKeys(this)) Telegram.State.NO_KEYS else Telegram.state
        // Тот же шаг и та же ошибка — не перерисовываем (иначе стирается то, что человек печатает).
        if (st == shown && Telegram.error == shownError && st != Telegram.State.READY) return
        shown = st; shownError = Telegram.error
        box.removeAllViews()
        when (st) {
            Telegram.State.NO_KEYS -> {
                text("SoundAura ищет музыку в Telegram так же, как само приложение Telegram — через его встроенный поиск музыки. Для этого нужно войти в свой аккаунт.")
                text("Шаг 1 из 3. Ключи приложения", 16f, onSurface)
                text("Telegram выдаёт их бесплатно каждому: откройте my.telegram.org → войдите по номеру → «API development tools» → создайте приложение (название любое). Скопируйте оттуда api_id и api_hash.")
                button("Открыть my.telegram.org", primary = false) { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://my.telegram.org/apps"))) }
                val id = field("api_id (число)", InputType.TYPE_CLASS_NUMBER)
                val hash = field("api_hash (32 символа)", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
                button("Дальше") {
                    val n = id.text.toString().trim().toIntOrNull()
                    val h = hash.text.toString().trim()
                    if (n == null || n <= 0 || h.length < 16) toast("Проверьте api_id и api_hash") else Telegram.setKeys(this, n, h)
                }
            }
            Telegram.State.STARTING -> text("Подключаюсь к Telegram…", 16f, onSurface)
            Telegram.State.PHONE -> {
                text("Шаг 2 из 3. Номер телефона", 16f, onSurface)
                text("Номер вашего аккаунта Telegram, в международном виде.")
                val phone = field("+7 900 000-00-00", InputType.TYPE_CLASS_PHONE)
                button("Получить код") { Telegram.sendPhone(phone.text.toString()) }
                button("Другие ключи приложения", primary = false) { Telegram.logout(forgetKeys = true) }
            }
            Telegram.State.CODE -> {
                text("Шаг 3 из 3. Код", 16f, onSurface)
                text(Telegram.hint)
                val code = field("Код", InputType.TYPE_CLASS_NUMBER)
                button("Войти") { Telegram.sendCode(code.text.toString()) }
            }
            Telegram.State.PASSWORD -> {
                text("Облачный пароль", 16f, onSurface)
                text(Telegram.hint)
                val pw = field("Пароль", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
                button("Войти") { Telegram.sendPassword(pw.text.toString()) }
            }
            Telegram.State.READY -> {
                text("Подключено" + if (Telegram.me.isNotBlank()) ": ${Telegram.me}" else "", 18f, onSurface)
                text("Telegram теперь один из источников: если песня там есть, она включится оттуда. В плеере будет подпись «Telegram · MP3 320» (формат и качество файла).")
                val q = field("Проверка: исполнитель и название", InputType.TYPE_CLASS_TEXT)
                val out = TextView(this).apply { textSize = 13f; setTextColor(muted); setPadding(0, dp(8), 0, 0); setLineSpacing(0f, 1.25f) }
                button("Найти", primary = false) {
                    val query = q.text.toString().trim()
                    if (query.isEmpty()) return@button
                    out.text = "Ищу…"
                    thread {
                        val r = runCatching { Telegram.search(query) }
                        runOnUiThread {
                            out.text = r.fold({ l ->
                                if (l.isEmpty()) "Ничего не нашлось" else l.take(8).joinToString("\n") { "${it.artist} — ${it.title} · ${it.durationSec / 60}:${"%02d".format(it.durationSec % 60)} · ${it.format} ${it.kbps}" }
                            }, { e -> (e as? UserError)?.message ?: "Ошибка: ${e.message}" })
                        }
                    }
                }
                box.addView(out)
                button("Выйти из Telegram", primary = false) { Telegram.logout(forgetKeys = false) }
                button("Выйти и стереть ключи", primary = false) { Telegram.logout(forgetKeys = true) }
            }
            Telegram.State.ERROR -> {
                text("Не получилось", 16f, onSurface)
                button("Ввести ключи заново") { Telegram.logout(forgetKeys = true) }
            }
        }
        Telegram.error?.let { text(it, 14f, 0xFFFF6B8A.toInt()) }
    }

    private fun toast(s: String) = auraSnack(s)

    companion object {
        fun open(ctx: Context) {
            ctx.startActivity(Intent(ctx, TelegramActivity::class.java))
            (ctx as? android.app.Activity)?.let {
                @Suppress("DEPRECATION")
                runCatching { it.overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out) }
            }
        }
    }

    @Suppress("unused") private fun g() = Gravity.CENTER
}
