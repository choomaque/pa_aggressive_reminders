# Spec Delta

## ADDED Requirements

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

## MODIFIED Requirements

### Requirement: Separate DataStore persistence for definitions and runtime state
The system SHALL store routine definitions (`routines`), mutable runtime evaluation state (`runtime_state`), PIN credentials/backoff (`pin_prefs`), and interrupted editor drafts (`draft_routine`) in four separate Preferences DataStore files so background writes never clobber edits, drafts never activate reminders, and PIN corruption never resets silently.

#### Scenario: Routine edits persist across process restarts
- **WHEN** a routine list is saved through `RoutineStore` and the app process is restarted
- **THEN** reading `RoutineStore` returns the saved routines

#### Scenario: Corrupt JSON fallback
- **WHEN** stored JSON in `routines`, `runtime_state`, or `draft_routine` cannot be deserialized
- **THEN** the store fails safely by returning an empty default value (`emptyList()`, `RuntimeState()`, or `null`) rather than crashing on startup (and logs the parse error), whereas `pin_prefs` fails closed
