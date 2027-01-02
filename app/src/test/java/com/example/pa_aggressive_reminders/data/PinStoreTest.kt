package com.example.pa_aggressive_reminders.data

import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.preferencesOf
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PinStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val errors = mutableListOf<String>()
    private val logError: ErrorLogger = { message, error -> errors += "$message: $error" }
    private val infos = mutableListOf<String>()
    private val record = PinRecord(
        saltBase64 = "c2FsdA==",
        hashBase64 = "aGFzaA==",
        iterations = 600_000,
        pinLength = 24,
        failedAttempts = 5,
        lockedUntilEpochMillis = 42L,
    )

    @Test
    fun emptyStoreIsUnset() = runBlocking {
        withDataStore { assertEquals(PinLoadState.Unset, PinStore(it, logError).state.first()) }
        assertEquals(emptyList<String>(), errors)
    }

    @Test
    fun savedRecordSurvivesReopeningTheFile() = runBlocking {
        withDataStore { PinStore(it, logError).save(record) }

        withDataStore { assertEquals(PinLoadState.Set(record), PinStore(it, logError).state.first()) }
        assertEquals(emptyList<String>(), errors)
    }

    @Test
    fun clearedStoreIsUnset() = runBlocking {
        withDataStore { dataStore ->
            val store = PinStore(dataStore, logError)
            store.save(record)
            store.clear()
            assertEquals(PinLoadState.Unset, store.state.first())
        }
    }

    @Test
    fun invalidRecordsAreCorruptAndLoggedWithoutTheirContent() = runBlocking {
        val invalid = listOf(
            "{not json aGFzaA==",
            """{"wrong":"shape"}""",
            """{"saltBase64":" ","hashBase64":"aGFzaA==","iterations":1}""",
            """{"saltBase64":"c2FsdA==","hashBase64":"","iterations":1}""",
            """{"saltBase64":"c2FsdA==","hashBase64":"aGFzaA==","iterations":0}""",
            """{"saltBase64":"c2FsdA==","hashBase64":"aGFzaA==","iterations":1,"failedAttempts":-1}""",
            """{"saltBase64":"c2FsdA==","hashBase64":"aGFzaA=="}""",
            """{"saltBase64":"c2FsdA==","hashBase64":"aGFzaA==","iterations":1,"algorithm":"argon2"}""",
            """{"saltBase64":" ","hashBase64":"aGFzaA==","iterations":1,"pinLength":12}""",
            """{"saltBase64":"c2FsdA==","hashBase64":"","iterations":1,"pinLength":12}""",
            """{"saltBase64":"c2FsdA==","hashBase64":"aGFzaA==","iterations":0,"pinLength":12}""",
            """{"saltBase64":"c2FsdA==","hashBase64":"aGFzaA==","iterations":1,"pinLength":12,"failedAttempts":-1}""",
            """{"saltBase64":"c2FsdA==","hashBase64":"aGFzaA==","iterations":1,"pinLength":null}""",
            """{"saltBase64":"c2FsdA==","hashBase64":"aGFzaA==","iterations":1,"pinLength":-1}""",
            """{"saltBase64":"c2FsdA==","hashBase64":"aGFzaA==","iterations":1,"pinLength":11}""",
            """{"saltBase64":"c2FsdA==","hashBase64":"aGFzaA==","iterations":1,"pinLength":257}""",
        )
        for (json in invalid) {
            errors.clear()
            withDataStore { dataStore ->
                dataStore.edit { it[PIN_RECORD_KEY] = json }
                assertEquals(json, PinLoadState.Corrupt, newStore(dataStore).state.first())
                assertEquals("no longer stored", json, dataStore.data.first()[PIN_RECORD_KEY])
            }
            assertTrue("no error logged for $json", errors.isNotEmpty())
            assertTrue("content logged for $json", errors.none { "aGFzaA==" in it || "c2FsdA==" in it })
        }
        assertEquals(emptyList<String>(), infos)
    }

    @Test
    fun recordsAtTheLengthLimitsAreUsable() = runBlocking {
        withDataStore { dataStore ->
            val store = newStore(dataStore)
            for (length in listOf(12, 256)) {
                store.save(record.copy(pinLength = length))
                assertEquals(PinLoadState.Set(record.copy(pinLength = length)), store.state.first())
            }
        }
    }

    @Test
    fun legacyRecordsAreRemovedAndReadAsUnset() = runBlocking {
        for (json in listOf(LEGACY_JSON, LEGACY_JSON_WITH_BACKOFF)) {
            infos.clear()
            withDataStore { dataStore ->
                dataStore.edit { it[PIN_RECORD_KEY] = json }
                assertEquals(json, PinLoadState.Unset, newStore(dataStore).state.first())
            }
            withDataStore { assertNull(json, it.data.first()[PIN_RECORD_KEY]) }
            assertEquals(json, 1, infos.size)
            assertTrue("content logged for $json", infos.none { "aGFzaA==" in it || "c2FsdA==" in it })
        }
        assertEquals(emptyList<String>(), errors)
    }

    @Test
    fun corruptFlagWinsOverALegacyRecord() = runBlocking {
        withDataStore { dataStore ->
            dataStore.edit {
                it[CORRUPT_FLAG_KEY] = true
                it[PIN_RECORD_KEY] = LEGACY_JSON
            }
            assertEquals(PinLoadState.Corrupt, newStore(dataStore).state.first())
            assertEquals(LEGACY_JSON, dataStore.data.first()[PIN_RECORD_KEY])
        }
    }

    @Test
    fun whatReplacedALegacyRecordInTheMeantimeIsKept() = runBlocking {
        withDataStore { dataStore ->
            // Still emits the legacy record, although the file has moved on.
            val outdated = object : DataStore<Preferences> by dataStore {
                override val data = flowOf<Preferences>(preferencesOf(PIN_RECORD_KEY to LEGACY_JSON))
            }
            newStore(dataStore).save(record)
            assertEquals(PinLoadState.Set(record), newStore(outdated).state.first())

            dataStore.edit {
                it[CORRUPT_FLAG_KEY] = true
                it[PIN_RECORD_KEY] = LEGACY_JSON
            }
            assertEquals(PinLoadState.Corrupt, newStore(outdated).state.first())
            assertEquals(LEGACY_JSON, dataStore.data.first()[PIN_RECORD_KEY])
        }
    }

    @Test
    fun corruptFileStaysCorruptAfterReopening() = runBlocking {
        pinFile.writeBytes(byteArrayOf(0x0A, 0x7F, 0x01))

        repeat(2) {
            withDataStore { assertEquals(PinLoadState.Corrupt, PinStore(it, logError).state.first()) }
        }
    }

    @Test
    fun corruptFlagWinsOverARecord() = runBlocking {
        withDataStore { dataStore ->
            val store = PinStore(dataStore, logError)
            dataStore.updateData { pinCorruptionPreferences() }
            store.save(record)
            assertEquals(PinLoadState.Corrupt, store.state.first())
        }
    }

    @Test
    fun unreadableFileIsCorrupt() = runBlocking {
        val unreadable = object : DataStore<Preferences> {
            override val data: Flow<Preferences> = flow { throw IOException("read failed") }
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences) = error("unused")
        }
        assertEquals(PinLoadState.Corrupt, PinStore(unreadable, logError).state.first())
        assertTrue(errors.isNotEmpty())
    }

    private fun newStore(dataStore: DataStore<Preferences>) = PinStore(dataStore, logError, logInfo = { infos += it })

    private val pinFile get() = File(folder.root, "pin_prefs.preferences_pb")

    /** Closes the DataStore afterwards, so the next call reads the file as a new process would. */
    private suspend fun withDataStore(block: suspend (DataStore<Preferences>) -> Unit) {
        val job = Job()
        val dataStore = PreferenceDataStoreFactory.create(
            corruptionHandler = ReplaceFileCorruptionHandler { pinCorruptionPreferences() },
            scope = CoroutineScope(Dispatchers.IO + job),
        ) { pinFile }
        try {
            block(dataStore)
        } finally {
            job.cancelAndJoin()
        }
    }

    private companion object {
        const val LEGACY_JSON = """{"saltBase64":"c2FsdA==","hashBase64":"aGFzaA==","iterations":600000}"""
        const val LEGACY_JSON_WITH_BACKOFF = """{"saltBase64":"c2FsdA==","hashBase64":"aGFzaA==","iterations":600000,""" +
            """"failedAttempts":5,"lockedUntilEpochMillis":42}"""
    }
}
