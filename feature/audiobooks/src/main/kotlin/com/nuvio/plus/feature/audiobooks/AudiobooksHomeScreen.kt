package com.nuvio.plus.feature.audiobooks

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nuvio.plus.core.ui.components.LocalNuvioBottomChromePadding
import com.nuvio.plus.core.ui.components.NuvioGlassCard
import com.nuvio.plus.core.ui.components.NuvioGlassPill
import com.nuvio.plus.core.ui.components.NuvioUnifiedHeader
import com.nuvio.plus.core.ui.components.NuvioUnifiedPosterCard
import com.nuvio.plus.core.ui.components.NuvioUnifiedSearchBar
import com.nuvio.plus.core.ui.components.nuvioGlassSurface
import com.nuvio.plus.core.ui.theme.NuvioPlusTokens
import com.nuvio.plus.core.ui.theme.nuvioColors
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext

private val QUICK_DISCOVERY_TOPICS = listOf(
    "Classics",
    "Sherlock Holmes",
    "The Hobbit",
    "Project Hail Mary",
    "Atomic Habits",
    "1984",
)

private val AUDIOBOOK_SUFFIX_REGEX = Regex("""\s*\(?audiobook\)?""", RegexOption.IGNORE_CASE)

/**
 * Audiobooks home screen with Continue Listening history, topic suggestions,
 * and concurrent multi-source search across audiobook catalogs.
 */
