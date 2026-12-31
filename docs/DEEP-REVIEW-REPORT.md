# Pix Deep Review & Self-Test Report

Date: 2026-12-31  
Package: `in.uthakkan.pix` (label: **Pix**)  
Scope: Standalone embedded Pix Bridge (NO separate Shizuku required), static review, Android Lint, JVM unit tests, API 35 emulator runtime tests (`KallanTest`), manifest & APK audit.

## 1. Bugs Found & Fixed

| # | Severity | Location | Root Cause & Fix |
|---|---|---|---|
| 1 | **Critical** (runtime bug caught on emulator) | `VrActivity.kt` (`onCreate`, `post`, `onStart`, `onStop`, `onDestroy`) | `shell.bind()` ran **before** `view` and `pinch` were initialized; when Pix Bridge was already connected, synchronous `onReady()` threw `UninitializedPropertyAccessException: lateinit property view has not been initialized`. Moved `shell.bind()` after `setContentView(view)` and guarded `lateinit` fields in `post()`, `onStart()`, `onStop()`, and `onDestroy()`. |
| 2 | **High** (Lint errors: 5× `RestrictedApi`) | `VrActivity.kt` (`dispatchKeyEvent`) | Added `@SuppressLint("RestrictedApi")` on `dispatchKeyEvent` override to resolve Lint errors from `ComponentActivity.dispatchKeyEvent`. |
| 3 | **High** (Lint errors: 3× `WrongConstant`) | `ShellService.kt` (`createDisplay`) | Masked out `FLAG_OWN_FOCUS (1 shl 14)` on API < 34 via `displayFlagsForApi(sdkInt)`, added `@SuppressLint("WrongConstant")`, removed redundant `display!!`, capped `text()` input length at `256` chars. |
| 4 | **High** (Security / Backup) | `res/xml/data_extraction_rules.xml`, `AndroidManifest.xml` | Added Android 12+ `dataExtractionRules` excluding `root`, `file`, and `sharedpref` from both `cloud-backup` and `device-transfer` so `pix_bridge_key.enc` is never transferred off-device. |
| 5 | **High** (Security / Path traversal) | `PixBridge.kt`, `PixBridgeTest.kt` | Blocked `..` traversal in both `bridgeStartCommand()` and `isAllowedBridgeCommand()`, with regression test rejecting `/data/app/../evil.apk`. |
| 6 | **Medium** (Hand input logic) | `Scene.kt` (`handRelease`, `drawHandRay`, `drawHandSkeleton`) | `handRelease()` now always clears `handPressed` and `gazeStart`; `doublePinch` summon only fires on empty-space double-pinch (never inside apps/keyboards/bars). Fixed `-90f` rotation axis mapping. Added pre-allocated scratch arrays to eliminate per-frame allocations. |
| 7 | **Medium** (Emergency exit reliability) | `VrActivity.kt` (`dispatchKeyEvent`, `onStop`, `onDestroy`) | Replaced repeat-event-only `KEYCODE_VOLUME_DOWN` 1.5 s exit check with a `main.postDelayed(emergencyExitRunnable, 1500L)` cancelled on key-up / `FLAG_CANCELED` / `onStop()`, so emergency exit triggers even when a key/controller omits repeat events. |
| 8 | **Medium** (Thermal & diagnostics) | `VrActivity.kt` (`evaluateThermalLadder`, `recoverRoom`, `persistSessionLog`, `saveScreenshotIfRequested`) | Applied `Eco ↔ Performance` profile switches immediately via `profileChanged` check; captured `stalledMs` before `room.pause()`; moved `persistSessionLog()` off `io` onto a dedicated `pix-log-save` thread so `io.shutdownNow()` never drops the CSV; guarded `io.execute` in `saveScreenshotIfRequested()` and `openWindow()`; reused `shiftScratch`/`eyeViewScratch` in `drawEye()`. |
| 9 | **Medium** (Pairing & mDNS diagnostics) | `PixAdbClient.kt` (`connectAndStartBridge`, `discoverLocalPort`) | Re-discovers `_adb-tls-connect._tcp.` and retries once if pairing dialog closes/rotates port; preserves real TLS/socket exception details instead of swallowing them; checks discovered mDNS IP against loopback or device's own `NetworkInterface` addresses; waits `400 ms` on shell flush. |
| 10 | **Medium** (Wizard UX & thread safety caught on emulator) | `StartActivity.kt` | Displayed `"Pix Bridge: READY (no Shizuku)"` instead of misleading `"Shizuku: READY"` when standalone Pix Bridge is active; updated mDNS port text and unfocused empty port input in-place via `updateMdnsUi()` instead of calling `list.removeAllViews()` while typing; moved `draftPairingCode`/`draftPairingPort` clears onto UI thread and marked them `@Volatile`; placed embedded Pix Bridge first and external Shizuku as optional fallback. |
| 11 | **Medium** (Camera lifecycle races) | `CameraFeed.kt` | Added `@Volatile closed`, `passthrough`, and `hands` flags; checked `closed` inside `ProcessCameraProvider` listener, `applyThermalRung()`, and `close()`; wrapped `worker.execute` and `p.bindToLifecycle(...)` in `runCatching`; updated stale `"no internet permission"` comment. |
| 12 | **Low** (Cleanup & unified logging) | `DemoRecorder.kt`, `Environment.kt`, `Gl.kt`, `Room.kt`, `CameraFeed.kt`, `ShellService.kt`, `VrActivity.kt` | Removed obsolete `SDK_INT >= 30` check in `DemoRecorder.kt` (`minSdk = 33`). Standardized remaining `"Vision"` log tags to `"Pix"`/`"PixShell"` so `logcat -s Pix` captures all subsystems. Updated `openWindow` / `onLost` user strings for Pix Bridge. |

