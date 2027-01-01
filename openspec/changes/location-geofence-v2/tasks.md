# Tasks

Intentionally broad. Group 2 gets split into concrete tasks once the research is done.

## 1. Research

- [ ] 1.1 Find out why arrival reminders come late and compare possible fixes. Done when the cause is backed by logs from a real walk with the Galaxy S23, and `design.md` and the `routine-scheduling` delta spec describe the chosen fix, its battery cost and the delay it should achieve.

## 2. Fix

- [ ] 2.1 Fix the geofencing delays as decided in 1.1. Done when unit tests cover the new logic and `./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug` passes.
- [ ] 2.2 Remove the unused `PROVIDERS_CHANGED` entry from `AndroidManifest.xml` and `BootReceiver`. Done when turning Location off and on still re-registers geofences through `GuardService`.

## 3. Galaxy S23 verification

- [ ] 3.1 Walk into a saved location and out again: the reminder appears while still there and stops after leaving. Reboot with a location routine enabled: geofences are registered again without opening the app.

## Workflow follow-up

- Archive `location-geofence-v2` after the S23 verification passes.
- Next roadmap slices: Slice 6 (`PinLockManager` + dial + `FLAG_SECURE`), Slice 7 (`PhoneUnlock` rotating messages).
