package com.nuvio.plus.feature.audiobooks

import com.nuvio.plus.core.navigation.AppRoute
import kotlinx.serialization.Serializable

/**
 * Primary Audiobooks discovery, recent listening, and multi-source search destination.
 */
@Serializable
data object AudiobooksHomeRoute : AppRoute {
    override val title: String = "Audiobooks"
    override val navigationIdentity: String = "audiobooks_home"
}

/**
 * Audiobook detail and chapter listing destination.
 */
@Serializable
data class AudiobookDetailsRoute(
    val id: String,
    val source: String,
    override val title: String,
    val pageUrl: String,
    val coverUrl: String? = null,
) : AppRoute {
    override val navigationIdentity: String = "audiobook_details_$id"

    fun toAudiobookItem(): AudiobookItem = AudiobookItem(
        id = id,
        title = title,
        source = source,
        pageUrl = pageUrl,
        coverUrl = coverUrl,
        bookId = pageUrl,
    )
}

/**
 * Full-screen audiobook player destination with speed presets and sleep timer.
 */
@Serializable
data object AudiobookPlayerRoute : AppRoute {
    override val title: String = "Audiobook Player"
    override val hidesNavigationBar: Boolean get() = true
    override val navigationIdentity: String = "audiobook_player"
}