## 2. Verification Results (`[Verified]` on Mac + API 35 Emulator)

- **Build:** `./gradlew :app:assembleDebug` — **BUILD SUCCESSFUL** (15s, reused configuration cache).
- **Unit tests:** `./gradlew :app:testDebugUnitTest` — **71/71 passed across 20 suites** (0 failures, 0 errors, 0 skipped).
- **Android Lint:** `./gradlew :app:lintDebug` — **0 errors**, **33 informational warnings** (`note` level in SARIF: 13 `UseKtx`, 3 `GradleDependency`, 3 `DiscouragedApi`, 3 `TrustAllX509TrustManager` inside `libadb-android-3.1.1` & `bcpkix-jdk15to18-1.81` [expected for self-signed ADB TLS authenticated via SPAKE2/key-pinning], 2 `NewerVersionAvailable`, 1 each `OldTargetApi`, `HighSamplingRate`, `AndroidGradlePluginVersion`, `LockedOrientationActivity`, `NonResizeableActivity`, `ChromeOsAbiSupport`, `ObsoleteSdkInt` (`mipmap-anydpi-v26`), `MonochromeLauncherIcon`, `SetTextI18n`).
- **APK (`aapt2 dump badging`):**
  - Package: `in.uthakkan.pix`, label: `Pix`, `versionCode='25'`, `versionName='1.24'`, `targetSdkVersion:'35'`, `compileSdkVersion='37'`.
  - Exact 5 permissions only: `CAMERA`, `HIGH_SAMPLING_RATE_SENSORS`, `INTERNET` (loopback-enforced), `in.uthakkan.pix.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`, `moe.shizuku.manager.permission.API_V23`. Zero storage/phone-state permissions.
  - Native ABIs: `arm64-v8a` + `x86_64` (includes `libconscrypt_jni.so` 2.1 MB arm64, `libspake2.so` 28 KB arm64, ARCore, MediaPipe, LiteRT).
  - Final APK: `/Users/uk/Desktop/Pix.apk` — **94,412,526 bytes**, SHA-256 `07183fa819add3709e39aa824a54fe9c353bc67a33867b34dcd7da76834a17f2`.
- **Emulator (`KallanTest`, Android 15 / SDK 35, no Shizuku installed):**
  - Cold install + launch `StartActivity` succeeded (`TotalTime: 1314 ms`).
  - `PixBridgeServer` launched as UID 2000 via exact `PixBridge.bridgeStartCommand` (`app_process -Djava.class.path=...`) **survived ADB shell exit**, attached to `in.uthakkan.pix.bridge` in ~71 ms (`PixBridgeServer running for single client in.uthakkan.pix (uid=10207)`).
  - UI automator confirmed `"Pix Bridge: READY (no Shizuku)"` and `"Optional fallback: Install Shizuku"`.
  - `PixBridgeProvider` rejected unknown method (`bogus` → `IllegalArgumentException`) and ignored null-binder `attach` (`Result: null`).
  - `VrActivity` launched cleanly both with `CAMERA` denied and with `CAMERA` granted — **zero crashes, zero `UninitializedPropertyAccessException`, zero AndroidRuntime errors** after fix.
  - Rendered GL ES 3.0 scene captured (`screencap`): status pill, left rail (Apps/Environments/Settings/Exit), app grid, `C`/`M` bottom pill visible.
  - `KEYCODE_BACK` returned cleanly to `StartActivity`.
  - `session-latest.log` persisted (`1,967 bytes`, `retained_samples=6 total_samples=6`, provenance header intact).
  - `am force-stop in.uthakkan.pix` triggered `Client died; shutting down PixBridgeServer` and `VM exiting with result code 0` automatically.

## 3. A54-Only Items Still `[Unverified]`

These require Ajmal's physical Samsung Galaxy A54 + headset test (with video feedback):
- Real A54 Wireless Debugging pairing dialog (`_adb-tls-pairing._tcp.` / `_adb-tls-connect._tcp.`) and end-to-end `127.0.0.1` TLS 1.3 + SPAKE2 handshake (emulator lacks real Wi-Fi pairing UI flow).
- Samsung One UI `PixBridgeServer` attachment, background kill policy, and post-reboot pairing persistence.
- Creating up to 3 concurrent virtual displays, launching real apps (Chrome, YouTube, Files), DRM/Play behavior, resize/flip, and `hasContent()` ROM behavior on One UI.
- Irusu Play VR Ultra optics, lens distortion, camera cutout clearance, and per-eye calibration grid (planned 1 Jan).
- Sustained 30-min thermal behavior, real SoC/battery ramp, 43°C camera pause & 47°C exit, and real FPS on Exynos 1380.
- Real rear-camera ARCore room scanning, procedural environment tile completion speed (emulator software SwiftShader had not finished generating all lake pano tiles after 2 s), and MediaPipe 2-hand + 21-point skeleton latency.
- Malayalam Unicode `ACTION_MULTIPLE` IME acceptance inside virtual displays.
- Physical Bluetooth controller, audio focus ducking, DemoRecorder 1080p MP4 hardware encoding, and physical Volume-Down 1.5 s hold exit in stereo mode.
- Legal review of ARCore Play Store runtime terms before any public distribution.
