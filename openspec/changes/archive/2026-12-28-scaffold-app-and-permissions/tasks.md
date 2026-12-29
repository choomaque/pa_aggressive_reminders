# Tasks

## 1. Gradle, Compose & Manifest Scaffold

- [x] 1.1 Update `gradle/libs.versions.toml`, `build.gradle.kts`, and `app/build.gradle.kts` to enable Jetpack Compose (Material 3) with `org.jetbrains.kotlin.plugin.compose` and `org.jetbrains.kotlin.plugin.serialization` (do **not** add `org.jetbrains.kotlin.android` under AGP `9.5.3` built-in Kotlin), add Compose BOM `2026.12.00`, `activity-compose:1.13.1`, `lifecycle-runtime-compose:2.11.1`, `datastore-preferences:1.3.0`, `kotlinx-serialization-json:1.13.0`, bump `core-ktx` to `1.20.0`, keep `minSdk = 37` and `targetSdk = 37`, and verify Gradle sync completes cleanly (aligning Kotlin plugin versions to AGP `9.5.3`'s bundled Kotlin if sync reports a mismatch).
- [x] 1.2 Update `app/src/main/AndroidManifest.xml`, `app/src/main/res/values/themes.xml`, and `app/src/main/res/values/strings.xml` to set `android:allowBackup="false"`, register `ReminderApp` (`android:name`), declare `MainActivity` as `MAIN`/`LAUNCHER`, declare all required utility permissions (`SYSTEM_ALERT_WINDOW`, `PACKAGE_USAGE_STATS` with `tools:ignore="ProtectedPermissions"`, `SCHEDULE_EXACT_ALARM`, `POST_NOTIFICATIONS`, `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`, `ACCESS_BACKGROUND_LOCATION`, `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `RECEIVE_BOOT_COMPLETED`), and switch the XML theme to a NoActionBar DayNight base. Verify manifest merges cleanly via `./gradlew processDebugManifest`.

## 2. Data Model & Local Persistence

- [x] 2.1 Create `data/Models.kt` defining `@Serializable` `Routine`, `ComboMode` (`ALL`, `ANY`), sealed `Trigger` (`TimeWindow`, `LocationGeofence`, `AppUsage`), `PinRecord`, and `RuntimeState`, plus unit tests verifying round-trip JSON serialization of all trigger types and default values. Verify tests pass via `./gradlew testDebugUnitTest`.
- [x] 2.2 Create `data/RoutineStore.kt` (DataStore file `"routines"`) and `data/RuntimeStateStore.kt` (separate DataStore file `"runtime_state"`) with safe corrupt-JSON fallback returning empty defaults and logging the error, plus `ReminderApp.kt` holding a simple `AppContainer`. Verify persistence and corrupt-JSON fallback tests pass via `./gradlew testDebugUnitTest`.

## 3. Permissions & Samsung Reliability Screen

- [x] 3.1 Create `system/PermissionStatus.kt` checking live grant status for `SYSTEM_ALERT_WINDOW`, `PACKAGE_USAGE_STATS`, `SCHEDULE_EXACT_ALARM`, `POST_NOTIFICATIONS`, `ACCESS_FINE_LOCATION`, `ACCESS_BACKGROUND_LOCATION` (gated on fine location), and `PowerManager.isIgnoringBatteryOptimizations`, plus Intent builders with `ActivityNotFoundException` fallback to `Settings.ACTION_APPLICATION_DETAILS_SETTINGS`. Verify via unit-level check of state logic and clean compilation.
- [x] 3.2 Create `ui/theme/Theme.kt`, `ui/PermissionsScreen.kt`, and `MainActivity.kt` (`ComponentActivity` + `enableEdgeToEdge()`) displaying live permission cards, Settings shortcut buttons, runtime permission launchers (`POST_NOTIFICATIONS`, `ACCESS_FINE_LOCATION`), automatic `ON_RESUME` status refresh, and the Samsung One UI reliability checklist (Battery → Unrestricted, exclude from Sleeping/Deep Sleeping Apps, optional Recents lock). Verify `./gradlew assembleDebug` succeeds.

## 4. Manual Test Overlay

- [x] 4.1 Create `app/src/main/res/layout/overlay_nag.xml` (full-screen layout with title, description, and immediately enabled Close button) and `overlay/OverlayController.kt` using `WindowManager.addView()` with `TYPE_APPLICATION_OVERLAY`, `MATCH_PARENT`, `FLAG_LAYOUT_IN_SCREEN`, idempotent duplicate-show guard, and clean `removeView()` dismissal. Wire a "Test Overlay" button on `PermissionsScreen` gated on `Settings.canDrawOverlays(context)` (showing a visible message if ungranted). Verify `./gradlew assembleDebug` succeeds.

## 5. Build & S23 Smoke Verification

- [x] 5.1 Run `./gradlew testDebugUnitTest assembleDebug` and verify both pass with zero errors and confirm `android:allowBackup="false"` in the merged manifest (`app/build/intermediates/merged_manifests/debug/processDebugManifest/AndroidManifest.xml`).
- [x] 5.2 Install `app/build/outputs/apk/debug/app-debug.apk` on the Samsung Galaxy S23 (Android 17 / API 37), verify permission statuses refresh accurately after returning from Settings (including fine-before-background location gating), verify "Test Overlay" warns when overlay permission is missing, and verify the full-screen test overlay opens and closes cleanly once granted.

## Workflow follow-up

- Archive `scaffold-app-and-permissions` after verification passes.
- Start the next OpenSpec change for Slice 2 (`OverlayController` cooldown countdown & Back-button intercept).
