package com.example.pa_aggressive_reminders.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DraftStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val errors = mutableListOf<String>()
    private val logError: ErrorLogger = { message, _ -> errors += message }

    private val draft = RoutineDraft(
        routine = Routine(
            title = "",
            triggers = listOf(
                Trigger.LocationGeofence(
                    locations = listOf(
                        LocationEntry(addressOrCoords = "https://maps.app.goo.gl/AbC123"),
                        LocationEntry(addressOrCoords = "38.3452, -0.4815", latitude = 38.3452, longitude = -0.4815),
                    ),
                    radiusMeters = 250f,
                ),
            ),
        ),
        frequencyText = "",
        cooldownText = "7",
        isNew = true,
        pinned = true,
    )

    @Test
    fun emptyStoreHasNoDraft() = runBlocking {
        withDataStore { assertNull(DraftStore(it, logError).draft.first()) }
        assertEquals(emptyList<String>(), errors)
    }

    @Test
    fun savedDraftSurvivesReopeningTheFile() = runBlocking {
        withDataStore { DraftStore(it, logError).save(draft) }

        withDataStore { assertEquals(draft, DraftStore(it, logError).draft.first()) }
    }

    @Test
    fun clearedDraftIsGoneAfterReopeningTheFile() = runBlocking {
        withDataStore { dataStore ->
            val store = DraftStore(dataStore, logError)
            store.save(draft)
            store.clear()
            assertNull(store.draft.first())
        }

        withDataStore { assertNull(DraftStore(it, logError).draft.first()) }
        assertEquals(emptyList<String>(), errors)
    }

    @Test
    fun corruptJsonMeansNoDraftAndIsLogged() = runBlocking {
        for (json in listOf("{not json", """{"wrong":"shape"}""")) {
            errors.clear()
            withDataStore { dataStore ->
                dataStore.edit { it[stringPreferencesKey("draft_routine")] = json }
                assertNull(DraftStore(dataStore, logError).draft.first())
            }
            assertTrue("no error logged for $json", errors.isNotEmpty())
        }
    }

    /** Closes the DataStore afterwards, so the next call reads the file as a new process would. */
    private suspend fun withDataStore(block: suspend (DataStore<Preferences>) -> Unit) {
        val job = Job()
        val dataStore = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) {
            File(folder.root, "draft_routine.preferences_pb")
        }
        try {
            block(dataStore)
        } finally {
            job.cancelAndJoin()
        }
    }
}
