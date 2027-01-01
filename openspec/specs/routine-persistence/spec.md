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

### Requirement: Separate DataStore persistence for definitions and runtime state
The system SHALL store routine definitions in one Preferences DataStore file and mutable runtime evaluation state in a separate Preferences DataStore file so background writes never clobber routine edits.

#### Scenario: Routine edits persist across process restarts
- **WHEN** a routine list is saved through `RoutineStore` and the app process is restarted
- **THEN** reading `RoutineStore` returns the saved routines

#### Scenario: Corrupt JSON fallback
- **WHEN** stored JSON cannot be deserialized
- **THEN** the store fails safely by returning an empty default value rather than crashing on startup (and logs the parse error)

### Requirement: Cloud backup disabled
The system SHALL disable Android Auto Backup and cloud data transfer for app storage in `AndroidManifest.xml` (`android:allowBackup="false"`), keeping all routine and future PIN metadata strictly on-device.

#### Scenario: Manifest backup configuration
- **WHEN** the merged manifest is inspected
- **THEN** `application` declares `android:allowBackup="false"`
