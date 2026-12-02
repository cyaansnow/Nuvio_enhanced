package com.nuvio.app.features.vysehost

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color

internal actual val vyseModulesNavEnabled: Boolean = false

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
) = Unit

@Composable
internal actual fun VyseMangaHost(
    onBackClick: () -> Unit,
) {
    LaunchedEffect(Unit) {
        onBackClick()
    }
}

@Composable
internal actual fun VyseMusicHost(
    onBackClick: () -> Unit,
) {
    LaunchedEffect(Unit) {
        onBackClick()
    }
}

@Composable
internal actual fun VyseMusicPlayerHost(
    onBackClick: () -> Unit,
) {
    LaunchedEffect(Unit) {
        onBackClick()
    }
}

@Composable
internal actual fun VyseAudiobooksHost(
    onBackClick: () -> Unit,
) {
    LaunchedEffect(Unit) {
        onBackClick()
    }
}

@Composable
internal actual fun VyseAudiobookPlayerHost(
    bookId: String,
    onBackClick: () -> Unit,
) {
    LaunchedEffect(bookId) {
        onBackClick()
    }
}
