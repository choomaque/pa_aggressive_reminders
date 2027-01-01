# Spec Delta

## ADDED Requirements

### Requirement: Location input parsing and background resolution
The system SHALL parse raw coordinates, full Google Maps URLs (exact pin `!3d`/`!4d` first, then `@lat,lng`, `?q=`, `?ll=`, `geo:`), short Google Maps links (`maps.app.goo.gl`, `goo.gl/maps` via HTTPS redirect headers on Google hosts using `INTERNET`), and street addresses (via `Geocoder`) into cached `(latitude, longitude)` on `LocationEntry`, recording `LocationIssue` on failure and resolving pending entries sequentially in the background.

#### Scenario: Plain coordinates and full Google Maps URLs parse offline
- **WHEN** the user pastes `"38.3452, -0.4815"`, a `/place/Estanco+Centro/@38.34,-0.48,17z/...!3d38.3452!4d-0.4815` URL, a `?q=38.3452,-0.4815` URL, or a `geo:38.3452,-0.4815` URI
- **THEN** `LocationParser` extracts `38.3452, -0.4815` offline (preferring `!3d`/`!4d` over `@`), validates `-90..90` / `-180..180`, extracts an optional friendly label from `/place/<Name>/`, and builds canonical Maps link `https://www.google.com/maps/search/?api=1&query=38.3452,-0.4815`

#### Scenario: Short Google Maps link expands via allowlisted HTTPS redirect
- **WHEN** the user pastes `https://maps.app.goo.gl/...` or `https://goo.gl/maps/...`
- **THEN** `LocationResolver` reads the redirect `Location` header only on allowlisted HTTPS Google Maps hosts with a short timeout (falling back to `Geocoder` if the expanded URL holds only a text query), caches `(latitude, longitude)` on success, and sets `lookupIssue = OFFLINE` when unreachable or `INVALID_LINK` on disallowed/unparseable targets

#### Scenario: Out-of-range coordinates rejected
- **WHEN** input contains coordinates outside `-90..90` or `-180..180`
- **THEN** `LocationParser` does not accept them as valid coordinates

#### Scenario: Batch resolution paces lookups and persists after save
- **WHEN** 250 street addresses are pasted and the user saves immediately
- **THEN** all entries persist immediately, unresolved entries resolve sequentially in the background with pacing (~200 ms), resolved coordinates cache permanently onto `LocationEntry`, failed lookups record `NOT_FOUND` or `OFFLINE`, and concurrent edits are not clobbered

### Requirement: Closest-90 geofence selection and outer re-center bubble
The system SHALL select at most `90` nearest resolved locations across all enabled `Trigger.LocationGeofence` triggers (sorted by distance to circle edge using Haversine distance) and, only when more than `90` exist, add `1` single outer `"recenter"` bubble centered on the user with radius equal to half the distance to location `#91`, clamped to `500 m .. 50 km`.

#### Scenario: Ninety or fewer shops omit the bubble
- **WHEN** enabled Location triggers have `<= 90` resolved entries total
- **THEN** `GeofenceSelector` returns all of them with no `"recenter"` bubble

#### Scenario: Hundreds of shops across Costa Blanca select closest 90 plus one bubble
- **WHEN** a user in Alicante has 250 resolved shops across Alicante, Santa Pola (~20 km), Benidorm (~40 km), Torrevieja (~50 km), Calpe (~60 km), and Murcia (~75 km)
- **THEN** `GeofenceSelector` selects the 90 nearest circles plus 1 `"recenter"` bubble centered on the user with radius `(distanceTo91st / 2).coerceIn(500.0, 50_000.0)`

#### Scenario: Re-center exit swaps in the destination town's shops
- **WHEN** the user exits the `"recenter"` bubble while traveling from Alicante toward Benidorm, Calpe, Santa Pola, Torrevieja, or Murcia
- **THEN** `GeofenceManager` fetches the current location and swaps in the new 90 nearest shops plus a new bubble, keeping the previous geofences intact if the location fix fails

### Requirement: Individual-entry geofence state and receiver handling
The system SHALL register geofences (`ENTER | EXIT`, `INITIAL_TRIGGER_ENTER`, `NEVER_EXPIRE`, IDs `"g:<triggerId>:<entryId>"` and `"recenter"`) with an explicit mutable `PendingIntent` to non-exported `GeofenceReceiver`. It SHALL track `insideGeofenceKeys`, derive `insideGeofenceTriggerIds`, save state in `goAsync()` before starting `GuardService`, and re-register on boot, update, routine edits, permission grant, and `PROVIDERS_CHANGED`.

