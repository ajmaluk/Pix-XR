package dev.kurucan.vision

import android.view.KeyEvent

/**
 * Browser window recognition & ergonomic toolbar presets (Back, Forward, Reload, Home, aspect presets).
 */
object BrowserPolish {
    data class SizePreset(val label: String, val widthPx: Int, val heightPx: Int)

    private val BROWSER_HINTS = listOf(
        "chrome", "firefox", "brave", "emmx", "edge", "sbrowser",
        "opera", "duckduckgo", "vivaldi", "browser", "kiwibrowser", "cromite",
    )

    val SIZE_PRESETS = listOf(
        SizePreset("Wide", 1280, 720),
        SizePreset("Desk", 960, 600),
        SizePreset("Reader", 600, 960),
    )

    val NAV_KEYS = listOf(
        "◀" to KeyEvent.KEYCODE_BACK,
        "▶" to KeyEvent.KEYCODE_FORWARD,
        "↻" to KeyEvent.KEYCODE_REFRESH,
    )

    fun isBrowserComponent(component: String): Boolean {
        val pkg = component.substringBefore('/').lowercase()
        return BROWSER_HINTS.any { it in pkg }
    }
}
