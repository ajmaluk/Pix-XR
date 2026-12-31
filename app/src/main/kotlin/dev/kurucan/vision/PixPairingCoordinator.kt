package dev.kurucan.vision

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import io.github.muntashirakon.adb.android.AdbMdns
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Application-scoped pairing & auto-reconnect coordinator for embedded Pix Bridge.
 *
 * Keeps mDNS port discovery alive even while the user switches to Samsung/Android Wireless
 * Debugging Settings, posts a high-priority notification with inline RemoteInput for
 * 6-digit code entry (no port prompt, no external Shizuku), then automatically runs:
 *   pair (TLS 1.3 + SPAKE2 on 127.0.0.1) -> discover connect port -> connect -> start
 *   PixBridgeServer (UID 2000 restricted single-client) -> verify live binder round-trip.
 */
object PixPairingCoordinator {
    enum class Phase {
        IDLE,
        WAITING_FOR_WIFI_DEBUG,
        AWAITING_CODE,
        PAIRING,
        CONNECTING,
        STARTING_SERVER,
        VERIFYING,
        READY,
        FAILED,
    }

    data class Status(
        val phase: Phase = Phase.IDLE,
        val message: String = "",
        val pairingPortFound: Boolean = false,
        val connectPortFound: Boolean = false,
        val justConnected: Boolean = false,
    )

    const val CHANNEL_ID = "pix_bridge_pairing"
    const val NOTIFICATION_ID = 1001
    const val KEY_REMOTE_CODE = "pix_pairing_code"
    const val ACTION_SUBMIT_CODE = "in.uthakkan.pix.ACTION_SUBMIT_PAIRING_CODE"
    const val ACTION_CANCEL = "in.uthakkan.pix.ACTION_CANCEL_PAIRING"

    private const val AUTO_PAIR_WINDOW_MS = 120_000L

    private val worker = Executors.newSingleThreadExecutor()
    private val listeners = CopyOnWriteArrayList<(Status) -> Unit>()
    private val reconnectInFlight = AtomicBoolean(false)

    @Volatile var status = Status()
        private set
    @Volatile private var pairingPort: Int? = null
    @Volatile private var connectPort: Int? = null
    @Volatile private var autoPairArmedUntilMs = 0L
    @Volatile var autoPairPromptDisable = false
        private set
    @android.annotation.SuppressLint("StaticFieldLeak")
    private var pairingMdns: AdbMdns? = null
    @android.annotation.SuppressLint("StaticFieldLeak")
    private var connectMdns: AdbMdns? = null
    @Volatile private var discoveryActive = false
    @Volatile private var autoAdvancedAck = false

    fun addListener(listener: (Status) -> Unit) {
        listeners.addIfAbsent(listener)
        listener(status)
    }

    fun removeListener(listener: (Status) -> Unit) {
        listeners.remove(listener)
    }

    fun consumeJustConnected(): Boolean {
        if (status.justConnected && !autoAdvancedAck) {
            autoAdvancedAck = true
            update(status.copy(justConnected = false))
            return true
        }
        return false
    }

    private fun update(next: Status) {
        status = next
        listeners.forEach { runCatching { it(next) } }
    }

    /** Starts application-scoped mDNS discovery (safe to call while user navigates to Settings). */
    @Synchronized
    fun startDiscovery(context: Context) {
        val app = context.applicationContext
        if (discoveryActive) return
        discoveryActive = true
        runCatching {
            pairingMdns = AdbMdns(app, AdbMdns.SERVICE_TYPE_TLS_PAIRING) { _, port ->
                if (PixBridge.isValidPort(port) && pairingPort != port) {
                    pairingPort = port
                    Log.i("Pix", "mDNS pairing port detected: $port")
                    update(status.copy(pairingPortFound = true))
                    if (status.phase == Phase.AWAITING_CODE) {
                        postPairingNotification(app, "Pairing dialog detected — enter 6-digit code", retry = false)
                    }
                }
            }.also { it.start() }
            connectMdns = AdbMdns(app, AdbMdns.SERVICE_TYPE_TLS_CONNECT) { _, port ->
                if (PixBridge.isValidPort(port) && connectPort != port) {
                    connectPort = port
                    Log.i("Pix", "mDNS connect port detected: $port")
                    update(status.copy(connectPortFound = true))
                }
            }.also { it.start() }
        }.onFailure {
            Log.w("Pix", "mDNS discovery start failed", it)
            discoveryActive = false
        }
    }

