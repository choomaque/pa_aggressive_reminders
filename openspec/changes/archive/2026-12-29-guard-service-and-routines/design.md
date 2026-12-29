# Design

## Context

See [proposal.md](proposal.md) for motivation and scope. Current repo state (`com.example.pa_aggressive_reminders`):
- `data/RoutineStore.kt` and `data/RuntimeStateStore.kt` persist JSON via separate DataStore Preferences files wired in `AppContainer`.
- `overlay/OverlayController.kt` enforces the `0..60s` monotonic cooldown, intercepts Back, and cleans up via identity-guarded `teardown(...)`, needing only an `onClosed(dismissedByUser)` hook.
- `AndroidManifest.xml` already declares `SYSTEM_ALERT_WINDOW`, `PACKAGE_USAGE_STATS`, `SCHEDULE_EXACT_ALARM`, `POST_NOTIFICATIONS`, `RECEIVE_BOOT_COMPLETED`, `FOREGROUND_SERVICE`, and `FOREGROUND_SERVICE_SPECIAL_USE`. It needs `VIBRATE`, `<queries>` for launcher apps, `<service GuardService>`, and `<receiver>` entries.
- `gradle/libs.versions.toml` has Compose BOM `2026.12.00`, Material 3, `lifecycle-runtime-compose`, `datastore-preferences`, `kotlinx-serialization-json`, and `junit` (zero new dependencies needed).

## Goals / Non-Goals

**Goals:**
- Deliver an end-to-end working **`AppUsage`** trigger loop (`UsageStreakTracker` + `UsageMonitor` + unlocked polling + next-wake alarm + optional sound/vibrate alerts + `GuardService`).
- Keep `UsageStreakTracker` and `RoutineEvaluator` pure Kotlin for thorough JVM unit tests.
- Persist and expose clean stub editors for `TimeWindow` (Slice 4), multi-address `LocationGeofence` (Slice 5, ready for hundreds of addresses), and `PhoneUnlock` (Slice 7, rotating message pool).
- Keep navigation minimal (Compose state routing in `MainActivity`, no Navigation Compose or `material-icons-extended`).

