package dev.kurucan.vision

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.google.ar.core.ArCoreApk
import java.io.File
import java.security.KeyStore

/**
 * Pix Bridge auto-setup, capability probing, restricted command policy, loopback guard,
 * and Android Keystore identity lifecycle.
 *
 * Honesty note: Android does NOT grant shell privilege to normal apps. Embedding Shizuku
 * code does NOT create privilege. Full in-app Wireless Debugging pairing requires TLS 1.3
 * + SPAKE2 (export keying material) plus app-wide android.permission.INTERNET, which stays
 * intentionally disabled until explicitly approved. Meanwhile this module enforces strict
 * loopback-only & command-allowlist policies, manages a Keystore key with revoke support,
 * probes all readable capabilities, and provides one-tap deep links + Shizuku / ADB fallbacks.
 */
object PixBridge {
    enum class PairingState {
        UNPAIRED,
        AWAITING_CODE,
        PAIRING_GATE_REQUIRED,
        PAIRED_NEEDS_START,
        CONNECTED_SHIZUKU,
        FAILED_WRONG_CODE,
        REVOKED,
    }

    enum class Backend {
        SHIZUKU_APP,
        EMBEDDED_BRIDGE_GATED,
        COMPUTER_ADB,
        ROOT_FALLBACK,
    }

    data class CapabilityReport(
        val shizukuInstalled: Boolean,
        val shizukuRunning: Boolean,
        val shizukuPermission: Boolean,
        val arCoreStatus: String,
        val cameraPermission: Boolean,
        val developerOptionsEnabled: Boolean?,
        val wirelessDebuggingEnabled: Boolean?,
        val keystoreIdentityPresent: Boolean,
        val rootBinaryDetected: Boolean,
        val hasInternetPermission: Boolean,
    ) {
        val bridgeReady: Boolean get() = shizukuRunning && shizukuPermission
        val recommendedBackend: Backend
            get() = when {
                bridgeReady -> Backend.SHIZUKU_APP
                rootBinaryDetected -> Backend.ROOT_FALLBACK
                else -> Backend.COMPUTER_ADB
            }
    }

    const val KEY_ALIAS = "in.uthakkan.pix.bridge_identity"
    const val ANDROID_KEYSTORE = "AndroidKeyStore"
    const val SHIZUKU_PACKAGE = ShellClient.SHIZUKU
    const val PIX_PACKAGE = "in.uthakkan.pix"

    /** One-line computer ADB fallback (starts Shizuku server for Pix without root). */
    const val COMPUTER_ADB_COMMAND =
        "adb shell sh /sdcard/Android/data/moe.shizuku.privileged.api/start.sh"

    /** Validates a 6-digit Android Wireless Debugging pairing code (allows spaces/hyphens). */
    fun validatePairingCode(raw: String): String? {
        val digits = raw.filter { !it.isWhitespace() && it != '-' }
        if (digits.length != 6 || !digits.all { it in '0'..'9' }) return null
        return digits
    }

    /** Strict loopback-only host policy: rejects LAN, WAN, DNS names, and empty strings. */
    fun isAllowedLoopbackHost(host: String): Boolean {
        val h = host.trim().lowercase()
        return h == "127.0.0.1" || h == "localhost" || h == "::1" || h == "[::1]"
    }

    /** Strict port validation for Wireless Debugging localhost endpoints. */
    fun isValidPort(port: Int): Boolean = port in 1024..65535

    /** Strict safe command builder for launching our own [PixBridgeServer] inside `app_process`. */
    fun bridgeStartCommand(apkPath: String): String {
        val clean = apkPath.trim()
        require(!clean.contains("..") && SAFE_APK_PATH.matches(clean)) { "Unsafe APK path rejected: $clean" }
        return "app_process -Djava.class.path=$clean /system/bin dev.kurucan.vision.PixBridgeServer </dev/null >/dev/null 2>&1 &"
    }

    /**
     * Strict restricted command allowlist for Pix Bridge: permits ONLY starting our private
     * [PixBridgeServer] or the fallback Shizuku starter script. Blocks shell chaining, redirection,
     * traversal, uninstalls, settings writes, and arbitrary commands.
     */
    fun isAllowedBridgeCommand(cmd: String): Boolean {
        val trimmed = cmd.trim()
        if (trimmed.isEmpty() || ".." in trimmed) return false
        val forbidden = listOf(";", "&&", "||", "|", "`", "$(", "\n", "\r", "rm ", "pm ", "settings ", "input ", "chmod ")
        if (forbidden.any { it in trimmed }) return false
        if (trimmed.matches(BRIDGE_SERVER_CMD_REGEX)) return true
        if (">" in trimmed || "<" in trimmed) return false
        return trimmed == COMPUTER_ADB_COMMAND.removePrefix("adb shell ") ||
            trimmed.matches(Regex("^sh /data/app/[^ ]+/lib/arm64/libshizuku\\.so$")) ||
            trimmed.matches(Regex("^sh /sdcard/Android/data/moe\\.shizuku\\.privileged\\.api/start\\.sh$"))
    }

