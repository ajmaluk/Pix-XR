package dev.kurucan.vision

import java.util.Locale

/**
 * Wave C local-only HUD widgets: session clock, battery/thermal summary, and quick-launch matching
 * for installed Files / Gallery / Browser apps (without requiring INTERNET permission in Pix).
 */
object HudWidgets {
    fun formatSessionElapsed(elapsedMs: Long): String {
        val sec = (elapsedMs / 1000L).coerceAtLeast(0L)
        val m = sec / 60L
        val s = sec % 60L
        return String.format(Locale.US, "%02d:%02d", m, s)
    }

    fun formatStatusSummary(
        timeText: String,
        sessionMs: Long,
        batteryPct: Int,
        batteryTempC: Float,
        passthrough: PassthroughState.State,
        tracking: TrackingRecovery.State,
        guardian: ExperimentalGuardian.AlertLevel,
    ): String {
        val batt = if (batteryPct >= 0) "$batteryPct%" else "UNAVAIL"
        val temp = if (batteryTempC > 0f) "${batteryTempC.toInt()}°C" else "UNAVAIL"
        val base = "$timeText · ${formatSessionElapsed(sessionMs)} · $batt · $temp · ${passthrough.label}"
        return when {
            guardian == ExperimentalGuardian.AlertLevel.OUTSIDE || guardian == ExperimentalGuardian.AlertLevel.NEAR_EDGE ->
                "$base · ${guardian.label}"
            tracking.freezeWindows -> "$base · ${tracking.label}"
            else -> base
        }
    }

    /** Matches common installed Files / Gallery / Browser apps by label keywords. */
    fun findQuickApp(apps: List<AppEntry>, kind: QuickKind): AppEntry? {
        val keys = when (kind) {
            QuickKind.FILES -> listOf("my files", "files", "file manager", "explorer")
            QuickKind.GALLERY -> listOf("gallery", "photos", "album")
            QuickKind.BROWSER -> listOf("chrome", "internet", "browser", "firefox", "brave", "edge")
        }
        return keys.firstNotNullOfOrNull { key ->
            apps.firstOrNull { it.label.lowercase(Locale.US).contains(key) }
        }
    }

    enum class QuickKind(val label: String) {
        FILES("Files"),
        GALLERY("Gallery"),
        BROWSER("Browser"),
    }
}
