package com.nuvio.app.features.plugins

import kotlinx.coroutines.flow.StateFlow

expect object PluginRepository {
    val uiState: StateFlow<PluginsUiState>

    fun initialize()

    suspend fun preload(profileId: Int)

    fun onProfileChanged(profileId: Int)

    fun clearLocalState()

    suspend fun pullFromServer(profileId: Int)

    suspend fun addRepository(rawUrl: String): AddPluginRepositoryResult

    fun removeRepository(manifestUrl: String)

    fun refreshAll()

    fun refreshRepository(manifestUrl: String, pushAfterRefresh: Boolean = false)

    fun toggleScraper(scraperId: String, enabled: Boolean)

    fun setPluginsEnabled(enabled: Boolean)

    fun setGroupStreamsByRepository(enabled: Boolean)

    fun setLocalPluginSearchPaused(paused: Boolean)

    fun getEnabledScrapersForType(type: String): List<PluginScraper>

    suspend fun testScraper(scraperId: String): Result<List<PluginRuntimeResult>>

    suspend fun executeScraper(
        scraper: PluginScraper,
        tmdbId: String,
        mediaType: String,
        season: Int?,
        episode: Int?,
    ): Result<List<PluginRuntimeResult>>

    suspend fun getReadingCatalog(
        scraper: PluginScraper,
        mediaType: String,
        page: Int = 1,
    ): Result<List<PluginReadingItem>>

    suspend fun searchReading(
        scraper: PluginScraper,
        query: String,
        mediaType: String,
        page: Int = 1,
    ): Result<List<PluginReadingItem>>

    suspend fun getReadingChapters(
        scraper: PluginScraper,
        itemId: String,
        mediaType: String,
    ): Result<List<PluginReadingChapter>>

    suspend fun getReadingContent(
        scraper: PluginScraper,
        itemId: String,
        chapterId: String,
        mediaType: String,
    ): Result<PluginReadingContent>
}