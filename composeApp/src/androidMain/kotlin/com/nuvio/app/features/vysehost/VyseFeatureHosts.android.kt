package com.nuvio.app.features.vysehost

import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import androidx.savedstate.serialization.SavedStateConfiguration
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.settings.ThemeSettingsRepository
import com.nuvio.plus.core.database.LocalPreferencesStore
import com.nuvio.plus.core.database.SharedPrefsPreferencesStore
import com.nuvio.plus.core.player.AudioDomain
import com.nuvio.plus.core.player.AudioTrackItem
import com.nuvio.plus.core.ui.components.LocalNuvioBottomChromePadding
import com.nuvio.plus.core.ui.theme.LocalNuvioAmoledBlack
import com.nuvio.plus.core.ui.theme.LocalNuvioPlusColors
import com.nuvio.plus.core.ui.theme.NuvioPlusColors
import com.nuvio.plus.feature.audiobooks.AudiobookDetailsRoute
import com.nuvio.plus.feature.audiobooks.AudiobookDetailsScreen
import com.nuvio.plus.feature.audiobooks.AudiobookPlayerRoute
import com.nuvio.plus.feature.audiobooks.AudiobookPlayerScreen
import com.nuvio.plus.feature.audiobooks.AudiobookRepository
import com.nuvio.plus.feature.audiobooks.AudiobooksHomeRoute
import com.nuvio.plus.feature.audiobooks.AudiobooksHomeScreen
import com.nuvio.plus.feature.manga.MangaDetailsRoute
import com.nuvio.plus.feature.manga.MangaDetailsScreen
import com.nuvio.plus.feature.manga.MangaHomeRoute
import com.nuvio.plus.feature.manga.MangaHomeScreen
import com.nuvio.plus.feature.manga.MangaReaderRoute
import com.nuvio.plus.feature.manga.MangaReaderScreen
import com.nuvio.plus.feature.manga.MangaRepository
import com.nuvio.plus.feature.music.DeezerApiClient
import com.nuvio.plus.feature.music.LyricsService
import com.nuvio.plus.feature.music.MusicHomeRoute
import com.nuvio.plus.feature.music.MusicHomeScreen
import com.nuvio.plus.feature.music.MusicLibraryStore
import com.nuvio.plus.feature.music.MusicPendingArtistNavigation
import com.nuvio.plus.feature.music.MusicPlayerRoute
import com.nuvio.plus.feature.music.MusicPlayerScreen
import com.nuvio.plus.feature.music.MusicTrack
import com.nuvio.plus.feature.music.YoutubeAudioResolver
import com.nuvio.plus.feature.music.YtMusicClient
import kotlinx.coroutines.launch
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic
import kotlinx.serialization.modules.subclass
import java.io.File

private object VyseServices {
    @Volatile
    private var prefsStore: LocalPreferencesStore? = null

    @Volatile
    private var mangaRepo: MangaRepository? = null

    @Volatile
    private var audiobookRepo: AudiobookRepository? = null

    val deezerClient: DeezerApiClient by lazy { DeezerApiClient() }
    val ytMusicClient: YtMusicClient by lazy { YtMusicClient() }
    val lyricsService: LyricsService by lazy { LyricsService(ytMusicClient = ytMusicClient) }
    val audioResolver: YoutubeAudioResolver by lazy { YoutubeAudioResolver() }

    fun preferencesStore(context: Context): LocalPreferencesStore =
        prefsStore ?: synchronized(this) {
            prefsStore ?: SharedPrefsPreferencesStore(
                context.applicationContext.getSharedPreferences("nuvio_vyse_features", Context.MODE_PRIVATE),
            ).also { prefsStore = it }
        }

    fun mangaRepository(context: Context): MangaRepository =
        mangaRepo ?: synchronized(this) {
            mangaRepo ?: MangaRepository(
                store = preferencesStore(context),
                offlineRootDir = File(context.applicationContext.filesDir, "vyse_manga_cache"),
            ).also { mangaRepo = it }
        }

