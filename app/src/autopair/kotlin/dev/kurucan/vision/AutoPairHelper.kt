package dev.kurucan.vision

import android.content.Context

/**
 * AutoPair flavor bridge to the strictly opt-in, Settings-only [PixPairingAccessibilityService].
 */
object AutoPairHelper {
    const val isAvailable: Boolean = true
    fun isEnabled(context: Context): Boolean = PixPairingAccessibilityService.isEnabled(context)
    fun requestDisableSelf(): Boolean = PixPairingAccessibilityService.requestDisableSelf()
}
