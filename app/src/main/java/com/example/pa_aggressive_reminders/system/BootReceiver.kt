package com.example.pa_aggressive_reminders.system

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.location.LocationManager

/** Restarts [GuardService] after events that stop it or invalidate its alarm or geofences, like reboots and clock changes. */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action in ACTIONS) {
            GuardService.start(context, resyncGeofences = intent.action in GEOFENCE_LOSS_ACTIONS)
        }
    }

    private companion object {
        /** Play Services forgets this app's geofences after these. */
        val GEOFENCE_LOSS_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            // Not delivered here on Android 17, so GuardService listens for it too.
            LocationManager.PROVIDERS_CHANGED_ACTION,
        )
        val ACTIONS = GEOFENCE_LOSS_ACTIONS + setOf(Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED)
    }
}