    @Volatile
    private var musicControllerWired = false

    fun ensureMusicControllerWired(context: Context) {
        if (musicControllerWired) return
        synchronized(this) {
            if (musicControllerWired) return
            val store = preferencesStore(context)
            VyseAudioPlaybackController.setLazyTrackResolver { item ->
                if (item.domain != AudioDomain.MUSIC) return@setLazyTrackResolver null
                val artist = item.subtitle.substringBefore("•").trim()
                val resolved = audioResolver.resolve(
                    MusicTrack(
                        id = item.id,
                        title = item.title,
                        artist = artist,
                        coverUrl = item.artworkUrl.orEmpty(),
                    ),
                ) ?: return@setLazyTrackResolver null
                item.copy(streamUrl = resolved.url, headers = resolved.headers)
            }
            VyseAudioPlaybackController.setCacheInvalidator { trackId ->
                audioResolver.invalidate(trackId)
            }
            VyseAudioPlaybackController.setAutoplayExtensionProvider { currentTrack, seenIds ->
                if (currentTrack.domain != AudioDomain.MUSIC) return@setAutoplayExtensionProvider emptyList()
                val videoId = currentTrack.id.removePrefix("yt:")
                var radio = ytMusicClient.getRadio(videoId)
                    .filter { it.id !in seenIds && it.id.removePrefix("yt:") != videoId }
                if (radio.isEmpty()) {
                    val artistQuery = currentTrack.subtitle.substringBefore("•").trim()
                    val query = listOf(currentTrack.title, artistQuery).filter { it.isNotBlank() }.joinToString(" ")
                    val fallbackId = ytMusicClient.searchTracks(query, limit = 5)
                        .firstOrNull()
                        ?.id
                        ?.removePrefix("yt:")
                    if (!fallbackId.isNullOrBlank()) {
                        radio = ytMusicClient.getRadio(fallbackId)
                            .filter { it.id !in seenIds && it.id.removePrefix("yt:") != fallbackId }
                    }
                }
                radio.map { track ->
                    val subtitle = if (track.album.isNotBlank()) "${track.artist} • ${track.album}" else track.artist
                    AudioTrackItem(
                        id = track.id,
                        title = track.title,
                        subtitle = subtitle,
                        artworkUrl = track.coverUrl.takeIf { it.isNotBlank() },
                        streamUrl = "${MusicLibraryStore.LAZY_YT_SCHEME}${track.id}",
                        domain = AudioDomain.MUSIC,
                    )
                }
            }
            VyseAudioPlaybackController.setOnTrackStartedListener { item ->
                if (item.domain != AudioDomain.MUSIC) return@setOnTrackStartedListener
                val parts = item.subtitle.split("•").map { it.trim() }
                val artist = parts.firstOrNull().orEmpty()
                val album = parts.getOrNull(1).orEmpty()
                MusicLibraryStore.saveRecentTrack(
                    store = store,
                    track = MusicTrack(
                        id = item.id,
                        title = item.title,
                        artist = artist,
                        album = album,
                        coverUrl = item.artworkUrl.orEmpty(),
                    ),
                )
            }
            musicControllerWired = true
        }
    }

    fun audiobookRepository(context: Context): AudiobookRepository =
        audiobookRepo ?: synchronized(this) {
            audiobookRepo ?: AudiobookRepository(
                store = preferencesStore(context),
            ).also { repo ->
                audiobookRepo = repo
                VyseAudioPlaybackController.setOnAudiobookProgressListener { bookId, chapterIndex, positionMs ->
                    val book = repo.getRecentBooks().firstOrNull {
                        it.book.bookId == bookId || it.book.id == bookId
                    }?.book
                    if (book != null) {
                        repo.saveProgress(book, chapterIndex, positionMs)
                    }
                }
            }
        }
}

