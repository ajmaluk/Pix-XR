package dev.kurucan.vision

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import rikka.shizuku.Shizuku

/** Regular app screen: setup status, selection method and entry into VR. */
class StartActivity : ComponentActivity() {
    private lateinit var prefs: Prefs
    private lateinit var list: LinearLayout

    private var pendingStereo = true
    private val roomPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) {
            prefs.room = false
            Toast.makeText(this, "The room can't be scanned without camera permission", Toast.LENGTH_SHORT).show()
        }
        launch(pendingStereo)
    }

    private val binderReady = Shizuku.OnBinderReceivedListener { runOnUiThread(::render) }
    private val binderDead = Shizuku.OnBinderDeadListener { runOnUiThread(::render) }
    private val permission = Shizuku.OnRequestPermissionResultListener { _, _ -> runOnUiThread(::render) }
    private val bridgeWorker = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val bridgeListener: () -> Unit = { runOnUiThread(::render) }
    @Volatile private var discoveredPairingPort: Int? = null
    @Volatile private var discoveredConnectPort: Int? = null
    @Volatile private var bridgeStatusMessage: String = ""
    @Volatile private var bridgeBusy = false
    @Volatile private var draftPairingPort = ""
    @Volatile private var draftPairingCode = ""
    private var mdnsStatusView: TextView? = null
    private var bridgePortInput: android.widget.EditText? = null
    private var pairingMdns: io.github.muntashirakon.adb.android.AdbMdns? = null
    private var connectMdns: io.github.muntashirakon.adb.android.AdbMdns? = null
    private val cameraPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        prefs.hands = granted
        if (!granted) Toast.makeText(this, "Hand tracking doesn't work without camera permission", Toast.LENGTH_SHORT).show()
        render()
    }
    private val exportLogLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri == null) return@registerForActivityResult
        val src = latestSessionLogFile()
        if (!src.exists()) {
            Toast.makeText(this, "No session log yet. Start VR once first.", Toast.LENGTH_SHORT).show()
            return@registerForActivityResult
        }
        runCatching {
            contentResolver.openOutputStream(uri)?.use { out -> src.inputStream().use { it.copyTo(out) } }
                ?: error("Could not open export destination")
            Toast.makeText(this, "Session log exported", Toast.LENGTH_SHORT).show()
        }.onFailure {
            Toast.makeText(this, "Export failed: ${it.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun latestSessionLogFile(): java.io.File {
        val dir = getExternalFilesDir("logs") ?: filesDir.resolve("logs")
        return dir.resolve("session-latest.log")
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        android.util.Log.i("Pix", "StartActivity.onCreate pkg=$packageName sdk=${android.os.Build.VERSION.SDK_INT}")
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        prefs = Prefs(this)
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        setContentView(ScrollView(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xFF26324A.toInt(), 0xFF54506B.toInt(), 0xFF8C6A6C.toInt()))
            isFillViewport = true
            addView(list, MATCH_PARENT, WRAP_CONTENT)
            setOnApplyWindowInsetsListener { _, insets ->
                val bars = insets.getInsets(android.view.WindowInsets.Type.systemBars())
                list.setPadding(dp(20), bars.top + dp(28), dp(20), bars.bottom + dp(20))
                insets
            }
        })
        runCatching { Shizuku.addBinderReceivedListenerSticky(binderReady) }
            .onFailure { android.util.Log.w("Pix", "Shizuku binder listener", it) }
        runCatching { Shizuku.addBinderDeadListener(binderDead) }
            .onFailure { android.util.Log.w("Pix", "Shizuku dead listener", it) }
        runCatching { Shizuku.addRequestPermissionResultListener(permission) }
            .onFailure { android.util.Log.w("Pix", "Shizuku perm listener", it) }
        PixBridgeSession.addListener(bridgeListener)
    }

    override fun onStart() {
        super.onStart()
        startBridgeDiscovery()
    }

    override fun onStop() {
        stopBridgeDiscovery()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    override fun onDestroy() {
        stopBridgeDiscovery()
        PixBridgeSession.removeListener(bridgeListener)
        bridgeWorker.shutdownNow()
        runCatching { Shizuku.removeBinderReceivedListener(binderReady) }
        runCatching { Shizuku.removeBinderDeadListener(binderDead) }
        runCatching { Shizuku.removeRequestPermissionResultListener(permission) }
        super.onDestroy()
    }

    private fun updateMdnsUi() {
        mdnsStatusView?.text = bridgeInfoText()
        val p = discoveredPairingPort
        if (p != null && draftPairingPort.isEmpty()) {
            bridgePortInput?.let { et ->
                if (!et.hasFocus()) et.setText(p.toString())
            }
        }
    }

    private fun bridgeInfoText(): String =
        "Embedded Pix Bridge (TLS 1.3 + SPAKE2 on 127.0.0.1 — no separate Shizuku needed):\n" +
            "Privacy: INTERNET permission is used strictly for loopback (127.0.0.1 / ::1) Android Wireless Debugging. " +
            "No cloud, telemetry, or external traffic. Enforced in code + network_security_config.\n" +
            "Detected ports — Pairing: ${discoveredPairingPort ?: "not open"} · Connect: ${discoveredConnectPort ?: "off"}\n" +
            "Limits: pairing persistence & reboot recovery are NOT guaranteed on all One UI versions."

    private fun startBridgeDiscovery() {
        if (pairingMdns != null) return
        runCatching {
            pairingMdns = io.github.muntashirakon.adb.android.AdbMdns(
                this,
                io.github.muntashirakon.adb.android.AdbMdns.SERVICE_TYPE_TLS_PAIRING,
            ) { _, port ->
                if (PixBridge.isValidPort(port) && discoveredPairingPort != port) {
                    discoveredPairingPort = port
                    runOnUiThread(::updateMdnsUi)
                }
            }.also { it.start() }
            connectMdns = io.github.muntashirakon.adb.android.AdbMdns(
                this,
                io.github.muntashirakon.adb.android.AdbMdns.SERVICE_TYPE_TLS_CONNECT,
            ) { _, port ->
                if (PixBridge.isValidPort(port) && discoveredConnectPort != port) {
                    discoveredConnectPort = port
                    runOnUiThread(::updateMdnsUi)
                }
            }.also { it.start() }
        }.onFailure { android.util.Log.w("Pix", "mDNS discovery start failed", it) }
    }

    private fun stopBridgeDiscovery() {
        runCatching { pairingMdns?.stop() }
        runCatching { connectMdns?.stop() }
        pairingMdns = null
        connectMdns = null
    }

    private fun render() {
        list.removeAllViews()
        try {
            renderContent()
        } catch (t: Throwable) {
            android.util.Log.e("Pix", "StartActivity render failed", t)
            list.removeAllViews()
            list.addView(label("Pix", 38f, 700))
            list.addView(label("Startup fallback — an error occurred while loading controls:", 16f, 600, 0.9f).apply { setPadding(0, dp(12), 0, dp(6)) })
            list.addView(label("${t.javaClass.simpleName}: ${t.message ?: "unknown"}", 14f, 400, 0.85f).apply { setPadding(0, 0, 0, dp(16)) })
            list.addView(button("Try starting VR anyway", true) { enter(true) }, params(top = 10))
            list.addView(button("Try without a headset", false) { enter(false) }, params(top = 10))
        }
    }

    private fun renderContent() {
        list.addView(label("Pix", 38f, 700))
        list.addView(label("Put your phone in a headset and your apps open all around you.", 16f, 400, 0.75f).apply { setPadding(0, dp(6), 0, dp(24)) })

        card {
            val report = runCatching { PixBridge.probe(this@StartActivity) }.getOrNull()
            addView(label("Pix Setup & Bridge Wizard", 18f, 650))
            if (report != null) {
                val devTxt = when (report.developerOptionsEnabled) { true -> "ON"; false -> "OFF"; null -> "UNAVAIL" }
                val wifiTxt = when (report.wirelessDebuggingEnabled) { true -> "ON"; false -> "OFF"; null -> "UNAVAIL" }
                val ksTxt = if (report.keystoreIdentityPresent) "Keystore key OK" else "No key yet"
                val bridgeActive = PixBridgeSession.isConnected
                val backendTxt = when {
                    bridgeActive -> "Pix Bridge: READY (no Shizuku)"
                    report.shizukuPermission -> "Shizuku (fallback): READY"
                    report.shizukuRunning -> "Shizuku (fallback): NEED PERMISSION"
                    report.shizukuInstalled -> "Shizuku (fallback): STOPPED"
                    else -> "Pix Bridge: NOT PAIRED"
                }
                addView(label(
                    "$backendTxt · ARCore: ${report.arCoreStatus} · Cam: ${if (report.cameraPermission) "OK" else "NEEDED"}\n" +
                        "Dev Opts: $devTxt · Wireless Debug: $wifiTxt · $ksTxt · Internet perm: ${if (report.hasInternetPermission) "ON" else "OFF"}",
                    13f, 500, 0.85f,
                ).apply { setPadding(0, dp(6), 0, dp(6)) })
                addView(label(PixBridge.recoveryGuidance(report), 14f, 400, 0.82f))
                addView(button("Open Developer Options", false) {
                    runCatching { startActivity(PixBridge.developerOptionsIntent()) }
                        .onFailure { Toast.makeText(this@StartActivity, "Enable Developer Options in Settings -> About phone", Toast.LENGTH_SHORT).show() }
                }, params(top = 8))
                addView(button("Open Wireless Debugging", false) {
                    runCatching { startActivity(PixBridge.wirelessDebuggingIntent(this@StartActivity)) }
                        .onFailure { Toast.makeText(this@StartActivity, "Could not open Wireless Debugging", Toast.LENGTH_SHORT).show() }
                }, params(top = 8))
                mdnsStatusView = label(bridgeInfoText(), 12.5f, 400, 0.80f).apply { setPadding(0, dp(10), 0, dp(6)) }
                addView(mdnsStatusView)
                if (bridgeStatusMessage.isNotEmpty()) {
                    addView(label(bridgeStatusMessage, 13f, 600, 0.95f).apply { setPadding(0, dp(2), 0, dp(6)) })
                }
                val portInput = android.widget.EditText(this@StartActivity).apply {
                    hint = "Pairing port (auto-filled when dialog open)"
                    inputType = android.text.InputType.TYPE_CLASS_NUMBER
                    setText(draftPairingPort.ifEmpty { discoveredPairingPort?.toString().orEmpty() })
                    setTextColor(Color.WHITE)
                    setHintTextColor(0x99FFFFFF.toInt())
                    setPadding(dp(14), dp(10), dp(14), dp(10))
                    background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(0x22000000) }
                    addTextChangedListener(object : android.text.TextWatcher {
                        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) { draftPairingPort = s?.toString().orEmpty() }
                        override fun afterTextChanged(s: android.text.Editable?) = Unit
                    })
                }
                bridgePortInput = portInput
                val codeInput = android.widget.EditText(this@StartActivity).apply {
                    hint = "6-digit pairing code"
                    inputType = android.text.InputType.TYPE_CLASS_NUMBER
                    setText(draftPairingCode)
                    setTextColor(Color.WHITE)
                    setHintTextColor(0x99FFFFFF.toInt())
                    setPadding(dp(14), dp(10), dp(14), dp(10))
                    background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(0x22000000) }
                    addTextChangedListener(object : android.text.TextWatcher {
                        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) { draftPairingCode = s?.toString().orEmpty() }
                        override fun afterTextChanged(s: android.text.Editable?) = Unit
                    })
                }
                addView(portInput, params(top = 4))
                addView(codeInput, params(top = 6))
                addView(button(if (bridgeBusy) "Pairing / connecting…" else "Pair & Start Pix Bridge", true) {
                    if (bridgeBusy) return@button
                    val code = PixBridge.validatePairingCode(codeInput.text.toString())
                    val port = portInput.text.toString().trim().toIntOrNull() ?: discoveredPairingPort
                    if (code == null) {
                        Toast.makeText(this@StartActivity, "Enter the exact 6-digit pairing code", Toast.LENGTH_SHORT).show()
                        return@button
                    }
                    if (port == null || !PixBridge.isValidPort(port)) {
                        Toast.makeText(this@StartActivity, "Open 'Pair device with pairing code' or enter pairing port", Toast.LENGTH_LONG).show()
                        return@button
                    }
                    bridgeBusy = true
                    bridgeStatusMessage = "Pairing via loopback TLS 1.3 + SPAKE2 on 127.0.0.1:$port…"
                    render()
                    bridgeWorker.execute {
                        val client = PixAdbClient.getInstance(this@StartActivity)
                        val pairRes = client.pairLoopback(port, code)
                        val startRes = if (pairRes.isSuccess) client.connectAndStartBridge(discoveredConnectPort) else pairRes
                        bridgeBusy = false
                        val msg = if (startRes.isSuccess) {
                            "Pix Bridge CONNECTED (single-client shell UID, no separate Shizuku)!"
                        } else {
                            "Bridge failed: ${startRes.exceptionOrNull()?.message ?: "unknown error"}"
                        }
                        bridgeStatusMessage = msg
                        runOnUiThread {
                            if (startRes.isSuccess) {
                                draftPairingCode = ""
                                draftPairingPort = ""
                            }
                            Toast.makeText(this@StartActivity, msg, Toast.LENGTH_LONG).show()
                            render()
                        }
                    }
                }, params(top = 8))
                if (prefs.bridgePaired || PixAdbClient.hasPersistedIdentity(this@StartActivity)) {
                    addView(button("Reconnect Pix Bridge (already paired)", false) {
                        if (bridgeBusy) return@button
                        bridgeBusy = true
                        bridgeStatusMessage = "Connecting loopback ADB on 127.0.0.1…"
                        render()
                        bridgeWorker.execute {
                            val res = PixAdbClient.getInstance(this@StartActivity).connectAndStartBridge(discoveredConnectPort)
                            bridgeBusy = false
                            bridgeStatusMessage = if (res.isSuccess) {
                                "Pix Bridge CONNECTED!"
                            } else {
                                "Reconnect failed: ${res.exceptionOrNull()?.message ?: "check Wireless Debugging"}"
                            }
                            runOnUiThread {
                                Toast.makeText(this@StartActivity, bridgeStatusMessage, Toast.LENGTH_LONG).show()
                                render()
                            }
                        }
                    }, params(top = 8))
                }
                addView(button("Copy 1-line computer ADB fallback", false) {
                    val cm = getSystemService(android.content.ClipboardManager::class.java)
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("Pix ADB", PixBridge.COMPUTER_ADB_COMMAND))
                    Toast.makeText(this@StartActivity, "Copied ADB command", Toast.LENGTH_SHORT).show()
                }, params(top = 8))
                if (report.keystoreIdentityPresent || prefs.bridgePaired) {
                    addView(button("Revoke Pix Bridge pairing & delete keys", false) {
                        bridgeWorker.execute {
                            PixAdbClient.getInstance(this@StartActivity).revokeAndReset()
                            bridgeStatusMessage = "Pairing revoked and all keys wiped."
                            runOnUiThread {
                                draftPairingCode = ""
                                draftPairingPort = ""
                                Toast.makeText(this@StartActivity, bridgeStatusMessage, Toast.LENGTH_SHORT).show()
                                render()
                            }
                        }
                    }, params(top = 8))
                }
                val shizukuOnly = runCatching { ShellClient.shizukuOnlyState(this@StartActivity) }.getOrDefault(ShellClient.State.NOT_INSTALLED)
                val fallbackAction = when (shizukuOnly) {
                    ShellClient.State.NOT_INSTALLED -> "Optional fallback: Install Shizuku"
                    ShellClient.State.NOT_RUNNING -> "Optional fallback: Open Shizuku"
                    ShellClient.State.NO_PERMISSION -> "Optional fallback: Grant Shizuku permission"
                    ShellClient.State.READY -> null
                }
                if (fallbackAction != null) addView(button(fallbackAction, false) { resolve(shizukuOnly) }, params(top = 8))
            }
        }

        card {
            addView(label("How do you want to select?", 18f, 650))
            addView(label("The volume-up key, a Bluetooth controller, a mouse and the headset button always work.", 15f, 400, 0.8f).apply { setPadding(0, dp(6), 0, dp(6)) })
            addView(toggle("Gaze to select", prefs.dwell) { prefs.dwell = it })
            addView(toggle("Hand tracking (keep the rear camera uncovered)", prefs.hands) {
                if (it && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
                    cameraPermission.launch(Manifest.permission.CAMERA)
                else prefs.hands = it
            })
        }

        card {
            addView(label("Room", 18f, 650))
            addView(label("The room is scanned on entry so you can pin windows to walls or push them far away. Camera images never leave the phone.", 15f, 400, 0.8f).apply { setPadding(0, dp(6), 0, dp(6)) })
            addView(toggle("Scan the room on entry", prefs.room) { prefs.room = it })
        }

        card {
            addView(label("Demo video", 18f, 650))
            addView(label(
                "When on, the headset view is recorded as a flat, sharp 1080p video for the whole VR session (no audio). " +
                    "It is saved to Movies/Pix in your gallery when you leave VR. The phone runs a little warmer while recording.",
                15f, 400, 0.8f,
            ).apply { setPadding(0, dp(6), 0, dp(6)) })
            addView(toggle("Record demo video", prefs.demo) { prefs.demo = it })
        }

        card {
            addView(label("Optics, performance & immersion", 18f, 650))
            val preset = PerformanceProfile.fromOrdinal(prefs.perfProfileOrdinal)
            addView(label(
                "Thermal ladder always overrides profile limits (43°C pauses camera, 47°C exits). Hold Volume Down 1.5s inside VR for emergency exit.",
                13.5f, 400, 0.8f,
            ).apply { setPadding(0, dp(6), 0, dp(6)) })
            addView(button("Profile: ${preset.label}", false) {
                prefs.perfProfileOrdinal = PerformanceProfile.next(preset).ordinal
                render()
            }, params(top = 6))
            addView(toggle("Per-eye lens calibration grid", prefs.calibrationGrid) { prefs.calibrationGrid = it })
            addView(toggle("Articulated 21-point hand skeleton", prefs.articulatedHand) { prefs.articulatedHand = it })
            addView(toggle("Guardian (EXPERIMENTAL — NOT safety)", prefs.guardianEnabled) { prefs.guardianEnabled = it })
        }

        card {
            addView(label("Accessibility & comfort", 18f, 650))
            addView(label(
                "Seated mode is on by default. Physical back/exit is always available.",
                15f, 400, 0.8f,
            ).apply { setPadding(0, dp(6), 0, dp(6)) })
            addView(toggle("Seated mode (default)", prefs.seatedMode) { prefs.seatedMode = it })
            addView(toggle("High contrast panels", prefs.highContrast) { prefs.highContrast = it })
            addView(toggle("Left-handed layout", prefs.leftHanded) { prefs.leftHanded = it })
            addView(toggle("Reduced motion", prefs.reducedMotion) { prefs.reducedMotion = it })
            addView(button("Text size: ${prefs.textScalePct}%", false) {
                prefs.textScalePct = AccessibilityAndController.nextTextScalePct(prefs.textScalePct)
                render()
            }, params(top = 8))
        }

        card {
            addView(label("Diagnostics", 18f, 650))
            addView(label(
                "Optional overlay showing FPS, frame intervals, dropped frames, thermal/battery state, hand/camera status and window count. " +
                    "Unavailable sensor values (like SoC temp) are labelled UNAVAIL.",
                15f, 400, 0.8f,
            ).apply { setPadding(0, dp(6), 0, dp(6)) })
            addView(toggle("Diagnostics overlay", prefs.diagnostics) { prefs.diagnostics = it })
            addView(button("Export last session log", false) {
                if (latestSessionLogFile().exists()) exportLogLauncher.launch("pix-session-log.csv")
                else Toast.makeText(this@StartActivity, "No session log yet. Enter and exit VR first.", Toast.LENGTH_SHORT).show()
            }, params(top = 10))
        }

        list.addView(button("Start VR", true) { enter(true) }, params(top = 10))
        list.addView(button("Try without a headset", false) { enter(false) }, params(top = 10))
        list.addView(label("To exit, select the exit icon on the left or use the back gesture on the home view.", 13f, 400, 0.7f).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(16), 0, 0)
        })
    }

    private fun enter(stereo: Boolean) {
        if (prefs.room && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            pendingStereo = stereo
            roomPermission.launch(Manifest.permission.CAMERA)
        } else launch(stereo)
    }

    private fun launch(stereo: Boolean) {
        prefs.stereo = stereo
        startActivity(Intent(this, VrActivity::class.java))
    }

    private fun resolve(state: ShellClient.State) {
        val opened = runCatching {
            when (state) {
                ShellClient.State.NOT_INSTALLED ->
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=${ShellClient.SHIZUKU}")))
                ShellClient.State.NOT_RUNNING ->
                    startActivity(packageManager.getLaunchIntentForPackage(ShellClient.SHIZUKU)!!)
                ShellClient.State.NO_PERMISSION ->
                    if (Shizuku.shouldShowRequestPermissionRationale()) startActivity(packageManager.getLaunchIntentForPackage(ShellClient.SHIZUKU)!!)
                    else Shizuku.requestPermission(1)
                ShellClient.State.READY -> Unit
            }
        }
        if (opened.isFailure) Toast.makeText(this, "Couldn't open Shizuku", Toast.LENGTH_SHORT).show()
    }

    private fun card(build: LinearLayout.() -> Unit) {
        val view = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(18))
            background = GradientDrawable().apply {
                cornerRadius = dp(26).toFloat()
                setColor(0x26FFFFFF)
                setStroke(dp(1), 0x33FFFFFF)
            }
            build()
        }
        list.addView(view, params(bottom = 14))
    }

    private fun label(value: String, size: Float, weight: Int, alpha: Float = 1f) = TextView(this).apply {
        text = value
        textSize = size
        typeface = resources.getFont(R.font.inter)
        fontVariationSettings = "'wght' $weight"
        setTextColor(Color.argb((alpha * 255).toInt(), 255, 255, 255))
        setLineSpacing(0f, 1.1f)
    }

    private fun button(value: String, primary: Boolean, action: () -> Unit): View = label(value, 17f, 600).apply {
        gravity = Gravity.CENTER
        minHeight = dp(54)
        if (primary) setTextColor(0xFF1C2433.toInt())
        val shape = GradientDrawable().apply {
            cornerRadius = dp(27).toFloat()
            setColor(if (primary) Color.WHITE else 0x33FFFFFF)
        }
        background = RippleDrawable(ColorStateList.valueOf(0x33000000), shape, null)
        isClickable = true
        isFocusable = true
        setOnClickListener { action() }
    }

    @Suppress("UseSwitchCompatOrMaterialCode")
    private fun toggle(title: String, value: Boolean, change: (Boolean) -> Unit): View = Switch(this).apply {
        text = title
        textSize = 16f
        typeface = resources.getFont(R.font.inter)
        setTextColor(Color.WHITE)
        minHeight = dp(52)
        isChecked = value
        thumbTintList = ColorStateList.valueOf(Color.WHITE)
        trackTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(0xFF34C759.toInt(), 0x88FFFFFF.toInt()))
        setOnCheckedChangeListener { _, checked -> change(checked) }
    }

    private fun params(top: Int = 0, bottom: Int = 0) =
        LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(0, dp(top), 0, dp(bottom)) }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
