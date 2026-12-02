package com.nuvio.plus.feature.audiobooks

import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.nodes.Element

/**
 * HTML parser for WordPress and scraper-based audiobook sources using `ksoup`.
 * All parse functions return empty lists or null gracefully on empty or malformed HTML.
 */
object AudiobookHtmlParser {

    private val BRACKET_TAG_REGEX =
        Regex("""\[\s*(?:Listen|Download|Audiobook|Stream|MP3|Free)\s*]""", RegexOption.IGNORE_CASE)
    private val QUOTED_TITLE_REGEX = Regex("""["“]([^"”]+)["”]""")
    private val QUOTE_CHARS_REGEX = Regex("""["“”„‘’]""")
    private val AUDIOBOOK_WORD_REGEX = Regex("""\s*Audiobook\s*""", RegexOption.IGNORE_CASE)
    private val TRAILING_PUNCT_REGEX = Regex("""[,:\-–—\s]+$""")
    private val LEADING_PUNCT_REGEX = Regex("""^[,:\-–—\s]+""")
    private val AUDIOZAIC_WINDOW_OPEN_REGEX = Regex("""window\.open\(\s*'([^']+)'""")

    /**
     * Parses WordPress search/archive HTML into [AudiobookItem] entries for the given [source].
     */
    fun parseWpSearchResults(html: String, source: String): List<AudiobookItem> {
        if (html.isBlank()) return emptyList()

        return runCatching {
            val doc = Ksoup.parse(html)
            val blocks = doc.select("article, div[class*=post], li[class*=post]")
            val candidateContainers: List<Element> = if (blocks.isNotEmpty()) blocks else listOf(doc)

            val seenUrls = LinkedHashSet<String>()
            val results = mutableListOf<AudiobookItem>()

            for (block in candidateContainers) {
                val link = block.selectFirst("h2 a[href], h3 a[href]") ?: continue
                val pageUrl = link.attr("href").trim()
                if (pageUrl.isBlank() || !seenUrls.add(pageUrl)) continue

                val rawTitle = link.text()
                val title = cleanAudiobookTitle(rawTitle)
                if (title.isBlank()) continue

                val coverUrl = extractCoverUrl(block)

                results += AudiobookItem(
                    id = "${source}_$pageUrl",
                    title = title,
                    source = source,
                    pageUrl = pageUrl,
                    coverUrl = coverUrl,
                    bookId = pageUrl,
                )
            }
            results
        }.getOrDefault(emptyList())
    }

    /**
     * Parses `<audio>` and `<source src="...">` elements from a WordPress chapter page in document order.
     */
    fun parseWpChapters(html: String): List<AudiobookChapter> = parseWpChapters(html, emptyMap())

    /**
     * Parses `<audio>` and `<source src="...">` elements and attaches [headers] to each chapter.
     */
    fun parseWpChapters(
        html: String,
        headers: Map<String, String>,
        singleTitle: String? = null,
        multiPrefix: String = "Chapter",
    ): List<AudiobookChapter> {
        if (html.isBlank()) return emptyList()

        return runCatching {
            val doc = Ksoup.parse(html)
            val mediaElements = doc.select("audio[src], source[src]")
            val streamUrls = mutableListOf<String>()
            val seen = LinkedHashSet<String>()

            for (element in mediaElements) {
                val src = element.attr("src").trim()
                if (src.isNotBlank() && seen.add(src)) {
                    streamUrls += src
                }
            }

            streamUrls.mapIndexed { index, url ->
                val title = if (streamUrls.size == 1 && singleTitle != null) {
                    singleTitle
                } else {
                    "$multiPrefix ${index + 1}"
                }
                AudiobookChapter(
                    title = title,
                    streamUrl = url,
                    headers = headers,
                )
            }
        }.getOrDefault(emptyList())
    }

    /**
     * Parses AudioAZ search result links (`/en/audiobook/...` or `/en/archive/...`).
     */
    fun parseAudioAzSearchResults(html: String): List<AudiobookItem> {
        if (html.isBlank()) return emptyList()

        return runCatching {
            val doc = Ksoup.parse(html)
            val links = doc.select("a[href^=/en/audiobook/], a[href^=/en/archive/]")
            val seen = LinkedHashSet<String>()
            val results = mutableListOf<AudiobookItem>()

            for (link in links) {
                val href = link.attr("href").trim()
                if (href.isBlank() || !seen.add(href)) continue
                val title = link.attr("title").trim().ifBlank { link.text().trim() }
                if (title.isBlank()) continue
                val pageUrl = "https://audioaz.com$href"
                results += AudiobookItem(
                    id = "az_$href",
                    title = cleanAudiobookTitle(title),
                    source = AudiobookSource.AUDIO_AZ.id,
                    pageUrl = pageUrl,
                    coverUrl = null,
                    bookId = pageUrl,
                )
            }
            results
        }.getOrDefault(emptyList())
    }

    /**
     * Extracts the target listen URL from an Audiozaic book page.
     */
    fun parseAudiozaicListenUrl(html: String): String? {
        if (html.isBlank()) return null
        val match = AUDIOZAIC_WINDOW_OPEN_REGEX.find(html) ?: return null
        val raw = match.groupValues.getOrNull(1)?.trim().orEmpty()
        if (raw.isBlank()) return null
        return if (raw.startsWith("/")) "https://audiozaic.com$raw" else raw
    }

    /**
     * Extracts encrypted `data-src` playlist blobs from an Audiobooks4Soul page.
     */
    fun parseAudiobooks4SoulEncryptedBlobs(html: String): List<String> {
        if (html.isBlank()) return emptyList()
        return runCatching {
            val doc = Ksoup.parse(html)
            val playlist = doc.selectFirst("div.simp-playlist, div[class*=simp-playlist]") ?: return emptyList()
            playlist.select("[data-src]")
                .mapNotNull { it.attr("data-src").trim().takeIf(String::isNotBlank) }
        }.getOrDefault(emptyList())
    }

    internal fun cleanAudiobookTitle(rawTitle: String): String {
        var title = rawTitle
            .replace("&#8220;", "\"")
            .replace("&#8221;", "\"")
            .replace("&#8217;", "'")
            .replace("&#8216;", "'")
            .replace("&#8211;", "–")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .trim()

        title = BRACKET_TAG_REGEX.replace(title, "")

        val quoteMatch = QUOTED_TITLE_REGEX.find(title)
        val quoted = quoteMatch?.groupValues?.getOrNull(1)?.trim().orEmpty()
        if (quoted.isNotEmpty()) {
            title = quoted
        }

        title = QUOTE_CHARS_REGEX.replace(title, "")
        title = AUDIOBOOK_WORD_REGEX.replace(title, " ")
        title = TRAILING_PUNCT_REGEX.replace(title, "")
        title = LEADING_PUNCT_REGEX.replace(title, "")
        title = title.trim()

        return title.ifEmpty { rawTitle.trim() }
    }

    private fun extractCoverUrl(block: Element): String? {
        val images = block.select("img")
        for (img in images) {
            for (attr in COVER_IMAGE_ATTRS) {
                val candidate = img.attr(attr).trim()
                if (candidate.isNotBlank() &&
                    !candidate.startsWith("data:image", ignoreCase = true) &&
                    !candidate.contains("histats.com", ignoreCase = true) &&
                    !candidate.contains("yandex.ru", ignoreCase = true)
                ) {
                    return candidate
                }
            }
        }
        return null
    }

    private val COVER_IMAGE_ATTRS = listOf("data-lazy-src", "data-src", "src")
}