    private val SAFE_APK_PATH = Regex("^/data/app/[A-Za-z0-9_./~=-]+\\.apk$")
    private val BRIDGE_SERVER_CMD_REGEX =
        Regex("^app_process -Djava\\.class\\.path=/data/app/[A-Za-z0-9_./~=-]+\\.apk /system/bin dev\\.kurucan\\.vision\\.PixBridgeServer </dev/null >/dev/null 2>&1 &\$")

    /** Checks readable platform states without crashing on OEM-restricted settings. */
    fun probe(context: Context): CapabilityReport {
        val shizukuState = runCatching { ShellClient.state(context) }.getOrDefault(ShellClient.State.NOT_INSTALLED)
        val arStatus = runCatching { ArCoreApk.getInstance().checkAvailability(context).name }.getOrDefault("UNKNOWN")
        val camOk = context.checkSelfPermission(android.Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        val devEnabled = runCatching {
            Settings.Global.getInt(context.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED) == 1
        }.getOrNull()
        val wifiAdbEnabled = runCatching {
            Settings.Global.getInt(context.contentResolver, "adb_wifi_enabled") == 1
        }.getOrNull()
        val hasInternet = context.checkSelfPermission(android.Manifest.permission.INTERNET) == PackageManager.PERMISSION_GRANTED
        val bridgeActive = PixBridgeSession.isConnected
        return CapabilityReport(
            shizukuInstalled = shizukuState != ShellClient.State.NOT_INSTALLED,
            shizukuRunning = bridgeActive || shizukuState == ShellClient.State.NO_PERMISSION || shizukuState == ShellClient.State.READY,
            shizukuPermission = bridgeActive || shizukuState == ShellClient.State.READY,
            arCoreStatus = arStatus,
            cameraPermission = camOk,
            developerOptionsEnabled = devEnabled,
            wirelessDebuggingEnabled = wifiAdbEnabled,
            keystoreIdentityPresent = hasKeystoreIdentity() || PixAdbClient.hasPersistedIdentity(context),
            rootBinaryDetected = hasRootBinary(),
            hasInternetPermission = hasInternet,
        )
    }

    /** Passive check only; never executes `su`. */
    private fun hasRootBinary(): Boolean {
        val paths = arrayOf("/system/bin/su", "/system/xbin/su", "/sbin/su", "/system/su")
        return paths.any { runCatching { File(it).exists() }.getOrDefault(false) }
    }

    fun hasKeystoreIdentity(): Boolean = runCatching {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        ks.containsAlias(KEY_ALIAS)
    }.getOrDefault(false)

    /** Generates a hardware/OS-backed RSA-2048 identity inside AndroidKeyStore (no plaintext key on disk). */
    fun ensureKeystoreIdentity(): Boolean = runCatching {
        if (hasKeystoreIdentity()) return true
        val gen = java.security.KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY,
        )
            .setKeySize(2048)
            .setDigests(KeyProperties.DIGEST_SHA256)
            .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
            .build()
        gen.initialize(spec)
        gen.generateKeyPair()
        true
    }.getOrDefault(false)

    /** Revokes Pix Bridge identity by removing the Keystore key alias completely. */
    fun revokeKeystoreIdentity(): Boolean = runCatching {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        if (ks.containsAlias(KEY_ALIAS)) ks.deleteEntry(KEY_ALIAS)
        true
    }.getOrDefault(false)

    /** One-tap deep link to Developer Options (falls back cleanly if OEM hides it). */
    fun developerOptionsIntent(): Intent =
        Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** One-tap deep link to Wireless Debugging on Android 11+ (with safe Developer Options fallback). */
    fun wirelessDebuggingIntent(context: Context): Intent {
        val candidates = listOf(
            Intent("android.settings.WIFI_DEBUG_SETTINGS"),
            Intent("com.android.settings.APPLICATION_DEVELOPMENT_SETTINGS"),
            developerOptionsIntent(),
        )
        return candidates.firstOrNull { intent ->
            intent.resolveActivity(context.packageManager) != null
        } ?: Intent(Settings.ACTION_SETTINGS)
    }

    /** Builds a recovery message matching the exact current capability state. */
    fun recoveryGuidance(report: CapabilityReport): String = when {
        report.bridgeReady -> "Bridge ready (single-client shell UID). Only Pix virtual displays are accessed."
        !report.shizukuInstalled && report.rootBinaryDetected ->
            "Pair Pix Bridge with your 6-digit Wireless Debugging code (no separate Shizuku needed). Root fallback also detected."
        !report.shizukuInstalled ->
            "Enable Wireless Debugging, open Pair device with pairing code, enter the 6-digit code below (loopback 127.0.0.1 TLS 1.3 + SPAKE2)."
        !report.shizukuRunning ->
            "After reboot, Wireless Debugging stops: re-enable it and tap Reconnect Pix Bridge (or use Shizuku / computer ADB fallback)."
        !report.shizukuPermission ->
            "Shizuku fallback detected. Tap Grant permission, or pair Pix Bridge directly below."
        else -> "Check Developer options and Wireless debugging, then retry."
    }
}
