package com.example.pa_aggressive_reminders.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.builtins.ListSerializer

/** Durable routine definitions, kept apart from [RuntimeStateStore] so background writes never clobber edits. */
class RoutineStore internal constructor(
    dataStore: DataStore<Preferences>,
    logError: ErrorLogger = LogcatErrorLogger,
) {
    private val preference =
        JsonPreference(dataStore, "routines", ListSerializer(Routine.serializer()), emptyList(), logError)

    val routines: Flow<List<Routine>> = preference.values

    suspend fun save(routines: List<Routine>) = preference.update { routines }
}
