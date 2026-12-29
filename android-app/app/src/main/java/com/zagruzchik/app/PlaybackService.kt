package com.zagruzchik.app

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.content.res.Configuration
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * Проигрыватель, который живёт отдельно от экрана: музыка играет в фоне,
 * управление — в уведомлении, на экране блокировки и с наушников.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaLibraryService() {
    companion object {
        const val ACTION_ENSURE_FOREGROUND = "com.zagruzchik.app.ENSURE_PLAYBACK_FOREGROUND"
        @Volatile var isForegroundRunning: Boolean = false
            private set
        @Volatile private var activeService: PlaybackService? = null

        /** Вызывается при уходе Activity на паузу, пока действует привилегия WIU для FGS (Android 17). */
        fun onAppWillPause() {
            val svc = activeService ?: return
            svc.mainHandler.post { svc.ensureForegroundWhilePlaying() }
        }

        /** Реагирует на переход всего приложения между экраном и фоном, пишет снимок в AppLog. */
        fun onAppVisibilityChanged(foreground: Boolean) {
            val svc = activeService ?: return
            svc.mainHandler.post { svc.handleAppVisibilityChanged(foreground) }
        }
    }

    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var bgAuditTask: Runnable? = null
    private var session: MediaLibrarySession? = null
    private var local: ExoPlayer? = null
    private var cast: androidx.media3.cast.CastPlayer? = null
    private var focusGuard: AudioFocusGuard? = null

    private data class QueueState(
        val items: List<MediaItem>, val index: Int, val position: Long, val play: Boolean,
    )

    private var castQueue: QueueState? = null

    override fun onCreate() {
        super.onCreate()
        activeService = this
        Notifications.createChannels(this)
        setMediaNotificationProvider(
            androidx.media3.session.DefaultMediaNotificationProvider.Builder(this)
                .setChannelId(Notifications.PLAYBACK)
                .setNotificationId(Notifications.PLAYBACK_ID)
                .build()
                .apply { setSmallIcon(R.drawable.ic_headphones) }
        )
        setListener(object : Listener {
            override fun onForegroundServiceStartNotAllowedException() {
                isForegroundRunning = false
                AppLog.add("ОШИБКА FGS: система запретила фоновый запуск уведомления плеера")
            }
        })
        setShowNotificationForIdlePlayer(SHOW_NOTIFICATION_FOR_IDLE_PLAYER_AFTER_STOP_OR_ERROR)
        // Свой обработчик звука («восстановление верхов») встраивается в вывод проигрывателя.
        val isTv = resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK ==
            Configuration.UI_MODE_TYPE_TELEVISION
        val renderers = object : androidx.media3.exoplayer.DefaultRenderersFactory(this) {
            override fun buildAudioRenderers(
                context: android.content.Context, extensionRendererMode: Int,
                mediaCodecSelector: androidx.media3.exoplayer.mediacodec.MediaCodecSelector,
                enableDecoderFallback: Boolean, audioSink: androidx.media3.exoplayer.audio.AudioSink,
                eventHandler: android.os.Handler, eventListener: androidx.media3.exoplayer.audio.AudioRendererEventListener,
                out: ArrayList<androidx.media3.exoplayer.Renderer>
            ) {
                out.add(MeteredRenderer(context, mediaCodecSelector, enableDecoderFallback, eventHandler,
                    eventListener, audioSink) { uid, rate ->
                    val active = local ?: return@MeteredRenderer
                    val timeline = active.currentTimeline
                    val index = active.currentPeriodIndex
                    if (session?.player === active && index in 0 until timeline.periodCount &&
                        timeline.getUidOfPeriod(index) == uid && active.audioFormat?.sampleMimeType?.let { it != "audio/raw" } == true) {
                        SoundDesk.measuredKbps = rate
                    }
                })
            }

            override fun buildAudioSink(
                context: android.content.Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): androidx.media3.exoplayer.audio.AudioSink {
                val baseSink = runCatching {
                    val b = androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context)
                        .setEnableFloatOutput(true)
                        .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    if (!isTv) {
                        b.setAudioProcessors(arrayOf<androidx.media3.common.audio.AudioProcessor>(
                            LiveUpscaleProcessor(this@PlaybackService),
                            SoundRestoreProcessor(this@PlaybackService),
                            Exciter(),
                            DspEqProcessor(),
                            MasteringLimiterProcessor(this@PlaybackService),
                        ))
                    }
                    b.build()
                }.getOrElse {
                    val fallback = androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context)
                        .setEnableFloatOutput(enableFloatOutput)
                        .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    if (!isTv) {
                        fallback.setAudioProcessors(arrayOf<androidx.media3.common.audio.AudioProcessor>(
                            LiveUpscaleProcessor(this@PlaybackService),
                            SoundRestoreProcessor(this@PlaybackService),
                            Exciter(),
                            DspEqProcessor(),
                            MasteringLimiterProcessor(this@PlaybackService),
                        ))
                    }
                    fallback.build()
                }
                return if (isTv) baseSink else BeatSink(baseSink) // ритм для экрана — по часам самого звука
            }
        }
        val extractors = androidx.media3.extractor.DefaultExtractorsFactory()
            .setConstantBitrateSeekingEnabled(true)
            .setConstantBitrateSeekingAlwaysEnabled(true)
        val okHttpBypass = androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(Http.directOrDefaultCallFactory())
            .setUserAgent(Http.DESKTOP_UA)
            .setDefaultRequestProperties(mapOf("Accept-Language" to "ru,en;q=0.8"))
        val directPlain = DefaultMediaSourceFactory(androidx.media3.datasource.DefaultDataSource.Factory(this, okHttpBypass), extractors)
        fun refererFactory(referer: String): DefaultMediaSourceFactory {
            val headers = mapOf("Accept-Language" to "ru,en;q=0.8", "Referer" to referer)
            val http: androidx.media3.datasource.DataSource.Factory = if (Http.shouldBypassVpn(referer)) {
                androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(Http.directOrDefaultCallFactory())
                    .setUserAgent(Http.DESKTOP_UA)
                    .setDefaultRequestProperties(headers)
            } else {
                androidx.media3.datasource.DefaultHttpDataSource.Factory()
                    .setUserAgent(Http.DESKTOP_UA)
                    .setAllowCrossProtocolRedirects(true)
                    .setDefaultRequestProperties(headers)
            }
            return DefaultMediaSourceFactory(androidx.media3.datasource.DefaultDataSource.Factory(this, http), extractors)
        }
        val refererFactories = java.util.concurrent.ConcurrentHashMap<String, DefaultMediaSourceFactory>().apply {
            for (ref in listOf(
                "https://ru.hitmos.site/",
                "https://rus.hitmotop.com/",
                "https://eu.hitmotop.com/",
                "https://muzofond.fm/",
                "https://web.ligaudio.ru/",
                "https://mp3uk.net/",
                "https://mp3krol.com/",
                "https://box.hitplayer.ru/",
                "https://rux.muzmo.cc/",
                "https://lmusic.kz/",
                "https://muzsky.net/",
                "https://muzrecord.com/",
                "https://muzok.net/",
            )) put(ref, refererFactory(ref))
        }
        val seekableFactory = DefaultMediaSourceFactory(SeekableStreamDataSource.Factory(this), extractors)
        val metered = getSystemService(android.net.ConnectivityManager::class.java)?.isActiveNetworkMetered != false
        val player = ExoPlayer.Builder(this, renderers.setEnableDecoderFallback(true))
            // «aura://head/…» — начало песни с телефона, продолжение из сети (мгновенный старт); остальное — как обычно.
            .setMediaSourceFactory(MergingFactory(DefaultMediaSourceFactory(this, extractors), directPlain, DefaultMediaSourceFactory(AuraDataSourceFactory(this), extractors), refererFactories, ::refererFactory, seekableFactory))
            // Build 263: ещё более отзывчивый старт (250 мс Wi-Fi / 450 мс мобильная) с тем же запасом после ребуфера.
            .setLoadControl(androidx.media3.exoplayer.DefaultLoadControl.Builder()
                .setBufferDurationsMs(20_000, if (metered) 45_000 else 60_000, if (metered) 450 else 250, if (metered) 2000 else 1200).build())
            // CPU + Wi-Fi wake lock только на время воспроизведения/буферизации.
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    // Отключаем динамическую пространственную обработку Android/HyperOS для стабильной громкости стерео.
                    .setSpatializationBehavior(C.SPATIALIZATION_BEHAVIOR_NEVER)
                    .build(),
                false, // аудиофокус ведёт AudioFocusGuard (setAcceptsDelayedFocusGain + защита от залипшего ducking)
            )
            .setHandleAudioBecomingNoisy(true) // пауза, если выдернули наушники
            .build()
        // Media3 loads the next actual media period after the playing period has buffered.
        player.setPreloadConfiguration(ExoPlayer.PreloadConfiguration(if (metered) 2_000_000L else 5_000_000L))
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, NowPlayingActivity::class.java), // для видео он сам переключит на PlayerActivity
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        // Эквалайзер, бас и объём — к звуку проигрывателя (и заново, если сменился аудиопоток).
        LiveUpscale.init(this) // живой ИИ-апскейл: режим из меню плеера
        SoundRestore.init(this) // восстановление звука 246: режим из настроек
        AudioFx.attach(this, player.audioSessionId)
        SoundModes.attachSession(player.audioSessionId)
        PlayerGestures.installHeadsetAutoResume(this)
        ShakeToSkip.startIfEnabled(this)
        PlayerRecovery.watchNetwork(this)
        player.addAnalyticsListener(object : androidx.media3.exoplayer.analytics.AnalyticsListener {
            override fun onAudioSessionIdChanged(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, audioSessionId: Int) {
                AudioFx.attach(this@PlaybackService, audioSessionId)
                SoundModes.attachSession(audioSessionId)
            }
        })
        // Музыке нужен только звук: картинку (если источник отдал ролик — Rutube, Dailymotion) не качаем и не декодируем.
        // Для своих видео (загрузки, история) картинка остаётся.
        fun videoOff(item: MediaItem?) {
            val x = item?.mediaMetadata?.extras
            val isVideo = x?.getBoolean(Playback.X_VIDEO) == true || x?.getString(Playback.X_LOCAL_MIME)?.startsWith("video") == true
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, !isVideo).build()
        }
        fun pushDiscordPresence() {
            val md = player.currentMediaItem?.mediaMetadata ?: return
            val title = md.title?.toString().orEmpty()
            if (title.isBlank()) return
            val artist = md.artist?.toString().orEmpty()
            val dur = player.duration.takeIf { it > 0 && it != C.TIME_UNSET } ?: 0L
            DiscordPresence.updateTrack(
                ctx = this@PlaybackService,
                title = title,
                artist = artist,
                playing = player.isPlaying,
                positionMs = player.currentPosition.coerceAtLeast(0L),
                durationMs = dur,
            )
        }
        player.addListener(object : androidx.media3.common.Player.Listener {
            private fun updateGain(format: androidx.media3.common.Format?) {
                val db = ReplayGain.read(format?.metadata)
                val album = ReplayGain.read(format?.metadata,true)
                if (ReplayGain.trackDb == db && ReplayGain.albumDb == album) return
                ReplayGain.albumDb = album
                ReplayGain.trackDb = db
                AudioFx.apply(this@PlaybackService)
            }
            override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
                val selected = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }
                updateGain(selected?.let { g -> (0 until g.length).firstOrNull { g.isTrackSelected(it) }?.let { g.getTrackFormat(it) } })
            }
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                updateGain(null)
                SoundDesk.activeSource = ""
                SoundDesk.measuredKbps = null
                SoundDesk.quality = ""
                SoundDesk.playingKey = mediaItem?.mediaMetadata?.let { Library.key(Track(it.title?.toString().orEmpty(), it.artist?.toString().orEmpty())) }
                val uriStr = (mediaItem?.localConfiguration?.uri ?: mediaItem?.requestMetadata?.mediaUri)?.toString().orEmpty().lowercase()
                val srcMeta = mediaItem?.mediaMetadata?.extras?.getString(Playback.X_SOURCE).orEmpty().lowercase()
                LiveUpscale.isCurrentSourceLossless = uriStr.contains(".flac") || uriStr.contains(".wav") ||
                    uriStr.contains(".alac") || srcMeta.contains("flac") || srcMeta.contains("lossless") || srcMeta.contains("wav")
                videoOff(mediaItem)
                pushDiscordPresence()
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                SoundDesk.playing = isPlaying
                SoundModes.setPlaying(isPlaying)
                if (isPlaying && App.isForeground) {
                    ensureForegroundWhilePlaying()
                }
                pushDiscordPresence()
            }
            override fun onEvents(player: Player, events: Player.Events) {
                if (player.playbackState != Player.STATE_READY || !events.containsAny(
                        Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_TRACKS_CHANGED,
                        Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_MEDIA_METADATA_CHANGED)) return
                val selected = player.currentTracks.groups.firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }
                val format = selected?.let { g ->
                    (0 until g.length).firstOrNull { g.isTrackSelected(it) }?.let { g.getTrackFormat(it) }
                } ?: (player as? ExoPlayer)?.audioFormat
                format?.let { f ->
                    if (f.metadata != null) updateGain(f)
                    val mimeLow = f.sampleMimeType.orEmpty().lowercase()
                    if (mimeLow.contains("flac") || mimeLow.contains("alac") || mimeLow.contains("raw")) {
                        LiveUpscale.isCurrentSourceLossless = true
                    }
                    SoundDesk.quality = listOfNotNull(
                        f.sampleMimeType?.substringAfter('/')?.uppercase()?.replace("MP4A-LATM", "AAC")?.replace("MPEG", "MP3"),
                        AudioEvidence.rate(f.averageBitrate, f.peakBitrate),
                        f.channelCount.takeIf { it > 0 }?.let { when (it) { 1 -> "моно"; 2 -> "стерео"; else -> "$it каналов" } },
                        f.sampleRate.takeIf { it > 0 }?.let { "${it / 1000.0} кГц" }
                    ).joinToString(" · ")
                    val source = player.mediaMetadata.extras?.getString(Playback.X_SOURCE)?.substringBefore(" ·")
                    SoundDesk.activeSource = source.orEmpty()
                    if (!source.isNullOrEmpty() && SoundDesk.quality.isNotEmpty()) {
                        val key = when (source) { "ВК", "VK Музыка" -> "VK"; "Яндекс Музыка" -> "Yandex"; else -> source }
                        getSharedPreferences("sounddesk", 0).edit().putString("format_${Net.vpnActive()}_$key", SoundDesk.quality).apply()
                    }
                }
            }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                focusGuard?.onPlaybackStateOrIntentChanged(playWhenReady, player.playbackState)
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                focusGuard?.onPlaybackStateOrIntentChanged(player.playWhenReady, playbackState)
                if (playbackState == Player.STATE_READY) {
                    PlayerRecovery.clearPending()
                    pushDiscordPresence()
                }
            }
        })
        // Тишина в начале и конце песен вырезается — следующая песня начинается без паузы.
        player.skipSilenceEnabled = !AudioFx.bypass(this) && AudioFx.skipSilence(this)
        AudioFx.onSkipSilence = { on -> android.os.Handler(android.os.Looper.getMainLooper()).post { runCatching { player.skipSilenceEnabled = on } } }
        Exciter.level = if (AudioFx.bypass(this)) 0 else AudioFx.exciter(this)
        focusGuard = AudioFocusGuard(this, player)
        local = player
        session = MediaLibrarySession.Builder(this, player, object : CarLibrary() {
                override fun onPlayerCommandRequest(
                    session: MediaSession, controller: MediaSession.ControllerInfo, command: Int,
                ): Int {
                    if ((session.isMediaNotificationController(controller) || controller.packageName != packageName) &&
                        (command == Player.COMMAND_SEEK_TO_NEXT || command == Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM) &&
                        session.player.currentMediaItem?.mediaMetadata?.extras?.getBoolean(Playback.X_VIDEO) != true) {
                        androidx.core.content.ContextCompat.getMainExecutor(this@PlaybackService).execute {
                            Playback.next(this@PlaybackService)
                        }
                        return SessionResult.RESULT_INFO_SKIPPED
                    }
                    return SessionResult.RESULT_SUCCESS
                }

                // Адрес файла/потока может не дойти от экрана до проигрывателя — восстанавливаем его.
                override fun onAddMediaItems(
                    mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>,
                ): ListenableFuture<MutableList<MediaItem>> {
                    if (controller.packageName != packageName) {
                        val choice = if(controller.isTrusted) mediaItems.singleOrNull()?.let { selection(it) } else null
                        if(choice==null) return Futures.immediateFailedFuture(IllegalArgumentException("Недоступный элемент медиатеки"))
                        return Playback.fromCar(this@PlaybackService,choice.first,choice.second)
                    }
                    val restored = mediaItems.map { item ->
                        if (item.localConfiguration != null) item
                        else item.buildUpon().setUri(item.requestMetadata.mediaUri ?: Uri.parse(item.mediaId)).build()
                    }
                    // Идёт трансляция — сразу готовим для телевизора.
                    val ready = if (mediaSession.player === cast) restored.mapNotNull { Cast.castable(this@PlaybackService, it) } else restored
                    return Futures.immediateFuture(ready.toMutableList())
                }
            }).setSessionActivity(open)
            .build()
        addSession(session!!)
        setupCast()
    }

    private fun promoteForegroundNow() {
        val type = if (android.os.Build.VERSION.SDK_INT >= 29) {
            android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        } else 0
        runCatching {
            androidx.core.app.ServiceCompat.startForeground(
                this,
                Notifications.PLAYBACK_ID,
                Notifications.playbackPlaceholder(this, session),
                type,
            )
            isForegroundRunning = true
        }.onFailure { err ->
            isForegroundRunning = false
            AppLog.add("ОШИБКА FGS startForeground: ${err.javaClass.simpleName}: ${err.message}")
        }
    }

    private fun ensureForegroundWhilePlaying() {
        val p = local ?: return
        if (!p.playWhenReady || p.mediaItemCount <= 0 ||
            p.playbackState == Player.STATE_IDLE || p.playbackState == Player.STATE_ENDED
        ) return
        val ongoing = runCatching { isPlaybackOngoing() }.getOrDefault(false)
        if (!ongoing || !isForegroundRunning) {
            promoteForegroundNow()
            session?.let { s -> runCatching { super.onUpdateNotification(s, true) } }
        }
    }

    private fun captureAuditSnapshot(): BackgroundAudioAudit.Snapshot {
        val p = local
        val am = getSystemService(android.media.AudioManager::class.java)
        val streamVol = runCatching { am?.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) ?: -1 }.getOrDefault(-1)
        val streamMax = runCatching { am?.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC) ?: -1 }.getOrDefault(-1)
        val activeCfgs = if (android.os.Build.VERSION.SDK_INT >= 26) {
            runCatching { am?.activePlaybackConfigurations?.size ?: -1 }.getOrDefault(-1)
        } else -1
        val audioMode = runCatching { am?.mode ?: -1 }.getOrDefault(-1)
        val spatActive = if (android.os.Build.VERSION.SDK_INT >= 32) {
            runCatching { am?.spatializer?.let { it.isAvailable && it.isEnabled } == true }.getOrDefault(false)
        } else false
        return BackgroundAudioAudit.Snapshot(
            fgsRunning = isForegroundRunning,
            playbackOngoing = runCatching { isPlaybackOngoing() }.getOrDefault(false),
            playerVolume = p?.volume ?: -1f,
            streamVolume = streamVol,
            streamMax = streamMax,
            hasFocus = focusGuard?.isHoldingFocus() == true,
            ducked = AudioFocusGuard.isDucked,
            audioSessionId = p?.audioSessionId ?: 0,
            effectSessionOpen = AudioFx.isControlSessionOpen(),
            activeConfigs = activeCfgs,
            audioMode = audioMode,
            spatializerActive = spatActive,
        )
    }

    private fun handleAppVisibilityChanged(foreground: Boolean) {
        bgAuditTask?.let { mainHandler.removeCallbacks(it) }
        bgAuditTask = null
        val p = local ?: return
        if (!p.playWhenReady && !p.isPlaying) return
        if (!foreground) {
            focusGuard?.ensureFocusForPlayback()
            if (!SleepTimer.isActive() && !AudioFocusGuard.isDucked && p.volume < 0.99f) {
                p.volume = 1f
            }
            AudioFx.ensureControlSession(this)
            val snap0 = captureAuditSnapshot()
            AppLog.add("ФОН (свёрнуто): ${BackgroundAudioAudit.format(snap0)}")
            val task = Runnable {
                bgAuditTask = null
                val cur = local ?: return@Runnable
                if (App.isForeground || (!cur.playWhenReady && !cur.isPlaying)) return@Runnable
                if (!SleepTimer.isActive() && !AudioFocusGuard.isDucked && cur.volume < 0.99f) {
                    AppLog.add("ФОН (+1.5с): автовосстановление громкости плеера ${"%.2f".format(java.util.Locale.US, cur.volume)} -> 1.00")
                    cur.volume = 1f
                }
                val snap1 = captureAuditSnapshot()
                BackgroundAudioAudit.diffSummary(snap0, snap1)?.let { diff ->
                    AppLog.add("ФОН (+1.5с ИЗМЕНЕНИЕ): $diff")
                }
            }
            bgAuditTask = task
            mainHandler.postDelayed(task, 1_500L)
        } else {
            ensureForegroundWhilePlaying()
            if (!SleepTimer.isActive() && !AudioFocusGuard.isDucked && p.volume < 0.99f) {
                AppLog.add("ФОН (возврат): автовосстановление громкости плеера ${"%.2f".format(java.util.Locale.US, p.volume)} -> 1.00")
                p.volume = 1f
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_ENSURE_FOREGROUND) {
            promoteForegroundNow()
            session?.let { s ->
                if ((local?.mediaItemCount ?: 0) > 0) {
                    onUpdateNotification(s, true)
                }
            }
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onUpdateNotification(session: MediaSession, startInForegroundRequired: Boolean) {
        val p = local
        val keepFg = p != null && ForegroundPlaybackPolicy.shouldKeepForeground(
            isForegroundRunning = isForegroundRunning,
            isAppForeground = App.isForeground,
            playWhenReady = p.playWhenReady,
            playbackState = p.playbackState,
            mediaItemCount = p.mediaItemCount,
        )
        if (!startInForegroundRequired && keepFg) {
            AppLog.add("FGS: удерживаю foreground на стыке/буферизации (fg=${App.isForeground}, state=${p?.playbackState})")
            isForegroundRunning = true
            super.onUpdateNotification(session, true)
            return
        }
        isForegroundRunning = startInForegroundRequired || runCatching { isPlaybackOngoing() }.getOrDefault(false)
        super.onUpdateNotification(session, startInForegroundRequired)
    }

    /**
     * Трансляция на ТВ/колонку (Chromecast): когда подключились — переносим очередь и позицию
     * на телевизор, телефон становится пультом; отключились — играем дальше на телефоне.
     */
    private fun setupCast() {
        val ctx = Cast.context(this) ?: return // нет сервисов Google Play — без трансляции
        val cp = androidx.media3.cast.CastPlayer(ctx, SoundAuraCastConverter())
        cp.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (session?.player === cp && cp.mediaItemCount > 0 && events.containsAny(
                        Player.EVENT_TIMELINE_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION,
                        Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_POSITION_DISCONTINUITY,
                    )
                ) castQueue = queueState(cp)
            }
        })
        cast = cp
        cp.setSessionAvailabilityListener(object : androidx.media3.cast.SessionAvailabilityListener {
            override fun onCastSessionAvailable() { local?.let { switchPlayer(it, cp) } }
            override fun onCastSessionUnavailable() { local?.let { switchPlayer(cp, it) } }
        })
        if (cp.isCastSessionAvailable) local?.let { switchPlayer(it, cp) }
    }

    private fun queueState(player: Player) = QueueState(
        (0 until player.mediaItemCount).map(player::getMediaItemAt),
        player.currentMediaItemIndex,
        player.currentPosition,
        player.playWhenReady,
    )

    private fun switchPlayer(from: Player, to: Player) {
        val s = session ?: return
        if (s.player === to || s.player !== from) return
        val casting = to === cast
        val current = queueState(from)
        // CastPlayer clears its timeline before notifying us that the receiver disconnected.
        val state = if (!casting && current.items.isEmpty()) {
            castQueue?.let { it.copy(position = current.position.takeIf { position -> position > 0 } ?: it.position) } ?: current
        } else current
        val index = state.index.coerceAtLeast(0)
        val prepared = if (casting) {
            val mapped = state.items.map { Cast.castable(this, it) }
            if (state.items.isNotEmpty() && mapped.getOrNull(index) == null) return
            mapped.take(index).count { it != null } to mapped.filterNotNull()
        } else {
            index to state.items.map { item ->
                val originalUri = item.requestMetadata.mediaUri
                if (originalUri == null) item else item.buildUpon().setUri(originalUri).build()
            }
        }
        from.stop()
        castQueue = if (casting) state else null
        Cast.isPlayingRemotely = casting
        s.player = to
        if (prepared.second.isNotEmpty()) {
            to.setMediaItems(prepared.second, prepared.first.coerceAtMost(prepared.second.lastIndex), state.position.coerceAtLeast(0))
            to.prepare()
            to.playWhenReady = state.play
        } else {
            to.clearMediaItems()
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    // Смахнули приложение из недавних: если ничего не играет — закрываемся.
    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = session?.player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        bgAuditTask?.let { mainHandler.removeCallbacks(it) }
        bgAuditTask = null
        if (activeService === this) activeService = null
        ReplayGain.albumDb = null
        ReplayGain.trackDb = null
        Cast.isPlayingRemotely = false
        cast?.setSessionAvailabilityListener(null)
        cast?.release()
        AudioFx.onSkipSilence = null
        PlayerRecovery.stopWatching(this)
        DiscordPresence.disconnect()
        SoundDesk.playing = false
        SoundDesk.measuredKbps = null
        SoundDesk.quality = ""
        SoundDesk.playingKey = null
        AudioFx.release()
        SoundModes.release()
        focusGuard?.release()
        focusGuard = null
        isForegroundRunning = false
        ShakeToSkip.stop()
        local?.release()
        session?.release()
        session = null
        super.onDestroy()
    }

    /**
     * Видео с YouTube при просмотре во время загрузки приходит двумя потоками: картинка и звук.
     * Если у элемента есть ссылка на отдельный звук — склеиваем их на лету.
     */
    private class MergingFactory(
        private val plain: DefaultMediaSourceFactory,
        private val directPlain: DefaultMediaSourceFactory,
        private val aura: DefaultMediaSourceFactory,
        private val refererFactories: java.util.concurrent.ConcurrentHashMap<String, DefaultMediaSourceFactory>,
        private val buildRefererFactory: (String) -> DefaultMediaSourceFactory,
        private val seekable: DefaultMediaSourceFactory,
    ) : MediaSource.Factory {
        @Volatile private var drmProvider: DrmSessionManagerProvider? = null
        @Volatile private var loadErrorPolicy: LoadErrorHandlingPolicy? = null
        override fun setDrmSessionManagerProvider(p: DrmSessionManagerProvider) = apply {
            drmProvider = p
            plain.setDrmSessionManagerProvider(p)
            directPlain.setDrmSessionManagerProvider(p)
            aura.setDrmSessionManagerProvider(p)
            refererFactories.values.forEach { it.setDrmSessionManagerProvider(p) }
            seekable.setDrmSessionManagerProvider(p)
        }
        override fun setLoadErrorHandlingPolicy(p: LoadErrorHandlingPolicy) = apply {
            loadErrorPolicy = p
            plain.setLoadErrorHandlingPolicy(p)
            directPlain.setLoadErrorHandlingPolicy(p)
            aura.setLoadErrorHandlingPolicy(p)
            refererFactories.values.forEach { it.setLoadErrorHandlingPolicy(p) }
            seekable.setLoadErrorHandlingPolicy(p)
        }
        override fun getSupportedTypes() = plain.supportedTypes

        override fun createMediaSource(mediaItem: MediaItem): MediaSource {
            // Свой источник данных — только для «начала с телефона» и для YouTube (чтение кусками).
            // Неперематываемые РФ-каталоги идут через потоковый локальный SeekableStreamDataSource.
            // Остальные РФ-источники (включая HLS Hitplayer) идут с нужным Referer и Split-Routing мимо VPN.
            val u = mediaItem.localConfiguration?.uri
            val urlStr = u?.toString()
            val refFactory = urlStr?.let { Http.refererFor(it) }?.let { ref ->
                refererFactories.getOrPut(ref) {
                    buildRefererFactory(ref).also { created ->
                        drmProvider?.let(created::setDrmSessionManagerProvider)
                        loadErrorPolicy?.let(created::setLoadErrorHandlingPolicy)
                    }
                }
            }
            val base = when {
                u?.scheme == "aura" || u?.host?.endsWith("googlevideo.com") == true -> aura
                SeekableStreamDataSource.needsSeekableProxy(urlStr) -> seekable
                refFactory != null -> refFactory
                urlStr != null && Http.shouldBypassVpn(urlStr) -> directPlain
                else -> plain
            }
            val audio = mediaItem.requestMetadata.extras?.getString(Playback.EXTRA_AUDIO_URL)
            val main = base.createMediaSource(mediaItem)
            if (audio.isNullOrEmpty()) return main
            val audioSource = base.createMediaSource(MediaItem.fromUri(audio))
            return MergingMediaSource(main, audioSource)
        }
    }
}

/**
 * Политика удержания Foreground Service во время воспроизведения и смены треков (HyperOS / Android 17):
 * не даёт системе снять FGS при переходе через STATE_BUFFERING в фоне.
 */
internal object ForegroundPlaybackPolicy {
    fun shouldKeepForeground(
        isForegroundRunning: Boolean,
        isAppForeground: Boolean,
        playWhenReady: Boolean,
        playbackState: Int,
        mediaItemCount: Int,
    ): Boolean {
        if (!playWhenReady || mediaItemCount <= 0) return false
        if (playbackState == Player.STATE_IDLE || playbackState == Player.STATE_ENDED) return false
        return isAppForeground || isForegroundRunning
    }
}