    @Synchronized
    fun stopDiscovery() {
        runCatching { pairingMdns?.stop() }
        runCatching { connectMdns?.stop() }
        pairingMdns = null
        connectMdns = null
        discoveryActive = false
    }

    fun isAutoPairArmed(): Boolean =
        autoPairArmedUntilMs > android.os.SystemClock.uptimeMillis()

    fun armAutoPair() {
        autoPairArmedUntilMs = android.os.SystemClock.uptimeMillis() + AUTO_PAIR_WINDOW_MS
        autoPairPromptDisable = false
    }

    fun disarmAutoPair() {
        autoPairArmedUntilMs = 0L
    }

    /** Begins one-tap Auto-Pair (Accessibility armed for 120s + fallback RemoteInput notification). */
    fun beginAutoPairFlow(context: Context) {
        val app = context.applicationContext
        autoAdvancedAck = false
        pairingPort = null
        armAutoPair()
        startDiscovery(app)
        update(
            Status(
                phase = Phase.AWAITING_CODE,
                message = "Auto-Pair active: open 'Pair device with pairing code'. Fallback notification is ready too.",
                pairingPortFound = pairingPort != null,
                connectPortFound = connectPort != null,
            ),
        )
        postPairingNotification(app, "Auto-Pair watching Settings — or enter 6 digits here if blocked", retry = false)
    }

    /** Begins one-tap pairing flow: keeps mDNS live and posts inline RemoteInput notification. */
    fun beginPairingFlow(context: Context) {
        val app = context.applicationContext
        autoAdvancedAck = false
        pairingPort = null
        disarmAutoPair()
        startDiscovery(app)
        update(
            Status(
                phase = Phase.AWAITING_CODE,
                message = "Open 'Pair device with pairing code', then enter the 6 digits in the notification.",
                pairingPortFound = pairingPort != null,
                connectPortFound = connectPort != null,
            ),
        )
        postPairingNotification(app, "Tap 'Enter code' when the 6-digit pairing dialog is open", retry = false)
    }

    fun cancelPairing(context: Context) {
        val app = context.applicationContext
        disarmAutoPair()
        PixPairingAccessibilityService.requestDisableSelf()
        cancelNotification(app)
        stopDiscovery()
        if (!PixBridgeSession.isConnected) {
            update(Status(phase = Phase.IDLE, message = ""))
        }
    }

    /** Called strictly by [PixPairingAccessibilityService] with transient in-memory code/port (never logged/stored). */
    fun submitAutoPaired(
        context: Context,
        rawCode: String,
        explicitPairingPort: Int?,
        onResult: (Boolean) -> Unit,
    ) {
        var succeeded = false
        submitPairingCode(
            context = context,
            rawCode = rawCode,
            explicitPairingPort = explicitPairingPort,
            fromAccessibility = true,
            onSuccessFlag = { ok -> succeeded = ok },
            onDone = {
                if (succeeded) {
                    autoPairPromptDisable = PixPairingAccessibilityService.isEnabled(context)
                }
                onResult(succeeded)
            },
        )
    }

