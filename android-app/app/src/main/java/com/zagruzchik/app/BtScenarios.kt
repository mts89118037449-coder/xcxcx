package com.zagruzchik.app

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.materialswitch.MaterialSwitch
import org.json.JSONArray
import org.json.JSONObject

/**
 * Описание умного Bluetooth / Car Audio сценария для конкретного устройства вывода.
 */
data class BtScenario(
    val deviceName: String,
    val eqPreset: String = "Обычный",
    val autoPlay: Boolean = true,
    val launchAura: Boolean = false,
    val shuffle: Boolean = false,
)

/**
 * SoundAura — Умные Bluetooth / Car Audio сценарии.
 *
 * При подключении выбранного Bluetooth-устройства (наушников, колонки или магнитолы):
 * - применяет сохранённый пресет эквалайзера;
 * - при включённом авто-старте продолжает воспроизведение или запускает «Мою ауру» / библиотеку;
 * - опционально включает перемешивание;
 * - защищается от дублирующихся системных коллбеков в окне 4 секунд.
 */
object BtScenarios {

    private const val PREFS_NAME = "app"
    private const val KEY_SCENARIOS = "bt_scenarios_v1"
    internal const val DEBOUNCE_MS = 4_000L

    private const val CARD_BG = 0xCC131120.toInt()
    private const val CARD_STROKE = 0x388B5CF6
    private const val ACCENT_LAVENDER = 0xFFA78BFA.toInt()
    private const val TEXT_PRIMARY = 0xFFF4F4F5.toInt()
    private const val TEXT_MUTED = 0xFF9B97AC.toInt()
    private const val DANGER_COLOR = 0xFFF87171.toInt()

    private val main: Handler by lazy { Handler(Looper.getMainLooper()) }

    @Volatile private var lastDeviceKey: String? = null
    @Volatile private var lastTriggeredAtMs: Long = 0L

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // ---------------- Хранение и сериализация ----------------

    fun all(ctx: Context): List<BtScenario> =
        deserialize(prefs(ctx).getString(KEY_SCENARIOS, null))

    fun save(ctx: Context, s: BtScenario) {
        val cleanName = s.deviceName.trim()
        if (cleanName.isEmpty()) return
        val normalized = s.copy(deviceName = cleanName)
        val updated = all(ctx).toMutableList()
        val idx = updated.indexOfFirst { it.deviceName.equals(cleanName, ignoreCase = true) }
        if (idx >= 0) {
            updated[idx] = normalized
        } else {
            updated.add(normalized)
        }
        prefs(ctx).edit().putString(KEY_SCENARIOS, serialize(updated)).apply()
    }

    fun remove(ctx: Context, deviceName: String) {
        val cleanName = deviceName.trim()
        if (cleanName.isEmpty()) return
        val updated = all(ctx).filterNot { it.deviceName.equals(cleanName, ignoreCase = true) }
        prefs(ctx).edit().putString(KEY_SCENARIOS, serialize(updated)).apply()
    }

    fun forDevice(ctx: Context, deviceName: String): BtScenario? {
        val cleanName = deviceName.trim()
        if (cleanName.isEmpty()) return null
        return all(ctx).firstOrNull { it.deviceName.equals(cleanName, ignoreCase = true) }
    }

    fun serialize(list: List<BtScenario>): String {
        val arr = JSONArray()
        for (item in list) {
            val name = item.deviceName.trim()
            if (name.isEmpty()) continue
            val obj = JSONObject()
                .put("deviceName", name)
                .put("eqPreset", item.eqPreset)
                .put("autoPlay", item.autoPlay)
                .put("launchAura", item.launchAura)
                .put("shuffle", item.shuffle)
            arr.put(obj)
        }
        return arr.toString()
    }

