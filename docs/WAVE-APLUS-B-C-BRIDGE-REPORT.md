# Pix XR — Pix Bridge + Wave A+ / B-Polish / C Report

Date: 2026-12-31  
Package: `in.uthakkan.pix` (label: **Pix**, installs beside legacy `dev.kurucan.vision`)  
Remote: `pixxr` (`https://github.com/ajmaluk/Pix-XR.git`)  
Provenance labels: **[Verified]** source/command output · **[Measured]** build/test artifact measurement · **[Assumption]** proposal/target · **[Unverified]** needs physical Galaxy A54 + Irusu Play VR Ultra proof.

## 1. Pix Bridge (No-Separate-Shizuku Auto-Setup & Honesty Gate)
Per `docs/plan/SHIZUKU-AUTO-SETUP.md`:
- **[Verified]** Android does **not** grant shell privilege to normal apps, and embedding Shizuku code does **not** create privilege. True in-app Wireless Debugging pairing requires **TLS 1.3 + SPAKE2 (`TLS-EXPORTKEYINGMATERIAL`)** plus **app-wide `android.permission.INTERNET`** (to reach `127.0.0.1:<port>`).
- **[Verified]** We kept `android.permission.INTERNET` **OFF** (merged debug manifest verified 0 matches) and did **not** ship a fake/un-audited pairing client.
- **[Verified]** Implemented [PixBridge.kt](file:///Users/uk/Development/Pix/app/src/main/kotlin/dev/kurucan/vision/PixBridge.kt) + Setup Wizard inside [StartActivity.kt](file:///Users/uk/Development/Pix/app/src/main/kotlin/dev/kurucan/vision/StartActivity.kt):
  - Live capability probe: Shizuku installed/running/permission, ARCore availability, Camera permission, Developer Options, Wireless Debugging (`adb_wifi_enabled`), passive root-binary detection, Keystore key status, `INTERNET` permission status.
  - One-tap deep links: Install/Open/Grant Shizuku, Open Developer Options, Open Wireless Debugging (with safe OEM fallbacks), Copy 1-line computer ADB fallback command.
  - 6-digit pairing code validator (`validatePairingCode`), strict loopback-only host policy (`127.0.0.1`/`localhost`/`::1` only), strict restricted bridge command allowlist (rejects `;`, `&&`, `|`, `$()`, `rm`, `pm`, `settings`, `input`, etc.).
  - Hardware/OS-backed **AndroidKeyStore RSA-2048 identity** (`in.uthakkan.pix.bridge_identity`) with **Revoke** button (deletes Keystore alias, zero plaintext key on disk).
  - Clear recovery guidance for fresh device, rebooted phone, stopped Shizuku, denied permission, or root fallback.
- **What is still required for zero-separate-Shizuku pairing:** (1) Ajmal's explicit approval to add app-wide `INTERNET` with `network_security_config` + loopback enforcement, and (2) integrating an audited TLS 1.3 + SPAKE2 client (e.g. BoringSSL/Conscrypt exporter or audited open-source ADB Wi-Fi module compatible with GPL-3.0).

## 2. Wave A+ Improvements (`REVIEW-GATE-31DEC.md`)
- **Performance profiles** ([PerformanceProfile.kt](file:///Users/uk/Development/Pix/app/src/main/kotlin/dev/kurucan/vision/PerformanceProfile.kt)): `Eco`, `Balanced`, `Performance`, `Cinema`, `Connect` — **thermal ladder ALWAYS overrides** stricter limits (`43°C`/`SEVERE` pauses camera; `47°C`/`CRITICAL` exits). Exposed in `StartActivity` + VR Settings.
- **Tracking recovery** ([TrackingRecovery.kt](file:///Users/uk/Development/Pix/app/src/main/kotlin/dev/kurucan/vision/TrackingRecovery.kt)): `TRACKING` / `RECOVERING` / `LOST_FROZEN` state machine with hold-to-resume (`400 ms`), freezes windows and shows `"Tracking lost — windows frozen"`.
- **Emergency exit**: Hold **Volume Down for `1.5 s`** inside stereo VR to safe-cancel and exit immediately (short press still toggles Home).
- **Per-eye lens calibration grid**: Toggleable crosshair/grid overlay (`drawCalibrationGrid` in `Scene.kt`) for IPD/FOV/distortion tuning inside Irusu.
- **Window slots & sizing** ([WindowSlots.kt](file:///Users/uk/Development/Pix/app/src/main/kotlin/dev/kurucan/vision/WindowSlots.kt)): `MAIN` (`0°`), `LEFT` (`+38°`), `RIGHT` (`-38°`) slot assignment; default new window size `960×600` (`600×960` portrait).
- **Audio focus**: `AudioFocusRequest` requested on VR start, abandoned on VR stop (`VrActivity.kt`).

## 3. Wave B Polish (`REVIEW-GATE-31DEC.md`)
- **One Euro filter** ([OneEuroFilter.kt](file:///Users/uk/Development/Pix/app/src/main/kotlin/dev/kurucan/vision/OneEuroFilter.kt)): Zero-alloc low-jitter/low-latency hand ray smoothing replacing ad-hoc exponential smoothing.
- **Resting hand zone + Double-pinch** ([HandGestureExtras.kt](file:///Users/uk/Development/Pix/app/src/main/kotlin/dev/kurucan/vision/HandGestureExtras.kt)): Suppresses accidental pinches when hand rests low (`yTan < -0.45`); double-pinch within `450 ms` summons focused window.

## 4. Wave C Immersion (`FEATURE-LIST.md`)
- **Passthrough confidence states** ([PassthroughState.kt](file:///Users/uk/Development/Pix/app/src/main/kotlin/dev/kurucan/vision/PassthroughState.kt)): Explicitly distinguishes `LIVE_CAMERA` / `LIVE_ARCORE_FRESH` vs `CACHED_PANO_STALE` (`"Cached room (not live)"`, `isLive = false`) / `THERMAL_PAUSED` / `NO_PERMISSION` / `UNAVAILABLE`.
- **Articulated 21-point hand skeleton** ([HandSkeleton.kt](file:///Users/uk/Development/Pix/app/src/main/kotlin/dev/kurucan/vision/HandSkeleton.kt)): Full wrist + palm + 5-finger bone overlay in 3D from MediaPipe landmarks; gracefully drops back to 5 fingertip dots under heat (`envEffectsReduced`) or when toggled off.
- **Immersion modes** ([ImmersionModes.kt](file:///Users/uk/Development/Pix/app/src/main/kotlin/dev/kurucan/vision/ImmersionModes.kt)): `Standard`, `Cinema`, `Gaming Focus`, `Media SBS`, `Media 180°`, `Media 360°` cycled from wrist menu (dimming, chrome hide, target profile).
- **Experimental Guardian** ([ExperimentalGuardian.kt](file:///Users/uk/Development/Pix/app/src/main/kotlin/dev/kurucan/vision/ExperimentalGuardian.kt)): Head-origin radius warning (default OFF, `0.85 m` seated / `1.50 m` standing) with explicit disclaimer `"EXPERIMENTAL — NOT a safety system"`.
- **HUD Widgets & Local Capture** ([HudWidgets.kt](file:///Users/uk/Development/Pix/app/src/main/kotlin/dev/kurucan/vision/HudWidgets.kt) + `VrActivity.saveScreenshotIfRequested`): Session timer, clock, battery/thermal/passthrough/tracking/guardian status bar, quick **Files / Browser** launch shortcuts from wrist menu, and local screenshot capture to `Pictures/Pix/pix-shot-*.png` via MediaStore (zero storage permission, zero internet).

## 5. Build, Manifest & Test Results
- **[Measured]** `./gradlew :app:assembleDebug :app:testDebugUnitTest` → `BUILD SUCCESSFUL in 3s`
- **[Measured]** APK: `~/Desktop/Pix.apk` — **79,040,867 bytes**, SHA-256 `3a6bc9d0ed2da103b9ffbf0d63d2aec59503ecf08524990795d4006cc32579f8`.
- **[Verified]** Merged debug manifest: **0 `INTERNET` permission matches**, `package="in.uthakkan.pix"`, `ShizukuProvider` `authorities="in.uthakkan.pix.shizuku"`.
- **[Measured]** Unit tests: **71/71 passed** across **20 suites** (`0` failures, `0` errors, `0` skipped):
  - New suites this pass: `PixBridgeTest` (4), `WaveAPlusTest` (3), `WaveBPolishTest` (2), `WaveCImmersionTest` (3), `WaveCWidgetsTest` (2).
  - Existing suites kept green: `AccessibilityAndControllerTest` (2), `CoreTest` (10), `DeviceProfileTest` (4), `DiagnosticsTest` (4), `GrabControllerTest` (4), `HandInteractionTest` (3), `HeadPoseBufferTest` (4), `InputArbiterTest` (5), `SafeCancelTest` (6), `ThermalControllerTest` (5), `VirtualKeyboardTest` (3), `WindowBarTest` (2), `WindowLifecycleTest` (2), `WindowMinimapTest` (1), `WorkspaceStoreTest` (2).

## 6. Unproven `[Unverified]` & Device-Test Steps
All runtime behavior on Galaxy A54 + Irusu Play VR Ultra remains **[Unverified]**:
1. Side-by-side install & launch of `~/Desktop/Pix.apk` (`in.uthakkan.pix`) beside Vision; check Setup Wizard capability readout, deep links, Keystore key create/revoke, and copyable ADB command.
2. Optics & A+: toggle `Per-eye lens calibration grid` inside Irusu, verify Volume-Down `1.5 s` emergency exit, test `Eco/Balanced/Performance/Cinema/Connect` with diagnostics CSV, verify `960×600` window slots (`MAIN`/`LEFT`/`RIGHT`) and tracking-loss freeze label.
3. B polish: verify One Euro smoothness, lap resting zone suppression, double-pinch summon.
4. Wave C: confirm `"Cached room (not live)"` vs `"Live camera (ARCore)"`, 21-point hand skeleton heat/FPS, wrist `Shot` saving to `Pictures/Pix`, `Files`/`Browser` shortcuts, `Gaming Focus`/`Cinema` mode toggle, Experimental Guardian warning.

## 7. Remaining Work / Blockers
- **Embedded ADB TLS 1.3 + SPAKE2 pairing** awaits explicit approval for `INTERNET` permission + audited SPAKE2/TLS library.
- **Wave C advanced items not yet hardware-proven / deferred:** ARCore Depth API occlusion (needs A54 depth support check), persistent Cloud/local anchors, 180°/360° equirect sphere video player shader (mode metadata preset added), notification listener widget.
- **Malayalam Unicode IME:** One UI app acceptance of `ACTION_MULTIPLE` still needs A54 test.
- **Wave D (future):** Connect PC streaming (720p60 spike), offline voice EN→Malayalam.
