package com.example.pa_aggressive_reminders.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.example.pa_aggressive_reminders.R
import com.example.pa_aggressive_reminders.data.PinRecord
import com.example.pa_aggressive_reminders.security.PinPolicy
import com.example.pa_aggressive_reminders.security.PinResult
import com.example.pa_aggressive_reminders.ui.theme.ReminderTheme
import kotlinx.coroutines.launch

private enum class PinStep { MENU, VERIFY_TO_CHANGE, VERIFY_TO_DISABLE, ENTER_NEW, CONFIRM_NEW }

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
    val firstStep = if (record == null) PinStep.ENTER_NEW else PinStep.MENU
    // Every PIN has its own salt, so setting, changing or disabling the PIN starts over from the first step.
    val pinKey = record?.saltBase64
    // Retained rather than saved, so the digits never end up in the saved state.
    var step by retain(pinKey) { mutableStateOf(firstStep) }
    var entered by retain(pinKey) { mutableStateOf("") }
    var currentPin by retain(pinKey) { mutableStateOf("") }
    var newPin by retain(pinKey) { mutableStateOf("") }
    var error by retain(pinKey) { mutableStateOf<Int?>(null) }
    val scope = rememberCoroutineScope()

    fun goTo(next: PinStep) {
        step = next
        entered = ""
        error = null
    }

    fun retry(@StringRes reason: Int) {
        entered = ""
        error = reason
    }

    fun goBack() {
        currentPin = ""
        newPin = ""
        goTo(firstStep)
    }

    suspend fun submit() {
        val pin = entered
        when (step) {
            PinStep.MENU -> Unit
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
        if (step == PinStep.MENU) {
            PinMenu(
                onChange = { goTo(PinStep.VERIFY_TO_CHANGE) },
                onDisable = { goTo(PinStep.VERIFY_TO_DISABLE) },
                modifier = Modifier.padding(innerPadding),
            )
        } else {
            Box(
                modifier = Modifier
                    .padding(innerPadding)
                    .fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                PinPad(
                    prompt = when (step) {
                        PinStep.ENTER_NEW ->
                            stringResource(R.string.pin_choose, PinPolicy.MIN_LENGTH, PinPolicy.MAX_LENGTH)

                        PinStep.CONFIRM_NEW -> stringResource(R.string.pin_confirm)
                        else -> stringResource(R.string.pin_enter_current)
                    },
                    pin = entered,
                    onEdit = { edit ->
                        entered = edit(entered)
                        error = null
                    },
                    onSubmit = { scope.launch { submit() } },
                    isBusy = isBusy,
                    supportingText = if (step == PinStep.ENTER_NEW) stringResource(R.string.pin_forgot_warning) else null,
                    error = error?.let { stringResource(it) },
                    lockoutSeconds = if (isVerifying) lockoutSeconds else 0,
                )
            }
        }
    }
}

@Composable
private fun PinMenu(onChange: () -> Unit, onDisable: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.pin_on_title), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.pin_on_text))
        Text(stringResource(R.string.pin_forgot_warning))
        Button(onChange, Modifier.fillMaxWidth()) { Text(stringResource(R.string.pin_change)) }
        OutlinedButton(onDisable, Modifier.fillMaxWidth()) { Text(stringResource(R.string.pin_disable)) }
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
private fun PinSetupPreview() = PreviewPinSettings(record = null)

@Preview
@Composable
private fun PinMenuPreview() = PreviewPinSettings(PinRecord(saltBase64 = "a", hashBase64 = "b", iterations = 1))
