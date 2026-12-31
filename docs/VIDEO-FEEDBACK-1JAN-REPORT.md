# Pix — 1 Jan Video Feedback Fix Report

Date: 2027-01-01  
Spec: `docs/plan/VIDEO-FEEDBACK-1JAN-UI-PAIRING.md`  
Package: `in.uthakkan.pix` (label: **Pix**)

## 1. What Changed (Addressing Every 1 Jan Feedback Item)

1. **Replaced cluttered wall-of-text screen with clean 9-page wizard (`StartActivity.kt`):**
   - `P1 Status` → `P2 Camera` → `P3 Pix Bridge` → `P4 Input` → `P5 Room` → `P6 Optics` → `P7 Accessibility` → `P8 Diagnostics` → `P9 Ready`.
   - One focused job per screen, crisp glass card styling, interactive 9-segment progress bar, pinned thumb-friendly bottom buttons (`Back` + primary white forward CTA), zero walls of text, `onSaveInstanceState` step preservation, smart jump (`Continue setup →` straight to first incomplete step, or `Start VR` immediately once ready).
2. **Removed Shizuku & computer ADB completely:**
   - Removed `dev.rikka.shizuku:api:13.1.5` and `dev.rikka.shizuku:provider:13.1.5` from `app/build.gradle.kts`.
   - Removed `<package android:name="moe.shizuku.privileged.api" />`, `rikka.shizuku.ShizukuProvider`, and therefore `moe.shizuku.manager.permission.API_V23` from merged manifest.
   - Tightened `PixBridge.isAllowedBridgeCommand()` to accept **only** our own `PixBridgeServer` `app_process` command (even Shizuku starter scripts are now rejected).
   - Updated `ShellClient.kt`, `Scene.kt`, `VrActivity.kt`, and `ShellService.kt` to use embedded Pix Bridge exclusively.
3. **Max-auto embedded pairing (no manual port prompt):**
   - New `PixPairingCoordinator.kt` (application-scoped singleton) keeps `AdbMdns` discovery alive for `_adb-tls-pairing._tcp.` and `_adb-tls-connect._tcp.` **even while Settings is in the foreground** (previously `StartActivity.onStop()` stopped discovery!).
   - One tap (`Pair Pix Bridge`) posts a high-priority notification (`ic_pix_notif.xml`) with inline **`RemoteInput` ("Enter 6-digit code")** and opens Wireless Debugging Settings directly.
   - New non-exported `PixPairingReceiver.kt` (`android:exported="false"`) receives the 6-digit code and runs the full automated pipeline:
     `auto mDNS pairing port -> TLS 1.3 + SPAKE2 pair (127.0.0.1) -> auto-retry mDNS connect port (4× for One UI delay) -> connect -> start PixBridgeServer (UID 2000 restricted single-client) -> verify live binder (hasContent(-1) == -1) -> remember encrypted Keystore identity -> auto-advance P3 → P4`.
   - Also supports split-screen 6-digit auto-submit box (no port box!) and foreground-only strict 6-digit clipboard chip (`Paste 123 456`).
   - Auto-reconnects on every app launch/resume when previously paired; after reboot (when Android disables Wireless Debugging), shows clean one-tap `Open Wireless Debugging` / `Reconnect Pix Bridge` + `"Already turned on? Pair now"` fallback if an OEM reports `adb_wifi_enabled` inaccurately.
4. **Legitimate Auto-Read Investigation (Honest Conclusion):**
   - Ordinary non-root Android apps **cannot** silently read another app's (`com.android.settings`) dialog text due to OS sandboxing.
   - `BIND_ACCESSIBILITY_SERVICE` screen-scraping was **intentionally rejected** (high security/privacy risk, scary One UI warnings, Play-policy friction).
   - The legitimate maximum-automation path on Android 13–15 is **`AdbMdns` auto-port + `POST_NOTIFICATIONS` inline `RemoteInput` + Keystore-persisted auto-reconnect + restricted foreground clipboard chip**. No fake/hidden permissions or background hacks were added.

## 2. Verification (`[Verified]` on Mac + API 35 Emulator `KallanTest`)

