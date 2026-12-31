package dev.kurucan.vision

import dev.kurucan.vision.GrabController.AngleSnap
import dev.kurucan.vision.GrabController.AxisLock
import dev.kurucan.vision.GrabController.Pose
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GrabControllerTest {
    private val base = Pose(x = 0f, y = 0f, z = -2f, yawDeg = 0f, pitchDeg = 10f, distanceM = 2f, scale = 1f, worldLocked = true)

    @Test fun axisLocksRestrictMovementAccurately() {
        val g = GrabController()
        g.begin(base, rayYawDeg = 0f, rayPitchDeg = 10f, windowYawFromEyeDeg = 0f, windowPitchFromEyeDeg = 10f, handDepthM = 0.5f)

        // HORIZONTAL keeps Y and pitch exact while moving yaw
        val horiz = g.update(0f, 0f, 0f, rayYawDeg = 22f, rayPitchDeg = 35f, handDepthM = 1.0f, hasHandDepth = true, AxisLock.HORIZONTAL, AngleSnap.OFF, tiltLock = false)!!
        assertEquals(base.y, horiz.pose.y, 1e-5f)
        assertEquals(base.pitchDeg, horiz.pose.pitchDeg, 1e-5f)
        assertEquals(22f, horiz.pose.yawDeg, 1e-4f)
        assertEquals(base.distanceM, horiz.pose.distanceM, 1e-5f)
        assertFalse(horiz.pose.worldLocked) // faces user while dragging

        // VERTICAL keeps yaw and distance exact while moving pitch
        val vert = g.update(0f, 0f, 0f, rayYawDeg = 30f, rayPitchDeg = 24f, handDepthM = 1.0f, hasHandDepth = true, AxisLock.VERTICAL, AngleSnap.OFF, tiltLock = false)!!
        assertEquals(base.yawDeg, vert.pose.yawDeg, 1e-5f)
        assertEquals(24f, vert.pose.pitchDeg, 1e-4f)
        assertEquals(base.distanceM, vert.pose.distanceM, 1e-5f)

        // DEPTH uses linear gain 1.0 and clamps to 0.6..12m
        val depthFar = g.update(0f, 0f, 0f, rayYawDeg = 40f, rayPitchDeg = -20f, handDepthM = 5.0f, hasHandDepth = true, AxisLock.DEPTH, AngleSnap.OFF, tiltLock = false)!!
        assertEquals(base.yawDeg, depthFar.pose.yawDeg, 1e-5f)
        assertEquals(base.pitchDeg, depthFar.pose.pitchDeg, 1e-5f)
        assertEquals(12.0f, depthFar.pose.distanceM, 1e-5f)

        val depthNear = g.update(0f, 0f, 0f, rayYawDeg = 0f, rayPitchDeg = 0f, handDepthM = 0.05f, hasHandDepth = true, AxisLock.DEPTH, AngleSnap.OFF, tiltLock = false)!!
        assertEquals(0.6f, depthNear.pose.distanceM, 1e-5f)
    }

    @Test fun linearGain1DistanceMatchesRatio() {
        val g = GrabController()
        g.begin(base, 0f, 0f, 0f, 0f, handDepthM = 0.5f)
        val r = g.update(0f, 0f, 0f, 0f, 0f, handDepthM = 0.75f, hasHandDepth = true, AxisLock.FREE, AngleSnap.OFF, tiltLock = true)!!
        assertEquals(3.0f, r.pose.distanceM, 1e-4f) // 2.0 * (0.75 / 0.5) * 1.0 = 3.0 m
    }

    @Test fun angleSnapVerticalSnapAndTiltLock() {
        val g = GrabController()
        g.begin(base, 0f, 0f, 0f, 0f, handDepthM = 0.5f)

        val s15 = g.update(0f, 0f, 0f, 17f, 2f, 0.5f, true, AxisLock.FREE, AngleSnap.DEG_15, tiltLock = false)!!
        assertEquals(15f, s15.pose.yawDeg, 1e-4f)
        assertEquals(0f, s15.pose.pitchDeg, 1e-4f)
        assertTrue(s15.snappedVertical)
        assertTrue(s15.snappedAngle)

        val s45 = g.update(0f, 0f, 0f, 52f, 18f, 0.5f, true, AxisLock.FREE, AngleSnap.DEG_45, tiltLock = true)!!
        assertEquals(45f, s45.pose.yawDeg, 1e-4f)
        assertEquals(0f, s45.pose.pitchDeg, 1e-4f) // tilt lock forces upright

        val s90 = g.update(0f, 0f, 0f, -80f, 18f, 0.5f, true, AxisLock.FREE, AngleSnap.DEG_90, tiltLock = false)!!
        assertEquals(-90f, s90.pose.yawDeg, 1e-4f)
    }

    @Test fun commitLocksWorldAndCancelRestoresExactPose() {
        val g = GrabController()
        g.begin(base, 0f, 10f, 0f, 10f, handDepthM = 0.5f)
        val moved = g.update(0f, 0f, 0f, 35f, 20f, 0.75f, true, AxisLock.FREE, AngleSnap.OFF, tiltLock = false)!!
        val committed = g.commit(moved.pose)
        assertTrue(committed.worldLocked)
        assertFalse(g.active)

        // Cancel restores exact initial pose
        g.begin(base, 0f, 10f, 0f, 10f, handDepthM = 0.5f)
        g.update(0f, 0f, 0f, 50f, -20f, 1.0f, true, AxisLock.FREE, AngleSnap.OFF, tiltLock = false)
        assertEquals(base, g.cancel())
        assertFalse(g.active)
    }
}
