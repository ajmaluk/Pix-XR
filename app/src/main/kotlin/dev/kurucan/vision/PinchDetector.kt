package dev.kurucan.vision

/** Turns per-frame hand position and finger gap into pointer movement and clicks with safe-cancel semantics. */
class PinchDetector(private val sink: Sink) {
    interface Sink {
        /**
         * A hand is visible. [tips]: x,y view-angle tangents of the five fingertips (thumb to pinky),
         * [closeness]: 0 open, 1 pinched, [depth]: hand distance from the camera (meters, approximate),
         * [palm]: 1 palm facing the user, -1 back of the hand, 0 unknown.
         */
        fun onHand(tips: FloatArray, closeness: Float, depth: Float, palm: Float)
        fun onPinchDown()
        fun onPinchUp()
        /** Active pinch aborted (tracking loss, low confidence, pause, thermal suspend, window gone, etc.). Never clicks. */
        fun onPinchCancel()
        fun onHandLost()
    }

    private var seen = false
    private var down = false
    private var closedFrames = 0
    private var openFrames = 0
    private var missing = 0
    /** Guard after cancel/loss while pinched: require one clearly open frame before allowing a new pinch. */
    private var needOpenAfterCancel = false

    val isDown: Boolean get() = down
    val isSeen: Boolean get() = seen

    /** [gap]: thumb-to-index fingertip distance / palm size, measured in 3D. */
    fun update(tips: FloatArray, gap: Float, depth: Float, palm: Float = 0f, confidence: Float = 1f) {
        if (!confidence.isFinite() || confidence < MIN_CONFIDENCE || !gap.isFinite()) {
            lowConfidence()
            return
        }
        missing = 0
        seen = true
        sink.onHand(tips, ((FAR - gap) / (FAR - CLOSE)).coerceIn(0f, 1f), depth, palm)
        if (needOpenAfterCancel) {
            if (gap > OPEN) needOpenAfterCancel = false
            else return
        }
        if (!down) {
            closedFrames = if (gap < CLOSE) closedFrames + 1 else 0
            if (closedFrames >= 2) {
                down = true
                openFrames = 0
                sink.onPinchDown()
            }
        } else {
            openFrames = if (gap > OPEN) openFrames + 1 else 0
            if (openFrames >= 2) release()
        }
    }

    /** Confidence dropped below usable threshold: cancel any active pinch without clicking. */
    fun lowConfidence() {
        closedFrames = 0
        openFrames = 0
        if (down) cancel(requireOpen = true)
    }

    /** The hand left the image; a few frames of tolerance are allowed before cancelling/losing. */
    fun lost() {
        // The hand often vanishes for a few frames while pinched; tolerate brief glitches, then CANCEL (never click).
        if (seen && ++missing >= if (down) LOSS_TOLERANCE_DOWN else LOSS_TOLERANCE_UP) reset()
    }

    /** Explicit safe cancel (pause, thermal suspend, window closed, service disconnect, conflicting input). */
    fun cancel(requireOpen: Boolean = true) {
        closedFrames = 0
        openFrames = 0
        if (down) {
            down = false
            needOpenAfterCancel = requireOpen
            sink.onPinchCancel()
        }
    }

    /** Resets tracking state safely: active pinch is CANCELLED, never emitted as onPinchUp. */
    fun reset() {
        cancel(requireOpen = true)
        missing = 0
        if (seen) sink.onHandLost()
        seen = false
    }

    private fun release() {
        closedFrames = 0
        openFrames = 0
        if (down) {
            down = false
            sink.onPinchUp()
        }
    }

    companion object {
        const val CLOSE = 0.38f
        const val OPEN = 0.54f
        const val FAR = 1.0f
        const val MIN_CONFIDENCE = 0.35f
        const val LOSS_TOLERANCE_DOWN = 15
        const val LOSS_TOLERANCE_UP = 6
    }
}
