package com.example.pa_aggressive_reminders.system

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionStatusTest {

    private val nothing = PermissionStatus(emptySet())
    private val everything = PermissionStatus(AppPermission.entries.toSet())

    @Test
    fun reportsOnlyGrantedPermissions() {
        val status = PermissionStatus(setOf(AppPermission.OVERLAY))

        assertTrue(status.isGranted(AppPermission.OVERLAY))
        assertFalse(status.isGranted(AppPermission.USAGE_ACCESS))
    }

    @Test
    fun backgroundLocationNeedsFineLocationFirst() {
        assertEquals(PermissionAction.NEEDS_FINE_LOCATION, nothing.actionFor(AppPermission.BACKGROUND_LOCATION))
        assertEquals(
            PermissionAction.OPEN_SETTINGS,
            PermissionStatus(setOf(AppPermission.FINE_LOCATION)).actionFor(AppPermission.BACKGROUND_LOCATION),
        )
    }

    @Test
    fun runtimePermissionsAreRequestedUntilGranted() {
        for (permission in listOf(AppPermission.NOTIFICATIONS, AppPermission.FINE_LOCATION)) {
            assertEquals(PermissionAction.REQUEST_AT_RUNTIME, nothing.actionFor(permission))
        }
    }

    @Test
    fun grantedPermissionsReopenSettings() {
        for (permission in AppPermission.entries) {
            assertEquals(PermissionAction.OPEN_SETTINGS, everything.actionFor(permission))
        }
    }
}
