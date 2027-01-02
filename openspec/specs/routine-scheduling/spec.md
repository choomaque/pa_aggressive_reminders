# routine-scheduling Specification

## Purpose

Tracks continuous app-usage streaks, evaluates enabled Routines, plays optional sound/vibration alerts, manages collision queuing and screen-off deferral, schedules the next system wake alarm, and runs the `specialUse` foreground guard service whenever at least one Routine is enabled.

## Requirements

### Requirement: Strict zero-grace app-usage streak tracking
The system SHALL track continuous unbroken foreground usage across each `Trigger.AppUsage.packageNames` set from `UsageEvents` (`ACTIVITY_RESUMED`, `SCREEN_NON_INTERACTIVE`, `KEYGUARD_SHOWN`), preserving the streak across switches between target apps in the same trigger and resetting it immediately upon switching to any non-target app or turning off/locking the screen.

#### Scenario: Switching between two target apps preserves streak
- **WHEN** a trigger targets `{com.a, com.b}` and the user uses `com.a` for `3` minutes then switches directly to `com.b` for `2` minutes
- **THEN** the streak start remains at the start of `com.a` (`5` minutes continuous)

#### Scenario: Leaving target apps or locking screen resets streak
- **WHEN** a non-target app emits `ACTIVITY_RESUMED`, or the screen emits `SCREEN_NON_INTERACTIVE` or `KEYGUARD_SHOWN`
- **THEN** the streak resets to `null` immediately with zero grace period

#### Scenario: Transient activity pause within same target app does not break streak
- **WHEN** an `ACTIVITY_PAUSED` event occurs with no non-target `ACTIVITY_RESUMED`, screen-off, or keyguard event
- **THEN** the active streak stays intact

#### Scenario: Threshold reached activates trigger
- **WHEN** `nowMs - streakStartedAtMs >= thresholdMinutes.coerceAtLeast(1) * 60_000L`
- **THEN** the `AppUsage` trigger evaluates as active

### Requirement: Calendar-day time-window matching
The system SHALL evaluate `Trigger.TimeWindow` using pure `java.time` calendar-day rules (zero Android dependencies): returning `false` when `days` is empty or `start == end`; matching `day in days && start <= time < end` for same-day windows (`start < end`); and matching `day in days && (time >= start || time < end)` for overnight windows (`start > end`).

#### Scenario: Empty days or equal start and end
- **WHEN** a `TimeWindow` has `days = emptySet()` OR `start == end`
- **THEN** `isActive` returns `false` and `nextStartMillis` returns `null`

#### Scenario: Same-day start inclusive and end exclusive
- **WHEN** a `TimeWindow` is `MONDAY 09:00-17:00`
- **THEN** `isActive` is `false` at Mon `08:59:59.999`, `true` at Mon `09:00:00.000`, `true` at Mon `16:59:59.999`, and `false` at Mon `17:00:00.000`

#### Scenario: Calendar-day overnight matching
- **WHEN** a `TimeWindow` is `FRIDAY 22:00-07:00` (Saturday unchecked)
- **THEN** `isActive` is `true` at Fri `00:00`, Fri `06:59:59.999`, Fri `22:00`, and Fri `23:59:59.999`, and `false` at Fri `07:00`, Fri `21:59:59.999`, Sat `00:00`, and Sat `03:00`

### Requirement: DST-safe next-start scheduling
The system SHALL compute `TimeWindow` `nextStartMillis(trigger, now)` across day offsets `0..7` strictly after `now` using `ZonedDateTime` and `ZoneRules` (returning `null` when `days` is empty or `start == end`). Overnight midnight candidates require `end > LocalTime.MIN`; spring-forward gap starts align to `transition.instant` if still on `date` and before `end` (same-day/midnight slices); fall-back overlaps include all `ZoneRules.getValidOffsets`.

#### Scenario: Overnight midnight nextStartMillis
- **WHEN** a `TimeWindow` is `FRIDAY 22:00-07:00` and `now` is Thu `23:00`
- **THEN** `nextStartMillis` returns Fri `00:00`

#### Scenario: Overnight ending at midnight skips bogus 00:00 start
- **WHEN** a `TimeWindow` is `FRIDAY 22:00-00:00`
- **THEN** `isActive` is `false` at Fri `00:00` and `true` at Fri `22:00`, and `nextStartMillis` from Thu `23:00` returns Fri `22:00` (not Fri `00:00`)

