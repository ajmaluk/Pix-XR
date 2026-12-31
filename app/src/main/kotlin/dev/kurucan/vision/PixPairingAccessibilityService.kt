package dev.kurucan.vision

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Strictly opt-in, self-disabling Accessibility helper for one-tap Wireless Debugging auto-pairing.
 *
 * Security & privacy invariants:
 *   - Restricted in XML (`pix_pairing_accessibility.xml`) solely to `com.android.settings`.
 *   - Defensively checks [SETTINGS_PKG] and [PixPairingCoordinator.isAutoPairArmed] before touching
 *     any accessibility node. When disarmed, returns immediately without reading the screen.
 *   - Extracts ONLY the 6-digit pairing code + optional port from the Wireless Debugging dialog
 *     via [PairingDialogParser]. Never stores, logs, caches, or transmits the code.
 *   - Immediately disarms and invokes [disableSelf] once pairing starts, and falls back seamlessly
 *     to the inline notification RemoteInput if One UI blocks accessibility text or parsing times out.
 */
@SuppressLint("AccessibilityPolicy")
class PixPairingAccessibilityService : AccessibilityService() {
    @Volatile private var submitting = false
    private var lastScanMs = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Log.i("Pix", "Auto-Pair Accessibility helper connected (Settings-only, armed=${PixPairingCoordinator.isAutoPairArmed()})")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || submitting) return
        // Hard guard 1: do nothing unless the user explicitly armed Auto-Pair inside Pix (max 120s window).
        if (!PixPairingCoordinator.isAutoPairArmed()) return
        // Hard guard 2: strictly Android Settings only.
        if (event.packageName?.toString() != SETTINGS_PKG) return

        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastScanMs < SCAN_THROTTLE_MS) return
        lastScanMs = now

        val root = runCatching { rootInActiveWindow }.getOrNull() ?: return
        if (root.packageName?.toString() != SETTINGS_PKG) return

        val texts = ArrayList<String>(24)
        try {
            collectVisibleText(root, texts, 0)
        } finally {
            // Recycle not needed on modern Android, safe to skip on API 33+.
        }
        val match = PairingDialogParser.parse(texts)
        texts.clear()
        if (match == null) return

        // Disarm immediately before submitting so no duplicate frame is ever parsed, and do NOT log match.code.
        submitting = true
        PixPairingCoordinator.disarmAutoPair()
        Log.i("Pix", "Auto-Pair matched Wireless Debugging dialog (portFound=${match.port != null})")

        PixPairingCoordinator.submitAutoPaired(
            context = applicationContext,
            rawCode = match.code,
            explicitPairingPort = match.port,
        ) { succeeded ->
            submitting = false
            if (succeeded) {
                Log.i("Pix", "Auto-Pair succeeded; disabling Accessibility helper")
                runCatching { disableSelf() }
            } else {
                // Keep notification fallback ready; do not loop silently on wrong/expired dialog.
                Log.w("Pix", "Auto-Pair failed; notification fallback remains active")
                runCatching { disableSelf() }
            }
        }
    }

    override fun onInterrupt() {
        submitting = false
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    private fun collectVisibleText(node: AccessibilityNodeInfo?, out: MutableList<String>, depth: Int) {
        if (node == null || depth > MAX_DEPTH || out.size >= MAX_NODES) return
        node.text?.toString()?.takeIf { it.isNotBlank() && it.length <= 120 }?.let { out.add(it) }
        node.contentDescription?.toString()?.takeIf { it.isNotBlank() && it.length <= 120 }?.let { out.add(it) }
        val count = node.childCount
        for (i in 0 until count) {
            if (out.size >= MAX_NODES) break
            collectVisibleText(node.getChild(i), out, depth + 1)
        }
    }

    companion object {
        const val SETTINGS_PKG = "com.android.settings"
        private const val SCAN_THROTTLE_MS = 250L
        private const val MAX_DEPTH = 10
        private const val MAX_NODES = 80

        @Volatile private var instance: PixPairingAccessibilityService? = null

        fun isEnabled(context: Context): Boolean = runCatching {
            val expected = ComponentName(context.packageName, PixPairingAccessibilityService::class.java.name)
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ).orEmpty()
            enabled.split(':').any { token ->
                val cn = ComponentName.unflattenFromString(token)
                cn == expected
            }
        }.getOrDefault(false)

        /** Best-effort automatic disable when pairing completes (fallback prompt shown if still enabled). */
        fun requestDisableSelf(): Boolean {
            val svc = instance ?: return false
            return runCatching {
                svc.disableSelf()
                true
            }.getOrDefault(false)
        }
    }
}
