package com.zagruzchik.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.view.View
import android.widget.RemoteViews
import kotlin.concurrent.thread

/**
 * Стеклянный виджет на рабочий стол SoundAura:
 * обложка, название, артист, ▶/⏸ (запускает «Мою волну», если плеер ещё не играл) и переключение треков.
 */
class AuraWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        updateAll(ctx, lastTitle, lastArtist, lastPlaying, lastCover)
    }

    override fun onAppWidgetOptionsChanged(ctx:Context,mgr:AppWidgetManager,id:Int,options:android.os.Bundle) {
        updateAll(ctx,lastTitle,lastArtist,lastPlaying,lastCover)
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        super.onReceive(ctx, intent)
        when (intent.action) {
            ACTION_PLAY_PAUSE -> {
                if (Playback.currentItem() != null) {
                    Playback.togglePlayPause(ctx)
                } else {
                    // Запускаем «Мою волну» в 1 тап прямо с рабочего стола
                    thread {
                        val quick = runCatching { AuraDay.build(ctx.applicationContext) }.getOrDefault(emptyList())
                        if (quick.isNotEmpty()) {
                            val session = AuraSession(Taste.favoriteArtists(4))
                            session.registerFeatures(quick)
                            Playback.playAura(ctx, quick.map { Playback.QItem(it, Library.localFor(it), it.url) }, session)
                        } else {
                            val favs = Taste.smart(Library.favorites) { it }.take(40)
                            if (favs.isNotEmpty()) {
                                Playback.playQueue(ctx, favs.map { Playback.QItem(it, Library.localFor(it), it.url) }, 0)
                            } else {
                                ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            }
                        }
                    }
                }
            }
            ACTION_LIKE -> {
                val item=Playback.currentItem() ?: return
                if (Library.key(item.track)!=intent.getStringExtra("song")) return
                Library.like(ctx,item.track,item.pageUrl,item.sourceUrl)
            }
            ACTION_PREVIOUS -> {
                if (Playback.currentItem() != null) Playback.previous(ctx, restartCurrent = false)
            }
            ACTION_NEXT -> {
                if (Playback.currentItem() != null) Playback.next(ctx)
            }
        }
    }

    companion object {
        private const val ACTION_PLAY_PAUSE = "com.zagruzchik.app.WIDGET_PLAY_PAUSE"
        private const val ACTION_PREVIOUS = "com.zagruzchik.app.WIDGET_PREVIOUS"
        private const val ACTION_LIKE = "com.zagruzchik.app.WIDGET_LIKE"
        private const val ACTION_NEXT = "com.zagruzchik.app.WIDGET_NEXT"

        @Volatile private var lastTitle: String? = null
        @Volatile private var lastArtist: String? = null
        @Volatile private var lastPlaying: Boolean = false
        @Volatile private var lastCover: String? = null

        private var loadingCover: String? = null
        private var auroraCoverUrl: String? = null
        private var auroraGeneration = 0
        private val auroraWorker = java.util.concurrent.Executors.newSingleThreadExecutor()
        private var widgetMode=-1
        private var auroraFrames: List<Bitmap> = emptyList()
        private val auroraFrameIds = intArrayOf(
            R.id.widgetAurora1, R.id.widgetAurora2, R.id.widgetAurora3, R.id.widgetAurora4,
            R.id.widgetAurora5, R.id.widgetAurora6, R.id.widgetAurora7, R.id.widgetAurora8,
        )

        fun refreshLike(ctx:Context) {
            val title=lastTitle ?: return
            updateAll(ctx,title,lastArtist,lastPlaying,lastCover)
        }

        @Synchronized
        fun updateAll(ctx: Context, title: String?, artist: String?, playing: Boolean, coverUrl: String? = null) {
            lastTitle = title
            lastArtist = artist
            lastPlaying = playing
            lastCover = coverUrl
            runCatching {
                val mgr = AppWidgetManager.getInstance(ctx)
                val ids = mgr.getAppWidgetIds(ComponentName(ctx, AuraWidgetProvider::class.java))
                if (ids.isEmpty()) return
                val views = RemoteViews(ctx.packageName, R.layout.widget_aura)
                views.setTextViewText(R.id.widgetTitle, title?.takeIf { it.isNotBlank() } ?: "Моя волна")
                views.setTextViewText(R.id.widgetArtist, artist?.takeIf { it.isNotBlank() } ?: "Начать воспроизведение")
                views.setImageViewResource(R.id.widgetPlayPause, if (playing) R.drawable.ic_pause else R.drawable.ic_play_arrow)
                val navigationVisibility = if (title.isNullOrBlank()) View.GONE else View.VISIBLE
                views.setViewVisibility(R.id.widgetPrevious, navigationVisibility)
                views.setViewVisibility(R.id.widgetNext, navigationVisibility)
                val bmp = Images.cached(coverUrl)
                val frameCoverUrl = coverUrl.takeIf { bmp != null }
                val mode=ctx.getSharedPreferences("app",0).getInt("motion12",1)
                if (auroraGeneration == 0 || auroraCoverUrl != frameCoverUrl || mode!=widgetMode) {
                    widgetMode=mode
                    auroraCoverUrl = frameCoverUrl
                    val generation = ++auroraGeneration
                    val app = ctx.applicationContext
                    auroraWorker.execute {
                        synchronized(this) {
                            if (generation != auroraGeneration) return@execute
                        }
                        val frames = runCatching {
                            CosmicAuroraHeaderView.widgetFrames(app, bmp, auroraFrameIds.size)
                        }.getOrDefault(emptyList())
                        synchronized(this) {
                            if (generation != auroraGeneration) return@execute
                            auroraFrames = frames
                            updateAll(app, lastTitle, lastArtist, lastPlaying, lastCover)
                        }
                    }
                }
                auroraFrameIds.forEachIndexed { index, id ->
                    views.setImageViewBitmap(id, auroraFrames.getOrNull(index))
                }
                if (bmp != null) {
                    val maxSide = maxOf(bmp.width, bmp.height)
                    val thumbnail = if (maxSide > 144) {
                        val scale = 144f / maxSide
                        Bitmap.createScaledBitmap(
                            bmp, (bmp.width * scale).toInt().coerceAtLeast(1),
                            (bmp.height * scale).toInt().coerceAtLeast(1), true
                        )
                    } else bmp
                    views.setImageViewBitmap(R.id.widgetCover, thumbnail)
                } else {
                    views.setImageViewResource(R.id.widgetCover, R.drawable.ph_cover)
                }

                val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                val openIntent = Intent(ctx, if (title != null) NowPlayingActivity::class.java else MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                views.setOnClickPendingIntent(R.id.widgetRoot, PendingIntent.getActivity(ctx, 1, openIntent, flags))

                val playIntent = Intent(ctx, AuraWidgetProvider::class.java).setAction(ACTION_PLAY_PAUSE)
                views.setOnClickPendingIntent(R.id.widgetPlayPause, PendingIntent.getBroadcast(ctx, 2, playIntent, flags))

                val nextIntent = Intent(ctx, AuraWidgetProvider::class.java).setAction(ACTION_NEXT)
                views.setOnClickPendingIntent(R.id.widgetNext, PendingIntent.getBroadcast(ctx, 3, nextIntent, flags))

                val previousIntent = Intent(ctx, AuraWidgetProvider::class.java).setAction(ACTION_PREVIOUS)
                views.setOnClickPendingIntent(R.id.widgetPrevious, PendingIntent.getBroadcast(ctx, 4, previousIntent, flags))

                val song=title?.takeIf { it.isNotBlank() }?.let { Track(it,artist.orEmpty()) }
                val liked=song?.let(Library::isSaved)==true
                views.setImageViewResource(R.id.widgetLike,if(liked) R.drawable.ic_favorite else R.drawable.ic_favorite_border)
                views.setContentDescription(R.id.widgetLike,if(liked) "Убрать из любимого" else "В любимое")
                val like=Intent(ctx,AuraWidgetProvider::class.java).setAction(ACTION_LIKE).putExtra("song",song?.let(Library::key))
                views.setOnClickPendingIntent(R.id.widgetLike,PendingIntent.getBroadcast(ctx,5,like,flags))
                for (id in ids) {
                    val width=mgr.getAppWidgetOptions(id).getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH,320)
                    @Suppress("DEPRECATION")
                    val sized=views.clone()
                    sized.setViewVisibility(R.id.widgetLike,if(width>=368 && song!=null) View.VISIBLE else View.GONE)
                    sized.setViewVisibility(R.id.widgetCover,if(width in 1..295) View.GONE else View.VISIBLE)
                    mgr.updateAppWidget(id,sized)
                }
                if (bmp == null && !coverUrl.isNullOrBlank() && coverUrl != loadingCover) {
                    loadingCover = coverUrl
                    Images.loadCover(coverUrl) { loaded ->
                        synchronized(this) {
                            if (loadingCover == coverUrl) loadingCover = null
                            if (loaded != null && lastCover == coverUrl && Images.cached(coverUrl) != null) {
                                updateAll(ctx, lastTitle, lastArtist, lastPlaying, lastCover)
                            }
                        }
                    }
                }
            }
        }
    }
}
