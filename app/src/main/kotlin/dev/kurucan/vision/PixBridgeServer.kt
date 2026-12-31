package dev.kurucan.vision

import android.annotation.SuppressLint
import android.content.AttributionSource
import android.content.Context
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.util.Log

/**
 * Private single-client privileged server launched inside our own APK by [PixAdbClient]
 * over authenticated loopback Wireless Debugging (`app_process`).
 *
 * Security properties:
 *   - Runs strictly restricted [ShellService] (virtual displays, launch, input on own displays only).
 *   - Enforces single-client caller UID matching `in.uthakkan.pix` on every AIDL method.
 *   - Links to Pix's death token and exits automatically when Pix closes or crashes.
 */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi", "BlockedPrivateApi")
object PixBridgeServer {
    private const val TAG = "PixBridgeServer"
    private const val CLIENT_PKG = "in.uthakkan.pix"
    private const val AUTHORITY = "$CLIENT_PKG.bridge"

    @JvmStatic
    fun main(args: Array<String>) {
        try {
            if (Looper.getMainLooper() == null) {
                Looper.prepareMainLooper()
            }
            val activityThread = Class.forName("android.app.ActivityThread")
            val systemMain = activityThread.getMethod("systemMain").invoke(null)
            val systemContext = activityThread.getMethod("getSystemContext").invoke(systemMain) as Context

            val allowedUid = runCatching {
                systemContext.packageManager.getPackageUid(CLIENT_PKG, 0)
            }.getOrDefault(-1)
            if (allowedUid <= 0) {
                Log.e(TAG, "Client package not found: $CLIENT_PKG")
                return
            }

            val service = ShellService(systemContext, allowedUid)
            val token = attachToClient(service.asBinder())
            if (token != null) {
                runCatching {
                    token.linkToDeath({
                        Log.i(TAG, "Client died; shutting down PixBridgeServer")
                        service.destroy()
                    }, 0)
                }
                Log.i(TAG, "PixBridgeServer running for single client $CLIENT_PKG (uid=$allowedUid)")
            } else {
                Log.e(TAG, "Failed to attach binder to $AUTHORITY; exiting")
                service.destroy()
                return
            }
            Looper.loop()
        } catch (t: Throwable) {
            Log.e(TAG, "PixBridgeServer fatal", t)
        }
    }

    private fun attachToClient(serviceBinder: IBinder): IBinder? {
        val am = Class.forName("android.app.ActivityManager")
            .getMethod("getService")
            .invoke(null) ?: return null
        val externalToken = Binder()
        val holder = runCatching {
            am.javaClass.getMethod(
                "getContentProviderExternal",
                String::class.java,
                Int::class.javaPrimitiveType,
                IBinder::class.java,
                String::class.java,
            ).invoke(am, AUTHORITY, 0, externalToken, "*pixbridge*")
        }.getOrNull() ?: return null
        val provider = holder.javaClass.getField("provider").get(holder) ?: return null
        val extras = Bundle().apply { putBinder(PixBridgeProvider.KEY_BINDER, serviceBinder) }
        val attribution = AttributionSource.Builder(Process.myUid()).setPackageName("com.android.shell").build()
        val reply = runCatching {
            // Android 12+ (API 31+): call(AttributionSource, authority, method, arg, extras)
            provider.javaClass.getMethod(
                "call",
                AttributionSource::class.java,
                String::class.java,
                String::class.java,
                String::class.java,
                Bundle::class.java,
            ).invoke(provider, attribution, AUTHORITY, PixBridgeProvider.METHOD_ATTACH, null, extras) as? Bundle
        }.getOrNull()
        runCatching {
            am.javaClass.getMethod(
                "removeContentProviderExternalAsUser",
                String::class.java,
                IBinder::class.java,
                Int::class.javaPrimitiveType,
            ).invoke(am, AUTHORITY, externalToken, 0)
        }
        return reply?.getBinder(PixBridgeProvider.KEY_CLIENT_TOKEN)
    }
}
