# Tasks

## 1. Cooldown Helper & Unit Tests

- [x] 1.1 Create `app/src/main/java/com/example/pa_agressive_reminders/overlay/OverlayCooldown.kt` implementing `MIN_SECONDS = 0`, `MAX_SECONDS = 60`, `DEFAULT_SECONDS = 5`, `clampSeconds`, `deadlineMillis`, `remainingSeconds`, and `nextTickDelayMillis` with no Android framework imports; verify `./gradlew :app:compileDebugKotlin` passes.
- [x] 1.2 Create `app/src/test/java/com/example/pa_agressive_reminders/overlay/OverlayCooldownTest.kt` covering clamping (`-5`, `0`, `5`, `60`, `120`), `deadlineMillis` clamping, ceiling `remainingSeconds` (start, `1ms` elapsed, `4_999ms` elapsed, deadline, past deadline, `0s`), and drift-corrected `nextTickDelayMillis` (`1_000L`, `15ms` late -> `985L`, `1ms` left -> `1L`, finished/zero -> `null`); verify `./gradlew :app:testDebugUnitTest --tests "com.example.pa_agressive_reminders.overlay.OverlayCooldownTest"` passes.

## 2. Routine Cooldown Field

- [x] 2.1 Add `val cooldownSeconds: Int = 5` (valid range `0..60`, inline literal with no `data -> overlay` import) at the end of `Routine` in `app/src/main/java/com/example/pa_agressive_reminders/data/Models.kt`; verify `./gradlew :app:compileDebugKotlin` passes with all existing call sites intact.
- [x] 2.2 Update `app/src/test/java/com/example/pa_agressive_reminders/data/ModelsTest.kt` so `routinesWithEveryTriggerTypeRoundTrip` checks a non-default `cooldownSeconds` (e.g., `15`) and `missingFieldsUseDefaults` asserts `cooldownSeconds == 5`; verify `./gradlew :app:testDebugUnitTest --tests "com.example.pa_agressive_reminders.data.ModelsTest"` passes.

## 3. Overlay Layout, Strings & Controller

- [x] 3.1 Update `app/src/main/res/layout/overlay_nag.xml` to wrap the content `LinearLayout` inside a `ScrollView` (`android:fillViewport="true"`, inner `android:layout_height="wrap_content"` and `android:gravity="center"`) while keeping `android:background="?android:attr/colorBackground"` on the outer `FrameLayout`; update `app/src/main/res/values/strings.xml` to add `overlay_close_countdown` (`Close (%1$ds)`) and update `test_overlay_description` (`This covers the whole screen. Close unlocks when the timer reaches 0s.`); verify `./gradlew :app:mergeDebugResources` passes with no XML errors.
- [x] 3.2 Update `app/src/main/java/com/example/pa_agressive_reminders/overlay/OverlayController.kt` per `design.md`: add `cooldownSeconds: Int = OverlayCooldown.DEFAULT_SECONDS` to `show()`, track an identity-guarded `ActiveOverlay` session, apply initial **Close** button state before `addView()`, re-check `remainingSeconds == 0` inside the click listener, register an always-no-op `OnBackInvokedCallback` (`PRIORITY_OVERLAY`) and request transient status- and navigation-bar hiding (`BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE`) in `onViewAttachedToWindow`, sync light/dark system bar icon appearance and `requestApplyInsets()` on attach and inside `setOnApplyWindowInsetsListener` (padding `systemBars() or displayCutout()` and returning `WindowInsets.CONSUMED`), drive drift-corrected `Handler(Looper.getMainLooper())` ticks from `SystemClock.elapsedRealtime()` without `FLAG_KEEP_SCREEN_ON`, and tear down idempotently on both `dismiss()` (`windowManager.removeView(view)` inside `try/catch(IllegalArgumentException)`) and external `onViewDetachedFromWindow`. Leave `MainActivity.kt` and `PermissionsScreen.kt` unchanged; verify `./gradlew :app:compileDebugKotlin` passes.

## 4. Full Build & S23 Verification

- [x] 4.1 Run `./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug` and verify all unit tests pass, the debug APK builds cleanly against `compileSdk = 37.1` / `targetSdk = 37`, and no new lint issues appear in touched files.
- [x] 4.2 Install on the Galaxy S23 (One UI / Android 17) and verify: (a) **Test Overlay** opens disabled at `Close (5s)`, counts down to `Close (1s)`, enables `Close`, and dismisses cleanly (repeated `show()` does not stack or reset); (b) confirm the status and navigation bars hide transiently and confirm both 3-button and gesture Back are swallowed during countdown and at `0s`; (c) rotate portrait -> landscape (both orientations) -> portrait in both light and dark modes with no clipping/cutout overlap, no unreadable bar icons (including over an app with the opposite theme), and uninterrupted countdown; (d) lock screen for ~3s during countdown and unlock to confirm elapsed off-screen time is deducted (or `Close` is enabled once `5s` passes).

## Workflow follow-up

- After S23 verification passes, archive `overlay-cooldown-and-back-lock` via `openspec-archive-change` to sync deltas into `openspec/specs/manual-test-overlay/spec.md` and `openspec/specs/routine-persistence/spec.md`.
- Proceed to Slice 3 (`GuardService`, `AlarmScheduler`, `RoutineEvaluator`, `TimeWindowEvaluator`, routine CRUD UI) using the new `Routine.cooldownSeconds` field.
