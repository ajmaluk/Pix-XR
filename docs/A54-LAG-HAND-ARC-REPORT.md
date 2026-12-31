# Pix XR — A54 Video + Log Fix Report

Date: 2027-01-01  
Base commit: `92d9e5c`  
Flavors built: `standard` (`~/Desktop/Pix.apk`, NO AccessibilityService) and `autopair` (`~/Desktop/Pix-AutoPair.apk`, optional consented Settings-only helper)

## 1. Root Causes & Fixes Applied

| A54 Issue | Root Cause Found | Fix Implemented | File(s) |
| --- | --- | --- | --- |
| **Lag (`p95 25–80 ms`, `1,401/4,318` dropped)** | 1. `recordDemo()` rendered a 3rd full 1080p pass + 24 Mbps encode under load.<br>2. MediaPipe `Delegate.GPU` preempted Mali-G68 VR rendering.<br>3. Dynamic scaler floor stopped at `0.72f`. | 1. `demoPausedByLoad` pauses `recordDemo()` at `HAND_RATE` thermal rung (toast `"Warm phone: demo recording paused"`), caps demo capture at `15 fps` when `frameEmaMs > 22f`, skips pass when `> 38f`, logs `demoPaused=` in CSV.<br>2. Switched `HandLandmarker` default to **`Delegate.CPU`** (XNNPACK SIMD; GPU fallback only on init exception) with `maxHands = if (allowTwoHands) 2 else 1`.<br>3. Lowered stereo dynamic scale floor to **`0.55f`** (`1.5 s` cadence: `>26ms` `-0.14f`, `>19.5ms` `-0.08f`, `<14.5ms` `+0.05f`, `3 s` FBO cooldown). | [VrActivity.kt](../app/src/main/kotlin/dev/kurucan/vision/VrActivity.kt), [CameraFeed.kt](../app/src/main/kotlin/dev/kurucan/vision/CameraFeed.kt) |
| **Hand stuck on `SEARCHING`** | High detection threshold (`0.40f`), discarding tracked hands when `handedness` score `< 0.35f`, and small input (`384×216`). | Raised hand feed to `480×270` (`DETECT_W/H = 480×360`), lowered thresholds (`detection=0.28f`, `presence=0.25f`, `tracking=0.25f`), stopped discarding hands over noisy `handedness` score (gates palm menu only at `>= 0.45f`), added 3-frame `SEARCHING` / 5-frame joint-clear hysteresis. | [CameraFeed.kt](../app/src/main/kotlin/dev/kurucan/vision/CameraFeed.kt), [VrActivity.kt](../app/src/main/kotlin/dev/kurucan/vision/VrActivity.kt) |
| **Unwanted clicks & missed taps** | Raw unsmoothed 3D pinch gap jittered across thresholds. | Added fast EMA smoothing (`GAP_EMA_ALPHA = 0.60f`), `CLOSE = 0.34f`, `OPEN = 0.52f`, `MIN_CONFIDENCE = 0.25f`, `LOSS_TOLERANCE_DOWN = 16`, `LOSS_TOLERANCE_UP = 8`, 2-frame debounce on both pinch-down (`gap < CLOSE \|\| (smoothGap < CLOSE && gap < CLOSE + 0.04f)`) and release (`smoothGap > OPEN \|\| (gap > OPEN + 0.06f && smoothGap > OPEN - 0.08f)`). | [PinchDetector.kt](../app/src/main/kotlin/dev/kurucan/vision/PinchDetector.kt) |
| **Stick hand instead of transparent glass hand** | `drawGlassHandMesh` drew 24 separate thin bone quads (`0.014–0.022`) at `0.19–0.36` alpha. | Replaced with `drawFullGlassHandMesh()` using dedicated `HAND_MESH_V` / `HAND_MESH_F` shader: filled palm fan (`0-1-2-5-9-13-17`) + 5 continuous tapered camera-facing finger ribbons sharing mitered joint vertices + tip caps in **1 single `GL_TRIANGLES` draw call** at **`alpha = 0.10f`** (lifting subtly to `0.17f` mint-white at `close > 0.72f`). Zero sticks, zero dots, zero overlap seams. | [Shaders.kt](../app/src/main/kotlin/dev/kurucan/vision/Shaders.kt), [Scene.kt](../app/src/main/kotlin/dev/kurucan/vision/Scene.kt) |
| **Room dot grid visible** | `Scene.update()` faded `wallAlpha` to `0.8f` on grab and `1.0f` on scan unconditionally. | Forced `wantWall = 0f` unless `prefs.devTools && prefs.room && (scanning \|\| grabbing)` (capped at `0.55f`). Room scan remains optional/off by default. | [Scene.kt](../app/src/main/kotlin/dev/kurucan/vision/Scene.kt) |
| **Misleading wall/object recognition** | ARCore plane logs implied general room/object recognition. | Clarified log explicitly: planes are flat-surface estimates only, not object recognition. | [Room.kt](../app/src/main/kotlin/dev/kurucan/vision/Room.kt) |
| **App replaces launcher / overlaps windows** | `open()` called `setHome(false)` and `update()` hid all windows while `homeVisible == true`. | Kept launcher visible when opening an app (`open()` no longer hides home; `w.panel.visible` stays true alongside home). Implemented `WindowSlots.pickNonOverlappingArcYaw()` (`ARC_DISTANCE_M = 2.15f`, `MIN_GAP_DEG = 5f`, offsets `[-45, 45, -82, 82, -118, 118, -152, 152, 0]`) treating launcher, left rail, and all visible user-moved/pinned windows as `ArcObstacle`s. | [WindowSlots.kt](../app/src/main/kotlin/dev/kurucan/vision/WindowSlots.kt), [Scene.kt](../app/src/main/kotlin/dev/kurucan/vision/Scene.kt) |

