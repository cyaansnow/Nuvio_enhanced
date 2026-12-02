package com.nuvio.plus.feature.music

import com.nuvio.plus.core.network.HttpClientProvider
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.concurrent.ConcurrentHashMap

enum class YtMusicItemKind {
    SONG,
    VIDEO,
    ALBUM,
    ARTIST,
    PLAYLIST,
    UNKNOWN,
}

data class YtMusicRef(
    val id: String,
    val name: String,
)

data class YtMusicItem(
    val kind: YtMusicItemKind,
    val id: String,
    val title: String,
    val videoId: String? = null,
    val playlistId: String? = null,
    val artists: List<YtMusicRef> = emptyList(),
    val album: YtMusicRef? = null,
    val coverUrl: String = "",
    val durationSeconds: Int = 0,
    val plays: String? = null,
    val subtitle: String = "",
    val explicit: Boolean = false,
) {
    val playable: Boolean get() = !videoId.isNullOrBlank()
    val artistNames: String
        get() = artists.map { it.name.trim() }.filter { it.isNotBlank() }.joinToString(", ")

    fun toMusicTrack(
        fallbackArtist: String? = null,
        fallbackAlbum: String? = null,
        fallbackCoverUrl: String? = null,
    ): MusicTrack? {
        val vid = videoId?.takeIf { it.isNotBlank() } ?: return null
        val resolvedArtist = artistNames.ifBlank { fallbackArtist?.takeIf { it.isNotBlank() } ?: "Music" }
        val resolvedAlbum = album?.name?.takeIf { it.isNotBlank() } ?: fallbackAlbum?.takeIf { it.isNotBlank() } ?: "Single"
        val art = YtMusicJsonParser.sizedArt(coverUrl.ifBlank { fallbackCoverUrl.orEmpty() }, 600)
        return MusicTrack(
            id = "yt:$vid",
            title = title,
            artist = resolvedArtist,
            artistId = artists.firstOrNull()?.id.orEmpty(),
            album = resolvedAlbum,
            albumId = album?.id.orEmpty(),
            coverUrl = art,
            durationSeconds = durationSeconds,
            explicit = explicit,
        )
    }
}

data class YtMusicShelf(
    val title: String,
    val items: List<YtMusicItem>,
    val strapline: String? = null,
    val moreBrowseId: String? = null,
    val moreParams: String? = null,
    val isGrid: Boolean = false,
)

data class YtMusicMood(
    val title: String,
    val browseId: String,
    val params: String? = null,
    val colorArgb: Long? = null,
)

data class YtMusicHome(
    val shelves: List<YtMusicShelf> = emptyList(),
    val moods: List<YtMusicMood> = emptyList(),
)

data class YtMusicSearchResult(
    val topResult: YtMusicItem? = null,
    val shelves: List<YtMusicShelf> = emptyList(),
)

data class YtMusicCollection(
    val kind: YtMusicItemKind,
    val id: String,
    val title: String,
    val subtitle: String,
    val coverUrl: String,
    val tracks: List<MusicTrack>,
)

/**
 * Pure JSON parser for YouTube Music Web Innertube (`music.youtube.com` / `WEB_REMIX`) responses,
 * modeled directly after VyseTV's `YtMusic` parser.
 */
object YtMusicJsonParser {

    internal data class ParsedHomePage(
        val home: YtMusicHome,
        val continuationToken: String?,
    )

    internal data class ParsedHomeContinuation(
        val shelves: List<YtMusicShelf>,
        val continuationToken: String?,
    )

    internal data class ParsedPlaylistSlice(
        val id: String,
        val title: String,
        val subtitle: String,
        val coverUrl: String,
        val tracks: List<MusicTrack>,
        val continuationToken: String?,
    )

    fun parseObjectOrNull(raw: String): JsonObject? {
        if (raw.isBlank()) return null
        return runCatching {
            HttpClientProvider.json.parseToJsonElement(raw).jsonObject
        }.getOrNull()
    }

    internal fun extractVisitorData(root: JsonObject): String? =
        dig(root, "responseContext", "visitorData").asStringOrNull()

    internal fun parseHome(root: JsonObject): ParsedHomePage {
        val sectionList = dig(
            root,
            "contents", "singleColumnBrowseResultsRenderer", "tabs", 0,
            "tabRenderer", "content", "sectionListRenderer",
        ) as? JsonObject
        val shelves = parseShelves(sectionList?.get("contents"))
        val moods = mutableListOf<YtMusicMood>()
        for (chipWrapper in asArray(dig(sectionList, "header", "chipCloudRenderer", "chips"))) {
            val chip = (chipWrapper as? JsonObject)?.get("chipCloudChipRenderer") as? JsonObject ?: continue
            val title = extractText(chip["text"])?.takeIf { it.isNotBlank() } ?: continue
            val ep = dig(chip, "navigationEndpoint", "browseEndpoint") as? JsonObject ?: continue
            val params = ep["params"].asStringOrNull() ?: continue
            moods.add(
                YtMusicMood(
                    title = title,
                    browseId = ep["browseId"].asStringOrNull() ?: "FEmusic_home",
                    params = params,
                ),
            )
        }
        val token = dig(sectionList, "continuations", 0, "nextContinuationData", "continuation").asStringOrNull()
        return ParsedHomePage(
            home = YtMusicHome(shelves = shelves, moods = moods),
            continuationToken = token,
        )
    }

    internal fun parseHomeContinuation(root: JsonObject): ParsedHomeContinuation {
        val cont = dig(root, "continuationContents", "sectionListContinuation") as? JsonObject
        return ParsedHomeContinuation(
            shelves = parseShelves(cont?.get("contents")),
            continuationToken = dig(cont, "continuations", 0, "nextContinuationData", "continuation").asStringOrNull(),
        )
    }

