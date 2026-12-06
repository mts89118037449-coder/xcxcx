package com.zagruzchik.app

import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi
import kotlin.concurrent.thread

/**
 * SoundAura 15.0 — Плитка быстрых настроек (Quick Settings Tile).
 *
 * Показывает текущий трек и состояние воспроизведения в шторке Android.
 * Один тап: пауза/продолжение, если очередь активна, либо мгновенный запуск «Моей волны».
 */
@RequiresApi(Build.VERSION_CODES.N)
class AuraTileService : TileService() {

    private val main by lazy { Handler(Looper.getMainLooper()) }

    @Volatile
    private var launching = false

    override fun onStartListening() {
        super.onStartListening()
        val quickTitle = Playback.currentItem()?.track?.title?.takeIf { it.isNotBlank() } ?: lastTitle
        applyTileState(isPlaying = lastPlaying, title = quickTitle)

        runCatching {
            Playback.controller(applicationContext) { c ->
                val livePlaying = c.isPlaying
                val liveTitle = c.currentMediaItem?.mediaMetadata?.title?.toString()?.takeIf { it.isNotBlank() }
                    ?: Playback.currentItem()?.track?.title?.takeIf { it.isNotBlank() }
                lastPlaying = livePlaying
                if (liveTitle != null) lastTitle = liveTitle
                applyTileState(isPlaying = livePlaying, title = liveTitle)
            }
        }
    }

    override fun onClick() {
        super.onClick()
        val current = Playback.currentItem()
        if (current != null) {
            val nextPlaying = !lastPlaying
            lastPlaying = nextPlaying
            applyTileState(isPlaying = nextPlaying, title = current.track.title)
            runCatching { Playback.togglePlayPause(this) }
            main.postDelayed({
                runCatching {
                    Playback.controller(applicationContext) { c ->
                        val livePlaying = c.isPlaying
                        val liveTitle = c.currentMediaItem?.mediaMetadata?.title?.toString()?.takeIf { it.isNotBlank() }
                            ?: Playback.currentItem()?.track?.title
                        lastPlaying = livePlaying
                        lastTitle = liveTitle
                        applyTileState(isPlaying = livePlaying, title = liveTitle)
                    }
                }
            }, 250L)
            return
        }

        if (launching) return
        launching = true
        applyTileState(isPlaying = true, title = "Моя волна…")

        val appCtx = applicationContext
        thread(name = "sa-tile-wave") {
            try {
                val quick = runCatching { AuraDay.build(appCtx) }.getOrDefault(emptyList())
                if (quick.isNotEmpty()) {
                    val session = AuraSession(Taste.favoriteArtists(4))
                    session.registerFeatures(quick)
                    val items = quick.map { Playback.QItem(it, Library.localFor(it), it.url) }
                    val firstTitle = quick.first().title
                    main.post {
                        Playback.playAura(appCtx, items, session)
                        lastPlaying = true
                        lastTitle = firstTitle
                        applyTileState(isPlaying = true, title = firstTitle)
                    }
                } else {
                    val favs = runCatching { Taste.smart(Library.favorites) { it }.take(40) }.getOrDefault(emptyList())
                    if (favs.isNotEmpty()) {
                        val items = favs.map { Playback.QItem(it, Library.localFor(it), it.url) }
                        val firstTitle = favs.first().title
                        main.post {
                            Playback.playQueue(appCtx, items, 0, openScreen = false)
                            lastPlaying = true
                            lastTitle = firstTitle
                            applyTileState(isPlaying = true, title = firstTitle)
                        }
                    } else {
                        main.post {
                            lastPlaying = false
                            applyTileState(isPlaying = false, title = null)
                        }
                    }
                }
            } catch (_: Throwable) {
                main.post {
                    lastPlaying = false
                    applyTileState(isPlaying = false, title = lastTitle)
                }
            } finally {
                launching = false
            }
        }
    }

    private fun applyTileState(isPlaying: Boolean, title: String?) {
        val tile = qsTile ?: return
        runCatching {
            tile.state = if (isPlaying) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            tile.label = LABEL
            tile.icon = Icon.createWithResource(this, R.drawable.ic_headphones)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.subtitle = resolveSubtitle(title)
            }
            tile.updateTile()
        }
    }

    companion object {
        private const val LABEL = "SoundAura"
        private const val DEFAULT_SUBTITLE = "Моя волна"

        @Volatile
        private var lastPlaying: Boolean = false

        @Volatile
        private var lastTitle: String? = null

        internal fun resolveSubtitle(title: String?): String =
            title?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_SUBTITLE

        /** Обновляет кэшированное состояние и просит систему перерисовать плитку. */
        fun notifyPlaybackChanged(ctx: Context, title: String?, playing: Boolean) {
            lastTitle = title
            lastPlaying = playing
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                runCatching {
                    requestListeningState(
                        ctx.applicationContext,
                        ComponentName(ctx.applicationContext, AuraTileService::class.java),
                    )
                }
            }
        }
    }
}
