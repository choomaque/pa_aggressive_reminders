package com.example.pa_aggressive_reminders.system

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.pa_aggressive_reminders.AppContainer
import com.example.pa_aggressive_reminders.ReminderApp
import com.example.pa_aggressive_reminders.engine.GeofenceSelector
import com.example.pa_aggressive_reminders.engine.GeofenceState
import com.example.pa_aggressive_reminders.engine.withInside
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofenceStatusCodes
import com.google.android.gms.location.GeofencingEvent
import kotlinx.coroutines.launch

/** Records which locations the device entered or left, then lets [GuardService] react. */
class GeofenceReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val event = GeofencingEvent.fromIntent(intent) ?: return
        val container = (context.applicationContext as ReminderApp).container
        val pendingResult = goAsync()
        container.scope.launch {
            try {
                handle(event, context, container)
            } finally {
                pendingResult.finish()
            }
        }
    }

    private suspend fun handle(event: GeofencingEvent, context: Context, container: AppContainer) {
        if (event.hasError()) {
            // Play Services dropped every geofence, usually because location was turned off.
            Log.w(TAG, "Geofencing stopped: ${GeofenceStatusCodes.getStatusCodeString(event.errorCode)}")
            container.geofenceManager.sync(force = true)
            return
        }

        val requestIds = event.triggeringGeofences.orEmpty().map { it.requestId }
        val isEnter = event.geofenceTransition == Geofence.GEOFENCE_TRANSITION_ENTER
        // Saved first, because the service reads it as soon as it starts.
        container.runtimeStateStore.update {
            it.withInside(GeofenceState.applyTransition(it.insideGeofenceKeys, requestIds, isEnter))
        }
        GuardService.start(context)

        if (!isEnter && GeofenceSelector.RECENTER_REQUEST_ID in requestIds) {
            container.geofenceManager.sync(force = true, knownLocation = event.triggeringLocation)
        }
    }

    private companion object {
        const val TAG = "GeofenceReceiver"
    }
}