    /** Auto-submits pairing code from notification RemoteInput, split-screen box, clipboard chip, or Accessibility helper. */
    fun submitPairingCode(
        context: Context,
        rawCode: String,
        explicitPairingPort: Int? = null,
        fromAccessibility: Boolean = false,
        onSuccessFlag: ((Boolean) -> Unit)? = null,
        onDone: (() -> Unit)? = null,
    ) {
        val app = context.applicationContext
        val code = PixBridge.validatePairingCode(rawCode)
        if (code == null) {
            update(status.copy(phase = Phase.FAILED, message = "Enter exactly 6 digits."))
            postPairingNotification(app, "Code must be 6 digits — try again", retry = true)
            onSuccessFlag?.invoke(false)
            onDone?.invoke()
            return
        }
        startDiscovery(app)
        worker.execute {
            var ok = false
            try {
                autoAdvancedAck = false
                val client = PixAdbClient.getInstance(app)
                update(status.copy(phase = Phase.PAIRING, message = if (fromAccessibility) "Auto-Pair detected dialog — pairing…" else "Finding pairing dialog automatically…"))
                postStatusNotification(app, "Pix Bridge", "Pairing securely on 127.0.0.1…")

                val candidatePort = explicitPairingPort?.takeIf { PixBridge.isValidPort(it) }
                    ?: pairingPort
                    ?: client.discoverLocalPort(AdbMdns.SERVICE_TYPE_TLS_PAIRING, 10_000L)
                    ?: error("Pairing dialog not detected. Keep 'Pair device with pairing code' open and try again.")
                pairingPort = candidatePort

                update(status.copy(phase = Phase.PAIRING, message = "Pairing over TLS 1.3 + SPAKE2…", pairingPortFound = true))
                var pairRes = client.pairLoopback(candidatePort, code)
                // If an Accessibility-parsed port differed from live mDNS port, fall back once via mDNS.
                if (pairRes.isFailure && explicitPairingPort != null) {
                    val mdnsPort = client.discoverLocalPort(AdbMdns.SERVICE_TYPE_TLS_PAIRING, 4_000L)
                    if (mdnsPort != null && mdnsPort != candidatePort) {
                        pairingPort = mdnsPort
                        pairRes = client.pairLoopback(mdnsPort, code)
                    }
                }
                if (pairRes.isFailure) throw pairRes.exceptionOrNull() ?: IllegalStateException("Pairing failed")

                connectStartAndVerify(app, client, fromPairing = true)
                disarmAutoPair()
                if (fromAccessibility || PixPairingAccessibilityService.isEnabled(app)) {
                    PixPairingAccessibilityService.requestDisableSelf()
                    autoPairPromptDisable = PixPairingAccessibilityService.isEnabled(app)
                }
                ok = true
            } catch (t: Throwable) {
                val msg = t.message?.take(120) ?: "Pairing failed"
                Log.w("Pix", "Pairing pipeline failed: $msg")
                update(
                    Status(
                        phase = Phase.FAILED,
                        message = if (fromAccessibility) "Auto-Pair failed ($msg). Enter 6 digits in notification." else msg,
                        pairingPortFound = pairingPort != null,
                        connectPortFound = connectPort != null,
                    ),
                )
                postPairingNotification(app, "Fallback: enter 6 digits ($msg)", retry = true)
            } finally {
                onSuccessFlag?.invoke(ok)
                onDone?.invoke()
            }
        }
    }

    /** Automatically reconnects on launch/resume whenever previously paired. Silent on reboot/off state. */
    fun autoReconnectIfPaired(context: Context, userInitiated: Boolean = false) {
        val app = context.applicationContext
        if (PixBridgeSession.isConnected) {
            if (status.phase != Phase.READY) {
                update(Status(phase = Phase.READY, message = "Connected (restricted shell UID 2000)", connectPortFound = true))
            }
            return
        }
        val prefs = Prefs(app)
        if (!prefs.bridgePaired || !PixAdbClient.hasPersistedIdentity(app)) return
        if (!reconnectInFlight.compareAndSet(false, true)) return
        worker.execute {
            try {
                val client = PixAdbClient.getInstance(app)
                connectStartAndVerify(app, client, fromPairing = false, fastProbe = !userInitiated)
            } catch (t: Throwable) {
                val report = runCatching { PixBridge.probe(app) }.getOrNull()
                val wifiOff = report?.wirelessDebuggingEnabled == false
                val msg = when {
                    wifiOff -> "Wireless Debugging is off. Turn it on to reconnect."
                    userInitiated -> t.message?.take(120) ?: "Could not reconnect"
                    else -> "Saved pairing ready — turn on Wireless Debugging to reconnect."
                }
                Log.i("Pix", "Auto-reconnect deferred: $msg")
                update(
                    Status(
                        phase = if (wifiOff) Phase.WAITING_FOR_WIFI_DEBUG else if (userInitiated) Phase.FAILED else Phase.IDLE,
                        message = msg,
                        connectPortFound = connectPort != null,
                    ),
                )
            } finally {
                reconnectInFlight.set(false)
            }
        }
    }

