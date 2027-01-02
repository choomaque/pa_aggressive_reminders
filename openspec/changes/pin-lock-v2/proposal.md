# Proposal

## Why

A 4–8 digit PIN on a custom dial pad is too short for impulse resistance and lacks complexity requirements, while the **PIN Lock** tab jumps straight into PIN entry when unset and hides the configured state/length once set. Upgrading to a 12–256 symbol passphrase-style PIN with selective paste enables users to configure long, complex PINs without setup mismatches while forcing manual entry to unlock or modify settings so impulsive changes stall out.

## What Changes

- **BREAKING — 12–256 symbol PIN policy and complexity rules (`pin-lock`):**
  - Replace the 4–8 ASCII-digit policy with `12–256` symbols that stock English Gboard can type into the PIN field, long-press alternates included. Reject everything else for a new PIN: spaces, emoji, other alphabets, and symbols Gboard doesn't have, such as `−` (U+2212).
  - Check only the length of an existing PIN before comparing it with the stored hash, so a PIN set under broader rules keeps working.
  - Mandate complexity on every PIN: at least 1 uppercase letter, 1 lowercase letter, 1 ASCII digit (`0–9`), and 1 punctuation or symbol character (including math/currency/other symbol categories such as `+`, `=`, `$`, `×`, `÷`, `√`).
- **BREAKING — Soft-keyboard input with the PIN always visible (`pin-lock`):**
  - Replace the custom 0–9 dial pad with a multi-line wrapping Material 3 `OutlinedTextField` backed by a `retain`-scoped `TextFieldState` (never saved into `SavedInstanceState`), `KeyboardType.Password`, `autoCorrectEnabled = false`, `IME_FLAG_NO_PERSONALIZED_LEARNING`, and an explicit **Submit** button (never auto-submitting on length or `ImeAction.Done`).
  - Show the typed characters on every PIN input screen (new, confirm, current, unlock), with no mask and no show/hide toggle. Only the pseudo-input on the **PIN Lock** tab stays masked.
  - Keep line breaks out of every PIN input: **Enter** changes nothing, and pasted text goes in without its line breaks.
  - Display live typed symbol count on entry screens (without exposing the stored PIN length on the lock screen) and specific inline validation feedback while choosing a new PIN.
- **Selective clipboard paste with always-blocked autofill and drag-and-drop (`pin-lock`):**
  - Leave Android system clipboard contents untouched (never clear or overwrite the clipboard). Apart from line breaks, keep disallowed characters of pasted text in the field and report them.
  - **Allow paste** (including press-and-hold **Paste**) only on `ENTER_NEW` and `CONFIRM_NEW` during both initial setup and change-PIN flows.
  - **Block paste completely** (hide press-and-hold **Paste**, drop clipboard payloads via `contentReceiver`, consume hardware `Ctrl+V` / `Shift+Insert` / `Key.Paste`, and revert `> 1`-character insertions via `InputTransformation` to block Gboard clipboard-strip chips) on the lock screen (`PinDialScreen`), `VERIFY_TO_CHANGE`, and `VERIFY_TO_DISABLE`.
  - **Always block** autofill (`ContentDataType.None` + remove `AutofillKey`), drag-and-drop (`TransferableContent.Source.DragAndDrop`), and copy/cut across all PIN inputs.
- **Empty and filled **PIN Lock** tab states (`pin-lock`):**
  - Empty state (`Unset`): display `"The app currently doesn't have a locking PIN set up"` and an **Enable PIN Lock** button that navigates to `ENTER_NEW`.
  - Filled state (`Set`): keep the status/warning copy and add a non-clickable, non-focusable, non-selectable outlined pseudo-input showing `•` repeated to match the stored `pinLength`, supporting text directly underneath (for example, `"232 symbols"`), and two buttons (**Change PIN** and **Disable PIN Lock**). TalkBack announces the symbol count instead of reading every bullet.
- **BREAKING — `PinRecord.pinLength` and legacy record auto-clear (`routine-persistence`):**
  - Add non-nullable `pinLength: Int` to `PinRecord` and require `pinLength in 12..256` during `PinStore` validation.
  - Remove legacy 4–8 digit PIN support: when `pin_prefs` contains a valid pre-upgrade `PinRecord` JSON object missing the `"pinLength"` key (and no corruption sentinel is set), atomically remove that key and emit `PinLoadState.Unset` instead of locking the user out.
  - Keep fail-closed `PinLoadState.Corrupt` behavior unchanged for corruption sentinels, unreadable files, malformed JSON, invalid `pinLength` values (including explicit `null`, `< 12`, or `> 256`), blank salt/hash, non-positive iterations, and negative failed attempts.
- **Unchanged guarantees:** `FLAG_SECURE` Option A (active on loading, set, corrupt, and the **PIN Lock** tab even when unset), `PBKDF2WithHmacSHA256` (`600_000` iterations, 16-byte random salt, constant-time comparison), persisted exponential backoff (`30s..900s` starting at failure `5`, clamped against backward clock jumps), `120s` background and immediate screen-off auto-lock, and unblocked background reminder overlays.
- **Zero new dependencies:** Uses existing `foundation-android:1.13.1`, `material3-android:1.5.0`, and `ui-android:1.13.1` APIs. Delete unused `res/drawable/ic_backspace.xml`.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `pin-lock`: Replace the 4–8 digit custom dial pad with a 12–256 symbol policy limited to what stock English Gboard can type, complexity rules, always-visible soft-keyboard input without line breaks, selective paste / always-blocked autofill and drag-and-drop, and empty/filled **PIN Lock** tab states displaying the stored symbol count on the unlocked settings screen.
- `routine-persistence`: Extend `PinRecord` with non-nullable `pinLength: Int`, validate `pinLength in 12..256` in `PinStore`, and auto-clear valid legacy `PinRecord` JSON objects missing `"pinLength"` to `Unset` while preserving fail-closed handling for corrupt or invalid records and files.

## Impact

- **Modified Kotlin sources:** `security/PinPolicy.kt`, `security/PinCrypto.kt`, `data/Models.kt`, `data/PinStore.kt`, `ui/PinDialScreen.kt`, `ui/PinSettingsScreen.kt`, `security/PinLockManager.kt` (`checkPin` checks only the length of an existing PIN). `MainActivity.kt` stays unchanged, because it already passes `PinRecord?` and the `PinDialScreen` params.
- **Modified/deleted resources:** `res/values/strings.xml` (updated PIN copy/plurals/validation strings), delete `res/drawable/ic_backspace.xml` (unused once custom dial pad is removed).
- **Modified JVM unit tests:** `security/PinPolicyTest.kt`, `security/PinCryptoTest.kt`, `security/PinLockManagerTest.kt`, `data/PinStoreTest.kt`, `data/ModelsTest.kt`, and new `ui/PinInputFilterTest.kt`.
- **Unchanged core files:** `data/JsonPreference.kt`, `data/DraftStore.kt`, `ReminderApp.kt`, `AndroidManifest.xml`, `engine/*`, `system/*`, `overlay/*`, `gradle/libs.versions.toml`, `app/build.gradle.kts`, and unrelated active change `openspec/changes/location-geofence-v2/`.
