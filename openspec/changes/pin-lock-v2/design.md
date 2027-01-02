# Design

## Context

See [proposal.md](proposal.md) for motivation and scope. Relevant baseline facts verified in the repository:
- `security/PinPolicy.kt` defines `MIN_LENGTH = 4`, `MAX_LENGTH = 8`, `isValidPin` (ASCII digits only), backoff (`FREE_ATTEMPTS = 5`, `30s..900s`), and `BACKGROUND_LOCK_TIMEOUT_MS = 120_000L`.
- `security/PinCrypto.kt` uses `PBKDF2WithHmacSHA256` (`DEFAULT_ITERATIONS = 600_000`, 16-byte random salt, 256-bit key, constant-time `MessageDigest.isEqual`, clears `CharArray` and `PBEKeySpec` in `finally`).
- `security/PinLockManager.kt` already gates `setInitialPin`, `changePin`, and `checkPin` on `PinPolicy.isValidPin(...)`, runs crypto on `Dispatchers.Default`, and serializes attempts with a `Mutex`.
- `data/Models.kt` defines `@Serializable data class PinRecord(saltBase64, hashBase64, iterations, failedAttempts = 0, lockedUntilEpochMillis = 0L)`.
- `data/JsonPreference.kt` defines `StoreJson = Json { encodeDefaults = true; ignoreUnknownKeys = true }`.
- `data/PinStore.kt` validates `saltBase64.isNotBlank() && hashBase64.isNotBlank() && iterations > 0 && failedAttempts >= 0`, checks `CORRUPT_FLAG_KEY` first, and fails closed to `PinLoadState.Corrupt`.
- `ui/PinDialScreen.kt` renders `PinDialScreen`, `PinCorruptScreen`, `rememberLockoutSeconds`, and the custom 0–9 `PinPad`. `res/drawable/ic_backspace.xml` is referenced only in `PinDialScreen.kt`.
- `ui/PinSettingsScreen.kt` starts at `ENTER_NEW` when `record == null` and `MENU` when `record != null`, retaining state keyed on `record?.saltBase64`.
- `MainActivity.kt` already sets `isSecure = loadState != PinLoadState.Unset || screen == Screen.Tab(AppTab.PIN_LOCK)` (`FLAG_SECURE` Option A), so the new empty state is already screenshot-protected.
- Resolved Compose libraries in Gradle cache (no new dependencies needed):
  - `androidx.compose.foundation:foundation-android:1.13.1`
  - `androidx.compose.material3:material3-android:1.5.0`
  - `androidx.compose.ui:ui-android:1.13.1`

## Goals / Non-Goals

**Goals:**
- Deliver a complete, zero-new-dependency `pin-lock-v2` architecture using verified Compose `1.13.1` / Material 3 `1.5.0` APIs.
- Keep `PinPolicy`, `PinCrypto`, and `PinStore` pure-Kotlin / DataStore unit-testable.
- Keep `MainActivity.kt` and `ReminderApp.kt` unchanged, and limit `PinLockManager.kt` to what `checkPin` accepts.
- Preserve fail-closed corruption handling while safely auto-clearing valid legacy `PinRecord` objects missing `"pinLength"`.

**Non-Goals:**
- Clearing, overwriting, or sanitizing the Android system clipboard.
- Show/hide password visibility eye toggles on any PIN screen. The PIN is always visible while it's being entered.
- Any biometric, recovery-question, or forgot-PIN bypass.
- Modifying `FLAG_SECURE` Option A, backoff math, `120s` auto-lock, `DraftStore`, `OverlayController`, or `openspec/changes/location-geofence-v2/`.
- Renaming `PinDialScreen.kt` or `PinDialScreen(...)` (avoids churn in `MainActivity.kt`).

## Decisions

