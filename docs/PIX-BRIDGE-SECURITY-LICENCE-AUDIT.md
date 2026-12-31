# Pix Bridge — Security, Loopback & Licence Audit

Date: 2026-12-31  
Package: `in.uthakkan.pix` (label: **Pix**)  
Approval: Ajmal approved adding loopback-only `INTERNET` permission + audited TLS 1.3 + SPAKE2 embedded ADB pairing per `docs/plan/CHATGPT-PIX-BRIDGE-GATE.md`.

## 1. Licence Audit (GPL-3.0 Compatibility)

All newly added dependencies are compatible with Pix's **GNU GPL v3.0** license:

| Artifact | Version | Licence | Source | GPL-3.0 Compatibility |
|---|---|---|---|---|
| `com.github.MuntashirAkon:libadb-android` | `3.1.1` | Dual **GPL-3.0-or-later** OR **Apache-2.0** | JitPack (scoped via `content { includeGroup(...) }`) | Compatible (GPL-3.0-or-later or Apache-2.0) |
| `com.github.MuntashirAkon.spake2-java:spake2-android` | `2.2.1` | **LGPL-3.0** (EdDSA-Java portion **CC0**) | JitPack (transitive from `libadb-android`) | Compatible (convertible/linkable under GPL-3.0) |
| `org.conscrypt:conscrypt-android` | `2.5.3` | **Apache-2.0** | Maven Central | Compatible |
| `org.bouncycastle:bcpkix-jdk15to18` | `1.81` | **Bouncy Castle License** (MIT-style) | Maven Central | Compatible |
| `org.bouncycastle:bcprov-jdk15to18` | `1.81` | **Bouncy Castle License** (MIT-style) | Maven Central | Compatible (aligned with `libadb-android` to prevent duplicates) |
| `dev.rikka.shizuku:api` & `provider` | `13.1.5` | **Apache-2.0** | Maven Central | Compatible (fallback only) |
| `com.google.ar:core` | `1.58.0` | Apache-2.0 wrapper + **ARCore Play Store runtime terms** | Google Maven | Pre-existing note: qualified legal review before public store distribution |

Supply-chain guardrail: `settings.gradle.kts` restricts `jitpack.io` strictly to `com.github.MuntashirAkon` and `com.github.MuntashirAkon.spake2-java` so JitPack cannot shadow Maven Central / Google artifacts.

## 2. Network & Loopback Enforcement Audit

- **Manifest permission:** `android.permission.INTERNET` is requested solely for Android 11+ loopback Wireless Debugging (`_adb-tls-pairing._tcp.` / `_adb-tls-connect._tcp.`). `ACCESS_NETWORK_STATE`, `RECEIVE_BOOT_COMPLETED`, `WAKE_LOCK`, `FOREGROUND_SERVICE` remain **removed**.
- **`res/xml/network_security_config.xml`:**
  - `<base-config cleartextTrafficPermitted="false"><trust-anchors /></base-config>` blocks cleartext HTTP and withholds public CA trust anchors from Android HTTP/TLS APIs.
  - Explicit `<domain-config cleartextTrafficPermitted="false">` for `127.0.0.1` and `localhost`.
  - **Honest limit:** `network_security_config.xml` does **not** kernel-block raw Java TCP sockets.
- **Code enforcement (`PixAdbClient.requireLoopback` + `PixBridge.isAllowedLoopbackHost`):**
  - Rejects every host outside `127.0.0.1`, `localhost`, `::1`, `[::1]` and every port outside `1024..65535` with `SecurityException` / `IllegalArgumentException` before calling `pair()` or `connect()`.
  - Even when mDNS discovers a service, `PixAdbClient` always connects explicitly to `"127.0.0.1"` (never to a remote LAN IP).
  - Unit-tested in `PixBridgeTest.loopbackHostPolicyRejectsNonLoopbackAddresses`.

## 3. Private Single-Client & Restricted Operations Audit