#### Scenario: Strictly after now and week wrap
- **WHEN** `now` equals a window's exact start instant (or `00:00` for an overnight window), OR `now` is Fri `23:00` for `FRIDAY 09:00-17:00`
- **THEN** `nextStartMillis` never returns `now`, returning the next strictly later start (for `FRIDAY 09:00-17:00` at Fri `23:00`, next Fri `09:00`)

#### Scenario: DST spring-forward gap aligns to first valid instant
- **WHEN** evaluating `Europe/Madrid` on Sun `2026-03-29` (`02:00 -> 03:00`, `+01:00 -> +02:00`) from `01:59+01:00`
- **THEN** `02:30-05:00` and `02:30-03:15` both yield `2026-03-29T03:00+02:00` (where `isActive` is `true`), while `02:30-02:45` has zero valid instants on that date and advances to the next checked day

#### Scenario: DST fall-back repeated hour covers both passes
- **WHEN** evaluating `02:30-04:00` in `Europe/Madrid` on Sun `2026-10-25` (`03:00+02:00 -> 02:00+01:00`)
- **THEN** `nextStartMillis` from `01:59+02:00` returns `02:30+02:00` (earlier offset), and from `02:00+01:00` returns `02:30+01:00` (second pass)

#### Scenario: Zone where midnight shifts across DST
- **WHEN** evaluating an overnight window in `America/Havana` on Sun `2026-03-08` (`00:00 -> 01:00`, `-05:00 -> -04:00`) from Sat `23:30-05:00`
- **THEN** `22:00-07:00` returns `2026-03-08T01:00-04:00`, and `22:00-00:30` skips the empty `[00:00, 00:30)` midnight slice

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

### Requirement: Routine evaluation across all four live triggers
The system SHALL treat disabled or triggerless Routines as inactive, evaluate flat `ALL`/`ANY` across `AppUsage`, `TimeWindow`, `LocationGeofence`, and `PhoneUnlock` (`phoneUnlocked || routine.id in state.pendingUnlockRoutineIds`), enforce `intervalMs = 3_600_000L / frequencyPerHour.coerceIn(1, 60)` resetting only on user dismiss, exclude unlock-only-satisfied Routines from `intervalEnds`, and queue collisions in deduped, pruned FIFO `pendingRoutineIds`.

#### Scenario: PhoneUnlock combines with TimeWindow, LocationGeofence, and AppUsage under ALL and ANY
- **WHEN** a Routine combines a `PhoneUnlock` trigger with `TimeWindow`, `LocationGeofence`, or `AppUsage`
- **THEN** it activates under `ComboMode.ALL` only when all triggers (including an unlock event or latch) are satisfied, and under `ComboMode.ANY` when any trigger is satisfied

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

### Requirement: PhoneUnlock event latching and screen-off survival
The system SHALL evaluate `Trigger.PhoneUnlock` strictly on `Intent.ACTION_USER_PRESENT` (with no `ACTION_SCREEN_ON` fallback when lock screen security is None) and latch queued or showing unlock-triggered Routines in `pendingUnlockRoutineIds` across `ACTION_SCREEN_OFF`, dismissing only when the user taps **Close**.

#### Scenario: Unlock pulse activates PhoneUnlock routine while non-unlock evaluations do not
- **WHEN** a `PhoneUnlock`-only Routine is enabled and due
- **THEN** it evaluates to `true` on `ACTION_USER_PRESENT`, and evaluates to `false` on 15s usage polls, `ACTION_SCREEN_ON`, routine edits, alarms, and geofence updates when not already latched

#### Scenario: Throttled unlock is dropped with no wake alarm
- **WHEN** a `PhoneUnlock`-only Routine (or `ComboMode.ALL` Routine containing `PhoneUnlock`) receives `ACTION_USER_PRESENT` before `lastDismissedAtMillis + intervalMs`
- **THEN** the unlock is ignored, the Routine is neither added to `pendingRoutineIds` nor `pendingUnlockRoutineIds`, and `nextWakeAtMillis` remains `null`

