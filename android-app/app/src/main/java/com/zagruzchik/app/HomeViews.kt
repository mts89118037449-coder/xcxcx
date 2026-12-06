package com.zagruzchik.app

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.imageview.ShapeableImageView
import com.google.android.material.shape.ShapeAppearanceModel
import kotlin.concurrent.thread

/** Главная SoundAura: «Аура дня» и плитки разделов (вместо длинных списков). */
object HomeViews {

    private fun text(a: Activity, s: String, sizeSp: Float, bold: Boolean, color: Int) = TextView(a).apply {
        text = s; textSize = sizeSp; setTextColor(color)
        typeface = androidx.core.content.res.ResourcesCompat.getFont(a, if (bold) R.font.onest_semibold else R.font.onest_medium)
    }

    /** Большая карточка «Аура дня»: бесконечный адаптивный поток по вашему вкусу. */
    fun hero(a: Activity, subtitle: String, onPlay: () -> Unit): View {
        val card = FrameLayout(a).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF171326.toInt(), 0xFF1F1636.toInt(), 0xFF28142C.toInt())
            ).apply {
                cornerRadius = a.dp(24).toFloat()
                setStroke(a.dp(1), 0x24FFFFFF)
            }
            clipToOutline = true
            elevation = a.dp(6).toFloat()
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, a.dp(182)).apply { bottomMargin = a.dp(14) }
        }
        card.addView(ImageView(a).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setImageResource(R.drawable.aura_daily)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, FrameLayout.LayoutParams(-1, -1))
        card.addView(View(a).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xEB0A0714.toInt(), 0x880A0714.toInt(), 0x180A0714))
        }, FrameLayout.LayoutParams(-1, -1))
        val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(a.dp(20), a.dp(18), a.dp(20), a.dp(18)) }
        col.addView(text(a, "БЕСКОНЕЧНЫЙ ПОТОК", 10f, true, 0xFFD9C4FF.toInt()).apply {
            letterSpacing = 0.08f
            background = GradientDrawable().apply {
                cornerRadius = a.dp(10).toFloat()
                setColor(0x28FFFFFF)
            }
            setPadding(a.dp(9), a.dp(4), a.dp(9), a.dp(4))
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        col.addView(text(a, "Аура дня", 27f, true, Color.WHITE).apply { letterSpacing = -0.025f; setPadding(0, a.dp(8), 0, 0) })
        col.addView(text(a, subtitle, 13f, false, 0xC8FFFFFF.toInt()).apply {
            maxWidth = a.dp(250); setPadding(0, a.dp(3), 0, 0); maxLines = 2
        })
        col.addView(View(a), LinearLayout.LayoutParams(1, 0, 1f))
        val actionsRow = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val cta = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = a.dp(22).toFloat()
                setColor(Color.WHITE)
            }
            elevation = a.dp(4).toFloat()
            setPadding(a.dp(14), a.dp(9), a.dp(18), a.dp(9))
            contentDescription = "Слушать «Ауру дня»"
            addView(ImageView(a).apply {
                setImageResource(R.drawable.ic_play_arrow)
                setColorFilter(0xFF111118.toInt())
            }, LinearLayout.LayoutParams(a.dp(20), a.dp(20)))
            addView(text(a, "Слушать", 14f, true, 0xFF111118.toInt()).apply { setPadding(a.dp(6), 0, 0, 0) })
            setOnClickListener { onPlay() }
        }
        val tuneBtn = text(a, AuraTuner.current.summary(), 13f, true, Color.WHITE).apply {
            background = GradientDrawable().apply {
                cornerRadius = a.dp(22).toFloat()
                setColor(0x30FFFFFF)
                setStroke(a.dp(1), 0x38FFFFFF)
            }
            setPadding(a.dp(14), a.dp(9), a.dp(14), a.dp(9))
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setOnClickListener {
                AuraTuner.show(a, { msg -> a.auraSnack(msg) }) {
                    text = AuraTuner.current.summary()
                }
            }
        }
        actionsRow.addView(cta, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        actionsRow.addView(tuneBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = a.dp(10)
        })
        col.addView(actionsRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        card.addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        card.setOnClickListener { onPlay() }
        return card
    }

    /** Плитка раздела: заголовок, подпись, обложки-превью, необязательная плашка («3 новых»). */
    fun tile(
        a: Activity,
        title: String,
        sub: String,
        covers: List<String?>,
        badge: String?,
        foot: String?,
        tall: Boolean,
        accentColor: Int = 0x246A3DF0,
        onClick: () -> Unit,
    ): View {
        val onSurface = com.google.android.material.color.MaterialColors.getColor(a, com.google.android.material.R.attr.colorOnSurface, Color.WHITE)
        val muted = com.google.android.material.color.MaterialColors.getColor(a, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY)
        val v = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(accentColor, 0xDC131320.toInt(), 0xEA0E0E17.toInt())
            ).apply {
                cornerRadius = a.dp(20).toFloat()
                setStroke(a.dp(1), 0x1AFFFFFF)
            }
            setPadding(a.dp(15), a.dp(13), a.dp(15), a.dp(13))
            isClickable = true; isFocusable = true
            setOnClickListener { onClick() }
        }
        val head = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.TOP }
        head.addView(text(a, title, if (tall) 16f else 15f, true, onSurface).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (badge != null) head.addView(text(a, badge, 11f, true, Color.WHITE).apply {
            background = AuraColors.drawable(a, a.dp(11).toFloat(), GradientDrawable.Orientation.LEFT_RIGHT)
            setPadding(a.dp(8), a.dp(3), a.dp(8), a.dp(3))
        })
        v.addView(head)
        v.addView(text(a, sub, 13f, false, muted).apply { setPadding(0, a.dp(3), 0, 0); maxLines = if (tall) 1 else 2; ellipsize = android.text.TextUtils.TruncateAt.END })
        if (tall) {
            v.addView(View(a), LinearLayout.LayoutParams(1, 0, 1f))
            val strip = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
            covers.take(3).forEachIndexed { i, url ->
                val img = ShapeableImageView(a).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    shapeAppearanceModel = ShapeAppearanceModel.builder().setAllCornerSizes(a.dp(12).toFloat()).build()
                    strokeColor = android.content.res.ColorStateList.valueOf(0xFF141420.toInt())
                    strokeWidth = a.dp(2).toFloat()
                    setPadding(a.dp(1), a.dp(1), a.dp(1), a.dp(1))
                    elevation = (3 - i).toFloat()
                }
                Images.into(img, url, R.drawable.ph_cover)
                strip.addView(img, LinearLayout.LayoutParams(a.dp(52), a.dp(52)).apply { if (i > 0) leftMargin = -a.dp(16) })
            }
            v.addView(strip)
            if (foot != null) v.addView(text(a, foot, 13f, true, onSurface).apply { setPadding(0, a.dp(8), 0, 0); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        } else {
            v.addView(View(a), LinearLayout.LayoutParams(1, 0, 1f))
        }
        return v
    }

    fun mixCover(a: Activity, mode: PersonalMixes.Mode, onClick: () -> Unit): View {
        val card = FrameLayout(a).apply {
            background = GradientDrawable().apply {
                cornerRadius = a.dp(18).toFloat()
                setColor(0xFF201A2F.toInt())
            }
            clipToOutline = true
            foreground = a.getDrawable(R.drawable.bg_mix_focus)
            isFocusable = true
            setOnClickListener { onClick() }
        }
        card.addView(ImageView(a).apply {
            setImageResource(mode.artwork)
            scaleType = ImageView.ScaleType.CENTER_CROP
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, FrameLayout.LayoutParams(-1, -1))
        card.addView(View(a).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(0x30000000, 0x80000000.toInt(), 0xF0000000.toInt()))
        }, FrameLayout.LayoutParams(-1, -1))
        val labels = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(14), a.dp(10), a.dp(14), a.dp(12))
            addView(text(a, mode.title, 17f, true, Color.WHITE).apply {
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            addView(text(a, mode.description, 12f, false, 0xF5FFFFFF.toInt()).apply {
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(0, a.dp(4), 0, 0)
            })
        }
        card.addView(labels, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        return card
    }

    /** Сетка 2×N плиток. */
    fun grid(a: Activity, rows: List<Pair<View, View>>, heightsDp: List<Int>): View {
        val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        rows.forEachIndexed { i, (l, r) ->
            val row = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(l, LinearLayout.LayoutParams(0, a.dp(heightsDp[i]), 1f).apply { rightMargin = a.dp(6) })
            row.addView(r, LinearLayout.LayoutParams(0, a.dp(heightsDp[i]), 1f).apply { leftMargin = a.dp(6) })
            col.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = a.dp(12) })
        }
        return col
    }

    /**
     * «Аура дня»: каждое нажатие — новая подборка (радио любимых исполнителей + новые песни по вашим тегам), а не перемешанная
     * прошлая. Следующая готовится заранее, сразу после нажатия, — поэтому играет мгновенно.
     */
    @Volatile private var auraLaunching = false

    fun playAura(a: androidx.activity.ComponentActivity) {
        if (auraLaunching) return
        auraLaunching = true
        val overlay = AuraOverlay.show(a)
        thread {
            try {
                val proposed = runCatching {
                    AuraDay.build(a.applicationContext) { msg ->
                        a.runOnUiThread { if (!overlay.cancelled && !a.isFinishing && !a.isDestroyed) overlay.say(msg) }
                    }
                }.getOrDefault(emptyList())
                val mixed = if (proposed.size >= 2) proposed else {
                    (proposed + Library.downloaded().map { it.first }.shuffled() + Library.favorites.shuffled())
                        .distinctBy { Library.key(it) }.take(30)
                }
                val session = AuraSession(Taste.favoriteArtists(4))
                if (mixed.isNotEmpty()) session.registerFeatures(mixed)
                a.runOnUiThread {
                    auraLaunching = false
                    if (overlay.cancelled || a.isFinishing || a.isDestroyed) return@runOnUiThread
                    if (!a.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
                        overlay.dismiss(0, now = true)
                        return@runOnUiThread
                    }
                    if (mixed.isEmpty()) {
                        overlay.say("Нет связи — попробуйте ещё раз")
                        overlay.dismiss(1500)
                    } else {
                        thread { AuraDay.played(a.applicationContext, mixed) }
                        Playback.playAura(a, mixed.map { Playback.QItem(it, Library.localFor(it), it.url) }, session)
                        overlay.dismiss(extraMs = 450, now = false)
                    }
                }
            } catch (t: Throwable) {
                auraLaunching = false
                a.runOnUiThread {
                    if (!a.isFinishing && !a.isDestroyed) overlay.dismiss(0, now = true)
                }
            }
        }
    }

    /** Радио от последней песни (или любимого исполнителя). */
    fun playRadio(a: Activity, snack: (String) -> Unit) {
        val seed = History.all.firstOrNull { it.kind == Kind.MUSIC && it.track.artist.isNotBlank() }?.track
            ?: Taste.favoriteArtists(1).firstOrNull()?.let { Track(it, it) }
            ?: return snack("Включите любую песню — радио подберёт похожее")
        snack("Радио: похоже на «${seed.artist}»")
        thread {
            val list = runCatching { Catalog.radio(seed, emptyList()) }.getOrDefault(emptyList()).filter { !Taste.disliked(it) }
            a.runOnUiThread {
                if (a.isFinishing || a.isDestroyed) return@runOnUiThread
                if (list.isEmpty()) snack("Радио сейчас недоступно")
                else Playback.playQueue(a, list.map { Playback.QItem(it, Library.localFor(it), it.url) }, 0)
            }
        }
    }
}


