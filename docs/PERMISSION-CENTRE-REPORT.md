# Pix — Complete Permission Centre & Feature Audit Report

Date: 2027-01-01  
Flavors: **`standard` → `~/Desktop/Pix.apk`** (NO Accessibility, clean sideload) · **`autopair` → `~/Desktop/Pix-AutoPair.apk`** (optional consented Accessibility helper)

## 1. 12-Page Permission Centre & Setup Wizard (`StartActivity.kt`)

One job per screen, never requests all permissions on launch, denied = graceful degraded state + `Open App Settings`:
- **P1 · Status:** Live dot summary (`Camera`, `Notifications`, `Pix Bridge`, `Battery`, `Controllers`), smart CTA (`Start VR` or `Continue setup →`).
- **P2 · Camera (`CAMERA`):** Why + `Allow Camera` + `Skip` + `Denied → Open App Settings`.
- **P3 · Notifications (`POST_NOTIFICATIONS`):** Why (`RemoteInput` 6-digit pairing reply box) + `Allow Notifications` + `Skip` + `Denied → Open App Settings (split-screen fallback)`.
- **P4 · Pix Bridge (Wireless Debug / Dev Options):** Auto mDNS ports, one-tap `Pair Pix Bridge`, split-screen 6-digit auto-submit box, clipboard chip, reboot reconnect, `"Already turned on? Pair now"`. **`autopair` flavor ONLY** adds `Auto-Pair (Accessibility, optional)` with explicit consent dialog, One UI `"Restricted settings"` instructions, Play Protect guidance (`use standard Pix.apk`), and post-pair disable reminder.
- **P5 · Battery:** Live `PowerManager.isIgnoringBatteryOptimizations`, `Open Battery Settings` (no extra permission declared!), `Skip`.
- **P6 · Controllers & Future:** Live BT/USB gamepads via `InputDevice` (zero Bluetooth permission!), `"Open Bluetooth Settings"`, honest `Not requested` rows (`Microphone`, `Nearby devices`, `Floating overlay`).
- **P7 · Privacy & Revoke:** Live audit (`Camera`, `Notifications`, `INTERNET 127.0.0.1 only`), `Open App Settings`, `Reset Pix Bridge & wipe keys`, `Delete saved session log`.
- **P8 · Input & Controls:** `Gaze to select`, `Hand tracking`, `Pointer follows hand`, `Wrist menu`, live control summary.
- **P9 · Room & Optics:** `Scan room on entry`, 5-profile pills (`Eco | Balanced | Cinema | Connect` + full-width `Performance`), `Per-eye calibration grid`, `21-point hand skeleton`, `Guardian (experimental)`.
- **P10 · Accessibility & Comfort:** `Seated mode (default)`, `High contrast panels`, `Left-handed layout`, `Reduced motion`, `Text size: 100%–150%`.
- **P11 · Diagnostics & Demo:** `Diagnostics overlay`, `Record 1080p demo video`, `Export last session log`.
- **P12 · Ready:** Live summary (`Camera`, `Notifications`, `Pix Bridge`, `Battery`, `Profile`), `Start VR`, `Try without headset`.

## 2. Advanced Features Wiring Audit (22/22 Live — Zero Dead Code)

