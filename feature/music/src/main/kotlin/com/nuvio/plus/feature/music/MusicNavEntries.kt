package com.nuvio.plus.feature.music

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.nuvio.plus.core.database.LocalPreferencesStore
import com.nuvio.plus.core.player.AudioPlaybackController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class PendingMusicArtistRequest(
    val artistId: String?,
    val artistName: String,
)

object MusicPendingArtistNavigation {
    private val _pending = MutableStateFlow<PendingMusicArtistRequest?>(null)
    val pending: StateFlow<PendingMusicArtistRequest?> = _pending.asStateFlow()

    fun request(artistId: String?, artistName: String) {
        if (artistId.isNullOrBlank() && artistName.isBlank()) return
        _pending.value = PendingMusicArtistRequest(artistId = artistId, artistName = artistName)
    }

    fun clear() {
        _pending.value = null
    }
}

/**
 * Registers `:feature:music` destinations in the app's Navigation 3 entry provider.
 */
fun EntryProviderScope<NavKey>.musicNavEntries(
    deezerClient: DeezerApiClient,
    lyricsService: LyricsService,
    audioResolver: YoutubeAudioResolver,
    audioController: AudioPlaybackController,
    preferencesStore: LocalPreferencesStore,
    ytMusicClient: YtMusicClient = YtMusicClient(),
    onOpenPlayer: () -> Unit,
    onBack: () -> Unit,
    onOpenMusicHome: (() -> Unit)? = null,
) {
    entry<MusicHomeRoute> {
        MusicHomeScreen(
            deezerClient = deezerClient,
            audioResolver = audioResolver,
            audioController = audioController,
            preferencesStore = preferencesStore,
            ytMusicClient = ytMusicClient,
            onOpenPlayer = onOpenPlayer,
        )
    }

    entry<MusicPlayerRoute> {
        MusicPlayerScreen(
            audioController = audioController,
            lyricsService = lyricsService,
            onBack = onBack,
            audioResolver = audioResolver,
            preferencesStore = preferencesStore,
            ytMusicClient = ytMusicClient,
            onOpenArtist = { artistId, artistName ->
                MusicPendingArtistNavigation.request(artistId = artistId, artistName = artistName)
                val openHome = onOpenMusicHome
                if (openHome != null) {
                    openHome()
                } else {
                    onBack()
                }
            },
        )
    }
}
