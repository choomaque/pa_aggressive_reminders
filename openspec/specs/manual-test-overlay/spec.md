# manual-test-overlay Specification

## Purpose

Enables a manual smoke test of a full-screen `TYPE_APPLICATION_OVERLAY` XML view from the app UI so overlay rendering, insets, and dismissal can be verified on the target S23 before adding cooldown or scheduling logic.

## Requirements

### Requirement: Manual overlay trigger gated on overlay permission
The system SHALL provide a "Test Overlay" action on the start screen that opens a full-screen `TYPE_APPLICATION_OVERLAY` window when `SYSTEM_ALERT_WINDOW` is granted, and refuses safely with a visible message when permission is missing.

#### Scenario: Overlay permission missing
- **WHEN** the user taps "Test Overlay" while `Settings.canDrawOverlays(context)` is `false`
- **THEN** no window is added to `WindowManager` and the UI tells the user to grant Display over other apps permission first

#### Scenario: Overlay permission granted
- **WHEN** the user taps "Test Overlay" while `Settings.canDrawOverlays(context)` is `true`
- **THEN** a full-screen XML layout (`res/layout/overlay_nag.xml`) displaying a sample title, sample description, and enabled Close button is added via `WindowManager.addView()`

### Requirement: Idempotent show and clean dismissal
The system SHALL avoid stacking duplicate overlay views when show is called repeatedly, and SHALL remove the overlay view cleanly when the user taps Close.

#### Scenario: Dismiss test overlay
- **WHEN** the user taps the Close button on the visible test overlay
- **THEN** the view is removed from `WindowManager` without throwing exceptions and the underlying screen is immediately usable again

#### Scenario: Repeated show calls
- **WHEN** show is invoked while an overlay view is already attached
- **THEN** no second overlapping view is added to `WindowManager`