#### Scenario: Queued unlock reminder survives screen-off and blocking overlays
- **WHEN** `ACTION_USER_PRESENT` arrives while another overlay (or **Test Overlay**) is already showing, and the screen turns off and back on before closing it
- **THEN** neither overlay is dismissed by `ACTION_SCREEN_OFF`, the `PhoneUnlock` Routine remains in both `pendingRoutineIds` and `pendingUnlockRoutineIds`, and it shows once the blocking overlay is closed

#### Scenario: Dismissing clears unlock latch; external detach preserves it
- **WHEN** a showing `PhoneUnlock` overlay closes with `dismissedByUser = true`
- **THEN** `lastDismissedAtMillis` is recorded and the Routine is removed from both `pendingRoutineIds` and `pendingUnlockRoutineIds`; when it closes with `dismissedByUser = false`, `lastDismissedAtMillis` is unchanged and the Routine stays latched for re-queuing without an immediate retry loop

#### Scenario: All-mode prune when companion trigger turns false
- **WHEN** a `ComboMode.ALL(PhoneUnlock, TimeWindow)` Routine is latched while inside the window, and the window closes before the overlay can be shown
- **THEN** evaluation drops the Routine from both `pendingRoutineIds` and `pendingUnlockRoutineIds`

#### Scenario: In-app PIN lock does not block unlock overlay
- **WHEN** the app's own PIN lock is enabled and locked, and the user unlocks the device while a `PhoneUnlock` Routine is due
- **THEN** the `PhoneUnlock` overlay still displays above other apps and above the locked app screen

### Requirement: PhoneUnlock rotating messages and content precedence
The system SHALL rotate `Trigger.PhoneUnlock.messages` via `ROUND_ROBIN` modulo indexing or a `SHUFFLED` shuffle-bag (each message once per cycle, no back-to-back refill repeat for pools of 2+), advance immediately when `OverlayController.show(...)` returns `true`, and display the picked `NagMessage(title, description)` verbatim whenever `PhoneUnlock` is active or latched.

#### Scenario: Shuffle-bag rotates without repeats and avoids refill collision
- **WHEN** a `PhoneUnlock` trigger with `3` messages uses `MessageOrder.SHUFFLED`
- **THEN** each cycle of `3` shown overlays displays every message exactly once, and the first message of the next cycle never matches the last message of the previous cycle

#### Scenario: Cursor advances when overlay is shown and sanitizes across edits
- **WHEN** `OverlayController.show(...)` returns `true` for a `PhoneUnlock` `NagMessage`
- **THEN** that trigger's cursor advances and persists immediately (untouched if `show(...)` returns `false` or when a Routine is disabled and re-enabled), with `ROUND_ROBIN` wrapping modulo list size and `SHUFFLED` dropping removed/duplicate indices and picking up added messages on the next refill

#### Scenario: Content precedence in ANY mode and blank descriptions
- **WHEN** a `ComboMode.ANY(PhoneUnlock, TimeWindow)` Routine fires on `ACTION_USER_PRESENT` while the `TimeWindow` is also active (or a `NagMessage` has a blank `description`)
- **THEN** the overlay displays the picked `NagMessage(title, description)` verbatim (not substituting `routine.description`) and advances that trigger's cursor; when only `TimeWindow` fires without unlock, the overlay displays `(routine.title, routine.description)` and leaves the cursor unchanged

#### Scenario: Empty message pool falls back safely
- **WHEN** a `PhoneUnlock` trigger has an empty `messages` list (e.g., from legacy or hand-edited JSON)
- **THEN** the overlay falls back to `(routine.title, routine.description)` without crashing or advancing a cursor

### Requirement: Optional sound and vibration alerts on overlay display
The system SHALL play the default notification sound once, through a system notification using the resolved displayed `(title, description)` that is removed when the overlay closes, when a Routine with `playSound = true` is newly shown (subject to notification permission, ringer mode and Do Not Disturb), and trigger a one-shot vibration when `vibrate = true` is set, leaving both silent when disabled.

#### Scenario: Alerts play only on new show
- **WHEN** a Routine overlay opens with `playSound = true` and `vibrate = true` (including when displaying a `PhoneUnlock` `NagMessage`)
- **THEN** one default notification sound (with notification title/text matching the displayed overlay title/description) and one short vibration occur, and repeated `show()` calls while already visible do not replay them

#### Scenario: Sound plays after a background start
- **WHEN** `GuardService` was started by a reboot or app update, the app has not been opened since, and a Routine with `playSound = true` is newly shown
- **THEN** the notification sound is still audible

