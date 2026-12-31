package dev.kurucan.vision

/**
 * Pure Kotlin workspace/room-layout store persisting window poses per named layout.
 * Uses deterministic pipe-delimited records (no external JSON dependency, JVM-testable).
 */
class WorkspaceStore(
    private val maxLayouts: Int = DEFAULT_MAX_LAYOUTS,
    private val maxWindowsPerLayout: Int = 3,
) {
    data class WindowPoseRecord(
        val component: String,
        val label: String,
        val x: Float,
        val y: Float,
        val z: Float,
        val yawDeg: Float,
        val pitchDeg: Float,
        val scale: Float,
        val distanceM: Float,
        val pixelW: Int,
        val pixelH: Int,
        val pinned: Boolean,
        val hidden: Boolean,
        val axisLock: GrabController.AxisLock,
        val tiltLock: Boolean,
    )

    data class LayoutSnapshot(
        val name: String,
        val environment: Int,
        val savedAtMs: Long,
        val windows: List<WindowPoseRecord>,
    )

    private val layouts = LinkedHashMap<String, LayoutSnapshot>()

    fun names(): List<String> = layouts.keys.toList()

    fun get(name: String): LayoutSnapshot? = layouts[sanitizeName(name)]

    fun save(snapshot: LayoutSnapshot) {
        val cleanName = sanitizeName(snapshot.name)
        if (cleanName.isEmpty()) return
        val bounded = snapshot.copy(
            name = cleanName,
            windows = snapshot.windows.take(maxWindowsPerLayout),
        )
        layouts.remove(cleanName)
        layouts[cleanName] = bounded
        while (layouts.size > maxLayouts) {
            val first = layouts.keys.firstOrNull() ?: break
            layouts.remove(first)
        }
    }

    fun delete(name: String): Boolean = layouts.remove(sanitizeName(name)) != null

    fun serialize(): String = buildString {
        for (l in layouts.values) {
            appendLine("L|${enc(l.name)}|${l.environment}|${l.savedAtMs}")
            for (w in l.windows) {
                appendLine(
                    listOf(
                        "W",
                        enc(w.component),
                        enc(w.label),
                        w.x,
                        w.y,
                        w.z,
                        w.yawDeg,
                        w.pitchDeg,
                        w.scale,
                        w.distanceM,
                        w.pixelW,
                        w.pixelH,
                        if (w.pinned) 1 else 0,
                        if (w.hidden) 1 else 0,
                        w.axisLock.name,
                        if (w.tiltLock) 1 else 0,
                    ).joinToString("|"),
                )
            }
        }
    }

    fun loadFrom(raw: String) {
        layouts.clear()
        var current: LayoutSnapshot? = null
        val pendingWindows = ArrayList<WindowPoseRecord>()
        fun flush() {
            current?.let { save(it.copy(windows = pendingWindows.toList())) }
            current = null
            pendingWindows.clear()
        }
        for (line in raw.lineSequence()) {
            if (line.isBlank()) continue
            val parts = line.split('|')
            when (parts.firstOrNull()) {
                "L" -> {
                    if (parts.size < 4) continue
                    flush()
                    val name = dec(parts[1])
                    val env = parts[2].toIntOrNull() ?: continue
                    val ts = parts[3].toLongOrNull() ?: continue
                    current = LayoutSnapshot(name, env, ts, emptyList())
                }
                "W" -> {
                    if (current == null || parts.size < 16) continue
                    val rec = runCatching {
                        WindowPoseRecord(
                            component = dec(parts[1]),
                            label = dec(parts[2]),
                            x = parts[3].toFloat(),
                            y = parts[4].toFloat(),
                            z = parts[5].toFloat(),
                            yawDeg = parts[6].toFloat(),
                            pitchDeg = parts[7].toFloat(),
                            scale = parts[8].toFloat(),
                            distanceM = parts[9].toFloat(),
                            pixelW = parts[10].toInt(),
                            pixelH = parts[11].toInt(),
                            pinned = parts[12] == "1",
                            hidden = parts[13] == "1",
                            axisLock = GrabController.AxisLock.valueOf(parts[14]),
                            tiltLock = parts[15] == "1",
                        )
                    }.getOrNull() ?: continue
                    if (rec.x.isFinite() && rec.y.isFinite() && rec.z.isFinite()) {
                        pendingWindows.add(rec)
                    }
                }
            }
        }
        flush()
    }

    companion object {
        const val DEFAULT_MAX_LAYOUTS = 8
        val DEFAULT_PRESETS = listOf("Desk", "Living", "Cinema", "Dual Desk", "Triple Wall")

        private fun sanitizeName(name: String): String = name.trim().replace('|', '_').take(24)
        private fun enc(s: String): String = s.replace("%", "%25").replace("|", "%7C").replace("\n", " ")
        private fun dec(s: String): String = s.replace("%7C", "|").replace("%25", "%")
    }
}
