# Design

## Context

See [proposal.md](proposal.md) for motivation. Current repo baseline:
- Empty No-Activity Views template: `app/src/main/java/com/example/pa_agressive_reminders/` contains no files.
- AGP `9.5.3`, Gradle `9.6.0`, daemon JVM `25`, Java target `11`, `compileSdk = release(37)` (raised to `37.1` by this change; see Slice 1 Implementation Notes), `minSdk = 37`, `targetSdk = 37`.
- AGP 9.x includes **built-in Kotlin**—do **not** apply `org.jetbrains.kotlin.android`. Only apply `org.jetbrains.kotlin.plugin.compose` and `org.jetbrains.kotlin.plugin.serialization`.
- Target device: personal sideloaded install on a Samsung Galaxy S23 running One UI based on Android 17 (API 37). No Google Play distribution.

## Goals / Non-Goals

**Goals:**
- Produce a minimal, idiomatic Kotlin + Jetpack Compose scaffold with zero unnecessary frameworks (no Hilt, no Room/KSP, no multi-module split, no Navigation library in v1).
- Document all 8 locked architecture decisions and the 7-slice roadmap so future OpenSpec changes stay consistent.
- Ship Slice 1 as a runnable, S23-testable APK: data model, two DataStore files, Permissions & Samsung reliability screen, and a manual full-screen `TYPE_APPLICATION_OVERLAY` smoke test.

**Non-Goals:**
- Cooldown timer, Back-button lock, foreground service (`GuardService`), `AlarmScheduler`, `RoutineEvaluator`, `UsageMonitor`, geofences, `BootReceiver`, routine CRUD UI, PIN dial, and OwnDroid docs (Slices 2–7).
- Google Play policy compliance, multi-user accounts, cloud sync, or localization.

## Architecture Blueprint (Full 7-Slice Target)

```text
app/src/main/java/com/example/pa_agressive_reminders/
├── ReminderApp.kt                  # Application class holding simple AppContainer
├── MainActivity.kt                 # Single Compose Activity (hosts PinGate in Slice 6)
├── data/
│   ├── Models.kt                   # Routine, Trigger, ComboMode, PinRecord, RuntimeState
│   ├── RoutineStore.kt             # DataStore ("routines") + kotlinx.serialization JSON
│   └── RuntimeStateStore.kt        # DataStore ("runtime_state") for ticks/queue/geofences
├── engine/                         # Added in Slices 3–5
│   ├── RoutineEvaluator.kt
│   ├── TimeWindowEvaluator.kt
│   ├── UsageMonitor.kt
│   ├── AlarmScheduler.kt
│   └── GeofenceManager.kt
├── overlay/
│   └── OverlayController.kt        # WindowManager addView/removeView (XML layout)
├── security/                       # Added in Slice 6
│   └── PinLockManager.kt
├── system/
│   ├── PermissionStatus.kt         # Live checks + Settings intents + fallbacks
│   ├── GuardService.kt             # Added in Slice 3 (specialUse FGS)
│   ├── AlarmReceiver.kt            # Added in Slice 3
│   ├── GeofenceReceiver.kt         # Added in Slice 5
│   └── BootReceiver.kt             # Added in Slice 3
└── ui/
    ├── theme/Theme.kt              # Material 3 theme
    ├── PermissionsScreen.kt        # Slice 1 start screen
    ├── RoutineListScreen.kt        # Added in Slice 3
    ├── RoutineEditorScreen.kt      # Added in Slice 3
    ├── PinDialScreen.kt            # Added in Slice 6
    └── PinSettingsScreen.kt        # Added in Slice 6
```

```text
  [MainActivity (Compose UI)]
       │
       ├──► PinLockManager (Slice 6) ──► DataStore (salted PBKDF2 PIN hash + backoff)
       │         │ (locks entire UI; FLAG_SECURE; overlays keep running)
       │         ▼
       │    RoutineList / RoutineEditor / PermissionsScreen / PinSettings
       ▼
  [RoutineStore ("routines")]               [GeofenceManager] ──► GeofencingClient
       │                                                                 │
       ▼                                                                 ▼
  [GuardService (specialUse)] ◄── [BootReceiver]                 [GeofenceReceiver]
       │              │                                                  │
       │              ▼                                                  ▼
       │       [UsageMonitor] ──► [RuntimeStateStore ("runtime_state")]
       │              │                     │
       ▼              └──────────► [RoutineEvaluator] ◄──────────────────┘
  [AlarmScheduler]                        │
       │                                  ▼
       └──► [AlarmReceiver] ────► [OverlayController] ──► WindowManager (XML View)
```

## Decisions

All 8 design decisions locked during exploration:

1. **SDK levels (`minSdk = 37`, `targetSdk = 37`)** — Personal S23-only build targeting Android 17 directly. *Alternative considered:* `minSdk = 35` for older emulators (rejected as unnecessary for personal device).
2. **Persistence (DataStore Preferences + `kotlinx.serialization` JSON)** — Three clean boundaries: `routines` JSON blob, `runtime_state` JSON/keys (separate DataStore file so background ticks never race with editor writes), and `pin_prefs` (added in Slice 6). `android:allowBackup="false"` keeps everything local. *Alternative considered:* Room (rejected to avoid SQL/KSP/migration boilerplate for <100 routines).
3. **Overlay UI (XML View via `LayoutInflater` inside `WindowManager`)** — `res/layout/overlay_nag.xml` inflated directly by `OverlayController`. *Alternative considered:* `ComposeView` in `WindowManager` (rejected due to fragile manual `LifecycleOwner`/`SavedStateRegistryOwner` wiring inside a `Service`).
4. **Time-bound trigger (Structured window: days of week + start/end `HH:MM`)** — Pure Kotlin evaluator supporting overnight wrap (e.g., `22:00–07:00`). *Alternative considered:* cron + duration or start/end cron pair with `cron-utils` (rejected for awkward mobile UX and heavy dependency).
5. **Combination mode & cadence (`ALL` / `ANY` flat toggle; reset interval on dismiss)** — `0` triggers = inactive. `intervalMs = 3_600_000L / frequencyPerHour` (clamp `frequencyPerHour` to `1..60`). Becoming active fires immediately unless last dismissed `< intervalMs` ago. *Alternative considered:* nested boolean groups (deferred), reset on show (rejected to preserve breathing room after cooldown), reset on dropout (rejected to avoid delaying low-frequency nags).
6. **Collisions & screen-off (FIFO queue; defer while screen off, re-evaluate on `ACTION_USER_PRESENT`)** — Single overlay at a time; duplicates skipped; dequeued item re-checked for active triggers before display. Re-evaluating on unlock avoids covering the lockscreen PIN pad and sidesteps Doze throttling of `setExactAndAllowWhileIdle()`. *Alternative considered:* wake lock over lockscreen (rejected for battery drain).
7. **App-usage timer (`UsageStatsManager.queryEvents()`, strict zero-grace)** — Any switch away from the trigger's target app list or screen-off resets the continuous streak to `0`. Switching between target apps in the same trigger keeps the streak alive. Note: `TYPE_APPLICATION_OVERLAY` does not pause the underlying Activity, so showing a nag does not artificially break the streak. *Alternative considered:* `queryUsageStats()` (too coarse) and 15s grace window (rejected by user in favor of strictness).
8. **PIN lock (4–8 digits, full-app lock, `PBKDF2WithHmacSHA256`)** — Locks entire app UI (including Permissions screen) on launch/resume while background nag overlays continue normally; auto-locks after `30s` in background or immediately on screen-off; explicit Submit button (never auto-submits, avoiding length leakage); double-confirm on setup; current PIN required to change/disable; backoff starts at `30s` after `5` failed attempts, doubling to a `15 min` cap (persisted in DataStore); `FLAG_SECURE` applied to the PIN window (required on Android 17 to block Content Capture as well as Recents previews). Standard JDK `SecretKeyFactory` avoids extra crypto dependencies; Tink envelope encryption remains optional for later.