#### Scenario: Sound notification is cleaned up
- **WHEN** the overlay closes
- **THEN** the notification posted for its sound is removed

#### Scenario: Default silent behavior
- **WHEN** `playSound` and `vibrate` are both `false` (default)
- **THEN** neither sound nor vibration plays when the overlay opens

### Requirement: Screen-off deferral and unlocked usage polling
The system SHALL NOT display a Routine overlay while the screen is off or locked (`!isInteractive || isKeyguardLocked`), SHALL pause usage polling while the screen is off (`ACTION_SCREEN_OFF`), and SHALL resume polling and re-evaluate immediately upon unlock (`ACTION_USER_PRESENT`).

#### Scenario: Screen turns off resets usage and pauses polling
- **WHEN** the screen turns off while an `AppUsage` Routine is enabled
- **THEN** polling stops until `ACTION_USER_PRESENT` and no overlay draws over the lockscreen

#### Scenario: Continuous foreground use triggers without reopening app
- **WHEN** the user stays inside a target app past `thresholdMinutes` while the screen stays unlocked and `USAGE_ACCESS` is granted
- **THEN** `GuardService` detects the threshold via its unlocked poll / next-wake alarm and displays the overlay automatically

### Requirement: Single next-wake alarm with exact-alarm fallback
The system SHALL schedule at most one next-wake alarm targeting `AlarmReceiver` at the earliest upcoming due interval, active-streak threshold crossing, or enabled `Trigger.TimeWindow` next start time using `setExactAndAllowWhileIdle()`, falling back to `setAndAllowWhileIdle()` when `canScheduleExactAlarms()` is `false` or throws `SecurityException`, and SHALL reschedule when exact-alarm permission state changes.

#### Scenario: Earliest wake across interval, usage threshold, and TimeWindow start
- **WHEN** enabled Routines produce an interval end, an active `AppUsage` threshold crossing, and a `TimeWindow` next start time
- **THEN** `nextWakeAtMillis` returns the earliest timestamp strictly greater than `nowMs`

#### Scenario: Missing exact-alarm permission
- **WHEN** `schedule()` runs while `AlarmManager.canScheduleExactAlarms()` is `false`
- **THEN** it schedules with `setAndAllowWhileIdle()` without crashing

#### Scenario: Single alarm replaced on schedule change
- **WHEN** Routines are edited so a different wake time becomes earliest
- **THEN** the previous alarm is replaced via the same `PendingIntent` rather than leaving orphaned alarms

### Requirement: Conditional GuardService lifecycle and reboot survival
The system SHALL run `GuardService` as a `specialUse` foreground service (`PROPERTY_SPECIAL_USE_FGS_SUBTYPE`), dynamically register `ACTION_USER_PRESENT` and `ACTION_SCREEN_OFF` (`RECEIVER_EXPORTED`, because SystemUI sends `ACTION_USER_PRESENT` under its own uid), survive reboots/app updates/clock or timezone changes via `BootReceiver`, guard `startForegroundService()` against `ForegroundServiceStartNotAllowedException`, and automatically cancel alarms and stop itself when zero Routines are enabled and no overlay is showing.

#### Scenario: PhoneUnlock-only routine keeps service alive with no polling and no alarm
- **WHEN** the only enabled Routine contains solely a `Trigger.PhoneUnlock` trigger
- **THEN** `GuardService` remains running in the foreground listening for `ACTION_USER_PRESENT`, runs zero usage polling, and cancels any scheduled alarm

#### Scenario: Zero enabled routines stops service
- **WHEN** all Routines are disabled or deleted and no overlay is currently shown
- **THEN** `GuardService` cancels the pending alarm, stops polling, and calls `stopSelf()`, hiding its ongoing notification

#### Scenario: Enabling a routine starts service
- **WHEN** at least one Routine is saved as enabled
- **THEN** `GuardService` starts, posts its low-importance notification, and begins evaluation/scheduling

#### Scenario: Reboot with enabled routines
- **WHEN** the device finishes booting (`ACTION_BOOT_COMPLETED`), the app is updated (`ACTION_MY_PACKAGE_REPLACED`), or the system clock/timezone changes
- **THEN** `BootReceiver` triggers `GuardService` to re-evaluate Routines and reschedule the next alarm
