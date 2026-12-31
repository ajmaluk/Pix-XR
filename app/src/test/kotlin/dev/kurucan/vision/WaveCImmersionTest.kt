package dev.kurucan.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WaveCImmersionTest {
    @Test fun cachedRoomPanoramaIsNeverLabelledLive() {
        val stale = PassthroughState.evaluate(
            realWorldSelected = true, cameraAllowed = true, thermalPaused = false,
            arCoreActive = true, arCoreTracked = false, arCoreFresh = false,
            hasRoomPano = true, hasLiveCameraTex = false,
        )
        assertEquals(PassthroughState.State.CACHED_PANO_STALE, stale)
        assertFalse(stale.isLive)
        assertTrue(stale.label.contains("not live"))

        val liveAr = PassthroughState.evaluate(true, true, false, true, true, true, true, true)
        assertEquals(PassthroughState.State.LIVE_ARCORE_FRESH, liveAr)
        assertTrue(liveAr.isLive)

        val paused = PassthroughState.evaluate(true, true, true, true, true, true, true, true)
        assertEquals(PassthroughState.State.THERMAL_PAUSED, paused)
        assertFalse(paused.isLive)
    }

    @Test fun handSkeletonCovers21LandmarksAndAllFingers() {
        assertEquals(21, HandSkeleton.LANDMARK_COUNT)
        assertTrue(HandSkeleton.BONES.size >= 23)
        for ((a, b) in HandSkeleton.BONES) {
            assertTrue(a in 0..20 && b in 0..20 && a != b)
        }
        assertFalse(HandSkeleton.hasValidLandmarks(FloatArray(10)))
        assertTrue(HandSkeleton.hasValidLandmarks(FloatArray(42)))
    }

    @Test fun gamingAndCinemaModesConfigureExpectedPolicies() {
        assertTrue(ImmersionModes.Mode.GAMING_FOCUS.hideChrome)
        assertTrue(ImmersionModes.Mode.GAMING_FOCUS.pauseSecondaryWindows)
        assertEquals(1f, ImmersionModes.Mode.CINEMA.envDim, 1e-4f)
        assertEquals(ImmersionModes.Mode.CINEMA, ImmersionModes.nextMode(ImmersionModes.Mode.STANDARD))
    }
}