## 2. Verification Summary

### Build, Unit Tests, Lint & Permissions `[Verified]`
- `standard`: **84/84 unit tests passed (22 suites, 0 failures)**, **0 Lint errors, 0 warnings, 32 notes**
- `autopair`: **89/89 unit tests passed (23 suites, 0 failures)**, **0 Lint errors, 0 warnings, 32 notes**
- Added regression tests in [A54PolishTest.kt](../app/src/test/kotlin/dev/kurucan/vision/A54PolishTest.kt): EMA spike/bounce rejection, oblique pinch `gap=0.32f` @ `conf=0.42f`, `LOSS_TOLERANCE_DOWN=16`, 3-window non-overlapping Vision arc placement beside launcher + rail (first window at `-45°`), and `±180°` wrap-around clearance.
- `aapt2 dump badging`: both flavors carry exact 5 minimal permissions (`CAMERA`, `HIGH_SAMPLING_RATE_SENSORS`, `INTERNET` loopback-only, `POST_NOTIFICATIONS`, `in.uthakkan.pix.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`). `standard` (`Pix.apk`) contains **zero** `AccessibilityService` and **zero** Shizuku references. `autopair` (`Pix-AutoPair.apk`) isolates `dev.kurucan.vision.PixPairingAccessibilityService`.

### Exported APKs `[Verified]`
| Artifact | Size (bytes) | SHA-256 |
| --- | ---: | --- |
| `~/Desktop/Pix.apk` (`standard` debug) | `92,303,886` | `8a6da96c9c98f95fa495a9fac8ca8dec2b884c3b155cd0f270702447d8b06265` |
| `~/Desktop/Pix-AutoPair.apk` (`autopair` debug) | `92,337,533` | `89ff14a73a34da03af88727b719eca1645099bcdb9b873bebdff4bffe6f00bbd` |

### Emulator Results (`KallanTest`, API 35, `swiftshader_indirect`) `[Measured]`
- `StartActivity` launched cleanly to `12 / 12 · Ready` (`setupComplete` persisted) on both flavors with zero app crashes (`Pix:V`, `AndroidRuntime:E`).
- `standard` VR frames captured visually (`vr_standard_a54fix.png`, `vr_standard_a54fix_settled.png`): twilight lake environment, 4-5-4 honeycomb launcher, compact top status pill, 5-button left glass rail — **zero room dot grid, zero cyan calibration grid, zero diagnostics overlay**.
- Flushed `session-latest.log` confirmed live CSV schema with `demoPaused=false` and `dyn=`/`ema=` fields (`3.51–10.90 fps` on CPU SwiftShader — software renderer is not comparable to Mali-G68; `dyn=1.00` stayed fixed because `flat` desktop-mode preview bypasses stereo dynamic scaling).
- Note: manual `app_process` bridge smoke test in this run used the wrong class path (`dev.kurucan.vision.bridge.PixBridgeServer` instead of `dev.kurucan.vision.PixBridgeServer`) before emulator shutdown; `PixBridgeServer.kt` itself was untouched since `92d9e5c`.

## 3. Galaxy A54 Hardware Items Pending Real-Device Confirmation `[Unverified]`
- Stereo Mali-G68 `p95` frame time, dropped-frame rate, and dynamic scale drop behavior down to `0.55f`.
- MediaPipe `Delegate.CPU` (XNNPACK SIMD) `avgMs` and reduction in `SEARCHING` duration at arm's length with rear camera.
- Visual feel of single-pass `alpha=0.10f` continuous translucent hand mesh (palm + mitered fingers, no sticks/dots) over real passthrough and virtual backgrounds.
- Real-world pinch tap reliability and elimination of unwanted false clicks during window interaction and grab-pill dragging.
- Opening BHIM / Chrome / Files beside the launcher in empty right-side Vision arc space (`-45°`) with zero overlap, and toggling launcher visibility with Home.
- `demoPaused=true` automatic pause under `HAND_RATE` thermal rung during demo recording.
