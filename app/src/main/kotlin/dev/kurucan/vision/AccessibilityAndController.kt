package dev.kurucan.vision

import android.view.KeyEvent
import kotlin.math.abs

/**
 * Pure Kotlin accessibility policy and Bluetooth controller mapping (Slice B8).
 * Physical exit is an immutable invariant and cannot be disabled by any setting.
 */
object AccessibilityAndController {
    data class AccessibilityConfig(
        val seatedMode: Boolean = true,
        val highContrast: Boolean = false,
        val textScalePct: Int = 100,
        val leftHanded: Boolean = false,
        val reducedMotion: Boolean = false,
        val dwellEnabled: Boolean = false,
    ) {
        val textScale: Float get() = (textScalePct.coerceIn(100, 150)) / 100f
        val physicalExitAlwaysAvailable: Boolean get() = true

        fun tabPanelYawOffsetDeg(): Float = if (leftHanded) -29f else 29f
        fun minimapYawOffsetDeg(): Float = if (leftHanded) 24f else -24f
        fun easeFactor(defaultEase: Float): Float = if (reducedMotion) 1f else defaultEase
    }

    enum class ControllerPreset(val label: String) {
        STANDARD("Standard"),
        ONE_HANDED("One-Handed"),
        GAMEPAD_PRO("Gamepad Pro"),
    }

    enum class ControllerAction {
        NONE,
        SELECT,
        BACK_OR_EXIT,
        HOME,
        TOGGLE_MINIMAP,
        TOGGLE_KEYBOARD,
        SUMMON_FOCUSED,
        FOCUS_PREV,
        FOCUS_NEXT,
        DPAD_LEFT,
        DPAD_RIGHT,
        DPAD_UP,
        DPAD_DOWN,
        FORWARD_TO_APP,
        SCREENSHOT,
        RECENTER,
    }

    fun presetFromOrdinal(ordinal: Int): ControllerPreset =
        ControllerPreset.entries.getOrElse(ordinal.coerceIn(0, ControllerPreset.entries.lastIndex)) { ControllerPreset.STANDARD }

    fun nextPreset(current: ControllerPreset): ControllerPreset =
        ControllerPreset.entries[(current.ordinal + 1) % ControllerPreset.entries.size]

    fun mapKey(
        keyCode: Int,
        isCtrlPressed: Boolean = false,
        isGamepad: Boolean = false,
        stereo: Boolean = true,
        preset: ControllerPreset = ControllerPreset.STANDARD,
    ): ControllerAction {
        if (isCtrlPressed) {
            when (keyCode) {
                KeyEvent.KEYCODE_K -> return ControllerAction.TOGGLE_KEYBOARD
                KeyEvent.KEYCODE_M -> return ControllerAction.TOGGLE_MINIMAP
                KeyEvent.KEYCODE_R -> return ControllerAction.RECENTER
                KeyEvent.KEYCODE_S -> return ControllerAction.SCREENSHOT
            }
        }
        return when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> if (stereo) ControllerAction.SELECT else ControllerAction.NONE
            KeyEvent.KEYCODE_VOLUME_DOWN -> if (stereo) ControllerAction.HOME else ControllerAction.NONE
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_HEADSETHOOK -> ControllerAction.SELECT
            KeyEvent.KEYCODE_BUTTON_B -> ControllerAction.BACK_OR_EXIT
            KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_BUTTON_Y ->
                if (preset == ControllerPreset.GAMEPAD_PRO && keyCode == KeyEvent.KEYCODE_BUTTON_Y) ControllerAction.RECENTER
                else ControllerAction.HOME
            KeyEvent.KEYCODE_BUTTON_X ->
                if (preset == ControllerPreset.ONE_HANDED) ControllerAction.SUMMON_FOCUSED
                else ControllerAction.TOGGLE_MINIMAP
            KeyEvent.KEYCODE_BUTTON_L1 ->
                if (preset == ControllerPreset.ONE_HANDED) ControllerAction.HOME
                else ControllerAction.FOCUS_PREV
            KeyEvent.KEYCODE_BUTTON_R1 ->
                if (preset == ControllerPreset.GAMEPAD_PRO) ControllerAction.SCREENSHOT
                else ControllerAction.FOCUS_NEXT
            KeyEvent.KEYCODE_BUTTON_L2 -> ControllerAction.SUMMON_FOCUSED
            KeyEvent.KEYCODE_BUTTON_R2 -> ControllerAction.TOGGLE_KEYBOARD
            KeyEvent.KEYCODE_DPAD_LEFT -> if (isGamepad) ControllerAction.DPAD_LEFT else ControllerAction.FORWARD_TO_APP
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (isGamepad) ControllerAction.DPAD_RIGHT else ControllerAction.FORWARD_TO_APP
            KeyEvent.KEYCODE_DPAD_UP -> if (isGamepad) ControllerAction.DPAD_UP else ControllerAction.FORWARD_TO_APP
            KeyEvent.KEYCODE_DPAD_DOWN -> if (isGamepad) ControllerAction.DPAD_DOWN else ControllerAction.FORWARD_TO_APP
            KeyEvent.KEYCODE_BACK -> ControllerAction.NONE
            else -> if (isGamepad) ControllerAction.NONE else ControllerAction.FORWARD_TO_APP
        }
    }

    fun applyDeadzone(axisValue: Float, deadzone: Float = 0.2f): Float =
        if (!axisValue.isFinite() || abs(axisValue) < deadzone) 0f else axisValue

    fun nextTextScalePct(current: Int): Int = when {
        current < 125 -> 125
        current < 150 -> 150
        else -> 100
    }
}