    private fun connectStartAndVerify(
        app: Context,
        client: PixAdbClient,
        fromPairing: Boolean,
        fastProbe: Boolean = false,
    ) {
        update(status.copy(phase = Phase.CONNECTING, message = "Connecting loopback bridge…"))
        if (fromPairing) postStatusNotification(app, "Pix Bridge", "Connecting bridge…")

        // After pairing dialog closes on One UI, _adb-tls-connect._tcp can take 0.5-3s to advertise.
        val attempts = if (fromPairing) 4 else if (fastProbe) 1 else 2
        val perAttemptMs = if (fastProbe) 3500L else 4500L
        var lastErr: Throwable? = null
        var started = false
        for (attempt in 1..attempts) {
            val preferred = if (attempt == 1) connectPort else null
            val res = client.connectAndStartBridge(
                explicitPort = preferred,
                timeoutMs = perAttemptMs,
                onStage = { stage ->
                    val phase = when (stage) {
                        PixAdbClient.Stage.CONNECTING -> Phase.CONNECTING
                        PixAdbClient.Stage.STARTING -> Phase.STARTING_SERVER
                        PixAdbClient.Stage.VERIFYING -> Phase.VERIFYING
                    }
                    val label = when (stage) {
                        PixAdbClient.Stage.CONNECTING -> "Connecting bridge…"
                        PixAdbClient.Stage.STARTING -> "Starting shell bridge (UID 2000)…"
                        PixAdbClient.Stage.VERIFYING -> "Verifying virtual display access…"
                    }
                    update(status.copy(phase = phase, message = label, connectPortFound = connectPort != null))
                },
            )
            if (res.isSuccess) {
                started = true
                break
            }
            lastErr = res.exceptionOrNull()
            if (attempt < attempts) Thread.sleep(600L)
        }
        if (!started) throw lastErr ?: IllegalStateException("Could not start Pix Bridge")

        stopDiscovery()
        update(
            Status(
                phase = Phase.READY,
                message = "Bridge ready (restricted shell UID 2000)",
                connectPortFound = true,
                justConnected = fromPairing,
            ),
        )
        if (fromPairing) postReadyNotification(app)
        else cancelNotification(app)
    }

    fun revokeAndReset(context: Context, onDone: () -> Unit = {}) {
        val app = context.applicationContext
        cancelNotification(app)
        stopDiscovery()
        worker.execute {
            PixAdbClient.getInstance(app).revokeAndReset()
            pairingPort = null
            connectPort = null
            autoAdvancedAck = false
            update(Status(phase = Phase.IDLE, message = "Pairing reset."))
            onDone()
        }
    }

    fun notificationsAllowed(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun ensureChannel(context: Context): NotificationManager {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Pix Bridge Pairing", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Enter your 6-digit Wireless Debugging pairing code directly from the notification shade."
                    setShowBadge(false)
                },
            )
        }
        return nm
    }

    private fun openAppIntent(context: Context): PendingIntent {
        val intent = Intent(context, StartActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun postPairingNotification(context: Context, body: String, retry: Boolean) {
        if (!notificationsAllowed(context)) return
        val nm = ensureChannel(context)
        val remoteInput = RemoteInput.Builder(KEY_REMOTE_CODE)
            .setLabel("6-digit code")
            .build()
        val submitIntent = Intent(context, PixPairingReceiver::class.java).apply {
            action = ACTION_SUBMIT_CODE
            setPackage(context.packageName)
        }
        val submitPi = PendingIntent.getBroadcast(
            context,
            1,
            submitIntent,
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val cancelIntent = Intent(context, PixPairingReceiver::class.java).apply {
            action = ACTION_CANCEL
            setPackage(context.packageName)
        }
        val cancelPi = PendingIntent.getBroadcast(
            context,
            2,
            cancelIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val replyAction = Notification.Action.Builder(
            android.graphics.drawable.Icon.createWithResource(context, R.drawable.ic_pix_notif),
            if (retry) "Retry code" else "Enter 6-digit code",
            submitPi,
        ).addRemoteInput(remoteInput).build()
        val cancelAction = Notification.Action.Builder(
            null as android.graphics.drawable.Icon?,
            "Cancel",
            cancelPi,
        ).build()

        val notif = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_pix_notif)
            .setContentTitle("Pair Pix Bridge")
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setOngoing(!retry)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setContentIntent(openAppIntent(context))
            .addAction(replyAction)
            .addAction(cancelAction)
            .build()
        nm.notify(NOTIFICATION_ID, notif)
    }

    private fun postStatusNotification(context: Context, title: String, body: String) {
        if (!notificationsAllowed(context)) return
        val nm = ensureChannel(context)
        val notif = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_pix_notif)
            .setContentTitle(title)
            .setContentText(body)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(0, 0, true)
            .setContentIntent(openAppIntent(context))
            .build()
        nm.notify(NOTIFICATION_ID, notif)
    }

    private fun postReadyNotification(context: Context) {
        if (!notificationsAllowed(context)) return
        val nm = ensureChannel(context)
        val notif = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_pix_notif)
            .setContentTitle("Pix Bridge Ready ✓")
            .setContentText("Tap to return to Pix and start VR.")
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(context))
            .build()
        nm.notify(NOTIFICATION_ID, notif)
    }

    fun cancelNotification(context: Context) {
        runCatching {
            context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        }
    }
}
