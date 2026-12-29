# Design

## Context

See [proposal.md](proposal.md) for motivation and scope. Current repo baseline:
- `OverlayController.kt` attaches `res/layout/overlay_nag.xml` via `createWindowContext(display, TYPE_APPLICATION_OVERLAY, null)` with `FLAG_LAYOUT_IN_SCREEN` (focusable — no `FLAG_NOT_FOCUSABLE`), `PixelFormat.OPAQUE`, `fitInsetsTypes = 0`, and `LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS`.
- `overlay_nag.xml` is a `FrameLayout` wrapping a centered `LinearLayout` (no `ScrollView`).
- `Models.kt` defines `Routine` without `cooldownSeconds`; existing test files (`ModelsTest.kt`, `StoresTest.kt`, `PermissionStatusTest.kt`) use pure JVM JUnit (`junit` only, no Robolectric).
- `minSdk = 37`, `targetSdk = 37`, `compileSdk = 37.1`. All required APIs (`Handler`, `Looper`, `SystemClock`, `OnBackInvokedCallback`, `OnBackInvokedDispatcher`, `WindowInsets`, `WindowInsetsController`, `Configuration`) are built into Android SDK 37.
- Target device: Samsung Galaxy S23 running One UI on Android 17 (API 37).

## Goals / Non-Goals

**Goals:**
- Enforce a `0..60s` (default `5s`) monotonic overlay cooldown that continues counting while the screen is off and cannot be bypassed via Back or early button activation.
- Keep countdown math pure Kotlin for local JVM JUnit testing with zero new Gradle dependencies.
- Keep `data` package independent of `overlay` package.
- Handle S23 landscape rotation, display cutout insets, light/dark icon contrast, and external window detachment cleanly.

**Non-Goals:**
- Adding a cooldown slider or extra controls to `PermissionsScreen.kt` or modifying `MainActivity.kt`.
- Adding `FLAG_KEEP_SCREEN_ON` (user chose normal screen timeout with continued counting).
- Blocking **Home**, **Recents**, or the notification shade, or adding a touch-blocking window over SystemUI (impossible above `TYPE_APPLICATION_OVERLAY`; handled by OwnDroid kiosk mode in Slice 7).
- Routine CRUD UI, `GuardService`, or scheduling logic (Slice 3).

## Decisions

1. **Pure-Kotlin `OverlayCooldown` helper in `com.example.pa_agressive_reminders.overlay`**
   - Constants: `MIN_SECONDS = 0`, `MAX_SECONDS = 60`, `DEFAULT_SECONDS = 5`.
   - Functions:
     - `clampSeconds(seconds: Int): Int = seconds.coerceIn(MIN_SECONDS, MAX_SECONDS)`
     - `deadlineMillis(nowElapsedMs: Long, seconds: Int): Long = nowElapsedMs + clampSeconds(seconds) * 1_000L`
     - `remainingSeconds(nowElapsedMs: Long, deadlineElapsedMs: Long): Int` — ceiling whole seconds (`(remainingMs + 999L) / 1_000L`, `0` when `remainingMs <= 0L`) so `"Close (1s)"` remains visible until the deadline truly passes.
     - `nextTickDelayMillis(nowElapsedMs: Long, deadlineElapsedMs: Long): Long?` — returns `null` when `remainingMs <= 0L`, else `if (mod == 0L) 1_000L else mod` where `mod = remainingMs % 1_000L`, self-correcting `Handler` scheduling drift.
   - *Alternative considered:* Putting `CountDownTimer` directly in `OverlayController` (rejected: not JVM-testable and couples timer math to Android framework internals).

2. **Monotonic clock (`SystemClock.elapsedRealtime()`) without `FLAG_KEEP_SCREEN_ON`**
   - Continues counting through screen-off and is immune to wall-clock/NTP jumps; avoids keeping the OLED screen lit unnecessarily for up to 60s.
   - *Alternative considered:* `FLAG_KEEP_SCREEN_ON` or pausing on `ACTION_SCREEN_OFF` (both declined by user).

3. **`OnBackInvokedCallback` (`PRIORITY_OVERLAY`) attached in `onViewAttachedToWindow`**
   - `targetSdk = 37` disables `KeyEvent.KEYCODE_BACK` interception.
   - `view.findOnBackInvokedDispatcher()` returns `null` before `addView()`, so registration MUST happen in `View.OnAttachStateChangeListener.onViewAttachedToWindow`.
   - Callback body is an empty no-op at all times (swallows Back during countdown and at `0s`) so only tapping the unlocked **Close** button dismisses.
   - Also call `attachedView.windowInsetsController?.apply { systemBarsBehavior = BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE; hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars()) }` on attach.
   - The status bar is hidden because the S23 takes its icon color from the app underneath and ignores the overlay's appearance flags, so icons could be white on white (found in S23 testing).
   - *Alternative considered:* Placing an empty touch-intercepting view over the navigation bar (rejected: SystemUI sits in a higher window layer than `TYPE_APPLICATION_OVERLAY`, so those taps never reach app overlays).

