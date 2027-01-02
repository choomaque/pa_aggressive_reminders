# Tasks

## 1. Data Model & Persistence

- [x] 1.1 Add `@Serializable data class UnlockMessageCursor(nextIndex: Int = 0, remainingBag: List<Int> = emptyList(), lastIndex: Int? = null)` and default-backed `pendingUnlockRoutineIds: Set<String> = emptySet()` and `unlockMessageCursors: Map<String, UnlockMessageCursor> = emptyMap()` to `RuntimeState` in `app/src/main/java/com/example/pa_aggressive_reminders/data/Models.kt`; verify with `./gradlew :app:testDebugUnitTest --tests "*.ModelsTest"`.
- [x] 1.2 Update `app/src/test/java/com/example/pa_aggressive_reminders/data/ModelsTest.kt` to cover round-trip serialization and missing-field JSON defaults for `UnlockMessageCursor`, `pendingUnlockRoutineIds`, and `unlockMessageCursors`; verify `./gradlew :app:testDebugUnitTest --tests "*.ModelsTest"` passes.

## 2. Rotation, Policy & Evaluator Engine

- [x] 2.1 Create `app/src/main/java/com/example/pa_aggressive_reminders/engine/MessageRotator.kt` (`ROUND_ROBIN` modulo wrap-around and `SHUFFLED` Fisher–Yates shuffle-bag with no back-to-back refill repeat for `size > 1`, bag sanitization, empty-pool `null` return, and `ROUND_ROBIN` -> `SHUFFLED` `lastIndex` preservation) plus `app/src/test/java/com/example/pa_aggressive_reminders/engine/MessageRotatorTest.kt`; verify `./gradlew :app:testDebugUnitTest --tests "*.MessageRotatorTest"` passes.
- [x] 2.2 Create `app/src/main/java/com/example/pa_aggressive_reminders/engine/PhoneUnlockPolicy.kt` enforcing at most one standalone `PhoneUnlock` routine across all saved routines (enabled or disabled), requiring `ComboMode.ALL` with another trigger for secondary `PhoneUnlock` routines (enforced symmetrically against existing `ComboMode.ANY` routines), and rejecting duplicate `PhoneUnlock` triggers within one routine, plus `app/src/test/java/com/example/pa_aggressive_reminders/engine/PhoneUnlockPolicyTest.kt`; verify `./gradlew :app:testDebugUnitTest --tests "*.PhoneUnlockPolicyTest"` passes.
- [x] 2.3 Update `app/src/main/java/com/example/pa_aggressive_reminders/engine/RoutineEvaluator.kt` to accept `phoneUnlocked: Boolean = false`, evaluate `Trigger.PhoneUnlock` as `phoneUnlocked || routineId in state.pendingUnlockRoutineIds`, maintain `pendingUnlockRoutineIds` for queued and showing routines (pruning disabled/deleted/trigger-removed/failed-`ALL` items and clearing on `markDismissed`), exclude unlock-only-satisfied routines from `intervalEnds`, and expose `EvalResult.showUnlockMessage`; verify with `./gradlew :app:testDebugUnitTest --tests "*.RoutineEvaluatorTest"`.
- [x] 2.4 Replace `stubTriggersNeverActivate` in `app/src/test/java/com/example/pa_aggressive_reminders/engine/RoutineEvaluatorTest.kt` with unit tests for pulse activation, throttled drop with `nextWakeAtMillis = null`, queue survival across non-unlock/screen-off passes, `markDismissed` clearing the latch, detach preservation vs disable/delete/remove pruning, `ComboMode.ALL` / `ANY` combinations, and `showUnlockMessage` precedence; verify `./gradlew :app:testDebugUnitTest --tests "*.RoutineEvaluatorTest"` passes.

## 3. GuardService & Alert Wiring

- [x] 3.1 Update `app/src/main/java/com/example/pa_aggressive_reminders/system/AlertNotifier.kt` so `alert(routine, title = routine.title, description = routine.description)` posts the sound notification with the resolved displayed title and description; verify compilation with `./gradlew :app:compileDebugKotlin`.
- [x] 3.2 Update `app/src/main/java/com/example/pa_aggressive_reminders/system/GuardService.kt` to pass `phoneUnlocked = intent.action == Intent.ACTION_USER_PRESENT` per `requestEvaluation` / `evaluateNow` call, pick the first non-empty `Trigger.PhoneUnlock` message via `MessageRotator.pickNext` when `result.showUnlockMessage == true` (falling back to routine text if empty), pass resolved `(title, description)` verbatim to `OverlayController.show(...)` and `AlertNotifier.alert(...)`, advance/persist the cursor only when `show(...)` returns `true` inside the selective `runtimeStateStore.update` (merging `pendingRoutineIds`, `pendingUnlockRoutineIds`, `usageStreakStartedAtMillis`, and `unlockMessageCursors` without clobbering concurrent geofence writes), and keep `ACTION_SCREEN_OFF` non-dismissive; verify with `./gradlew :app:compileDebugKotlin`.

## 4. Editor Validation & Stub Cleanup

- [x] 4.1 Remove `Trigger.comingInSlice`, `StubBadge`, and the stub item in `TriggerEditorScaffold` in `app/src/main/java/com/example/pa_aggressive_reminders/ui/TriggerEditors.kt`; verify no references remain via search and `./gradlew :app:compileDebugKotlin` succeeds.
- [x] 4.2 Update `app/src/main/java/com/example/pa_aggressive_reminders/ui/RoutineEditorScreen.kt` (remove `StubBadge` calls, add `existingRoutines: List<Routine> = emptyList()`, hide **Phone unlock** in `AddTriggerButton` once present, display inline `PhoneUnlockPolicy` error and block **Save**), `app/src/main/java/com/example/pa_aggressive_reminders/MainActivity.kt` (pass `existingRoutines = loaded`), and `app/src/main/res/values/strings.xml` (delete `trigger_stub` and add the four validation error strings); verify with `./gradlew :app:assembleDebug`.

## 5. Integration & Verification

- [x] 5.1 Run full unit tests, debug build, and OpenSpec validation: `./gradlew :app:testDebugUnitTest :app:assembleDebug && openspec validate --change "phone-unlock-messages"`.
- [x] 5.2 Install on device and verify: (a) no "Coming in Slice 7" badge in Add trigger menu, card, or editor; (b) standalone enabled `PhoneUnlock` routine keeps `GuardService` alive with zero usage polling and no scheduled alarm (`adb shell dumpsys alarm`); (c) `SHUFFLED` rotates 3 messages without repeats or back-to-back refill collision and matches sound notification text; (d) `ACTION_SCREEN_OFF` neither dismisses overlays nor drops queued unlock reminders; (e) in-app PIN lock does not block unlock overlays; (f) editor enforces the one-standalone / `ComboMode.ALL` / one-trigger-per-routine rules symmetrically; (g) `ANY(PhoneUnlock, TimeWindow)` shows the unlock message on unlock and routine text on non-unlock fires.

## Workflow follow-up

- Sync delta specs and archive `phone-unlock-messages` once implementation and verification are complete (also update `openspec/specs/routine-management/spec.md` Purpose line to remove the outdated "persisted stub editors" phrasing).
- Run `openspec validate --specs` after archiving.
