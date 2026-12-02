package com.nuvio.plus.feature.manga

import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.nodes.Element

/**
 * Stateless HTML parser for WeebCentral search results, series details, chapter lists, and page images.
 * All parsing methods return empty results or null safely on empty or malformed HTML.
 */
object MangaHtmlParser {

    const val WEEBCENTRAL_BASE_URL: String = "https://weebcentral.com"
    const val WEEBCENTRAL_COVER_CDN: String = "https://temp.compsci88.com/cover"

    private val SERIES_ID_REGEX = Regex("""/series/([A-Za-z0-9]{26}|[A-Za-z0-9_-]{6,})""")
    private val CHAPTER_ID_REGEX = Regex("""/chapters/([A-Za-z0-9]{26}|[A-Za-z0-9_-]{6,})""")
    private val OFFICIAL_PREFIX_REGEX = Regex("""^Official\s+""", RegexOption.IGNORE_CASE)
    private val OG_TITLE_SUFFIX_REGEX = Regex("""\s*-\s*Weeb\s*Central.*$""", RegexOption.IGNORE_CASE)
    private val YEAR_REGEX = Regex("""\b(19\d\d|20\d\d)\b""")
    private val LEADING_COLON_REGEX = Regex("""^\s*:\s*""")
    private val LAST_READ_REGEX = Regex("""Last Read""", RegexOption.IGNORE_CASE)
    private val SERIES_TYPES = setOf("Manga", "Manhwa", "Manhua", "OEL")

    /**
     * Extracts the WeebCentral series identifier from a series URL or path.
     */
    fun extractSeriesId(url: String): String? {
        val candidate = SERIES_ID_REGEX.find(url)?.groupValues?.getOrNull(1) ?: return null
        return candidate.takeUnless { it.equals("data", ignoreCase = true) }
    }

    /**
     * Extracts the WeebCentral chapter identifier from a chapter URL or path.
     */
    fun extractChapterId(url: String): String? {
        val candidate = CHAPTER_ID_REGEX.find(url)?.groupValues?.getOrNull(1) ?: return null
        return candidate.takeUnless { it.equals("images", ignoreCase = true) }
    }

    /**
     * Parses WeebCentral `/search/data` HTML fragments into [MangaItem] entries.
     */
    fun parseSearchResults(html: String): List<MangaItem> {
        if (html.isBlank()) return emptyList()

        return runCatching {
            val doc = Ksoup.parse(html)
            val articles = doc.select("article")
            val seenIds = LinkedHashSet<String>()
            val results = mutableListOf<MangaItem>()

            for (article in articles) {
                val seriesLink = article.selectFirst("a[href*=/series/]") ?: continue
                val href = seriesLink.attr("href").trim()
                val seriesId = extractSeriesId(href) ?: continue
                if (!seenIds.add(seriesId)) continue

                val title = extractSearchTitle(article, seriesLink)
                val type = extractSeriesType(article)
                val metadata = extractSearchMetadata(article)

                results += MangaItem(
                    id = seriesId,
                    title = title,
                    coverSmall = "$WEEBCENTRAL_COVER_CDN/small/$seriesId.webp",
                    coverNormal = "$WEEBCENTRAL_COVER_CDN/normal/$seriesId.webp",
                    type = type,
                    status = metadata.status,
                    year = metadata.year,
                    author = metadata.author,
                    tags = metadata.tags,
                    url = href,
                )
            }
            results
        }.getOrDefault(emptyList())
    }