    fun parseSearch(root: JsonObject): YtMusicSearchResult {
        val sections = asArray(
            dig(
                root,
                "contents", "tabbedSearchResultsRenderer", "tabs", 0,
                "tabRenderer", "content", "sectionListRenderer", "contents",
            ),
        )
        var topResult: YtMusicItem? = null
        val shelves = mutableListOf<YtMusicShelf>()
        for (entry in sections) {
            val section = entry as? JsonObject ?: continue
            val card = section["musicCardShelfRenderer"] as? JsonObject
            if (card != null) {
                topResult = parseCardShelf(card)
                val nestedItems = asArray(card["contents"]).mapNotNull { nested ->
                    val parsed = parseResponsiveItem(dig(nested, "musicResponsiveListItemRenderer")) ?: return@mapNotNull null
                    val top = topResult
                    if (top != null && top.kind == YtMusicItemKind.ARTIST && parsed.artistNames.isBlank()) {
                        parsed.copy(artists = listOf(YtMusicRef(top.id, top.title)))
                    } else {
                        parsed
                    }
                }
                if (nestedItems.isNotEmpty()) {
                    shelves.add(YtMusicShelf(title = "Top result", items = nestedItems))
                }
                continue
            }
            val shelf = section["musicShelfRenderer"] as? JsonObject ?: continue
            val title = extractText(shelf["title"]).orEmpty()
            val items = asArray(shelf["contents"]).mapNotNull {
                parseResponsiveItem(dig(it, "musicResponsiveListItemRenderer"))
            }
            if (items.isNotEmpty()) {
                shelves.add(YtMusicShelf(title = title, items = items))
            }
        }
        return YtMusicSearchResult(topResult = topResult, shelves = shelves)
    }

    fun parseSearchOnly(root: JsonObject, forcedKind: YtMusicItemKind): List<YtMusicItem> {
        val sections = asArray(
            dig(
                root,
                "contents", "tabbedSearchResultsRenderer", "tabs", 0,
                "tabRenderer", "content", "sectionListRenderer", "contents",
            ),
        )
        val out = mutableListOf<YtMusicItem>()
        for (entry in sections) {
            for (content in asArray(dig(entry, "musicShelfRenderer", "contents"))) {
                val item = parseResponsiveItem(dig(content, "musicResponsiveListItemRenderer")) ?: continue
                out.add(if (item.kind == YtMusicItemKind.UNKNOWN) item.copy(kind = forcedKind) else item)
            }
        }
        return out
    }

    fun parseSuggestions(root: JsonObject): List<String> {
        val out = mutableListOf<String>()
        for (sec in asArray(root["contents"])) {
            for (item in asArray(dig(sec, "searchSuggestionsSectionRenderer", "contents"))) {
                val text = extractText(dig(item, "searchSuggestionRenderer", "suggestion"))
                if (!text.isNullOrBlank()) out.add(text)
            }
        }
        return out
    }

    fun parseShelvesPage(root: JsonObject): List<YtMusicShelf> {
        val tabs = dig(
            root,
            "contents", "singleColumnBrowseResultsRenderer", "tabs", 0,
            "tabRenderer", "content", "sectionListRenderer", "contents",
        )
        val out = parseShelves(tabs).toMutableList()
        for (section in asArray(tabs)) {
            val grid = dig(section, "gridRenderer") as? JsonObject ?: continue
            val items = asArray(grid["items"]).mapNotNull {
                parseTwoRowItem(dig(it, "musicTwoRowItemRenderer"))
            }
            if (items.isNotEmpty()) {
                val title = extractText(dig(grid, "header", "gridHeaderRenderer", "title")).orEmpty()
                out.add(YtMusicShelf(title = title, items = items, isGrid = true))
            }
        }
        return out
    }

    fun parseMoodsAndGenres(root: JsonObject): List<Pair<String, List<YtMusicMood>>> {
        val sections = asArray(
            dig(
                root,
                "contents", "singleColumnBrowseResultsRenderer", "tabs", 0,
                "tabRenderer", "content", "sectionListRenderer", "contents",
            ),
        )
        val out = mutableListOf<Pair<String, List<YtMusicMood>>>()
        for (section in sections) {
            val grid = dig(section, "gridRenderer") as? JsonObject ?: continue
            val groupTitle = extractText(dig(grid, "header", "gridHeaderRenderer", "title")).orEmpty()
            val items = mutableListOf<YtMusicMood>()
            for (cell in asArray(grid["items"])) {
                val button = dig(cell, "musicNavigationButtonRenderer") as? JsonObject ?: continue
                val name = extractText(button["buttonText"]) ?: continue
                val ep = dig(button, "clickCommand", "browseEndpoint") as? JsonObject ?: continue
                val color = (dig(button, "solid", "leftStripeColor") as? JsonPrimitive)?.longOrNull
                items.add(
                    YtMusicMood(
                        title = name,
                        browseId = ep["browseId"].asStringOrNull().orEmpty(),
                        params = ep["params"].asStringOrNull(),
                        colorArgb = color,
                    ),
                )
            }
            if (items.isNotEmpty()) {
                out.add(groupTitle to items)
            }
        }
        return out
    }

    fun parseAlbum(browseId: String, root: JsonObject): YtMusicCollection? {
        val tab = dig(
            root,
            "contents", "twoColumnBrowseResultsRenderer", "tabs", 0,
            "tabRenderer", "content", "sectionListRenderer", "contents", 0,
        )
        val header = firstOf(tab, "musicResponsiveHeaderRenderer", "musicDetailHeaderRenderer")
            ?: firstOf(root["header"], "musicDetailHeaderRenderer")
            ?: return null
        val title = extractText(header["title"]).orEmpty()
        val subtitleRuns = extractRuns(header["subtitle"])
        val cover = extractThumbnail(header["thumbnail"]).orEmpty()
        var artists = extractRuns(header["straplineTextOne"])
            .filter { it.artistId != null }
            .map { YtMusicRef(it.artistId!!, it.text) }
        if (artists.isEmpty()) {
            artists = subtitleRuns.filter { it.artistId != null }.map { YtMusicRef(it.artistId!!, it.text) }
        }
        val artistNames = artists.map { it.name }.filter { it.isNotBlank() }.joinToString(", ")
        val secondSubtitle = extractText(header["secondSubtitle"]).orEmpty()
        val shelf = dig(
            root,
            "contents", "twoColumnBrowseResultsRenderer", "secondaryContents",
            "sectionListRenderer", "contents", 0, "musicShelfRenderer",
        )
        val tracks = asArray(dig(shelf, "contents")).mapNotNull { entry ->
            val item = parseResponsiveItem(dig(entry, "musicResponsiveListItemRenderer")) ?: return@mapNotNull null
            item.toMusicTrack(
                fallbackArtist = artistNames.ifBlank { null },
                fallbackAlbum = title.ifBlank { null },
                fallbackCoverUrl = cover,
            )
        }
        return YtMusicCollection(
            kind = YtMusicItemKind.ALBUM,
            id = browseId,
            title = title.ifBlank { "Album" },
            subtitle = listOfNotNull(
                artistNames.takeIf { it.isNotBlank() },
                secondSubtitle.takeIf { it.isNotBlank() },
            ).joinToString(" • "),
            coverUrl = sizedArt(cover, 600),
            tracks = tracks,
        )
    }

