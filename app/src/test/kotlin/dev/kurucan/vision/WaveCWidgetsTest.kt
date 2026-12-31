package dev.kurucan.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WaveCWidgetsTest {
    @Test fun guardianWarnsAndIncludesHonestDisclaimer() {
        assertEquals(ExperimentalGuardian.AlertLevel.OFF, ExperimentalGuardian.evaluate(false, 0f, 0f, 5f, 5f, true).level)
        assertEquals(ExperimentalGuardian.AlertLevel.SAFE, ExperimentalGuardian.evaluate(true, 0f, 0f, 0.2f, 0.2f, true).level)
        val near = ExperimentalGuardian.evaluate(true, 0f, 0f, 0.75f, 0f, seatedMode = true)
        assertEquals(ExperimentalGuardian.AlertLevel.NEAR_EDGE, near.level)
        assertTrue(near.level.label.contains("NOT a safety system"))
        assertTrue(near.overlayAlpha > 0f)
        val outside = ExperimentalGuardian.evaluate(true, 0f, 0f, 2.0f, 0f, seatedMode = false)
        assertEquals(ExperimentalGuardian.AlertLevel.OUTSIDE, outside.level)
    }

    @Test fun sessionTimerAndStatusSummaryFormatHonestly() {
        assertEquals("00:05", HudWidgets.formatSessionElapsed(5000L))
        assertEquals("12:34", HudWidgets.formatSessionElapsed(754_000L))
        val text = HudWidgets.formatStatusSummary(
            timeText = "9:00 PM",
            sessionMs = 65_000L,
            batteryPct = -1,
            batteryTempC = 0f,
            passthrough = PassthroughState.State.CACHED_PANO_STALE,
            tracking = TrackingRecovery.State.LOST_FROZEN,
            guardian = ExperimentalGuardian.AlertLevel.SAFE,
        )
        assertTrue(text.contains("01:05"))
        assertTrue(text.contains("UNAVAIL"))
        assertTrue(text.contains("Cached room (not live)"))
        assertTrue(text.contains("frozen"))
    }
}
