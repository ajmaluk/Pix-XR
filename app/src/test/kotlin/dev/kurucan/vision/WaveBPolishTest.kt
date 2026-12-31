package dev.kurucan.vision

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class WaveBPolishTest {
    @Test fun oneEuroDampsJitterAndTracksFastMotion() {
        val f = OneEuroFilter(minCutoffHz = 1.2f, beta = 0.2f)
        val dt = 1f / 60f
        var out = f.filter(0f, dt)
        // Small jitter around 0 should stay damped
        for (i in 1..20) {
            val noisy = if (i % 2 == 0) 0.02f else -0.02f
            out = f.filter(noisy, dt)
            assertTrue("jitter should be damped: $out", abs(out) < 0.015f)
        }
        // Large rapid step should converge briskly
        for (i in 1..10) out = f.filter(1.0f, dt)
        assertTrue("fast step should converge quickly: $out", out > 0.75f)
    }

    @Test fun restingZoneAndDoublePinchWork() {
        assertTrue(HandGestureExtras.isInRestingZone(-0.6f))
        assertFalse(HandGestureExtras.isInRestingZone(0.0f))

        val dp = HandGestureExtras.DoublePinchDetector(windowMs = 450L)
        assertFalse(dp.onPinchClick(1000L))
        assertTrue(dp.onPinchClick(1300L))
        // Third quick pinch starts a fresh sequence instead of firing again immediately
        assertFalse(dp.onPinchClick(1450L))
        // Too slow doesn't double-pinch
        assertFalse(dp.onPinchClick(2500L))
    }
}
