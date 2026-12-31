package dev.kurucan.vision

import android.Manifest
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts

/**
 * Clean 9-page setup wizard (one focused job per screen, zero walls of text, zero Shizuku):
 *   P1 Status · P2 Camera · P3 Pix Bridge · P4 Input · P5 Room · P6 Optics · P7 Accessibility · P8 Diagnostics · P9 Ready
 */
class StartActivity : ComponentActivity() {
    private lateinit var prefs: Prefs
    private lateinit var rootLayout: LinearLayout
    private lateinit var headerStepLabel: TextView
    private lateinit var segmentRow: LinearLayout
    private lateinit var bodyContainer: LinearLayout
    private lateinit var bodyScroll: ScrollView
    private lateinit var footerContainer: LinearLayout

    private var page = 0
    private var pendingStereo = true
    private var pendingLaunchCamera = false
    private var pendingPairLaunch = false
    private var pendingAutoPairLaunch = false
    private var pendingAutoPairAfterEnable = false
    private var lastAutoSubmitCode = ""
    private var bridgeStatusView: TextView? = null
    private var bridgeSubView: TextView? = null
    private var bridgeDotView: View? = null
    private var lastRenderedPhase: PixPairingCoordinator.Phase? = null

    private val cameraForWizard = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (pendingLaunchCamera) {
            pendingLaunchCamera = false
            if (!granted) {
                prefs.room = false
                Toast.makeText(this, "Room scan skipped (no camera permission)", Toast.LENGTH_SHORT).show()
            }
            launch(pendingStereo)
            return@registerForActivityResult
        }
        prefs.hands = granted
        if (granted && page == PAGE_CAMERA) {
            Toast.makeText(this, "Camera ready ✓", Toast.LENGTH_SHORT).show()
            goTo(PAGE_BRIDGE)
        } else {
            renderPage()
        }
    }

    private val cameraForHands = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        prefs.hands = granted
        if (!granted) Toast.makeText(this, "Hand tracking needs camera access", Toast.LENGTH_SHORT).show()
        renderPage()
    }

    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        when {
            pendingAutoPairLaunch -> {
                pendingAutoPairLaunch = false
                launchAutoPairSettings(showHintIfNoNotif = !granted)
            }
            pendingPairLaunch -> {
                pendingPairLaunch = false
                launchPairingSettings(showHintIfNoNotif = !granted)
            }
            else -> renderPage()
        }
    }

    private val exportLogLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri == null) return@registerForActivityResult
        val src = latestSessionLogFile()
        if (!src.exists()) {
            Toast.makeText(this, "No session log yet. Enter VR once first.", Toast.LENGTH_SHORT).show()
            return@registerForActivityResult
        }
        runCatching {
            contentResolver.openOutputStream(uri)?.use { out -> src.inputStream().use { it.copyTo(out) } }
                ?: error("Could not open file")
            Toast.makeText(this, "Session log exported", Toast.LENGTH_SHORT).show()
        }.onFailure {
            Toast.makeText(this, "Export failed: ${it.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private val bridgeSessionListener: () -> Unit = {
        runOnUiThread {
            if (page == PAGE_STATUS || page == PAGE_BRIDGE || page == PAGE_READY) renderPage()
        }
    }

    private val coordinatorListener: (PixPairingCoordinator.Status) -> Unit = { st ->
        runOnUiThread {
            if (st.phase == PixPairingCoordinator.Phase.FAILED) {
                lastAutoSubmitCode = ""
            }
            if (PixPairingCoordinator.consumeJustConnected()) {
                lastAutoSubmitCode = ""
                Toast.makeText(this, "Pix Bridge ready ✓", Toast.LENGTH_SHORT).show()
                if (page == PAGE_BRIDGE) {
                    goTo(PAGE_INPUT)
                    return@runOnUiThread
                }
            }
            if (page == PAGE_BRIDGE && st.phase == lastRenderedPhase && bridgeStatusView != null) {
                updateBridgeStatusInline(st)
            } else if (page == PAGE_STATUS || page == PAGE_BRIDGE || page == PAGE_READY) {
                renderPage()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Log.i("Pix", "StartActivity.onCreate pkg=$packageName sdk=${android.os.Build.VERSION.SDK_INT}")
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        prefs = Prefs(this)
        page = savedInstanceState?.getInt(KEY_PAGE, PAGE_STATUS)?.coerceIn(0, PAGE_READY) ?: PAGE_STATUS

        buildShell()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (page > PAGE_STATUS) goTo(page - 1) else finish()
            }
        })
        PixBridgeSession.addListener(bridgeSessionListener)
        PixPairingCoordinator.addListener(coordinatorListener)
        // Silently auto-reconnect on every launch when previously paired.
        PixPairingCoordinator.autoReconnectIfPaired(this, userInitiated = false)
        renderPage()
    }

    override fun onResume() {
        super.onResume()
        if (pendingAutoPairAfterEnable && AutoPairHelper.isEnabled(this)) {
            pendingAutoPairAfterEnable = false
            startAutoPairNow()
            return
        }
        val report = runCatching { PixBridge.probe(this) }.getOrNull()
        if (report != null && !report.bridgeReady && report.bridgePaired && report.wirelessDebuggingEnabled != false) {
            PixPairingCoordinator.autoReconnectIfPaired(this, userInitiated = false)
        }
        if (page == PAGE_BRIDGE && PixPairingCoordinator.status.phase == PixPairingCoordinator.Phase.AWAITING_CODE) {
            PixPairingCoordinator.startDiscovery(this)
        }
        renderPage()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(KEY_PAGE, page)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        PixBridgeSession.removeListener(bridgeSessionListener)
        PixPairingCoordinator.removeListener(coordinatorListener)
        super.onDestroy()
    }

    private fun buildShell() {
        rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xFF1F2A40.toInt(), 0xFF3E3B58.toInt(), 0xFF6B535D.toInt()),
            )
            setOnApplyWindowInsetsListener { v, insets ->
                val bars = insets.getInsets(android.view.WindowInsets.Type.systemBars())
                v.setPadding(dp(20), bars.top + dp(14), dp(20), bars.bottom + dp(14))
                insets
            }
        }

        // Fixed top header: brand + step label + 9-segment interactive progress bar.
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(label("Pix", 26f, 750), LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            headerStepLabel = label("", 13f, 600, 0.78f).apply {
                gravity = Gravity.END
                setPadding(dp(12), 0, 0, 0)
            }
            addView(headerStepLabel, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
        segmentRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, dp(14))
        }
        rootLayout.addView(topBar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        rootLayout.addView(segmentRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        // Scrollable single-purpose page body.
        bodyContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(12))
        }
        bodyScroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            addView(bodyContainer, MATCH_PARENT, WRAP_CONTENT)
        }
        rootLayout.addView(bodyScroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        // Fixed bottom footer: Back + primary action.
        footerContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, 0)
        }
        rootLayout.addView(footerContainer, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        setContentView(rootLayout)
    }

    private fun goTo(next: Int) {
        page = next.coerceIn(0, PAGE_READY)
        bodyScroll.scrollTo(0, 0)
        renderPage()
    }

    private fun renderProgress() {
        headerStepLabel.text = "${page + 1} / $PAGE_COUNT · ${PAGE_TITLES[page]}"
        segmentRow.removeAllViews()
        for (i in 0 until PAGE_COUNT) {
            val active = i == page
            val done = i < page
            val seg = View(this).apply {
                background = GradientDrawable().apply {
                    cornerRadius = dp(3).toFloat()
                    setColor(
                        when {
                            active -> Color.WHITE
                            done -> 0xB35CE1A0.toInt()
                            else -> 0x38FFFFFF
                        },
                    )
                }
                isClickable = true
                contentDescription = "Go to ${PAGE_TITLES[i]}"
                setOnClickListener { goTo(i) }
            }
            val lp = LinearLayout.LayoutParams(0, dp(5), 1f).apply {
                if (i > 0) marginStart = dp(4)
            }
            segmentRow.addView(seg, lp)
        }
    }

    private fun renderPage() {
        renderProgress()
        bridgeStatusView = null
        bridgeSubView = null
        bridgeDotView = null
        lastRenderedPhase = null
        bodyContainer.removeAllViews()
        footerContainer.removeAllViews()
        try {
            val report = runCatching { PixBridge.probe(this) }.getOrNull()
            when (page) {
                PAGE_STATUS -> renderStatus(report)
                PAGE_CAMERA -> renderCamera(report)
                PAGE_BRIDGE -> renderBridge(report)
                PAGE_INPUT -> renderInput()
                PAGE_ROOM -> renderRoom()
                PAGE_OPTICS -> renderOptics()
                PAGE_ACCESSIBILITY -> renderAccessibility()
                PAGE_DIAGNOSTICS -> renderDiagnostics()
                PAGE_READY -> renderReady(report)
            }
        } catch (t: Throwable) {
            Log.e("Pix", "StartActivity renderPage failed", t)
            bodyContainer.addView(label("Something went wrong", 24f, 700))
            bodyContainer.addView(label(t.message ?: t.javaClass.simpleName, 14f, 400, 0.8f).apply { setPadding(0, dp(8), 0, dp(16)) })
            footerContainer.addView(button("Start VR anyway", true) { enter(true) }, params())
        }
    }

    // ---------------------------------------------------------------- P1: Status

    private fun renderStatus(report: PixBridge.CapabilityReport?) {
        val allReady = report != null && report.cameraPermission && report.bridgeReady
        bodyContainer.addView(label(if (allReady) "All set for VR" else "Quick setup", 34f, 750))
        bodyContainer.addView(label(
            if (allReady) "Camera and Pix Bridge are ready." else "One short step per screen. Takes under a minute.",
            15.5f, 400, 0.78f,
        ).apply { setPadding(0, dp(6), 0, dp(20)) })

        card {
            addView(statusRow("Camera", if (report?.cameraPermission == true) "Ready" else "Needed", report?.cameraPermission == true) { goTo(PAGE_CAMERA) })
            addView(divider())
            val bridgeState = when {
                report?.bridgeReady == true -> "Ready · UID 2000" to true
                PixPairingCoordinator.status.phase in BUSY_PHASES -> "Connecting…" to false
                report?.wirelessDebuggingEnabled == false -> "Wireless Debug off" to false
                report?.bridgePaired == true -> "Tap to reconnect" to false
                else -> "Pair in 1 tap" to false
            }
            addView(statusRow("Pix Bridge", bridgeState.first, bridgeState.second) { goTo(PAGE_BRIDGE) })
            addView(divider())
            val wifiOn = report?.wirelessDebuggingEnabled == true
            val wifiTxt = when (report?.wirelessDebuggingEnabled) { true -> "On"; false -> "Off"; null -> "Check Settings" }
            addView(statusRow("Wireless Debugging", wifiTxt, wifiOn) { goTo(PAGE_BRIDGE) })
        }

        if (report != null) {
            bodyContainer.addView(label("ARCore: ${prettyArStatus(report.arCoreStatus)} · Loopback-only bridge (127.0.0.1)", 12.5f, 500, 0.65f).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(4), 0, 0)
            })
        }

        if (allReady) {
            footerContainer.addView(button("Start VR", true) { enter(true) }, params())
            footerContainer.addView(ghostButton("Review setup steps") { goTo(PAGE_CAMERA) }, params(top = 8))
        } else {
            val target = if (report != null) PixBridge.nextRecommendedPage(report) else PAGE_CAMERA
            footerContainer.addView(button("Continue setup →", true) { goTo(target) }, params())
            footerContainer.addView(ghostButton("Try without a headset") { enter(false) }, params(top = 8))
        }
    }

    // ---------------------------------------------------------------- P2: Camera

    private fun renderCamera(report: PixBridge.CapabilityReport?) {
        val granted = report?.cameraPermission == true
        bodyContainer.addView(heroBadge(if (granted) "✓" else "CAM", granted))
        bodyContainer.addView(label(if (granted) "Camera is ready" else "Allow camera", 30f, 750).apply { gravity = Gravity.CENTER })
        bodyContainer.addView(label(
            "Powers hand tracking and room scanning.\nImages stay strictly on this phone.",
            15.5f, 400, 0.8f,
        ).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, dp(22))
        })

        card {
            addView(bulletLine("Hand tracking without controllers"))
            addView(bulletLine("Anchor windows onto your room walls"))
            addView(bulletLine("Never recorded or uploaded"))
        }

        if (granted) {
            footerActionRow("Back", { goTo(PAGE_STATUS) }, "Next →", primaryRight = true) { goTo(PAGE_BRIDGE) }
        } else {
            footerContainer.addView(button("Allow Camera", true) {
                pendingLaunchCamera = false
                cameraForWizard.launch(Manifest.permission.CAMERA)
            }, params())
            footerActionRow("Back", { goTo(PAGE_STATUS) }, "Skip for now") { goTo(PAGE_BRIDGE) }
        }
    }

    // ---------------------------------------------------------------- P3: Pix Bridge (Max-Auto)

    private fun renderBridge(report: PixBridge.CapabilityReport?) {
        val st = PixPairingCoordinator.status
        lastRenderedPhase = st.phase
        val connected = report?.bridgeReady == true
        val wifiOff = report?.wirelessDebuggingEnabled == false && !connected
        val paired = report?.bridgePaired == true

        bodyContainer.addView(label("Pix Bridge", 30f, 750))
        bodyContainer.addView(label(
            "Runs inside Pix on 127.0.0.1 as restricted shell UID 2000.",
            14.5f, 400, 0.76f,
        ).apply { setPadding(0, dp(4), 0, dp(16)) })

        card {
            val row = LinearLayout(this@StartActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val dotColor = bridgeColor(connected, wifiOff, st.phase)
            bridgeDotView = View(this@StartActivity).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(dotColor) }
            }
            row.addView(bridgeDotView, LinearLayout.LayoutParams(dp(12), dp(12)))
            bridgeStatusView = label(bridgeHeadline(connected, wifiOff, paired, st), 18f, 700).apply {
                setPadding(dp(10), 0, 0, 0)
            }
            row.addView(bridgeStatusView, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(row)

            bridgeSubView = label(bridgeSubtitle(connected, wifiOff, paired, st), 13.5f, 400, 0.80f).apply {
                setPadding(0, dp(8), 0, 0)
            }
            addView(bridgeSubView)
        }

        when {
            connected -> {
                maybeAddDisableAccessibilityReminder()
                card {
                    addView(bulletLine("Virtual displays enabled (up to 3 windows)"))
                    addView(bulletLine("Single-client lock · only Pix can connect"))
                    addView(bulletLine("Auto-reconnects when Wireless Debug is on"))
                }
                bodyContainer.addView(ghostButton("Reset pairing & delete keys") {
                    PixPairingCoordinator.revokeAndReset(this) {
                        runOnUiThread {
                            Toast.makeText(this, "Pairing reset", Toast.LENGTH_SHORT).show()
                            renderPage()
                        }
                    }
                }, params(top = 6))
                footerActionRow("Back", { goTo(PAGE_CAMERA) }, "Next →", primaryRight = true) { goTo(PAGE_INPUT) }
            }

            st.phase in BUSY_PHASES -> {
                card {
                    addView(bulletLine("Port detected automatically (no manual port)"))
                    addView(bulletLine("TLS 1.3 + SPAKE2 handshake on 127.0.0.1"))
                    addView(bulletLine("Starts UID 2000 & verifies live binder"))
                }
                footerActionRow("Cancel", { PixPairingCoordinator.cancelPairing(this) }, "Working…") {}
            }

            wifiOff -> {
                card {
                    addView(bulletLine("Tap below to open Wireless Debugging"))
                    addView(bulletLine("Switch it ON, then return to Pix"))
                    if (paired) addView(bulletLine("Pix will reconnect automatically"))
                }
                bodyContainer.addView(ghostButton("Already turned on? Pair now") {
                    startOneTapPairing()
                }, params(top = 4))
                footerContainer.addView(button("Open Wireless Debugging", true) {
                    openWirelessDebugging()
                }, params())
                footerActionRow("Back", { goTo(PAGE_CAMERA) }, "Skip") { goTo(PAGE_INPUT) }
            }

            paired -> {
                card {
                    addView(bulletLine("Saved Keystore identity found"))
                    addView(bulletLine("One tap reconnects after reboot"))
                }
                footerContainer.addView(button("Reconnect Pix Bridge", true) {
                    PixPairingCoordinator.autoReconnectIfPaired(this, userInitiated = true)
                    renderPage()
                }, params())
                bodyContainer.addView(ghostButton("Pair again / reset keys") {
                    PixPairingCoordinator.revokeAndReset(this) { runOnUiThread(::renderPage) }
                }, params(top = 6))
                footerActionRow("Back", { goTo(PAGE_CAMERA) }, "Skip") { goTo(PAGE_INPUT) }
            }

            else -> {
                val a11yEnabled = AutoPairHelper.isAvailable && AutoPairHelper.isEnabled(this)
                card {
                    addView(stepChip("1", "Tap Pair Pix Bridge below"))
                    addView(stepChip("2", "Tap 'Pair device with pairing code'"))
                    addView(stepChip("3", if (a11yEnabled) "Auto-Pair reads dialog & connects" else "Enter 6 digits in the Pix notification"))
                }

                // Optional consented Accessibility Auto-Pair (present ONLY in autopair flavor).
                if (AutoPairHelper.isAvailable) {
                    bodyContainer.addView(
                        button(
                            if (a11yEnabled) "Auto-Pair Now (Accessibility)" else "Auto-Pair (Accessibility, optional)",
                            false,
                        ) {
                            if (a11yEnabled) startAutoPairNow() else showAutoPairConsentDialog()
                        },
                        params(bottom = 10),
                    )
                }

                // Split-screen / direct 6-digit code entry (NO port field; auto-submits on 6th digit).
                val clipCode = readClipboardSixDigitCode()
                if (clipCode != null) {
                    bodyContainer.addView(button("Use copied code: ${clipCode.chunked(3).joinToString(" ")}", false) {
                        PixPairingCoordinator.submitPairingCode(this, clipCode)
                    }, params(bottom = 10))
                }
                val codeBox = EditText(this).apply {
                    hint = "Or enter 6-digit code here"
                    gravity = Gravity.CENTER
                    textSize = 20f
                    letterSpacing = 0.25f
                    inputType = InputType.TYPE_CLASS_NUMBER
                    filters = arrayOf(InputFilter.LengthFilter(6))
                    setTextColor(Color.WHITE)
                    setHintTextColor(0x88FFFFFF.toInt())
                    setPadding(dp(16), dp(14), dp(16), dp(14))
                    background = GradientDrawable().apply {
                        cornerRadius = dp(18).toFloat()
                        setColor(0x22000000)
                        setStroke(dp(1), 0x44FFFFFF)
                    }
                    addTextChangedListener(object : TextWatcher {
                        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                        override fun afterTextChanged(s: Editable?) {
                            val code = PixBridge.validatePairingCode(s?.toString().orEmpty()) ?: return
                            if (code != lastAutoSubmitCode && st.phase !in BUSY_PHASES) {
                                lastAutoSubmitCode = code
                                PixPairingCoordinator.submitPairingCode(this@StartActivity, code)
                            }
                        }
                    })
                }
                bodyContainer.addView(codeBox, params(top = 2))

                footerContainer.addView(
                    button(if (st.phase == PixPairingCoordinator.Phase.AWAITING_CODE) "Reopen Wireless Debugging" else "Pair Pix Bridge", true) {
                        startOneTapPairing()
                    },
                    params(),
                )
                if (st.phase == PixPairingCoordinator.Phase.AWAITING_CODE) {
                    footerActionRow("Cancel", { PixPairingCoordinator.cancelPairing(this); renderPage() }, "Skip") { goTo(PAGE_INPUT) }
                } else {
                    footerActionRow("Back", { goTo(PAGE_CAMERA) }, "Skip") { goTo(PAGE_INPUT) }
                }
            }
        }
    }

    private fun updateBridgeStatusInline(st: PixPairingCoordinator.Status) {
        val report = runCatching { PixBridge.probe(this) }.getOrNull()
        val connected = report?.bridgeReady == true
        val wifiOff = report?.wirelessDebuggingEnabled == false && !connected
        val paired = report?.bridgePaired == true
        bridgeDotView?.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(bridgeColor(connected, wifiOff, st.phase))
        }
        bridgeStatusView?.text = bridgeHeadline(connected, wifiOff, paired, st)
        bridgeSubView?.text = bridgeSubtitle(connected, wifiOff, paired, st)
    }

    private fun bridgeColor(connected: Boolean, wifiOff: Boolean, phase: PixPairingCoordinator.Phase): Int = when {
        connected -> 0xFF34C759.toInt()
        phase in BUSY_PHASES -> 0xFF64D2FF.toInt()
        phase == PixPairingCoordinator.Phase.FAILED -> 0xFFFF6B6B.toInt()
        wifiOff -> 0xFFFFC14D.toInt()
        else -> 0xFFFFFFFF.toInt()
    }

    private fun bridgeHeadline(
        connected: Boolean,
        wifiOff: Boolean,
        paired: Boolean,
        st: PixPairingCoordinator.Status,
    ): String = when {
        connected -> "Ready · Shell UID 2000"
        st.phase == PixPairingCoordinator.Phase.PAIRING -> "Pairing securely…"
        st.phase == PixPairingCoordinator.Phase.CONNECTING -> "Connecting…"
        st.phase == PixPairingCoordinator.Phase.STARTING_SERVER -> "Starting bridge…"
        st.phase == PixPairingCoordinator.Phase.VERIFYING -> "Verifying…"
        st.phase == PixPairingCoordinator.Phase.AWAITING_CODE ->
            if (st.pairingPortFound) "Pairing dialog detected ✓" else "Waiting for pairing dialog…"
        st.phase == PixPairingCoordinator.Phase.FAILED -> "Pairing needs retry"
        wifiOff -> "Wireless Debugging is off"
        paired -> "Saved pairing ready"
        else -> "Not paired yet"
    }

    private fun bridgeSubtitle(
        connected: Boolean,
        wifiOff: Boolean,
        paired: Boolean,
        st: PixPairingCoordinator.Status,
    ): String = when {
        connected -> if (st.phase == PixPairingCoordinator.Phase.READY) {
            "Restricted to Pix virtual displays only. Verified live."
        } else {
            "Restricted to Pix virtual displays only."
        }
        st.message.isNotEmpty() -> st.message
        wifiOff -> "Turn on Wireless Debugging in Android Settings, then come back."
        paired -> "Tap Reconnect — no code needed."
        else -> "Ports are detected automatically via mDNS. You only enter the 6-digit code."
    }

    private fun startAutoPairNow() {
        lastAutoSubmitCode = ""
        if (!PixPairingCoordinator.notificationsAllowed(this)) {
            pendingAutoPairLaunch = true
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            launchAutoPairSettings(showHintIfNoNotif = false)
        }
    }

    private fun launchAutoPairSettings(showHintIfNoNotif: Boolean) {
        PixPairingCoordinator.beginAutoPairFlow(this)
        Toast.makeText(
            this,
            if (showHintIfNoNotif) "Auto-Pair watching Settings (notifications off)" else "Open 'Pair device with pairing code' — Pix will connect automatically",
            Toast.LENGTH_LONG,
        ).show()
        openWirelessDebugging()
        renderPage()
    }

    private fun showAutoPairConsentDialog() {
        val message = "Optional helper for one-tap pairing:\n\n" +
            "• Only watches Android Settings (no other apps)\n" +
            "• Reads only the Wireless Debugging pairing dialog\n" +
            "• Never stores, logs, or uploads the 6-digit code\n" +
            "• Disables itself automatically right after pairing\n" +
            "• Notification entry stays ready if One UI blocks it\n\n" +
            "Enable 'Pix Auto-Pair Helper (Optional)' in Accessibility Settings?"
        android.app.AlertDialog.Builder(this)
            .setTitle("Enable Auto-Pair?")
            .setMessage(message)
            .setPositiveButton("I agree · Enable") { _, _ ->
                pendingAutoPairAfterEnable = true
                runCatching {
                    startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }.onFailure {
                    pendingAutoPairAfterEnable = false
                    Toast.makeText(this, "Could not open Accessibility Settings", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Use notification") { _, _ ->
                startOneTapPairing()
            }
            .show()
    }

    private fun maybeAddDisableAccessibilityReminder() {
        if (!AutoPairHelper.isAvailable || !AutoPairHelper.isEnabled(this)) return
        card {
            addView(label("Turn off Auto-Pair helper", 15.5f, 700))
            addView(label("Pairing is done. Disable Accessibility helper for privacy.", 13f, 400, 0.82f).apply {
                setPadding(0, dp(4), 0, dp(10))
            })
            addView(button("Open Accessibility Settings", false) {
                runCatching { startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            })
        }
    }

    private fun startOneTapPairing() {
        lastAutoSubmitCode = ""
        if (!PixPairingCoordinator.notificationsAllowed(this)) {
            pendingPairLaunch = true
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            launchPairingSettings(showHintIfNoNotif = false)
        }
    }

    private fun launchPairingSettings(showHintIfNoNotif: Boolean) {
        PixPairingCoordinator.beginPairingFlow(this)
        if (showHintIfNoNotif) {
            Toast.makeText(this, "Notifications off — use split-screen to type the 6 digits", Toast.LENGTH_LONG).show()
        }
        openWirelessDebugging()
        renderPage()
    }

    private fun openWirelessDebugging() {
        runCatching { startActivity(PixBridge.wirelessDebuggingIntent(this)) }
            .onFailure {
                Toast.makeText(this, "Open Settings → Developer options → Wireless debugging", Toast.LENGTH_LONG).show()
            }
    }

    private fun readClipboardSixDigitCode(): String? = runCatching {
        val cm = getSystemService(ClipboardManager::class.java) ?: return null
        val text = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
        PixBridge.extractExactSixDigits(text)
    }.getOrNull()

    // ---------------------------------------------------------------- P4: Input

    private fun renderInput() {
        maybeAddDisableAccessibilityReminder()
        bodyContainer.addView(label("How you select", 30f, 750))
        bodyContainer.addView(label("Volume-up, BT controller, mouse, and headset button always work.", 14.5f, 400, 0.78f).apply { setPadding(0, dp(4), 0, dp(18)) })

        card {
            addView(toggle("Gaze to select", prefs.dwell) { prefs.dwell = it })
            addView(divider())
            addView(toggle("Hand tracking (rear camera)", prefs.hands) { checked ->
                if (checked && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                    cameraForHands.launch(Manifest.permission.CAMERA)
                } else {
                    prefs.hands = checked
                }
            })
        }
        footerActionRow("Back", { goTo(PAGE_BRIDGE) }, "Next →", primaryRight = true) { goTo(PAGE_ROOM) }
    }

    // ---------------------------------------------------------------- P5: Room

    private fun renderRoom() {
        bodyContainer.addView(label("Room scanning", 30f, 750))
        bodyContainer.addView(label("Pin windows to real walls. Camera images never leave this phone.", 14.5f, 400, 0.78f).apply { setPadding(0, dp(4), 0, dp(18)) })

        card {
            addView(toggle("Scan the room on entry", prefs.room) { prefs.room = it })
        }
        footerActionRow("Back", { goTo(PAGE_INPUT) }, "Next →", primaryRight = true) { goTo(PAGE_OPTICS) }
    }

    // ---------------------------------------------------------------- P6: Optics & Performance

    private fun renderOptics() {
        bodyContainer.addView(label("Optics & performance", 30f, 750))
        bodyContainer.addView(label("Thermal guard always overrides profile (43°C pauses camera, 47°C exits).", 14f, 400, 0.78f).apply { setPadding(0, dp(4), 0, dp(16)) })

        val current = PerformanceProfile.fromOrdinal(prefs.perfProfileOrdinal)
        card {
            addView(label("Performance profile", 15f, 650, 0.9f).apply { setPadding(0, 0, 0, dp(10)) })
            val presets = PerformanceProfile.Preset.entries
            val topRow = presets.filter { it.label.length <= 8 }
            val wideRow = presets.filter { it.label.length > 8 }
            val rows = listOfNotNull(
                topRow.takeIf { it.isNotEmpty() },
                wideRow.takeIf { it.isNotEmpty() },
            )
            for ((rIdx, group) in rows.withIndex()) {
                val row = LinearLayout(this@StartActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    if (rIdx > 0) setPadding(0, dp(8), 0, 0)
                }
                for ((idx, preset) in group.withIndex()) {
                    val selected = preset == current
                    val chip = label(preset.label, 13.5f, 650).apply {
                        gravity = Gravity.CENTER
                        maxLines = 1
                        setPadding(dp(8), dp(12), dp(8), dp(12))
                        if (selected) setTextColor(0xFF1C2433.toInt())
                        background = GradientDrawable().apply {
                            cornerRadius = dp(18).toFloat()
                            setColor(if (selected) Color.WHITE else 0x26FFFFFF)
                        }
                        isClickable = true
                        setOnClickListener {
                            prefs.perfProfileOrdinal = preset.ordinal
                            renderPage()
                        }
                    }
                    row.addView(chip, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (idx > 0) marginStart = dp(8) })
                }
                addView(row)
            }
        }

        card {
            addView(toggle("Per-eye calibration grid", prefs.calibrationGrid) { prefs.calibrationGrid = it })
            addView(divider())
            addView(toggle("21-point hand skeleton", prefs.articulatedHand) { prefs.articulatedHand = it })
            addView(divider())
            addView(toggle("Guardian (experimental)", prefs.guardianEnabled) { prefs.guardianEnabled = it })
        }
        footerActionRow("Back", { goTo(PAGE_ROOM) }, "Next →", primaryRight = true) { goTo(PAGE_ACCESSIBILITY) }
    }

    // ---------------------------------------------------------------- P7: Accessibility

    private fun renderAccessibility() {
        bodyContainer.addView(label("Accessibility", 30f, 750))
        bodyContainer.addView(label("Seated mode is on by default. Hold Volume Down 1.5s for emergency exit.", 14f, 400, 0.78f).apply { setPadding(0, dp(4), 0, dp(16)) })

        card {
            addView(toggle("Seated mode (default)", prefs.seatedMode) { prefs.seatedMode = it })
            addView(divider())
            addView(toggle("High contrast panels", prefs.highContrast) { prefs.highContrast = it })
            addView(divider())
            addView(toggle("Left-handed layout", prefs.leftHanded) { prefs.leftHanded = it })
            addView(divider())
            addView(toggle("Reduced motion", prefs.reducedMotion) { prefs.reducedMotion = it })
        }
        bodyContainer.addView(button("Text size: ${prefs.textScalePct}%", false) {
            prefs.textScalePct = AccessibilityAndController.nextTextScalePct(prefs.textScalePct)
            renderPage()
        }, params(top = 2))
        footerActionRow("Back", { goTo(PAGE_OPTICS) }, "Next →", primaryRight = true) { goTo(PAGE_DIAGNOSTICS) }
    }

    // ---------------------------------------------------------------- P8: Diagnostics & Demo

    private fun renderDiagnostics() {
        bodyContainer.addView(label("Diagnostics & demo", 30f, 750))
        bodyContainer.addView(label("Optional tools for testing performance and sharing clips.", 14.5f, 400, 0.78f).apply { setPadding(0, dp(4), 0, dp(16)) })

        card {
            addView(toggle("Diagnostics overlay", prefs.diagnostics) { prefs.diagnostics = it })
            addView(divider())
            addView(toggle("Record 1080p demo video", prefs.demo) { prefs.demo = it })
        }
        bodyContainer.addView(button("Export last session log", false) {
            if (latestSessionLogFile().exists()) exportLogLauncher.launch("pix-session-log.csv")
            else Toast.makeText(this, "No session log yet. Enter VR once first.", Toast.LENGTH_SHORT).show()
        }, params(top = 2))
        footerActionRow("Back", { goTo(PAGE_ACCESSIBILITY) }, "Next →", primaryRight = true) { goTo(PAGE_READY) }
    }

    // ---------------------------------------------------------------- P9: Ready

    private fun renderReady(report: PixBridge.CapabilityReport?) {
        val bridgeOk = report?.bridgeReady == true
        val camOk = report?.cameraPermission == true
        maybeAddDisableAccessibilityReminder()
        bodyContainer.addView(heroBadge(if (bridgeOk && camOk) "✓" else "VR", bridgeOk && camOk))
        bodyContainer.addView(label("Ready to enter Pix", 32f, 750).apply { gravity = Gravity.CENTER })
        bodyContainer.addView(label("Place your phone inside your headset when ready.", 15f, 400, 0.78f).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(20))
        })

        card {
            addView(statusRow("Camera", if (camOk) "Ready" else "Skipped", camOk) { goTo(PAGE_CAMERA) })
            addView(divider())
            addView(statusRow("Pix Bridge", if (bridgeOk) "Ready · UID 2000" else "Off", bridgeOk) { goTo(PAGE_BRIDGE) })
            addView(divider())
            val inputLabel = when {
                prefs.hands && prefs.dwell -> "Hands + Gaze"
                prefs.hands -> "Hands"
                prefs.dwell -> "Gaze"
                else -> "Button / Controller"
            }
            addView(statusRow("Input", inputLabel, true) { goTo(PAGE_INPUT) })
            addView(divider())
            val preset = PerformanceProfile.fromOrdinal(prefs.perfProfileOrdinal)
            addView(statusRow("Profile", preset.label, true) { goTo(PAGE_OPTICS) })
        }

        footerContainer.addView(button("Start VR", true) { enter(true) }, params())
        footerActionRow("Back", { goTo(PAGE_DIAGNOSTICS) }, "Try without headset") { enter(false) }
    }

    // ---------------------------------------------------------------- Navigation / Helpers

    private fun enter(stereo: Boolean) {
        if (prefs.room && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            pendingStereo = stereo
            pendingLaunchCamera = true
            cameraForWizard.launch(Manifest.permission.CAMERA)
        } else {
            launch(stereo)
        }
    }

    private fun launch(stereo: Boolean) {
        prefs.stereo = stereo
        startActivity(Intent(this, VrActivity::class.java))
    }

    private fun latestSessionLogFile(): java.io.File {
        val dir = getExternalFilesDir("logs") ?: filesDir.resolve("logs")
        return dir.resolve("session-latest.log")
    }

    private fun prettyArStatus(raw: String): String = when (raw) {
        "SUPPORTED_INSTALLED" -> "Ready"
        "SUPPORTED_NOT_INSTALLED", "SUPPORTED_APK_TOO_OLD" -> "Update needed"
        "UNSUPPORTED_DEVICE_NOT_CAPABLE" -> "Not supported"
        else -> raw.lowercase().replace('_', ' ')
    }

    // ---------------------------------------------------------------- UI Primitives

    private fun card(build: LinearLayout.() -> Unit) {
        val view = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(16))
            background = GradientDrawable().apply {
                cornerRadius = dp(24).toFloat()
                setColor(0x24FFFFFF)
                setStroke(dp(1), 0x30FFFFFF)
            }
            build()
        }
        bodyContainer.addView(view, params(bottom = 12))
    }

    private fun heroBadge(text: String, ok: Boolean): View = label(text, if (text.length == 1) 34f else 18f, 800).apply {
        gravity = Gravity.CENTER
        setTextColor(if (ok) 0xFF0E291A.toInt() else Color.WHITE)
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (ok) 0xFF5CE1A0.toInt() else 0x33FFFFFF)
        }
        layoutParams = LinearLayout.LayoutParams(dp(84), dp(84)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setMargins(0, dp(20), 0, dp(18))
        }
    }

    private fun statusRow(title: String, value: String, ok: Boolean, onClick: () -> Unit): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(10))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
            val dot = View(this@StartActivity).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (ok) 0xFF34C759.toInt() else 0xFFFFC14D.toInt())
                }
            }
            addView(dot, LinearLayout.LayoutParams(dp(10), dp(10)))
            addView(label(title, 16f, 600).apply { setPadding(dp(12), 0, 0, 0) }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(label("$value  ›", 14f, 600, if (ok) 0.9f else 0.8f))
        }

    private fun bulletLine(text: String): View = label("•  $text", 14.5f, 450, 0.88f).apply {
        setPadding(0, dp(5), 0, dp(5))
    }

    private fun stepChip(num: String, text: String): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(7), 0, dp(7))
        val badge = label(num, 13f, 750).apply {
            gravity = Gravity.CENTER
            setTextColor(0xFF1C2433.toInt())
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE) }
        }
        addView(badge, LinearLayout.LayoutParams(dp(26), dp(26)))
        addView(label(text, 15f, 550, 0.92f).apply { setPadding(dp(12), 0, 0, 0) }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
    }

    private fun divider(): View = View(this).apply {
        setBackgroundColor(0x1EFFFFFF)
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, dp(1)).apply { setMargins(0, dp(2), 0, dp(2)) }
    }

    private fun label(value: String, size: Float, weight: Int, alpha: Float = 1f) = TextView(this).apply {
        text = value
        textSize = size
        typeface = resources.getFont(R.font.inter)
        fontVariationSettings = "'wght' $weight"
        setTextColor(Color.argb((alpha * 255).toInt(), 255, 255, 255))
        setLineSpacing(0f, 1.12f)
    }

    private fun button(value: String, primary: Boolean, action: () -> Unit): View = label(value, 16.5f, 650).apply {
        gravity = Gravity.CENTER
        minHeight = dp(56)
        if (primary) setTextColor(0xFF1C2433.toInt())
        val shape = GradientDrawable().apply {
            cornerRadius = dp(28).toFloat()
            setColor(if (primary) Color.WHITE else 0x30FFFFFF)
        }
        background = RippleDrawable(ColorStateList.valueOf(0x33000000), shape, null)
        isClickable = true
        isFocusable = true
        setOnClickListener { action() }
    }

    private fun ghostButton(value: String, action: () -> Unit): View = label(value, 14f, 600, 0.8f).apply {
        gravity = Gravity.CENTER
        minHeight = dp(44)
        isClickable = true
        isFocusable = true
        setOnClickListener { action() }
    }

    private fun footerActionRow(
        leftLabel: String,
        leftAction: () -> Unit,
        rightLabel: String,
        primaryRight: Boolean = false,
        rightAction: () -> Unit,
    ) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(button(leftLabel, false, leftAction), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(
                button(rightLabel, primaryRight, rightAction),
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1.35f).apply { marginStart = dp(10) },
            )
        }
        footerContainer.addView(row, params(top = 8))
    }

    @Suppress("UseSwitchCompatOrMaterialCode")
    private fun toggle(title: String, value: Boolean, change: (Boolean) -> Unit): View = Switch(this).apply {
        text = title
        textSize = 15.5f
        typeface = resources.getFont(R.font.inter)
        setTextColor(Color.WHITE)
        minHeight = dp(52)
        isChecked = value
        thumbTintList = ColorStateList.valueOf(Color.WHITE)
        trackTintList = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(0xFF34C759.toInt(), 0x77FFFFFF),
        )
        setOnCheckedChangeListener { _, checked -> change(checked) }
    }

    private fun params(top: Int = 0, bottom: Int = 0) =
        LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(0, dp(top), 0, dp(bottom)) }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val KEY_PAGE = "pix_wizard_page"
        const val PAGE_STATUS = 0
        const val PAGE_CAMERA = 1
        const val PAGE_BRIDGE = 2
        const val PAGE_INPUT = 3
        const val PAGE_ROOM = 4
        const val PAGE_OPTICS = 5
        const val PAGE_ACCESSIBILITY = 6
        const val PAGE_DIAGNOSTICS = 7
        const val PAGE_READY = 8
        const val PAGE_COUNT = 9

        val PAGE_TITLES = arrayOf(
            "Status", "Camera", "Pix Bridge", "Input", "Room",
            "Optics", "Accessibility", "Diagnostics", "Ready",
        )
        val BUSY_PHASES = setOf(
            PixPairingCoordinator.Phase.PAIRING,
            PixPairingCoordinator.Phase.CONNECTING,
            PixPairingCoordinator.Phase.STARTING_SERVER,
            PixPairingCoordinator.Phase.VERIFYING,
        )
    }
}
