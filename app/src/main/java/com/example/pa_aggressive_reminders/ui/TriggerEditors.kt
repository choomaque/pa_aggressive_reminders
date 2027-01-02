package com.example.pa_aggressive_reminders.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDialog
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.pa_aggressive_reminders.R
import com.example.pa_aggressive_reminders.ReminderApp
import com.example.pa_aggressive_reminders.data.LocationEntry
import com.example.pa_aggressive_reminders.data.LocationIssue
import com.example.pa_aggressive_reminders.data.MessageOrder
import com.example.pa_aggressive_reminders.data.NagMessage
import com.example.pa_aggressive_reminders.data.Trigger
import com.example.pa_aggressive_reminders.system.LaunchableApp
import com.example.pa_aggressive_reminders.system.loadLaunchableApps
import com.example.pa_aggressive_reminders.system.withLookup
import com.example.pa_aggressive_reminders.ui.theme.ReminderTheme
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val ThresholdRange = 1..24 * 60
private val RadiusRange = 1..100_000
private const val MIN_RELIABLE_RADIUS = 100
private val TimeFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)

@get:StringRes
internal val Trigger.typeName: Int
    get() = when (this) {
        is Trigger.AppUsage -> R.string.trigger_app_usage
        is Trigger.TimeWindow -> R.string.trigger_time_window
        is Trigger.LocationGeofence -> R.string.trigger_location
        is Trigger.PhoneUnlock -> R.string.trigger_phone_unlock
    }

/** The slice that will make this trigger work, or null if it already does. */
internal val Trigger.comingInSlice: Int?
    get() = when (this) {
        is Trigger.AppUsage -> null
        is Trigger.TimeWindow -> null
        is Trigger.LocationGeofence -> null
        is Trigger.PhoneUnlock -> 7
    }

@Composable
internal fun triggerSummary(trigger: Trigger): String = when (trigger) {
    is Trigger.AppUsage -> pluralStringResource(
        R.plurals.trigger_app_usage_summary,
        trigger.packageNames.size,
        trigger.packageNames.size,
        trigger.thresholdMinutes,
    )

    is Trigger.TimeWindow -> {
        val days = if (trigger.days.size == DayOfWeek.entries.size) {
            stringResource(R.string.days_every)
        } else {
            trigger.days.sorted().map { stringResource(it.shortName) }.joinToString(" ")
        }
        stringResource(
            R.string.trigger_time_window_summary,
            days,
            trigger.start.format(TimeFormat),
            trigger.end.format(TimeFormat),
        )
    }

    is Trigger.LocationGeofence ->
        pluralStringResource(R.plurals.trigger_location_summary, trigger.locations.size, trigger.locations.size)

    is Trigger.PhoneUnlock ->
        pluralStringResource(R.plurals.trigger_phone_unlock_summary, trigger.messages.size, trigger.messages.size)
}

/**
 * Full-screen editor for any trigger type. [onSave] only receives valid triggers. [onRegisterSnapshot] receives a
 * function that returns the current edits, valid or not, or null if there are none. It receives null on closing.
 */
@Composable
internal fun TriggerEditor(
    trigger: Trigger,
    onSave: (Trigger) -> Unit,
    onNavigateBack: () -> Unit,
    onRegisterSnapshot: ((() -> Trigger?)?) -> Unit = {},
) {
    when (trigger) {
        is Trigger.AppUsage -> {
            val context = LocalContext.current.applicationContext
            val apps by produceState<List<LaunchableApp>?>(null, context) {
                value = withContext(Dispatchers.IO) { loadLaunchableApps(context) }
            }
            AppUsageEditor(trigger, apps, onSave, onNavigateBack, onRegisterSnapshot)
        }

        is Trigger.TimeWindow -> TimeWindowEditor(trigger, onSave, onNavigateBack, onRegisterSnapshot)
        is Trigger.LocationGeofence -> {
            val resolver = (LocalContext.current.applicationContext as ReminderApp).container.locationResolver
            val lookups by resolver.results.collectAsStateWithLifecycle()
            LocationEditor(
                trigger,
                lookups,
                resolver::resolve,
                resolver::retry,
                onSave,
                onNavigateBack,
                onRegisterSnapshot,
            )
        }

        is Trigger.PhoneUnlock -> PhoneUnlockEditor(trigger, onSave, onNavigateBack, onRegisterSnapshot)
    }
}

