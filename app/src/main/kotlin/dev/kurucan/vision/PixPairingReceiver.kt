package dev.kurucan.vision

import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Receives 6-digit Wireless Debugging pairing codes submitted via the notification RemoteInput
 * (non-exported receiver; only Pix's own PendingIntents can invoke it).
 */
class PixPairingReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            PixPairingCoordinator.ACTION_SUBMIT_CODE -> {
                val results = RemoteInput.getResultsFromIntent(intent)
                val code = results?.getCharSequence(PixPairingCoordinator.KEY_REMOTE_CODE)?.toString().orEmpty()
                val pending = goAsync()
                PixPairingCoordinator.submitPairingCode(context.applicationContext, code) {
                    runCatching { pending.finish() }
                }
            }
            PixPairingCoordinator.ACTION_CANCEL -> {
                PixPairingCoordinator.cancelPairing(context.applicationContext)
            }
        }
    }
}