- **Build / Unit Tests / Lint:** `:app:assembleDebug :app:testDebugUnitTest :app:lintDebug` — **BUILD SUCCESSFUL**, **72/72 tests passed across 20 suites**, **0 Lint errors** (33 informational notes).
- **Manifest & Zero Shizuku (`aapt2 dump badging` / `dump xmltree`):**
  - Exact 5 permissions: `CAMERA`, `HIGH_SAMPLING_RATE_SENSORS`, `INTERNET` (loopback-enforced), `POST_NOTIFICATIONS` (inline pairing reply box only), `in.uthakkan.pix.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`.
  - **Zero** `moe.shizuku` permissions, queries, providers, or dependencies.
- **Visual Emulator Screenshots Verified:**
  - `P1 Status`, `P2 Camera`, `P3 Pix Bridge (Wireless Debug off)`, `P3 Pix Bridge (Ready · Shell UID 2000)`, `P6 Optics` (2-row chip grid — fixed wrapping/clipping of `Performance`), `P9 Ready`, and **live notification shade** showing high-importance `Pair Pix Bridge` notification (`actions=2`, inline `"Enter 6-digit code"` `RemoteInput`, `"Cancel"`, crisp white headset vector icon).
- **Runtime:** `PixBridgeServer` attached as UID 2000 for single client `in.uthakkan.pix` in 50 ms (no Shizuku installed) and exited cleanly on client `force-stop`.

## 3. A54-Only Items Still `[Unverified]`

- Real Galaxy A54 Wireless Debugging pairing dialog (`Pair device with pairing code`), inline notification reply submission end-to-end on Samsung One UI, and live mDNS timing after dialog dismissal.
- Opening a real app window (e.g. Chrome/Files) inside VR via Pix Bridge on One UI + Ajmal's acceptance video (no Shizuku).
- Post-reboot Wireless Debugging toggle behavior and auto-reconnect reliability on One UI.
- Irusu Play VR Ultra optics, thermal ramp/cutoffs, real ARCore room scan, MediaPipe hand latency, Malayalam IME, BT controller, and DemoRecorder hardware MP4 encoding.

## 4. Optional Consented Accessibility Auto-Pair Helper

Added strictly **opt-in** helper (`PixPairingAccessibilityService.kt`, `PairingDialogParser.kt`, `res/xml/pix_pairing_accessibility.xml`) per follow-up request:
- **Explicit consent dialog** on P3 (`Auto-Pair (Accessibility, optional)`): clearly discloses scope before opening Android Accessibility Settings; user can always pick `Use notification` instead.
- **Strictly Settings-only (`android:packageNames="com.android.settings"`):** Android blocks events from all other apps. Service also enforces `event.packageName == "com.android.settings"`, `root.packageName == "com.android.settings"`, no gestures/screenshots/key-filtering, and a **120 s armed window** (`armed=false` returns immediately without reading any node).
- **Strict pairing-dialog-only parser (`PairingDialogParserTest`: 5/5 passed):** Requires BOTH a pairing-code cue AND an `IP address & Port` cue; rejects Bluetooth, Screen lock PIN, Wi-Fi, and About phone screens; never logs, stores, or caches the 6-digit code; still connects strictly over `127.0.0.1` regardless of displayed LAN IP.
- **Auto-disarm + `disableSelf()` + reminder card:** Disarms immediately before submitting; calls `disableSelf()` after pairing; if an OEM leaves it enabled, P3/P4/P9 display `Turn off Auto-Pair helper -> Open Accessibility Settings`.
- **Fallback always ready:** Posts the `RemoteInput` notification simultaneously so One UI blocking accessibility text never traps the user.
- **Verification:** **77/77 unit tests passed across 21 suites**, **0 Lint errors** (33 notes), **zero new `<uses-permission>` entries** (`BIND_ACCESSIBILITY_SERVICE` strictly on `<service>`). Verified live on API 35 emulator: service binds as `Pix Auto-Pair Helper (Optional)` with `armed=false`, `f2_p6.png` `Performance` chip unclipped, and `f2_p3_remind.png` reminder card renders cleanly when `PixBridgeServer` is connected with helper still enabled.
- **A54 proof needed:** Samsung One UI Accessibility toggle UX (including any "Restricted settings" sideload warning for APKs installed outside Play Store), whether One UI exposes the Wireless Debugging pairing dialog nodes to Accessibility, end-to-end auto-pair + `disableSelf()` on A54, and fallback notification if One UI blocks it.
