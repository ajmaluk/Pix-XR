package dev.kurucan.vision

/**
 * Pure-Kotlin parser that extracts the 6-digit Wireless Debugging pairing code (and optional port)
 * ONLY when visible text matches Android's Wireless Debugging pairing dialog.
 *
 * Privacy invariants:
 *   - Operates purely on transient in-memory strings; never writes, caches, or logs code text.
 *   - Rejects unrelated Android Settings screens (lock screen, Wi-Fi passwords, About phone, etc.).
 *   - Port extraction never trusts the IP address; callers ALWAYS connect strictly over 127.0.0.1.
 */
object PairingDialogParser {
    data class Match(
        val code: String,
        val port: Int?,
    )

    private val PAIRING_TITLE_MARKERS = listOf(
        "pair device with pairing code",
        "wi-fi pairing code",
        "wifi pairing code",
        "pairing code",
    )

    private val ENDPOINT_LABEL_MARKERS = listOf(
        "ip address & port",
        "ip address and port",
        "ip address",
    )

    // Matches IPv4:port or [IPv6]:port inside Settings dialog text (e.g. 192.168.1.5:37123, [::1]:42001).
    private val IPV4_PORT_REGEX = Regex("(?:\\d{1,3}\\.){3}\\d{1,3}:(\\d{4,5})")
    private val IPV6_PORT_REGEX = Regex("\\[[0-9a-fA-F:]+]:(\\d{4,5})")

    // Matches standalone 6-digit pairing code (e.g. "482913" or "482 913" or "482-913"), not longer numbers.
    private val SIX_DIGIT_REGEX = Regex("(?<!\\d)(\\d{3}[\\s-]?\\d{3})(?!\\d)")

    /**
     * Parses visible node texts from an active `com.android.settings` window.
     * Returns null unless the screen unmistakably looks like the Wireless Debugging pairing dialog
     * AND contains a valid 6-digit pairing code.
     */
    fun parse(nodeTexts: List<String>): Match? {
        if (nodeTexts.isEmpty()) return null
        val cleaned = nodeTexts.map { it.trim() }.filter { it.isNotEmpty() }
        if (cleaned.isEmpty()) return null

        val joinedLower = cleaned.joinToString("\n").lowercase()
        val hasPairingCue = PAIRING_TITLE_MARKERS.any { it in joinedLower }
        if (!hasPairingCue) return null

        val port = extractPort(cleaned)
        val hasEndpointCue = port != null || ENDPOINT_LABEL_MARKERS.any { it in joinedLower }
        // Require BOTH a pairing-code cue AND either an IP:port or an IP-address label so generic
        // Settings screens that merely mention "pairing" (e.g. Bluetooth) are never parsed.
        if (!hasEndpointCue) return null

        val code = extractCode(cleaned) ?: return null
        return Match(code = code, port = port)
    }

    private fun extractPort(lines: List<String>): Int? {
        for (line in lines) {
            val v4 = IPV4_PORT_REGEX.find(line)?.groupValues?.getOrNull(1)?.toIntOrNull()
            if (v4 != null && PixBridge.isValidPort(v4)) return v4
            val v6 = IPV6_PORT_REGEX.find(line)?.groupValues?.getOrNull(1)?.toIntOrNull()
            if (v6 != null && PixBridge.isValidPort(v6)) return v6
        }
        return null
    }

    private fun extractCode(lines: List<String>): String? {
        // First priority: look in the line containing or immediately following "pairing code".
        for (i in lines.indices) {
            val lower = lines[i].lowercase()
            if ("pairing code" in lower && "pair device with" !in lower) {
                candidateCode(lines[i])?.let { return it }
                lines.getOrNull(i + 1)?.let { candidateCode(it)?.let { c -> return c } }
                lines.getOrNull(i + 2)?.let { candidateCode(it)?.let { c -> return c } }
            }
        }
        // Second priority: any standalone 6-digit token that isn't part of an IP:port string.
        for (line in lines) {
            candidateCode(line)?.let { return it }
        }
        return null
    }

    private fun candidateCode(raw: String): String? {
        // Strip any IP:port fragments first so port numbers can never be mistaken for a code.
        val withoutEndpoints = IPV6_PORT_REGEX.replace(IPV4_PORT_REGEX.replace(raw, " "), " ")
        val found = SIX_DIGIT_REGEX.find(withoutEndpoints)?.groupValues?.getOrNull(1) ?: return null
        return PixBridge.validatePairingCode(found)
    }
}