/**
 * «Аура дня»: при каждом нажатии — новый набор. Готовый следующий набор лежит в файле (нажатие играет сразу);
 * песни двух прошлых наборов избегаются (повторов не больше четверти), исполнители и рекомендации каждый раз другие.
 */
object AuraDay {
    private fun file(ctx: android.content.Context) = java.io.File(ctx.filesDir, "aura_next.json")
    @Volatile private var building = false
    // Радио исполнителей — помним 30 минут (прогревается при запуске): сборка по нажатию идёт из готового.
    private val radios = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<Track>>>()
    private val net = java.util.concurrent.Executors.newFixedThreadPool(4)
    private fun radioOf(name: String): List<Track> =
        radios[name]?.takeIf { System.currentTimeMillis() - it.first < 30 * 60_000L }?.second
            ?: runCatching { Catalog.radio(Track(name, name), emptyList()) }.getOrDefault(emptyList())
                .also { if (it.isNotEmpty()) radios[name] = System.currentTimeMillis() to it }


    @Synchronized private fun read(ctx: android.content.Context): org.json.JSONObject =
        runCatching { org.json.JSONObject(file(ctx).readText()) }.getOrDefault(org.json.JSONObject())
    @Synchronized private fun write(ctx: android.content.Context, o: org.json.JSONObject) { runCatching { file(ctx).writeText(o.toString()) } }

