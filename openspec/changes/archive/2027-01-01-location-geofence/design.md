# Design

## Context

See [proposal.md](proposal.md) for motivation and scope. Current repo state at HEAD `46080d1`:
- `AndroidManifest.xml` already declares `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`, and `ACCESS_BACKGROUND_LOCATION`, and has **no** `INTERNET` permission yet.
- `data/Models.kt` already defines `LocationEntry(id, addressOrCoords, label, latitude, longitude)`, `Trigger.LocationGeofence(id, locations, radiusMeters = 100f)`, and `RuntimeState.insideGeofenceTriggerIds`.
- `engine/RoutineEvaluator.kt` stubs `Trigger.LocationGeofence` and `Trigger.PhoneUnlock` to `false` on line 82.
- `ui/TriggerEditors.kt` defines `LocationGeofence -> 5` on line 81 and hosts `LocationEditor` using `ui/EditorInput.kt`'s `addLocationLines(...)`.
- `ui/RoutineListScreen.kt` checks `RequiredPermissions = listOf(OVERLAY, USAGE_ACCESS, EXACT_ALARMS, NOTIFICATIONS)` (lines 45–50) and omits location permissions.
- `system/GuardService.kt` runs as a `specialUse` foreground service while at least one routine is enabled, collects `RoutineStore.routines`, and evaluates routines via `RoutineEvaluator.evaluate(...)`.
- `gradle/libs.versions.toml` has no Play Services Location dependency (`21.4.0` verified latest stable via `version_lookup`).

## Goals / Non-Goals

**Goals:**
- Support hundreds of saved shops across Alicante and Costa Blanca (e.g., Benidorm, Calpe, Santa Pola, Torrevieja, Murcia) within Play Services' 100-geofence-per-app limit with minimal battery drain.
- Unify every supported input (plain GPS, full Maps URL, short Maps link, street address) into cached `(latitude, longitude)` on `LocationEntry`.
- Isolate parsing, distance math, closest-90 + bubble selection, request-ID mapping, and inside-entry state tracking in pure Kotlin (zero Android imports) for fast JVM JUnit tests.
- Never block saving on network/geocoder latency, and never silently lose failed entries or collide background writes with editor saves.

**Non-Goals:**
- Scraping Google Search / Maps HTML or integrating billed Google Maps Places APIs (no API keys).
- Clustering locations by town or registering multiple bubbles (always at most **1** outer `"recenter"` bubble centered on the user).
- `DWELL` loitering delay (explicitly rejected in favor of `ENTER` for quick impulse stops).
- PIN lock (Slice 6) or `PhoneUnlock` rotating messages (Slice 7).

## Architecture & Flow

```text
User pastes lines in LocationEditor (GPS / long Maps URL / short Maps URL / address)
        |
        +--> Instant offline parse (LocationParser) -> caches (lat, lng) + optional label
        +--> Remaining entries saved immediately with lookupIssue = null (Pending)
        |
        v
AppContainer.updateRoutines (single serialized saveMutex)
        |
        +--> LocationResolver (app-scoped background IO coroutine, ~200 ms pacing)
        |      * Short link (maps.app.goo.gl / goo.gl/maps): HTTPS redirect Location header
        |        (allowlisted Google Maps hosts only, INTERNET permission, short timeout)
        |        -> feed target URL to LocationParser (or Geocoder if query-only)
        |      * Street address: Android Geocoder (API 33+ GeocodeListener)
        |      * Writes resolved (lat, lng) or LocationIssue via AppContainer.updateRoutines
        |
        v
GuardService / BootReceiver (BOOT / REPLACED / PROVIDERS_CHANGED) / GeofenceReceiver ("recenter")
        |
        v
GeofenceManager.sync(enabledLocationTriggers)
  1. Check FINE_LOCATION + BACKGROUND_LOCATION (skip cleanly if missing)
  2. Read current position (getCurrentLocation / lastLocation fallback; keep previous set if null)
  3. GeofenceSelector.select(triggers, userLat, userLng):
       - Sort all resolved entries by edge distance (haversine - radiusMeters).coerceAtLeast(0.0)
       - Take nearest 90 -> "g:<triggerId>:<entryId>" (ENTER | EXIT, INITIAL_TRIGGER_ENTER, NEVER_EXPIRE)
       - If > 90 resolved entries exist: add 1 "recenter" circle centered on user
         radius = (centerDistTo91st / 2.0).coerceIn(500.0, 50_000.0), transition = EXIT only
  4. Replace registered geofences via single mutable explicit PendingIntent -> GeofenceReceiver
  5. Prune removed/swapped-out keys from RuntimeState.insideGeofenceKeys
        |
        v
GeofenceReceiver.onReceive() (android:exported="false", goAsync())
  - "recenter" EXIT -> GeofenceManager.sync(...)
  - "g:<triggerId>:<entryId>" ENTER/EXIT -> GeofenceState.applyTransition(...)
      updates insideGeofenceKeys + derived insideGeofenceTriggerIds in RuntimeStateStore FIRST
      then calls GuardService.start(context)
        |
        v
RoutineEvaluator: isTriggerActive(LocationGeofence) = trigger.id in state.insideGeofenceTriggerIds
```

