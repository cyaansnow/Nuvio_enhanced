package com.nuvio.plus.core.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

interface AudioPlaybackController {
    val state: StateFlow<AudioPlaybackState>
    fun playQueue(tracks: List<AudioTrackItem>, startIndex: Int = 0, startPositionMs: Long = 0L)
    fun playQueueShuffled(tracks: List<AudioTrackItem>) = playQueue(tracks.shuffled(), 0, 0L)
    fun updateTrackStream(trackId: String, streamUrl: String, headers: Map<String, String> = emptyMap()) = Unit
    fun setLazyTrackResolver(resolver: (suspend (AudioTrackItem) -> AudioTrackItem?)?) = Unit
    fun setAutoplayExtensionProvider(provider: (suspend (AudioTrackItem, Set<String>) -> List<AudioTrackItem>)?) = Unit
    fun addNext(track: AudioTrackItem) = Unit
    fun addToQueue(track: AudioTrackItem) = Unit
    fun removeFromQueue(index: Int) = Unit
    fun moveQueueItem(fromIndex: Int, toIndex: Int) = Unit
    fun toggleShuffle() = Unit
    fun cycleRepeat() = Unit
    fun setAutoplayEnabled(enabled: Boolean) = Unit
    fun extendQueue(tracks: List<AudioTrackItem>, asAutoAdded: Boolean = true) = Unit
    fun jumpToQueueIndex(index: Int) = Unit
    fun togglePlayPause()
    fun skipNext()
    fun skipPrevious()
    fun seekTo(positionMs: Long)
    fun setPlaybackSpeed(speed: Float)
    fun startSleepTimer(durationMs: Long)
    fun startSleepTimerEndOfChapter() = Unit
    fun cancelSleepTimer()
    fun stop()
    fun release()
}

class InMemoryAudioPlaybackController : AudioPlaybackController {
    private val _state = MutableStateFlow(AudioPlaybackState())
    override val state: StateFlow<AudioPlaybackState> = _state.asStateFlow()

    override fun playQueue(tracks: List<AudioTrackItem>, startIndex: Int, startPositionMs: Long) {
        if (tracks.isEmpty()) return
        val idx = startIndex.coerceIn(0, tracks.lastIndex)
        _state.update {
            it.copy(
                queue = tracks,
                currentIndex = idx,
                isPlaying = true,
                positionMs = startPositionMs.coerceAtLeast(0L),
            )
        }
    }

    override fun togglePlayPause() {
        _state.update { it.copy(isPlaying = !it.isPlaying) }
    }

    override fun skipNext() {
        _state.update { s ->
            if (s.queue.isEmpty()) s
            else s.copy(currentIndex = (s.currentIndex + 1).coerceAtMost(s.queue.lastIndex), positionMs = 0L)
        }
    }

    override fun skipPrevious() {
        _state.update { s ->
            if (s.queue.isEmpty()) s
            else s.copy(currentIndex = (s.currentIndex - 1).coerceAtLeast(0), positionMs = 0L)
        }
    }

    override fun seekTo(positionMs: Long) {
        _state.update { it.copy(positionMs = positionMs.coerceAtLeast(0L)) }
    }

    override fun setPlaybackSpeed(speed: Float) {
        _state.update { it.copy(playbackSpeed = speed.coerceIn(0.5f, 3.0f)) }
    }

    override fun startSleepTimer(durationMs: Long) {
        _state.update { it.copy(sleepTimerRemainingMs = durationMs.coerceAtLeast(0L), sleepAtChapterEnd = false) }
    }

    override fun startSleepTimerEndOfChapter() {
        _state.update { it.copy(sleepTimerRemainingMs = null, sleepAtChapterEnd = true) }
    }

    override fun cancelSleepTimer() {
        _state.update { it.copy(sleepTimerRemainingMs = null, sleepAtChapterEnd = false) }
    }

    override fun stop() {
        _state.update { AudioPlaybackState() }
    }

    override fun release() {
        stop()
    }
}
