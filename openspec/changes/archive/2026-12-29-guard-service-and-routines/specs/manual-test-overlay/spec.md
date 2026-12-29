# Spec Delta

## MODIFIED Requirements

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
