package com.nuvio.plus.feature.audiobooks

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Forward30
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.nuvio.plus.core.player.AudioDomain
import com.nuvio.plus.core.player.AudioPlaybackController
import com.nuvio.plus.core.player.AudioPlaybackState
import com.nuvio.plus.core.player.AudioTrackItem
import com.nuvio.plus.core.ui.components.NuvioBubbleActionRow
import com.nuvio.plus.core.ui.components.NuvioFloatingBubbleDialog
import com.nuvio.plus.core.ui.components.PlayerActionPill
import com.nuvio.plus.core.ui.theme.nuvioColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

private val AUDIOBOOK_SPEED_PRESETS = listOf(0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)
private val AUDIOBOOK_SLEEP_TIMER_PRESETS_MIN = listOf(0, 15, 30, 45, 60, 90)
private const val SKIP_BACKWARD_MS = 15_000L
private const val SKIP_FORWARD_MS = 30_000L

private enum class AudiobookSheetTab(val label: String) {
    CHAPTERS("Chapters"),
    BOOKMARKS("Bookmarks"),
}

/**
 * Full-screen YouTube Music-inspired Audiobook player featuring ambient blurred artwork,
 * clean top bar, horizontal pill strip, `-15s`/`+30s` transport controls, and an integrated
 * swipe-up Chapters & Bookmarks sheet with a morphed mini-player header.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AudiobookPlayerScreen(
    audioController: AudioPlaybackController,
    repository: AudiobookRepository,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.nuvioColors
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val playbackState by audioController.state.collectAsState()
    val currentTrack = playbackState.currentTrack

    var isSeeking by remember { mutableStateOf(false) }
    var seekDraftMs by remember { mutableFloatStateOf(0f) }
    var showSpeedSheet by remember { mutableStateOf(false) }
    var showSleepSheet by remember { mutableStateOf(false) }
    var showMoreSheet by remember { mutableStateOf(false) }

    var sheetTab by remember { mutableStateOf(AudiobookSheetTab.CHAPTERS) }
    val sheetAnim = remember { Animatable(0f) }

    var activeBook by remember { mutableStateOf<AudiobookItem?>(null) }
    var bookmarks by remember { mutableStateOf<List<AudiobookBookmark>>(emptyList()) }

    val activeBookId = remember(currentTrack?.id) {
        currentTrack?.id?.substringBefore("#chapter_").orEmpty()
    }

    LaunchedEffect(activeBookId) {
        if (activeBookId.isNotBlank() && currentTrack?.domain == AudioDomain.AUDIOBOOK) {
            val loaded = withContext(Dispatchers.IO) {
                val recent = repository.getRecentBooks().firstOrNull {
                    it.book.bookId == activeBookId || it.book.id == activeBookId
                }?.book
                val book = recent ?: AudiobookItem(
                    id = activeBookId,
                    title = currentTrack.subtitle.ifBlank { currentTrack.title },
                    source = "audiobook",
                    pageUrl = activeBookId,
                    coverUrl = currentTrack.artworkUrl,
                    bookId = activeBookId,
                )
                val savedBookmarks = repository.getBookmarks(book.id)
                book to savedBookmarks
            }
            activeBook = loaded.first
            bookmarks = loaded.second
        } else {
            activeBook = null
            bookmarks = emptyList()
        }
    }

    // Periodically persist playback checkpoint every 5 seconds while playing
    LaunchedEffect(activeBook?.id, playbackState.currentIndex, playbackState.isPlaying) {
        val book = activeBook ?: return@LaunchedEffect
        while (true) {
            val latest = audioController.state.value
            if (latest.currentTrack?.domain == AudioDomain.AUDIOBOOK) {
                withContext(Dispatchers.IO) {
                    repository.saveProgress(
                        book = book,
                        chapterIndex = latest.currentIndex.coerceAtLeast(0),
                        positionMs = latest.positionMs.coerceAtLeast(0L),
                    )
                }
            }
            delay(5_000L)
        }
    }

    // Persist latest playback position immediately when leaving the player screen
    DisposableEffect(activeBook?.id) {
        val book = activeBook
        onDispose {
            if (book != null) {
                val latest = audioController.state.value
                if (latest.currentTrack?.domain == AudioDomain.AUDIOBOOK) {
                    repository.saveProgress(
                        book = book,
                        chapterIndex = latest.currentIndex.coerceAtLeast(0),
                        positionMs = latest.positionMs.coerceAtLeast(0L),
                    )
                }
            }
        }
    }

    fun addCurrentBookmark() {
        val book = activeBook ?: return
        val track = currentTrack ?: return
        val chapterIdx = playbackState.currentIndex.coerceAtLeast(0)
        val posMs = playbackState.positionMs.coerceAtLeast(0L)
        scope.launch {
            withContext(Dispatchers.IO) {
                repository.addBookmark(
                    book = book,
                    chapterIndex = chapterIdx,
                    positionMs = posMs,
                    label = "${track.title} (${formatAudiobookTimeMs(posMs)})",
                )
            }
            bookmarks = withContext(Dispatchers.IO) { repository.getBookmarks(book.id) }
        }
    }

    fun animateSheet(target: Float) {
        scope.launch {
            sheetAnim.animateTo(
                targetValue = target.coerceIn(0f, 1f),
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                ),
            )
        }
    }

    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF070709)),
    ) {
        // Ambient blurred book cover backdrop + YTM dark gradient scrim
        val artUrl = currentTrack?.artworkUrl?.takeIf { it.isNotBlank() }
        if (artUrl != null) {
            AsyncImage(
                model = remember(artUrl) {
                    ImageRequest.Builder(context)
                        .data(artUrl)
                        .size(128)
                        .build()
                },
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .blur(24.dp)
                    .alpha(0.65f),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color(0xAD0D0B09),
                            Color(0xD90A0908),
                            Color(0xF5070709),
                        ),
                    ),
                ),
        )

        if (currentTrack == null || currentTrack.domain != AudioDomain.AUDIOBOOK) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(
                    imageVector = Icons.Rounded.MenuBook,
                    contentDescription = null,
                    tint = colors.textSecondary,
                    modifier = Modifier.size(44.dp),
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "No audiobook playing",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                )
                Spacer(modifier = Modifier.height(12.dp))
                AudiobookActionPill(
                    label = "Back",
                    icon = Icons.Rounded.KeyboardArrowDown,
                    selected = false,
                    accentColor = colors.accent,
                    onClick = onBack,
                )
            }
            return@BoxWithConstraints
        }

        val maxHeightPx = with(density) { maxHeight.toPx() }
        val statusBarTopPx = with(density) { statusBarTop.toPx() }
        val collapsedSheetHeight = 56.dp + navBarBottom
        val collapsedSheetPx = with(density) { collapsedSheetHeight.toPx() }
        val miniHeaderHeight = 68.dp
        val miniHeaderPx = with(density) { miniHeaderHeight.toPx() }
        val sheetRangePx = (maxHeightPx - statusBarTopPx - miniHeaderPx - collapsedSheetPx)
            .coerceAtLeast(1f)

        val sheetProgress = sheetAnim.value
        val fullPlayerAlpha = (1f - (sheetProgress * 1.45f)).coerceIn(0f, 1f)
        val miniHeaderAlpha = ((sheetProgress - 0.55f) / 0.45f).coerceIn(0f, 1f)
        val sheetBodyAlpha = ((sheetProgress - 0.12f) / 0.5f).coerceIn(0f, 1f)
        val currentSheetHeight = lerp(
            collapsedSheetHeight,
            maxHeight - statusBarTop - miniHeaderHeight,
            sheetProgress,
        )

        val durationMs = playbackState.durationMs.coerceAtLeast(1L)
        val currentPositionMs = if (isSeeking) seekDraftMs.toLong() else playbackState.positionMs
        val chapterCount = playbackState.queue.size.coerceAtLeast(1)
        val chapterIndexDisplay = (playbackState.currentIndex + 1).coerceIn(1, chapterCount)
        val hasPreviousChapter = playbackState.currentIndex > 0
        val hasNextChapter = playbackState.currentIndex in 0 until playbackState.queue.lastIndex

        // 1. Main Full-Screen Audiobook Now Playing layout
        Column(
            modifier = Modifier
                .fillMaxSize()
                .alpha(fullPlayerAlpha)
                .padding(
                    top = statusBarTop + 6.dp,
                    bottom = collapsedSheetHeight + 6.dp,
                    start = 20.dp,
                    end = 20.dp,
                ),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Top bar: minimize, Now Playing / Chapter count, Overflow
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = "Minimize player",
                        tint = Color.White,
                        modifier = Modifier.size(30.dp),
                    )
                }

                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "Now Playing",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = Color.White.copy(alpha = 0.85f),
                    )
                    if (chapterCount > 1) {
                        Text(
                            text = "Chapter $chapterIndexDisplay of $chapterCount",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.62f),
                        )
                    }
                }

                IconButton(onClick = { showMoreSheet = true }) {
                    Icon(
                        imageVector = Icons.Rounded.MoreVert,
                        contentDescription = "More options",
                        tint = Color.White,
                    )
                }
            }

            // Cover Art + Title & Author/Book subtitle
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    var totalArtHorizDrag by remember { mutableFloatStateOf(0f) }
                    var totalArtVertDrag by remember { mutableFloatStateOf(0f) }
                    AudiobookArtworkCard(
                        track = currentTrack,
                        modifier = Modifier
                            .pointerInput(currentTrack.id) {
                                detectHorizontalDragGestures(
                                    onDragStart = { totalArtHorizDrag = 0f },
                                    onHorizontalDrag = { _, dragAmount ->
                                        totalArtHorizDrag += dragAmount
                                    },
                                    onDragEnd = {
                                        if (totalArtHorizDrag < -72f && hasNextChapter) {
                                            audioController.skipNext()
                                        } else if (totalArtHorizDrag > 72f && hasPreviousChapter) {
                                            audioController.skipPrevious()
                                        }
                                        totalArtHorizDrag = 0f
                                    },
                                )
                            }
                            .pointerInput(sheetRangePx) {
                                detectVerticalDragGestures(
                                    onDragStart = { totalArtVertDrag = 0f },
                                    onVerticalDrag = { _, dragAmount ->
                                        totalArtVertDrag += dragAmount
                                        if (dragAmount < 0f || sheetAnim.value > 0f) {
                                            val delta = -dragAmount / sheetRangePx
                                            scope.launch {
                                                sheetAnim.snapTo((sheetAnim.value + delta).coerceIn(0f, 1f))
                                            }
                                        }
                                    },
                                    onDragEnd = {
                                        animateSheet(
                                            if (totalArtVertDrag < -60f || sheetAnim.value > 0.35f) 1f else 0f,
                                        )
                                        totalArtVertDrag = 0f
                                    },
                                    onDragCancel = {
                                        animateSheet(if (sheetAnim.value > 0.5f) 1f else 0f)
                                    },
                                )
                            },
                    )

                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = currentTrack.title,
                            style = MaterialTheme.typography.headlineSmall.copy(
                                fontWeight = FontWeight.Bold,
                            ),
                            color = Color.White,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = currentTrack.subtitle.ifBlank { "Audiobook" },
                            style = MaterialTheme.typography.bodyLarge,
                            color = Color.White.copy(alpha = 0.7f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // Horizontal Scrollable Action Pill Strip (YTM style)
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = 8.dp),
            ) {
                item {
                    val label = if (bookmarks.isNotEmpty()) {
                        "Bookmark (${bookmarks.size})"
                    } else {
                        "Bookmark"
                    }
                    AudiobookActionPill(
                        label = label,
                        icon = Icons.Rounded.BookmarkAdd,
                        selected = false,
                        accentColor = colors.accent,
                        onClick = {
                            addCurrentBookmark()
                            sheetTab = AudiobookSheetTab.BOOKMARKS
                            animateSheet(1f)
                        },
                    )
                }
                item {
                    AudiobookActionPill(
                        label = "Chapters ($chapterCount)",
                        icon = Icons.AutoMirrored.Rounded.FormatListBulleted,
                        selected = false,
                        accentColor = colors.accent,
                        onClick = {
                            sheetTab = AudiobookSheetTab.CHAPTERS
                            animateSheet(1f)
                        },
                    )
                }
                item {
                    val speedText = if (playbackState.playbackSpeed == 1f) {
                        "Speed"
                    } else {
                        "${playbackState.playbackSpeed}x"
                    }
                    AudiobookActionPill(
                        label = speedText,
                        icon = Icons.Rounded.Speed,
                        selected = playbackState.playbackSpeed != 1f,
                        accentColor = colors.accent,
                        onClick = { showSpeedSheet = true },
                    )
                }
                item {
                    val remaining = playbackState.sleepTimerRemainingMs
                    val sleepLabel = when {
                        playbackState.sleepAtChapterEnd -> "Sleep • End of ch"
                        remaining != null -> "Sleep • ${formatAudiobookTimeMs(remaining)}"
                        else -> "Timer"
                    }
                    AudiobookActionPill(
                        label = sleepLabel,
                        icon = Icons.Rounded.Timer,
                        selected = playbackState.sleepAtChapterEnd || remaining != null,
                        accentColor = colors.accent,
                        onClick = { showSleepSheet = true },
                    )
                }
            }

            // Thin white seek bar + chapter timestamps
            Column(modifier = Modifier.fillMaxWidth()) {
                Slider(
                    value = currentPositionMs.coerceIn(0L, durationMs).toFloat(),
                    onValueChange = {
                        isSeeking = true
                        seekDraftMs = it
                    },
                    onValueChangeFinished = {
                        audioController.seekTo(seekDraftMs.toLong())
                        isSeeking = false
                    },
                    valueRange = 0f..durationMs.toFloat(),
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White,
                        activeTrackColor = Color.White,
                        inactiveTrackColor = Color.White.copy(alpha = 0.24f),
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = formatAudiobookTimeMs(currentPositionMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.7f),
                    )
                    Text(
                        text = formatAudiobookTimeMs(durationMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.7f),
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Primary Audiobook Transport Row: -15s, Prev Chapter, White Circle Play/Pause, Next Chapter, +30s
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = {
                        audioController.seekTo((playbackState.positionMs - SKIP_BACKWARD_MS).coerceAtLeast(0L))
                    },
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Replay10,
                        contentDescription = "Back 15 seconds",
                        tint = Color.White,
                        modifier = Modifier.size(28.dp),
                    )
                }

                IconButton(
                    onClick = audioController::skipPrevious,
                    enabled = hasPreviousChapter,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SkipPrevious,
                        contentDescription = "Previous chapter",
                        tint = Color.White.copy(alpha = if (hasPreviousChapter) 1f else 0.36f),
                        modifier = Modifier.size(34.dp),
                    )
                }

                Box(
                    modifier = Modifier
                        .size(68.dp)
                        .clip(CircleShape)
                        .background(Color.White)
                        .clickable { audioController.togglePlayPause() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (playbackState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (playbackState.isPlaying) "Pause" else "Play",
                        tint = Color(0xFF0A0908),
                        modifier = Modifier.size(36.dp),
                    )
                }

                IconButton(
                    onClick = audioController::skipNext,
                    enabled = hasNextChapter,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SkipNext,
                        contentDescription = "Next chapter",
                        tint = Color.White.copy(alpha = if (hasNextChapter) 1f else 0.36f),
                        modifier = Modifier.size(34.dp),
                    )
                }

                IconButton(
                    onClick = {
                        val target = if (playbackState.durationMs > 0L) {
                            (playbackState.positionMs + SKIP_FORWARD_MS).coerceAtMost(playbackState.durationMs)
                        } else {
                            playbackState.positionMs + SKIP_FORWARD_MS
                        }
                        audioController.seekTo(target)
                    },
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Forward30,
                        contentDescription = "Forward 30 seconds",
                        tint = Color.White,
                        modifier = Modifier.size(28.dp),
                    )
                }
            }
        }

        // 2. Morphed Mini-Header at top when Chapters / Bookmarks sheet expands
        if (sheetProgress > 0.05f) {
            var miniHorizDrag by remember { mutableFloatStateOf(0f) }
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(top = statusBarTop)
                    .height(miniHeaderHeight)
                    .alpha(miniHeaderAlpha)
                    .pointerInput(currentTrack.id) {
                        detectHorizontalDragGestures(
                            onDragStart = { miniHorizDrag = 0f },
                            onHorizontalDrag = { _, dragAmount -> miniHorizDrag += dragAmount },
                            onDragEnd = {
                                if (miniHorizDrag < -60f && hasNextChapter) {
                                    audioController.skipNext()
                                } else if (miniHorizDrag > 60f && hasPreviousChapter) {
                                    audioController.skipPrevious()
                                }
                                miniHorizDrag = 0f
                            },
                            onDragCancel = { miniHorizDrag = 0f },
                        )
                    }
                    .clickable(enabled = sheetProgress > 0.6f) { animateSheet(0f) }
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.White.copy(alpha = 0.1f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoStories,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.6f),
                        modifier = Modifier.size(20.dp),
                    )
                    if (!currentTrack.artworkUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = currentTrack.artworkUrl,
                            contentDescription = currentTrack.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = currentTrack.title,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = currentTrack.subtitle.ifBlank { "Audiobook" },
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.68f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = audioController::togglePlayPause) {
                    Icon(
                        imageVector = if (playbackState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (playbackState.isPlaying) "Pause" else "Play",
                        tint = Color.White,
                        modifier = Modifier.size(28.dp),
                    )
                }
                IconButton(onClick = { animateSheet(0f) }) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Collapse chapters",
                        tint = Color.White.copy(alpha = 0.8f),
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }

        // 3. Integrated Swipe-Up Chapters & Bookmarks Bottom Sheet
        val sheetShape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(currentSheetHeight)
                .clip(sheetShape)
                .background(Color(0xFF141312).copy(alpha = 0.96f))
                .border(BorderStroke(1.dp, Color.White.copy(alpha = 0.1f)), sheetShape),
        ) {
            // Drag handle + peek / expanded tab bar
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(sheetRangePx) {
                        var totalDrag = 0f
                        detectVerticalDragGestures(
                            onDragStart = { totalDrag = 0f },
                            onVerticalDrag = { _, dragAmount ->
                                totalDrag += dragAmount
                                val delta = -dragAmount / sheetRangePx
                                scope.launch {
                                    sheetAnim.snapTo((sheetAnim.value + delta).coerceIn(0f, 1f))
                                }
                            },
                            onDragEnd = {
                                val target = when {
                                    abs(totalDrag) > 60f -> if (totalDrag < 0f) 1f else 0f
                                    sheetAnim.value > 0.45f -> 1f
                                    else -> 0f
                                }
                                animateSheet(target)
                            },
                            onDragCancel = { animateSheet(if (sheetAnim.value > 0.5f) 1f else 0f) },
                        )
                    }
                    .clickable(enabled = sheetProgress < 0.2f) {
                        sheetTab = AudiobookSheetTab.CHAPTERS
                        animateSheet(1f)
                    }
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .width(36.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.36f)),
                )

                if (sheetProgress < 0.35f) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = navBarBottom),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Chapters",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = Color.White,
                        )
                        Text(
                            text = "  •  Chapter $chapterIndexDisplay of $chapterCount",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.65f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else {
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .alpha(sheetBodyAlpha),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AudiobookSheetFilterChip(
                                label = "Chapters ($chapterCount)",
                                selected = sheetTab == AudiobookSheetTab.CHAPTERS,
                                onClick = { sheetTab = AudiobookSheetTab.CHAPTERS },
                            )
                            AudiobookSheetFilterChip(
                                label = "Bookmarks (${bookmarks.size})",
                                selected = sheetTab == AudiobookSheetTab.BOOKMARKS,
                                onClick = { sheetTab = AudiobookSheetTab.BOOKMARKS },
                            )
                        }

                        if (sheetTab == AudiobookSheetTab.BOOKMARKS) {
                            AudiobookActionPill(
                                label = "Add",
                                icon = Icons.Rounded.BookmarkAdd,
                                selected = false,
                                accentColor = colors.accent,
                                onClick = { addCurrentBookmark() },
                            )
                        }
                    }
                }
            }

            if (sheetProgress > 0.15f) {
                HorizontalDivider(
                    color = Color.White.copy(alpha = 0.1f),
                    modifier = Modifier.alpha(sheetBodyAlpha),
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .alpha(sheetBodyAlpha)
                        .padding(bottom = navBarBottom),
                ) {
                    when (sheetTab) {
                        AudiobookSheetTab.CHAPTERS -> {
                            AudiobookChaptersList(
                                playbackState = playbackState,
                                isSheetOpen = sheetProgress > 0.7f,
                                onSelectChapter = { idx ->
                                    audioController.jumpToQueueIndex(idx)
                                    animateSheet(0f)
                                },
                            )
                        }

                        AudiobookSheetTab.BOOKMARKS -> {
                            AudiobookBookmarksList(
                                bookmarks = bookmarks,
                                onSelectBookmark = { bm ->
                                    val targetChapter = bm.chapterIndex.coerceIn(0, (playbackState.queue.size - 1).coerceAtLeast(0))
                                    if (targetChapter != playbackState.currentIndex) {
                                        audioController.jumpToQueueIndex(targetChapter)
                                    }
                                    audioController.seekTo(bm.positionMs)
                                    animateSheet(0f)
                                },
                                onDeleteBookmark = { bm ->
                                    val book = activeBook ?: return@AudiobookBookmarksList
                                    scope.launch {
                                        withContext(Dispatchers.IO) {
                                            repository.removeBookmark(book.id, bm.id)
                                        }
                                        bookmarks = withContext(Dispatchers.IO) {
                                            repository.getBookmarks(book.id)
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    // Speed Floating Bubble
    if (showSpeedSheet) {
        NuvioFloatingBubbleDialog(
            onDismissRequest = { showSpeedSheet = false },
            minWidth = 228.dp,
            maxWidth = 276.dp,
            contentPadding = PaddingValues(14.dp),
        ) {
            Text(
                text = "Playback Speed",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = colors.textPrimary,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AUDIOBOOK_SPEED_PRESETS.forEach { preset ->
                    val selected = abs(playbackState.playbackSpeed - preset) < 0.05f
                    PlayerActionPill(
                        label = "${preset}x",
                        selected = selected,
                        onClick = {
                            audioController.setPlaybackSpeed(preset)
                            repository.setPlaybackSpeed(preset)
                            showSpeedSheet = false
                        },
                    )
                }
            }
        }
    }

    // Sleep Timer Floating Bubble
    if (showSleepSheet) {
        NuvioFloatingBubbleDialog(
            onDismissRequest = { showSleepSheet = false },
            minWidth = 228.dp,
            maxWidth = 276.dp,
            contentPadding = PaddingValues(14.dp),
        ) {
            Text(
                text = "Sleep Timer",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = colors.textPrimary,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AUDIOBOOK_SLEEP_TIMER_PRESETS_MIN.forEach { minutes ->
                    PlayerActionPill(
                        label = if (minutes == 0) "Off" else "${minutes}m",
                        selected = minutes == 0 && !playbackState.sleepAtChapterEnd && playbackState.sleepTimerRemainingMs == null,
                        onClick = {
                            if (minutes <= 0) {
                                audioController.cancelSleepTimer()
                            } else {
                                audioController.startSleepTimer(minutes * 60_000L)
                            }
                            showSleepSheet = false
                        },
                    )
                }
                PlayerActionPill(
                    label = "End of chapter",
                    selected = playbackState.sleepAtChapterEnd,
                    onClick = {
                        audioController.startSleepTimerEndOfChapter()
                        showSleepSheet = false
                    },
                )
            }
        }
    }

    // Overflow More Options Bubble
    if (showMoreSheet) {
        NuvioFloatingBubbleDialog(
            onDismissRequest = { showMoreSheet = false },
            minWidth = 232.dp,
            maxWidth = 280.dp,
            contentPadding = PaddingValues(14.dp),
        ) {
            Text(
                text = currentTrack?.title ?: "Audiobook Options",
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            NuvioBubbleActionRow(
                label = "Playback Speed (${playbackState.playbackSpeed}x)",
                selected = playbackState.playbackSpeed != 1f,
                icon = Icons.Rounded.Speed,
                onClick = {
                    showMoreSheet = false
                    showSpeedSheet = true
                },
            )
            NuvioBubbleActionRow(
                label = when {
                    playbackState.sleepAtChapterEnd -> "Sleep Timer • End of chapter"
                    playbackState.sleepTimerRemainingMs != null ->
                        "Sleep Timer • ${formatAudiobookTimeMs(playbackState.sleepTimerRemainingMs ?: 0L)}"
                    else -> "Sleep Timer"
                },
                selected = playbackState.sleepAtChapterEnd || playbackState.sleepTimerRemainingMs != null,
                icon = Icons.Rounded.Timer,
                onClick = {
                    showMoreSheet = false
                    showSleepSheet = true
                },
            )
            NuvioBubbleActionRow(
                label = "Add Bookmark at ${formatAudiobookTimeMs(playbackState.positionMs)}",
                icon = Icons.Rounded.BookmarkAdd,
                onClick = {
                    showMoreSheet = false
                    addCurrentBookmark()
                    sheetTab = AudiobookSheetTab.BOOKMARKS
                    animateSheet(1f)
                },
            )
            NuvioBubbleActionRow(
                label = "Close Player",
                isDestructive = true,
                icon = Icons.Rounded.Close,
                onClick = {
                    showMoreSheet = false
                    audioController.stop()
                    onBack()
                },
            )
        }
    }
}

@Composable
private fun AudiobookArtworkCard(
    track: AudioTrackItem,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier = modifier
            .fillMaxWidth(0.84f)
            .aspectRatio(1f)
            .clip(shape)
            .background(Color.White.copy(alpha = 0.08f))
            .border(BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)), shape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Rounded.MenuBook,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.45f),
            modifier = Modifier.size(64.dp),
        )
        if (!track.artworkUrl.isNullOrBlank()) {
            AsyncImage(
                model = track.artworkUrl,
                contentDescription = track.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun AudiobookActionPill(
    label: String,
    icon: ImageVector?,
    selected: Boolean,
    accentColor: Color,
    onClick: () -> Unit,
) {
    val bgColor = if (selected) accentColor.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.12f)
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(bgColor)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) accentColor else Color.White,
                modifier = Modifier.size(18.dp),
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
            color = Color.White,
            maxLines = 1,
        )
    }
}

@Composable
private fun AudiobookSheetFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) Color.White else Color.White.copy(alpha = 0.12f))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            color = if (selected) Color(0xFF0A0908) else Color.White,
            maxLines = 1,
        )
    }
}

@Composable
private fun AudiobookChaptersList(
    playbackState: AudioPlaybackState,
    isSheetOpen: Boolean,
    onSelectChapter: (Int) -> Unit,
) {
    val queue = playbackState.queue
    if (queue.isEmpty()) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "No chapters queued.",
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.6f),
            )
        }
        return
    }

    val listState = rememberLazyListState()
    LaunchedEffect(isSheetOpen, playbackState.currentIndex) {
        if (isSheetOpen && playbackState.currentIndex in queue.indices) {
            listState.scrollToItem(playbackState.currentIndex)
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        itemsIndexed(
            items = queue,
            key = { idx, item -> "chapter_${item.id}_$idx" },
        ) { idx, item ->
            val active = idx == playbackState.currentIndex
            val rowShape = RoundedCornerShape(10.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(rowShape)
                    .background(if (active) Color.White.copy(alpha = 0.14f) else Color.Transparent, rowShape)
                    .clickable { onSelectChapter(idx) }
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.White.copy(alpha = 0.1f)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (!item.artworkUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = item.artworkUrl,
                            contentDescription = item.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Text(
                            text = "${idx + 1}",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                            color = Color.White.copy(alpha = 0.72f),
                        )
                    }
                    if (active) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = 0.45f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (playbackState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.bodyLarge.copy(
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        ),
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "Chapter ${idx + 1}",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.64f),
                    )
                }
            }
        }
    }
}

@Composable
private fun AudiobookBookmarksList(
    bookmarks: List<AudiobookBookmark>,
    onSelectBookmark: (AudiobookBookmark) -> Unit,
    onDeleteBookmark: (AudiobookBookmark) -> Unit,
) {
    if (bookmarks.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "No bookmarks yet. Tap Bookmark to save this timestamp.",
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.6f),
            )
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        itemsIndexed(
            items = bookmarks,
            key = { _, bm -> bm.id },
        ) { _, bm ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.White.copy(alpha = 0.08f))
                    .clickable { onSelectBookmark(bm) }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = bm.label,
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "Chapter ${bm.chapterIndex + 1} • ${formatAudiobookTimeMs(bm.positionMs)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.64f),
                    )
                }
                IconButton(
                    onClick = { onDeleteBookmark(bm) },
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "Delete bookmark",
                        tint = Color.White.copy(alpha = 0.72f),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}