### Slice 1 Implementation Notes
- **Version catalog additions:** `androidx.compose:compose-bom:2026.12.00`, `compose-ui`, `compose-ui-tooling-preview`, `compose-material3`, `androidx.activity:activity-compose:1.13.1`, `androidx.lifecycle:lifecycle-runtime-compose:2.11.1`, `androidx.datastore:datastore-preferences:1.3.0`, `org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0`, bump `core-ktx` to `1.20.0`, add plugins `org.jetbrains.kotlin.plugin.compose` and `org.jetbrains.kotlin.plugin.serialization` at Kotlin `2.4.10`.
- **Kotlin `2.4.10`, not AGP's bundled `2.2.10`:** `kotlinx-serialization-json:1.13.0` brings in Kotlin stdlib `2.4.10`, whose metadata the bundled compiler cannot read. The root `build.gradle.kts` raises built-in Kotlin with a `buildscript` classpath dependency on `org.jetbrains.kotlin:kotlin-gradle-plugin`. The `kotlin` version in `libs.versions.toml` drives this and both compiler plugins, so they always match.
- **`compileSdk = 37.1`:** Compose BOM `2026.12.00` refuses to build against `37.0`. `minSdk` and `targetSdk` stay at `37`.
- **Manifest permissions declared upfront** (so Slice 1's Permissions screen can inspect and link to all of them): `SYSTEM_ALERT_WINDOW`, `PACKAGE_USAGE_STATS` (`tools:ignore="ProtectedPermissions"`), `SCHEDULE_EXACT_ALARM`, `POST_NOTIFICATIONS`, `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`, `ACCESS_BACKGROUND_LOCATION`, `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `RECEIVE_BOOT_COMPLETED`. Keep `<service>` and `<receiver>` registrations for Slices 3–5 so no stub components sit declared before implementation.
- **No `MainActivity` inheritance from `AppCompatActivity`:** use `ComponentActivity` with `enableEdgeToEdge()` and a Material 3 Compose theme. Update `themes.xml` to a simple DayNight NoActionBar parent (e.g., `android:Theme.Material.DayNight.NoActionBar`) or `Theme.Material3.DayNight.NoActionBar` so Compose draws cleanly with zero legacy ActionBar.
- **Manual Test Overlay (Slice 1):** `OverlayController` uses `WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY`, `MATCH_PARENT`, `FLAG_LAYOUT_IN_SCREEN` (so edge-to-edge behavior on the S23 can be tested right away). Keep Close enabled immediately in Slice 1; cooldown and Back interception arrive in Slice 2.

### 7-Slice Vertical Roadmap
1. **Slice 1 (this change):** Scaffold, Compose/DataStore setup, models, Permissions & Samsung screen, manual test overlay.
2. **Slice 2:** `OverlayController` cooldown countdown, disabled Close button until `0s`, Back-button intercept, S23 inset/rotation polish.
3. **Slice 3:** `GuardService` (`specialUse` + `PROPERTY_SPECIAL_USE_FGS_SUBTYPE`), `AlarmScheduler`, `AlarmReceiver`, `BootReceiver`, `RoutineEvaluator`, `UsageStreakTracker` + `UsageMonitor` (`UsageEvents` strict zero-grace tracker + installed-app picker UI), FIFO queue, `ACTION_USER_PRESENT` / `ACTION_SCREEN_OFF` handling, optional `playSound` / `vibrate`, Routine List/Editor CRUD UI (`-`/`+` cooldown stepper, working `AppUsage` trigger, editable persisted stubs for `TimeWindow`, multi-address `LocationGeofence`, and `PhoneUnlock` rotating messages), JVM unit tests.
4. **Slice 4:** `TimeWindowEvaluator` (calendar-day overnight matching, DST-safe `nextStartMillis`) wired into `RoutineEvaluator` and `AlarmScheduler`.
5. **Slice 5:** `GeofenceManager` (`play-services-location:21.4.0`), `GeofenceReceiver`, coordinate + Google Maps URL / address geocoding, dynamic closest-N registration to handle hundreds of locations (e.g., Estanco/Tabacos shops) within Play Services' 100-geofence-per-app limit, boot/launch re-registration.
6. **Slice 6:** `PinLockManager`, `PinDialScreen`, `PinSettingsScreen`, `FLAG_SECURE`, auto-lock timer, persisted exponential backoff.
7. **Slice 7:** `PhoneUnlock` trigger implementation — fire on `ACTION_USER_PRESENT` with multiple `(title, description)` message variants shown in `ROUND_ROBIN` or `SHUFFLED` order (persisting rotation state in `RuntimeState`).

## Risks / Trade-offs

- **[Kotlin version mismatch]** → A library built with a newer Kotlin than the project's compiler fails with "compiled with an incompatible version of Kotlin", even though Gradle sync succeeds. Raise the single `kotlin` version in `libs.versions.toml`, and check with a real compile rather than a sync.
- **[API 35+ background FGS start restriction]** → `SYSTEM_ALERT_WINDOW` alone does *not* allow starting `GuardService` from the background unless an overlay is visible. Rely on `BOOT_COMPLETED`, `ACTION_MY_PACKAGE_REPLACED`, exact alarms, geofence events, activity launch, and unrestricted battery optimization (`specialUse` is permitted from `BOOT_COMPLETED`).
- **[Samsung One UI background killing]** → Even with `specialUse`, One UI sleeps apps unless Battery is set to **Unrestricted** and the app is excluded from Sleeping/Deep Sleeping Apps. Slice 1 surfaces this checklist directly on the start screen.
- **[`SCHEDULE_EXACT_ALARM` not pre-granted on sideload]** → Slice 1 checks `canScheduleExactAlarms()` and links directly to `Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM`.
- **[`ACCESS_BACKGROUND_LOCATION` two-step grant]** → Android requires `ACCESS_FINE_LOCATION` first before offering "Allow all the time" in Settings; Slice 1 gates the background button accordingly.
- **[Sideloaded APK on non-API-37 device]** → `minSdk = 37` prevents install on anything below Android 17 (intentional per Decision #1).
- **[Non-even `frequencyPerHour` rounding]** → Integer division `3_600_000L / frequencyPerHour` introduces sub-millisecond drift, negligible for human reminders; validate `frequencyPerHour` in `1..60`.
- **[Android 17 `FLAG_SECURE` requirement]** → `setContentCaptureEnabled(false)` no longer blocks Content Capture on API 37; `PinDialScreen` (Slice 6) must set `FLAG_SECURE`.
- **[`TYPE_APPLICATION_OVERLAY` is not a kiosk lock]** → Users can still pull down the notification shade, press Home/Recents, or force-stop via Settings; OS-level lockdown is out of scope for the v1 roadmap.
- **[Play Services 100-geofence limit]** → Slice 5 must dynamically register the closest ~90 locations and swap as the user moves rather than registering hundreds of addresses at once.

## Open Questions

- Resolved: AGP `9.5.3` bundles Kotlin `2.2.10`; the project overrides it with `2.4.10` (see Slice 1 Implementation Notes).
- Resolved: `app_name` is now `"Agressive Reminders"`.
