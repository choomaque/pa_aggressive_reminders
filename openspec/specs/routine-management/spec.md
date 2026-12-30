# routine-management Specification

## Purpose

Makes the Routine List the default start screen with live enable toggles and navigation to Permissions & reliability, and provides a Routine Editor with `-`/`+` cooldown controls, optional sound/vibration toggles, a working `AppUsage` trigger picker, and persisted stub editors for `TimeWindow`, multi-address `LocationGeofence`, and `PhoneUnlock`.

## Requirements

### Requirement: Routine List as default start screen
The system SHALL launch directly to the **Routine List** screen, display an empty state when no Routines exist, list saved Routines with an enable/disable `Switch` and concise summary, provide a `+` action to create a Routine, show a warning banner when any of `OVERLAY`, `USAGE_ACCESS`, `EXACT_ALARMS`, or `NOTIFICATIONS` is missing, and provide navigation to the separate **Permissions & reliability** screen.

#### Scenario: Empty list and missing-permissions banner
- **WHEN** the user opens the app with no saved Routines and `SYSTEM_ALERT_WINDOW` or `PACKAGE_USAGE_STATS` missing
- **THEN** the Routine List empty state and a missing-permissions banner are visible, and tapping the banner or top-bar Permissions button opens the **Permissions & reliability** screen

#### Scenario: Toggling a routine enabled state
- **WHEN** the user flips a Routine's `Switch` on the Routine List
- **THEN** the updated `enabled` state persists to `RoutineStore` and synchronizes `GuardService` immediately

### Requirement: Routine Editor CRUD, cooldown stepper, and alert options
The system SHALL allow creating, editing, and deleting Routines (with confirmation dialog) covering required non-blank `title`, optional `description`, `enabled`, `frequencyPerHour` (`1..60`), a cooldown input flanked by `-` and `+` buttons each stepping by `1` second (clamped `0..60`, default `5`), optional `playSound` and `vibrate` switches, and `comboMode` (`ALL`/`ANY`).

#### Scenario: Cooldown minus and plus stepper
- **WHEN** the user taps `-` or `+` beside the cooldown input field (or types a number)
- **THEN** `-` subtracts `1` down to `0`, `+` adds `1` up to `60`, and typed values clamp/validate to `0..60`

#### Scenario: Optional sound and vibration toggles
- **WHEN** the user toggles **Play sound** or **Vibrate** and saves the Routine
- **THEN** `playSound` and `vibrate` persist independently (both default to `false`)

#### Scenario: Blank title rejected and delete confirmed
- **WHEN** the user clears the title and taps Save, OR taps Delete on an existing Routine
- **THEN** Save is blocked with an inline error, and Delete asks for confirmation before removing the Routine

### Requirement: Working AppUsage trigger with installed-app picker
The system SHALL let users add, edit, and remove `Trigger.AppUsage` triggers by selecting one or more user-launchable installed apps (via a searchable multi-select picker backed by `<queries>` `MAIN`/`LAUNCHER`) and setting a continuous screen-time threshold `thresholdMinutes >= 1`.

#### Scenario: Select multiple apps and threshold
- **WHEN** the user opens the `AppUsage` editor, searches and checks two installed apps, sets `thresholdMinutes = 15`, and saves
- **THEN** the trigger persists both package names and `thresholdMinutes = 15`, and `GuardService` evaluates it live

#### Scenario: At least one app required
- **WHEN** zero apps are selected in the `AppUsage` dialog
- **THEN** saving the trigger is blocked with a validation message

### Requirement: Working TimeWindow trigger editor
The system SHALL let users add, edit, persist, and remove live `Trigger.TimeWindow` triggers with 24-hour `HH:mm` pickers (`+30 min` auto-shift when `start == end`, save guards on equal times or empty days), displaying no stub badge in the Add trigger menu, trigger card, or trigger editor screen, and evaluating them live in `GuardService`.

#### Scenario: TimeWindow 24-hour +30 min auto-shift
- **WHEN** the user sets both start and end times to `09:00` (or `23:45`)
- **THEN** end automatically shifts to `09:30` (or `00:15`) with a brief notice, displayed in `HH:mm` format, and equal times cannot be saved

#### Scenario: TimeWindow has no stub badge
- **WHEN** the user opens the Add trigger menu, views a saved `TimeWindow` card in the Routine Editor, or edits a `TimeWindow` trigger
- **THEN** no "Coming in Slice 4" stub badge is shown

### Requirement: Editable stub editors for multi-address Location and PhoneUnlock
The system SHALL let users add, edit, persist, and remove clearly labeled stub triggers (unbounded multi-address `LocationGeofence` with bulk paste, and `PhoneUnlock` rotating message pool) that remain inactive until their respective later slices.

#### Scenario: Bulk adding hundreds of addresses
- **WHEN** the user pastes 250 newline-separated addresses into the `LocationGeofence` stub editor and saves
- **THEN** all non-blank unique/trimmed entries persist in `RoutineStore` without an arbitrary cap and render in a scrollable/lazy list

#### Scenario: PhoneUnlock rotating messages stub
- **WHEN** the user adds three `(title, description)` messages, selects `SHUFFLED` (or `ROUND_ROBIN`), and saves
- **THEN** the `PhoneUnlock` trigger persists with all messages and the chosen `MessageOrder` marked as coming in Slice 7