@Composable
fun AudiobooksHomeScreen(
    repository: AudiobookRepository,
    onOpenDetails: (AudiobookDetailsRoute) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.nuvioColors
    val scope = rememberCoroutineScope()

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var activeQuery by rememberSaveable { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<AudiobookItem>>(emptyList()) }
    var browseShelves by remember { mutableStateOf<List<AudiobookBrowseShelf>>(emptyList()) }
    var isLoadingBrowse by remember { mutableStateOf(true) }
    var selectedSource by rememberSaveable { mutableStateOf<String?>(null) }
    var isSearching by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var searchJob by remember { mutableStateOf<Job?>(null) }

    val recentBooks by repository.recentBooks.collectAsState()

    LaunchedEffect(Unit) {
        isLoadingBrowse = true
        browseShelves = repository.fetchBrowseShelves()
        isLoadingBrowse = false
    }

    fun executeSearch(query: String) {
        searchJob?.cancel()
        searchJob = null
        val trimmed = query.trim()
        searchQuery = query
        if (trimmed.isEmpty()) {
            activeQuery = ""
            searchResults = emptyList()
            selectedSource = null
            statusMessage = null
            isSearching = false
            return
        }
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val currentJob = coroutineContext[Job]
            isSearching = true
            statusMessage = null
            activeQuery = trimmed
            selectedSource = null
            try {
                val items = repository.search(trimmed)
                if (searchJob === currentJob) {
                    searchResults = items
                    if (items.isEmpty()) {
                        statusMessage = "No audiobooks found for \"$trimmed\"."
                    }
                }
            } finally {
                if (searchJob === currentJob) {
                    isSearching = false
                }
            }
        }
        searchJob = job
        job.start()
    }

    val availableSources = remember(searchResults) {
        searchResults.map { it.source }.distinct()
    }
    val filteredResults = remember(searchResults, selectedSource) {
        val filter = selectedSource
        if (filter == null) searchResults else searchResults.filter { it.source == filter }
    }

    val bottomChromeClearance = maxOf(144.dp, LocalNuvioBottomChromePadding.current + 12.dp)

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentPadding = PaddingValues(top = 16.dp, bottom = bottomChromeClearance),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        item(key = "header") {
            NuvioUnifiedHeader(
                title = "Audiobooks",
                subtitle = "Listen with chapter & position resume",
            )
        }

        item(key = "search_bar") {
            NuvioUnifiedSearchBar(
                query = searchQuery,
                onQueryChange = { value ->
                    searchQuery = value
                    if (value.isBlank()) {
                        searchJob?.cancel()
                        searchJob = null
                        activeQuery = ""
                        searchResults = emptyList()
                        selectedSource = null
                        statusMessage = null
                        isSearching = false
                    }
                },
                placeholder = "Search title or author...",
                isSearching = isSearching,
                onSearch = { executeSearch(searchQuery) },
                onClear = { executeSearch("") },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
            )
        }

        item(key = "quick_topics") {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(items = QUICK_DISCOVERY_TOPICS, key = { it }) { topic ->
                    NuvioGlassPill(
                        selected = activeQuery.equals(topic, ignoreCase = true),
                        onClick = { executeSearch(topic) },
                    ) {
                        Text(topic, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }

        if (recentBooks.isNotEmpty() && activeQuery.isBlank()) {
            item(key = "continue_header") {
                Text(
                    text = "Continue Listening",
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.textPrimary,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }

            item(key = "continue_row") {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(items = recentBooks, key = { "recent_${it.book.id}" }) { entry ->
                        val cleanTitle = extractAudiobookCleanTitle(entry.book.title)
                        val timeLabel = formatAudiobookTimeMs(entry.positionMs)
                        NuvioUnifiedPosterCard(
                            title = cleanTitle,
                            subtitle = "Ch ${entry.chapterIndex + 1} • $timeLabel",
                            imageUrl = entry.book.coverUrl,
                            topBadge = "Ch ${entry.chapterIndex + 1}",
                            aspectRatio = 2f / 3f,
                            placeholderIcon = Icons.Rounded.Headphones,
                            onClick = { onOpenDetails(entry.book.toDetailsRoute()) },
                            modifier = Modifier.width(128.dp),
                        )
                    }
                }
            }
        }

        if (isSearching) {
            item(key = "searching") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 36.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(color = colors.accent)
                        Text(
                            text = "Searching audiobooks...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textSecondary,
                        )
                    }
                }
            }
        } else if (activeQuery.isNotBlank()) {
            if (availableSources.size > 1) {
                item(key = "source_filter") {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        item(key = "all_sources") {
                            NuvioGlassPill(
                                selected = selectedSource == null,
                                onClick = { selectedSource = null },
                            ) {
                                Text("All (${searchResults.size})", style = MaterialTheme.typography.labelLarge)
                            }
                        }
                        availableSources.forEachIndexed { index, src ->
                            item(key = src) {
                                val count = searchResults.count { it.source == src }
                                NuvioGlassPill(
                                    selected = selectedSource == src,
                                    onClick = { selectedSource = if (selectedSource == src) null else src },
                                ) {
                                    Text("Catalog ${index + 1} ($count)", style = MaterialTheme.typography.labelLarge)
                                }
                            }
                        }
                    }
                }
            }

            if (filteredResults.isEmpty()) {
                item(key = "empty_results") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 28.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = statusMessage ?: "No matching audiobooks found.",
                            style = MaterialTheme.typography.bodyLarge,
                            color = colors.textMuted,
                        )
                    }
                }
            } else {
                item(key = "results_header") {
                    Text(
                        text = "Results (${filteredResults.size})",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }

                items(
                    items = filteredResults,
                    key = { "${it.source}_${it.id}" },
                ) { book ->
                    AudiobookResultRow(
                        book = book,
                        savedProgress = repository.getProgress(book.id),
                        onClick = { onOpenDetails(book.toDetailsRoute()) },
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
            }
        } else {
            if (isLoadingBrowse && browseShelves.isEmpty()) {
                item(key = "browse_loading") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 20.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(color = colors.accent, modifier = Modifier.size(28.dp))
                    }
                }
            }
            browseShelves.forEach { shelf ->
                item(key = "shelf_hdr_${shelf.title}") {
                    Text(
                        text = shelf.title,
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.textPrimary,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
                item(key = "shelf_row_${shelf.title}") {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(items = shelf.books, key = { "${shelf.title}_${it.id}" }) { book ->
                            val cleanTitle = extractAudiobookCleanTitle(book.title)
                            val author = extractAudiobookAuthor(cleanTitle)
                            NuvioUnifiedPosterCard(
                                title = cleanTitle,
                                subtitle = author ?: "Audiobook",
                                imageUrl = book.coverUrl,
                                aspectRatio = 2f / 3f,
                                placeholderIcon = Icons.Rounded.Headphones,
                                onClick = { onOpenDetails(book.toDetailsRoute()) },
                                modifier = Modifier.width(128.dp),
                            )
                        }
                    }
                }
            }
            if (!isLoadingBrowse && browseShelves.isEmpty() && recentBooks.isEmpty()) {
                item(key = "empty_prompt") {
                    NuvioGlassCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 24.dp),
                        contentPadding = PaddingValues(20.dp),
                        elevation = 8.dp,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(
                                imageVector = Icons.Rounded.AutoStories,
                                contentDescription = null,
                                tint = colors.accent,
                                modifier = Modifier.size(32.dp),
                            )
                            Text(
                                text = "Discover Audiobooks",
                                style = MaterialTheme.typography.titleMedium,
                                color = colors.textPrimary,
                            )
                            Text(
                                text = "Search by book title or author above, or tap a topic chip to browse chapters.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textSecondary,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AudiobookResultRow(
    book: AudiobookItem,
    savedProgress: AudiobookProgress?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.nuvioColors
    val shape = RoundedCornerShape(NuvioPlusTokens.Radius.card)
    val cleanTitle = remember(book.title) { extractAudiobookCleanTitle(book.title) }
    val author = remember(cleanTitle) { extractAudiobookAuthor(cleanTitle) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .nuvioGlassSurface(shape = shape, elevation = 4.dp)
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .width(56.dp)
                .aspectRatio(2f / 3f)
                .clip(RoundedCornerShape(10.dp))
                .background(colors.surfaceElevated),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Headphones,
                contentDescription = null,
                tint = colors.textMuted,
                modifier = Modifier.size(24.dp),
            )
            if (!book.coverUrl.isNullOrBlank()) {
                AsyncImage(
                    model = book.coverUrl,
                    contentDescription = cleanTitle,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = cleanTitle,
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = author ?: "Audiobook",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (savedProgress != null) {
                    Text(
                        text = "• Ch ${savedProgress.chapterIndex + 1} (${formatAudiobookTimeMs(savedProgress.positionMs)})",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Icon(
            imageVector = Icons.Rounded.PlayArrow,
            contentDescription = "Open audiobook",
            tint = colors.textSecondary,
            modifier = Modifier.size(22.dp),
        )
    }
}

internal fun extractAudiobookCleanTitle(rawTitle: String): String {
    val cleaned = rawTitle.replace(AUDIOBOOK_SUFFIX_REGEX, "").trim()
    return cleaned.ifBlank { rawTitle.trim() }
}

internal fun extractAudiobookAuthor(title: String): String? {
    val dashAuthor = title.substringAfter(" – ", "")
        .ifBlank { title.substringAfter(" - ", "") }
        .trim()
    if (dashAuthor.isNotBlank() && dashAuthor != title && dashAuthor.length in 2..48) {
        return dashAuthor
    }
    val byAuthor = title.substringAfter(" by ", "").trim()
    if (byAuthor.isNotBlank() && byAuthor != title && byAuthor.length in 2..48) {
        return byAuthor
    }
    return null
}

internal fun formatAudiobookTimeMs(ms: Long): String {
    val totalSeconds = (ms.coerceAtLeast(0L) / 1_000L).toInt()
    val hours = totalSeconds / 3_600
    val minutes = (totalSeconds % 3_600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%02d:%02d".format(minutes, seconds)
    }
}
