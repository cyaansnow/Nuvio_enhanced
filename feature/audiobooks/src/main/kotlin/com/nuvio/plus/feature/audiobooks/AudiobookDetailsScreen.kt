package com.nuvio.plus.feature.audiobooks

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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import com.nuvio.plus.core.player.AudioPlaybackController
import com.nuvio.plus.core.ui.components.NuvioDetailScaffold
import com.nuvio.plus.core.ui.components.NuvioGlassPill
import com.nuvio.plus.core.ui.components.nuvioGlassSurface
import com.nuvio.plus.core.ui.theme.NuvioPlusTokens
import com.nuvio.plus.core.ui.theme.nuvioColors

/**
 * Audiobook details and chapter selection screen with saved-position resume support.
 */
@Composable
fun AudiobookDetailsScreen(
    route: AudiobookDetailsRoute,
    repository: AudiobookRepository,
    audioController: AudioPlaybackController,
    onOpenPlayer: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.nuvioColors
    val book = remember(route) { route.toAudiobookItem() }
    val cleanTitle = remember(book.title) { extractAudiobookCleanTitle(book.title) }
    val author = remember(cleanTitle) { extractAudiobookAuthor(cleanTitle) }

    var chapters by remember(route.id) { mutableStateOf<List<AudiobookChapter>>(emptyList()) }
    var isLoading by remember(route.id) { mutableStateOf(true) }
    var reloadTrigger by remember { mutableIntStateOf(0) }
    val progressRev by repository.progressRevision.collectAsState()
    var savedProgress by remember(route.id, progressRev) { mutableStateOf(repository.getProgress(book.id)) }
    var bookmarks by remember(route.id, progressRev) { mutableStateOf(repository.getBookmarks(book.id)) }

    LaunchedEffect(route.id, reloadTrigger) {
        isLoading = true
        chapters = repository.getChapters(book)
        savedProgress = repository.getProgress(book.id)
        bookmarks = repository.getBookmarks(book.id)
        isLoading = false
    }

    fun startChapter(index: Int, resumePositionMs: Long = 0L) {
        if (chapters.isEmpty()) return
        val safeIndex = index.coerceIn(0, chapters.lastIndex)
        val tracks = chapters.mapIndexed { idx, chapter ->
            chapter.toAudioTrackItem(
                bookId = book.id,
                bookTitle = cleanTitle,
                coverUrl = book.coverUrl,
                chapterIndex = idx,
            )
        }
        audioController.setPlaybackSpeed(repository.getPlaybackSpeed())
        audioController.playQueue(tracks, startIndex = safeIndex, startPositionMs = resumePositionMs)
        repository.saveProgress(book, safeIndex, resumePositionMs)
        savedProgress = repository.getProgress(book.id)
        onOpenPlayer()
    }

    val resume = savedProgress
    val resumeChapter = resume?.chapterIndex?.coerceIn(0, (chapters.lastIndex).coerceAtLeast(0)) ?: 0
    val resumePos = resume?.positionMs ?: 0L
    val hasResume = chapters.isNotEmpty() && resume != null && (resumeChapter > 0 || resumePos > 1_000L)

    val primaryCtaLabel = when {
        chapters.isNotEmpty() && hasResume ->
            "Listen • Resume Ch ${resumeChapter + 1}"
        chapters.isNotEmpty() -> "Listen • Chapter 1"
        isLoading -> "Loading Chapters..."
        else -> "Reload Chapters"
    }
    val primaryCtaIcon = if (chapters.isEmpty() && !isLoading) {
        Icons.Rounded.Refresh
    } else {
        Icons.Rounded.Headphones
    }

    val badges = remember(author, chapters.size, bookmarks.size, resume, hasResume, isLoading) {
        buildList {
            add(author ?: "Audiobook")
            if (!isLoading) {
                add("${chapters.size} ${if (chapters.size == 1) "Part" else "Parts"}")
            }
            if (bookmarks.isNotEmpty()) {
                add("${bookmarks.size} ${if (bookmarks.size == 1) "Bookmark" else "Bookmarks"}")
            }
            if (hasResume) {
                add("Ch ${resumeChapter + 1} • ${formatAudiobookTimeMs(resumePos)}")
            }
        }
    }

    NuvioDetailScaffold(
        title = cleanTitle,
        subtitle = author ?: "Audiobook",
        backdropUrl = book.coverUrl,
        posterUrl = book.coverUrl,
        onBack = onBack,
        primaryCtaLabel = primaryCtaLabel,
        primaryCtaIcon = primaryCtaIcon,
        primaryCtaEnabled = !isLoading || chapters.isNotEmpty(),
        onPrimaryCtaClick = {
            if (chapters.isNotEmpty()) {
                startChapter(resumeChapter, resumePos)
            } else if (!isLoading) {
                reloadTrigger++
            }
        },
        badges = badges,
        placeholderIcon = Icons.Rounded.Headphones,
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
        if (isLoading) {
            item(key = "loading_chapters") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 36.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(color = colors.accent)
                        Text(
                            text = "Loading chapters...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textSecondary,
                        )
                    }
                }
            }
        } else if (chapters.isEmpty()) {
            item(key = "no_chapters") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "No playable audio chapters found.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.textMuted,
                    )
                    OutlinedButton(onClick = { reloadTrigger++ }) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Retry")
                    }
                }
            }
        } else {
            if (bookmarks.isNotEmpty()) {
                item(key = "bookmarks_header") {
                    Text(
                        text = "Bookmarks (${bookmarks.size})",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.accent,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
                items(items = bookmarks, key = { it.id }) { bm ->
                    val bmShape = RoundedCornerShape(NuvioPlusTokens.Radius.card)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .clip(bmShape)
                            .background(colors.surfaceElevated)
                            .border(BorderStroke(NuvioPlusTokens.Border.hairline, colors.hairlineBorder), bmShape)
                            .clickable { startChapter(bm.chapterIndex, bm.positionMs) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            Icons.Rounded.Bookmark,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(18.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = bm.label,
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "Chapter ${bm.chapterIndex + 1} • ${formatAudiobookTimeMs(bm.positionMs)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                            )
                        }
                        IconButton(onClick = {
                            repository.removeBookmark(book.id, bm.id)
                            bookmarks = repository.getBookmarks(book.id)
                        }) {
                            Icon(Icons.Rounded.Delete, contentDescription = "Delete bookmark", tint = colors.textMuted)
                        }
                    }
                }
            }

            item(key = "chapters_header") {
                Text(
                    text = "Chapters (${chapters.size})",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }

            itemsIndexed(
                items = chapters,
                key = { index, chapter -> "ch_${index}_${chapter.streamUrl}" },
            ) { index, chapter ->
                val isSavedChapter = savedProgress?.chapterIndex == index
                val shape = RoundedCornerShape(NuvioPlusTokens.Radius.card)
                val rowSurface = if (isSavedChapter) {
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
                        .clickable {
                            val pos = if (isSavedChapter) savedProgress?.positionMs ?: 0L else 0L
                            startChapter(index, pos)
                        }
                        .padding(horizontal = 14.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "${index + 1}",
                        style = MaterialTheme.typography.labelLarge,
                        color = if (isSavedChapter) colors.accent else colors.textMuted,
                        modifier = Modifier.width(28.dp),
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = chapter.title,
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (isSavedChapter && (savedProgress?.positionMs ?: 0L) > 0L) {
                            Text(
                                text = "Last position • ${formatAudiobookTimeMs(savedProgress?.positionMs ?: 0L)}",
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.accent,
                            )
                        }
                    }
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = "Play ${chapter.title}",
                        tint = if (isSavedChapter) colors.accent else colors.textSecondary,
                    )
                }
            }
        }
    }
}
