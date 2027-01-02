# Design

## Context

See `proposal.md` for motivation and scope. Current baseline constraints:
- `data/Models.kt` already defines `MessageOrder`, `NagMessage`, and `Trigger.PhoneUnlock`, and `JsonPreference.kt` configures `StoreJson` with `encodeDefaults = true` and `ignoreUnknownKeys = true`.
- `system/GuardService.kt` dynamically registers `Intent.ACTION_USER_PRESENT`, `ACTION_SCREEN_ON`, `ACTION_SCREEN_OFF`, and `PROVIDERS_CHANGED_ACTION` with `RECEIVER_EXPORTED`, serializes all `evaluateNow()` calls behind `evaluationMutex`, and performs selective field copies into `runtimeStateStore.update { ... }` so concurrent writes from `GeofenceReceiver` / `GeofenceManager` are never clobbered.
- `engine/RoutineEvaluator.kt` prunes `pendingRoutineIds` against `candidates` on every pass; it is pure Kotlin with zero Android dependencies.
- `overlay/OverlayController.kt` does not dismiss on `ACTION_SCREEN_OFF`; only tapping **Close** passes `dismissedByUser = true`.
- `security/PinLockManager.kt` only gates `MainActivity` UI; `GuardService` overlays run independently above locked app screens.
- `ui/TriggerEditors.kt` already implements `PhoneUnlockEditor` (non-empty pool, non-blank titles, `ROUND_ROBIN` / `SHUFFLED`), and `comingInSlice` / `StubBadge` / `R.string.trigger_stub` are only left over for `PhoneUnlock`.

## Goals / Non-Goals

**Goals:**
- Keep unlock evaluation, message rotation, and cross-routine policy pure Kotlin in `engine/` for deterministic JVM unit testing.
- Preserve concurrent `GeofenceReceiver` safety by merging only computed fields inside `GuardService`'s selective `runtimeStateStore.update`.
- Guarantee zero polling and zero scheduled wake alarms for `PhoneUnlock`-only enabled routines, including immediately after throttled unlocks.
- Preserve queued or showing unlock reminders across `ACTION_SCREEN_OFF` and blocking overlays without leaking stale entries when routines are disabled, deleted, or lose a companion `ALL` trigger.

**Non-Goals:**
- Adding persistent IDs to `NagMessage` (existing index-based editing and `SnapshotEffect` equality remain unchanged).
- Fallback firing on `ACTION_SCREEN_ON` when device lock screen security is None.
- Modifying `OverlayController`, `PinLockManager`, `RoutineListScreen`, or Gradle dependencies.

## Decisions

### 1. Event pulse + pending-only latch (`pendingUnlockRoutineIds`)
- **Decision:** Pass `phoneUnlocked: Boolean = false` per `evaluateNow()` call (set `true` only from `Intent.ACTION_USER_PRESENT` inside `systemEventReceiver`). Evaluate `Trigger.PhoneUnlock` as `phoneUnlocked || routineId in state.pendingUnlockRoutineIds`. Only add `routineId` to `pendingUnlockRoutineIds` if it actually enters `pendingRoutineIds` (i.e., passes `ALL`/`ANY` and `frequencyPerHour`). Keep `currentlyShowingRoutineId` in `pendingUnlockRoutineIds` while it remains present with a `Trigger.PhoneUnlock`, and remove it in `markDismissed` or when invalidated.
- **Why:** A pure one-shot pulse gets pruned out of `pendingRoutineIds` on the very next non-unlock evaluation (losing unlocks queued behind another overlay or briefly blocked by `isUnlocked()`). Conversely, a sticky-until-screen-off flag would re-fire every `intervalMs` while the screen stays on and fire `ALL(PhoneUnlock, TimeWindow)` when the window opens without an unlock.
- **Preventing spurious wake alarms:** Filter `intervalEnds` by `candidates.values.filter { it.id !in pending && isRoutineActive(it, state, now, phoneUnlocked = false) }`. Otherwise, during the unlock pass of a throttled `PhoneUnlock`-only routine, `candidates` would briefly contain it and `intervalEnds` would schedule an alarm at `dueAt` even though it must not fire without another unlock.
- **Alternatives considered:** Clearing `pendingUnlockRoutineIds` on `ACTION_SCREEN_OFF` (rejected — user explicitly requires `ACTION_SCREEN_OFF` never to dismiss or drop unlock reminders). Passing `phoneUnlocked` via a mutable field on `GuardService` (rejected — concurrent poll/screen-on broadcasts could overwrite it before `evaluationMutex` runs; passing it directly to `scope.launch { evaluateNow(phoneUnlocked) }` isolates each event).

### 2. Pure `MessageRotator` with shuffle-bag and advance-on-show
- **Decision:** Store `@Serializable data class UnlockMessageCursor(nextIndex: Int = 0, remainingBag: List<Int> = emptyList(), lastIndex: Int? = null)` keyed by `trigger.id` in `RuntimeState.unlockMessageCursors`. Implement `engine/MessageRotator.kt` accepting `random: Random = Random.Default`:
  - `ROUND_ROBIN`: pick `nextIndex.mod(size)`, write `nextIndex = (picked + 1) % size`, `remainingBag = emptyList()`, `lastIndex = picked`.
  - `SHUFFLED`: sanitize `remainingBag.filter { it in messages.indices }.distinct()`; if empty, Fisher–Yates shuffle `0 until size` and swap index `0` with a random `1 until size` if `size > 1 && shuffled[0] == lastIndex`. Write `nextIndex = 0`, `remainingBag = bag.drop(1)`, `lastIndex = picked`.
  - Invoke `MessageRotator.pickNext` inside `GuardService.show(...)` only when `result.showUnlockMessage == true` (`routineToShow.id in updatedPendingUnlock`), and merge `trigger.id to updatedCursor` into `runtimeStateStore` only if `overlayController.show(...)` returns `true`.