4. **Identity-guarded `ActiveOverlay` session lifecycle & teardown**
   - Store `private var activeOverlay: ActiveOverlay? = null` holding `view`, `windowManager`, `handler` (`Looper.getMainLooper()`), `tick`, `attachListener`, `backCallback`, and nullable `backDispatcher`.
   - Initialize **Close** button state (`isEnabled = safeSeconds == 0`, text `overlay_close` vs `overlay_close_countdown`) **before** `windowManager.addView()` to prevent a 1-frame enabled flash.
   - Re-check `OverlayCooldown.remainingSeconds(SystemClock.elapsedRealtime(), deadlineMs) == 0` inside `closeButton.setOnClickListener` as defense in depth.
   - `onViewAttachedToWindow`: guard `if (activeOverlay !== session) return`, register `backCallback` on `attachedView.findOnBackInvokedDispatcher()`, configure `windowInsetsController` (transient status/nav-bar hide + icon appearance), call `attachedView.requestApplyInsets()`, and schedule first tick only when `nextTickDelayMillis(...) != null`.
   - `onViewDetachedFromWindow`: call `teardown(session, removeFromWindow = false)` so external removal cancels ticks, unregisters `backCallback`, and clears `activeOverlay` instead of leaving `show()` stuck returning `true`.
   - `teardown(session, removeFromWindow)`: return if `activeOverlay !== session`; set `activeOverlay = null` first (prevents re-entrancy); `handler.removeCallbacks(tick)`; `view.removeOnAttachStateChangeListener(attachListener)`; unregister and null `backDispatcher`; if `removeFromWindow`, invoke `windowManager.removeView(view)` inside `try { ... } catch (_: IllegalArgumentException) {}` (handles pre-attach `dismiss()` safely without gating on `isAttachedToWindow`).

5. **Scrollable edge-to-edge layout & bar contrast sync**
   - Keep outer `FrameLayout` with `android:background="?android:attr/colorBackground"` so its padding area still paints edge-to-edge behind status bar, nav bar, and cutout.
   - Wrap content in `<ScrollView layout_width="match_parent" layout_height="match_parent" fillViewport="true">` with inner `<LinearLayout layout_width="match_parent" layout_height="wrap_content" gravity="center" orientation="vertical" padding="32dp">` (avoids top clipping caused by `layout_gravity="center"` inside `ScrollView`).
   - In `setOnApplyWindowInsetsListener`: pad `root` from `WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()` (safe whether One UI actually hides the bars or keeps them visible), re-sync (best effort; see decision 3) `APPEARANCE_LIGHT_STATUS_BARS or APPEARANCE_LIGHT_NAVIGATION_BARS` (when `uiMode and UI_MODE_NIGHT_MASK != UI_MODE_NIGHT_YES`, else `0`), and return `WindowInsets.CONSUMED`.

6. **Keep `Routine.cooldownSeconds` default inline in `Models.kt`**
   - Add `val cooldownSeconds: Int = 5` at the end of `Routine` (all existing call sites use named arguments). Keep the literal `5` in `data` (matching `frequencyPerHour: Int = 1`) rather than importing `overlay.OverlayCooldown`.

## Lifecycle Flow

```text
show(title, description, cooldownSeconds = 5)
  |
  +--> !canDrawOverlays -> return false
  +--> activeOverlay != null -> return true (keep running countdown)
  v
clamp 0..60s, compute elapsedRealtime deadline
inflate overlay_nag.xml, set initial Close state, addView()
  |
  +--> onViewAttachedToWindow (if activeOverlay === session):
  |      - register OnBackInvokedCallback (PRIORITY_OVERLAY, always no-op)
  |      - hide statusBars + navigationBars (BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE)
  |      - sync light/dark system bar icons + requestApplyInsets()
  |      - if remaining > 0s: post drift-corrected tick to next second
  |
  +--> setOnApplyWindowInsetsListener:
  |      - pad root (systemBars | displayCutout)
  |      - re-sync light/dark bar icons
  |      - return WindowInsets.CONSUMED
  |
  +--> Close click (enabled at 0s, deadline re-checked) -> teardown(removeFromWindow = true)
  +--> External detach (onViewDetachedFromWindow)       -> teardown(removeFromWindow = false)
```

## Risks / Trade-offs

- **[Clock and battery are not visible while the overlay is shown]** → Accepted by user; a swipe from the top reveals them transiently.
- **[One UI may ignore `hide(...)` on `TYPE_APPLICATION_OVERLAY`]** → Insets listener uses `systemBars() or displayCutout()` so Close is never obscured if a bar stays visible, and `OnBackInvokedCallback` still swallows Back presses.
- **[Home / Recents / notification shade remain accessible]** → Expected for `TYPE_APPLICATION_OVERLAY`; Device Owner kiosk lock is deferred to Slice 7 (OwnDroid).
- **[Pre-attach `dismiss()`]** → Calling `removeView(view)` unconditionally inside `try/catch(IllegalArgumentException)` when `removeFromWindow = true` avoids leaking a pending WindowManager entry if `isAttachedToWindow` is still `false`.
- **[Untested arbitrary `0s`/`60s` UI paths until Slice 3]** → Start screen keeps only the default `5s` **Test Overlay** button per user preference; `0s`, negative, and `>60s` clamping are covered by `OverlayCooldownTest`, and per-routine UI arrives in Slice 3.
