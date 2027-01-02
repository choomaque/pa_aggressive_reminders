# Design

## Context

See [proposal.md](proposal.md) for motivation and scope. Relevant baseline facts verified in the repository:
- `data/Models.kt` already defines `@Serializable data class PinRecord(saltBase64, hashBase64, iterations, failedAttempts, lockedUntilEpochMillis)` (lines 118–124); `ModelsTest.kt` tests it with `iterations = 600_000`.
- `AndroidManifest.xml` already sets `android:allowBackup="false"` (line 32).
- `ReminderApp.kt` hosts `AppContainer` with `routinesDataStore` and `runtimeStateDataStore`, both using `resetWhenCorrupt(...)` -> `emptyPreferences()`, and `JsonPreference` logs and falls back to defaults.
- `system/GuardService.kt` stops itself when zero routines are enabled, so `ACTION_SCREEN_OFF` listeners for the PIN lock cannot live in `GuardService`.
- `ui/PermissionsScreen.kt` currently uses its own `Scaffold(bottomBar = ...)` with `navigationBarsPadding()` for **Test Overlay**.
- `ui/RoutineEditorScreen.kt` keeps `draft`, `frequency`, `cooldown`, and `editedTrigger` in `retain { mutableStateOf(...) }`; `ui/TriggerEditors.kt`'s `LocationEditor` (lines 417–420) keeps `locations`, `radius`, and un-added paste text `input` in local `retain` state.
- `gradle/libs.versions.toml` has no `material-icons-extended` dependency; UI uses minimal 24dp monochrome vector drawables like `res/drawable/ic_arrow_back.xml`.
- `minSdk = 37`, `targetSdk = 37`: per Android 17 behavior changes, `ContentCaptureManager.setContentCaptureEnabled(false)` is deprecated and ignored for `targetSdk >= 37`, making `FLAG_SECURE` mandatory to disable Content Capture.

## Goals / Non-Goals

**Goals:**
- Implement Decision #8 from Slice 1's architecture blueprint with Option A `FLAG_SECURE`, 3-tab bottom navigation, `120s` background auto-lock, and persistent pinned drafts on auto-lock / process death.
- Keep all policy math, crypto, and persistence logic pure-Kotlin / DataStore testable with zero new dependencies.
- Preserve existing `Routine`, `Trigger`, `PinRecord`, `JsonPreference`, `engine/*`, `system/*`, and `overlay/*` code unchanged.

**Non-Goals:**
- Forgot-PIN backdoor, recovery question, or biometric bypass (clearing app storage is the sole reset path in v1).
- `FLAG_SECURE` on `OverlayController` (separate `WindowManager` window; nag reminders display over other apps by design).
- Multiple concurrent draft slots (single active draft slot only).
- Global rename from `"Routine"` to `"Task"` across existing code and editor strings (bottom tab label is **Tasks**; internal types and editor strings stay `Routine`).
- Touching `openspec/changes/location-geofence-v2/` or `Trigger.PhoneUnlock` (Slice 7).

## Architecture & Flow

```text
MainActivity launch / onResume
  |
  v
[pin_prefs loading] ---> Blank Surface (FLAG_SECURE = true)
  |
  +-- Corrupt ---------> PinCorruptScreen (FLAG_SECURE = true; no bypass)
  |
  +-- Unset -----------> 3-Tab Shell (FLAG_SECURE = true ONLY on PIN Lock tab)
  |
  +-- Set
        |-- unlocked & !screenOff & bg < 120s --> 3-Tab Shell (FLAG_SECURE = true)
        +-- locked (cold start | screenOff | bg >= 120s)
              |
              +--> if editing dirty routine: save RoutineDraft(pinned = true), route = Tasks
              v
        PinDialScreen (FLAG_SECURE = true; replaces AppScreens in composition)
              |-- wrong PIN -> failedAttempts++ (>= 5: 30s..15m persisted backoff)
              +-- valid PIN -> reset counters, unlock -> 3-Tab Shell

3-Tab Shell (Scaffold with bottom NavigationBar):
  [Tasks]        -> RoutineListScreen (pinned Draft card above saved routines; + FAB)
  [PIN Lock]     -> PinSettingsScreen (setup / change / disable; BackButton only in sub-steps)
  [Permissions]  -> PermissionsScreen (Test Overlay inside LazyColumn; no nested bottomBar)

RoutineEditor (bottom NavigationBar hidden):
  onStop(!isChangingConfigurations) & dirty -> DraftStore.save(draft)
  auto-lock / cold start with saved draft   -> DraftStore.pin() -> shown pinned at top of Tasks
  Save / Delete / Back / Discard            -> DraftStore.clear()

Unblocked background path:
  GuardService / AlarmReceiver / GeofenceReceiver -> OverlayController (separate window)
```

