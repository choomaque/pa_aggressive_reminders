# Spec Delta

## ADDED Requirements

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

## MODIFIED Requirements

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

## REMOVED Requirements

### Requirement: Editable stub editors for multi-address Location and PhoneUnlock
**Reason**: `Trigger.LocationGeofence` is now live in Slice 5 and no longer a stub trigger.
**Migration**: Replaced by `Working LocationGeofence trigger editor` and `Editable stub editor for PhoneUnlock`.
