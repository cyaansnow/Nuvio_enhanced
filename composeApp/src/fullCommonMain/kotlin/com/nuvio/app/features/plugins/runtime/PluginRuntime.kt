package com.nuvio.app.features.plugins.runtime

import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.features.plugins.PluginReadingChapter
import com.nuvio.app.features.plugins.PluginReadingContent
import com.nuvio.app.features.plugins.PluginReadingItem
import com.nuvio.app.features.plugins.PluginReadingPage
import com.nuvio.app.features.plugins.PluginRuntimeResult
import com.nuvio.app.features.plugins.PluginStorage
import com.nuvio.app.features.plugins.runtime.crypto.CryptoBridge
import com.nuvio.app.features.plugins.runtime.dom.DomBridge
import com.nuvio.app.features.plugins.runtime.host.HostApiRegistry
import com.nuvio.app.features.plugins.runtime.host.HostFunctions
import com.nuvio.app.features.plugins.runtime.js.JsBindings
import com.nuvio.app.features.plugins.runtime.js.JsRuntime
import com.dokar.quickjs.binding.function
import com.nuvio.app.features.plugins.runtime.network.FetchBridge
import com.nuvio.app.features.plugins.runtime.network.UrlBridge
import com.nuvio.app.features.plugins.runtime.wasm.WasmBridge
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import com.nuvio.app.features.streams.toStreamClearKeys
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.generic_unknown
import org.jetbrains.compose.resources.getString

internal const val PLUGIN_TIMEOUT_MS = 60_000L
internal const val MAX_CONCURRENT_PLUGINS = 4

internal object PluginRuntime {
    private val json = Json { ignoreUnknownKeys = true }

    fun setSearchPaused(paused: Boolean) = Unit

    suspend fun executePlugin(
        code: String,
        tmdbId: String,
        mediaType: String,
        season: Int?,
        episode: Int?,
        scraperId: String,
        respectSearchPause: Boolean = true,
    ): List<PluginRuntimeResult> = withContext(Dispatchers.Default) {
        val scraperSettingsJson = PluginStorage.loadScraperSettings(scraperId) ?: "{}"
        val scraperSettingsMap = runCatching {
            json.decodeFromString<Map<String, JsonElement>>(scraperSettingsJson)
        }.getOrElse { emptyMap() }

        InAppLogger.info(
            "Plugins/Runtime",
            "Execute scraper=$scraperId mediaType=$mediaType tmdbId=$tmdbId season=${season ?: -1} episode=${episode ?: -1} " +
                "settingsKeys=${scraperSettingsMap.keys.sorted().joinToString(",").ifBlank { "none" }}",
        )

        runCatching {
            withTimeout(PLUGIN_TIMEOUT_MS) {
                executePluginInternal(
                    code = code,
                    tmdbId = tmdbId,
                    mediaType = mediaType,
                    season = season,
                    episode = episode,
                    scraperId = scraperId,
                    scraperSettings = scraperSettingsMap,
                )
            }
        }.onSuccess { results ->
            InAppLogger.info("Plugins/Runtime", "Completed scraper=$scraperId results=${results.size}")
        }.onFailure { error ->
            InAppLogger.warn("Plugins/Runtime", "Failed scraper=$scraperId error=${InAppLogger.throwableSummary(error)}")
        }.getOrThrow()
    }

    suspend fun getPluginSettingsLayout(
        code: String,
        scraperId: String,
    ): String? = withContext(Dispatchers.Default) {
        InAppLogger.debug("Plugins/Runtime", "Load settings layout scraper=$scraperId")
        withTimeout(PLUGIN_TIMEOUT_MS) {
            val jsRuntime = JsRuntime()
            val deferred = CompletableDeferred<String?>()

            try {
                jsRuntime.use {
                    HostApiRegistry().apply {
                        addModule(
                            HostFunctions(
                                scraperId = scraperId,
                                scraperSettingsJson = PluginStorage.loadScraperSettings(scraperId) ?: "{}",
                                onResult = {},
                            ),
                        )
                        addModule(FetchBridge())
                        addModule(UrlBridge())
                        addModule(CryptoBridge())
                    }.registerAll(this)
                    evaluate<Any?>(JsBindings.staticPolyfillCode)

                    val wrappedCode = """
                        var module = { exports: {} };
                        var exports = module.exports;
                        (function() {
                            $code
                        })();
                    """.trimIndent()
                    evaluate<Any?>(wrappedCode)

                    val callCode = """
                        (async function() {
                            try {
                                var onSettings = (typeof module !== 'undefined' && module.exports && module.exports.onSettings) || globalThis.onSettings;
                                if (typeof onSettings === 'function') {
                                    var layout = await onSettings();
                                    __capture_settings_result(JSON.stringify(layout || []));
                                } else {
                                    __capture_settings_result("[]");
                                }
                            } catch (e) {
                                console.error("onSettings error:", e);
                                __capture_settings_result("[]");
                            }
                        })();
                    """.trimIndent()
                    
                    function("__capture_settings_result") { args: Array<Any?> ->
                        deferred.complete(args.getOrNull(0)?.toString())
                        null
                    }
                    
                    evaluate<Any?>(callCode)
                    deferred.await()
                }
            } catch (e: Exception) {
                InAppLogger.warn("Plugins/Runtime", "Settings layout failed scraper=$scraperId error=${InAppLogger.throwableSummary(e)}")
                null
            }
        }
    }

