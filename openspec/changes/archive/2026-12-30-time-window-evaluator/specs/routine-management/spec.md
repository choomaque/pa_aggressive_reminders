# Spec Delta

## ADDED Requirements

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

## REMOVED Requirements

### Requirement: Editable stub editors for TimeWindow, multi-address Location, and PhoneUnlock
**Reason**: `Trigger.TimeWindow` is now live in Slice 4 and no longer a stub trigger.
**Migration**: Replaced by `Working TimeWindow trigger editor` and `Editable stub editors for multi-address Location and PhoneUnlock`.
