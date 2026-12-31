package dev.kurucan.vision

/**
 * Pure-Kotlin offline EN + Malayalam command router & future mic-provider interface.
 * Deliberately adds ZERO RECORD_AUDIO permission to the APK; users invoke commands directly
 * from the VR Command Palette today, and a future opt-in offline speech engine plugs straight
 * into [VoiceInputProvider] without changing routing logic.
 */
object VoiceCommandRouter {
    interface VoiceInputProvider {
        val available: Boolean
        fun startListening(onTranscript: (String) -> Unit)
        fun stopListening()
    }

    sealed class Command {
        data object Home : Command()
        data object CloseFocused : Command()
        data object Recenter : Command()
        data object Screenshot : Command()
        data object ToggleCinema : Command()
        data object ToggleMinimap : Command()
        data object ToggleKeyboard : Command()
        data object Summon : Command()
        data object OpenBrowser : Command()
        data object OpenFiles : Command()
        data object Unknown : Command()
    }

    data class QuickChip(val label: String, val lang: String, val phrase: String)

    val QUICK_CHIPS = listOf(
        QuickChip("Home", "EN", "home"),
        QuickChip("Recenter", "EN", "recenter"),
        QuickChip("Cinema", "EN", "cinema mode"),
        QuickChip("Shot", "EN", "screenshot"),
        QuickChip("Keys", "EN", "keyboard"),
        QuickChip("Map", "EN", "minimap"),
        QuickChip("Summon", "EN", "summon"),
        QuickChip("ക്രോം", "ML", "ക്രോം തുറക്കുക"),
        QuickChip("സിനിമ", "ML", "സിനിമ"),
        QuickChip("കീബോർഡ്", "ML", "കീബോർഡ്"),
        QuickChip("റീസെന്റർ", "ML", "റീസെന്റർ"),
        QuickChip("അടക്കുക", "ML", "അടക്കുക"),
    )

    fun route(raw: String): Command {
        val t = raw.trim().lowercase()
        if (t.isEmpty()) return Command.Unknown
        return when {
            matchesAny(t, "screenshot", "capture", "screen shot", "സ്ക്രീൻഷോട്ട്", "ഫോട്ടോ") -> Command.Screenshot
            matchesAny(t, "recenter", "reset view", "center", "റീസെന്റർ", "മധ്യത്തിൽ") -> Command.Recenter
            matchesAny(t, "cinema", "theater", "movie mode", "സിനിമ") -> Command.ToggleCinema
            matchesAny(t, "keyboard", "keys", "type", "കീബോർഡ്") -> Command.ToggleKeyboard
            matchesAny(t, "minimap", "map", "മാപ്പ്") -> Command.ToggleMinimap
            matchesAny(t, "summon", "bring here", "pull window", "വിളിക്കുക") -> Command.Summon
            matchesAny(t, "chrome", "browser", "web", "ക്രോം", "ബ്രൗസർ") -> Command.OpenBrowser
            matchesAny(t, "files", "gallery", "photos", "ഫയലുകൾ", "ഗാലറി") -> Command.OpenFiles
            matchesAny(t, "close", "dismiss", "shut", "അടക്കുക", "ക്ലോസ്") -> Command.CloseFocused
            matchesAny(t, "home", "launcher", "apps", "ഹോം", "ആപ്പുകൾ") -> Command.Home
            else -> Command.Unknown
        }
    }

    private fun matchesAny(text: String, vararg keywords: String): Boolean =
        keywords.any { it in text }
}
