package com.nuvio.app.e2e

import androidx.navigation3.runtime.NavKey
import com.nuvio.app.AppScreenTab
import com.nuvio.app.core.build.AppFeaturePolicy
import com.nuvio.app.core.storage.LocalAccountDataCleaner
import com.nuvio.app.core.storage.ProfileScopedKey
import com.nuvio.app.disposeRouteResources
import com.nuvio.app.features.anilist.AniListAuthPersistence
import com.nuvio.app.features.anilist.AniListAuthStore
import com.nuvio.app.features.anime.AniListBrowseMedia
import com.nuvio.app.features.anime.AnimeIdBridge
import com.nuvio.app.features.audio.AudioContentKind
import com.nuvio.app.features.audio.AudioFocusCoordinator
import com.nuvio.app.features.audio.AudioOwner
import com.nuvio.app.features.audio.AudioPlaybackEngine
import com.nuvio.app.features.audio.AudioPlaybackSnapshot
import com.nuvio.app.features.audio.AudioTrackRequest
import com.nuvio.app.features.reading.BuiltInReadingSource
import com.nuvio.app.features.reading.ReadingChapter
import com.nuvio.app.features.reading.ReadingContent
import com.nuvio.app.features.reading.ReadingFilter
import com.nuvio.app.features.reading.ReadingItem
import com.nuvio.app.features.reading.ReadingMediaType
import com.nuvio.app.features.reading.ReadingPreferences
import com.nuvio.app.features.reading.ReadingRepository
import com.nuvio.app.features.reading.ReadingUiState
import com.nuvio.app.navigation.AnimeBrowseRoute
import com.nuvio.app.navigation.AppRoute
import com.nuvio.app.navigation.AudiobookDetailRoute
import com.nuvio.app.navigation.AudiobookPlayerRoute
import com.nuvio.app.navigation.AudiobooksHomeRoute
import com.nuvio.app.navigation.BookReaderRoute
import com.nuvio.app.navigation.DetailRoute
import com.nuvio.app.navigation.MangaReaderRoute
import com.nuvio.app.navigation.MusicAlbumRoute
import com.nuvio.app.navigation.MusicArtistRoute
import com.nuvio.app.navigation.MusicHomeRoute
import com.nuvio.app.navigation.MusicPlayerRoute
import com.nuvio.app.navigation.MusicPlaylistRoute
import com.nuvio.app.navigation.PlayerRoute
import com.nuvio.app.navigation.ReadingDetailRoute
import com.nuvio.app.navigationSavedStateConfiguration
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.content.TextContent
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.PolymorphicSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull

// ---------------------------------------------------------------------------
// 1. HTTP Mock & Recording (Ktor MockEngine)
// ---------------------------------------------------------------------------

internal data class RecordedHttpRequest(
    val method: String,
    val url: String,
    val host: String,
    val path: String,
    val headers: Map<String, String>,
    val bodyText: String,
)

internal data class MockHttpResponse(
    val statusCode: Int = 200,
    val body: String = "",
    val headers: Map<String, String> = emptyMap(),
)

internal class E2eMockHttp {
    private class QueuedRule(
        val predicate: (RecordedHttpRequest) -> Boolean,
        val queue: ArrayDeque<MockHttpResponse>,
    )

    private class StaticRule(
        val predicate: (RecordedHttpRequest) -> Boolean,
        val handler: (RecordedHttpRequest) -> MockHttpResponse,
    )

    private val lock = SynchronizedObject()
    private val queuedRules = mutableListOf<QueuedRule>()
    private val staticRules = mutableListOf<StaticRule>()

    val requests: MutableList<RecordedHttpRequest> = mutableListOf()

    val client: HttpClient = HttpClient(
        MockEngine { request ->
            val recorded = request.toRecordedHttpRequest()
            val reply = synchronized(lock) {
                requests += recorded
                resolveResponseLocked(recorded)
            }
            val effectiveHeaders = buildMap {
                reply.headers.forEach { (k, v) -> put(k, v) }
                val hasContentType = keys.any { it.equals(HttpHeaders.ContentType, ignoreCase = true) }
                if (!hasContentType) {
                    put(HttpHeaders.ContentType, "application/json")
                }
            }
            respond(
                content = reply.body,
                status = HttpStatusCode.fromValue(reply.statusCode),
                headers = Headers.build {
                    effectiveHeaders.forEach { (k, v) -> append(k, v) }
                },
            )
        },
    ) {
        expectSuccess = false
        followRedirects = false
    }

    fun enqueue(predicate: (RecordedHttpRequest) -> Boolean, vararg responses: MockHttpResponse) {
        if (responses.isEmpty()) return
        synchronized(lock) {
            queuedRules += QueuedRule(predicate, ArrayDeque(responses.toList()))
        }
    }

    fun onRequest(predicate: (RecordedHttpRequest) -> Boolean, handler: (RecordedHttpRequest) -> MockHttpResponse) {
        synchronized(lock) {
            staticRules += StaticRule(predicate, handler)
        }
    }

    fun onHost(
        hostSubstring: String,
        statusCode: Int = 200,
        body: String,
        headers: Map<String, String> = emptyMap(),
    ) {
        onRequest({ req -> req.host.contains(hostSubstring, ignoreCase = true) }) {
            MockHttpResponse(statusCode = statusCode, body = body, headers = headers)
        }
    }

    fun onPathContains(
        pathSubstring: String,
        statusCode: Int = 200,
        body: String,
        headers: Map<String, String> = emptyMap(),
    ) {
        onRequest({ req ->
            req.path.contains(pathSubstring, ignoreCase = true) ||
                req.url.contains(pathSubstring, ignoreCase = true)
        }) {
            MockHttpResponse(statusCode = statusCode, body = body, headers = headers)
        }
    }

    fun requestsForHost(hostSubstring: String): List<RecordedHttpRequest> =
        synchronized(lock) {
            requests.filter { it.host.contains(hostSubstring, ignoreCase = true) }
        }

    fun requestsForPath(pathSubstring: String): List<RecordedHttpRequest> =
        synchronized(lock) {
            requests.filter {
                it.path.contains(pathSubstring, ignoreCase = true) ||
                    it.url.contains(pathSubstring, ignoreCase = true)
            }
        }

    fun reset() {
        synchronized(lock) {
            requests.clear()
            queuedRules.clear()
            staticRules.clear()
        }
    }

    private fun resolveResponseLocked(recorded: RecordedHttpRequest): MockHttpResponse {
        val queued = queuedRules.firstOrNull { it.queue.isNotEmpty() && it.predicate(recorded) }
        if (queued != null) {
            return queued.queue.removeFirst()
        }
        for (i in staticRules.lastIndex downTo 0) {
            val rule = staticRules[i]
            if (rule.predicate(recorded)) {
                return rule.handler(recorded)
            }
        }
        return MockHttpResponse(
            statusCode = 404,
            body = """{"error":"Unmatched mock request","method":"${recorded.method}","url":"${recorded.url}"}""",
        )
    }

    private fun HttpRequestData.toRecordedHttpRequest(): RecordedHttpRequest {
        val headerMap = buildMap {
            headers.forEach { name, values ->
                put(name, values.joinToString(", "))
            }
            val contentType = body.contentType?.toString()
            if (contentType != null && keys.none { it.equals(HttpHeaders.ContentType, ignoreCase = true) }) {
                put(HttpHeaders.ContentType, contentType)
            }
        }
        return RecordedHttpRequest(
            method = method.value,
            url = url.toString(),
            host = url.host,
            path = url.encodedPath,
            headers = headerMap,
            bodyText = extractBodyText(body),
        )
    }

    private fun extractBodyText(body: OutgoingContent): String = when (body) {
        is TextContent -> body.text
        is OutgoingContent.ByteArrayContent -> body.bytes().decodeToString()
        is OutgoingContent.NoContent -> ""
        else -> ""
    }
}

// ---------------------------------------------------------------------------
// 2. Virtual Clock & Delay Control
// ---------------------------------------------------------------------------

internal class FakeClock(initialMs: Long = 1_700_000_000_000L) {
    private val lock = SynchronizedObject()

    var nowMs: Long = initialMs
    val recordedDelaysMs: MutableList<Long> = mutableListOf()

    fun now(): Long = synchronized(lock) { nowMs }

    fun advanceBy(ms: Long) {
        synchronized(lock) {
            nowMs += ms
        }
    }

    suspend fun delay(ms: Long) {
        synchronized(lock) {
            recordedDelaysMs += ms
            nowMs += ms
        }
    }

    fun reset(initialMs: Long = 1_700_000_000_000L) {
        synchronized(lock) {
            nowMs = initialMs
            recordedDelaysMs.clear()
        }
    }
}

// ---------------------------------------------------------------------------
// 3. In-Memory Key-Value Storage
// ---------------------------------------------------------------------------

internal class InMemoryStorageDriver {
    private val lock = SynchronizedObject()
    private val store = linkedMapOf<String, String>()

    fun putString(key: String, value: String) {
        synchronized(lock) {
            store[key] = value
        }
    }

    fun getString(key: String): String? = synchronized(lock) { store[key] }

    fun remove(key: String) {
        synchronized(lock) {
            store.remove(key)
        }
    }

    fun clearAll() {
        synchronized(lock) {
            store.clear()
        }
    }

    fun keys(): Set<String> = synchronized(lock) { store.keys.toSet() }

    fun snapshot(): Map<String, String> = synchronized(lock) { store.toMap() }

    fun restore(snapshot: Map<String, String>) {
        synchronized(lock) {
            store.clear()
            store.putAll(snapshot)
        }
    }

    fun putProfileString(baseKey: String, profileId: Int, value: String) {
        putString(ProfileScopedKey.of(baseKey, profileId), value)
    }

    fun getProfileString(baseKey: String, profileId: Int): String? =
        getString(ProfileScopedKey.of(baseKey, profileId))
}

internal class InMemoryAniListAuthPersistence : AniListAuthPersistence {
    private val lock = SynchronizedObject()
    private val byProfile = linkedMapOf<Int, String>()

    override fun read(profileId: Int): String? = synchronized(lock) { byProfile[profileId] }

    override fun write(profileId: Int, value: String?) {
        synchronized(lock) {
            if (value == null) byProfile.remove(profileId) else byProfile[profileId] = value
        }
    }

    override fun clear() {
        synchronized(lock) { byProfile.clear() }
    }
}

// ---------------------------------------------------------------------------
// 4. Focus Recorder, Audio Helpers & Navigation Serialization Helpers
// ---------------------------------------------------------------------------

internal class FocusLossRecorder {
    private val lock = SynchronizedObject()
    val events: MutableList<String> = mutableListOf()

    fun callback(tag: String): () -> Unit = {
        synchronized(lock) {
            events += tag
        }
    }

    fun snapshot(): List<String> = synchronized(lock) { events.toList() }

