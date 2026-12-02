package com.nuvio.plus.feature.manga

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.FitScreen
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.ViewDay
import androidx.compose.material.icons.rounded.ZoomOutMap
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.nuvio.plus.core.ui.components.nuvioSheetContainerColor
import com.nuvio.plus.core.ui.theme.nuvioColors
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

private enum class MangaReaderFit(
    val label: String,
    val contentScale: ContentScale,
    val icon: ImageVector,
) {
    FIT_WIDTH("Fit Width", ContentScale.FillWidth, Icons.Rounded.FitScreen),
    FIT_PAGE("Fit Page", ContentScale.Fit, Icons.Rounded.AspectRatio),
    STRETCH("Stretch", ContentScale.FillBounds, Icons.Rounded.ZoomOutMap),
    ;

    fun next(): MangaReaderFit = when (this) {
        FIT_WIDTH -> FIT_PAGE
        FIT_PAGE -> STRETCH
        STRETCH -> FIT_WIDTH
    }
}

/**
 * Full-screen manga chapter reader styled after VyseTV's reader with a clean black canvas,
 * tap-zone & scroll-driven glass chrome, pinch-to-zoom/pan, page fit options,
 * persistent bottom progress hairline, end-of-chapter transition card, and offline caching.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MangaReaderScreen(
    route: MangaReaderRoute,
    repository: MangaRepository,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.nuvioColors
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    var readingMode by remember { mutableStateOf(repository.getReadingMode()) }
    var readerFit by remember {
        mutableStateOf(
            MangaReaderFit.entries.firstOrNull { it.name == repository.getReaderFitName() }
                ?: MangaReaderFit.FIT_WIDTH,
        )
    }
    var showChrome by remember { mutableStateOf(true) }
    var showChapterSheet by remember { mutableStateOf(false) }

    var chapters by remember(route.mangaId) {
        mutableStateOf<List<MangaChapter>>(emptyList())
    }
    var activeManga by remember(route.mangaId, route.title) {
        mutableStateOf(
            repository.getReadingHistory().firstOrNull { it.manga.id == route.mangaId }?.manga
                ?: MangaDetailsRoute(
                    id = route.mangaId,
                    title = route.title,
                    url = "${MangaHtmlParser.WEEBCENTRAL_BASE_URL}/series/${route.mangaId}",
                ).toMangaItem(),
        )
    }
    var currentChapterIndex by remember(route.mangaId, route.chapterId) {
        mutableIntStateOf(-1)
    }
    var currentPageIndex by remember(route.mangaId, route.chapterId) {
        mutableIntStateOf(0)
    }
    var pendingRestorePage by remember(route.mangaId, route.chapterId) {
        mutableStateOf<Int?>(null)
    }

    var pages by remember { mutableStateOf<List<String>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }

    var zoomScale by remember { mutableFloatStateOf(1f) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }
    var isChapterDownloaded by remember { mutableStateOf(false) }
    var isDownloadingChapter by remember { mutableStateOf(false) }
    var downloadProgress by remember { mutableStateOf<Pair<Int, Int>?>(null) }

    val currentChapter = chapters.getOrNull(currentChapterIndex)
        ?: MangaChapter.fromRaw(
            id = route.chapterId,
            rawName = route.chapterTitle.ifBlank { "Chapter" },
            url = route.chapterUrl,
        )

    // Sync offline download status when chapter changes
    LaunchedEffect(currentChapter.id) {
        isChapterDownloaded = repository.isChapterDownloaded(currentChapter.id)
    }

    // Load chapter list & restore saved page if returning to this chapter
    LaunchedEffect(route.mangaId, route.chapterId) {
        val historyEntry = repository.getReadingHistory().firstOrNull { it.manga.id == route.mangaId }
        if (historyEntry != null) {
            activeManga = historyEntry.manga
        }
        val fetched = runCatching { repository.getChapters(route.mangaId) }.getOrDefault(emptyList())
        val baseList = fetched.ifEmpty { historyEntry?.chapters.orEmpty() }
        chapters = orderChaptersChronologically(baseList)

        val idx = chapters.indexOfFirst { it.id == route.chapterId }
        if (idx >= 0) {
            currentChapterIndex = idx
        } else if (chapters.isNotEmpty()) {
            currentChapterIndex = 0
        }

        val saved = repository.getProgress(route.mangaId)
        if (saved != null && saved.chapterId == route.chapterId && saved.pageIndex > 0) {
            pendingRestorePage = saved.pageIndex
            currentPageIndex = saved.pageIndex
        }
    }

    // Load pages whenever the active chapter changes
    LaunchedEffect(currentChapter.id, currentChapterIndex) {
        isLoading = true
        error = null
        zoomScale = 1f
        panOffset = Offset.Zero
        runCatching { repository.getChapterPages(currentChapter.id) }
            .onSuccess { loadedPages ->
                pages = loadedPages
                isLoading = false
                if (loadedPages.isEmpty()) {
                    error = "No pages returned for this chapter."
                }
            }
            .onFailure { err ->
                pages = emptyList()
                isLoading = false
                error = err.message ?: "Failed to load chapter pages."
            }
    }

    // Save reading progress periodically / on page change
    LaunchedEffect(currentChapter.id, currentPageIndex, pages.size) {
        if (pages.isNotEmpty() && currentChapterIndex >= 0) {
            repository.saveProgress(
                manga = activeManga,
                chapterIndex = currentChapterIndex,
                pageIndex = currentPageIndex.coerceIn(0, pages.lastIndex),
                chapters = chapters,
            )
        }
    }

    // Also persist latest progress immediately on dispose
    DisposableEffect(currentChapter.id, currentChapterIndex, currentPageIndex, pages.size) {
        onDispose {
            if (pages.isNotEmpty() && currentChapterIndex >= 0) {
                repository.saveProgress(
                    manga = activeManga,
                    chapterIndex = currentChapterIndex,
                    pageIndex = currentPageIndex.coerceIn(0, pages.lastIndex),
                    chapters = chapters,
                )
            }
        }
    }

    fun selectChapter(targetIdx: Int) {
        if (targetIdx !in chapters.indices) return
        currentChapterIndex = targetIdx
        currentPageIndex = 0
        pendingRestorePage = 0
        zoomScale = 1f
        panOffset = Offset.Zero
        showChapterSheet = false
    }

    val hasPrevChapter = currentChapterIndex > 0
    val hasNextChapter = currentChapterIndex >= 0 && currentChapterIndex < chapters.lastIndex

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        val viewportWidthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val viewportHeightPx = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
        val listState = rememberLazyListState()

        val verticalChromeConnection = remember {
            var scrollAccumulator = 0f
            object : NestedScrollConnection {
                override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                    val dy = available.y
                    if (dy < -10f) {
                        scrollAccumulator = (scrollAccumulator + dy).coerceAtLeast(-120f)
                        if (scrollAccumulator < -28f && showChrome) {
                            showChrome = false
                        }
                    } else if (dy > 10f) {
                        scrollAccumulator = (scrollAccumulator + dy).coerceAtLeast(0f)
                        val nearTop = listState.firstVisibleItemIndex == 0 &&
                            listState.firstVisibleItemScrollOffset < 80
                        if (nearTop || scrollAccumulator > 84f) {
                            showChrome = true
                            scrollAccumulator = 0f
                        }
                    }
                    return Offset.Zero
                }
            }
        }

        // Active page reader canvas
        when {
            isLoading -> {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(color = colors.accent)
                        Text(
                            text = "Loading ${currentChapter.displayTitle}...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White.copy(alpha = 0.72f),
                        )
                    }
                }
            }

            error != null -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable { showChrome = !showChrome }
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = error ?: "Unable to load chapter",
                            style = MaterialTheme.typography.bodyLarge,
                            color = colors.error,
                            textAlign = TextAlign.Center,
                        )
                        Button(
                            onClick = {
                                val target = currentChapterIndex.coerceAtLeast(0)
                                currentChapterIndex = -1
                                currentChapterIndex = target
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = colors.accent),
                        ) {
                            Text("Retry", color = colors.onAccent)
                        }
                    }
                }
            }

            readingMode == MangaReadingMode.VERTICAL_WEBTOON -> {
                LaunchedEffect(pages, pendingRestorePage) {
                    val restore = pendingRestorePage
                    if (restore != null && pages.isNotEmpty()) {
                        listState.scrollToItem(restore.coerceIn(0, pages.lastIndex))
                        pendingRestorePage = null
                    }
                }

                LaunchedEffect(listState, pages) {
                    snapshotFlow { listState.firstVisibleItemIndex }
                        .distinctUntilChanged()
                        .collect { idx ->
                            if (pages.isNotEmpty()) {
                                currentPageIndex = idx.coerceIn(0, pages.lastIndex)
                            }
                        }
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .nestedScroll(verticalChromeConnection)
                        .pointerInput(pages.size) {
                            handlePinchZoomAndPan(
                                getZoom = { zoomScale },
                                getPan = { panOffset },
                                onUpdate = { newZoom, newPan ->
                                    zoomScale = newZoom
                                    panOffset = newPan
                                },
                            )
                        }
                        .pointerInput(pages.size, zoomScale, viewportWidthPx, viewportHeightPx) {
                            detectTapGestures(
                                onDoubleTap = {
                                    if (zoomScale > 1.05f) {
                                        zoomScale = 1f
                                        panOffset = Offset.Zero
                                    } else {
                                        zoomScale = 2.2f
                                    }
                                },
                                onTap = { offset ->
                                    if (zoomScale > 1.02f) {
                                        zoomScale = 1f
                                        panOffset = Offset.Zero
                                    } else {
                                        val fracX = offset.x / viewportWidthPx
                                        when {
                                            fracX < 0.28f -> {
                                                scope.launch {
                                                    listState.animateScrollBy(-viewportHeightPx * 0.72f)
                                                }
                                            }
                                            fracX > 0.72f -> {
                                                scope.launch {
                                                    listState.animateScrollBy(viewportHeightPx * 0.72f)
                                                }
                                            }
                                            else -> showChrome = !showChrome
                                        }
                                    }
                                },
                            )
                        },
                ) {
                    LazyColumn(
                        state = listState,
                        userScrollEnabled = zoomScale <= 1.02f,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = zoomScale
                                scaleY = zoomScale
                                translationX = panOffset.x
                                translationY = panOffset.y
                            },
                    ) {
                        itemsIndexed(
                            items = pages,
                            key = { index, url -> "v_${currentChapter.id}_${index}_$url" },
                        ) { index, imageUrl ->
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(Color.Black),
                                contentAlignment = Alignment.Center,
                            ) {
                                AsyncImage(
                                    model = repository.resolvePageModel(currentChapter.id, index, imageUrl),
                                    contentDescription = "Page ${index + 1}",
                                    contentScale = ContentScale.FillWidth,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 240.dp),
                                )
                            }
                        }

                        item(key = "end_card_${currentChapter.id}") {
                            EndOfChapterCard(
                                chapterLabel = currentChapter.displayTitle,
                                nextChapterLabel = chapters.getOrNull(currentChapterIndex + 1)?.displayTitle,
                                onNextChapter = { selectChapter(currentChapterIndex + 1) },
                                onBackToSeries = onBack,
                            )
                        }
                    }
                }
            }

            else -> {
                val isRtl = readingMode == MangaReadingMode.PAGED_RTL
                val totalPagerItems = pages.size + 1
                val pagerState = rememberPagerState(
                    initialPage = currentPageIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0)),
                    pageCount = { totalPagerItems },
                )

                LaunchedEffect(pages, pendingRestorePage) {
                    val restore = pendingRestorePage
                    if (restore != null && pages.isNotEmpty()) {
                        pagerState.scrollToPage(restore.coerceIn(0, pages.lastIndex))
                        pendingRestorePage = null
                    }
                }

                LaunchedEffect(pagerState, pages) {
                    snapshotFlow { pagerState.currentPage }
                        .distinctUntilChanged()
                        .collect { page ->
                            if (pages.isNotEmpty()) {
                                currentPageIndex = page.coerceIn(0, pages.lastIndex)
                                zoomScale = 1f
                                panOffset = Offset.Zero
                            }
                        }
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(pages.size) {
                            handlePinchZoomAndPan(
                                getZoom = { zoomScale },
                                getPan = { panOffset },
                                onUpdate = { newZoom, newPan ->
                                    zoomScale = newZoom
                                    panOffset = newPan
                                },
                            )
                        }
                        .pointerInput(
                            pagerState,
                            isRtl,
                            pages.size,
                            zoomScale,
                            viewportWidthPx,
                        ) {
                            detectTapGestures(
                                onDoubleTap = {
                                    if (zoomScale > 1.05f) {
                                        zoomScale = 1f
                                        panOffset = Offset.Zero
                                    } else {
                                        zoomScale = 2.2f
                                    }
                                },
                                onTap = { offset ->
                                    if (zoomScale > 1.02f) {
                                        zoomScale = 1f
                                        panOffset = Offset.Zero
                                        return@detectTapGestures
                                    }
                                    val fracX = offset.x / viewportWidthPx
                                    when {
                                        fracX < 0.30f -> {
                                            val target = if (isRtl) pagerState.currentPage + 1 else pagerState.currentPage - 1
                                            if (target in 0 until totalPagerItems) {
                                                scope.launch { pagerState.animateScrollToPage(target) }
                                            }
                                        }
                                        fracX > 0.70f -> {
                                            val target = if (isRtl) pagerState.currentPage - 1 else pagerState.currentPage + 1
                                            if (target in 0 until totalPagerItems) {
                                                scope.launch { pagerState.animateScrollToPage(target) }
                                            }
                                        }
                                        else -> showChrome = !showChrome
                                    }
                                },
                            )
                        },
                ) {
                    HorizontalPager(
                        state = pagerState,
                        reverseLayout = isRtl,
                        userScrollEnabled = zoomScale <= 1.02f,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = zoomScale
                                scaleY = zoomScale
                                translationX = panOffset.x
                                translationY = panOffset.y
                            },
                    ) { pageIndex ->
                        if (pageIndex >= pages.size) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(24.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                EndOfChapterCard(
                                    chapterLabel = currentChapter.displayTitle,
                                    nextChapterLabel = chapters.getOrNull(currentChapterIndex + 1)?.displayTitle,
                                    onNextChapter = { selectChapter(currentChapterIndex + 1) },
                                    onBackToSeries = onBack,
                                )
                            }
                        } else {
                            val imageModel = repository.resolvePageModel(
                                currentChapter.id,
                                pageIndex,
                                pages[pageIndex],
                            )
                            if (readerFit == MangaReaderFit.FIT_WIDTH) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .verticalScroll(rememberScrollState()),
                                    contentAlignment = Alignment.TopCenter,
                                ) {
                                    AsyncImage(
                                        model = imageModel,
                                        contentDescription = "Page ${pageIndex + 1}",
                                        contentScale = ContentScale.FillWidth,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            } else {
                                Box(
                                    modifier = Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    AsyncImage(
                                        model = imageModel,
                                        contentDescription = "Page ${pageIndex + 1}",
                                        contentScale = readerFit.contentScale,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Top Floating Glass Bar (VyseTV style)
        AnimatedVisibility(
            visible = showChrome,
            enter = fadeIn() + slideInVertically(initialOffsetY = { -it }),
            exit = fadeOut() + slideOutVertically(targetOffsetY = { -it }),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xBD0D1016))
                    .border(
                        BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
                        RoundedCornerShape(16.dp),
                    )
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ReaderGlassIconButton(
                    icon = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back",
                    onClick = onBack,
                )

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                    Text(
                        text = route.title,
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val subtitle = buildList {
                        add(currentChapter.displayTitle)
                        if (pages.isNotEmpty()) {
                            add("${currentPageIndex + 1} / ${pages.size}")
                        }
                        add(readingMode.label)
                    }.joinToString("  •  ")
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp),
                        color = Color.White.copy(alpha = 0.68f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (readingMode != MangaReadingMode.VERTICAL_WEBTOON) {
                    ReaderGlassIconButton(
                        icon = readerFit.icon,
                        contentDescription = "Fit: ${readerFit.label}",
                        onClick = {
                            val next = readerFit.next()
                            readerFit = next
                            repository.setReaderFitName(next.name)
                        },
                    )
                }

                ReaderGlassIconButton(
                    icon = if (readingMode == MangaReadingMode.VERTICAL_WEBTOON) {
                        Icons.Rounded.AutoStories
                    } else {
                        Icons.Rounded.ViewDay
                    },
                    contentDescription = "Switch Reading Mode",
                    onClick = {
                        val nextMode = when (readingMode) {
                            MangaReadingMode.VERTICAL_WEBTOON -> MangaReadingMode.PAGED_LTR
                            MangaReadingMode.PAGED_LTR -> MangaReadingMode.PAGED_RTL
                            MangaReadingMode.PAGED_RTL -> MangaReadingMode.VERTICAL_WEBTOON
                        }
                        pendingRestorePage = currentPageIndex
                        readingMode = nextMode
                        repository.setReadingMode(nextMode)
                    },
                )

                if (isDownloadingChapter) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .background(Color.White.copy(alpha = 0.1f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(
                            progress = {
                                val prog = downloadProgress
                                if (prog != null && prog.second > 0) {
                                    prog.first.toFloat() / prog.second.toFloat()
                                } else {
                                    0f
                                }
                            },
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = colors.accent,
                        )
                    }
                } else {
                    ReaderGlassIconButton(
                        icon = if (isChapterDownloaded) Icons.Rounded.DownloadDone else Icons.Rounded.Download,
                        contentDescription = if (isChapterDownloaded) "Remove offline cache" else "Save chapter offline",
                        tint = if (isChapterDownloaded) colors.accent else Color.White,
                        onClick = {
                            if (isChapterDownloaded) {
                                scope.launch {
                                    repository.removeDownloadedChapter(currentChapter.id)
                                    isChapterDownloaded = false
                                }
                            } else if (pages.isNotEmpty()) {
                                scope.launch {
                                    isDownloadingChapter = true
                                    downloadProgress = 0 to pages.size
                                    repository.downloadChapterPages(
                                        chapterId = currentChapter.id,
                                        pageUrls = pages,
                                        onProgress = { done, total -> downloadProgress = done to total },
                                    )
                                    isChapterDownloaded = repository.isChapterDownloaded(currentChapter.id)
                                    isDownloadingChapter = false
                                    downloadProgress = null
                                }
                            }
                        },
                    )
                }

                if (chapters.isNotEmpty()) {
                    ReaderGlassIconButton(
                        icon = Icons.AutoMirrored.Rounded.FormatListBulleted,
                        contentDescription = "Chapters",
                        onClick = { showChapterSheet = true },
                    )
                }
            }
        }

        // Persistent 3dp VyseTV bottom reading progress hairline
        if (pages.isNotEmpty()) {
            val progressFraction = ((currentPageIndex + 1f) / pages.size.toFloat()).coerceIn(0f, 1f)
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(3.dp)
                    .background(Color.White.copy(alpha = 0.08f)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progressFraction)
                        .fillMaxHeight()
                        .background(
                            Brush.horizontalGradient(
                                listOf(colors.accent, colors.glowColor),
                            ),
                        ),
                )
            }
        }
    }

    if (showChapterSheet) {
        ModalBottomSheet(
            onDismissRequest = { showChapterSheet = false },
            containerColor = nuvioSheetContainerColor(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Chapters (${chapters.size})",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = colors.textPrimary,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ReaderGlassIconButton(
                            icon = Icons.Rounded.SkipPrevious,
                            contentDescription = "Previous chapter",
                            enabled = hasPrevChapter,
                            onClick = { if (hasPrevChapter) selectChapter(currentChapterIndex - 1) },
                        )
                        ReaderGlassIconButton(
                            icon = Icons.Rounded.SkipNext,
                            contentDescription = "Next chapter",
                            enabled = hasNextChapter,
                            onClick = { if (hasNextChapter) selectChapter(currentChapterIndex + 1) },
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    itemsIndexed(
                        items = chapters,
                        key = { _, ch -> ch.id },
                    ) { idx, ch ->
                        val active = idx == currentChapterIndex
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (active) colors.accent.copy(alpha = 0.18f)
                                    else Color.White.copy(alpha = 0.05f),
                                )
                                .border(
                                    width = 1.dp,
                                    color = if (active) colors.accent.copy(alpha = 0.6f) else Color.Transparent,
                                    shape = RoundedCornerShape(10.dp),
                                )
                                .clickable { selectChapter(idx) }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = ch.displayTitle,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                ),
                                color = if (active) Color.White else colors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (active) {
                                Text(
                                    text = "Reading",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.accent,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReaderGlassIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    tint: Color = Color.White,
) {
    Box(
        modifier = Modifier
            .size(38.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = if (enabled) 0.1f else 0.04f))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (enabled) tint else Color.White.copy(alpha = 0.35f),
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun EndOfChapterCard(
    chapterLabel: String,
    nextChapterLabel: String?,
    onNextChapter: () -> Unit,
    onBackToSeries: () -> Unit,
) {
    val colors = MaterialTheme.nuvioColors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            text = "End of $chapterLabel",
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = Color.White,
            textAlign = TextAlign.Center,
        )
        if (nextChapterLabel != null) {
            Button(
                onClick = onNextChapter,
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(containerColor = colors.accent),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.SkipNext,
                    contentDescription = null,
                    tint = colors.onAccent,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Next: $nextChapterLabel",
                    color = colors.onAccent,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        } else {
            Text(
                text = "You're all caught up.",
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.68f),
            )
            OutlinedButton(
                onClick = onBackToSeries,
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.28f)),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Back to series", color = Color.White)
            }
        }
    }
}

private suspend fun PointerInputScope.handlePinchZoomAndPan(
    getZoom: () -> Float,
    getPan: () -> Offset,
    onUpdate: (Float, Offset) -> Unit,
) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        var zoom = getZoom()
        var pan = getPan()
        val maxPanX = size.width * 1.2f
        val maxPanY = size.height * 1.2f
        do {
            val event = awaitPointerEvent()
            val pointerCount = event.changes.count { it.pressed }
            if (pointerCount >= 2 || zoom > 1.02f) {
                val zoomChange = event.calculateZoom()
                val panChange = event.calculatePan()
                if (zoomChange != 1f || panChange != Offset.Zero) {
                    val newZoom = (zoom * zoomChange).coerceIn(1f, 3.5f)
                    val newPan = if (newZoom <= 1.02f) {
                        Offset.Zero
                    } else {
                        Offset(
                            x = (pan.x + panChange.x).coerceIn(-maxPanX, maxPanX),
                            y = (pan.y + panChange.y).coerceIn(-maxPanY, maxPanY),
                        )
                    }
                    zoom = newZoom
                    pan = newPan
                    onUpdate(newZoom, newPan)
                    event.changes.forEach { change ->
                        if (change.positionChanged()) {
                            change.consume()
                        }
                    }
                }
            }
        } while (event.changes.any { it.pressed })
    }
}

internal fun orderChaptersChronologically(chapters: List<MangaChapter>): List<MangaChapter> {
    if (chapters.size <= 1) return chapters
    val firstNum = chapters.first().number
    val lastNum = chapters.last().number
    return if (firstNum != null && lastNum != null && firstNum > lastNum) {
        chapters.asReversed()
    } else {
        chapters
    }
}
