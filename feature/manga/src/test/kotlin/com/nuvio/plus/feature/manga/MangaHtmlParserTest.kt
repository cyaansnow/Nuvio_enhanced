package com.nuvio.plus.feature.manga

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MangaHtmlParserTest {

    @Test
    fun parseSearchResults_extractsMangaMetadataFromWeebCentralArticles() {
        val html = """
            <html>
              <body>
                <section>
                  <article class="bg-base-300 flex gap-4 p-4">
                    <a href="https://weebcentral.com/series/01J76XY7E9B8C7D6E5F4G3H2J1/Solo-Leveling">
                      <img src="https://temp.compsci88.com/cover/small/01J76XY7E9B8C7D6E5F4G3H2J1.webp"
                           alt="Solo Leveling cover" />
                    </a>
                    <div class="flex-1">
                      <a class="link-hover line-clamp-1"
                         href="https://weebcentral.com/series/01J76XY7E9B8C7D6E5F4G3H2J1/Solo-Leveling">
                        Official Solo Leveling
                      </a>
                      <div data-tip="Manhwa"></div>
                      <div><strong>Year:</strong> <span>2018</span></div>
                      <div><strong>Status:</strong> <span>Complete</span></div>
                      <div><strong>Author:</strong> <a href="/author/chugong">Chugong</a>, <a href="/author/dubu">DUBU</a></div>
                      <div><strong>Tags:</strong> <span>Action,</span> <span>Fantasy,</span> <span>Adventure</span></div>
                    </div>
                  </article>
                  <article class="bg-base-300 flex gap-4 p-4">
                    <a href="/series/01J76XY7E9B8C7D6E5F4G3H2J2/Berserk">
                      <img alt="Berserk cover" />
                    </a>
                    <div>
                      <span class="font-semibold">Status:</span> <span>Ongoing</span>
                    </div>
                  </article>
                </section>
              </body>
            </html>
        """.trimIndent()

        val results = MangaHtmlParser.parseSearchResults(html)

        assertEquals(2, results.size)

        val first = results[0]
        assertEquals("01J76XY7E9B8C7D6E5F4G3H2J1", first.id)
        assertEquals("Solo Leveling", first.title)
        assertEquals("https://temp.compsci88.com/cover/small/01J76XY7E9B8C7D6E5F4G3H2J1.webp", first.coverSmall)
        assertEquals("https://temp.compsci88.com/cover/normal/01J76XY7E9B8C7D6E5F4G3H2J1.webp", first.coverNormal)
        assertEquals("Manhwa", first.type)
        assertEquals("2018", first.year)
        assertEquals("Complete", first.status)
        assertEquals("Chugong, DUBU", first.author)
        assertEquals(listOf("Action", "Fantasy", "Adventure"), first.tags)
        assertEquals("https://weebcentral.com/series/01J76XY7E9B8C7D6E5F4G3H2J1/Solo-Leveling", first.url)

        val second = results[1]
        assertEquals("01J76XY7E9B8C7D6E5F4G3H2J2", second.id)
        assertEquals("Berserk", second.title)
        assertEquals("Ongoing", second.status)
        assertEquals("/series/01J76XY7E9B8C7D6E5F4G3H2J2/Berserk", second.url)
    }

    @Test
    fun parseSearchResults_returnsEmptyListForEmptyOrMalformedHtml() {
        assertTrue(MangaHtmlParser.parseSearchResults("").isEmpty())
        assertTrue(MangaHtmlParser.parseSearchResults("   \n\t ").isEmpty())
        assertTrue(MangaHtmlParser.parseSearchResults("<div><<<broken html").isEmpty())
        assertTrue(
            MangaHtmlParser.parseSearchResults(
                "<article><a href=\"/other/123\">Not a series</a></article>",
            ).isEmpty(),
        )
    }

    @Test
    fun parseChapters_extractsChapterNumbersTitlesAndUrls() {
        val html = """
            <html>
              <body>
                <div id="chapter-list">
                  <div class="flex items-center">
                    <a href="https://weebcentral.com/chapters/01J76CHAP00000000000000002" class="flex items-center">
                      <span class="me-2">Last Read</span>
                      <div class="grow">
                        <span>Chapter 12.5 - The Awakening</span>
                        <span class="text-xs">2 days ago</span>
                      </div>
                    </a>
                  </div>
                  <div class="flex items-center">
                    <a href="/chapters/01J76CHAP00000000000000001" class="flex items-center">
                      <div class="grow">
                        <span>Chapter 12</span>
                      </div>
                    </a>
                  </div>
                </div>
              </body>
            </html>
        """.trimIndent()

        val chapters = MangaHtmlParser.parseChapters(html)

        assertEquals(2, chapters.size)

        assertEquals("01J76CHAP00000000000000002", chapters[0].id)
        assertEquals(12.5, chapters[0].number!!, 0.001)
        assertEquals("The Awakening", chapters[0].name)
        assertEquals("Chapter 12.5 - The Awakening", chapters[0].rawName)
        assertEquals("https://weebcentral.com/chapters/01J76CHAP00000000000000002", chapters[0].url)

        assertEquals("01J76CHAP00000000000000001", chapters[1].id)
        assertEquals(12.0, chapters[1].number!!, 0.001)
        assertNull(chapters[1].name)
        assertEquals("Chapter 12", chapters[1].rawName)
        assertEquals("/chapters/01J76CHAP00000000000000001", chapters[1].url)
    }

    @Test
    fun parseChapters_returnsEmptyListForEmptyOrMalformedHtml() {
        assertTrue(MangaHtmlParser.parseChapters("").isEmpty())
        assertTrue(MangaHtmlParser.parseChapters("<<<not valid").isEmpty())
        assertTrue(
            MangaHtmlParser.parseChapters("<html><body><a href=\"/series/123\">Series</a></body></html>").isEmpty(),
        )
    }

    @Test
    fun parseChapterPages_filtersStaticAndBrandImagesAndKeepsPageUrlsInOrder() {
        val html = """
            <html>
              <body>
                <img src="/static/images/loading.gif" alt="loading" />
                <img src="https://weebcentral.com/static/brand-logo.png" alt="brand" />
                <img src="https://scans-hot.leanbox.us/manga/Solo-Leveling/0001-001.png" alt="Page 1" />
                <img src="https://scans-hot.leanbox.us/manga/Solo-Leveling/0001-002.png" alt="Page 2" />
                <img src="data:image/gif;base64,R0lGODlhAQABAIAAAAAAAP///ywAAAAAAQABAAACAUwAOw==" alt="placeholder" />
                <img data-src="https://scans-hot.leanbox.us/manga/Solo-Leveling/0001-003.png" alt="Page 3" />
              </body>
            </html>
        """.trimIndent()

        val pages = MangaHtmlParser.parseChapterPages(html)

        assertEquals(
            listOf(
                "https://scans-hot.leanbox.us/manga/Solo-Leveling/0001-001.png",
                "https://scans-hot.leanbox.us/manga/Solo-Leveling/0001-002.png",
                "https://scans-hot.leanbox.us/manga/Solo-Leveling/0001-003.png",
            ),
            pages,
        )
    }

    @Test
    fun parseChapterPages_returnsEmptyListForEmptyOrMalformedHtml() {
        assertTrue(MangaHtmlParser.parseChapterPages("").isEmpty())
        assertTrue(MangaHtmlParser.parseChapterPages("<<<broken").isEmpty())
        assertTrue(
            MangaHtmlParser.parseChapterPages("<html><body><img src=\"/static/icon.png\" /></body></html>").isEmpty(),
        )
    }

    @Test
    fun parseSeriesDetail_extractsMetadataAndSynopsis() {
        val html = """
            <html>
              <body>
                <h1>Official Vagabond</h1>
                <section class="md:w-4/12">
                  <ul>
                    <li><strong>Type:</strong> <a href="/type/manga">Manga</a></li>
                    <li><strong>Status:</strong> <a href="/status/hiatus">Hiatus</a></li>
                    <li><strong>Released:</strong> <span>1998</span></li>
                    <li><strong>Author(s):</strong> <a href="/author/inoue">Takehiko Inoue</a></li>
                    <li><strong>Tags(s):</strong> <a href="/tag/action">Action</a> <a href="/tag/drama">Drama</a></li>
                  </ul>
                </section>
                <p class="whitespace-pre-wrap">Striving for enlightenment by way of the sword, Shinmen Takezo leaves behind his village.</p>
              </body>
            </html>
        """.trimIndent()

        val detail = MangaHtmlParser.parseSeriesDetail(html, "01J76XY7E9B8C7D6E5F4G3H2J9")!!

        assertEquals("01J76XY7E9B8C7D6E5F4G3H2J9", detail.id)
        assertEquals("Vagabond", detail.title)
        assertEquals("Manga", detail.type)
        assertEquals("Hiatus", detail.status)
        assertEquals("1998", detail.year)
        assertEquals("Takehiko Inoue", detail.author)
        assertEquals(listOf("Action", "Drama"), detail.tags)
        assertEquals(
            "Striving for enlightenment by way of the sword, Shinmen Takezo leaves behind his village.",
            detail.synopsis,
        )
    }
}