    fun reset() {
        synchronized(lock) {
            events.clear()
        }
    }
}

internal object AudioTestHelper {
    fun resetAudioState() {
        AudioPlaybackEngine.stop(AudioOwner.MUSIC)
        AudioPlaybackEngine.stop(AudioOwner.AUDIOBOOK)
        AudioFocusCoordinator.release(AudioOwner.MUSIC)
        AudioFocusCoordinator.release(AudioOwner.AUDIOBOOK)
    }

    fun sampleMusicTrackRequest(
        id: String = "track_vid_1",
        title: String = "Midnight City",
        artist: String = "M83",
        album: String = "Hurry Up, We're Dreaming",
        streamUrl: String = "https://cdn.youtube.test/audio/vid_1.m4a",
        startPositionMs: Long = 0L,
        playbackSpeed: Float = 1.0f,
    ): AudioTrackRequest = AudioTrackRequest(
        id = id,
        title = title,
        artistOrAuthor = artist,
        albumOrBook = album,
        artworkUrl = "https://img.youtube.test/vi/$id/hqdefault.jpg",
        streamUrl = streamUrl,
        headers = emptyMap(),
        startPositionMs = startPositionMs,
        playbackSpeed = playbackSpeed,
        contentType = AudioContentKind.MUSIC,
    )

    fun sampleAudiobookTrackRequest(
        id: String = "ab_ch_1",
        title: String = "Chapter 1: Caladan",
        author: String = "Frank Herbert",
        bookTitle: String = "Dune",
        streamUrl: String = "https://cdn.audiobook.test/dune/ch1.mp3",
        headers: Map<String, String> = mapOf("Referer" to "https://goldenaudiobooks.net/"),
        startPositionMs: Long = 0L,
        playbackSpeed: Float = 1.0f,
    ): AudioTrackRequest = AudioTrackRequest(
        id = id,
        title = title,
        artistOrAuthor = author,
        albumOrBook = bookTitle,
        artworkUrl = "https://img.audiobook.test/dune.jpg",
        streamUrl = streamUrl,
        headers = headers,
        startPositionMs = startPositionMs,
        playbackSpeed = playbackSpeed,
        contentType = AudioContentKind.AUDIOBOOK,
    )
}

@OptIn(ExperimentalSerializationApi::class)
internal fun <T : AppRoute> assertNavKeyRoundTrip(
    route: T,
    serializerNameHint: String? = null,
): AppRoute {
    val module = navigationSavedStateConfiguration.serializersModule
    val serializer = module.getPolymorphic(NavKey::class, route)
    assertNotNull(
        serializer,
        "Route ${serializerNameHint ?: route::class.simpleName ?: route} is not registered in navigationSavedStateConfiguration",
    )
    val json = Json {
        serializersModule = module
        encodeDefaults = true
        ignoreUnknownKeys = true
    }
    val polymorphicSerializer = PolymorphicSerializer(NavKey::class)
    val encoded = json.encodeToString(polymorphicSerializer, route)
    val decoded = json.decodeFromString(polymorphicSerializer, encoded)
    val decodedRoute = assertIs<AppRoute>(decoded)
    assertEquals(route, decodedRoute, "NavKey round-trip mismatch for ${serializerNameHint ?: route}")
    return decodedRoute
}

@OptIn(ExperimentalSerializationApi::class)
internal fun assertNavBackstackRoundTrip(routes: List<AppRoute>): List<AppRoute> {
    val module = navigationSavedStateConfiguration.serializersModule
    val json = Json {
        serializersModule = module
        encodeDefaults = true
        ignoreUnknownKeys = true
    }
    val listSerializer = ListSerializer(PolymorphicSerializer(NavKey::class))
    val encoded = json.encodeToString(listSerializer, routes)
    val decoded = json.decodeFromString(listSerializer, encoded)
    val decodedRoutes = decoded.map { assertIs<AppRoute>(it) }
    assertEquals(routes, decodedRoutes, "Nav backstack round-trip mismatch")
    return decodedRoutes
}

internal fun invokeDisposeRouteResources(route: AppRoute) {
    disposeRouteResources(route)
}

internal suspend fun resolveContractedAnimeDetailRoute(media: AniListBrowseMedia): DetailRoute {
    val target = AnimeIdBridge.resolveDetailTarget(media)
    return DetailRoute(
        type = target.type,
        id = target.id,
        title = target.title,
        initialSeasonNumber = target.initialSeasonNumber,
    )
}

// ---------------------------------------------------------------------------
// 5. Opaque-Box Domain Models & Ports
// ---------------------------------------------------------------------------

internal interface AudioCorePort {
    val focusOwner: StateFlow<AudioOwner>
    val playbackState: StateFlow<AudioPlaybackSnapshot>
    fun claimFocus(owner: AudioOwner, onFocusLost: () -> Unit)
    fun releaseFocus(owner: AudioOwner)
    suspend fun play(owner: AudioOwner, request: AudioTrackRequest)
    fun pause()
    fun resume()
    fun seekTo(positionMs: Long)
    fun setPlaybackSpeed(speed: Float)
    fun stop(owner: AudioOwner)
    fun reset()
}

internal object ContractedAudioCorePort : AudioCorePort {
    override val focusOwner: StateFlow<AudioOwner>
        get() = AudioFocusCoordinator.activeOwner

    override val playbackState: StateFlow<AudioPlaybackSnapshot>
        get() = AudioPlaybackEngine.state

    override fun claimFocus(owner: AudioOwner, onFocusLost: () -> Unit) {
        AudioFocusCoordinator.claim(owner, onFocusLost)
    }

    override fun releaseFocus(owner: AudioOwner) {
        AudioFocusCoordinator.release(owner)
    }

    override suspend fun play(owner: AudioOwner, request: AudioTrackRequest) {
        AudioPlaybackEngine.play(owner, request)
    }

    override fun pause() = AudioPlaybackEngine.pause()

    override fun resume() = AudioPlaybackEngine.resume()

    override fun seekTo(positionMs: Long) = AudioPlaybackEngine.seekTo(positionMs)

    override fun setPlaybackSpeed(speed: Float) = AudioPlaybackEngine.setPlaybackSpeed(speed)

    override fun stop(owner: AudioOwner) = AudioPlaybackEngine.stop(owner)

    override fun reset() = AudioTestHelper.resetAudioState()
}

// --- Music Browse & Search ---

internal data class E2eMusicTrack(
    val videoId: String,
    val title: String,
    val artist: String,
    val artistId: String? = null,
    val album: String? = null,
    val albumId: String? = null,
    val durationSec: Int? = null,
    val thumbnailUrl: String? = null,
)

internal data class E2eMusicShelfItem(
    val id: String,
    val title: String,
    val subtitle: String? = null,
    val itemType: String,
    val thumbnailUrl: String? = null,
    val browseId: String? = null,
    val videoId: String? = null,
)

internal data class E2eMusicShelf(
    val title: String,
    val items: List<E2eMusicShelfItem>,
)

internal data class E2eMusicHomeFeed(
    val shelves: List<E2eMusicShelf>,
    val continuation: String? = null,
)

internal data class E2eMusicSearchResult(
    val filter: String,
    val tracks: List<E2eMusicTrack> = emptyList(),
    val albums: List<E2eMusicShelfItem> = emptyList(),
    val artists: List<E2eMusicShelfItem> = emptyList(),
    val playlists: List<E2eMusicShelfItem> = emptyList(),
    val continuation: String? = null,
)

internal data class E2eMusicArtistDetail(
    val browseId: String,
    val name: String,
    val thumbnailUrl: String? = null,
    val topSongs: List<E2eMusicTrack> = emptyList(),
    val albums: List<E2eMusicShelfItem> = emptyList(),
)

internal data class E2eMusicAlbumDetail(
    val browseId: String,
    val title: String,
    val artist: String? = null,
    val year: String? = null,
    val thumbnailUrl: String? = null,
    val tracks: List<E2eMusicTrack> = emptyList(),
)

internal data class E2eMusicPlaylistDetail(
    val browseId: String,
    val title: String,
    val author: String? = null,
    val thumbnailUrl: String? = null,
    val tracks: List<E2eMusicTrack> = emptyList(),
)

internal interface MusicBrowsePort {
    suspend fun fetchHome(continuation: String? = null): Result<E2eMusicHomeFeed>
    suspend fun fetchMoodsAndGenres(): Result<List<E2eMusicShelf>>
    suspend fun fetchCharts(): Result<List<E2eMusicShelf>>
    suspend fun fetchNewReleases(): Result<List<E2eMusicShelf>>
    suspend fun search(query: String, filter: String = "ALL"): Result<E2eMusicSearchResult>
    suspend fun fetchSuggestions(query: String): Result<List<String>>
    suspend fun fetchArtist(browseId: String): Result<E2eMusicArtistDetail>
    suspend fun fetchAlbum(browseId: String): Result<E2eMusicAlbumDetail>
    suspend fun fetchPlaylist(browseId: String): Result<E2eMusicPlaylistDetail>
    suspend fun fetchRadio(videoId: String): Result<List<E2eMusicTrack>>
}

// --- YouTube Stream Resolution ---

internal data class E2eResolvedAudioStream(
    val videoId: String,
    val url: String,
    val mimeType: String,
    val bitrateBps: Long,
    val hasNParam: Boolean = false,
    val sourceClient: String,
    val headers: Map<String, String> = emptyMap(),
    val expiresAtMs: Long? = null,
)

internal interface YoutubeResolverPort {
    suspend fun resolveAudioStream(
        videoId: String?,
        title: String? = null,
        artist: String? = null,
    ): Result<E2eResolvedAudioStream>

    fun isInCooldown(): Boolean
    fun cooldownRemainingMs(): Long
}

// --- Lyrics ---

internal data class E2eLyricLine(
    val timestampMs: Long,
    val text: String,
)

internal data class E2eLyricsResult(
    val trackName: String,
    val artistName: String,
    val syncedLines: List<E2eLyricLine> = emptyList(),
    val plainLyrics: String? = null,
    val instrumental: Boolean = false,
    val source: String = "LRCLIB",
)

internal interface LyricsPort {
    suspend fun fetchLyrics(
        title: String,
        artist: String,
        album: String? = null,
        durationSec: Int? = null,
    ): Result<E2eLyricsResult>

    fun parseLrc(lrc: String): List<E2eLyricLine>
    fun activeLineIndex(
        lines: List<E2eLyricLine>,
        positionMs: Long,
        leadOffsetMs: Long = 250L,
    ): Int
}

// --- Music Session & Library ---

internal data class E2eMusicPlaylist(
    val name: String,
    val tracks: List<E2eMusicTrack>,
)

