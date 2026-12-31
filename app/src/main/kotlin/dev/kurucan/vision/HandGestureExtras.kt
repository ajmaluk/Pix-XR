package dev.kurucan.vision

/**
 * Wave B gesture polish:
 * - Resting hand zone (suppress accidental clicks when hand sits low/idle near lap)
 * - Double-pinch detector (summon / quick control trigger)
 */
object HandGestureExtras {
    /** Default tangent threshold below horizon where hands are considered resting (~-24 deg). */
    const val RESTING_Y_TAN_THRESHOLD = -0.45f
    const val DOUBLE_PINCH_WINDOW_MS = 450L

    /** Returns true when normalized hand y-tangent lies inside the resting lap zone. */
    fun isInRestingZone(handYTan: Float, threshold: Float = RESTING_Y_TAN_THRESHOLD): Boolean =
        handYTan.isFinite() && handYTan < threshold

    class DoublePinchDetector(private val windowMs: Long = DOUBLE_PINCH_WINDOW_MS) {
        private var lastPinchMs = -windowMs * 2L

        /** Call on clean completed pinch clicks. Returns true on the second pinch within [windowMs]. */
        fun onPinchClick(nowMs: Long): Boolean {
            val hit = (nowMs - lastPinchMs) in 60L..windowMs
            lastPinchMs = if (hit) -windowMs * 2L else nowMs
            return hit
        }

        fun reset() {
            lastPinchMs = -windowMs * 2L
        }
    }
}
