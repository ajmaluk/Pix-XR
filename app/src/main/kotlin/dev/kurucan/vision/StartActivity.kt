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
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    override fun onDestroy() {
        runCatching { Shizuku.removeBinderReceivedListener(binderReady) }
        runCatching { Shizuku.removeBinderDeadListener(binderDead) }
        runCatching { Shizuku.removeRequestPermissionResultListener(permission) }
        super.onDestroy()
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
            val state = runCatching { ShellClient.state(this@StartActivity) }.getOrDefault(ShellClient.State.NOT_RUNNING)
            addView(label("App windows", 18f, 650))
            val (message, action) = when (state) {
                ShellClient.State.NOT_INSTALLED -> "Opening apps inside VR requires the free Shizuku app. No root needed." to "Install Shizuku"
                ShellClient.State.NOT_RUNNING -> "Shizuku is installed but not running. Open it and complete “Start via Wireless debugging”. You need to repeat this after every reboot." to "Open Shizuku"
                ShellClient.State.NO_PERMISSION -> "Shizuku is running. Last step: grant this app permission." to "Grant permission"
                ShellClient.State.READY -> "Ready. Your apps will open as windows inside VR." to null
            }
            addView(label(message, 15f, 400, 0.8f).apply { setPadding(0, dp(6), 0, 0) })
            if (action != null) addView(button(action, false) { resolve(state) }, params(top = 14))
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
