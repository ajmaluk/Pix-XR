package dev.kurucan.vision

import dev.kurucan.vision.WindowBar.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowBarTest {
    @Test fun pillAngleStaysClampedBetween6And12Degrees() {
        // Very small window close to user -> clamped up to >= 6 deg
        val tiny = WindowBar.computeLayout(windowWidthM = 0.1f, windowHeightM = 0.1f, distanceM = 1.0f, panelScale = 1f)
        assertEquals(6f, tiny.angularWidthDeg, 0.1f)

        // Very wide window -> clamped down to <= 12 deg
        val giant = WindowBar.computeLayout(windowWidthM = 5.0f, windowHeightM = 2.0f, distanceM = 2.0f, panelScale = 1f)
        assertEquals(12f, giant.angularWidthDeg, 0.1f)

        // Normal window at 2 m: 25% of 1.58 m = 0.395 m -> ~11.3 deg (within 6..12)
        val normal = WindowBar.computeLayout(windowWidthM = 1.58f, windowHeightM = 0.95f, distanceM = 2.0f, panelScale = 1f)
        assertTrue(normal.angularWidthDeg in 6f..12f)
        assertTrue(normal.pillHeight >= 0.044f) // thicker than legacy 0.026 m bar
        assertTrue(normal.closeX < -normal.pillWidth / 2f)
        assertTrue(normal.moreX > normal.pillWidth / 2f)
    }

    @Test fun barStatesFollowPriorityAndColorsDiffer() {
        assertEquals(State.IDLE, WindowBar.resolveState(pinned = false, dragging = false, armed = false, hovered = false))
        assertEquals(State.HOVER, WindowBar.resolveState(pinned = false, dragging = false, armed = false, hovered = true))
        assertEquals(State.PINNED, WindowBar.resolveState(pinned = true, dragging = false, armed = false, hovered = true))
        assertEquals(State.ARMED, WindowBar.resolveState(pinned = true, dragging = false, armed = true, hovered = true))
        assertEquals(State.DRAGGING, WindowBar.resolveState(pinned = false, dragging = true, armed = true, hovered = true))

        val idle = WindowBar.pillColor(State.IDLE)
        val drag = WindowBar.pillColor(State.DRAGGING)
        val pin = WindowBar.pillColor(State.PINNED)
        assertTrue(drag[1] > drag[0]) // greenish dragging accent
        assertTrue(pin[0] > pin[2]) // amber pinned accent
        assertTrue(WindowBar.pillColor(State.IDLE, highContrast = true)[3] > idle[3])
    }
}
