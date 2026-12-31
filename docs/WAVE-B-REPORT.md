# Pix XR — Wave B Report (Interaction)

Date: 2026-12-31  
Repo remotes:
- `pixxr`: `https://github.com/ajmaluk/Pix-XR.git` (`main` seeded from Wave A `c1c8f59`; Wave B pushed to `pixxr/pix-development` — NOT merged to `main`, no release/publish)
- `origin`: `https://github.com/ajmaluk/Pix.git` (Wave A on `origin/pix-development`)
- `upstream`: `https://github.com/yessGlory17/android-vision.git`  
Provenance labels: **[Verified]** source/command output · **[Measured]** build/test artifact measurement · **[Assumption]** proposal/target · **[Unverified]** needs physical Galaxy A54 + Irusu Play VR Ultra proof.

> **Gate note:** `ANTIGRAVITY-WAVE-B-PROMPT.md` mentions starting after the d2k Wave A gate + Ajmal device test. Ajmal explicitly directed executing Wave B B1–B8 immediately after seeding `Pix-XR`. Wave A runtime behavior on A54 + Irusu remains **[Unverified]** and is included in the combined device-test checklist below.

## 1. Done per Slice (B1–B8, commit per slice, green build+tests each)

### B1 — Window bar rebuild (`fb29a72`)
- **[Verified]** Rebuilt primary window bar to **Close / Grab Pill / More (`…`) only**, thicker pill with angle-at-eye sizing (`6°–12°` clamped, height `>= 0.044 m` vs legacy `0.026 m`), generous hit pad, states `IDLE` / `HOVER` / `ARMED` / `DRAGGING` / `PINNED`. Secondary controls moved into the `…` popover so zero upstream capabilities were lost.
- **Files:** `WindowBar.kt`, `WindowBarTest.kt`, `TextPainter.kt`, `AppWindow.kt`, `Scene.kt`.

### B2 — GrabController (`7a13ec8`)
- **[Verified]** Added pure-Kotlin `GrabController` supporting any-axis drag, axis locks (`FREE`, `HORIZONTAL`, `VERTICAL`, `DEPTH`), vertical snap (`±3°` eye-level horizon), angle snap (`OFF`, `15°`, `45°`, `90°`), tilt lock, linear distance mapping across `0.6–12.0 m` at **gain `1.0`**, face-user while dragging, world-locked commit on release, and safe-cancel exact pose restore (Wave A Slice 1).
- **[Verified]** Fixed edge check during testing so `handDepthM` down to `0.001 m` clamps cleanly to `0.6 m` instead of reverting.
- **Files:** `GrabController.kt`, `GrabControllerTest.kt`, `AppWindow.kt`, `Scene.kt`.

### B3 — Hand ray, direct tap, two-hand resize (`d704953`)
- **[Verified]** Added Quest-style translucent 3D hand ray segment (handedness-aware, hover/active color states), hysteresis-based `DirectTapDetector` (cooldown + pinch-exclusive guard via `InputArbiter`), and `TwoHandResizeController` (deadzone, clamped min/max, safe-cancel restore).
- **[Verified]** Upgraded `CameraFeed` MediaPipe to `setNumHands(2)` with thermal gate (`allowTwoHands = !rung.envEffectsReduced`), carrying secondary hand tips/pinch/depth to `Scene` for dual-hand dots and two-hand pinch resize.
- **Files:** `HandInteraction.kt`, `HandInteractionTest.kt`, `CameraFeed.kt`, `Scene.kt`, `VrActivity.kt`.

### B4 — Multi-window lifecycle (`f73df25`)
- **[Verified]** Added `WindowLifecycle` (up to `3` windows, bounded close-recovery stack of `5` entries, summon pose facing current head pose within `0.8–3.5 m` and `[-25°, 25°]` pitch).
- **[Verified]** Added `hide/show` (detaches/reattaches virtual display surface without killing app state), `reopenLastClosed()`, `cycleFocus()`, `summonWindow()`, `pinned` protection in `arrange()`/`gather()`, wrist-menu actions (`Summon`, `Reopen`), window `…` menu (`Hide`, `Summon`), and sustained open-palm summon gesture (`> 1.4 s`, one-shot).
- **Files:** `WindowLifecycle.kt`, `WindowLifecycleTest.kt`, `Scene.kt`.

