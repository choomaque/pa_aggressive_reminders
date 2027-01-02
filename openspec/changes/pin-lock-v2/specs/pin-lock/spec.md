# Spec Delta

## ADDED Requirements

### Requirement: Optional 12–256 symbol PIN setup, change, and removal
The system SHALL support enabling, changing, and disabling a `12–256` symbol PIN via the soft keyboard with explicit **Submit** (no auto-submit), double-confirmation on setup/change, and current-PIN verification on change/disable. A new PIN SHALL have an uppercase letter, a lowercase letter, an ASCII digit, and a punctuation/symbol char, and SHALL use only characters that stock English Gboard can type into the PIN field, except spaces.

#### Scenario: Enable PIN with double confirmation
- **WHEN** no PIN is configured, the user opens **Enable PIN Lock**, enters a valid `12–256` symbol PIN containing uppercase, lowercase, an ASCII digit, and a punctuation or math symbol, taps **Submit**, enters the same PIN again in confirmation, and taps **Submit**
- **THEN** the PIN is saved as a salted hash with its symbol count, the session remains unlocked, **PIN Lock** shows the filled state, and PIN lock becomes active for future launches and locks

#### Scenario: Invalid PIN length or complexity rejected with inline feedback
- **WHEN** the user enters fewer than `12` symbols, more than `256` symbols, a space or a character that stock English Gboard can't type into the PIN field (such as `−`, a Cyrillic letter, or an emoji), or omits any of uppercase letter, lowercase letter, ASCII digit, or punctuation/symbol while choosing a new PIN
- **THEN** **Submit** stays disabled and inline feedback identifies the missing or invalid requirement, and the unsupported characters stay in the field

#### Scenario: Math and currency symbols satisfy complexity requirement
- **WHEN** the user enters a `12+` symbol PIN whose only non-alphanumeric character is a Gboard math or currency symbol (for example `+`, `=`, `$`, `€`, `×`, `÷`, or `√`)
- **THEN** the character is accepted and satisfies the punctuation-or-symbol requirement

#### Scenario: Confirmation mismatch rejected
- **WHEN** the user enters a valid new PIN and confirms with a different PIN
- **THEN** no PIN is saved, an error message is shown, the confirmation field is cleared, and the user may retry confirmation

#### Scenario: No auto-submit on minimum length or keyboard Done
- **WHEN** a `12`-symbol PIN is configured and the user types `12` valid symbols or taps the keyboard **Done** action
- **THEN** verification does not run until the user explicitly taps **Submit** (keyboard **Done** only dismisses the keyboard)

#### Scenario: Change or disable requires current PIN and shares backoff
- **WHEN** the user attempts to change or disable an existing PIN and enters an incorrect current PIN
- **THEN** the operation is rejected, the shared persisted failed-attempt counter increments, and any triggered backoff applies to both settings and the lock screen

#### Scenario: Existing PIN with a symbol that is no longer allowed keeps working
- **WHEN** the configured `12–256` symbol PIN has a character that a new PIN may not use (for example `−`), and the user enters it on the lock screen or while changing or disabling the PIN
- **THEN** the PIN is accepted, because only the length of an existing PIN is checked before it is compared with the stored hash

### Requirement: Visible PIN entry without line breaks
Every PIN input (enter new, confirm new, verify current, and unlock) SHALL always show the typed characters as they are, with no mask and no visibility toggle, and SHALL keep them out of saved state. Line breaks SHALL never get into a PIN input: **Enter** SHALL change nothing, and pasted text SHALL go in without its line breaks.

#### Scenario: PIN is visible at every point of entry
- **WHEN** the user types a PIN while setting a new one, confirming it, entering the current one to change or disable it, or unlocking the app
- **THEN** the field shows every typed character, and no control to hide or show it

#### Scenario: Enter does not add a line break
- **WHEN** the user presses **Enter** in any PIN input, with or without some of the text selected
- **THEN** the text stays as it was and nothing is submitted

#### Scenario: Pasted line breaks are dropped
- **WHEN** the user pastes a PIN that has line breaks inside it or after it while entering or confirming a new PIN
- **THEN** the field shows the pasted text without the line breaks, and the Android clipboard stays as it was

