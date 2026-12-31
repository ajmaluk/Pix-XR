package dev.kurucan.vision

import kotlin.math.hypot

/**
 * EXPERIMENTAL Guardian play-area boundary (Wave C).
 * NOT a certified safety system. Seated users remain responsible for their physical surroundings.
 */
object ExperimentalGuardian {
    const val DISCLAIMER = "EXPERIMENTAL boundary — NOT a safety system"
    const val SEATED_RADIUS_M = 0.85f
    const val STANDING_RADIUS_M = 1.50f
    const val WARN_FRACTION = 0.72f

    enum class AlertLevel(val label: String) {
        OFF(""),
        SAFE(""),
        NEAR_EDGE("EXPERIMENTAL: Near boundary — NOT a safety system"),
        OUTSIDE("EXPERIMENTAL: Outside play area — look around carefully"),
    }

    data class Status(
        val level: AlertLevel,
        val distanceFromOriginM: Float,
        val radiusM: Float,
        val overlayAlpha: Float,
    )

    fun evaluate(
        enabled: Boolean,
        originX: Float,
        originZ: Float,
        headX: Float,
        headZ: Float,
        seatedMode: Boolean,
    ): Status {
        val radius = if (seatedMode) SEATED_RADIUS_M else STANDING_RADIUS_M
        if (!enabled) return Status(AlertLevel.OFF, 0f, radius, 0f)
        val dist = hypot(headX - originX, headZ - originZ)
        val frac = dist / radius
        return when {
            frac >= 1.0f -> Status(AlertLevel.OUTSIDE, dist, radius, 0.95f)
            frac >= WARN_FRACTION -> {
                val alpha = ((frac - WARN_FRACTION) / (1f - WARN_FRACTION)).coerceIn(0f, 1f) * 0.8f
                Status(AlertLevel.NEAR_EDGE, dist, radius, alpha)
            }
            else -> Status(AlertLevel.SAFE, dist, radius, 0f)
        }
    }
}
