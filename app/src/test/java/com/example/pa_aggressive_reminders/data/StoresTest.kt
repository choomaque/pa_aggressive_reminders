package com.example.pa_aggressive_reminders.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.File
import java.time.DayOfWeek
import java.time.LocalTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StoresTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val errors = mutableListOf<String>()
    private val logError: ErrorLogger = { message, _ -> errors += message }

    @Test
    fun emptyStoresEmitDefaults() = runBlocking {
        withDataStore("routines") { assertEquals(emptyList<Routine>(), RoutineStore(it, logError).routines.first()) }
        withDataStore("runtime_state") { assertEquals(RuntimeState(), RuntimeStateStore(it, logError).state.first()) }
        assertEquals(emptyList<String>(), errors)
    }

    @Test
    fun savedRoutinesSurviveReopeningTheFile() = runBlocking {
        val routines = listOf(
            Routine(
                title = "Sleep",
                triggers = listOf(
                    Trigger.TimeWindow(days = setOf(DayOfWeek.SUNDAY), start = LocalTime.of(22, 0), end = LocalTime.of(7, 0)),
                ),
            ),
        )

        withDataStore("routines") { RoutineStore(it, logError).save(routines) }

        withDataStore("routines") { assertEquals(routines, RoutineStore(it, logError).routines.first()) }
    }

    @Test
    fun runtimeStateUpdatesBuildOnTheStoredValue() = runBlocking {
        withDataStore("runtime_state") { dataStore ->
            val store = RuntimeStateStore(dataStore, logError)
            store.update { it.copy(pendingRoutineIds = listOf("r1")) }
            store.update { it.copy(insideGeofenceTriggerIds = setOf("g1")) }
        }

        withDataStore("runtime_state") {
            assertEquals(
                RuntimeState(pendingRoutineIds = listOf("r1"), insideGeofenceTriggerIds = setOf("g1")),
                RuntimeStateStore(it, logError).state.first(),
            )
        }
    }

    @Test
    fun corruptJsonFallsBackToDefaultsAndIsLogged() = runBlocking {
        val badTime = """[{"title":"T","triggers":[{"type":"time_window","days":["MONDAY"],"start":"25:99","end":"07:00"}]}]"""
        for (json in listOf("{not json", """{"wrong":"shape"}""", badTime)) {
            errors.clear()
            withDataStore("routines") {
                it.writeRaw("routines", json)
                assertEquals(emptyList<Routine>(), RoutineStore(it, logError).routines.first())
            }
            assertTrue("no error logged for $json", errors.isNotEmpty())
        }

        errors.clear()
        withDataStore("runtime_state") {
            it.writeRaw("runtime_state", "{not json")
            assertEquals(RuntimeState(), RuntimeStateStore(it, logError).state.first())
        }
        assertTrue(errors.isNotEmpty())
    }

    /** Closes the DataStore afterwards, so the next call reads the file as a new process would. */
    private suspend fun withDataStore(name: String, block: suspend (DataStore<Preferences>) -> Unit) {
        val job = Job()
        val dataStore = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) {
            File(folder.root, "$name.preferences_pb")
        }
        try {
            block(dataStore)
        } finally {
            job.cancelAndJoin()
        }
    }

    private suspend fun DataStore<Preferences>.writeRaw(key: String, json: String) {
        edit { it[stringPreferencesKey(key)] = json }
    }
}