    internal fun parsePlaylistInitial(browseId: String, root: JsonObject): ParsedPlaylistSlice? {
        val tab = dig(
            root,
            "contents", "twoColumnBrowseResultsRenderer", "tabs", 0,
            "tabRenderer", "content", "sectionListRenderer", "contents", 0,
        )
        val rawHeader = firstOf(tab, "musicResponsiveHeaderRenderer", "musicEditablePlaylistDetailHeaderRenderer")
            ?: firstOf(root["header"], "musicDetailHeaderRenderer")
            ?: return null
        val header = (rawHeader["header"] as? JsonObject)?.let {
            firstOf(it, "musicResponsiveHeaderRenderer", "musicDetailHeaderRenderer")
        } ?: rawHeader
        val title = extractText(header["title"]).orEmpty()
        val author = extractRuns(header["straplineTextOne"]).joinToString("") { it.text }.ifBlank {
            dig(header, "facepile", "avatarStackViewModel", "text", "content").asStringOrNull().orEmpty()
        }
        val sub = extractText(header["subtitle"]).orEmpty()
        val second = extractText(header["secondSubtitle"]).orEmpty()
        val cover = extractThumbnail(header["thumbnail"]).orEmpty()
        val secondaryFirst = dig(
            root,
            "contents", "twoColumnBrowseResultsRenderer", "secondaryContents",
            "sectionListRenderer", "contents", 0,
        )
        val shelf = firstOf(secondaryFirst, "musicPlaylistShelfRenderer", "musicShelfRenderer")
        val (tracks, cont) = parsePlaylistItemsAndToken(dig(shelf, "contents"), cover)
        val token = cont ?: dig(shelf, "continuations", 0, "nextContinuationData", "continuation").asStringOrNull()
        return ParsedPlaylistSlice(
            id = browseId.removePrefix("VL"),
            title = title.ifBlank { "Playlist" },
            subtitle = listOfNotNull(
                author.takeIf { it.isNotBlank() },
                (second.ifBlank { sub }).takeIf { it.isNotBlank() },
            ).joinToString(" • "),
            coverUrl = sizedArt(cover, 600),
            tracks = tracks,
            continuationToken = token,
        )
    }

    internal fun parsePlaylistContinuation(root: JsonObject, fallbackCoverUrl: String): Pair<List<MusicTrack>, String?> {
        val items = dig(root, "onResponseReceivedActions", 0, "appendContinuationItemsAction", "continuationItems")
            ?: dig(root, "continuationContents", "musicPlaylistShelfContinuation", "contents")
        return parsePlaylistItemsAndToken(items, fallbackCoverUrl)
    }

    fun parseArtist(artistId: String, root: JsonObject): YtMusicCollection? {
        val header = firstOf(
            root["header"],
            "musicImmersiveHeaderRenderer",
            "musicVisualHeaderRenderer",
            "musicHeaderRenderer",
        ) ?: return null
        val name = extractText(header["title"]).orEmpty()
        val cover = (extractThumbnail(header["thumbnail"]) ?: extractThumbnail(header["foregroundThumbnail"])).orEmpty()
        val listeners = extractText(header["monthlyListenerCount"])
            ?: extractText(dig(header, "subscriptionButton", "subscribeButtonRenderer", "shortSubscriberCountText"))
        val sections = asArray(
            dig(
                root,
                "contents", "singleColumnBrowseResultsRenderer", "tabs", 0,
                "tabRenderer", "content", "sectionListRenderer", "contents",
            ),
        )
        val tracks = mutableListOf<MusicTrack>()
        for (section in sections) {
            val shelf = (section as? JsonObject)?.get("musicShelfRenderer") as? JsonObject
            if (shelf != null) {
                for (entry in asArray(shelf["contents"])) {
                    val item = parseResponsiveItem(dig(entry, "musicResponsiveListItemRenderer")) ?: continue
                    item.toMusicTrack(
                        fallbackArtist = name.ifBlank { null },
                        fallbackCoverUrl = cover,
                    )?.let(tracks::add)
                }
            }
        }
        return YtMusicCollection(
            kind = YtMusicItemKind.ARTIST,
            id = artistId,
            title = name.ifBlank { "Artist" },
            subtitle = listeners.orEmpty(),
            coverUrl = sizedArt(cover, 600),
            tracks = tracks,
        )
    }

    fun parseRadioTracks(root: JsonObject): List<MusicTrack> {
        val panel = dig(
            root,
            "contents", "singleColumnMusicWatchNextResultsRenderer", "tabbedRenderer",
            "watchNextTabbedResultsRenderer", "tabs", 0, "tabRenderer", "content",
            "musicQueueRenderer", "content", "playlistPanelRenderer", "contents",
        )
        return asArray(panel).mapNotNull { entry ->
            val renderer = dig(entry, "playlistPanelVideoRenderer") as? JsonObject
                ?: dig(entry, "playlistPanelVideoWrapperRenderer", "primaryRenderer", "playlistPanelVideoRenderer") as? JsonObject
                ?: return@mapNotNull null
            val vid = renderer["videoId"].asStringOrNull() ?: return@mapNotNull null
            val title = extractText(renderer["title"]).orEmpty().takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val by = extractRuns(renderer["longBylineText"])
            val artists = by.filter { it.artistId != null }.map { YtMusicRef(it.artistId!!, it.text) }
            val album = by.firstOrNull { it.albumId != null }?.let { YtMusicRef(it.albumId!!, it.text) }
            val words = by.map { it.text }.filter { it.isNotBlank() && it.trim() != "•" }
            val finalArtists = if (artists.isNotEmpty()) {
                artists
            } else if (words.isNotEmpty()) {
                listOf(YtMusicRef("", words.first()))
            } else {
                emptyList()
            }
            val thumb = extractThumbnailList(dig(renderer, "thumbnail", "thumbnails")).orEmpty()
            val duration = parseDurationSeconds(extractText(renderer["lengthText"]))
            val explicit = asArray(renderer["badges"]).any {
                dig(it, "musicInlineBadgeRenderer", "icon", "iconType").asStringOrNull() == "MUSIC_EXPLICIT_BADGE"
            }
            YtMusicItem(
                kind = YtMusicItemKind.SONG,
                id = vid,
                videoId = vid,
                title = title,
                artists = finalArtists,
                album = album,
                coverUrl = thumb,
                durationSeconds = duration,
                explicit = explicit,
            ).toMusicTrack()
        }
    }

