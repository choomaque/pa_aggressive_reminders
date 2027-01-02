package com.example.pa_aggressive_reminders.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.example.pa_aggressive_reminders.R
import com.example.pa_aggressive_reminders.data.Routine
import com.example.pa_aggressive_reminders.data.RoutineDraft
import com.example.pa_aggressive_reminders.data.Trigger
import com.example.pa_aggressive_reminders.system.AppPermission
import com.example.pa_aggressive_reminders.system.PermissionStatus
import com.example.pa_aggressive_reminders.ui.theme.ReminderTheme

/** Without these, routines don't fire, fire late, or run without a visible service notification. */
private val RequiredPermissions = listOf(
    AppPermission.OVERLAY,
    AppPermission.USAGE_ACCESS,
    AppPermission.EXACT_ALARMS,
    AppPermission.NOTIFICATIONS,
)
private val LocationPermissions = listOf(AppPermission.FINE_LOCATION, AppPermission.BACKGROUND_LOCATION)

/** Location is only asked for once an enabled routine depends on it. */
internal fun requiredPermissions(routines: List<Routine>): List<AppPermission> {
    val usesLocation = routines.any { it.enabled && it.triggers.any { trigger -> trigger is Trigger.LocationGeofence } }
    return if (usesLocation) RequiredPermissions + LocationPermissions else RequiredPermissions
}

/** [routines] is null while loading. [draft] is null unless an interrupted edit is waiting to be resumed. */
@Composable
fun RoutineListScreen(
    routines: List<Routine>?,
    draft: RoutineDraft?,
    onEnabledChange: (routineId: String, enabled: Boolean) -> Unit,
    onAdd: () -> Unit,
    onEdit: (routineId: String) -> Unit,
    onResumeDraft: (RoutineDraft) -> Unit,
    onDiscardDraft: (RoutineDraft) -> Unit,
    onOpenPermissions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var status by remember { mutableStateOf(PermissionStatus.read(context)) }
    LifecycleResumeEffect(context) {
        status = PermissionStatus.read(context)
        onPauseOrDispose {}
    }

    RoutineListContent(
        routines = routines,
        draft = draft,
        missingPermissions = requiredPermissions(routines.orEmpty()).filterNot(status::isGranted),
        onEnabledChange = onEnabledChange,
        onAdd = onAdd,
        onEdit = onEdit,
        onResumeDraft = onResumeDraft,
        onDiscardDraft = onDiscardDraft,
        onOpenPermissions = onOpenPermissions,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RoutineListContent(
    routines: List<Routine>?,
    draft: RoutineDraft?,
    missingPermissions: List<AppPermission>,
    onEnabledChange: (routineId: String, enabled: Boolean) -> Unit,
    onAdd: () -> Unit,
    onEdit: (routineId: String) -> Unit,
    onResumeDraft: (RoutineDraft) -> Unit,
    onDiscardDraft: (RoutineDraft) -> Unit,
    onOpenPermissions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val addLabel = stringResource(R.string.routines_add)
    Scaffold(
        modifier = modifier,
        topBar = { TopAppBar(title = { Text(stringResource(R.string.routines_title)) }) },
        floatingActionButton = {
            FloatingActionButton(onAdd) {
                Text(
                    "+",
                    modifier = Modifier.semantics { contentDescription = addLabel },
                    style = MaterialTheme.typography.headlineMedium,
                )
            }
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.padding(innerPadding),
            // Leaves room to scroll the last card clear of the add button.
            contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (draft != null) {
                item {
                    DraftRoutineCard(
                        draft = draft,
                        onClick = { onResumeDraft(draft) },
                        onDiscard = { onDiscardDraft(draft) },
                    )
                }
            }
            if (missingPermissions.isNotEmpty()) {
                item { MissingPermissionsBanner(missingPermissions, onOpenPermissions) }
            }
            if (draft == null && routines?.isEmpty() == true) {
                item { EmptyState() }
            }
            items(routines.orEmpty(), key = { it.id }) { routine ->
                RoutineCard(
                    routine = routine,
                    onEnabledChange = { onEnabledChange(routine.id, it) },
                    onClick = { onEdit(routine.id) },
                )
            }
        }
    }
}

@Composable
private fun MissingPermissionsBanner(missing: List<AppPermission>, onClick: () -> Unit) {
    val names = missing.map { stringResource(it.title) }.joinToString()
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                stringResource(R.string.routines_missing_permissions_title),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                stringResource(R.string.routines_missing_permissions_text, names),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun DraftRoutineCard(draft: RoutineDraft, onClick: () -> Unit, onDiscard: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.draft_label), style = MaterialTheme.typography.labelLarge)
                Text(
                    draft.routine.title.ifBlank { stringResource(R.string.draft_untitled) },
                    overflow = TextOverflow.Ellipsis,
                    maxLines = 2,
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(stringResource(R.string.draft_unsaved), style = MaterialTheme.typography.bodyMedium)
            }
            TextButton(
                onClick = onDiscard,
                colors = ButtonDefaults.textButtonColors(contentColor = LocalContentColor.current),
            ) {
                Text(stringResource(R.string.draft_discard))
            }
        }
    }
}

