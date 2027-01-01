# Proposal

## Why

Slices 1–4 delivered live `AppUsage` and `TimeWindow` triggers, background scheduling via `GuardService` / `AlarmScheduler` / `BootReceiver`, and a persisted `LocationGeofence` stub editor tested with 250 entries. Slice 5 activates `Trigger.LocationGeofence` so hundreds of saved locations (e.g., Estanco/Tabacos shops across Alicante, Benidorm, Calpe, Santa Pola, Torrevieja, and Murcia) trigger reminders automatically via Google Play Services geofencing while staying safely inside Play Services' 100-geofence-per-app limit.

## What Changes

- **Dependency & manifest:**
  - Add `com.google.android.gms:play-services-location:21.4.0` to `gradle/libs.versions.toml` and `app/build.gradle.kts` (no `kotlinx-coroutines-play-services` needed — wrap `Task` with `suspendCancellableCoroutine`).
  - Add normal `<uses-permission android:name="android.permission.INTERNET" />` to `app/src/main/AndroidManifest.xml` solely to resolve shortened Google Maps redirects (`maps.app.goo.gl`, `goo.gl/maps`).
  - Register non-exported `<receiver android:name=".system.GeofenceReceiver" android:exported="false" />` in `AndroidManifest.xml`.
  - Add `android.location.PROVIDERS_CHANGED` to `BootReceiver`'s manifest intent-filter and `ACTIONS` set so geofences re-register when Location/GPS is turned back on.
- **Data model extensions (`data/Models.kt`):**
  - Add `@Serializable enum class LocationIssue { NOT_FOUND, OFFLINE, INVALID_LINK }`.
  - Add default-backed `val lookupIssue: LocationIssue? = null` to `LocationEntry` (leaving `latitude`/`longitude` as the unified resolved source of truth; existing JSON stays compatible).
  - Add default-backed `val insideGeofenceKeys: Set<String> = emptySet()` to `RuntimeState` (tracking individual `"g:<triggerId>:<entryId>"` entries so exiting one nearby shop in a routine does not clear another shop in the same routine; `insideGeofenceTriggerIds` remains derived from `insideGeofenceKeys` for `RoutineEvaluator` and existing test compatibility).
