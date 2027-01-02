# routine-management Specification

## Purpose

Makes the Routine List the default start screen with live enable toggles and navigation to Permissions & reliability, and provides a Routine Editor with `-`/`+` cooldown controls, optional sound/vibration toggles, and working trigger editors for `AppUsage`, `TimeWindow`, multi-address `LocationGeofence`, and rotating-message `PhoneUnlock`.

## Requirements

### Requirement: Routine List as default start screen
The system SHALL launch to the **Tasks** tab (**Routine List**), show empty state only with no Routines or draft, pin any draft card at top, list Routines with enable `Switch` and summary, offer `+` above the bottom bar, and warn (linking to **Permissions**) if `OVERLAY`, `USAGE_ACCESS`, `EXACT_ALARMS`, or `NOTIFICATIONS` is missing (plus `FINE_LOCATION`/`BACKGROUND_LOCATION` only if an enabled Routine uses `LocationGeofence`).

#### Scenario: Empty list and missing-permissions banner
- **WHEN** the user opens the app with no saved Routines, no draft, and `SYSTEM_ALERT_WINDOW` or `PACKAGE_USAGE_STATS` missing
- **THEN** the Routine List empty state and a missing-permissions banner are visible, and tapping the banner or the **Permissions** bottom tab opens the **Permissions & reliability** screen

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
The system SHALL let users add, edit, persist, and remove live `Trigger.TimeWindow` triggers with 24-hour `HH:mm` pickers (`+30 min` auto-shift when `start == end`, save guards on equal times or empty days), evaluating them live in `GuardService`.

#### Scenario: TimeWindow 24-hour +30 min auto-shift
- **WHEN** the user sets both start and end times to `09:00` (or `23:45`)
- **THEN** end automatically shifts to `09:30` (or `00:15`) with a brief notice, displayed in `HH:mm` format, and equal times cannot be saved

