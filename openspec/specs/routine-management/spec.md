# routine-management Specification

## Purpose

Makes the Routine List the default start screen with live enable toggles and navigation to Permissions & reliability, and provides a Routine Editor with `-`/`+` cooldown controls, optional sound/vibration toggles, a working `AppUsage` trigger picker, and persisted stub editors for `TimeWindow`, multi-address `LocationGeofence`, and `PhoneUnlock`.

## Requirements

### Requirement: Routine List as default start screen
The system SHALL launch to **Routine List**, show an empty state when no Routines exist, list saved Routines with an enable `Switch` and summary, offer `+` to add a Routine, link to **Permissions & reliability**, and warn when `OVERLAY`, `USAGE_ACCESS`, `EXACT_ALARMS`, or `NOTIFICATIONS` is missing (plus `FINE_LOCATION`/`BACKGROUND_LOCATION` only if an enabled Routine uses `LocationGeofence`).

#### Scenario: Empty list and missing-permissions banner
- **WHEN** the user opens the app with no saved Routines and `SYSTEM_ALERT_WINDOW` or `PACKAGE_USAGE_STATS` missing
- **THEN** the Routine List empty state and a missing-permissions banner are visible, and tapping the banner or top-bar Permissions button opens the **Permissions & reliability** screen

#### Scenario: Location permissions banner shown only when needed
- **WHEN** `FINE_LOCATION` or `BACKGROUND_LOCATION` is missing
- **THEN** the banner omits location permissions when no enabled Routine has a `LocationGeofence` trigger, and includes them once at least one enabled Routine has a `LocationGeofence` trigger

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

### Requirement: Working LocationGeofence trigger editor
The system SHALL let users add, edit, persist, and remove live `Trigger.LocationGeofence` triggers with no Slice 5 stub badge, unbounded multi-line paste, non-blocking save, per-row resolution status (**Ready** with coordinates and tap-to-open canonical Maps link, **Looking up…**, or **Couldn't find / Needs internet / Unsupported link**), live progress counter, **Retry failed** action, and an indoor-accuracy hint when `radiusMeters < 100`.

#### Scenario: Bulk adding hundreds of addresses without blocking save
- **WHEN** the user pastes 250 newline-separated entries into the `LocationGeofence` editor and saves immediately
- **THEN** all non-blank unique/trimmed entries persist in `RoutineStore` without an arbitrary cap, render in a scrollable/lazy list with live lookup counts, and keep resolving in the background after save

#### Scenario: LocationGeofence has no stub badge
- **WHEN** the user opens the Add trigger menu, views a saved `LocationGeofence` card, or edits a `LocationGeofence` trigger
- **THEN** no "Coming in Slice 5" stub badge is shown

#### Scenario: Failed entries remain visible with retry and remove
- **WHEN** an entry cannot be found or the device is offline during lookup
- **THEN** the row stays in the list showing its issue label and can be retried via **Retry failed** or removed individually

#### Scenario: Sub-100m radius displays advisory hint without blocking
- **WHEN** the user enters a radius under `100` meters (within `1..100_000`)
- **THEN** a hint notes that radii under 100 m may be unreliable indoors, and saving remains allowed

### Requirement: Editable stub editor for PhoneUnlock
The system SHALL let users add, edit, persist, and remove clearly labeled `PhoneUnlock` stub triggers (rotating message pool) that remain inactive until Slice 7.

#### Scenario: PhoneUnlock rotating messages stub
- **WHEN** the user adds three `(title, description)` messages, selects `SHUFFLED` (or `ROUND_ROBIN`), and saves
- **THEN** the `PhoneUnlock` trigger persists with all messages and the chosen `MessageOrder` marked as coming in Slice 7