- **Pure-Kotlin location & geofence engine (zero Android imports, JVM JUnit tested):**
  - `engine/LocationParser.kt`: classifies raw input as direct coordinates (`"lat,lng"`), full Google Maps URL (prioritizing exact pin `!3d..!4d..`, falling back to `@lat,lng`, `?q=`, `?ll=`, `geo:`), short Google Maps redirect URL (`https://maps.app.goo.gl/...`, `https://goo.gl/maps/...`), or plain street address; validates `-90..90` / `-180..180`; extracts optional friendly place label from `/place/<Name>/`; builds canonical Google Maps pin URL (`https://www.google.com/maps/search/?api=1&query=<lat>,<lng>`) from resolved coordinates.
  - `engine/GeofenceSelector.kt`: Haversine distance, request-ID encoding/decoding (`"g:<triggerId>:<entryId>"` and `"recenter"`), closest-`90` selection sorted by distance to circle edge across all enabled `LocationGeofence` triggers, and single outer re-center bubble centered on the user (radius = half the distance to shop #91, clamped `500 m .. 50_000 m`; omitted when `<= 90` resolved shops exist).
  - `engine/GeofenceState.kt`: pure transitions updating `insideGeofenceKeys`, deriving `insideGeofenceTriggerIds`, and pruning deleted or swapped-out keys on routine edit / re-center.
- **Android resolution, geofencing & lifecycle:**
  - `system/LocationResolver.kt`: expands short Google Maps links via HTTPS redirect `Location` header lookup (strictly allowlisting Google Maps hosts, no redirects followed blindly, short timeout, `INTERNET` permission), resolves street addresses via Android `Geocoder` (API 33+ async `GeocodeListener`), caches `(latitude, longitude)` and optional `label` on `LocationEntry`, records `LocationIssue` on failure, and gently batch-resolves lists in the background (~200 ms pacing) through a shared serialized routine updater so saves never collide with edits.
  - `system/GeofenceManager.kt`: wraps `GeofencingClient` + `FusedLocationProviderClient` (last location / `getCurrentLocation` fallback), checks `ACCESS_FINE_LOCATION` + `ACCESS_BACKGROUND_LOCATION`, registers the closest 90 shops with `GEOFENCE_TRANSITION_ENTER or GEOFENCE_TRANSITION_EXIT` + `INITIAL_TRIGGER_ENTER` + `Geofence.NEVER_EXPIRE` and (when `> 90` resolved shops exist) 1 outer `"recenter"` bubble (`GEOFENCE_TRANSITION_EXIT`), using an explicit `PendingIntent` with `FLAG_UPDATE_CURRENT or FLAG_MUTABLE`. Keeps previous geofences intact if current location is temporarily unavailable; handles `GEOFENCE_NOT_AVAILABLE` / GPS-off cleanly without crashing.
  - `system/GeofenceReceiver.kt`: parses `GeofencingEvent`, updates `insideGeofenceKeys` / `insideGeofenceTriggerIds` inside `goAsync()` before calling `GuardService.start(context)`, and triggers re-centering on `"recenter"` bubble exit.
  - `system/RoutineCoordinator.kt` (or shared `updateRoutines` mutex helper in `AppContainer`): single serialized saver used by both `MainActivity` and background `LocationResolver` so concurrent writes never clobber each other; triggers `LocationResolver` for unresolved entries and `GeofenceManager.sync(...)` after routine saves/toggles/boot/location-provider recovery.
- **Evaluator wiring (`engine/RoutineEvaluator.kt`):**
  - Replace the `Trigger.LocationGeofence` stub branch (line 82) with `trigger.id in state.insideGeofenceTriggerIds`, leaving only `Trigger.PhoneUnlock` stubbed to `false`. Combines automatically with `AppUsage` and `TimeWindow` under `ComboMode.ALL` / `ComboMode.ANY`.
- **UI updates (`ui/TriggerEditors.kt`, `ui/RoutineListScreen.kt`, `ui/EditorInput.kt`, `res/values/strings.xml`):**
  - Change `Trigger.comingInSlice` for `Trigger.LocationGeofence` from `5` to `null` (removes the "Coming in Slice 5" badge from Add menu, trigger card, and editor screen).
  - Show per-row resolution status (**Ready** with coordinates + tap to open canonical Maps link, **Looking up…**, or **Couldn't find / Needs internet / Unsupported link**), live progress counter (`"142 / 250 ready · 3 failed"`), a **Retry failed** button, and a gentle hint when `radiusMeters < 100`.
  - Allow saving immediately without blocking on pending/failed lookups; background resolution continues after save and updates geofences automatically.
  - Update `RoutineListScreen` missing-permissions banner to include `FINE_LOCATION` and `BACKGROUND_LOCATION` **only when at least one enabled routine contains a `Trigger.LocationGeofence`**.

## Capabilities

### New Capabilities

<!-- None; Slice 5 activates an existing trigger within established capabilities. -->

### Modified Capabilities

- `routine-persistence`: Add default-backed `LocationEntry.lookupIssue` (`NOT_FOUND`, `OFFLINE`, `INVALID_LINK`) and `RuntimeState.insideGeofenceKeys` (with `insideGeofenceTriggerIds` kept derived for evaluator/test compatibility).
- `routine-scheduling`: Activate `Trigger.LocationGeofence` (`ENTER`/`EXIT` + `INITIAL_TRIGGER_ENTER`), add closest-90 + single outer re-center bubble geofence registration (`500 m .. 50 km`), individual-entry inside tracking, short-link + `Geocoder` background resolution into cached `(latitude, longitude)`, `GeofenceReceiver` + `PROVIDERS_CHANGED` recovery, and `RoutineEvaluator` wiring.
- `routine-management`: Promote `LocationGeofence` from a labeled Slice 5 stub editor to a live trigger (removing its stub badge, adding live resolution status / progress / retry / canonical Maps link / `< 100 m` radius tip, non-blocking save), and conditionally include `FINE_LOCATION` / `BACKGROUND_LOCATION` in the Routine List missing-permissions banner when an enabled routine uses Location.

## Impact

- **Dependencies:** `gradle/libs.versions.toml`, `app/build.gradle.kts` (`com.google.android.gms:play-services-location:21.4.0`).
- **Manifest:** `app/src/main/AndroidManifest.xml` (`INTERNET`, `GeofenceReceiver`, `PROVIDERS_CHANGED` on `BootReceiver`).
- **New Kotlin sources:** `engine/LocationParser.kt`, `engine/GeofenceSelector.kt`, `engine/GeofenceState.kt`, `system/LocationResolver.kt`, `system/GeofenceManager.kt`, `system/GeofenceReceiver.kt`.
- **Modified Kotlin sources:** `data/Models.kt`, `engine/RoutineEvaluator.kt`, `system/BootReceiver.kt`, `system/GuardService.kt`, `ReminderApp.kt`, `MainActivity.kt`, `ui/EditorInput.kt`, `ui/TriggerEditors.kt`, `ui/RoutineListScreen.kt`, `res/values/strings.xml`.
- **New JVM unit tests:** `engine/LocationParserTest.kt`, `engine/GeofenceSelectorTest.kt`, `engine/GeofenceStateTest.kt`.
- **Modified JVM unit tests:** `engine/RoutineEvaluatorTest.kt`, `data/ModelsTest.kt`.
