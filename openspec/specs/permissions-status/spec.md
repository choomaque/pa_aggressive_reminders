# permissions-status Specification

## Purpose

Provides live diagnostics and direct Android/Samsung Settings shortcuts for every permission and battery setting required for reliable reminders, overlays, usage tracking, and geofencing.

## Requirements

### Requirement: Live permission and reliability status checks
The system SHALL check and display live granted/missing status for `SYSTEM_ALERT_WINDOW`, `PACKAGE_USAGE_STATS`, `SCHEDULE_EXACT_ALARM`, `POST_NOTIFICATIONS`, `ACCESS_FINE_LOCATION`, `ACCESS_BACKGROUND_LOCATION`, and unrestricted battery optimization (`isIgnoringBatteryOptimizations`).

#### Scenario: Status refreshes on resume from Settings
- **WHEN** the user taps a permission shortcut, grants or revokes the permission in Android Settings, and returns to the app
- **THEN** the screen re-evaluates all statuses on lifecycle `ON_RESUME` and reflects the updated state immediately

#### Scenario: Background location prerequisite gating
- **WHEN** `ACCESS_FINE_LOCATION` is not yet granted
- **THEN** the `ACCESS_BACKGROUND_LOCATION` action clearly indicates that fine location must be granted first before opening the "Allow all the time" setting

### Requirement: Direct Settings intent shortcuts
The system SHALL provide a button on each ungranted permission item (and allow re-opening granted items) to launch the corresponding Android/Samsung system Settings screen or runtime permission dialog, falling back safely to the app's Settings details screen if a specific intent cannot resolve.

#### Scenario: Unresolvable OEM intent fallback
- **WHEN** a specific Settings intent has no matching activity or throws `ActivityNotFoundException`
- **THEN** the app falls back to `Settings.ACTION_APPLICATION_DETAILS_SETTINGS` for this package instead of crashing

### Requirement: Samsung One UI reliability checklist
The system SHALL display a concise checklist on the Permissions screen reminding the user of Samsung One UI background-killing settings that cannot be read reliably via standard Android APIs (Battery → Unrestricted, excluding the app from Sleeping/Deep Sleeping Apps, and locking the app in Recents if desired).

#### Scenario: Checklist visible on start screen
- **WHEN** the user opens the Permissions & Reliability screen
- **THEN** the Samsung One UI checklist is visible alongside the live permission cards
