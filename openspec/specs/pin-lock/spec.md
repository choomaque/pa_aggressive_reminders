# pin-lock Specification

## Purpose

Protects the app's UI, saved routines, locations, and permission settings with an optional full-app 4–8 digit PIN lock, brute-force backoff, fail-closed credential storage, and window capture blocking while leaving background reminder overlays running uninterrupted.

## Requirements

### Requirement: Optional 4–8 digit PIN setup, change, and removal
The system SHALL allow users to enable, change, and disable a 4–8 ASCII digit PIN using a custom in-app dial pad with an explicit **Submit** control (never auto-submitting on length), double-confirmation when setting a new PIN, and current-PIN verification before changing or disabling an existing PIN. The dial pad SHALL display only the count of digits entered so far and SHALL NOT expose the stored PIN length or pass entered digits through the system soft keyboard.

#### Scenario: Enable PIN with double confirmation
- **WHEN** no PIN is configured, the user enters `482913`, taps **Submit**, re-enters `482913`, and taps **Submit**
- **THEN** the PIN is saved as a salted hash, the session remains unlocked, and PIN lock becomes active for future launches and locks

#### Scenario: Confirmation mismatch rejected
- **WHEN** the user enters `482913` and confirms with `482914`
- **THEN** no PIN is saved, an error message is shown, and the user may retry confirmation

#### Scenario: No auto-submit on minimum length
- **WHEN** a 4-digit PIN is configured and the user taps 4 digits on the lock screen
- **THEN** verification does not run until the user explicitly taps **Submit**

#### Scenario: Invalid PIN lengths rejected
- **WHEN** the user enters fewer than 4 digits (or attempts to enter more than 8 digits)
- **THEN** **Submit** stays disabled below 4 digits and input is capped at 8 digits

#### Scenario: Change or disable requires current PIN and shares backoff
- **WHEN** the user attempts to change or disable an existing PIN and enters an incorrect current PIN
- **THEN** the operation is rejected, the shared persisted failed-attempt counter increments, and any triggered backoff applies to both settings and the lock screen

### Requirement: Full-app locking with unblocked background overlays
When a PIN is configured, the system SHALL lock the entire app UI (including **Tasks**, **PIN Lock**, **Permissions**, and the routine editor) on cold launch, immediately when the screen turns off, and after `120` seconds in the background. On cold launch, the system SHALL NOT render protected app content before checking whether a PIN is configured. Background reminder evaluation, alarms, geofencing, and nag overlays SHALL continue running even while the UI is locked.

#### Scenario: Cold launch shows no protected content flash
- **WHEN** a PIN is configured and the app starts from a killed process
- **THEN** a blank gate is shown until the PIN state finishes loading, followed immediately by the PIN lock screen without flashing routine titles

#### Scenario: Background timeout allows 120 seconds for copy-paste
- **WHEN** a PIN is configured and the user switches to another app for `60` seconds to copy a location link or address, then returns
- **THEN** the app remains unlocked; if the user returns after `120` seconds or more, the PIN lock screen is shown

#### Scenario: Screen-off locks immediately even with zero enabled routines
- **WHEN** a PIN is configured, zero routines are enabled, and the user turns the screen off and back on within `120` seconds
- **THEN** the app is locked upon return

#### Scenario: Configuration change does not lock the app
- **WHEN** the user rotates the device between portrait and landscape while unlocked
- **THEN** the session stays unlocked and the dial pad remains accessible when locked

#### Scenario: Overlays continue while app UI is locked
- **WHEN** a routine becomes due while the app UI is locked behind the PIN screen
- **THEN** the reminder overlay still displays and dismisses normally without requiring PIN entry

#### Scenario: Lock screen semantics exclude protected screens
- **WHEN** the PIN lock screen is active
- **THEN** protected app screens are removed from the active UI tree rather than merely covered visually, so screen readers and accessibility queries cannot read routine content

#### Scenario: Back press on lock screen exits cleanly
- **WHEN** the user presses Back on the PIN lock screen
- **THEN** the app exits or backgrounds cleanly without bypassing the lock gate

### Requirement: Persisted salted hashing and exponential backoff
The system SHALL store the PIN as a salted `PBKDF2WithHmacSHA256` hash (`600_000` iterations, 16-byte random salt, constant-time compare) alongside persisted failed attempts and lockout timestamp. Attempts `1..4` have no wait; attempt `5` waits `30s`, doubling per failure up to `15 min` (clamped against backward clock jumps), and concurrent duplicate submissions SHALL be rejected.

#### Scenario: Exponential backoff schedule persists across restarts
- **WHEN** the user enters the wrong PIN `5` times, kills and relaunches the app, waits out the `30s` countdown, and enters a wrong PIN a `6th` time
- **THEN** the `30s` lockout resumes across the process restart and the `6th` failure triggers a `60s` lockout (doubling `120s`, `240s`, `480s`, capped at `900s`)

#### Scenario: Successful unlock resets backoff
- **WHEN** the user enters the correct PIN after `4` failed attempts (or after a lockout expires)
- **THEN** failed attempts reset to `0` and the lockout timestamp resets to `0`

#### Scenario: Backward clock jump cannot lock indefinitely
- **WHEN** the stored lockout timestamp is more than `15` minutes ahead of the current system clock
- **THEN** the displayed and enforced remaining wait is clamped to at most `15` minutes

#### Scenario: Rapid Submit taps cannot double-count attempts
- **WHEN** the user taps **Submit** while PIN verification is still running
- **THEN** the extra tap is ignored and **Submit** remains disabled until verification completes

### Requirement: Fail-closed handling for unreadable PIN data
The system SHALL fail closed whenever stored PIN data or its backing store is corrupted or unreadable, keeping the app locked and displaying a recovery notice explaining that app storage must be cleared in Android Settings to reset (with no unlock or reset bypass inside the app).

#### Scenario: Corrupt PIN record blocks app entry
- **WHEN** stored PIN JSON is malformed, fails validation, or its DataStore file triggers corruption recovery
- **THEN** the app does not treat the PIN as unset, blocks access to all app screens, keeps screen-capture protection enabled, and instructs the user to clear app storage in Android Settings

### Requirement: Whole-app screen-capture protection (Option A)
The system SHALL apply `FLAG_SECURE` to the main activity window whenever PIN state is still loading, a PIN is configured, stored PIN data is corrupt, or the user is viewing the **PIN Lock** tab (including initial setup before a PIN is saved), blocking device screenshots, Recents previews, non-secure display casting, and Android 17 Content Capture. When no PIN is configured and the user is on **Tasks** or **Permissions**, `FLAG_SECURE` SHALL be cleared so screenshots work normally.

#### Scenario: Capture allowed without PIN outside PIN Lock tab
- **WHEN** no PIN is configured and the user views **Tasks**, the routine editor, or **Permissions**
- **THEN** `FLAG_SECURE` is not set and device screenshots succeed

#### Scenario: Capture blocked on PIN Lock tab before setup
- **WHEN** no PIN is configured and the user switches to the **PIN Lock** tab
- **THEN** `FLAG_SECURE` is applied immediately before typing a new PIN

#### Scenario: Capture blocked everywhere while PIN is configured
- **WHEN** a PIN is configured (locked or unlocked)
- **THEN** `FLAG_SECURE` remains set across **Tasks**, **PIN Lock**, **Permissions**, the routine editor, and the lock screen, hiding Recents previews and disabling Content Capture

#### Scenario: Capture re-enabled after disabling PIN
- **WHEN** the user disables the PIN using the current PIN and returns to **Tasks**
- **THEN** `FLAG_SECURE` is cleared and screenshots work again
