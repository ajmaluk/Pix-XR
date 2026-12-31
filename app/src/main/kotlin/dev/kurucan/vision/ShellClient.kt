package dev.kurucan.vision

import android.content.Context
import android.os.RemoteException
import android.util.Log

/**
 * Privileged virtual-display client backed strictly by the embedded single-client Pix Bridge
 * ([PixBridgeSession], running `PixBridgeServer` as restricted shell UID 2000).
 * No external Shizuku app or permission is required or used.
 */
class ShellClient(
    private val context: Context,
    private val onReady: () -> Unit,
    private val onLost: () -> Unit,
) {
    enum class State { UNPAIRED, NEEDS_CONNECT, READY }
    enum class ActiveBackend { NONE, PIX_BRIDGE }

    @Volatile
    private var closing = false

    val service: IShellService?
        get() = PixBridgeSession.service?.takeIf { PixBridgeSession.isConnected }

    val activeBackend: ActiveBackend
        get() = if (PixBridgeSession.isConnected) ActiveBackend.PIX_BRIDGE else ActiveBackend.NONE

    private val bridgeListener: () -> Unit = {
        if (!closing) {
            if (PixBridgeSession.isConnected) onReady()
            else onLost()
        }
    }

    fun bind() {
        if (closing) return
        PixBridgeSession.addListener(bridgeListener)
        if (PixBridgeSession.isConnected) {
            onReady()
            return
        }
        // Automatically reconnect via saved Keystore identity when Wireless Debugging is active.
        PixPairingCoordinator.autoReconnectIfPaired(context, userInitiated = false)
    }

    fun unbind() {
        closing = true
        PixBridgeSession.removeListener(bridgeListener)
    }

    /** Returns null if the bridge is disconnected or has died. */
    inline fun <T> call(block: (IShellService) -> T): T? {
        val s = service ?: return null
        return try {
            block(s)
        } catch (e: RemoteException) {
            Log.w("Pix", "bridge", e)
            null
        } catch (e: SecurityException) {
            Log.w("Pix", "bridge security", e)
            null
        }
    }

    companion object {
        fun isReady(): Boolean = PixBridgeSession.isConnected

        fun state(context: Context): State = when {
            PixBridgeSession.isConnected -> State.READY
            Prefs(context).bridgePaired && PixAdbClient.hasPersistedIdentity(context) -> State.NEEDS_CONNECT
            else -> State.UNPAIRED
        }
    }
}
