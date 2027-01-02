package com.example.pa_aggressive_reminders.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.example.pa_aggressive_reminders.R
import com.example.pa_aggressive_reminders.data.PinRecord
import com.example.pa_aggressive_reminders.security.PinPolicy
import com.example.pa_aggressive_reminders.security.PinResult
import com.example.pa_aggressive_reminders.ui.theme.ReminderTheme
import kotlinx.coroutines.launch

private const val PIN_MASK = "•"

private enum class PinStep { EMPTY, MENU, VERIFY_TO_CHANGE, VERIFY_TO_DISABLE, ENTER_NEW, CONFIRM_NEW }

/** Sets up a PIN if [record] is null, and otherwise changes or disables the current one. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PinSettingsScreen(
    record: PinRecord?,
    isBusy: Boolean,
    onVerifyPin: suspend (pin: String) -> PinResult,
    onSetPin: suspend (pin: String) -> PinResult,
    onChangePin: suspend (currentPin: String, newPin: String) -> PinResult,
    onDisablePin: suspend (currentPin: String) -> PinResult,
    modifier: Modifier = Modifier,
) {
    val firstStep = if (record == null) PinStep.EMPTY else PinStep.MENU
    // Every PIN has its own salt, so setting, changing or disabling the PIN starts over from the first step.
    val pinKey = record?.saltBase64
    // Retained rather than saved, so the PIN never ends up in the saved state.
    var step by retain(pinKey) { mutableStateOf(firstStep) }
    val entered = retain(pinKey) { TextFieldState() }
    var currentPin by retain(pinKey) { mutableStateOf("") }
    var newPin by retain(pinKey) { mutableStateOf("") }
    var error by retain(pinKey) { mutableStateOf<Int?>(null) }
    val scope = rememberCoroutineScope()

    fun goTo(next: PinStep) {
        step = next
        entered.clearPin()
        error = null
    }

    fun retry(@StringRes reason: Int) {
        entered.clearPin()
        error = reason
    }

    fun goBack() {
        currentPin = ""
        newPin = ""
        goTo(firstStep)
    }

    suspend fun submit() {
        val pin = entered.text.toString()
        when (step) {
            PinStep.EMPTY, PinStep.MENU -> Unit
            PinStep.VERIFY_TO_CHANGE -> when (onVerifyPin(pin)) {
                PinResult.ACCEPTED -> {
                    currentPin = pin
                    goTo(PinStep.ENTER_NEW)
                }

                PinResult.WRONG_PIN -> retry(R.string.pin_wrong)
                PinResult.IGNORED -> Unit
            }

            PinStep.VERIFY_TO_DISABLE -> if (onDisablePin(pin) == PinResult.WRONG_PIN) retry(R.string.pin_wrong)
            PinStep.ENTER_NEW -> {
                newPin = pin
                goTo(PinStep.CONFIRM_NEW)
            }

            PinStep.CONFIRM_NEW -> when {
                pin != newPin -> retry(R.string.pin_mismatch)
                record == null -> onSetPin(pin)
                else -> onChangePin(currentPin, pin)
            }
        }
    }

    if (step != firstStep) BackHandler(onBack = ::goBack)
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.tab_pin_lock)) },
                navigationIcon = { if (step != firstStep) BackButton(::goBack) },
            )
        },
    ) { innerPadding ->
        val isVerifying = step == PinStep.VERIFY_TO_CHANGE || step == PinStep.VERIFY_TO_DISABLE
        val lockoutSeconds = rememberLockoutSeconds(record?.lockedUntilEpochMillis ?: 0L)
        when (step) {
            PinStep.EMPTY -> PinEmptyState(
                onEnable = { goTo(PinStep.ENTER_NEW) },
                modifier = Modifier.padding(innerPadding),
            )

            PinStep.MENU -> PinMenu(
                pinLength = record?.pinLength ?: 0,
                onChange = { goTo(PinStep.VERIFY_TO_CHANGE) },
                onDisable = { goTo(PinStep.VERIFY_TO_DISABLE) },
                modifier = Modifier.padding(innerPadding),
            )

            else -> Box(
                modifier = Modifier
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding)
                    .imePadding()
                    .fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                PinEntryForm(
                    prompt = when (step) {
                        PinStep.ENTER_NEW ->
                            stringResource(R.string.pin_choose, PinPolicy.MIN_LENGTH, PinPolicy.MAX_LENGTH)

                        PinStep.CONFIRM_NEW -> stringResource(R.string.pin_confirm)
                        else -> stringResource(R.string.pin_enter_current)
                    },
                    pin = entered,
                    onTyping = { error = null },
                    onSubmit = { scope.launch { submit() } },
                    isBusy = isBusy,
                    allowPaste = step == PinStep.ENTER_NEW || step == PinStep.CONFIRM_NEW,
                    showRequirements = step == PinStep.ENTER_NEW,
                    supportingText = if (step == PinStep.ENTER_NEW) stringResource(R.string.pin_forgot_warning) else null,
                    error = error?.let { stringResource(it) },
                    lockoutSeconds = if (isVerifying) lockoutSeconds else 0,
                )
            }
        }
    }
}

@Composable
private fun PinEmptyState(onEnable: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            stringResource(R.string.pin_empty_text),
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.titleLarge,
        )
        Button(onEnable) { Text(stringResource(R.string.pin_enable)) }
    }
}

@Composable
private fun PinMenu(pinLength: Int, onChange: () -> Unit, onDisable: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.pin_on_title), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.pin_on_text))
        Text(stringResource(R.string.pin_forgot_warning))
        MaskedPin(pinLength)
        Button(onChange, Modifier.fillMaxWidth()) { Text(stringResource(R.string.pin_change)) }
        OutlinedButton(onDisable, Modifier.fillMaxWidth()) { Text(stringResource(R.string.pin_disable)) }
    }
}

/** Looks like a filled-in field, but only shows how long the PIN is. */
@Composable
private fun MaskedPin(pinLength: Int) {
    val description = pluralStringResource(R.plurals.pin_symbols_entered, pinLength, pinLength)
    Column {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) { contentDescription = description },
            shape = OutlinedTextFieldDefaults.shape,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Text(
                PIN_MASK.repeat(pinLength),
                // Or a screen reader would read out every bullet.
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 14.dp)
                    .clearAndSetSemantics {},
            )
        }
        Text(
            pluralStringResource(R.plurals.pin_symbols_count, pinLength, pinLength),
            modifier = Modifier.padding(start = 16.dp, top = 4.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun PreviewPinSettings(record: PinRecord?) {
    ReminderTheme {
        PinSettingsScreen(
            record = record,
            isBusy = false,
            onVerifyPin = { PinResult.IGNORED },
            onSetPin = { PinResult.IGNORED },
            onChangePin = { _, _ -> PinResult.IGNORED },
            onDisablePin = { PinResult.IGNORED },
        )
    }
}

@Preview
@Composable
private fun PinEmptyPreview() = PreviewPinSettings(record = null)

@Preview
@Composable
private fun PinEnterNewPreview() {
    ReminderTheme {
        Surface {
            PinEntryForm(
                prompt = "Choose a PIN with 12 to 256 symbols",
                pin = TextFieldState("too short"),
                onTyping = {},
                onSubmit = {},
                isBusy = false,
                allowPaste = true,
                showRequirements = true,
                supportingText = stringResource(R.string.pin_forgot_warning),
            )
        }
    }
}

@Preview
@Composable
private fun PinMenuPreview() =
    PreviewPinSettings(PinRecord(saltBase64 = "a", hashBase64 = "b", iterations = 1, pinLength = 232))
