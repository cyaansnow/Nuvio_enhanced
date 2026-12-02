package com.nuvio.plus.feature.manga

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.nuvio.plus.core.ui.components.LocalNuvioBottomChromePadding
import com.nuvio.plus.core.ui.components.NuvioGlassPill
import com.nuvio.plus.core.ui.components.NuvioUnifiedHeader
import com.nuvio.plus.core.ui.components.NuvioUnifiedPosterCard
import com.nuvio.plus.core.ui.components.NuvioUnifiedSearchBar
import com.nuvio.plus.core.ui.theme.NuvioPlusTokens
import com.nuvio.plus.core.ui.theme.nuvioColors
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext

private val FloatingNavBarClearance = 104.dp
private const val GRID_COLUMNS = 3
private const val PAGE_SIZE = 32

/**
 * Manga discovery, continue-reading shelf, favorites shelf, genre filtering, and search screen.
 */
@Composable
fun MangaHomeScreen(
    repository: MangaRepository,
    onOpenDetails: (MangaDetailsRoute) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.nuvioColors
    val scope = rememberCoroutineScope()

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var activeQuery by rememberSaveable { mutableStateOf("") }
    var selectedGenre by rememberSaveable { mutableStateOf("All") }
    var catalogItems by remember { mutableStateOf<List<MangaItem>>(emptyList()) }
    var currentPage by remember { mutableIntStateOf(1) }
    var canLoadMore by remember { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(true) }
    var isLoadingMore by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var fetchJob by remember { mutableStateOf<Job?>(null) }

    val historyRev by repository.readingHistoryRevision.collectAsState()
    val favoritesRev by repository.favoritesRevision.collectAsState()
    val readingHistory = remember(historyRev) { repository.getReadingHistory() }
    val favorites = remember(favoritesRev, activeQuery, catalogItems) { repository.getFavorites() }

    fun openManga(item: MangaItem) {
        onOpenDetails(
            MangaDetailsRoute(
                id = item.id,
                title = item.title,
                url = item.url,
                coverUrl = item.coverUrl,
            ),
        )
    }

    fun loadCatalog(
        query: String,
        genre: String,
        page: Int,
        append: Boolean,
    ) {
        fetchJob?.cancel()
        fetchJob = null
        val trimmedQuery = query.trim()

        val job = scope.launch(start = CoroutineStart.LAZY) {
            val currentJob = coroutineContext[Job]
            if (append) {
                isLoadingMore = true
            } else {
                isLoading = true
                canLoadMore = false
                statusMessage = null
            }

            try {
                val fetched = if (trimmedQuery.isNotEmpty()) {
                    repository.searchManga(query = trimmedQuery, page = page)
                } else {
                    repository.getManga(page = page, tag = genre.takeUnless { it == "All" })
                }

                if (fetchJob === currentJob) {
                    val previousSize = catalogItems.size
                    val combined = if (append) {
                        (catalogItems + fetched).distinctBy { it.id }
                    } else {
                        fetched
                    }
                    catalogItems = combined
                    currentPage = page
                    val grew = !append || combined.size > previousSize
                    canLoadMore = fetched.size >= PAGE_SIZE && grew
                    statusMessage = if (combined.isEmpty()) {
                        if (trimmedQuery.isNotEmpty()) {
                            "No manga found for \"$trimmedQuery\"."
                        } else {
                            "Unable to load manga right now. Tap Retry to try again."
                        }
                    } else {
                        null
                    }
                }
            } finally {
                if (fetchJob === currentJob) {
                    isLoading = false
                    isLoadingMore = false
                }
            }
        }
        fetchJob = job
        job.start()
    }

    LaunchedEffect(Unit) {
        loadCatalog(query = activeQuery, genre = selectedGenre, page = 1, append = false)
    }

    val chunkedCatalog = remember(catalogItems) { catalogItems.chunked(GRID_COLUMNS) }
    val listState = rememberLazyListState()
    val shouldLoadMore by remember {
        derivedStateOf {
            val total = listState.layoutInfo.totalItemsCount
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            total > 0 && lastVisible >= total - 4
        }
    }

    LaunchedEffect(listState) {
        snapshotFlow {
            shouldLoadMore && !isLoading && !isLoadingMore && canLoadMore && catalogItems.isNotEmpty()
        }
            .distinctUntilChanged()
            .filter { it }
            .collect {
                loadCatalog(
                    query = activeQuery,
                    genre = selectedGenre,
                    page = currentPage + 1,
                    append = true,
                )
            }
    }

    val bottomChromeClearance = maxOf(FloatingNavBarClearance, LocalNuvioBottomChromePadding.current + 12.dp)

    LazyColumn(
        state = listState,
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentPadding = PaddingValues(
            top = 16.dp,
            bottom = bottomChromeClearance,
        ),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item(key = "manga_header") {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                NuvioUnifiedHeader(
                    title = "Manga",
                    subtitle = "Browse series & track chapters",
                )

                NuvioUnifiedSearchBar(
                    query = searchQuery,
                    onQueryChange = { searchQuery = it },
                    placeholder = "Search manga, manhwa, or manhua...",
                    onSearch = {
                        val trimmed = searchQuery.trim()
                        activeQuery = trimmed
                        loadCatalog(query = trimmed, genre = selectedGenre, page = 1, append = false)
                    },
                    onClear = {
                        searchQuery = ""
                        activeQuery = ""
                        loadCatalog(query = "", genre = selectedGenre, page = 1, append = false)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                )
            }
        }

        if (activeQuery.isEmpty()) {
            item(key = "manga_genres") {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(MangaRepository.popularGenres, key = { it }) { genre ->
                        NuvioGlassPill(
                            selected = selectedGenre == genre,
                            onClick = {
                                if (selectedGenre != genre) {
                                    selectedGenre = genre
                                    loadCatalog(query = "", genre = genre, page = 1, append = false)
                                }
                            },
                        ) {
                            Text(genre, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
        }

        if (activeQuery.isEmpty() && readingHistory.isNotEmpty()) {
            item(key = "continue_reading_section") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Continue Reading",
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.textPrimary,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(readingHistory, key = { it.manga.id }) { entry ->
                            ContinueReadingMangaCard(
                                entry = entry,
                                onClick = { openManga(entry.manga) },
                                onRemove = {
                                    repository.removeHistory(entry.manga.id)
                                },
                            )
                        }
                    }
                }
            }
        }

        if (activeQuery.isEmpty() && favorites.isNotEmpty()) {
            item(key = "favorites_section") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Favorite,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = "Favorites",
                            style = MaterialTheme.typography.titleLarge,
                            color = colors.textPrimary,
                        )
                    }
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(favorites, key = { it.id }) { manga ->
                            NuvioUnifiedPosterCard(
                                title = manga.title,
                                subtitle = manga.subtitleLabel.ifBlank { manga.author },
                                imageUrl = manga.coverUrl,
                                aspectRatio = 2f / 3f,
                                placeholderIcon = Icons.Rounded.AutoStories,
                                onClick = { openManga(manga) },
                                modifier = Modifier.width(124.dp),
                            )
                        }
                    }
                }
            }
        }

        item(key = "catalog_heading") {
            val sectionTitle = when {
                activeQuery.isNotEmpty() -> "Results for \"$activeQuery\""
                selectedGenre != "All" -> "$selectedGenre Manga"
                else -> "Popular Manga"
            }
            Text(
                text = sectionTitle,
                style = MaterialTheme.typography.titleLarge,
                color = colors.textPrimary,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }

        if (isLoading) {
            item(key = "catalog_loading") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 40.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(color = colors.accent)
                }
            }
        } else if (statusMessage != null && catalogItems.isEmpty()) {
            item(key = "catalog_status") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = statusMessage.orEmpty(),
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.textSecondary,
                    )
                    Button(
                        onClick = {
                            loadCatalog(
                                query = activeQuery,
                                genre = selectedGenre,
                                page = 1,
                                append = false,
                            )
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.accent,
                            contentColor = colors.onAccent,
                        ),
                    ) {
                        Text("Retry")
                    }
                }
            }
        } else {
            items(
                items = chunkedCatalog,
                key = { row -> row.joinToString("_") { it.id } },
            ) { rowItems ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    for (item in rowItems) {
                        NuvioUnifiedPosterCard(
                            title = item.title,
                            subtitle = item.subtitleLabel.ifBlank { item.author },
                            imageUrl = item.coverUrl,
                            topBadge = item.status.takeIf { it.isNotBlank() },
                            aspectRatio = 2f / 3f,
                            placeholderIcon = Icons.Rounded.AutoStories,
                            onClick = { openManga(item) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    repeat(GRID_COLUMNS - rowItems.size) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }

            if (isLoadingMore) {
                item(key = "load_more") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(24.dp),
                            strokeWidth = 2.dp,
                            color = colors.accent,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ContinueReadingMangaCard(
    entry: MangaReadingHistoryEntry,
    onClick: () -> Unit,
    onRemove: () -> Unit,
) {
    val colors = MaterialTheme.nuvioColors
    val chapterLabel = entry.chapters.getOrNull(entry.chapterIndex)?.displayTitle
        ?: "Chapter ${entry.chapterIndex + 1}"
    val progressFraction = if (entry.chapters.size > 1) {
        ((entry.chapters.size - entry.chapterIndex).toFloat() / entry.chapters.size.toFloat())
            .coerceIn(0.05f, 1f)
    } else {
        null
    }

    Box(modifier = Modifier.width(128.dp)) {
        NuvioUnifiedPosterCard(
            title = entry.manga.title,
            subtitle = "$chapterLabel • p.${entry.pageIndex + 1}",
            imageUrl = entry.manga.coverUrl,
            topBadge = "Ch ${entry.chapterIndex + 1}",
            aspectRatio = 2f / 3f,
            progressFraction = progressFraction,
            placeholderIcon = Icons.Rounded.AutoStories,
            onClick = onClick,
            onLongClick = onRemove,
            modifier = Modifier.fillMaxWidth(),
        )
        IconButton(
            onClick = onRemove,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(6.dp)
                .size(24.dp)
                .clip(CircleShape)
                .background(colors.glassSurface),
        ) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "Remove from history",
                tint = colors.textPrimary,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}