    fun parseLyricsBrowseId(nextRoot: JsonObject): String? {
        val tabs = asArray(
            dig(
                nextRoot,
                "contents", "singleColumnMusicWatchNextResultsRenderer", "tabbedRenderer",
                "watchNextTabbedResultsRenderer", "tabs",
            ),
        )
        for (entry in tabs) {
            val tab = (entry as? JsonObject)?.get("tabRenderer") as? JsonObject ?: continue
            val browseId = dig(tab, "endpoint", "browseEndpoint", "browseId").asStringOrNull() ?: continue
            val title = tab["title"].asStringOrNull()
            if (browseId.startsWith("MPLYt") || title.equals("Lyrics", ignoreCase = true)) {
                return browseId
            }
        }
        return null
    }

    fun parseLyricsText(browseRoot: JsonObject): String? {
        val sections = asArray(
            dig(
                browseRoot,
                "contents", "sectionListRenderer", "contents",
            ),
        )
        for (sec in sections) {
            val desc = (sec as? JsonObject)?.get("musicDescriptionShelfRenderer") as? JsonObject ?: continue
            val text = extractText(desc["description"])?.trim()
            if (!text.isNullOrBlank()) return text
        }
        return null
    }

    private fun parsePlaylistItemsAndToken(contents: JsonElement?, fallbackCoverUrl: String): Pair<List<MusicTrack>, String?> {
        val tracks = mutableListOf<MusicTrack>()
        var nextToken: String? = null
        for (entry in asArray(contents)) {
            val item = parseResponsiveItem(dig(entry, "musicResponsiveListItemRenderer"))
            if (item != null) {
                item.toMusicTrack(fallbackCoverUrl = fallbackCoverUrl)?.let(tracks::add)
            }
            val t = dig(entry, "continuationItemRenderer", "continuationEndpoint", "continuationCommand", "token").asStringOrNull()
            if (!t.isNullOrBlank()) nextToken = t
        }
        return tracks to nextToken
    }

    private fun parseShelves(contents: JsonElement?): List<YtMusicShelf> {
        val out = mutableListOf<YtMusicShelf>()
        for (entry in asArray(contents)) {
            val obj = entry as? JsonObject ?: continue
            val carousel = obj["musicCarouselShelfRenderer"] as? JsonObject
            if (carousel != null) {
                parseCarouselShelf(carousel)?.let(out::add)
                continue
            }
            val shelf = obj["musicShelfRenderer"] as? JsonObject
            if (shelf != null) {
                val items = asArray(shelf["contents"]).mapNotNull {
                    parseResponsiveItem(dig(it, "musicResponsiveListItemRenderer"))
                }
                if (items.isNotEmpty()) {
                    out.add(YtMusicShelf(title = extractText(shelf["title"]).orEmpty(), items = items))
                }
            }
        }
        return out
    }

    private fun parseCarouselShelf(carousel: JsonObject): YtMusicShelf? {
        val header = dig(carousel, "header", "musicCarouselShelfBasicHeaderRenderer")
        val title = extractText(dig(header, "title")).orEmpty()
        val strapline = extractText(dig(header, "strapline"))
        val moreEp = (dig(header, "moreContentButton", "buttonRenderer", "navigationEndpoint", "browseEndpoint")
            ?: dig(header, "title", "runs", 0, "navigationEndpoint", "browseEndpoint")) as? JsonObject
        val items = asArray(carousel["contents"]).mapNotNull { entry ->
            parseTwoRowItem(dig(entry, "musicTwoRowItemRenderer"))
                ?: parseResponsiveItem(dig(entry, "musicResponsiveListItemRenderer"))
        }
        if (items.isEmpty()) return null
        return YtMusicShelf(
            title = title,
            items = items,
            strapline = strapline,
            moreBrowseId = moreEp?.get("browseId").asStringOrNull(),
            moreParams = moreEp?.get("params").asStringOrNull(),
        )
    }

    private fun parseCardShelf(card: JsonObject): YtMusicItem? {
        val title = extractText(card["title"])?.takeIf { it.isNotBlank() } ?: return null
        val ep = dig(card, "title", "runs", 0, "navigationEndpoint")
        val sub = extractRuns(card["subtitle"])
        val thumb = extractThumbnail(card["thumbnail"]).orEmpty()
        return parseFromEndpoint(ep, title, sub, thumb)
    }

    internal fun parseTwoRowItem(element: JsonElement?): YtMusicItem? {
        val obj = element as? JsonObject ?: return null
        val title = extractText(obj["title"])?.takeIf { it.isNotBlank() } ?: return null
        val sub = extractRuns(obj["subtitle"])
        val thumb = extractThumbnail(obj["thumbnailRenderer"]).orEmpty()
        val explicit = asArray(obj["subtitleBadges"]).any {
            dig(it, "musicInlineBadgeRenderer", "icon", "iconType").asStringOrNull() == "MUSIC_EXPLICIT_BADGE"
        }
        return parseFromEndpoint(obj["navigationEndpoint"], title, sub, thumb, explicit = explicit)
    }

