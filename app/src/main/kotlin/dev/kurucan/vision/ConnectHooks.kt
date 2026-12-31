package dev.kurucan.vision

/**
 * Architectural contract for future Pix Connect desktop streaming (PC/Mac/Linux companion).
 * Zero network sockets opened and zero external permissions added in this build.
 */
object ConnectHooks {
    enum class Status { NOT_IMPLEMENTED_FUTURE, DISCOVERING, HANDSHAKE, STREAMING, DISCONNECTED }

    data class StreamConfig(
        val width: Int = 1920,
        val height: Int = 1080,
        val targetFps: Int = 60,
        val bitrateMbps: Int = 25,
        val codec: String = "video/hevc",
    )

    interface FrameSink {
        fun onFrameAvailable(timestampNs: Long)
    }

    interface InputBridge {
        fun sendPointer(xNorm: Float, yNorm: Float, down: Boolean)
        fun sendKey(keyCode: Int, down: Boolean)
    }

    interface LocalDiscoveryHook {
        fun isAllowedEndpoint(host: String, port: Int): Boolean =
            PixBridge.isAllowedLoopbackHost(host) && PixBridge.isValidPort(port)
    }

    const val CURRENT_STATUS_LABEL = "Connect: future companion (no network active)"
    val currentStatus: Status = Status.NOT_IMPLEMENTED_FUTURE
}
