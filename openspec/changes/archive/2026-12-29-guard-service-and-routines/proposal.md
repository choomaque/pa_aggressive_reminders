# Proposal

## Why

Slices 1–2 gave the app durable models/DataStore, live permission diagnostics, and a cooldown-locked full-screen overlay, but there is still no UI to create Routines and no background engine to fire them automatically. Slice 3 delivers the first end-to-end reminder loop focused on **`AppUsage` ("show on selected apps usage after N minutes of screen time")**, while storing and exposing the other trigger types (`TimeWindow`, multi-address `LocationGeofence`, and `PhoneUnlock`) as editable stubs ready for Slices 4, 5, and 7.

## What Changes

- **Data model extensions (`Models.kt`):**
  - Add optional alert flags to `Routine`: `playSound: Boolean = false` and `vibrate: Boolean = false` (default-backed for JSON compatibility).
  - Expand `Trigger.LocationGeofence` to hold `locations: List<LocationEntry> = emptyList()` (supporting **hundreds** of entries — raw addresses, coordinates, or Google Maps URLs) plus shared `radiusMeters: Float = 100f`.
  - Add `Trigger.PhoneUnlock(id, messages: List<NagMessage>, order: MessageOrder)` stub (`ROUND_ROBIN` / `SHUFFLED`) for Slice 7.
- **Overlay close callback (`OverlayController.kt`):** Add optional trailing `onClosed: ((dismissedByUser: Boolean) -> Unit)? = null` invoked strictly after teardown/removal, separating explicit user dismissal from programmatic/external detachment.
- **Pure-Kotlin engine + JVM unit tests:**
  - `UsageStreakTracker`: strict zero-grace streak tracker consuming `UsageEventRecord` lists — switching between target apps in the same trigger preserves the streak; switching to any non-target app, screen-off, or keyguard shown resets it to `null`.
  - `RoutineEvaluator`: evaluates enabled Routines (`0` triggers = inactive), flat `ALL`/`ANY` combo mode (`AppUsage` active when `nowMs - streakStartMs >= thresholdMinutes * 60_000L`; `TimeWindow`, `LocationGeofence`, and `PhoneUnlock` evaluate `false` as stubs until Slices 4, 5, and 7), `frequencyPerHour` cadence (`intervalMs = 3_600_000L / frequencyPerHour.coerceIn(1, 60)`), reset-on-dismiss, deduped FIFO queue (`pendingRoutineIds`) with active-state pruning, lockscreen/screen-off deferral, and earliest `nextWakeAtMillis`.
- **Android usage monitor, background service, alarms & alerts:**
  - `UsageMonitor`: thin Android wrapper over `UsageStatsManager.queryEvents()` feeding `UsageStreakTracker` (bounded lookback replay on restart + incremental polling while unlocked).
  - `AlertNotifier`: posts a notification with the default sound (removed when the overlay closes) when `routine.playSound` is `true` and vibrates once (`VibrationEffect.createOneShot(400L, DEFAULT_AMPLITUDE)`) when `routine.vibrate` is `true` (requires normal `android.permission.VIBRATE` permission).
  - `GuardService`: `specialUse` foreground service (`PROPERTY_SPECIAL_USE_FGS_SUBTYPE`), low-importance notification channel `guard_status`, dynamically registered `ACTION_USER_PRESENT` + `ACTION_SCREEN_OFF` receiver (`RECEIVER_EXPORTED`), unlocked polling loop (paused on screen-off, only when an enabled Routine has an `AppUsage` trigger and `USAGE_ACCESS` is granted), continuous `RoutineStore.routines` observation, lockscreen/screen-off deferral (`isInteractive && !isKeyguardLocked`), and automatic `stopSelf()` + alarm cancel when zero Routines are enabled and no overlay is showing.
  - `AlarmScheduler`: single next-wake `PendingIntent` using `setExactAndAllowWhileIdle()`, falling back to `setAndAllowWhileIdle()` if `canScheduleExactAlarms()` is `false` or throws `SecurityException`.
  - `AlarmReceiver` and `BootReceiver`: non-exported receivers forwarding ticks, exact-alarm grant changes, `BOOT_COMPLETED`, `MY_PACKAGE_REPLACED`, `TIME_CHANGED`, and `TIMEZONE_CHANGED` to `GuardService`.
- **Manifest additions:**
  - `<uses-permission android:name="android.permission.VIBRATE" />`
  - `<queries>` intent for `ACTION_MAIN` + `CATEGORY_LAUNCHER` so the installed-app picker lists user apps on API 37 without `QUERY_ALL_PACKAGES`.
  - `<service>` (`GuardService`, `specialUse` + `PROPERTY_SPECIAL_USE_FGS_SUBTYPE`) and `<receiver>` (`AlarmReceiver`, `BootReceiver`).