    private fun parseFromEndpoint(
        epElement: JsonElement?,
        title: String,
        sub: List<TextRun>,
        coverUrl: String,
        explicit: Boolean = false,
    ): YtMusicItem? {
        val ep = epElement as? JsonObject ?: return null
        val watch = ep["watchEndpoint"] as? JsonObject
        val artists = sub.filter { it.artistId != null }.map { YtMusicRef(it.artistId!!, it.text) }
        val album = sub.firstOrNull { it.albumId != null }?.let { YtMusicRef(it.albumId!!, it.text) }
        val words = sub.map { it.text.trim() }.filter { it.isNotBlank() && it != "•" && it != "&" && it != "," }
        if (watch != null) {
            val videoId = watch["videoId"].asStringOrNull()
            if (!videoId.isNullOrBlank()) {
                val type = dig(
                    watch,
                    "watchEndpointMusicSupportedConfigs", "watchEndpointMusicConfig", "musicVideoType",
                ).asStringOrNull()
                val kind = if (type == "MUSIC_VIDEO_TYPE_ATV" || words.firstOrNull() == "Song") {
                    YtMusicItemKind.SONG
                } else {
                    YtMusicItemKind.VIDEO
                }
                val finalArtists = if (artists.isNotEmpty()) {
                    artists
                } else {
                    listOfNotNull(words.firstOrNull { it != "Song" && it != "Video" }?.let { YtMusicRef("", it) })
                }
                return YtMusicItem(
                    kind = kind,
                    id = videoId,
                    videoId = videoId,
                    playlistId = watch["playlistId"].asStringOrNull(),
                    title = title,
                    artists = finalArtists,
                    album = album,
                    coverUrl = sizedArt(coverUrl, 600),
                    subtitle = words.joinToString(" · "),
                    explicit = explicit,
                )
            }
        }
        val watchList = ep["watchPlaylistEndpoint"] as? JsonObject
        val watchPlaylistId = watchList?.get("playlistId").asStringOrNull()
        if (!watchPlaylistId.isNullOrBlank()) {
            return YtMusicItem(
                kind = YtMusicItemKind.PLAYLIST,
                id = watchPlaylistId,
                playlistId = watchPlaylistId,
                title = title,
                artists = artists,
                coverUrl = sizedArt(coverUrl, 600),
                subtitle = words.joinToString(" · "),
                explicit = explicit,
            )
        }
        val browse = ep["browseEndpoint"] as? JsonObject ?: return null
        val browseId = browse["browseId"].asStringOrNull() ?: return null
        val pageType = dig(
            browse,
            "browseEndpointContextSupportedConfigs", "browseEndpointContextMusicConfig", "pageType",
        ).asStringOrNull()
        val kind = when (pageType) {
            "MUSIC_PAGE_TYPE_ARTIST", "MUSIC_PAGE_TYPE_USER_CHANNEL", "MUSIC_PAGE_TYPE_LIBRARY_ARTIST" -> YtMusicItemKind.ARTIST
            "MUSIC_PAGE_TYPE_ALBUM", "MUSIC_PAGE_TYPE_AUDIOBOOK" -> YtMusicItemKind.ALBUM
            "MUSIC_PAGE_TYPE_PLAYLIST" -> YtMusicItemKind.PLAYLIST
            else -> when {
                browseId.startsWith("UC") -> YtMusicItemKind.ARTIST
                browseId.startsWith("MPRE") -> YtMusicItemKind.ALBUM
                browseId.startsWith("VL") -> YtMusicItemKind.PLAYLIST
                else -> YtMusicItemKind.UNKNOWN
            }
        }
        return YtMusicItem(
            kind = kind,
            id = if (kind == YtMusicItemKind.PLAYLIST && browseId.startsWith("VL")) browseId.removePrefix("VL") else browseId,
            title = title,
            artists = artists,
            coverUrl = sizedArt(coverUrl, 600),
            subtitle = words.joinToString(" · "),
            explicit = explicit,
        )
    }

    internal fun parseResponsiveItem(element: JsonElement?): YtMusicItem? {
        val obj = element as? JsonObject ?: return null
        val flexColumns = asArray(obj["flexColumns"]).map { col ->
            extractRuns(dig(col, "musicResponsiveListItemFlexColumnRenderer", "text"))
        }
        val titleRuns = flexColumns.firstOrNull().orEmpty()
        if (titleRuns.isEmpty()) return null
        val title = titleRuns.joinToString("") { it.text }.trim()
        if (title.isBlank()) return null

        val rest = flexColumns.drop(1).flatten()
        val thumb = extractThumbnail(obj["thumbnail"]).orEmpty()
        val explicit = asArray(obj["badges"]).any {
            dig(it, "musicInlineBadgeRenderer", "icon", "iconType").asStringOrNull() == "MUSIC_EXPLICIT_BADGE"
        }
        val fixedDuration = extractText(
            dig(obj, "fixedColumns", 0, "musicResponsiveListItemFixedColumnRenderer", "text"),
        )
        val videoId = dig(obj, "playlistItemData", "videoId").asStringOrNull()
            ?: dig(
                obj,
                "overlay", "musicItemThumbnailOverlayRenderer", "content",
                "musicPlayButtonRenderer", "playNavigationEndpoint", "watchEndpoint", "videoId",
            ).asStringOrNull()
            ?: dig(
                obj,
                "flexColumns", 0, "musicResponsiveListItemFlexColumnRenderer", "text",
                "runs", 0, "navigationEndpoint", "watchEndpoint", "videoId",
            ).asStringOrNull()

        val rowBrowse = dig(obj, "navigationEndpoint", "browseEndpoint") as? JsonObject
        if (rowBrowse != null && videoId == null) {
            return parseFromEndpoint(
                buildJsonObject { put("browseEndpoint", rowBrowse) },
                title = title,
                sub = rest,
                coverUrl = thumb,
                explicit = explicit,
            )
        }
        if (videoId.isNullOrBlank()) return null

        val words = rest.map { it.text.trim() }
            .filter { it.isNotBlank() && it != "•" && it != "&" && it != "," }
        val durationText = (listOfNotNull(fixedDuration?.trim()) + words)
            .firstOrNull { DURATION_REGEX.matches(it) }
        val durationSeconds = parseDurationSeconds(durationText)
        val artists = rest.filter { it.artistId != null }.map { YtMusicRef(it.artistId!!, it.text) }
        val album = rest.firstOrNull { it.albumId != null }?.let { YtMusicRef(it.albumId!!, it.text) }
        val videoType = dig(
            obj,
            "overlay", "musicItemThumbnailOverlayRenderer", "content",
            "musicPlayButtonRenderer", "playNavigationEndpoint", "watchEndpoint",
            "watchEndpointMusicSupportedConfigs", "watchEndpointMusicConfig", "musicVideoType",
        ).asStringOrNull()
        val kind = if (words.firstOrNull() == "Video" ||
            videoType == "MUSIC_VIDEO_TYPE_UGC" ||
            videoType == "MUSIC_VIDEO_TYPE_OMV"
        ) {
            YtMusicItemKind.VIDEO
        } else {
            YtMusicItemKind.SONG
        }
        val plays = words.firstOrNull { PLAYS_REGEX.containsMatchIn(it) }
        val finalArtists = if (artists.isNotEmpty()) {
            artists
        } else {
            words.filter {
                it != "Song" && it != "Video" && it != durationText &&
                    !PLAYS_REGEX.containsMatchIn(it) && it != album?.name
            }.take(1).map { YtMusicRef("", it) }
        }
        return YtMusicItem(
            kind = kind,
            id = videoId,
            videoId = videoId,
            title = title,
            artists = finalArtists,
            album = album,
            coverUrl = sizedArt(thumb, 600),
            durationSeconds = durationSeconds,
            plays = plays,
            subtitle = words.joinToString(" · "),
            explicit = explicit,
        )
    }

