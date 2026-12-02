package com.nuvio.app.features.audio

import kotlinx.cinterop.ExperimentalForeignApi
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
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.setActive
import platform.AVFoundation.AVPlayer
import platform.AVFoundation.AVPlayerItem
import platform.AVFoundation.AVURLAsset
import platform.AVFoundation.currentItem
import platform.AVFoundation.currentTime
import platform.AVFoundation.duration
import platform.AVFoundation.pause
import platform.AVFoundation.play
import platform.AVFoundation.replaceCurrentItemWithPlayerItem
import platform.AVFoundation.seekToTime
import platform.CoreMedia.CMTimeGetSeconds
import platform.CoreMedia.CMTimeMakeWithSeconds
import platform.Foundation.NSURL

@OptIn(ExperimentalForeignApi::class)
internal actual object AudioPlaybackEngine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(AudioPlaybackState())
    actual val state: StateFlow<AudioPlaybackState> = _state.asStateFlow()

    private var player: AVPlayer? = null
    private var tickerJob: Job? = null
    private var positionListener: ((AudioTrackInfo, Long, Long) -> Unit)? = null

    private fun ensureSession() {
        runCatching {
            val session = AVAudioSession.sharedInstance()
            session.setCategory(AVAudioSessionCategoryPlayback, error = null)
            session.setActive(true, error = null)
        }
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
        val nsUrl = NSURL.URLWithString(track.streamUrl) ?: return
        ensureSession()

        val effectiveQueue = if (queue.isNotEmpty()) queue else listOf(track)
        val idx = effectiveQueue.indexOfFirst { it.id == track.id }.coerceAtLeast(0)

        val asset = AVURLAsset.URLAssetWithURL(nsUrl, options = null)
        val item = AVPlayerItem.playerItemWithAsset(asset)
        val avPlayer = player ?: AVPlayer().also { player = it }
        avPlayer.replaceCurrentItemWithPlayerItem(item)

        if (startPositionMs > 0L) {
            val seconds = startPositionMs.toDouble() / 1000.0
            avPlayer.seekToTime(CMTimeMakeWithSeconds(seconds, preferredTimescale = 1000))
        }
        avPlayer.play()

        _state.update {
            it.copy(
                currentTrack = track,
                queue = effectiveQueue,
                queueIndex = idx,
                isPlaying = true,
                isBuffering = false,
                positionMs = startPositionMs,
                durationMs = track.durationMs,
                errorMessage = null,
            )
        }
        startTicker()
    }

    actual fun togglePlayPause() {
        if (_state.value.isPlaying) pause() else resume()
    }

    actual fun pause() {
        player?.pause()
        _state.update { it.copy(isPlaying = false) }
        stopTicker()
    }

    actual fun resume() {
        ensureSession()
        player?.play()
        _state.update { it.copy(isPlaying = true) }
        startTicker()
    }

    actual fun seekTo(positionMs: Long) {
        val clamped = positionMs.coerceAtLeast(0L)
        val seconds = clamped.toDouble() / 1000.0
        player?.seekToTime(CMTimeMakeWithSeconds(seconds, preferredTimescale = 1000))
        _state.update { it.copy(positionMs = clamped) }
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

    actual fun stop() {
        stopTicker()
        player?.pause()
        player?.replaceCurrentItemWithPlayerItem(null)
        _state.value = AudioPlaybackState()
    }

    actual fun setPositionListener(listener: ((AudioTrackInfo, Long, Long) -> Unit)?) {
        positionListener = listener
    }

    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            while (isActive) {
                val avPlayer = player
                val track = _state.value.currentTrack
                if (avPlayer != null && track != null) {
                    val posSec = CMTimeGetSeconds(avPlayer.currentTime())
                    val durSec = avPlayer.currentItem?.duration?.let { CMTimeGetSeconds(it) } ?: Double.NaN
                    val posMs = if (posSec.isFinite() && posSec >= 0.0) (posSec * 1000.0).toLong() else _state.value.positionMs
                    val durMs = if (durSec.isFinite() && durSec > 0.0) (durSec * 1000.0).toLong() else _state.value.durationMs
                    _state.update { it.copy(positionMs = posMs, durationMs = durMs) }
                    positionListener?.invoke(track, posMs, durMs)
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