internal data class E2eMusicSessionState(
    val queue: List<E2eMusicTrack> = emptyList(),
    val originalQueue: List<E2eMusicTrack> = emptyList(),
    val currentIndex: Int = -1,
    val currentTrack: E2eMusicTrack? = null,
    val shuffleEnabled: Boolean = false,
    val repeatMode: String = "OFF",
    val preResolvedNextVideoId: String? = null,
    val preResolvedNextUrl: String? = null,
    val retryCount: Int = 0,
    val likedTrackIds: Set<String> = emptySet(),
    val playlists: List<E2eMusicPlaylist> = emptyList(),
    val savedAlbumIds: Set<String> = emptySet(),
    val savedArtistIds: Set<String> = emptySet(),
    val history: List<E2eMusicTrack> = emptyList(),
    val isPlaying: Boolean = false,
    val errorMessage: String? = null,
)

internal interface MusicSessionPort {
    suspend fun setQueue(tracks: List<E2eMusicTrack>, startIndex: Int = 0)
    suspend fun next()
    suspend fun previous()
    suspend fun jumpTo(index: Int)
    fun removeAt(index: Int)
    fun toggleShuffle()
    fun setRepeatMode(mode: String)
    suspend fun onPlaybackProgress(positionMs: Long, durationMs: Long)
    suspend fun onTrackCompleted()
    suspend fun onStreamDropRetry(): Result<E2eResolvedAudioStream>
    fun toggleLike(trackId: String)
    fun createPlaylist(name: String)
    fun addToPlaylist(name: String, track: E2eMusicTrack)
    fun saveAlbum(albumId: String)
    fun saveArtist(artistId: String)
    fun simulateColdRestart()
    fun state(): E2eMusicSessionState
}

// --- Audiobook Search & Scoring ---

internal data class E2eAudiobookItem(
    val uuid: String,
    val source: String,
    val title: String,
    val author: String? = null,
    val pageUrl: String,
    val coverUrl: String? = null,
    val durationLabel: String? = null,
    val relevanceScore: Double = 0.0,
)

internal data class E2eAudiobookChapter(
    val index: Int,
    val title: String,
    val streamUrl: String,
    val headers: Map<String, String> = emptyMap(),
    val durationMs: Long = 0L,
)

internal data class E2eAudiobookSearchReport(
    val results: List<E2eAudiobookItem>,
    val succeededSources: Set<String>,
    val failedSources: Map<String, String> = emptyMap(),
)

internal interface AudiobookSearchPort {
    suspend fun searchAll(query: String): E2eAudiobookSearchReport
    suspend fun fetchChapters(book: E2eAudiobookItem): Result<List<E2eAudiobookChapter>>
    fun scoreResults(query: String, items: List<E2eAudiobookItem>): List<E2eAudiobookItem>
}

// --- Audiobook Session & Resume ---

internal data class E2eAudiobookRecent(
    val bookId: String,
    val source: String,
    val title: String,
    val author: String? = null,
    val pageUrl: String,
    val coverUrl: String? = null,
    val chapterIndex: Int,
    val positionMs: Long,
    val updatedAtMs: Long,
)

internal data class E2eAudiobookSessionState(
    val currentBook: E2eAudiobookItem? = null,
    val chapters: List<E2eAudiobookChapter> = emptyList(),
    val currentChapterIndex: Int = 0,
    val positionMs: Long = 0L,
    val playbackSpeed: Float = 1.0f,
    val isPlaying: Boolean = false,
    val isParked: Boolean = false,
    val sleepTimerRemainingMs: Long? = null,
    val sleepAtEndOfChapter: Boolean = false,
    val recents: List<E2eAudiobookRecent> = emptyList(),
)

internal interface AudiobookSessionPort {
    suspend fun openBook(
        book: E2eAudiobookItem,
        chapters: List<E2eAudiobookChapter>,
        startChapterIndex: Int = 0,
        startPositionMs: Long = 0L,
    )

    suspend fun switchChapter(index: Int)
    fun skipBy(deltaMs: Long)
    fun setSpeed(speed: Float)
    fun setSleepTimerMinutes(minutes: Int)
    fun setEndOfChapterSleepTimer()
    fun cancelSleepTimer()
    suspend fun onChapterCompleted()
    fun simulateFocusLost(atPositionMs: Long)
    fun continueListening(): List<E2eAudiobookRecent>
    suspend fun resumeRecent(bookId: String): Boolean
    fun simulateColdRestart()
    fun state(): E2eAudiobookSessionState
}

// --- Anime Browse & ID Bridge ---

internal data class E2eAnimeFilter(
    val season: String? = null,
    val seasonYear: Int? = null,
    val yearGreater: Int? = null,
    val yearLesser: Int? = null,
    val formats: Set<String> = emptySet(),
    val statuses: Set<String> = emptySet(),
    val genresIn: Set<String> = emptySet(),
    val genresNotIn: Set<String> = emptySet(),
    val tagsIn: Set<String> = emptySet(),
    val tagsNotIn: Set<String> = emptySet(),
    val minTagRank: Int? = null,
    val sort: String = "POPULARITY_DESC",
    val search: String? = null,
    val licensedBy: Set<String> = emptySet(),
    val countryOfOrigin: String? = null,
    val source: String? = null,
    val episodesGreater: Int? = null,
    val episodesLesser: Int? = null,
    val durationGreater: Int? = null,
    val durationLesser: Int? = null,
    val scoreGreater: Int? = null,
    val scoreLesser: Int? = null,
    val isLicensed: Boolean? = null,
    val allowAdult: Boolean = false,
)

internal data class E2eAnimeMedia(
    val id: Int,
    val idMal: Int? = null,
    val titleRomaji: String,
    val titleEnglish: String? = null,
    val format: String? = null,
    val status: String? = null,
    val season: String? = null,
    val seasonYear: Int? = null,
    val episodes: Int? = null,
    val averageScore: Int? = null,
    val genres: List<String> = emptyList(),
    val isAdult: Boolean = false,
    val coverUrl: String? = null,
)

internal data class E2eAnimeBrowseState(
    val items: List<E2eAnimeMedia> = emptyList(),
    val currentPage: Int = 1,
    val hasNextPage: Boolean = false,
    val isLoading: Boolean = false,
    val searchInput: String = "",
    val effectiveFilter: E2eAnimeFilter = E2eAnimeFilter(),
    val allowAdult: Boolean = false,
    val genres: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val streamingSites: List<String> = emptyList(),
    val errorMessage: String? = null,
)

internal data class E2eDetailTarget(
    val type: String,
    val id: String,
    val title: String,
    val initialSeasonNumber: Int? = null,
)

internal interface AnimeBrowsePort {
    suspend fun fetchGenres(): Result<List<String>>
    suspend fun fetchTags(): Result<List<String>>
    suspend fun fetchStreamingSites(): Result<List<String>>
    suspend fun browse(filter: E2eAnimeFilter, page: Int = 1): Result<E2eAnimeBrowseState>
    suspend fun onSearchInput(query: String)
    fun toggleAdultGate(enabled: Boolean)
    suspend fun loadNextPage(): Result<E2eAnimeBrowseState>
    fun state(): E2eAnimeBrowseState
}

internal interface AnimeBridgePort {
    suspend fun resolveDetailTarget(media: E2eAnimeMedia): Result<E2eDetailTarget>
}

// --- Reading (Bound Directly to Contracted ReadingRepository + BuiltInReadingSource) ---

internal interface ReadingPort {
    fun initialize()
    fun refreshCatalogs()
    fun setFilter(filter: ReadingFilter)
    fun search(query: String)
    suspend fun loadChapters(item: ReadingItem): Result<List<ReadingChapter>>
    suspend fun loadContent(item: ReadingItem, chapterId: String): Result<ReadingContent>
    fun toggleBookmark(item: ReadingItem)
    fun saveProgress(
        itemId: String,
        chapterId: String,
        pageIndex: Int,
        totalPages: Int,
        scrollFraction: Float = 0f,
    )
    fun saveProgress(
        item: ReadingItem,
        chapterId: String,
        chapterTitle: String,
        chapterIndex: Int,
        pageIndex: Int,
        totalPages: Int,
        scrollFraction: Float = 0f,
    )
    fun importLocal(fileName: String, bytes: ByteArray): Result<ReadingItem>
    fun updatePreferences(prefs: ReadingPreferences)
    fun onProfileChanged()
    fun uiState(): ReadingUiState
    fun weebCentralSource(): BuiltInReadingSource
    fun gutendexSource(): BuiltInReadingSource
}

internal class ContractedReadingPort(
    private val env: E2eEnvironment,
) : ReadingPort {
    override fun initialize() = ReadingRepository.initialize()

    override fun refreshCatalogs() = ReadingRepository.refreshCatalogs()

    override fun setFilter(filter: ReadingFilter) = ReadingRepository.setFilter(filter)

    override fun search(query: String) = ReadingRepository.search(query)

    override suspend fun loadChapters(item: ReadingItem): Result<List<ReadingChapter>> =
        ReadingRepository.loadChapters(item)

    override suspend fun loadContent(item: ReadingItem, chapterId: String): Result<ReadingContent> =
        ReadingRepository.loadContent(item, chapterId)

    override fun toggleBookmark(item: ReadingItem) = ReadingRepository.toggleBookmark(item)

    override fun saveProgress(
        itemId: String,
        chapterId: String,
        pageIndex: Int,
        totalPages: Int,
        scrollFraction: Float,
    ) {
        val item = ReadingRepository.getItem(itemId) ?: ReadingItem(
            id = itemId,
            title = itemId,
            mediaType = if (itemId.startsWith("gutendex:")) ReadingMediaType.BOOK else ReadingMediaType.MANGA,
        )
        ReadingRepository.saveProgress(
            item = item,
            chapterId = chapterId,
            chapterTitle = chapterId,
            chapterIndex = 0,
            pageIndex = pageIndex,
            totalPages = totalPages,
            scrollFraction = scrollFraction,
        )
    }

    override fun saveProgress(
        item: ReadingItem,
        chapterId: String,
        chapterTitle: String,
        chapterIndex: Int,
        pageIndex: Int,
        totalPages: Int,
        scrollFraction: Float,
    ) {
        ReadingRepository.saveProgress(
            item = item,
            chapterId = chapterId,
            chapterTitle = chapterTitle,
            chapterIndex = chapterIndex,
            pageIndex = pageIndex,
            totalPages = totalPages,
            scrollFraction = scrollFraction,
        )
    }

    override fun importLocal(fileName: String, bytes: ByteArray): Result<ReadingItem> =
        ReadingRepository.importLocalFile(fileName, bytes)

    override fun updatePreferences(prefs: ReadingPreferences) {
        ReadingRepository.updatePreferences { prefs }
    }

    override fun onProfileChanged() = ReadingRepository.onProfileChanged()

    override fun uiState(): ReadingUiState = ReadingRepository.uiState.value

    override fun weebCentralSource(): BuiltInReadingSource =
        E2eProductionBindings.bindWeebCentralSource(env)

    override fun gutendexSource(): BuiltInReadingSource =
        E2eProductionBindings.bindGutendexSource(env)
}