private val vyseSavedStateConfig = SavedStateConfiguration {
    serializersModule = SerializersModule {
        polymorphic(NavKey::class) {
            subclass(MangaHomeRoute::class, MangaHomeRoute.serializer())
            subclass(MangaDetailsRoute::class, MangaDetailsRoute.serializer())
            subclass(MangaReaderRoute::class, MangaReaderRoute.serializer())
            subclass(MusicHomeRoute::class, MusicHomeRoute.serializer())
            subclass(MusicPlayerRoute::class, MusicPlayerRoute.serializer())
            subclass(AudiobooksHomeRoute::class, AudiobooksHomeRoute.serializer())
            subclass(AudiobookDetailsRoute::class, AudiobookDetailsRoute.serializer())
            subclass(AudiobookPlayerRoute::class, AudiobookPlayerRoute.serializer())
        }
    }
}

private data class VyseModuleOption(
    val id: String,
    val label: String,
    val subtitle: String,
    val icon: ImageVector,
    val onOpen: () -> Unit,
)

private class VyseModulesPopupPositionProvider(
    private val marginPx: Int,
    private val gapPx: Int,
    private val preferBelow: Boolean,
    private val onPositioned: (opensBelow: Boolean) -> Unit,
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val x = (anchorBounds.center.x - popupContentSize.width / 2)
            .coerceIn(marginPx, (windowSize.width - popupContentSize.width - marginPx).coerceAtLeast(marginPx))
        val aboveY = anchorBounds.top - gapPx - popupContentSize.height
        val belowY = anchorBounds.bottom + gapPx
        val opensBelow = if (preferBelow) {
            belowY + popupContentSize.height <= windowSize.height - marginPx || aboveY < marginPx
        } else {
            aboveY < marginPx && belowY + popupContentSize.height <= windowSize.height - marginPx
        }
        onPositioned(opensBelow)
        val y = (if (opensBelow) belowY else aboveY)
            .coerceIn(marginPx, (windowSize.height - popupContentSize.height - marginPx).coerceAtLeast(marginPx))
        return IntOffset(x, y)
    }
}

internal actual val vyseModulesNavEnabled: Boolean = true

