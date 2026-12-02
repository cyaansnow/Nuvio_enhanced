package com.nuvio.plus.feature.manga

import com.nuvio.plus.core.navigation.AppRoute
import kotlinx.serialization.Serializable

/**
 * Primary Manga discovery, continue-reading, favorites, and search destination.
 */
@Serializable
data object MangaHomeRoute : AppRoute {
    override val title: String = "Manga"
    override val navigationIdentity: String = "manga_home"
}

/**
 * Manga series details and chapter list destination.
 */
@Serializable
data class MangaDetailsRoute(
    val id: String,
    override val title: String,
    val url: String,
    val coverUrl: String? = null,
) : AppRoute {
    override val navigationIdentity: String = "manga_details_$id"

    fun toMangaItem(): MangaItem = MangaItem(
        id = id,
        title = title,
        coverSmall = coverUrl ?: "${MangaHtmlParser.WEEBCENTRAL_COVER_CDN}/small/$id.webp",
        coverNormal = coverUrl ?: "${MangaHtmlParser.WEEBCENTRAL_COVER_CDN}/normal/$id.webp",
        url = url,
    )
}

/**
 * Full-screen manga chapter reader destination with vertical webtoon and paged LTR/RTL modes.
 */
@Serializable
data class MangaReaderRoute(
    val mangaId: String,
    override val title: String,
    val chapterId: String,
    val chapterTitle: String,
    val chapterUrl: String,
) : AppRoute {
    override val hidesNavigationBar: Boolean get() = true
    override val navigationIdentity: String = "manga_reader_${mangaId}_$chapterId"
}