### 1. Gboard Allowlist + Complexity Rules (`PinPolicy.kt`)
- `MIN_LENGTH = 12`, `MAX_LENGTH = 256`, `MAX_INPUT_LENGTH = 1_024` (raw editor buffer safety cap so pasting a massive text blob never stalls layout while `257..1024` still surfaces an explicit `TOO_LONG` error instead of silent truncation).
- `PinIssue` enum: `TOO_SHORT`, `TOO_LONG`, `UNSUPPORTED_CHAR`, `MISSING_UPPERCASE`, `MISSING_LOWERCASE`, `MISSING_DIGIT`, `MISSING_SYMBOL`.
- `validatePin(pin: String): Set<PinIssue>` and `isValidPin(pin: String): Boolean = validatePin(pin).isEmpty()`.
- `isAllowedChar(ch: Char)` accepts exactly what stock English (US) Gboard can type into a password field, except the space:
  - ASCII `!`..`~`.
  - `GBOARD_EXTRAS`, 162 more characters, most of them behind a long press:
    - Letters: `À Á Â Ã Ä Å Æ Ç È É Ê Ë Ì Í Î Ï Ñ Ò Ó Ô Õ Ö Ø Ù Ú Û Ü Ā Ē Ī Ō Œ Ū`, their lowercase forms, `ẞ ß Π Ω μ π`
    - Superscripts and fractions: `¹ ² ³ ⁴ ⁵ ⁶ ⁷ ⁸ ⁹ ⁰ ⁿ ½ ⅓ ⅔ ¼ ¾ ⅕ ⅖ ⅗ ⅘ ⅙ ⅚ ⅐ ⅛ ⅜ ⅝ ⅞ ⅑ ⅒`. They count as neither digit nor symbol.
    - Punctuation: `¡ ¿ ‽ … · • – — ‘ ’ ‚ “ ” „ ‹ › « » ⟨ ⟩ § ¶ † ‡ ′ ″ ‰`
    - Symbols: `¢ £ ¥ € ₱ ₹ ± × ÷ √ ∞ ∅ ∆ ≈ ≠ ≤ ≥ ← ↑ → ↓ ° ℅ № © ® ™ ★ ♠ ♣ ♥ ♦ ♪ ✓`
  - *Source:* the list was recorded on an API 37 emulator with Gboard 17.2.2 (`en-US`). Every key and long-press item of the letter, `?123`, `=\<` and `1234` pages was typed into a password field, and the characters that arrived were logged.
  - Everything else is `UNSUPPORTED_CHAR`: whitespace, emoji (a password field has no emoji key), control, format and combining characters, other alphabets, and lookalikes such as `−` (U+2212) or `Δ` (U+0394).
  - *Rationale:* paste is blocked on unlock, so a PIN with a character that can't be typed would lock the user out. All allowed characters fit into one `Char`, so `String.length` is the number of symbols the user sees.
