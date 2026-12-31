package dev.kurucan.vision

import dev.kurucan.vision.WorkspaceStore.LayoutSnapshot
import dev.kurucan.vision.WorkspaceStore.WindowPoseRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceStoreTest {
    private fun sampleWin(comp: String, x: Float) = WindowPoseRecord(
        component = comp,
        label = "App",
        x = x, y = 0.2f, z = -2.1f,
        yawDeg = 15f, pitchDeg = 0f, scale = 1.05f, distanceM = 2.1f,
        pixelW = 1200, pixelH = 720,
        pinned = true, hidden = false,
        axisLock = GrabController.AxisLock.HORIZONTAL, tiltLock = true,
    )

    @Test fun saveLoadRoundTripAndOverwriteAndDelete() {
        val store = WorkspaceStore(maxLayouts = 2)
        store.save(LayoutSnapshot("Desk", environment = 3, savedAtMs = 100L, windows = listOf(sampleWin("pkg/.A", -0.5f))))
        store.save(LayoutSnapshot("Living", environment = 0, savedAtMs = 200L, windows = listOf(sampleWin("pkg/.B", 0.5f))))
        val raw = store.serialize()

        val restored = WorkspaceStore(maxLayouts = 2)
        restored.loadFrom(raw)
        assertEquals(listOf("Desk", "Living"), restored.names())
        val desk = restored.get("Desk")
        assertNotNull(desk)
        assertEquals(3, desk!!.environment)
        assertEquals(GrabController.AxisLock.HORIZONTAL, desk.windows[0].axisLock)
        assertTrue(desk.windows[0].pinned)

        // Adding a 3rd evicts oldest ("Desk")
        restored.save(LayoutSnapshot("Cinema", environment = 1, savedAtMs = 300L, windows = emptyList()))
        assertEquals(listOf("Living", "Cinema"), restored.names())
        assertTrue(restored.delete("Living"))
        assertFalse(restored.delete("Missing"))
        assertEquals(listOf("Cinema"), restored.names())
    }

    @Test fun ignoresCorruptRowsCleanly() {
        val store = WorkspaceStore()
        store.loadFrom("GARBAGE\nL|Bad\nL|Good|2|500\nW|broken\nW|pkg/.Ok|OK|0|0|-2|0|0|1|2|1200|720|0|0|FREE|0\n")
        assertEquals(listOf("Good"), store.names())
        assertEquals(1, store.get("Good")!!.windows.size)
    }
}
