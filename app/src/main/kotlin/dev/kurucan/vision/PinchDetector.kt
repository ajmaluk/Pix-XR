package dev.kurucan.vision

/** Turns per-frame hand position and EMA-smoothed finger gap into reliable pointer clicks with zero false taps. */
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
    private var smoothGap = 1f
    private var hasSmoothGap = false
    /** Guard after cancel/loss while pinched: require clearly open frames before allowing a new pinch. */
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
        // Fast EMA suppresses 1-frame MediaPipe jitter that caused false taps & missed drags on A54.
        smoothGap = if (!hasSmoothGap) {
            hasSmoothGap = true
            gap
        } else {
            smoothGap + (gap - smoothGap) * GAP_EMA_ALPHA
        }
        sink.onHand(tips, ((FAR - smoothGap) / (FAR - CLOSE)).coerceIn(0f, 1f), depth, palm)
        if (needOpenAfterCancel) {
            if (smoothGap > OPEN) needOpenAfterCancel = false
            else return
        }
        if (!down) {
            // Require 2 consecutive closed frames (with raw gap also confirming close when near threshold)
            // so transient hand noise never triggers unwanted clicks.
            val isClosed = gap < CLOSE || (smoothGap < CLOSE && gap < CLOSE + 0.04f)
            closedFrames = if (isClosed) closedFrames + 1 else 0
            if (closedFrames >= 2) {
                down = true
                openFrames = 0
                sink.onPinchDown()
            }
        } else {
            // Confirm release across 2 consecutive open frames so real releases fire reliably
            // while single-frame tracking jitter near the threshold never drops a drag.
            val isOpen = smoothGap > OPEN || (gap > OPEN + 0.06f && smoothGap > OPEN - 0.08f)
            openFrames = if (isOpen) openFrames + 1 else 0
            if (openFrames >= 2) release()
        }
    }

    /** Confidence dropped below usable threshold: cancel any active pinch without clicking. */
    fun lowConfidence() {
        closedFrames = 0
        openFrames = 0
        if (down) cancel(requireOpen = true)
    }

    /** The hand left the image; tolerance prevents rapid lost/found flaps during drags. */
    fun lost() {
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
        hasSmoothGap = false
        smoothGap = 1f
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
        const val CLOSE = 0.34f
        const val OPEN = 0.52f
        const val FAR = 1.0f
        const val MIN_CONFIDENCE = 0.25f
        const val GAP_EMA_ALPHA = 0.60f
        const val LOSS_TOLERANCE_DOWN = 16
        const val LOSS_TOLERANCE_UP = 8
    }
}
