package dev.kurucan.vision

import kotlin.math.PI
import kotlin.math.tan

/**
 * Vision Pro-style primary window bar model: close, grab pill, and more (...) only.
 * Sizes the bar in angular degrees at the viewer's eye so it stays comfortable across 0.6-12 m.
 */
object WindowBar {
    enum class State {
        IDLE,
        HOVER,
        ARMED,
        DRAGGING,
        PINNED,
    }

    data class Layout(
        val barY: Float,
        val pillWidth: Float,
        val pillHeight: Float,
        val pillHitPad: Float,
        val buttonSize: Float,
        val closeX: Float,
        val moreX: Float,
        val angularWidthDeg: Float,
    )

    const val PILL_MIN_DEG = 6f
    const val PILL_MAX_DEG = 12f
    const val PILL_WINDOW_FRACTION = 0.25f
    const val PILL_HEIGHT_DEG = 1.6f
    const val MIN_BUTTON_M = 0.095f
    const val MAX_BUTTON_M = 0.16f

    /** Computes bar geometry in panel-local meters for a window of [windowWidthM] x [windowHeightM] at [distanceM]. */
    fun computeLayout(windowWidthM: Float, windowHeightM: Float, distanceM: Float, panelScale: Float = 1f): Layout {
        val safeDist = distanceM.coerceIn(0.6f, 12f)
        val safeScale = panelScale.coerceAtLeast(0.2f)
        val minW = metersForAngle(safeDist, PILL_MIN_DEG) / safeScale
        val maxW = metersForAngle(safeDist, PILL_MAX_DEG) / safeScale
        val rawPillW = windowWidthM * PILL_WINDOW_FRACTION
        val pillW = rawPillW.coerceIn(minW, maxW)
        val pillH = (metersForAngle(safeDist, PILL_HEIGHT_DEG) / safeScale).coerceIn(0.044f, 0.095f)
        val buttonSize = (pillH * 2.0f).coerceIn(MIN_BUTTON_M, MAX_BUTTON_M)
        val gap = (buttonSize * 0.65f).coerceAtLeast(0.06f)
        val offset = pillW / 2f + gap + buttonSize / 2f
        val barY = -windowHeightM / 2f - maxOf(0.11f, pillH * 1.9f)
        val angDeg = angleDegForMeters(safeDist, pillW * safeScale)
        return Layout(
            barY = barY,
            pillWidth = pillW,
            pillHeight = pillH,
            pillHitPad = maxOf(0.085f, pillH * 1.15f),
            buttonSize = buttonSize,
            closeX = -offset,
            moreX = offset,
            angularWidthDeg = angDeg,
        )
    }

    /** Pill color RGBA reflecting interaction state. */
    fun pillColor(state: State, highContrast: Boolean = false): FloatArray = when (state) {
        State.IDLE -> if (highContrast) floatArrayOf(1f, 1f, 1f, 0.92f) else floatArrayOf(1f, 1f, 1f, 0.68f)
        State.HOVER -> floatArrayOf(1f, 1f, 1f, 0.95f)
        State.ARMED -> floatArrayOf(0.45f, 0.80f, 1f, 1.0f)
        State.DRAGGING -> floatArrayOf(0.32f, 0.88f, 0.56f, 1.0f)
        State.PINNED -> floatArrayOf(1.0f, 0.76f, 0.25f, 0.98f)
    }

    /** Computes current visual state of the grab pill. */
    fun resolveState(pinned: Boolean, dragging: Boolean, armed: Boolean, hovered: Boolean): State = when {
        dragging -> State.DRAGGING
        armed -> State.ARMED
        pinned -> State.PINNED
        hovered -> State.HOVER
        else -> State.IDLE
    }

    fun metersForAngle(distanceM: Float, angleDeg: Float): Float =
        (2.0 * distanceM * tan(angleDeg * PI / 360.0)).toFloat()

    fun angleDegForMeters(distanceM: Float, widthM: Float): Float =
        (2.0 * kotlin.math.atan2(widthM / 2.0, distanceM.toDouble()) * 180.0 / PI).toFloat()
}
