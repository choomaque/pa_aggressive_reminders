package com.example.pa_aggressive_reminders.ui

import android.Manifest
import android.app.Activity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.example.pa_aggressive_reminders.R
import com.example.pa_aggressive_reminders.system.AppPermission
import com.example.pa_aggressive_reminders.system.PermissionAction
import com.example.pa_aggressive_reminders.system.PermissionStatus
import com.example.pa_aggressive_reminders.system.openPermissionSettings
import com.example.pa_aggressive_reminders.ui.theme.ReminderTheme
import kotlinx.coroutines.launch

/**
 * [onTestOverlay] returns false when the overlay permission is missing. The back button is hidden without
 * [onNavigateBack].
 */
@Composable
fun PermissionsScreen(onTestOverlay: () -> Boolean, onNavigateBack: (() -> Unit)? = null) {
    val activity = checkNotNull(LocalActivity.current)
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val overlayNeedsPermission = stringResource(R.string.test_overlay_needs_permission)

    var status by remember { mutableStateOf(PermissionStatus.read(activity)) }
    LifecycleResumeEffect(activity) {
        status = PermissionStatus.read(activity)
        onPauseOrDispose {}
    }

    val requestNotifications = rememberPermissionRequest(activity, AppPermission.NOTIFICATIONS)
    val requestFineLocation = rememberPermissionRequest(activity, AppPermission.FINE_LOCATION)

    PermissionsContent(
        status = status,
        snackbarHostState = snackbarHostState,
        onPermissionClick = { permission ->
            when {
                status.actionFor(permission) != PermissionAction.REQUEST_AT_RUNTIME ->
                    activity.openPermissionSettings(permission)

                permission == AppPermission.NOTIFICATIONS -> requestNotifications()
                else -> requestFineLocation()
            }
        },
        onTestOverlay = {
            if (!onTestOverlay()) {
                scope.launch {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(overlayNeedsPermission)
                }
            }
        },
        onNavigateBack = onNavigateBack,
    )
}

/**
 * Returns a function that shows the system dialog for [permission]. Once Android stops showing that dialog
 * (after repeated denials), it opens Settings instead so the button never does nothing.
 */
@Composable
private fun rememberPermissionRequest(activity: Activity, permission: AppPermission): () -> Unit {
    // Android only offers precise location when approximate location is requested with it.
    val names = when (permission) {
        AppPermission.NOTIFICATIONS -> arrayOf(Manifest.permission.POST_NOTIFICATIONS)
        else -> arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    }
    var hadRationale by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
        val dialogSuppressed = results.isNotEmpty() && results.values.none { it } &&
            !hadRationale && !activity.shouldShowRequestPermissionRationale(names.first())
        if (dialogSuppressed) activity.openPermissionSettings(permission)
    }
    return {
        hadRationale = activity.shouldShowRequestPermissionRationale(names.first())
        launcher.launch(names)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PermissionsContent(
    status: PermissionStatus,
    snackbarHostState: SnackbarHostState,
    onPermissionClick: (AppPermission) -> Unit,
    onTestOverlay: () -> Unit,
    onNavigateBack: (() -> Unit)?,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.permissions_title)) },
                navigationIcon = { if (onNavigateBack != null) BackButton(onNavigateBack) },
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Button(
                    onClick = onTestOverlay,
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Text(stringResource(R.string.test_overlay))
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { SamsungChecklist() }
            items(AppPermission.entries, key = { it.name }) { permission ->
                PermissionCard(permission, status, onClick = { onPermissionClick(permission) })
            }
        }
    }
}

@Composable
private fun SamsungChecklist() {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.samsung_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.samsung_intro), style = MaterialTheme.typography.bodyMedium)
            for (step in listOf(R.string.samsung_battery, R.string.samsung_sleeping, R.string.samsung_recents)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("•", style = MaterialTheme.typography.bodyMedium)
                    Text(stringResource(step), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
private fun PermissionCard(permission: AppPermission, status: PermissionStatus, onClick: () -> Unit) {
    val granted = status.isGranted(permission)
    val blocked = status.actionFor(permission) == PermissionAction.NEEDS_FINE_LOCATION
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(permission.title),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    stringResource(if (granted) R.string.permission_granted else R.string.permission_missing),
                    color = if (granted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
            Text(
                stringResource(
                    if (blocked) R.string.permission_background_location_blocked else permission.description,
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
            if (granted) {
                OutlinedButton(onClick) { Text(stringResource(R.string.permission_action_open_settings)) }
            } else {
                Button(onClick, enabled = !blocked) { Text(stringResource(R.string.permission_action_grant)) }
            }
        }
    }
}

@get:StringRes
internal val AppPermission.title: Int
    get() = when (this) {
        AppPermission.OVERLAY -> R.string.permission_overlay_title
        AppPermission.USAGE_ACCESS -> R.string.permission_usage_title
        AppPermission.EXACT_ALARMS -> R.string.permission_alarms_title
        AppPermission.NOTIFICATIONS -> R.string.permission_notifications_title
        AppPermission.FINE_LOCATION -> R.string.permission_fine_location_title
        AppPermission.BACKGROUND_LOCATION -> R.string.permission_background_location_title
        AppPermission.UNRESTRICTED_BATTERY -> R.string.permission_battery_title
    }

@get:StringRes
private val AppPermission.description: Int
    get() = when (this) {
        AppPermission.OVERLAY -> R.string.permission_overlay_description
        AppPermission.USAGE_ACCESS -> R.string.permission_usage_description
        AppPermission.EXACT_ALARMS -> R.string.permission_alarms_description
        AppPermission.NOTIFICATIONS -> R.string.permission_notifications_description
        AppPermission.FINE_LOCATION -> R.string.permission_fine_location_description
        AppPermission.BACKGROUND_LOCATION -> R.string.permission_background_location_description
        AppPermission.UNRESTRICTED_BATTERY -> R.string.permission_battery_description
    }

@Preview
@Composable
private fun PermissionsContentPreview() {
    ReminderTheme {
        PermissionsContent(
            status = PermissionStatus(setOf(AppPermission.OVERLAY)),
            snackbarHostState = remember { SnackbarHostState() },
            onPermissionClick = {},
            onTestOverlay = {},
            onNavigateBack = {},
        )
    }
}
