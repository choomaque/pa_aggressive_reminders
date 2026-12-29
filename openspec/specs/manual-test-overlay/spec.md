# manual-test-overlay Specification

## Purpose

Enables a manual smoke test of a full-screen `TYPE_APPLICATION_OVERLAY` XML view from the app UI so overlay rendering, insets, and dismissal can be verified on the target S23 before adding cooldown or scheduling logic.

## Requirements

### Requirement: Manual overlay trigger gated on overlay permission
The system SHALL provide a "Test Overlay" action on the separate **Permissions & reliability** screen (reachable from the **Routine List** start screen) that opens a full-screen `TYPE_APPLICATION_OVERLAY` window when `SYSTEM_ALERT_WINDOW` is granted, and refuses safely with a visible message when permission is missing. The **Permissions & reliability** screen SHALL keep only the "Test Overlay" action (no cooldown slider), launching the overlay with the default `5` second cooldown.

#### Scenario: Overlay permission missing
- **WHEN** the user taps "Test Overlay" while `Settings.canDrawOverlays(context)` is `false`
- **THEN** no window is added to `WindowManager` and the UI tells the user to grant Display over other apps permission first

#### Scenario: Overlay permission granted
- **WHEN** the user taps "Test Overlay" while `Settings.canDrawOverlays(context)` is `true`
- **THEN** a full-screen XML layout (`res/layout/overlay_nag.xml`) displaying a sample title, sample description, and a Close button is added via `WindowManager.addView()`, with Close initially disabled and showing `Close (5s)`

### Requirement: Idempotent show and clean dismissal
The system SHALL avoid stacking duplicate overlay views when show is called repeatedly, SHALL remove the overlay view cleanly when the user taps an unlocked Close button, SHALL clean up active session state (timer callbacks, attach listener, and Back callback) on both explicit dismissal and external view detachment, and SHALL invoke an optional `onClosed(dismissedByUser: Boolean)` callback only after clearing the active session and removing the view.

#### Scenario: Dismiss test overlay
- **WHEN** the cooldown reaches `0s` and the user taps the enabled Close button
- **THEN** pending timer callbacks are cancelled, the Back callback is unregistered, the view is removed from `WindowManager` without throwing exceptions, `onClosed(true)` is invoked after cleanup, and the underlying screen is immediately usable again

#### Scenario: Repeated show calls
- **WHEN** show is invoked while an overlay view is already attached
- **THEN** no second overlapping view is added to `WindowManager` and the running countdown is preserved without resetting

#### Scenario: External window detachment
- **WHEN** the attached overlay view is detached from `WindowManager` outside `dismiss()`
- **THEN** pending timer callbacks are cancelled, the Back callback is unregistered, the active overlay reference is cleared so subsequent `show()` calls can attach a new overlay, and `onClosed(false)` is invoked after cleanup

### Requirement: Enforced monotonic overlay cooldown
The system SHALL accept a `cooldownSeconds` parameter clamped to `0..60` (default `5`), disable the Close button with a whole-second ceiling countdown label (`Close (Ns)`) until the monotonic `SystemClock.elapsedRealtime()` deadline passes, and ignore early Close activations. The countdown SHALL continue while the screen is off without keeping the screen awake (`FLAG_KEEP_SCREEN_ON` unset).

#### Scenario: Default and positive cooldown countdown
- **WHEN** the overlay is shown with `cooldownSeconds = 5` (or omitted)
- **THEN** Close is disabled before the first frame displaying `Close (5s)`, counts down each second to `Close (1s)`, and switches to enabled `Close` once elapsed time reaches the deadline

#### Scenario: Zero and out-of-range cooldown clamping
- **WHEN** `show()` receives `cooldownSeconds <= 0` or `cooldownSeconds > 60`
- **THEN** values `<= 0` clamp to `0` (Close immediately enabled as `Close` with no timer scheduled) and values `> 60` clamp to `60`

#### Scenario: Screen turns off during cooldown
- **WHEN** the device screen turns off while a cooldown is active and later turns back on
- **THEN** remaining seconds reflect elapsed monotonic time spent while the screen was off (or Close is enabled if the deadline already passed)

### Requirement: Back-button interception and transient system-bar hiding
The system SHALL request transient hiding of the status bar and navigation bar while the overlay is attached (`BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE`) and SHALL swallow Back presses and Back gestures via `OnBackInvokedCallback` (`PRIORITY_OVERLAY`) both during the countdown and after reaching `0s`.

#### Scenario: Back pressed during countdown or at zero
- **WHEN** the user triggers gesture Back or 3-button Back while the overlay is visible (whether `remaining > 0s` or `remaining == 0s`)
- **THEN** the overlay remains open with no predictive-back dismissal animation; only tapping the enabled Close button dismisses it

#### Scenario: Transient system-bar hide requested
- **WHEN** the overlay view attaches to `WindowManager`
- **THEN** the controller requests `WindowInsetsController.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())` with `BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE` without attempting a touch-blocking window over SystemUI

### Requirement: S23 inset, rotation, and light/dark handling
The system SHALL render overlay content inside a scrollable container centered when space permits, apply system bar and display cutout insets on the root container while consuming them, and leave no unreadable system bar icons over the overlay in light or dark theme, whichever app is underneath.

#### Scenario: Landscape rotation or large font scale
- **WHEN** the device rotates between portrait and landscape or uses large font sizes while the overlay is shown
- **THEN** content remains scrollable with top and Close button accessible, cutout/system bar insets update cleanly without overlap, and the running countdown continues without resetting

#### Scenario: Light and dark theme over any app
- **WHEN** the overlay is shown in light mode or dark mode over an app using either theme
- **THEN** the status bar and navigation bar are hidden, and bars revealed by a swipe are readable and hide again on their own
