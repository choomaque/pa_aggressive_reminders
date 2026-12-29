# Proposal

## Why

The repository is currently an empty No-Activity Views template (`app/src/main/java/com/example/pa_agressive_reminders/` has no source files, no `MainActivity`, no Compose configuration, and no permissions or backup exclusions). Before implementing the nag-screen engine, triggers, or PIN lock, we need a compilable Jetpack Compose scaffold with the core data model, local persistence, live permission/Samsung-reliability diagnostics, and a manual test overlay that can be verified directly on the target Samsung Galaxy S23 (Android 17 / API 37).

## What Changes

- Enable built-in-Kotlin-compatible Jetpack Compose (Material 3) in Gradle alongside DataStore Preferences and `kotlinx.serialization` JSON (without adding the legacy `org.jetbrains.kotlin.android` plugin, since AGP `9.5.3` includes built-in Kotlin).
- Add the application entry points (`ReminderApp`, `MainActivity`, `AppContainer`) and update `AndroidManifest.xml` with `LAUNCHER` activity, required permissions for the utility (overlay, usage stats, exact alarms, notifications, fine/background location, battery optimization exemption, foreground service `specialUse`, boot completed), and `android:allowBackup="false"`.
- Define the v1 domain models (`Routine`, `Trigger` sealed hierarchy for time/location/app-usage, `ComboMode`, `PinRecord`, `RuntimeState`) and two DataStore-backed stores (`RoutineStore`, `RuntimeStateStore`).
- Add a Compose **Permissions & Samsung Reliability** screen displaying live grant status and direct Android/Samsung Settings shortcuts for every required permission, plus a static Samsung One UI background-killing checklist.
- Add a minimal **Manual Test Overlay** button on the start screen that renders a temporary full-screen `TYPE_APPLICATION_OVERLAY` XML View with an immediate Close button so overlay drawing can be smoke-tested on the S23 (cooldown timer and background scheduling come in later slices).
- Record the locked architecture decisions and 7-slice vertical roadmap in `design.md` as the reference blueprint for subsequent OpenSpec changes.

## Capabilities

### New Capabilities
- `routine-persistence`: Defines the v1 Routine/Trigger/ComboMode/RuntimeState data model and local DataStore + JSON persistence (with cloud backup disabled).
- `permissions-status`: Reports live grant state and provides direct Settings shortcuts for overlay, usage access, exact alarms, notifications, fine + background location, and unrestricted battery optimization, plus Samsung One UI reliability guidance.
- `manual-test-overlay`: Allows manually launching and dismissing a basic full-screen `TYPE_APPLICATION_OVERLAY` XML view from the app UI when overlay permission is granted.

### Modified Capabilities
<!-- None — this repository has no existing specs yet. -->

## Impact

- **Gradle / Build:** `build.gradle.kts`, `app/build.gradle.kts`, `gradle/libs.versions.toml` (add Compose compiler & serialization plugins, Compose BOM, Material 3, `activity-compose`, `lifecycle-runtime-compose`, `datastore-preferences`, `kotlinx-serialization-json`; bump `core-ktx`; keep `minSdk = 37` and `targetSdk = 37`).
- **Manifest & Resources:** `app/src/main/AndroidManifest.xml`, `app/src/main/res/layout/overlay_nag.xml`, `app/src/main/res/values/strings.xml`, `app/src/main/res/values/themes.xml` (update launcher label and theme base for Compose edge-to-edge host).
- **New Kotlin sources:** `ReminderApp.kt`, `MainActivity.kt`, `data/Models.kt`, `data/RoutineStore.kt`, `data/RuntimeStateStore.kt`, `system/PermissionStatus.kt`, `overlay/OverlayController.kt` (minimal Slice 1 smoke-test version), `ui/theme/Theme.kt`, `ui/PermissionsScreen.kt`.
- **Out of scope for this change (covered by Slices 2–7):** Cooldown countdown, `GuardService` & `AlarmScheduler`, `RoutineEvaluator` & time triggers, `UsageMonitor`, `GeofenceManager`/`GeofenceReceiver`, `BootReceiver`, `RoutineListScreen`/`RoutineEditorScreen`, `PinLockManager`/`PinDialScreen`, and OwnDroid lockdown documentation.
