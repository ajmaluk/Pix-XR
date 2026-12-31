package dev.kurucan.vision

import android.os.Binder
import android.os.IBinder
import android.util.Log
import java.util.concurrent.CopyOnWriteArrayList

/**
 * In-process session holder for the private single-client embedded Pix Bridge binder.
 * Holds a death token returned to [PixBridgeServer] so the server exits cleanly if Pix dies.
 */
object PixBridgeSession {
    val clientToken: IBinder = Binder()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    @Volatile
    var rawBinder: IBinder? = null
        private set

    @Volatile
    var service: IShellService? = null
        private set

    val isConnected: Boolean
        get() = service != null && rawBinder?.isBinderAlive == true

    fun addListener(listener: () -> Unit) {
        listeners.addIfAbsent(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    fun attach(binder: IBinder) {
        val stub = IShellService.Stub.asInterface(binder) ?: return
        rawBinder = binder
        service = stub
        runCatching {
            binder.linkToDeath({
                Log.w("Pix", "PixBridgeServer binder died")
                if (rawBinder === binder) clear()
            }, 0)
        }
        Log.i("Pix", "PixBridgeServer attached (single-client shell UID)")
        listeners.forEach { runCatching(it) }
    }

    fun detachAndDestroy() {
        val s = service
        clear()
        if (s != null) runCatching { s.destroy() }
    }

    fun clear() {
        rawBinder = null
        service = null
        listeners.forEach { runCatching(it) }
    }
}
