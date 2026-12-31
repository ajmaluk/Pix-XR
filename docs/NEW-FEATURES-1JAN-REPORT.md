# Pix — New Features Implementation & Honesty Report

Date: 2027-01-01  
Budget/Privacy Invariant: **ZERO new permissions added** (`CAMERA`, `HIGH_SAMPLING_RATE_SENSORS`, `INTERNET` loopback-only, `POST_NOTIFICATIONS`, `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`). Zero Shizuku, zero `RECORD_AUDIO`, zero `BIND_NOTIFICATION_LISTENER_SERVICE`, zero storage/Bluetooth perms.

## 1. Done & Wired in Live UI (Zero Dead Code)

| Feature | Implementation | UI Entry Point |
|---|---|---|
| **Depth occlusion probe & hook** | `DepthOcclusion.kt` + `Room.kt` (`isDepthModeSupported(AUTOMATIC)`, `acquireDepthImage16Bits()`, thermal-guarded) | Start P9 Optics (`ARCore depth occlusion (if supported)`) + `VrActivity.evaluateThermalLadder()` |
| **Persistent local room anchors** | `SpatialAnchorStore.kt` (pipe-delimited, max 12 anchors, zero cloud/network) | VR Hub (`…` tab) → **Anchors** (`Save window anchor`, restore, `×` delete) |
| **180° / 360° sphere projection + SBS** | `SphereRenderer.kt` (real GL ES 3.0 UV sphere/hemisphere mesh) + `Shaders.SPHERE_V` / `sphereF()` | VR `Mode` stepper (`Media SBS`, `Media 180°`, `Media 360°`) + `Scene.draw()` |
| **In-VR Notifications Panel** | `NotificationsPanel.kt` (deduped ring buffer of 20 Pix events; unread badge) | VR Hub (`…` tab) → **Alerts** (`Mark read`, `Clear all`) |
| **VR Files / Gallery Panel** | `MediaLibrary.kt` (scoped `MediaStore` for `Pictures/Pix` & `Movies/Pix` + app `files/logs`, **0 storage perm**) | VR Hub (`…` tab) → **Files** (tap opens via `ACTION_VIEW`) |
| **Browser Window Polish** | `BrowserPolish.kt` (browser package detection + Back/Forward/Reload + `Wide`/`Desk`/`Reader` size presets) | Auto-shown in browser window `More (…)` popover |
| **Workspace Layouts (5 presets)** | `WorkspaceStore.kt` (`Desk`, `Living`, `Cinema`, `Dual Desk`, `Triple Wall`) | VR Home → **Environments** tab → Layouts strip |
| **Controller Mapping Presets** | `AccessibilityAndController.kt` (`Standard`, `One-Handed`, `Gamepad Pro` + `Ctrl+R`/`Ctrl+S`, `RECENTER`, `SCREENSHOT`) | Start P6 Controllers (`Mapping: ...`) + live `VrActivity.dispatchKeyEvent()` |
| **Offline EN + Malayalam Commands** | `VoiceCommandRouter.kt` (fuzzy EN + ML keyword router + `VoiceInputProvider` future mic contract; **0 `RECORD_AUDIO` perm**) | VR Hub (`…` tab) → **EN/ML** quick-command palette |
| **Pix Connect Future Hooks** | `ConnectHooks.kt` (`Status.NOT_IMPLEMENTED_FUTURE`, `StreamConfig`, `FrameSink`, `InputBridge`, `LocalDiscoveryHook`) | Start P6 status label (`Connect: future companion (no network active)`) |

## 2. Honestly Deferred / Not Faked

- **ARCore depth occlusion rendering pass:** Real capability check + `acquireDepthImage16Bits()` sampling + occlusion math are live; **per-pixel depth buffer compositing against panels awaits A54 hardware proof** of whether Galaxy A54 / One UI reports `isDepthModeSupported(AUTOMATIC) == true` and acceptable GPU cost.
- **Cross-reboot cloud / visual anchor relocalization:** Local room-coordinate persistence works today with zero network. Google Cloud Anchors were intentionally **not** added (would violate loopback-only `127.0.0.1` privacy invariant).
- **Other apps' OS notifications:** Intentionally **deferred** — `BIND_NOTIFICATION_LISTENER_SERVICE` triggers Play Protect sideload blocks just like Accessibility. Pix Hub shows Pix's own bridge/thermal/window/media alerts cleanly.
- **Live microphone speech capture (`RECORD_AUDIO`):** Intentionally **deferred** — adding `RECORD_AUDIO` + bundling a Whisper/Vosk model adds APK bloat & sideload risk. EN + Malayalam routing logic and clickable command palette are live and ready to plug into a future opt-in offline speech flavor.
- **Pix Connect desktop streaming client:** Interfaces & loopback policy defined; PC/Mac/Linux companion server/protocol are **not implemented yet**.

## 3. Verification (`[Verified]` on Mac + API 35 Emulator `KallanTest`)

- **Build:** Both `standard` and `autopair` — **BUILD SUCCESSFUL** (1m 0s).
- **Unit tests:** `standard` **82/82 passed** (22 suites); `autopair` **87/87 passed** (23 suites), including `NewFeaturesTest` (6/6).
- **Lint:** **0 errors, 32 informational notes** on both flavors.
- **Permissions (`aapt2 dump badging`):** unchanged exact 5 only; **zero** `accessibility`, **zero** `shizuku`, **zero** `RECORD_AUDIO`, **zero** `NOTIFICATION_LISTENER`, **zero** `BLUETOOTH_CONNECT`, **zero** storage perms in `Pix.apk`.
- **Emulator visual checks:** `nf_p6.png`, `nf_p9.png`, `nf_vr.png` verified crisp (5-button left rail with Hub `…` tab, zero cyan grid, zero diagnostics text). `autopair` `PixBridgeServer` attached as UID 2000 in 36 ms.
- **Desktop exports:**
  - `~/Desktop/Pix.apk` — `92,298,262` bytes · SHA-256 `ab4ebd3b20704b99abdaa489a124c8321d05a14a7207cd517d7ac38838a39bde`
  - `~/Desktop/Pix-AutoPair.apk` — `92,331,897` bytes · SHA-256 `5e0a9c934260396cea4ca43d3eafffbf3d9949b7c5e7f957c1ce75674c72ced0`
