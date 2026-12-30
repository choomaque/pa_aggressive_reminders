# Design

## Context

See [proposal.md](proposal.md) for motivation and scope. Current codebase state:
- `engine/RoutineEvaluator.kt` is already pure Kotlin (zero Android imports). Its `isTriggerActive` branch stubs `Trigger.TimeWindow`, `Trigger.LocationGeofence`, and `Trigger.PhoneUnlock` to `false` on **line 69** (note: line 64 is `markDismissed`).
- `ui/TriggerEditors.kt` defines `Trigger.comingInSlice` (lines 77–83) returning `4` for `Trigger.TimeWindow`. Three UI sites read it: `TriggerEditorScaffold` (`TriggerEditors.kt:169`), `TriggerCard` (`RoutineEditorScreen.kt:265`), and `AddTriggerButton` (`RoutineEditorScreen.kt:283`). `R.string.trigger_stub` stays for `LocationGeofence` (5) and `PhoneUnlock` (7).
- `system/GuardService.kt` (lines 109–143) sets `tracksUsage = usageTriggers.isNotEmpty() && permissions.isGranted(AppPermission.USAGE_ACCESS)` and runs `if (tracksUsage && isUnlocked()) startPolling() else stopPolling()`. For `TimeWindow`-only routines, `tracksUsage` is already `false`, yielding zero `UsageMonitor` queries and zero 15s polling — pure exact-alarm wakeup.
- `system/BootReceiver.kt` listens to `Intent.ACTION_BOOT_COMPLETED`, `Intent.ACTION_MY_PACKAGE_REPLACED`, `Intent.ACTION_TIME_CHANGED` (`"android.intent.action.TIME_SET"`), and `Intent.ACTION_TIMEZONE_CHANGED`, matching `AndroidManifest.xml` (lines 65–73), and forwards to `GuardService.start(context)`.
- `app/src/test/.../engine/RoutineEvaluatorTest.kt` has `stubTriggersNeverActivate()` (lines 50–61), which currently asserts `Trigger.TimeWindow` is inactive for both `ALL` and `ANY` and must be updated.
- `data/Models.kt` (line 58) KDoc on `Trigger.TimeWindow` reads `Wraps overnight when [end] is before [start], e.g. 22:00-07:00.`, which is mildly ambiguous under calendar-day matching.

## Goals / Non-Goals

**Goals:**
- Implement `TimeWindowEvaluator` as a pure-Kotlin `java.time` object where `nextStartMillis` agrees with `isActive` across normal days, overnight windows (including `end == 00:00`), week wraps, DST spring-forward gaps, DST fall-back overlaps, and midnight-shifting zones.
- Keep `RoutineEvaluator` deterministic in unit tests via a default `zone: ZoneId = ZoneId.systemDefault()` parameter while leaving `GuardService` call sites unchanged.
- Remove all Slice 4 stub badges for `Trigger.TimeWindow` via a single-line change in `TriggerEditors.kt`.

**Non-Goals:**
- Changes to `GuardService`, `BootReceiver`, `AlarmScheduler`, `AlarmReceiver`, `AndroidManifest.xml`, `strings.xml`, or Gradle dependencies.
- Special-casing `00:00-23:59` as 24/7 (UI picker has 1-minute resolution; `[start, end)` remains end-exclusive).
- Auto-dismissing an already-displayed overlay at `TimeWindow.end`.
- `LocationGeofence` (Slice 5), PIN lock (Slice 6), or `PhoneUnlock` (Slice 7).

## Architecture & Flow

```text
BootReceiver (BOOT / REPLACED / TIME_SET / TIMEZONE_CHANGED)
AlarmReceiver (exact alarm or setAndAllowWhileIdle fallback)
Screen events (USER_PRESENT / SCREEN_OFF / SCREEN_ON)
RoutineStore.routines Flow
        |
        v
GuardService.evaluateNow()
  tracksUsage = any AppUsage && USAGE_ACCESS
    |-- false (TimeWindow-only): no UsageMonitor, stopPolling()
    +-- true  (AppUsage or combo): updateStreaks(), 15s unlocked poll
        |
        v
RoutineEvaluator.evaluate(..., zone = ZoneId.systemDefault())
  nowZoned = Instant.ofEpochMilli(nowMs).atZone(zone)
  isActive:
    TimeWindow -> TimeWindowEvaluator.isActive(trigger, nowZoned)
    AppUsage   -> streak elapsed >= threshold
    Location / PhoneUnlock -> false
  nextWakeAtMillis = min(> nowMs) of:
    - intervalEnds       (active non-pending routines)
    - thresholdCrossings (enabled AppUsage triggers with active streak)
    - timeWindowStarts   (enabled TimeWindow triggers via nextStartMillis)
        |
        v
AlarmScheduler.schedule(nextWakeAtMillis)  (single PendingIntent)
```

