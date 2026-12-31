package dev.kurucan.vision

/**
 * User-selectable performance profiles (Wave A+ review gate):
 * Eco / Balanced / Performance / Cinema / Connect.
 *
 * Safety invariant: the adaptive [ThermalController.Rung] ALWAYS caps/overrides the selected
 * profile so Performance can never weaken thermal protection.
 */
object PerformanceProfile {
    enum class Preset(
        val label: String,
        val maxRenderScale: Float,
        val maxPassthroughW: Int,
        val maxPassthroughH: Int,
        val minHandIntervalMs: Long,
        val allowTwoHands: Boolean,
        val allowEnvEffects: Boolean,
        val targetWindowFps: Float,
    ) {
        ECO("Eco", 0.80f, 480, 360, 90L, false, false, 20f),
        BALANCED("Balanced", 1.0f, 640, 480, 55L, false, true, 30f),
        PERFORMANCE("Performance", 1.20f, 960, 720, 35L, true, true, 30f),
        CINEMA("Cinema", 1.05f, 480, 360, 80L, false, false, 30f),
        CONNECT("Connect", 1.0f, 480, 360, 90L, false, false, 60f),
    }

    data class EffectiveSettings(
        val profile: Preset,
        val thermalRung: ThermalController.Rung,
        val renderScale: Float,
        val passthroughW: Int,
        val passthroughH: Int,
        val handActiveMs: Long,
        val allowTwoHands: Boolean,
        val envEffectsReduced: Boolean,
        val windowFps: Float,
        val thermalOverrideActive: Boolean,
    )

    /** Resolves effective settings where [rung] always wins on stricter limits. */
    fun resolve(profile: Preset, rung: ThermalController.Rung): EffectiveSettings {
        val effScale = minOf(profile.maxRenderScale, rung.renderScale)
        val effW = minOf(profile.maxPassthroughW, rung.passthroughW)
        val effH = minOf(profile.maxPassthroughH, rung.passthroughH)
        val effHandMs = maxOf(profile.minHandIntervalMs, rung.handActiveMs)
        val effTwoHands = profile.allowTwoHands && !rung.envEffectsReduced
        val effReducedEnv = !profile.allowEnvEffects || rung.envEffectsReduced
        val effFps = if (rung.windowFps <= 0f) 0f else minOf(profile.targetWindowFps, rung.windowFps)
        val overridden = effScale < profile.maxRenderScale ||
            effW < profile.maxPassthroughW ||
            effHandMs > profile.minHandIntervalMs ||
            effTwoHands != profile.allowTwoHands ||
            effFps < profile.targetWindowFps
        return EffectiveSettings(
            profile = profile,
            thermalRung = rung,
            renderScale = effScale,
            passthroughW = effW,
            passthroughH = effH,
            handActiveMs = effHandMs,
            allowTwoHands = effTwoHands,
            envEffectsReduced = effReducedEnv,
            windowFps = effFps,
            thermalOverrideActive = overridden,
        )
    }

    fun fromOrdinal(ordinal: Int): Preset =
        Preset.entries.getOrElse(ordinal.coerceIn(0, Preset.entries.lastIndex)) { Preset.BALANCED }

    fun next(current: Preset): Preset =
        Preset.entries[(current.ordinal + 1) % Preset.entries.size]
}