- **Why:** Pure random repeats immediately ~33% of the time on a 3-message pool; shuffle-bag with last-index swap avoids consecutive repeats across refills. Advancing on `show == true` avoids extra in-flight state for tracking which trigger was displayed across process restarts while still protecting against failed `show()` calls. Keeping `remainingBag` cleared on `ROUND_ROBIN` writes avoids stale bags when toggling modes, while preserving `lastIndex` prevents an immediate repeat on the first `SHUFFLED` draw.
- **Alternatives considered:** Pure random (rejected — poor rotation feel). Peek-on-show + commit-on-dismiss (rejected — user chose advance-on-show for simplicity). Adding UUIDs to `NagMessage` (deferred — unnecessary churn for `PhoneUnlockEditor` and `ModelsTest`).

### 3. Content precedence & alert parity
- **Decision:** `EvalResult` exposes `showUnlockMessage: Boolean = false` (`routineToShow != null && routineToShow.id in updatedPendingUnlock`). `GuardService.show(...)` picks from the first `Trigger.PhoneUnlock` in `routine.triggers` with non-empty `messages` and passes the resolved `(title, description)` verbatim to both `OverlayController.show(...)` and `AlertNotifier.alert(routine, title, description)`. Fallback to `(routine.title, routine.description)` only when `showUnlockMessage == false` or `messages.isEmpty()`.
- **Why:** In `ComboMode.ANY`, unlocking while a `TimeWindow` is also active should display the unlock message rather than silently ignoring the unlock; non-unlock fires leave unlock cursors untouched. Passing the resolved text to `AlertNotifier` keeps the sound notification consistent with the overlay.

### 4. Symmetric cross-routine validator (`PhoneUnlockPolicy`)
- **Decision:** Add `engine/PhoneUnlockPolicy.kt` validating against **all** saved routines (enabled or disabled, excluding `candidate.id`):
  - `unlockCount > 1` -> `DUPLICATE_TRIGGER_IN_ROUTINE` (and `AddTriggerButton` hides **Phone unlock** once present).
  - `isStandalone(candidate)` (`triggers.isNotEmpty() && triggers.all { it is Trigger.PhoneUnlock }`) -> reject with `SECOND_STANDALONE_ROUTINE` if another standalone exists, or `CONFLICTS_WITH_EXISTING_ANY` if another routine has `PhoneUnlock` with `comboMode != ComboMode.ALL`.
  - Non-standalone candidate with `PhoneUnlock` -> reject with `MUST_COMBINE_WITH_ALL` if another standalone exists and `candidate.comboMode != ComboMode.ALL`.
  - Pass `existingRoutines = loaded` from `MainActivity` to `RoutineEditorScreen`; render inline error below `ChoiceRow` and block **Save** (scrolling to bottom when title/numeric fields are valid).
- **Why:** Counting disabled routines prevents toggling `enabled` from creating an invalid state. Symmetric validation ensures creation order never changes whether a pair of routines is allowed. Keeping validation in the editor/policy rather than startup deserialization guarantees legacy JSON still evaluates cleanly.

### 5. Selective `RuntimeState` merge & stub cleanup
- **Decision:** Update `GuardService.evaluateNow()` to trigger `runtimeStateStore.update` when `result.updatedState != storedState || cursorUpdate != null`, selectively copying `pendingRoutineIds`, `pendingUnlockRoutineIds`, `usageStreakStartedAtMillis`, and merging `current.unlockMessageCursors + cursorUpdate`. Remove `Trigger.comingInSlice`, `StubBadge`, and `R.string.trigger_stub` across `TriggerEditors.kt`, `RoutineEditorScreen.kt`, and `strings.xml`.
- **Why:** Keeps concurrent `GeofenceReceiver` writes (`insideGeofenceKeys` / `insideGeofenceTriggerIds`) safe, never clobbers another trigger's cursor, and avoids dead stub code.

## Risks / Trade-offs

- **No lock screen security ("None")** → `ACTION_USER_PRESENT` is never broadcast by Android when there is no keyguard, and waking before the auto-lock timeout only emits `ACTION_SCREEN_ON`. Accepted explicitly per design choice to avoid false triggers on screen glance.
- **Process kill while overlay is showing** → Because cursor advances on `show == true` and persists immediately, the next unlock advances to the next message instead of repeating the already-seen one.
- **Index shift on deleting an earlier message in `ROUND_ROBIN`** → Without per-message IDs, deleting index `0` while `nextIndex = 1` skips the message that slid into index `0` once; `mod(size)` prevents any crash.
- **Legacy JSON violating `PhoneUnlockPolicy`** → Evaluator handles multiple `PhoneUnlock` triggers gracefully by selecting the first non-empty trigger and never crashing.
- **Orphaned cursor entries after deleting a routine** → Entries are tiny (~40 bytes) and intentionally not pruned against enabled-only routines so disabling preserves rotation order; safe to leave as-is in Slice 7.