/** [current] may only read state objects that stay the same for as long as the editor is open. */
@Composable
private fun SnapshotEffect(trigger: Trigger, onRegister: ((() -> Trigger?)?) -> Unit, current: () -> Trigger) {
    DisposableEffect(Unit) {
        onRegister { current().takeIf { it != trigger } }
        onDispose { onRegister(null) }
    }
}

/** [error] stays visible above the scrolling [content]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TriggerEditorScaffold(
    trigger: Trigger,
    error: String?,
    onSave: () -> Unit,
    onNavigateBack: () -> Unit,
    content: LazyListScope.() -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(trigger.typeName)) },
                navigationIcon = { BackButton(onNavigateBack) },
                actions = { TextButton(onSave) { Text(stringResource(R.string.save)) } },
            )
        },
    ) { innerPadding ->
        Column(
            Modifier
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .imePadding(),
        ) {
            if (error != null) {
                Text(
                    error,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    color = MaterialTheme.colorScheme.error,
                )
            }
            LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                trigger.comingInSlice?.let { slice -> item { StubBadge(slice) } }
                content()
            }
        }
    }
}

@Composable
internal fun StubBadge(slice: Int) {
    Text(
        stringResource(R.string.trigger_stub, slice),
        color = MaterialTheme.colorScheme.tertiary,
        style = MaterialTheme.typography.labelLarge,
    )
}

/** [apps] is null while loading. */
@Composable
private fun AppUsageEditor(
    trigger: Trigger.AppUsage,
    apps: List<LaunchableApp>?,
    onSave: (Trigger) -> Unit,
    onNavigateBack: () -> Unit,
    onRegisterSnapshot: ((() -> Trigger?)?) -> Unit = {},
) {
    var selected by retain { mutableStateOf(trigger.packageNames) }
    var threshold by retain { mutableStateOf(trigger.thresholdMinutes.toString()) }
    var query by retain { mutableStateOf("") }
    var saveAttempted by retain { mutableStateOf(false) }
    SnapshotEffect(trigger, onRegisterSnapshot) {
        val minutes = parseNumberInput(threshold, ThresholdRange) ?: trigger.thresholdMinutes
        trigger.copy(packageNames = selected, thresholdMinutes = minutes)
    }

    // Selected apps that were uninstalled still need a row, or they couldn't be deselected.
    val installed = apps.orEmpty().mapTo(mutableSetOf()) { it.packageName }
    val uninstalled = trigger.packageNames.filter { it !in installed }.map { LaunchableApp(it, it) }
    val matches = (apps.orEmpty() + uninstalled).filter {
        it.label.contains(query.trim(), ignoreCase = true) || it.packageName.contains(query.trim(), ignoreCase = true)
    }

    TriggerEditorScaffold(
        trigger = trigger,
        error = if (saveAttempted && selected.isEmpty()) stringResource(R.string.app_usage_none_selected) else null,
        onSave = {
            saveAttempted = true
            val minutes = parseNumberInput(threshold, ThresholdRange)
            if (minutes != null && selected.isNotEmpty()) {
                onSave(trigger.copy(packageNames = selected, thresholdMinutes = minutes))
            }
        },
        onNavigateBack = onNavigateBack,
    ) {
        item {
            NumberField(
                text = threshold,
                onTextChange = { threshold = it },
                label = stringResource(R.string.app_usage_threshold),
                range = ThresholdRange,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        item {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.app_usage_search)) },
                singleLine = true,
            )
        }
        item {
            Text(
                if (apps == null) {
                    stringResource(R.string.app_usage_loading)
                } else {
                    pluralStringResource(R.plurals.app_usage_selected, selected.size, selected.size)
                },
                style = MaterialTheme.typography.labelLarge,
            )
        }
        if (apps != null) {
            items(matches, key = { it.packageName }) { app ->
                AppRow(
                    app = app,
                    checked = app.packageName in selected,
                    onCheckedChange = { checked ->
                        selected = if (checked) selected + app.packageName else selected - app.packageName
                    },
                )
            }
        }
    }
}