- **UI & navigation (**BREAKING** for start-screen placement in `manual-test-overlay`):**
  - `RoutineListScreen` becomes the **default start screen**, showing a missing-permissions banner (`OVERLAY`, `USAGE_ACCESS`, `EXACT_ALARMS`, or `NOTIFICATIONS`), top-bar button to the separate **Permissions & reliability** screen, empty state, routine cards with enable toggles and summaries, and `+` FAB.
  - `RoutineEditorScreen` provides create/edit/delete (with confirmation dialog) for `title` (required), `description`, `enabled`, `frequencyPerHour` (`1..60`), **cooldown stepper (`[ - ]` `[ value ]` `[ + ]`, ±1s, clamped `0..60`, default `5`)**, optional **`Play sound`** and **`Vibrate`** switches, `comboMode` (`ALL`/`ANY`), full **`AppUsage`** trigger editor (searchable installed-app multi-select picker + `thresholdMinutes >= 1`), and editable persisted **stubs** for `TimeWindow` (24h `HH:mm`, `is24Hour = true`, `+30 min` auto-shift on `start == end`, save guard), `LocationGeofence` (supports adding/removing **hundreds** of addresses including bulk multi-line paste, plus shared radius), and `PhoneUnlock` (multiple `(title, description)` messages + `ROUND_ROBIN`/`SHUFFLED` selector). Each stub clearly displays a badge noting it will activate in a later slice.
  - `PermissionsScreen` remains a separate screen (keeping **Test Overlay**) with an optional Back arrow to `RoutineListScreen`.

## Capabilities

### New Capabilities

- `routine-scheduling`: Tracks continuous unbroken app-usage streaks (`UsageStreakTracker` + `UsageMonitor`) with strict zero-grace resets, evaluates Routines (`AppUsage` live; `TimeWindow`/`LocationGeofence`/`PhoneUnlock` stubs), enforces `frequencyPerHour` cadence and reset-on-dismiss, manages a deduped FIFO overlay queue across screen-off/lockscreen deferral, plays optional sound/vibration alerts on show, schedules a single next-wake alarm with inexact fallback, and runs `GuardService` (`specialUse`) only while at least one Routine is enabled.
- `routine-management`: Sets **Routine List** as the start screen (missing-permissions banner, enable toggles, link to separate **Permissions & reliability** screen) and provides a **Routine Editor** with `-`/`+` cooldown stepper, optional sound/vibrate toggles, working `AppUsage` installed-app picker, and persisted stub editors for `TimeWindow` (24h + `+30 min` auto-shift), multi-address `LocationGeofence` (bulk-friendly for hundreds of entries), and `PhoneUnlock` (message pool + round-robin/shuffled order).

### Modified Capabilities

- `routine-persistence`: Add `playSound`/`vibrate` on `Routine`, replace single-point `Trigger.LocationGeofence` fields with `locations: List<LocationEntry>` + `radiusMeters`, and add `Trigger.PhoneUnlock` (`NagMessage`, `MessageOrder`).
- `manual-test-overlay`: Update wording so "Test Overlay" lives on the separate **Permissions & reliability** screen (not the start screen), and add `onClosed(dismissedByUser)` post-cleanup callback.

## Impact

- **New Kotlin sources:** `engine/UsageStreakTracker.kt`, `engine/RoutineEvaluator.kt`, `system/UsageMonitor.kt`, `system/AlertNotifier.kt`, `system/AlarmScheduler.kt`, `system/AlarmReceiver.kt`, `system/BootReceiver.kt`, `system/GuardService.kt`, `ui/RoutineListScreen.kt`, `ui/RoutineEditorScreen.kt`.
- **New unit tests:** `engine/UsageStreakTrackerTest.kt`, `engine/RoutineEvaluatorTest.kt`, `data/ModelsTest.kt` (extended).
- **New resource:** `res/drawable/ic_arrow_back.xml`.
- **Modified files:** `data/Models.kt`, `overlay/OverlayController.kt`, `ReminderApp.kt`, `MainActivity.kt`, `ui/PermissionsScreen.kt`, `AndroidManifest.xml`, `res/values/strings.xml`.
- **Unchanged:** `gradle/libs.versions.toml`, `app/build.gradle.kts` (zero new dependencies), `data/RoutineStore.kt`, `data/RuntimeStateStore.kt`, `system/PermissionStatus.kt`, `overlay/OverlayCooldown.kt`.
