# Spec Delta

## ADDED Requirements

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

### Requirement: Live routine evaluation, cadence, and FIFO collision queue
The system SHALL treat disabled or triggerless Routines as inactive, evaluate triggers with flat `ALL`/`ANY` (`AppUsage` and `TimeWindow` live using a caller-supplied `ZoneId` defaulting to `ZoneId.systemDefault()`; `LocationGeofence` and `PhoneUnlock` stubbed to `false` until later slices), enforce `intervalMs = 3_600_000L / frequencyPerHour.coerceIn(1, 60)` resetting only on user dismiss, and queue due collisions in a deduped, pruned FIFO list (`pendingRoutineIds`).

#### Scenario: Remaining stub triggers do not fire yet
- **WHEN** a Routine contains only `LocationGeofence` or `PhoneUnlock` triggers
- **THEN** those triggers evaluate to `false` and the Routine does not show yet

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

## MODIFIED Requirements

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

## REMOVED Requirements

### Requirement: Routine activation, cadence, and FIFO collision queue
**Reason**: `Trigger.TimeWindow` is now live in Slice 4, so the old requirement text and its `"Stub triggers do not fire in Slice 3"` scenario no longer apply.
**Migration**: Replaced by `Live routine evaluation, cadence, and FIFO collision queue`.
