package com.example.pa_aggressive_reminders.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.nullable

/** Unsaved edits from the routine editor. */
@Serializable
data class RoutineDraft(
    val routine: Routine,
    /** As typed, so it may not be a valid number. */
    val frequencyText: String,
    /** As typed, so it may not be a valid number. */
    val cooldownText: String,
    /** False if [routine] is an edited copy of a saved one. */
    val isNew: Boolean,
    /** True once the editor was interrupted, so the draft has to be offered in the routine list. */
    val pinned: Boolean = false,
)

/** Holds one draft, kept apart from [RoutineStore] so unfinished edits never trigger reminders. */
class DraftStore internal constructor(
    dataStore: DataStore<Preferences>,
    logError: ErrorLogger = LogcatErrorLogger,
) {
    private val preference =
        JsonPreference(dataStore, "draft_routine", RoutineDraft.serializer().nullable, null, logError)

    /** Null if there is no draft. */
    val draft: Flow<RoutineDraft?> = preference.values

    suspend fun save(draft: RoutineDraft) = preference.update { draft }

    suspend fun clear() = preference.update { null }
}