// --- Shell & Storage ---

internal interface ShellPort {
    fun allContractedNewRoutes(): List<AppRoute>
    suspend fun wipeAccountData(accountUserId: String? = null)
    fun rootTabs(): List<AppScreenTab>
    fun isPluginsEnabled(): Boolean
    fun isAniListAuthUntouched(expectedAccessToken: String?, authStore: AniListAuthStore): Boolean
    fun isVideoPlayerUntouched(): Boolean
}

internal class ContractedShellPort : ShellPort {
    override fun allContractedNewRoutes(): List<AppRoute> = listOf(
        MusicHomeRoute,
        MusicArtistRoute(browseId = "UC_artist_1", title = "M83"),
        MusicAlbumRoute(browseId = "MPREb_album_1", title = "Hurry Up, We're Dreaming"),
        MusicPlaylistRoute(browseId = "VL_playlist_1", title = "Late Night Synth"),
        MusicPlayerRoute,
        AudiobooksHomeRoute,
        AudiobookDetailRoute(
            uuid = "ab_gold_1",
            source = "goldenaudiobooks",
            title = "Dune",
            pageUrl = "https://goldenaudiobooks.net/dune",
            coverUrl = "https://img.audiobook.test/dune.jpg",
            author = "Frank Herbert",
        ),
        AudiobookPlayerRoute,
        AnimeBrowseRoute,
        DetailRoute(
            type = "series",
            id = "kitsu:7442",
            title = "Attack on Titan",
            initialSeasonNumber = 1,
        ),
        ReadingDetailRoute(
            itemId = "weebcentral:01J76XY1",
            mediaType = "manga",
            scraperId = "builtin:weebcentral",
            title = "Solo Leveling",
        ),
        MangaReaderRoute(
            itemId = "weebcentral:01J76XY1",
            chapterId = "ch_01",
            scraperId = "builtin:weebcentral",
            title = "Chapter 1",
        ),
        BookReaderRoute(
            itemId = "gutendex:1342",
            chapterId = "ch_01",
            scraperId = "builtin:gutendex",
            title = "Pride and Prejudice",
        ),
        PlayerRoute(launchId = 1001L, title = "Sample Video"),
    )

    override suspend fun wipeAccountData(accountUserId: String?) {
        LocalAccountDataCleaner.wipe(accountUserId)
    }

    override fun rootTabs(): List<AppScreenTab> = AppScreenTab.entries

    override fun isPluginsEnabled(): Boolean = AppFeaturePolicy.pluginsEnabled

    override fun isAniListAuthUntouched(
        expectedAccessToken: String?,
        authStore: AniListAuthStore,
    ): Boolean = authStore.accessToken() == expectedAccessToken

    override fun isVideoPlayerUntouched(): Boolean {
        val tabs = AppScreenTab.entries.map { it.name }
        val expectedTabs = listOf("Home", "Search", "Library", "Read", "LiveTv", "Settings")
        val playerRoute = PlayerRoute(launchId = 1L, title = "Verify")
        return tabs == expectedTabs && playerRoute.hidesNavigationBar
    }
}

// ---------------------------------------------------------------------------
// 6. Production Bindings & Test Hooks (M7 Wiring Point — Zero Fake Stubs)
// ---------------------------------------------------------------------------

internal data class E2eTestHooks(
    val audioCore: ((E2eEnvironment) -> AudioCorePort)? = null,
    val musicBrowse: ((E2eEnvironment) -> MusicBrowsePort)? = null,
    val youtubeResolver: ((E2eEnvironment) -> YoutubeResolverPort)? = null,
    val lyrics: ((E2eEnvironment) -> LyricsPort)? = null,
    val musicSession: ((E2eEnvironment) -> MusicSessionPort)? = null,
    val audiobookSearch: ((E2eEnvironment) -> AudiobookSearchPort)? = null,
    val audiobookSession: ((E2eEnvironment) -> AudiobookSessionPort)? = null,
    val animeBrowse: ((E2eEnvironment) -> AnimeBrowsePort)? = null,
    val animeBridge: ((E2eEnvironment) -> AnimeBridgePort)? = null,
    val reading: ((E2eEnvironment) -> ReadingPort)? = null,
    val weebCentralSource: ((E2eEnvironment) -> BuiltInReadingSource)? = null,
    val gutendexSource: ((E2eEnvironment) -> BuiltInReadingSource)? = null,
    val shell: ((E2eEnvironment) -> ShellPort)? = null,
)

internal object E2eProductionBindings {
    var hooks: E2eTestHooks = E2eTestHooks()

    fun resetHooks() {
        hooks = E2eTestHooks()
    }

    fun bindAudioCore(env: E2eEnvironment): AudioCorePort =
        hooks.audioCore?.invoke(env) ?: ContractedAudioCorePort

    fun bindMusicBrowse(env: E2eEnvironment): MusicBrowsePort =
        hooks.musicBrowse?.invoke(env)
            ?: throw NotImplementedError("M7 wiring required: bind MusicBrowsePort to real YtMusicClient in composeApp")

    fun bindYoutubeResolver(env: E2eEnvironment): YoutubeResolverPort =
        hooks.youtubeResolver?.invoke(env)
            ?: throw NotImplementedError("M7 wiring required: bind YoutubeResolverPort to real YoutubeAudioExtractor / YoutubeRateLimitGuard / Convertytmp3Client in composeApp")

    fun bindLyrics(env: E2eEnvironment): LyricsPort =
        hooks.lyrics?.invoke(env)
            ?: throw NotImplementedError("M7 wiring required: bind LyricsPort to real LyricsService in composeApp")

    fun bindMusicSession(env: E2eEnvironment): MusicSessionPort =
        hooks.musicSession?.invoke(env)
            ?: throw NotImplementedError("M7 wiring required: bind MusicSessionPort to real MusicRepository in composeApp")

    fun bindAudiobookSearch(env: E2eEnvironment): AudiobookSearchPort =
        hooks.audiobookSearch?.invoke(env)
            ?: throw NotImplementedError("M7 wiring required: bind AudiobookSearchPort to real AudiobookScraperService / RelevanceScorer in composeApp")

    fun bindAudiobookSession(env: E2eEnvironment): AudiobookSessionPort =
        hooks.audiobookSession?.invoke(env)
            ?: throw NotImplementedError("M7 wiring required: bind AudiobookSessionPort to real AudiobookRepository in composeApp")

    fun bindAnimeBrowse(env: E2eEnvironment): AnimeBrowsePort =
        hooks.animeBrowse?.invoke(env)
            ?: throw NotImplementedError("M7 wiring required: bind AnimeBrowsePort to real AniListBrowseClient / AniListBrowseRepository in composeApp")

    fun bindAnimeBridge(env: E2eEnvironment): AnimeBridgePort =
        hooks.animeBridge?.invoke(env)
            ?: throw NotImplementedError("M7 wiring required: bind AnimeBridgePort to real AnimeIdBridge in composeApp")

    fun bindWeebCentralSource(env: E2eEnvironment): BuiltInReadingSource =
        hooks.weebCentralSource?.invoke(env)
            ?: throw NotImplementedError("M7 wiring required: bind BuiltInReadingSource to real WeebCentralSource in composeApp")

    fun bindGutendexSource(env: E2eEnvironment): BuiltInReadingSource =
        hooks.gutendexSource?.invoke(env)
            ?: throw NotImplementedError("M7 wiring required: bind BuiltInReadingSource to real GutendexBookSource in composeApp")

    fun bindReading(env: E2eEnvironment): ReadingPort =
        hooks.reading?.invoke(env) ?: ContractedReadingPort(env)

    fun bindShell(env: E2eEnvironment): ShellPort =
        hooks.shell?.invoke(env) ?: ContractedShellPort()
}

// ---------------------------------------------------------------------------
// 7. E2eEnvironment
// ---------------------------------------------------------------------------

internal class E2eEnvironment(
    val http: E2eMockHttp = E2eMockHttp(),
    val clock: FakeClock = FakeClock(),
    val storage: InMemoryStorageDriver = InMemoryStorageDriver(),
    val focusRecorder: FocusLossRecorder = FocusLossRecorder(),
    private val localHooks: E2eTestHooks? = null,
) {
    val audioCore: AudioCorePort by lazy {
        localHooks?.audioCore?.invoke(this) ?: E2eProductionBindings.bindAudioCore(this)
    }
    val musicBrowse: MusicBrowsePort by lazy {
        localHooks?.musicBrowse?.invoke(this) ?: E2eProductionBindings.bindMusicBrowse(this)
    }
    val youtubeResolver: YoutubeResolverPort by lazy {
        localHooks?.youtubeResolver?.invoke(this) ?: E2eProductionBindings.bindYoutubeResolver(this)
    }
    val lyrics: LyricsPort by lazy {
        localHooks?.lyrics?.invoke(this) ?: E2eProductionBindings.bindLyrics(this)
    }
    val musicSession: MusicSessionPort by lazy {
        localHooks?.musicSession?.invoke(this) ?: E2eProductionBindings.bindMusicSession(this)
    }
    val audiobookSearch: AudiobookSearchPort by lazy {
        localHooks?.audiobookSearch?.invoke(this) ?: E2eProductionBindings.bindAudiobookSearch(this)
    }
    val audiobookSession: AudiobookSessionPort by lazy {
        localHooks?.audiobookSession?.invoke(this) ?: E2eProductionBindings.bindAudiobookSession(this)
    }
    val animeBrowse: AnimeBrowsePort by lazy {
        localHooks?.animeBrowse?.invoke(this) ?: E2eProductionBindings.bindAnimeBrowse(this)
    }
    val animeBridge: AnimeBridgePort by lazy {
        localHooks?.animeBridge?.invoke(this) ?: E2eProductionBindings.bindAnimeBridge(this)
    }
    val reading: ReadingPort by lazy {
        localHooks?.reading?.invoke(this) ?: E2eProductionBindings.bindReading(this)
    }
    val shell: ShellPort by lazy {
        localHooks?.shell?.invoke(this) ?: E2eProductionBindings.bindShell(this)
    }

    fun reset() {
        http.reset()
        clock.reset()
        storage.clearAll()
        focusRecorder.reset()
        AudioTestHelper.resetAudioState()
    }

    fun close() {
        http.client.close()
    }
}

// ---------------------------------------------------------------------------
// 8. Deterministic Fixture Builders (E2eFixtures)
// ---------------------------------------------------------------------------

internal object E2eFixtures {

    // --- A. InnerTube WEB_REMIX Fixtures ---

