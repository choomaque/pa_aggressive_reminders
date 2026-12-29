# Spec Delta

## MODIFIED Requirements

### Requirement: Routine and trigger data model
The system SHALL define `@Serializable` models for `Routine` (including `cooldownSeconds: Int = 5`, `playSound: Boolean = false`, `vibrate: Boolean = false`), `ComboMode` (`ALL`, `ANY`), a sealed `Trigger` hierarchy (`TimeWindow`, multi-address `LocationGeofence` holding `locations: List<LocationEntry>` and `radiusMeters: Float`, `AppUsage`, and `PhoneUnlock` holding `messages: List<NagMessage>` and `order: MessageOrder`), `PinRecord`, and `RuntimeState`.

#### Scenario: Round-trip serialization of all trigger types
- **WHEN** a list containing Routines with `TimeWindow`, multi-entry `LocationGeofence` (including hundreds of `LocationEntry` items), `AppUsage`, `PhoneUnlock` (`ROUND_ROBIN` / `SHUFFLED`), and `playSound`/`vibrate` enabled is serialized to JSON and deserialized back
- **THEN** every field, trigger subtype, `ComboMode`, message order, location entry, and day-of-week value is preserved identically

#### Scenario: Default values for missing Routine fields
- **WHEN** a stored `Routine` JSON object omits optional fields including `cooldownSeconds`, `playSound`, and `vibrate`
- **THEN** deserialization succeeds and assigns `cooldownSeconds = 5`, `playSound = false`, `vibrate = false`, along with the other field defaults

#### Scenario: Default values for empty store
- **WHEN** the app reads routines or runtime state before anything has been saved
- **THEN** `RoutineStore` emits an empty routine list and `RuntimeStateStore` emits an empty runtime state without throwing
