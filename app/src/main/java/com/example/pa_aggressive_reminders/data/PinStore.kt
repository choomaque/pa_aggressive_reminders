package com.example.pa_aggressive_reminders.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

sealed interface PinLoadState {
    data object Loading : PinLoadState

    /** The user has no PIN. */
    data object Unset : PinLoadState

    data class Set(val record: PinRecord) : PinLoadState

    /** There may be a PIN, but it can't be read. */
    data object Corrupt : PinLoadState
}

internal val PIN_RECORD_KEY = stringPreferencesKey("pin_record")
internal val CORRUPT_FLAG_KEY = booleanPreferencesKey("pin_corrupt")

/** Replaces a corrupt PIN file. Empty preferences would look like the user never had a PIN. */
internal fun pinCorruptionPreferences(): Preferences = preferencesOf(CORRUPT_FLAG_KEY to true)

/** The PIN's hash and failed attempts. Unlike the other stores, unreadable data never falls back to a default. */
class PinStore internal constructor(
    private val dataStore: DataStore<Preferences>,
    private val logError: ErrorLogger = LogcatErrorLogger,
) {
    /** Never emits [PinLoadState.Loading]. */
    val state: Flow<PinLoadState> = dataStore.data
        .map(::decode)
        .catch { error ->
            if (error !is IOException) throw error
            logError("The PIN file is unreadable; keeping the app locked", error)
            emit(PinLoadState.Corrupt)
        }
        .distinctUntilChanged()

    suspend fun save(record: PinRecord) {
        dataStore.edit { it[PIN_RECORD_KEY] = StoreJson.encodeToString(PinRecord.serializer(), record) }
    }

    suspend fun clear() {
        dataStore.edit { it.remove(PIN_RECORD_KEY) }
    }

    private fun decode(preferences: Preferences): PinLoadState {
        if (preferences[CORRUPT_FLAG_KEY] == true) return PinLoadState.Corrupt
        val json = preferences[PIN_RECORD_KEY] ?: return PinLoadState.Unset
        val record = try {
            StoreJson.decodeFromString(PinRecord.serializer(), json)
        } catch (_: IllegalArgumentException) { // includes SerializationException, whose message quotes the hash
            null
        }
        if (record == null || !record.isUsable()) {
            logError("The stored PIN is unreadable; keeping the app locked", IllegalStateException("Invalid PIN record"))
            return PinLoadState.Corrupt
        }
        return PinLoadState.Set(record)
    }

    private fun PinRecord.isUsable() =
        saltBase64.isNotBlank() && hashBase64.isNotBlank() && iterations > 0 && failedAttempts >= 0
}