- `hasValidLength(pin)` is all that is checked about the current PIN, in `PinLockManager.checkPin` and by **Submit** on unlock and current-PIN verification. The rules for new PINs have already become stricter once, and checking them here would have locked out anyone with an older PIN. As a result, an entry that couldn't be a valid new PIN, for example one without a digit, now counts as a failed attempt.
- `isPunctuationOrSymbol(ch: Char)` matches the 7 punctuation + 4 symbol categories above.
  - *Rationale:* On Unicode, `+`, `=`, `$`, `^`, `` ` ``, `|`, `~`, `×`, `÷`, `±`, `√`, `€`, `£`, `°`, `©`, `®`, `™`, `✓` are `SYMBOL`, not `PUNCTUATION`. Counting both categories ensures stock Gboard math/currency keys satisfy the complexity requirement.
- Complexity checks: `any { it.isUpperCase() }`, `any { it.isLowerCase() }`, `any { it in '0'..'9' }` (ASCII digits only so non-ASCII numerals cannot satisfy unexpectedly), `any { isPunctuationOrSymbol(it) }`.
- *Alternative rejected:* Allowing every printable BMP character. It is simpler and can't miss a Gboard key, but it also accepts PINs that Gboard can't type. Recording the keyboard removes the risk of a missed key. A later Gboard version may add keys, and those stay rejected until they are added to the list.

### 2. State-Based `OutlinedTextField` Instead of `OutlinedSecureTextField`
- Use Material 3 `OutlinedTextField(state: TextFieldState, ...)` with `lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 1, maxHeightInLines = 6)`. It has no `OutputTransformation`, so the field always shows the PIN. With a PIN of up to 256 symbols that can't be pasted on unlock, a typo has to be easy to spot. `FLAG_SECURE` already keeps every screen with a PIN input out of screenshots and the recent apps list.
- *Rationale:* Verified in `foundation-android:1.13.1` (`BasicSecureTextField.kt`), `BasicSecureTextField` / `OutlinedSecureTextField`:
  1. Hard-codes `semantics { contentType = ContentType.Password }`, actively inviting password managers / Autofill.
  2. Forces `TextFieldLineLimits.SingleLine`, hiding long 100–256 symbol entries behind horizontal scroll.
  3. Is made for masked input.
- `semantics { password(isPasswordObfuscated = false) }` marks the field as a password whose text is shown, so TalkBack may read it out.
- `MaskedPin` in `PinSettingsScreen.kt` is the only place left that draws `•`.
- `TextFieldState` MUST be created via `retain(pinKey) { TextFieldState() }` (never `rememberTextFieldState()`, which saves into `SavedInstanceState`). Call `state.clearText()` on step transitions, confirmation mismatch, and `WRONG_PIN`.
- `KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = ImeAction.Done)`; `onKeyboardAction` hides the keyboard via `LocalSoftwareKeyboardController.current?.hide()` and never submits.

### 3. Multi-Layer Input Restriction Matrix
Verified Compose `1.13.1` hooks applied inside a shared `PinInputField` composable:

| Screen / Step | Paste | Drag-and-Drop | Autofill | Copy / Cut | Typed PIN | Inline Requirements | Stored Length Shown |
| --- | --- | --- | --- | --- | --- | --- | --- |
| `PinDialScreen` (unlock) | Disabled | Disabled | Disabled | Disabled | Visible | No (typed count only) | No |
| `VERIFY_TO_CHANGE` | Disabled | Disabled | Disabled | Disabled | Visible | No (typed count only) | No |
| `VERIFY_TO_DISABLE` | Disabled | Disabled | Disabled | Disabled | Visible | No (typed count only) | No |
| `ENTER_NEW` (setup/change) | Allowed | Disabled | Disabled | Disabled | Visible | Yes + paste hint | N/A |
| `CONFIRM_NEW` (setup/change) | Allowed | Disabled | Disabled | Disabled | Visible | No (typed count only) | N/A |

Enforcement layers (all applied without modifying Android's system clipboard):
1. **Autofill blocked (always):** `Modifier.semantics { contentDataType = ContentDataType.None; password(isPasswordObfuscated = false) }` (verified in `AndroidAutofillManager.android.kt`: `isAutofillable()` returns `false` when `ContentDataType == ContentDataType.None`).
2. **Keyboard learning hint (always):** Wrap the field in `InterceptPlatformTextInput` (`androidx.compose.ui.platform`) and OR `EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING` onto `outAttributes.imeOptions` when delegating `createInputConnection`. (Verify exact `PlatformTextInputInterceptor` method signature during compilation.)
3. **Context menu (press-and-hold):** `Modifier.filterTextContextMenuComponents { component -> ... }` (`androidx.compose.foundation.text.contextmenu.modifier` + `TextContextMenuKeys` in `androidx.compose.foundation.text.contextmenu.data`):
   - Keep only `SelectAllKey`, and `PasteKey` when `allowPaste`. An allow-list also drops what other apps and the system add, such as text-processing actions that would receive the PIN.
4. **Drag-and-drop + `ReceiveContent`:** `@OptIn(ExperimentalFoundationApi::class) Modifier.contentReceiver(ReceiveContentListener { transferable -> ... })`:
   - Always return `null` when `transferable.source == TransferableContent.Source.DragAndDrop` (verified in `TextFieldDecoratorModifier.kt`: returning `null` consumes the drop and inserts nothing).
   - When `!allowPaste`, return `null` for all sources (drops `Clipboard` and `Keyboard` rich content too).
   - When `allowPaste`, return `transferable` for non-drag-and-drop sources.
5. **Hardware keyboard shortcuts:** `Modifier.onPreviewKeyEvent` on `KeyEventType.KeyDown`:
   - Always consume `Key.Copy`, `Key.Cut`, and `(isCtrlPressed || isMetaPressed)` with `Key.C`, `Key.X`, `Key.Insert` or `Key.NumPadInsert`.
   - When `!allowPaste`, also consume `(isCtrlPressed || isMetaPressed) && key == Key.V`, `isShiftPressed` with `Key.Insert` or `Key.NumPadInsert`, and `Key.Paste`.
6. **`InputTransformation`** (`pinInputFilter(allowPaste)`, a plain function, so JVM tests can cover it):
   - Revert an edit that inserts nothing but line breaks. That is **Enter** from a hardware keyboard or an IME without a Done key. Deleting only the line break would still lose the text it replaced.
   - When `!allowPaste`, revert an edit with a change of more than one character. This blocks Gboard clipboard-strip chips and bulk IME commits without touching the Android clipboard.
   - Revert an edit that leaves more than `PinPolicy.MAX_INPUT_LENGTH` (`1_024`) characters, not counting line breaks (prevents a UI freeze on a huge paste while letting `257..1024` trigger `PinIssue.TOO_LONG`).
   - Delete the line breaks (`\n`, `\r`, U+000B, U+000C, U+0085, U+2028, U+2029) from what remains. This is the only thing ever removed from pasted text. The user sees the result, because the field isn't masked. Any other unsupported character stays and is reported as `UNSUPPORTED_CHAR`.
7. **Accessibility actions:** Compose offers `copyText` and `cutText` on an unmasked field with a selection. Replace both with `{ false }`, so a service can't put the PIN on the clipboard.

Clearing a PIN also clears the field's undo history, which could bring the PIN back (`TextFieldState.clearPin()`).

*Alternative rejected:* Hiding `PasteKey` only (leaves Gboard clipboard chips, `Ctrl+V`, and drag-and-drop wide open on the lock screen, defeating impulse-control friction).

### 4. `PinRecord.pinLength` and Safe Atomic Legacy Auto-Clear (`Models.kt`, `PinStore.kt`)
- Add non-nullable `val pinLength: Int` to `PinRecord` (`data/Models.kt`).
- `PinCrypto.hashPin` populates `pinLength = pin.length`.
- In `PinStore`, replace `decode(preferences)` with a suspend `resolveState(preferences)` inside `dataStore.data.map`:
  1. If `preferences[CORRUPT_FLAG_KEY] == true` -> return `PinLoadState.Corrupt` (sentinel always wins).
  2. `val json = preferences[PIN_RECORD_KEY] ?: return PinLoadState.Unset`.
  3. Parse `val element = try { StoreJson.parseToJsonElement(json) as? JsonObject } catch (_: IllegalArgumentException) { null }`. If `null` -> log without quoting payload and return `PinLoadState.Corrupt`.
  4. **Legacy branch (`"pinLength" !in element`):**
     - Require `element.keys.all { it in LEGACY_KEYS }` where `LEGACY_KEYS = setOf("saltBase64", "hashBase64", "iterations", "failedAttempts", "lockedUntilEpochMillis")` (prevents unknown/future/tampered records lacking `"pinLength"` from being silently wiped!).
     - Decode as private `@Serializable data class LegacyPinRecord(val saltBase64: String, val hashBase64: String, val iterations: Int, val failedAttempts: Int = 0, val lockedUntilEpochMillis: Long = 0L)`.
     - Verify `saltBase64.isNotBlank() && hashBase64.isNotBlank() && iterations > 0 && failedAttempts >= 0`.
     - If valid: execute `dataStore.edit { current -> if (current[CORRUPT_FLAG_KEY] != true && current[PIN_RECORD_KEY] == json) current.remove(PIN_RECORD_KEY) }`, log an info message (never quoting hash/salt), and resolve the preferences that `edit` returns. That is `PinLoadState.Unset`, unless a concurrent write got in first.
     - If invalid: log error without quoting payload and return `PinLoadState.Corrupt`.
  5. **v2 branch (`"pinLength" in element`):**
     - Decode as `PinRecord` and require `record.isUsable()` (`saltBase64.isNotBlank() && hashBase64.isNotBlank() && iterations > 0 && pinLength in PinPolicy.MIN_LENGTH..PinPolicy.MAX_LENGTH && failedAttempts >= 0`). Note: explicit `"pinLength": null` or out-of-range values fail here -> `PinLoadState.Corrupt`.
- *Why inside `PinStore.state`:* Guarantees even direct consumers (like `PinStoreTest` calling `state.first()`) see `Unset` with the legacy key already removed from disk, and idempotency (`remove` -> next emission is `null` -> `Unset`, deduplicated by `distinctUntilChanged()`) avoids edit loops. Checking `current[CORRUPT_FLAG_KEY] != true && current[PIN_RECORD_KEY] == json` prevents racing against concurrent `save()` or corruption recovery.

### 5. `PinSettingsScreen` State Machine & Filled Pseudo-Input
- `PinStep` enum: `EMPTY`, `MENU`, `VERIFY_TO_CHANGE`, `VERIFY_TO_DISABLE`, `ENTER_NEW`, `CONFIRM_NEW`.
- `firstStep = if (record == null) PinStep.EMPTY else PinStep.MENU`.
- `PinEmptyState`: displays `"The app currently doesn't have a locking PIN set up"` and `Button` `"Enable PIN Lock"` -> `goTo(PinStep.ENTER_NEW)`. `BackHandler` and `TopAppBar` back arrow appear whenever `step != firstStep` (so Back in setup returns to `EMPTY`).
- `PinMenu` (filled state): keeps `pin_on_title`, `pin_on_text`, and `pin_forgot_warning`, adds:
  - Non-clickable `Surface` pseudo-input (`shape = OutlinedTextFieldDefaults.shape`, `border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)`, `padding(horizontal = 16.dp, vertical = 14.dp)`, no click/focus/selection modifiers) wrapping `Text("•".repeat(pinLength))` inside the scrollable `Column`.
  - Accessibility: `Modifier.semantics(mergeDescendants = true) { contentDescription = pluralStringResource(R.plurals.pin_symbols_entered, pinLength, pinLength) }` on the `Surface`, and `Modifier.clearAndSetSemantics {}` on the inner bullet `Text`.
  - Supporting caption directly underneath (`padding(start = 16.dp, top = 4.dp)`, `bodySmall`, `onSurfaceVariant`): `pluralStringResource(R.plurals.pin_symbols_count, pinLength, pinLength)` (e.g. `"232 symbols"`).
  - Two buttons below: `Button` **Change PIN** and `OutlinedButton` **Disable PIN Lock**.
- Keep `PinSettingsScreen` keyed on `record?.saltBase64` (`retain(pinKey)`) so saving/changing/disabling resets cleanly to `firstStep`.

### 6. Clean Up `ic_backspace.xml` and Minimal File Surface
- Delete `res/drawable/ic_backspace.xml` (unused once custom dial pad is removed).
- Keep `PinDialScreen.kt` and `PinSettingsScreen.kt` filenames, keeping `MainActivity.kt` untouched.

## Risks / Trade-offs

- **[Gboard composing buffer on `KeyboardType.Password`]** → With `KeyboardType.Password` and `autoCorrectEnabled = false`, Gboard normally commits 1 char at a time, but some IMEs/keyboards or dead-key sequences can send multi-char composing updates. Mitigation: verify manually with stock Android Gboard across letters, digits, `?123`, and `=\<` pages; if any single-tap Gboard key emits >1 char (unlikely for BMP), inspect the key event during manual QA.
- **[`InterceptPlatformTextInput` exact signature]** → Verified the composable exists in `androidx.compose.ui.platform` (`ui-android:1.13.1`); confirm exact `PlatformTextInputInterceptor` lambda signature when compiling.
- **[Auto-clearing legacy records vs. fail-closed guarantee]** → Mitigated by strict `LEGACY_KEYS` allowlist, checking `CORRUPT_FLAG_KEY != true`, validating all legacy fields before removal, and checking exact JSON equality inside `dataStore.edit`.
- **[Stored `pinLength` visibility]** → `pinLength` is visible in `pin_prefs` on disk and in the unlocked **PIN Lock** tab (requested by user). `PinDialScreen` never receives or reads `pinLength`, so lock-screen length secrecy is preserved.
- **[Non-ASCII `PBKDF2WithHmacSHA256` encoding on Android Conscrypt vs. JVM SunJCE]** → Both use UTF-8 in modern JDK / API 37 Conscrypt, but test round-trip with `× ÷ √ π € ∆` on the actual API 37 device/emulator to be 100% certain.
- **[256 wrapped `•` symbols height in landscape / `fontScale = 2f`]** → Both `PinMenu` and `PinEntryForm` live inside `verticalScroll(rememberScrollState())`, and `OutlinedTextField` uses `maxHeightInLines = 6`; verify both previews (`PinMenuPreview` with `pinLength = 232`, `PinEntryLandscapePreview`, `PinEntryLockoutPreview`).
- **[`ImeAction.Done` on `MultiLine` `OutlinedTextField`]** → Gboard shows Done. An IME that ignores `ImeAction.Done` in a multiline field sends a newline instead, which `pinInputFilter` reverts, so it can't get into the PIN or submit it.
- **[Visible PIN]** → Anyone who can see the screen can read the PIN while it's typed (requested by user). `FLAG_SECURE` keeps it out of screenshots, screen recordings and the recent apps list, and the field is cleared after a wrong PIN and on every step change.
- **[Smart text selection]** → On a long press, Compose passes the field's text to Android's `TextClassifier`, a system service on the device, to guess what to select. It can only be turned off for the whole app (`ComposeFoundationFlags.isSmartSelectionEnabled`), and that would change every other text field. Accepted, because the text only reaches the system that already handles the typing.
