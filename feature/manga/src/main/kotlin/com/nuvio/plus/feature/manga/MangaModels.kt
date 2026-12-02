package com.nuvio.plus.feature.manga

import kotlinx.serialization.Serializable

/**
 * Manga series metadata parsed from WeebCentral catalog or series detail pages.
 */
@Serializable
data class MangaItem(
    val id: String,
    val title: String,
    val coverSmall: String? = null,
    val coverNormal: String? = null,
    val type: String = "",
    val status: String = "",
    val year: String = "",
    val author: String = "",
    val tags: List<String> = emptyList(),
    val synopsis: String = "",
    val url: String = "",
) {
    val coverUrl: String?
        get() = coverNormal?.takeIf { it.isNotBlank() } ?: coverSmall?.takeIf { it.isNotBlank() }

    val subtitleLabel: String
        get() = listOf(type, status, year)
            .filter { it.isNotBlank() }
            .joinToString(" • ")
}

/**
 * Single manga chapter entry parsed from a series chapter listing.
 */
@Serializable
data class MangaChapter(
    val id: String,
    val number: Double? = null,
    val name: String? = null,
    val url: String,
    val rawName: String,
) {
    val displayTitle: String
        get() = rawName.ifBlank { name ?: "Chapter" }

    companion object {
        private val CHAPTER_NUMBER_REGEX = Regex("""Chapter\s+([\d.]+)""", RegexOption.IGNORE_CASE)
        private val CHAPTER_NAME_REGEX = Regex("""Chapter\s+[\d.]+\s*[-:]\s*(.+)""", RegexOption.IGNORE_CASE)

        /**
         * Creates a [MangaChapter] by extracting optional chapter number and subtitle from [rawName].
         */
        fun fromRaw(id: String, rawName: String, url: String): MangaChapter {
            val cleanedRaw = rawName.trim()
            val number = CHAPTER_NUMBER_REGEX.find(cleanedRaw)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
            val name = CHAPTER_NAME_REGEX.find(cleanedRaw)
                ?.groupValues
                ?.getOrNull(1)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }

            return MangaChapter(
                id = id,
                number = number,
                name = name,
                url = url,
                rawName = cleanedRaw,
            )
        }
    }
}

/**
 * Supported reader layout and page-turn directions.
 */
@Serializable
enum class MangaReadingMode(val label: String) {
    VERTICAL_WEBTOON("Vertical"),
    PAGED_LTR("Paged LTR"),
    PAGED_RTL("Paged RTL"),
}

/**
 * Persisted reading progress entry shown in the Continue Reading shelf.
 */
@Serializable
data class MangaReadingHistoryEntry(
    val manga: MangaItem,
    val chapterIndex: Int,
    val pageIndex: Int,
    val chapters: List<MangaChapter> = emptyList(),
    val updatedAtMs: Long = 0L,
)

/**
 * Lightweight per-series reading position snapshot.
 */
@Serializable
data class MangaReadingProgress(
    val mangaId: String,
    val chapterId: String,
    val chapterIndex: Int,
    val pageIndex: Int,
    val updatedAtMs: Long = 0L,
)
