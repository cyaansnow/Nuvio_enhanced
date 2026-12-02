package com.nuvio.app.features.audio

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AudioKind {
    MUSIC,
    AUDIOBOOK,
}

data class AudioTrackInfo(
    val id: String,
    val title: String,
    val subtitle: String,
    val artworkUrl: String? = null,
    val streamUrl: String = "",
    val headers: Map<String, String> = emptyMap(),
    val durationMs: Long = 0L,
    val kind: AudioKind = AudioKind.MUSIC,
    val parentId: String? = null,
    val chapterIndex: Int = 0,
)

data class AudioPlaybackState(
    val currentTrack: AudioTrackInfo? = null,
    val queue: List<AudioTrackInfo> = emptyList(),
    val queueIndex: Int = 0,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val errorMessage: String? = null,
)

internal expect object AudioPlaybackEngine {
    val state: StateFlow<AudioPlaybackState>

    fun play(
        track: AudioTrackInfo,
        queue: List<AudioTrackInfo> = listOf(track),
        startPositionMs: Long = 0L,
    )

    fun togglePlayPause()
    fun pause()
    fun resume()
    fun seekTo(positionMs: Long)
    fun skipNext()
    fun skipPrevious()
    fun stop()
    fun setPositionListener(listener: ((AudioTrackInfo, Long, Long) -> Unit)?)
}

internal object AudioNotificationNavigation {
    private val _openPlayerNonce = MutableStateFlow(0)
    val openPlayerNonce: StateFlow<Int> = _openPlayerNonce.asStateFlow()

    fun requestOpenPlayer() {
        _openPlayerNonce.value += 1
    }
}
