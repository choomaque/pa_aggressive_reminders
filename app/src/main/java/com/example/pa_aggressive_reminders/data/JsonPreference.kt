package com.example.pa_aggressive_reminders.data

import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.time.DateTimeException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json

internal val StoreJson = Json {
    encodeDefaults = true
    ignoreUnknownKeys = true
}

internal typealias ErrorLogger = (message: String, error: Throwable) -> Unit

internal val LogcatErrorLogger: ErrorLogger = { message, error -> Log.e("JsonPreference", message, error) }

/** One JSON document stored under a single Preferences key; unreadable JSON is logged and read as [default]. */
internal class JsonPreference<T>(
    private val dataStore: DataStore<Preferences>,
    name: String,
    private val serializer: KSerializer<T>,
    private val default: T,
    private val logError: ErrorLogger,
) {
    private val key = stringPreferencesKey(name)

    val values: Flow<T> = dataStore.data.map { decode(it[key]) }.distinctUntilChanged()

    suspend fun update(transform: (T) -> T) {
        dataStore.edit { it[key] = StoreJson.encodeToString(serializer, transform(decode(it[key]))) }
    }

    private fun decode(json: String?): T {
        if (json == null) return default
        return try {
            StoreJson.decodeFromString(serializer, json)
        } catch (e: IllegalArgumentException) { // includes SerializationException
            fallback(e)
        } catch (e: DateTimeException) { // malformed LocalTime
            fallback(e)
        }
    }

    private fun fallback(error: Exception): T {
        logError("Stored JSON for '${key.name}' is unreadable; using defaults", error)
        return default
    }
}
