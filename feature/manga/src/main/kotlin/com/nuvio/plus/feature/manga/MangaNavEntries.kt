package com.nuvio.plus.feature.manga

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey

/**
 * Registers `:feature:manga` destinations in the app's Navigation 3 entry provider.
 */
fun EntryProviderScope<NavKey>.mangaNavEntries(
    repository: MangaRepository,
    onOpenDetails: (MangaDetailsRoute) -> Unit,
    onOpenReader: (MangaReaderRoute) -> Unit,
    onBack: () -> Unit,
) {
    entry<MangaHomeRoute> {
        MangaHomeScreen(
            repository = repository,
            onOpenDetails = onOpenDetails,
        )
    }

    entry<MangaDetailsRoute> { route ->
        MangaDetailsScreen(
            route = route,
            repository = repository,
            onOpenReader = onOpenReader,
            onBack = onBack,
        )
    }

    entry<MangaReaderRoute> { route ->
        MangaReaderScreen(
            route = route,
            repository = repository,
            onBack = onBack,
        )
    }
}
