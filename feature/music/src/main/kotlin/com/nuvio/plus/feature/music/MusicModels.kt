package com.nuvio.plus.feature.music

import com.nuvio.plus.core.player.AudioDomain
import com.nuvio.plus.core.player.AudioTrackItem
import kotlinx.serialization.Serializable

@Serializable
data class MusicTrack(
    val id: String,
    val title: String,
    val artist: String,
    val artistId: String = "",
    val album: String = "Single",
    val albumId: String = "",
    val coverUrl: String = "",
    val durationSeconds: Int = 0,
    val explicit: Boolean = false,
    val previewUrl: String? = null,
    val trackNumber: Int? = null,
) {
    val formattedDuration: String
        get() {
            if (durationSeconds <= 0) return "--:--"
            val mins = durationSeconds / 60
            val secs = durationSeconds % 60
            return "%02d:%02d".format(mins, secs)
        }

    fun toAudioTrackItem(
        streamUrl: String,
        headers: Map<String, String> = emptyMap(),
    ): AudioTrackItem = AudioTrackItem(
        id = id,
        title = title,
        subtitle = if (album.isNotBlank() && album != "Single") "$artist • $album" else artist,
        streamUrl = streamUrl,
        artworkUrl = coverUrl.takeIf { it.isNotBlank() },
        domain = AudioDomain.MUSIC,
        headers = headers,
    )
}

@Serializable
data class MusicArtist(
    val id: String,
    val name: String,
    val pictureUrl: String = "",
    val fanCount: Int = 0,
    val albumCount: Int = 0,
)

@Serializable
data class MusicAlbum(
    val id: String,
    val title: String,
    val artistName: String = "Unknown Artist",
    val artistId: String = "",
    val coverUrl: String = "",
    val releaseDate: String = "",
    val trackCount: Int = 0,
    val tracks: List<MusicTrack> = emptyList(),
)

@Serializable
data class MusicPlaylist(
    val id: String,
    val title: String,
    val description: String = "",
    val coverUrl: String = "",
    val trackCount: Int = 0,
    val creatorName: String = "Deezer",
    val tracks: List<MusicTrack> = emptyList(),
)

@Serializable
data class MusicGenre(
    val id: String,
    val name: String,
    val pictureUrl: String = "",
)

data class MusicHomeFeed(
    val tracks: List<MusicTrack> = emptyList(),
    val albums: List<MusicAlbum> = emptyList(),
    val artists: List<MusicArtist> = emptyList(),
    val playlists: List<MusicPlaylist> = emptyList(),
)

data class MusicSearchData(
    val tracks: List<MusicTrack> = emptyList(),
    val artists: List<MusicArtist> = emptyList(),
    val albums: List<MusicAlbum> = emptyList(),
    val playlists: List<MusicPlaylist> = emptyList(),
) {
    val isEmpty: Boolean
        get() = tracks.isEmpty() && artists.isEmpty() && albums.isEmpty() && playlists.isEmpty()

    companion object {
        val Empty = MusicSearchData()
    }
}

data class MusicArtistDetails(
    val artist: MusicArtist,
    val topTracks: List<MusicTrack>,
    val albums: List<MusicAlbum>,
    val relatedArtists: List<MusicArtist>,
)

data class MusicAlbumDetails(
    val album: MusicAlbum,
    val tracks: List<MusicTrack>,
)

data class MusicPlaylistDetails(
    val playlist: MusicPlaylist,
    val tracks: List<MusicTrack>,
)

data class LyricsWord(
    val timestampMs: Long,
    val text: String,
)

data class LyricsLine(
    val timestampMs: Long,
    val text: String,
    val words: List<LyricsWord> = emptyList(),
)

data class LyricsData(
    val trackId: String = "",
    val isSynced: Boolean = false,
    val lines: List<LyricsLine> = emptyList(),
    val plainLyrics: String = "",
) {
    fun activeLineIndex(positionMs: Long, leadMs: Long = 0L): Int {
        if (!isSynced || lines.isEmpty()) return -1
        val effectivePos = (positionMs + leadMs).coerceAtLeast(0L)
        for (i in lines.indices.reversed()) {
            if (effectivePos >= lines[i].timestampMs) {
                return i
            }
        }
        return -1
    }

    companion object {
        val Empty = LyricsData()
    }
}

data class ResolvedAudioStream(
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val isPreviewFallback: Boolean = false,
)