    /** Набор начал играть: запоминаем его, чтобы следующий был другим. */
    fun played(ctx: android.content.Context, list: List<Track>) {
        val o = read(ctx)
        o.put("prev2", o.optJSONArray("prev1") ?: org.json.JSONArray()); o.put("prev2At", o.optLong("prev1At"))
        o.put("prev1", org.json.JSONArray(list.map { Library.key(it) })); o.put("prev1At", System.currentTimeMillis())
        write(ctx, o)
    }

    /**
     * Песни прошлых наборов, которые вы уже услышали (дослушали или пропустили после того, как набор включился), — их
     * в новый набор не берём. Не дошедшие до вас песни прошлого набора могут попасть снова — это не повтор для вас.
     */
    private fun heard(o: org.json.JSONObject): Set<String> {
        val out = HashSet<String>()
        for (k in listOf("prev1", "prev2")) {
            val at = o.optLong(k + "At")
            o.optJSONArray(k)?.let { a -> for (i in 0 until a.length()) a.optString(i).let { key -> if (at > 0 && Taste.heardSince(key, at)) out += key } }
        }
        return out
    }
    private fun previous(o: org.json.JSONObject): Set<String> {
        val out = HashSet<String>()
        for (k in listOf("prev1", "prev2")) o.optJSONArray(k)?.let { a -> for (i in 0 until a.length()) out += a.optString(i) }
        return out
    }

