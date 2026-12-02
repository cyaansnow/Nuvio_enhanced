package com.nuvio.plus.feature.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeezerJsonParserTest {

    @Test
    fun parseTracksExtractsDeezerChartTracksPayload() {
        val json = """
            {
              "data": [
                {
                  "id": 3135556,
                  "title": "Harder, Better, Faster, Stronger",
                  "duration": 224,
                  "explicit_lyrics": false,
                  "preview": "https://cdns-preview-d.dzcdn.net/stream/c-123.mp3",
                  "track_position": 4,
                  "artist": {
                    "id": 27,
                    "name": "Daft Punk"
                  },
                  "album": {
                    "id": 302127,
                    "title": "Discovery",
                    "cover_big": "http://e-cdn-images.dzcdn.net/images/cover/abc/500x500-000000-80-0-0.jpg"
                  }
                }
              ],
              "total": 1
            }
        """.trimIndent()

        val tracks = DeezerJsonParser.parseTracks(json)

        assertEquals(1, tracks.size)
        val track = tracks[0]
        assertEquals("3135556", track.id)
        assertEquals("Harder, Better, Faster, Stronger", track.title)
        assertEquals("Daft Punk", track.artist)
        assertEquals("27", track.artistId)
        assertEquals("Discovery", track.album)
        assertEquals("302127", track.albumId)
        assertEquals("https://e-cdn-images.dzcdn.net/images/cover/abc/500x500-000000-80-0-0.jpg", track.coverUrl)
        assertEquals(224, track.durationSeconds)
        assertEquals(false, track.explicit)
        assertEquals("https://cdns-preview-d.dzcdn.net/stream/c-123.mp3", track.previewUrl)
        assertEquals(4, track.trackNumber)
    }

    @Test
    fun parseTracksReturnsEmptyListOnMalformedOrMissingDataJson() {
        assertTrue(DeezerJsonParser.parseTracks("{not valid json").isEmpty())
        assertTrue(DeezerJsonParser.parseTracks("{}").isEmpty())
        assertTrue(DeezerJsonParser.parseTracks("""{"data": "unexpected"}""").isEmpty())
        assertTrue(DeezerJsonParser.parseTracks("").isEmpty())
    }
}
