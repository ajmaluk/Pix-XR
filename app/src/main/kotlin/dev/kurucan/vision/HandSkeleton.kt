package dev.kurucan.vision

/**
 * Full 21-landmark articulated hand skeleton topology matching MediaPipe HandLandmarker output.
 * Rendered in 3D when thermal headroom permits; degrades cleanly to 5 fingertip dots under heat.
 */
object HandSkeleton {
    const val LANDMARK_COUNT = 21

    /** Bone endpoint pairs (indexA, indexB) covering wrist, palm arch, and all 5 digits. */
    val BONES: List<Pair<Int, Int>> = listOf(
        // Thumb
        0 to 1, 1 to 2, 2 to 3, 3 to 4,
        // Index
        0 to 5, 5 to 6, 6 to 7, 7 to 8,
        // Middle
        0 to 9, 9 to 10, 10 to 11, 11 to 12,
        // Ring
        0 to 13, 13 to 14, 14 to 15, 15 to 16,
        // Pinky
        0 to 17, 17 to 18, 18 to 19, 19 to 20,
        // Palm bridge
        5 to 9, 9 to 13, 13 to 17,
    )

    val TIPS = intArrayOf(4, 8, 12, 16, 20)

    fun hasValidLandmarks(jointsXY: FloatArray?): Boolean =
        jointsXY != null && jointsXY.size >= LANDMARK_COUNT * 2
}
