# routine-persistence Specification

## Purpose

Defines the local v1 domain model and durable on-device storage for routines, triggers, combination modes, and ephemeral runtime evaluation state, without relying on SQL or cloud backup.

## Requirements

### Requirement: Routine and trigger data model
The system SHALL define `@Serializable` v1 models for `Routine` (including default-backed `cooldownSeconds: Int = 5`, valid range `0..60`), `ComboMode` (`ALL`, `ANY`), a sealed `Trigger` hierarchy (`TimeWindow`, `LocationGeofence`, `AppUsage`), `PinRecord`, and `RuntimeState` matching the fields specified in `design.md`.

#### Scenario: Round-trip serialization of all trigger types
- **WHEN** a list containing routines with `TimeWindow`, `LocationGeofence`, `AppUsage` triggers, and a non-default `cooldownSeconds` value is serialized to JSON and deserialized back
- **THEN** every field (including `cooldownSeconds`), trigger subtype, `ComboMode`, and day-of-week value is preserved identically

#### Scenario: Default values for missing Routine fields
- **WHEN** a stored `Routine` JSON object omits optional fields including `cooldownSeconds`
- **THEN** deserialization succeeds and assigns `cooldownSeconds = 5` along with the other field defaults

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
