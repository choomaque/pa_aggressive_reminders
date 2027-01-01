# Proposal

## Why

Geofencing 1.0 works, but its arrival reminders come too late to be useful. On the Galaxy S23, walking past a saved address showed no reminder there; it appeared long afterwards, about 200 m away. A reminder tied to a place has to appear while the user is still at that place.

## What Changes

The approach is deliberately open. This change starts with research, and the result decides what gets built.

- Find out where the delay comes from: Play Services noticing the arrival, the overlay waiting until the phone is unlocked, Samsung battery limits, or a mix.
- Choose and build a fix that shows the reminder while the user is still at the location, at an acceptable battery cost.
- Finish what 1.0 left open: remove the unused `PROVIDERS_CHANGED` entry from the manifest and `BootReceiver`, and check on the S23 that geofences come back after a reboot.

Starting points for the research, none of them decided:

- Geofence `ENTER` and `EXIT` events aren't logged today, so the cause can't be confirmed yet.
- Google documents 2–3 min average latency under background location limits, and up to 6 min for a phone that hasn't moved. Crossing a 150 m radius circle on foot takes under 4 min.
- `setNotificationResponsiveness` is already at its fastest value (`0`, the default).
- Candidates: own location updates from `GuardService` while a location routine is enabled (needs the `location` foreground service type and `FOREGROUND_SERVICE_LOCATION`, costs battery), or a larger default radius (reminds earlier and for longer).

## Capabilities

### New Capabilities

<!-- None expected. -->

### Modified Capabilities

- `routine-scheduling`: how and how quickly arriving at or leaving a location is detected. The exact requirements follow from the research.

## Impact

- **Likely affected:** `system/GeofenceManager.kt`, `system/GeofenceReceiver.kt`, `system/GuardService.kt`, `system/BootReceiver.kt`, `app/src/main/AndroidManifest.xml`.
- **Possible side effects:** higher battery use, and a new foreground service permission.
- **Background:** "Needs Polishing" in `openspec/changes/archive/2027-01-01-location-geofence/design.md`.
