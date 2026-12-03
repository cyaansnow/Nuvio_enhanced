package com.nuvio.plus.feature.music

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.DisposableEffect
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.nuvio.plus.core.database.LocalPreferencesStore
import com.nuvio.plus.core.player.AudioPlaybackController
import com.nuvio.plus.core.player.AudioPlaybackState
import com.nuvio.plus.core.player.AudioRepeatMode
import com.nuvio.plus.core.player.AudioTrackItem
import com.nuvio.plus.core.ui.components.PlayerActionPill
import com.nuvio.plus.core.ui.components.nuvioSheetContainerColor
import com.nuvio.plus.core.ui.theme.nuvioColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

private val SPEED_PRESETS = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
private val SLEEP_TIMER_PRESETS_MIN = listOf(0, 15, 30, 60)
private const val LYRICS_SYNC_LEAD_MS = 250L

private enum class YtmSheetMode {
    QUEUE,
    LYRICS,
}

private enum class YtmQueueFilter(val label: String) {
    ALL("All"),
    UP_NEXT("Up Next"),
    RELATED("Related"),
}

/**
 * Full-screen YouTube Music-inspired Now Playing player featuring ambient blurred artwork,
 * clean top bar, pill action strip, transport row, and an integrated swipe-up sheet supporting
 * both Queue (`All` / `Up Next` / `Related`) and Lyrics modes with a morphed mini-player header.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MusicPlayerScreen(
    audioController: AudioPlaybackController,
    lyricsService: LyricsService,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    audioResolver: YoutubeAudioResolver? = null,
    preferencesStore: LocalPreferencesStore? = null,
    ytMusicClient: YtMusicClient? = null,
    onOpenArtist: ((artistId: String?, artistName: String) -> Unit)? = null,
) {
    val colors = MaterialTheme.nuvioColors
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val density = LocalDensity.current
    val playbackState by audioController.state.collectAsState()
    val currentTrack = playbackState.currentTrack

    var sheetMode by remember { mutableStateOf(YtmSheetMode.QUEUE) }
    var queueFilter by remember { mutableStateOf(YtmQueueFilter.ALL) }
    val sheetAnim = remember { Animatable(0f) }

    var showMoreSheet by remember { mutableStateOf(false) }
    var showSleepSheet by remember { mutableStateOf(false) }
    var showPlaylistSheet by remember { mutableStateOf(false) }
    var startingRadio by remember { mutableStateOf(false) }
    var batteryBannerDismissed by remember { mutableStateOf(false) }
    var isIgnoringBattery by remember {
        mutableStateOf(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                context.getSystemService(PowerManager::class.java)
                    ?.isIgnoringBatteryOptimizations(context.packageName) ?: true
            } else {
                true
            },
        )
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                isIgnoringBattery = context.getSystemService(PowerManager::class.java)
                    ?.isIgnoringBatteryOptimizations(context.packageName) ?: true
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    var customPlaylists by remember(preferencesStore) {
        mutableStateOf(preferencesStore?.let { MusicLibraryStore.loadPlaylists(it) }.orEmpty())
    }
    var lyricsData by remember { mutableStateOf(LyricsData.Empty) }
    var isLoadingLyrics by remember { mutableStateOf(false) }
    var relatedTracks by remember(currentTrack?.id) { mutableStateOf<List<MusicTrack>>(emptyList()) }
    var isLoadingRelated by remember(currentTrack?.id) { mutableStateOf(false) }
    var relatedReloadNonce by remember(currentTrack?.id) { mutableIntStateOf(0) }
    var isSeeking by remember { mutableStateOf(false) }
    var seekFraction by remember { mutableFloatStateOf(0f) }
    var likedIds by remember(preferencesStore) {
        mutableStateOf(
            preferencesStore?.let { MusicLibraryStore.loadLikedTracks(it).mapTo(HashSet()) { tr -> tr.id } }
                ?: emptySet(),
        )
    }

    val lyricsListState = rememberLazyListState()

    fun expandSheetTo(mode: YtmSheetMode) {
        sheetMode = mode
        scope.launch {
            sheetAnim.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                ),
            )
        }
    }

    fun collapseSheet() {
        scope.launch {
            sheetAnim.animateTo(
                targetValue = 0f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                ),
            )
        }
    }

    fun toggleLikeCurrentTrack() {
        val tr = currentTrack ?: return
        val prefs = preferencesStore ?: return
        val updated = MusicLibraryStore.toggleLikedTrack(
            prefs,
            MusicTrack(
                id = tr.id,
                title = tr.title,
                artist = tr.subtitle.substringBefore("•").trim(),
                coverUrl = tr.artworkUrl.orEmpty(),
                durationSeconds = (playbackState.durationMs / 1_000L).toInt(),
            ),
        )
        likedIds = updated.mapTo(HashSet()) { it.id }
    }

    suspend fun fetchMixTracks(client: YtMusicClient, tr: AudioTrackItem): List<MusicTrack> {
        val videoId = tr.id.removePrefix("yt:")
        fun filterSelf(list: List<MusicTrack>): List<MusicTrack> =
            list.filter { it.id != tr.id && it.id.removePrefix("yt:") != videoId }

        var radio = filterSelf(client.getRadio(videoId))
        if (radio.isEmpty()) {
            val artistQuery = tr.subtitle.substringBefore("•").trim()
            val query = listOf(tr.title, artistQuery).filter { it.isNotBlank() }.joinToString(" ")
            val fallbackId = client.searchTracks(query, limit = 5)
                .firstOrNull()
                ?.id
                ?.removePrefix("yt:")
            if (!fallbackId.isNullOrBlank()) {
                radio = filterSelf(client.getRadio(fallbackId))
            }
        }
        return radio
    }

    fun startRadioForCurrentTrack() {
        val tr = currentTrack ?: return
        val client = ytMusicClient ?: return
        if (startingRadio) return
        startingRadio = true
        scope.launch {
            try {
                val radio = fetchMixTracks(client, tr)
                if (radio.isNotEmpty()) {
                    relatedTracks = radio
                    audioController.setAutoplayEnabled(true)
                    audioController.extendQueue(
                        radio.map { it.toAudioTrackItem("${MusicLibraryStore.LAZY_YT_SCHEME}${it.id}") },
                        asAutoAdded = true,
                    )
                    if (queueFilter == YtmQueueFilter.RELATED) {
                        queueFilter = YtmQueueFilter.UP_NEXT
                    }
                    expandSheetTo(YtmSheetMode.QUEUE)
                    Toast.makeText(context, "Added ${radio.size} Mix tracks", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, "Couldn't build a mix for this track", Toast.LENGTH_SHORT).show()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                Toast.makeText(context, "Couldn't build a mix for this track", Toast.LENGTH_SHORT).show()
            } finally {
                startingRadio = false
            }
        }
    }

    // Lazy YouTube audio stream resolution when advancing to an unresolved yt:// track
    LaunchedEffect(currentTrack?.id, currentTrack?.streamUrl) {
        val tr = currentTrack ?: return@LaunchedEffect
        val resolver = audioResolver ?: return@LaunchedEffect
        if (tr.streamUrl.startsWith(MusicLibraryStore.LAZY_YT_SCHEME)) {
            val artist = tr.subtitle.substringBefore("•").trim()
            val resolved = resolver.resolve(
                MusicTrack(
                    id = tr.id,
                    title = tr.title,
                    artist = artist,
                    coverUrl = tr.artworkUrl.orEmpty(),
                ),
            )
            if (resolved != null) {
                audioController.updateTrackStream(tr.id, resolved.url, resolved.headers)
            }
        }
    }

    var fetchedLyricsDurationSec by remember(currentTrack?.id) { mutableIntStateOf(-1) }
    val knownDurationSec = (playbackState.durationMs / 1_000L).toInt()
    LaunchedEffect(currentTrack?.id, knownDurationSec) {
        if (currentTrack == null) {
            lyricsData = LyricsData.Empty
            isLoadingLyrics = false
            return@LaunchedEffect
        }
        val alreadyFetchedForDuration = fetchedLyricsDurationSec >= 0 && (
            knownDurationSec <= 0 ||
                (fetchedLyricsDurationSec > 0 && kotlin.math.abs(knownDurationSec - fetchedLyricsDurationSec) <= 3)
            )
        if (alreadyFetchedForDuration) return@LaunchedEffect
        fetchedLyricsDurationSec = knownDurationSec
        isLoadingLyrics = true
        val parts = currentTrack.subtitle.split("•").map { it.trim() }
        val artist = parts.firstOrNull().orEmpty()
        val album = parts.getOrNull(1).orEmpty()
        lyricsData = lyricsService.getLyrics(
            MusicTrack(
                id = currentTrack.id,
                title = currentTrack.title,
                artist = artist,
                album = album,
                coverUrl = currentTrack.artworkUrl.orEmpty(),
                durationSeconds = knownDurationSec,
            ),
        )
        isLoadingLyrics = false
    }

    // Fetch YouTube Music related/radio tracks when expanded to Queue/Related
    LaunchedEffect(currentTrack?.id, queueFilter == YtmQueueFilter.RELATED, relatedReloadNonce) {
        val tr = currentTrack ?: return@LaunchedEffect
        val client = ytMusicClient ?: return@LaunchedEffect
        if (relatedTracks.isNotEmpty() && relatedReloadNonce == 0) return@LaunchedEffect
        isLoadingRelated = true
        try {
            relatedTracks = fetchMixTracks(client, tr)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
        } finally {
            isLoadingRelated = false
        }
    }

    val isLyricsSheetOpen = sheetMode == YtmSheetMode.LYRICS && sheetAnim.value > 0.5f
    var interpolatedPositionMs by remember(currentTrack?.id) { mutableLongStateOf(playbackState.positionMs) }
    LaunchedEffect(
        currentTrack?.id,
        isLyricsSheetOpen,
        playbackState.isPlaying,
        playbackState.positionMs,
        playbackState.playbackSpeed,
    ) {
        val basePos = playbackState.positionMs
        interpolatedPositionMs = basePos
        if (!isLyricsSheetOpen || !playbackState.isPlaying) return@LaunchedEffect
        val syncTimeNs = System.nanoTime()
        val speed = playbackState.playbackSpeed.coerceAtLeast(0.1f)
        while (true) {
            kotlinx.coroutines.delay(100L)
            val elapsedMs = (System.nanoTime() - syncTimeNs) / 1_000_000L
            interpolatedPositionMs = basePos + (elapsedMs * speed).toLong()
        }
    }

    val activeLyricIndex = remember(lyricsData, interpolatedPositionMs) {
        lyricsData.activeLineIndex(interpolatedPositionMs, leadMs = LYRICS_SYNC_LEAD_MS)
    }

    LaunchedEffect(sheetMode, sheetAnim.value > 0.5f, activeLyricIndex) {
        if (sheetMode == YtmSheetMode.LYRICS && sheetAnim.value > 0.5f && activeLyricIndex >= 0) {
            val viewportHeight = lyricsListState.layoutInfo.viewportSize.height
            val targetOffset = if (viewportHeight > 0) -(viewportHeight * 0.36f).toInt() else 0
            lyricsListState.animateScrollToItem(
                index = activeLyricIndex,
                scrollOffset = targetOffset,
            )
        }
    }

    val durationMs = playbackState.durationMs.coerceAtLeast(0L)
    val currentPositionMs = playbackState.positionMs.coerceIn(0L, durationMs.coerceAtLeast(1L))
    val displayedProgress = if (isSeeking) {
        seekFraction
    } else if (durationMs > 0L) {
        (currentPositionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background),
    ) {
        val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        val sheetFraction = sheetAnim.value.coerceIn(0f, 1f)

        // 1. Ambient blurred album art + warm dark gradient scrim
        currentTrack?.artworkUrl?.takeIf { it.isNotBlank() }?.let { artUrl ->
            val backdropRequest = remember(context, artUrl) {
                ImageRequest.Builder(context)
                    .data(artUrl)
                    .size(128)
                    .build()
            }
            AsyncImage(
                model = backdropRequest,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .blur(24.dp),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0xAD0D0B09),
                            Color(0xD90A0908),
                            Color(0xF5070709),
                        ),
                    ),
                ),
        )

        val collapsedSheetHeight = 56.dp + navBarBottom
        val miniHeaderHeight = 68.dp
        val expandedSheetHeight = (maxHeight - statusBarTop - miniHeaderHeight).coerceAtLeast(collapsedSheetHeight)
        val currentSheetHeight = lerp(collapsedSheetHeight, expandedSheetHeight, sheetFraction)
        val dragRangePx = with(density) { (expandedSheetHeight - collapsedSheetHeight).toPx().coerceAtLeast(1f) }

        val fullPlayerAlpha = (1f - sheetFraction * 1.55f).coerceIn(0f, 1f)
        val miniHeaderAlpha = ((sheetFraction - 0.16f) / 0.84f).coerceIn(0f, 1f)
        val sheetBodyAlpha = ((sheetFraction - 0.10f) / 0.90f).coerceIn(0f, 1f)

        // 2. Full Now Playing screen
        if (fullPlayerAlpha > 0.01f) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = statusBarTop, bottom = collapsedSheetHeight + 2.dp)
                    .padding(horizontal = 22.dp, vertical = 6.dp)
                    .graphicsLayer {
                        alpha = fullPlayerAlpha
                        val scale = 1f - (0.04f * sheetFraction)
                        scaleX = scale
                        scaleY = scale
                    },
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Top bar: minimize chevron | "Now Playing" | More overflow
                Box(modifier = Modifier.fillMaxWidth()) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.align(Alignment.CenterStart),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = "Minimize player",
                            tint = Color.White,
                            modifier = Modifier.size(30.dp),
                        )
                    }
                    Text(
                        text = "Now Playing",
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.4.sp,
                        ),
                        color = Color.White.copy(alpha = 0.78f),
                        modifier = Modifier.align(Alignment.Center),
                    )
                    IconButton(
                        onClick = { showMoreSheet = true },
                        modifier = Modifier.align(Alignment.CenterEnd),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MoreVert,
                            contentDescription = "More options",
                            tint = Color.White,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }

                if (!isIgnoringBattery && !batteryBannerDismissed && currentTrack != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.White.copy(alpha = 0.10f))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Allow unrestricted battery for reliable background playback",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.90f),
                            modifier = Modifier.weight(1f),
                            maxLines = 2,
                        )
                        Text(
                            text = "Allow",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.accent,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                                        val launched = runCatching {
                                            context.startActivity(
                                                Intent(
                                                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                                    Uri.parse("package:${context.packageName}"),
                                                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                            )
                                        }.isSuccess
                                        if (!launched) {
                                            runCatching {
                                                context.startActivity(
                                                    Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                                )
                                            }
                                        }
                                    }
                                }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Dismiss",
                            tint = Color.White.copy(alpha = 0.65f),
                            modifier = Modifier
                                .size(18.dp)
                                .clickable { batteryBannerDismissed = true },
                        )
                    }
                }

                if (currentTrack == null) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "No track is currently playing.",
                            style = MaterialTheme.typography.bodyLarge,
                            color = colors.textMuted,
                        )
                    }
                } else {
                    // Large rounded-square artwork (swipe left/right to skip track, swipe up to open Queue)
                    val artworkOffsetX = remember(currentTrack.id) { Animatable(0f) }
                    val swipeThresholdPx = with(density) { 80.dp.toPx() }
                    val artworkCanSkipNext = playbackState.currentIndex < playbackState.queue.lastIndex ||
                        playbackState.repeatMode == AudioRepeatMode.ALL ||
                        playbackState.autoplayEnabled
                    val latestCanSkipNext by rememberUpdatedState(artworkCanSkipNext)

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .pointerInput(dragRangePx, currentTrack.id) {
                                var axis = 0 // 0 = undecided, 1 = horizontal, 2 = vertical
                                var accX = 0f
                                var accY = 0f

                                fun finishDrag() {
                                    when (axis) {
                                        1 -> {
                                            val offset = artworkOffsetX.value
                                            if (offset <= -swipeThresholdPx && latestCanSkipNext) {
                                                audioController.skipNext()
                                            } else if (offset >= swipeThresholdPx) {
                                                audioController.skipPrevious()
                                            }
                                            scope.launch {
                                                artworkOffsetX.animateTo(
                                                    0f,
                                                    spring(
                                                        dampingRatio = Spring.DampingRatioMediumBouncy,
                                                        stiffness = Spring.StiffnessMediumLow,
                                                    ),
                                                )
                                            }
                                        }
                                        2 -> {
                                            scope.launch {
                                                val target = if (sheetAnim.value > 0.22f) 1f else 0f
                                                sheetAnim.animateTo(
                                                    target,
                                                    spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow),
                                                )
                                            }
                                        }
                                    }
                                    axis = 0
                                    accX = 0f
                                    accY = 0f
                                }

                                detectDragGestures(
                                    onDragStart = {
                                        axis = 0
                                        accX = 0f
                                        accY = 0f
                                    },
                                    onDragEnd = { finishDrag() },
                                    onDragCancel = { finishDrag() },
                                    onDrag = { change, dragAmount ->
                                        if (axis == 0) {
                                            accX += dragAmount.x
                                            accY += dragAmount.y
                                            if (abs(accX) > 12f || abs(accY) > 12f) {
                                                axis = if (abs(accX) >= abs(accY)) 1 else 2
                                            }
                                        }
                                        when (axis) {
                                            1 -> {
                                                change.consume()
                                                scope.launch {
                                                    artworkOffsetX.snapTo(
                                                        (artworkOffsetX.value + dragAmount.x).coerceIn(
                                                            -swipeThresholdPx * 2f,
                                                            swipeThresholdPx * 2f,
                                                        ),
                                                    )
                                                }
                                            }
                                            2 -> {
                                                change.consume()
                                                if (dragAmount.y < 0f || sheetAnim.value > 0f) {
                                                    sheetMode = YtmSheetMode.QUEUE
                                                    scope.launch {
                                                        sheetAnim.snapTo(
                                                            (sheetAnim.value - dragAmount.y / dragRangePx).coerceIn(0f, 1f),
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    },
                                )
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        PlayerArtworkCard(
                            track = currentTrack,
                            modifier = Modifier.graphicsLayer {
                                translationX = artworkOffsetX.value
                                alpha = (1f - abs(artworkOffsetX.value) / (swipeThresholdPx * 2.6f))
                                    .coerceIn(0.45f, 1f)
                            },
                        )
                    }

                    // Title + Clickable Artist
                    val artistName = remember(currentTrack.subtitle) {
                        currentTrack.subtitle.substringBefore("•").trim()
                    }
                    val resolvedArtistId = remember(currentTrack.id, preferencesStore) {
                        preferencesStore?.let { prefs ->
                            (MusicLibraryStore.loadRecentTracks(prefs) + MusicLibraryStore.loadLikedTracks(prefs))
                                .firstOrNull { it.id == currentTrack.id }
                                ?.artistId
                                ?.takeIf { it.isNotBlank() }
                        }
                    }
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(
                            text = currentTrack.title,
                            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = currentTrack.subtitle.ifBlank { "Music" },
                            style = MaterialTheme.typography.bodyLarge,
                            color = Color.White.copy(alpha = 0.72f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = if (onOpenArtist != null && artistName.isNotBlank()) {
                                Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable { onOpenArtist(resolvedArtistId, artistName) }
                                    .padding(vertical = 2.dp)
                            } else {
                                Modifier
                            },
                        )
                    }

                    // Horizontal dark-translucent YTM pill strip: Like | Save | Lyrics | Radio/Mix | Speed | Timer
                    LazyRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (preferencesStore != null) {
                            item(key = "pill_like") {
                                val isLiked = currentTrack.id in likedIds
                                YtmActionPill(
                                    label = if (isLiked) "Liked" else "Like",
                                    icon = if (isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                    selected = isLiked,
                                    accentColor = colors.accent,
                                    onClick = ::toggleLikeCurrentTrack,
                                )
                            }
                            item(key = "pill_save") {
                                YtmActionPill(
                                    label = "Save",
                                    icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                                    selected = showPlaylistSheet,
                                    accentColor = colors.accent,
                                    onClick = {
                                        customPlaylists = MusicLibraryStore.loadPlaylists(preferencesStore)
                                        showPlaylistSheet = true
                                    },
                                )
                            }
                        }
                        item(key = "pill_lyrics") {
                            YtmActionPill(
                                label = "Lyrics",
                                icon = Icons.Rounded.Lyrics,
                                selected = sheetMode == YtmSheetMode.LYRICS && sheetFraction > 0.5f,
                                accentColor = colors.accent,
                                onClick = { expandSheetTo(YtmSheetMode.LYRICS) },
                            )
                        }
                        if (ytMusicClient != null) {
                            item(key = "pill_radio") {
                                YtmActionPill(
                                    label = if (startingRadio) "Mix..." else "Mix",
                                    icon = Icons.Rounded.Radio,
                                    selected = startingRadio,
                                    accentColor = colors.accent,
                                    onClick = ::startRadioForCurrentTrack,
                                )
                            }
                        }
                        item(key = "pill_speed") {
                            YtmActionPill(
                                label = "${playbackState.playbackSpeed}x",
                                icon = Icons.Rounded.Speed,
                                selected = playbackState.playbackSpeed != 1.0f,
                                accentColor = colors.accent,
                                onClick = {
                                    val idx = SPEED_PRESETS.indexOfFirst { abs(it - playbackState.playbackSpeed) < 0.05f }
                                    audioController.setPlaybackSpeed(SPEED_PRESETS[(idx + 1) % SPEED_PRESETS.size])
                                },
                            )
                        }
                        item(key = "pill_timer") {
                            val remaining = playbackState.sleepTimerRemainingMs
                            YtmActionPill(
                                label = if (remaining != null) formatTimeMs(remaining) else "Timer",
                                icon = Icons.Rounded.Timer,
                                selected = remaining != null,
                                accentColor = colors.accent,
                                onClick = { showSleepSheet = true },
                            )
                        }
                    }

                    // Thin YTM seek bar + timestamps
                    Column {
                        Slider(
                            value = displayedProgress,
                            onValueChange = { value ->
                                isSeeking = true
                                seekFraction = value.coerceIn(0f, 1f)
                            },
                            onValueChangeFinished = {
                                if (durationMs > 0L) {
                                    audioController.seekTo((seekFraction * durationMs).toLong())
                                }
                                isSeeking = false
                            },
                            colors = SliderDefaults.colors(
                                thumbColor = Color.White,
                                activeTrackColor = Color.White,
                                inactiveTrackColor = Color.White.copy(alpha = 0.26f),
                            ),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = formatTimeMs(
                                    if (isSeeking && durationMs > 0L) (seekFraction * durationMs).toLong() else currentPositionMs,
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.White.copy(alpha = 0.72f),
                            )
                            Text(
                                text = formatTimeMs(durationMs),
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.White.copy(alpha = 0.72f),
                            )
                        }
                    }

                    // Transport row: Shuffle | Prev | Large White Circle Play/Pause | Next | Repeat
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = { audioController.toggleShuffle() }) {
                            Icon(
                                imageVector = Icons.Rounded.Shuffle,
                                contentDescription = "Shuffle",
                                tint = if (playbackState.shuffleEnabled) colors.accent else Color.White.copy(alpha = 0.85f),
                                modifier = Modifier.size(24.dp),
                            )
                        }

                        IconButton(
                            onClick = { audioController.skipPrevious() },
                            modifier = Modifier.size(52.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SkipPrevious,
                                contentDescription = "Previous track",
                                tint = Color.White,
                                modifier = Modifier.size(36.dp),
                            )
                        }

                        IconButton(
                            onClick = { audioController.togglePlayPause() },
                            modifier = Modifier
                                .size(68.dp)
                                .clip(CircleShape)
                                .background(Color.White),
                        ) {
                            Icon(
                                imageVector = if (playbackState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = if (playbackState.isPlaying) "Pause" else "Play",
                                tint = Color(0xFF0A0908),
                                modifier = Modifier.size(36.dp),
                            )
                        }

                        val canSkipNext = playbackState.currentIndex < playbackState.queue.lastIndex ||
                            playbackState.repeatMode == AudioRepeatMode.ALL ||
                            playbackState.autoplayEnabled
                        IconButton(
                            onClick = { audioController.skipNext() },
                            enabled = canSkipNext,
                            modifier = Modifier.size(52.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SkipNext,
                                contentDescription = "Next track",
                                tint = if (canSkipNext) Color.White else Color.White.copy(alpha = 0.35f),
                                modifier = Modifier.size(36.dp),
                            )
                        }

                        IconButton(onClick = { audioController.cycleRepeat() }) {
                            Icon(
                                imageVector = if (playbackState.repeatMode == AudioRepeatMode.ONE) {
                                    Icons.Rounded.RepeatOne
                                } else {
                                    Icons.Rounded.Repeat
                                },
                                contentDescription = "Repeat mode",
                                tint = if (playbackState.repeatMode != AudioRepeatMode.OFF) {
                                    colors.accent
                                } else {
                                    Color.White.copy(alpha = 0.85f)
                                },
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    }
                }
            }
        }

        // 3. Compact Mini-Player Header when sheet expands (matching ytm-ref-5.jpg)
        if (currentTrack != null && miniHeaderAlpha > 0.01f) {
            val canSkipNext = playbackState.currentIndex < playbackState.queue.lastIndex ||
                playbackState.repeatMode == AudioRepeatMode.ALL ||
                playbackState.autoplayEnabled
            val miniHeaderOffsetX = remember(currentTrack.id) { Animatable(0f) }
            val miniHeaderSwipeThresholdPx = with(density) { 60.dp.toPx() }
            val latestMiniCanSkipNext by rememberUpdatedState(canSkipNext)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = statusBarTop)
                    .height(miniHeaderHeight)
                    .graphicsLayer {
                        alpha = miniHeaderAlpha
                        translationX = miniHeaderOffsetX.value
                    }
                    .pointerInput(miniHeaderSwipeThresholdPx, currentTrack.id) {
                        detectHorizontalDragGestures(
                            onDragEnd = {
                                val offset = miniHeaderOffsetX.value
                                if (offset <= -miniHeaderSwipeThresholdPx && latestMiniCanSkipNext) {
                                    audioController.skipNext()
                                } else if (offset >= miniHeaderSwipeThresholdPx) {
                                    audioController.skipPrevious()
                                }
                                scope.launch {
                                    miniHeaderOffsetX.animateTo(
                                        0f,
                                        spring(
                                            dampingRatio = Spring.DampingRatioMediumBouncy,
                                            stiffness = Spring.StiffnessMediumLow,
                                        ),
                                    )
                                }
                            },
                            onDragCancel = {
                                scope.launch {
                                    miniHeaderOffsetX.animateTo(
                                        0f,
                                        spring(
                                            dampingRatio = Spring.DampingRatioMediumBouncy,
                                            stiffness = Spring.StiffnessMediumLow,
                                        ),
                                    )
                                }
                            },
                            onHorizontalDrag = { change, dragAmount ->
                                change.consume()
                                scope.launch {
                                    val next = (miniHeaderOffsetX.value + dragAmount * 0.55f)
                                        .coerceIn(-miniHeaderSwipeThresholdPx * 1.6f, miniHeaderSwipeThresholdPx * 1.6f)
                                    miniHeaderOffsetX.snapTo(next)
                                }
                            },
                        )
                    }
                    .clickable { collapseSheet() }
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.White.copy(alpha = 0.1f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MusicNote,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.6f),
                        modifier = Modifier.size(22.dp),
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
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = currentTrack.title,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = currentTrack.subtitle.ifBlank { "Music" },
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.72f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(
                    onClick = { audioController.skipPrevious() },
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SkipPrevious,
                        contentDescription = "Previous track",
                        tint = Color.White,
                        modifier = Modifier.size(24.dp),
                    )
                }
                IconButton(
                    onClick = { audioController.togglePlayPause() },
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(
                        imageVector = if (playbackState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (playbackState.isPlaying) "Pause" else "Play",
                        tint = Color.White,
                        modifier = Modifier.size(28.dp),
                    )
                }
                IconButton(
                    onClick = { audioController.skipNext() },
                    enabled = canSkipNext,
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SkipNext,
                        contentDescription = "Next track",
                        tint = if (canSkipNext) Color.White else Color.White.copy(alpha = 0.35f),
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        }

        // 4. Integrated Bottom Sheet (peek handle + "Up Next • <Title> mix" when collapsed, Queue or Lyrics when expanded)
        val sheetShape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
        val sheetContainerColor = when {
            sheetFraction < 0.08f -> Color.Transparent
            sheetMode == YtmSheetMode.LYRICS -> Color(0x3D0B0A08).copy(alpha = 0.24f * sheetFraction)
            else -> Color(0xCC12100E).copy(alpha = 0.84f * sheetFraction)
        }
        val mixTitle = currentTrack?.let { "${it.title} mix" } ?: "Up Next"

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(currentSheetHeight)
                .clip(sheetShape)
                .background(sheetContainerColor),
        ) {
            // Drag handle + Peek / Mode Header
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(dragRangePx) {
                        detectVerticalDragGestures(
                            onDragEnd = {
                                scope.launch {
                                    val target = if (sheetAnim.value > 0.28f) 1f else 0f
                                    sheetAnim.animateTo(
                                        target,
                                        spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow),
                                    )
                                }
                            },
                            onDragCancel = {
                                scope.launch {
                                    val target = if (sheetAnim.value > 0.5f) 1f else 0f
                                    sheetAnim.animateTo(
                                        target,
                                        spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow),
                                    )
                                }
                            },
                            onVerticalDrag = { _, dragAmount ->
                                scope.launch {
                                    sheetAnim.snapTo((sheetAnim.value - dragAmount / dragRangePx).coerceIn(0f, 1f))
                                }
                            },
                        )
                    }
                    .clickable(enabled = sheetFraction < 0.5f) { expandSheetTo(YtmSheetMode.QUEUE) }
                    .padding(top = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .width(36.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.36f)),
                )

                if (sheetFraction < 0.25f) {
                    // Collapsed YTM peek label ("Up Next • <Track> mix") matching ytm-ref-2.jpg & ytm-ref-4.jpg
                    Text(
                        text = "Up Next • $mixTitle",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = Color.White.copy(alpha = 0.92f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .padding(horizontal = 24.dp, vertical = 10.dp)
                            .alpha((1f - sheetFraction * 4f).coerceIn(0f, 1f)),
                    )
                }
            }

            // Expanded sheet content
            if (sheetBodyAlpha > 0.01f) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(bottom = navBarBottom)
                        .alpha(sheetBodyAlpha),
                ) {
                    if (sheetMode == YtmSheetMode.LYRICS) {
                        // Lyrics Sheet Header ("Lyrics" + Queue switch + X close, matching ytm-ref-5.jpg)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Lyrics",
                                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                                color = Color.White,
                                modifier = Modifier.weight(1f),
                            )
                            YtmActionPill(
                                label = "Up Next",
                                icon = null,
                                selected = false,
                                accentColor = colors.accent,
                                onClick = { sheetMode = YtmSheetMode.QUEUE },
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            IconButton(
                                onClick = { collapseSheet() },
                                modifier = Modifier.size(36.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Close lyrics",
                                    tint = Color.White,
                                    modifier = Modifier.size(24.dp),
                                )
                            }
                        }
                        HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                        LyricsPanel(
                            lyricsData = lyricsData,
                            activeIndex = activeLyricIndex,
                            isLoading = isLoadingLyrics,
                            listState = lyricsListState,
                            positionMsProvider = { interpolatedPositionMs },
                            isPlaying = playbackState.isPlaying,
                            playbackSpeed = playbackState.playbackSpeed,
                            onSeekLine = { line ->
                                if (lyricsData.isSynced) {
                                    audioController.seekTo(line.timestampMs)
                                }
                            },
                        )
                    } else {
                        // Queue Mode Header ("Playing from" + mix title + Save pill + Close, matching ytm-ref-3.jpg)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Playing from",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Color.White.copy(alpha = 0.65f),
                                )
                                Text(
                                    text = mixTitle,
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (preferencesStore != null && currentTrack != null) {
                                YtmActionPill(
                                    label = "Save",
                                    icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                                    selected = false,
                                    accentColor = colors.accent,
                                    onClick = {
                                        customPlaylists = MusicLibraryStore.loadPlaylists(preferencesStore)
                                        showPlaylistSheet = true
                                    },
                                )
                            }
                            IconButton(
                                onClick = { collapseSheet() },
                                modifier = Modifier.size(34.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Close queue",
                                    tint = Color.White,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }

                        // Filter Chips (All | Up Next | Related | Lyrics) + Autoplay toggle
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            LazyRow(
                                modifier = Modifier.weight(1f),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                itemsIndexed(YtmQueueFilter.entries) { _, filter ->
                                    val selected = queueFilter == filter
                                    YtmFilterChip(
                                        label = filter.label,
                                        selected = selected,
                                        onClick = { queueFilter = filter },
                                    )
                                }
                                item(key = "filter_lyrics_switch") {
                                    YtmFilterChip(
                                        label = "Lyrics",
                                        selected = false,
                                        onClick = { sheetMode = YtmSheetMode.LYRICS },
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = "Autoplay",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Color.White.copy(alpha = 0.78f),
                                )
                                Switch(
                                    checked = playbackState.autoplayEnabled,
                                    onCheckedChange = { audioController.setAutoplayEnabled(it) },
                                    colors = SwitchDefaults.colors(checkedTrackColor = colors.accent),
                                )
                            }
                        }

                        HorizontalDivider(color = Color.White.copy(alpha = 0.08f))

                        when (queueFilter) {
                            YtmQueueFilter.RELATED -> RelatedTabContent(
                                currentTrack = currentTrack,
                                relatedTracks = relatedTracks,
                                queueAutoAdded = playbackState.queue.filter { it.id in playbackState.autoAddedTrackIds },
                                isLoading = isLoadingRelated,
                                hasYtMusicClient = ytMusicClient != null,
                                onRefresh = { relatedReloadNonce += 1 },
                                onPlayTrack = { track, allTracks ->
                                    val audioItems = allTracks.map {
                                        it.toAudioTrackItem("${MusicLibraryStore.LAZY_YT_SCHEME}${it.id}")
                                    }
                                    val startIdx = allTracks.indexOfFirst { it.id == track.id }.coerceAtLeast(0)
                                    audioController.playQueue(audioItems, startIndex = startIdx)
                                },
                                onPlayNext = { track ->
                                    audioController.addNext(
                                        track.toAudioTrackItem("${MusicLibraryStore.LAZY_YT_SCHEME}${track.id}"),
                                    )
                                },
                            )

                            YtmQueueFilter.ALL,
                            YtmQueueFilter.UP_NEXT,
                            -> UpNextListContent(
                                playbackState = playbackState,
                                onlyUpcoming = queueFilter == YtmQueueFilter.UP_NEXT,
                                isSheetOpen = sheetMode == YtmSheetMode.QUEUE && sheetFraction > 0.5f,
                                audioController = audioController,
                                onSelectTrack = { idx -> audioController.jumpToQueueIndex(idx) },
                            )
                        }
                    }
                }
            }
        }
    }

    // Overflow More Menu Sheet (Speed, Sleep Timer, Add to Playlist, Autoplay)
    if (showMoreSheet) {
        ModalBottomSheet(
            onDismissRequest = { showMoreSheet = false },
            containerColor = nuvioSheetContainerColor(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(
                    text = "Player Options",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = colors.textPrimary,
                )
                Text(
                    text = "Playback Speed",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.textSecondary,
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    itemsIndexed(SPEED_PRESETS) { _, speed ->
                        PlayerActionPill(
                            label = "${speed}x",
                            selected = abs(playbackState.playbackSpeed - speed) < 0.05f,
                            onClick = { audioController.setPlaybackSpeed(speed) },
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(
                            text = "Autoplay Similar Music",
                            style = MaterialTheme.typography.bodyLarge,
                            color = colors.textPrimary,
                        )
                        Text(
                            text = "Automatically queue related tracks at end",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                    Switch(
                        checked = playbackState.autoplayEnabled,
                        onCheckedChange = { audioController.setAutoplayEnabled(it) },
                        colors = SwitchDefaults.colors(checkedTrackColor = colors.accent),
                    )
                }
                if (preferencesStore != null && currentTrack != null) {
                    PlayerActionPill(
                        label = "Add to Playlist",
                        selected = false,
                        icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                        onClick = {
                            showMoreSheet = false
                            customPlaylists = MusicLibraryStore.loadPlaylists(preferencesStore)
                            showPlaylistSheet = true
                        },
                    )
                }
                PlayerActionPill(
                    label = playbackState.sleepTimerRemainingMs?.let { "Sleep Timer • ${formatTimeMs(it)}" }
                        ?: "Sleep Timer",
                    selected = playbackState.sleepTimerRemainingMs != null,
                    icon = Icons.Rounded.Timer,
                    onClick = {
                        showMoreSheet = false
                        showSleepSheet = true
                    },
                )
                Spacer(modifier = Modifier.height(14.dp))
            }
        }
    }

    if (showSleepSheet) {
        ModalBottomSheet(
            onDismissRequest = { showSleepSheet = false },
            containerColor = nuvioSheetContainerColor(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Sleep Timer",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = colors.textPrimary,
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    itemsIndexed(SLEEP_TIMER_PRESETS_MIN) { _, minutes ->
                        PlayerActionPill(
                            label = if (minutes == 0) "Off" else "${minutes}m",
                            selected = false,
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
                }
                Spacer(modifier = Modifier.height(14.dp))
            }
        }
    }

    if (showPlaylistSheet && preferencesStore != null && currentTrack != null) {
        val activeAsMusicTrack = remember(currentTrack, playbackState.durationMs) {
            val parts = currentTrack.subtitle.split("•").map { it.trim() }
            MusicTrack(
                id = currentTrack.id,
                title = currentTrack.title,
                artist = parts.firstOrNull().orEmpty().ifBlank { "Music" },
                album = parts.getOrNull(1).orEmpty().ifBlank { "Single" },
                coverUrl = currentTrack.artworkUrl.orEmpty(),
                durationSeconds = (playbackState.durationMs / 1_000L).toInt(),
            )
        }
        ModalBottomSheet(
            onDismissRequest = { showPlaylistSheet = false },
            containerColor = nuvioSheetContainerColor(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Add \"${currentTrack.title}\" to Playlist",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (customPlaylists.isEmpty()) {
                    Text(
                        text = "No playlists created yet. Create a Quick Favorites playlist or add playlists from Music.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                    )
                    Button(
                        onClick = {
                            val created = MusicLibraryStore.createPlaylist(preferencesStore, "Favorites")
                            if (created != null) {
                                MusicLibraryStore.addTrackToPlaylist(preferencesStore, created.id, activeAsMusicTrack)
                                customPlaylists = MusicLibraryStore.loadPlaylists(preferencesStore)
                            }
                            showPlaylistSheet = false
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = colors.accent),
                    ) {
                        Text("Create \"Favorites\" & Add")
                    }
                } else {
                    customPlaylists.forEach { playlist ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(colors.surfaceElevated)
                                .clickable {
                                    MusicLibraryStore.addTrackToPlaylist(preferencesStore, playlist.id, activeAsMusicTrack)
                                    customPlaylists = MusicLibraryStore.loadPlaylists(preferencesStore)
                                    showPlaylistSheet = false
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
                Spacer(modifier = Modifier.height(14.dp))
            }
        }
    }
}

@Composable
private fun YtmActionPill(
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
private fun YtmFilterChip(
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

private data class UpNextRowEntry(
    val queueIndex: Int,
    val item: AudioTrackItem,
    val key: String,
)

@Composable
private fun UpNextListContent(
    playbackState: AudioPlaybackState,
    onlyUpcoming: Boolean,
    isSheetOpen: Boolean,
    audioController: AudioPlaybackController,
    onSelectTrack: (Int) -> Unit,
) {
    val entries = remember(playbackState.queue, playbackState.currentIndex, onlyUpcoming) {
        val seenCounts = HashMap<String, Int>()
        playbackState.queue.mapIndexedNotNull { idx, item ->
            val occurrence = (seenCounts[item.id] ?: 0) + 1
            seenCounts[item.id] = occurrence
            if (onlyUpcoming && idx < playbackState.currentIndex) {
                null
            } else {
                UpNextRowEntry(
                    queueIndex = idx,
                    item = item,
                    key = "upnext_${item.id}_$occurrence",
                )
            }
        }
    }

    if (entries.isEmpty()) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "No queued tracks.",
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.6f),
            )
        }
        return
    }

    val listState = rememberLazyListState()
    val latestEntries by rememberUpdatedState(entries)
    var draggingKey by remember { mutableStateOf<String?>(null) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(isSheetOpen, onlyUpcoming, playbackState.currentIndex) {
        if (isSheetOpen && draggingKey == null) {
            val activeRowIndex = latestEntries.indexOfFirst { it.queueIndex == playbackState.currentIndex }
            if (activeRowIndex >= 0) {
                listState.scrollToItem(activeRowIndex)
            }
        }
    }

    fun onDragStep(key: String, deltaY: Float) {
        dragOffsetY += deltaY
        val currentEntries = latestEntries
        val currentPos = currentEntries.indexOfFirst { it.key == key }
        if (currentPos < 0) return
        val visibleItems = listState.layoutInfo.visibleItemsInfo
        val draggedVisible = visibleItems.firstOrNull { it.key == key } ?: return
        val draggedCenter = draggedVisible.offset + dragOffsetY + draggedVisible.size / 2f

        if (dragOffsetY < 0f && currentPos > 0) {
            val prevEntry = currentEntries[currentPos - 1]
            val prevVisible = visibleItems.firstOrNull { it.key == prevEntry.key }
            if (prevVisible != null && draggedCenter < prevVisible.offset + prevVisible.size / 2f) {
                audioController.moveQueueItem(
                    fromIndex = currentEntries[currentPos].queueIndex,
                    toIndex = prevEntry.queueIndex,
                )
                dragOffsetY += (draggedVisible.offset - prevVisible.offset)
            }
        } else if (dragOffsetY > 0f && currentPos < currentEntries.lastIndex) {
            val nextEntry = currentEntries[currentPos + 1]
            val nextVisible = visibleItems.firstOrNull { it.key == nextEntry.key }
            if (nextVisible != null && draggedCenter > nextVisible.offset + nextVisible.size / 2f) {
                audioController.moveQueueItem(
                    fromIndex = currentEntries[currentPos].queueIndex,
                    toIndex = nextEntry.queueIndex,
                )
                dragOffsetY -= (nextVisible.offset - draggedVisible.offset)
            }
        }
    }

    LaunchedEffect(draggingKey) {
        val key = draggingKey ?: return@LaunchedEffect
        while (draggingKey == key) {
            val info = listState.layoutInfo
            val draggedVisible = info.visibleItemsInfo.firstOrNull { it.key == key }
            if (draggedVisible != null) {
                val itemTop = draggedVisible.offset + dragOffsetY
                val itemBottom = itemTop + draggedVisible.size
                val viewportTop = info.viewportStartOffset.toFloat()
                val viewportBottom = info.viewportEndOffset.toFloat()
                val edgeThresholdPx = 80f
                val scrollDelta = when {
                    itemTop < viewportTop + edgeThresholdPx -> -((viewportTop + edgeThresholdPx - itemTop).coerceAtMost(24f))
                    itemBottom > viewportBottom - edgeThresholdPx -> (itemBottom - (viewportBottom - edgeThresholdPx)).coerceAtMost(24f)
                    else -> 0f
                }
                if (scrollDelta != 0f) {
                    listState.scrollBy(scrollDelta)
                }
            }
            delay(16L)
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        itemsIndexed(
            items = entries,
            key = { _, entry -> entry.key },
        ) { _, entry ->
            val idx = entry.queueIndex
            val item = entry.item
            val active = idx == playbackState.currentIndex
            val isAuto = item.id in playbackState.autoAddedTrackIds
            val isDragging = draggingKey == entry.key
            val rowShape = RoundedCornerShape(10.dp)
            val rowBackground = when {
                isDragging -> Color.White.copy(alpha = 0.22f)
                active -> Color.White.copy(alpha = 0.14f)
                else -> Color.Transparent
            }
            val rowBorder = if (isDragging) {
                Modifier.border(BorderStroke(1.dp, Color.White.copy(alpha = 0.35f)), rowShape)
            } else {
                Modifier
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .zIndex(if (isDragging) 1f else 0f)
                    .then(if (!isDragging) Modifier.animateItem() else Modifier)
                    .graphicsLayer {
                        if (isDragging) {
                            translationY = dragOffsetY
                            scaleX = 1.02f
                            scaleY = 1.02f
                        }
                    }
                    .clip(rowShape)
                    .background(rowBackground, rowShape)
                    .then(rowBorder)
                    .pointerInput(entry.key) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = {
                                draggingKey = entry.key
                                dragOffsetY = 0f
                            },
                            onDragEnd = {
                                draggingKey = null
                                dragOffsetY = 0f
                            },
                            onDragCancel = {
                                draggingKey = null
                                dragOffsetY = 0f
                            },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                onDragStep(entry.key, dragAmount.y)
                            },
                        )
                    }
                    .clickable(enabled = draggingKey == null) { onSelectTrack(idx) }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.White.copy(alpha = 0.1f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MusicNote,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.55f),
                        modifier = Modifier.size(20.dp),
                    )
                    if (!item.artworkUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = item.artworkUrl,
                            contentDescription = item.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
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
                                imageVector = if (playbackState.isPlaying) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(22.dp),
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
                        text = if (isAuto) "${item.subtitle} • Radio" else item.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.66f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (!active) {
                    IconButton(
                        onClick = { audioController.removeFromQueue(idx) },
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Remove from queue",
                            tint = Color.White.copy(alpha = 0.56f),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .pointerInput(entry.key) {
                            detectVerticalDragGestures(
                                onDragStart = {
                                    draggingKey = entry.key
                                    dragOffsetY = 0f
                                },
                                onDragEnd = {
                                    draggingKey = null
                                    dragOffsetY = 0f
                                },
                                onDragCancel = {
                                    draggingKey = null
                                    dragOffsetY = 0f
                                },
                                onVerticalDrag = { change, dragAmount ->
                                    change.consume()
                                    onDragStep(entry.key, dragAmount)
                                },
                            )
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DragHandle,
                        contentDescription = "Reorder track",
                        tint = Color.White.copy(alpha = if (isDragging) 1f else 0.72f),
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun RelatedTabContent(
    currentTrack: AudioTrackItem?,
    relatedTracks: List<MusicTrack>,
    queueAutoAdded: List<AudioTrackItem>,
    isLoading: Boolean,
    hasYtMusicClient: Boolean,
    onRefresh: () -> Unit,
    onPlayTrack: (MusicTrack, List<MusicTrack>) -> Unit,
    onPlayNext: (MusicTrack) -> Unit,
) {
    val displayTracks = remember(relatedTracks, queueAutoAdded) {
        if (relatedTracks.isNotEmpty()) {
            relatedTracks
        } else {
            queueAutoAdded.map { item ->
                val artist = item.subtitle.substringBefore("•").trim().ifBlank { "Music" }
                MusicTrack(
                    id = item.id,
                    title = item.title,
                    artist = artist,
                    coverUrl = item.artworkUrl.orEmpty(),
                )
            }
        }
    }

    when {
        currentTrack == null -> {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Play a song to discover related tracks.", color = Color.White.copy(alpha = 0.6f))
            }
        }

        isLoading && displayTracks.isEmpty() -> {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Color.White)
            }
        }

        displayTracks.isEmpty() -> {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
            ) {
                Text(
                    text = if (hasYtMusicClient) {
                        "No related tracks found for ${currentTrack.title}."
                    } else {
                        "Related tracks require Music radio."
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    color = Color.White.copy(alpha = 0.72f),
                    textAlign = TextAlign.Center,
                )
                if (hasYtMusicClient) {
                    PlayerActionPill(
                        label = "Refresh Related",
                        selected = false,
                        icon = Icons.Rounded.Refresh,
                        onClick = onRefresh,
                    )
                }
            }
        }

        else -> {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                item(key = "related_header") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "You might also like",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = Color.White,
                        )
                        if (hasYtMusicClient) {
                            IconButton(
                                onClick = onRefresh,
                                modifier = Modifier.size(32.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = "Refresh related tracks",
                                    tint = Color.White.copy(alpha = 0.75f),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
                itemsIndexed(
                    items = displayTracks,
                    key = { idx, tr -> "related_${tr.id}_$idx" },
                ) { _, track ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onPlayTrack(track, displayTracks) }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color.White.copy(alpha = 0.1f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.MusicNote,
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.55f),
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
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = track.title,
                                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = track.artist.ifBlank { "Music" },
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.66f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        PlayerActionPill(
                            label = "Next",
                            selected = false,
                            icon = Icons.Rounded.AutoAwesome,
                            onClick = { onPlayNext(track) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayerArtworkCard(
    track: AudioTrackItem,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(14.dp)

    Box(
        modifier = modifier
            .fillMaxWidth(0.88f)
            .aspectRatio(1f)
            .clip(shape)
            .background(Color.White.copy(alpha = 0.08f))
            .border(BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)), shape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Rounded.MusicNote,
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
private fun LyricsPanel(
    lyricsData: LyricsData,
    activeIndex: Int,
    isLoading: Boolean,
    listState: LazyListState,
    positionMsProvider: () -> Long,
    isPlaying: Boolean,
    playbackSpeed: Float,
    onSeekLine: (LyricsLine) -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        when {
            isLoading -> {
                CircularProgressIndicator(color = Color.White)
            }

            lyricsData.lines.isEmpty() -> {
                Text(
                    text = "Lyrics unavailable for this track.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = Color.White.copy(alpha = 0.6f),
                    textAlign = TextAlign.Center,
                )
            }

            else -> {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                        .drawWithContent {
                            drawContent()
                            drawRect(
                                brush = Brush.verticalGradient(
                                    0.0f to Color.Transparent,
                                    0.06f to Color.Black,
                                    0.88f to Color.Black,
                                    1.0f to Color.Transparent,
                                ),
                                blendMode = BlendMode.DstIn,
                            )
                        },
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                    contentPadding = PaddingValues(top = 24.dp, bottom = 120.dp),
                ) {
                    itemsIndexed(lyricsData.lines) { index, line ->
                        val isActive = lyricsData.isSynced && index == activeIndex
                        if (isActive) {
                            val nextLineTimestampMs = lyricsData.lines.getOrNull(index + 1)?.timestampMs
                            ActiveKaraokeLyricLine(
                                line = line,
                                nextLineTimestampMs = nextLineTimestampMs,
                                positionMsProvider = positionMsProvider,
                                isPlaying = isPlaying,
                                playbackSpeed = playbackSpeed,
                                onClick = { onSeekLine(line) },
                            )
                        } else {
                            InactiveLyricLine(
                                line = line,
                                isSynced = lyricsData.isSynced,
                                isPast = lyricsData.isSynced && index < activeIndex,
                                onClick = { onSeekLine(line) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InactiveLyricLine(
    line: LyricsLine,
    isSynced: Boolean,
    isPast: Boolean,
    onClick: () -> Unit,
) {
    val targetColor = when {
        !isSynced -> Color.White.copy(alpha = 0.88f)
        isPast -> Color.White.copy(alpha = 0.36f)
        else -> Color.White.copy(alpha = 0.42f)
    }
    val lineColor by animateColorAsState(
        targetValue = targetColor,
        animationSpec = tween(durationMillis = 240),
        label = "inactive_lyric_color",
    )
    Text(
        text = line.text.ifBlank { "♪" },
        style = MaterialTheme.typography.titleLarge.copy(
            fontSize = 18.sp,
            lineHeight = 26.sp,
            fontWeight = FontWeight.SemiBold,
        ),
        color = lineColor,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = isSynced, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 4.dp),
    )
}

@Composable
private fun ActiveKaraokeLyricLine(
    line: LyricsLine,
    nextLineTimestampMs: Long?,
    positionMsProvider: () -> Long,
    isPlaying: Boolean,
    playbackSpeed: Float,
    onClick: () -> Unit,
) {
    val displayText = line.text.ifBlank { "♪" }
    val boundaries = remember(displayText) { graphemeBoundaries(displayText) }
    val sampledPosMs = positionMsProvider()
    var smoothPosMs by remember(line.timestampMs) { mutableStateOf(sampledPosMs) }

    LaunchedEffect(sampledPosMs, isPlaying, playbackSpeed, line.timestampMs) {
        smoothPosMs = sampledPosMs
        if (!isPlaying) return@LaunchedEffect
        val speed = playbackSpeed.coerceIn(0.25f, 3.0f)
        val stepMs = 40L
        var elapsedVirtualMs = 0L
        while (elapsedVirtualMs < 320L) {
            delay(stepMs)
            elapsedVirtualMs += (stepMs * speed).toLong().coerceAtLeast(1L)
            smoothPosMs = sampledPosMs + elapsedVirtualMs
        }
    }

    val lineFraction = computeLyricSweepFraction(
        line = line,
        positionMs = smoothPosMs,
        nextLineTimestampMs = nextLineTimestampMs,
    )
    val annotated = buildKaraokeAnnotatedString(
        text = displayText,
        fraction = lineFraction,
        boundaries = boundaries,
    )

    Text(
        text = annotated,
        style = MaterialTheme.typography.titleLarge.copy(
            fontSize = 22.sp,
            lineHeight = 30.sp,
            fontWeight = FontWeight.ExtraBold,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 4.dp),
    )
}

private fun computeLyricSweepFraction(
    line: LyricsLine,
    positionMs: Long,
    nextLineTimestampMs: Long?,
): Float {
    val words = line.words
    if (words.isNotEmpty()) {
        val lastEndMs = (nextLineTimestampMs ?: (line.timestampMs + 6_000L))
            .coerceAtMost(line.timestampMs + 6_000L)
            .coerceAtLeast(words.last().timestampMs + 400L)
        if (positionMs <= words.first().timestampMs) return 0f
        if (positionMs >= lastEndMs) return 1f

        val weights = IntArray(words.size) { idx -> words[idx].text.length.coerceAtLeast(1) }
        val totalWeight = weights.sum().coerceAtLeast(1).toFloat()
        var activeIdx = 0
        for (i in words.indices.reversed()) {
            if (positionMs >= words[i].timestampMs) {
                activeIdx = i
                break
            }
        }
        var prefixWeight = 0
        for (i in 0 until activeIdx) {
            prefixWeight += weights[i]
        }
        val wordStartMs = words[activeIdx].timestampMs
        val wordEndMs = (words.getOrNull(activeIdx + 1)?.timestampMs ?: lastEndMs)
            .coerceAtLeast(wordStartMs + 80L)
        val inWordFraction = ((positionMs - wordStartMs).toFloat() / (wordEndMs - wordStartMs).toFloat())
            .coerceIn(0f, 1f)
        return ((prefixWeight.toFloat() + weights[activeIdx].toFloat() * inWordFraction) / totalWeight)
            .coerceIn(0f, 1f)
    }

    val lineStartMs = line.timestampMs
    val lineEndMs = (nextLineTimestampMs ?: (lineStartMs + 6_000L))
        .coerceIn(lineStartMs + 300L, lineStartMs + 6_000L)
    if (positionMs <= lineStartMs) return 0f
    if (positionMs >= lineEndMs) return 1f
    return ((positionMs - lineStartMs).toFloat() / (lineEndMs - lineStartMs).toFloat())
        .coerceIn(0f, 1f)
}

private fun graphemeBoundaries(text: String): IntArray {
    if (text.isEmpty()) return intArrayOf(0)
    val iterator = java.text.BreakIterator.getCharacterInstance()
    iterator.setText(text)
    val boundaries = ArrayList<Int>(text.length + 1)
    var pos = iterator.first()
    while (pos != java.text.BreakIterator.DONE) {
        boundaries.add(pos)
        pos = iterator.next()
    }
    return boundaries.toIntArray()
}

private fun buildKaraokeAnnotatedString(
    text: String,
    fraction: Float,
    boundaries: IntArray,
): AnnotatedString {
    val unsungColor = Color.White.copy(alpha = 0.42f)
    if (fraction <= 0.001f || boundaries.size <= 1) {
        return buildAnnotatedString {
            withStyle(SpanStyle(color = unsungColor)) { append(text) }
        }
    }
    if (fraction >= 0.999f) {
        return buildAnnotatedString {
            withStyle(SpanStyle(color = Color.White)) { append(text) }
        }
    }

    val clusterCount = boundaries.size - 1
    val cursor = (fraction * (clusterCount + 2)).coerceIn(0f, (clusterCount + 2).toFloat())
    val solidClusterEnd = kotlin.math.ceil(cursor - 2f).toInt().coerceIn(0, clusterCount)
    val featherEnd = (solidClusterEnd + 2).coerceAtMost(clusterCount)

    return buildAnnotatedString {
        if (solidClusterEnd > 0) {
            withStyle(SpanStyle(color = Color.White)) {
                append(text, 0, boundaries[solidClusterEnd])
            }
        }
        for (c in solidClusterEnd until featherEnd) {
            val t = ((cursor - c) / 2f).coerceIn(0f, 1f)
            val alpha = 0.42f + (1f - 0.42f) * t
            withStyle(SpanStyle(color = Color.White.copy(alpha = alpha))) {
                append(text, boundaries[c], boundaries[c + 1])
            }
        }
        if (featherEnd < clusterCount) {
            withStyle(SpanStyle(color = unsungColor)) {
                append(text, boundaries[featherEnd], text.length)
            }
        }
    }
}

private fun formatTimeMs(ms: Long): String {
    if (ms <= 0L) return "0:00"
    val totalSeconds = ms / 1_000L
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return "%d:%02d".format(minutes, seconds)
}
