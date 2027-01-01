package com.example.pa_aggressive_reminders.ui

import com.example.pa_aggressive_reminders.data.Routine
import com.example.pa_aggressive_reminders.data.Trigger
import com.example.pa_aggressive_reminders.system.AppPermission
import org.junit.Assert.assertEquals
import org.junit.Test

class RequiredPermissionsTest {

    private val usage = Routine(title = "Usage", triggers = listOf(Trigger.AppUsage(packageNames = setOf("a"), thresholdMinutes = 5)))
    private val place = Routine(title = "Place", triggers = listOf(Trigger.LocationGeofence()))

    @Test
    fun locationIsRequiredOnlyByEnabledLocationRoutines() {
        val always = listOf(
            AppPermission.OVERLAY,
            AppPermission.USAGE_ACCESS,
            AppPermission.EXACT_ALARMS,
            AppPermission.NOTIFICATIONS,
        )

        assertEquals(always, requiredPermissions(emptyList()))
        assertEquals(always, requiredPermissions(listOf(usage, place.copy(enabled = false))))
        assertEquals(
            always + AppPermission.FINE_LOCATION + AppPermission.BACKGROUND_LOCATION,
            requiredPermissions(listOf(usage, place)),
        )
    }
}
