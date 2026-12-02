package com.nuvio.plus.feature.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YtMusicJsonParserTest {

    @Test
    fun `parses FEmusic_home carousel shelves moods and continuation`() {
        val json = """
            {
              "responseContext": { "visitorData": "CgtDemoVisitor123" },
              "contents": {
                "singleColumnBrowseResultsRenderer": {
                  "tabs": [
                    {
                      "tabRenderer": {
                        "content": {
                          "sectionListRenderer": {
                            "header": {
                              "chipCloudRenderer": {
                                "chips": [
                                  {
                                    "chipCloudChipRenderer": {
                                      "text": { "runs": [{ "text": "Energize" }] },
                                      "navigationEndpoint": {
                                        "browseEndpoint": { "browseId": "FEmusic_moods_and_genres_category", "params": "mood_params_1" }
                                      }
                                    }
                                  }
                                ]
                              }
                            },
                            "contents": [
                              {
                                "musicCarouselShelfRenderer": {
                                  "header": {
                                    "musicCarouselShelfBasicHeaderRenderer": {
                                      "title": { "runs": [{ "text": "Quick picks" }] }
                                    }
                                  },
                                  "contents": [
                                    {
                                      "musicResponsiveListItemRenderer": {
                                        "playlistItemData": { "videoId": "dQw4w9WgXcQ" },
                                        "flexColumns": [
                                          { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Midnight City" }] } } },
                                          {
                                            "musicResponsiveListItemFlexColumnRenderer": {
                                              "text": {
                                                "runs": [
                                                  {
                                                    "text": "M83",
                                                    "navigationEndpoint": {
                                                      "browseEndpoint": {
                                                        "browseId": "UCm83artist",
                                                        "browseEndpointContextSupportedConfigs": {
                                                          "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ARTIST" }
                                                        }
                                                      }
                                                    }
                                                  },
                                                  { "text": " • " },
                                                  {
                                                    "text": "Hurry Up, We're Dreaming",
                                                    "navigationEndpoint": {
                                                      "browseEndpoint": {
                                                        "browseId": "MPREalbum123",
                                                        "browseEndpointContextSupportedConfigs": {
                                                          "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ALBUM" }
                                                        }
                                                      }
                                                    }
                                                  },
                                                  { "text": " • " },
                                                  { "text": "4:03" }
                                                ]
                                              }
                                            }
                                          }
                                        ],
                                        "thumbnail": {
                                          "musicThumbnailRenderer": {
                                            "thumbnail": {
                                              "thumbnails": [
                                                { "url": "https://lh3.googleusercontent.com/art=w120-h120-l90-rj" }
                                              ]
                                            }
                                          }
                                        }
                                      }
                                    },
                                    {
                                      "musicTwoRowItemRenderer": {
                                        "title": { "runs": [{ "text": "Discovery Mix" }] },
                                        "subtitle": { "runs": [{ "text": "YouTube Music" }] },
                                        "navigationEndpoint": {
                                          "browseEndpoint": {
                                            "browseId": "VLRDCLAK5uy",
                                            "browseEndpointContextSupportedConfigs": {
                                              "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_PLAYLIST" }
                                            }
                                          }
                                        },
                                        "thumbnailRenderer": {
                                          "musicThumbnailRenderer": {
                                            "thumbnail": {
                                              "thumbnails": [{ "url": "//lh3.googleusercontent.com/mix=w226-h226" }]
                                            }
                                          }
                                        }
                                      }
                                    }
                                  ]
                                }
                              }
                            ],
                            "continuations": [
                              { "nextContinuationData": { "continuation": "next_page_token" } }
                            ]
                          }
                        }
                      }
                    }
                  ]
                }
              }
            }
        """.trimIndent()

        val root = YtMusicJsonParser.parseObjectOrNull(json)
        assertNotNull(root)
        assertEquals("CgtDemoVisitor123", YtMusicJsonParser.extractVisitorData(root!!))

        val parsed = YtMusicJsonParser.parseHome(root)
        assertEquals("next_page_token", parsed.continuationToken)
        assertEquals(1, parsed.home.moods.size)
        assertEquals("Energize", parsed.home.moods.first().title)

        val shelf = parsed.home.shelves.single()
        assertEquals("Quick picks", shelf.title)
        assertEquals(2, shelf.items.size)

        val songItem = shelf.items[0]
        assertEquals(YtMusicItemKind.SONG, songItem.kind)
        assertEquals("Midnight City", songItem.title)
        assertEquals("M83", songItem.artistNames)
        assertEquals("Hurry Up, We're Dreaming", songItem.album?.name)
        assertEquals(243, songItem.durationSeconds)
        assertEquals("https://lh3.googleusercontent.com/art=w600-h600-l90-rj", songItem.coverUrl)

        val track = songItem.toMusicTrack()
        assertNotNull(track)
        assertEquals("yt:dQw4w9WgXcQ", track!!.id)
        assertEquals("M83", track.artist)
        assertEquals("Hurry Up, We're Dreaming", track.album)

        val playlistItem = shelf.items[1]
        assertEquals(YtMusicItemKind.PLAYLIST, playlistItem.kind)
        assertEquals("RDCLAK5uy", playlistItem.id)
        assertNull(playlistItem.toMusicTrack())
        assertEquals("https://lh3.googleusercontent.com/mix=w600-h600", playlistItem.coverUrl)
    }

    @Test
    fun `parses filtered song search and autocomplete suggestions`() {
        val searchJson = """
            {
              "contents": {
                "tabbedSearchResultsRenderer": {
                  "tabs": [
                    {
                      "tabRenderer": {
                        "content": {
                          "sectionListRenderer": {
                            "contents": [
                              {
                                "musicShelfRenderer": {
                                  "title": { "runs": [{ "text": "Songs" }] },
                                  "contents": [
                                    {
                                      "musicResponsiveListItemRenderer": {
                                        "playlistItemData": { "videoId": "abc123def45" },
                                        "flexColumns": [
                                          { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Starboy" }] } } },
                                          {
                                            "musicResponsiveListItemFlexColumnRenderer": {
                                              "text": {
                                                "runs": [
                                                  { "text": "The Weeknd" },
                                                  { "text": " • " },
                                                  { "text": "3:50" }
                                                ]
                                              }
                                            }
                                          }
                                        ],
                                        "badges": [
                                          { "musicInlineBadgeRenderer": { "icon": { "iconType": "MUSIC_EXPLICIT_BADGE" } } }
                                        ]
                                      }
                                    }
                                  ]
                                }
                              }
                            ]
                          }
                        }
                      }
                    }
                  ]
                }
              }
            }
        """.trimIndent()

        val root = YtMusicJsonParser.parseObjectOrNull(searchJson)!!
        val items = YtMusicJsonParser.parseSearchOnly(root, YtMusicItemKind.SONG)
        assertEquals(1, items.size)
        assertEquals("Starboy", items.first().title)
        assertEquals("The Weeknd", items.first().artistNames)
        assertEquals(230, items.first().durationSeconds)
        assertTrue(items.first().explicit)

        val suggestJson = """
            {
              "contents": [
                {
                  "searchSuggestionsSectionRenderer": {
                    "contents": [
                      { "searchSuggestionRenderer": { "suggestion": { "runs": [{ "text": "starboy the weeknd" }] } } }
                    ]
                  }
                }
              ]
            }
        """.trimIndent()
        val suggestions = YtMusicJsonParser.parseSuggestions(YtMusicJsonParser.parseObjectOrNull(suggestJson)!!)
        assertEquals(listOf("starboy the weeknd"), suggestions)
    }

    @Test
    fun `parses lyrics browseId and plain lyrics text from Innertube next and browse`() {
        val nextJson = """
            {
              "contents": {
                "singleColumnMusicWatchNextResultsRenderer": {
                  "tabbedRenderer": {
                    "watchNextTabbedResultsRenderer": {
                      "tabs": [
                        { "tabRenderer": { "title": "Up next" } },
                        {
                          "tabRenderer": {
                            "title": "Lyrics",
                            "endpoint": { "browseEndpoint": { "browseId": "MPLYtDemo123" } }
                          }
                        }
                      ]
                    }
                  }
                }
              }
            }
        """.trimIndent()
        val browseId = YtMusicJsonParser.parseLyricsBrowseId(YtMusicJsonParser.parseObjectOrNull(nextJson)!!)
        assertEquals("MPLYtDemo123", browseId)

        val browseJson = """
            {
              "contents": {
                "sectionListRenderer": {
                  "contents": [
                    {
                      "musicDescriptionShelfRenderer": {
                        "description": { "runs": [{ "text": "Line one\nLine two" }] }
                      }
                    }
                  ]
                }
              }
            }
        """.trimIndent()
        val lyrics = YtMusicJsonParser.parseLyricsText(YtMusicJsonParser.parseObjectOrNull(browseJson)!!)
        assertEquals("Line one\nLine two", lyrics)
    }
}
