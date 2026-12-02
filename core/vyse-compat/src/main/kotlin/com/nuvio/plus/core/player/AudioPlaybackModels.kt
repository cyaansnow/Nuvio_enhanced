package com.nuvio.plus.core.player

enum class AudioDomain {
    MUSIC,
    AUDIOBOOK,
}

enum class AudioRepeatMode {
    OFF,
    ALL,
    ONE,
}

data class AudioTrackItem(
    val id: String,
    val title: String,
    val subtitle: String,
    val streamUrl: String,
    val artworkUrl: String? = null,
    val domain: AudioDomain = AudioDomain.MUSIC,
    val headers: Map<String, String> = emptyMap(),
)

data class AudioPlaybackState(
    val queue: List<AudioTrackItem> = emptyList(),
    val currentIndex: Int = -1,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playbackSpeed: Float = 1.0f,
    val sleepTimerRemainingMs: Long? = null,
    val sleepAtChapterEnd: Boolean = false,
    val shuffleEnabled: Boolean = false,
    val repeatMode: AudioRepeatMode = AudioRepeatMode.OFF,
    val autoplayEnabled: Boolean = true,
    val autoAddedTrackIds: Set<String> = emptySet(),
    val errorMessage: String? = null,
) {
    val currentTrack: AudioTrackItem?
        get() = queue.getOrNull(currentIndex)
}