@Composable
internal actual fun VyseModulesNavTab(
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onClick: () -> Unit,
    onOpenManga: () -> Unit,
    onOpenMusic: () -> Unit,
    onOpenAudiobooks: () -> Unit,
    popupBelowAnchor: Boolean,
    iconColorOverride: Color?,
    modifier: Modifier,
) {
    val tokens = MaterialTheme.nuvio
    val density = LocalDensity.current
    var popupVisible by remember { mutableStateOf(false) }
    val popupAlpha = remember { Animatable(0f) }
    val popupScale = remember { Animatable(0.95f) }

    LaunchedEffect(expanded) {
        if (expanded) {
            popupVisible = true
            launch { popupAlpha.animateTo(1f, tween(170, easing = FastOutSlowInEasing)) }
            launch { popupScale.animateTo(1f, tween(170, easing = FastOutSlowInEasing)) }
        } else {
            launch { popupAlpha.animateTo(0f, tween(130, easing = FastOutSlowInEasing)) }
            launch {
                popupScale.animateTo(0.95f, tween(140, easing = FastOutSlowInEasing))
                popupVisible = false
            }
        }
    }

    val modules = remember(onOpenManga, onOpenMusic, onOpenAudiobooks) {
        listOf(
            VyseModuleOption(
                id = "manga",
                label = "Manga",
                subtitle = "Browse & read series",
                icon = Icons.AutoMirrored.Rounded.MenuBook,
                onOpen = onOpenManga,
            ),
            VyseModuleOption(
                id = "music",
                label = "Music",
                subtitle = "Charts, playlists & lyrics",
                icon = Icons.Rounded.MusicNote,
                onOpen = onOpenMusic,
            ),
            VyseModuleOption(
                id = "audiobooks",
                label = "Audiobooks",
                subtitle = "Chapters & position resume",
                icon = Icons.Rounded.Headphones,
                onOpen = onOpenAudiobooks,
            ),
        )
    }

    Box(
        modifier = modifier.clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onClick = onClick,
        ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Rounded.Apps,
            contentDescription = "More",
            tint = if (expanded) tokens.colors.accent else (iconColorOverride ?: tokens.colors.textMuted),
            modifier = Modifier.size(24.dp),
        )

        if (popupVisible) {
            var opensBelow by remember { mutableStateOf(popupBelowAnchor) }
            val dismiss = { onExpandedChange(false) }
            Popup(
                popupPositionProvider = remember(density, popupBelowAnchor) {
                    VyseModulesPopupPositionProvider(
                        marginPx = with(density) { 16.dp.roundToPx() },
                        gapPx = with(density) { 16.dp.roundToPx() },
                        preferBelow = popupBelowAnchor,
                        onPositioned = { below -> opensBelow = below },
                    )
                },
                properties = PopupProperties(focusable = true),
                onDismissRequest = dismiss,
            ) {
                Surface(
                    shape = RoundedCornerShape(NuvioTokens.Space.s20),
                    color = tokens.colors.surfacePopover.copy(
                        alpha = maxOf(tokens.colors.surfacePopover.alpha, 0.96f),
                    ),
                    border = BorderStroke(tokens.borders.thin, tokens.colors.borderStrong),
                    shadowElevation = tokens.elevation.overlay,
                    modifier = Modifier
                        .width(236.dp)
                        .graphicsLayer {
                            alpha = popupAlpha.value
                            scaleX = popupScale.value
                            scaleY = popupScale.value
                            transformOrigin = TransformOrigin(0.5f, if (opensBelow) 0f else 1f)
                        },
                ) {
                    Column(
                        modifier = Modifier.padding(NuvioTokens.Space.s8),
                        verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s4),
                    ) {
                        modules.forEach { module ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(tokens.shapes.compactCard)
                                    .clickable {
                                        onExpandedChange(false)
                                        module.onOpen()
                                    }
                                    .padding(horizontal = NuvioTokens.Space.s12, vertical = NuvioTokens.Space.s10),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s12),
                            ) {
                                Icon(
                                    imageVector = module.icon,
                                    contentDescription = module.label,
                                    tint = tokens.colors.accent,
                                    modifier = Modifier.size(tokens.icons.md),
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = module.label,
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = tokens.colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = module.subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = tokens.colors.textMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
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

@Composable
private fun VyseThemeBridge(content: @Composable () -> Unit) {
    val tokens = MaterialTheme.nuvio.colors
    val amoled by ThemeSettingsRepository.amoledEnabled.collectAsState()
    val plusColors = remember(tokens) {
        NuvioPlusColors(
            background = tokens.background,
            surface = tokens.surface,
            surfaceElevated = tokens.surfaceCard,
            glassSurface = tokens.surfaceCard,
            glassFallback = tokens.surfaceDialog,
            accent = tokens.accent,
            onAccent = tokens.onAccent,
            glowColor = tokens.accentStrong,
            textPrimary = tokens.textPrimary,
            textSecondary = tokens.textSecondary,
            textMuted = tokens.textMuted,
            hairlineBorder = tokens.borderDefault,
            hairlineHighlight = tokens.borderStrong,
            error = tokens.danger,
        )
    }
    CompositionLocalProvider(
        LocalNuvioPlusColors provides plusColors,
        LocalNuvioAmoledBlack provides amoled,
        LocalNuvioBottomChromePadding provides 24.dp,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(tokens.background),
        ) {
            content()
        }
    }
}

@Composable
private fun VyseRootScreenShell(
    sectionLabel: String,
    onBackClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val tokens = MaterialTheme.nuvio.colors
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(tokens.background)
            .statusBarsPadding()
            .consumeWindowInsets(WindowInsets.statusBars),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            IconButton(onClick = onBackClick) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back",
                    tint = tokens.textPrimary,
                )
            }
            Text(
                text = sectionLabel,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = tokens.textPrimary,
            )
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            content()
        }
    }
}

