package com.nuvio.app.features.audio

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal actual object AudioPlaybackEngine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(AudioPlaybackState())
    actual val state: StateFlow<AudioPlaybackState> = _state.asStateFlow()

    private var appContext: Context? = null
    private var player: ExoPlayer? = null
    private var tickerJob: Job? = null
    private var positionListener: ((AudioTrackInfo, Long, Long) -> Unit)? = null
    private var onEndedListener: (() -> Unit)? = null
    private var onErrorListener: ((AudioTrackInfo, PlaybackException) -> Unit)? = null
    private var onPrematureEndListener: ((AudioTrackInfo, Long, Long) -> Unit)? = null
    private var onNetworkChangedListener: (() -> Unit)? = null
    private var playHandler: (() -> Unit)? = null
    private var skipNextHandler: (() -> Unit)? = null
    private var skipPreviousHandler: (() -> Unit)? = null
    private var nowPlayingController: AudioNowPlayingController? = null
    private var playbackSpeed: Float = 1.0f
    private var networkCallbackRegistered = false
    @Volatile
    private var activeNetwork: Network? = null
    private var mediaCache: SimpleCache? = null

    @OptIn(UnstableApi::class)
    private fun ensureMediaCache(context: Context): SimpleCache {
        mediaCache?.let { return it }
        val cacheDir = File(context.cacheDir, "nuvio_audio_cache")
        val evictor = LeastRecentlyUsedCacheEvictor(150L * 1024L * 1024L)
        return SimpleCache(cacheDir, evictor, StandaloneDatabaseProvider(context))
            .also { mediaCache = it }
    }

    fun initialize(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        registerNetworkCallbackIfNeeded(ctx)
    }

    private fun registerNetworkCallbackIfNeeded(context: Context) {
        if (networkCallbackRegistered) return
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val previous = activeNetwork
                activeNetwork = network
                if (previous != null && previous != network) {
                    scope.launch { onNetworkChangedListener?.invoke() }
                }
            }

            override fun onLost(network: Network) {
                if (activeNetwork == network) {
                    activeNetwork = null
                }
            }
        }
        runCatching {
            cm.registerDefaultNetworkCallback(callback)
            networkCallbackRegistered = true
        }
    }

    private fun ensureNowPlayingController(): AudioNowPlayingController? {
        nowPlayingController?.let { return it }
        val ctx = appContext ?: return null
        return AudioNowPlayingController(
            context = ctx,
            controls = AudioNowPlayingController.PlaybackControls(
                play = { playHandler?.invoke() ?: resume() },
                pause = { pause() },
                next = { skipNextHandler?.invoke() ?: skipNext() },
                previous = { skipPreviousHandler?.invoke() ?: skipPrevious() },
                stop = { stop() },
                seekTo = { pos -> seekTo(pos) },
            ),
        ).also { nowPlayingController = it }
    }

    private fun syncNowPlaying() {
        val s = _state.value
        val track = s.currentTrack ?: return
        ensureNowPlayingController()?.updateTrack(
            track = track,
            playing = s.isPlaying,
            buffering = s.isBuffering,
            positionMs = s.positionMs,
            durationMs = s.durationMs,
            playbackSpeed = playbackSpeed,
        )
    }

    private fun ensurePlayer(): ExoPlayer? {
        player?.let { return it }
        val ctx = appContext ?: return null
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val created = ExoPlayer.Builder(ctx)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()

        created.addListener(
            object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    _state.update { it.copy(isPlaying = isPlaying) }
                    if (isPlaying) startTicker() else stopTicker()
                    syncNowPlaying()
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    val buffering = playbackState == Player.STATE_BUFFERING
                    val dur = created.duration.takeIf { it > 0L } ?: _state.value.durationMs
                    _state.update { it.copy(isBuffering = buffering, durationMs = dur) }
                    syncNowPlaying()
                    if (playbackState == Player.STATE_ENDED) {
                        val current = _state.value
                        val track = current.currentTrack
                        val pos = created.currentPosition.coerceAtLeast(0L)
                        val prematureListener = onPrematureEndListener
                        if (track != null && prematureListener != null && dur > 30_000L && pos < dur - 10_000L) {
                            prematureListener.invoke(track, pos, dur)
                            return
                        }
                        val listener = onEndedListener
                        if (listener != null && current.queue.size <= 1) {
                            listener.invoke()
                        } else if (current.queueIndex < current.queue.lastIndex) {
                            skipNext()
                        } else {
                            _state.update { it.copy(isPlaying = false) }
                            syncNowPlaying()
                        }
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    android.util.Log.e("AudioPlaybackEngine", "Playback error for ${_state.value.currentTrack?.id}", error)
                    val track = _state.value.currentTrack
                    val willRecover = track != null && onErrorListener != null
                    _state.update {
                        it.copy(
                            isPlaying = false,
                            isBuffering = willRecover,
                            errorMessage = error.message ?: "Audio playback failed.",
                        )
                    }
                    syncNowPlaying()
                    if (track != null) {
                        onErrorListener?.invoke(track, error)
                    }
                }
            },
        )
        player = created
        return created
    }

    actual fun play(
        track: AudioTrackInfo,
        queue: List<AudioTrackInfo>,
        startPositionMs: Long,
    ) {
        if (track.streamUrl.isBlank()) {
            _state.update { it.copy(errorMessage = "No playable audio stream URL.") }
            return
        }
        val effectiveQueue = if (queue.isNotEmpty()) queue else listOf(track)
        val idx = effectiveQueue.indexOfFirst { it.id == track.id }.coerceAtLeast(0)

        _state.update {
            it.copy(
                currentTrack = track,
                queue = effectiveQueue,
                queueIndex = idx,
                isBuffering = true,
                positionMs = startPositionMs,
                durationMs = track.durationMs,
                errorMessage = null,
            )
        }

        val exo = ensurePlayer() ?: return
        val ctx = appContext ?: return
        val httpFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(15_000)
            .setDefaultRequestProperties(track.headers)
        val dataSourceFactory = buildCacheDataSourceFactory(ctx, httpFactory)
        val mediaSource = DefaultMediaSourceFactory(dataSourceFactory)
            .createMediaSource(MediaItem.fromUri(track.streamUrl))

        exo.setMediaSource(mediaSource)
        exo.prepare()
        if (startPositionMs > 0L) {
            exo.seekTo(startPositionMs)
        }
        exo.setPlaybackSpeed(playbackSpeed)
        exo.playWhenReady = true
        exo.play()
        syncNowPlaying()
    }

    actual fun togglePlayPause() {
        val exo = player ?: return
        if (exo.isPlaying) {
            exo.pause()
        } else {
            exo.play()
        }
    }

    actual fun pause() {
        player?.pause()
    }

    actual fun resume() {
        player?.play()
    }

    actual fun seekTo(positionMs: Long) {
        val clamped = positionMs.coerceAtLeast(0L)
        player?.seekTo(clamped)
        _state.update { it.copy(positionMs = clamped) }
        syncNowPlaying()
    }

    actual fun skipNext() {
        val current = _state.value
        val nextIdx = current.queueIndex + 1
        if (nextIdx in current.queue.indices) {
            val next = current.queue[nextIdx]
            if (next.streamUrl.isNotBlank()) {
                play(next, current.queue, 0L)
            }
        }
    }

    actual fun skipPrevious() {
        val current = _state.value
        if (current.positionMs > 4_000L) {
            seekTo(0L)
            return
        }
        val prevIdx = current.queueIndex - 1
        if (prevIdx in current.queue.indices) {
            val prev = current.queue[prevIdx]
            if (prev.streamUrl.isNotBlank()) {
                play(prev, current.queue, 0L)
            }
        }
    }

    @OptIn(UnstableApi::class)
    private fun buildCacheDataSourceFactory(
        context: Context,
        upstreamFactory: DefaultHttpDataSource.Factory,
    ): DataSource.Factory {
        val cache = runCatching { ensureMediaCache(context) }.getOrNull() ?: return upstreamFactory
        return CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(upstreamFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    internal fun markRecoveryFailed() {
        _state.update { it.copy(isPlaying = false, isBuffering = false) }
        syncNowPlaying()
    }

    actual fun stop() {
        stopTicker()
        player?.stop()
        player?.clearMediaItems()
        nowPlayingController?.release()
        nowPlayingController = null
        _state.value = AudioPlaybackState()
    }

    actual fun setPositionListener(listener: ((AudioTrackInfo, Long, Long) -> Unit)?) {
        positionListener = listener
    }

    internal fun setOnEndedListener(listener: (() -> Unit)?) {
        onEndedListener = listener
    }

    internal fun setOnErrorListener(listener: ((AudioTrackInfo, PlaybackException) -> Unit)?) {
        onErrorListener = listener
    }

    internal fun setOnPrematureEndListener(listener: ((AudioTrackInfo, Long, Long) -> Unit)?) {
        onPrematureEndListener = listener
    }

    internal fun setOnNetworkChangedListener(listener: (() -> Unit)?) {
        onNetworkChangedListener = listener
    }

    internal fun setPlayHandler(onPlay: (() -> Unit)?) {
        playHandler = onPlay
    }

    internal fun setSkipHandlers(onNext: (() -> Unit)?, onPrevious: (() -> Unit)?) {
        skipNextHandler = onNext
        skipPreviousHandler = onPrevious
    }

    internal fun setPlaybackSpeed(speed: Float) {
        playbackSpeed = speed.coerceIn(0.5f, 3.0f)
        player?.setPlaybackSpeed(playbackSpeed)
    }

    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            while (isActive) {
                val exo = player
                val track = _state.value.currentTrack
                if (exo != null && track != null) {
                    val pos = exo.currentPosition.coerceAtLeast(0L)
                    val dur = exo.duration.takeIf { it > 0L } ?: _state.value.durationMs
                    _state.update { it.copy(positionMs = pos, durationMs = dur) }
                    positionListener?.invoke(track, pos, dur)
                    syncNowPlaying()
                }
                delay(500L)
            }
        }
    }

    private fun stopTicker() {
        tickerJob?.cancel()
        tickerJob = null
    }
}