    internal fun sequenceWithSpacing(
        tracks: List<Track>,
        minGap: Int = 4,
        artistOf: (Track) -> String = { Library.mainArtist(it.artist) },
    ): List<Track> {
        if (tracks.size <= 1 || minGap <= 0) return tracks.toList()
        val remaining = tracks.toMutableList()
        val out = ArrayList<Track>(tracks.size)
        val lastSeen = HashMap<String, Int>()
        while (remaining.isNotEmpty()) {
            val pos = out.size
            var pickIdx = -1
            for (i in remaining.indices) {
                val ak = Match.norm(artistOf(remaining[i]))
                val prev = lastSeen[ak]
                if (ak.isEmpty() || prev == null || pos - prev >= minGap) {
                    pickIdx = i
                    break
                }
            }
            if (pickIdx == -1) {
                var bestPrev = Int.MAX_VALUE
                for (i in remaining.indices) {
                    val ak = Match.norm(artistOf(remaining[i]))
                    val prev = lastSeen[ak] ?: -1
                    if (prev < bestPrev) {
                        bestPrev = prev
                        pickIdx = i
                    }
                }
            }
            val chosen = remaining.removeAt(pickIdx)
            val ak = Match.norm(artistOf(chosen))
            if (ak.isNotEmpty()) lastSeen[ak] = pos
            out += chosen
        }
        return out
    }

