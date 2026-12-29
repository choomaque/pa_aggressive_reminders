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

### Requirement: Routine activation, cadence, and FIFO collision queue
The system SHALL treat disabled or triggerless Routines as inactive, evaluate triggers with flat `ALL`/`ANY` (`AppUsage` live; `TimeWindow`, `LocationGeofence`, and `PhoneUnlock` stubbed to `false` until later slices), enforce `intervalMs = 3_600_000L / frequencyPerHour.coerceIn(1, 60)` resetting only on user dismiss, and queue due collisions in a deduped, pruned FIFO list (`pendingRoutineIds`).

#### Scenario: Stub triggers do not fire in Slice 3
- **WHEN** a Routine contains only `TimeWindow`, `LocationGeofence`, or `PhoneUnlock` triggers
- **THEN** those triggers evaluate to `false` and the Routine does not show yet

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

### Requirement: Optional sound and vibration alerts on overlay display
The system SHALL play the default notification sound once, through a system notification that is removed when the overlay closes, when a Routine with `playSound = true` is newly shown (subject to notification permission, ringer mode and Do Not Disturb), and trigger a one-shot vibration when `vibrate = true` is set, leaving both silent when disabled.

#### Scenario: Alerts play only on new show
- **WHEN** a Routine overlay opens with `playSound = true` and `vibrate = true`
- **THEN** one default notification sound and one short vibration occur, and repeated `show()` calls while already visible do not replay them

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
The system SHALL schedule at most one next-wake alarm targeting `AlarmReceiver` at the earliest upcoming due interval or active-streak threshold crossing using `setExactAndAllowWhileIdle()`, falling back to `setAndAllowWhileIdle()` when `canScheduleExactAlarms()` is `false` or throws `SecurityException`, and SHALL reschedule when exact-alarm permission state changes.

#### Scenario: Missing exact-alarm permission
- **WHEN** `schedule()` runs while `AlarmManager.canScheduleExactAlarms()` is `false`
- **THEN** it schedules with `setAndAllowWhileIdle()` without crashing

#### Scenario: Single alarm replaced on schedule change
- **WHEN** Routines are edited so a different wake time becomes earliest
- **THEN** the previous alarm is replaced via the same `PendingIntent` rather than leaving orphaned alarms

### Requirement: Conditional GuardService lifecycle and reboot survival
The system SHALL run `GuardService` as a `specialUse` foreground service (`PROPERTY_SPECIAL_USE_FGS_SUBTYPE`), dynamically register `ACTION_USER_PRESENT` and `ACTION_SCREEN_OFF` (`RECEIVER_EXPORTED`, because SystemUI sends `ACTION_USER_PRESENT` under its own uid), survive reboots/app updates/clock or timezone changes via `BootReceiver`, guard `startForegroundService()` against `ForegroundServiceStartNotAllowedException`, and automatically cancel alarms and stop itself when zero Routines are enabled and no overlay is showing.

#### Scenario: Zero enabled routines stops service
- **WHEN** all Routines are disabled or deleted and no overlay is currently shown
- **THEN** `GuardService` cancels the pending alarm, stops polling, and calls `stopSelf()`, hiding its ongoing notification

#### Scenario: Enabling a routine starts service
- **WHEN** at least one Routine is saved as enabled
- **THEN** `GuardService` starts, posts its low-importance notification, and begins evaluation/scheduling

#### Scenario: Reboot with enabled routines
- **WHEN** the device finishes booting (`ACTION_BOOT_COMPLETED`), the app is updated (`ACTION_MY_PACKAGE_REPLACED`), or the system clock/timezone changes
- **THEN** `BootReceiver` triggers `GuardService` to re-evaluate Routines and reschedule the next alarm