@Composable
private fun AppRow(app: LaunchableApp, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = onCheckedChange)
            .heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Column(Modifier.weight(1f)) {
            Text(app.label, style = MaterialTheme.typography.bodyLarge)
            Text(
                app.packageName,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

private enum class WindowEdge { START, END }

@Composable
private fun TimeWindowEditor(
    trigger: Trigger.TimeWindow,
    onSave: (Trigger) -> Unit,
    onNavigateBack: () -> Unit,
    onRegisterSnapshot: ((() -> Trigger?)?) -> Unit = {},
) {
    var days by retain { mutableStateOf(trigger.days) }
    var start by retain { mutableStateOf(trigger.start) }
    var end by retain { mutableStateOf(trigger.end) }
    var endWasShifted by retain { mutableStateOf(false) }
    var pickedEdge by retain { mutableStateOf<WindowEdge?>(null) }
    var saveAttempted by retain { mutableStateOf(false) }
    SnapshotEffect(trigger, onRegisterSnapshot) { trigger.copy(days = days, start = start, end = end) }

    fun setTimes(newStart: LocalTime, newEnd: LocalTime) {
        start = newStart
        end = separateEnd(newStart, newEnd)
        endWasShifted = end != newEnd
    }

    TriggerEditorScaffold(
        trigger = trigger,
        error = when {
            !saveAttempted -> null
            days.isEmpty() -> stringResource(R.string.time_window_no_days)
            start == end -> stringResource(R.string.time_window_same_times)
            else -> null
        },
        onSave = {
            saveAttempted = true
            if (days.isNotEmpty() && start != end) onSave(trigger.copy(days = days, start = start, end = end))
        },
        onNavigateBack = onNavigateBack,
    ) {
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (day in DayOfWeek.entries) {
                    FilterChip(
                        selected = day in days,
                        onClick = { days = if (day in days) days - day else days + day },
                        label = { Text(stringResource(day.shortName)) },
                    )
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton({ pickedEdge = WindowEdge.START }) {
                    Text(stringResource(R.string.time_window_start, start.format(TimeFormat)))
                }
                OutlinedButton({ pickedEdge = WindowEdge.END }) {
                    Text(stringResource(R.string.time_window_end, end.format(TimeFormat)))
                }
            }
        }
        if (endWasShifted) {
            item { Text(stringResource(R.string.time_window_shifted, end.format(TimeFormat))) }
        }
    }

    when (pickedEdge) {
        WindowEdge.START -> TimeDialog(
            title = stringResource(R.string.time_window_start_title),
            initial = start,
            onPick = { setTimes(it, end) },
            onDismiss = { pickedEdge = null },
        )

        WindowEdge.END -> TimeDialog(
            title = stringResource(R.string.time_window_end_title),
            initial = end,
            onPick = { setTimes(start, it) },
            onDismiss = { pickedEdge = null },
        )

        null -> Unit
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeDialog(title: String, initial: LocalTime, onPick: (LocalTime) -> Unit, onDismiss: () -> Unit) {
    val state = rememberTimePickerState(initial.hour, initial.minute, is24Hour = true)
    TimePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    onPick(LocalTime.of(state.hour, state.minute))
                    onDismiss()
                },
            ) {
                Text(stringResource(R.string.time_window_set))
            }
        },
        title = { Text(title) },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    ) {
        TimePicker(state)
    }
}

@get:StringRes
private val DayOfWeek.shortName: Int
    get() = when (this) {
        DayOfWeek.MONDAY -> R.string.day_monday
        DayOfWeek.TUESDAY -> R.string.day_tuesday
        DayOfWeek.WEDNESDAY -> R.string.day_wednesday
        DayOfWeek.THURSDAY -> R.string.day_thursday
        DayOfWeek.FRIDAY -> R.string.day_friday
        DayOfWeek.SATURDAY -> R.string.day_saturday
        DayOfWeek.SUNDAY -> R.string.day_sunday
    }