## Decisions

1. **`ENTER` + `EXIT` with `INITIAL_TRIGGER_ENTER` (confirmed):**
   - Alternative rejected: `DWELL` (1–2 min loitering delay). On top of Play Services' typical 0–2 min background latency, `DWELL` can fire *after* a quick Estanco stop ends. `ENTER` fires as soon as Play Services detects arrival, which can be too late (see Needs Polishing). If already inside on save, it took 22 s to 4 min on a stationary S23.

2. **Unified `(latitude, longitude)` format + short-link expansion (confirmed):**
   - All 4 input types resolve once into `LocationEntry.latitude` / `longitude` (no paid Google Places API, no HTML scraping).
   - `LocationParser` priority order for Google Maps URLs:
     1. Exact pin `!3d(-?\d+(?:\.\d+)?)!4d(-?\d+(?:\.\d+)?)` (preferred over `@lat,lng`, which is only the camera center).
     2. Viewport `@(-?\d+(?:\.\d+)?),(-?\d+(?:\.\d+)?)`.
     3. Query params `q=`, `ll=`, `query=`, `destination=` (URL-decoded) and `geo:lat,lng`.
     4. Optional label extracted from `/place/<URL-encoded-name>/` when `label` is blank.
   - Short-link allowlist: only `https://` URLs with host `maps.app.goo.gl` or `goo.gl` (path `/maps/...`). Follow at most 3 redirect hops with `instanceFollowRedirects = false`, reading only the `Location` header (`connectTimeout = 5000`, `readTimeout = 5000`). Require each redirect target to be `https://` on `maps.app.goo.gl`, `goo.gl`, `maps.google.*`, or `(www.|maps.)?google.<tld>` (e.g., `.com`, `.es`). Any disallowed scheme/host returns `LocationIssue.INVALID_LINK`.
   - Canonical Maps link helper: `LocationEntry.canonicalMapsUrl` returns `"https://www.google.com/maps/search/?api=1&query=$latitude,$longitude"` when resolved (zero fragile `/place/` guessing).

3. **Non-blocking save + background `LocationResolver` + `AppContainer.updateRoutines` (confirmed):**
   - Move `saveMutex` + `updateRoutines(transform)` from `MainActivity` into `AppContainer` (with an app-scoped `CoroutineScope(SupervisorJob() + Dispatchers.IO)`). Both `MainActivity` and `LocationResolver` save through `AppContainer.updateRoutines`, preventing lost updates.
   - `LocationEntry.lookupIssue: LocationIssue? = null` avoids impossible states:
     - `latitude != null && longitude != null` -> **Ready** (`lookupIssue` ignored/cleared).
     - Otherwise `lookupIssue == null` -> **Pending**; `OFFLINE` -> **Needs internet**; `NOT_FOUND` -> **Couldn't find**; `INVALID_LINK` -> **Unsupported link**.
   - Pacing: sequential lookups with `delay(200L)` between network/`Geocoder` calls; deduplicate in-flight `entry.id`s so repeated routine saves don't restart work unnecessarily. Re-run `GeofenceManager.sync(...)` after each resolved batch (e.g. every 10 newly resolved entries and once at completion) so geofences come online progressively without waiting for all 250.
   - **Retry failed** clears `lookupIssue = null` on failed entries (updating through `AppContainer.updateRoutines`) and kicks `LocationResolver`.

