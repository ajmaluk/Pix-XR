package dev.kurucan.vision

/**
 * Local persistent spatial anchors stored strictly on-device (pipe-delimited, zero cloud/network).
 * Honest scope: saves room-relative coordinates per named anchor and re-binds windows on restore;
 * does NOT claim Google Cloud Anchors or cross-room visual relocalization after reboot.
 */
class SpatialAnchorStore(private val maxAnchors: Int = MAX_ANCHORS) {
    data class AnchorRecord(
        val id: String,
        val name: String,
        val component: String,
        val label: String,
        val x: Float,
        val y: Float,
        val z: Float,
        val yawDeg: Float,
        val pitchDeg: Float,
        val scale: Float,
        val distanceM: Float,
        val createdAtMs: Long,
    )

    private val anchors = LinkedHashMap<String, AnchorRecord>()

    fun all(): List<AnchorRecord> = anchors.values.toList()
    fun get(id: String): AnchorRecord? = anchors[id]
    fun count(): Int = anchors.size

    fun put(record: AnchorRecord) {
        val cleanId = sanitize(record.id)
        if (cleanId.isEmpty() || !record.x.isFinite() || !record.y.isFinite() || !record.z.isFinite()) return
        anchors.remove(cleanId)
        anchors[cleanId] = record.copy(id = cleanId, name = sanitize(record.name))
        while (anchors.size > maxAnchors) {
            val first = anchors.keys.firstOrNull() ?: break
            anchors.remove(first)
        }
    }

    fun remove(id: String): Boolean = anchors.remove(sanitize(id)) != null
    fun clear() = anchors.clear()

    fun serialize(): String = buildString {
        for (a in anchors.values) {
            appendLine(
                listOf(
                    "A", enc(a.id), enc(a.name), enc(a.component), enc(a.label),
                    a.x, a.y, a.z, a.yawDeg, a.pitchDeg, a.scale, a.distanceM, a.createdAtMs,
                ).joinToString("|"),
            )
        }
    }

    fun loadFrom(raw: String) {
        anchors.clear()
        for (line in raw.lineSequence()) {
            val p = line.split('|')
            if (p.size < 13 || p[0] != "A") continue
            val rec = runCatching {
                AnchorRecord(
                    id = dec(p[1]),
                    name = dec(p[2]),
                    component = dec(p[3]),
                    label = dec(p[4]),
                    x = p[5].toFloat(),
                    y = p[6].toFloat(),
                    z = p[7].toFloat(),
                    yawDeg = p[8].toFloat(),
                    pitchDeg = p[9].toFloat(),
                    scale = p[10].toFloat(),
                    distanceM = p[11].toFloat(),
                    createdAtMs = p[12].toLong(),
                )
            }.getOrNull() ?: continue
            put(rec)
        }
    }

    companion object {
        const val MAX_ANCHORS = 12
        private fun sanitize(s: String): String = s.trim().replace('|', '_').take(32)
        private fun enc(s: String): String = s.replace("%", "%25").replace("|", "%7C").replace("\n", " ")
        private fun dec(s: String): String = s.replace("%7C", "|").replace("%25", "%")
    }
}