**Non-Goals:**
- Active runtime evaluation for `TimeWindow` (Slice 4), `LocationGeofence` (Slice 5 — note Play Services' **100-geofence-per-app limit** requires closest-N dynamic swapping there), or `PhoneUnlock` (Slice 7).
- PIN lock screen (Slice 6).
- Geocoding raw text addresses or calling Google Play Services in Slice 3.

## Architecture & Flow

```text
[MainActivity (simple Screen enum)]
   |-- Screen.RoutineList (default start screen)
   |-- Screen.RoutineEditor(routineId: String?)
   |      * Working: AppUsage (searchable app picker + threshold min)
   |      * Controls: [-] [cooldown] [+], Play sound, Vibrate, ALL/ANY
   |      * Stubs (persisted, inactive until later slices):
   |          - TimeWindow (24h HH:mm, +30 min auto-shift)
   |          - LocationGeofence (hundreds of addresses + bulk paste)
   |          - PhoneUnlock (message list + ROUND_ROBIN / SHUFFLED)
   +-- Screen.Permissions (keeps Test Overlay + Back arrow)
            |
            v
     [RoutineStore] --(Flow)--> [GuardService (specialUse FGS)] <-- [BootReceiver]
                                    |  * dynamic ACTION_USER_PRESENT + ACTION_SCREEN_OFF
                                    |  * unlocked poll (15s) ONLY when AppUsage enabled
                                    |  * stops self if 0 enabled routines & no overlay shown
                                    |
                                    +--> [UsageMonitor] --> [UsageStreakTracker] (pure Kotlin)
                                    +--> [RuntimeStateStore]
                                    +--> [RoutineEvaluator] (pure Kotlin)
                                    +--> [AlarmScheduler] ----> [AlarmReceiver]
                                    +--> [AlertNotifier] (optional one-shot sound + vibrate)
                                    +--> [OverlayController.show(..., onClosed)]
```

## Decisions

1. **Data model updates in `Models.kt` (no backward-compat migration baggage needed pre-Slice 3 editor)**
   - `Routine`: add `val playSound: Boolean = false`, `val vibrate: Boolean = false`.
   - `Trigger.LocationGeofence`: replace single lat/lng fields with:
     ```kotlin
     @Serializable
     data class LocationEntry(
         val id: String = UUID.randomUUID().toString(),
         /** Raw address, "lat,lng", or Google Maps URL entered by the user. */
         val addressOrCoords: String,
         val label: String = "",
         val latitude: Double? = null,
         val longitude: Double? = null,
     )

     @Serializable
     @SerialName("location_geofence")
     data class LocationGeofence(
         override val id: String = UUID.randomUUID().toString(),
         val locations: List<LocationEntry> = emptyList(),
         val radiusMeters: Float = 100f,
     ) : Trigger
     ```
     Using a `List<LocationEntry>` lets the user store hundreds of Estanco/Tabacos shops in one trigger with no arbitrary cap. In the UI dialog, show counts, add/remove, and a **bulk multi-line paste** text box so entering hundreds of lines is practical; display entries in a bounded `LazyColumn` (never a giant unvirtualized `Column`).
   - `Trigger.PhoneUnlock`:
     ```kotlin
     @Serializable
     enum class MessageOrder { ROUND_ROBIN, SHUFFLED }

     @Serializable
     data class NagMessage(
         val title: String,
         val description: String = "",
     )

     @Serializable
     @SerialName("phone_unlock")
     data class PhoneUnlock(
         override val id: String = UUID.randomUUID().toString(),
         val messages: List<NagMessage> = emptyList(),
         val order: MessageOrder = MessageOrder.ROUND_ROBIN,
     ) : Trigger
     ```
   - `RuntimeState` stays unchanged in Slice 3 (`usageStreakStartedAtMillis` is already present!). Slice 7 will add rotation index persistence when `PhoneUnlock` goes live.

2. **Pure-Kotlin `UsageStreakTracker` + thin `UsageMonitor` wrapper**
   - `UsageEventRecord(val timeEpochMs: Long, val type: UsageEventType, val packageName: String?)` with enum `ACTIVITY_RESUMED`, `SCREEN_NON_INTERACTIVE`, `KEYGUARD_SHOWN`, `OTHER`.
   - `UsageStreakTracker.applyEvents(triggers: List<Trigger.AppUsage>, currentStreaks: Map<String, Long>, events: List<UsageEventRecord>): Map<String, Long>`:
     - Sorts/processes events chronologically.
     - On `SCREEN_NON_INTERACTIVE` or `KEYGUARD_SHOWN`: clears all active streaks (`emptyMap()`).
     - On `ACTIVITY_RESUMED` with non-null `packageName`:
       - For each `AppUsage` trigger: if `packageName in trigger.packageNames`, keep existing start timestamp or start at `event.timeEpochMs`; otherwise remove `trigger.id` from the map.
     - Transient `ACTIVITY_PAUSED` / `OTHER` events are ignored so intra-app activity transitions never falsely break a streak.
     - *Note:* `TYPE_APPLICATION_OVERLAY` does not emit `ACTIVITY_RESUMED` for our own package, so showing a nag overlay over a target app preserves the streak automatically.
   - `UsageMonitor(context: Context)`:
     - Checks `AppOpsManager` usage access first; if missing, returns `currentStreaks` untouched without throwing.
     - Queries `UsageStatsManager.queryEvents(fromMs, nowMs)` where `fromMs = lastQueriedAtMs` (or on cold start / `lastQueriedAtMs == 0`, replays lookback `(maxThresholdMinutes + 5) * 60_000L` capped at `24h` so a streak that began before `GuardService` restarted is still captured accurately!).
     - Keeps `lastQueriedAtMs` in memory (bounded overlap of e.g. `-1_000L` ms? Safe because keeping an existing streak start is idempotent, though watch out for replaying an old non-target resume after a newer target resume — strictly advance `lastQueriedAtMs = max(lastQueriedAtMs, event.timeEpochMs + 1)`!).
   - Installed apps list helper (`loadLaunchableApps(context)`): queries `PackageManager.queryIntentActivities(Intent(ACTION_MAIN).addCategory(CATEGORY_LAUNCHER), 0)` backed by `<queries>` in `AndroidManifest.xml`, sorted by label (`displayLabel`, `packageName`), excluding our own `packageName` so the user doesn't accidentally nag themselves inside the editor.

3. **Pure-Kotlin `RoutineEvaluator` contract**
   - `intervalMillis(frequencyPerHour: Int): Long = 3_600_000L / frequencyPerHour.coerceIn(1, 60)`.
   - `isRoutineActive(routine, state, nowMs)`: `false` if `!routine.enabled || routine.triggers.isEmpty()`; `Trigger.AppUsage` -> `state.usageStreakStartedAtMillis[id]?.let { nowMs - it >= thresholdMinutes.coerceAtLeast(1) * 60_000L } == true`; `TimeWindow`, `LocationGeofence`, and `PhoneUnlock` -> `false` (stubs). Combined via `all` (`ALL`) or `any` (`ANY`).
   - `evaluate(routines, state, nowMs, currentlyShowingRoutineId, canShowOverlay)` returns `EvalResult(routineToShow, updatedState, nextWakeAtMillis)`:
     1. Prune `state.pendingRoutineIds` to distinct IDs of existing, currently active routines excluding `currentlyShowingRoutineId`.
     2. Append active routines not showing or queued where `lastDismissed == null || nowMs - lastDismissed >= intervalMillis(routine.frequencyPerHour)`.
     3. If `canShowOverlay && currentlyShowingRoutineId == null && pending.isNotEmpty()`, `routineToShow = first` (kept in `pendingRoutineIds` until `markDismissed` or pruning so external detach doesn't lose it).
     4. `nextWakeAtMillis`: minimum across enabled routines of:
        - `lastDismissed + intervalMillis(...)` (active routine not showing/queued, if `> nowMs`).
        - `streakStart + thresholdMinutes.coerceAtLeast(1) * 60_000L` (active unbroken `AppUsage` streak not yet at threshold, if `> nowMs`).
   - `markDismissed(state, routineId, nowMs)`: updates `lastDismissedAtMillis[routineId] = nowMs` and removes `routineId` from `pendingRoutineIds`.

4. **`AlertNotifier` (optional one-shot sound & vibration)**
   - Triggered by `GuardService` **only** when `overlayController.show(...)` returns `true` for a newly shown Routine (never replayed on duplicate `show()`).
   - `playSound`: posts a notification on its own channel `reminder_alerts` (`IMPORTANCE_DEFAULT`, default sound, channel vibration off) inside `try/catch`, so the system plays the sound. `GuardService` removes it as soon as the overlay closes for any reason. Playing a `Ringtone` directly was rejected: Android 17 mutes the app's own audio while the service was started in the background (reboot, app update) and the app hasn't been opened since; confirmed on the S23.
   - Consequences: the sound needs `POST_NOTIFICATIONS`, and it follows the ringer mode, Do Not Disturb and the user's settings for that channel.
   - `vibrate`: uses `VibratorManager.defaultVibrator.vibrate(VibrationEffect.createOneShot(400L, VibrationEffect.DEFAULT_AMPLITUDE))` inside `try/catch`. Requires normal `<uses-permission android:name="android.permission.VIBRATE" />`.

5. **`OverlayController.show(..., onClosed)` invoked after teardown**
   - Trailing default parameter `onClosed: ((dismissedByUser: Boolean) -> Unit)? = null`.
   - `true` only on enabled Close click; `false` on `dismiss()` and external `onViewDetachedFromWindow`.
   - Called **after** `activeOverlay = null`, `release()`, and `removeView(...)` so the next queued overlay can immediately show.

6. **`GuardService` (`specialUse`), unlocked poll & `AlarmScheduler`**
   - Manifest declares `android:foregroundServiceType="specialUse"` + `<property android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE" android:value="..." />`.
   - Creates `guard_status` (`IMPORTANCE_LOW`) channel and calls `startForeground(..., FOREGROUND_SERVICE_TYPE_SPECIAL_USE)` immediately in `onCreate()`.
   - Dynamically registers `ACTION_USER_PRESENT` + `ACTION_SCREEN_OFF` with `Context.RECEIVER_EXPORTED` in `onCreate()`, unregisters in `onDestroy()`.
   - Runs a lightweight polling coroutine (`delay(15_000L)`) **only** when `powerManager.isInteractive && !keyguardManager.isKeyguardLocked` AND at least one enabled Routine contains an `AppUsage` trigger AND `USAGE_ACCESS` is granted; cancels it immediately on `ACTION_SCREEN_OFF` (zero screen-off battery drain) and restarts + evaluates immediately on `ACTION_USER_PRESENT`.
   - Stops cleanly (`alarmScheduler.cancel()` + stop polling + `stopSelf()`) when `routines.none { it.enabled } && shownRoutineId == null`.
   - If the currently-shown Routine is disabled or deleted, clears `shownRoutineId` and calls `overlayController.dismiss()` (`dismissedByUser = false`).
   - Serializes `evaluateNow()` with a `Mutex` on `CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)`.
   - `AlarmScheduler` keeps a single `PendingIntent` (`requestCode = 0`, `FLAG_UPDATE_CURRENT or FLAG_IMMUTABLE`), `setExactAndAllowWhileIdle()` with `setAndAllowWhileIdle()` fallback.
   - `AlarmReceiver` and `BootReceiver` are `android:exported="false"` and forward straight to `GuardService.start(context)` inside `try/catch(ForegroundServiceStartNotAllowedException)`.

7. **Routine Editor UX specifics**
   - Cooldown control: horizontal `Row` with `OutlinedButton("-")` (decrement by `1`, min `0`), compact numeric `OutlinedTextField` (digits only, clamped `0..60`), and `OutlinedButton("+")` (increment by `1`, max `60`).
   - `playSound` and `vibrate`: two independent `Switch` rows (default off).
   - Stub trigger dialogs clearly display a small `"Coming in Slice X (saved now, inactive)"` label:
     - `TimeWindow`: 24h `HH:mm` + `is24Hour = true`, `+30 min` auto-shift on `start == end`, save guard on equal times or empty days.
     - `LocationGeofence`: shared `radiusMeters` field, single-address add + **multi-line bulk paste** (splits on `\n`, trims, drops blanks, deduplicates preserving order), count header (`"250 locations"`), and bounded `LazyColumn` preview with delete per item and "Clear all".
     - `PhoneUnlock`: `ROUND_ROBIN` / `SHUFFLED` segmented selector + list of `(title, description)` `NagMessage` items (add/edit/remove).

## Risks / Trade-offs

- **[Play Services 100-geofence hard limit in Slice 5]** → Storing hundreds of `LocationEntry` items in `RoutineStore` works effortlessly now (JSON is tiny: ~25 KB for 300 shops). Slice 5 must dynamically register the nearest ~90 locations as OS geofences and swap as the user moves.
- **[`UsageEvents` lookback window on cold restart]** → Bounded lookback (`maxThreshold + 5 min`, capped at `24h`) recovers an ongoing streak after service restart; if the user opened an app >24h ago straight, streak starts from the lookback start (acceptable edge case).
- **[One UI `RECEIVER_NOT_EXPORTED` delivery]** → Confirmed on the S23: `ACTION_USER_PRESENT` is sent by SystemUI (uid 10041, not the system uid), so a non-exported receiver never gets it and polling did not resume after unlock. The receiver uses `RECEIVER_EXPORTED`; only the system may send these protected actions.
- **[Large `LocationEntry` list rendering]** → Always use `LazyColumn` inside the `LocationGeofence` dialog/editor so hundreds of entries stay smooth at 60/120 Hz.
- **[External detach loop]** → On `dismissedByUser = false`, `GuardService` schedules `nextWakeAtMillis` instead of calling `evaluateNow()` synchronously.
- **[`AppUsage` polling latency]** → `15s` unlocked poll + exact threshold alarm balances responsiveness with battery; pausing on `ACTION_SCREEN_OFF` avoids overnight wakeups.