## Decisions

1. **Calendar-day matching (confirmed):**
   - Empty `days` or `start == end` -> `false` / `null`.
   - Same-day (`start < end`): `day in days && time >= start && time < end`.
   - Overnight (`start > end`): `day in days && (time >= start || time < end)`, so `FRIDAY 22:00-07:00` covers Friday `00:00-07:00` and `22:00-24:00` only; Saturday `00:00-07:00` is off unless Saturday is checked.
   - Rationale: matches each checked day independently without cross-midnight spillover ambiguity in the UI chips.

2. **DST spring-forward gap alignment via `ZoneRules.getTransition` (Option B, confirmed):**
   - Alternative considered (rejected): calling `ZonedDateTime.of(date, start, zone)` directly shifts `02:30` to `03:30+02:00` on `Europe/Madrid` Sun `2026-03-29` (`02:00 -> 03:00`). Because `isActive` checks `localTime >= 02:30`, real time is already active at `03:00+02:00` — waking at `03:30` is 30 min late for `02:30-05:00` and misses `02:30-03:15` completely.
   - Chosen approach: when `rules.getTransition(local)` is a gap (`transition.isGap`), compute `after = ZonedDateTime.ofInstant(transition.instant, zone)` (`03:00+02:00`) and emit `listOf(after)` only when `after.toLocalDate() == date` (prevents spilling onto the next unchecked day if a gap crosses midnight) AND `(endExclusive == null || after.toLocalTime() < endExclusive)` (skips empty windows like `02:30-02:45` on spring-forward day, or `00:00-00:30` when midnight jumps `00:00 -> 01:00`).
   - Guarantee: every candidate returned by `nextStartMillis` satisfies `isActive(trigger, candidate) == true`.

3. **Overnight `end == 00:00` guard (confirmed):**
   - `FRIDAY 22:00-00:00` satisfies `start > end` and enters the overnight branch, where `time < LocalTime.MIN` is always `false`.
   - Emitting `LocalTime.MIDNIGHT` unconditionally would schedule a wasted exact alarm at Friday `00:00` where `isActive` is `false`.
   - Emit the midnight slice candidate only when `trigger.end > LocalTime.MIN`.

4. **DST fall-back repeated hour via `ZoneRules.getValidOffsets` (confirmed):**
   - Alternative considered (rejected): `ZonedDateTime.of(date, start, zone)` emits only the earlier offset (`02:30+02:00` on `Europe/Madrid` Sun `2026-10-25`, `03:00 -> 02:00`). If `GuardService` evaluates during `02:00+01:00..02:29:59+01:00` (where `isActive` is `false` for `02:30-04:00`), `02:30+02:00` is already in the past and the second `02:30+01:00` activation is skipped until the next checked day.
   - Chosen approach: for non-gap `local`, return `rules.getValidOffsets(local).map { ZonedDateTime.ofLocal(local, zone, it) }` uniformly (1 offset on normal days, 2 offsets on fall-back days).

5. **Day scan `0L..7L` with early return per day:**
   - Because `startCandidates` guarantees every emitted instant has `toLocalDate() == date`, all candidates on `date + 1` are strictly after all candidates on `date`. Returning the minimum candidate strictly `> nowMs` at the first checked day that yields one is exact and handles week wraps (e.g. Fri `23:00` -> next Fri `09:00` at offset `7`).

