package com.example.pa_aggressive_reminders.system

import com.example.pa_aggressive_reminders.data.LocationEntry
import com.example.pa_aggressive_reminders.data.LocationIssue
import com.example.pa_aggressive_reminders.data.Routine
import com.example.pa_aggressive_reminders.data.Trigger
import org.junit.Assert.assertEquals
import org.junit.Test

class LocationLookupMergeTest {

    private val pending = LocationEntry(id = "e1", addressOrCoords = "Calle Mayor 1")
    private val found = pending.copy(latitude = 38.3452, longitude = -0.4815)

    @Test
    fun staleEditKeepsCoordinatesFoundMeanwhile() {
        // The editor was opened before the lookup finished, so it saves the entry without coordinates.
        val edited = Routine(
            title = "New title",
            triggers = listOf(
                Trigger.AppUsage("u", setOf("a"), 5),
                Trigger.LocationGeofence("g", listOf(pending, pending.copy(id = "e2"))),
            ),
        )

        val merged = listOf(edited).mapLocations { it.withLookup(mapOf("e1" to found, "removed" to found)) }.single()

        assertEquals("New title", merged.title)
        assertEquals(edited.triggers.first(), merged.triggers.first())
        assertEquals(
            listOf(found, pending.copy(id = "e2")),
            (merged.triggers.last() as Trigger.LocationGeofence).locations,
        )
    }

    @Test
    fun retriedFailureIsReplacedButCoordinatesNeverAre() {
        val failed = pending.copy(lookupIssue = LocationIssue.OFFLINE)

        assertEquals(found, failed.withLookup(mapOf("e1" to found)))
        assertEquals(found, found.withLookup(mapOf("e1" to failed)))
        assertEquals(failed, failed.withLookup(emptyMap()))
    }
}