    fun ytMusicHomeJson(
        shelfTitle: String = "Quick picks",
        continuationToken: String? = "CAMS_HOME_CONT_1",
    ): String {
        val contJson = if (continuationToken != null) {
            ""","continuations":[{"nextContinuationData":{"continuation":"$continuationToken","clickTrackingParams":"CAAQ"}} ]"""
        } else {
            ""
        }
        return """
        {
          "contents": {
            "singleColumnBrowseResultsRenderer": {
              "tabs": [{
                "tabRenderer": {
                  "content": {
                    "sectionListRenderer": {
                      "contents": [{
                        "musicCarouselShelfRenderer": {
                          "header": {
                            "musicCarouselShelfBasicHeaderRenderer": {
                              "title": { "runs": [{ "text": "$shelfTitle" }] }
                            }
                          },
                          "contents": [
                            {
                              "musicResponsiveListItemRenderer": {
                                "flexColumns": [
                                  {
                                    "musicResponsiveListItemFlexColumnRenderer": {
                                      "text": {
                                        "runs": [{
                                          "text": "Midnight City",
                                          "navigationEndpoint": {
                                            "watchEndpoint": { "videoId": "vid_1" }
                                          }
                                        }]
                                      }
                                    }
                                  },
                                  {
                                    "musicResponsiveListItemFlexColumnRenderer": {
                                      "text": {
                                        "runs": [
                                          {
                                            "text": "M83",
                                            "navigationEndpoint": {
                                              "browseEndpoint": { "browseId": "UC_artist_1" }
                                            }
                                          },
                                          { "text": " • " },
                                          {
                                            "text": "Hurry Up, We're Dreaming",
                                            "navigationEndpoint": {
                                              "browseEndpoint": { "browseId": "MPREb_album_1" }
                                            }
                                          }
                                        ]
                                      }
                                    }
                                  }
                                ],
                                "thumbnail": {
                                  "musicThumbnailRenderer": {
                                    "thumbnail": {
                                      "thumbnails": [{ "url": "https://lh3.googleusercontent.com/vid_1=w544-h544-l90-rj", "width": 544, "height": 544 }]
                                    }
                                  }
                                },
                                "playlistItemData": { "videoId": "vid_1" }
                              }
                            },
                            {
                              "musicTwoRowItemRenderer": {
                                "title": { "runs": [{ "text": "Synthwave Classics" }] },
                                "subtitle": { "runs": [{ "text": "Playlist • Nuvio Picks" }] },
                                "navigationEndpoint": {
                                  "browseEndpoint": {
                                    "browseId": "VL_playlist_1",
                                    "browseEndpointContextSupportedConfigs": {
                                      "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_PLAYLIST" }
                                    }
                                  }
                                },
                                "thumbnailRenderer": {
                                  "musicThumbnailRenderer": {
                                    "thumbnail": {
                                      "thumbnails": [{ "url": "https://lh3.googleusercontent.com/pl_1=w544-h544-l90-rj", "width": 544, "height": 544 }]
                                    }
                                  }
                                }
                              }
                            }
                          ]
                        }
                      }]$contJson
                    }
                  }
                }
              }]
            }
          }
        }
        """.trimIndent()
    }

    fun ytMusicHomeContinuationJson(
        shelfTitle: String = "Trending songs",
        nextContinuationToken: String? = null,
    ): String {
        val contJson = if (nextContinuationToken != null) {
            ""","continuations":[{"nextContinuationData":{"continuation":"$nextContinuationToken"}} ]"""
        } else {
            ""
        }
        return """
        {
          "continuationContents": {
            "sectionListContinuation": {
              "contents": [{
                "musicCarouselShelfRenderer": {
                  "header": {
                    "musicCarouselShelfBasicHeaderRenderer": {
                      "title": { "runs": [{ "text": "$shelfTitle" }] }
                    }
                  },
                  "contents": [{
                    "musicResponsiveListItemRenderer": {
                      "flexColumns": [
                        {
                          "musicResponsiveListItemFlexColumnRenderer": {
                            "text": {
                              "runs": [{
                                "text": "Resonance",
                                "navigationEndpoint": { "watchEndpoint": { "videoId": "vid_2" } }
                              }]
                            }
                          }
                        },
                        {
                          "musicResponsiveListItemFlexColumnRenderer": {
                            "text": { "runs": [{ "text": "HOME" }] }
                          }
                        }
                      ],
                      "thumbnail": {
                        "musicThumbnailRenderer": {
                          "thumbnail": {
                            "thumbnails": [{ "url": "https://lh3.googleusercontent.com/vid_2=w544-h544-l90-rj" }]
                          }
                        }
                      },
                      "playlistItemData": { "videoId": "vid_2" }
                    }
                  }]
                }
              }]$contJson
            }
          }
        }
        """.trimIndent()
    }

    fun ytMusicMoodsAndGenresJson(): String = """
        {
          "contents": {
            "singleColumnBrowseResultsRenderer": {
              "tabs": [{
                "tabRenderer": {
                  "content": {
                    "sectionListRenderer": {
                      "contents": [{
                        "gridRenderer": {
                          "header": {
                            "gridHeaderRenderer": {
                              "title": { "runs": [{ "text": "Moods & moments" }] }
                            }
                          },
                          "items": [
                            {
                              "musicNavigationButtonRenderer": {
                                "buttonText": { "runs": [{ "text": "Chill" }] },
                                "clickCommand": {
                                  "browseEndpoint": { "browseId": "FEmusic_moods_and_genres_category", "params": "ggMPOg1uX1JOQWZFeDByc2Jm" }
                                }
                              }
                            },
                            {
                              "musicNavigationButtonRenderer": {
                                "buttonText": { "runs": [{ "text": "Focus" }] },
                                "clickCommand": {
                                  "browseEndpoint": { "browseId": "FEmusic_moods_and_genres_category", "params": "ggMPOg1uXzZQbDB5eThLRTQ3" }
                                }
                              }
                            }
                          ]
                        }
                      }]
                    }
                  }
                }
              }]
            }
          }
        }
    """.trimIndent()

    fun ytMusicChartsJson(): String = """
        {
          "contents": {
            "singleColumnBrowseResultsRenderer": {
              "tabs": [{
                "tabRenderer": {
                  "content": {
                    "sectionListRenderer": {
                      "contents": [{
                        "musicCarouselShelfRenderer": {
                          "header": {
                            "musicCarouselShelfBasicHeaderRenderer": {
                              "title": { "runs": [{ "text": "Top songs" }] }
                            }
                          },
                          "contents": [{
                            "musicResponsiveListItemRenderer": {
                              "flexColumns": [
                                { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Chart Hit 1", "navigationEndpoint": { "watchEndpoint": { "videoId": "vid_chart_1" } } }] } } },
                                { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Chart Artist" }] } } }
                              ],
                              "playlistItemData": { "videoId": "vid_chart_1" }
                            }
                          }]
                        }
                      }]
                    }
                  }
                }
              }]
            }
          }
        }
    """.trimIndent()

    fun ytMusicNewReleasesJson(): String = """
        {
          "contents": {
            "singleColumnBrowseResultsRenderer": {
              "tabs": [{
                "tabRenderer": {
                  "content": {
                    "sectionListRenderer": {
                      "contents": [{
                        "gridRenderer": {
                          "header": {
                            "gridHeaderRenderer": {
                              "title": { "runs": [{ "text": "New albums & singles" }] }
                            }
                          },
                          "items": [{
                            "musicTwoRowItemRenderer": {
                              "title": { "runs": [{ "text": "Neon Horizons" }] },
                              "subtitle": { "runs": [{ "text": "Album • Timecop1983" }] },
                              "navigationEndpoint": {
                                "browseEndpoint": {
                                  "browseId": "MPREb_new_1",
                                  "browseEndpointContextSupportedConfigs": {
                                    "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ALBUM" }
                                  }
                                }
                              }
                            }
                          }]
                        }
                      }]
                    }
                  }
                }
              }]
            }
          }
        }
    """.trimIndent()

    fun ytMusicSearchJson(
        trackVideoId: String = "vid_1",
        trackTitle: String = "Midnight City",
        artistName: String = "M83",
        albumBrowseId: String = "MPREb_album_1",
        albumTitle: String = "Hurry Up, We're Dreaming",
        artistBrowseId: String = "UC_artist_1",
        playlistBrowseId: String = "VL_playlist_1",
        playlistTitle: String = "Late Night Synth",
        includeEmptyResults: Boolean = false,
    ): String {
        if (includeEmptyResults) {
            return """
            {
              "contents": {
                "tabbedSearchResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "sectionListRenderer": { "contents": [] }
                      }
                    }
                  }]
                }
              }
            }
            """.trimIndent()
        }
        return """
        {
          "contents": {
            "tabbedSearchResultsRenderer": {
              "tabs": [{
                "tabRenderer": {
                  "content": {
                    "sectionListRenderer": {
                      "contents": [
                        {
                          "musicShelfRenderer": {
                            "title": { "runs": [{ "text": "Songs" }] },
                            "contents": [{
                              "musicResponsiveListItemRenderer": {
                                "flexColumns": [
                                  { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "$trackTitle", "navigationEndpoint": { "watchEndpoint": { "videoId": "$trackVideoId" } } }] } } },
                                  { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "$artistName", "navigationEndpoint": { "browseEndpoint": { "browseId": "$artistBrowseId" } } }, { "text": " • " }, { "text": "$albumTitle", "navigationEndpoint": { "browseEndpoint": { "browseId": "$albumBrowseId" } } }, { "text": " • 4:03" }] } } }
                                ],
                                "thumbnail": {
                                  "musicThumbnailRenderer": {
                                    "thumbnail": { "thumbnails": [{ "url": "https://lh3.googleusercontent.com/$trackVideoId=w544-h544-l90-rj" }] }
                                  }
                                },
                                "playlistItemData": { "videoId": "$trackVideoId" }
                              }
                            }]
                          }
                        },
                        {
                          "musicShelfRenderer": {
                            "title": { "runs": [{ "text": "Albums" }] },
                            "contents": [{
                              "musicResponsiveListItemRenderer": {
                                "flexColumns": [
                                  { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "$albumTitle" }] } } },
                                  { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Album • $artistName • 2011" }] } } }
                                ],
                                "navigationEndpoint": {
                                  "browseEndpoint": {
                                    "browseId": "$albumBrowseId",
                                    "browseEndpointContextSupportedConfigs": {
                                      "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ALBUM" }
                                    }
                                  }
                                }
                              }
                            }]
                          }
                        },
                        {
                          "musicShelfRenderer": {
                            "title": { "runs": [{ "text": "Artists" }] },
                            "contents": [{
                              "musicResponsiveListItemRenderer": {
                                "flexColumns": [
                                  { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "$artistName" }] } } },
                                  { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Artist • 12M monthly audience" }] } } }
                                ],
                                "navigationEndpoint": {
                                  "browseEndpoint": {
                                    "browseId": "$artistBrowseId",
                                    "browseEndpointContextSupportedConfigs": {
                                      "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ARTIST" }
                                    }
                                  }
                                }
                              }
                            }]
                          }
                        },
                        {
                          "musicShelfRenderer": {
                            "title": { "runs": [{ "text": "Community playlists" }] },
                            "contents": [{
                              "musicResponsiveListItemRenderer": {
                                "flexColumns": [
                                  { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "$playlistTitle" }] } } },
                                  { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Playlist • Curator • 25 tracks" }] } } }
                                ],
                                "navigationEndpoint": {
                                  "browseEndpoint": {
                                    "browseId": "$playlistBrowseId",
                                    "browseEndpointContextSupportedConfigs": {
                                      "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_PLAYLIST" }
                                    }
                                  }
                                }
                              }
                            }]
                          }
                        }
                      ]
                    }
                  }
                }
              }]
            }
          }
        }
        """.trimIndent()
    }

