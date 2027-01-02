# routine-persistence Specification

## Purpose

Defines the local v1 domain model and durable on-device storage for routines, triggers, combination modes, and ephemeral runtime evaluation state, without relying on SQL or cloud backup.

## Requirements

### Requirement: Routine and trigger data model
The system SHALL define `@Serializable` models for `Routine` (`cooldownSeconds = 5`, `playSound = false`, `vibrate = false`), `ComboMode`, sealed `Trigger` (`TimeWindow`, `LocationGeofence` with `locations: List<LocationEntry>` and `radiusMeters`, `AppUsage`, `PhoneUnlock`), `LocationIssue` (`NOT_FOUND`, `OFFLINE`, `INVALID_LINK`), `PinRecord`, and `RuntimeState` (`insideGeofenceKeys` and `insideGeofenceTriggerIds`, defaulting empty).

#### Scenario: Round-trip serialization of all trigger types
- **WHEN** a list containing Routines with `TimeWindow`, multi-entry `LocationGeofence` (including hundreds of `LocationEntry` items), `AppUsage`, `PhoneUnlock` (`ROUND_ROBIN` / `SHUFFLED`), and `playSound`/`vibrate` enabled is serialized to JSON and deserialized back
- **THEN** every field, trigger subtype, `ComboMode`, message order, location entry, and day-of-week value is preserved identically

#### Scenario: Default values for missing Routine fields
- **WHEN** a stored `Routine` JSON object omits optional fields including `cooldownSeconds`, `playSound`, and `vibrate`
- **THEN** deserialization succeeds and assigns `cooldownSeconds = 5`, `playSound = false`, `vibrate = false`, along with the other field defaults

#### Scenario: Default values for missing LocationEntry and RuntimeState fields
- **WHEN** stored JSON omits `LocationEntry.lookupIssue` or `RuntimeState.insideGeofenceKeys`
- **THEN** deserialization succeeds with `lookupIssue = null` and `insideGeofenceKeys = emptySet()`

#### Scenario: Default values for empty store
- **WHEN** the app reads routines or runtime state before anything has been saved
- **THEN** `RoutineStore` emits an empty routine list and `RuntimeStateStore` emits an empty runtime state without throwing

### Requirement: PhoneUnlock runtime state fields
The system SHALL define `@Serializable` `UnlockMessageCursor` (`nextIndex = 0`, `remainingBag = emptyList()`, `lastIndex = null`) and extend `RuntimeState` with default-backed `pendingUnlockRoutineIds` (`emptySet()`) and `unlockMessageCursors` (`emptyMap()`).

#### Scenario: Round-trip serialization of RuntimeState with PhoneUnlock fields
- **WHEN** a `RuntimeState` containing `pendingUnlockRoutineIds` and `unlockMessageCursors` (`UnlockMessageCursor` with `nextIndex`, `remainingBag`, and `lastIndex`) is serialized to JSON and deserialized back
- **THEN** every field is preserved identically

#### Scenario: Default values for missing PhoneUnlock RuntimeState fields
- **WHEN** stored `RuntimeState` JSON omits `pendingUnlockRoutineIds` or `unlockMessageCursors`
- **THEN** deserialization succeeds with `pendingUnlockRoutineIds = emptySet()` and `unlockMessageCursors = emptyMap()`

### Requirement: Separate DataStore persistence for definitions and runtime state
The system SHALL store routine definitions (`routines`), mutable runtime evaluation state (`runtime_state`), PIN credentials/backoff (`pin_prefs`), and interrupted editor drafts (`draft_routine`) in four separate Preferences DataStore files so background writes never clobber edits, drafts never activate reminders, and PIN corruption never resets silently.

#### Scenario: Routine edits persist across process restarts
- **WHEN** a routine list is saved through `RoutineStore` and the app process is restarted
- **THEN** reading `RoutineStore` returns the saved routines

#### Scenario: Corrupt JSON fallback
- **WHEN** stored JSON in `routines`, `runtime_state`, or `draft_routine` cannot be deserialized
- **THEN** the store fails safely by returning an empty default value (`emptyList()`, `RuntimeState()`, or `null`) rather than crashing on startup (and logs the parse error), whereas `pin_prefs` fails closed

### Requirement: Cloud backup disabled
The system SHALL disable Android Auto Backup and cloud data transfer for app storage in `AndroidManifest.xml` (`android:allowBackup="false"`), keeping all routine and future PIN metadata strictly on-device.

#### Scenario: Manifest backup configuration
- **WHEN** the merged manifest is inspected
- **THEN** `application` declares `android:allowBackup="false"`

### Requirement: Fail-closed PIN storage
The system SHALL persist the PIN record in its own `pin_prefs` Preferences DataStore file separate from routines, runtime state, and drafts, and SHALL distinguish an unset PIN from a corrupted file or unreadable record so corruption fails closed rather than defaulting to unset.

#### Scenario: Corrupt PIN file sentinel survives recovery
- **WHEN** the `pin_prefs` DataStore file triggers corruption recovery
- **THEN** a corruption marker is persisted instead of empty preferences, and reading PIN state reports a corrupt state rather than unset

#### Scenario: Invalid PIN record JSON fails closed
- **WHEN** stored PIN JSON cannot be parsed or fails basic field validation (blank salt/hash, non-positive iterations, or negative failed attempts)
- **THEN** the error is logged and reading PIN state reports a corrupt state rather than unset

### Requirement: Isolated draft routine storage
The system SHALL persist an interrupted routine editor draft (routine data, raw frequency/cooldown input text, new-vs-existing flag, and pinned flag) in its own `draft_routine` Preferences DataStore file, isolated from saved routines and runtime evaluation state.

#### Scenario: Draft persists across process restart without activating reminders
- **WHEN** a draft is saved to `draft_routine` and the app process restarts
- **THEN** reading `draft_routine` restores the full draft (including `LocationEntry` items) while `RoutineStore` and background scheduling remain unaffected

#### Scenario: Corrupt draft JSON falls back safely
- **WHEN** stored draft JSON cannot be deserialized
- **THEN** the error is logged and `draft_routine` emits `null` without crashing
