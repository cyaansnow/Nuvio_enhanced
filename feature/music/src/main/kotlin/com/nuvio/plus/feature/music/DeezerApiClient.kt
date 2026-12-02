package com.nuvio.plus.feature.music

import com.nuvio.plus.core.network.HttpClientProvider
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

/**
 * Parses Deezer REST API JSON payloads into [MusicTrack], [MusicAlbum], [MusicArtist],
 * [MusicPlaylist], and [MusicGenre] models without throwing on malformed payloads.
 */
object DeezerJsonParser {

    fun parseTracks(json: String): List<MusicTrack> {
        val root = parseObjectOrNull(json) ?: return emptyList()
        val data = root["data"] as? JsonArray ?: return emptyList()
        return parseTrackArray(data)
    }

    fun parseAlbums(json: String): List<MusicAlbum> {
        val root = parseObjectOrNull(json) ?: return emptyList()
        val data = root["data"] as? JsonArray ?: return emptyList()
        return data.mapNotNull { (it as? JsonObject)?.let(::parseAlbumObject) }
    }

    fun parseArtists(json: String): List<MusicArtist> {
        val root = parseObjectOrNull(json) ?: return emptyList()
        val data = root["data"] as? JsonArray ?: return emptyList()
        return data.mapNotNull { (it as? JsonObject)?.let(::parseArtistObject) }
    }

    fun parsePlaylists(json: String): List<MusicPlaylist> {
        val root = parseObjectOrNull(json) ?: return emptyList()
        val data = root["data"] as? JsonArray ?: return emptyList()
        return data.mapNotNull { (it as? JsonObject)?.let(::parsePlaylistObject) }
    }

    fun parseGenres(json: String): List<MusicGenre> {
        val root = parseObjectOrNull(json) ?: return emptyList()
        val data = root["data"] as? JsonArray ?: return emptyList()
        return data.mapNotNull { (it as? JsonObject)?.let(::parseGenreObject) }
            .filter { it.id != "0" }
    }

    internal fun parseObjectOrNull(raw: String): JsonObject? {
        if (raw.isBlank()) return null
        return runCatching {
            HttpClientProvider.json.parseToJsonElement(raw).jsonObject
        }.getOrNull()
    }

    internal fun parseTrackArray(
        array: JsonArray,
        fallbackAlbum: MusicAlbum? = null,
    ): List<MusicTrack> = array.mapNotNull { element ->
        (element as? JsonObject)?.let { parseTrackObject(it, fallbackAlbum) }
    }

    internal fun parseTrackObject(
        obj: JsonObject,
        fallbackAlbum: MusicAlbum? = null,
    ): MusicTrack? {
        val id = obj.stringOrNull("id") ?: return null
        val albumObj = obj["album"] as? JsonObject
        val artistObj = obj["artist"] as? JsonObject

        val cover = firstNonBlankHttps(
            albumObj?.stringOrNull("cover_xl"),
            albumObj?.stringOrNull("cover_big"),
            albumObj?.stringOrNull("cover_medium"),
            albumObj?.stringOrNull("cover_small"),
            obj.stringOrNull("cover_xl"),
            obj.stringOrNull("cover_big"),
            obj.stringOrNull("cover_medium"),
            obj.stringOrNull("cover_small"),
            obj.stringOrNull("cover"),
            obj.stringOrNull("coverUrl"),
            fallbackAlbum?.coverUrl,
        )

        val explicitPrimitive = obj["explicit_lyrics"] as? JsonPrimitive ?: obj["explicit"] as? JsonPrimitive
        val isExplicit = explicitPrimitive?.booleanOrNull == true || explicitPrimitive?.intOrNull == 1

        return MusicTrack(
            id = id,
            title = obj.stringOrNull("title") ?: obj.stringOrNull("title_short") ?: "Unknown Track",
            artist = artistObj?.stringOrNull("name")
                ?: obj.stringOrNull("artist")
                ?: fallbackAlbum?.artistName
                ?: "Unknown Artist",
            artistId = artistObj?.stringOrNull("id")
                ?: obj.stringOrNull("artistId")
                ?: fallbackAlbum?.artistId
                ?: "",
            album = albumObj?.stringOrNull("title")
                ?: obj.stringOrNull("album")
                ?: fallbackAlbum?.title
                ?: "Single",
            albumId = albumObj?.stringOrNull("id")
                ?: obj.stringOrNull("albumId")
                ?: fallbackAlbum?.id
                ?: "",
            coverUrl = cover,
            durationSeconds = obj.intOrNull("duration") ?: obj.intOrNull("durationSeconds") ?: 0,
            explicit = isExplicit,
            previewUrl = obj.stringOrNull("preview") ?: obj.stringOrNull("previewUrl"),
            trackNumber = obj.intOrNull("track_position") ?: obj.intOrNull("trackNumber"),
        )
    }

