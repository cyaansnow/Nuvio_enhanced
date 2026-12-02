package com.nuvio.plus.core.network

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import kotlinx.serialization.json.Json
import java.util.concurrent.TimeUnit

object HttpClientProvider {
    private const val CONNECT_TIMEOUT_MS = 15_000L
    private const val REQUEST_TIMEOUT_MS = 45_000L
    private const val SOCKET_TIMEOUT_MS = 45_000L

    val json: Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
        explicitNulls = false
    }

    @Volatile
    private var activeClient: HttpClient? = null

    val client: HttpClient
        get() = activeClient ?: synchronized(this) {
            activeClient ?: createClient().also { activeClient = it }
        }

    fun close() {
        synchronized(this) {
            activeClient?.close()
            activeClient = null
        }
    }

    private fun createClient(): HttpClient = HttpClient(OkHttp) {
        engine {
            config {
                connectTimeout(CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                readTimeout(SOCKET_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                writeTimeout(SOCKET_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                followRedirects(true)
                followSslRedirects(true)
            }
        }
        install(HttpTimeout) {
            connectTimeoutMillis = CONNECT_TIMEOUT_MS
            requestTimeoutMillis = REQUEST_TIMEOUT_MS
            socketTimeoutMillis = SOCKET_TIMEOUT_MS
        }
    }
}
