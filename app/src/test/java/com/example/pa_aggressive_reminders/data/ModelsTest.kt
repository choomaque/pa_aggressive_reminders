package com.example.pa_aggressive_reminders.data

import java.time.DayOfWeek
import java.time.LocalTime
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertEquals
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
    fun runtimeStateAndPinRecordRoundTrip() {
        val state = RuntimeState(
            lastDismissedAtMillis = mapOf("r1" to 1_700_000_000_000L),
            pendingRoutineIds = listOf("r2", "r1"),
            insideGeofenceTriggerIds = setOf("g1"),
            usageStreakStartedAtMillis = mapOf("u1" to 1_700_000_100_000L),
        )
        val pin = PinRecord("c2FsdA==", "aGFzaA==", iterations = 600_000, failedAttempts = 5, lockedUntilEpochMillis = 42L)

        assertEquals(
            state,
            StoreJson.decodeFromString(RuntimeState.serializer(), StoreJson.encodeToString(RuntimeState.serializer(), state)),
        )
        assertEquals(
            pin,
            StoreJson.decodeFromString(PinRecord.serializer(), StoreJson.encodeToString(PinRecord.serializer(), pin)),
        )
    }
}
