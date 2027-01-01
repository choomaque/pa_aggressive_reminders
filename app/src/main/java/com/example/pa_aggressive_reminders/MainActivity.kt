package com.example.pa_aggressive_reminders

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.pa_aggressive_reminders.system.GuardService
import com.example.pa_aggressive_reminders.ui.PermissionsScreen
import com.example.pa_aggressive_reminders.ui.RoutineEditorScreen
import com.example.pa_aggressive_reminders.ui.RoutineListScreen
import com.example.pa_aggressive_reminders.ui.theme.ReminderTheme
import java.io.Serializable

/** Serializable so the current screen survives activity recreation. */
private sealed interface Screen : Serializable {
    data object RoutineList : Screen {
        private fun readResolve(): Any = RoutineList
    }

    /** Creates a routine when [routineId] is null. */
    data class RoutineEditor(val routineId: String?) : Screen

    data object Permissions : Screen {
        private fun readResolve(): Any = Permissions
    }
}

class MainActivity : ComponentActivity() {

    private val container by lazy { (application as ReminderApp).container }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            ReminderTheme { AppScreens() }
        }
    }

    override fun onResume() {
        super.onResume()
        // The user may be back from granting a location permission. Only acts if the last attempt didn't succeed.
        container.syncGeofences()
    }

    @Composable
    private fun AppScreens() {
        val routines by container.routineStore.routines.collectAsStateWithLifecycle(initialValue = null)
        var screen by rememberSaveable { mutableStateOf<Screen>(Screen.RoutineList) }
        val showList = { screen = Screen.RoutineList }

        // Runs on launch and after every save. The service stops itself once nothing is enabled.
        LaunchedEffect(routines) {
            if (routines.orEmpty().any { it.enabled }) GuardService.start(this@MainActivity)
        }
        BackHandler(enabled = screen != Screen.RoutineList, onBack = showList)

        when (val current = screen) {
            Screen.RoutineList -> RoutineListScreen(
                routines = routines,
                onEnabledChange = { id, enabled ->
                    container.updateRoutines { all -> all.map { if (it.id == id) it.copy(enabled = enabled) else it } }
                },
                onAdd = { screen = Screen.RoutineEditor(routineId = null) },
                onEdit = { screen = Screen.RoutineEditor(it) },
                onOpenPermissions = { screen = Screen.Permissions },
            )

            is Screen.RoutineEditor -> routines?.let { loaded ->
                RoutineEditorScreen(
                    routine = loaded.find { it.id == current.routineId },
                    onSave = { saved ->
                        container.updateRoutines { all ->
                            if (all.any { it.id == saved.id }) {
                                all.map { if (it.id == saved.id) saved else it }
                            } else {
                                all + saved
                            }
                        }
                        showList()
                    },
                    onDelete = { id ->
                        container.updateRoutines { all -> all.filterNot { it.id == id } }
                        showList()
                    },
                    onNavigateBack = showList,
                )
            }

            Screen.Permissions -> PermissionsScreen(
                onTestOverlay = {
                    container.overlayController.show(
                        title = getString(R.string.test_overlay_title),
                        description = getString(R.string.test_overlay_description),
                    )
                },
                onNavigateBack = showList,
            )
        }
    }
}
