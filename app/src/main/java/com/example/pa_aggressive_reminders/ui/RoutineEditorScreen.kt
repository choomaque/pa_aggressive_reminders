package com.example.pa_aggressive_reminders.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.example.pa_aggressive_reminders.R
import com.example.pa_aggressive_reminders.data.ComboMode
import com.example.pa_aggressive_reminders.data.NagMessage
import com.example.pa_aggressive_reminders.data.Routine
import com.example.pa_aggressive_reminders.data.RoutineDraft
import com.example.pa_aggressive_reminders.data.Trigger
import com.example.pa_aggressive_reminders.engine.PhoneUnlockIssue
import com.example.pa_aggressive_reminders.engine.PhoneUnlockPolicy
import com.example.pa_aggressive_reminders.overlay.OverlayCooldown
import com.example.pa_aggressive_reminders.ui.theme.ReminderTheme
import java.time.DayOfWeek
import java.time.LocalTime
import kotlinx.coroutines.launch

private val FrequencyRange = 1..60
private val CooldownRange = OverlayCooldown.MIN_SECONDS..OverlayCooldown.MAX_SECONDS

/**
 * Creates a routine when [routine] is null. Starts from [initialDraft] if there is one. Later changes to either don't
 * replace what the user has typed. [existingRoutines] are all saved routines, which limit how this one may use phone
 * unlock. [onRegisterDraftProvider] receives a function that returns the unsaved edits, or null if there are none. It
 * receives null on closing.
 */
@Composable
fun RoutineEditorScreen(
    routine: Routine?,
    onSave: (Routine) -> Unit,
    onDelete: (routineId: String) -> Unit,
    onNavigateBack: (routineId: String) -> Unit,
    existingRoutines: List<Routine> = emptyList(),
    initialDraft: RoutineDraft? = null,
    onRegisterDraftProvider: ((() -> RoutineDraft?)?) -> Unit = {},
) {
    // Retained rather than saved: hundreds of locations could exceed the saved-state size limit.
    val baseline = retain { unedited(routine, initialDraft) }
    var draft by retain { mutableStateOf(initialDraft?.routine ?: baseline.routine) }
    var frequency by retain { mutableStateOf(initialDraft?.frequencyText ?: baseline.frequencyText) }
    var cooldown by retain { mutableStateOf(initialDraft?.cooldownText ?: baseline.cooldownText) }
    var saveAttempted by retain { mutableStateOf(false) }
    var editedTrigger by retain { mutableStateOf<Trigger?>(null) }
    var triggerSnapshot by remember { mutableStateOf<(() -> Trigger?)?>(null) }
    val scrollState = rememberScrollState()
    val scope = rememberCoroutineScope()

    DisposableEffect(Unit) {
        onRegisterDraftProvider {
            val current = RoutineDraft(
                routine = triggerSnapshot?.invoke()?.let { draft.withTrigger(it) } ?: draft,
                frequencyText = frequency,
                cooldownText = cooldown,
                isNew = baseline.isNew,
            )
            current.takeIf { it != baseline }
        }
        onDispose { onRegisterDraftProvider(null) }
    }

    val trigger = editedTrigger
    if (trigger != null) {
        BackHandler { editedTrigger = null }
        TriggerEditor(
            trigger = trigger,
            onSave = {
                draft = draft.withTrigger(it)
                editedTrigger = null
            },
            onNavigateBack = { editedTrigger = null },
            onRegisterSnapshot = { triggerSnapshot = it },
        )
    } else {
        BackHandler { onNavigateBack(draft.id) }
        val unlockIssue = PhoneUnlockPolicy.findIssue(draft, existingRoutines)
        RoutineForm(
            isNew = baseline.isNew,
            draft = draft,
            onDraftChange = { draft = it },
            frequency = frequency,
            onFrequencyChange = { frequency = it },
            cooldown = cooldown,
            onCooldownChange = { cooldown = it },
            showTitleError = saveAttempted && draft.title.isBlank(),
            unlockIssue = unlockIssue.takeIf { saveAttempted },
            scrollState = scrollState,
            onEditTrigger = { editedTrigger = it },
            onSave = {
                saveAttempted = true
                val timesPerHour = parseNumberInput(frequency, FrequencyRange)
                val cooldownSeconds = parseNumberInput(cooldown, CooldownRange)
                if (draft.title.isBlank() || timesPerHour == null || cooldownSeconds == null) {
                    scope.launch { scrollState.animateScrollTo(0) } // The fields with errors are at the top.
                } else if (unlockIssue != null) {
                    scope.launch { scrollState.animateScrollTo(scrollState.maxValue) } // The triggers are at the bottom.
                } else {
                    onSave(
                        draft.copy(
                            title = draft.title.trim(),
                            description = draft.description.trim(),
                            frequencyPerHour = timesPerHour,
                            cooldownSeconds = cooldownSeconds,
                        ),
                    )
                }
            },
            onDelete = { onDelete(draft.id) },
            onNavigateBack = { onNavigateBack(draft.id) },
        )
    }
}