### Requirement: Working LocationGeofence trigger editor
The system SHALL let users add, edit, persist, and remove live `Trigger.LocationGeofence` triggers with unbounded multi-line paste, non-blocking save, per-row resolution status (**Ready** with coordinates and tap-to-open canonical Maps link, **Looking up…**, or **Couldn't find / Needs internet / Unsupported link**), live progress counter, **Retry failed** action, and an indoor-accuracy hint when `radiusMeters < 100`.

#### Scenario: Bulk adding hundreds of addresses without blocking save
- **WHEN** the user pastes 250 newline-separated entries into the `LocationGeofence` editor and saves immediately
- **THEN** all non-blank unique/trimmed entries persist in `RoutineStore` without an arbitrary cap, render in a scrollable/lazy list with live lookup counts, and keep resolving in the background after save

#### Scenario: Failed entries remain visible with retry and remove
- **WHEN** an entry cannot be found or the device is offline during lookup
- **THEN** the row stays in the list showing its issue label and can be retried via **Retry failed** or removed individually

#### Scenario: Sub-100m radius displays advisory hint without blocking
- **WHEN** the user enters a radius under `100` meters (within `1..100_000`)
- **THEN** a hint notes that radii under 100 m may be unreliable indoors, and saving remains allowed

### Requirement: Working PhoneUnlock trigger editor
The system SHALL let users add, edit, persist, and remove live `Trigger.PhoneUnlock` triggers (non-empty message pool, required non-blank message titles, optional descriptions, `ROUND_ROBIN` / `SHUFFLED` order), with at most one `Trigger.PhoneUnlock` per Routine.

#### Scenario: PhoneUnlock rotating messages persist
- **WHEN** the user adds three `(title, description)` messages, selects `SHUFFLED` (or `ROUND_ROBIN`), and saves
- **THEN** the `PhoneUnlock` trigger persists with all messages and the chosen `MessageOrder`

#### Scenario: At most one PhoneUnlock trigger per routine
- **WHEN** a Routine already contains a `Trigger.PhoneUnlock` trigger and the user opens **Add trigger**
- **THEN** **Phone unlock** is omitted from the menu (and validation rejects duplicate `PhoneUnlock` triggers if somehow present)

### Requirement: Standalone PhoneUnlock uniqueness across routines
Across all saved Routines (enabled or disabled), the system SHALL allow at most one standalone `PhoneUnlock` Routine (no other trigger types); when one exists, every other Routine containing `PhoneUnlock` SHALL combine it with another trigger using `ComboMode.ALL`.

#### Scenario: Second standalone PhoneUnlock routine rejected
- **WHEN** any saved Routine (enabled or disabled) already uses `PhoneUnlock` as its sole trigger type, and the user tries to save another Routine with only `PhoneUnlock`
- **THEN** saving is blocked with an inline error explaining that only one standalone `PhoneUnlock` routine is allowed

#### Scenario: Secondary PhoneUnlock routine requires ComboMode.ALL
- **WHEN** any saved Routine uses `PhoneUnlock` alone, and the user saves another Routine combining `PhoneUnlock` with `TimeWindow` (or `LocationGeofence` / `AppUsage`)
- **THEN** saving succeeds with `ComboMode.ALL` and is blocked with an inline error under `ComboMode.ANY`

#### Scenario: Symmetric rejection when an ANY PhoneUnlock routine already exists
- **WHEN** a saved Routine already combines `PhoneUnlock` with another trigger using `ComboMode.ANY`, and the user tries to save a standalone `PhoneUnlock` Routine
- **THEN** saving is blocked with an inline error instructing them to change that Routine to `ComboMode.ALL` or remove `PhoneUnlock` there first

#### Scenario: Editing existing standalone PhoneUnlock routine succeeds
- **WHEN** the user edits the existing standalone `PhoneUnlock` Routine (changing messages, order, title, or enabled state) and saves
- **THEN** saving succeeds without triggering the uniqueness error

### Requirement: Three-tab bottom navigation shell
The system SHALL provide a persistent horizontal bottom navigation bar with three top-level tabs — **Tasks**, **PIN Lock**, and **Permissions** — across top-level screens, and SHALL hide the bottom navigation bar inside the routine editor, trigger editors, and lock/corrupt screens.

#### Scenario: Switching between top-level tabs
- **WHEN** the app is unlocked and the user taps **Tasks**, **PIN Lock**, or **Permissions** in the bottom navigation bar
- **THEN** the corresponding top-level screen opens with no stacked duplicate bottom bar and system gesture/navigation bar insets applied once

#### Scenario: Bottom bar hidden in editor and while locked
- **WHEN** the user opens the routine editor or the app locks behind the PIN screen
- **THEN** the bottom navigation bar is not shown

### Requirement: Pinned draft card when editing is interrupted
When unsaved dirty edits exist in the routine editor (including un-added text in the `LocationGeofence` paste box) and auto-lock engages or the app process restarts, the system SHALL persist a single draft isolated from saved routines and pin a **Draft** card at the top of the **Tasks** list. Existing saved routines SHALL remain active and unchanged until the draft is explicitly saved.

#### Scenario: Auto-lock while pasting locations pins a draft
- **WHEN** the user edits a routine, opens its `LocationGeofence` trigger, pastes a Google Maps URL without tapping **Add**, and screen-off or the `120s` timeout locks the app
- **THEN** after unlocking, the user lands on **Tasks** with a **Draft** card pinned at the top; tapping it restores the edits including the pasted URL

#### Scenario: Editing an existing routine leaves the saved copy untouched
- **WHEN** the user modifies an enabled saved routine and auto-lock interrupts editing
- **THEN** the saved routine continues firing with its previously saved settings and remains listed below the pinned **Draft** card until the user saves or discards the draft

#### Scenario: Saving, deleting, or backing out clears the draft
- **WHEN** the user taps **Save**, confirms **Delete**, navigates **Back** out of the routine editor, or taps **Discard** on the pinned **Draft** card
- **THEN** the stored draft is cleared and the pinned card is removed

#### Scenario: Unmodified routine creates no draft
- **WHEN** the user opens a routine in the editor, makes no changes, and auto-lock engages
- **THEN** no **Draft** card is pinned after unlocking

#### Scenario: Empty list with pinned draft hides empty prompt
- **WHEN** zero saved routines exist and a pinned **Draft** card is present
- **THEN** the **Draft** card is visible at the top of **Tasks** without showing the "No routines yet" empty state
