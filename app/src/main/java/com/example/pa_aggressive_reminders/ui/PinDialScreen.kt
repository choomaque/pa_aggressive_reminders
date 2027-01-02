package com.example.pa_aggressive_reminders.ui

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.example.pa_aggressive_reminders.R
import com.example.pa_aggressive_reminders.security.PinPolicy
import com.example.pa_aggressive_reminders.security.PinResult
import com.example.pa_aggressive_reminders.ui.theme.ReminderTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val DigitRows = listOf("123", "456", "789")
private val KeyHeight = 64.dp
private const val COUNTDOWN_TICK_MS = 250L

/** The lock screen. Back isn't handled here, so it leaves the app. */
@Composable
fun PinDialScreen(lockedUntilEpochMillis: Long, isBusy: Boolean, onUnlock: suspend (pin: String) -> PinResult) {
    // Retained rather than saved, so the digits never end up in the saved state.
    var pin by retain { mutableStateOf("") }
    var isWrong by retain { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Surface(Modifier.fillMaxSize()) {
        Box(Modifier.safeDrawingPadding(), contentAlignment = Alignment.Center) {
            PinPad(
                prompt = stringResource(R.string.pin_enter),
                pin = pin,
                onEdit = { edit ->
                    pin = edit(pin)
                    isWrong = false
                },
                onSubmit = {
                    scope.launch {
                        if (onUnlock(pin) == PinResult.WRONG_PIN) {
                            pin = ""
                            isWrong = true
                        }
                    }
                },
                isBusy = isBusy,
                error = if (isWrong) stringResource(R.string.pin_wrong) else null,
                lockoutSeconds = rememberLockoutSeconds(lockedUntilEpochMillis),
            )
        }
    }
}

/** Shown instead of the whole app. It offers no way in, because there may be a PIN that can't be checked. */
@Composable
fun PinCorruptScreen() {
    Surface(Modifier.fillMaxSize()) {
        Box(Modifier.safeDrawingPadding(), contentAlignment = Alignment.Center) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.pin_corrupt_title), style = MaterialTheme.typography.headlineSmall)
                Text(stringResource(R.string.pin_corrupt_text))
                Text(stringResource(R.string.pin_corrupt_recovery))
            }
        }
    }
}

/** Seconds until the next attempt is allowed, counting down to 0. */
@Composable
internal fun rememberLockoutSeconds(lockedUntilEpochMillis: Long): Int {
    fun remaining() = PinPolicy.remainingLockoutSeconds(lockedUntilEpochMillis, System.currentTimeMillis())

    var seconds by remember(lockedUntilEpochMillis) { mutableIntStateOf(remaining()) }
    LaunchedEffect(lockedUntilEpochMillis) {
        // Keeps going at 0, as setting the clock back extends the lockout again.
        while (lockedUntilEpochMillis > 0L) {
            seconds = remaining()
            delay(COUNTDOWN_TICK_MS)
        }
    }
    return seconds
}

/**
 * Takes digits without the system keyboard, which could remember them. Shows how many were entered, but gives no hint
 * of how many are expected. [onEdit] must apply the given change to the latest digits: [pin] is only as recent as the
 * last frame, so quick taps would overwrite each other.
 */
@Composable
internal fun PinPad(
    prompt: String,
    pin: String,
    onEdit: (edit: (String) -> String) -> Unit,
    onSubmit: () -> Unit,
    isBusy: Boolean,
    modifier: Modifier = Modifier,
    supportingText: String? = null,
    error: String? = null,
    lockoutSeconds: Int = 0,
) {
    val onDigit = { digit: Char -> onEdit { (it + digit).take(PinPolicy.MAX_LENGTH) } }

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .widthIn(max = 360.dp)
            .fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(prompt, textAlign = TextAlign.Center, style = MaterialTheme.typography.headlineSmall)
        if (supportingText != null) {
            Text(supportingText, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
        }
        EnteredDigits(pin.length)
        PinStatus(error, lockoutSeconds)
        for (row in DigitRows) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                for (digit in row) DigitKey(digit, enabled = !isBusy, onClick = onDigit)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ActionKey(onClick = { onEdit { "" } }, enabled = !isBusy) {
                Text(stringResource(R.string.pin_key_clear))
            }
            DigitKey('0', enabled = !isBusy, onClick = onDigit)
            ActionKey(onClick = { onEdit { it.dropLast(1) } }, enabled = !isBusy) {
                Icon(painterResource(R.drawable.ic_backspace), stringResource(R.string.pin_key_delete))
            }
        }
        Button(
            onClick = onSubmit,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp),
            enabled = PinPolicy.isValidPin(pin) && lockoutSeconds == 0 && !isBusy,
        ) {
            Text(stringResource(R.string.pin_submit))
        }
    }
}

@Composable
private fun EnteredDigits(count: Int) {
    val description = pluralStringResource(R.plurals.pin_digits_entered, count, count)
    Row(
        modifier = Modifier
            .heightIn(min = 16.dp)
            .semantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        repeat(count) {
            Box(
                Modifier
                    .size(16.dp)
                    .background(MaterialTheme.colorScheme.primary, CircleShape),
            )
        }
    }
}

/** Takes up a line even if there is nothing to say, so the keys don't move. */
@Composable
private fun PinStatus(error: String?, lockoutSeconds: Int) {
    if (lockoutSeconds > 0) {
        Text(
            stringResource(R.string.pin_locked_out, DateUtils.formatElapsedTime(lockoutSeconds.toLong())),
            color = MaterialTheme.colorScheme.error,
            textAlign = TextAlign.Center,
        )
    } else {
        Text(
            error.orEmpty(),
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.error,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun RowScope.DigitKey(digit: Char, enabled: Boolean, onClick: (Char) -> Unit) {
    FilledTonalButton(
        onClick = { onClick(digit) },
        modifier = Modifier
            .weight(1f)
            .heightIn(min = KeyHeight),
        enabled = enabled,
    ) {
        Text(digit.toString(), style = MaterialTheme.typography.headlineSmall)
    }
}

@Composable
private fun RowScope.ActionKey(onClick: () -> Unit, enabled: Boolean, content: @Composable () -> Unit) {
    TextButton(
        onClick = onClick,
        modifier = Modifier
            .weight(1f)
            .heightIn(min = KeyHeight),
        enabled = enabled,
        contentPadding = PaddingValues(4.dp),
    ) {
        content()
    }
}

@Preview
@Composable
private fun PinDialPreview() {
    ReminderTheme {
        PinDialScreen(lockedUntilEpochMillis = 0L, isBusy = false, onUnlock = { PinResult.WRONG_PIN })
    }
}

@Preview(widthDp = 800, heightDp = 360)
@Composable
private fun PinPadLandscapePreview() {
    ReminderTheme {
        Surface {
            Box(contentAlignment = Alignment.Center) {
                PinPad(prompt = "Enter your PIN", pin = "12345", onEdit = {}, onSubmit = {}, isBusy = false)
            }
        }
    }
}

@Preview(fontScale = 2f)
@Composable
private fun PinPadLockoutPreview() {
    ReminderTheme {
        Surface {
            PinPad(
                prompt = "Enter your PIN",
                pin = "1234",
                onEdit = {},
                onSubmit = {},
                isBusy = false,
                lockoutSeconds = 870,
            )
        }
    }
}

@Preview
@Composable
private fun PinCorruptPreview() {
    ReminderTheme { PinCorruptScreen() }
}
