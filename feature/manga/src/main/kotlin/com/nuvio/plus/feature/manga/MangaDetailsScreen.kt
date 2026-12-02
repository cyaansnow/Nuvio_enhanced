package com.nuvio.plus.feature.manga

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nuvio.plus.core.ui.components.NuvioDetailScaffold
import com.nuvio.plus.core.ui.components.NuvioGlassPill
import com.nuvio.plus.core.ui.components.nuvioGlassSurface
import com.nuvio.plus.core.ui.theme.NuvioPlusTokens
import com.nuvio.plus.core.ui.theme.nuvioColors
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/**
 * Manga series detail, synopsis, favorite toggle, and chapter selection screen.
 */
@Composable
fun MangaDetailsScreen(
    route: MangaDetailsRoute,
    repository: MangaRepository,
    onOpenReader: (MangaReaderRoute) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.nuvioColors

    var manga by remember(route.id) { mutableStateOf(route.toMangaItem()) }
    var chapters by remember(route.id) { mutableStateOf<List<MangaChapter>>(emptyList()) }
    var isLoading by remember(route.id) { mutableStateOf(true) }
    var reloadTrigger by remember { mutableIntStateOf(0) }
    var sortOldestFirst by remember(route.id) { mutableStateOf(false) }
    val historyRev by repository.readingHistoryRevision.collectAsState()
    val favoritesRev by repository.favoritesRevision.collectAsState()
    var isFavorite by remember(route.id, favoritesRev) { mutableStateOf(repository.isFavorite(route.id)) }
    var savedProgress by remember(route.id, historyRev) { mutableStateOf(repository.getProgress(route.id)) }

    LaunchedEffect(route.id, reloadTrigger) {
        isLoading = true
        coroutineScope {
            val detailDeferred = async { repository.getSeriesDetail(route.id) }
            val chaptersDeferred = async { repository.getChapters(route.id) }
            val detail = detailDeferred.await()
            val fetchedChapters = chaptersDeferred.await()
            if (detail != null) {
                manga = detail.copy(
                    coverSmall = detail.coverSmall ?: route.coverUrl,
                    coverNormal = detail.coverNormal ?: route.coverUrl,
                )
            }
            chapters = fetchedChapters
            savedProgress = repository.getProgress(route.id)
            isFavorite = repository.isFavorite(route.id)
        }
        isLoading = false
    }

    val displayedChapters = remember(chapters, sortOldestFirst) {
        if (sortOldestFirst) chapters.reversed() else chapters
    }
    val canonicalChapters = remember(chapters) { orderChaptersChronologically(chapters) }

    fun openChapter(chapter: MangaChapter) {
        val canonicalIndex = canonicalChapters.indexOfFirst { it.id == chapter.id }.coerceAtLeast(0)
        val resumePage = if (savedProgress?.chapterId == chapter.id) {
            savedProgress?.pageIndex ?: 0
        } else {
            0
        }
        repository.saveProgress(
            manga = manga,
            chapterIndex = canonicalIndex,
            pageIndex = resumePage,
            chapters = canonicalChapters,
        )
        savedProgress = repository.getProgress(route.id)
        onOpenReader(
            MangaReaderRoute(
                mangaId = manga.id,
                title = manga.title,
                chapterId = chapter.id,
                chapterTitle = chapter.displayTitle,
                chapterUrl = chapter.url,
            ),
        )
    }

    val resumeChapter = remember(chapters, canonicalChapters, savedProgress) {
        savedProgress?.let { progress ->
            chapters.firstOrNull { it.id == progress.chapterId }
                ?: canonicalChapters.getOrNull(progress.chapterIndex)
        }
    }
    val firstChapter = chapters.lastOrNull()
    val targetChapter = resumeChapter ?: firstChapter

    val primaryCtaLabel = when {
        resumeChapter != null -> "Read • Resume ${resumeChapter.displayTitle}"
        firstChapter != null -> "Read • ${firstChapter.displayTitle}"
        isLoading -> "Loading Chapters..."
        else -> "Reload Chapters"
    }
    val primaryCtaIcon = if (targetChapter == null && !isLoading) {
        Icons.Rounded.Refresh
    } else {
        Icons.AutoMirrored.Rounded.MenuBook
    }

    val badges = remember(manga, chapters.size, isLoading) {
        buildList {
            manga.author.takeIf { it.isNotBlank() }?.let(::add)
            manga.type.takeIf { it.isNotBlank() }?.let(::add)
            manga.status.takeIf { it.isNotBlank() }?.let(::add)
            manga.year.takeIf { it.isNotBlank() }?.let(::add)
            if (!isLoading) {
                add("${chapters.size} Chapters")
            }
            manga.tags.filter { it.isNotBlank() }.take(5).forEach(::add)
        }
    }

    NuvioDetailScaffold(
        title = manga.title,
        subtitle = manga.author.takeIf { it.isNotBlank() } ?: manga.subtitleLabel.takeIf { it.isNotBlank() },
        backdropUrl = manga.coverUrl,
        posterUrl = manga.coverUrl,
        onBack = onBack,
        primaryCtaLabel = primaryCtaLabel,
        primaryCtaIcon = primaryCtaIcon,
        primaryCtaEnabled = !isLoading || targetChapter != null,
        onPrimaryCtaClick = {
            if (targetChapter != null) {
                openChapter(targetChapter)
            } else if (!isLoading) {
                reloadTrigger++
            }
        },
        isSaved = isFavorite,
        onToggleSave = { isFavorite = repository.toggleFavorite(manga) },
        saveLabel = if (isFavorite) "Saved" else "Favorite",
        badges = badges,
        overview = manga.synopsis.takeIf { it.isNotBlank() },
        placeholderIcon = Icons.Rounded.AutoStories,
        secondaryActions = {
            NuvioGlassPill(
                onClick = { reloadTrigger++ },
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 11.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = "Reload chapters",
                    tint = colors.textPrimary,
                    modifier = Modifier.size(18.dp),
                )
            }
        },
        modifier = modifier,
    ) {
        item(key = "chapters_header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = if (isLoading) "Loading chapters..." else "Chapters (${chapters.size})",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                )
                if (chapters.size > 1) {
                    NuvioGlassPill(
                        onClick = { sortOldestFirst = !sortOldestFirst },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SwapVert,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = if (sortOldestFirst) "Oldest First" else "Newest First",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.textPrimary,
                        )
                    }
                }
            }
        }

        if (isLoading) {
            item(key = "chapters_loading") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 32.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(color = colors.accent)
                }
            }
        } else if (displayedChapters.isEmpty()) {
            item(key = "chapters_empty") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "No chapters found for this series.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.textSecondary,
                    )
                    OutlinedButton(onClick = { reloadTrigger++ }) {
                        Text("Retry")
                    }
                }
            }
        } else {
            itemsIndexed(
                items = displayedChapters,
                key = { _, chapter -> chapter.id },
            ) { _, chapter ->
                val isLastRead = savedProgress?.chapterId == chapter.id
                val shape = RoundedCornerShape(NuvioPlusTokens.Radius.card)
                val rowSurface = if (isLastRead) {
                    Modifier
                        .clip(shape)
                        .background(colors.accent.copy(alpha = 0.14f))
                        .border(BorderStroke(NuvioPlusTokens.Border.hairline, colors.accent), shape)
                } else {
                    Modifier.nuvioGlassSurface(shape = shape, elevation = 4.dp)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .then(rowSurface)
                        .clickable { openChapter(chapter) }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = chapter.displayTitle,
                            style = MaterialTheme.typography.bodyLarge.copy(
                                fontWeight = if (isLastRead) FontWeight.SemiBold else FontWeight.Medium,
                            ),
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (isLastRead) {
                            Text(
                                text = "Last read • Page ${(savedProgress?.pageIndex ?: 0) + 1}",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.accent,
                            )
                        }
                    }

                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = "Read chapter",
                        tint = if (isLastRead) colors.accent else colors.textSecondary,
                    )
                }
            }
        }
    }
}