@Composable
private fun EmptyState() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 64.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.routines_empty_title), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.routines_empty_text), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun RoutineCard(routine: Routine, onEnabledChange: (Boolean) -> Unit, onClick: () -> Unit) {
    Card(onClick, Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    routine.title,
                    overflow = TextOverflow.Ellipsis,
                    maxLines = 2,
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    if (routine.triggers.isEmpty()) {
                        stringResource(R.string.routine_no_triggers)
                    } else {
                        routine.triggers.map { triggerSummary(it) }.joinToString(" · ")
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    pluralStringResource(
                        R.plurals.routine_frequency,
                        routine.frequencyPerHour,
                        routine.frequencyPerHour,
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Switch(
                checked = routine.enabled,
                onCheckedChange = onEnabledChange,
                modifier = Modifier.semantics { contentDescription = routine.title },
            )
        }
    }
}

@Preview
@Composable
private fun EmptyRoutineListPreview() {
    ReminderTheme {
        RoutineListContent(
            routines = emptyList(),
            draft = null,
            missingPermissions = listOf(AppPermission.OVERLAY, AppPermission.USAGE_ACCESS),
            onEnabledChange = { _, _ -> },
            onAdd = {},
            onEdit = {},
            onResumeDraft = {},
            onDiscardDraft = {},
            onOpenPermissions = {},
        )
    }
}

@Preview
@Composable
private fun DraftOnlyPreview() {
    ReminderTheme {
        RoutineListContent(
            routines = emptyList(),
            draft = RoutineDraft(Routine(title = ""), frequencyText = "1", cooldownText = "5", isNew = true),
            missingPermissions = emptyList(),
            onEnabledChange = { _, _ -> },
            onAdd = {},
            onEdit = {},
            onResumeDraft = {},
            onDiscardDraft = {},
            onOpenPermissions = {},
        )
    }
}

@Preview
@Composable
private fun RoutineListPreview() {
    ReminderTheme {
        RoutineListContent(
            routines = listOf(
                Routine(
                    title = "Take a break",
                    triggers = listOf(Trigger.AppUsage(packageNames = setOf("com.a", "com.b"), thresholdMinutes = 15)),
                    frequencyPerHour = 4,
                ),
                Routine(title = "No triggers yet", enabled = false),
            ),
            draft = RoutineDraft(
                Routine(title = "Take a longer break"),
                frequencyText = "4",
                cooldownText = "5",
                isNew = false,
            ),
            missingPermissions = emptyList(),
            onEnabledChange = { _, _ -> },
            onAdd = {},
            onEdit = {},
            onResumeDraft = {},
            onDiscardDraft = {},
            onOpenPermissions = {},
        )
    }
}