- **Key storage (`PixAdbClient`):** RSA-2048 private key is **envelope-encrypted** with an **AndroidKeyStore AES-256-GCM** master key (`in.uthakkan.pix.bridge_wrap_key`) and stored at `filesDir/pix_bridge_key.enc` (`allowBackup="false"`, plus `res/xml/data_extraction_rules.xml` excluding `root`/`file`/`sharedpref` from cloud-backup and device-transfer on Android 12+). Plaintext key bytes are zeroed in `finally` after loading. No plaintext private key is stored on disk.
- **Revocation:** `"Revoke Pix Bridge pairing & delete keys"` disconnects ADB, calls `destroy()` on `PixBridgeServer`, deletes `pix_bridge_key.enc` & `pix_bridge_cert.der`, removes both Keystore aliases, and clears `Prefs.bridgePaired`.
- **Command allowlist (`PixBridge.bridgeStartCommand` + `isAllowedBridgeCommand`):**
  - Only permits launching our own APK's `PixBridgeServer` via `app_process -Djava.class.path=<safe-/data/app/...apk> /system/bin dev.kurucan.vision.PixBridgeServer </dev/null >/dev/null 2>&1 &` (or fallback Shizuku starter scripts).
  - Rejects `;`, `&&`, `||`, `|`, backticks, `$()`, arbitrary redirection, `rm`, `pm`, `settings`, `input`, `chmod`. No unrestricted shell UI exists.
- **Single-client UID enforcement:**
  - `PixBridgeProvider` (`authorities="in.uthakkan.pix.bridge"`, `permission="android.permission.INTERACT_ACROSS_USERS_FULL"`) rejects any caller UID other than `2000` (shell) or `Process.myUid()`.
  - `PixBridgeServer` resolves `in.uthakkan.pix`'s UID and passes it into `ShellService(systemContext, allowedUid)`; every AIDL method invokes `enforceClientUid()`, rejecting all other apps with `SecurityException`.
  - `ShellService` restricts input injection strictly to virtual displays it created (`displays.containsKey(displayId)`).
  - `PixBridgeServer` links to `PixBridgeSession.clientToken` via `linkToDeath`; killing/closing Pix automatically releases all virtual displays and exits the server process.

## 4. Known Limits (Honest Disclosures)

- Pairing persistence and auto-reconnect after reboot are **NOT guaranteed** on all Android / One UI versions (Android typically turns off Wireless Debugging on reboot).
- On-device Wireless Debugging pairing, `PixBridgeServer` `app_process` binder attach on Samsung One UI, 3 concurrent virtual displays, and Play Store / DRM behavior remain **[Unverified]** until tested on Galaxy A54 with video feedback.
- `android.permission.INTERNET` is app-wide at OS install level; external egress is prevented by code policy, lack of any remote client code, and empty public trust anchors in `network_security_config.xml`.
- GPL-3.0 obligations apply when distributing APKs to testers or publicly: keep `LICENSE`, notices, and corresponding source offer available.

## 5. Final APK & Manifest Verification

- **APK:** `~/Desktop/Pix.apk` — **94,412,526 bytes**, SHA-256 `07183fa819add3709e39aa824a54fe9c353bc67a33867b34dcd7da76834a17f2`.
- **Permissions (`aapt2 dump badging`):** `CAMERA`, `HIGH_SAMPLING_RATE_SENSORS`, `INTERNET` (loopback-enforced), `in.uthakkan.pix.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`, `moe.shizuku.manager.permission.API_V23`. Implied legacy permissions (`WRITE_EXTERNAL_STORAGE`, `READ_EXTERNAL_STORAGE`, `READ_PHONE_STATE`) from `libadb-android` AAR merger were caught and explicitly removed via `tools:node="remove"`.
- **Native libs:** `arm64-v8a` (`libconscrypt_jni.so`, `libspake2.so`, `libarcore_sdk_*.so`, `libmediapipe_tasks_jni.so`, `libLiteRt*.so`) + `x86_64` (debug only).
- **Tests:** **71/71 passed** across **20 suites** (0 failures, 0 errors, 0 skipped).
- **Lint:** **0 errors**, 33 informational warnings (`note` level), including 3 `TrustAllX509TrustManager` notes **inside** `libadb-android:3.1.1` and `bcpkix-jdk15to18:1.81` (expected for ADB self-signed peer certs authenticated via SPAKE2 pairing and key pinning; Pix app code defines no trust-all manager).
- **Emulator (`KallanTest`, API 35, no Shizuku installed):** `PixBridgeServer` attached as UID 2000 for single client `in.uthakkan.pix` in ~71 ms, survived ADB shell exit, and exited cleanly on client `force-stop`. See `docs/DEEP-REVIEW-REPORT.md`.