### B5 — Window minimap (`f61bb55`)
- **[Verified]** Added `WindowMinimap` top-down radar projection (`8 m` range clamped to radar edge, head-yaw-relative right/forward orientation).
- **[Verified]** Added interactive floating minimap panel (toggleable via wrist menu, window `…` menu, and BT controller `BUTTON_X` / `Ctrl+M`), color-coded for focused/pinned/hidden windows; ray/pinch tap focuses, tapping a hidden or already-focused blip summons it.
- **Files:** `WindowMinimap.kt`, `WindowMinimapTest.kt`, `Scene.kt`.

### B6 — Launcher / workspace / layouts (`20f53d5`)
- **[Verified]** Added `WorkspaceStore` (deterministic pipe-delimited persistence in `Prefs.workspacesData`, bounded `8` layouts / `3` windows each, corrupt-row resilience) saving `component`, `label`, `x/y/z`, `yaw/pitch`, `scale`, `distance`, `pixelW/H`, `pinned`, `hidden`, `axisLock`, `tiltLock`, and environment.
- **[Verified]** Added `Layouts` bar (`Desk`, `Living`, `Cinema`) in the Environments tab with one-tap Restore/Save (`S`) buttons; re-applies poses to open windows and launches missing saved apps when Shizuku is ready.
- **Files:** `WorkspaceStore.kt`, `WorkspaceStoreTest.kt`, `Prefs.kt`, `Scene.kt`.

### B7 — Virtual keyboard (`4817ade`)
- **[Verified]** Added `VirtualKeyboard` supporting **English QWERTY + Symbols/Numbers** and **Malayalam Unicode path** (vowels, consonants, matras, virama) with Shift, Space, Backspace, Enter, `EN ↔ ML` toggle, preview buffer, and independent per-hand cooldown (`160 ms`) for two-hand typing.
- **[Verified]** Added `oneway void text(int displayId, String chars)` in `IShellService.aidl` + `ShellService.kt`, strictly scoped to owned virtual displays (`if (!displays.containsKey(displayId)) return`), mapping ASCII via `KeyCharacterMap.getEvents` and Unicode (Malayalam) via `ACTION_MULTIPLE` `KeyEvent`. Secondary hand ray/pinch hits `keyboardKeyMap` independently without consuming hand 0's cooldown.
- **Files:** `VirtualKeyboard.kt`, `VirtualKeyboardTest.kt`, `IShellService.aidl`, `ShellService.kt`, `Scene.kt`.

### B8 — Controller / Bluetooth + accessibility (`31a33bd`)
- **[Verified]** Added `AccessibilityAndController` with immutable `physicalExitAlwaysAvailable = true`, seated default ON, high contrast panels/pill, text scale (`100% / 125% / 150%`), left/right handedness mirroring (tabs side, minimap side, hand ray side), reduced motion (instant panel ease), and full BT controller mapping (`A`=select, `B`=back/exit, `X`=minimap, `Y/Start`=home, `L1/R1`=cycle focus, `L2`=summon, `R2`=keyboard, `DPAD`/analog stick=page flip/nudge/scroll, `Ctrl+K`/`Ctrl+M`).
- **[Verified]** Exposed toggles in both `StartActivity` (`Accessibility & comfort` card) and in-VR Settings.
- **Files:** `AccessibilityAndController.kt`, `AccessibilityAndControllerTest.kt`, `Prefs.kt`, `StartActivity.kt`, `Scene.kt`, `VrActivity.kt`.

## 2. Verification Commands & Exact Results
- Final command: `./gradlew :app:assembleDebug :app:testDebugUnitTest` (with `JAVA_HOME` + `ANDROID_HOME` exported)
  - Result: **[Measured]** `BUILD SUCCESSFUL in 3s` (45 actionable tasks, configuration cache reused).
  - Final APK: `app/build/outputs/apk/debug/app-debug.apk`, **78,691,239 bytes** (+141,364 bytes vs Wave A; +609,954 bytes vs upstream baseline), SHA-256 `8127a26f47dfb36173b281f22728b10e20321faad32d60f81e880f92220df515`.
  - Unit tests: **[Measured]** **57/57 passed** across 15 suites (0 failures, 0 errors, 0 skipped):
    - `CoreTest`: 10 · `DiagnosticsTest`: 4 · `SafeCancelTest`: 6 · `ThermalControllerTest`: 5 · `DeviceProfileTest`: 4 · `HeadPoseBufferTest`: 4 · `InputArbiterTest`: 5
    - `WindowBarTest`: 2 · `GrabControllerTest`: 4 · `HandInteractionTest`: 3 · `WindowLifecycleTest`: 2 · `WindowMinimapTest`: 1 · `WorkspaceStoreTest`: 2 · `VirtualKeyboardTest`: 3 · `AccessibilityAndControllerTest`: 2
