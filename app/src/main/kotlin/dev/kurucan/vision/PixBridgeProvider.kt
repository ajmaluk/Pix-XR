package dev.kurucan.vision

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process
import android.util.Log

/**
 * Receives the live [IShellService] binder from [PixBridgeServer] running as shell (UID 2000).
 * Strictly rejects any caller UID other than shell (2000) or our own app process.
 */
class PixBridgeProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val callerUid = Binder.getCallingUid()
        if (callerUid != SHELL_UID && callerUid != Process.myUid()) {
            Log.w("Pix", "Rejected PixBridgeProvider call from unauthorized uid=$callerUid")
            throw SecurityException("Unauthorized bridge caller uid=$callerUid")
        }
        return when (method) {
            METHOD_ATTACH -> {
                val binder = extras?.getBinder(KEY_BINDER) ?: return null
                PixBridgeSession.attach(binder)
                Bundle().apply { putBinder(KEY_CLIENT_TOKEN, PixBridgeSession.clientToken) }
            }
            METHOD_DETACH -> {
                PixBridgeSession.clear()
                Bundle()
            }
            else -> throw IllegalArgumentException("Unsupported bridge method: $method")
        }
    }

    override fun query(u: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    companion object {
        const val SHELL_UID = 2000
        const val AUTHORITY_SUFFIX = ".bridge"
        const val METHOD_ATTACH = "attach"
        const val METHOD_DETACH = "detach"
        const val KEY_BINDER = "binder"
        const val KEY_CLIENT_TOKEN = "clientToken"
    }
}