    /**
     * Parses a WeebCentral `/series/{id}` page into a detailed [MangaItem].
     */
    fun parseSeriesDetail(html: String, seriesId: String): MangaItem? {
        if (html.isBlank() || seriesId.isBlank()) return null

        return runCatching {
            val doc = Ksoup.parse(html)
            var title = doc.selectFirst("h1")?.text()?.trim().orEmpty()
            title = title.replace(OFFICIAL_PREFIX_REGEX, "").trim()
            if (title.isEmpty()) {
                val ogTitle = doc.selectFirst("""meta[property="og:title"]""")?.attr("content").orEmpty()
                title = ogTitle.replace(OG_TITLE_SUFFIX_REGEX, "").trim()
            }

            val sidebar = doc.selectFirst("section.md\\:w-4\\/12") ?: doc.selectFirst("section")
            val items = sidebar?.select("li, div.flex, div.grid") ?: doc.select("li")
            val details = LinkedHashMap<String, List<String>>()

            for (element in items) {
                val strong = element.selectFirst("strong, b, span.font-bold, span.font-semibold") ?: continue
                val strongText = strong.text().trim()
                val label = strongText.replace(":", "").replace("(s)", "").trim()
                if (label.isEmpty() || details.containsKey(label)) continue

                val links = element.select("a")
                val values = if (links.isNotEmpty()) {
                    links.map { it.text().trim() }
                        .filter { it.isNotEmpty() && it != strongText && !it.contains("RSS") }
                } else {
                    var rawText = element.text().trim()
                    if (rawText.startsWith(strongText)) {
                        rawText = rawText.removePrefix(strongText).trim()
                    }
                    rawText = rawText.replace(LEADING_COLON_REGEX, "").trim()
                    if (rawText.isNotEmpty()) listOf(rawText) else emptyList()
                }

                if (values.isNotEmpty()) {
                    details[label] = values
                }
            }

            val year = extractDetailYear(details, html)
            val synopsis = extractDetailSynopsis(doc)
            val tags = details.entries
                .filter { (key, _) ->
                    val lower = key.lowercase()
                    lower.contains("tag") || lower.contains("genre")
                }
                .flatMap { it.value }
                .ifEmpty { details["Tag"] ?: details["Tags"] ?: details["Genres"] ?: emptyList() }

            MangaItem(
                id = seriesId,
                title = title.ifBlank { seriesId },
                coverSmall = "$WEEBCENTRAL_COVER_CDN/small/$seriesId.webp",
                coverNormal = "$WEEBCENTRAL_COVER_CDN/normal/$seriesId.webp",
                type = details["Type"]?.firstOrNull().orEmpty(),
                status = details["Status"]?.firstOrNull().orEmpty(),
                year = year,
                author = (details["Author"] ?: details["Author(s)"] ?: emptyList()).joinToString(", "),
                tags = tags,
                synopsis = synopsis,
                url = "/series/$seriesId",
            )
        }.getOrNull()
    }

    /**
     * Parses WeebCentral `/series/{id}/full-chapter-list` HTML into [MangaChapter] entries.
     */
    fun parseChapters(html: String): List<MangaChapter> {
        if (html.isBlank()) return emptyList()

        return runCatching {
            val doc = Ksoup.parse(html)
            val links = doc.select("a[href*=/chapters/]")
            val seenIds = LinkedHashSet<String>()
            val chapters = mutableListOf<MangaChapter>()

            for (link in links) {
                val href = link.attr("href").trim()
                val chapterId = extractChapterId(href) ?: continue
                if (!seenIds.add(chapterId)) continue

                val titleSpan = link.selectFirst(".grow > span:first-child")
                    ?: link.selectFirst("span:not([class*=link-info]):not([class*=me-2])")
                var chapterName = titleSpan?.text()?.trim().orEmpty()
                if (chapterName.isEmpty()) {
                    chapterName = link.text().trim().replace(LAST_READ_REGEX, "").trim()
                }

                if (chapterName.isNotEmpty()) {
                    chapters += MangaChapter.fromRaw(
                        id = chapterId,
                        rawName = chapterName,
                        url = href,
                    )
                }
            }
            chapters
        }.getOrDefault(emptyList())
    }

    /**
     * Parses WeebCentral `/chapters/{id}/images` HTML into ordered page image URLs,
     * filtering out static UI assets, brand images, and inline data placeholders.
     */
    fun parseChapterPages(html: String): List<String> {
        if (html.isBlank()) return emptyList()

        return runCatching {
            val doc = Ksoup.parse(html)
            val seenUrls = LinkedHashSet<String>()
            val images = mutableListOf<String>()

            for (img in doc.select("img")) {
                val rawSrc = img.attr("src").trim().ifEmpty { img.attr("data-src").trim() }
                if (rawSrc.isEmpty()) continue
                if (rawSrc.startsWith("data:", ignoreCase = true)) continue
                if (rawSrc.contains("/static/", ignoreCase = true)) continue
                if (rawSrc.contains("brand", ignoreCase = true)) continue

                val normalized = when {
                    rawSrc.startsWith("//") -> "https:$rawSrc"
                    rawSrc.startsWith("/") -> "$WEEBCENTRAL_BASE_URL$rawSrc"
                    else -> rawSrc
                }
                if (seenUrls.add(normalized)) {
                    images += normalized
                }
            }
            images
        }.getOrDefault(emptyList())
    }

