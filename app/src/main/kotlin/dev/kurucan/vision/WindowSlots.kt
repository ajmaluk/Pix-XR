package dev.kurucan.vision

/**
 * Explicit window slot model (main / left / right) and default display sizing rules
 * from Wave A+ review gate (main landscape start = 960x600 for crisp balance & lower heat).
 */
object WindowSlots {
    enum class Slot(val yawOffsetDeg: Float, val distanceM: Float) {
        MAIN(0f, 2.0f),
        LEFT(38f, 2.1f),
        RIGHT(-38f, 2.1f),
    }

    const val MAIN_START_W = 960
    const val MAIN_START_H = 600

    fun slotYawOffset(slot: Slot): Float = slot.yawOffsetDeg

    /** Picks the first unoccupied slot in order MAIN -> LEFT -> RIGHT. */
    fun pickFreeSlot(occupied: Set<Slot>): Slot =
        Slot.entries.firstOrNull { it !in occupied } ?: Slot.MAIN

    /** Default initial virtual display size for a new window. */
    fun initialSize(landscape: Boolean): Pair<Int, Int> =
        if (landscape) MAIN_START_W to MAIN_START_H else MAIN_START_H to MAIN_START_W
}