## Decisions

1. **Option A for `FLAG_SECURE` (owner decision):**
   - `MainActivity.onCreate()` calls `window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)` before `setContent {}` so there is no unflagged first frame.
   - `LaunchedEffect(shouldBeSecure)` toggles `FLAG_SECURE` where `shouldBeSecure = loadState !is PinLoadState.Unset || screen == Screen.Tab(AppTab.PIN_LOCK)`.
   - *Rationale:* Blocks Recents snapshots of routine titles/addresses, screenshots, casting, and Android 17 Content Capture everywhere while a PIN is enabled (and on the PIN Lock tab before initial setup). Android Studio Compose Previews are unaffected.
   - *Alternative rejected:* Option B (`FLAG_SECURE` on PIN screens + `setRecentsScreenshotEnabled(false)`), rejected by owner in favor of blocking Content Capture and screenshots across all screens while PIN lock is on.

2. **Fail-closed `pin_prefs` DataStore (`data/PinStore.kt`):**
   - Do **not** reuse `JsonPreference` with `default = null`, which would silently unlock/disable the PIN on corruption.
   - Model `PinLoadState` as `Loading | Unset | Set(record) | Corrupt`.
   - Use two keys: `PIN_RECORD_KEY = stringPreferencesKey("pin_record")` and `CORRUPT_FLAG_KEY = booleanPreferencesKey("pin_corrupt")`.
   - `ReminderApp.kt` supplies a `ReplaceFileCorruptionHandler` returning `preferencesOf(CORRUPT_FLAG_KEY to true)` instead of `emptyPreferences()` so file-level corruption stays distinguishable from a genuinely unset store.
   - Validate decoded `PinRecord` (`saltBase64.isNotBlank()`, `hashBase64.isNotBlank()`, `iterations > 0`, `failedAttempts >= 0`); any parse/validation error logs and emits `Corrupt`.

3. **Pure-Kotlin crypto & policy (`security/PinCrypto.kt`, `security/PinPolicy.kt`):**
   - `PBKDF2WithHmacSHA256` via JDK `SecretKeyFactory`, `DEFAULT_ITERATIONS = 600_000`, `SALT_BYTES = 16` (`SecureRandom`), `KEY_LENGTH_BITS = 256`, `java.util.Base64`, constant-time `MessageDigest.isEqual`.
   - Clear password `CharArray` and call `PBEKeySpec.clearPassword()` in `finally`.
   - Verify using `record.iterations` (forward-compatible with future iteration bumps).
   - Run hashing on `Dispatchers.Default`; guard all `unlock` / `setInitialPin` / `changePin` / `disablePin` operations with a `Mutex` and expose `isBusy: StateFlow<Boolean>` to prevent double-submit races on `failedAttempts`.
   - Backoff math: `0L` for `failedAttempts < 5`; `(30_000L shl (failedAttempts - 5).coerceAtMost(5)).coerceAtMost(900_000L)` for `>= 5` (`30s, 60s, 120s, 240s, 480s, 900s, 900s...`).
   - Backward clock-jump clamp: `remainingLockoutMillis` caps `(lockedUntilEpochMs - nowEpochMs)` at `MAX_BACKOFF_MS` (`900_000L`) so NTP/manual clock changes cannot cause >15 min lockouts.
   - `PinSettingsScreen` verifies the current PIN through the exact same `Mutex`-guarded attempt/backoff path as `PinDialScreen`.

4. **`120s` background auto-lock & `AppContainer`-scoped `ACTION_SCREEN_OFF`:**
   - `BACKGROUND_LOCK_TIMEOUT_MS = 120_000L` (owner decision: copying Maps links/addresses from other apps).
   - `onActivityStop(nowElapsedMs, isChangingConfigurations)` records monotonic `backgroundedAtElapsedMs` only when `!isChangingConfigurations`, unlocked, and a PIN is set.
   - `AppContainer` registers a dynamic `ACTION_SCREEN_OFF` receiver on `applicationContext` with `Context.RECEIVER_EXPORTED` (matches `GuardService.kt` and stays active even when zero routines are enabled).
   - `PinLockManager` starts with `isUnlocked = false` and `loadState = Loading`. Cold start always locks if a PIN is set.

5. **Replace (do not cover) protected Compose UI when locked:**
   - `PinGate` renders `PinDialScreen` or `PinCorruptScreen` *instead of* `AppScreens` so routine titles are absent from the Compose semantics/accessibility tree while locked.
   - Back press on `PinDialScreen` is not intercepted (exits/backgrounds the Activity cleanly).