/** What the editor would hold without any edits. [draft] only matters for the id of a routine that was never saved. */
private fun unedited(routine: Routine?, draft: RoutineDraft?): RoutineDraft {
    val original = routine ?: Routine(title = "").let { if (draft == null) it else it.copy(id = draft.routine.id) }
    return RoutineDraft(
        routine = original,
        frequencyText = original.frequencyPerHour.toString(),
        cooldownText = original.cooldownSeconds.toString(),
        isNew = routine == null,
    )
}

/** Replaces the trigger with the same id, or adds it. */
private fun Routine.withTrigger(trigger: Trigger): Routine {
    val isExisting = triggers.any { it.id == trigger.id }
    return copy(triggers = if (isExisting) triggers.map { if (it.id == trigger.id) trigger else it } else triggers + trigger)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RoutineForm(
    isNew: Boolean,
    draft: Routine,
    onDraftChange: (Routine) -> Unit,
    frequency: String,
    onFrequencyChange: (String) -> Unit,
    cooldown: String,
    onCooldownChange: (String) -> Unit,
    showTitleError: Boolean,
    unlockIssue: PhoneUnlockIssue?,
    scrollState: ScrollState,
    onEditTrigger: (Trigger) -> Unit,
    onSave: () -> Unit,
    onDelete: () -> Unit,
    onNavigateBack: () -> Unit,
) {
    var confirmDelete by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(if (isNew) R.string.editor_title_new else R.string.editor_title_edit)) },
                navigationIcon = { BackButton(onNavigateBack) },
                actions = { TextButton(onSave) { Text(stringResource(R.string.save)) } },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .imePadding()
                .verticalScroll(scrollState)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = draft.title,
                onValueChange = { onDraftChange(draft.copy(title = it)) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.editor_name)) },
                supportingText = if (showTitleError) {
                    { Text(stringResource(R.string.editor_name_required)) }
                } else {
                    null
                },
                isError = showTitleError,
                singleLine = true,
            )
            OutlinedTextField(
                value = draft.description,
                onValueChange = { onDraftChange(draft.copy(description = it)) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.editor_description)) },
            )
            NumberField(
                text = frequency,
                onTextChange = onFrequencyChange,
                label = stringResource(R.string.editor_frequency),
                range = FrequencyRange,
                modifier = Modifier.fillMaxWidth(),
            )
            CooldownStepper(cooldown, onCooldownChange)
            SwitchRow(stringResource(R.string.editor_enabled), draft.enabled) {
                onDraftChange(draft.copy(enabled = it))
            }
            SwitchRow(stringResource(R.string.editor_play_sound), draft.playSound) {
                onDraftChange(draft.copy(playSound = it))
            }
            SwitchRow(stringResource(R.string.editor_vibrate), draft.vibrate) {
                onDraftChange(draft.copy(vibrate = it))
            }

            Text(stringResource(R.string.editor_triggers), style = MaterialTheme.typography.titleMedium)
            ChoiceRow(
                options = mapOf(
                    ComboMode.ALL to stringResource(R.string.editor_combo_all),
                    ComboMode.ANY to stringResource(R.string.editor_combo_any),
                ),
                selected = draft.comboMode,
                onSelect = { onDraftChange(draft.copy(comboMode = it)) },
            )
            if (unlockIssue != null) {
                Text(stringResource(unlockIssue.message), color = MaterialTheme.colorScheme.error)
            }
            for (trigger in draft.triggers) {
                TriggerCard(
                    trigger = trigger,
                    onClick = { onEditTrigger(trigger) },
                    onRemove = { onDraftChange(draft.copy(triggers = draft.triggers - trigger)) },
                )
            }
            AddTriggerButton(
                offersPhoneUnlock = draft.triggers.none { it is Trigger.PhoneUnlock },
                onAdd = onEditTrigger,
            )

            if (!isNew) {
                TextButton({ confirmDelete = true }) {
                    Text(stringResource(R.string.editor_delete), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            confirmButton = {
                TextButton(onDelete) { Text(stringResource(R.string.editor_delete_confirm)) }
            },
            dismissButton = {
                TextButton({ confirmDelete = false }) { Text(stringResource(R.string.cancel)) }
            },
            title = { Text(stringResource(R.string.editor_delete_title)) },
            text = { Text(stringResource(R.string.editor_delete_text)) },
        )
    }
}

