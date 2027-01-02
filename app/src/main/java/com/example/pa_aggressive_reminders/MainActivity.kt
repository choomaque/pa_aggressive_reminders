package com.example.pa_aggressive_reminders

import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.pa_aggressive_reminders.data.PinLoadState
import com.example.pa_aggressive_reminders.data.PinRecord
import com.example.pa_aggressive_reminders.data.Routine
import com.example.pa_aggressive_reminders.data.RoutineDraft
import com.example.pa_aggressive_reminders.system.GuardService
import com.example.pa_aggressive_reminders.ui.PermissionsScreen
import com.example.pa_aggressive_reminders.ui.PinCorruptScreen
import com.example.pa_aggressive_reminders.ui.PinDialScreen
import com.example.pa_aggressive_reminders.ui.PinSettingsScreen
import com.example.pa_aggressive_reminders.ui.RoutineEditorScreen
import com.example.pa_aggressive_reminders.ui.RoutineListScreen
import com.example.pa_aggressive_reminders.ui.theme.ReminderTheme
import java.io.Serializable
import kotlinx.coroutines.flow.first

private enum class AppTab(@StringRes val label: Int, @DrawableRes val icon: Int) {
    TASKS(R.string.tab_tasks, R.drawable.ic_tasks),
    PIN_LOCK(R.string.tab_pin_lock, R.drawable.ic_lock),
    PERMISSIONS(R.string.tab_permissions, R.drawable.ic_permissions),
}

/** Serializable so the current screen survives activity recreation. */
private sealed interface Screen : Serializable {
    data class Tab(val tab: AppTab) : Screen

    /** Creates a routine if none has the id [routineId]. */
    data class RoutineEditor(val routineId: String?, val fromDraft: Boolean = false) : Screen
}

private val StartScreen = Screen.Tab(AppTab.TASKS)

class MainActivity : ComponentActivity() {

    private val container by lazy { (application as ReminderApp).container }
    private val pinLockManager get() = container.pinLockManager

    /** False if another instance of this activity is in front, for example after a tap on the service notification. */
    private val isFrontInstance get() = pinLockManager.onAutoLocked === autoLockListener

    private var screen by mutableStateOf<Screen>(StartScreen)

    /** Returns the unsaved edits in the open editor, or null if there are none. Null while no editor is open. */
    private var draftSnapshotProvider: (() -> RoutineDraft?)? = null

    private val autoLockListener: () -> Unit = {
        flushDraft(pinned = true)
        draftSnapshotProvider = null // Or onStop would replace the pinned draft with an unpinned one.
        screen = StartScreen
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        savedInstanceState?.getSerializable(KEY_SCREEN, Screen::class.java)?.let { screen = it }
        // Until it's known whether there is a PIN, so not even the first frame can be captured.
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        setContent {
            ReminderTheme { PinGate() }
        }
    }

    override fun onStart() {
        super.onStart()
        pinLockManager.onAutoLocked = autoLockListener
    }

    override fun onResume() {
        super.onResume()
        pinLockManager.onActivityResume(SystemClock.elapsedRealtime())
        // The user may be back from granting a location permission. Only acts if the last attempt didn't succeed.
        container.syncGeofences()
    }

    override fun onStop() {
        // Android may end the process from now on.
        if (!isChangingConfigurations) flushDraft(pinned = false)
        if (isFrontInstance) pinLockManager.onActivityStop(SystemClock.elapsedRealtime(), isChangingConfigurations)
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putSerializable(KEY_SCREEN, screen)
    }

    override fun onDestroy() {
        if (isFrontInstance) pinLockManager.onAutoLocked = null
        super.onDestroy()
    }

    /** Stores the edits in the open editor, if any. Only [pinned] drafts are offered in the routine list. */
    private fun flushDraft(pinned: Boolean) {
        val provider = draftSnapshotProvider ?: return
        val draft = provider()
        if (draft != null) container.saveDraft(draft.copy(pinned = pinned)) else container.clearUnpinnedDraft()
    }

    private fun closeEditor(routineId: String) {
        draftSnapshotProvider = null
        container.clearDraft(routineId)
        screen = StartScreen
    }