/** [lookups] holds finished lookups by entry id. They keep arriving while the editor is open. */
@Composable
private fun LocationEditor(
    trigger: Trigger.LocationGeofence,
    lookups: Map<String, LocationEntry>,
    onLookUp: (List<LocationEntry>) -> Unit,
    onRetry: (List<LocationEntry>) -> Unit,
    onSave: (Trigger) -> Unit,
    onNavigateBack: () -> Unit,
    onRegisterSnapshot: ((() -> Trigger?)?) -> Unit = {},
) {
    var locations by retain { mutableStateOf(trigger.locations) }
    var radius by retain { mutableStateOf(trigger.radiusMeters.toInt().toString()) }
    var input by retain { mutableStateOf("") }
    var saveAttempted by retain { mutableStateOf(false) }
    SnapshotEffect(trigger, onRegisterSnapshot) {
        val meters = parseNumberInput(radius, RadiusRange)?.toFloat() ?: trigger.radiusMeters
        // Include text the user pasted without tapping Add.
        trigger.copy(locations = addLocationLines(locations, input), radiusMeters = meters)
    }

    val current = remember(locations, lookups) { locations.map { it.withLookup(lookups) } }
    val failed = current.filter { !it.isResolved && it.lookupIssue != null }
    LaunchedEffect(locations) { onLookUp(locations) }

    TriggerEditorScaffold(
        trigger = trigger,
        error = if (saveAttempted && locations.isEmpty()) stringResource(R.string.location_none) else null,
        onSave = {
            saveAttempted = true
            // Include text the user pasted without tapping Add.
            locations = addLocationLines(locations, input)
            input = ""
            val meters = parseNumberInput(radius, RadiusRange)
            if (meters != null && locations.isNotEmpty()) {
                onLookUp(locations) // The lines added just now. Lookups go on after this editor closes.
                onSave(trigger.copy(locations = locations, radiusMeters = meters.toFloat()))
            }
        },
        onNavigateBack = onNavigateBack,
    ) {
        item {
            NumberField(
                text = radius,
                onTextChange = { radius = it },
                label = stringResource(R.string.location_radius),
                range = RadiusRange,
                modifier = Modifier.fillMaxWidth(),
            )
            val meters = parseNumberInput(radius, RadiusRange)
            if (meters != null && meters < MIN_RELIABLE_RADIUS) {
                Text(
                    stringResource(R.string.location_radius_hint),
                    modifier = Modifier.padding(start = 16.dp, top = 4.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        item {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.location_input)) },
                supportingText = { Text(stringResource(R.string.location_input_hint)) },
                minLines = 3,
                maxLines = 5,
            )
        }
        item {
            Button(
                onClick = {
                    locations = addLocationLines(locations, input)
                    input = ""
                },
                enabled = input.isNotBlank(),
            ) {
                Text(stringResource(R.string.location_add))
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        pluralStringResource(R.plurals.trigger_location_summary, locations.size, locations.size),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    if (locations.isNotEmpty()) {
                        val readyCount = current.count { it.isResolved }
                        Text(
                            if (failed.isEmpty()) {
                                stringResource(R.string.location_progress, readyCount, current.size)
                            } else {
                                stringResource(
                                    R.string.location_progress_failed,
                                    readyCount,
                                    current.size,
                                    failed.size,
                                )
                            },
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
                TextButton({ locations = emptyList() }, enabled = locations.isNotEmpty()) {
                    Text(stringResource(R.string.location_clear))
                }
            }
        }
        if (failed.isNotEmpty()) {
            item {
                OutlinedButton(
                    onClick = {
                        val failedIds = failed.mapTo(mutableSetOf()) { it.id }
                        locations = locations.map { if (it.id in failedIds) it.copy(lookupIssue = null) else it }
                        onRetry(failed)
                    },
                ) {
                    Text(stringResource(R.string.location_retry))
                }
            }
        }
        items(current, key = { it.id }) { location ->
            LocationRow(location, onRemove = { locations = locations.filterNot { it.id == location.id } })
        }
    }
}

/** Tapping a location with known coordinates opens it in Google Maps. */
@Composable
private fun LocationRow(location: LocationEntry, onRemove: () -> Unit) {
    val uriHandler = LocalUriHandler.current
    val mapsUrl = location.canonicalMapsUrl
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(
            modifier = Modifier
                .weight(1f)
                .clickable(
                    enabled = mapsUrl != null,
                    onClickLabel = stringResource(R.string.location_open_map),
                    onClick = { mapsUrl?.let(uriHandler::openUri) },
                )
                .heightIn(min = 48.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(location.label.ifBlank { location.addressOrCoords }, overflow = TextOverflow.Ellipsis, maxLines = 2)
            Text(
                locationStatus(location),
                color = when {
                    location.isResolved -> MaterialTheme.colorScheme.primary
                    location.lookupIssue != null -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
                style = MaterialTheme.typography.bodySmall,
            )
        }
        TextButton(onRemove) { Text(stringResource(R.string.remove)) }
    }
}

@Composable
private fun locationStatus(location: LocationEntry): String = when {
    location.isResolved -> stringResource(
        R.string.location_ready,
        String.format(Locale.ROOT, "%.5f, %.5f", location.latitude, location.longitude),
    )

    else -> stringResource(
        when (location.lookupIssue) {
            null -> R.string.location_pending
            LocationIssue.NOT_FOUND -> R.string.location_not_found
            LocationIssue.OFFLINE -> R.string.location_offline
            LocationIssue.INVALID_LINK -> R.string.location_invalid_link
        },
    )
}

@Composable
private fun PhoneUnlockEditor(
    trigger: Trigger.PhoneUnlock,
    onSave: (Trigger) -> Unit,
    onNavigateBack: () -> Unit,
    onRegisterSnapshot: ((() -> Trigger?)?) -> Unit = {},
) {
    var messages by retain { mutableStateOf(trigger.messages) }
    var order by retain { mutableStateOf(trigger.order) }
    var saveAttempted by retain { mutableStateOf(false) }
    SnapshotEffect(trigger, onRegisterSnapshot) { trigger.copy(messages = messages, order = order) }

    fun replaceMessage(index: Int, message: NagMessage) {
        messages = messages.toMutableList().also { it[index] = message }
    }

    TriggerEditorScaffold(
        trigger = trigger,
        error = when {
            !saveAttempted -> null
            messages.isEmpty() -> stringResource(R.string.phone_unlock_none)
            messages.any { it.title.isBlank() } -> stringResource(R.string.phone_unlock_title_required)
            else -> null
        },
        onSave = {
            saveAttempted = true
            if (messages.isNotEmpty() && messages.none { it.title.isBlank() }) {
                val trimmed = messages.map { NagMessage(it.title.trim(), it.description.trim()) }
                onSave(trigger.copy(messages = trimmed, order = order))
            }
        },
        onNavigateBack = onNavigateBack,
    ) {
        item {
            ChoiceRow(
                options = mapOf(
                    MessageOrder.ROUND_ROBIN to stringResource(R.string.phone_unlock_round_robin),
                    MessageOrder.SHUFFLED to stringResource(R.string.phone_unlock_shuffled),
                ),
                selected = order,
                onSelect = { order = it },
            )
        }
        itemsIndexed(messages) { index, message ->
            OutlinedCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = message.title,
                        onValueChange = { replaceMessage(index, message.copy(title = it)) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.phone_unlock_message_title)) },
                        isError = saveAttempted && message.title.isBlank(),
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = message.description,
                        onValueChange = { replaceMessage(index, message.copy(description = it)) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.phone_unlock_message_description)) },
                    )
                    TextButton({ messages = messages.filterIndexed { i, _ -> i != index } }) {
                        Text(stringResource(R.string.remove))
                    }
                }
            }
        }
        item {
            OutlinedButton({ messages = messages + NagMessage("") }) {
                Text(stringResource(R.string.phone_unlock_add_message))
            }
        }
    }
}

