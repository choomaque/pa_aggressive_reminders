# Spec Delta

## MODIFIED Requirements

### Requirement: Manual overlay trigger gated on overlay permission
The system SHALL provide a "Test Overlay" action inside the scrollable content of **Permissions & reliability** (reached via the **Permissions** bottom tab, with no stacked bottom bar) that opens a full-screen `TYPE_APPLICATION_OVERLAY` window when `SYSTEM_ALERT_WINDOW` is granted using the default `5` second cooldown (no cooldown slider), and refuses safely with a visible message when permission is missing.

#### Scenario: Overlay permission missing
- **WHEN** the user taps "Test Overlay" while `Settings.canDrawOverlays(context)` is `false`
- **THEN** no window is added to `WindowManager` and the UI tells the user to grant Display over other apps permission first

#### Scenario: Overlay permission granted
- **WHEN** the user taps "Test Overlay" while `Settings.canDrawOverlays(context)` is `true`
- **THEN** a full-screen XML layout (`res/layout/overlay_nag.xml`) displaying a sample title, sample description, and a Close button is added via `WindowManager.addView()`, with Close initially disabled and showing `Close (5s)`