    /** Собрать новый набор (сеть). Звать не из главного потока. */
    fun build(ctx: android.content.Context, progress: (String) -> Unit = {}): List<Track> {
        val state = read(ctx)
        val avoid = heard(state)           // услышанное из прошлых наборов — не берём
        val before = previous(state)       // остальное из прошлых наборов — можно, но не больше четверти
        val rnd = java.util.Random()
        val slotName = Taste.daySlotName(Taste.currentDaySlot())
        // Каждый раз — другие любимые исполнители (из двенадцати самых любимых).
        val artists = Taste.favoriteArtists(12).shuffled(rnd).take(4)
        progress("Собираю Ауру дня…")
        val pool = if (artists.isEmpty()) runCatching { Catalog.chartRu() }.getOrDefault(emptyList()).shuffled(rnd)
        else {
            val lists = artists.map { name -> net.submit<List<Track>> { radioOf(name) } }   // все четыре — одновременно
                .map { f -> runCatching { f.get() }.getOrDefault(emptyList()).shuffled(rnd) }
            val out = mutableListOf<Track>()
            val seen = HashSet<String>()
            for (i in 0 until (lists.maxOfOrNull { it.size } ?: 0)) for (l in lists) l.getOrNull(i)?.let { if (seen.add(Library.key(it))) out += it }
            out
        }

        // 50% ядро под текущий вкус/слот дня (до 20 из 40), с ограничением повторов из прошлых наборов.
        val (oldPool, freshPool) = pool.filter { Library.key(it) !in avoid && !Taste.disliked(it) }.partition { Library.key(it) in before }
        val rankedFresh = Taste.smart(freshPool) { it }
        val rankedOld = Taste.smart(oldPool) { it }
        val baseAll = rankedFresh + rankedOld.take(8)
        val base = baseAll.take(20)
        val usedKeys = base.map { Library.key(it) }.toHashSet()

        progress("Подбираю треки…")
        // 30% новые открытия (Recs, до 12 из 40).
        val allRecs = runCatching { Recs.today(ctx, 60) }.getOrDefault(emptyList())
            .filter { Library.key(it) !in avoid && Library.key(it) !in usedKeys && !Taste.disliked(it) }
        val newRecs = allRecs.filter { Library.key(it) !in before }.shuffled(rnd)
        val oldBudget = maxOf(0, 10 - base.count { Library.key(it) in before })
        val recs = (newRecs + allRecs.filter { Library.key(it) in before }.shuffled(rnd).take(oldBudget)).take(12)
        recs.forEach { usedKeys += Library.key(it) }

        // 20% забытые любимые (до 8 из 40).
        val forgotten = Taste.forgottenFavorites(10)
            .filter { Library.key(it) !in avoid && Library.key(it) !in usedKeys }
            .take(8)
        forgotten.forEach { usedKeys += Library.key(it) }

        // Если открытий или забытых не хватило до полного микса, добираем из запаса ядра.
        val targetSize = 40
        val extraBase = if (base.size + recs.size + forgotten.size < targetSize) {
            baseAll.drop(base.size).filter { Library.key(it) !in usedKeys }.take(targetSize - (base.size + recs.size + forgotten.size))
        } else emptyList()
        val baseFull = base + extraBase

        // Wave Flow: плавное чередование 50/30/20 (ядро / открытия / забытые любимые) + Anti-Repeat spacing.
        val interleaved = ArrayList<Track>(baseFull.size + recs.size + forgotten.size)
        val bi = baseFull.iterator()
        val ri = recs.iterator()
        val fi = forgotten.iterator()
        while (bi.hasNext() || ri.hasNext() || fi.hasNext()) {
            if (bi.hasNext()) interleaved += bi.next()
            if (bi.hasNext()) interleaved += bi.next()
            if (ri.hasNext()) interleaved += ri.next()
            if (fi.hasNext()) interleaved += fi.next()
        }
        val mixed = sequenceWithSpacing(interleaved, minGap = 4)

        if (mixed.isNotEmpty()) AppLog.add("АУРА ДНЯ ($slotName): собрана — ${mixed.size} песен (исполнители: ${artists.joinToString(", ")}), " +
            "ядро ${baseFull.size}, открытий ${recs.size}, забытых ${forgotten.size}, из прошлых наборов ${mixed.count { Library.key(it) in before }} (услышанных исключено ${avoid.size})")
        return mixed
    }

