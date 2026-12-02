package com.nuvio.plus.feature.music

import com.nuvio.plus.core.database.InMemoryPreferencesStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicLibraryStoreTest {

    @Test
    fun `persists liked tracks custom playlists and builds lazy youtube queue`() {
        val store = InMemoryPreferencesStore()
        val track1 = MusicTrack(
            id = "yt_abc123",
            title = "Midnight City",
            artist = "M83",
            durationSeconds = 243,
        )
        val track2 = MusicTrack(
            id = "yt_xyz789",
            title = "Wait",
            artist = "M83",
            durationSeconds = 340,
        )

        val liked = MusicLibraryStore.toggleLikedTrack(store, track1)
        assertTrue(liked.any { it.id == track1.id })
        assertTrue(MusicLibraryStore.isLiked(store, track1.id))

        val playlist = MusicLibraryStore.createPlaylist(store, "Late Night Drive")!!
        MusicLibraryStore.addTrackToPlaylist(store, playlist.id, track1)
        MusicLibraryStore.addTrackToPlaylist(store, playlist.id, track2)
        assertEquals(2, MusicLibraryStore.loadPlaylists(store).single().tracks.size)

        val resolved = ResolvedAudioStream(url = "https://cdn.example.com/audio.webm")
        val queue = MusicLibraryStore.buildLazyPlayableQueue(
            clickedTrack = track1,
            resolvedStream = resolved,
            contextTracks = listOf(track1, track2),
        )
        assertEquals(2, queue.size)
        assertEquals("https://cdn.example.com/audio.webm", queue[0].streamUrl)
        assertEquals("yt://yt_xyz789", queue[1].streamUrl)

        MusicLibraryStore.toggleLikedTrack(store, track1)
        assertFalse(MusicLibraryStore.isLiked(store, track1.id))
        MusicLibraryStore.deletePlaylist(store, playlist.id)
        assertTrue(MusicLibraryStore.loadPlaylists(store).isEmpty())
    }
}
