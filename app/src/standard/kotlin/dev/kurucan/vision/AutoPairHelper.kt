package dev.kurucan.vision

import android.content.Context

/**
 * Standard flavor stub: ZERO AccessibilityService, ZERO BIND_ACCESSIBILITY_SERVICE,
 * so sideloaded Pix.apk installs cleanly without Play Protect Accessibility blocks.
 */
object AutoPairHelper {
    const val isAvailable: Boolean = false
    fun isEnabled(context: Context): Boolean = false
    fun requestDisableSelf(): Boolean = false
}
