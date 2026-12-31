package dev.kurucan.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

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
        // Single-frame noise and near-threshold bounce must never fire false clicks.
        p.update(tips, gap = 0.24f, depth = 0.45f, confidence = 0.85f)
        p.update(tips, gap = 0.80f, depth = 0.45f, confidence = 0.85f)
        p.update(tips, gap = 0.36f, depth = 0.45f, confidence = 0.85f)
        p.update(tips, gap = 0.36f, depth = 0.45f, confidence = 0.85f)
        assertFalse(p.isDown)
        assertEquals("", s.log.toString())

        // Sustained oblique A54 pinch (gap ~0.32, confidence ~0.42) registers cleanly in 2 frames.
        p.update(tips, gap = 0.32f, depth = 0.45f, confidence = 0.42f)
        assertFalse(p.isDown)
        p.update(tips, gap = 0.32f, depth = 0.45f, confidence = 0.42f)
        assertTrue(p.isDown)
        assertEquals("D", s.log.toString())
        assertEquals(16, PinchDetector.LOSS_TOLERANCE_DOWN)
        assertEquals(0.34f, PinchDetector.CLOSE, 1e-4f)
    }

    @Test fun arcPlacementNeverOverlapsLauncherOrExistingWindows() {
        val homeHalf = WindowSlots.angularHalfWidthDeg(1.50f, 2.0f)
        val tabHalf = WindowSlots.angularHalfWidthDeg(0.24f, 2.0f)
        val winHalf = WindowSlots.angularHalfWidthDeg(1.26f, WindowSlots.ARC_DISTANCE_M)
        val obstacles = mutableListOf(
            WindowSlots.ArcObstacle(0f, homeHalf),
            WindowSlots.ArcObstacle(28f, tabHalf),
        )
        // Place 3 landscape windows beside the launcher and left tab rail.
        val placed = mutableListOf<Float>()
        repeat(3) {
            val yaw = WindowSlots.pickNonOverlappingArcYaw(0f, winHalf, obstacles)
            for (obs in obstacles) {
                val clearance = abs(WindowSlots.angleDeltaDeg(yaw, obs.centerYawDeg)) - (winHalf + obs.halfWidthDeg)
                assertTrue("Overlap between $yaw and ${obs.centerYawDeg}: clearance=$clearance", clearance >= WindowSlots.MIN_GAP_DEG - 0.01f)
            }
            obstacles.add(WindowSlots.ArcObstacle(yaw, winHalf))
            placed.add(yaw)
        }
        // First window goes to empty right side (-45°), never replacing launcher (0°).
        assertEquals(-45f, placed[0], 0.01f)
    }

    @Test fun arcPlacementWrapsCleanlyAcrossPlusMinus180() {
        assertEquals(20f, WindowSlots.angleDeltaDeg(-170f, 170f), 0.01f)
        assertEquals(-20f, WindowSlots.angleDeltaDeg(170f, -170f), 0.01f)
        val homeHalf = WindowSlots.angularHalfWidthDeg(1.50f, 2.0f)
        val winHalf = WindowSlots.angularHalfWidthDeg(1.26f, WindowSlots.ARC_DISTANCE_M)
        val yaw = WindowSlots.pickNonOverlappingArcYaw(175f, winHalf, listOf(WindowSlots.ArcObstacle(175f, homeHalf)))
        val clear = abs(WindowSlots.angleDeltaDeg(yaw, 175f)) - (winHalf + homeHalf)
        assertTrue(clear >= WindowSlots.MIN_GAP_DEG - 0.01f)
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
