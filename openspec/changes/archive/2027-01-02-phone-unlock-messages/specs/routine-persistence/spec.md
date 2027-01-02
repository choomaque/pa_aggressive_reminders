# Spec Delta

## ADDED Requirements

### Requirement: PhoneUnlock runtime state fields
The system SHALL define `@Serializable` `UnlockMessageCursor` (`nextIndex = 0`, `remainingBag = emptyList()`, `lastIndex = null`) and extend `RuntimeState` with default-backed `pendingUnlockRoutineIds` (`emptySet()`) and `unlockMessageCursors` (`emptyMap()`).

#### Scenario: Round-trip serialization of RuntimeState with PhoneUnlock fields
- **WHEN** a `RuntimeState` containing `pendingUnlockRoutineIds` and `unlockMessageCursors` (`UnlockMessageCursor` with `nextIndex`, `remainingBag`, and `lastIndex`) is serialized to JSON and deserialized back
- **THEN** every field is preserved identically

#### Scenario: Default values for missing PhoneUnlock RuntimeState fields
- **WHEN** stored `RuntimeState` JSON omits `pendingUnlockRoutineIds` or `unlockMessageCursors`
- **THEN** deserialization succeeds with `pendingUnlockRoutineIds = emptySet()` and `unlockMessageCursors = emptyMap()`
