package com.nuvio.plus.feature.audiobooks

import com.nuvio.plus.core.player.AudioDomain
import com.nuvio.plus.core.player.AudioTrackItem
import kotlinx.serialization.Serializable

/**
 * Supported audiobook scraper/catalog sources ported from VyseTV.
 */
enum class AudiobookSource(
    val id: String,
    val displayName: String,
) {
    BOOK_AUDIO("bookaudiobooks", "BookAudiobooks"),
    GOLDEN("goldenaudiobooks", "GoldenAudiobooks"),
    FULL_LENGTH("fulllengthaudiobooks", "FullLengthAudiobooks"),
    HOT("hotaudiobooks", "HotAudiobooks"),
    AUDIOZAIC("audiozaic", "Audiozaic"),
    AUDIO_AZ("audioaz", "AudioAZ"),
    AUDIOBOOKS_4_SOUL("audiobooks4soul", "Audiobooks4Soul"),
    AUDIONEST("audionest", "Audionest"),
    ;

    companion object {
        fun displayNameFor(sourceId: String): String =
            entries.firstOrNull { it.id.equals(sourceId, ignoreCase = true) }?.displayName
                ?: sourceId.replaceFirstChar { it.uppercase() }
    }
}

/**
 * Search/catalog audiobook entry.
 */
@Serializable
data class AudiobookItem(
    val id: String,
    val title: String,
    val source: String,
    val pageUrl: String,
    val coverUrl: String? = null,
    val bookId: String = pageUrl,
) {
    val sourceDisplayName: String
        get() = AudiobookSource.displayNameFor(source)

    fun toDetailsRoute(): AudiobookDetailsRoute = AudiobookDetailsRoute(
        id = id,
        source = source,
        title = title,
        pageUrl = pageUrl,
        coverUrl = coverUrl,
    )
}

/**
 * Playable audiobook chapter or part with optional request headers for Media3 playback.
 */
@Serializable
data class AudiobookChapter(
    val title: String,
    val streamUrl: String,
    val headers: Map<String, String> = emptyMap(),
) {
    fun toAudioTrackItem(
        bookId: String,
        bookTitle: String,
        coverUrl: String?,
        chapterIndex: Int,
    ): AudioTrackItem = AudioTrackItem(
        id = "$bookId#chapter_$chapterIndex",
        title = title,
        subtitle = bookTitle,
        streamUrl = streamUrl,
        artworkUrl = coverUrl?.takeIf { it.isNotBlank() },
        domain = AudioDomain.AUDIOBOOK,
        headers = headers,
    )
}

/**
 * Persisted playback checkpoint for a single audiobook.
 */
@Serializable
data class AudiobookProgress(
    val bookId: String,
    val chapterIndex: Int = 0,
    val positionMs: Long = 0L,
    val updatedAtMs: Long = 0L,
)

/**
 * Recent audiobook entry combining metadata and last saved playback position.
 */
@Serializable
data class AudiobookHistoryEntry(
    val book: AudiobookItem,
    val chapterIndex: Int = 0,
    val positionMs: Long = 0L,
    val updatedAtMs: Long = 0L,
)

/**
 * Timestamped bookmark within an audiobook chapter.
 */
@Serializable
data class AudiobookBookmark(
    val id: String,
    val bookId: String,
    val chapterIndex: Int,
    val positionMs: Long,
    val label: String,
    val createdAtMs: Long = 0L,
)

/**
 * Curated or scraped browse shelf displayed on [AudiobooksHomeScreen].
 */
data class AudiobookBrowseShelf(
    val title: String,
    val books: List<AudiobookItem>,
)
