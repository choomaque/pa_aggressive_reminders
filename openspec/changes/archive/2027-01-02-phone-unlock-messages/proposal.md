# Proposal

## Why

`Trigger.PhoneUnlock` already persists its message pool and `MessageOrder` (`ROUND_ROBIN` / `SHUFFLED`) in `RoutineStore`, and `GuardService` already receives `Intent.ACTION_USER_PRESENT`, but the trigger is still stubbed to `false` in `RoutineEvaluator` and badged as "Coming in Slice 7". Slice 7 promotes `PhoneUnlock` to a live trigger so users receive rotating, unmissable reminders on phone unlock with full persistence, queue/screen-off safety, and clear standalone-vs-combined routine semantics.

## What Changes

- Activate `Trigger.PhoneUnlock` evaluation in `RoutineEvaluator` strictly on `Intent.ACTION_USER_PRESENT` (no `ACTION_SCREEN_ON` fallback when lock screen security is set to None).
- Add event-pulse + pending-only latch semantics (`RuntimeState.pendingUnlockRoutineIds`) so throttled unlocks are dropped without scheduling wake alarms, while queued or showing unlock reminders survive `ACTION_SCREEN_OFF` and are dismissed only by tapping **Close**.
- Add persistent message rotation state (`UnlockMessageCursor` and `RuntimeState.unlockMessageCursors`, both default-backed for JSON compatibility): `ROUND_ROBIN` modulo wrap-around and `SHUFFLED` deck-of-cards shuffle-bag (every message once per cycle, no back-to-back repeat across refill for pools of 2+), advancing immediately when `OverlayController.show(...)` returns `true` and sanitizing cursors on edits/removals.
- Display the picked `NagMessage(title, description)` verbatim on both the overlay and `AlertNotifier`'s sound notification (including when `description` is blank, and in `ComboMode.ANY` when both `PhoneUnlock` and another trigger are active on unlock); show `(routine.title, routine.description)` only when non-unlock triggers alone fire or when `messages` is empty.
- Enforce the cross-routine standalone/secondary rule across all saved routines (enabled or disabled): at most one routine may use `PhoneUnlock` without other trigger types; when one exists, any other routine containing `PhoneUnlock` must combine it with another trigger using `ComboMode.ALL` (enforced symmetrically against existing `ComboMode.ANY` routines); and each routine may contain at most one `Trigger.PhoneUnlock`.
- Remove the `Coming in Slice 7` stub badge (`comingInSlice`, `StubBadge`, and `R.string.trigger_stub`) now that all four trigger types are live.
- Add unit tests for `Models`, `MessageRotator`, `PhoneUnlockPolicy`, and `RoutineEvaluator`.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `routine-scheduling`: Replace the `PhoneUnlock` stub with live `ACTION_USER_PRESENT` event latching, `ROUND_ROBIN` / shuffle-bag message rotation (advance on show), verbatim `NagMessage` overlay and alert notification precedence, `ACTION_SCREEN_OFF` persistence, and zero-polling / no-alarm lifecycle for `PhoneUnlock`-only routines.
- `routine-persistence`: Add `@Serializable` `UnlockMessageCursor` and default-backed `RuntimeState.pendingUnlockRoutineIds` and `RuntimeState.unlockMessageCursors` fields with backward-compatible JSON defaults.
- `routine-management`: Replace the `PhoneUnlock` stub editor requirement with live editor behavior (no Slice 7 badge, `trigger_stub` removed), at most one `PhoneUnlock` trigger per routine, and symmetric standalone-vs-`ALL` cross-routine validation.

## Impact

- **Modified:** `data/Models.kt`, `engine/RoutineEvaluator.kt`, `system/GuardService.kt`, `system/AlertNotifier.kt`, `ui/TriggerEditors.kt`, `ui/RoutineEditorScreen.kt`, `MainActivity.kt`, `res/values/strings.xml`, `test/.../data/ModelsTest.kt`, `test/.../engine/RoutineEvaluatorTest.kt`.
- **New:** `engine/MessageRotator.kt`, `engine/PhoneUnlockPolicy.kt`, `test/.../engine/MessageRotatorTest.kt`, `test/.../engine/PhoneUnlockPolicyTest.kt`.
- **Unchanged:** `gradle/libs.versions.toml`, `app/build.gradle.kts` (zero new dependencies), `overlay/OverlayController.kt`, `security/PinLockManager.kt`, `ui/RoutineListScreen.kt`.
