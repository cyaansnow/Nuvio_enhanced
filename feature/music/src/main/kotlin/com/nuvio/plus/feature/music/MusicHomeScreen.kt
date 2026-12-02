package com.nuvio.plus.feature.music

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nuvio.plus.core.database.LocalPreferencesStore
import com.nuvio.plus.core.player.AudioPlaybackController
import com.nuvio.plus.core.ui.components.LocalNuvioBottomChromePadding
import com.nuvio.plus.core.ui.components.NuvioGlassPill
import com.nuvio.plus.core.ui.components.NuvioUnifiedSearchBar
import com.nuvio.plus.core.ui.components.SquareMediaCard
import com.nuvio.plus.core.ui.components.nuvioGlassSurface
import com.nuvio.plus.core.ui.components.nuvioSheetContainerColor
import com.nuvio.plus.core.ui.theme.NuvioPlusTokens
import com.nuvio.plus.core.ui.theme.nuvioColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private object MusicHomeSessionCache {
    @Volatile
    var home: YtMusicHome = YtMusicHome()
}

private sealed interface MusicCollectionView {
    val title: String
    val subtitle: String
    val tracks: List<MusicTrack>

    data class Liked(override val tracks: List<MusicTrack>) : MusicCollectionView {
        override val title: String = "Liked Songs"
        override val subtitle: String = "${tracks.size} favorites"
    }

    data class CustomPlaylist(val playlist: LocalMusicPlaylist) : MusicCollectionView {
        override val title: String = playlist.name
        override val subtitle: String = "${playlist.tracks.size} tracks"
        override val tracks: List<MusicTrack> = playlist.tracks
    }

    data class RemoteCollection(val collection: YtMusicCollection) : MusicCollectionView {
        override val title: String = collection.title
        override val subtitle: String = collection.subtitle.ifBlank { "${collection.tracks.size} tracks" }
        override val tracks: List<MusicTrack> = collection.tracks
    }
}