    /** Only composes the app's screens while they may be seen, so accessibility services can't read them either. */
    @Composable
    private fun PinGate() {
        val loadState by pinLockManager.loadState.collectAsStateWithLifecycle()
        val isUnlocked by pinLockManager.isUnlocked.collectAsStateWithLifecycle()
        val isBusy by pinLockManager.isBusy.collectAsStateWithLifecycle()
        val routines by container.routineStore.routines.collectAsStateWithLifecycle(initialValue = null)
        val draft by container.draftStore.draft.collectAsStateWithLifecycle(initialValue = null)
        // Retained like the edits in an open editor, so it's false whenever those were lost.
        var isDraftRecovered by retain { mutableStateOf(false) }

        // Runs on launch and after every save, locked or not. The service stops itself once nothing is enabled.
        LaunchedEffect(routines) {
            if (routines.orEmpty().any { it.enabled }) GuardService.start(this@MainActivity)
        }
        LaunchedEffect(Unit) {
            if (!isDraftRecovered && container.draftStore.draft.first() != null) {
                container.pinDraft()
                if (screen is Screen.RoutineEditor) screen = StartScreen
            }
            isDraftRecovered = true
        }
        val isSecure = loadState != PinLoadState.Unset || screen == Screen.Tab(AppTab.PIN_LOCK)
        LaunchedEffect(isSecure) {
            if (isSecure) {
                window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }

        val pinRecord = (loadState as? PinLoadState.Set)?.record
        when {
            loadState == PinLoadState.Corrupt -> PinCorruptScreen()
            pinRecord != null && !isUnlocked ->
                PinDialScreen(pinRecord.lockedUntilEpochMillis, isBusy, onUnlock = pinLockManager::unlock)

            loadState == PinLoadState.Loading || !isDraftRecovered -> Surface(Modifier.fillMaxSize()) {}
            else -> AppScreens(routines, draft?.takeIf { it.pinned }, pinRecord, isBusy)
        }
    }

    @Composable
    private fun AppScreens(
        routines: List<Routine>?,
        pinnedDraft: RoutineDraft?,
        pinRecord: PinRecord?,
        isPinBusy: Boolean,
    ) {
        // Kept here, as the stored draft only loads after the editor is restored from a configuration change.
        var resumedDraft by retain { mutableStateOf<RoutineDraft?>(null) }
        BackHandler(enabled = screen != StartScreen) { screen = StartScreen }

        when (val current = screen) {
            is Screen.Tab -> TabScaffold(current.tab, onSelect = { screen = Screen.Tab(it) }) { modifier ->
                when (current.tab) {
                    AppTab.TASKS -> RoutineListScreen(
                        routines = routines,
                        draft = pinnedDraft,
                        onEnabledChange = { id, enabled ->
                            container.updateRoutines { all ->
                                all.map { if (it.id == id) it.copy(enabled = enabled) else it }
                            }
                        },
                        onAdd = { screen = Screen.RoutineEditor(routineId = null) },
                        onEdit = { screen = Screen.RoutineEditor(it) },
                        onResumeDraft = {
                            resumedDraft = it
                            screen = Screen.RoutineEditor(it.routine.id, fromDraft = true)
                        },
                        onDiscardDraft = { container.clearDraft(it.routine.id) },
                        onOpenPermissions = { screen = Screen.Tab(AppTab.PERMISSIONS) },
                        modifier = modifier,
                    )

                    AppTab.PIN_LOCK -> PinSettingsScreen(
                        record = pinRecord,
                        isBusy = isPinBusy,
                        onVerifyPin = pinLockManager::unlock,
                        onSetPin = pinLockManager::setInitialPin,
                        onChangePin = pinLockManager::changePin,
                        onDisablePin = pinLockManager::disablePin,
                        modifier = modifier,
                    )

                    AppTab.PERMISSIONS -> PermissionsScreen(
                        onTestOverlay = {
                            container.overlayController.show(
                                title = getString(R.string.test_overlay_title),
                                description = getString(R.string.test_overlay_description),
                                // Shows a reminder queued behind it. Nothing else may evaluate until the next unlock.
                                onClosed = { dismissedByUser ->
                                    if (dismissedByUser && routines.orEmpty().any { it.enabled }) {
                                        GuardService.start(applicationContext)
                                    }
                                },
                            )
                        },
                        modifier = modifier,
                    )
                }
            }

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
                        closeEditor(saved.id)
                    },
                    onDelete = { id ->
                        container.updateRoutines { all -> all.filterNot { it.id == id } }
                        closeEditor(id)
                    },
                    onNavigateBack = ::closeEditor,
                    existingRoutines = loaded,
                    initialDraft = resumedDraft.takeIf { current.fromDraft },
                    onRegisterDraftProvider = { draftSnapshotProvider = it },
                )
            }
        }
    }

    private companion object {
        const val KEY_SCREEN = "screen"
    }
}

@Composable
private fun TabScaffold(selected: AppTab, onSelect: (AppTab) -> Unit, content: @Composable (Modifier) -> Unit) {
    Scaffold(
        bottomBar = {
            NavigationBar {
                for (tab in AppTab.entries) {
                    NavigationBarItem(
                        selected = tab == selected,
                        onClick = { onSelect(tab) },
                        icon = { Icon(painterResource(tab.icon), contentDescription = null) },
                        label = { Text(stringResource(tab.label)) },
                    )
                }
            }
        },
        // The tabs have their own top bars, which make room for the remaining system bars.
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { innerPadding ->
        content(
            Modifier
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding),
        )
    }
}
