package com.example.pa_aggressive_reminders.data

import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.example.pa_aggressive_reminders.security.PinPolicy
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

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

/** A [PinRecord] from before it had a length. Its PIN had 4 to 8 digits, which is no longer allowed. */
@Serializable
private data class LegacyPinRecord(
    val saltBase64: String,
    val hashBase64: String,
    val iterations: Int,
    val failedAttempts: Int = 0,
    val lockedUntilEpochMillis: Long = 0L,
)

private val LEGACY_KEYS = setOf("saltBase64", "hashBase64", "iterations", "failedAttempts", "lockedUntilEpochMillis")

/** The PIN's hash and failed attempts. Unlike the other stores, unreadable data never falls back to a default. */
class PinStore internal constructor(
    private val dataStore: DataStore<Preferences>,
    private val logError: ErrorLogger = LogcatErrorLogger,
    private val logInfo: (message: String) -> Unit = { Log.i("PinStore", it) },
) {
    /** Never emits [PinLoadState.Loading]. Reading it removes a [LegacyPinRecord] from the file. */
    val state: Flow<PinLoadState> = dataStore.data
        .map(::resolveState)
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

    private suspend fun resolveState(preferences: Preferences): PinLoadState {
        if (preferences[CORRUPT_FLAG_KEY] == true) return PinLoadState.Corrupt
        val json = preferences[PIN_RECORD_KEY] ?: return PinLoadState.Unset
        val stored = decodeOrNull { StoreJson.parseToJsonElement(json) as? JsonObject }
        if (stored != null && isLegacyRecord(stored)) {
            val updated = dataStore.edit { current ->
                if (current[CORRUPT_FLAG_KEY] != true && current[PIN_RECORD_KEY] == json) {
                    current.remove(PIN_RECORD_KEY)
                    logInfo("Removing a PIN from an older version; the user has to choose a new one")
                }
            }
            return resolveState(updated) // Unset, unless something else was stored in the meantime.
        }
        val record = stored?.let { decodeOrNull { StoreJson.decodeFromJsonElement(PinRecord.serializer(), it) } }
        if (record == null || !record.isUsable()) {
            logError("The stored PIN is unreadable; keeping the app locked", IllegalStateException("Invalid PIN record"))
            return PinLoadState.Corrupt
        }
        return PinLoadState.Set(record)
    }

    /** Strict, because a record that passes is deleted: a damaged or newer one must keep the app locked instead. */
    private fun isLegacyRecord(stored: JsonObject): Boolean {
        if (!LEGACY_KEYS.containsAll(stored.keys)) return false // "pinLength" isn't a legacy key either.
        val record = decodeOrNull { StoreJson.decodeFromJsonElement(LegacyPinRecord.serializer(), stored) }
        return record != null &&
            isUsable(record.saltBase64, record.hashBase64, record.iterations, record.failedAttempts)
    }

    private fun PinRecord.isUsable() = isUsable(saltBase64, hashBase64, iterations, failedAttempts) &&
        pinLength in PinPolicy.MIN_LENGTH..PinPolicy.MAX_LENGTH

    private fun isUsable(saltBase64: String, hashBase64: String, iterations: Int, failedAttempts: Int) =
        saltBase64.isNotBlank() && hashBase64.isNotBlank() && iterations > 0 && failedAttempts >= 0

    private inline fun <T> decodeOrNull(decode: () -> T): T? = try {
        decode()
    } catch (_: IllegalArgumentException) { // includes SerializationException, whose message quotes the hash
        null
    }
}
