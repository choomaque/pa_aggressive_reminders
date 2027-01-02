package com.example.pa_aggressive_reminders.ui

import android.text.format.DateUtils
import android.view.inputmethod.EditorInfo
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.content.ReceiveContentListener
import androidx.compose.foundation.content.TransferableContent
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuKeys
import androidx.compose.foundation.text.contextmenu.modifier.filterTextContextMenuComponents
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.delete
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentDataType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDataType
import androidx.compose.ui.semantics.copyText
import androidx.compose.ui.semantics.cutText
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.password
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.substring
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.example.pa_aggressive_reminders.R
import com.example.pa_aggressive_reminders.security.PinIssue
import com.example.pa_aggressive_reminders.security.PinPolicy
import com.example.pa_aggressive_reminders.security.PinResult
import com.example.pa_aggressive_reminders.ui.theme.ReminderTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val COUNTDOWN_TICK_MS = 250L

private val PinKeyboardOptions = KeyboardOptions(
    capitalization = KeyboardCapitalization.None,
    autoCorrectEnabled = false,
    keyboardType = KeyboardType.Password,
    imeAction = ImeAction.Done,
)

/**
 * Keeps line breaks out: Enter does nothing, and pasted text goes in without them. Unless [allowPaste], it also takes
 * nothing but single symbols, whatever the keyboard or the clipboard offers.
 */
internal fun pinInputFilter(allowPaste: Boolean) = InputTransformation {
    val inserted = List(changes.changeCount) { asCharSequence().substring(changes.getRange(it)) }
    val isLineBreak = inserted.any { it.isNotEmpty() } && inserted.all { it.all(PinPolicy::isLineBreak) }
    val isBulkInsert = inserted.any { it.length > 1 }
    val newLength = length - asCharSequence().count(PinPolicy::isLineBreak)
    if (isLineBreak || (isBulkInsert && !allowPaste) || newLength > PinPolicy.MAX_INPUT_LENGTH) revertAllChanges()

    for (index in length - 1 downTo 0) {
        if (PinPolicy.isLineBreak(charAt(index))) delete(index, index + 1)
    }
}

/** Asks the keyboard not to remember what is typed. */
private val NoKeyboardLearning = PlatformTextInputInterceptor { request, nextHandler ->
    nextHandler.startInputMethod { editorInfo ->
        request.createInputConnection(editorInfo).also {
            editorInfo.imeOptions = editorInfo.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        }
    }
}

