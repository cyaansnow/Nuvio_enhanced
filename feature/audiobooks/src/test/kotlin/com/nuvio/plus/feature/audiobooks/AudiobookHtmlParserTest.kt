package com.nuvio.plus.feature.audiobooks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudiobookHtmlParserTest {

    @Test
    fun parseWpSearchResults_extractsTitlePageUrlAndCoverUrlFromArticleHtml() {
        val html = """
            <html>
              <body>
                <main>
                  <article class="post-101">
                    <div class="post-thumbnail">
                      <img src="data:image/gif;base64,R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7"
                           data-lazy-src="https://cdn.example.com/covers/dune.jpg" alt="Dune cover" />
                    </div>
                    <h2 class="entry-title">
                      <a href="https://goldenaudiobooks.com/frank-herbert-dune-audiobook/">
                        Frank Herbert &#8211; &#8220;Dune&#8221; Audiobook [Listen]
                      </a>
                    </h2>
                  </article>
                  <article class="post-102">
                    <img src="https://mc.yandex.ru/watch/12345" />
                    <img data-src="https://cdn.example.com/covers/hobbit.jpg" />
                    <h3 class="entry-title">
                      <a href="https://goldenaudiobooks.com/the-hobbit-audiobook/">
                        The Hobbit Audiobook [MP3]
                      </a>
                    </h3>
                  </article>
                </main>
              </body>
            </html>
        """.trimIndent()

        val results = AudiobookHtmlParser.parseWpSearchResults(html, source = "goldenaudiobooks")

        assertEquals(2, results.size)

        assertEquals("Dune", results[0].title)
        assertEquals("https://goldenaudiobooks.com/frank-herbert-dune-audiobook/", results[0].pageUrl)
        assertEquals("https://cdn.example.com/covers/dune.jpg", results[0].coverUrl)
        assertEquals("goldenaudiobooks", results[0].source)

        assertEquals("The Hobbit", results[1].title)
        assertEquals("https://goldenaudiobooks.com/the-hobbit-audiobook/", results[1].pageUrl)
        assertEquals("https://cdn.example.com/covers/hobbit.jpg", results[1].coverUrl)
        assertEquals("goldenaudiobooks", results[1].source)
    }

    @Test
    fun parseWpSearchResults_returnsEmptyListForEmptyOrMalformedHtml() {
        assertTrue(AudiobookHtmlParser.parseWpSearchResults("", "goldenaudiobooks").isEmpty())
        assertTrue(AudiobookHtmlParser.parseWpSearchResults("   \n\t ", "goldenaudiobooks").isEmpty())
        assertTrue(AudiobookHtmlParser.parseWpSearchResults("<div><<<broken html", "goldenaudiobooks").isEmpty())
        assertTrue(
            AudiobookHtmlParser.parseWpSearchResults(
                "<article><p>No heading link here</p></article>",
                "goldenaudiobooks",
            ).isEmpty(),
        )
    }

    @Test
    fun parseWpChapters_extractsAudioAndSourceUrlsInOrder() {
        val html = """
            <html>
              <body>
                <div class="entry-content">
                  <audio controls>
                    <source src="https://audio.example.com/book/ch01.mp3?_=1" type="audio/mpeg" />
                  </audio>
                  <audio controls src="https://audio.example.com/book/ch02.mp3"></audio>
                  <audio controls>
                    <source src="https://audio.example.com/book/ch03.mp3" type="audio/mpeg" />
                  </audio>
                </div>
              </body>
            </html>
        """.trimIndent()

        val chapters = AudiobookHtmlParser.parseWpChapters(html)

        assertEquals(3, chapters.size)
        assertEquals("Chapter 1", chapters[0].title)
        assertEquals("https://audio.example.com/book/ch01.mp3?_=1", chapters[0].streamUrl)
        assertEquals("Chapter 2", chapters[1].title)
        assertEquals("https://audio.example.com/book/ch02.mp3", chapters[1].streamUrl)
        assertEquals("Chapter 3", chapters[2].title)
        assertEquals("https://audio.example.com/book/ch03.mp3", chapters[2].streamUrl)
    }

    @Test
    fun parseWpChapters_returnsEmptyListWhenNoAudioPresentOrMalformed() {
        assertTrue(AudiobookHtmlParser.parseWpChapters("").isEmpty())
        assertTrue(AudiobookHtmlParser.parseWpChapters("<<<not valid").isEmpty())
        assertTrue(
            AudiobookHtmlParser.parseWpChapters(
                "<html><body><p>No audio elements on this page.</p><audio><source src=\"\"></audio></body></html>",
            ).isEmpty(),
        )
    }

    @Test
    fun parseSourceSpecificHelpers_extractExpectedDataAndHandleEmptyHtml() {
        val azHtml = """
            <div>
              <a href="/en/audiobook/123-foundation" title="Foundation Audiobook">Listen</a>
              <a href="/en/archive/456-solaris" title="Solaris">Listen</a>
            </div>
        """.trimIndent()
        val azItems = AudiobookHtmlParser.parseAudioAzSearchResults(azHtml)
        assertEquals(2, azItems.size)
        assertEquals("Foundation", azItems[0].title)
        assertEquals("https://audioaz.com/en/audiobook/123-foundation", azItems[0].pageUrl)
        assertEquals("audioaz", azItems[0].source)

        assertEquals(
            "https://audiozaic.com/listen/dune-1",
            AudiobookHtmlParser.parseAudiozaicListenUrl("<button onclick=\"window.open('/listen/dune-1')\">Listen</button>"),
        )
        assertEquals(null, AudiobookHtmlParser.parseAudiozaicListenUrl(""))

        val soulHtml = """
            <div class="simp-playlist">
              <div data-src="abc123=="></div>
              <div data-src="def456=="></div>
            </div>
        """.trimIndent()
        assertEquals(listOf("abc123==", "def456=="), AudiobookHtmlParser.parseAudiobooks4SoulEncryptedBlobs(soulHtml))
        assertTrue(AudiobookHtmlParser.parseAudiobooks4SoulEncryptedBlobs("").isEmpty())
    }
}