@Preview
@Composable
private fun AppUsageEditorPreview() {
    ReminderTheme {
        AppUsageEditor(
            trigger = Trigger.AppUsage(packageNames = setOf("com.a"), thresholdMinutes = 15),
            apps = listOf(LaunchableApp("com.a", "Alpha"), LaunchableApp("com.b", "Beta")),
            onSave = {},
            onNavigateBack = {},
        )
    }
}

@Preview
@Composable
private fun TimeWindowEditorPreview() {
    ReminderTheme {
        TimeWindowEditor(
            trigger = Trigger.TimeWindow(
                days = setOf(DayOfWeek.MONDAY, DayOfWeek.FRIDAY),
                start = LocalTime.of(22, 0),
                end = LocalTime.of(7, 0),
            ),
            onSave = {},
            onNavigateBack = {},
        )
    }
}

@Preview
@Composable
private fun LocationEditorPreview() {
    ReminderTheme {
        LocationEditor(
            trigger = Trigger.LocationGeofence(
                locations = listOf(
                    LocationEntry(
                        addressOrCoords = "https://maps.app.goo.gl/AbC123",
                        label = "Estanco Centro",
                        latitude = 38.3452,
                        longitude = -0.4815,
                    ),
                    LocationEntry(addressOrCoords = "asdf", lookupIssue = LocationIssue.NOT_FOUND),
                    LocationEntry(addressOrCoords = "Calle Mayor 1", lookupIssue = LocationIssue.OFFLINE),
                    LocationEntry(addressOrCoords = "https://example.com", lookupIssue = LocationIssue.INVALID_LINK),
                ) + List(246) { LocationEntry(addressOrCoords = "Shop $it") },
                radiusMeters = 50f,
            ),
            lookups = emptyMap(),
            onLookUp = {},
            onRetry = {},
            onSave = {},
            onNavigateBack = {},
        )
    }
}

@Preview
@Composable
private fun PhoneUnlockEditorPreview() {
    ReminderTheme {
        PhoneUnlockEditor(
            trigger = Trigger.PhoneUnlock(messages = listOf(NagMessage("Stand up", "Stretch a bit"))),
            onSave = {},
            onNavigateBack = {},
        )
    }
}
