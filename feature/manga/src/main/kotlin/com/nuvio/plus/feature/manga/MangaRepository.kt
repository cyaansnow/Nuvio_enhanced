package com.nuvio.plus.feature.manga

import com.nuvio.plus.core.database.LocalPreferencesStore
import com.nuvio.plus.core.network.HttpClientProvider
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.encodeURLParameter
import io.ktor.http.isSuccess
import io.ktor.utils.io.toByteArray
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import java.io.File

/**
 * WeebCentral manga catalog repository, chapter/page resolver, offline cache, and local reading state store.
 */
class MangaRepository(
    private val store: LocalPreferencesStore,
    private val httpClient: HttpClient = HttpClientProvider.client,
    private val offlineRootDir: File? = null,
) {
    private val json = HttpClientProvider.json

    private val _readingHistoryRevision = MutableStateFlow(0)
    val readingHistoryRevision: StateFlow<Int> = _readingHistoryRevision.asStateFlow()

    private val _favoritesRevision = MutableStateFlow(0)
    val favoritesRevision: StateFlow<Int> = _favoritesRevision.asStateFlow()

    /**
     * Fetches popular manga entries from WeebCentral with optional genre [tag] and pagination.
     */
    suspend fun getManga(
        page: Int = 1,
        tag: String? = null,
        allowAdult: Boolean = false,
    ): List<MangaItem> {
        val safePage = page.coerceAtLeast(1)
        val offset = (safePage - 1) * PAGE_SIZE
        val adult = if (allowAdult) "Any" else "False"
        val normalizedTag = tag?.takeIf { it.isNotBlank() && !it.equals("All", ignoreCase = true) }

        val url = buildString {
            append(MangaHtmlParser.WEEBCENTRAL_BASE_URL)
            append("/search/data?text=&display_mode=Full+Display&sort=Popularity&order=Descending&official=Any&adult=")
            append(adult)
            append("&offset=")
            append(offset)
            if (normalizedTag != null) {
                append("&included_tag=")
                append(normalizedTag.encodeURLParameter())
            }
        }

        return suspendRunCatching {
            val html = fetchHtml(url)
            MangaHtmlParser.parseSearchResults(html)
        }.getOrDefault(emptyList())
    }

    /**
     * Searches WeebCentral series matching [query] with pagination.
     */
    suspend fun searchManga(
        query: String,
        page: Int = 1,
        allowAdult: Boolean = false,
    ): List<MangaItem> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()

        val safePage = page.coerceAtLeast(1)
        val offset = (safePage - 1) * PAGE_SIZE
        val adult = if (allowAdult) "Any" else "False"
        val url = "${MangaHtmlParser.WEEBCENTRAL_BASE_URL}/search/data" +
            "?text=${trimmed.encodeURLParameter()}" +
            "&display_mode=Full+Display&sort=Best+Match&order=Descending&official=Any&adult=$adult&offset=$offset"

        return suspendRunCatching {
            val html = fetchHtml(url)
            MangaHtmlParser.parseSearchResults(html)
        }.getOrDefault(emptyList())
    }

    /**
     * Fetches full metadata and synopsis for a series by [seriesId].
     */
    suspend fun getSeriesDetail(seriesId: String): MangaItem? {
        if (seriesId.isBlank()) return null
        val url = "${MangaHtmlParser.WEEBCENTRAL_BASE_URL}/series/$seriesId"
        return suspendRunCatching {
            val html = fetchHtml(url)
            MangaHtmlParser.parseSeriesDetail(html, seriesId)
        }.getOrNull()
    }

    /**
     * Fetches all chapters for [seriesId] from WeebCentral.
     */
    suspend fun getChapters(seriesId: String): List<MangaChapter> {
        if (seriesId.isBlank()) return emptyList()
        val url = "${MangaHtmlParser.WEEBCENTRAL_BASE_URL}/series/$seriesId/full-chapter-list"
        return suspendRunCatching {
            val html = fetchHtml(url)
            MangaHtmlParser.parseChapters(html)
        }.getOrDefault(emptyList())
    }

    /**
     * Fetches ordered page image URLs for [chapterId] in long-strip layout.
     */
    suspend fun getChapterPages(chapterId: String): List<String> {
        if (chapterId.isBlank()) return emptyList()
        val url = "${MangaHtmlParser.WEEBCENTRAL_BASE_URL}/chapters/$chapterId/images" +
            "?is_prev=False&current_page=1&reading_style=long_strip"
        return suspendRunCatching {
            val html = fetchHtml(url)
            MangaHtmlParser.parseChapterPages(html)
        }.getOrDefault(emptyList())
    }

    /**
     * Saves the active chapter and page progress for [manga] and updates recent reading history.
     */
    fun saveProgress(
        manga: MangaItem,
        chapterIndex: Int,
        pageIndex: Int,
        chapters: List<MangaChapter>,
    ) {
        val now = System.currentTimeMillis()
        val safeChapterIndex = chapterIndex.coerceAtLeast(0)
        val safePageIndex = pageIndex.coerceAtLeast(0)

        val history = getReadingHistory()
            .filterNot { it.manga.id == manga.id }
            .toMutableList()
        history.add(
            0,
            MangaReadingHistoryEntry(
                manga = manga,
                chapterIndex = safeChapterIndex,
                pageIndex = safePageIndex,
                chapters = chapters,
                updatedAtMs = now,
            ),
        )
        saveReadingHistory(history.take(MAX_HISTORY_ENTRIES))
    }

    fun getReadingHistory(): List<MangaReadingHistoryEntry> {
        val raw = store.getString(PREF_READING_HISTORY, "")
        if (raw.isBlank()) return emptyList()
        return runCatching {
            json.decodeFromString(ListSerializer(MangaReadingHistoryEntry.serializer()), raw)
        }.getOrDefault(emptyList())
    }

    fun getProgress(mangaId: String): MangaReadingProgress? {
        val entry = getReadingHistory().firstOrNull { it.manga.id == mangaId } ?: return null
        val chapterId = entry.chapters.getOrNull(entry.chapterIndex)?.id.orEmpty()
        return MangaReadingProgress(
            mangaId = mangaId,
            chapterId = chapterId,
            chapterIndex = entry.chapterIndex,
            pageIndex = entry.pageIndex,
            updatedAtMs = entry.updatedAtMs,
        )
    }

    fun removeHistory(mangaId: String) {
        val filtered = getReadingHistory().filterNot { it.manga.id == mangaId }
        saveReadingHistory(filtered)
    }

    fun removeFavorite(mangaId: String) {
        val filtered = getFavorites().filterNot { it.id == mangaId }
        saveFavorites(filtered)
    }

    /**
     * Toggles [manga] in local favorites and returns `true` if now favorited.
     */
    fun toggleFavorite(manga: MangaItem): Boolean {
        val current = getFavorites().toMutableList()
        val existingIndex = current.indexOfFirst { it.id == manga.id }
        val isNowFavorite = if (existingIndex >= 0) {
            current.removeAt(existingIndex)
            false
        } else {
            current.add(0, manga)
            true
        }
        saveFavorites(current)
        return isNowFavorite
    }

    fun isFavorite(mangaId: String): Boolean =
        getFavorites().any { it.id == mangaId }

    fun getFavorites(): List<MangaItem> {
        val raw = store.getString(PREF_LIKED_MANGA, "")
        if (raw.isBlank()) return emptyList()
        return runCatching {
            json.decodeFromString(ListSerializer(MangaItem.serializer()), raw)
        }.getOrDefault(emptyList())
    }

    fun getReadingMode(): MangaReadingMode {
        val raw = store.getString(PREF_READING_MODE, "")
        return MangaReadingMode.entries.firstOrNull { it.name == raw }
            ?: MangaReadingMode.VERTICAL_WEBTOON
    }

    fun setReadingMode(mode: MangaReadingMode) {
        store.putString(PREF_READING_MODE, mode.name)
    }

    fun getReaderFitName(): String =
        store.getString(PREF_READER_FIT, "FIT_WIDTH").ifBlank { "FIT_WIDTH" }

    fun setReaderFitName(fitName: String) {
        store.putString(PREF_READER_FIT, fitName)
    }

    fun getDownloadedChapters(): Set<String> {
        val raw = store.getString(PREF_DOWNLOADED_CHAPTERS, "")
        if (raw.isBlank()) return emptySet()
        return runCatching { json.decodeFromString(ListSerializer(String.serializer()), raw).toSet() }
            .getOrDefault(emptySet())
    }

    fun isChapterDownloaded(chapterId: String): Boolean =
        chapterId in getDownloadedChapters() && chapterDir(chapterId).exists()

    fun resolvePageModel(chapterId: String, pageIndex: Int, remoteUrl: String): Any {
        val local = File(chapterDir(chapterId), "page_$pageIndex.img")
        return if (local.exists() && local.length() > 0L) local else remoteUrl
    }

    suspend fun downloadChapterPages(
        chapterId: String,
        pageUrls: List<String>,
        onProgress: (completed: Int, total: Int) -> Unit = { _, _ -> },
    ): Result<Int> = suspendRunCatching {
        if (chapterId.isBlank() || pageUrls.isEmpty()) return@suspendRunCatching 0
        val dir = withContext(Dispatchers.IO) {
            chapterDir(chapterId).apply { mkdirs() }
        }
        try {
            var count = 0
            pageUrls.forEachIndexed { idx, url ->
                val response = httpClient.get(url) {
                    header(HttpHeaders.UserAgent, DESKTOP_USER_AGENT)
                    header(HttpHeaders.Referrer, "${MangaHtmlParser.WEEBCENTRAL_BASE_URL}/")
                }
                if (response.status.isSuccess()) {
                    val bytes = response.bodyAsChannel().toByteArray()
                    withContext(Dispatchers.IO) {
                        File(dir, "page_$idx.img").writeBytes(bytes)
                    }
                    count += 1
                    onProgress(count, pageUrls.size)
                }
            }
            if (count < pageUrls.size) {
                error("Downloaded $count of ${pageUrls.size} pages")
            }
            val nextSet = getDownloadedChapters() + chapterId
            store.putString(PREF_DOWNLOADED_CHAPTERS, json.encodeToString(ListSerializer(String.serializer()), nextSet.toList()))
            count
        } catch (t: Throwable) {
            withContext(Dispatchers.IO) { runCatching { dir.deleteRecursively() } }
            throw t
        }
    }

    fun removeDownloadedChapter(chapterId: String) {
        runCatching { chapterDir(chapterId).deleteRecursively() }
        val nextSet = getDownloadedChapters() - chapterId
        store.putString(PREF_DOWNLOADED_CHAPTERS, json.encodeToString(ListSerializer(String.serializer()), nextSet.toList()))
    }

    private fun chapterDir(chapterId: String): File {
        val root = offlineRootDir ?: File(System.getProperty("java.io.tmpdir"), "nuvio_manga_cache")
        val safeId = chapterId.replace(Regex("""[^a-zA-Z0-9_-]"""), "_")
        return File(root, safeId)
    }

    private fun saveReadingHistory(entries: List<MangaReadingHistoryEntry>) {
        store.putString(
            PREF_READING_HISTORY,
            json.encodeToString(ListSerializer(MangaReadingHistoryEntry.serializer()), entries),
        )
        _readingHistoryRevision.value += 1
    }

    private fun saveFavorites(items: List<MangaItem>) {
        store.putString(
            PREF_LIKED_MANGA,
            json.encodeToString(ListSerializer(MangaItem.serializer()), items),
        )
        _favoritesRevision.value += 1
    }

    private suspend fun fetchHtml(url: String): String {
        val response = httpClient.get(url) {
            header(HttpHeaders.UserAgent, DESKTOP_USER_AGENT)
            header(HttpHeaders.Accept, ACCEPT_HTML_HEADER)
            header(HttpHeaders.AcceptLanguage, "en-US,en;q=0.9")
        }
        return if (response.status.value in 200..299) response.bodyAsText() else ""
    }

    private suspend inline fun <T> suspendRunCatching(block: suspend () -> T): Result<T> =
        try {
            Result.success(block())
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }

    companion object {
        private const val PAGE_SIZE = 32
        private const val MAX_HISTORY_ENTRIES = 10
        private const val PREF_LIKED_MANGA = "liked_manga"
        private const val PREF_READING_HISTORY = "manga_reading_history"
        private const val PREF_READING_MODE = "manga_reading_mode"
        private const val PREF_READER_FIT = "manga_reader_fit"
        private const val PREF_DOWNLOADED_CHAPTERS = "manga_downloaded_chapters"

        private const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36"
        private const val ACCEPT_HTML_HEADER =
            "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"

        val popularGenres: List<String> = listOf(
            "All",
            "Action",
            "Adventure",
            "Comedy",
            "Drama",
            "Ecchi",
            "Fantasy",
            "Harem",
            "Historical",
            "Horror",
            "Isekai",
            "Martial Arts",
            "Mature",
            "Mystery",
            "Psychological",
            "Romance",
            "School Life",
            "Sci-fi",
            "Seinen",
            "Shounen",
            "Slice of Life",
            "Sports",
            "Supernatural",
            "Tragedy",
        )

        val availableTags: List<String> = listOf(
            "Action", "Adventure", "Comedy", "Cooking", "Doujinshi", "Drama",
            "Ecchi", "Fantasy", "Gender Bender", "Harem", "Historical",
            "Horror", "Isekai", "Josei", "Lolicon", "Martial Arts", "Mature",
            "Mecha", "Medical", "Music", "Mystery", "One Shot", "Psychological",
            "Romance", "School Life", "Sci-Fi", "Seinen", "Shotacon", "Shoujo",
            "Shoujo Ai", "Shounen", "Shounen Ai", "Slice of Life", "Smut",
            "Sports", "Supernatural", "Tragedy", "Yaoi", "Yuri",
        )
    }
}
