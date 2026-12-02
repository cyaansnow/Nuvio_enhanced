package com.nuvio.plus.feature.audiobooks

import com.nuvio.plus.core.database.LocalPreferencesStore
import com.nuvio.plus.core.network.HttpClientProvider
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.encodeURLParameter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URI

/**
 * Multi-source audiobook catalog scraper, chapter resolver, and local progress store.
 */
class AudiobookRepository(
    private val store: LocalPreferencesStore,
    private val httpClient: HttpClient = HttpClientProvider.client,
) {
    private val json = HttpClientProvider.json

    private val _recentBooks = MutableStateFlow<List<AudiobookHistoryEntry>>(loadRecentBooksFromStore())
    val recentBooks: StateFlow<List<AudiobookHistoryEntry>> = _recentBooks.asStateFlow()

    private val _progressRevision = MutableStateFlow(0)
    val progressRevision: StateFlow<Int> = _progressRevision.asStateFlow()

    @Volatile
    private var audionestToken: String? = null

    @Volatile
    private var audionestTokenExpiryMs: Long = 0L

    /**
     * Searches all supported audiobook sources concurrently (5s timeout per source)
     * and returns results sorted by title relevance.
     */
    suspend fun search(query: String): List<AudiobookItem> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()

        val encoded = trimmed.encodeURLParameter()
        val results = coroutineScope {
            val scrapers: List<suspend () -> List<AudiobookItem>> = listOf(
                { searchWordPress("https://bookaudiobooks.com/?s=$encoded", AudiobookSource.BOOK_AUDIO.id) },
                { searchWordPress("https://goldenaudiobooks.com/?s=$encoded", AudiobookSource.GOLDEN.id) },
                { searchWordPress("https://fulllengthaudiobooks.com/?s=$encoded", AudiobookSource.FULL_LENGTH.id) },
                { searchWordPress("https://hotaudiobooks.com/?s=$encoded", AudiobookSource.HOT.id) },
                { searchWordPress("https://audiozaic.com/?s=$encoded", AudiobookSource.AUDIOZAIC.id) },
                { searchAudioAz(encoded) },
                { searchWordPress("https://audiobooks4soul.com/?s=$encoded", AudiobookSource.AUDIOBOOKS_4_SOUL.id) },
                { searchAudionest(trimmed) },
            )
            scrapers.map { scraper ->
                async {
                    withTimeoutOrNull(SOURCE_TIMEOUT_MS) {
                        suspendRunCatching { scraper() }.getOrDefault(emptyList())
                    }.orEmpty()
                }
            }.awaitAll().flatten()
        }

        return results.sortedByDescending { item -> relevanceScore(title = item.title, query = trimmed) }
    }

    /**
     * Loads playable chapters for [book] using the appropriate source strategy.
     */
    suspend fun getChapters(book: AudiobookItem): List<AudiobookChapter> {
        return suspendRunCatching {
            when (book.source.lowercase()) {
                AudiobookSource.GOLDEN.id,
                AudiobookSource.FULL_LENGTH.id,
                AudiobookSource.HOT.id,
                AudiobookSource.BOOK_AUDIO.id,
                -> getStandardWpChapters(book.pageUrl)

                AudiobookSource.AUDIOZAIC.id -> getAudiozaicChapters(book.pageUrl)
                AudiobookSource.AUDIO_AZ.id -> getAudioAzChapters(book.pageUrl)
                AudiobookSource.AUDIOBOOKS_4_SOUL.id -> getAudiobooks4SoulChapters(book.pageUrl)
                AudiobookSource.AUDIONEST.id -> getAudionestChapters(book.bookId)
                else -> emptyList()
            }
        }.getOrDefault(emptyList())
    }

    /**
     * Persists the active chapter index and playback position for [book] and updates recent history.
     */
    fun saveProgress(book: AudiobookItem, chapterIndex: Int, positionMs: Long) {
        val now = System.currentTimeMillis()
        val safeChapter = chapterIndex.coerceAtLeast(0)
        val safePos = positionMs.coerceAtLeast(0L)

        val progressMap = loadProgressMap().toMutableMap()
        progressMap[book.id] = AudiobookProgress(
            bookId = book.id,
            chapterIndex = safeChapter,
            positionMs = safePos,
            updatedAtMs = now,
        )
        saveProgressMap(progressMap)

        val history = getRecentBooks()
            .filterNot { it.book.id == book.id }
            .toMutableList()
        history.add(
            0,
            AudiobookHistoryEntry(
                book = book,
                chapterIndex = safeChapter,
                positionMs = safePos,
                updatedAtMs = now,
            ),
        )
        saveRecentBooks(history.take(MAX_RECENT_BOOKS))
    }

    fun getProgress(bookId: String): AudiobookProgress? = loadProgressMap()[bookId]

    fun getRecentBooks(): List<AudiobookHistoryEntry> = loadRecentBooksFromStore()

    private fun loadRecentBooksFromStore(): List<AudiobookHistoryEntry> {
        val raw = store.getString(PREF_RECENT_BOOKS, "")
        if (raw.isBlank()) return emptyList()
        return runCatching {
            json.decodeFromString(ListSerializer(AudiobookHistoryEntry.serializer()), raw)
        }.getOrDefault(emptyList())
    }

    fun clearProgress(bookId: String) {
        val progressMap = loadProgressMap().toMutableMap()
        if (progressMap.remove(bookId) != null) {
            saveProgressMap(progressMap)
        }
        val filtered = getRecentBooks().filterNot { it.book.id == bookId }
        saveRecentBooks(filtered)
    }

    fun getPlaybackSpeed(): Float {
        val raw = store.getString(PREF_PLAYBACK_SPEED, "")
        return raw.toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(0.75f, 2.0f) ?: 1.0f
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.takeIf { it.isFinite() }?.coerceIn(0.75f, 2.0f) ?: 1.0f
        store.putString(PREF_PLAYBACK_SPEED, clamped.toString())
    }

    fun getBookmarks(bookId: String): List<AudiobookBookmark> =
        loadBookmarksMap()[bookId].orEmpty().sortedByDescending { it.createdAtMs }

    fun addBookmark(
        book: AudiobookItem,
        chapterIndex: Int,
        positionMs: Long,
        label: String,
    ): AudiobookBookmark {
        val bookmark = AudiobookBookmark(
            id = "bm_${java.util.UUID.randomUUID().toString().take(8)}",
            bookId = book.id,
            chapterIndex = chapterIndex.coerceAtLeast(0),
            positionMs = positionMs.coerceAtLeast(0L),
            label = label.trim().ifBlank { "Chapter ${chapterIndex + 1}" },
            createdAtMs = System.currentTimeMillis(),
        )
        val currentMap = loadBookmarksMap().toMutableMap()
        val updatedList = (listOf(bookmark) + currentMap[book.id].orEmpty()).take(40)
        currentMap[book.id] = updatedList
        saveBookmarksMap(currentMap)
        _progressRevision.value += 1
        return bookmark
    }

    fun removeBookmark(bookId: String, bookmarkId: String) {
        val currentMap = loadBookmarksMap().toMutableMap()
        val filtered = currentMap[bookId].orEmpty().filterNot { it.id == bookmarkId }
        if (filtered.isEmpty()) currentMap.remove(bookId) else currentMap[bookId] = filtered
        saveBookmarksMap(currentMap)
        _progressRevision.value += 1
    }

    suspend fun fetchBrowseShelves(): List<AudiobookBrowseShelf> = coroutineScope {
        val wpShelves = listOf(
            "Popular Audiobooks" to ("https://goldenaudiobooks.com/" to AudiobookSource.GOLDEN.id),
            "Featured Audiobooks" to ("https://bookaudiobooks.com/" to AudiobookSource.BOOK_AUDIO.id),
            "Full Length Classics" to ("https://fulllengthaudiobooks.com/" to AudiobookSource.FULL_LENGTH.id),
        )
        wpShelves.map { (shelfTitle, target) ->
            val (url, sourceId) = target
            async {
                val items = withTimeoutOrNull(SOURCE_TIMEOUT_MS) {
                    suspendRunCatching { searchWordPress(url, sourceId) }.getOrDefault(emptyList())
                }.orEmpty().distinctBy { it.pageUrl }.take(15)
                AudiobookBrowseShelf(title = shelfTitle, books = items)
            }
        }.awaitAll().filter { it.books.isNotEmpty() }
    }

    private fun loadBookmarksMap(): Map<String, List<AudiobookBookmark>> {
        val raw = store.getString(PREF_BOOKMARKS_MAP, "")
        if (raw.isBlank()) return emptyMap()
        return runCatching {
            json.decodeFromString(
                MapSerializer(String.serializer(), ListSerializer(AudiobookBookmark.serializer())),
                raw,
            )
        }.getOrDefault(emptyMap())
    }

    private fun saveBookmarksMap(map: Map<String, List<AudiobookBookmark>>) {
        store.putString(
            PREF_BOOKMARKS_MAP,
            json.encodeToString(
                MapSerializer(String.serializer(), ListSerializer(AudiobookBookmark.serializer())),
                map,
            ),
        )
    }

    private fun loadProgressMap(): Map<String, AudiobookProgress> {
        val raw = store.getString(PREF_PROGRESS_MAP, "")
        if (raw.isBlank()) return emptyMap()
        return runCatching {
            json.decodeFromString(
                MapSerializer(String.serializer(), AudiobookProgress.serializer()),
                raw,
            )
        }.getOrDefault(emptyMap())
    }

    private fun saveProgressMap(progressMap: Map<String, AudiobookProgress>) {
        store.putString(
            PREF_PROGRESS_MAP,
            json.encodeToString(
                MapSerializer(String.serializer(), AudiobookProgress.serializer()),
                progressMap,
            ),
        )
        _progressRevision.value += 1
    }

    private fun saveRecentBooks(entries: List<AudiobookHistoryEntry>) {
        _recentBooks.value = entries
        store.putString(
            PREF_RECENT_BOOKS,
            json.encodeToString(
                ListSerializer(AudiobookHistoryEntry.serializer()),
                entries,
            ),
        )
    }

    private suspend inline fun <T> suspendRunCatching(block: suspend () -> T): Result<T> =
        try {
            Result.success(block())
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }

    private suspend fun fetchHtml(url: String): String {
        val response = httpClient.get(url) {
            header(HttpHeaders.UserAgent, DESKTOP_USER_AGENT)
        }
        return if (response.status.value in 200..299) response.bodyAsText() else ""
    }

    private suspend fun searchWordPress(url: String, source: String): List<AudiobookItem> {
        val html = fetchHtml(url)
        return AudiobookHtmlParser.parseWpSearchResults(html, source)
    }

    private suspend fun searchAudioAz(encodedQuery: String): List<AudiobookItem> {
        val html = fetchHtml("https://audioaz.com/en/search?q=$encodedQuery")
        return AudiobookHtmlParser.parseAudioAzSearchResults(html)
    }

    private suspend fun searchAudionest(query: String): List<AudiobookItem> {
        val body = buildJsonObject {
            put("q", JsonPrimitive(query))
            put("limit", JsonPrimitive(30))
        }
        val response = httpClient.post("https://search.audionestapp.com/indexes/trackfiles/search") {
            header(HttpHeaders.Authorization, "Bearer $AUDIONEST_SEARCH_TOKEN")
            contentType(ContentType.Application.Json)
            setBody(body.toString())
        }
        if (response.status.value != 200) return emptyList()
        val root = json.parseToJsonElement(response.bodyAsText()) as? JsonObject ?: return emptyList()
        val hits = root["hits"] as? JsonArray ?: return emptyList()

        return hits.mapNotNull { element ->
            val hit = element as? JsonObject ?: return@mapNotNull null
            val id = hit["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            val title = hit["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (title.isBlank()) return@mapNotNull null
            val cover = hit["thumbnailUrl"]?.jsonPrimitive?.contentOrNull
                ?: hit["img_prefix"]?.jsonPrimitive?.contentOrNull
            AudiobookItem(
                id = "nest_$id",
                title = title,
                source = AudiobookSource.AUDIONEST.id,
                pageUrl = id,
                coverUrl = cover?.takeIf { it.isNotBlank() },
                bookId = id,
            )
        }
    }

    private suspend fun getStandardWpChapters(pageUrl: String): List<AudiobookChapter> {
        val html = fetchHtml(pageUrl)
        val host = runCatching { URI(pageUrl).host }.getOrNull().orEmpty()
        val headers = if (host.isNotBlank()) {
            mapOf(
                "Referer" to "https://$host/",
                "User-Agent" to SHORT_USER_AGENT,
            )
        } else {
            emptyMap()
        }
        return AudiobookHtmlParser.parseWpChapters(html, headers)
    }

    private suspend fun getAudiozaicChapters(pageUrl: String): List<AudiobookChapter> {
        val html = fetchHtml(pageUrl)
        val listenUrl = AudiobookHtmlParser.parseAudiozaicListenUrl(html) ?: return emptyList()
        val audioHtml = fetchHtml(listenUrl)
        return AudiobookHtmlParser.parseWpChapters(
            html = audioHtml,
            headers = mapOf(
                "Referer" to "https://audiozaic.com/",
                "User-Agent" to SHORT_USER_AGENT,
            ),
        )
    }

    private suspend fun getAudioAzChapters(pageUrl: String): List<AudiobookChapter> {
        val html = fetchHtml(pageUrl)
        return AudiobookHtmlParser.parseWpChapters(
            html = html,
            headers = mapOf(
                "Referer" to "https://audioaz.com/",
                "User-Agent" to SHORT_USER_AGENT,
            ),
            singleTitle = "Full Audiobook",
            multiPrefix = "Part",
        )
    }

    private suspend fun getAudiobooks4SoulChapters(pageUrl: String): List<AudiobookChapter> {
        val html = fetchHtml(pageUrl)
        val blobs = AudiobookHtmlParser.parseAudiobooks4SoulEncryptedBlobs(html)
        if (blobs.isEmpty()) return emptyList()

        val chapters = mutableListOf<AudiobookChapter>()
        var chapterNumber = 1
        val headers = mapOf(
            "Referer" to "https://audiobooks4soul.com/",
            "User-Agent" to SHORT_USER_AGENT,
        )

        for (blob in blobs) {
            val decryptUrl =
                "https://audiobooks4soul.com/wp-content/plugins/custom-story-audio/inc/security/decrypt.php?encrypted=${blob.encodeURLParameter()}"
            val response = suspendRunCatching { httpClient.get(decryptUrl) }.getOrNull() ?: continue
            if (response.status.value == 200) {
                val streamUrl = response.bodyAsText().trim()
                if (streamUrl.startsWith("http") && !streamUrl.contains("Soulful_Exploration")) {
                    chapters += AudiobookChapter(
                        title = "Chapter $chapterNumber",
                        streamUrl = streamUrl,
                        headers = headers,
                    )
                    chapterNumber++
                }
            }
        }
        return chapters
    }

    private suspend fun ensureAudionestToken(force: Boolean = false): String? {
        val now = System.currentTimeMillis()
        if (!force && audionestToken != null && now < audionestTokenExpiryMs) {
            return audionestToken
        }
        val response = suspendRunCatching {
            httpClient.post(
                "https://identitytoolkit.googleapis.com/v1/accounts:signUp?key=$AUDIONEST_FIREBASE_KEY",
            ) {
                contentType(ContentType.Application.Json)
                setBody("""{"returnSecureToken":true}""")
            }
        }.getOrNull() ?: return null

        if (response.status.value != 200) return null
        val root = suspendRunCatching { json.parseToJsonElement(response.bodyAsText()) as? JsonObject }
            .getOrNull() ?: return null
        val token = root["idToken"]?.jsonPrimitive?.contentOrNull ?: return null
        val expiresInSec = root["expiresIn"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 3600L
        audionestToken = token
        audionestTokenExpiryMs = now + ((expiresInSec - 60L).coerceAtLeast(60L) * 1_000L)
        return token
    }

    private suspend fun getAudionestChapters(bookId: String): List<AudiobookChapter> {
        var token = ensureAudionestToken() ?: return emptyList()

        val queryBody = buildJsonObject {
            put(
                "structuredQuery",
                buildJsonObject {
                    put(
                        "from",
                        JsonArray(listOf(buildJsonObject { put("collectionId", JsonPrimitive("TrackFiles")) })),
                    )
                    put(
                        "where",
                        buildJsonObject {
                            put(
                                "fieldFilter",
                                buildJsonObject {
                                    put(
                                        "field",
                                        buildJsonObject { put("fieldPath", JsonPrimitive("book_id")) },
                                    )
                                    put("op", JsonPrimitive("EQUAL"))
                                    put(
                                        "value",
                                        buildJsonObject { put("integerValue", JsonPrimitive(bookId)) },
                                    )
                                },
                            )
                        },
                    )
                    put("limit", JsonPrimitive(1))
                },
            )
        }.toString()

        suspend fun runQuery(authToken: String) = httpClient.post(
            "https://firestore.googleapis.com/v1/projects/learningfirebase-ae02f/databases/(default)/documents:runQuery",
        ) {
            header(HttpHeaders.Authorization, "Bearer $authToken")
            contentType(ContentType.Application.Json)
            setBody(queryBody)
        }

        var response = runQuery(token)
        if (response.status.value == 401 || response.status.value == 403) {
            token = ensureAudionestToken(force = true) ?: return emptyList()
            response = runQuery(token)
        }
        if (response.status.value != 200) return emptyList()

        val entries = json.parseToJsonElement(response.bodyAsText()) as? JsonArray ?: return emptyList()
        for (entryElement in entries) {
            val doc = (entryElement as? JsonObject)?.get("document") as? JsonObject ?: continue
            val values = doc["fields"]
                ?.jsonObject
                ?.get("urlLink")
                ?.jsonObject
                ?.get("arrayValue")
                ?.jsonObject
                ?.get("values")
                ?.jsonArray
                ?: continue
            val urls = values.mapNotNull { value ->
                value.jsonObject["stringValue"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            }
            if (urls.isNotEmpty()) {
                return urls.mapIndexed { index, url ->
                    AudiobookChapter(
                        title = if (urls.size == 1) "Full Audiobook" else "Chapter ${index + 1}",
                        streamUrl = url,
                    )
                }
            }
        }
        return emptyList()
    }

    private fun relevanceScore(title: String, query: String): Int {
        val normTitle = title.lowercase().trim()
        val normQuery = query.lowercase().trim()
        if (normTitle == normQuery) return 100
        var score = 0
        if (normTitle.startsWith(normQuery)) score += 50
        if (normTitle.contains(normQuery)) score += 30
        val queryTokens = normQuery.split(Regex("""\s+""")).filter { it.length > 1 }
        val matchedTokens = queryTokens.count { token -> normTitle.contains(token) }
        score += matchedTokens * 10
        return score
    }

    private companion object {
        const val SOURCE_TIMEOUT_MS = 5_000L
        const val PREF_PROGRESS_MAP = "audiobooks.progress_map"
        const val PREF_BOOKMARKS_MAP = "audiobooks.bookmarks_map"
        const val PREF_RECENT_BOOKS = "audiobooks.recent_books"
        const val PREF_PLAYBACK_SPEED = "audiobooks.playback_speed"
        const val MAX_RECENT_BOOKS = 20
        const val AUDIONEST_SEARCH_TOKEN = "MWJiNWM0MjA2N2ZkM2RiMDNhNWFmNGNk"
        const val AUDIONEST_FIREBASE_KEY = "AIzaSyAG-z_yl0_55NEYTEKGoVJyixtHG-FhnfA"
        const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
        const val SHORT_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36"
    }
}
