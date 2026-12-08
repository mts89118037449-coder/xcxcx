package com.zagruzchik.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player

/**
 * AudioTrack & Network Auto-Recovery engine for ExoPlayer / Media3 playback.
 * Handles transient AudioTrack failures with bounded retries and automatically
 * resumes stalled network playback when connectivity returns.
 */
object PlayerRecovery {
    internal const val PENDING_TTL_MS = 3L * 60_000L
    internal const val NETWORK_DEBOUNCE_MS = 600L
    internal const val AUDIO_RETRY_DELAY_MS = 350L
    internal const val AUDIO_RETRY_WINDOW_MS = 15_000L
    internal const val AUDIO_RETRY_MAX = 2

    private val main by lazy { Handler(Looper.getMainLooper()) }
    internal var clock: () -> Long = { System.currentTimeMillis() }

    private val lock = Any()
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var pendingOnOnline: (() -> Unit)? = null
    private var pendingSetAtMs: Long = 0L
    private var debounceRunnable: Runnable? = null

    private var audioRetryWindowStartMs: Long = 0L
    private var audioRetryCount: Int = 0

    fun waitingForAudio(playWhenReady: Boolean, state: Int): Boolean =
        playWhenReady && state == Player.STATE_BUFFERING

    fun isAudioOutputError(code: Int): Boolean = when (code) {
        PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
        PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED,
        PlaybackException.ERROR_CODE_AUDIO_TRACK_OFFLOAD_INIT_FAILED,
        PlaybackException.ERROR_CODE_AUDIO_TRACK_OFFLOAD_WRITE_FAILED -> true
        else -> false
    }

    fun isNetworkError(code: Int): Boolean = when (code) {
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
        PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE -> true
        else -> false
    }

    fun hasNetwork(ctx: Context): Boolean = runCatching {
        val cm = ctx.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return true
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }.getOrDefault(true)

    fun watchNetwork(ctx: Context) {
        val cm = ctx.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return
        val cb = synchronized(lock) {
            if (networkCallback != null) return
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    onNetworkAvailable()
                }
            }.also { networkCallback = it }
        }
        val ok = runCatching { cm.registerDefaultNetworkCallback(cb) }.isSuccess
        if (!ok) {
            synchronized(lock) {
                if (networkCallback === cb) networkCallback = null
            }
        }
    }

    fun stopWatching(ctx: Context) {
        val cb = synchronized(lock) {
            networkCallback.also { networkCallback = null }
        } ?: return
        val cm = ctx.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return
        runCatching { cm.unregisterNetworkCallback(cb) }
    }

    fun scheduleNetworkResume(onOnline: () -> Unit) {
        synchronized(lock) {
            pendingOnOnline = onOnline
            pendingSetAtMs = clock()
        }
    }

    fun clearPending() {
        val toCancel = synchronized(lock) {
            pendingOnOnline = null
            pendingSetAtMs = 0L
            debounceRunnable.also { debounceRunnable = null }
        }
        if (toCancel != null) {
            main.removeCallbacks(toCancel)
        }
    }

    fun tryAudioTrackRecover(player: Player, errorCode: Int): Boolean {
        if (!isAudioOutputError(errorCode)) return false
        if (!consumeAudioRetrySlot()) return false
        main.postDelayed({
            runCatching {
                player.prepare()
                player.play()
            }
        }, AUDIO_RETRY_DELAY_MS)
        return true
    }

    internal fun consumeAudioRetrySlot(nowMs: Long = clock()): Boolean = synchronized(lock) {
        if (audioRetryWindowStartMs == 0L || nowMs - audioRetryWindowStartMs > AUDIO_RETRY_WINDOW_MS) {
            audioRetryWindowStartMs = nowMs
            audioRetryCount = 0
        }
        if (audioRetryCount >= AUDIO_RETRY_MAX) return false
        audioRetryCount++
        true
    }

    internal fun takePendingIfFresh(nowMs: Long = clock()): (() -> Unit)? = synchronized(lock) {
        val cb = pendingOnOnline ?: return null
        val age = nowMs - pendingSetAtMs
        pendingOnOnline = null
        pendingSetAtMs = 0L
        if (age in 0L..PENDING_TTL_MS) cb else null
    }

    internal fun hasPending(nowMs: Long = clock()): Boolean = synchronized(lock) {
        pendingOnOnline != null && (nowMs - pendingSetAtMs) in 0L..PENDING_TTL_MS
    }

    internal fun resetForTest() {
        synchronized(lock) {
            pendingOnOnline = null
            pendingSetAtMs = 0L
            debounceRunnable = null
            audioRetryWindowStartMs = 0L
            audioRetryCount = 0
        }
        clock = { System.currentTimeMillis() }
    }

    private fun onNetworkAvailable() {
        if (!hasPending()) return
        val previous: Runnable?
        val next = Runnable {
            synchronized(lock) { debounceRunnable = null }
            takePendingIfFresh()?.let { cb -> runCatching { cb() } }
        }
        synchronized(lock) {
            previous = debounceRunnable
            debounceRunnable = next
        }
        if (previous != null) main.removeCallbacks(previous)
        main.postDelayed(next, NETWORK_DEBOUNCE_MS)
    }
}