@Composable
internal actual fun VyseMangaHost(
    onBackClick: () -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val repository = remember(context) { VyseServices.mangaRepository(context) }
    val backStack = rememberNavBackStack(vyseSavedStateConfig, MangaHomeRoute)

    val isReaderTop = backStack.lastOrNull() is MangaReaderRoute
    LaunchedEffect(isReaderTop) {
        VyseHostState.isFullScreenPlayerVisible.value = isReaderTop
    }
    DisposableEffect(Unit) {
        onDispose { VyseHostState.isFullScreenPlayerVisible.value = false }
    }

    fun popOrExit() {
        if (backStack.size > 1) {
            backStack.removeAt(backStack.lastIndex)
        } else {
            onBackClick()
        }
    }

    PlatformBackHandler(enabled = true, onBack = ::popOrExit)

    VyseThemeBridge {
        NavDisplay(
            backStack = backStack,
            modifier = Modifier.fillMaxSize(),
            onBack = ::popOrExit,
            entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator<NavKey>()),
            entryProvider = entryProvider<NavKey> {
                entry<MangaHomeRoute> {
                    VyseRootScreenShell(sectionLabel = "Manga", onBackClick = onBackClick) {
                        MangaHomeScreen(
                            repository = repository,
                            onOpenDetails = { route -> backStack.add(route) },
                        )
                    }
                }
                entry<MangaDetailsRoute> { route ->
                    MangaDetailsScreen(
                        route = route,
                        repository = repository,
                        onOpenReader = { readerRoute -> backStack.add(readerRoute) },
                        onBack = ::popOrExit,
                    )
                }
                entry<MangaReaderRoute> { route ->
                    MangaReaderScreen(
                        route = route,
                        repository = repository,
                        onBack = ::popOrExit,
                    )
                }
            },
        )
    }
}

@Composable
internal actual fun VyseMusicHost(
    onBackClick: () -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val preferencesStore = remember(context) {
        VyseServices.ensureMusicControllerWired(context)
        VyseServices.preferencesStore(context)
    }
    val backStack = rememberNavBackStack(vyseSavedStateConfig, MusicHomeRoute)

    val isPlayerTop = backStack.lastOrNull() is MusicPlayerRoute
    LaunchedEffect(isPlayerTop) {
        VyseHostState.isFullScreenPlayerVisible.value = isPlayerTop
    }
    DisposableEffect(Unit) {
        onDispose { VyseHostState.isFullScreenPlayerVisible.value = false }
    }

    fun popOrExit() {
        if (backStack.size > 1) {
            backStack.removeAt(backStack.lastIndex)
        } else {
            onBackClick()
        }
    }

    PlatformBackHandler(enabled = true, onBack = ::popOrExit)

    VyseThemeBridge {
        NavDisplay(
            backStack = backStack,
            modifier = Modifier.fillMaxSize(),
            onBack = ::popOrExit,
            entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator<NavKey>()),
            entryProvider = entryProvider<NavKey> {
                entry<MusicHomeRoute> {
                    VyseRootScreenShell(sectionLabel = "Music", onBackClick = onBackClick) {
                        MusicHomeScreen(
                            deezerClient = VyseServices.deezerClient,
                            audioResolver = VyseServices.audioResolver,
                            audioController = VyseAudioPlaybackController,
                            preferencesStore = preferencesStore,
                            ytMusicClient = VyseServices.ytMusicClient,
                            onOpenPlayer = { backStack.add(MusicPlayerRoute) },
                        )
                    }
                }
                entry<MusicPlayerRoute> {
                    MusicPlayerScreen(
                        audioController = VyseAudioPlaybackController,
                        lyricsService = VyseServices.lyricsService,
                        onBack = ::popOrExit,
                        audioResolver = VyseServices.audioResolver,
                        preferencesStore = preferencesStore,
                        ytMusicClient = VyseServices.ytMusicClient,
                        onOpenArtist = { artistId, artistName ->
                            MusicPendingArtistNavigation.request(artistId = artistId, artistName = artistName)
                            popOrExit()
                        },
                    )
                }
            },
        )
    }
}