6. **3-tab bottom `NavigationBar` (`MainActivity.kt`):**
   - `AppTab { TASKS, PIN_LOCK, PERMISSIONS }` inside a `Screen` sealed interface (`Tab(val tab: AppTab)` and `RoutineEditor(val routineId: String?, val fromDraft: Boolean = false)`).
   - Bottom `NavigationBar` appears only on `Screen.Tab`; hidden on `RoutineEditor`, `TriggerEditor`, `PinDialScreen`, and `PinCorruptScreen`.
   - `PermissionsScreen` drops its nested `Scaffold(bottomBar = ...)` (and duplicate `navigationBarsPadding()`) and moves **Test Overlay** inside its `LazyColumn`.
   - `RoutineListScreen` drops the top-bar `Permissions` button; tapping the missing-permissions banner switches to `Tab(PERMISSIONS)`.
   - `PinSettingsScreen` hides `BackButton` at the tab root and shows it (with `BackHandler`) only inside sub-steps (`CONFIRM_NEW`, `VERIFY_CURRENT`).

7. **Isolated single-slot `draft_routine` DataStore (`data/DraftStore.kt`):**
   - Dedicated `"draft_routine"` Preferences DataStore using `JsonPreference<RoutineDraft?>` (default `null` on corruption — safe, unlike `pin_prefs`).
   - `@Serializable data class RoutineDraft(val routine: Routine, val frequencyText: String, val cooldownText: String, val isNew: Boolean, val pinned: Boolean = false)`.
   - Saved routines in `RoutineStore` remain untouched and active while an edit is drafted.
   - Snapshot collection: `MainActivity` holds a non-Compose `draftSnapshotProvider: (() -> RoutineDraft?)?`. `RoutineEditorScreen` registers its provider via `DisposableEffect`, returning `null` when clean (unmodified from initial baseline). `TriggerEditor` accepts an optional `onRegisterSnapshot: ((() -> Trigger?)?) -> Unit` so `LocationEditor` merges un-added paste text (`addLocationLines(locations, input)`) and current `radius` when flushing.
   - Lifecycle:
     - `onStop(!isChangingConfigurations)` inside `RoutineEditor`: flush dirty snapshot to `DraftStore` (so OS process death never loses work; staying `< 120s` keeps the user in the editor).
     - `onAutoLocked` (screen-off or `120s` timeout): persist dirty snapshot with `pinned = true` and reset `screen = Screen.Tab(AppTab.TASKS)`.
     - Cold start with an existing saved draft in `DraftStore`: treat it as pinned (`pinned = true`) on **Tasks**.
     - Explicit **Save**, **Delete**, **Back** out of `RoutineEditor`, or **Discard** on the pinned card clears `DraftStore`.

8. **Custom in-app dial pad & minimal vector drawables:**
   - Shared `PinPad` composable (`1–9`, `Clear`, `0`, `Backspace`, explicit **Submit** button, `>= 56.dp` targets, scrollable container for landscape/large font sizes) avoids soft-keyboard history, clipboard suggestions, and autofill.
   - Entered-digit dots reflect typed count only (never fixed to the stored PIN length).
   - Four minimal 24dp vector drawables (`ic_tasks.xml`, `ic_lock.xml`, `ic_permissions.xml`, `ic_backspace.xml`) avoid adding `material-icons-extended`.

## Risks / Trade-offs

- **[`OverlayController` not covered by `FLAG_SECURE`]** → Nag overlays render in a separate `WindowManager` window; routine title/description remain visible when a nag fires. Accepted as inherent to overlays.
- **[`FLAG_SECURE` blocks UI screenshots while PIN is set]** → Owner explicitly chose Option A; Android Studio Compose Previews remain unaffected, and screenshots work whenever PIN lock is disabled on **Tasks** / **Permissions**.
- **[`600_000` PBKDF2 iterations latency (~200–500 ms on S23)]** → Executed on `Dispatchers.Default` with `isBusy` disabling **Submit** to avoid jank and duplicate attempts.
- **[Manual forward clock jump bypasses `lockedUntilEpochMillis`]** → Accepted trade-off so backoff survives reboots without extra complexity; backward jumps are clamped to `15 min`.
- **[Forgetting PIN loses access to routines]** → Documented warning in `PinSettingsScreen` and `PinCorruptScreen`; `android:allowBackup="false"` already prevents cloud transfer.
- **[Single draft slot]** → Opening a different routine in the editor and triggering auto-lock replaces the previous draft slot. Keep visible with explicit **Discard** on the pinned card.
- **[Top-bar / editor wording mix (`Tasks` tab vs `Routine` editor)]** → Intentional minimal diff; record as an easy follow-up string rename if desired later.