    private suspend fun executePluginInternal(
        code: String,
        tmdbId: String,
        mediaType: String,
        season: Int?,
        episode: Int?,
        scraperId: String,
        scraperSettings: Map<String, JsonElement>,
    ): List<PluginRuntimeResult> {
        val jsRuntime = JsRuntime()
        val deferred = CompletableDeferred<String>()

        val domBridge = DomBridge()
        val hostRegistry = HostApiRegistry().apply {
            addModule(
                HostFunctions(
                    scraperId = scraperId,
                    scraperSettingsJson = JsonObject(scraperSettings).toString(),
                    onResult = { deferred.complete(it) },
                ),
            )
            addModule(FetchBridge())
            addModule(UrlBridge())
            addModule(CryptoBridge())
            addModule(WasmBridge())
            addModule(domBridge)
        }

        try {
            jsRuntime.use {
                hostRegistry.registerAll(this)

                val settingsJson = JsonObject(scraperSettings).toString()
                evaluate<Any?>(JsBindings.staticPolyfillCode)

                val wrappedCode = """
                    var module = { exports: {} };
                    var exports = module.exports;
                    (function() {
                        $code
                    })();
                """.trimIndent()
                evaluate<Any?>(wrappedCode)

                val tmdbIdArg = JsonPrimitive(tmdbId).toString()
                val mediaTypeArg = JsonPrimitive(mediaType).toString()
                val seasonArg = season?.toString() ?: "undefined"
                val episodeArg = episode?.toString() ?: "undefined"
                val callCode = """
                    (async function() {
                        try {
                            var getStreams = module.exports.getStreams || globalThis.getStreams;
                            if (!getStreams) {
                                console.error("getStreams function not found on module.exports or globalThis");
                                __capture_result(JSON.stringify([]));
                                return;
                            }
                            var result = await getStreams($tmdbIdArg, $mediaTypeArg, $seasonArg, $episodeArg);
                            __capture_result(JSON.stringify(result || []));
                        } catch (e) {
                            console.error("getStreams error:", e && e.message ? e.message : e, e && e.stack ? e.stack : "");
                            __capture_result(JSON.stringify([]));
                        }
                    })();
                """.trimIndent()
                evaluate<Any?>(callCode)
                
                deferred.await()
            }
            
            // Result is captured inside use block, but returned outside to satisfy compiler
            val rawResult = deferred.await()
            val parsedResults = parseJsonResults(rawResult)
            InAppLogger.debug(
                "Plugins/Runtime",
                "Parsed scraper=$scraperId rawLength=${rawResult.length} results=${parsedResults.size}",
            )
            return parsedResults
        } finally {
            domBridge.clear()
        }
    }

