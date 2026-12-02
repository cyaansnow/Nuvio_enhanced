package com.nuvio.plus.feature.audiobooks

import com.nuvio.plus.core.database.InMemoryPreferencesStore
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudiobookRepositoryTest {

    @Test
    fun `persists progress speed bookmarks and scrapes browse shelves`() = runBlocking {
        val sampleHtml = """
            <html><body>
              <article class="post">
                <h2 class="entry-title"><a href="https://goldenaudiobooks.com/dune-audiobook/">Dune – Frank Herbert</a></h2>
                <img src="https://goldenaudiobooks.com/dune.jpg" />
              </article>
            </body></html>
        """.trimIndent()
        val client = HttpClient(OkHttp) {
            engine {
                addInterceptor { chain ->
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(sampleHtml.toResponseBody("text/html".toMediaType()))
                        .build()
                }
            }
        }

        val store = InMemoryPreferencesStore()
        val repo = AudiobookRepository(store, httpClient = client)
        val book = AudiobookItem(
            id = "golden_dune",
            title = "Dune – Frank Herbert",
            source = AudiobookSource.GOLDEN.id,
            pageUrl = "https://goldenaudiobooks.com/dune-audiobook/",
        )

        repo.saveProgress(book, chapterIndex = 3, positionMs = 125_000L)
        assertEquals(3, repo.getProgress(book.id)?.chapterIndex)
        assertEquals(125_000L, repo.getProgress(book.id)?.positionMs)
        assertEquals(1, repo.getRecentBooks().size)

        repo.setPlaybackSpeed(1.5f)
        assertEquals(1.5f, repo.getPlaybackSpeed(), 0.01f)

        val bm = repo.addBookmark(book, chapterIndex = 3, positionMs = 125_000L, label = "Arrakis arrival")
        assertEquals(1, repo.getBookmarks(book.id).size)
        assertEquals("Arrakis arrival", bm.label)

        repo.removeBookmark(book.id, bm.id)
        assertTrue(repo.getBookmarks(book.id).isEmpty())

        val shelves = repo.fetchBrowseShelves()
        assertTrue(shelves.isNotEmpty())
        assertTrue(shelves.any { shelf -> shelf.books.any { it.title.contains("Dune") } })
    }
}
