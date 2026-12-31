package dev.kurucan.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class A54PolishTest {
    private class Sink : PinchDetector.Sink {
        val log = StringBuilder()
        override fun onHand(tips: FloatArray, closeness: Float, depth: Float, palm: Float) = Unit
        override fun onPinchDown() { log.append('D') }
        override fun onPinchUp() { log.append('U') }
        override fun onPinchCancel() { log.append('C') }
        override fun onHandLost() { log.append('L') }
    }

    @Test fun tunedPinchRejectsSingleFrameNoiseAndAcceptsObliquePinch() {
        val s = Sink()
        val p = PinchDetector(s)
        val tips = FloatArray(10)
        // Single-frame noise must never fire a false click.
        p.update(tips, gap = 0.24f, depth = 0.45f, confidence = 0.85f)
        p.update(tips, gap = 0.80f, depth = 0.45f, confidence = 0.85f)
        assertFalse(p.isDown)
        assertEquals("", s.log.toString())

        // Oblique A54 rear-camera pinch (gap ~0.36, score ~0.42) registers cleanly in 2 frames.
        p.update(tips, gap = 0.36f, depth = 0.45f, confidence = 0.42f)
        assertFalse(p.isDown)
        p.update(tips, gap = 0.36f, depth = 0.45f, confidence = 0.42f)
        assertTrue(p.isDown)
        assertEquals("D", s.log.toString())
        assertEquals(15, PinchDetector.LOSS_TOLERANCE_DOWN)
    }

    @Test fun windowBarGrabHitPadIsGenerousForHandDragging() {
        val layout = WindowBar.computeLayout(windowWidthM = 1.26f, windowHeightM = 0.79f, distanceM = 2.0f)
        assertTrue(layout.pillHitPad >= 0.085f)
    }

    @Test fun balancedProfileDefaultsAreExynosFriendly() {
        val bal = PerformanceProfile.Preset.BALANCED
        assertTrue(bal.maxRenderScale <= 1.0f)
        assertFalse(bal.allowTwoHands)
        assertTrue(bal.minHandIntervalMs >= 50L)
        assertTrue(bal.maxPassthroughW <= 640)
    }

    @Test fun glassHandBonesReferenceValidLandmarksOnly() {
        assertTrue(HandSkeleton.BONES.size >= 20)
        for ((a, b) in HandSkeleton.BONES) {
            assertTrue(a in 0 until HandSkeleton.LANDMARK_COUNT)
            assertTrue(b in 0 until HandSkeleton.LANDMARK_COUNT)
        }
    }
}