    private fun parseJsonResults(rawJson: String): List<PluginRuntimeResult> {
        return runCatching {
            val array = json.parseToJsonElement(rawJson) as? JsonArray ?: return emptyList()
            array.mapNotNull { element ->
                val item = element as? JsonObject ?: return@mapNotNull null
                val url = when (val urlValue = item["url"]) {
                    is JsonPrimitive -> urlValue.contentOrNull?.takeIf { it.isNotBlank() }
                    is JsonObject -> urlValue["url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                    else -> null
                } ?: return@mapNotNull null

                val headers = (item["headers"] as? JsonObject)
                    ?.mapNotNull { (key, value) ->
                        value.jsonPrimitive.contentOrNull?.let { key to it }
                    }
                    ?.toMap()
                    ?.takeIf { it.isNotEmpty() }

                val subtitles = (item["subtitles"] as? JsonArray)?.mapNotNull { subElement ->
                    val subObj = subElement as? JsonObject ?: return@mapNotNull null
                    val subUrl = subObj["url"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                    val subLang = subObj["language"]?.jsonPrimitive?.contentOrNull ?: "Unknown"
                    val subName = subObj["name"]?.jsonPrimitive?.contentOrNull
                    val subHeaders = (subObj["headers"] as? JsonObject)
                        ?.mapNotNull { (key, value) ->
                            value.jsonPrimitive.contentOrNull?.let { key to it }
                        }
                        ?.toMap()
                        ?.takeIf { it.isNotEmpty() }
                    com.nuvio.app.features.plugins.PluginSubtitleResult(
                        url = subUrl,
                        language = subLang,
                        name = subName,
                        headers = subHeaders
                    )
                }?.takeIf { it.isNotEmpty() }

                PluginRuntimeResult(
                    title = item.stringOrNull("title") ?: item.stringOrNull("name") ?: runBlocking { getString(Res.string.generic_unknown) },
                    name = item.stringOrNull("name"),
                    url = url,
                    quality = item.stringOrNull("quality"),
                    size = item.stringOrNull("size"),
                    language = item.stringOrNull("language"),
                    provider = item.stringOrNull("provider"),
                    type = item.stringOrNull("type"),
                    seeders = item["seeders"]?.jsonPrimitive?.intOrNull,
                    peers = item["peers"]?.jsonPrimitive?.intOrNull,
                    infoHash = item.stringOrNull("infoHash"),
                    headers = headers,
                    subtitles = subtitles,
                    clearKeys = (item["behaviorHints"] as? JsonObject)?.get("clearKeys").toStreamClearKeys(),
                )
            }.filter { it.url.isNotBlank() }
        }.getOrElse { emptyList() }
    }

    private suspend fun executeJsCall(
        code: String,
        scraperId: String,
        callExpression: String,
        fallbackJson: String = "[]",
    ): String = withContext(Dispatchers.Default) {
        val scraperSettingsJson = PluginStorage.loadScraperSettings(scraperId) ?: "{}"
        val scraperSettingsMap = runCatching {
            json.decodeFromString<Map<String, JsonElement>>(scraperSettingsJson)
        }.getOrElse { emptyMap() }

        withTimeout(PLUGIN_TIMEOUT_MS) {
            val jsRuntime = JsRuntime()
            val deferred = CompletableDeferred<String>()
            val domBridge = DomBridge()
            val hostRegistry = HostApiRegistry().apply {
                addModule(
                    HostFunctions(
                        scraperId = scraperId,
                        scraperSettingsJson = JsonObject(scraperSettingsMap).toString(),
                        onResult = { deferred.complete(it) },
                    ),
                )
                addModule(FetchBridge())
                addModule(UrlBridge())
                addModule(CryptoBridge())
                addModule(WasmBridge())
                addModule(domBridge)
            }

            try {
                jsRuntime.use {
                    hostRegistry.registerAll(this)
                    evaluate<Any?>(JsBindings.staticPolyfillCode)
                    val wrappedCode = """
                        var module = { exports: {} };
                        var exports = module.exports;
                        (function() {
                            $code
                        })();
                    """.trimIndent()
                    evaluate<Any?>(wrappedCode)
                    val callCode = """
                        (async function() {
                            try {
                                $callExpression
                            } catch (e) {
                                console.error("Plugin reading call error:", e && e.message ? e.message : e);
                                __capture_result(${JsonPrimitive(fallbackJson)});
                            }
                        })();
                    """.trimIndent()
                    evaluate<Any?>(callCode)
                    deferred.await()
                }
                deferred.await()
            } finally {
                domBridge.clear()
            }
        }
    }

    suspend fun getReadingCatalog(
        code: String,
        scraperId: String,
        mediaType: String,
        page: Int,
    ): List<PluginReadingItem> {
        val mediaTypeArg = JsonPrimitive(mediaType).toString()
        val raw = executeJsCall(
            code = code,
            scraperId = scraperId,
            callExpression = """
                var fn = module.exports.getReadingCatalog || globalThis.getReadingCatalog ||
                         module.exports.getCatalog || globalThis.getCatalog ||
                         module.exports.getPopular || globalThis.getPopular;
                if (typeof fn !== 'function') {
                    __capture_result("[]");
                    return;
                }
                var res = await fn($mediaTypeArg, $page);
                __capture_result(JSON.stringify(res || []));
            """.trimIndent(),
        )
        return parseReadingItems(raw, scraperId, mediaType)
    }

    suspend fun searchReading(
        code: String,
        scraperId: String,
        query: String,
        mediaType: String,
        page: Int,
    ): List<PluginReadingItem> {
        val queryArg = JsonPrimitive(query).toString()
        val mediaTypeArg = JsonPrimitive(mediaType).toString()
        val raw = executeJsCall(
            code = code,
            scraperId = scraperId,
            callExpression = """
                var fn = module.exports.searchReading || globalThis.searchReading ||
                         module.exports.search || globalThis.search;
                if (typeof fn !== 'function') {
                    __capture_result("[]");
                    return;
                }
                var res = await fn($queryArg, $mediaTypeArg, $page);
                __capture_result(JSON.stringify(res || []));
            """.trimIndent(),
        )
        return parseReadingItems(raw, scraperId, mediaType)
    }

    suspend fun getReadingChapters(
        code: String,
        scraperId: String,
        itemId: String,
        mediaType: String,
    ): List<PluginReadingChapter> {
        val itemIdArg = JsonPrimitive(itemId).toString()
        val mediaTypeArg = JsonPrimitive(mediaType).toString()
        val raw = executeJsCall(
            code = code,
            scraperId = scraperId,
            callExpression = """
                var fn = module.exports.getReadingChapters || globalThis.getReadingChapters ||
                         module.exports.getChapters || globalThis.getChapters;
                if (typeof fn !== 'function') {
                    __capture_result("[]");
                    return;
                }
                var res = await fn($itemIdArg, $mediaTypeArg);
                __capture_result(JSON.stringify(res || []));
            """.trimIndent(),
        )
        return parseReadingChapters(raw)
    }

    suspend fun getReadingContent(
        code: String,
        scraperId: String,
        itemId: String,
        chapterId: String,
        mediaType: String,
    ): PluginReadingContent {
        val itemIdArg = JsonPrimitive(itemId).toString()
        val chapterIdArg = JsonPrimitive(chapterId).toString()
        val mediaTypeArg = JsonPrimitive(mediaType).toString()
        val raw = executeJsCall(
            code = code,
            scraperId = scraperId,
            fallbackJson = "{}",
            callExpression = """
                var fn = module.exports.getReadingContent || globalThis.getReadingContent ||
                         module.exports.getChapterPages || globalThis.getChapterPages ||
                         module.exports.getPages || globalThis.getPages ||
                         module.exports.getBookContent || globalThis.getBookContent;
                if (typeof fn !== 'function') {
                    __capture_result("{}");
                    return;
                }
                var res = await fn($itemIdArg, $chapterIdArg, $mediaTypeArg);
                __capture_result(JSON.stringify(res || {}));
            """.trimIndent(),
        )
        return parseReadingContent(raw)
    }

    private fun parseReadingItems(
        rawJson: String,
        scraperId: String,
        defaultMediaType: String,
    ): List<PluginReadingItem> = runCatching {
        val array = json.parseToJsonElement(rawJson) as? JsonArray ?: return emptyList()
        array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val id = obj.stringOrNull("id") ?: obj.stringOrNull("url") ?: return@mapNotNull null
            val title = obj.stringOrNull("title") ?: obj.stringOrNull("name") ?: return@mapNotNull null
            val tags = (obj["tags"] as? JsonArray)
                ?.mapNotNull { it.jsonPrimitive.contentOrNull }
                ?: emptyList()
            PluginReadingItem(
                id = id,
                title = title,
                coverUrl = obj.stringOrNull("coverUrl") ?: obj.stringOrNull("cover") ?: obj.stringOrNull("poster"),
                author = obj.stringOrNull("author"),
                description = obj.stringOrNull("description") ?: obj.stringOrNull("synopsis"),
                mediaType = obj.stringOrNull("mediaType") ?: obj.stringOrNull("type") ?: defaultMediaType,
                status = obj.stringOrNull("status"),
                tags = tags,
                provider = obj.stringOrNull("provider"),
                scraperId = scraperId,
            )
        }
    }.getOrElse { emptyList() }

    private fun parseReadingChapters(rawJson: String): List<PluginReadingChapter> = runCatching {
        val array = json.parseToJsonElement(rawJson) as? JsonArray ?: return emptyList()
        array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val id = obj.stringOrNull("id") ?: obj.stringOrNull("url") ?: return@mapNotNull null
            val title = obj.stringOrNull("title") ?: obj.stringOrNull("name") ?: "Chapter"
            val chapterNumber = obj["chapterNumber"]?.jsonPrimitive?.contentOrNull?.toFloatOrNull()
                ?: obj["chapter"]?.jsonPrimitive?.contentOrNull?.toFloatOrNull()
            PluginReadingChapter(
                id = id,
                title = title,
                chapterNumber = chapterNumber,
                volume = obj.stringOrNull("volume"),
                publishedAt = obj.stringOrNull("publishedAt") ?: obj.stringOrNull("date"),
                pageCount = obj["pageCount"]?.jsonPrimitive?.intOrNull,
                url = obj.stringOrNull("url"),
            )
        }
    }.getOrElse { emptyList() }