| Feature | Wired Location |
|---|---|
| Control centre / Dock / Window Bar | `Scene.kt` left rail, top status pill, `WindowBar.kt` (Close / Grab / More popover) |
| Minimap | `WindowMinimap.kt`, `Scene.kt` More tray + Wrist Menu + `TOGGLE_MINIMAP` key |
| Summon | `Scene.kt` More tray + Wrist Menu + empty-space `doublePinch` + **added in VR Settings row** + `SUMMON_FOCUSED` key |
| Axis lock / Angle snap / Tilt lock | `GrabController.kt`, `Scene.kt` More popover options row |
| Ray / Pinch / Tap / OneEuroFilter | `Scene.kt`, `PinchDetector.kt`, `OneEuroFilter.kt`, `InputArbiter.kt`, `HandGestureExtras.kt` |
| Virtual Keyboard (EN + Malayalam) | `VirtualKeyboard.kt` (`ML` toggle button), `Scene.kt` More tray + Wrist Menu + `ShellService.text()` |
| Profiles (5 presets) | `PerformanceProfile.kt`, `StartActivity.kt` P9, `Scene.kt` VR Settings |
| Thermal ladder & hard guard | `ThermalController.kt` + `ThermalGuard.kt` (43°C pause / 47°C exit) |
| Tracking recovery | `TrackingRecovery.kt` + `VrActivity.recoverRoom()` |
| Emergency exit | `VrActivity.kt` `emergencyExitRunnable` (Volume Down `1.5 s` hold) + Back/Exit |
| Per-eye calibration grid | `Scene.kt` `drawCalibrationGrid()`, P9 + VR Settings |
| Passthrough & 21-pt hand skeleton | `PassthroughState.kt`, `HandSkeleton.kt`, `Scene.kt` + P9 + VR Settings |
| **Cinema / Gaming Focus / Media SBS·180·360** | `ImmersionModes.kt`, Wrist Menu — **gap fixed:** added `applyImmersionMode()` (actually pauses/resumes secondary windows!) + `Mode` stepper in VR Settings (`buildSettings()`, `rows = 22`) |
| Seated mode | **Gap fixed:** also exposed in VR Settings (`buildSettings()`) alongside P10 |
| Guardian (experimental) | `ExperimentalGuardian.kt`, `HudWidgets.kt`, P9 + VR Settings |
| Widgets & Screenshot | `HudWidgets.kt`, Wrist Menu + **gap fixed:** added `Screenshot` button in VR Settings |
| Diagnostics & CSV log | `Diagnostics.kt`, P11 + VR Settings + `pix-log-save` thread |
| Auto-reconnect | `PixPairingCoordinator.autoReconnectIfPaired()` on launch, resume, and `ShellClient.bind()` |

## 3. Verification (`[Verified]` on Mac + API 35 Emulator `KallanTest`)

- **Build:** Both `:app:assembleStandardDebug` and `:app:assembleAutopairDebug` — **BUILD SUCCESSFUL** (25s).
- **Unit tests:** `standard` **72/72 passed** (20 suites); `autopair` **77/77 passed** (21 suites).
- **Lint:** **0 errors, 31 informational notes** on both flavors.
- **Permissions (`aapt2 dump badging`):** exact 5 only (`CAMERA`, `HIGH_SAMPLING_RATE_SENSORS`, `INTERNET`, `POST_NOTIFICATIONS`, `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`). Zero `moe.shizuku`, zero `BLUETOOTH_CONNECT`, zero `RECORD_AUDIO`, zero `SYSTEM_ALERT_WINDOW`, zero `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`.
- **Manifest separation:** `Pix.apk` has **zero** `accessibility` / `BIND_ACCESSIBILITY_SERVICE`. `Pix-AutoPair.apk` isolates `PixPairingAccessibilityService` in `src/autopair/`.
- **Visual screenshots:** Visually inspected **all 12 pages (`P1–P12`)** of `Pix.apk` + `pc_auto_p4.png` (`autopair`) + `mipmap-xxxhdpi/ic_launcher.png` — zero clipping, zero overlap, zero walls of text.
- **Runtime:** Both APKs launched cleanly on API 35 emulator and attached `PixBridgeServer` (UID 2000) in ~46 ms without Shizuku.
- **Desktop exports:**
  - `~/Desktop/Pix.apk` — `92,211,462` bytes, SHA-256 `bfd8431d494b649759f292dfea75d03d21be479f738c3a7e688b40025487e2d8`
  - `~/Desktop/Pix-AutoPair.apk` — `92,245,093` bytes, SHA-256 `7c79d3ef0733467b47ba28c2d4050e603fe90dada85d2fc6f5e8673dcfadceef`
