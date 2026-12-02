package com.nuvio.plus.feature.manga

import com.nuvio.plus.core.database.InMemoryPreferencesStore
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
import java.io.File
import kotlin.io.path.createTempDirectory

class MangaOfflineCacheTest {

    @Test
    fun `downloads and resolves offline manga chapter pages on disk`() = runBlocking {
        val tempDir = createTempDirectory("nuvio_manga_test").toFile()
        try {
            val client = HttpClient(OkHttp) {
                engine {
                    addInterceptor { chain ->
                        Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(byteArrayOf(1, 2, 3, 4).toResponseBody("image/webp".toMediaType()))
                            .build()
                    }
                }
            }
            val store = InMemoryPreferencesStore()
            val repo = MangaRepository(store = store, httpClient = client, offlineRootDir = tempDir)

            assertFalse(repo.isChapterDownloaded("ch-1"))
            val savedCount = repo.downloadChapterPages(
                chapterId = "ch-1",
                pageUrls = listOf("https://cdn.example.com/1.webp", "https://cdn.example.com/2.webp"),
            ).getOrThrow()

            assertEquals(2, savedCount)
            assertTrue(repo.isChapterDownloaded("ch-1"))
            val resolved0 = repo.resolvePageModel("ch-1", 0, "https://cdn.example.com/1.webp")
            assertTrue(resolved0 is File && resolved0.exists())

            repo.removeDownloadedChapter("ch-1")
            assertFalse(repo.isChapterDownloaded("ch-1"))

            // Incomplete chapter download cleans up and does not mark chapter as downloaded
            val failClient = HttpClient(OkHttp) {
                engine {
                    addInterceptor { chain ->
                        Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(404)
                            .message("Not Found")
                            .body(ByteArray(0).toResponseBody("image/webp".toMediaType()))
                            .build()
                    }
                }
            }
            val failRepo = MangaRepository(store = InMemoryPreferencesStore(), httpClient = failClient, offlineRootDir = tempDir)
            val failResult = failRepo.downloadChapterPages("ch-bad", listOf("https://cdn.example.com/1.webp"))
            assertTrue(failResult.isFailure)
            assertFalse(failRepo.isChapterDownloaded("ch-bad"))
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