6. **Reference implementation shape for `TimeWindowEvaluator.kt`:**
   ```kotlin
   package com.example.pa_aggressive_reminders.engine

   import com.example.pa_aggressive_reminders.data.Trigger
   import java.time.LocalDate
   import java.time.LocalDateTime
   import java.time.LocalTime
   import java.time.ZoneId
   import java.time.ZonedDateTime

   object TimeWindowEvaluator {
       fun isActive(trigger: Trigger.TimeWindow, now: ZonedDateTime): Boolean {
           if (trigger.days.isEmpty() || trigger.start == trigger.end) return false
           if (now.dayOfWeek !in trigger.days) return false
           val time = now.toLocalTime()
           return if (trigger.start < trigger.end) {
               time >= trigger.start && time < trigger.end
           } else {
               time >= trigger.start || time < trigger.end
           }
       }

       fun nextStartMillis(trigger: Trigger.TimeWindow, now: ZonedDateTime): Long? {
           if (trigger.days.isEmpty() || trigger.start == trigger.end) return null
           val zone = now.zone
           val startDate = now.toLocalDate()
           val nowMs = now.toInstant().toEpochMilli()
           val isOvernight = trigger.start > trigger.end

           for (offset in 0L..7L) {
               val date = startDate.plusDays(offset)
               if (date.dayOfWeek !in trigger.days) continue

               val candidates = buildList {
                   if (isOvernight && trigger.end > LocalTime.MIN) {
                       addAll(startCandidates(date, LocalTime.MIDNIGHT, endExclusive = trigger.end, zone))
                   }
                   addAll(
                       startCandidates(
                           date = date,
                           start = trigger.start,
                           endExclusive = if (isOvernight) null else trigger.end,
                           zone = zone,
                       ),
                   )
               }
               val earliest = candidates
                   .map { it.toInstant().toEpochMilli() }
                   .filter { it > nowMs }
                   .minOrNull()
               if (earliest != null) return earliest
           }
           return null
       }

       private fun startCandidates(
           date: LocalDate,
           start: LocalTime,
           endExclusive: LocalTime?,
           zone: ZoneId,
       ): List<ZonedDateTime> {
           val local = LocalDateTime.of(date, start)
           val rules = zone.rules
           val transition = rules.getTransition(local)
           if (transition != null && transition.isGap) {
               val after = ZonedDateTime.ofInstant(transition.instant, zone)
               val staysOnDate = after.toLocalDate() == date
               val beforeEnd = endExclusive == null || after.toLocalTime() < endExclusive
               return if (staysOnDate && beforeEnd) listOf(after) else emptyList()
           }
           return rules.getValidOffsets(local).map { ZonedDateTime.ofLocal(local, zone, it) }
       }
   }
   ```

7. **`RoutineEvaluator` signature & wiring:**
   - Add trailing `zone: ZoneId = ZoneId.systemDefault()` to `isRoutineActive(...)` and `evaluate(...)` (keeps all existing callers and tests source-compatible).
   - Compute `val nowZoned = Instant.ofEpochMilli(nowMs).atZone(zone)` once per evaluation.
   - `ZoneId.systemDefault()` delegates to `TimeZone.getDefault().toZoneId()` dynamically on each call (no stale cached zone across `ACTION_TIMEZONE_CHANGED`).
   - Collect `timeWindowStarts` across `routines.filter { it.enabled }.flatMap { it.triggers }.filterIsInstance<Trigger.TimeWindow>().mapNotNull { TimeWindowEvaluator.nextStartMillis(it, nowZoned) }` and merge into `(intervalEnds + thresholdCrossings + timeWindowStarts).filter { it > nowMs }.minOrNull()`.

8. **Verified 2026 DST transition fixtures for JVM unit tests:**
   - Spring-forward: `Europe/Madrid`, Sun `2026-03-29` (`02:00 -> 03:00`, `+01:00 -> +02:00`; `03:00+02:00` = `1774746000000` ms).
   - Fall-back: `Europe/Madrid`, Sun `2026-10-25` (`03:00 -> 02:00`, `+02:00 -> +01:00`).
   - Midnight shift: `America/Havana`, Sun `2026-03-08` (`00:00 -> 01:00`, `-05:00 -> -04:00`).

## Risks / Trade-offs

- **[Midnight fall-back harmless wake]** → In the few zones where autumn DST falls back at `00:00`, an overnight `22:00-07:00` window remains `true` across both `00:00` offsets; evaluating between them causes one harmless extra alarm wake at the second `00:00` (acceptable to keep `startCandidates` uniform).
- **[Harmless extra wake on combo / post-window interval end]** → When `AppUsage` crosses its threshold while `TimeWindow` is inactive (`ComboMode.ALL`), or when a dismissed routine's `intervalEnd` falls after `TimeWindow.end`, `nextWakeAtMillis` wakes once, sees inactive, drops from `pendingRoutineIds`, and schedules the next `nextStartMillis` (matches existing `thresholdCrossings` behavior).
- **[Background FGS start on `TIME_SET` / `TIMEZONE_CHANGED`]** → If the process was killed before a clock/timezone broadcast arrives, Android may throw `ForegroundServiceStartNotAllowedException`; while `GuardService` is alive as a `specialUse` FGS, `startForegroundService()` succeeds. `GuardService.start` already catches and logs the exception.
- **[Missing `SCHEDULE_EXACT_ALARM` permission]** → Falls back to `setAndAllowWhileIdle()` (inexact under Doze); `RoutineListScreen` already flags `EXACT_ALARMS` in `RequiredPermissions`.
- **[All-day `00:00-23:59` gap]** → 1-minute picker resolution leaves `23:59:00..23:59:59.999` inactive; acceptable for Slice 4.