@Composable
internal actual fun VyseMusicPlayerHost(
    onBackClick: () -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val preferencesStore = remember(context) {
        VyseServices.ensureMusicControllerWired(context)
        VyseServices.preferencesStore(context)
    }
    val vyseState by VyseAudioPlaybackController.state.collectAsState()
    if (vyseState.currentTrack == null) {
        LaunchedEffect(Unit) { onBackClick() }
        return
    }
    PlatformBackHandler(enabled = true, onBack = onBackClick)
    VyseThemeBridge {
        MusicPlayerScreen(
            audioController = VyseAudioPlaybackController,
            lyricsService = VyseServices.lyricsService,
            onBack = onBackClick,
            audioResolver = VyseServices.audioResolver,
            preferencesStore = preferencesStore,
            ytMusicClient = VyseServices.ytMusicClient,
            onOpenArtist = { artistId, artistName ->
                MusicPendingArtistNavigation.request(artistId = artistId, artistName = artistName)
                onBackClick()
            },
        )
    }
}

@Composable
internal actual fun VyseAudiobooksHost(
    onBackClick: () -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val repository = remember(context) { VyseServices.audiobookRepository(context) }
    val backStack = rememberNavBackStack(vyseSavedStateConfig, AudiobooksHomeRoute)

    val isPlayerTop = backStack.lastOrNull() is AudiobookPlayerRoute
    LaunchedEffect(isPlayerTop) {
        VyseHostState.isFullScreenPlayerVisible.value = isPlayerTop
    }
    DisposableEffect(Unit) {
        onDispose { VyseHostState.isFullScreenPlayerVisible.value = false }
    }

    fun popOrExit() {
        if (backStack.size > 1) {
            backStack.removeAt(backStack.lastIndex)
        } else {
            onBackClick()
        }
    }

    PlatformBackHandler(enabled = true, onBack = ::popOrExit)

    VyseThemeBridge {
        NavDisplay(
            backStack = backStack,
            modifier = Modifier.fillMaxSize(),
            onBack = ::popOrExit,
            entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator<NavKey>()),
            entryProvider = entryProvider<NavKey> {
                entry<AudiobooksHomeRoute> {
                    VyseRootScreenShell(sectionLabel = "Audiobooks", onBackClick = onBackClick) {
                        AudiobooksHomeScreen(
                            repository = repository,
                            onOpenDetails = { route -> backStack.add(route) },
                        )
                    }
                }
                entry<AudiobookDetailsRoute> { route ->
                    AudiobookDetailsScreen(
                        route = route,
                        repository = repository,
                        audioController = VyseAudioPlaybackController,
                        onOpenPlayer = { backStack.add(AudiobookPlayerRoute) },
                        onBack = ::popOrExit,
                    )
                }
                entry<AudiobookPlayerRoute> {
                    AudiobookPlayerScreen(
                        audioController = VyseAudioPlaybackController,
                        repository = repository,
                        onBack = ::popOrExit,
                    )
                }
            },
        )
    }
}

@Composable
internal actual fun VyseAudiobookPlayerHost(
    bookId: String,
    onBackClick: () -> Unit,
) {
    if (bookId != VyseAudioPlaybackController.AUDIOBOOK_PARENT_ID) {
        LaunchedEffect(bookId) { onBackClick() }
        return
    }
    val context = LocalContext.current.applicationContext
    val repository = remember(context) { VyseServices.audiobookRepository(context) }
    DisposableEffect(Unit) {
        VyseHostState.isFullScreenPlayerVisible.value = true
        onDispose { VyseHostState.isFullScreenPlayerVisible.value = false }
    }
    PlatformBackHandler(enabled = true, onBack = onBackClick)
    VyseThemeBridge {
        AudiobookPlayerScreen(
            audioController = VyseAudioPlaybackController,
            repository = repository,
            onBack = onBackClick,
        )
    }
}
