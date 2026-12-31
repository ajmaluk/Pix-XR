# Pix — A54 Video Proof Bugfix & Optimization Report

Date: 2027-01-01  
A54 Proof Confirmed: **AutoPair worked and BHIM opened inside a Pix virtual display window (zero Shizuku)!**

## 1. Root Causes Found & Fixed

| Reported Issue | Root Cause Found | Fix Applied |
|---|---|---|
| **Lag + high heat** | `BALANCED` ran `1.25f` render scale (`~2600–3200 px` FBO), `960×720` passthrough, 2-hand MediaPipe, `640×360` hand readback, and `room = true` ARCore all simultaneously on Mali-G68. | Tuned `PerformanceProfile` (`BALANCED`: `1.0f`, `640×480`, `55 ms`, 1 hand; `PERFORMANCE`: `1.20f`; `ECO`: `0.80f`), lowered `MAX_QUALITY` `1.4 → 1.25`, cut hand buffer `640×360 → 384×216` (`2.8×` fewer pixels) & `DETECT_W/H` `640×480 → 384×288`, defaulted `prefs.room = false` (opt-in in P9), logged MediaPipe `avgMs` in `stats()`. |
| **Flicker** | Unthrottled `Target` FBO rebuilds, leaked scissor state before `drawStereo`, and `-90f` rotated hand ray/bone quads popping edge-on as head/hand turned. | Added EMA **dynamic resolution scaler** (`1.0 → 0.72` when >23 ms, recovers <15.5 ms) with `2 s` adjust + `3 s` FBO rebuild cooldown + `32×24 px` size hysteresis; added `glDisable(GL_SCISSOR_TEST)` before `drawStereo()`; switched ray and hand capsules to **camera-facing billboard segments** (zero edge-on flicker!). |
| **Cyan grid in VR** | `drawCalibrationGrid()` drew 14 bright cyan head-locked bars (`alpha=0.85`) whenever `calibrationGrid` was enabled. | Gated strictly behind **`prefs.devTools && prefs.calibrationGrid`** (both default `false`), softened alpha to `0.45f`, and cleared both when Developer Tools is toggled off. |
| **Huge diagnostics text** | `debugOverlay` was `1.58 m` wide across the upper sky with 56-em lines. | Gated strictly behind **`prefs.devTools && prefs.diagnostics`** (default `false`); shrank to compact `0.64 m` corner pill (`yaw=-19°, pitch=29°`, `0.017f` font, 2 concise lines). |
| **Unwanted VR settings** | `buildSettings()` crammed 22 rows including dev/comfort toggles. | Simplified to **9 clean rows** (`Gaze`, `Hand tracking`, `Volume`, `IPD`, `FOV`, `Profile`, `Mode`, `Recenter/Screenshot`, `Developer tools`); dev-only rows appear only when `devTools = true`. |
| **Harsh hand dots** | `drawFingertips()` drew 10 glowing cyan circles detached from the hand + flickering `-90f` bone lines. | Removed `drawFingertips()` completely. Replaced with **smooth transparent Vision-style frosted glass hand mesh** (exponentially damped 21 landmarks, translucent palm cushion + camera-facing capsule segments, subtle mint highlight on thumb+index pinch, zero dots). |
| **Recognition / tap / window drag** | `PinchDetector` thresholds (`CLOSE=0.34`, `MIN_CONFIDENCE=0.45`) dropped oblique A54 rear-camera pinches; `toWorld()` switched between `handCapturePose` & `headNow` causing ray jumps; grab pill hit pad was tight (`0.045 m`) with no live glow. | Tuned `CLOSE=0.38f`, `OPEN=0.54f`, `MIN_CONFIDENCE=0.35f`, `LOSS_TOLERANCE_DOWN=15` (kept 2-frame debounce to reject 1-frame noise!). Stabilized `toWorld()` on `headNow` unless `room.active && handCapturePoseValid`. Widened `WindowBar.pillHitPad` to `maxOf(0.085f, pillH * 1.15f)` and updated grab-pill color directly on hover/drag with zero rebuild. |
| **Unwanted re-asking after setup** | `StartActivity` always opened P1 even after setup finished. | Added `prefs.setupComplete`: set on VR launch (or if Camera + Bridge already ready). Subsequent launches jump **straight to P12 Ready hub** (`Start VR`, `Setup & Perms`, `Try without headset`). |

## 2. Measured (Emulator) vs A54-Pending Verification

- **Build:** Both `standard` and `autopair` — **BUILD SUCCESSFUL** (23s).
- **Unit tests:** `standard` **76/76 passed** (21 suites); `autopair` **81/81 passed** (22 suites), including new `A54PolishTest` (noise rejection, oblique pinch, grab hit pad, Exynos-friendly `BALANCED` defaults, bone indices).
- **Lint:** **0 errors, 31 notes** on both flavors.
- **Measured on `KallanTest` API 35 emulator (software SwiftShader CPU renderer — NOT representative of A54 Mali-G68 GPU):**
  - `vr_fixed.png`: clean launcher, **zero cyan grid**, **zero diagnostics text**.
  - `relaunch_p12.png`: relaunch jumped straight to `12 / 12 · Ready` (`Setup & Perms` shortcut intact).
  - `session-latest.log`: `8.0 → 12.6 fps` (`ema=91.7ms`, `dyn=1.00`, `mode=IDLE_HOME`, `batt=25.0C`) on SwiftShader mono 2400×1080.
  - `autopair` `PixBridgeServer`: attached as UID 2000 cleanly in ~41 ms.
- **A54 hardware `[Unverified]` — need new test + exported `session-latest.log`:**
  - Real Exynos 1380 / Mali-G68 FPS, `ema` frame ms, `dyn` scale behavior, and flicker elimination with BHIM open in stereo mode.
  - Real rear-camera MediaPipe `avgMs`, transparent frosted-glass hand mesh alignment & smoothness, pinch tap & Grab Pill window drag feel.
  - Play Protect behavior on `standard` `Pix.apk` vs `Pix-AutoPair.apk` (note: both flavors exported with updated fixes).
