package dev.kurucan.vision

import android.content.Context
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/** The app's own preferences; system settings are never touched. */
class Prefs(context: Context) {
    private val store = context.applicationContext.getSharedPreferences("vision", Context.MODE_PRIVATE)

    var stereo by bool("stereo", true)
    var dwell by bool("dwell", false)
    var hands by bool("hands", false)
    /** Scan the room on entry (default OFF to reduce sustained A54 CPU/GPU heat; enable in P9 Optics). */
    var room by bool("room", false)
    /** On: the pointer follows the hand. Off: the gazed point is selected and the hand only clicks. */
    var handPointer by bool("handPointer", true)
    var environment by int("environment", 0, 0..3)
    /** Small menu that opens when the palm faces the user. */
    var wristMenu by bool("wristMenu", true)
    /** When on, a flat (undistorted) demo video is recorded during the VR session. */
    var demo by bool("demo", false)
    /** Optional debug HUD overlay showing FPS, thermal status, battery, tracking and windows. */
    var diagnostics by bool("diagnostics", false)
    /** Serialized room window layouts (WorkspaceStore). */
    var workspacesData: String
        get() = store.getString("workspacesData", "") ?: ""
        set(value) = store.edit().putString("workspacesData", value).apply()
    /** Virtual environment blended into the real world (0 Lake, 1 Moon, 2 Dunes). */
    var blendKind by int("blendKind", 0, 0..2)
    var ipdMm by int("ipd", 63, 54..74)
    /** Screen-to-lens distance; smaller value = wider view. */
    var lensMm by int("lens", 42, 32..60)
    var distortion by int("distortion", 100, 0..160)
    /** Accessibility & comfort defaults (physical exit is always available). */
    var seatedMode by bool("seatedMode", true)
    var highContrast by bool("highContrast", false)
    var textScalePct by int("textScalePct", 100, 100..150)
    var leftHanded by bool("leftHanded", false)
    var reducedMotion by bool("reducedMotion", false)
    /** Wave A+ / C settings: performance profile (thermal ladder always overrides), calibration grid, hand skeleton, guardian. */
    var perfProfileOrdinal by int("perfProfileOrdinal", PerformanceProfile.Preset.BALANCED.ordinal, 0..PerformanceProfile.Preset.entries.lastIndex)
    var calibrationGrid by bool("calibrationGrid", false)
    var articulatedHand by bool("articulatedHand", true)
    var guardianEnabled by bool("guardianEnabled", false)
    var mainSlot960x600 by bool("mainSlot960x600", true)
    var bridgePaired by bool("bridgePaired", false)
    var cameraRequested by bool("cameraRequested", false)
    var notifRequested by bool("notifRequested", false)
    /** Developer tools gate: keeps cyan calibration grid & diagnostics HUD strictly hidden unless opted in. */
    var devTools by bool("devTools", false)
    /** Once setup finishes (or user starts VR), skip straight to the clean 1-screen Ready hub on launch. */
    var setupComplete by bool("setupComplete", false)
    /** Opt-in ARCore automatic depth occlusion (only activates on devices supporting DepthMode.AUTOMATIC). */
    var depthOcclusion by bool("depthOcclusion", false)
    /** Serialized local persistent room anchors (SpatialAnchorStore, zero cloud/network). */
    var anchorsData: String
        get() = store.getString("anchorsData", "") ?: ""
        set(value) = store.edit().putString("anchorsData", value).apply()
    /** Remappable controller preset (0 Standard, 1 One-Handed, 2 Gamepad Pro). */
    var controllerPresetOrdinal by int("controllerPresetOrdinal", 0, 0..AccessibilityAndController.ControllerPreset.entries.lastIndex)

    private fun bool(key: String, default: Boolean) = object : ReadWriteProperty<Prefs, Boolean> {
        override fun getValue(thisRef: Prefs, property: KProperty<*>) = store.getBoolean(key, default)
        override fun setValue(thisRef: Prefs, property: KProperty<*>, value: Boolean) =
            store.edit().putBoolean(key, value).apply()
    }

    private fun int(key: String, default: Int, range: IntRange) = object : ReadWriteProperty<Prefs, Int> {
        override fun getValue(thisRef: Prefs, property: KProperty<*>) = store.getInt(key, default).coerceIn(range)
        override fun setValue(thisRef: Prefs, property: KProperty<*>, value: Int) =
            store.edit().putInt(key, value.coerceIn(range)).apply()
    }
}