    fun ytMusicSuggestionsJson(
        suggestions: List<String> = listOf("midnight city", "midnight rain", "midnight express"),
    ): String {
        val items = suggestions.joinToString(",") { text ->
            val escaped = text.replace("\"", "\\\"")
            """
            {
              "searchSuggestionRenderer": {
                "suggestion": { "runs": [{ "text": "$escaped" }] },
                "navigationEndpoint": { "searchEndpoint": { "query": "$escaped" } }
              }
            }
            """.trimIndent()
        }
        return """
        {
          "contents": [{
            "searchSuggestionsSectionRenderer": {
              "contents": [$items]
            }
          }]
        }
        """.trimIndent()
    }

    fun ytMusicArtistJson(
        browseId: String = "UC_artist_1",
        name: String = "M83",
    ): String = """
        {
          "header": {
            "musicImmersiveHeaderRenderer": {
              "title": { "runs": [{ "text": "$name" }] },
              "thumbnail": {
                "musicThumbnailRenderer": {
                  "thumbnail": { "thumbnails": [{ "url": "https://lh3.googleusercontent.com/$browseId=w800-h800-l90-rj" }] }
                }
              }
            }
          },
          "contents": {
            "singleColumnBrowseResultsRenderer": {
              "tabs": [{
                "tabRenderer": {
                  "content": {
                    "sectionListRenderer": {
                      "contents": [
                        {
                          "musicShelfRenderer": {
                            "title": { "runs": [{ "text": "Songs" }] },
                            "contents": [{
                              "musicResponsiveListItemRenderer": {
                                "flexColumns": [
                                  { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Midnight City", "navigationEndpoint": { "watchEndpoint": { "videoId": "vid_1" } } }] } } },
                                  { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "$name" }] } } }
                                ],
                                "playlistItemData": { "videoId": "vid_1" }
                              }
                            }]
                          }
                        },
                        {
                          "musicCarouselShelfRenderer": {
                            "header": {
                              "musicCarouselShelfBasicHeaderRenderer": {
                                "title": { "runs": [{ "text": "Albums" }] }
                              }
                            },
                            "contents": [{
                              "musicTwoRowItemRenderer": {
                                "title": { "runs": [{ "text": "Hurry Up, We're Dreaming" }] },
                                "subtitle": { "runs": [{ "text": "2011" }] },
                                "navigationEndpoint": {
                                  "browseEndpoint": { "browseId": "MPREb_album_1" }
                                }
                              }
                            }]
                          }
                        }
                      ]
                    }
                  }
                }
              }]
            }
          }
        }
    """.trimIndent()

    fun ytMusicAlbumJson(
        browseId: String = "MPREb_album_1",
        title: String = "Hurry Up, We're Dreaming",
        artist: String = "M83",
    ): String = """
        {
          "header": {
            "musicResponsiveHeaderRenderer": {
              "title": { "runs": [{ "text": "$title" }] },
              "subtitle": { "runs": [{ "text": "Album • 2011" }] },
              "straplineTextOne": { "runs": [{ "text": "$artist" }] },
              "thumbnail": {
                "musicThumbnailRenderer": {
                  "thumbnail": { "thumbnails": [{ "url": "https://lh3.googleusercontent.com/$browseId=w544-h544-l90-rj" }] }
                }
              }
            }
          },
          "contents": {
            "twoColumnBrowseResultsRenderer": {
              "secondaryContents": {
                "sectionListRenderer": {
                  "contents": [{
                    "musicShelfRenderer": {
                      "contents": [
                        {
                          "musicResponsiveListItemRenderer": {
                            "flexColumns": [
                              { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Intro", "navigationEndpoint": { "watchEndpoint": { "videoId": "vid_intro" } } }] } } },
                              { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "$artist • 5:22" }] } } }
                            ],
                            "playlistItemData": { "videoId": "vid_intro" }
                          }
                        },
                        {
                          "musicResponsiveListItemRenderer": {
                            "flexColumns": [
                              { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Midnight City", "navigationEndpoint": { "watchEndpoint": { "videoId": "vid_1" } } }] } } },
                              { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "$artist • 4:03" }] } } }
                            ],
                            "playlistItemData": { "videoId": "vid_1" }
                          }
                        }
                      ]
                    }
                  }]
                }
              }
            }
          }
        }
    """.trimIndent()

    fun ytMusicPlaylistJson(
        browseId: String = "VL_playlist_1",
        title: String = "Late Night Synth",
    ): String = """
        {
          "header": {
            "musicResponsiveHeaderRenderer": {
              "title": { "runs": [{ "text": "$title" }] },
              "subtitle": { "runs": [{ "text": "Playlist • Nuvio" }] }
            }
          },
          "contents": {
            "twoColumnBrowseResultsRenderer": {
              "secondaryContents": {
                "sectionListRenderer": {
                  "contents": [{
                    "musicPlaylistShelfRenderer": {
                      "playlistId": "$browseId",
                      "contents": [
                        {
                          "musicResponsiveListItemRenderer": {
                            "flexColumns": [
                              { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Midnight City", "navigationEndpoint": { "watchEndpoint": { "videoId": "vid_1" } } }] } } },
                              { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "M83 • 4:03" }] } } }
                            ],
                            "playlistItemData": { "videoId": "vid_1" }
                          }
                        },
                        {
                          "musicResponsiveListItemRenderer": {
                            "flexColumns": [
                              { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Resonance", "navigationEndpoint": { "watchEndpoint": { "videoId": "vid_2" } } }] } } },
                              { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "HOME • 3:32" }] } } }
                            ],
                            "playlistItemData": { "videoId": "vid_2" }
                          }
                        }
                      ]
                    }
                  }]
                }
              }
            }
          }
        }
    """.trimIndent()

    fun ytMusicNextRadioJson(seedVideoId: String = "vid_1"): String = """
        {
          "contents": {
            "singleColumnMusicWatchNextResultsRenderer": {
              "tabbedRenderer": {
                "watchNextTabbedResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "musicQueueRenderer": {
                          "content": {
                            "playlistPanelRenderer": {
                              "contents": [
                                {
                                  "playlistPanelVideoRenderer": {
                                    "videoId": "$seedVideoId",
                                    "title": { "runs": [{ "text": "Midnight City" }] },
                                    "longBylineText": { "runs": [{ "text": "M83" }] },
                                    "lengthText": { "runs": [{ "text": "4:03" }] }
                                  }
                                },
                                {
                                  "playlistPanelVideoRenderer": {
                                    "videoId": "vid_radio_2",
                                    "title": { "runs": [{ "text": "Nightcall" }] },
                                    "longBylineText": { "runs": [{ "text": "Kavinsky" }] },
                                    "lengthText": { "runs": [{ "text": "4:18" }] }
                                  }
                                },
                                {
                                  "playlistPanelVideoRenderer": {
                                    "videoId": "vid_radio_3",
                                    "title": { "runs": [{ "text": "A Real Hero" }] },
                                    "longBylineText": { "runs": [{ "text": "College & Electric Youth" }] },
                                    "lengthText": { "runs": [{ "text": "4:27" }] }
                                  }
                                }
                              ]
                            }
                          }
                        }
                      }
                    }
                  }]
                }
              }
            }
          }
        }
    """.trimIndent()

    // --- B. YouTube Audio Stream & Convertytmp3 Fixtures ---

    fun youtubePlayerJson(
        videoId: String = "vid_1",
        includeCleanAudio: Boolean = true,
        includeHasN: Boolean = true,
        bitrateLow: Int = 64000,
        bitrateHigh: Int = 160000,
        playable: Boolean = true,
        reason: String? = null,
    ): String {
        if (!playable) {
            val statusReason = reason ?: "Video unavailable"
            return """
            {
              "playabilityStatus": {
                "status": "UNPLAYABLE",
                "reason": "$statusReason"
              },
              "videoDetails": { "videoId": "$videoId", "title": "Unavailable" }
            }
            """.trimIndent()
        }
        val formats = buildList {
            if (includeHasN) {
                add(
                    """
                    {
                      "itag": 251,
                      "url": "https://rr1---sn-test.googlevideo.com/videoplayback?id=$videoId&itag=251&n=throttledToken123&mime=audio/webm",
                      "mimeType": "audio/webm; codecs=\"opus\"",
                      "bitrate": $bitrateHigh,
                      "audioQuality": "AUDIO_QUALITY_MEDIUM",
                      "approxDurationMs": "243000"
                    }
                    """.trimIndent(),
                )
            }
            if (includeCleanAudio) {
                add(
                    """
                    {
                      "itag": 139,
                      "url": "https://rr2---sn-test.googlevideo.com/videoplayback?id=$videoId&itag=139&mime=audio/mp4",
                      "mimeType": "audio/mp4; codecs=\"mp4a.40.5\"",
                      "bitrate": $bitrateLow,
                      "audioQuality": "AUDIO_QUALITY_LOW",
                      "approxDurationMs": "243000"
                    }
                    """.trimIndent(),
                )
                add(
                    """
                    {
                      "itag": 140,
                      "url": "https://rr3---sn-test.googlevideo.com/videoplayback?id=$videoId&itag=140&mime=audio/mp4",
                      "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"",
                      "bitrate": $bitrateHigh,
                      "audioQuality": "AUDIO_QUALITY_MEDIUM",
                      "approxDurationMs": "243000"
                    }
                    """.trimIndent(),
                )
            }
        }.joinToString(",")

        return """
        {
          "playabilityStatus": { "status": "OK" },
          "videoDetails": {
            "videoId": "$videoId",
            "title": "Midnight City",
            "author": "M83",
            "lengthSeconds": "243"
          },
          "streamingData": {
            "expiresInSeconds": "21540",
            "adaptiveFormats": [$formats]
          }
        }
        """.trimIndent()
    }

    fun youtubeWebSearchHtml(
        videoId: String = "vid_1",
        title: String = "M83 - Midnight City",
    ): String = """
        <!DOCTYPE html>
        <html>
        <head><title>YouTube</title></head>
        <body>
        <script>
        var ytInitialData = {"contents":{"twoColumnSearchResultsRenderer":{"primaryContents":{"sectionListRenderer":{"contents":[{"itemSectionRenderer":{"contents":[{"videoRenderer":{"videoId":"$videoId","title":{"runs":[{"text":"$title"}]},"lengthText":{"simpleText":"4:03"}}}]}}]}}}}};
        </script>
        </body>
        </html>
    """.trimIndent()