    fun deserialize(raw: String?): List<BtScenario> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            val result = ArrayList<BtScenario>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val name = obj.optString("deviceName", "").trim()
                if (name.isEmpty()) continue
                result.add(
                    BtScenario(
                        deviceName = name,
                        eqPreset = obj.optString("eqPreset", "Обычный").ifBlank { "Обычный" },
                        autoPlay = obj.optBoolean("autoPlay", true),
                        launchAura = obj.optBoolean("launchAura", false),
                        shuffle = obj.optBoolean("shuffle", false),
                    ),
                )
            }
            result
        }.getOrDefault(emptyList())
    }

    internal fun summarize(s: BtScenario): String = buildList {
        add("EQ: ${s.eqPreset}")
        if (s.autoPlay) add("Авто-старт")
        if (s.launchAura) add("Моя аура")
        if (s.shuffle) add("Перемешивать")
    }.joinToString(" · ")

    internal fun isDebounced(
        prevDevice: String?,
        prevAtMs: Long,
        deviceName: String,
        nowMs: Long,
        windowMs: Long = DEBOUNCE_MS,
    ): Boolean {
        if (prevDevice.isNullOrBlank()) return false
        val same = prevDevice.equals(deviceName.trim(), ignoreCase = true)
        return same && (nowMs - prevAtMs) in 0 until windowMs
    }

    // ---------------- Реакция на подключение устройства ----------------

    fun onOutputDeviceConnected(ctx: Context, deviceName: String) {
        val cleanName = deviceName.trim()
        if (cleanName.isEmpty()) return

        val now = System.currentTimeMillis()
        synchronized(this) {
            if (isDebounced(lastDeviceKey, lastTriggeredAtMs, cleanName, now)) return
            lastDeviceKey = cleanName
            lastTriggeredAtMs = now
        }

        val appCtx = ctx.applicationContext ?: ctx
        val scenario = forDevice(appCtx, cleanName) ?: return

        runCatching {
            AudioFx.PRESETS.firstOrNull { it.name == scenario.eqPreset }
                ?.let { AudioFx.applyPreset(appCtx, it) }
        }

        AppLog.add("BT-СЦЕНАРИЙ «${scenario.deviceName}»: ${summarize(scenario)}")

        if (scenario.autoPlay) {
            main.post {
                runCatching { triggerPlayback(appCtx, scenario) }
            }
        }
    }

    private fun triggerPlayback(ctx: Context, s: BtScenario) {
        if (s.launchAura) {
            val favs = Library.favorites
            if (favs.isNotEmpty()) {
                val tracks = if (s.shuffle) favs.shuffled() else favs
                val items = tracks.map { Playback.QItem(it, Library.localFor(it), it.url) }
                Playback.playAura(ctx, items)
                if (s.shuffle) {
                    Playback.controller(ctx) { c -> c.shuffleModeEnabled = true }
                }
                return
            }
        }

        if (Playback.currentItem() != null) {
            Playback.controller(ctx) { c ->
                if (s.shuffle) c.shuffleModeEnabled = true
                if (!c.isPlaying) c.play()
            }
        } else {
            val favs = Library.favorites
            if (favs.isNotEmpty()) {
                val tracks = if (s.shuffle) favs.shuffled() else favs
                val items = tracks.map { Playback.QItem(it, Library.localFor(it), it.url) }
                Playback.playQueue(ctx, items, 0, openScreen = false)
                if (s.shuffle) {
                    Playback.controller(ctx) { c -> c.shuffleModeEnabled = true }
                }
            }
        }
    }

    // ---------------- Lavender-Glass BottomSheet UI ----------------

    fun showSheet(a: Activity, snack: (String) -> Unit) {
        if (a.isFinishing || a.isDestroyed) return

        val dlg = BottomSheetDialog(a)
        val accent = runCatching { AuraColors.c1(a) }.getOrDefault(Aura.VIOLET)
        val fontBold = ResourcesCompat.getFont(a, R.font.onest_bold)
        val fontSemi = ResourcesCompat.getFont(a, R.font.onest_semibold)
        val fontMed = ResourcesCompat.getFont(a, R.font.onest_medium)
        val fontReg = ResourcesCompat.getFont(a, R.font.onest_regular)

        val root = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(16), 0, a.dp(16), a.dp(20))
        }
        root.addView(glassDragHandle(a))

        val header = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(4), a.dp(2), a.dp(4), a.dp(12))
        }
        header.addView(TextView(a).apply {
            text = "Сценарии Bluetooth и авто"
            textSize = 20f
            setTextColor(TEXT_PRIMARY)
            if (fontBold != null) typeface = fontBold
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        header.addView(TextView(a).apply {
            text = "Автоматический пресет эквалайзера и старт музыки для каждого устройства"
            textSize = 13f
            setTextColor(TEXT_MUTED)
            if (fontReg != null) typeface = fontReg
            setPadding(0, a.dp(3), 0, 0)
        })
        root.addView(header)

        val contentBox = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
        }

        fun renderContent() {
            contentBox.removeAllViews()
            val currentDev = runCatching { AudioFx.currentOutputDevice(a) }.getOrDefault("Динамик")
            val existingForCurrent = forDevice(a, currentDev)

            // Карточка текущего подключённого устройства
            val currentCard = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(a.dp(14), a.dp(14), a.dp(14), a.dp(14))
                background = glassCardBg(a, highlighted = true)
            }
            currentCard.addView(TextView(a).apply {
                text = "ПОДКЛЮЧЕНО СЕЙЧАС"
                textSize = 11f
                letterSpacing = 0.08f
                setTextColor(ACCENT_LAVENDER)
                if (fontSemi != null) typeface = fontSemi
            })
            currentCard.addView(TextView(a).apply {
                text = currentDev
                textSize = 17f
                setTextColor(TEXT_PRIMARY)
                if (fontBold != null) typeface = fontBold
                setPadding(0, a.dp(4), 0, a.dp(4))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            if (existingForCurrent != null) {
                currentCard.addView(TextView(a).apply {
                    text = summarize(existingForCurrent)
                    textSize = 12.5f
                    setTextColor(TEXT_MUTED)
                    if (fontReg != null) typeface = fontReg
                    setPadding(0, 0, 0, a.dp(10))
                })
            } else {
                currentCard.addView(TextView(a).apply {
                    text = "Сценарий ещё не настроен для этого устройства"
                    textSize = 12.5f
                    setTextColor(TEXT_MUTED)
                    if (fontReg != null) typeface = fontReg
                    setPadding(0, 0, 0, a.dp(10))
                })
            }

            val setupBtn = TextView(a).apply {
                text = if (existingForCurrent != null) {
                    "Изменить для «$currentDev»"
                } else {
                    "Настроить для «$currentDev»"
                }
                textSize = 14f
                setTextColor(Color.WHITE)
                if (fontSemi != null) typeface = fontSemi
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(a.dp(14), a.dp(11), a.dp(14), a.dp(11))
                background = GradientDrawable().apply {
                    cornerRadius = a.dp(14).toFloat()
                    setColor(ColorUtils.setAlphaComponent(accent, 210))
                    setStroke(a.dp(1).coerceAtLeast(1), ColorUtils.setAlphaComponent(ACCENT_LAVENDER, 140))
                }
                setOnClickListener {
                    val initial = existingForCurrent ?: BtScenario(
                        deviceName = currentDev,
                        eqPreset = runCatching { AudioFx.preset(a) }.getOrDefault("Обычный")
                            .takeIf { name -> AudioFx.PRESETS.any { it.name == name } } ?: "Обычный",
                    )
                    showEditorSheet(a, initial, isExisting = existingForCurrent != null) { saved, deleted ->
                        if (deleted) {
                            remove(a, currentDev)
                            snack("Сценарий для «$currentDev» удалён")
                        } else if (saved != null) {
                            save(a, saved)
                            snack("Сценарий сохранён для «${saved.deviceName}»")
                        }
                        renderContent()
                    }
                }
            }
            currentCard.addView(
                setupBtn,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
            contentBox.addView(
                currentCard,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    bottomMargin = a.dp(14)
                },
            )

            // Заголовок списка сохранённых сценариев
            val savedList = all(a)
            contentBox.addView(TextView(a).apply {
                text = "СОХРАНЁННЫЕ СЦЕНАРИИ (${savedList.size})"
                textSize = 11.5f
                letterSpacing = 0.06f
                setTextColor(TEXT_MUTED)
                if (fontSemi != null) typeface = fontSemi
                setPadding(a.dp(4), a.dp(2), a.dp(4), a.dp(8))
            })

            if (savedList.isEmpty()) {
                contentBox.addView(TextView(a).apply {
                    text = "Пока нет сохранённых устройств. Подключите наушники или магнитолу и нажмите «Настроить» выше."
                    textSize = 13f
                    setTextColor(TEXT_MUTED)
                    if (fontReg != null) typeface = fontReg
                    setPadding(a.dp(14), a.dp(14), a.dp(14), a.dp(14))
                    background = glassCardBg(a, highlighted = false)
                })
            } else {
                savedList.forEach { sc ->
                    val rowCard = LinearLayout(a).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(a.dp(14), a.dp(12), a.dp(10), a.dp(12))
                        background = glassCardBg(a, highlighted = false)
                        isClickable = true
                        isFocusable = true
                        setOnClickListener {
                            showEditorSheet(a, sc, isExisting = true) { saved, deleted ->
                                if (deleted) {
                                    remove(a, sc.deviceName)
                                    snack("Сценарий для «${sc.deviceName}» удалён")
                                } else if (saved != null) {
                                    save(a, saved)
                                    snack("Сценарий обновлён для «${saved.deviceName}»")
                                }
                                renderContent()
                            }
                        }
                    }

                    val infoCol = LinearLayout(a).apply {
                        orientation = LinearLayout.VERTICAL
                    }
                    infoCol.addView(TextView(a).apply {
                        text = sc.deviceName
                        textSize = 15.5f
                        setTextColor(TEXT_PRIMARY)
                        if (fontSemi != null) typeface = fontSemi
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    })
                    infoCol.addView(TextView(a).apply {
                        text = summarize(sc)
                        textSize = 12.5f
                        setTextColor(ACCENT_LAVENDER)
                        if (fontMed != null) typeface = fontMed
                        setPadding(0, a.dp(3), 0, 0)
                        maxLines = 2
                        ellipsize = TextUtils.TruncateAt.END
                    })
                    rowCard.addView(
                        infoCol,
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                    )

                    val delBtn = TextView(a).apply {
                        text = "Удалить"
                        textSize = 12f
                        setTextColor(DANGER_COLOR)
                        if (fontMed != null) typeface = fontMed
                        setPadding(a.dp(10), a.dp(6), a.dp(10), a.dp(6))
                        background = GradientDrawable().apply {
                            cornerRadius = a.dp(10).toFloat()
                            setColor(0x1FF87171)
                            setStroke(a.dp(1).coerceAtLeast(1), 0x44F87171)
                        }
                        setOnClickListener {
                            remove(a, sc.deviceName)
                            snack("Сценарий «${sc.deviceName}» удалён")
                            renderContent()
                        }
                    }
                    rowCard.addView(
                        delBtn,
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply {
                            leftMargin = a.dp(10)
                        },
                    )

                    contentBox.addView(
                        rowCard,
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply {
                            bottomMargin = a.dp(8)
                        },
                    )
                }
            }
        }

        renderContent()

        val scroll = ScrollView(a).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(contentBox)
        }
        root.addView(
            scroll,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )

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

    private fun showEditorSheet(
        a: Activity,
        initial: BtScenario,
        isExisting: Boolean,
        onResult: (saved: BtScenario?, deleted: Boolean) -> Unit,
    ) {
        if (a.isFinishing || a.isDestroyed) return

        val dlg = BottomSheetDialog(a)
        val accent = runCatching { AuraColors.c1(a) }.getOrDefault(Aura.VIOLET)
        val fontBold = ResourcesCompat.getFont(a, R.font.onest_bold)
        val fontSemi = ResourcesCompat.getFont(a, R.font.onest_semibold)
        val fontMed = ResourcesCompat.getFont(a, R.font.onest_medium)
        val fontReg = ResourcesCompat.getFont(a, R.font.onest_regular)

        var selectedPreset = initial.eqPreset
        var autoPlay = initial.autoPlay
        var launchAura = initial.launchAura
        var shuffle = initial.shuffle

        val root = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(16), 0, a.dp(16), a.dp(20))
        }
        root.addView(glassDragHandle(a))

        root.addView(TextView(a).apply {
            text = initial.deviceName
            textSize = 19f
            setTextColor(TEXT_PRIMARY)
            if (fontBold != null) typeface = fontBold
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(a.dp(4), a.dp(2), a.dp(4), a.dp(2))
        })
        root.addView(TextView(a).apply {
            text = "Настройка действий при подключении устройства"
            textSize = 13f
            setTextColor(TEXT_MUTED)
            if (fontReg != null) typeface = fontReg
            setPadding(a.dp(4), 0, a.dp(4), a.dp(14))
        })

        // Выбор пресета эквалайзера
        val eqCard = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(14), a.dp(12), a.dp(14), a.dp(12))
            background = glassCardBg(a, highlighted = false)
        }
        val eqLabel = TextView(a).apply {
            text = "Пресет эквалайзера: $selectedPreset"
            textSize = 14f
            setTextColor(TEXT_PRIMARY)
            if (fontSemi != null) typeface = fontSemi
            setPadding(0, 0, 0, a.dp(10))
        }
        eqCard.addView(eqLabel)

        val chipRow = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val chipViews = ArrayList<Pair<String, TextView>>()

        fun updateChipStyles() {
            eqLabel.text = "Пресет эквалайзера: $selectedPreset"
            chipViews.forEach { (name, tv) ->
                val active = name == selectedPreset
                tv.setTextColor(if (active) Color.WHITE else 0xFFD4D0E2.toInt())
                tv.background = GradientDrawable().apply {
                    cornerRadius = a.dp(12).toFloat()
                    setColor(
                        if (active) ColorUtils.setAlphaComponent(accent, 190)
                        else 0x1AFFFFFF,
                    )
                    setStroke(
                        a.dp(1).coerceAtLeast(1),
                        if (active) ACCENT_LAVENDER else 0x26FFFFFF,
                    )
                }
            }
        }

        AudioFx.PRESETS.forEach { preset ->
            val chip = TextView(a).apply {
                text = preset.name
                textSize = 13f
                if (fontMed != null) typeface = fontMed
                setPadding(a.dp(12), a.dp(8), a.dp(12), a.dp(8))
                setOnClickListener {
                    selectedPreset = preset.name
                    updateChipStyles()
                }
            }
            chipViews.add(preset.name to chip)
            chipRow.addView(
                chip,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    rightMargin = a.dp(8)
                },
            )
        }
        updateChipStyles()

        eqCard.addView(
            HorizontalScrollView(a).apply {
                isHorizontalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER
                addView(chipRow)
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        root.addView(
            eqCard,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = a.dp(12)
            },
        )

        // Переключатели
        val togglesCard = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(14), a.dp(6), a.dp(14), a.dp(6))
            background = glassCardBg(a, highlighted = false)
        }

        fun addToggle(title: String, hint: String, checked: Boolean, onChange: (Boolean) -> Unit) {
            if (togglesCard.childCount > 0) {
                togglesCard.addView(
                    View(a).apply { setBackgroundColor(0x16FFFFFF) },
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        a.dp(1).coerceAtLeast(1),
                    ),
                )
            }
            val row = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, a.dp(10), 0, a.dp(10))
            }
            val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
            col.addView(TextView(a).apply {
                text = title
                textSize = 14.5f
                setTextColor(TEXT_PRIMARY)
                if (fontSemi != null) typeface = fontSemi
            })
            col.addView(TextView(a).apply {
                text = hint
                textSize = 12f
                setTextColor(TEXT_MUTED)
                if (fontReg != null) typeface = fontReg
                setPadding(0, a.dp(2), 0, 0)
            })
            row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

            val sw = MaterialSwitch(a).apply {
                isChecked = checked
                trackTintList = ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(ColorUtils.setAlphaComponent(accent, 190), 0x33FFFFFF),
                )
                thumbTintList = ColorStateList.valueOf(Color.WHITE)
                setOnCheckedChangeListener { _, isChecked -> onChange(isChecked) }
            }
            row.setOnClickListener { sw.toggle() }
            row.addView(
                sw,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    leftMargin = a.dp(10)
                },
            )
            togglesCard.addView(row)
        }

        addToggle(
            title = "Авто-старт музыки",
            hint = "Сразу продолжить трек или запустить очередь при подключении",
            checked = autoPlay,
        ) { autoPlay = it }

        addToggle(
            title = "Запускать «Мою ауру»",
            hint = "Включать бесконечный персональный поток вместо обычной паузы",
            checked = launchAura,
        ) { launchAura = it }

        addToggle(
            title = "Перемешивать",
            hint = "Включить случайный порядок воспроизведения",
            checked = shuffle,
        ) { shuffle = it }

        root.addView(
            togglesCard,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = a.dp(16)
            },
        )

        // Кнопки действий
        val saveBtn = TextView(a).apply {
            text = "Сохранить сценарий"
            textSize = 15f
            setTextColor(Color.WHITE)
            if (fontSemi != null) typeface = fontSemi
            gravity = Gravity.CENTER
            setPadding(a.dp(16), a.dp(13), a.dp(16), a.dp(13))
            background = GradientDrawable().apply {
                cornerRadius = a.dp(14).toFloat()
                setColor(ColorUtils.setAlphaComponent(accent, 225))
                setStroke(a.dp(1).coerceAtLeast(1), ColorUtils.setAlphaComponent(ACCENT_LAVENDER, 160))
            }
            setOnClickListener {
                val result = BtScenario(
                    deviceName = initial.deviceName.trim(),
                    eqPreset = selectedPreset,
                    autoPlay = autoPlay,
                    launchAura = launchAura,
                    shuffle = shuffle,
                )
                dlg.dismiss()
                onResult(result, false)
            }
        }
        root.addView(
            saveBtn,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )

        if (isExisting) {
            val delBtn = TextView(a).apply {
                text = "Удалить сценарий"
                textSize = 14f
                setTextColor(DANGER_COLOR)
                if (fontMed != null) typeface = fontMed
                gravity = Gravity.CENTER
                setPadding(a.dp(14), a.dp(11), a.dp(14), a.dp(11))
                background = GradientDrawable().apply {
                    cornerRadius = a.dp(14).toFloat()
                    setColor(0x18F87171)
                    setStroke(a.dp(1).coerceAtLeast(1), 0x40F87171)
                }
                setOnClickListener {
                    dlg.dismiss()
                    onResult(null, true)
                }
            }
            root.addView(
                delBtn,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    topMargin = a.dp(10)
                },
            )
        }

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

    private fun glassCardBg(a: Activity, highlighted: Boolean): GradientDrawable =
        GradientDrawable().apply {
            cornerRadius = a.dp(18).toFloat()
            setColor(CARD_BG)
            setStroke(
                a.dp(1).coerceAtLeast(1),
                if (highlighted) 0x66A78BFA else CARD_STROKE,
            )
        }
}
