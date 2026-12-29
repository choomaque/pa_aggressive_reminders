package com.example.pa_aggressive_reminders.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.flow.Flow

/** Mutable evaluation state written by background work. */
class RuntimeStateStore internal constructor(
    dataStore: DataStore<Preferences>,
    logError: ErrorLogger = LogcatErrorLogger,
) {
    private val preference =
        JsonPreference(dataStore, "runtime_state", RuntimeState.serializer(), RuntimeState(), logError)

    val state: Flow<RuntimeState> = preference.values

    suspend fun update(transform: (RuntimeState) -> RuntimeState) = preference.update(transform)
}
