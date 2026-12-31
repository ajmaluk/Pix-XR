package dev.kurucan.vision

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Top-down radar projection mapping world window positions around the user onto a compact panel.
 * Pure Kotlin for JVM unit testing.
 */
object WindowMinimap {
    const val MAX_RANGE_M = 8.0f
    const val MAP_RADIUS_M = 0.24f

    data class WindowEntry(
        val id: String,
        val label: String,
        val worldX: Float,
        val worldZ: Float,
        val focused: Boolean,
        val hidden: Boolean,
        val pinned: Boolean,
    )

    data class Blip(
        val entry: WindowEntry,
        val localX: Float,
        val localY: Float,
        val distanceM: Float,
        val clamped: Boolean,
    )

    /**
     * Projects world positions into head-relative minimap coordinates (up = forward, right = right).
     * Positive [headYawDeg] is turning left in this codebase (matching [Panel.direction]).
     */
    fun project(
        eyeX: Float,
        eyeZ: Float,
        headYawDeg: Float,
        entries: List<WindowEntry>,
        maxRangeM: Float = MAX_RANGE_M,
        mapRadius: Float = MAP_RADIUS_M,
    ): List<Blip> {
        val rad = headYawDeg * PI / 180.0
        val c = cos(rad).toFloat()
        val s = sin(rad).toFloat()
        return entries.map { e ->
            val dx = e.worldX - eyeX
            val dz = e.worldZ - eyeZ
            val dist = hypot(dx, dz)
            // Inverse yaw rotation: world -> head-local (forward = -Z, right = +X).
            val rx = dx * c - dz * s
            val fz = dx * s + dz * c // negative means in front of viewer
            val localRight = rx
            val localFwd = -fz
            val scaled = (dist / maxRangeM).coerceAtMost(1f)
            val norm = if (dist > 1e-4f) scaled / dist else 0f
            Blip(
                entry = e,
                localX = localRight * norm * mapRadius,
                localY = localFwd * norm * mapRadius,
                distanceM = dist,
                clamped = dist > maxRangeM,
            )
        }
    }
}
