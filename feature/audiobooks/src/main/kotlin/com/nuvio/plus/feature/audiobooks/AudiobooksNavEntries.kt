package com.nuvio.plus.feature.audiobooks

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.nuvio.plus.core.player.AudioPlaybackController

/**
 * Registers `:feature:audiobooks` destinations in the app's Navigation 3 entry provider.
 */
fun EntryProviderScope<NavKey>.audiobooksNavEntries(
    repository: AudiobookRepository,
    audioController: AudioPlaybackController,
    onOpenDetails: (AudiobookDetailsRoute) -> Unit,
    onOpenPlayer: () -> Unit,
    onBack: () -> Unit,
) {
    entry<AudiobooksHomeRoute> {
        AudiobooksHomeScreen(
            repository = repository,
            onOpenDetails = onOpenDetails,
        )
    }

    entry<AudiobookDetailsRoute> { route ->
        AudiobookDetailsScreen(
            route = route,
            repository = repository,
            audioController = audioController,
            onOpenPlayer = onOpenPlayer,
            onBack = onBack,
        )
    }

    entry<AudiobookPlayerRoute> {
        AudiobookPlayerScreen(
            audioController = audioController,
            repository = repository,
            onBack = onBack,
        )
    }
}
