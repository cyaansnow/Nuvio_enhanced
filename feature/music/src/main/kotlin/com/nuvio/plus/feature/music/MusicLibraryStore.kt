package com.nuvio.plus.feature.music

import com.nuvio.plus.core.database.LocalPreferencesStore
import com.nuvio.plus.core.network.HttpClientProvider
import com.nuvio.plus.core.player.AudioTrackItem
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.util.UUID

/**
 * Local user-created playlist stored in [LocalPreferencesStore].
 */
@Serializable
data class LocalMusicPlaylist(
    val id: String,
    val name: String,
    val tracks: List<MusicTrack> = emptyList(),
)

/**
 * Named horizontal shelf shown on [MusicHomeScreen].
 */
data class MusicHomeShelf(
    val title: String,
    val tracks: List<MusicTrack>,
)

/**
 * Local-first persistence and queue builder for Music (Liked Songs, Custom Playlists, Recents, Lazy YT queue).
 */
object MusicLibraryStore {
    const val PREF_RECENT_TRACKS = "music.recent_tracks"
    const val PREF_LIKED_TRACKS = "music.liked_tracks"
    const val PREF_CUSTOM_PLAYLISTS = "music.custom_playlists"
    const val LAZY_YT_SCHEME = "yt://"
    private const val MAX_RECENT = 20

    private val json = HttpClientProvider.json

    fun loadRecentTracks(store: LocalPreferencesStore): List<MusicTrack> =
        decodeTracks(store.getString(PREF_RECENT_TRACKS, ""))

    fun saveRecentTrack(store: LocalPreferencesStore, track: MusicTrack): List<MusicTrack> {
        val updated = (listOf(track) + loadRecentTracks(store).filterNot { it.id == track.id }).take(MAX_RECENT)
        store.putString(PREF_RECENT_TRACKS, encodeTracks(updated))
        return updated
    }

    fun loadLikedTracks(store: LocalPreferencesStore): List<MusicTrack> =
        decodeTracks(store.getString(PREF_LIKED_TRACKS, ""))

    fun isLiked(store: LocalPreferencesStore, trackId: String): Boolean =
        loadLikedTracks(store).any { it.id == trackId }

    fun toggleLikedTrack(store: LocalPreferencesStore, track: MusicTrack): List<MusicTrack> {
        val current = loadLikedTracks(store)
        val exists = current.any { it.id == track.id }
        val updated = if (exists) current.filterNot { it.id == track.id } else listOf(track) + current
        store.putString(PREF_LIKED_TRACKS, encodeTracks(updated))
        return updated
    }

    fun removeLikedTrack(store: LocalPreferencesStore, trackId: String): List<MusicTrack> {
        val updated = loadLikedTracks(store).filterNot { it.id == trackId }
        store.putString(PREF_LIKED_TRACKS, encodeTracks(updated))
        return updated
    }

    fun removeRecentTrack(store: LocalPreferencesStore, trackId: String): List<MusicTrack> {
        val updated = loadRecentTracks(store).filterNot { it.id == trackId }
        store.putString(PREF_RECENT_TRACKS, encodeTracks(updated))
        return updated
    }

    fun loadPlaylists(store: LocalPreferencesStore): List<LocalMusicPlaylist> {
        val raw = store.getString(PREF_CUSTOM_PLAYLISTS, "")
        if (raw.isBlank()) return emptyList()
        return runCatching {
            json.decodeFromString(ListSerializer(LocalMusicPlaylist.serializer()), raw)
        }.getOrDefault(emptyList())
    }

    fun createPlaylist(store: LocalPreferencesStore, name: String): LocalMusicPlaylist? {
        val trimmed = name.trim()
        if (trimmed.isBlank()) return null
        val current = loadPlaylists(store)
        current.firstOrNull { it.name.equals(trimmed, ignoreCase = true) }?.let { return it }
        val created = LocalMusicPlaylist(
            id = "mpl_${UUID.randomUUID().toString().take(8)}",
            name = trimmed,
            tracks = emptyList(),
        )
        savePlaylists(store, current + created)
        return created
    }

    fun deletePlaylist(store: LocalPreferencesStore, playlistId: String) {
        val updated = loadPlaylists(store).filterNot { it.id == playlistId }
        savePlaylists(store, updated)
    }

    fun addTrackToPlaylist(store: LocalPreferencesStore, playlistId: String, track: MusicTrack) {
        val updated = loadPlaylists(store).map { pl ->
            if (pl.id == playlistId && pl.tracks.none { it.id == track.id }) {
                pl.copy(tracks = pl.tracks + track)
            } else {
                pl
            }
        }
        savePlaylists(store, updated)
    }

    fun removeTrackFromPlaylist(store: LocalPreferencesStore, playlistId: String, trackId: String) {
        val updated = loadPlaylists(store).map { pl ->
            if (pl.id == playlistId) {
                pl.copy(tracks = pl.tracks.filterNot { it.id == trackId })
            } else {
                pl
            }
        }
        savePlaylists(store, updated)
    }

    /**
     * Builds a full queue from [contextTracks] putting the already-resolved URL on [clickedTrack]
     * and leaving unresolved tracks as `yt://<id>` lazy placeholders to resolve on demand.
     */
    fun buildLazyPlayableQueue(
        clickedTrack: MusicTrack,
        resolvedStream: ResolvedAudioStream,
        contextTracks: List<MusicTrack>,
    ): List<AudioTrackItem> {
        val result = mutableListOf<AudioTrackItem>()
        for (item in contextTracks) {
            if (item.id == clickedTrack.id) {
                result.add(clickedTrack.toAudioTrackItem(resolvedStream.url, resolvedStream.headers))
            } else {
                val url = item.previewUrl?.takeIf { it.isNotBlank() } ?: "$LAZY_YT_SCHEME${item.id}"
                result.add(item.toAudioTrackItem(url))
            }
        }
        if (result.none { it.id == clickedTrack.id }) {
            result.add(0, clickedTrack.toAudioTrackItem(resolvedStream.url, resolvedStream.headers))
        }
        return result
    }

    private fun decodeTracks(raw: String): List<MusicTrack> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            json.decodeFromString(ListSerializer(MusicTrack.serializer()), raw)
        }.getOrDefault(emptyList())
    }

    private fun encodeTracks(tracks: List<MusicTrack>): String =
        runCatching { json.encodeToString(ListSerializer(MusicTrack.serializer()), tracks) }.getOrDefault("[]")

    private fun savePlaylists(store: LocalPreferencesStore, playlists: List<LocalMusicPlaylist>) {
        runCatching {
            store.putString(
                PREF_CUSTOM_PLAYLISTS,
                json.encodeToString(ListSerializer(LocalMusicPlaylist.serializer()), playlists),
            )
        }
    }
}
