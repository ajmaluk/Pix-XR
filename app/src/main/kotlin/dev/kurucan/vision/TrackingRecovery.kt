package dev.kurucan.vision

/**
 * Explicit tracking recovery state machine (Wave A+ review gate).
 * On pose loss: freezes world-locked windows, surfaces honest label, prevents jumps/clicks.
 */
class TrackingRecovery(
    private val lostThresholdMs: Long = LOST_THRESHOLD_MS,
    private val recoverHoldMs: Long = RECOVER_HOLD_MS,
) {
    enum class State(val label: String, val freezeWindows: Boolean) {
        TRACKING("Tracking OK", false),
        RECOVERING("Recovering tracking…", true),
        LOST_FROZEN("Tracking lost — windows frozen", true),
    }

    var state: State = State.TRACKING
        private set

    private var lostSinceMs = 0L
    private var trackedSinceMs = 0L

    fun update(tracked: Boolean, nowMs: Long): State {
        if (!tracked) {
            trackedSinceMs = 0L
            if (lostSinceMs == 0L) lostSinceMs = nowMs
            state = if (nowMs - lostSinceMs >= lostThresholdMs) State.LOST_FROZEN else State.RECOVERING
        } else {
            lostSinceMs = 0L
            if (state == State.TRACKING) return State.TRACKING
            if (trackedSinceMs == 0L) trackedSinceMs = nowMs
            if (nowMs - trackedSinceMs >= recoverHoldMs) {
                state = State.TRACKING
                trackedSinceMs = 0L
            } else {
                state = State.RECOVERING
            }
        }
        return state
    }

    fun reset() {
        state = State.TRACKING
        lostSinceMs = 0L
        trackedSinceMs = 0L
    }

    companion object {
        const val LOST_THRESHOLD_MS = 600L
        const val RECOVER_HOLD_MS = 400L
    }
}
