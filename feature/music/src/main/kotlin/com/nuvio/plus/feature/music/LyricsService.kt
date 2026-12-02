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
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/**
 * Parses synced LRC timestamps (`[mm:ss.xx]`, `[m:ss.xxx]`, multi-timestamp lines,
 * and `[offset:+/-ms]` metadata) with plain-text fallback.
 */
object LrcLyricsParser {

    private val tagRegex = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
    private val wordTagRegex = Regex("""<(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?>""")
    private val offsetRegex = Regex("""^\[offset:\s*([+-]?\d+)\s*]$""", RegexOption.IGNORE_CASE)

    fun parse(syncedLrc: String?, plainLyrics: String?): LyricsData {
        val parsedSynced = parseSyncedLines(syncedLrc)
        if (parsedSynced.isNotEmpty()) {
            val fallbackPlain = plainLyrics?.takeIf { it.isNotBlank() }
                ?: parsedSynced.joinToString("\n") { it.text }
            return LyricsData(
                isSynced = true,
                lines = parsedSynced,
                plainLyrics = fallbackPlain,
            )
        }

        if (!plainLyrics.isNullOrBlank()) {
            val plainLines = plainLyrics
                .lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .map { LyricsLine(timestampMs = 0L, text = it) }
                .toList()
            if (plainLines.isNotEmpty()) {
                return LyricsData(
                    isSynced = false,
                    lines = plainLines,
                    plainLyrics = plainLyrics,
                )
            }
        }

        return LyricsData.Empty
    }

    private fun parseSyncedLines(lrcContent: String?): List<LyricsLine> {
        if (lrcContent.isNullOrBlank()) return emptyList()
        var offsetMs = 0L
        val rawParsed = mutableListOf<LyricsLine>()
        for (rawLine in lrcContent.lineSequence()) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) continue
            offsetRegex.matchEntire(trimmed)?.let { offMatch ->
                offsetMs = offMatch.groupValues[1].toLongOrNull() ?: offsetMs
                continue
            }
            val matches = tagRegex.findAll(trimmed).toList()
            if (matches.isEmpty()) continue
            val lastMatchEnd = matches.last().range.last + 1
            val rawBody = trimmed.substring(lastMatchEnd).trim()
            for (match in matches) {
                val baseMs = parseTimestampMs(match) ?: continue
                val (cleanText, words) = parseEnhancedBody(rawBody, defaultTimestampMs = baseMs)
                rawParsed.add(LyricsLine(timestampMs = baseMs, text = cleanText, words = words))
            }
        }
        return rawParsed
            .map { line ->
                line.copy(
                    timestampMs = (line.timestampMs - offsetMs).coerceAtLeast(0L),
                    words = line.words.map { word ->
                        word.copy(timestampMs = (word.timestampMs - offsetMs).coerceAtLeast(0L))
                    },
                )
            }
            .sortedBy { it.timestampMs }
    }

    private fun parseEnhancedBody(
        rawBody: String,
        defaultTimestampMs: Long,
    ): Pair<String, List<LyricsWord>> {
        val wordMatches = wordTagRegex.findAll(rawBody).toList()
        if (wordMatches.isEmpty()) {
            return rawBody to emptyList()
        }

        val words = mutableListOf<LyricsWord>()
        val firstStart = wordMatches.first().range.first
        if (firstStart > 0) {
            val prefix = rawBody.substring(0, firstStart).trim()
            if (prefix.isNotEmpty()) {
                words.add(LyricsWord(timestampMs = defaultTimestampMs, text = prefix))
            }
        }
        for (idx in wordMatches.indices) {
            val currentMatch = wordMatches[idx]
            val ts = parseTimestampMs(currentMatch) ?: defaultTimestampMs
            val textStart = currentMatch.range.last + 1
            val textEnd = wordMatches.getOrNull(idx + 1)?.range?.first ?: rawBody.length
            if (textStart < textEnd) {
                val token = rawBody.substring(textStart, textEnd).trim()
                if (token.isNotEmpty()) {
                    words.add(LyricsWord(timestampMs = ts, text = token))
                }
            }
        }
        val cleanText = rawBody
            .replace(wordTagRegex, "")
            .replace(Regex(""" {2,}"""), " ")
            .trim()
        return cleanText to words
    }

    private fun parseTimestampMs(match: MatchResult): Long? {
        val minutes = match.groupValues[1].toLongOrNull() ?: return null
        val seconds = match.groupValues[2].toLongOrNull() ?: return null
        val rawFrac = match.groupValues[3]
        val millis = when (rawFrac.length) {
            0 -> 0L
            1 -> (rawFrac.toLongOrNull() ?: 0L) * 100L
            2 -> (rawFrac.toLongOrNull() ?: 0L) * 10L
            else -> rawFrac.take(3).toLongOrNull() ?: 0L
        }
        return (minutes * 60_000L) + (seconds * 1_000L) + millis
    }
}

