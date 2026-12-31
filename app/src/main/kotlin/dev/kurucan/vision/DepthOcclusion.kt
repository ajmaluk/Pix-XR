package dev.kurucan.vision

/**
 * Honest ARCore Depth occlusion capability state & soft-occlusion math.
 * Never fakes depth on devices where `Session.isDepthModeSupported(AUTOMATIC)` returns false.
 */
object DepthOcclusion {
    enum class Status(val label: String) {
        ROOM_OFF("Depth: room scan off"),
        UNSUPPORTED("Depth: not supported on this device"),
        SUPPORTED("Depth: supported (ARCore automatic)"),
        THERMAL_PAUSED("Depth: paused (warm phone)"),
        ACTIVE("Depth: active"),
    }

    /** Returns true when a real physical surface sample lies meaningfully closer than a virtual panel. */
    fun shouldOcclude(panelDistM: Float, depthSampleM: Float, epsilonM: Float = 0.08f): Boolean {
        if (!panelDistM.isFinite() || !depthSampleM.isFinite() || depthSampleM <= 0.1f) return false
        return depthSampleM + epsilonM < panelDistM
    }

    /** Smooth soft-edge alpha multiplier (1.0 = fully visible, 0.25 = softly occluded behind object). */
    fun occlusionAlpha(panelDistM: Float, depthSampleM: Float, bandM: Float = 0.15f): Float {
        if (!panelDistM.isFinite() || !depthSampleM.isFinite() || depthSampleM <= 0.1f) return 1f
        val delta = panelDistM - depthSampleM
        if (delta <= 0.04f) return 1f
        val t = ((delta - 0.04f) / bandM.coerceAtLeast(0.05f)).coerceIn(0f, 1f)
        return 1f - 0.72f * t
    }

    fun resolveStatus(roomActive: Boolean, depthSupported: Boolean, enabled: Boolean, thermalPaused: Boolean): Status = when {
        thermalPaused -> Status.THERMAL_PAUSED
        !roomActive -> Status.ROOM_OFF
        !depthSupported -> Status.UNSUPPORTED
        enabled -> Status.ACTIVE
        else -> Status.SUPPORTED
    }
}
