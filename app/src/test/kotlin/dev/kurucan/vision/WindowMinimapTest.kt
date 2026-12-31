package dev.kurucan.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowMinimapTest {
    @Test fun projectsFrontRightAndLeftCorrectlyWithHeadYaw() {
        val entries = listOf(
            WindowMinimap.WindowEntry("1", "Front", 0f, -4f, focused = true, hidden = false, pinned = false),
            WindowMinimap.WindowEntry("2", "Right", 4f, 0f, focused = false, hidden = false, pinned = true),
            WindowMinimap.WindowEntry("3", "FarBack", 0f, 16f, focused = false, hidden = true, pinned = false),
        )
        val facingForward = WindowMinimap.project(0f, 0f, headYawDeg = 0f, entries)
        // Front at 4m out of 8m -> +0.12 on localY
        assertEquals(0f, facingForward[0].localX, 1e-4f)
        assertEquals(0.12f, facingForward[0].localY, 1e-4f)
        assertFalse(facingForward[0].clamped)
        // Right -> +0.12 on localX
        assertEquals(0.12f, facingForward[1].localX, 1e-4f)
        assertEquals(0f, facingForward[1].localY, 1e-4f)
        // FarBack at 16m -> clamped to map edge at -0.24
        assertTrue(facingForward[2].clamped)
        assertEquals(-0.24f, facingForward[2].localY, 1e-4f)

        // Turning head left 90 deg puts world Front (-Z) on the user's RIGHT (+X)
        val turnedLeft = WindowMinimap.project(0f, 0f, headYawDeg = 90f, entries)
        assertEquals(0.12f, turnedLeft[0].localX, 1e-4f)
        assertEquals(0f, turnedLeft[0].localY, 1e-4f)
    }
}
