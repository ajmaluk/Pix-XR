package dev.kurucan.vision

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.round
import kotlin.math.sin

/**
 * Pure Kotlin window drag controller:
 * - Gain 1.0 linear distance mapping across 0.6-12.0 m
 * - Axis locks: FREE, HORIZONTAL, VERTICAL, DEPTH
 * - Vertical snap (eye-level pitch = 0 deg within threshold)
 * - Angle snap: OFF, 15, 45, 90 degrees
 * - Tilt lock (keeps pitch = 0 deg upright when enabled)
 * - Faces user while dragging, then commits as world-locked pose on release
 * - Safe-cancel restores exact pre-drag pose
 */
class GrabController {
    enum class AxisLock {
        FREE,
        HORIZONTAL,
        VERTICAL,
        DEPTH,
    }

    enum class AngleSnap(val stepDeg: Float) {
        OFF(0f),
        DEG_15(15f),
        DEG_45(45f),
        DEG_90(90f),
    }

    data class Pose(
        val x: Float,
        val y: Float,
        val z: Float,
        val yawDeg: Float,
        val pitchDeg: Float,
        val distanceM: Float,
        val scale: Float,
        val worldLocked: Boolean = true,
    )

    data class DragResult(
        val pose: Pose,
        val snappedVertical: Boolean,
        val snappedAngle: Boolean,
    )

    private var initial: Pose? = null
    private var yawOffset = 0f
    private var pitchOffset = 0f
    private var startDepth = 0f
    var active = false
        private set

    fun begin(
        initialPose: Pose,
        rayYawDeg: Float,
        rayPitchDeg: Float,
        windowYawFromEyeDeg: Float,
        windowPitchFromEyeDeg: Float,
        handDepthM: Float,
    ) {
        initial = initialPose
        yawOffset = wrapAngle(windowYawFromEyeDeg - rayYawDeg)
        pitchOffset = windowPitchFromEyeDeg - rayPitchDeg
        startDepth = handDepthM
        active = true
    }

    /**
     * Updates dragged pose using linear gain 1.0. While dragging, faces the viewer cleanly.
     */
    fun update(
        eyeX: Float,
        eyeY: Float,
        eyeZ: Float,
        rayYawDeg: Float,
        rayPitchDeg: Float,
        handDepthM: Float,
        hasHandDepth: Boolean,
        axisLock: AxisLock,
        angleSnap: AngleSnap,
        tiltLock: Boolean,
        verticalSnap: Boolean = true,
    ): DragResult? {
        val base = initial ?: return null
        val rawYaw = wrapAngle(rayYawDeg + yawOffset)
        val rawPitch = (rayPitchDeg + pitchOffset).coerceIn(-60f, 60f)

        // Gain 1.0 linear distance scaling (no aggressive cubic curve).
        val ratio = if (hasHandDepth && startDepth > 0.01f && handDepthM > 0.001f) {
            (handDepthM / startDepth) * GAIN
        } else {
            1f
        }
        val rawDistance = (base.distanceM * ratio).coerceIn(MIN_DISTANCE_M, MAX_DISTANCE_M)

        var nextYaw = when (axisLock) {
            AxisLock.VERTICAL, AxisLock.DEPTH -> base.yawDeg
            AxisLock.FREE, AxisLock.HORIZONTAL -> rawYaw
        }
        var nextPitch = when {
            tiltLock -> 0f
            axisLock == AxisLock.HORIZONTAL || axisLock == AxisLock.DEPTH -> base.pitchDeg
            else -> rawPitch
        }
        val nextDistance = when (axisLock) {
            AxisLock.HORIZONTAL, AxisLock.VERTICAL -> base.distanceM
            AxisLock.FREE, AxisLock.DEPTH -> rawDistance
        }

        var snappedVert = false
        if (!tiltLock && verticalSnap && axisLock != AxisLock.HORIZONTAL && axisLock != AxisLock.DEPTH) {
            if (abs(nextPitch) <= VERTICAL_SNAP_DEG) {
                nextPitch = 0f
                snappedVert = true
            }
        }

        var snappedAng = false
        if (angleSnap != AngleSnap.OFF && axisLock != AxisLock.VERTICAL && axisLock != AxisLock.DEPTH) {
            val step = angleSnap.stepDeg
            val snapped = wrapAngle(round(nextYaw / step) * step)
            if (abs(wrapAngle(snapped - nextYaw)) <= step * 0.5f) {
                snappedAng = abs(wrapAngle(snapped - nextYaw)) > 0.001f
                nextYaw = snapped
            }
        }

        val yawRad = nextYaw * PI / 180.0
        val pitchRad = nextPitch * PI / 180.0
        val dx = (-sin(yawRad) * cos(pitchRad)).toFloat()
        val dy = sin(pitchRad).toFloat()
        val dz = (-cos(yawRad) * cos(pitchRad)).toFloat()
        // Face user while dragging (worldLocked = false until commit()).
        val x = eyeX + dx * nextDistance
        val y = if (axisLock == AxisLock.HORIZONTAL) base.y else eyeY + dy * nextDistance
        val z = eyeZ + dz * nextDistance
        val scale = Math.pow((nextDistance / 2.0), 0.85).toFloat()
        return DragResult(
            pose = Pose(x, y, z, nextYaw, nextPitch, nextDistance, scale, worldLocked = false),
            snappedVertical = snappedVert,
            snappedAngle = snappedAng,
        )
    }

    /** Commits the final dragged pose as world-locked. */
    fun commit(current: Pose): Pose {
        initial = null
        active = false
        return current.copy(worldLocked = true)
    }

    /** Safe-cancel: returns the exact pre-drag pose and clears active state. */
    fun cancel(): Pose? {
        val backup = initial
        initial = null
        active = false
        return backup
    }

    companion object {
        const val MIN_DISTANCE_M = 0.6f
        const val MAX_DISTANCE_M = 12.0f
        const val GAIN = 1.0f
        const val VERTICAL_SNAP_DEG = 3.0f

        fun wrapAngle(d: Float): Float = ((d + 540f) % 360f + 360f) % 360f - 180f

        fun nextAxisLock(current: AxisLock): AxisLock {
            val all = AxisLock.entries
            return all[(current.ordinal + 1) % all.size]
        }

        fun nextAngleSnap(current: AngleSnap): AngleSnap {
            val all = AngleSnap.entries
            return all[(current.ordinal + 1) % all.size]
        }
    }
}