    fun convertytmp3JobJson(
        videoId: String = "vid_1",
        status: String = "finished",
        downloadUrl: String = "https://cdn.convertytmp3.test/dl/$videoId.mp3",
    ): String = """
        {
          "status": "$status",
          "videoId": "$videoId",
          "title": "Midnight City",
          "link": "$downloadUrl",
          "url": "$downloadUrl",
          "filesize": 3891200
        }
    """.trimIndent()

    // --- C. LRCLIB & LRC Fixtures ---

    fun sampleLrc2Digit(): String = """
        [00:05.00]Waiting in a car
        [00:10.50]Waiting for a ride in the dark
        [00:18.25]The night city grows
        [00:25.75]Look and see her eyes they glow
    """.trimIndent()

    fun sampleLrc3Digit(): String = """
        [00:05.125]Line one exact millis
        [00:12.500]Line two half second
        [01:02.050]Line three over one minute
    """.trimIndent()

    fun lrcText(vararg lines: Pair<Long, String>): String =
        lines.joinToString("\n") { (ms, text) ->
            val clamped = ms.coerceAtLeast(0L)
            val totalSeconds = clamped / 1000L
            val minutes = totalSeconds / 60L
            val seconds = totalSeconds % 60L
            val centis = (clamped % 1000L) / 10L
            val mm = minutes.toString().padStart(2, '0')
            val ss = seconds.toString().padStart(2, '0')
            val cc = centis.toString().padStart(2, '0')
            "[$mm:$ss.$cc]$text"
        }

    fun lrclibRecordJson(
        id: Int = 101,
        trackName: String = "Midnight City",
        artistName: String = "M83",
        albumName: String = "Hurry Up, We're Dreaming",
        durationSec: Int = 243,
        syncedLyrics: String? = sampleLrc2Digit(),
        plainLyrics: String? = "Waiting in a car\nWaiting for a ride in the dark",
        instrumental: Boolean = false,
    ): String {
        val syncedJson = syncedLyrics?.let { Json.encodeToString(it) } ?: "null"
        val plainJson = plainLyrics?.let { Json.encodeToString(it) } ?: "null"
        return """
        {
          "id": $id,
          "trackName": ${Json.encodeToString(trackName)},
          "artistName": ${Json.encodeToString(artistName)},
          "albumName": ${Json.encodeToString(albumName)},
          "duration": $durationSec,
          "instrumental": $instrumental,
          "plainLyrics": $plainJson,
          "syncedLyrics": $syncedJson
        }
        """.trimIndent()
    }

    fun lrclibSearchJson(vararg records: String): String =
        "[${records.joinToString(",")}]"

    // --- D. All 8 Audiobook Source Fixtures ---

    fun bookaudiobooksSearchHtml(): String = """
        <html><body>
        <article class="post">
          <h2 class="entry-title"><a href="https://bookaudiobooks.com/dune-audiobook/">Dune by Frank Herbert</a></h2>
          <img src="https://bookaudiobooks.com/covers/dune.jpg" />
        </article>
        </body></html>
    """.trimIndent()

    fun bookaudiobooksDetailHtml(): String = """
        <html><body>
        <h1>Dune Audiobook</h1>
        <audio controls><source src="https://cdn.bookaudiobooks.com/dune/01.mp3" type="audio/mpeg" /></audio>
        <audio controls><source src="https://cdn.bookaudiobooks.com/dune/02.mp3" type="audio/mpeg" /></audio>
        </body></html>
    """.trimIndent()

    fun goldenaudiobooksSearchHtml(): String = """
        <html><body>
        <article class="post">
          <h2 class="title-post"><a href="https://goldenaudiobooks.net/dune-frank-herbert/">Frank Herbert – Dune Audiobook</a></h2>
          <img class="wp-post-image" src="https://goldenaudiobooks.net/img/dune.jpg" />
        </article>
        </body></html>
    """.trimIndent()

    fun goldenaudiobooksDetailHtml(): String = """
        <html><body>
        <div class="entry-content">
          <p><audio class="wp-audio-shortcode"><source src="https://files.goldenaudiobooks.net/dune/part1.mp3" type="audio/mpeg" /></audio></p>
          <p><audio class="wp-audio-shortcode"><source src="https://files.goldenaudiobooks.net/dune/part2.mp3" type="audio/mpeg" /></audio></p>
        </div>
        </body></html>
    """.trimIndent()

    fun fulllengthaudiobooksSearchHtml(): String = """
        <html><body>
        <div class="article-box">
          <h3><a href="https://fulllengthaudiobooks.net/the-hobbit-audiobook/">The Hobbit by J.R.R. Tolkien</a></h3>
          <img src="https://fulllengthaudiobooks.net/img/hobbit.jpg" />
        </div>
        </body></html>
    """.trimIndent()

    fun fulllengthaudiobooksDetailHtml(): String = """
        <html><body>
        <audio><source src="https://cdn.fulllengthaudiobooks.net/hobbit/ch1.mp3" type="audio/mpeg" /></audio>
        <audio><source src="https://cdn.fulllengthaudiobooks.net/hobbit/ch2.mp3" type="audio/mpeg" /></audio>
        </body></html>
    """.trimIndent()

    fun hotaudiobooksSearchHtml(): String = """
        <html><body>
        <article>
          <h2 class="entry-title"><a href="https://hotaudiobooks.com/foundation-isaac-asimov/">Foundation – Isaac Asimov</a></h2>
          <img src="https://hotaudiobooks.com/img/foundation.jpg" />
        </article>
        </body></html>
    """.trimIndent()

    fun hotaudiobooksDetailHtml(): String = """
        <html><body>
        <audio><source src="https://cdn.hotaudiobooks.com/foundation/01.mp3" type="audio/mpeg" /></audio>
        </body></html>
    """.trimIndent()

    fun audiozaicSearchHtml(): String = """
        <html><body>
        <div class="book-card">
          <a href="https://audiozaic.com/audiobooks/project-hail-mary">
            <img src="https://audiozaic.com/covers/phm.jpg" />
            <span class="book-title">Project Hail Mary</span>
          </a>
        </div>
        </body></html>
    """.trimIndent()

    fun audiozaicDetailHtml(): String = """
        <html><body>
        <script>
        var playlist = [{"name":"Chapter 1","file":"https://cdn.audiozaic.com/phm/01.mp3"},{"name":"Chapter 2","file":"https://cdn.audiozaic.com/phm/02.mp3"}];
        </script>
        </body></html>
    """.trimIndent()

    fun audioazSearchHtml(): String = """
        <html><body>
        <div class="item">
          <a href="https://audioaz.net/book/1984-george-orwell">1984 by George Orwell</a>
          <img src="https://audioaz.net/img/1984.jpg" />
        </div>
        </body></html>
    """.trimIndent()

    fun audioazDetailHtml(): String = """
        <html><body>
        <ul class="tracks">
          <li data-url="https://cdn.audioaz.net/1984/part1.mp3">Part 1</li>
          <li data-url="https://cdn.audioaz.net/1984/part2.mp3">Part 2</li>
        </ul>
        </body></html>
    """.trimIndent()

    fun audiobooks4soulSearchHtml(): String = """
        <html><body>
        <article class="post">
          <h2 class="entry-title"><a href="https://audiobooks4soul.com/dune-messiah/">Dune Messiah by Frank Herbert</a></h2>
          <img src="https://audiobooks4soul.com/covers/messiah.jpg" />
        </article>
        </body></html>
    """.trimIndent()

    /**
     * Encrypted/obfuscated chapter payload fixture for audiobooks4soul.
     * `encPayload` uses Base64("https://cdn.audiobooks4soul.com/messiah/ch1.mp3|https://cdn.audiobooks4soul.com/messiah/ch2.mp3")
     * paired with `ab4s_key` for deterministic decryptor verification.
     */
    fun audiobooks4soulEncryptedDetailHtml(): String = """
        <html><body>
        <div id="player-data" data-key="ab4s_k1" data-enc="aHR0cHM6Ly9jZG4uYXVkaW9ib29rczRzb3VsLmNvbS9tZXNzaWFoL2NoMS5tcDN8aHR0cHM6Ly9jZG4uYXVkaW9ib29rczRzb3VsLmNvbS9tZXNzaWFoL2NoMi5tcDM="></div>
        </body></html>
    """.trimIndent()

    fun audionestMeilisearchJson(
        query: String = "dune",
        bookId: String = "an_dune_1",
        title: String = "Dune",
        author: String = "Frank Herbert",
    ): String = """
        {
          "hits": [
            {
              "id": "$bookId",
              "title": "$title",
              "author": "$author",
              "coverUrl": "https://cdn.audionest.test/covers/$bookId.jpg",
              "duration": "21h 02m",
              "firestoreDoc": "audiobooks/$bookId"
            }
          ],
          "query": ${Json.encodeToString(query)},
          "processingTimeMs": 4
        }
    """.trimIndent()

    fun audionestFirestoreDetailJson(bookId: String = "an_dune_1"): String = """
        {
          "name": "projects/audionest-prod/databases/(default)/documents/audiobooks/$bookId",
          "fields": {
            "title": { "stringValue": "Dune" },
            "author": { "stringValue": "Frank Herbert" },
            "chapters": {
              "arrayValue": {
                "values": [
                  {
                    "mapValue": {
                      "fields": {
                        "title": { "stringValue": "Book I: Dune - Chapter 1" },
                        "url": { "stringValue": "https://cdn.audionest.test/audio/$bookId/ch1.mp3" },
                        "durationMs": { "integerValue": "1800000" }
                      }
                    }
                  },
                  {
                    "mapValue": {
                      "fields": {
                        "title": { "stringValue": "Book I: Dune - Chapter 2" },
                        "url": { "stringValue": "https://cdn.audionest.test/audio/$bookId/ch2.mp3" },
                        "durationMs": { "integerValue": "1950000" }
                      }
                    }
                  }
                ]
              }
            }
          }
        }
    """.trimIndent()

    // --- E. AniList GraphQL & ID Bridge Fixtures ---