- Rules & privacy checks:
  - **[Verified]** Merged debug manifest check: **0 `INTERNET` permission matches**.
  - **[Verified]** `ShellService.kt` remains strictly virtual-display-scoped (no unrestricted shell, no main-display injection).
  - **[Verified]** GPL-3.0 `LICENSE`, `README.md`, and `Inter-OFL.txt` notices untouched.
  - **[Verified]** `git remote pixxr` configured (`https://github.com/ajmaluk/Pix-XR.git`).

## 3. Unproven `[Unverified]` & Exact Ajmal Device-Test Steps (Galaxy A54 + Irusu Play VR Ultra)
All Wave A + Wave B runtime checks are **[Unverified]** on hardware until tested:
1. **Window bar & GrabController (B1–B2):** Open 1 app window. Verify only Close / thicker Pill / `…` appear. Test FREE, `HORIZONTAL`, `VERTICAL`, `DEPTH` drag, angle snap `15°/45°/90°`, tilt lock, distance `0.6–12 m`, pin lock, and tracking-loss cancel returning window to exact pre-drag pose.
2. **Hand ray, direct tap & two-hand resize (B3):** Turn on hand tracking in passthrough. Confirm visible Quest-style ray line + hover highlight, pinch click, direct tap near a close panel, and two-hand pinch resize (confirm cancelling one hand restores original size). Watch thermal/FPS impact in diagnostics overlay.
3. **Lifecycle, summon & minimap (B4–B5):** Open 2–3 apps. Hide/show a window, close & `Reopen` from wrist menu, trigger summon via wrist menu / sustained palm hold (`> 1.4 s`), measure summon feel (`< 1 s` target), open minimap and tap blips to focus/summon.
4. **Workspace layouts (B6):** Place windows, open `Environments → Layouts`, tap `S` on `Desk`, move/close windows, tap `Desk` to restore poses (and relaunch missing apps).
5. **Virtual keyboard EN + Malayalam (B7):** Focus a text field (e.g. browser/notes), open keyboard via `…` or wrist menu, type EN and switch to `ML` for Malayalam Unicode. Record whether One UI / target app accepts `ACTION_MULTIPLE` Malayalam characters cleanly. Test tapping keys with both hands.
6. **BT controller & accessibility (B8):** Pair Bluetooth controller/keyboard; test `A/B/X/Y/L1/R1/L2/R2`, DPAD, thumbstick, `Ctrl+K/M`. Toggle High contrast, Left-handed (verify tabs/minimap/ray mirror), Reduced motion, and Text size `125%/150%`. Confirm physical exit works in every state.
7. **Combined Wave A checks:** Enable Diagnostics overlay, export `pix-session-log.csv` after 30-min session, verify 20/20 safe-cancel trials, log `DeviceProfile` source in logcat, and complete Irusu physical camera/lens gate (1 Jan).

## 4. Blockers / Risks
- **Hardware gate:** Irusu Play VR Ultra rear-camera cutout visibility and A54 lens comfort remain **[Unverified]** (arriving 1 Jan 2027).
- **Malayalam Unicode injection:** Android `ACTION_MULTIPLE` `KeyEvent` behavior is app/IME-dependent on One UI and may require an IME companion or clipboard fallback in Wave C/D if target apps ignore `ACTION_MULTIPLE` characters.
- **2-hand thermal load:** Running MediaPipe with `setNumHands(2)` increases CPU/GPU load on Exynos 1380; thermal ladder drops `allowTwoHands` when `envEffectsReduced` triggers (`40.5°C`+), still **[Unverified]** on A54.
- **Virtual display resize / room drift:** Restoring `WorkspaceStore` poses depends on ARCore relocalization for room alignment; saved `pixelW/H` resizing on restore is not forced yet to avoid disrupting apps that resist live resize.
- **Pre-existing upstream warnings:** 3 Kotlin parameter-name warnings in `StartActivity.kt` / `VrActivity.kt`.

## 5. One Next Action
**Install `app-debug.apk` on Galaxy A54 (1 Jan Irusu gate), run Wave A + Wave B device checks above, and share `pix-session-log.csv` + short videos for d2k diff gate before starting Wave C.**
