# Spec Delta

## ADDED Requirements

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

## MODIFIED Requirements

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

## REMOVED Requirements

### Requirement: Routine evaluation with live AppUsage, TimeWindow, and LocationGeofence
**Reason**: `Trigger.PhoneUnlock` is now live in Slice 7, replacing the scenario where `PhoneUnlock` was stubbed to `false`.
**Migration**: Replaced by `Routine evaluation across all four live triggers`.