    fun anilistPageMediaJson(
        currentPage: Int = 1,
        hasNextPage: Boolean = false,
        mediaItemsJson: List<String> = listOf(
            anilistMediaItemJson(
                id = 16498,
                idMal = 16498,
                titleRomaji = "Shingeki no Kyojin",
                titleEnglish = "Attack on Titan",
                format = "TV",
                status = "FINISHED",
                season = "SPRING",
                seasonYear = 2013,
                episodes = 25,
                averageScore = 85,
                genres = listOf("Action", "Drama", "Fantasy"),
                isAdult = false,
            ),
            anilistMediaItemJson(
                id = 154587,
                idMal = 52991,
                titleRomaji = "Sousou no Frieren",
                titleEnglish = "Frieren: Beyond Journey's End",
                format = "TV",
                status = "FINISHED",
                season = "FALL",
                seasonYear = 2023,
                episodes = 28,
                averageScore = 91,
                genres = listOf("Adventure", "Drama", "Fantasy"),
                isAdult = false,
            ),
        ),
    ): String = """
        {
          "data": {
            "Page": {
              "pageInfo": {
                "total": ${mediaItemsJson.size},
                "perPage": 20,
                "currentPage": $currentPage,
                "lastPage": ${if (hasNextPage) currentPage + 1 else currentPage},
                "hasNextPage": $hasNextPage
              },
              "media": [${mediaItemsJson.joinToString(",")}]
            }
          }
        }
    """.trimIndent()

    fun anilistMediaItemJson(
        id: Int = 16498,
        idMal: Int? = 16498,
        titleRomaji: String = "Shingeki no Kyojin",
        titleEnglish: String? = "Attack on Titan",
        format: String = "TV",
        status: String = "FINISHED",
        season: String? = "SPRING",
        seasonYear: Int? = 2013,
        episodes: Int? = 25,
        duration: Int? = 24,
        averageScore: Int? = 85,
        genres: List<String> = listOf("Action", "Drama"),
        isAdult: Boolean = false,
        countryOfOrigin: String = "JP",
        source: String = "MANGA",
    ): String {
        val genresJson = genres.joinToString(",") { Json.encodeToString(it) }
        val englishJson = titleEnglish?.let { Json.encodeToString(it) } ?: "null"
        val seasonJson = season?.let { Json.encodeToString(it) } ?: "null"
        return """
        {
          "id": $id,
          "idMal": ${idMal ?: "null"},
          "title": {
            "romaji": ${Json.encodeToString(titleRomaji)},
            "english": $englishJson,
            "native": ${Json.encodeToString(titleRomaji)}
          },
          "format": "$format",
          "status": "$status",
          "season": $seasonJson,
          "seasonYear": ${seasonYear ?: "null"},
          "episodes": ${episodes ?: "null"},
          "duration": ${duration ?: "null"},
          "averageScore": ${averageScore ?: "null"},
          "genres": [$genresJson],
          "tags": [{ "name": "Military", "rank": 85 }, { "name": "Survival", "rank": 78 }],
          "isAdult": $isAdult,
          "countryOfOrigin": "$countryOfOrigin",
          "source": "$source",
          "coverImage": {
            "large": "https://s4.anilist.co/file/anilistcdn/media/anime/cover/medium/bx$id.jpg",
            "extraLarge": "https://s4.anilist.co/file/anilistcdn/media/anime/cover/large/bx$id.jpg"
          }
        }
        """.trimIndent()
    }

    fun anilistGenreCollectionJson(
        genres: List<String> = listOf("Action", "Adventure", "Comedy", "Drama", "Fantasy", "Sci-Fi"),
    ): String {
        val list = genres.joinToString(",") { Json.encodeToString(it) }
        return """{"data":{"GenreCollection":[$list]}}"""
    }

    fun anilistTagCollectionJson(
        tags: List<Pair<String, Boolean>> = listOf(
            "Time Travel" to false,
            "Cyberpunk" to false,
            "Isekai" to false,
            "Explicit Adult" to true,
        ),
    ): String {
        val list = tags.joinToString(",") { (name, adult) ->
            """{"name":${Json.encodeToString(name)},"isAdult":$adult}"""
        }
        return """{"data":{"MediaTagCollection":[$list]}}"""
    }

    fun anilistStreamingSitesJson(
        sites: List<String> = listOf("Crunchyroll", "Netflix", "Hulu", "HIDIVE"),
    ): String {
        val list = sites.joinToString(",") { """{"site":${Json.encodeToString(it)}}""" }
        return """{"data":{"ExternalLinkSourceCollection":[$list]}}"""
    }

    fun armHaglundIdsJson(
        anilist: Int = 16498,
        kitsu: Int? = 7442,
        mal: Int? = 16498,
        imdb: String? = "tt2560140",
        tmdb: Int? = 1429,
    ): String {
        val imdbJson = imdb?.let { Json.encodeToString(it) } ?: "null"
        return """
        {
          "anilist": $anilist,
          "kitsu": ${kitsu ?: "null"},
          "myanimelist": ${mal ?: "null"},
          "imdb": $imdbJson,
          "themoviedb": ${tmdb ?: "null"}
        }
        """.trimIndent()
    }

    fun aniZipMappingsJson(
        anilistId: Int = 16498,
        kitsuId: Int? = 7442,
        malId: Int? = 16498,
        imdbId: String? = "tt2560140",
        tmdbId: Int? = 1429,
        seasonNumber: Int? = 1,
    ): String {
        val imdbJson = imdbId?.let { Json.encodeToString(it) } ?: "null"
        val seasonBlock = if (seasonNumber != null) {
            ""","episodes":{"1":{"seasonNumber":$seasonNumber,"episodeNumber":1}}"""
        } else {
            ""
        }
        return """
        {
          "mappings": {
            "anilist_id": $anilistId,
            "kitsu_id": ${kitsuId ?: "null"},
            "mal_id": ${malId ?: "null"},
            "imdb_id": $imdbJson,
            "themoviedb_id": ${tmdbId ?: "null"}
          }$seasonBlock
        }
        """.trimIndent()
    }

    // --- F. Reading (WeebCentral & Gutendex) Fixtures ---

    fun weebCentralCatalogHtml(
        seriesId: String = "01J76XY1",
        title: String = "Solo Leveling",
    ): String = """
        <!DOCTYPE html>
        <html><body>
        <article class="bg-base-100 hover:bg-base-300 flex gap-4 p-4">
          <a href="https://weebcentral.com/series/$seriesId/solo-leveling">
            <img src="https://temp.compsci88.com/cover/normal/$seriesId.webp" alt="$title cover" />
          </a>
          <div class="flex flex-col">
            <a href="https://weebcentral.com/series/$seriesId/solo-leveling" class="link link-hover font-semibold">$title</a>
            <span>Action, Fantasy</span>
            <span>Completed</span>
          </div>
        </article>
        </body></html>
    """.trimIndent()

    fun weebCentralSearchHtml(
        seriesId: String = "01J76XY1",
        title: String = "Solo Leveling",
    ): String = """
        <section>
          <a href="https://weebcentral.com/series/$seriesId/solo-leveling" class="btn btn-ghost">
            <img src="https://temp.compsci88.com/cover/normal/$seriesId.webp" />
            <div class="flex-1 truncate">$title</div>
          </a>
        </section>
    """.trimIndent()

    fun weebCentralSeriesDetailHtml(
        seriesId: String = "01J76XY1",
        title: String = "Solo Leveling",
        author: String = "Chugong",
        description: String = "In a world where hunters battle monsters from dimensional gates, Sung Jinwoo rises.",
    ): String = """
        <html><body>
        <main>
          <h1 class="text-2xl font-bold">$title</h1>
          <img src="https://temp.compsci88.com/cover/normal/$seriesId.webp" alt="$title" />
          <p class="whitespace-pre-line">$description</p>
          <ul>
            <li><strong>Author(s):</strong> <a href="/search?author=$author">$author</a></li>
            <li><strong>Status:</strong> <span>Completed</span></li>
            <li><strong>Tag(s):</strong> <a href="/search?tag=Action">Action</a>, <a href="/search?tag=Fantasy">Fantasy</a></li>
          </ul>
        </main>
        </body></html>
    """.trimIndent()

    fun weebCentralFullChapterListHtml(
        chapterCount: Int = 3,
    ): String = (chapterCount downTo 1).joinToString("\n") { num ->
        val padded = num.toString().padStart(2, '0')
        """
        <div class="flex items-center">
          <a href="https://weebcentral.com/chapters/ch_$padded" class="hover:bg-base-300 flex-1 flex items-center">
            <span class="grow flex items-center gap-2"><span>Chapter $num</span></span>
            <time datetime="2024-01-1${num}T00:00:00Z">2024-01-1$num</time>
          </a>
        </div>
        """.trimIndent()
    }

    fun weebCentralChapterPagesHtml(
        chapterId: String = "ch_01",
        pageCount: Int = 3,
    ): String {
        val imgs = (1..pageCount).joinToString("\n") { idx ->
            val p = idx.toString().padStart(3, '0')
            """<img src="https://scans.weebcentral.test/manga/$chapterId/$p.png" alt="Page $idx" />"""
        }
        return """
        <html><body>
        <section class="flex-1 flex flex-col items-center">
          $imgs
        </section>
        </body></html>
        """.trimIndent()
    }

    fun gutendexBooksJson(
        bookId: Int = 1342,
        title: String = "Pride and Prejudice",
        author: String = "Austen, Jane",
        textUrl: String = "https://www.gutenberg.org/files/1342/1342-0.txt",
        htmlUrl: String = "https://www.gutenberg.org/files/1342/1342-h/1342-h.htm",
    ): String = """
        {
          "count": 1,
          "next": null,
          "previous": null,
          "results": [
            {
              "id": $bookId,
              "title": ${Json.encodeToString(title)},
              "authors": [{ "name": ${Json.encodeToString(author)}, "birth_year": 1775, "death_year": 1817 }],
              "subjects": ["Courtship -- Fiction", "England -- Social life and customs -- Fiction"],
              "bookshelves": ["Best Books Ever Listings"],
              "languages": ["en"],
              "copyright": false,
              "media_type": "Text",
              "formats": {
                "text/plain; charset=utf-8": "$textUrl",
                "text/html": "$htmlUrl",
                "image/jpeg": "https://www.gutenberg.org/cache/epub/$bookId/pg$bookId.cover.medium.jpg"
              },
              "download_count": 58432
            }
          ]
        }
    """.trimIndent()

    fun gutendexPlainTextBook(title: String = "Pride and Prejudice"): String = """
        *** START OF THE PROJECT GUTENBERG EBOOK ${title.uppercase()} ***

        Chapter 1

        It is a truth universally acknowledged, that a single man in possession of a good fortune, must be in want of a wife.

        Chapter 2

        Mr. Bennet was among the earliest of those who waited on Mr. Bingley.

        *** END OF THE PROJECT GUTENBERG EBOOK ${title.uppercase()} ***
    """.trimIndent()

    fun gutendexHtmlBook(title: String = "Pride and Prejudice"): String = """
        <!DOCTYPE html>
        <html>
        <head><title>$title</title></head>
        <body>
          <h1>$title</h1>
          <h2>Chapter 1</h2>
          <p>It is a truth universally acknowledged, that a single man in possession of a good fortune, must be in want of a wife.</p>
        </body>
        </html>
    """.trimIndent()
}