#### Scenario: Exiting one nearby shop keeps the routine active inside another
- **WHEN** entries `e1` and `e2` belong to trigger `g1`, both are inside `insideGeofenceKeys`, and `EXIT` fires for `"g:g1:e1"`
- **THEN** `e1` is removed from `insideGeofenceKeys`, `e2` remains, and `g1` stays in `insideGeofenceTriggerIds`

#### Scenario: Missing location permissions or GPS off degrades cleanly
- **WHEN** `ACCESS_FINE_LOCATION` or `ACCESS_BACKGROUND_LOCATION` is missing, or device Location is turned off (`GEOFENCE_NOT_AVAILABLE`)
- **THEN** geofence registration skips/logs without crashing and retries on permission grant, `PROVIDERS_CHANGED`, boot, or routine save

#### Scenario: Deleted or swapped-out entries are pruned from inside state
- **WHEN** a routine or location entry is removed, disabled, or replaced during re-center
- **THEN** stale keys are dropped from `insideGeofenceKeys` and `insideGeofenceTriggerIds` is recomputed

### Requirement: Routine evaluation with live AppUsage, TimeWindow, and LocationGeofence
The system SHALL treat disabled or triggerless Routines as inactive, evaluate flat `ALL`/`ANY` (`AppUsage`, `TimeWindow` with `ZoneId = ZoneId.systemDefault()`, and `LocationGeofence` live via `trigger.id in state.insideGeofenceTriggerIds`; `PhoneUnlock` stubbed to `false`), enforce `intervalMs = 3_600_000L / frequencyPerHour.coerceIn(1, 60)` resetting only on user dismiss, and queue collisions in deduped, pruned FIFO `pendingRoutineIds`.

#### Scenario: PhoneUnlock stub trigger does not fire yet
- **WHEN** a Routine contains only a `PhoneUnlock` trigger
- **THEN** it evaluates to `false` and the Routine does not show yet

#### Scenario: LocationGeofence combines with AppUsage and TimeWindow under ALL and ANY
- **WHEN** a Routine combines a `LocationGeofence` trigger with `AppUsage` or `TimeWindow`
- **THEN** it activates under `ComboMode.ALL` only when all triggers are satisfied, and under `ComboMode.ANY` when any trigger is satisfied

#### Scenario: TimeWindow-only routine activates strictly inside its window
- **WHEN** an enabled Routine has only a `TimeWindow` trigger
- **THEN** it is active inside the window (in the given `ZoneId`) and inactive outside it, with `GuardService` running zero usage polling

#### Scenario: TimeWindow combines with AppUsage under ALL and ANY
- **WHEN** a Routine combines a `TimeWindow` trigger and an `AppUsage` trigger
- **THEN** it activates under `ComboMode.ALL` only when both are satisfied, and under `ComboMode.ANY` when either is satisfied

#### Scenario: Trigger combination modes
- **WHEN** a Routine has two triggers where one is satisfied and one is not
- **THEN** it is active under `ComboMode.ANY` and inactive under `ComboMode.ALL`

#### Scenario: Immediate fire vs recently dismissed
- **WHEN** an `AppUsage` Routine is active with `frequencyPerHour = 60` (`60_000ms` interval)
- **THEN** it fires immediately if never dismissed or if `now - lastDismissed >= 60_000ms`, and waits until `lastDismissed + 60_000ms` otherwise

#### Scenario: Two routines due simultaneously
- **WHEN** two active Routines become due at the same evaluation pass
- **THEN** the first is shown immediately, the second waits in `pendingRoutineIds` without duplication, and dismissing the first records its `lastDismissedAtMillis` and immediately pops the second

#### Scenario: Queue prunes stale routines
- **WHEN** a Routine sitting in `pendingRoutineIds` is deleted, disabled, or becomes inactive before being shown
- **THEN** evaluation drops it from `pendingRoutineIds` instead of displaying it

#### Scenario: External detach does not reset interval
- **WHEN** an active Routine's overlay closes with `dismissedByUser = false`
- **THEN** `lastDismissedAtMillis` is not updated and the currently-shown marker is cleared without an immediate retry loop

## REMOVED Requirements

### Requirement: Live routine evaluation, cadence, and FIFO collision queue
**Reason**: `Trigger.LocationGeofence` is now live in Slice 5, replacing the scenario where `LocationGeofence` was still stubbed to `false`.
**Migration**: Replaced by `Routine evaluation with live AppUsage, TimeWindow, and LocationGeofence`.
