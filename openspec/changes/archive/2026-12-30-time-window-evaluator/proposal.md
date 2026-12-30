# Proposal

## Why

Slice 3 delivered the live `GuardService`, `RoutineEvaluator`, and `AlarmScheduler` loop, plus an editable `Trigger.TimeWindow` editor, but `TimeWindow` triggers remain stubbed to `false` with a "Coming in Slice 4" badge. Slice 4 activates `Trigger.TimeWindow` with pure-Kotlin calendar-day evaluation and DST-safe next-start alarm scheduling so time-window-only routines run with zero polling and combo routines (`ALL`/`ANY`) can combine `TimeWindow` with `AppUsage`.

## What Changes

- **New pure-Kotlin evaluator (`engine/TimeWindowEvaluator.kt`):**
  - Calendar-day matching: empty `days` or `start == end` evaluates to `false` / `null`; same-day (`start < end`) matches `[start, end)`; overnight (`start > end`) matches `[00:00, end) U [start, 24:00)` on each checked calendar day only (e.g. `FRIDAY 22:00-07:00` covers Friday `00:00-07:00` and `22:00-24:00`, not Saturday `00:00-07:00`).
  - DST-safe `nextStartMillis(trigger, now)` scanning day offsets `0..7` with `java.time.ZonedDateTime` and `ZoneRules` (never naive `+ 86_400_000L`):
    - Aligns DST spring-forward gap starts to `transition.instant` (skipping candidates that fall off `date` or are `>= end` on a same-day / midnight slice) so `isActive(nextStart)` stays `true` and short windows like `02:30-03:15` are not missed.
    - Guards overnight midnight candidates with `trigger.end > LocalTime.MIN` so `FRIDAY 22:00-00:00` does not emit a dead `00:00` wake.
    - Uses `zone.rules.getValidOffsets(local)` so DST fall-back repeated hours emit both offsets and evaluating between passes does not miss the second activation.
    - Handles zones where midnight itself shifts across DST (e.g. `America/Havana` `00:00 -> 01:00`).
- **Evaluator integration (`engine/RoutineEvaluator.kt`):**
  - Add `zone: ZoneId = ZoneId.systemDefault()` parameter to `isRoutineActive(...)` and `evaluate(...)`.
  - Route `Trigger.TimeWindow` (currently stubbed to `false` on line 69) to `TimeWindowEvaluator.isActive(trigger, nowZoned)`.
  - Include `TimeWindowEvaluator.nextStartMillis(...)` for all `Trigger.TimeWindow` triggers on enabled routines in `nextWakeAtMillis` alongside interval ends and `AppUsage` threshold crossings.
  - Combines naturally with `AppUsage` via existing flat `ComboMode.ALL` / `ComboMode.ANY`.
- **UI cleanup (`ui/TriggerEditors.kt`):**
  - Change `Trigger.comingInSlice` for `Trigger.TimeWindow` from `4` to `null`, removing the "Coming in Slice 4" badge from the Add trigger menu, trigger cards, and trigger editor screen.
- **Documentation & verification:**
  - Clarify `Trigger.TimeWindow` KDoc in `data/Models.kt` to reflect calendar-day matching explicitly.
  - Verify `GuardService.kt` requires no polling changes (`tracksUsage` stays `false` for `TimeWindow`-only routines) and `BootReceiver.kt` / `AndroidManifest.xml` already wire `ACTION_TIME_CHANGED` (`TIME_SET`) and `ACTION_TIMEZONE_CHANGED`.
  - Add `TimeWindowEvaluatorTest.kt` and update/extend `RoutineEvaluatorTest.kt` (JVM JUnit, zero new dependencies).

## Capabilities

### New Capabilities

<!-- None; Slice 4 activates an existing trigger within established capabilities. -->

### Modified Capabilities

- `routine-scheduling`: Activate `Trigger.TimeWindow` using calendar-day matching and DST-safe `nextStartMillis` (spring-forward gap alignment, overnight `end == 00:00` guard, fall-back `getValidOffsets`), stop treating `TimeWindow` as a Slice 3 stub, and include `TimeWindow` next-start times in the single next-wake alarm calculation.
- `routine-management`: Promote `TimeWindow` from a labeled Slice 4 stub editor to a live trigger with no "Coming in Slice 4" badge (leaving `LocationGeofence` Slice 5 and `PhoneUnlock` Slice 7 as stubs).

## Impact

- **New Kotlin source:** `app/src/main/java/com/example/pa_aggressive_reminders/engine/TimeWindowEvaluator.kt`
- **Modified Kotlin sources:** `app/src/main/java/com/example/pa_aggressive_reminders/engine/RoutineEvaluator.kt`, `app/src/main/java/com/example/pa_aggressive_reminders/ui/TriggerEditors.kt`, `app/src/main/java/com/example/pa_aggressive_reminders/data/Models.kt` (KDoc only)
- **New unit test:** `app/src/test/java/com/example/pa_aggressive_reminders/engine/TimeWindowEvaluatorTest.kt`
- **Modified unit test:** `app/src/test/java/com/example/pa_aggressive_reminders/engine/RoutineEvaluatorTest.kt`
- **Verified unchanged:** `system/GuardService.kt`, `system/BootReceiver.kt`, `system/AlarmScheduler.kt`, `system/AlarmReceiver.kt`, `AndroidManifest.xml`, `res/values/strings.xml`, `gradle/libs.versions.toml`, `app/build.gradle.kts` (zero new dependencies).