### Requirement: Selective clipboard paste and blocked autofill, drag-and-drop, and copy/cut
The system SHALL leave the Android clipboard untouched and SHALL allow paste only when entering or confirming a new PIN (initial setup or change-PIN). On the lock screen and current-PIN verification screens, paste SHALL be blocked across the context menu, clipboard chips / bulk insertions, content receiver, and hardware shortcuts (`Ctrl+V`, `Shift+Insert`, `KEYCODE_PASTE`). All PIN inputs SHALL block autofill, drag-and-drop, copy, and cut, and hint against personalized keyboard learning.

#### Scenario: Paste works when setting or confirming a new PIN
- **WHEN** the user copies a valid `12–256` symbol PIN to the clipboard and uses press-and-hold **Paste** while entering or confirming a new PIN during initial setup or change-PIN
- **THEN** the pasted text is inserted intact without modifying or clearing the Android clipboard

#### Scenario: Pasting oversized text surfaces validation error instead of silently truncating
- **WHEN** the user pastes a string longer than `256` symbols into the new-PIN field (up to the safety buffer cap)
- **THEN** the field displays a validation error stating the maximum length of `256` symbols rather than silently dropping trailing characters

#### Scenario: Paste is completely blocked on unlock and current-PIN verification
- **WHEN** the user is on the lock screen or verifying the current PIN to change or disable the PIN, and attempts press-and-hold **Paste**, taps a keyboard clipboard-strip chip, drags text onto the field, or presses `Ctrl+V` / `Shift+Insert` / `KEYCODE_PASTE`
- **THEN** no text is inserted, the press-and-hold menu omits **Paste**, and the Android clipboard remains untouched

#### Scenario: Autofill, drag-and-drop, copy, and cut are blocked everywhere
- **WHEN** the user focuses or long-presses any PIN input field (setup, confirm, change, disable, or unlock)
- **THEN** autofill services are not offered, dragging text onto the field inserts nothing, and **Copy**, **Cut**, and **Autofill** actions are unavailable (and hardware `Ctrl+C` / `Ctrl+X` shortcuts are consumed)

#### Scenario: Lock screen never exposes the stored PIN length
- **WHEN** a PIN is configured and the lock screen is displayed
- **THEN** the screen displays only the count of symbols typed in the current attempt and never exposes the stored PIN length

### Requirement: PIN Lock tab empty and filled states
When unset, the **PIN Lock** tab SHALL show `"The app currently doesn't have a locking PIN set up"` and an **Enable PIN Lock** button (Back from setup returns to this state). When set and unlocked, it SHALL show a non-clickable, non-focusable, non-selectable pseudo-input with `•` symbols matching the configured length, supporting text underneath (for example, `"232 symbols"`), and **Change PIN** / **Disable PIN Lock** buttons. Screen readers SHALL announce the count rather than each bullet.

#### Scenario: Empty state shown when no PIN is configured
- **WHEN** no PIN is configured and the user opens the **PIN Lock** tab
- **THEN** the screen shows `"The app currently doesn't have a locking PIN set up"` and an **Enable PIN Lock** button, and does not show a PIN input field until **Enable PIN Lock** is tapped

#### Scenario: Back from initial PIN entry returns to empty state
- **WHEN** the user taps **Enable PIN Lock** from the empty state and presses Back before saving
- **THEN** entered text is cleared and the **PIN Lock** tab returns to the empty state

#### Scenario: Filled state displays matching bullets and count caption
- **WHEN** a `232`-symbol PIN is configured and the unlocked user opens the **PIN Lock** tab
- **THEN** the screen shows a non-clickable outlined pseudo-input wrapping `232` `•` characters, supporting text `"232 symbols"` underneath it, and **Change PIN** and **Disable PIN Lock** buttons (while keeping status and forgotten-PIN warning copy)

#### Scenario: Screen reader announces count instead of bullets
- **WHEN** an accessibility service focuses the filled state pseudo-input for a `232`-symbol PIN
- **THEN** it announces the symbol count (for example `"232 symbols entered"`) rather than reading `"bullet"` `232` times

## REMOVED Requirements

### Requirement: Optional 4–8 digit PIN setup, change, and removal
**Reason**: Replaced by `Optional 12–256 symbol PIN setup, change, and removal`, `Selective clipboard paste and blocked autofill, drag-and-drop, and copy/cut`, and `PIN Lock tab empty and filled states`.
**Migration**: Legacy 4–8 digit PIN records missing `pinLength` are automatically cleared to `Unset` by `PinStore` on read (see `routine-persistence` delta spec); users set a new 12–256 symbol PIN from the **PIN Lock** empty state.