    internal fun parseDurationSeconds(text: String?): Int {
        val raw = text?.trim()?.takeIf { it.isNotEmpty() } ?: return 0
        val parts = raw.split(":").mapNotNull { it.toIntOrNull() }
        if (parts.isEmpty()) return 0
        return parts.fold(0) { acc, part -> acc * 60 + part }
    }

    internal fun sizedArt(url: String?, size: Int): String {
        val raw = url?.trim().orEmpty()
        if (raw.isEmpty()) return ""
        val normalized = if (raw.startsWith("//")) "https:$raw" else raw
        if ("googleusercontent.com" in normalized || "ggpht.com" in normalized) {
            val replaced = normalized
                .replace(ART_WH_REGEX, "=w$size-h$size")
                .replace(ART_S_REGEX, "=s$size")
            return if ("=w$size" in replaced || "=s$size" in replaced) {
                replaced
            } else {
                "$replaced=w$size-h$size-l90-rj"
            }
        }
        return normalized
    }

    private data class TextRun(
        val text: String,
        val artistId: String? = null,
        val albumId: String? = null,
    )

    private fun extractText(element: JsonElement?): String? {
        val obj = element as? JsonObject ?: return null
        obj["simpleText"].asStringOrNull()?.let { return it }
        val runs = obj["runs"] as? JsonArray ?: return null
        return runs.joinToString("") { (it as? JsonObject)?.get("text").asStringOrNull().orEmpty() }
    }

    private fun extractRuns(element: JsonElement?): List<TextRun> {
        val runs = asArray(dig(element, "runs"))
        return runs.mapNotNull { entry ->
            val obj = entry as? JsonObject ?: return@mapNotNull null
            val text = obj["text"].asStringOrNull().orEmpty()
            val browse = dig(obj, "navigationEndpoint", "browseEndpoint") as? JsonObject
            var artistId: String? = null
            var albumId: String? = null
            if (browse != null) {
                val id = browse["browseId"].asStringOrNull()
                val pageType = dig(
                    browse,
                    "browseEndpointContextSupportedConfigs", "browseEndpointContextMusicConfig", "pageType",
                ).asStringOrNull()
                if (pageType == "MUSIC_PAGE_TYPE_ALBUM" || (pageType == null && id?.startsWith("MPRE") == true)) {
                    albumId = id
                } else if (
                    pageType == "MUSIC_PAGE_TYPE_ARTIST" ||
                    pageType == "MUSIC_PAGE_TYPE_USER_CHANNEL" ||
                    (pageType == null && id?.startsWith("UC") == true)
                ) {
                    artistId = id
                }
            }
            TextRun(text = text, artistId = artistId, albumId = albumId)
        }
    }

    private fun extractThumbnail(element: JsonElement?): String? {
        val list = dig(element, "musicThumbnailRenderer", "thumbnail", "thumbnails")
            ?: dig(element, "croppedSquareThumbnailRenderer", "thumbnail", "thumbnails")
            ?: dig(element, "thumbnails")
            ?: dig(element, "thumbnail", "thumbnails")
        return extractThumbnailList(list)
    }

    private fun extractThumbnailList(element: JsonElement?): String? {
        val array = element as? JsonArray ?: return null
        val url = (array.lastOrNull() as? JsonObject)?.get("url").asStringOrNull() ?: return null
        return if (url.startsWith("//")) "https:$url" else url
    }

    private fun firstOf(element: JsonElement?, vararg keys: String): JsonObject? {
        val obj = element as? JsonObject ?: return null
        for (key in keys) {
            val match = obj[key] as? JsonObject
            if (match != null) return match
        }
        return null
    }

    private fun asArray(element: JsonElement?): JsonArray = element as? JsonArray ?: JsonArray(emptyList())

    private fun JsonElement?.asStringOrNull(): String? =
        (this as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() && it != "null" }

    private fun dig(element: JsonElement?, vararg path: Any): JsonElement? {
        var current: JsonElement? = element
        for (segment in path) {
            current = when (segment) {
                is String -> (current as? JsonObject)?.get(segment)
                is Int -> (current as? JsonArray)?.getOrNull(segment)
                else -> null
            } ?: return null
        }
        return current
    }

    private val DURATION_REGEX = Regex("""^\d{1,2}(:\d{2}){1,2}$""")
    private val PLAYS_REGEX = Regex("""(plays|views)$""")
    private val ART_WH_REGEX = Regex("""=w\d+-h\d+""")
    private val ART_S_REGEX = Regex("""=s\d+""")
}

/**
 * Direct client for YouTube Music's Web Innertube API (`music.youtube.com`, `WEB_REMIX` client 67),
 * powering home shelves, moods/genres, charts, autocomplete suggestions, clean song/album/artist search,
 * and audio radio queues.
 */
