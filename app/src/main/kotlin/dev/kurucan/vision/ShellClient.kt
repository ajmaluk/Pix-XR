package dev.kurucan.vision

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.RemoteException
import android.util.Log
import rikka.shizuku.Shizuku
import java.util.concurrent.Executors

/**
 * Unified privileged virtual-display backend:
 *   1. Primary: private single-client embedded Pix Bridge ([PixBridgeSession], no separate Shizuku app).
 *   2. Fallback: external Shizuku app if installed and granted.
 */
class ShellClient(
    private val context: Context,
    private val onReady: () -> Unit,
    private val onLost: () -> Unit,
) {
    enum class State { NOT_INSTALLED, NOT_RUNNING, NO_PERMISSION, READY }
    enum class ActiveBackend { NONE, PIX_BRIDGE, SHIZUKU }

    @Volatile
    private var shizukuService: IShellService? = null
    @Volatile
    private var closing = false
    private val bridgeWorker = Executors.newSingleThreadExecutor()

    val service: IShellService?
        get() = PixBridgeSession.service?.takeIf { PixBridgeSession.isConnected } ?: shizukuService

    val activeBackend: ActiveBackend
        get() = when {
            PixBridgeSession.isConnected -> ActiveBackend.PIX_BRIDGE
            shizukuService != null -> ActiveBackend.SHIZUKU
            else -> ActiveBackend.NONE
        }

    private val args = Shizuku.UserServiceArgs(ComponentName(context.packageName, ShellService::class.java.name))
        .daemon(false)
        .processNameSuffix("shell")
        .debuggable(BuildConfig.DEBUG)
        .version(BuildConfig.VERSION_CODE)

    private val bridgeListener: () -> Unit = {
        if (!closing) {
            if (PixBridgeSession.isConnected) onReady()
            else if (shizukuService == null) onLost()
        }
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            shizukuService = IShellService.Stub.asInterface(binder)
            if (shizukuService != null) onReady()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            shizukuService = null
            if (!closing && !PixBridgeSession.isConnected) onLost()
        }
    }

    fun bind() {
        if (closing) return
        PixBridgeSession.addListener(bridgeListener)
        if (PixBridgeSession.isConnected) {
            onReady()
            return
        }
        // Best-effort auto-reconnect via embedded Pix Bridge if previously paired.
        if (Prefs(context).bridgePaired && PixAdbClient.hasPersistedIdentity(context)) {
            bridgeWorker.execute {
                val res = PixAdbClient.getInstance(context).connectAndStartBridge(timeoutMs = 5000L)
                if (res.isFailure) {
                    Log.w("Pix", "Auto-reconnect Pix Bridge failed: ${res.exceptionOrNull()?.message}")
                }
            }
        }
        if (shizukuService == null && shizukuOnlyState(context) == State.READY) {
            runCatching { Shizuku.bindUserService(args, connection) }
                .onFailure { Log.w("Pix", "Shizuku bind failed", it) }
        }
    }

    /** Stops listeners and tears down active virtual-display backend cleanly. */
    fun unbind() {
        closing = true
        PixBridgeSession.removeListener(bridgeListener)
        bridgeWorker.shutdownNow()
        if (runCatching { Shizuku.pingBinder() }.getOrDefault(false)) {
            runCatching { Shizuku.unbindUserService(args, connection, true) }
        }
        shizukuService = null
    }

    /** Returns null if the service is missing or has died. */
    inline fun <T> call(block: (IShellService) -> T): T? {
        val s = service ?: return null
        return try {
            block(s)
        } catch (e: RemoteException) {
            Log.w("Pix", "shell", e)
            null
        } catch (e: SecurityException) {
            Log.w("Pix", "shell security", e)
            null
        }
    }

    companion object {
        const val SHIZUKU = "moe.shizuku.privileged.api"

        fun isReady(): Boolean = PixBridgeSession.isConnected || runCatching {
            Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)

        fun shizukuOnlyState(context: Context): State = when {
            runCatching { Shizuku.pingBinder() }.getOrDefault(false) ->
                if (runCatching { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)) State.READY else State.NO_PERMISSION
            runCatching { context.packageManager.getPackageInfo(SHIZUKU, 0) }.isSuccess -> State.NOT_RUNNING
            else -> State.NOT_INSTALLED
        }

        fun state(context: Context): State =
            if (PixBridgeSession.isConnected) State.READY else shizukuOnlyState(context)
    }
}
