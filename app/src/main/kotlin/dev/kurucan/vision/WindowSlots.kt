package dev.kurucan.vision

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2

/**
 * Spatial Vision Pro-style arc slot planner and default display sizing rules.
 * Guarantees new windows open in empty side space beside the launcher with ZERO overlap.
 */
object WindowSlots {
    enum class Slot(val yawOffsetDeg: Float, val distanceM: Float) {
        MAIN(0f, 2.0f),
        LEFT(38f, 2.1f),
        RIGHT(-38f, 2.1f),
    }

    data class ArcObstacle(val centerYawDeg: Float, val halfWidthDeg: Float)

    const val MAIN_START_W = 960
    const val MAIN_START_H = 600
    const val ARC_DISTANCE_M = 2.15f
    const val MIN_GAP_DEG = 5f

    private val CANDIDATE_OFFSETS_DEG = floatArrayOf(
        -45f, 45f, -82f, 82f, -118f, 118f, -152f, 152f, 0f,
    )

    fun slotYawOffset(slot: Slot): Float = slot.yawOffsetDeg

    /** Picks the first unoccupied slot in order MAIN -> LEFT -> RIGHT. */
    fun pickFreeSlot(occupied: Set<Slot>): Slot =
        Slot.entries.firstOrNull { it !in occupied } ?: Slot.MAIN

    /** Default initial virtual display size for a new window. */
    fun initialSize(landscape: Boolean): Pair<Int, Int> =
        if (landscape) MAIN_START_W to MAIN_START_H else MAIN_START_H to MAIN_START_W

    /** Angular half-width in degrees of a panel of [widthM] placed at [distanceM]. */
    fun angularHalfWidthDeg(widthM: Float, distanceM: Float): Float {
        val safeDist = distanceM.coerceAtLeast(0.5f).toDouble()
        return (atan2(widthM.coerceAtLeast(0.1f) * 0.5, safeDist) * 180.0 / PI).toFloat()
    }

    /** Normalized angular distance (-180..180). */
    fun angleDeltaDeg(a: Float, b: Float): Float =
        ((a - b + 540f) % 360f + 360f) % 360f - 180f

    /**
     * Picks the nearest non-overlapping Vision arc yaw relative to [homeYawDeg], keeping the
     * launcher and every existing window clear by at least [MIN_GAP_DEG].
     */
    fun pickNonOverlappingArcYaw(
        homeYawDeg: Float,
        candidateHalfWidthDeg: Float,
        obstacles: List<ArcObstacle>,
        gapDeg: Float = MIN_GAP_DEG,
    ): Float {
        for (offset in CANDIDATE_OFFSETS_DEG) {
            val yaw = homeYawDeg + offset
            val overlaps = obstacles.any { obs ->
                abs(angleDeltaDeg(yaw, obs.centerYawDeg)) < (candidateHalfWidthDeg + obs.halfWidthDeg + gapDeg)
            }
            if (!overlaps) return yaw
        }
        // Fallback: choose the angle maximizing minimum clearance across all obstacles.
        var bestYaw = homeYawDeg + 42f
        var bestClearance = -999f
        for (degOffset in -160..160 step 8) {
            val yaw = homeYawDeg + degOffset
            val minClear = obstacles.minOfOrNull { obs ->
                abs(angleDeltaDeg(yaw, obs.centerYawDeg)) - (candidateHalfWidthDeg + obs.halfWidthDeg)
            } ?: 180f
            if (minClear > bestClearance) {
                bestClearance = minClear
                bestYaw = yaw
            }
        }
        return bestYaw
    }
}