    internal fun parseArtistObject(obj: JsonObject): MusicArtist? {
        val id = obj.stringOrNull("id") ?: return null
        val pic = firstNonBlankHttps(
            obj.stringOrNull("picture_xl"),
            obj.stringOrNull("picture_big"),
            obj.stringOrNull("picture_medium"),
            obj.stringOrNull("picture_small"),
            obj.stringOrNull("picture"),
            obj.stringOrNull("pictureUrl"),
        )
        return MusicArtist(
            id = id,
            name = obj.stringOrNull("name") ?: "Artist",
            pictureUrl = pic,
            fanCount = obj.intOrNull("nb_fan") ?: obj.intOrNull("nbFan") ?: obj.intOrNull("fanCount") ?: 0,
            albumCount = obj.intOrNull("nb_album") ?: obj.intOrNull("nbAlbum") ?: obj.intOrNull("albumCount") ?: 0,
        )
    }

    internal fun parseAlbumObject(obj: JsonObject): MusicAlbum? {
        val id = obj.stringOrNull("id") ?: return null
        val artistObj = obj["artist"] as? JsonObject
        val cover = firstNonBlankHttps(
            obj.stringOrNull("cover_xl"),
            obj.stringOrNull("cover_big"),
            obj.stringOrNull("cover_medium"),
            obj.stringOrNull("cover_small"),
            obj.stringOrNull("cover"),
            obj.stringOrNull("coverUrl"),
        )
        val embeddedTracks = extractEmbeddedTracks(obj["tracks"])
        return MusicAlbum(
            id = id,
            title = obj.stringOrNull("title") ?: "Album",
            artistName = artistObj?.stringOrNull("name") ?: obj.stringOrNull("artistName") ?: "Unknown Artist",
            artistId = artistObj?.stringOrNull("id") ?: obj.stringOrNull("artistId") ?: "",
            coverUrl = cover,
            releaseDate = obj.stringOrNull("release_date") ?: obj.stringOrNull("releaseDate") ?: "",
            trackCount = obj.intOrNull("nb_tracks")
                ?: obj.intOrNull("nbTracks")
                ?: obj.intOrNull("trackCount")
                ?: embeddedTracks.size,
            tracks = embeddedTracks,
        )
    }

    internal fun parsePlaylistObject(obj: JsonObject): MusicPlaylist? {
        val id = obj.stringOrNull("id") ?: return null
        val creatorObj = (obj["creator"] as? JsonObject) ?: (obj["user"] as? JsonObject)
        val cover = firstNonBlankHttps(
            obj.stringOrNull("picture_xl"),
            obj.stringOrNull("picture_big"),
            obj.stringOrNull("picture_medium"),
            obj.stringOrNull("picture_small"),
            obj.stringOrNull("picture"),
            obj.stringOrNull("coverUrl"),
        )
        val embeddedTracks = extractEmbeddedTracks(obj["tracks"])
        return MusicPlaylist(
            id = id,
            title = obj.stringOrNull("title") ?: "Playlist",
            description = obj.stringOrNull("description") ?: "",
            coverUrl = cover,
            trackCount = obj.intOrNull("nb_tracks")
                ?: obj.intOrNull("nbTracks")
                ?: obj.intOrNull("trackCount")
                ?: embeddedTracks.size,
            creatorName = creatorObj?.stringOrNull("name") ?: obj.stringOrNull("creatorName") ?: "Deezer",
            tracks = embeddedTracks,
        )
    }

    private fun parseGenreObject(obj: JsonObject): MusicGenre? {
        val id = obj.stringOrNull("id") ?: return null
        val pic = firstNonBlankHttps(
            obj.stringOrNull("picture_xl"),
            obj.stringOrNull("picture_big"),
            obj.stringOrNull("picture_medium"),
            obj.stringOrNull("picture_small"),
            obj.stringOrNull("picture"),
        )
        return MusicGenre(
            id = id,
            name = obj.stringOrNull("name") ?: "Genre",
            pictureUrl = pic,
        )
    }