4. **Closest-90 + single outer `"recenter"` bubble (confirmed):**
   - Constants: `MAX_SHOP_GEOFENCES = 90` (leaves 9 spare slots under Play Services' 100 hard limit during swaps), `MIN_RECENTER_RADIUS_METERS = 500.0`, `MAX_RECENTER_RADIUS_METERS = 50_000.0`.
   - Sort across **all** enabled `LocationGeofence` triggers using edge distance `(haversineMeters(user, entry) - trigger.radiusMeters).coerceAtLeast(0.0)` so large-radius triggers aren't unfairly dropped behind slightly closer small-radius ones.
   - When total resolved entries `> 90`, emit 1 `"recenter"` geofence centered at `(userLat, userLng)` with radius `(haversineMeters(user, entry91) / 2.0).coerceIn(500.0, 50_000.0)` and transition `GEOFENCE_TRANSITION_EXIT` only.
   - Note for Costa Blanca travel: leaving Alicante toward Santa Pola (~20 km), Benidorm (~40 km), Torrevieja (~50 km), Calpe (~60 km), or Murcia (~75 km) pops the bubble minutes into the trip (~1–3 wakeups total) and swaps in the destination town's shops automatically. When total resolved entries `<= 90`, omit `"recenter"` completely.
   - Guard against `location == null` (e.g. tunnel / transient no-fix): abort the swap and keep existing registered geofences intact.

5. **Request IDs, `GeofenceState`, and `PendingIntent` rules:**
   - Shop request ID format: `"g:<triggerId>:<entryId>"` (max 75 chars for two UUIDs — well under Play Services' 100-char limit); bubble ID: `"recenter"`.
   - `GeofenceState.applyTransition(currentKeys, requestIds, isEnter)`: adds/removes keys in `insideGeofenceKeys` and recomputes `insideGeofenceTriggerIds = keys.mapNotNull { parseTriggerId(it) }.toSet()`.
   - `GeofenceState.prune(currentKeys, validKeys)`: drops keys for deleted/disabled triggers or swapped-out geofences so triggers never latch `true` forever.
   - `GeofenceManager` uses an explicit `Intent(context, GeofenceReceiver::class.java)` with `PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE` (Play Services requires `FLAG_MUTABLE` to populate `GeofencingEvent` extras; explicit component satisfies API 34+ mutable-intent restrictions). `GeofenceReceiver` is `android:exported="false"`.
   - Inside `GeofenceReceiver.onReceive(...)`: call `goAsync()`, run inside `SupervisorJob() + Dispatchers.IO`, persist `RuntimeStateStore` update **first**, then call `GuardService.start(context)` (inside `try/catch` already handled in `GuardService.start`), and always `pendingResult.finish()` in `finally`.

6. **Avoiding duplicate dependency & keeping `Task` await minimal:**
   - Add only `com.google.android.gms:play-services-location:21.4.0` to `gradle/libs.versions.toml` and `app/build.gradle.kts`.
   - Wrap Play Services `Task<T>` with a small 10-line `suspendCancellableCoroutine` helper inside `GeofenceManager.kt` instead of adding `kotlinx-coroutines-play-services`.

7. **Syncing on save, boot, update, permission grant, and GPS recovery:**
   - `GuardService.evaluateNow()` triggers `container.geofenceManager.sync(locationTriggers)` only when the desired set of enabled location trigger entries / radii changes (or when forced by `BOOT_COMPLETED`, `MY_PACKAGE_REPLACED`, `PROVIDERS_CHANGED`, `"recenter"` exit, or returning to foreground after granting location permission). Zero geofence re-registration churn on 15s `AppUsage` polls!
   - When zero enabled `LocationGeofence` triggers exist, call `geofencingClient.removeGeofences(pendingIntent)` and clear `insideGeofenceKeys` / `insideGeofenceTriggerIds`.
   - `RoutineListScreen` checks `locationPermissionsNeeded = routines.orEmpty().any { it.enabled && it.triggers.any { t -> t is Trigger.LocationGeofence } }` and appends `FINE_LOCATION` and `BACKGROUND_LOCATION` to `missingPermissions` only when `true`.

8. **Verified test fixtures (Alicante & Costa Blanca):**
   - Alicante center: `38.3452, -0.4815`
   - Santa Pola (~20 km S): `38.1917, -0.5553`
   - Benidorm (~40 km NE): `38.5411, -0.1225`
   - Torrevieja (~50 km S): `37.9787, -0.6822`
   - Calpe (~60 km NE): `38.6447, 0.0445`
   - Murcia (~75 km SW): `37.9922, -1.1307`

## Risks / Trade-offs

- **[Play Services geofence latency & Wi-Fi accuracy]** → Google documents less than 2 min usually, 2–3 min on average under background location limits, and up to 6 min if stationary. Recommend `>= 100 m` radius in UI hint; do not artificially delay with `DWELL`. Not good enough in practice, see Needs Polishing.
- **[>90 shops packed inside a 500 m block]** → Physical Android cap (100 total) prevents watching all simultaneously. The `500 m` minimum bubble prevents rapid thrashing while walking across the street.
- **[Same shop entered in two separate routines]** → Each routine's entry uses its own `"g:<triggerId>:<entryId>"`, so both fire independently and consume 2 of the 90 slots (simple, bug-free).
- **[Android `Geocoder` rate limits or offline device]** → Sequential 200 ms pacing plus permanent caching on `LocationEntry` minimizes requests; offline/failed entries persist visibly with `lookupIssue` and **Retry failed**. Note: verify on the S23 that `Geocoder` works via Play Services alongside `INTERNET`.
- **[Background FGS start on `PROVIDERS_CHANGED` / `GeofenceReceiver`]** → `RuntimeStateStore` is updated inside `goAsync()` *before* `GuardService.start(context)`. While `GuardService` is already alive as a `specialUse` FGS, `startForegroundService()` succeeds; if killed, `GuardService.start` logs `ForegroundServiceStartNotAllowedException` safely.
- **[Swapping removes a shop you are currently inside]** → If you exit the bubble and re-center drops a shop (only possible if >90 shops are even closer), `GeofenceState.prune` clears its key cleanly rather than leaving it stuck `true`.

## Needs Polishing

Found on the Galaxy S23 on 2027-01-01. Accepted as geofencing 1.0 by user decision; continues in `location-geofence-v2`.

- **Arrival reminders come too late.** Walking past a saved address showed no reminder there; it appeared long afterwards, about 200 m away.
  - Likely causes, not confirmed because transitions aren't logged: geofence latency (crossing a 150 m radius circle on foot takes under 4 min, about as long as Play Services needs to notice), and the overlay waiting until the phone is unlocked.
  - No constant fixes this. A larger radius per routine gives Play Services more time, but also reminds earlier and for longer.
  - Candidate fix, as its own change: log `ENTER`/`EXIT` in `GeofenceReceiver` to confirm the cause, then let `GuardService` request its own location updates while a location routine is enabled. That needs the `location` foreground service type and `FOREGROUND_SERVICE_LOCATION`, and costs battery.
- **`PROVIDERS_CHANGED` in the manifest does nothing.** Android 17 only delivers it to receivers registered at runtime, so `GuardService` registers for it. The `BootReceiver` entry can be removed.
- **Re-registering after a reboot** was only checked on an emulator, not on the S23.
