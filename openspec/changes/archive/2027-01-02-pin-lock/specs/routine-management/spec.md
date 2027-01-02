# Spec Delta

## ADDED Requirements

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

## MODIFIED Requirements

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
