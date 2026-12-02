package com.nuvio.plus.feature.music

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LrcLyricsParserTest {

    @Test
    fun parseSyncedLrcIgnoresInvalidTagsAndSortsByTimestamp() {
        val syncedLrc = """
            [01:15.00] Line two
            [bad] Ignored
            [01:12.45] Line one
        """.trimIndent()

        val result = LrcLyricsParser.parse(syncedLrc = syncedLrc, plainLyrics = null)

        assertTrue(result.isSynced)
        assertEquals(2, result.lines.size)
        assertEquals(72_450L, result.lines[0].timestampMs)
        assertEquals("Line one", result.lines[0].text)
        assertEquals(75_000L, result.lines[1].timestampMs)
        assertEquals("Line two", result.lines[1].text)
    }

    @Test
    fun parseFallsBackToPlainLinesWhenSyncedLrcIsNull() {
        val plain = "First plain line\n\nSecond plain line"

        val result = LrcLyricsParser.parse(syncedLrc = null, plainLyrics = plain)

        assertFalse(result.isSynced)
        assertEquals(plain, result.plainLyrics)
        assertEquals(2, result.lines.size)
        assertEquals(0L, result.lines[0].timestampMs)
        assertEquals("First plain line", result.lines[0].text)
        assertEquals("Second plain line", result.lines[1].text)
    }

    @Test
    fun parseHandlesThreeDigitMillisAndEmptyInput() {
        val synced = "[00:05.125] Intro"
        val parsed = LrcLyricsParser.parse(syncedLrc = synced, plainLyrics = null)
        assertEquals(1, parsed.lines.size)
        assertEquals(5_125L, parsed.lines[0].timestampMs)

        val empty = LrcLyricsParser.parse(syncedLrc = null, plainLyrics = "   ")
        assertFalse(empty.isSynced)
        assertTrue(empty.lines.isEmpty())
    }

    @Test
    fun parseHandlesMultiTimestampsSingleDigitMinutesTenthsAndOffset() {
        val synced = """
            [offset:250]
            [0:05.4][1:10:50] Repeated chorus
        """.trimIndent()
        val parsed = LrcLyricsParser.parse(syncedLrc = synced, plainLyrics = null)
        assertTrue(parsed.isSynced)
        assertEquals(2, parsed.lines.size)
        assertEquals(5_150L, parsed.lines[0].timestampMs)
        assertEquals(70_250L, parsed.lines[1].timestampMs)
        assertEquals("Repeated chorus", parsed.lines[0].text)
        assertEquals(0, parsed.activeLineIndex(positionMs = 4_950L, leadMs = 250L))
    }

    @Test
    fun lyricsServicePrefersSyncedSearchCandidateOverPlainExactMatch() = runBlocking {
        val client = HttpClient(OkHttp) {
            expectSuccess = false
            engine {
                addInterceptor { chain ->
                    val req = chain.request()
                    val url = req.url.toString()
                    val body = when {
                        url.contains("/api/get") -> """
                            {
                              "trackName": "Ishq Sufiyana",
                              "artistName": "Kamal Khan",
                              "plainLyrics": "Plain only line"
                            }
                        """.trimIndent()
                        url.contains("/api/search") -> """
                            [
                              {
                                "trackName": "Ishq Sufiyana",
                                "artistName": "Other",
                                "duration": 200,
                                "plainLyrics": "Wrong plain"
                              },
                              {
                                "trackName": "Ishq Sufiyana",
                                "artistName": "Kamal Khan",
                                "duration": 324,
                                "syncedLyrics": "[00:12.00] Synced lyric line"
                              }
                            ]
                        """.trimIndent()
                        else -> "{}"
                    }
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(body.toResponseBody("application/json".toMediaType()))
                        .build()
                }
            }
        }

        val service = LyricsService(httpClient = client)
        val result = service.getLyrics(
            MusicTrack(
                id = "yt:test123",
                title = "Ishq Sufiyana (Male)",
                artist = "Vishal-Shekhar, Kamal Khan",
                durationSeconds = 324,
            ),
        )
        assertTrue(result.isSynced)
        assertEquals("Synced lyric line", result.lines.single().text)
    }

    @Test
    fun parseEnhancedLrcExtractsWordTimestampsAndCleansLineText() {
        val enhanced = """
            [offset:100]
            [00:10.00]<00:10.00>Hello <00:10.45>world <00:11.125>today
        """.trimIndent()

        val parsed = LrcLyricsParser.parse(syncedLrc = enhanced, plainLyrics = null)

        assertTrue(parsed.isSynced)
        assertEquals(1, parsed.lines.size)
        val line = parsed.lines.single()
        assertEquals(9_900L, line.timestampMs)
        assertEquals("Hello world today", line.text)
        assertEquals(
            listOf(
                LyricsWord(timestampMs = 9_900L, text = "Hello"),
                LyricsWord(timestampMs = 10_350L, text = "world"),
                LyricsWord(timestampMs = 11_025L, text = "today"),
            ),
            line.words,
        )
    }
}
