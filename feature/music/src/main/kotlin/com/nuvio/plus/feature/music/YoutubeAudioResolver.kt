package com.nuvio.plus.feature.music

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
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/**
 * Resolves full-length YouTube audio streams via Innertube search + player endpoints,
 * falling back to [MusicTrack.previewUrl] if resolution fails.
 */
class YoutubeAudioResolver(
    private val httpClient: HttpClient = HttpClientProvider.client,
) {
    private val configMutex = Mutex()
    @Volatile
    private var cachedConfig: InnertubeConfig? = null

    private val videoIdCache = ConcurrentHashMap<String, String>()
    private val streamCache = ConcurrentHashMap<String, CachedStream>()

    fun invalidate(trackId: String? = null) {
        if (trackId != null) {
            streamCache.remove(trackId)
        } else {
            streamCache.clear()
        }
        cachedConfig = null
    }

    suspend fun resolve(
        track: MusicTrack,
        verifyStream: Boolean = false,
    ): ResolvedAudioStream? {
        val nowMs = System.currentTimeMillis()
        streamCache[track.id]?.takeIf { !it.isExpired(nowMs) }?.let { cached ->
            return ResolvedAudioStream(
                url = cached.url,
                headers = mapOf(HttpHeaders.UserAgent to cached.userAgent),
                isPreviewFallback = false,
            )
        }

        val cachedVideoId = videoIdCache[track.id]
            ?: track.id.takeIf { it.startsWith("yt:") }?.removePrefix("yt:")
        if (cachedVideoId != null) {
            val resolved = withTimeoutOrNull(8_000L) {
                extractAudioUrl(cachedVideoId, verifyStream = verifyStream)
            }
            if (resolved != null) {
                cacheResolvedStream(track.id, cachedVideoId, resolved, nowMs)
                return ResolvedAudioStream(
                    url = resolved.url,
                    headers = mapOf(HttpHeaders.UserAgent to resolved.userAgent),
                    isPreviewFallback = false,
                )
            }
            videoIdCache.remove(track.id)
        }

        val extracted = withTimeoutOrNull(12_000L) {
            val videoIds = searchVideoIds(track.title, track.artist, track.durationSeconds)
            for (videoId in videoIds) {
                val audio = withTimeoutOrNull(5_000L) {
                    extractAudioUrl(videoId, verifyStream = verifyStream)
                }
                if (audio != null) {
                    return@withTimeoutOrNull videoId to audio
                }
            }
            null
        }

        if (extracted != null) {
            val (videoId, audio) = extracted
            cacheResolvedStream(track.id, videoId, audio, nowMs)
            return ResolvedAudioStream(
                url = audio.url,
                headers = mapOf(HttpHeaders.UserAgent to audio.userAgent),
                isPreviewFallback = false,
            )
        }

        val preview = track.previewUrl?.takeIf { it.isNotBlank() } ?: return null
        return ResolvedAudioStream(
            url = preview,
            headers = mapOf(HttpHeaders.UserAgent to DEFAULT_PREVIEW_USER_AGENT),
            isPreviewFallback = true,
        )
    }

    private fun cacheResolvedStream(
        trackId: String,
        videoId: String,
        audio: AudioUrlResult,
        nowMs: Long,
    ) {
        videoIdCache[trackId] = videoId
        val expiresAtMs = extractExpireEpochMs(audio.url) ?: (nowMs + STREAM_DEFAULT_TTL_MS)
        streamCache[trackId] = CachedStream(
            url = audio.url,
            userAgent = audio.userAgent,
            expiresAtMs = expiresAtMs,
        )
    }

    private suspend fun ensureConfig(forceRefresh: Boolean = false): InnertubeConfig {
        val nowMs = System.currentTimeMillis()
        val current = cachedConfig
        if (!forceRefresh && current != null && (nowMs - current.fetchedAtMs) < CONFIG_TTL_MS) {
            return current
        }

        return configMutex.withLock {
            val lockedNow = System.currentTimeMillis()
            val latest = cachedConfig
            if (!forceRefresh && latest != null && (lockedNow - latest.fetchedAtMs) < CONFIG_TTL_MS) {
                return@withLock latest
            }
            fetchConfig(forced = forceRefresh).also { cachedConfig = it }
        }
    }

    private suspend fun fetchConfig(forced: Boolean): InnertubeConfig {
        var apiKey: String? = null
        var visitorData: String? = null

        try {
            val response = httpClient.get("https://www.youtube.com/watch?v=dQw4w9WgXcQ&hl=en") {
                header(HttpHeaders.UserAgent, WEB_USER_AGENT)
                header(HttpHeaders.AcceptLanguage, "en-US,en;q=0.9")
            }
            if (response.status.isSuccess()) {
                val body = response.bodyAsText()
                apiKey = extractQuotedValue(body, "INNERTUBE_API_KEY")
                visitorData = extractQuotedValue(body, "VISITOR_DATA")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // Fall back to embedded Innertube key below.
        }

        return InnertubeConfig(
            apiKey = apiKey ?: FALLBACK_INNERTUBE_API_KEY,
            visitorData = visitorData,
            fetchedAtMs = System.currentTimeMillis(),
            forced = forced,
        )
    }

    suspend fun searchTracks(query: String, limit: Int = 20): List<MusicTrack> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()
        val config = ensureConfig(forceRefresh = false)
        val body = runCatching {
            val payload = buildJsonObject {
                put("query", trimmed)
                // No params filter = broad YouTube video search (not Music-only)
                putJsonObject("context") {
                    putJsonObject("client") {
                        put("clientName", "WEB")
                        put("clientVersion", WEB_CLIENT_VERSION)
                        put("hl", "en")
                        put("gl", "US")
                        put("platform", "DESKTOP")
                    }
                }
            }
            val response = httpClient.post(
                "https://www.youtube.com/youtubei/v1/search?key=${encodeQuery(config.apiKey)}",
            ) {
                contentType(ContentType.Application.Json)
                header(HttpHeaders.Origin, "https://www.youtube.com")
                header(HttpHeaders.Referrer, "https://www.youtube.com/")
                header(HttpHeaders.UserAgent, WEB_USER_AGENT)
                header("X-YouTube-Client-Name", "1")
                header("X-YouTube-Client-Version", WEB_CLIENT_VERSION)
                config.visitorData?.takeIf { it.isNotBlank() }?.let { header("X-Goog-Visitor-Id", it) }
                setBody(payload.toString())
            }
            if (response.status.isSuccess()) response.bodyAsText() else null
        }.getOrNull() ?: return emptyList()

        val root = runCatching { HttpClientProvider.json.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: return emptyList()
        val candidates = flattenSearchResults(root).mapNotNull { renderer ->
            val videoId = (renderer["videoId"] as? JsonPrimitive)?.contentOrNull
                ?.takeIf { it.length == 11 } ?: return@mapNotNull null
            val badges = renderer["badges"] as? JsonArray
            val isLive = badges?.firstOrNull()?.toString()?.lowercase()?.contains("live") == true
            val durationSecs = parseDurationSeconds(extractLengthText(renderer))
            val videoTitle = extractTitleText(renderer).orEmpty()
            if (videoTitle.isBlank()) return@mapNotNull null
            VideoCandidate(
                id = videoId,
                title = videoTitle,
                durationSeconds = durationSecs,
                isLive = isLive,
            )
        }
        return candidates
            .filter { !it.isLive && (it.durationSeconds == null || it.durationSeconds >= 30) }
            .distinctBy { it.id }
            .take(limit)
            .map { candidate ->
                MusicTrack(
                    id = "yt:${candidate.id}",
                    title = candidate.title,
                    artist = trimmed,
                    album = "YouTube Music",
                    coverUrl = "https://i.ytimg.com/vi/${candidate.id}/hqdefault.jpg",
                    durationSeconds = candidate.durationSeconds ?: 0,
                )
            }
    }

    private suspend fun searchVideoIds(
        title: String,
        artist: String,
        durationSeconds: Int,
    ): List<String> {
        val lower = title.lowercase()
        val suffix = when {
            "live" in lower -> "live"
            "remix" in lower -> "remix"
            "acoustic" in lower -> "acoustic"
            else -> "official audio"
        }
        val query = "$title $artist $suffix".trim()
        val config = ensureConfig(forceRefresh = false)
        val initial = runCatching {
            performInnertubeSearch(config, query, title, artist, durationSeconds)
        }.getOrNull()

        if (!initial.isNullOrEmpty()) return initial
        if (config.forced) return emptyList()

        val refreshed = ensureConfig(forceRefresh = true)
        return runCatching {
            performInnertubeSearch(refreshed, query, title, artist, durationSeconds)
        }.getOrDefault(emptyList())
    }

    private suspend fun performInnertubeSearch(
        config: InnertubeConfig,
        query: String,
        title: String,
        artist: String,
        targetDurationSeconds: Int,
    ): List<String> {
        val payload = buildJsonObject {
            put("query", query)
            put("params", "EgWKAQIIAWoKEAMQBBAJEAoQBQ==")
            putJsonObject("context") {
                putJsonObject("client") {
                    put("clientName", "WEB")
                    put("clientVersion", WEB_CLIENT_VERSION)
                    put("hl", "en")
                    put("gl", "US")
                    put("platform", "DESKTOP")
                }
            }
        }

        val response = httpClient.post(
            "https://www.youtube.com/youtubei/v1/search?key=${encodeQuery(config.apiKey)}",
        ) {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Origin, "https://www.youtube.com")
            header(HttpHeaders.Referrer, "https://www.youtube.com/")
            header(HttpHeaders.UserAgent, WEB_USER_AGENT)
            header("X-YouTube-Client-Name", "1")
            header("X-YouTube-Client-Version", WEB_CLIENT_VERSION)
            config.visitorData?.takeIf { it.isNotBlank() }?.let {
                header("X-Goog-Visitor-Id", it)
            }
            setBody(payload.toString())
        }

        if (!response.status.isSuccess()) return emptyList()
        val root = HttpClientProvider.json.parseToJsonElement(response.bodyAsText()).jsonObject
        val renderers = flattenSearchResults(root)

        val candidates = renderers.take(10).mapNotNull { renderer ->
            val videoId = (renderer["videoId"] as? JsonPrimitive)?.contentOrNull
                ?.takeIf { it.length == 11 } ?: return@mapNotNull null
            val badges = renderer["badges"] as? JsonArray
            val isLive = badges?.firstOrNull()?.toString()?.lowercase()?.contains("live") == true
            val durationSecs = parseDurationSeconds(extractLengthText(renderer))
            val videoTitle = extractTitleText(renderer).orEmpty()
            VideoCandidate(
                id = videoId,
                title = videoTitle,
                durationSeconds = durationSecs,
                isLive = isLive,
            )
        }
        if (candidates.isEmpty()) return emptyList()

        val normTitle = normalizeForScoring(title)
        val normArtist = normalizeForScoring(artist)
        val targetVariants = detectVariants(normTitle)

        val scored = candidates.mapNotNull { candidate ->
            if (candidate.isLive) return@mapNotNull null
            if (candidate.durationSeconds != null && candidate.durationSeconds < 30) return@mapNotNull null

            val normCand = normalizeForScoring(candidate.title)
            var score = 0.0

            if (normTitle.isNotEmpty() && normCand.contains(normTitle)) {
                score += 100.0
            } else {
                val words = normTitle.split(Regex("\\s+")).filter { it.length > 2 }
                if (words.isNotEmpty()) {
                    val matches = words.count { normCand.contains(it) }
                    score += (matches.toDouble() / words.size) * 60.0
                }
            }

            if (normArtist.isNotEmpty() && normCand.contains(normArtist)) {
                score += 30.0
            }

            val candVariants = detectVariants(normCand)
            for (tag in targetVariants + candVariants) {
                if ((tag in targetVariants) == (tag in candVariants)) {
                    score += 15.0
                } else {
                    score -= VARIANT_PENALTIES[tag] ?: 350.0
                }
            }

            if (targetDurationSeconds > 0 && candidate.durationSeconds != null) {
                val diff = abs(candidate.durationSeconds - targetDurationSeconds)
                score += when {
                    diff <= 4 -> 80.0
                    diff <= 10 -> 25.0
                    diff <= 20 -> 5.0
                    diff <= 40 -> -diff * 2.0
                    else -> -diff * 5.0
                }
            }

            candidate.id to score
        }.sortedByDescending { it.second }

        return (scored.map { it.first } + candidates.map { it.id })
            .distinct()
            .take(MAX_VIDEO_CANDIDATES)
    }

    private suspend fun extractAudioUrl(
        videoId: String,
        verifyStream: Boolean,
    ): AudioUrlResult? {
        val first = extractAudioInternal(videoId, forceRefreshConfig = false, verifyStream = verifyStream)
        if (first != null) return first
        return extractAudioInternal(videoId, forceRefreshConfig = true, verifyStream = verifyStream)
    }

    private suspend fun extractAudioInternal(
        videoId: String,
        forceRefreshConfig: Boolean,
        verifyStream: Boolean,
    ): AudioUrlResult? {
        val config = ensureConfig(forceRefresh = forceRefreshConfig)
        val candidates = mutableListOf<AudioCandidate>()
        var loginRequiredCount = 0

        for (client in PLAYER_CLIENTS) {
            try {
                val player = fetchPlayer(config, videoId, client) ?: continue
                val playability = player["playabilityStatus"] as? JsonObject
                val status = (playability?.get("status") as? JsonPrimitive)?.contentOrNull
                if (status == "LOGIN_REQUIRED") {
                    loginRequiredCount++
                    continue
                }
                if (status != null && status != "OK") continue

                val streamingData = player["streamingData"] as? JsonObject ?: continue
                val adaptiveFormats = streamingData["adaptiveFormats"] as? JsonArray
                adaptiveFormats?.forEach { element ->
                    val format = element as? JsonObject ?: return@forEach
                    val mime = (format["mimeType"] as? JsonPrimitive)?.contentOrNull?.lowercase().orEmpty()
                    if (!mime.contains("audio/")) return@forEach
                    val url = extractUsableUrl(format) ?: return@forEach
                    val bitrate = formatDouble(format, "bitrate") ?: formatDouble(format, "averageBitrate") ?: 0.0
                    val sampleRate = (format["audioSampleRate"] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull() ?: 0.0
                    val score = (bitrate * 1_000_000.0) + sampleRate
                    val ext = if ("webm" in mime) "webm" else "m4a"
                    candidates.add(
                        AudioCandidate(
                            clientPriority = client.priority,
                            userAgent = client.userAgent,
                            url = url,
                            score = score,
                            hasN = hasQueryParam(url, "n"),
                            containerPreference = if (ext == "m4a") 0 else 1,
                        ),
                    )
                }

                val formats = streamingData["formats"] as? JsonArray
                formats?.forEach { element ->
                    val format = element as? JsonObject ?: return@forEach
                    val url = extractUsableUrl(format) ?: return@forEach
                    val bitrate = formatDouble(format, "bitrate") ?: formatDouble(format, "averageBitrate") ?: 0.0
                    candidates.add(
                        AudioCandidate(
                            clientPriority = client.priority,
                            userAgent = client.userAgent,
                            url = url,
                            score = bitrate,
                            hasN = hasQueryParam(url, "n"),
                            containerPreference = 0,
                        ),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Continue trying remaining Innertube clients.
            }
        }

        if (loginRequiredCount == PLAYER_CLIENTS.size) {
            cachedConfig = null
            return null
        }
        if (candidates.isEmpty()) return null

        val sorted = candidates.sortedWith(
            compareByDescending<AudioCandidate> { it.score }
                .thenBy { it.hasN }
                .thenBy { it.containerPreference }
                .thenBy { it.clientPriority },
        )

        if (!verifyStream) {
            val best = sorted.first()
            return AudioUrlResult(url = best.url, userAgent = best.userAgent)
        }

        for (candidate in sorted.take(3)) {
            if (isUrlReachable(candidate.url, candidate.userAgent)) {
                return AudioUrlResult(url = candidate.url, userAgent = candidate.userAgent)
            }
        }
        return null
    }

    private suspend fun fetchPlayer(
        config: InnertubeConfig,
        videoId: String,
        client: YtClient,
    ): JsonObject? {
        val payload = buildJsonObject {
            put("videoId", videoId)
            put("contentCheckOk", true)
            put("racyCheckOk", true)
            putJsonObject("context") {
                put("client", client.contextJson)
            }
            putJsonObject("playbackContext") {
                putJsonObject("contentPlaybackContext") {
                    put("html5Preference", "HTML5_PREF_WANTS")
                }
            }
        }

        val response = httpClient.post(
            "https://www.youtube.com/youtubei/v1/player?key=${encodeQuery(config.apiKey)}",
        ) {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Origin, "https://www.youtube.com")
            header(HttpHeaders.Referrer, "https://www.youtube.com/")
            header(HttpHeaders.UserAgent, client.userAgent)
            header("X-YouTube-Client-Name", client.id)
            header("X-YouTube-Client-Version", client.version)
            config.visitorData?.takeIf { it.isNotBlank() }?.let {
                header("X-Goog-Visitor-Id", it)
            }
            setBody(payload.toString())
        }
        if (!response.status.isSuccess()) return null
        return HttpClientProvider.json.parseToJsonElement(response.bodyAsText()).jsonObject
    }

    private suspend fun isUrlReachable(url: String, userAgent: String): Boolean = try {
        val response = httpClient.get(url) {
            header(HttpHeaders.Range, "bytes=0-0")
            header(HttpHeaders.UserAgent, userAgent)
            header(HttpHeaders.AcceptLanguage, "en-US,en;q=0.9")
        }
        response.status.value == 200 || response.status.value == 206
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        false
    }

    private fun flattenSearchResults(root: JsonObject): List<JsonObject> {
        val contents = (root["contents"] as? JsonObject)
            ?.get("twoColumnSearchResultsRenderer")?.let { it as? JsonObject }
            ?.get("primaryContents")?.let { it as? JsonObject }
            ?.get("sectionListRenderer")?.let { it as? JsonObject }
            ?.get("contents") as? JsonArray ?: return emptyList()

        val out = mutableListOf<JsonObject>()
        for (section in contents) {
            val items = (section as? JsonObject)
                ?.get("itemSectionRenderer")?.let { it as? JsonObject }
                ?.get("contents") as? JsonArray ?: continue
            for (item in items) {
                val itemObj = item as? JsonObject ?: continue
                val renderer = (itemObj["videoRenderer"] as? JsonObject)
                    ?: (itemObj["compactVideoRenderer"] as? JsonObject)
                if (renderer != null) out.add(renderer)
            }
        }
        return out
    }

    private fun extractLengthText(renderer: JsonObject): String? {
        val length = renderer["lengthText"] as? JsonObject ?: return null
        return (length["simpleText"] as? JsonPrimitive)?.contentOrNull ?: firstRunText(length)
    }

    private fun extractTitleText(renderer: JsonObject): String? {
        val title = renderer["title"] as? JsonObject ?: return null
        return (title["simpleText"] as? JsonPrimitive)?.contentOrNull ?: firstRunText(title)
    }

    private fun firstRunText(obj: JsonObject): String? {
        val runs = obj["runs"] as? JsonArray ?: return null
        val first = runs.firstOrNull() as? JsonObject ?: return null
        return (first["text"] as? JsonPrimitive)?.contentOrNull
    }

    private fun parseDurationSeconds(text: String?): Int? {
        if (text.isNullOrBlank()) return null
        val parts = text.split(':').mapNotNull { it.trim().toIntOrNull() }
        return when (parts.size) {
            2 -> parts[0] * 60 + parts[1]
            3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
            else -> null
        }
    }

    private fun extractUsableUrl(format: JsonObject): String? {
        val direct = (format["url"] as? JsonPrimitive)?.contentOrNull
        if (!direct.isNullOrBlank()) return direct

        val cipher = (format["signatureCipher"] as? JsonPrimitive)?.contentOrNull
            ?: (format["cipher"] as? JsonPrimitive)?.contentOrNull
            ?: return null
        val params = splitQueryString(cipher)
        val url = params["url"]?.takeIf { it.isNotBlank() } ?: return null
        val sig = (params["sig"] ?: params["signature"])?.takeIf { it.isNotBlank() } ?: return null
        val sp = params["sp"] ?: "sig"
        val separator = if ('?' in url) '&' else '?'
        return "$url$separator$sp=${encodeQuery(sig)}"
    }

    private fun splitQueryString(query: String): Map<String, String> = query
        .split('&')
        .mapNotNull { part ->
            val idx = part.indexOf('=')
            if (idx <= 0) return@mapNotNull null
            val key = decodeQuery(part.substring(0, idx))
            val value = decodeQuery(part.substring(idx + 1))
            key to value
        }
        .toMap()

    private fun extractExpireEpochMs(url: String): Long? = runCatching {
        val query = URI(url).rawQuery ?: return null
        val secs = splitQueryString(query)["expire"]?.toLongOrNull() ?: return null
        secs * 1_000L
    }.getOrNull()

    private fun hasQueryParam(url: String, param: String): Boolean = runCatching {
        val query = URI(url).rawQuery ?: return false
        splitQueryString(query).containsKey(param)
    }.getOrDefault(false)

    private fun extractQuotedValue(body: String, key: String): String? {
        val marker = "\"$key\":\""
        val idx = body.indexOf(marker)
        if (idx == -1) return null
        val start = idx + marker.length
        val end = body.indexOf('"', start)
        if (end == -1) return null
        return body.substring(start, end)
    }

    private fun formatDouble(obj: JsonObject, key: String): Double? {
        val p = obj[key] as? JsonPrimitive ?: return null
        return p.doubleOrNull ?: p.contentOrNull?.toDoubleOrNull()
    }

    private fun normalizeForScoring(text: String): String = text
        .lowercase()
        .replace(Regex("[^\\w\\s]"), "")
        .trim()

    private fun detectVariants(norm: String): Set<String> {
        val tags = mutableSetOf<String>()
        if (Regex("""\b(8d|16d|spatial\saudio?|binaural|360|surround)\b""").containsMatchIn(norm)) tags.add("8d")
        if (Regex("""\b(slowed|reverb)\b""").containsMatchIn(norm)) tags.add("slowed_reverb")
        if (Regex("""\b(nightcore|sped[\s]?up)\b""").containsMatchIn(norm)) tags.add("nightcore")
        if (Regex("""\blo[\s]?fi\b""").containsMatchIn(norm)) tags.add("lofi")
        if (Regex("""\b(instrumental|karaoke|no\svo[ck]als?|backing\strack)\b""").containsMatchIn(norm)) tags.add("instrumental")
        if (Regex("""\b(remix|mashup|bootleg|flip|vip\smix|reedit)\b""").containsMatchIn(norm)) tags.add("remix")
        if (Regex("""\b(live\b|in\sconcert|live\sat|live\sfrom)\b""").containsMatchIn(norm)) tags.add("live")
        if (Regex("""\b(acoustic|unplugged)\b""").containsMatchIn(norm)) tags.add("acoustic")
        if (Regex("""\bcover\b""").containsMatchIn(norm)) tags.add("cover")
        if (Regex("""\b(extended\s(mix|version)|full\sversion)\b""").containsMatchIn(norm)) tags.add("extended")
        return tags
    }

    private fun encodeQuery(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name())

    private fun decodeQuery(value: String): String =
        URLDecoder.decode(value, StandardCharsets.UTF_8.name())

    private data class InnertubeConfig(
        val apiKey: String,
        val visitorData: String?,
        val fetchedAtMs: Long,
        val forced: Boolean,
    )

    private data class CachedStream(
        val url: String,
        val userAgent: String,
        val expiresAtMs: Long,
    ) {
        fun isExpired(nowMs: Long): Boolean = nowMs >= (expiresAtMs - 60_000L)
    }

    private data class AudioUrlResult(
        val url: String,
        val userAgent: String,
    )

    private data class VideoCandidate(
        val id: String,
        val title: String,
        val durationSeconds: Int?,
        val isLive: Boolean,
    )

    private data class AudioCandidate(
        val clientPriority: Int,
        val userAgent: String,
        val url: String,
        val score: Double,
        val hasN: Boolean,
        val containerPreference: Int,
    )

    private data class YtClient(
        val key: String,
        val id: String,
        val version: String,
        val userAgent: String,
        val contextJson: JsonObject,
        val priority: Int,
    )

    companion object {
        private const val FALLBACK_INNERTUBE_API_KEY = "AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8"
        private const val CONFIG_TTL_MS = 3L * 60 * 60 * 1000
        private const val STREAM_DEFAULT_TTL_MS = 4L * 60 * 60 * 1000
        private const val MAX_VIDEO_CANDIDATES = 2
        private const val WEB_CLIENT_VERSION = "2.20250217.03.00"
        private const val WEB_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Mobile Safari/537.36"
        private const val DEFAULT_PREVIEW_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        private val VARIANT_PENALTIES = mapOf(
            "8d" to 700.0,
            "slowed_reverb" to 600.0,
            "nightcore" to 600.0,
            "lofi" to 500.0,
            "instrumental" to 500.0,
            "remix" to 400.0,
            "cover" to 400.0,
            "live" to 300.0,
            "acoustic" to 300.0,
            "extended" to 200.0,
        )

        private val PLAYER_CLIENTS = listOf(
            YtClient(
                key = "visionos",
                id = "101",
                version = "1.02",
                userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15",
                contextJson = buildJsonObject {
                    put("clientName", "VISIONOS")
                    put("clientVersion", "1.02")
                    put("deviceMake", "Apple")
                    put("deviceModel", "RealityDevice17,1")
                    put("osName", "visionOS")
                    put("osVersion", "26.5.23O471")
                    put("hl", "en")
                    put("gl", "US")
                },
                priority = 0,
            ),
            YtClient(
                key = "android",
                id = "3",
                version = "20.10.35",
                userAgent = "com.google.android.youtube/20.10.35 (Linux; U; Android 14; en_US) gzip",
                contextJson = buildJsonObject {
                    put("clientName", "ANDROID")
                    put("clientVersion", "20.10.35")
                    put("osName", "Android")
                    put("osVersion", "14")
                    put("platform", "MOBILE")
                    put("androidSdkVersion", 34)
                    put("hl", "en")
                    put("gl", "US")
                },
                priority = 1,
            ),
            YtClient(
                key = "ios",
                id = "5",
                version = "20.10.1",
                userAgent = "com.google.ios.youtube/20.10.1 (iPhone16,2; U; CPU iOS 17_4 like Mac OS X)",
                contextJson = buildJsonObject {
                    put("clientName", "IOS")
                    put("clientVersion", "20.10.1")
                    put("deviceModel", "iPhone16,2")
                    put("osName", "iPhone")
                    put("osVersion", "17.4.0.21E219")
                    put("platform", "MOBILE")
                    put("hl", "en")
                    put("gl", "US")
                },
                priority = 2,
            ),
        )
    }
}