/** The lock screen. Back isn't handled here, so it leaves the app. */
@Composable
fun PinDialScreen(lockedUntilEpochMillis: Long, isBusy: Boolean, onUnlock: suspend (pin: String) -> PinResult) {
    // Retained rather than saved, so the PIN never ends up in the saved state.
    val pin = retain { TextFieldState() }
    var isWrong by retain { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Surface(Modifier.fillMaxSize()) {
        Box(Modifier.safeDrawingPadding(), contentAlignment = Alignment.Center) {
            PinEntryForm(
                prompt = stringResource(R.string.pin_enter),
                pin = pin,
                onTyping = { isWrong = false },
                onSubmit = {
                    scope.launch {
                        if (onUnlock(pin.text.toString()) == PinResult.WRONG_PIN) {
                            pin.clearPin()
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

/** Also forgets the undo history, which could bring the PIN back. */
internal fun TextFieldState.clearPin() {
    clearText()
    undoState.clearHistory()
}

/**
 * Asks for a PIN. Shows how many symbols were entered, but gives no hint of how many are expected. [onTyping] is called
 * once [pin] is no longer empty. [allowPaste] and [showRequirements] are for choosing a new PIN. Only with
 * [showRequirements] does the PIN have to follow the rules for new PINs, as the current one may be older than they are.
 */
@Composable
internal fun PinEntryForm(
    prompt: String,
    pin: TextFieldState,
    onTyping: () -> Unit,
    onSubmit: () -> Unit,
    isBusy: Boolean,
    modifier: Modifier = Modifier,
    allowPaste: Boolean = false,
    showRequirements: Boolean = false,
    supportingText: String? = null,
    error: String? = null,
    lockoutSeconds: Int = 0,
) {
    val currentOnTyping by rememberUpdatedState(onTyping)
    LaunchedEffect(pin) {
        snapshotFlow { pin.text.isNotEmpty() }.collect { if (it) currentOnTyping() }
    }
    val text = pin.text.toString()
    val issues = if (showRequirements) PinPolicy.validatePin(text) else emptySet()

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
        if (showRequirements) {
            Text(
                stringResource(R.string.pin_requirements),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                stringResource(R.string.pin_paste_hint),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        PinInputField(
            pin = pin,
            allowPaste = allowPaste,
            issues = if (text.isEmpty()) emptySet() else issues,
        )
        PinStatus(error, lockoutSeconds)
        Button(
            onClick = onSubmit,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp),
            enabled = PinPolicy.hasValidLength(text) && issues.isEmpty() && lockoutSeconds == 0 && !isBusy,
        ) {
            Text(stringResource(R.string.pin_submit))
        }
    }
}

/**
 * A field for the system keyboard that shows the PIN. Nothing can be copied out of it, and it takes no autofill, no
 * dropped text and, unless [allowPaste], no pasted text.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PinInputField(pin: TextFieldState, allowPaste: Boolean, issues: Set<PinIssue>) {
    val keyboard = LocalSoftwareKeyboardController.current
    val inputFilter = remember(allowPaste) { pinInputFilter(allowPaste) }
    val receiveContent = remember(allowPaste) {
        // Whatever is returned gets inserted.
        ReceiveContentListener { content ->
            content.takeIf { allowPaste && it.source != TransferableContent.Source.DragAndDrop }
        }
    }

    InterceptPlatformTextInput(NoKeyboardLearning) {
        OutlinedTextField(
            state = pin,
            modifier = Modifier
                .fillMaxWidth()
                .onPreviewKeyEvent { isBlockedShortcut(it, allowPaste) }
                .contentReceiver(receiveContent)
                .filterTextContextMenuComponents {
                    it.key == TextContextMenuKeys.SelectAllKey || (it.key == TextContextMenuKeys.PasteKey && allowPaste)
                }
                .semantics {
                    contentDataType = ContentDataType.None // Turns off autofill.
                    password(isPasswordObfuscated = false)
                    if (!pin.selection.collapsed) {
                        // Replaces the actions that accessibility services could copy the PIN with.
                        copyText { false }
                        cutText { false }
                    }
                },
            label = { Text(stringResource(R.string.pin_field_label)) },
            supportingText = {
                Column {
                    Text(
                        pluralStringResource(R.plurals.pin_symbols_entered, pin.text.length, pin.text.length),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    for (issue in issues) Text(issue.message())
                }
            },
            isError = issues.isNotEmpty(),
            inputTransformation = inputFilter,
            keyboardOptions = PinKeyboardOptions,
            onKeyboardAction = { keyboard?.hide() }, // Only the Submit button submits.
            lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 1, maxHeightInLines = 6),
        )
    }
}

private fun isBlockedShortcut(event: KeyEvent, allowPaste: Boolean): Boolean {
    val isCommand = event.isCtrlPressed || event.isMetaPressed
    val isInsert = event.key == Key.Insert || event.key == Key.NumPadInsert
    val isCopyOrCut = event.key == Key.Copy || event.key == Key.Cut ||
        (isCommand && (event.key == Key.C || event.key == Key.X || isInsert))
    val isPaste = event.key == Key.Paste || (isCommand && event.key == Key.V) || (event.isShiftPressed && isInsert)
    return isCopyOrCut || (isPaste && !allowPaste)
}

@Composable
private fun PinIssue.message(): String = when (this) {
    PinIssue.TOO_SHORT -> stringResource(R.string.pin_error_too_short, PinPolicy.MIN_LENGTH)
    PinIssue.TOO_LONG -> stringResource(R.string.pin_error_too_long, PinPolicy.MAX_LENGTH)
    PinIssue.UNSUPPORTED_CHAR -> stringResource(R.string.pin_error_unsupported_char)
    PinIssue.MISSING_UPPERCASE -> stringResource(R.string.pin_error_missing_uppercase)
    PinIssue.MISSING_LOWERCASE -> stringResource(R.string.pin_error_missing_lowercase)
    PinIssue.MISSING_DIGIT -> stringResource(R.string.pin_error_missing_digit)
    PinIssue.MISSING_SYMBOL -> stringResource(R.string.pin_error_missing_symbol)
}

/** Takes up a line even if there is nothing to say, so the button doesn't move. */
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

@Preview
@Composable
private fun PinDialPreview() {
    ReminderTheme {
        PinDialScreen(lockedUntilEpochMillis = 0L, isBusy = false, onUnlock = { PinResult.WRONG_PIN })
    }
}

@Preview(widthDp = 800, heightDp = 360)
@Composable
private fun PinEntryLandscapePreview() {
    ReminderTheme {
        Surface {
            Box(contentAlignment = Alignment.Center) {
                PinEntryForm(
                    prompt = "Enter your PIN",
                    pin = TextFieldState("x".repeat(PinPolicy.MAX_LENGTH)),
                    onTyping = {},
                    onSubmit = {},
                    isBusy = false,
                )
            }
        }
    }
}

@Preview(fontScale = 2f)
@Composable
private fun PinEntryLockoutPreview() {
    ReminderTheme {
        Surface {
            PinEntryForm(
                prompt = "Enter your PIN",
                pin = TextFieldState("Correct-1234"),
                onTyping = {},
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
