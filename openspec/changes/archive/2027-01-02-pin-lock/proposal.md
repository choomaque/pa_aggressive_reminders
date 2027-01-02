# Proposal

## Why

Anyone with temporary access to an unlocked phone can currently disable or delete reminders, inspect private routine titles and saved locations, or revoke required permissions. Slice 6 adds an optional full-app PIN lock while keeping background reminder overlays active, preserves in-progress routine edits across auto-lock via a pinned draft, and organizes top-level navigation into three bottom tabs (**Tasks**, **PIN Lock**, **Permissions**).

## What Changes

- **Full-app PIN lock (`pin-lock`):**
  - Optional 4–8 digit PIN entered on a custom in-app dial pad (no soft keyboard history/autofill) with an explicit **Submit** button (never auto-submits, avoiding length leakage).
  - Double-confirm on initial setup; current PIN required to change or disable (sharing the same attempt counter and backoff).
  - Salted `PBKDF2WithHmacSHA256` hashing (`600_000` iterations, 16-byte salt, 256-bit key) using JDK `SecretKeyFactory` and constant-time comparison, reusing the existing `PinRecord` model in `data/Models.kt`.
  - Persisted exponential backoff: 5 free attempts, then `30s` lockout doubling on each further failure up to a `15 min` cap; remaining lockout clamped to `15 min` against backward clock jumps.
  - Fail-closed storage in a dedicated `pin_prefs` Preferences DataStore file: file or JSON corruption never silently unlocks or disables the PIN; it renders a locked recovery notice instructing the user to clear app storage.
  - No forgot-PIN backdoor, recovery question, or biometric bypass in v1.
  - Auto-lock after `120s` in the background (allowing time to copy geolocation links/addresses from other apps) or immediately on `ACTION_SCREEN_OFF` via an `AppContainer`-scoped dynamic receiver (works even when zero routines are enabled and `GuardService` is stopped). Cold launch starts locked with a blank gate (no 1-frame routine flash).
  - **`FLAG_SECURE` (Option A):** enabled across the entire `MainActivity` window whenever `pin_prefs` is loading, a PIN is set, or corruption is detected, **and** while on the **PIN Lock** tab prior to initial setup. Blocks screenshots, Recents previews, and Android 17 Content Capture (`setContentCaptureEnabled(false)` is ignored for `targetSdk >= 37`). Background nag overlays in `OverlayController` run in a separate `WindowManager` window and continue unaffected.
- **3-tab bottom navigation (`routine-management`, `manual-test-overlay`):**
  - Add a persistent horizontal bottom `NavigationBar` with three tabs: **Tasks**, **PIN Lock**, and **Permissions** (hidden inside `RoutineEditor` and while locked).
  - Remove the top-bar `Permissions` button from `RoutineListScreen` and move `Test Overlay` out of `PermissionsScreen`'s nested `bottomBar` into its scrollable list to avoid stacking two bottom bars.
- **Pinned draft persistence across auto-lock and process death (`routine-management`, `routine-persistence`):**
  - Store unsaved dirty edits from `RoutineEditor` (including un-added pasted lines in `LocationEditor`'s input field) in a dedicated `draft_routine` Preferences DataStore file, isolated from `routines` and `runtime_state` so `GuardService`, `RoutineEvaluator`, and `GeofenceManager` never see incomplete drafts.
  - When auto-lock engages (or the process restarts with a saved draft), pin a **Draft** card at the top of **Tasks** with tap-to-resume and explicit **Discard**; keep any existing saved routine untouched and active until **Save** is tapped.
  - Viewing a routine without edits does not create a draft; explicit **Save**, **Delete**, or **Back** out of `RoutineEditor` clears the draft.
- **Zero new dependencies:** Uses JDK crypto + `java.util.Base64` (`minSdk = 37`) and four minimal 24dp vector drawables (`ic_tasks.xml`, `ic_lock.xml`, `ic_permissions.xml`, `ic_backspace.xml`).

## Capabilities

### New Capabilities

- `pin-lock`: Full-app 4–8 digit PIN protection with salted `PBKDF2WithHmacSHA256`, fail-closed `pin_prefs` storage, persisted exponential backoff with clock-jump clamping, `120s` background / immediate screen-off auto-lock, Option A `FLAG_SECURE`, and unblocked background reminder overlays.

### Modified Capabilities

- `routine-management`: Replace the top-bar Permissions link with a 3-tab bottom `NavigationBar` (**Tasks**, **PIN Lock**, **Permissions**), hide it inside the editor/lock screens, and pin an unsaved **Draft** card at the top of **Tasks** when auto-lock or process death interrupts dirty edits.
- `routine-persistence`: Add separate Preferences DataStore boundaries for fail-closed `pin_prefs` (distinct from default-resetting stores) and isolated `draft_routine` (`RoutineDraft`, single slot).
- `manual-test-overlay`: Update navigation wording so **Permissions & reliability** is reached from the **Permissions** bottom tab, and place **Test Overlay** inside its scrollable content instead of a nested bottom bar.

## Impact

- **New Kotlin sources:** `security/PinPolicy.kt`, `security/PinCrypto.kt`, `security/PinLockManager.kt`, `data/PinStore.kt`, `data/DraftStore.kt`, `ui/PinDialScreen.kt`, `ui/PinSettingsScreen.kt`.
- **Modified Kotlin sources:** `ReminderApp.kt`, `MainActivity.kt`, `ui/RoutineListScreen.kt`, `ui/RoutineEditorScreen.kt`, `ui/TriggerEditors.kt`, `ui/PermissionsScreen.kt`.
- **New/modified resources:** `res/drawable/ic_tasks.xml`, `res/drawable/ic_lock.xml`, `res/drawable/ic_permissions.xml`, `res/drawable/ic_backspace.xml`, `res/values/strings.xml`.
- **Unchanged core files:** `data/Models.kt` (`PinRecord` already matches), `data/JsonPreference.kt`, `engine/*`, `system/*`, `overlay/*`, `AndroidManifest.xml` (`android:allowBackup="false"` already set), `gradle/libs.versions.toml`, `app/build.gradle.kts`.
- **New JVM unit tests:** `security/PinPolicyTest.kt`, `security/PinCryptoTest.kt`, `data/PinStoreTest.kt`, `data/DraftStoreTest.kt`.