class YtMusicClient(
    private val httpClient: HttpClient = HttpClientProvider.client,
) {
    private data class CacheEntry(
        val storedAtMs: Long,
        val value: Any,
    )

    @Volatile
    private var visitorData: String? = null
    private val cache = ConcurrentHashMap<String, CacheEntry>()

    suspend fun getHome(forceRefresh: Boolean = false): YtMusicHome {
        if (!forceRefresh) {
            cachedValue<YtMusicHome>("home", HOME_CACHE_TTL_MS)?.let { return it }
        }
        val firstJson = post("browse", buildJsonObject { put("browseId", "FEmusic_home") }) ?: return YtMusicHome()
        val parsed = YtMusicJsonParser.parseHome(firstJson)
        val allShelves = parsed.home.shelves.toMutableList()
        var token = parsed.continuationToken
        var page = 0
        while (page < 3 && !token.isNullOrBlank()) {
            val encoded = URLEncoder.encode(token, StandardCharsets.UTF_8.name())
            val nextJson = runCatching {
                post("browse", buildJsonObject {}, query = "&ctoken=$encoded&continuation=$encoded&type=next")
            }.getOrNull() ?: break
            val cont = YtMusicJsonParser.parseHomeContinuation(nextJson)
            allShelves.addAll(cont.shelves)
            token = cont.continuationToken
            page += 1
        }
        val home = YtMusicHome(shelves = allShelves, moods = parsed.home.moods)
        if (home.shelves.isNotEmpty()) {
            cache["home"] = CacheEntry(System.currentTimeMillis(), home)
        }
        return home
    }

    suspend fun search(query: String): YtMusicSearchResult {
        val q = query.trim()
        if (q.isEmpty()) return YtMusicSearchResult()
        cachedValue<YtMusicSearchResult>("s/$q", SHORT_CACHE_TTL_MS)?.let { return it }
        val json = post("search", buildJsonObject { put("query", q) }) ?: return YtMusicSearchResult()
        val parsed = YtMusicJsonParser.parseSearch(json)
        if (parsed.topResult != null || parsed.shelves.isNotEmpty()) {
            cache["s/$q"] = CacheEntry(System.currentTimeMillis(), parsed)
        }
        return parsed
    }

    suspend fun searchOnly(query: String, kind: YtMusicItemKind): List<YtMusicItem> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val filterParam = SEARCH_FILTERS[kind] ?: return emptyList()
        cachedValue<List<YtMusicItem>>("s/${kind.name}/$q", SHORT_CACHE_TTL_MS)?.let { return it }
        val json = post(
            "search",
            buildJsonObject {
                put("query", q)
                put("params", filterParam)
            },
        ) ?: return emptyList()
        val parsed = YtMusicJsonParser.parseSearchOnly(json, forcedKind = kind)
        if (parsed.isNotEmpty()) {
            cache["s/${kind.name}/$q"] = CacheEntry(System.currentTimeMillis(), parsed)
        }
        return parsed
    }

    /**
     * Searches clean YouTube Music songs first, falling back to unfiltered YouTube Music playable results.
     */
    suspend fun searchTracks(query: String, limit: Int = 25): List<MusicTrack> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val songs = runCatching { searchOnly(q, YtMusicItemKind.SONG) }.getOrDefault(emptyList())
        val resolvedSongs = songs.mapNotNull { it.toMusicTrack() }
        if (resolvedSongs.isNotEmpty()) {
            return resolvedSongs.distinctBy { it.id }.take(limit)
        }
        val combined = search(q)
        val fallback = (listOfNotNull(combined.topResult) + combined.shelves.flatMap { it.items })
            .mapNotNull { it.toMusicTrack() }
        return fallback.distinctBy { it.id }.take(limit)
    }

    suspend fun suggestions(input: String): List<String> {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return emptyList()
        val json = runCatching {
            post("music/get_search_suggestions", buildJsonObject { put("input", trimmed) })
        }.getOrNull() ?: return emptyList()
        return YtMusicJsonParser.parseSuggestions(json)
    }

    suspend fun getShelvesPage(browseId: String, params: String? = null): List<YtMusicShelf> {
        val key = "p/$browseId/${params.orEmpty()}"
        cachedValue<List<YtMusicShelf>>(key, SHORT_CACHE_TTL_MS)?.let { return it }
        val json = post(
            "browse",
            buildJsonObject {
                put("browseId", browseId)
                params?.takeIf { it.isNotBlank() }?.let { put("params", it) }
            },
        ) ?: return emptyList()
        val shelves = YtMusicJsonParser.parseShelvesPage(json)
        if (shelves.isNotEmpty()) {
            cache[key] = CacheEntry(System.currentTimeMillis(), shelves)
        }
        return shelves
    }

    suspend fun getMoodsAndGenres(): List<Pair<String, List<YtMusicMood>>> {
        cachedValue<List<Pair<String, List<YtMusicMood>>>>("moods", MOODS_CACHE_TTL_MS)?.let { return it }
        val json = post("browse", buildJsonObject { put("browseId", "FEmusic_moods_and_genres") })
            ?: return emptyList()
        val groups = YtMusicJsonParser.parseMoodsAndGenres(json)
        if (groups.isNotEmpty()) {
            cache["moods"] = CacheEntry(System.currentTimeMillis(), groups)
        }
        return groups
    }

    suspend fun getCharts(): List<YtMusicShelf> = getShelvesPage("FEmusic_charts")
    suspend fun getNewReleases(): List<YtMusicShelf> = getShelvesPage("FEmusic_new_releases")

    suspend fun getAlbum(browseId: String): YtMusicCollection? {
        cachedValue<YtMusicCollection>("al/$browseId", SHORT_CACHE_TTL_MS)?.let { return it }
        val json = post("browse", buildJsonObject { put("browseId", browseId) }) ?: return null
        val album = YtMusicJsonParser.parseAlbum(browseId, json)
        if (album != null) {
            cache["al/$browseId"] = CacheEntry(System.currentTimeMillis(), album)
        }
        return album
    }

    suspend fun getPlaylist(id: String, limit: Int = 200): YtMusicCollection? {
        val browseId = if (id.startsWith("VL")) id else "VL$id"
        cachedValue<YtMusicCollection>("pl/$browseId", SHORT_CACHE_TTL_MS)?.let { return it }
        val json = post("browse", buildJsonObject { put("browseId", browseId) }) ?: return null
        val initial = YtMusicJsonParser.parsePlaylistInitial(browseId, json) ?: return null
        val allTracks = initial.tracks.toMutableList()
        var token = initial.continuationToken
        while (!token.isNullOrBlank() && allTracks.size < limit) {
            val next = runCatching {
                post("browse", buildJsonObject { put("continuation", token) })
            }.getOrNull() ?: break
            val (moreTracks, nextToken) = YtMusicJsonParser.parsePlaylistContinuation(next, initial.coverUrl)
            if (moreTracks.isEmpty()) break
            allTracks.addAll(moreTracks)
            token = nextToken
        }
        val playlist = YtMusicCollection(
            kind = YtMusicItemKind.PLAYLIST,
            id = initial.id,
            title = initial.title,
            subtitle = initial.subtitle,
            coverUrl = initial.coverUrl,
            tracks = allTracks.take(limit),
        )
        cache["pl/$browseId"] = CacheEntry(System.currentTimeMillis(), playlist)
        return playlist
    }

    suspend fun getArtist(artistId: String): YtMusicCollection? {
        cachedValue<YtMusicCollection>("a/$artistId", SHORT_CACHE_TTL_MS)?.let { return it }
        val json = post("browse", buildJsonObject { put("browseId", artistId) }) ?: return null
        val artist = YtMusicJsonParser.parseArtist(artistId, json)
        if (artist != null) {
            cache["a/$artistId"] = CacheEntry(System.currentTimeMillis(), artist)
        }
        return artist
    }

    suspend fun getRadio(videoId: String, playlistId: String? = null): List<MusicTrack> {
        val cleanId = videoId.removePrefix("yt:")
        if (cleanId.isBlank()) return emptyList()
        val json = post(
            "next",
            buildJsonObject {
                put("videoId", cleanId)
                put("playlistId", playlistId ?: "RDAMVM$cleanId")
                put("isAudioOnly", true)
                put("tunerSettingValue", "AUTOMIX_SETTING_NORMAL")
                put("enablePersistentPlaylistPanel", true)
            },
        ) ?: return emptyList()
        return YtMusicJsonParser.parseRadioTracks(json)
    }

    suspend fun getLyrics(videoId: String): String? {
        val cleanId = videoId.removePrefix("yt:")
        if (cleanId.isBlank()) return null
        cachedValue<String>("ly/$cleanId", SHORT_CACHE_TTL_MS)?.let { return it }
        val nextJson = post(
            "next",
            buildJsonObject {
                put("videoId", cleanId)
                put("isAudioOnly", true)
            },
        ) ?: return null
        val browseId = YtMusicJsonParser.parseLyricsBrowseId(nextJson) ?: return null
        val browseJson = post("browse", buildJsonObject { put("browseId", browseId) }) ?: return null
        val text = YtMusicJsonParser.parseLyricsText(browseJson) ?: return null
        cache["ly/$cleanId"] = CacheEntry(System.currentTimeMillis(), text)
        return text
    }

    private suspend fun post(
        endpoint: String,
        body: JsonObject,
        query: String = "",
    ): JsonObject? {
        val clientVer = dynamicWebRemixVersion()
        val payload = buildJsonObject {
            for ((k, v) in body) {
                put(k, v)
            }
            putJsonObject("context") {
                putJsonObject("client") {
                    put("clientName", "WEB_REMIX")
                    put("clientVersion", clientVer)
                    put("hl", "en")
                    put("gl", "US")
                    visitorData?.takeIf { it.isNotBlank() }?.let { put("visitorData", it) }
                }
                putJsonObject("user") {}
            }
        }
        return try {
            val response = httpClient.post("$BASE_URL/$endpoint?prettyPrint=false$query") {
                contentType(ContentType.Application.Json)
                header(HttpHeaders.Origin, ORIGIN_URL)
                header(HttpHeaders.Referrer, "$ORIGIN_URL/")
                header(HttpHeaders.UserAgent, DESKTOP_USER_AGENT)
                header("X-Youtube-Client-Name", "67")
                header("X-Youtube-Client-Version", clientVer)
                visitorData?.takeIf { it.isNotBlank() }?.let { header("X-Goog-Visitor-Id", it) }
                setBody(payload.toString())
            }
            if (!response.status.isSuccess()) return null
            val root = YtMusicJsonParser.parseObjectOrNull(response.bodyAsText()) ?: return null
            if (visitorData == null) {
                visitorData = YtMusicJsonParser.extractVisitorData(root)
            }
            root
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T : Any> cachedValue(key: String, ttlMs: Long): T? {
        val entry = cache[key] ?: return null
        if (System.currentTimeMillis() - entry.storedAtMs >= ttlMs) {
            cache.remove(key)
            return null
        }
        return entry.value as? T
    }

    companion object {
        private const val BASE_URL = "https://music.youtube.com/youtubei/v1"
        private const val ORIGIN_URL = "https://music.youtube.com"
        private const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/137.0.0.0 Safari/537.36"
        private const val SHORT_CACHE_TTL_MS = 10L * 60L * 1000L
        private const val HOME_CACHE_TTL_MS = 30L * 60L * 1000L
        private const val MOODS_CACHE_TTL_MS = 6L * 60L * 60L * 1000L

        private val SEARCH_FILTERS = mapOf(
            YtMusicItemKind.SONG to "EgWKAQIIAWoMEA4QChADEAQQCRAF",
            YtMusicItemKind.VIDEO to "EgWKAQIQAWoMEA4QChADEAQQCRAF",
            YtMusicItemKind.ALBUM to "EgWKAQIYAWoMEA4QChADEAQQCRAF",
            YtMusicItemKind.ARTIST to "EgWKAQIgAWoMEA4QChADEAQQCRAF",
            YtMusicItemKind.PLAYLIST to "EgeKAQQoAEABagwQDhAKEAMQBBAJEAU=",
        )

        internal fun dynamicWebRemixVersion(): String {
            val date = LocalDate.now(ZoneOffset.UTC).minusDays(2)
            val mm = date.monthValue.toString().padStart(2, '0')
            val dd = date.dayOfMonth.toString().padStart(2, '0')
            return "1.${date.year}$mm$dd.01.00"
        }
    }
}
