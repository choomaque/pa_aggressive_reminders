package com.example.pa_aggressive_reminders.data

import java.time.DayOfWeek
import java.time.LocalTime
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelsTest {

    private val timeWindow = Trigger.TimeWindow(
        days = DayOfWeek.entries.toSet(),
        start = LocalTime.of(22, 0),
        end = LocalTime.of(7, 30),
    )
    private val geofence = Trigger.LocationGeofence(
        locations = listOf(
            LocationEntry(addressOrCoords = "Calle Mayor 1, Madrid"),
            LocationEntry(
                addressOrCoords = "52.520008,-13.404954",
                label = "Shop",
                latitude = 52.520008,
                longitude = -13.404954,
            ),
            LocationEntry(addressOrCoords = "Nowhere 1", lookupIssue = LocationIssue.NOT_FOUND),
            LocationEntry(addressOrCoords = "https://maps.app.goo.gl/a", lookupIssue = LocationIssue.OFFLINE),
            LocationEntry(addressOrCoords = "https://example.com", lookupIssue = LocationIssue.INVALID_LINK),
        ),
        radiusMeters = 150f,
    )
    private val appUsage = Trigger.AppUsage(packageNames = setOf("com.a", "com.b"), thresholdMinutes = 20)
    private val phoneUnlock = Trigger.PhoneUnlock(
        messages = listOf(NagMessage("Stand up", "Stretch a bit"), NagMessage("Drink water")),
        order = MessageOrder.SHUFFLED,
    )

    @Test
    fun routinesWithEveryTriggerTypeRoundTrip() {
        val routines = listOf(
            Routine(
                title = "All",
                description = "Every trigger",
                enabled = false,
                triggers = listOf(timeWindow, geofence, appUsage, phoneUnlock),
                comboMode = ComboMode.ALL,
                frequencyPerHour = 12,
                cooldownSeconds = 15,
                playSound = true,
                vibrate = true,
            ),
            Routine(
                title = "Any",
                triggers = listOf(appUsage, phoneUnlock.copy(order = MessageOrder.ROUND_ROBIN)),
                comboMode = ComboMode.ANY,
                vibrate = true,
            ),
        )
        val serializer = ListSerializer(Routine.serializer())

        val json = StoreJson.encodeToString(serializer, routines)

        assertEquals(routines, StoreJson.decodeFromString(serializer, json))
    }

    @Test
    fun hundredsOfLocationsRoundTrip() {
        val trigger = Trigger.LocationGeofence(locations = List(250) { LocationEntry(addressOrCoords = "Shop $it") })

        val json = StoreJson.encodeToString(Trigger.serializer(), trigger)

        assertEquals(trigger, StoreJson.decodeFromString(Trigger.serializer(), json))
    }

    @Test
    fun timeWindowIsStoredAsHoursAndMinutes() {
        val json = StoreJson.encodeToString(Trigger.serializer(), timeWindow)

        assertTrue(json, "\"start\":\"22:00\"" in json && "\"end\":\"07:30\"" in json)
    }

    @Test
    fun missingFieldsUseDefaults() {
        val routine = StoreJson.decodeFromString(Routine.serializer(), """{"id":"r1","title":"T"}""")

        assertEquals(
            Routine(
                id = "r1",
                title = "T",
                description = "",
                enabled = true,
                triggers = emptyList(),
                comboMode = ComboMode.ALL,
                frequencyPerHour = 1,
                cooldownSeconds = 5,
                playSound = false,
                vibrate = false,
            ),
            routine,
        )
        assertEquals(RuntimeState(), StoreJson.decodeFromString(RuntimeState.serializer(), "{}"))
    }

    @Test
    fun locationFieldsAddedLaterUseDefaults() {
        val entry = StoreJson.decodeFromString(
            LocationEntry.serializer(),
            """{"id":"e1","addressOrCoords":"Calle Mayor 1","label":"","latitude":null,"longitude":null}""",
        )
        val state = StoreJson.decodeFromString(
            RuntimeState.serializer(),
            """{"pendingRoutineIds":["r1"],"insideGeofenceTriggerIds":["g1"]}""",
        )

        assertEquals(LocationEntry(id = "e1", addressOrCoords = "Calle Mayor 1", lookupIssue = null), entry)
        assertEquals(emptySet<String>(), state.insideGeofenceKeys)
        assertEquals(setOf("g1"), state.insideGeofenceTriggerIds)
    }

    @Test
    fun phoneUnlockFieldsAddedLaterUseDefaults() {
        fun decode(json: String) = StoreJson.decodeFromString(RuntimeState.serializer(), json)

        val before = decode("""{"lastDismissedAtMillis":{"r1":5},"pendingRoutineIds":["r1"]}""")
        assertEquals(mapOf("r1" to 5L), before.lastDismissedAtMillis)
        assertEquals(listOf("r1"), before.pendingRoutineIds)
        assertEquals(emptySet<String>(), before.pendingUnlockRoutineIds)
        assertEquals(emptyMap<String, UnlockMessageCursor>(), before.unlockMessageCursors)

        assertEquals(
            mapOf("p1" to UnlockMessageCursor(nextIndex = 0, remainingBag = emptyList(), lastIndex = null)),
            decode("""{"unlockMessageCursors":{"p1":{}}}""").unlockMessageCursors,
        )
    }

    @Test
    fun mapsUrlNeedsCoordinatesAndNeverUsesExponents() {
        val entry = LocationEntry(addressOrCoords = "Shop")
        fun query(latitude: Double, longitude: Double) =
            entry.copy(latitude = latitude, longitude = longitude).canonicalMapsUrl

        assertNull(entry.canonicalMapsUrl)
        assertNull(entry.copy(latitude = 38.3452).canonicalMapsUrl)
        assertEquals(
            "https://www.google.com/maps/search/?api=1&query=38.3452,-0.4815",
            query(38.3452, -0.4815),
        )
        assertEquals("https://www.google.com/maps/search/?api=1&query=38.6,0.0005", query(38.6, 0.0005))
    }

    @Test
    fun runtimeStateAndPinRecordRoundTrip() {
        val state = RuntimeState(
            lastDismissedAtMillis = mapOf("r1" to 1_700_000_000_000L),
            pendingRoutineIds = listOf("r2", "r1"),
            insideGeofenceKeys = setOf("g:g1:e1", "g:g1:e2"),
            insideGeofenceTriggerIds = setOf("g1"),
            usageStreakStartedAtMillis = mapOf("u1" to 1_700_000_100_000L),
            pendingUnlockRoutineIds = setOf("r1"),
            unlockMessageCursors = mapOf(
                "p1" to UnlockMessageCursor(nextIndex = 2, lastIndex = 1),
                "p2" to UnlockMessageCursor(remainingBag = listOf(2, 0), lastIndex = 1),
            ),
        )
        val pin = PinRecord(
            saltBase64 = "c2FsdA==",
            hashBase64 = "aGFzaA==",
            iterations = 600_000,
            pinLength = 232,
            failedAttempts = 5,
            lockedUntilEpochMillis = 42L,
        )
        val pinJson = StoreJson.encodeToString(PinRecord.serializer(), pin)

        assertEquals(
            state,
            StoreJson.decodeFromString(RuntimeState.serializer(), StoreJson.encodeToString(RuntimeState.serializer(), state)),
        )
        assertEquals(pin, StoreJson.decodeFromString(PinRecord.serializer(), pinJson))
        assertTrue(pinJson, "\"pinLength\":232" in pinJson)
    }
}
