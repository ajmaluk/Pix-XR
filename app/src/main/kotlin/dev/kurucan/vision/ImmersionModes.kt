package dev.kurucan.vision

/**
 * Wave C immersion modes: standard workspace, cinema, gaming focus, and media format hints
 * (SBS / 180 / 360 playback metadata for future/external player windows).
 */
object ImmersionModes {
    enum class Mode(
        val label: String,
        val envDim: Float,
        val hideChrome: Boolean,
        val pauseSecondaryWindows: Boolean,
        val targetProfile: PerformanceProfile.Preset,
        val notes: String,
    ) {
        STANDARD("Standard", 0f, false, false, PerformanceProfile.Preset.BALANCED, "Normal MR/VR workspace."),
        CINEMA("Cinema", 1f, false, true, PerformanceProfile.Preset.CINEMA, "Dimmed surroundings, giant screen, secondary windows paused."),
        GAMING_FOCUS("Gaming Focus", 0.85f, true, true, PerformanceProfile.Preset.PERFORMANCE, "Hides non-essential chrome and pauses background windows (thermal capped)."),
        MEDIA_SBS("Media SBS", 1f, true, true, PerformanceProfile.Preset.CINEMA, "Side-by-side stereo video viewing preset."),
        MEDIA_180("Media 180°", 1f, true, true, PerformanceProfile.Preset.CINEMA, "180-degree immersive video preset (projection hook)."),
        MEDIA_360("Media 360°", 1f, true, true, PerformanceProfile.Preset.CINEMA, "360-degree equirect video preset (projection hook)."),
    }

    fun nextMode(current: Mode): Mode =
        Mode.entries[(current.ordinal + 1) % Mode.entries.size]
}