    /**
     * При запуске — прогреть то, из чего собирается набор (радио двенадцати любимых исполнителей и подборку по тегам):
     * тогда сборка по нажатию идёт из готового, за доли секунды.
     */
    fun prepare(ctx: android.content.Context, delayMs: Long = 8_000) {
        if (building) return
        building = true
        thread(name = "aura-warm") {
            try {
                Thread.sleep(delayMs)
                Streams.waitForeground()
                Taste.favoriteArtists(12).forEach { name -> radioOf(name); Streams.waitForeground() }
                runCatching { Recs.today(ctx, 60) }
            } finally { building = false }
        }
    }

    /**
     * Бесконечная следующая волна Ауры дня (вызывается в фоне, когда впереди <= 8 треков или после смены настроения).
     * Строится от живого вектора [session]: зашедшие артисты + свежие любимые + открытия + забытые + оффлайн-страховка.
     */
    fun nextWave(ctx: android.content.Context, session: AuraSession, count: Int = 25): List<Track> {
        val rnd = java.util.Random()
        val seen = session.seenSnapshot().toMutableSet()
        val sessionSeeds = session.topSessionArtists(2)
        val favSeeds = Taste.favoriteArtists(18).shuffled(rnd).filter { a ->
            sessionSeeds.none { it.equals(a, ignoreCase = true) }
        }.take(if (session.pivotCount > 0) 4 else 3)
        val seeds = (sessionSeeds + favSeeds).distinctBy { Match.norm(it) }.take(4)

        val candidates = ArrayList<Track>(64)
        val localSeen = HashSet<String>(seen)
        fun addTrack(t: Track) {
            val k = Library.key(t)
            if (t.title.isNotBlank() && !Taste.disliked(t) && !session.isMuted(t) && localSeen.add(k)) {
                candidates += t
            }
        }

        // 1) Радио от живых семян сессии (параллельно в AuraDay.net).
        val futures = seeds.map { name -> net.submit<List<Track>> { radioOf(name) } }
        futures.forEach { f ->
            runCatching { f.get(10, java.util.concurrent.TimeUnit.SECONDS) }.getOrDefault(emptyList())
                .shuffled(rnd).forEach(::addTrack)
        }
        // 2) Открытия по тегам + забытые любимые.
        runCatching { Recs.today(ctx, 60) }.getOrDefault(emptyList()).shuffled(rnd).take(15).forEach(::addTrack)
        runCatching { Taste.forgottenFavorites(10) }.getOrDefault(emptyList()).forEach(::addTrack)

        // 3) Оффлайн / мало кандидатов: подстраховка из чарта, любимых и скачанных — поток никогда не обрывается.
        if (candidates.size < 8) {
            runCatching { Catalog.chartRu() }.getOrDefault(emptyList()).shuffled(rnd).take(20).forEach(::addTrack)
        }
        if (candidates.size < 8) {
            (Library.downloaded().map { it.first } + Library.favorites).shuffled(rnd).take(25).forEach(::addTrack)
        }
        if (candidates.isEmpty()) return emptyList()

        session.registerFeatures(candidates)
        val ordered = session.rebalance(candidates) { it }.take(count)
        AppLog.add("АУРА ВОЛНА: +${ordered.size} песен (${session.moodSummary()})")
        return ordered
    }
}
