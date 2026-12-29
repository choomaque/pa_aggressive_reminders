# Proposal

## Why

Slice 1 delivered a smoke-test `TYPE_APPLICATION_OVERLAY` view whose **Close** button is immediately enabled, with no Back interception, no landscape scroll handling, no system-bar icon contrast sync, and no `cooldownSeconds` field on `Routine`. Slice 2 hardens the overlay and locks down its cooldown contract before Slice 3 adds scheduling, foreground service execution, and routine CRUD UI.

## What Changes

- **Cooldown enforcement (BREAKING for `manual-test-overlay`):** Change the overlay **Close** button so it starts disabled showing `Close (Ns)` and unlocks only when a monotonic `SystemClock.elapsedRealtime()` countdown reaches `0s` (valid range `0..60s`, default `5s`; `0s` enables immediately with no timer scheduled). The countdown continues while the screen is off (no `FLAG_KEEP_SCREEN_ON`).
- **Pure-Kotlin countdown helper:** Add `OverlayCooldown` (no Android framework imports) for clamping, deadline computation, ceiling whole-second display, and drift-corrected tick delays so cooldown math is testable with local JVM JUnit tests.
- **API 37 Back interception & transient system-bar hiding:** Register an `OnBackInvokedCallback` (`PRIORITY_OVERLAY`) on attach that swallows both 3-button and gesture Back during the countdown and at `0s` (only **Close** dismisses). Request transient hiding of the status and navigation bars via `WindowInsetsController.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())` with `BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE`. (Android places SystemUI above `TYPE_APPLICATION_OVERLAY`, so permanent hiding or an overlay touch-blocker above the nav bar is not possible.)
- **S23 inset, rotation, theme & teardown polish:** Wrap `overlay_nag.xml` content in a `ScrollView` (`fillViewport="true"`, inner `gravity="center"`) to avoid landscape/large-font clipping, return `WindowInsets.CONSUMED`, sync light/dark system bar icon appearance with `?android:attr/colorBackground`, request insets on attach, guard button clicks against early dismissal, and perform identity-guarded teardown on both `dismiss()` and external `onViewDetachedFromWindow`.
- **Routine model update:** Add default-backed `cooldownSeconds: Int = 5` (valid range `0..60`) to `Routine` in `Models.kt`, keeping existing JSON payloads backwards-compatible and `data` independent of `overlay`.
- **Unchanged UI:** Keep `MainActivity.kt` and `PermissionsScreen.kt` unchanged — only the existing **Test Overlay** button stays on the start screen (no slider), invoking `OverlayController.show(...)` with the default `5s` cooldown.
- **Tests:** Add `OverlayCooldownTest` (JVM JUnit) and extend `ModelsTest` for `cooldownSeconds` round-trip and default deserialization.

## Capabilities

### New Capabilities

None — Slice 2 refines the existing `manual-test-overlay` and `routine-persistence` capabilities.

### Modified Capabilities

- `manual-test-overlay`: Close button enforces a clamped `0..60s` (default `5s`) monotonic countdown that keeps counting while the screen is off; overlay requests transient status- and navigation-bar hiding and swallows Back even at `0s`; layout scrolls cleanly on rotation/large font with `WindowInsets.CONSUMED` and no unreadable bar icons in light or dark theme; external view detachment cleans up active session state, callbacks, and ticks.
- `routine-persistence`: `Routine` includes a default-backed `cooldownSeconds: Int = 5` field (valid range `0..60`).

## Impact

- **New files:**
  - `app/src/main/java/com/example/pa_agressive_reminders/overlay/OverlayCooldown.kt`
  - `app/src/test/java/com/example/pa_agressive_reminders/overlay/OverlayCooldownTest.kt`
- **Modified files:**
  - `app/src/main/java/com/example/pa_agressive_reminders/overlay/OverlayController.kt`
  - `app/src/main/java/com/example/pa_agressive_reminders/data/Models.kt`
  - `app/src/main/res/layout/overlay_nag.xml`
  - `app/src/main/res/values/strings.xml`
  - `app/src/test/java/com/example/pa_agressive_reminders/data/ModelsTest.kt`
- **Unchanged:** `MainActivity.kt`, `PermissionsScreen.kt`, `AndroidManifest.xml`, `app/build.gradle.kts`, and `libs.versions.toml` (no new dependencies).
- **Platform notes:** Requires manual verification on the Galaxy S23 (One UI / Android 17) for transient status/nav-bar hiding, gesture/3-button Back interception, rotation/cutout insets, light/dark themes, and screen-off countdown continuation.
