package com.example.pa_aggressive_reminders

import android.app.Application
import android.content.Context
import android.util.Log
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStore
import com.example.pa_aggressive_reminders.data.RoutineStore
import com.example.pa_aggressive_reminders.data.RuntimeStateStore
import com.example.pa_aggressive_reminders.overlay.OverlayController

class ReminderApp : Application() {
    val container by lazy { AppContainer(this) }
}

class AppContainer(context: Context) {
    val routineStore = RoutineStore(context.routinesDataStore)
    val runtimeStateStore = RuntimeStateStore(context.runtimeStateDataStore)
    val overlayController = OverlayController(context)
}

private val Context.routinesDataStore by preferencesDataStore("routines", resetWhenCorrupt("routines"))
private val Context.runtimeStateDataStore by preferencesDataStore("runtime_state", resetWhenCorrupt("runtime_state"))

private fun resetWhenCorrupt(name: String) = ReplaceFileCorruptionHandler { error ->
    Log.e("ReminderApp", "DataStore file '$name' is corrupt; resetting it", error)
    emptyPreferences()
}
