package com.nuvio.app.features.vysehost

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.flow.MutableStateFlow

internal object VyseHostState {
    val isFullScreenPlayerVisible = MutableStateFlow(false)
}

internal expect val vyseModulesNavEnabled: Boolean

@Composable
internal expect fun VyseModulesNavTab(
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onClick: () -> Unit,
    onOpenManga: () -> Unit,
    onOpenMusic: () -> Unit,
    onOpenAudiobooks: () -> Unit,
    popupBelowAnchor: Boolean = false,
    iconColorOverride: Color? = null,
    modifier: Modifier = Modifier,
)

@Composable
internal expect fun VyseMangaHost(
    onBackClick: () -> Unit,
)

@Composable
internal expect fun VyseMusicHost(
    onBackClick: () -> Unit,
)

@Composable
internal expect fun VyseMusicPlayerHost(
    onBackClick: () -> Unit,
)

@Composable
internal expect fun VyseAudiobooksHost(
    onBackClick: () -> Unit,
)

@Composable
internal expect fun VyseAudiobookPlayerHost(
    bookId: String,
    onBackClick: () -> Unit,
)
