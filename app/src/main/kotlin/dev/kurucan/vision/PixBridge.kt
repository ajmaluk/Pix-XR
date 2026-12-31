package dev.kurucan.vision

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.google.ar.core.ArCoreApk
import java.security.KeyStore

/**
 * Embedded Pix Bridge policy, capability probing, loopback validation, pairing-code validation,
 * and Android Keystore identity lifecycle.
 *
 * Security model:
 *   - Standalone embedded TLS 1.3 + SPAKE2 pairing over loopback (127.0.0.1 / ::1) only.
 *   - Runs strictly restricted `PixBridgeServer` (shell UID 2000, single-client UID guard,
 *     virtual displays + launch + input on own displays only).
 *   - No external Shizuku app, no `moe.shizuku` permission, no unrestricted shell UI.
 */
object PixBridge {
    data class CapabilityReport(
        val bridgeReady: Boolean,
        val bridgePaired: Boolean,
        val arCoreStatus: String,
        val cameraPermission: Boolean,
        val developerOptionsEnabled: Boolean?,
        val wirelessDebuggingEnabled: Boolean?,
        val keystoreIdentityPresent: Boolean,
        val hasInternetPermission: Boolean,
        val notificationsAllowed: Boolean,
    )

    const val KEY_ALIAS = "in.uthakkan.pix.bridge_identity"
    const val ANDROID_KEYSTORE = "AndroidKeyStore"
    const val PIX_PACKAGE = "in.uthakkan.pix"

    /** Validates a 6-digit Android Wireless Debugging pairing code (allows spaces/hyphens). */
    fun validatePairingCode(raw: String): String? {
        val digits = raw.filter { !it.isWhitespace() && it != '-' }
        if (digits.length != 6 || !digits.all { it in '0'..'9' }) return null
        return digits
    }

    /** Extracts a 6-digit code only when clipboard text is strictly a 6-digit code (with optional space/hyphen). */
    fun extractExactSixDigits(clipboardText: String?): String? {
        val t = clipboardText?.trim().orEmpty()
        if (!EXACT_CODE_CLIP.matches(t)) return null
        return validatePairingCode(t)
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
     * Strict command allowlist for Pix Bridge: permits ONLY launching our private
     * [PixBridgeServer] inside `app_process`. Rejects chaining, traversal, redirection,
     * Shizuku scripts, uninstalls, settings writes, and arbitrary commands.
     */
    fun isAllowedBridgeCommand(cmd: String): Boolean {
        val trimmed = cmd.trim()
        if (trimmed.isEmpty() || ".." in trimmed) return false
        val forbidden = listOf(";", "&&", "||", "|", "`", "$(", "\n", "\r", "rm ", "pm ", "settings ", "input ", "chmod ")
        if (forbidden.any { it in trimmed }) return false
        return trimmed.matches(BRIDGE_SERVER_CMD_REGEX)
    }

    private val EXACT_CODE_CLIP = Regex("^\\d{3}[\\s-]?\\d{3}$")
    private val SAFE_APK_PATH = Regex("^/data/app/[A-Za-z0-9_./~=-]+\\.apk$")
    private val BRIDGE_SERVER_CMD_REGEX =
        Regex("^app_process -Djava\\.class\\.path=/data/app/[A-Za-z0-9_./~=-]+\\.apk /system/bin dev\\.kurucan\\.vision\\.PixBridgeServer </dev/null >/dev/null 2>&1 &\$")

    /** Checks readable platform states without crashing on OEM-restricted settings. */
    fun probe(context: Context): CapabilityReport {
        val arStatus = runCatching { ArCoreApk.getInstance().checkAvailability(context).name }.getOrDefault("UNKNOWN")
        val camOk = context.checkSelfPermission(android.Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        val devEnabled = runCatching {
            Settings.Global.getInt(context.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED) == 1
        }.getOrNull()
        val wifiAdbEnabled = runCatching {
            Settings.Global.getInt(context.contentResolver, "adb_wifi_enabled") == 1
        }.getOrNull()
        val hasInternet = context.checkSelfPermission(android.Manifest.permission.INTERNET) == PackageManager.PERMISSION_GRANTED
        val notifOk = context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val paired = Prefs(context).bridgePaired && PixAdbClient.hasPersistedIdentity(context)
        return CapabilityReport(
            bridgeReady = PixBridgeSession.isConnected,
            bridgePaired = paired,
            arCoreStatus = arStatus,
            cameraPermission = camOk,
            developerOptionsEnabled = devEnabled,
            wirelessDebuggingEnabled = wifiAdbEnabled,
            keystoreIdentityPresent = hasKeystoreIdentity() || PixAdbClient.hasPersistedIdentity(context),
            hasInternetPermission = hasInternet,
            notificationsAllowed = notifOk,
        )
    }

    fun hasKeystoreIdentity(): Boolean = runCatching {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        ks.containsAlias(KEY_ALIAS)
    }.getOrDefault(false)

    fun revokeKeystoreIdentity(): Boolean = runCatching {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        if (ks.containsAlias(KEY_ALIAS)) ks.deleteEntry(KEY_ALIAS)
        true
    }.getOrDefault(false)

    fun developerOptionsIntent(): Intent =
        Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** One-tap deep link to Wireless Debugging (with safe Developer Options / Settings fallback). */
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

    /** Short 1-line status hint (no walls of text). */
    fun shortStatusHint(report: CapabilityReport): String = when {
        report.bridgeReady -> "Bridge active · Shell UID 2000 restricted."
        report.wirelessDebuggingEnabled == false -> "Turn on Wireless Debugging to connect."
        report.bridgePaired -> "Paired — ready to auto-reconnect."
        else -> "One-tap pairing over 127.0.0.1."
    }

    /** Computes the first incomplete required setup page (0-indexed: 0=P1..11=P12). */
    fun nextRecommendedPage(report: CapabilityReport): Int = when {
        !report.cameraPermission -> 1      // P2 Camera
        !report.notificationsAllowed -> 2  // P3 Notifications
        !report.bridgeReady -> 3           // P4 Pix Bridge
        else -> 11                         // P12 Ready
    }
}
