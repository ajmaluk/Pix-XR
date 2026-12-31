package dev.kurucan.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WaveAPlusTest {
    @Test fun thermalLadderAlwaysOverridesPerformanceProfile() {
        val perfCool = PerformanceProfile.resolve(PerformanceProfile.Preset.PERFORMANCE, ThermalController.Rung.FULL)
        assertEquals(1.4f, perfCool.renderScale, 1e-4f)
        assertFalse(perfCool.thermalOverrideActive)

        val perfHot = PerformanceProfile.resolve(PerformanceProfile.Preset.PERFORMANCE, ThermalController.Rung.ENV_EFFECTS)
        assertEquals(1.0f, perfHot.renderScale, 1e-4f)
        assertEquals(640, perfHot.passthroughW)
        assertFalse(perfHot.allowTwoHands)
        assertTrue(perfHot.thermalOverrideActive)

        val ecoCool = PerformanceProfile.resolve(PerformanceProfile.Preset.ECO, ThermalController.Rung.FULL)
        assertEquals(1.0f, ecoCool.renderScale, 1e-4f)
        assertFalse(ecoCool.allowTwoHands)
        assertEquals(20f, ecoCool.windowFps, 1e-4f)
    }

    @Test fun trackingRecoveryFreezesAndRequiresStableHoldToResume() {
        val tr = TrackingRecovery(lostThresholdMs = 600L, recoverHoldMs = 400L)
        assertEquals(TrackingRecovery.State.TRACKING, tr.update(tracked = true, nowMs = 0L))
        assertEquals(TrackingRecovery.State.RECOVERING, tr.update(tracked = false, nowMs = 100L))
        assertTrue(tr.state.freezeWindows)
        assertEquals(TrackingRecovery.State.LOST_FROZEN, tr.update(tracked = false, nowMs = 750L))
        assertTrue(tr.state.label.contains("frozen"))
        // Brief 100ms relock does not unfreeze immediately
        assertEquals(TrackingRecovery.State.RECOVERING, tr.update(tracked = true, nowMs = 900L))
        assertEquals(TrackingRecovery.State.TRACKING, tr.update(tracked = true, nowMs = 1350L))
    }

    @Test fun windowSlotsPickMainLeftRightAndSizeRules() {
        assertEquals(WindowSlots.Slot.MAIN, WindowSlots.pickFreeSlot(emptySet()))
        assertEquals(WindowSlots.Slot.LEFT, WindowSlots.pickFreeSlot(setOf(WindowSlots.Slot.MAIN)))
        assertEquals(WindowSlots.Slot.RIGHT, WindowSlots.pickFreeSlot(setOf(WindowSlots.Slot.MAIN, WindowSlots.Slot.LEFT)))
        assertEquals(960 to 600, WindowSlots.initialSize(landscape = true))
        assertEquals(600 to 960, WindowSlots.initialSize(landscape = false))
    }
}
