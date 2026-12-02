package com.nuvio.plus.core.database

import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull

interface LocalPreferencesStore {
    fun getString(key: String, default: String = ""): String
    fun putString(key: String, value: String)
    fun getBoolean(key: String, default: Boolean = false): Boolean
    fun putBoolean(key: String, value: Boolean)
    fun getInt(key: String, default: Int = 0): Int
    fun putInt(key: String, value: Int)
    fun exportJson(includeSensitive: Boolean = false, sensitiveKeys: Set<String> = emptySet()): String
    fun importJson(json: String): Result<Int>
}

class InMemoryPreferencesStore : LocalPreferencesStore {
    private val lock = Any()
    private val values = LinkedHashMap<String, Any>()

    override fun getString(key: String, default: String): String = synchronized(lock) {
        values[key] as? String ?: default
    }

    override fun putString(key: String, value: String) {
        synchronized(lock) { values[key] = value }
    }

    override fun getBoolean(key: String, default: Boolean): Boolean = synchronized(lock) {
        values[key] as? Boolean ?: default
    }

    override fun putBoolean(key: String, value: Boolean) {
        synchronized(lock) { values[key] = value }
    }

    override fun getInt(key: String, default: Int): Int = synchronized(lock) {
        values[key] as? Int ?: default
    }

    override fun putInt(key: String, value: Int) {
        synchronized(lock) { values[key] = value }
    }

    override fun exportJson(includeSensitive: Boolean, sensitiveKeys: Set<String>): String =
        synchronized(lock) { encodePreferencesSnapshot(values, includeSensitive, sensitiveKeys) }

    override fun importJson(json: String): Result<Int> =
        parsePreferencesSnapshot(json).map { parsed ->
            synchronized(lock) {
                values.putAll(parsed)
                parsed.size
            }
        }
}

class SharedPrefsPreferencesStore(
    private val prefs: SharedPreferences,
) : LocalPreferencesStore {

    override fun getString(key: String, default: String): String =
        try { prefs.getString(key, default) ?: default } catch (_: ClassCastException) { default }

    override fun putString(key: String, value: String) {
        prefs.edit { putString(key, value) }
    }

    override fun getBoolean(key: String, default: Boolean): Boolean =
        try { prefs.getBoolean(key, default) } catch (_: ClassCastException) { default }

    override fun putBoolean(key: String, value: Boolean) {
        prefs.edit { putBoolean(key, value) }
    }

    override fun getInt(key: String, default: Int): Int =
        try { prefs.getInt(key, default) } catch (_: ClassCastException) { default }

    override fun putInt(key: String, value: Int) {
        prefs.edit { putInt(key, value) }
    }

    override fun exportJson(includeSensitive: Boolean, sensitiveKeys: Set<String>): String =
        encodePreferencesSnapshot(prefs.all, includeSensitive, sensitiveKeys)

    override fun importJson(json: String): Result<Int> =
        parsePreferencesSnapshot(json).map { parsed ->
            prefs.edit {
                parsed.forEach { (k, v) ->
                    when (v) {
                        is String -> putString(k, v)
                        is Boolean -> putBoolean(k, v)
                        is Int -> putInt(k, v)
                    }
                }
            }
            parsed.size
        }
}

private val prefsJson = Json { ignoreUnknownKeys = true; isLenient = true }

private fun encodePreferencesSnapshot(
    values: Map<String, *>,
    includeSensitive: Boolean,
    sensitiveKeys: Set<String>,
): String = buildJsonObject {
    values.forEach { (k, v) ->
        if (!includeSensitive && k in sensitiveKeys) return@forEach
        when (v) {
            is String -> put(k, JsonPrimitive(v))
            is Boolean -> put(k, JsonPrimitive(v))
            is Int -> put(k, JsonPrimitive(v))
            null -> put(k, JsonNull)
        }
    }
}.toString()

private fun parsePreferencesSnapshot(raw: String): Result<Map<String, Any>> = runCatching {
    val obj = prefsJson.parseToJsonElement(raw) as? JsonObject
        ?: error("Expected JSON object")
    buildMap {
        obj.forEach { (k, elem) ->
            val prim = elem as? JsonPrimitive ?: return@forEach
            when {
                prim.isString -> put(k, prim.content)
                prim.booleanOrNull != null -> put(k, prim.booleanOrNull!!)
                prim.intOrNull != null -> put(k, prim.intOrNull!!)
            }
        }
    }
}
