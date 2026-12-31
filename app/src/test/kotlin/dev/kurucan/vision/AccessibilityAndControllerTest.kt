package dev.kurucan.vision

import android.view.KeyEvent
import dev.kurucan.vision.AccessibilityAndController.AccessibilityConfig
import dev.kurucan.vision.AccessibilityAndController.ControllerAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessibilityAndControllerTest {
    @Test fun seatedDefaultAndMirroringAndPhysicalExitInvariant() {
        val def = AccessibilityConfig()
        assertTrue(def.seatedMode)
        assertTrue(def.physicalExitAlwaysAvailable)
        assertEquals(1.0f, def.textScale, 1e-5f)
        assertEquals(29f, def.tabPanelYawOffsetDeg(), 1e-5f)
        assertEquals(-24f, def.minimapYawOffsetDeg(), 1e-5f)

        val left = AccessibilityConfig(leftHanded = true, reducedMotion = true, textScalePct = 220)
        assertTrue(left.physicalExitAlwaysAvailable)
        assertEquals(-29f, left.tabPanelYawOffsetDeg(), 1e-5f)
        assertEquals(24f, left.minimapYawOffsetDeg(), 1e-5f)
        assertEquals(1.5f, left.textScale, 1e-5f) // clamped
        assertEquals(1.0f, left.easeFactor(0.15f), 1e-5f)
        assertEquals(125, AccessibilityAndController.nextTextScalePct(100))
        assertEquals(150, AccessibilityAndController.nextTextScalePct(125))
        assertEquals(100, AccessibilityAndController.nextTextScalePct(150))
    }

    @Test fun controllerMappingAndDeadzoneWork() {
        assertEquals(ControllerAction.SELECT, AccessibilityAndController.mapKey(KeyEvent.KEYCODE_BUTTON_A))
        assertEquals(ControllerAction.BACK_OR_EXIT, AccessibilityAndController.mapKey(KeyEvent.KEYCODE_BUTTON_B))
        assertEquals(ControllerAction.TOGGLE_MINIMAP, AccessibilityAndController.mapKey(KeyEvent.KEYCODE_BUTTON_X))
        assertEquals(ControllerAction.FOCUS_PREV, AccessibilityAndController.mapKey(KeyEvent.KEYCODE_BUTTON_L1))
        assertEquals(ControllerAction.FOCUS_NEXT, AccessibilityAndController.mapKey(KeyEvent.KEYCODE_BUTTON_R1))
        assertEquals(ControllerAction.SUMMON_FOCUSED, AccessibilityAndController.mapKey(KeyEvent.KEYCODE_BUTTON_L2))
        assertEquals(ControllerAction.TOGGLE_KEYBOARD, AccessibilityAndController.mapKey(KeyEvent.KEYCODE_BUTTON_R2))
        assertEquals(ControllerAction.DPAD_LEFT, AccessibilityAndController.mapKey(KeyEvent.KEYCODE_DPAD_LEFT, isGamepad = true))
        assertEquals(ControllerAction.FORWARD_TO_APP, AccessibilityAndController.mapKey(KeyEvent.KEYCODE_DPAD_LEFT, isGamepad = false))
        assertEquals(ControllerAction.TOGGLE_KEYBOARD, AccessibilityAndController.mapKey(KeyEvent.KEYCODE_K, isCtrlPressed = true))
        assertEquals(ControllerAction.TOGGLE_MINIMAP, AccessibilityAndController.mapKey(KeyEvent.KEYCODE_M, isCtrlPressed = true))
        assertEquals(ControllerAction.NONE, AccessibilityAndController.mapKey(KeyEvent.KEYCODE_VOLUME_UP, stereo = false))

        assertEquals(0f, AccessibilityAndController.applyDeadzone(0.1f), 1e-5f)
        assertEquals(-0.75f, AccessibilityAndController.applyDeadzone(-0.75f), 1e-5f)
    }
}
