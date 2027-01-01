package com.example.pa_aggressive_reminders

import android.app.Application
import android.content.Context
import android.util.Log
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStore
import com.example.pa_aggressive_reminders.data.Routine
import com.example.pa_aggressive_reminders.data.RoutineStore
import com.example.pa_aggressive_reminders.data.RuntimeStateStore
import com.example.pa_aggressive_reminders.overlay.OverlayController
import com.example.pa_aggressive_reminders.system.AlarmScheduler
import com.example.pa_aggressive_reminders.system.AlertNotifier
import com.example.pa_aggressive_reminders.system.GeofenceManager
import com.example.pa_aggressive_reminders.system.LocationResolver
import com.example.pa_aggressive_reminders.system.UsageMonitor
import com.example.pa_aggressive_reminders.system.mapLocations
import com.example.pa_aggressive_reminders.system.withLookup
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class ReminderApp : Application() {
    val container by lazy { AppContainer(this) }
}

class AppContainer(context: Context) {
    /** For work that must outlive the screen, service or receiver that started it. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val routineStore = RoutineStore(context.routinesDataStore)
    val runtimeStateStore = RuntimeStateStore(context.runtimeStateDataStore)
    val overlayController = OverlayController(context)
    val usageMonitor = UsageMonitor(context)
    val alertNotifier = AlertNotifier(context)
    val alarmScheduler = AlarmScheduler(context)
    val geofenceManager = GeofenceManager(context, routineStore, runtimeStateStore)
    val locationResolver = LocationResolver(context, scope, geofenceManager, ::updateRoutines)
    private val saveMutex = Mutex()

    /**
     * Applies [transform] to the stored list, so quick successive edits can't overwrite each other. Also fills in
     * finished location lookups, which an editor opened before they finished would otherwise discard.
     */
    fun updateRoutines(transform: (List<Routine>) -> List<Routine>): Job =
        // Undispatched, so edits queue for the mutex in the order they were made.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            saveMutex.withLock {
                val updated = transform(routineStore.routines.first())
                val lookups = locationResolver.results.value
                routineStore.save(updated.mapLocations { it.withLookup(lookups) })
            }
        }

    fun syncGeofences(force: Boolean = false) {
        scope.launch { geofenceManager.sync(force) }
    }
}

private val Context.routinesDataStore by preferencesDataStore("routines", resetWhenCorrupt("routines"))
private val Context.runtimeStateDataStore by preferencesDataStore("runtime_state", resetWhenCorrupt("runtime_state"))

private fun resetWhenCorrupt(name: String) = ReplaceFileCorruptionHandler { error ->
    Log.e("ReminderApp", "DataStore file '$name' is corrupt; resetting it", error)
    emptyPreferences()
}
