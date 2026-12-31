package dev.kurucan.vision

/**
 * In-VR Pix Notification Centre ring buffer (bridge events, thermal alerts, screenshots,
 * workspace saves, tracking recovery). Deliberately avoids BIND_NOTIFICATION_LISTENER_SERVICE
 * so Pix never triggers Play Protect sideload blocks or reads other apps' private notifications.
 */
class NotificationsPanel(private val maxItems: Int = 20) {
    enum class Kind(val tag: String) {
        BRIDGE("Bridge"),
        THERMAL("Thermal"),
        WINDOW("Window"),
        MEDIA("Media"),
        SYSTEM("System"),
    }

    data class Entry(
        val id: Long,
        val kind: Kind,
        val text: String,
        val timestampMs: Long,
        val read: Boolean = false,
    )

    private val items = ArrayDeque<Entry>()
    private var nextId = 1L

    @Synchronized
    fun post(kind: Kind, text: String, nowMs: Long = System.currentTimeMillis()) {
        val clean = text.trim().take(72)
        if (clean.isEmpty()) return
        // Deduplicate identical consecutive system alerts so thermal/status stays clean.
        val head = items.firstOrNull()
        if (head != null && head.kind == kind && head.text == clean && nowMs - head.timestampMs < 3000L) return
        items.addFirst(Entry(nextId++, kind, clean, nowMs, read = false))
        while (items.size > maxItems) items.removeLast()
    }

    @Synchronized
    fun list(): List<Entry> = items.toList()

    @Synchronized
    fun unreadCount(): Int = items.count { !it.read }

    @Synchronized
    fun markAllRead() {
        val updated = items.map { it.copy(read = true) }
        items.clear()
        items.addAll(updated)
    }

    @Synchronized
    fun clear() = items.clear()
}
