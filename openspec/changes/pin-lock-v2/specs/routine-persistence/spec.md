# Spec Delta

## ADDED Requirements

### Requirement: PinRecord symbol count persistence
The system SHALL store a non-nullable `pinLength: Int` field on `PinRecord` matching the number of symbols in the configured PIN so the unlocked **PIN Lock** settings screen can display the bullet pseudo-input and symbol count caption without storing the PIN plaintext.

#### Scenario: Round-trip serialization includes pinLength
- **WHEN** a `PinRecord` with `pinLength = 232` is serialized to JSON and deserialized back
- **THEN** `pinLength` and all other fields are preserved identically

## MODIFIED Requirements

### Requirement: Fail-closed PIN storage
The system SHALL store the PIN record in its own `pin_prefs` DataStore and fail closed on file corruption or unreadable records instead of defaulting to unset. Valid pre-v2 `PinRecord` JSON objects containing only legacy keys and omitting `"pinLength"` (with no corruption sentinel set) SHALL be atomically removed and reported as unset.

#### Scenario: Corrupt PIN file sentinel survives recovery
- **WHEN** the `pin_prefs` DataStore file triggers corruption recovery
- **THEN** a corruption marker is persisted instead of empty preferences, and reading PIN state reports a corrupt state rather than unset

#### Scenario: Invalid PIN record JSON fails closed
- **WHEN** stored PIN JSON cannot be parsed, contains unknown fields without `"pinLength"`, or fails field validation (explicit `null` or out-of-range `pinLength` outside `12..256`, blank salt/hash, non-positive iterations, or negative failed attempts)
- **THEN** the error is logged without quoting the hash or salt and reading PIN state reports a corrupt state rather than unset

#### Scenario: Valid legacy PIN record without pinLength is auto-cleared to unset
- **WHEN** no corruption sentinel is set and `pin_prefs` contains a valid pre-v2 `PinRecord` JSON object with only legacy keys (`saltBase64`, `hashBase64`, `iterations`, and optional `failedAttempts` / `lockedUntilEpochMillis`) and no `"pinLength"` key
- **THEN** the stored legacy record is atomically removed (only if unchanged and no corruption sentinel is present) and reading PIN state reports unset without logging hash or salt content

#### Scenario: Corruption sentinel still overrides legacy PIN record
- **WHEN** the corruption sentinel flag is set alongside a legacy `PinRecord` JSON object missing `"pinLength"`
- **THEN** reading PIN state reports a corrupt state and does not clear or treat the store as unset
