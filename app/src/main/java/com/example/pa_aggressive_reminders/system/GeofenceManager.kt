package com.example.pa_aggressive_reminders.system

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.location.Location
import android.location.LocationManager
import android.util.Log
import com.example.pa_aggressive_reminders.data.RoutineStore
import com.example.pa_aggressive_reminders.data.RuntimeStateStore
import com.example.pa_aggressive_reminders.data.Trigger
import com.example.pa_aggressive_reminders.engine.GeofenceCircle
import com.example.pa_aggressive_reminders.engine.GeofenceSelection
import com.example.pa_aggressive_reminders.engine.GeofenceSelector
import com.example.pa_aggressive_reminders.engine.GeofenceState
import com.example.pa_aggressive_reminders.engine.withInside
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofenceStatusCodes
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.tasks.Task
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Keeps Play Services watching the locations of enabled routines that are nearest to the user. */
class GeofenceManager(
    private val context: Context,
    private val routineStore: RoutineStore,
    private val runtimeStateStore: RuntimeStateStore,
) {
    private val geofencingClient by lazy { LocationServices.getGeofencingClient(context) }
    private val locationClient by lazy { LocationServices.getFusedLocationProviderClient(context) }
    private val locationManager by lazy { context.getSystemService(LocationManager::class.java) }
    private val mutex = Mutex()

    /** The circles the current geofences were picked from. Null if the last attempt failed, so the next one retries. */
    private var syncedCircles: List<GeofenceCircle>? = null

    private val transitionIntent: PendingIntent
        get() = PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, GeofenceReceiver::class.java),
            // Play Services adds the transition to the intent, so it has to be mutable.
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )

    /**
     * Does nothing if the locations haven't changed since the last successful call, unless [force] is set.
     * Pass [knownLocation] to skip waiting for a location fix.
     */
    suspend fun sync(force: Boolean = false, knownLocation: Location? = null) = mutex.withLock {
        val triggers = routineStore.routines.first().filter { it.enabled }.flatMap { it.triggers }
        val circles = GeofenceSelector.circles(triggers.filterIsInstance<Trigger.LocationGeofence>())
        if (!force && circles == syncedCircles) return@withLock

        syncedCircles = null
        try {
            if (replaceGeofences(circles, knownLocation)) syncedCircles = circles
        } catch (e: ApiException) {
            Log.w(TAG, "Can't watch locations: ${GeofenceStatusCodes.getStatusCodeString(e.statusCode)}", e)
            keepInside(emptySet())
        } catch (e: SecurityException) {
            Log.w(TAG, "Can't watch locations without permission", e)
            keepInside(emptySet())
        }
    }

    /** Returns false if it has to be tried again later. */
    @SuppressLint("MissingPermission") // Checked by canWatchLocations().
    private suspend fun replaceGeofences(circles: List<GeofenceCircle>, knownLocation: Location?): Boolean {
        if (circles.isEmpty()) {
            keepInside(emptySet())
            geofencingClient.removeGeofences(transitionIntent).await()
            return true
        }
        if (!canWatchLocations()) {
            Log.i(TAG, "Location is off or not allowed, so no locations are watched")
            keepInside(emptySet())
            return false
        }

        val location = knownLocation ?: currentLocation()
        val selection = when {
            location != null -> GeofenceSelector.select(circles, location.latitude, location.longitude)
            // They all fit, so it doesn't matter which are nearest.
            circles.size <= GeofenceSelector.MAX_SHOP_GEOFENCES -> GeofenceSelection(circles, recenter = null)
            else -> {
                Log.i(TAG, "No location fix, so the previous geofences stay")
                return false
            }
        }

        // Registering reports an enter for every circle the device is in, but no exit for the others. Dropping the
        // ones that were left unnoticed, for example while the phone was off, keeps them from staying active forever.
        // This has to come first, or it could undo one of those enters.
        val stillInside = selection.shops.filter {
            location == null || GeofenceSelector.edgeDistanceMeters(it, location.latitude, location.longitude) == 0.0
        }
        keepInside(stillInside.mapTo(mutableSetOf()) { it.requestId })

        geofencingClient.removeGeofences(transitionIntent).await()
        val shops = selection.shops.map {
            it.toGeofence(Geofence.GEOFENCE_TRANSITION_ENTER or Geofence.GEOFENCE_TRANSITION_EXIT)
        }
        addGeofences(shops, GeofencingRequest.INITIAL_TRIGGER_ENTER)
        selection.recenter?.let {
            // The fix may be old. If the user already left the bubble, this reports it right away.
            addGeofences(
                listOf(it.toGeofence(Geofence.GEOFENCE_TRANSITION_EXIT)),
                GeofencingRequest.INITIAL_TRIGGER_EXIT,
            )
        }
        Log.i(TAG, "Watching ${shops.size} of ${circles.size} locations")
        return true
    }

    @SuppressLint("MissingPermission") // Only called after canWatchLocations().
    private suspend fun addGeofences(geofences: List<Geofence>, initialTrigger: Int) {
        val request = GeofencingRequest.Builder().setInitialTrigger(initialTrigger).addGeofences(geofences).build()
        geofencingClient.addGeofences(request, transitionIntent).await()
    }

    private fun canWatchLocations(): Boolean {
        val permissions = PermissionStatus.read(context)
        return permissions.isGranted(AppPermission.FINE_LOCATION) &&
            permissions.isGranted(AppPermission.BACKGROUND_LOCATION) &&
            locationManager.isLocationEnabled
    }

    @SuppressLint("MissingPermission") // Only called after canWatchLocations().
    private suspend fun currentLocation(): Location? = try {
        val request = CurrentLocationRequest.Builder()
            .setMaxUpdateAgeMillis(MAX_FIX_AGE_MS)
            .setDurationMillis(FIX_TIMEOUT_MS)
            .build()
        locationClient.getCurrentLocation(request, null).await() ?: locationClient.lastLocation.await()
    } catch (e: ApiException) {
        Log.w(TAG, "Can't read the current location", e)
        null
    }

    private suspend fun keepInside(validKeys: Set<String>) = runtimeStateStore.update {
        it.withInside(GeofenceState.prune(it.insideGeofenceKeys, validKeys))
    }

    private companion object {
        const val TAG = "GeofenceManager"
        const val MAX_FIX_AGE_MS = 60_000L

        /** Short enough to finish inside a broadcast receiver. */
        const val FIX_TIMEOUT_MS = 20_000L
    }
}

private fun GeofenceCircle.toGeofence(transitions: Int): Geofence = Geofence.Builder()
    .setRequestId(requestId)
    .setCircularRegion(latitude, longitude, radiusMeters.toFloat())
    .setExpirationDuration(Geofence.NEVER_EXPIRE)
    .setTransitionTypes(transitions)
    .build()

/** Play Services tasks can succeed with null, whatever their declared type says. */
private suspend fun <T> Task<T>.await(): T? = suspendCancellableCoroutine { continuation ->
    addOnCompleteListener { task ->
        val error = task.exception
        when {
            task.isCanceled -> continuation.cancel()
            error != null -> continuation.resumeWithException(error)
            else -> continuation.resume(task.result)
        }
    }
}