    private fun extractEmbeddedTracks(tracksElement: JsonElement?): List<MusicTrack> {
        val dataArray = when (tracksElement) {
            is JsonObject -> tracksElement["data"] as? JsonArray
            is JsonArray -> tracksElement
            else -> null
        } ?: return emptyList()
        return parseTrackArray(dataArray)
    }

    private fun firstNonBlankHttps(vararg candidates: String?): String {
        val raw = candidates.firstOrNull { !it.isNullOrBlank() } ?: return ""
        return if (raw.startsWith("http://")) "https://" + raw.removePrefix("http://") else raw
    }

    private fun JsonObject.stringOrNull(key: String): String? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        return primitive.contentOrNull?.takeIf { it.isNotBlank() && it != "null" }
    }

    private fun JsonObject.intOrNull(key: String): Int? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        return primitive.intOrNull ?: primitive.contentOrNull?.toIntOrNull()
    }
}

/**
 * HTTP client for Deezer's public catalog, charts, search, and detail endpoints.
 */
class DeezerApiClient(
    private val httpClient: HttpClient = HttpClientProvider.client,
) {
    suspend fun getChartTracks(limit: Int = 50): List<MusicTrack> {
        val body = getRaw("/chart/0/tracks", mapOf("limit" to limit)) ?: return emptyList()
        return DeezerJsonParser.parseTracks(body)
    }

    suspend fun getChartAlbums(limit: Int = 50): List<MusicAlbum> {
        val body = getRaw("/chart/0/albums", mapOf("limit" to limit)) ?: return emptyList()
        return DeezerJsonParser.parseAlbums(body)
    }

    suspend fun getChartArtists(limit: Int = 50): List<MusicArtist> {
        val body = getRaw("/chart/0/artists", mapOf("limit" to limit)) ?: return emptyList()
        return DeezerJsonParser.parseArtists(body)
    }

    suspend fun getChartPlaylists(limit: Int = 50): List<MusicPlaylist> {
        val body = getRaw("/chart/0/playlists", mapOf("limit" to limit)) ?: return emptyList()
        return DeezerJsonParser.parsePlaylists(body)
    }

    suspend fun getNewReleases(limit: Int = 50): List<MusicAlbum> {
        val body = getRaw("/editorial/0/releases", mapOf("limit" to limit)) ?: return emptyList()
        return DeezerJsonParser.parseAlbums(body)
    }

    suspend fun getEditorialSelection(limit: Int = 50): List<MusicPlaylist> {
        val body = getRaw("/editorial/0/selection", mapOf("limit" to limit)) ?: return emptyList()
        return DeezerJsonParser.parsePlaylists(body)
    }

    suspend fun getHomeFeed(): MusicHomeFeed = coroutineScope {
        val tracks = async { getChartTracks(limit = 30) }
        val albums = async { getChartAlbums(limit = 20) }
        val artists = async { getChartArtists(limit = 20) }
        val playlists = async { getChartPlaylists(limit = 20) }
        MusicHomeFeed(
            tracks = tracks.await(),
            albums = albums.await(),
            artists = artists.await(),
            playlists = playlists.await(),
        )
    }

    suspend fun searchTracks(query: String, limit: Int = 30): List<MusicTrack> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val body = getRaw("/search", mapOf("q" to q, "limit" to limit)) ?: return emptyList()
        return DeezerJsonParser.parseTracks(body)
    }

    suspend fun searchArtists(query: String, limit: Int = 20): List<MusicArtist> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val body = getRaw("/search/artist", mapOf("q" to q, "limit" to limit)) ?: return emptyList()
        return DeezerJsonParser.parseArtists(body)
    }

    suspend fun searchAlbums(query: String, limit: Int = 20): List<MusicAlbum> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val body = getRaw("/search/album", mapOf("q" to q, "limit" to limit)) ?: return emptyList()
        return DeezerJsonParser.parseAlbums(body)
    }

    suspend fun searchPlaylists(query: String, limit: Int = 20): List<MusicPlaylist> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val body = getRaw("/search/playlist", mapOf("q" to q, "limit" to limit)) ?: return emptyList()
        return DeezerJsonParser.parsePlaylists(body)
    }

    suspend fun searchAll(query: String): MusicSearchData {
        val q = query.trim()
        if (q.isEmpty()) return MusicSearchData.Empty
        return coroutineScope {
            val tracks = async { searchTracks(q) }
            val artists = async { searchArtists(q) }
            val albums = async { searchAlbums(q) }
            val playlists = async { searchPlaylists(q) }
            MusicSearchData(
                tracks = tracks.await(),
                artists = artists.await(),
                albums = albums.await(),
                playlists = playlists.await(),
            )
        }
    }

    suspend fun getArtistDetails(artistId: String): MusicArtistDetails? = coroutineScope {
        val artistBody = getRaw("/artist/$artistId") ?: return@coroutineScope null
        val artistObj = DeezerJsonParser.parseObjectOrNull(artistBody) ?: return@coroutineScope null
        val artist = DeezerJsonParser.parseArtistObject(artistObj) ?: return@coroutineScope null

        val topDeferred = async {
            getRaw("/artist/$artistId/top", mapOf("limit" to 50))
                ?.let(DeezerJsonParser::parseTracks).orEmpty()
        }
        val albumsDeferred = async {
            getRaw("/artist/$artistId/albums", mapOf("limit" to 50))
                ?.let(DeezerJsonParser::parseAlbums).orEmpty()
        }
        val relatedDeferred = async {
            getRaw("/artist/$artistId/related", mapOf("limit" to 20))
                ?.let(DeezerJsonParser::parseArtists).orEmpty()
        }

        MusicArtistDetails(
            artist = artist,
            topTracks = topDeferred.await(),
            albums = albumsDeferred.await(),
            relatedArtists = relatedDeferred.await(),
        )
    }

    suspend fun getAlbumDetails(albumId: String): MusicAlbumDetails? {
        val albumBody = getRaw("/album/$albumId") ?: return null
        val albumObj = DeezerJsonParser.parseObjectOrNull(albumBody) ?: return null
        val album = DeezerJsonParser.parseAlbumObject(albumObj) ?: return null

        val embedded = (albumObj["tracks"] as? JsonObject)?.get("data") as? JsonArray
        val tracks = if (embedded != null) {
            DeezerJsonParser.parseTrackArray(embedded, fallbackAlbum = album)
        } else {
            val tracksBody = getRaw("/album/$albumId/tracks", mapOf("limit" to 100))
            val tracksObj = tracksBody?.let(DeezerJsonParser::parseObjectOrNull)
            val data = tracksObj?.get("data") as? JsonArray
            if (data != null) DeezerJsonParser.parseTrackArray(data, fallbackAlbum = album) else emptyList()
        }

        return MusicAlbumDetails(album = album, tracks = tracks)
    }

    suspend fun getPlaylistDetails(playlistId: String): MusicPlaylistDetails? {
        val playlistBody = getRaw("/playlist/$playlistId") ?: return null
        val playlistObj = DeezerJsonParser.parseObjectOrNull(playlistBody) ?: return null
        val playlist = DeezerJsonParser.parsePlaylistObject(playlistObj) ?: return null

        val embedded = (playlistObj["tracks"] as? JsonObject)?.get("data") as? JsonArray
        val tracks = if (embedded != null) {
            DeezerJsonParser.parseTrackArray(embedded)
        } else {
            getRaw("/playlist/$playlistId/tracks", mapOf("limit" to 100))
                ?.let(DeezerJsonParser::parseTracks).orEmpty()
        }

        return MusicPlaylistDetails(playlist = playlist, tracks = tracks)
    }

    suspend fun getGenres(): List<MusicGenre> {
        val body = getRaw("/genre") ?: return emptyList()
        return DeezerJsonParser.parseGenres(body)
    }

    suspend fun getGenreArtists(genreId: String): List<MusicArtist> {
        val body = getRaw("/genre/$genreId/artists", mapOf("limit" to 30)) ?: return emptyList()
        return DeezerJsonParser.parseArtists(body)
    }

    private suspend fun getRaw(
        path: String,
        queryParams: Map<String, Any> = emptyMap(),
    ): String? = try {
        val response = httpClient.get("$BASE_URL$path") {
            header(HttpHeaders.Accept, "application/json")
            header(HttpHeaders.UserAgent, USER_AGENT)
            for ((key, value) in queryParams) {
                parameter(key, value.toString())
            }
        }
        if (response.status.isSuccess()) response.bodyAsText() else null
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        null
    }

    companion object {
        private const val BASE_URL = "https://api.deezer.com"
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Mobile Safari/537.36"
    }
}
