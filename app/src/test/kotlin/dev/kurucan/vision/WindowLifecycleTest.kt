package dev.kurucan.vision

import dev.kurucan.vision.WindowLifecycle.ClosedRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowLifecycleTest {
    @Test fun maxWindowCapAndCloseRecoveryStackWork() {
        val lc = WindowLifecycle(maxWindows = 3, maxRecovery = 3)
        assertTrue(lc.canOpen(0))
        assertTrue(lc.canOpen(2))
        assertFalse(lc.canOpen(3))

        lc.recordClosed(ClosedRecord("a/.A", "A", true, 1L))
        lc.recordClosed(ClosedRecord("b/.B", "B", false, 2L))
        lc.recordClosed(ClosedRecord("c/.C", "C", true, 3L))
        lc.recordClosed(ClosedRecord("d/.D", "D", true, 4L)) // evicts A
        assertEquals(listOf("D", "C", "B"), lc.peekClosed().map { it.label })

        // Re-closing B promotes it to top without duplicate
        lc.recordClosed(ClosedRecord("b/.B", "B", false, 5L))
        assertEquals(listOf("B", "D", "C"), lc.peekClosed().map { it.label })

        assertEquals("B", lc.popLastClosed()?.label)
        assertEquals("D", lc.popLastClosed()?.label)
        assertEquals("C", lc.popLastClosed()?.label)
        assertNull(lc.popLastClosed())
    }

    @Test fun summonPoseFacesHeadWithinComfortBounds() {
        val lc = WindowLifecycle()
        val p0 = lc.computeSummonPose(eyeX = 1f, eyeY = 1.5f, eyeZ = 2f, headYawDeg = 0f, headPitchDeg = 0f, distanceM = 2.0f)
        assertEquals(1f, p0.x, 1e-4f)
        assertEquals(1.5f, p0.y, 1e-4f)
        assertEquals(0f, p0.z, 1e-4f) // -Z forward
        assertEquals(1f, p0.scale, 1e-4f)

        // Extreme head pitch clamped cleanly to [-25, 25]
        val steep = lc.computeSummonPose(0f, 0f, 0f, headYawDeg = 90f, headPitchDeg = 80f, distanceM = 10f)
        assertEquals(25f, steep.pitchDeg, 1e-4f)
        assertEquals(3.5f, steep.distanceM, 1e-4f)
    }
}
