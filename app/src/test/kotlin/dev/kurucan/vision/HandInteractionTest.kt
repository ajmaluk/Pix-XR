package dev.kurucan.vision

import dev.kurucan.vision.HandInteraction.DirectTapDetector
import dev.kurucan.vision.HandInteraction.TapEvent
import dev.kurucan.vision.HandInteraction.TwoHandResizeController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HandInteractionTest {
    @Test fun raySegmentPointsForwardAndSupportsHandedness() {
        val right = HandInteraction.buildRaySegment(0f, 0f, 0f, 0f, 0f, -1f, 2f, leftHanded = false)
        val left = HandInteraction.buildRaySegment(0f, 0f, 0f, 0f, 0f, -1f, 2f, leftHanded = true)
        assertTrue(right.length > 1.5f)
        assertTrue(right.midX > 0f)
        assertTrue(left.midX < 0f)
    }

    @Test fun directTapHysteresisAndCooldownPreventDoubleFiring() {
        val tap = DirectTapDetector()
        assertEquals(TapEvent.NONE, tap.update(handDepthM = 0.80f, panelDistM = 0.60f, pinchActive = false, nowMs = 100L))
        assertEquals(TapEvent.DOWN, tap.update(handDepthM = 0.64f, panelDistM = 0.60f, pinchActive = false, nowMs = 120L))
        // Staying near doesn't re-trigger
        assertEquals(TapEvent.NONE, tap.update(handDepthM = 0.68f, panelDistM = 0.60f, pinchActive = false, nowMs = 150L))
        // Pull back past exit threshold triggers UP
        assertEquals(TapEvent.UP, tap.update(handDepthM = 0.78f, panelDistM = 0.60f, pinchActive = false, nowMs = 200L))
        // Within cooldown: ignored
        assertEquals(TapEvent.NONE, tap.update(handDepthM = 0.61f, panelDistM = 0.60f, pinchActive = false, nowMs = 300L))
        // After cooldown: works again
        assertEquals(TapEvent.DOWN, tap.update(handDepthM = 0.61f, panelDistM = 0.60f, pinchActive = false, nowMs = 500L))
        // Pinch active cancels direct tap safely
        assertEquals(TapEvent.CANCEL, tap.update(handDepthM = 0.61f, panelDistM = 0.60f, pinchActive = true, nowMs = 520L))
    }

    @Test fun twoHandResizeClampsAndRestoresOnCancel() {
        val r = TwoHandResizeController()
        assertFalse(r.begin(span = 0.02f, initialW = 1.0f, initialH = 0.6f))
        assertTrue(r.begin(span = 0.4f, initialW = 1.0f, initialH = 0.6f, minWidthM = 0.5f, maxWidthM = 2.0f, minHeightM = 0.4f, maxHeightM = 1.5f))

        // Inside deadzone -> keeps exact start size
        assertEquals(1.0f to 0.6f, r.update(0.405f))

        // Doubled span -> clamped to maxW=2.0, maxH=1.2
        val big = r.update(0.8f)
        assertNotNull(big)
        assertEquals(2.0f, big!!.first, 1e-4f)
        assertEquals(1.2f, big.second, 1e-4f)

        // Safe cancel returns original size
        val restored = r.cancel()
        assertEquals(1.0f to 0.6f, restored)
        assertFalse(r.active)

        // Commit path
        assertTrue(r.begin(span = 0.4f, initialW = 1.0f, initialH = 0.6f))
        assertEquals(1.5f, r.commit(0.6f)!!.first, 1e-4f)
    }
}