    private fun parseReadingContent(rawJson: String): PluginReadingContent = runCatching {
        val parsed = json.parseToJsonElement(rawJson)
        if (parsed is JsonArray) {
            val pages = parsed.mapIndexedNotNull { index, el ->
                when (el) {
                    is JsonPrimitive -> el.contentOrNull?.takeIf { it.isNotBlank() }?.let {
                        PluginReadingPage(index = index, imageUrl = it)
                    }
                    is JsonObject -> {
                        val url = el.stringOrNull("imageUrl") ?: el.stringOrNull("url") ?: return@mapIndexedNotNull null
                        val headers = (el["headers"] as? JsonObject)?.mapNotNull { (k, v) ->
                            v.jsonPrimitive.contentOrNull?.let { k to it }
                        }?.toMap()
                        PluginReadingPage(index = el["index"]?.jsonPrimitive?.intOrNull ?: index, imageUrl = url, headers = headers)
                    }
                    else -> null
                }
            }
            return PluginReadingContent(pages = pages)
        }
        val obj = parsed as? JsonObject ?: return PluginReadingContent()
        val headers = (obj["headers"] as? JsonObject)?.mapNotNull { (k, v) ->
            v.jsonPrimitive.contentOrNull?.let { k to it }
        }?.toMap()
        val pages = (obj["pages"] as? JsonArray)?.mapIndexedNotNull { index, el ->
            when (el) {
                is JsonPrimitive -> el.contentOrNull?.takeIf { it.isNotBlank() }?.let {
                    PluginReadingPage(index = index, imageUrl = it, headers = headers)
                }
                is JsonObject -> {
                    val url = el.stringOrNull("imageUrl") ?: el.stringOrNull("url") ?: return@mapIndexedNotNull null
                    val pageHeaders = (el["headers"] as? JsonObject)?.mapNotNull { (k, v) ->
                        v.jsonPrimitive.contentOrNull?.let { k to it }
                    }?.toMap() ?: headers
                    PluginReadingPage(index = el["index"]?.jsonPrimitive?.intOrNull ?: index, imageUrl = url, headers = pageHeaders)
                }
                else -> null
            }
        } ?: emptyList()

        PluginReadingContent(
            pages = pages,
            textContent = obj.stringOrNull("textContent") ?: obj.stringOrNull("text") ?: obj.stringOrNull("content"),
            htmlContent = obj.stringOrNull("htmlContent") ?: obj.stringOrNull("html"),
            fileUrl = obj.stringOrNull("fileUrl") ?: obj.stringOrNull("url"),
            headers = headers,
        )
    }.getOrElse { PluginReadingContent() }

    private fun JsonObject.stringOrNull(key: String): String? =
        this[key]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() && !it.contains("[object") }

    private fun toJsonElement(value: Any?): JsonElement = when (value) {
        null -> JsonNull
        is JsonElement -> value
        is String -> JsonPrimitive(value)
        is Boolean -> JsonPrimitive(value)
        is Int -> JsonPrimitive(value)
        is Long -> JsonPrimitive(value)
        is Float -> JsonPrimitive(value)
        is Double -> JsonPrimitive(value)
        is Number -> JsonPrimitive(value.toDouble())
        is Map<*, *> -> JsonObject(
            value.entries
                .filter { it.key is String }
                .associate { (it.key as String) to toJsonElement(it.value) },
        )
        is Iterable<*> -> JsonArray(value.map(::toJsonElement))
        else -> JsonPrimitive(value.toString())
    }
}