/**
 * Fetches and caches synced/plain lyrics from LRCLIB for [MusicTrack] items,
 * prioritizing synced LRC matches across exact/cleaned/search queries and multi-artist cleanup,
 * falling back to YouTube Music (`music.youtube.com`) plain lyrics when available.
 */
class LyricsService(
    private val httpClient: HttpClient = HttpClientProvider.client,
    private val ytMusicClient: YtMusicClient? = null,
) {
    private data class CachedLyrics(
        val durationSeconds: Int,
        val data: LyricsData,
    )

    private val cache = ConcurrentHashMap<String, CachedLyrics>()

    suspend fun getLyrics(track: MusicTrack): LyricsData {
        cache[track.id]?.let { cached ->
            val durationMatches = when {
                track.durationSeconds <= 0 -> cached.data.isSynced
                cached.durationSeconds > 0 -> abs(cached.durationSeconds - track.durationSeconds) <= 3
                else -> false
            }
            if (durationMatches) return cached.data
        }

        val cleanTitle = cleanQueryPart(track.title)
        val cleanArtist = cleanQueryPart(track.artist)
        val primaryArtist = cleanArtist.substringBefore(",").substringBefore("&").trim()
        val albumOrNull = track.album.takeIf { it.isNotBlank() && it != "Single" }
        val durationOrNull = track.durationSeconds.takeIf { it > 0 }

        var plainFallback: LyricsData? = null
        fun consider(candidate: LyricsData?): LyricsData? {
            if (candidate == null) return null
            if (candidate.isSynced && candidate.lines.isNotEmpty()) return candidate
            if (plainFallback == null && (candidate.lines.isNotEmpty() || candidate.plainLyrics.isNotBlank())) {
                plainFallback = candidate
            }
            return null
        }

        consider(
            fetchExact(
                trackId = track.id,
                title = track.title,
                artist = track.artist,
                album = albumOrNull,
                durationSeconds = durationOrNull,
            ),
        )?.let { cache[track.id] = CachedLyrics(track.durationSeconds, it); return it }

        consider(
            fetchExact(
                trackId = track.id,
                title = cleanTitle,
                artist = cleanArtist,
                album = null,
                durationSeconds = durationOrNull,
            ),
        )?.let { cache[track.id] = CachedLyrics(track.durationSeconds, it); return it }

        if (primaryArtist.isNotBlank() && !primaryArtist.equals(cleanArtist, ignoreCase = true)) {
            consider(
                fetchExact(
                    trackId = track.id,
                    title = cleanTitle,
                    artist = primaryArtist,
                    album = null,
                    durationSeconds = durationOrNull,
                ),
            )?.let { cache[track.id] = CachedLyrics(track.durationSeconds, it); return it }
        }

        consider(
            searchLrcLib(
                trackId = track.id,
                query = "$primaryArtist $cleanTitle".trim().ifBlank { cleanTitle },
                expectedTitle = cleanTitle,
                expectedArtist = primaryArtist,
                durationSeconds = durationOrNull,
            ),
        )?.let { cache[track.id] = CachedLyrics(track.durationSeconds, it); return it }

        if (cleanTitle.isNotBlank()) {
            consider(
                searchLrcLib(
                    trackId = track.id,
                    query = cleanTitle,
                    expectedTitle = cleanTitle,
                    expectedArtist = primaryArtist,
                    durationSeconds = durationOrNull,
                ),
            )?.let { cache[track.id] = CachedLyrics(track.durationSeconds, it); return it }
        }

        val resolved = plainFallback ?: fetchYtMusicFallback(track)
        if (resolved != null) {
            cache[track.id] = CachedLyrics(track.durationSeconds, resolved)
            return resolved
        }
        return LyricsData.Empty
    }

    private suspend fun fetchYtMusicFallback(track: MusicTrack): LyricsData? {
        val client = ytMusicClient ?: return null
        if (!track.id.startsWith("yt:")) return null
        val plain = client.getLyrics(track.id) ?: return null
        val parsed = LrcLyricsParser.parse(syncedLrc = null, plainLyrics = plain)
        return if (parsed.lines.isNotEmpty() || parsed.plainLyrics.isNotBlank()) {
            parsed.copy(trackId = track.id)
        } else {
            null
        }
    }

    private suspend fun fetchExact(
        trackId: String,
        title: String,
        artist: String,
        album: String?,
        durationSeconds: Int?,
    ): LyricsData? {
        if (title.isBlank() || artist.isBlank()) return null
        return try {
            val response = httpClient.get("https://lrclib.net/api/get") {
                header(HttpHeaders.UserAgent, USER_AGENT)
                parameter("artist_name", artist)
                parameter("track_name", title)
                if (!album.isNullOrBlank()) {
                    parameter("album_name", album)
                }
                if (durationSeconds != null && durationSeconds > 0) {
                    parameter("duration", durationSeconds.toString())
                }
            }
            if (!response.status.isSuccess()) return null
            val obj = HttpClientProvider.json.parseToJsonElement(response.bodyAsText()).jsonObject
            parseLrcLibObject(trackId, obj)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }

    private suspend fun searchLrcLib(
        trackId: String,
        query: String,
        expectedTitle: String,
        expectedArtist: String,
        durationSeconds: Int?,
    ): LyricsData? {
        if (query.isBlank()) return null
        return try {
            val response = httpClient.get("https://lrclib.net/api/search") {
                header(HttpHeaders.UserAgent, USER_AGENT)
                parameter("q", query)
            }
            if (!response.status.isSuccess()) return null
            val list: JsonArray = HttpClientProvider.json.parseToJsonElement(response.bodyAsText()).jsonArray
            val candidates = list.mapNotNull { it as? JsonObject }
            if (candidates.isEmpty()) return null
            val best = candidates.maxByOrNull { obj ->
                scoreSearchCandidate(
                    obj = obj,
                    expectedTitle = expectedTitle,
                    expectedArtist = expectedArtist,
                    durationSeconds = durationSeconds,
                )
            } ?: return null
            parseLrcLibObject(trackId, best)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }

    private fun scoreSearchCandidate(
        obj: JsonObject,
        expectedTitle: String,
        expectedArtist: String,
        durationSeconds: Int?,
    ): Int {
        val synced = (obj["syncedLyrics"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val plain = (obj["plainLyrics"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val trackName = (obj["trackName"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val artistName = (obj["artistName"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val candidateDuration = (obj["duration"] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toInt()

        var score = 0
        if (synced.isNotBlank()) score += 1_000
        else if (plain.isNotBlank()) score += 100

        if (expectedTitle.isNotBlank()) {
            if (trackName.equals(expectedTitle, ignoreCase = true)) score += 120
            else if (trackName.contains(expectedTitle, ignoreCase = true)) score += 60
        }
        if (expectedArtist.isNotBlank()) {
            if (artistName.equals(expectedArtist, ignoreCase = true)) score += 90
            else if (artistName.contains(expectedArtist, ignoreCase = true) || expectedArtist.contains(artistName, ignoreCase = true)) score += 45
        }
        if (durationSeconds != null && durationSeconds > 0 && candidateDuration != null && candidateDuration > 0) {
            val diff = kotlin.math.abs(durationSeconds - candidateDuration)
            score += when {
                diff <= 2 -> 180
                diff <= 6 -> 100
                diff <= 15 -> 40
                diff > 45 -> -120
                else -> 0
            }
        }
        return score
    }

    private fun parseLrcLibObject(trackId: String, obj: JsonObject): LyricsData? {
        val synced = (obj["syncedLyrics"] as? JsonPrimitive)?.contentOrNull
        val plain = (obj["plainLyrics"] as? JsonPrimitive)?.contentOrNull
        val parsed = LrcLyricsParser.parse(syncedLrc = synced, plainLyrics = plain)
        return if (parsed.lines.isNotEmpty() || parsed.plainLyrics.isNotBlank()) {
            parsed.copy(trackId = trackId)
        } else {
            null
        }
    }

    private fun cleanQueryPart(input: String): String = input
        .replace(Regex("""\([^)]*\)"""), "")
        .replace(Regex("""\[[^\]]*]"""), "")
        .replace(Regex("""\s*[-–|•].*"""), "")
        .replace(Regex("""feat\..*""", RegexOption.IGNORE_CASE), "")
        .replace(Regex("""ft\..*""", RegexOption.IGNORE_CASE), "")
        .replace(Regex("""\s+"""), " ")
        .trim()

    companion object {
        private const val USER_AGENT = "NuvioPlus/1.0.0"
    }
}