/**
 * Music discovery screen powered directly by YouTube Music's Web Innertube API
 * (`music.youtube.com` / `WEB_REMIX`), plus Liked Songs, Custom Playlists, and lazy audio queues.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MusicHomeScreen(
    @Suppress("UNUSED_PARAMETER") deezerClient: DeezerApiClient,
    audioResolver: YoutubeAudioResolver,
    audioController: AudioPlaybackController,
    preferencesStore: LocalPreferencesStore,
    onOpenPlayer: () -> Unit,
    modifier: Modifier = Modifier,
    ytMusicClient: YtMusicClient = remember { YtMusicClient() },
) {
    val colors = MaterialTheme.nuvioColors
    val scope = rememberCoroutineScope()

    var ytHome by remember { mutableStateOf(MusicHomeSessionCache.home) }
    var activeMoodTitle by remember { mutableStateOf<String?>(null) }
    var activeMoodShelves by remember { mutableStateOf<List<YtMusicShelf>>(emptyList()) }
    var isLoadingMood by remember { mutableStateOf(false) }

    var recentTracks by remember { mutableStateOf(MusicLibraryStore.loadRecentTracks(preferencesStore)) }
    var likedTracks by remember { mutableStateOf(MusicLibraryStore.loadLikedTracks(preferencesStore)) }
    var customPlaylists by remember { mutableStateOf(MusicLibraryStore.loadPlaylists(preferencesStore)) }

    var searchQuery by remember { mutableStateOf("") }
    var searchSuggestions by remember { mutableStateOf<List<String>>(emptyList()) }
    var searchShelves by remember { mutableStateOf<List<YtMusicShelf>>(emptyList()) }
    var isSearching by remember { mutableStateOf(false) }
    var isLoadingHome by remember { mutableStateOf(ytHome.shelves.isEmpty()) }
    var resolvingTrackId by remember { mutableStateOf<String?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    var activeCollection by remember { mutableStateOf<MusicCollectionView?>(null) }
    var trackForPlaylistAdd by remember { mutableStateOf<MusicTrack?>(null) }
    var showCreatePlaylistDialog by remember { mutableStateOf(false) }
    var newPlaylistName by remember { mutableStateOf("") }
    var searchJob by remember { mutableStateOf<Job?>(null) }
    var searchFilterKind by remember { mutableStateOf<YtMusicItemKind?>(null) }
    var showAllMoodsSheet by remember { mutableStateOf(false) }
    var allMoodGroups by remember { mutableStateOf<List<Pair<String, List<YtMusicMood>>>>(emptyList()) }
    var isLoadingAllMoods by remember { mutableStateOf(false) }

    val likedIdSet = remember(likedTracks) { likedTracks.mapTo(HashSet()) { it.id } }
    val activeTrackId by remember(audioController) {
        audioController.state.map { it.currentTrack?.id }.distinctUntilChanged()
    }.collectAsState(initial = audioController.state.value.currentTrack?.id)
    val pendingArtist by MusicPendingArtistNavigation.pending.collectAsState()

    suspend fun loadYtMusicHome(force: Boolean = false) {
        if (!force && MusicHomeSessionCache.home.shelves.isNotEmpty()) {
            ytHome = MusicHomeSessionCache.home
            isLoadingHome = false
            return
        }
        isLoadingHome = true
        statusMessage = null
        val loaded = try {
            ytMusicClient.getHome(forceRefresh = force)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            YtMusicHome()
        }

        ytHome = loaded
        if (loaded.shelves.isNotEmpty()) {
            MusicHomeSessionCache.home = loaded
        } else {
            statusMessage = "Unable to reach Music right now. Try searching directly."
        }
        isLoadingHome = false
    }

    LaunchedEffect(Unit) {
        likedTracks = MusicLibraryStore.loadLikedTracks(preferencesStore)
        customPlaylists = MusicLibraryStore.loadPlaylists(preferencesStore)
        recentTracks = MusicLibraryStore.loadRecentTracks(preferencesStore)
        loadYtMusicHome()
    }

    LaunchedEffect(searchQuery) {
        val current = searchQuery
        if (current.trim().length < 2) {
            searchSuggestions = emptyList()
            return@LaunchedEffect
        }
        delay(180L)
        val suggestions = try {
            ytMusicClient.suggestions(current)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            emptyList()
        }
        if (searchQuery == current) {
            searchSuggestions = suggestions.filterNot { it.equals(current.trim(), ignoreCase = true) }.take(6)
        }
    }

    fun executeSearch(query: String, filterKind: YtMusicItemKind? = searchFilterKind) {
        searchJob?.cancel()
        searchJob = null
        val trimmed = query.trim()
        searchSuggestions = emptyList()
        if (trimmed.isEmpty()) {
            searchShelves = emptyList()
            isSearching = false
            return
        }
        val job = scope.launch {
            val currentJob = coroutineContext[Job]
            try {
                isSearching = true
                statusMessage = null
                if (filterKind == null) {
                    val found = coroutineScope {
                        ytMusicClient.search(trimmed)
                    }
                    if (searchJob === currentJob) {
                        val topAsItems = listOfNotNull(found.topResult?.takeIf { it.playable })
                        val combined = buildList {
                            if (topAsItems.isNotEmpty()) {
                                add(YtMusicShelf(title = "Top Match", items = topAsItems))
                            }
                            addAll(found.shelves)
                        }
                        searchShelves = combined
                    }
                } else {
                    val filtered = ytMusicClient.searchOnly(trimmed, filterKind)
                    if (searchJob === currentJob) {
                        searchShelves = if (filtered.isNotEmpty()) {
                            listOf(
                                YtMusicShelf(
                                    title = when (filterKind) {
                                        YtMusicItemKind.SONG -> "Songs"
                                        YtMusicItemKind.VIDEO -> "Videos"
                                        YtMusicItemKind.ALBUM -> "Albums"
                                        YtMusicItemKind.ARTIST -> "Artists"
                                        YtMusicItemKind.PLAYLIST -> "Playlists"
                                        YtMusicItemKind.UNKNOWN -> "Results"
                                    },
                                    items = filtered,
                                ),
                            )
                        } else {
                            emptyList()
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                if (searchJob === currentJob) {
                    statusMessage = "Music search failed for \"$trimmed\"."
                }
            } finally {
                if (searchJob === currentJob) {
                    isSearching = false
                    searchJob = null
                }
            }
        }
        searchJob = job
    }

    fun toggleLike(track: MusicTrack) {
        val updated = MusicLibraryStore.toggleLikedTrack(preferencesStore, track)
        likedTracks = updated
        if (activeCollection is MusicCollectionView.Liked) {
            activeCollection = MusicCollectionView.Liked(updated)
        }
    }

    fun playTrackFromList(track: MusicTrack, contextTracks: List<MusicTrack>) {
        if (resolvingTrackId != null) return
        scope.launch {
            resolvingTrackId = track.id
            statusMessage = null
            try {
                val resolved = audioResolver.resolve(track)
                if (resolved == null) {
                    statusMessage = "No playable audio source found for \"${track.title}\"."
                    return@launch
                }

                val queueItems = MusicLibraryStore.buildLazyPlayableQueue(
                    clickedTrack = track,
                    resolvedStream = resolved,
                    contextTracks = contextTracks,
                )
                val startIndex = queueItems.indexOfFirst { it.id == track.id }.coerceAtLeast(0)
                audioController.playQueue(queueItems, startIndex = startIndex)
                recentTracks = MusicLibraryStore.saveRecentTrack(preferencesStore, track)
                onOpenPlayer()
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                statusMessage = t.message ?: "Unable to resolve \"${track.title}\"."
            } finally {
                resolvingTrackId = null
            }
        }
    }

    fun enqueueTrack(track: MusicTrack, playNext: Boolean) {
        val url = track.previewUrl?.takeIf { it.isNotBlank() } ?: "${MusicLibraryStore.LAZY_YT_SCHEME}${track.id}"
        val item = track.toAudioTrackItem(url)
        if (playNext) {
            audioController.addNext(item)
            statusMessage = "Playing next: ${track.title}"
        } else {
            audioController.addToQueue(item)
            statusMessage = "Added to queue: ${track.title}"
        }
    }

    fun startRadioForTrack(track: MusicTrack) {
        if (resolvingTrackId != null) return
        scope.launch {
            resolvingTrackId = track.id
            statusMessage = null
            try {
                val resolved = audioResolver.resolve(track)
                if (resolved == null) {
                    statusMessage = "No playable audio source found for \"${track.title}\"."
                    return@launch
                }
                val radioTracks = try {
                    ytMusicClient.getRadio(track.id)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    emptyList()
                }
                val combined = (listOf(track) + radioTracks).distinctBy { it.id }
                val queueItems = MusicLibraryStore.buildLazyPlayableQueue(
                    clickedTrack = track,
                    resolvedStream = resolved,
                    contextTracks = combined,
                )
                audioController.setAutoplayEnabled(true)
                audioController.playQueue(queueItems, startIndex = 0)
                recentTracks = MusicLibraryStore.saveRecentTrack(preferencesStore, track)
                onOpenPlayer()
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                statusMessage = t.message ?: "Unable to start radio for \"${track.title}\"."
            } finally {
                resolvingTrackId = null
            }
        }
    }

    fun shuffleCollectionTracks(tracks: List<MusicTrack>) {
        if (tracks.isEmpty()) return
        val shuffled = tracks.shuffled()
        playTrackFromList(shuffled.first(), shuffled)
    }

    fun openAllMoodsAndGenres() {
        showAllMoodsSheet = true
        if (allMoodGroups.isNotEmpty() || isLoadingAllMoods) return
        scope.launch {
            isLoadingAllMoods = true
            allMoodGroups = try {
                ytMusicClient.getMoodsAndGenres()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                emptyList()
            }
            isLoadingAllMoods = false
        }
    }

    fun openArtistPage(artistId: String?, artistName: String) {
        val trimmedName = artistName.trim()
        if (artistId.isNullOrBlank() && trimmedName.isBlank()) return
        scope.launch {
            resolvingTrackId = "artist:${artistId ?: trimmedName}"
            statusMessage = null
            activeMoodTitle = null
            try {
                var collection = artistId?.takeIf { it.isNotBlank() }?.let { id ->
                    runCatching { ytMusicClient.getArtist(id) }.getOrNull()
                }
                if (collection == null && trimmedName.isNotBlank()) {
                    val artistResults = runCatching {
                        ytMusicClient.searchOnly(trimmedName, YtMusicItemKind.ARTIST)
                    }.getOrDefault(emptyList())
                    val matchedArtistId = artistResults.firstOrNull()?.id?.takeIf { it.isNotBlank() }
                    if (matchedArtistId != null) {
                        collection = runCatching { ytMusicClient.getArtist(matchedArtistId) }.getOrNull()
                    }
                }
                if (collection == null && trimmedName.isNotBlank()) {
                    val tracks = runCatching { ytMusicClient.searchTracks(trimmedName, limit = 25) }.getOrDefault(emptyList())
                    if (tracks.isNotEmpty()) {
                        collection = YtMusicCollection(
                            kind = YtMusicItemKind.ARTIST,
                            id = artistId ?: trimmedName,
                            title = trimmedName,
                            subtitle = "${tracks.size} tracks",
                            coverUrl = tracks.firstOrNull()?.coverUrl.orEmpty(),
                            tracks = tracks,
                        )
                    }
                }
                if (collection != null && collection.tracks.isNotEmpty()) {
                    searchQuery = ""
                    searchShelves = emptyList()
                    searchSuggestions = emptyList()
                    activeCollection = MusicCollectionView.RemoteCollection(collection)
                } else {
                    statusMessage = "No songs found for \"$trimmedName\"."
                }
            } catch (e: CancellationException) {
                throw e
            } finally {
                resolvingTrackId = null
            }
        }
    }

    LaunchedEffect(pendingArtist) {
        val req = pendingArtist ?: return@LaunchedEffect
        MusicPendingArtistNavigation.clear()
        openArtistPage(artistId = req.artistId, artistName = req.artistName)
    }

    fun openYtMusicItem(item: YtMusicItem, shelfItems: List<YtMusicItem>) {
        val track = item.toMusicTrack()
        if (track != null) {
            val queue = shelfItems.mapNotNull { it.toMusicTrack() }.ifEmpty { listOf(track) }
            playTrackFromList(track, queue)
            return
        }
        if (resolvingTrackId != null) return
        scope.launch {
            resolvingTrackId = item.id
            statusMessage = null
            try {
                val collection = when (item.kind) {
                    YtMusicItemKind.ALBUM -> ytMusicClient.getAlbum(item.id)
                    YtMusicItemKind.PLAYLIST -> ytMusicClient.getPlaylist(item.playlistId ?: item.id)
                    YtMusicItemKind.ARTIST -> ytMusicClient.getArtist(item.id)
                    else -> ytMusicClient.getPlaylist(item.playlistId ?: item.id)
                        ?: ytMusicClient.getAlbum(item.id)
                }
                if (collection != null && collection.tracks.isNotEmpty()) {
                    activeCollection = MusicCollectionView.RemoteCollection(collection)
                } else {
                    statusMessage = "No tracks available for \"${item.title}\"."
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                statusMessage = t.message ?: "Unable to open \"${item.title}\"."
            } finally {
                resolvingTrackId = null
            }
        }
    }

    fun openMoodOrBrowse(title: String, browseId: String, params: String? = null) {
        if (activeMoodTitle == title && activeMoodShelves.isNotEmpty()) {
            activeMoodTitle = null
            activeMoodShelves = emptyList()
            return
        }
        scope.launch {
            isLoadingMood = true
            statusMessage = null
            val shelves = try {
                ytMusicClient.getShelvesPage(browseId, params = params)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                emptyList()
            }
            isLoadingMood = false
            if (shelves.isNotEmpty()) {
                activeMoodTitle = title
                activeMoodShelves = shelves
            } else {
                statusMessage = "Unable to load \"$title\" right now."
            }
        }
    }

    val currentCollection = activeCollection
    if (currentCollection != null) {
        Column(
            modifier = modifier.fillMaxSize(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = { activeCollection = null }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back",
                            tint = colors.textPrimary,
                        )
                    }
                    Column {
                        Text(
                            text = currentCollection.title,
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                            color = colors.textPrimary,
                        )
                        Text(
                            text = currentCollection.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                }
                if (currentCollection is MusicCollectionView.CustomPlaylist) {
                    IconButton(onClick = {
                        MusicLibraryStore.deletePlaylist(preferencesStore, currentCollection.playlist.id)
                        customPlaylists = MusicLibraryStore.loadPlaylists(preferencesStore)
                        activeCollection = null
                    }) {
                        Icon(
                            imageVector = Icons.Rounded.Delete,
                            contentDescription = "Delete Playlist",
                            tint = colors.error,
                        )
                    }
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = maxOf(148.dp, LocalNuvioBottomChromePadding.current + 12.dp)),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (currentCollection.tracks.isNotEmpty()) {
                    item(key = "col_play_all") {
                        Row(
                            modifier = Modifier
                                .padding(horizontal = 16.dp, vertical = 6.dp)
                                .fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Button(
                                onClick = {
                                    playTrackFromList(currentCollection.tracks.first(), currentCollection.tracks)
                                },
                                enabled = resolvingTrackId == null,
                                shape = RoundedCornerShape(NuvioPlusTokens.Radius.pill),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = colors.accent,
                                    contentColor = colors.onAccent,
                                ),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Play All (${currentCollection.tracks.size})")
                            }
                            OutlinedButton(
                                onClick = { shuffleCollectionTracks(currentCollection.tracks) },
                                enabled = resolvingTrackId == null,
                                shape = RoundedCornerShape(NuvioPlusTokens.Radius.pill),
                                modifier = Modifier.weight(0.75f),
                            ) {
                                Icon(Icons.Rounded.Shuffle, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Shuffle")
                            }
                        }
                    }
                }
                itemsIndexed(
                    items = currentCollection.tracks,
                    key = { idx, tr -> "col_${tr.id}_$idx" },
                ) { _, track ->
                    MusicTrackRow(
                        track = track,
                        isPlaying = track.id == activeTrackId,
                        isLiked = track.id in likedIdSet,
                        isResolving = resolvingTrackId == track.id,
                        onToggleLike = { toggleLike(track) },
                        onAddToPlaylist = { trackForPlaylistAdd = track },
                        onPlayNext = { enqueueTrack(track, playNext = true) },
                        onAddToQueue = { enqueueTrack(track, playNext = false) },
                        onStartRadio = { startRadioForTrack(track) },
                        onRemoveFromPlaylist = if (currentCollection is MusicCollectionView.CustomPlaylist) {
                            {
                                MusicLibraryStore.removeTrackFromPlaylist(
                                    preferencesStore,
                                    currentCollection.playlist.id,
                                    track.id,
                                )
                                customPlaylists = MusicLibraryStore.loadPlaylists(preferencesStore)
                                customPlaylists.firstOrNull { it.id == currentCollection.playlist.id }?.let { refreshed ->
                                    activeCollection = MusicCollectionView.CustomPlaylist(refreshed)
                                }
                            }
                        } else {
                            null
                        },
                        onClick = { playTrackFromList(track, currentCollection.tracks) },
                    )
                }
            }
        }
    } else {
        LazyColumn(
            modifier = modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                top = 12.dp,
                bottom = maxOf(148.dp, LocalNuvioBottomChromePadding.current + 12.dp),
            ),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            item(key = "header_search") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Music",
                            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                            color = colors.textPrimary,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (isLoadingHome || isSearching) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp,
                                    color = colors.accent,
                                )
                            }
                            OutlinedButton(onClick = { showCreatePlaylistDialog = true }) {
                                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Playlist")
                            }
                        }
                    }

                    NuvioUnifiedSearchBar(
                        query = searchQuery,
                        onQueryChange = { value ->
                            searchQuery = value
                            if (value.isBlank()) {
                                searchShelves = emptyList()
                                searchSuggestions = emptyList()
                            }
                        },
                        placeholder = "Search songs, artists & albums",
                        onSearch = { executeSearch(searchQuery) },
                        onClear = {
                            searchQuery = ""
                            searchShelves = emptyList()
                            searchSuggestions = emptyList()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )

                    if (searchSuggestions.isNotEmpty()) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(searchSuggestions, key = { "sug_$it" }) { suggestion ->
                                NuvioGlassPill(
                                    selected = false,
                                    onClick = {
                                        searchQuery = suggestion
                                        executeSearch(suggestion)
                                    },
                                ) {
                                    Text(
                                        text = suggestion,
                                        style = MaterialTheme.typography.labelLarge,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }

                    if (searchQuery.isNotBlank()) {
                        val filters: List<Pair<String, YtMusicItemKind?>> = listOf(
                            "All" to null,
                            "Songs" to YtMusicItemKind.SONG,
                            "Videos" to YtMusicItemKind.VIDEO,
                            "Albums" to YtMusicItemKind.ALBUM,
                            "Artists" to YtMusicItemKind.ARTIST,
                            "Playlists" to YtMusicItemKind.PLAYLIST,
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(filters, key = { "sf_${it.first}" }) { (label, kind) ->
                                NuvioGlassPill(
                                    selected = searchFilterKind == kind,
                                    onClick = {
                                        searchFilterKind = kind
                                        executeSearch(searchQuery, kind)
                                    },
                                ) {
                                    Text(label, style = MaterialTheme.typography.labelLarge)
                                }
                            }
                        }
                    }
                }
            }

            statusMessage?.let { msg ->
                item(key = "status_msg") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textSecondary,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { scope.launch { loadYtMusicHome(force = true) } }) {
                            Text("Retry", color = colors.accent)
                        }
                    }
                }
            }

            if (searchQuery.isNotBlank()) {
                if (searchShelves.isEmpty() && !isSearching) {
                    item(key = "search_empty") {
                        Text(
                            text = "No results yet. Press search on keyboard for \"$searchQuery\".",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textMuted,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                } else {
                    searchShelves.forEachIndexed { shelfIdx, shelf ->
                        val tracksInShelf = shelf.items.mapNotNull { it.toMusicTrack() }
                        val nonPlayable = shelf.items.filter { !it.playable }
                        if (shelf.title.isNotBlank()) {
                            item(key = "srch_hdr_${shelf.title}_$shelfIdx") {
                                SectionHeading(shelf.title)
                            }
                        }
                        if (tracksInShelf.isNotEmpty()) {
                            itemsIndexed(
                                items = tracksInShelf,
                                key = { idx, tr -> "srch_tr_${shelfIdx}_${tr.id}_$idx" },
                            ) { _, track ->
                                MusicTrackRow(
                                    track = track,
                                    isLiked = track.id in likedIdSet,
                                    isPlaying = track.id == activeTrackId,
                                    isResolving = resolvingTrackId == track.id,
                                    onToggleLike = { toggleLike(track) },
                                    onAddToPlaylist = { trackForPlaylistAdd = track },
                                    onPlayNext = { enqueueTrack(track, playNext = true) },
                                    onAddToQueue = { enqueueTrack(track, playNext = false) },
                                    onStartRadio = { startRadioForTrack(track) },
                                    onClick = { playTrackFromList(track, tracksInShelf) },
                                )
                            }
                        }
                        if (nonPlayable.isNotEmpty()) {
                            item(key = "srch_cards_${shelf.title}_$shelfIdx") {
                                LazyRow(
                                    contentPadding = PaddingValues(horizontal = 16.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    itemsIndexed(
                                        items = nonPlayable,
                                        key = { idx, item -> "srch_card_${shelfIdx}_${item.id}_$idx" },
                                    ) { _, item ->
                                        SquareMediaCard(
                                            title = item.title,
                                            subtitle = item.subtitle.ifBlank { item.artistNames },
                                            imageUrl = item.coverUrl,
                                            onClick = { openYtMusicItem(item, shelf.items) },
                                            modifier = Modifier.width(136.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                // Liked Songs & Custom Playlists library row
                item(key = "library_row") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SectionHeading("Your Music Library")
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            item(key = "liked_card") {
                                Box(
                                    modifier = Modifier
                                        .width(156.dp)
                                        .clip(RoundedCornerShape(NuvioPlusTokens.Radius.card))
                                        .background(colors.accent.copy(alpha = 0.2f))
                                        .border(BorderStroke(NuvioPlusTokens.Border.hairline, colors.accent), RoundedCornerShape(NuvioPlusTokens.Radius.card))
                                        .clickable { activeCollection = MusicCollectionView.Liked(likedTracks) }
                                        .padding(14.dp),
                                ) {
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Icon(Icons.Rounded.Favorite, contentDescription = null, tint = colors.accent)
                                        Text(
                                            text = "Liked Songs",
                                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                            color = colors.textPrimary,
                                        )
                                        Text(
                                            text = "${likedTracks.size} tracks",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.textSecondary,
                                        )
                                    }
                                }
                            }
                            items(customPlaylists, key = { it.id }) { playlist ->
                                Box(
                                    modifier = Modifier
                                        .width(156.dp)
                                        .clip(RoundedCornerShape(NuvioPlusTokens.Radius.card))
                                        .background(colors.surfaceElevated)
                                        .border(BorderStroke(NuvioPlusTokens.Border.hairline, colors.hairlineBorder), RoundedCornerShape(NuvioPlusTokens.Radius.card))
                                        .clickable { activeCollection = MusicCollectionView.CustomPlaylist(playlist) }
                                        .padding(14.dp),
                                ) {
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = colors.accent)
                                        Text(
                                            text = playlist.name,
                                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                            color = colors.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = "${playlist.tracks.size} tracks",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.textSecondary,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (recentTracks.isNotEmpty()) {
                    item(key = "recent_tracks") {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            SectionHeading("Recently Played")
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                items(recentTracks, key = { "rec_${it.id}" }) { track ->
                                    SquareMediaCard(
                                        title = track.title,
                                        subtitle = track.artist,
                                        imageUrl = track.coverUrl,
                                        onClick = { playTrackFromList(track, recentTracks) },
                                        modifier = Modifier.width(128.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                item(key = "moods_row") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SectionHeading("Browse Music")
                            if (isLoadingMood) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = colors.accent,
                                )
                            }
                        }
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            item(key = "mood_charts") {
                                NuvioGlassPill(
                                    selected = activeMoodTitle == "Charts",
                                    onClick = { openMoodOrBrowse("Charts", "FEmusic_charts") },
                                ) {
                                    Text("Charts", style = MaterialTheme.typography.labelLarge)
                                }
                            }
                            item(key = "mood_new") {
                                NuvioGlassPill(
                                    selected = activeMoodTitle == "New Releases",
                                    onClick = { openMoodOrBrowse("New Releases", "FEmusic_new_releases") },
                                ) {
                                    Text("New Releases", style = MaterialTheme.typography.labelLarge)
                                }
                            }
                            items(ytHome.moods, key = { "mood_${it.title}_${it.params.orEmpty()}" }) { mood ->
                                NuvioGlassPill(
                                    selected = activeMoodTitle == mood.title,
                                    onClick = { openMoodOrBrowse(mood.title, mood.browseId, mood.params) },
                                ) {
                                    Text(mood.title, style = MaterialTheme.typography.labelLarge)
                                }
                            }
                            item(key = "mood_all") {
                                NuvioGlassPill(
                                    selected = false,
                                    onClick = { openAllMoodsAndGenres() },
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.GridView,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text("All moods & genres", style = MaterialTheme.typography.labelLarge)
                                }
                            }
                        }
                    }
                }

                val shelvesToDisplay = if (activeMoodTitle != null && activeMoodShelves.isNotEmpty()) {
                    activeMoodShelves
                } else {
                    ytHome.shelves
                }

                shelvesToDisplay.forEachIndexed { shelfIdx, shelf ->
                    val tracksInShelf = shelf.items.mapNotNull { it.toMusicTrack() }
                    val isSongShelf = tracksInShelf.isNotEmpty() && tracksInShelf.size >= (shelf.items.size + 1) / 2
                    if (isSongShelf) {
                        if (shelf.title.isNotBlank()) {
                            item(key = "shelf_hdr_${shelf.title}_$shelfIdx") {
                                SectionHeading(shelf.title)
                            }
                        }
                        itemsIndexed(
                            items = tracksInShelf.take(8),
                            key = { idx, tr -> "sh_tr_${shelfIdx}_${tr.id}_$idx" },
                        ) { _, track ->
                            MusicTrackRow(
                                track = track,
                                isLiked = track.id in likedIdSet,
                                isPlaying = track.id == activeTrackId,
                                isResolving = resolvingTrackId == track.id,
                                onToggleLike = { toggleLike(track) },
                                onAddToPlaylist = { trackForPlaylistAdd = track },
                                onPlayNext = { enqueueTrack(track, playNext = true) },
                                onAddToQueue = { enqueueTrack(track, playNext = false) },
                                onStartRadio = { startRadioForTrack(track) },
                                onClick = { playTrackFromList(track, tracksInShelf) },
                            )
                        }
                    } else {
                        item(key = "shelf_${shelf.title}_$shelfIdx") {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (shelf.title.isNotBlank()) {
                                    SectionHeading(shelf.title)
                                }
                                LazyRow(
                                    contentPadding = PaddingValues(horizontal = 16.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    itemsIndexed(
                                        items = shelf.items,
                                        key = { idx, item -> "sh_${shelfIdx}_${item.id}_$idx" },
                                    ) { _, item ->
                                        val subtitle = item.artistNames.ifBlank { item.subtitle }
                                        SquareMediaCard(
                                            title = item.title,
                                            subtitle = subtitle,
                                            imageUrl = item.coverUrl,
                                            onClick = { openYtMusicItem(item, shelf.items) },
                                            modifier = Modifier.width(136.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreatePlaylistDialog) {
        AlertDialog(
            onDismissRequest = { showCreatePlaylistDialog = false },
            containerColor = nuvioSheetContainerColor(),
            title = { Text("New Music Playlist") },
            text = {
                OutlinedTextField(
                    value = newPlaylistName,
                    onValueChange = { newPlaylistName = it },
                    label = { Text("Playlist Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (MusicLibraryStore.createPlaylist(preferencesStore, newPlaylistName) != null) {
                        customPlaylists = MusicLibraryStore.loadPlaylists(preferencesStore)
                    }
                    newPlaylistName = ""
                    showCreatePlaylistDialog = false
                }) {
                    Text("Create", color = colors.accent)
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreatePlaylistDialog = false }) {
                    Text("Cancel")
                }
            },
        )
    }

    val pendingTrack = trackForPlaylistAdd
    if (pendingTrack != null) {
        ModalBottomSheet(
            onDismissRequest = { trackForPlaylistAdd = null },
            containerColor = nuvioSheetContainerColor(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Add \"${pendingTrack.title}\" to Playlist",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (customPlaylists.isEmpty()) {
                    Text(
                        text = "No playlists created yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                    )
                    Button(
                        onClick = {
                            trackForPlaylistAdd = null
                            showCreatePlaylistDialog = true
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = colors.accent),
                    ) {
                        Text("Create Playlist")
                    }
                } else {
                    customPlaylists.forEach { playlist ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(colors.surfaceElevated)
                                .clickable {
                                    MusicLibraryStore.addTrackToPlaylist(preferencesStore, playlist.id, pendingTrack)
                                    customPlaylists = MusicLibraryStore.loadPlaylists(preferencesStore)
                                    trackForPlaylistAdd = null
                                }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(playlist.name, color = colors.textPrimary, style = MaterialTheme.typography.bodyLarge)
                            Text("${playlist.tracks.size} tracks", color = colors.textSecondary, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }

    if (showAllMoodsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAllMoodsSheet = false },
            containerColor = nuvioSheetContainerColor(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(
                    text = "Moods & Genres",
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    color = colors.textPrimary,
                )
                if (isLoadingAllMoods) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(color = colors.accent)
                    }
                } else if (allMoodGroups.isEmpty()) {
                    Text(
                        text = "Unable to load moods & genres right now.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textMuted,
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(380.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        items(allMoodGroups, key = { it.first }) { (groupTitle, items) ->
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (groupTitle.isNotBlank()) {
                                    Text(
                                        text = groupTitle,
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = colors.textSecondary,
                                    )
                                }
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(items, key = { "${groupTitle}_${it.title}_${it.params.orEmpty()}" }) { mood ->
                                        NuvioGlassPill(
                                            selected = activeMoodTitle == mood.title,
                                            onClick = {
                                                showAllMoodsSheet = false
                                                openMoodOrBrowse(mood.title, mood.browseId, mood.params)
                                            },
                                        ) {
                                            Text(mood.title, style = MaterialTheme.typography.labelLarge)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun SectionHeading(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        color = MaterialTheme.nuvioColors.textPrimary,
        modifier = Modifier.padding(horizontal = 16.dp),
    )
}

@Composable
private fun MusicTrackRow(
    track: MusicTrack,
    isLiked: Boolean,
    isResolving: Boolean,
    onToggleLike: () -> Unit,
    onAddToPlaylist: () -> Unit,
    isPlaying: Boolean = false,
    onPlayNext: (() -> Unit)? = null,
    onAddToQueue: (() -> Unit)? = null,
    onStartRadio: (() -> Unit)? = null,
    onRemoveFromPlaylist: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.nuvioColors
    val rowShape = RoundedCornerShape(10.dp)
    var menuExpanded by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .clip(rowShape)
            .background(if (isPlaying) colors.accent.copy(alpha = 0.14f) else Color.Transparent)
            .clickable(enabled = !isResolving, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(colors.surfaceElevated),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.MusicNote,
                contentDescription = null,
                tint = colors.textMuted,
                modifier = Modifier.size(20.dp),
            )
            if (track.coverUrl.isNotBlank()) {
                AsyncImage(
                    model = track.coverUrl,
                    contentDescription = track.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (isPlaying) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.45f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontWeight = if (isPlaying) FontWeight.Bold else FontWeight.Medium,
                ),
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = listOfNotNull(track.artist, track.formattedDuration.takeIf { it != "--:--" }).joinToString(" • "),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (isResolving) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = colors.accent)
        } else {
            IconButton(
                onClick = onAddToPlaylist,
                modifier = Modifier.size(34.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = "Add to playlist",
                    tint = colors.textSecondary,
                    modifier = Modifier.size(20.dp),
                )
            }
            if (onPlayNext != null || onAddToQueue != null || onStartRadio != null) {
                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.size(34.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MoreVert,
                            contentDescription = "Track options",
                            tint = colors.textSecondary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text(if (isLiked) "Unlike" else "Like") },
                            leadingIcon = {
                                Icon(
                                    imageVector = if (isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                    contentDescription = null,
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onToggleLike()
                            },
                        )
                        onPlayNext?.let { action ->
                            DropdownMenuItem(
                                text = { Text("Play Next") },
                                leadingIcon = { Icon(Icons.Rounded.PlaylistPlay, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    action()
                                },
                            )
                        }
                        onAddToQueue?.let { action ->
                            DropdownMenuItem(
                                text = { Text("Add to Queue") },
                                leadingIcon = { Icon(Icons.Rounded.QueueMusic, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    action()
                                },
                            )
                        }
                        onStartRadio?.let { action ->
                            DropdownMenuItem(
                                text = { Text("Start Radio") },
                                leadingIcon = { Icon(Icons.Rounded.Radio, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    action()
                                },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Add to Playlist") },
                            leadingIcon = { Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onAddToPlaylist()
                            },
                        )
                        onRemoveFromPlaylist?.let { action ->
                            DropdownMenuItem(
                                text = { Text("Remove from Playlist") },
                                leadingIcon = { Icon(Icons.Rounded.Delete, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    action()
                                },
                            )
                        }
                    }
                }
            } else {
                IconButton(
                    onClick = onToggleLike,
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(
                        imageVector = if (isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        contentDescription = "Like track",
                        tint = if (isLiked) colors.accent else colors.textMuted,
                        modifier = Modifier.size(18.dp),
                    )
                }
                if (onRemoveFromPlaylist != null) {
                    IconButton(
                        onClick = onRemoveFromPlaylist,
                        modifier = Modifier.size(34.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Delete,
                            contentDescription = "Remove from playlist",
                            tint = colors.textMuted,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
}
