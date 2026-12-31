package dev.kurucan.vision

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * Pure Kotlin multi-window lifecycle helper: max window cap, bounded close recovery stack,
 * and summon-to-current-head pose computation.
 */
class WindowLifecycle(
    val maxWindows: Int = 3,
    val maxRecovery: Int = 5,
) {
    data class ClosedRecord(
        val component: String,
        val label: String,
        val landscape: Boolean,
        val closedAtMs: Long,
    )

    data class SummonPose(
        val x: Float,
        val y: Float,
        val z: Float,
        val yawDeg: Float,
        val pitchDeg: Float,
        val distanceM: Float,
        val scale: Float,
    )

    private val closedStack = ArrayDeque<ClosedRecord>()

    fun canOpen(openCount: Int): Boolean = openCount < maxWindows

    fun recordClosed(record: ClosedRecord) {
        closedStack.removeAll { it.component == record.component }
        closedStack.addFirst(record)
        while (closedStack.size > maxRecovery) closedStack.removeLast()
    }

    fun popLastClosed(): ClosedRecord? = if (closedStack.isEmpty()) null else closedStack.removeFirst()

    fun peekClosed(): List<ClosedRecord> = closedStack.toList()

    fun clearRecovery() = closedStack.clear()

    /** Computes a comfortable summon pose directly in front of the current head position/orientation. */
    fun computeSummonPose(
        eyeX: Float,
        eyeY: Float,
        eyeZ: Float,
        headYawDeg: Float,
        headPitchDeg: Float = 0f,
        distanceM: Float = DEFAULT_SUMMON_DIST_M,
    ): SummonPose {
        val d = distanceM.coerceIn(0.8f, 3.5f)
        val pitch = headPitchDeg.coerceIn(-25f, 25f)
        val yawRad = headYawDeg * PI / 180.0
        val pitchRad = pitch * PI / 180.0
        val dx = (-sin(yawRad) * cos(pitchRad)).toFloat()
        val dy = sin(pitchRad).toFloat()
        val dz = (-cos(yawRad) * cos(pitchRad)).toFloat()
        return SummonPose(
            x = eyeX + dx * d,
            y = eyeY + dy * d,
            z = eyeZ + dz * d,
            yawDeg = headYawDeg,
            pitchDeg = pitch,
            distanceM = d,
            scale = (d / 2f).pow(0.85f),
        )
    }

    companion object {
        const val DEFAULT_SUMMON_DIST_M = 1.85f
    }
}