    private fun extractSearchTitle(article: Element, seriesLink: Element): String {
        var title = article.selectFirst("a.line-clamp-1, a.link-hover")?.text()?.trim().orEmpty()

        if (title.isEmpty()) {
            val alt = article.selectFirst("img")?.attr("alt")?.trim().orEmpty()
            title = if (alt.lowercase().endsWith(" cover")) {
                alt.dropLast(6).trim()
            } else {
                alt
            }
        }

        if (title.isEmpty()) {
            title = seriesLink.text().trim().lineSequence().firstOrNull()?.trim().orEmpty()
        }

        return title.replace(OFFICIAL_PREFIX_REGEX, "").trim()
    }

    private fun extractSeriesType(article: Element): String {
        for (element in article.select("[data-tip]")) {
            val tip = element.attr("data-tip").trim()
            if (tip in SERIES_TYPES) return tip
        }
        return ""
    }

    private data class SearchMetadata(
        val year: String = "",
        val status: String = "",
        val author: String = "",
        val tags: List<String> = emptyList(),
    )

    private fun extractSearchMetadata(article: Element): SearchMetadata {
        var year = ""
        var status = ""
        var author = ""
        var tags = emptyList<String>()

        for (container in article.select("div, li")) {
            val strong = container.selectFirst("strong, b, span.font-bold, span.font-semibold") ?: continue
            val label = strong.text().trim().lowercase()

            when {
                label.contains("tag") || label.contains("genre") -> {
                    val extracted = container.select("span")
                        .asSequence()
                        .filter { it != strong }
                        .map { it.text().replace(",", "").trim() }
                        .filter {
                            it.isNotEmpty() &&
                                !it.lowercase().contains("tag") &&
                                !it.lowercase().contains("genre")
                        }
                        .toList()
                    if (extracted.isNotEmpty()) tags = extracted
                }

                label.contains("year") || label.contains("date") -> {
                    val value = container.select("span").firstOrNull { it != strong }?.text()?.trim().orEmpty()
                    if (value.isNotEmpty()) year = value
                }

                label.contains("status") -> {
                    val value = container.select("span").firstOrNull { it != strong }?.text()?.trim().orEmpty()
                    if (value.isNotEmpty()) status = value
                }

                label.contains("author") -> {
                    val links = container.select("a")
                        .map { it.text().trim() }
                        .filter { it.isNotEmpty() }
                    author = if (links.isNotEmpty()) {
                        links.joinToString(", ")
                    } else {
                        container.select("span").firstOrNull { it != strong }?.text()?.trim().orEmpty()
                    }
                }
            }
        }

        return SearchMetadata(
            year = year,
            status = status,
            author = author,
            tags = tags,
        )
    }

    private fun extractDetailYear(details: Map<String, List<String>>, html: String): String {
        val possibleYearKeys = listOf("Released", "Release Year", "Year", "Published", "Date", "Release")
        for (key in possibleYearKeys) {
            val rawVal = details[key]?.firstOrNull()?.trim().orEmpty()
            if (rawVal.isNotEmpty()) {
                return YEAR_REGEX.find(rawVal)?.groupValues?.getOrNull(1) ?: rawVal
            }
        }
        return YEAR_REGEX.find(html)?.groupValues?.getOrNull(1).orEmpty()
    }

    private fun extractDetailSynopsis(doc: com.fleeksoft.ksoup.nodes.Document): String {
        val explicit = doc.selectFirst("p.whitespace-pre-wrap, .whitespace-pre-wrap")?.text()?.trim().orEmpty()
        if (explicit.isNotEmpty()) return explicit

        for (p in doc.select("p")) {
            val text = p.text().trim()
            if (text.length > 30 &&
                !text.contains("Copyright") &&
                !text.contains("verified") &&
                !text.contains("Last Read") &&
                !text.contains("Chapter") &&
                !text.contains("emoji")
            ) {
                return text
            }
        }
        return ""
    }
}