@Composable
private fun CooldownStepper(text: String, onTextChange: (String) -> Unit) {
    fun step(by: Int) = onTextChange(OverlayCooldown.clampSeconds((text.toIntOrNull() ?: 0) + by).toString())

    val decrease = stringResource(R.string.editor_cooldown_decrease)
    val increase = stringResource(R.string.editor_cooldown_increase)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton({ step(-1) }) { Text("-", Modifier.semantics { contentDescription = decrease }) }
        NumberField(
            text = text,
            onTextChange = onTextChange,
            label = stringResource(R.string.editor_cooldown),
            range = CooldownRange,
            modifier = Modifier.weight(1f),
        )
        OutlinedButton({ step(1) }) { Text("+", Modifier.semantics { contentDescription = increase }) }
    }
}

@Composable
private fun TriggerCard(trigger: Trigger, onClick: () -> Unit, onRemove: () -> Unit) {
    OutlinedCard(onClick, Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(trigger.typeName), style = MaterialTheme.typography.titleSmall)
                Text(triggerSummary(trigger), style = MaterialTheme.typography.bodyMedium)
            }
            TextButton(onRemove) { Text(stringResource(R.string.remove)) }
        }
    }
}

@get:StringRes
private val PhoneUnlockIssue.message: Int
    get() = when (this) {
        PhoneUnlockIssue.DUPLICATE_TRIGGER_IN_ROUTINE -> R.string.phone_unlock_duplicate
        PhoneUnlockIssue.SECOND_STANDALONE_ROUTINE -> R.string.phone_unlock_second_standalone
        PhoneUnlockIssue.CONFLICTS_WITH_EXISTING_ANY -> R.string.phone_unlock_conflicts_with_any
        PhoneUnlockIssue.MUST_COMBINE_WITH_ALL -> R.string.phone_unlock_must_use_all
    }

@Composable
private fun AddTriggerButton(offersPhoneUnlock: Boolean, onAdd: (Trigger) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton({ expanded = true }) { Text(stringResource(R.string.editor_add_trigger)) }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            for (trigger in remember(expanded) { newTriggers() }) {
                if (trigger is Trigger.PhoneUnlock && !offersPhoneUnlock) continue
                DropdownMenuItem(
                    text = { Text(stringResource(trigger.typeName)) },
                    onClick = {
                        expanded = false
                        onAdd(trigger)
                    },
                )
            }
        }
    }
}

/** One of each type, with the values its editor starts from. */
private fun newTriggers() = listOf(
    Trigger.AppUsage(packageNames = emptySet(), thresholdMinutes = 15),
    Trigger.TimeWindow(days = DayOfWeek.entries.toSet(), start = LocalTime.of(9, 0), end = LocalTime.of(17, 0)),
    Trigger.LocationGeofence(),
    Trigger.PhoneUnlock(messages = listOf(NagMessage(""))),
)

@Preview
@Composable
private fun NewRoutinePreview() {
    ReminderTheme { RoutineEditorScreen(routine = null, onSave = {}, onDelete = {}, onNavigateBack = {}) }
}

@Preview(heightDp = 1200)
@Composable
private fun EditRoutinePreview() {
    ReminderTheme {
        RoutineEditorScreen(
            routine = Routine(title = "Take a break", vibrate = true, triggers = newTriggers()),
            onSave = {},
            onDelete = {},
            onNavigateBack = {},
        )
    }
}
