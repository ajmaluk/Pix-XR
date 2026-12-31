package dev.kurucan.vision

/**
 * Honest passthrough confidence state machine (Wave C).
 * Invariant: cached room panorama imagery is NEVER labelled live (`isLive == false`).
 */
object PassthroughState {
    enum class State(val label: String, val isLive: Boolean) {
        OFF("Virtual environment", false),
        LIVE_CAMERA("Live camera", true),
        LIVE_ARCORE_FRESH("Live camera (ARCore)", true),
        CACHED_PANO_STALE("Cached room (not live)", false),
        THERMAL_PAUSED("Camera paused (warm)", false),
        NO_PERMISSION("Camera permission needed", false),
        UNAVAILABLE("Camera unavailable", false),
    }

    fun evaluate(
        realWorldSelected: Boolean,
        cameraAllowed: Boolean,
        thermalPaused: Boolean,
        arCoreActive: Boolean,
        arCoreTracked: Boolean,
        arCoreFresh: Boolean,
        hasRoomPano: Boolean,
        hasLiveCameraTex: Boolean,
    ): State = when {
        !realWorldSelected -> State.OFF
        thermalPaused -> State.THERMAL_PAUSED
        !cameraAllowed -> State.NO_PERMISSION
        arCoreActive && arCoreTracked && arCoreFresh -> State.LIVE_ARCORE_FRESH
        arCoreActive && hasRoomPano -> State.CACHED_PANO_STALE
        hasLiveCameraTex -> State.LIVE_CAMERA
        else -> State.UNAVAILABLE
    }
}
