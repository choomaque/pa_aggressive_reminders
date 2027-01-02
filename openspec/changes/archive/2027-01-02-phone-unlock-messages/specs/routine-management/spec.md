# Spec Delta

## ADDED Requirements

### Requirement: Working PhoneUnlock trigger editor
The system SHALL let users add, edit, persist, and remove live `Trigger.PhoneUnlock` triggers (non-empty message pool, required non-blank message titles, optional descriptions, `ROUND_ROBIN` / `SHUFFLED` order) with no Slice 7 stub badge and at most one `Trigger.PhoneUnlock` per Routine.

#### Scenario: PhoneUnlock has no stub badge
- **WHEN** the user opens the Add trigger menu, views a saved `PhoneUnlock` card in the Routine Editor, or edits a `PhoneUnlock` trigger
- **THEN** no "Coming in Slice 7" stub badge is shown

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

## REMOVED Requirements

### Requirement: Editable stub editor for PhoneUnlock
**Reason**: Replaced by the live `PhoneUnlock` trigger editor with standalone uniqueness enforcement in Slice 7.
**Migration**: Use the live `PhoneUnlock` trigger editor (no stub badge; existing saved `PhoneUnlock` triggers activate immediately on `ACTION_USER_PRESENT`).
