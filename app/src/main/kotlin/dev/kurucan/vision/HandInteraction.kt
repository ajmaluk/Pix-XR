package dev.kurucan.vision

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * Pure Kotlin helpers for B3 hand interactions:
 * - Quest-style 3D hand ray line segment
 * - Direct finger tap hysteresis detector
 * - Two-hand pinch resize controller with safe-cancel restore
 */
object HandInteraction {
    const val DEFAULT_RAY_LENGTH_M = 2.0f
    const val MAX_DIRECT_TAP_DIST_M = 0.85f
    const val TAP_ENTER_OFFSET_M = 0.08f
    const val TAP_EXIT_OFFSET_M = 0.14f
    const val TAP_COOLDOWN_MS = 220L
    const val MIN_TWO_HAND_SPAN = 0.06f
    const val TWO_HAND_DEADZONE = 0.03f

    data class RaySegment(
        val midX: Float,
        val midY: Float,
        val midZ: Float,
        val length: Float,
        val yawDeg: Float,
        val pitchDeg: Float,
    )

    /** Builds a world-space ray segment from slightly below/right of the eye through the target point. */
    fun buildRaySegment(
        eyeX: Float,
        eyeY: Float,
        eyeZ: Float,
        dirX: Float,
        dirY: Float,
        dirZ: Float,
        hitDistM: Float,
        leftHanded: Boolean = false,
    ): RaySegment {
        val len = hitDistM.coerceIn(0.25f, 12f)
        val side = if (leftHanded) -0.14f else 0.14f
        val ox = eyeX + side
        val oy = eyeY - 0.18f
        val oz = eyeZ - 0.12f
        val tx = eyeX + dirX * len
        val ty = eyeY + dirY * len
        val tz = eyeZ + dirZ * len
        val vx = tx - ox
        val vy = ty - oy
        val vz = tz - oz
        val segLen = sqrt(vx * vx + vy * vy + vz * vz).coerceAtLeast(0.05f)
        val nx = vx / segLen
        val ny = vy / segLen
        val nz = vz / segLen
        return RaySegment(
            midX = (ox + tx) * 0.5f,
            midY = (oy + ty) * 0.5f,
            midZ = (oz + tz) * 0.5f,
            length = segLen,
            yawDeg = (atan2(-nx, -nz) * 180.0 / PI).toFloat(),
            pitchDeg = (asin(ny.coerceIn(-1f, 1f)) * 180.0 / PI).toFloat(),
        )
    }

    enum class TapEvent { NONE, DOWN, UP, CANCEL }

    class DirectTapDetector {
        var active = false
            private set
        private var lastUpMs = -TAP_COOLDOWN_MS

        fun update(
            handDepthM: Float,
            panelDistM: Float,
            pinchActive: Boolean,
            nowMs: Long,
        ): TapEvent {
            if (pinchActive) return cancel()
            if (panelDistM <= 0f || panelDistM > MAX_DIRECT_TAP_DIST_M || !handDepthM.isFinite() || handDepthM <= 0f) {
                return cancel()
            }
            val delta = abs(handDepthM - panelDistM)
            return if (!active) {
                if (delta <= TAP_ENTER_OFFSET_M && nowMs - lastUpMs >= TAP_COOLDOWN_MS) {
                    active = true
                    TapEvent.DOWN
                } else {
                    TapEvent.NONE
                }
            } else {
                if (delta >= TAP_EXIT_OFFSET_M) {
                    active = false
                    lastUpMs = nowMs
                    TapEvent.UP
                } else {
                    TapEvent.NONE
                }
            }
        }

        fun cancel(): TapEvent {
            if (!active) return TapEvent.NONE
            active = false
            return TapEvent.CANCEL
        }
    }

    class TwoHandResizeController {
        var active = false
            private set
        private var startSpan = 0f
        private var startW = 0f
        private var startH = 0f
        private var minW = 0.25f
        private var maxW = 3.5f
        private var minH = 0.25f
        private var maxH = 3.5f

        fun begin(
            span: Float,
            initialW: Float,
            initialH: Float,
            minWidthM: Float = 0.4f,
            maxWidthM: Float = 3.5f,
            minHeightM: Float = 0.4f,
            maxHeightM: Float = 3.5f,
        ): Boolean {
            if (!span.isFinite() || span < MIN_TWO_HAND_SPAN) return false
            startSpan = span
            startW = initialW
            startH = initialH
            minW = minWidthM
            maxW = maxWidthM
            minH = minHeightM
            maxH = maxHeightM
            active = true
            return true
        }

        fun update(currentSpan: Float): Pair<Float, Float>? {
            if (!active || !currentSpan.isFinite() || currentSpan < 0.02f) return null
            val rawScale = currentSpan / startSpan
            val scale = if (abs(rawScale - 1f) < TWO_HAND_DEADZONE) 1f else rawScale.coerceIn(0.4f, 3.0f)
            val nw = (startW * scale).coerceIn(minW, maxW)
            val nh = (startH * scale).coerceIn(minH, maxH)
            return nw to nh
        }

        fun commit(currentSpan: Float): Pair<Float, Float>? {
            val out = update(currentSpan)
            active = false
            return out
        }

        /** Safe-cancel: returns original (width, height) before resize began. */
        fun cancel(): Pair<Float, Float>? {
            if (!active) return null
            active = false
            return startW to startH
        }

        companion object {
            fun span(x1: Float, y1: Float, x2: Float, y2: Float): Float = hypot(x2 - x1, y2 - y1)
        }
    }
}
