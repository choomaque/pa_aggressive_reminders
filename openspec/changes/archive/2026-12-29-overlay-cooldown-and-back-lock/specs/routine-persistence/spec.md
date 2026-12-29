# Spec Delta

## MODIFIED Requirements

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
