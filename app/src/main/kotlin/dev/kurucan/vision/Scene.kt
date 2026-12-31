package dev.kurucan.vision

import android.content.Context
import android.opengl.GLES11Ext
import android.opengl.GLES30.*
import android.opengl.Matrix
import android.os.SystemClock
import android.view.KeyEvent
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin

/** The whole UI: home view, app windows, pointer. Runs only on the GL thread. */
class Scene(
    private val appContext: Context,
    private val prefs: Prefs,
    private val shell: ShellClient,
    private val thermal: ThermalGuard,
    private val room: Room,
    private val host: Host,
) {
    interface Host {
        /** Creates the virtual display and launches the app in the background. */
        fun openWindow(window: AppWindow)
        fun closeWindow(window: AppWindow)
        fun launchOnPhone(component: String)
        fun settingsChanged()
        fun recenter()
        fun rescan()
        /** Retries if the shell service hasn't started. */
        fun reconnect()
        fun volume(step: Int): String
        fun captureScreenshot()
        fun openMedia(item: MediaLibrary.Item)
        fun exit()
    }

    private enum class Tab { APPS, ENVIRONMENTS, SETTINGS, HUB }
    private enum class HubSection(val label: String) { ALERTS("Alerts"), FILES("Files"), COMMANDS("EN/ML"), ANCHORS("Anchors") }

    private val quad = Program(Shaders.QUAD_V, Shaders.quadF(false))
    private val quadExternal = Program(Shaders.QUAD_V, Shaders.quadF(true))
    private val unit = Gl.buffer(floatArrayOf(-.5f, -.5f, .5f, -.5f, -.5f, .5f, .5f, .5f))
    val environment = Environment(::drawUnit)
    private val text = TextPainter(appContext)

    private val home = Panel(dist = 2f)
    private val tabs = Panel(yaw = 29f, dist = 2f)
    private val status = Panel(pitch = 19.5f, dist = 2f)
    private val debugOverlay = Panel(yaw = -19f, pitch = 29f, dist = 1.95f)
    private var debugOverlayText = ""
    private val toast = Panel(pitch = -17f, dist = 1.5f)
    private val scan = Panel(pitch = -11f, dist = 1.6f)
    private val minimap = Panel(yaw = -24f, pitch = -14f, dist = 1.7f)
    private var minimapVisible = false
    private var minimapTick = 0L
    private val keyboardPanel = Panel(pitch = -22f, dist = 1.45f)
    private val virtualKeyboard = VirtualKeyboard()
    private val keyboardKeyMap = HashMap<Element, VirtualKeyboard.KeyDef>()
    private var keyboardVisible = false
    /** Small menu that opens above the hand when the palm faces the user. */
    private val wrist = Panel(dist = 1.2f)
    private var wristUntil = 0L
    private var palmSince = 0L
    /** Window in cinema mode and its previous placement (position, yaw, pitch, scale, distance, moved by user). */
    private var cinema: AppWindow? = null
    private var cinemaBack = FloatArray(8)
    /** Share of the real world turned into the virtual environment (percent). */
    private var immersion = 0
    private var scanning = false
    private var scanShown = -1
    private var toastText = ""
    private val wallProgram = Program(Shaders.WALL_V, Shaders.WALL_F)
    private var wallAlpha = 0f
    private var toastUntil = 0L
    private var apps: List<AppEntry> = emptyList()
    private var tab = Tab.APPS
    private var page = 0
    private var pageAnim = 0f
    private var pageCount = 1
    private var statusText = ""
    private val thumbnails = IntArray(3)

    private val windows = ArrayList<AppWindow>()
    private val windowLifecycle = WindowLifecycle(maxWindows = MAX_WINDOWS)
    private val workspaceStore = WorkspaceStore().also { it.loadFrom(prefs.workspacesData) }
    private val anchorStore = SpatialAnchorStore().also { it.loadFrom(prefs.anchorsData) }
    val notifications = NotificationsPanel()
    private val sphereRenderer = SphereRenderer()
    private var hubSection = HubSection.ALERTS
    private var cachedMedia: List<MediaLibrary.Item> = emptyList()
    private var currentSbsEye = -1
    private var palmSummonFired = false
    private var focused: AppWindow? = null
    private var homeVisible = true
    private var waiting: AppEntry? = null

    // Pointer
    private class Hit(val panel: Panel, val element: Element?, val x: Float, val y: Float, val t: Float)

    val inputArbiter = InputArbiter()
    private var activePinchSource = InputArbiter.Source.HAND
    private var lastStereo = true
    private val ray = floatArrayOf(0f, 0f, -1f)
    private var pointerActive = true
    private var hit: Hit? = null
    private var pressed: Hit? = null
    private var isDown = false
    private var downAt = 0L
    private var longFired = false
    private var swiped = false
    private var grabYaw = 0f
    private var grabPitch = 0f
    private class GrabSnapshot(
        val window: AppWindow,
        val pos: FloatArray,
        val targetPos: FloatArray,
        val yaw: Float,
        val targetYaw: Float,
        val pitch: Float,
        val targetPitch: Float,
        val scale: Float,
        val targetScale: Float,
        val distance: Float,
        val movedByUser: Boolean,
    )

    private var grabDistance = 2f
    private var grabBackup: GrabSnapshot? = null
    private val grabController = GrabController()
    private var pressYaw = 0f
    private var pressPitch = 0f
    /** Head position in the room. */
    private val eye = FloatArray(3)
    // Hand: the target arrives from the camera at ~30/s; the pointer eases toward it every frame.
    private var handSeen = false
    private var handFresh = false
    private var handPressed = false
    private var closeness = 0f
    private val tipTarget = FloatArray(10)
    private val tips = FloatArray(10)
    private val handJoints = FloatArray(HandSkeleton.LANDMARK_COUNT * 2)
    private val smoothJoints = FloatArray(HandSkeleton.LANDMARK_COUNT * 2)
    private var hasSmoothJoints = false
    private var hasHandJoints = false
    private val oneEuroX = OneEuroFilter()
    private val oneEuroY = OneEuroFilter()
    private val doublePinch = HandGestureExtras.DoublePinchDetector()
    private val trackingRecovery = TrackingRecovery()
    private var immersionMode = ImmersionModes.Mode.STANDARD
    private val sessionStartedAtMs = SystemClock.uptimeMillis()
    private var passthroughState = PassthroughState.State.OFF
    private var guardianStatus = ExperimentalGuardian.Status(ExperimentalGuardian.AlertLevel.OFF, 0f, ExperimentalGuardian.SEATED_RADIUS_M, 0f)
    private val guardianOrigin = FloatArray(3)
    private var guardianOriginSet = false
    private val handNow = FloatArray(2)
    private val handPressAt = FloatArray(2)
    /** Where the user aimed before the fingers started closing; the click goes there. */
    private val aimAt = FloatArray(2)
    private var aimTime = 0L
    private val handShift = FloatArray(2)
    private var handDepth = 0f
    private var depthAtPress = 0f
    private var hand2Seen = false
    private var hand2Closeness = 0f
    private var hand2Depth = 0f
    private var hand2Pinched = false
    private val tips2 = FloatArray(10)
    private val directTap = HandInteraction.DirectTapDetector()
    private val twoHandResize = HandInteraction.TwoHandResizeController()
    private var twoHandTarget: AppWindow? = null
    private val rayDirScratch = FloatArray(3)
    private val headNow = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
    private val handCapturePose = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
    private var handCapturePoseValid = false
    private var handCaptureTimeNs = 0L
    var capturePoseFallbacks = 0L
        private set
    private var headGaze = false
    private var gazeStart: FloatArray? = null
    private var dwell = 0f
    private var dwellElement: Element? = null
    private val dwellRay = FloatArray(3)
    private var dwellSpent = false

    private val handMeshProg = runCatching { Program(Shaders.HAND_MESH_V, Shaders.HAND_MESH_F) }.getOrNull()
    private val handJointPts = FloatArray(HandSkeleton.LANDMARK_COUNT * 3)
    private val handMeshVerts = FloatArray(220 * 3 * 3) // max 220 triangles * 3 verts * xyz
    private val handMeshBuf = java.nio.ByteBuffer.allocateDirect(handMeshVerts.size * 4)
        .order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer()
    private val skelA = FloatArray(3)
    private val skelB = FloatArray(3)
    private val gridBaseM = FloatArray(16)
    private val gridTmpM = FloatArray(16)
    private var lastReleaseWasEmptySpace = false
    private val tmp = FloatArray(3)
    private val model = FloatArray(16)
    private val headInv = FloatArray(16)
    private val identity = FloatArray(16).also { Matrix.setIdentityM(it, 0) }

    init {
        for (i in thumbnails.indices) thumbnails[i] = environment.thumbnail(i)
        environment.select(prefs.environment)
        buildTabs()
        buildHome()
    }

    // ---------------------------------------------------------------- UI construction

    fun setApps(list: List<AppEntry>) {
        apps = list
        buildHome()
    }

    private fun a11y() = AccessibilityAndController.AccessibilityConfig(
        seatedMode = prefs.seatedMode,
        highContrast = prefs.highContrast,
        textScalePct = prefs.textScalePct,
        leftHanded = prefs.leftHanded,
        reducedMotion = prefs.reducedMotion,
        dwellEnabled = prefs.dwell,
    )

    private fun label(panel: Panel, value: String, x: Float, y: Float, em: Float, weight: Int = 500, maxEm: Float = 40f, align: Float = 0f, alpha: Float = 1f): Element {
        val scaledEm = em * a11y().textScale
        val t = text.text(value, weight, maxEm)
        val h = scaledEm * t.height / TextPainter.PX
        val w = h * t.width / t.height
        return panel.add(Element(x - align * w / 2f, y, w, h, Shaders.IMAGE).apply {
            tex = t.id
            color = floatArrayOf(1f, 1f, 1f, alpha)
        })
    }

    private fun button(panel: Panel, glyph: Glyph, x: Float, y: Float, size: Float, selected: Boolean = false, glass: Boolean = false, action: () -> Unit) {
        val base = if (glass) Element(x, y, size, size, Shaders.GLASS).apply { color = floatArrayOf(0f, 0f, 0f, 0f) }
        else Element(x, y, size, size, Shaders.SOLID).apply { color = floatArrayOf(1f, 1f, 1f, if (selected) 0.28f else 0f) }
        base.radius = size / 2
        base.onClick = action
        panel.add(base)
        panel.add(Element(x, y, size * 0.5f, size * 0.5f, Shaders.IMAGE).apply { tex = text.glyph(glyph).id; z = 0.008f })
    }

    private fun buildTabs(): Unit = tabs.rebuild {
        tabs.add(Element(0f, 0f, 0.19f, 0.88f, Shaders.GLASS).apply { radius = 0.095f; color = floatArrayOf(0f, 0f, 0f, 0f) })
        button(tabs, Glyph.APPS, 0f, 0.33f, 0.145f, tab == Tab.APPS) { show(Tab.APPS) }
        button(tabs, Glyph.ENVIRONMENT, 0f, 0.165f, 0.145f, tab == Tab.ENVIRONMENTS) { show(Tab.ENVIRONMENTS) }
        button(tabs, Glyph.MORE, 0f, 0f, 0.145f, tab == Tab.HUB) {
            cachedMedia = MediaLibrary.loadRecent(appContext)
            show(Tab.HUB)
        }
        button(tabs, Glyph.SETTINGS, 0f, -0.165f, 0.145f, tab == Tab.SETTINGS) { show(Tab.SETTINGS) }
        button(tabs, Glyph.EXIT, 0f, -0.33f, 0.145f) { host.exit() }
    }

    private fun show(next: Tab) {
        tab = next
        buildTabs()
        home.elements.clear()
        home.alpha = 0f
        buildHome()
    }

    private fun buildHome(): Unit = home.rebuild {
        when (tab) {
            Tab.APPS -> buildApps()
            Tab.ENVIRONMENTS -> buildEnvironments()
            Tab.SETTINGS -> buildSettings()
            Tab.HUB -> buildHub()
        }
    }

    private fun buildHub() {
        val w = 1.44f
        home.add(Element(0f, 0f, w, 1.06f, Shaders.GLASS).apply { radius = 0.09f; color = floatArrayOf(0f, 0f, 0f, 0f) })
        // Sub-tab selector row: Alerts / Files / EN+ML / Anchors.
        val sy = 0.42f
        val segW = 0.31f
        val segStep = 0.335f
        HubSection.entries.forEachIndexed { i, sec ->
            val sx = (i - 1.5f) * segStep
            val sel = sec == hubSection
            val badge = if (sec == HubSection.ALERTS && notifications.unreadCount() > 0) " (${notifications.unreadCount()})" else ""
            home.add(Element(sx, sy, segW, 0.088f, Shaders.SOLID).apply {
                radius = 0.044f
                color = floatArrayOf(1f, 1f, 1f, if (sel) 0.32f else 0.11f)
                onClick = {
                    hubSection = sec
                    if (sec == HubSection.FILES) cachedMedia = MediaLibrary.loadRecent(appContext)
                    if (sec == HubSection.ALERTS) notifications.markAllRead()
                    buildHome()
                }
            })
            label(home, sec.label + badge, sx, sy, 0.036f, 650).z = 0.008f
        }
        when (hubSection) {
            HubSection.ALERTS -> {
                val items = notifications.list().take(6)
                if (items.isEmpty()) {
                    label(home, "No alerts yet", 0f, 0.05f, 0.045f, 500, alpha = 0.72f).z = 0.006f
                } else {
                    items.forEachIndexed { idx, entry ->
                        val ry = 0.25f - idx * 0.105f
                        label(home, "[${entry.kind.tag}] ${entry.text}", -w / 2 + 0.08f, ry, 0.034f, 500, 34f, align = -1f).z = 0.006f
                    }
                    home.add(Element(0f, -0.40f, 0.34f, 0.085f, Shaders.SOLID).apply {
                        radius = 0.0425f
                        color = floatArrayOf(1f, 1f, 1f, 0.16f)
                        onClick = { notifications.clear(); buildHome() }
                    })
                    label(home, "Clear all", 0f, -0.40f, 0.034f, 600).z = 0.008f
                }
            }
            HubSection.FILES -> {
                if (cachedMedia.isEmpty()) {
                    label(home, "No Pix screenshots, demos, or logs yet", 0f, 0.05f, 0.04f, 500, alpha = 0.72f).z = 0.006f
                } else {
                    cachedMedia.take(6).forEachIndexed { idx, item ->
                        val ry = 0.25f - idx * 0.11f
                        home.add(Element(0f, ry, w - 0.14f, 0.09f, Shaders.SOLID).apply {
                            radius = 0.045f
                            color = floatArrayOf(1f, 1f, 1f, 0.11f)
                            onClick = { host.openMedia(item) }
                        })
                        label(home, "[${item.kind.badge}] ${item.name.take(28)} · ${item.sizeLabel()}", -w / 2 + 0.12f, ry, 0.032f, 550, 36f, align = -1f).z = 0.008f
                    }
                }
            }
            HubSection.COMMANDS -> {
                label(home, "Offline command palette (mic opt-in future)", 0f, 0.29f, 0.031f, 500, 36f, alpha = 0.75f).z = 0.006f
                val chips = VoiceCommandRouter.QUICK_CHIPS
                val cols = 4
                chips.forEachIndexed { idx, chip ->
                    val r = idx / cols
                    val c = idx % cols
                    val cx = (c - 1.5f) * 0.335f
                    val cy = 0.15f - r * 0.15f
                    home.add(Element(cx, cy, 0.305f, 0.105f, Shaders.SOLID).apply {
                        radius = 0.0525f
                        color = if (chip.lang == "ML") floatArrayOf(0.35f, 0.75f, 0.95f, 0.22f) else floatArrayOf(1f, 1f, 1f, 0.14f)
                        onClick = { executeCommand(VoiceCommandRouter.route(chip.phrase)) }
                    })
                    label(home, chip.label, cx, cy, 0.034f, 600).z = 0.008f
                }
            }
            HubSection.ANCHORS -> {
                val saved = anchorStore.all().take(4)
                home.add(Element(-0.22f, 0.27f, 0.48f, 0.085f, Shaders.SOLID).apply {
                    radius = 0.0425f
                    color = floatArrayOf(0.32f, 0.78f, 0.50f, 0.30f)
                    onClick = { saveCurrentAnchors(); buildHome() }
                })
                label(home, "Save window anchor", -0.22f, 0.27f, 0.033f, 650).z = 0.008f
                home.add(Element(0.32f, 0.27f, 0.40f, 0.085f, Shaders.SOLID).apply {
                    radius = 0.0425f
                    color = floatArrayOf(1f, 1f, 1f, 0.15f)
                    onClick = { anchorStore.clear(); prefs.anchorsData = ""; toast("Anchors cleared"); buildHome() }
                })
                label(home, "Clear all", 0.32f, 0.27f, 0.033f, 600).z = 0.008f
                if (saved.isEmpty()) {
                    label(home, "No local room anchors saved yet", 0f, -0.05f, 0.04f, 500, alpha = 0.72f).z = 0.006f
                } else {
                    saved.forEachIndexed { idx, a ->
                        val ry = 0.10f - idx * 0.125f
                        home.add(Element(-0.08f, ry, 1.04f, 0.095f, Shaders.SOLID).apply {
                            radius = 0.0475f
                            color = floatArrayOf(1f, 1f, 1f, 0.12f)
                            onClick = { restoreAnchor(a) }
                        })
                        label(home, "${a.label} (${"%.1f".format(a.distanceM)}m)", -0.54f, ry, 0.034f, 550, 28f, align = -1f).z = 0.008f
                        home.add(Element(0.54f, ry, 0.12f, 0.095f, Shaders.SOLID).apply {
                            radius = 0.0475f
                            color = floatArrayOf(0.95f, 0.35f, 0.35f, 0.25f)
                            onClick = { anchorStore.remove(a.id); prefs.anchorsData = anchorStore.serialize(); buildHome() }
                        })
                        label(home, "×", 0.54f, ry, 0.04f, 700).z = 0.008f
                    }
                }
            }
        }
    }

    private fun saveCurrentAnchors() {
        val target = focused ?: windows.lastOrNull()
        if (target == null) {
            toast("Open a window first to anchor it")
            return
        }
        anchorStore.put(
            SpatialAnchorStore.AnchorRecord(
                id = target.app.component,
                name = target.app.label,
                component = target.app.component,
                label = target.app.label,
                x = target.panel.targetPos[0],
                y = target.panel.targetPos[1],
                z = target.panel.targetPos[2],
                yawDeg = target.panel.targetYaw,
                pitchDeg = target.panel.targetPitch,
                scale = target.panel.targetScale,
                distanceM = target.distance,
                createdAtMs = System.currentTimeMillis(),
            ),
        )
        prefs.anchorsData = anchorStore.serialize()
        toast("Saved local anchor: ${target.app.label}")
    }

    private fun restoreAnchor(a: SpatialAnchorStore.AnchorRecord) {
        val existing = windows.firstOrNull { it.app.component == a.component }
        if (existing != null) {
            existing.panel.targetPos[0] = a.x; existing.panel.targetPos[1] = a.y; existing.panel.targetPos[2] = a.z
            existing.panel.targetYaw = a.yawDeg; existing.panel.targetPitch = a.pitchDeg
            existing.panel.targetScale = a.scale; existing.distance = a.distanceM
            existing.movedByUser = true; existing.hidden = false
            setHome(false)
            toast("Restored anchor: ${a.label}")
            return
        }
        val entry = apps.firstOrNull { it.component == a.component }
        if (entry != null) open(entry) else toast("App not found: ${a.label}")
    }

    fun executeCommand(cmd: VoiceCommandRouter.Command) {
        when (cmd) {
            VoiceCommandRouter.Command.Home -> setHome(true)
            VoiceCommandRouter.Command.CloseFocused -> focused?.let(::close) ?: toast("No active window")
            VoiceCommandRouter.Command.Recenter -> host.recenter()
            VoiceCommandRouter.Command.Screenshot -> host.captureScreenshot()
            VoiceCommandRouter.Command.ToggleCinema -> {
                val next = if (immersionMode == ImmersionModes.Mode.CINEMA) ImmersionModes.Mode.STANDARD else ImmersionModes.Mode.CINEMA
                applyImmersionMode(next)
            }
            VoiceCommandRouter.Command.ToggleMinimap -> toggleMinimap()
            VoiceCommandRouter.Command.ToggleKeyboard -> toggleKeyboard()
            VoiceCommandRouter.Command.Summon -> if (windows.isNotEmpty()) summonFocused() else toast("No open window")
            VoiceCommandRouter.Command.OpenBrowser -> {
                HudWidgets.findQuickApp(apps, HudWidgets.QuickKind.BROWSER)?.let(::open) ?: toast("Browser not found")
            }
            VoiceCommandRouter.Command.OpenFiles -> {
                cachedMedia = MediaLibrary.loadRecent(appContext)
                hubSection = HubSection.FILES
                show(Tab.HUB)
            }
            VoiceCommandRouter.Command.Unknown -> toast("Command not recognized")
        }
    }

    private fun buildApps() {
        if (apps.isEmpty()) {
            label(home, "Loading apps…", 0f, 0f, 0.05f)
            return
        }
        val pages = apps.chunked(PER_PAGE)
        pageCount = pages.size
        page = page.coerceIn(0, pageCount - 1)
        pages.forEachIndexed { p, list ->
            list.forEachIndexed { i, app ->
                val (gx, gy) = slot(i)
                if (app.backTex == 0) {
                    app.backTex = Gl.texture(app.back)
                    app.frontTex = Gl.texture(app.front)
                }
                home.add(Element(gx, gy + 0.03f, 0.205f, 0.205f, Shaders.IMAGE).apply {
                    radius = 0.1025f
                    tex = app.backTex
                    front = app.frontTex
                    lift = 0.07f
                    hitPad = 0.03f
                    page = p
                    onClick = { open(app) }
                    onLong = { host.launchOnPhone(app.component) }
                })
                label(home, app.label, gx, gy - 0.115f, 0.037f, 550, 7.6f).page = p
            }
        }
        if (pageCount > 1) {
            // Initials instead of page dots: jump straight to a page in a long list.
            val step = minOf(0.105f, 1.5f / pageCount)
            home.add(Element(0f, -0.60f, step * pageCount + 0.05f, 0.105f, Shaders.GLASS).apply { radius = 0.0525f; color = floatArrayOf(0f, 0f, 0f, 0f) })
            pages.forEachIndexed { p, list ->
                val x = (p - (pageCount - 1) / 2f) * step
                home.add(Element(x, -0.60f, step * 0.92f, 0.085f, Shaders.SOLID).apply {
                    radius = 0.0425f
                    color = floatArrayOf(1f, 1f, 1f, if (p == page) 0.3f else 0f)
                    onClick = { goTo(p) }
                })
                label(home, list.first().label.take(1).uppercase(Locale.getDefault()), x, -0.60f, 0.042f, 600).z = 0.005f
            }
        }
    }

    /** Pages wrap around: going back from the first page lands on the last, and forward from the last lands on the first. */
    private fun goTo(target: Int) {
        if (pageCount <= 1) return
        val next = ((target % pageCount) + pageCount) % pageCount
        if (next == page) return
        // When wrapping, don't slide past every page: the new page enters from one side.
        if (target < 0) pageAnim = next + 1f
        else if (target >= pageCount) pageAnim = next - 1f
        page = next
        buildHome()
    }

    private fun buildEnvironments() {
        val names = listOf("Lake", "Moon", "Dunes", "Real world")
        for (i in 0..3) {
            val x = if (i % 2 == 0) -0.33f else 0.33f
            val y = if (i < 2) 0.27f else -0.22f
            val card = if (i < 3) Element(x, y, 0.6f, 0.375f, Shaders.IMAGE).apply { tex = thumbnails[i] }
            else Element(x, y, 0.6f, 0.375f, Shaders.GLASS).apply { color = floatArrayOf(0f, 0f, 0f, 0f) }
            card.radius = 0.06f
            card.lift = 0.05f
            card.onClick = {
                prefs.environment = i
                environment.select(i)
                if (i != Environment.CAMERA) { immersion = 0; environment.immersion = 0f }
                host.settingsChanged()
                buildHome()
            }
            home.add(card)
            val selected = prefs.environment == i
            label(home, if (selected) "● ${names[i]}" else names[i], x, y - 0.125f, 0.045f, 650).apply { z = 0.01f; lift = 0.05f }
        }
        if (prefs.environment == Environment.CAMERA) {
            // Gradually turns the real world into the selected landscape.
            val y = -0.56f
            home.add(Element(0f, y, 1.26f, 0.14f, Shaders.GLASS).apply { radius = 0.07f; color = floatArrayOf(0f, 0f, 0f, 0f) })
            label(home, "Blend", -0.57f, y, 0.042f, 600, align = -1f).z = 0.005f
            for ((k, name) in listOf("Lake", "Moon", "Dunes").withIndex()) {
                val x = -0.2f + k * 0.17f
                home.add(Element(x, y, 0.15f, 0.085f, Shaders.SOLID).apply {
                    radius = 0.0425f
                    color = floatArrayOf(1f, 1f, 1f, if (prefs.blendKind == k) 0.32f else 0.1f)
                    hitPad = 0.01f
                    onClick = {
                        prefs.blendKind = k
                        environment.immersionKind = k
                        if (immersion == 0) setImmersion(50)
                        buildHome()
                    }
                })
                label(home, name, x, y, 0.036f, 600).z = 0.008f
            }
            for ((glyph, x, d) in listOf(Triple(Glyph.MINUS, 0.3f, -25), Triple(Glyph.PLUS, 0.55f, 25))) {
                home.add(Element(x, y, 0.095f, 0.095f, Shaders.SOLID).apply {
                    radius = 0.0475f
                    color = floatArrayOf(1f, 1f, 1f, 0.14f)
                    hitPad = 0.012f
                    onClick = { setImmersion(immersion + d); buildHome() }
                })
                home.add(Element(x, y, 0.048f, 0.048f, Shaders.IMAGE).apply { tex = text.glyph(glyph).id; z = 0.008f })
            }
            label(home, "$immersion%", 0.425f, y, 0.04f, 650).z = 0.005f
        }
        // Saved room layouts (save/restore window poses across curated spatial presets).
        val ly = if (prefs.environment == Environment.CAMERA) -0.73f else -0.58f
        val presets = WorkspaceStore.DEFAULT_PRESETS
        home.add(Element(0f, ly, 1.46f, 0.125f, Shaders.GLASS).apply { radius = 0.0625f; color = floatArrayOf(0f, 0f, 0f, 0f) })
        val step = 0.275f
        presets.forEachIndexed { i, preset ->
            val base = (i - (presets.size - 1) / 2f) * step
            val saved = workspaceStore.get(preset) != null
            home.add(Element(base - 0.02f, ly, 0.185f, 0.078f, Shaders.SOLID).apply {
                radius = 0.039f
                color = floatArrayOf(1f, 1f, 1f, if (saved) 0.30f else 0.12f)
                onClick = {
                    if (saved) restoreWorkspace(preset) else saveWorkspace(preset)
                    buildHome()
                }
            })
            label(home, preset, base - 0.02f, ly, 0.026f, 600).z = 0.008f
            home.add(Element(base + 0.095f, ly, 0.048f, 0.078f, Shaders.SOLID).apply {
                radius = 0.024f
                color = floatArrayOf(0.35f, 0.78f, 0.50f, 0.26f)
                onClick = { saveWorkspace(preset); buildHome() }
            })
            label(home, "S", base + 0.095f, ly, 0.024f, 650).z = 0.008f
        }
    }

    fun saveWorkspace(name: String) {
        val snap = WorkspaceStore.LayoutSnapshot(
            name = name,
            environment = prefs.environment,
            savedAtMs = System.currentTimeMillis(),
            windows = windows.map { w ->
                WorkspaceStore.WindowPoseRecord(
                    component = w.app.component,
                    label = w.app.label,
                    x = w.panel.targetPos[0],
                    y = w.panel.targetPos[1],
                    z = w.panel.targetPos[2],
                    yawDeg = w.panel.targetYaw,
                    pitchDeg = w.panel.targetPitch,
                    scale = w.panel.targetScale,
                    distanceM = w.distance,
                    pixelW = w.pixelW,
                    pixelH = w.pixelH,
                    pinned = w.pinned,
                    hidden = w.hidden,
                    axisLock = w.axisLock,
                    tiltLock = w.tiltLock,
                )
            },
        )
        workspaceStore.save(snap)
        prefs.workspacesData = workspaceStore.serialize()
        toast("Saved layout: $name (${snap.windows.size} win)")
    }

    fun restoreWorkspace(name: String) {
        val snap = workspaceStore.get(name) ?: run {
            toast("No saved layout: $name")
            return
        }
        prefs.environment = snap.environment
        environment.select(snap.environment)
        for (rec in snap.windows) {
            val existing = windows.firstOrNull { it.app.component == rec.component }
            val win = existing ?: run {
                val entry = apps.firstOrNull { it.component == rec.component } ?: continue
                open(entry)
                windows.firstOrNull { it.app.component == rec.component } ?: continue
            }
            win.panel.targetPos[0] = rec.x
            win.panel.targetPos[1] = rec.y
            win.panel.targetPos[2] = rec.z
            win.panel.targetYaw = rec.yawDeg
            win.panel.targetPitch = rec.pitchDeg
            win.panel.targetScale = rec.scale
            win.distance = rec.distanceM
            win.pinned = rec.pinned
            win.axisLock = rec.axisLock
            win.tiltLock = rec.tiltLock
            win.movedByUser = true
            win.worldLocked = true
            win.panel.settle()
            setWindowHidden(win, rec.hidden)
            buildWindow(win)
        }
        host.settingsChanged()
        toast("Restored layout: $name")
    }

    /** How much of the real world turns into the landscape; when raised from 0 it starts from the current gaze direction. */
    private fun setImmersion(percent: Int) {
        val next = percent.coerceIn(0, 100)
        if (prefs.environment != Environment.CAMERA) return
        if (immersion == 0 && next > 0) environment.immersionToward(deg(atan2(headNow[8], headNow[10])))
        immersion = next
        environment.immersionKind = prefs.blendKind
        environment.immersion = next / 100f
    }

    private fun applyImmersionMode(next: ImmersionModes.Mode) {
        val prevPause = immersionMode.pauseSecondaryWindows
        immersionMode = next
        environment.dim = next.envDim
        if (next.pauseSecondaryWindows != prevPause && windows.size > 1) {
            val active = focused ?: windows.lastOrNull()
            for (w in windows) {
                if (w !== active) {
                    shell.call { it.setSurface(w.displayId, if (next.pauseSecondaryWindows) null else w.surface) }
                }
            }
        }
        toast("Mode: ${next.label}")
    }

    private fun buildSettings() {
        val dev = prefs.devTools
        val rows = if (dev) 14 else 9
        val rowH = 0.080f
        val w = 1.38f
        home.add(Element(0f, 0f, w, rows * rowH + 0.08f, Shaders.GLASS).apply { radius = 0.09f; color = floatArrayOf(0f, 0f, 0f, 0f) })
        var index = 0
        fun rowY() = ((rows - 1) / 2f - index++) * rowH
        fun changed() {
            host.settingsChanged()
            buildHome()
        }
        fun toggle(title: String, value: Boolean, set: (Boolean) -> Unit) {
            val y = rowY()
            label(home, title, -w / 2 + 0.09f, y, 0.047f, align = -1f).z = 0.005f
            home.add(Element(w / 2 - 0.15f, y, 0.15f, 0.085f, Shaders.SOLID).apply {
                radius = 0.0425f
                color = if (value) floatArrayOf(0.2f, 0.78f, 0.35f, 1f) else floatArrayOf(1f, 1f, 1f, 0.18f)
                hitPad = 0.02f
                onClick = { set(!value); changed() }
            })
            home.add(Element(w / 2 - 0.15f + if (value) 0.0325f else -0.0325f, y, 0.07f, 0.07f, Shaders.SOLID).apply { radius = 0.035f; z = 0.01f })
        }
        fun stepper(title: String, value: String, change: (Int) -> Unit) {
            val y = rowY()
            label(home, title, -w / 2 + 0.09f, y, 0.047f, align = -1f).z = 0.005f
            for ((glyph, x, d) in listOf(Triple(Glyph.MINUS, w / 2 - 0.40f, -1), Triple(Glyph.PLUS, w / 2 - 0.12f, 1))) {
                home.add(Element(x, y, 0.1f, 0.1f, Shaders.SOLID).apply {
                    radius = 0.05f
                    color = floatArrayOf(1f, 1f, 1f, 0.14f)
                    hitPad = 0.012f
                    onClick = { change(d); changed() }
                })
                home.add(Element(x, y, 0.05f, 0.05f, Shaders.IMAGE).apply { tex = text.glyph(glyph).id; z = 0.008f })
            }
            label(home, value, w / 2 - 0.26f, y, 0.042f, 600).z = 0.005f
        }
        toggle("Gaze to select", prefs.dwell) { prefs.dwell = it }
        toggle("Hand tracking (pinch)", prefs.hands) { prefs.hands = it }
        stepper("Volume", host.volume(0)) { host.volume(it) }
        stepper("Eye distance (IPD)", "${prefs.ipdMm} mm") { prefs.ipdMm += it }
        stepper("Field of view", "${100 * 42 / prefs.lensMm}%") { prefs.lensMm -= it * 2 }
        val perfPreset = PerformanceProfile.fromOrdinal(prefs.perfProfileOrdinal)
        stepper("Profile", perfPreset.label) { d ->
            val next = if (d >= 0) PerformanceProfile.next(perfPreset) else PerformanceProfile.Preset.entries[(perfPreset.ordinal + PerformanceProfile.Preset.entries.size - 1) % PerformanceProfile.Preset.entries.size]
            prefs.perfProfileOrdinal = next.ordinal
        }
        stepper("Mode", immersionMode.label) { d ->
            val entries = ImmersionModes.Mode.entries
            val next = entries[(immersionMode.ordinal + if (d >= 0) 1 else entries.size - 1) % entries.size]
            applyImmersionMode(next)
        }
        val y = rowY()
        home.add(Element(-0.32f, y, 0.50f, 0.095f, Shaders.SOLID).apply {
            radius = 0.0475f
            color = floatArrayOf(1f, 1f, 1f, 0.16f)
            onClick = { host.recenter() }
        })
        label(home, "Recenter", -0.32f, y, 0.042f, 600).z = 0.008f
        home.add(Element(0.32f, y, 0.50f, 0.095f, Shaders.SOLID).apply {
            radius = 0.0475f
            color = floatArrayOf(1f, 1f, 1f, 0.16f)
            onClick = { host.captureScreenshot() }
        })
        label(home, "Screenshot", 0.32f, y, 0.042f, 600).z = 0.008f
        toggle("Developer tools", dev) { prefs.devTools = it }
        if (dev) {
            toggle("Diagnostics HUD", prefs.diagnostics) { prefs.diagnostics = it }
            toggle("Calibration grid", prefs.calibrationGrid) { prefs.calibrationGrid = it }
            toggle("Record demo (1080p)", prefs.demo) { prefs.demo = it }
            toggle("Guardian (experimental)", prefs.guardianEnabled) { prefs.guardianEnabled = it }
            val y2 = rowY()
            home.add(Element(-0.32f, y2, 0.50f, 0.095f, Shaders.SOLID).apply {
                radius = 0.0475f
                color = floatArrayOf(1f, 1f, 1f, 0.16f)
                onClick = { if (windows.isNotEmpty()) summonFocused() else toast("Open an app first") }
            })
            label(home, "Summon app", -0.32f, y2, 0.040f, 600).z = 0.008f
            home.add(Element(0.32f, y2, 0.50f, 0.095f, Shaders.SOLID).apply {
                radius = 0.0475f
                color = floatArrayOf(1f, 1f, 1f, 0.16f)
                onClick = { if (room.active) host.rescan() else toast("Room scan is off") }
            })
            label(home, "Rescan room", 0.32f, y2, 0.040f, 600).z = 0.008f
        }
    }

    private fun refreshStatus() {
        val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date())
        val nowMs = SystemClock.uptimeMillis()
        passthroughState = PassthroughState.evaluate(
            realWorldSelected = prefs.environment == Environment.CAMERA,
            cameraAllowed = thermal.level < ThermalGuard.Level.HOT,
            thermalPaused = thermal.level >= ThermalGuard.Level.HOT,
            arCoreActive = room.active,
            arCoreTracked = room.tracked,
            arCoreFresh = room.fresh,
            hasRoomPano = environment.realWorld && !environment.isCamera,
            hasLiveCameraTex = environment.isCamera,
        )
        val trState = if (room.active) trackingRecovery.update(room.tracked, nowMs) else TrackingRecovery.State.TRACKING
        if (prefs.guardianEnabled) {
            if (!guardianOriginSet) {
                eye.copyInto(guardianOrigin)
                guardianOriginSet = true
            }
            guardianStatus = ExperimentalGuardian.evaluate(true, guardianOrigin[0], guardianOrigin[2], eye[0], eye[2], prefs.seatedMode)
        } else {
            guardianOriginSet = false
            guardianStatus = ExperimentalGuardian.evaluate(false, 0f, 0f, 0f, 0f, prefs.seatedMode)
        }
        val hand = if (!prefs.hands) "" else if (handSeen) " · Hand" else " · No hand"
        val core = HudWidgets.formatStatusSummary(
            timeText = time,
            sessionMs = nowMs - sessionStartedAtMs,
            batteryPct = thermal.batteryPercent,
            batteryTempC = thermal.batteryTemp,
            passthrough = passthroughState,
            tracking = trState,
            guardian = guardianStatus.level,
        )
        val value = core + hand + if (windows.isNotEmpty()) "|w" else ""
        if (value == statusText) return
        statusText = value
        status.rebuild {
            val hasWindows = windows.isNotEmpty()
            status.add(Element(0f, if (hasWindows) 0.06f else 0f, 1.56f, 0.09f, Shaders.GLASS).apply { radius = 0.045f; color = floatArrayOf(0f, 0f, 0f, if (prefs.highContrast) 0.45f else 0f); blocks = false })
            label(status, value.removeSuffix("|w"), 0f, if (hasWindows) 0.06f else 0f, 0.032f, 600, 48f).z = 0.005f
            if (hasWindows) {
                status.add(Element(-0.15f, -0.055f, 0.52f, 0.095f, Shaders.GLASS).apply {
                    radius = 0.0475f
                    color = floatArrayOf(0f, 0f, 0f, 0f)
                    onClick = { setHome(false) }
                })
                label(status, "Open windows (${windows.size})", -0.15f, -0.055f, 0.038f, 600).z = 0.006f
                status.add(Element(0.27f, -0.055f, 0.28f, 0.095f, Shaders.GLASS).apply {
                    radius = 0.0475f
                    color = floatArrayOf(0f, 0f, 0f, 0f)
                    onClick = { gather() }
                })
                label(status, "Gather", 0.27f, -0.055f, 0.038f, 600).z = 0.006f
            }
        }
    }

    fun toast(message: String) {
        toastText = message
        val kind = when {
            "bridge" in message.lowercase() -> NotificationsPanel.Kind.BRIDGE
            "warm" in message.lowercase() || "hot" in message.lowercase() -> NotificationsPanel.Kind.THERMAL
            "screenshot" in message.lowercase() || "demo" in message.lowercase() -> NotificationsPanel.Kind.MEDIA
            "window" in message.lowercase() || "anchor" in message.lowercase() || "layout" in message.lowercase() -> NotificationsPanel.Kind.WINDOW
            else -> NotificationsPanel.Kind.SYSTEM
        }
        notifications.post(kind, message)
        toast.rebuild {
            val t = text.text(message, 600, 34f)
            val h = 0.04f * t.height / TextPainter.PX
            val w = h * t.width / t.height
            toast.add(Element(0f, 0f, w + 0.12f, 0.11f, Shaders.GLASS).apply { radius = 0.055f; color = floatArrayOf(0f, 0f, 0f, 0.2f); blocks = false })
            label(toast, message, 0f, 0f, 0.04f, 600, 34f).z = 0.006f
        }
        toast.targetYaw = rayYaw()
        toast.yaw = toast.targetYaw
        toast.visible = true
        toastUntil = SystemClock.uptimeMillis() + 4500
    }

    // ---------------------------------------------------------------- windows

    private fun open(app: AppEntry) {
        windows.firstOrNull { it.app === app }?.let {
            it.hidden = false
            focused = it
            toast("Focused ${app.label}")
            return
        }
        if (shell.service == null) {
            if (ShellClient.isReady()) {
                waiting = app
                host.reconnect()
                toast("Connecting for ${app.label}; it will open when ready")
            } else toast("Pix Bridge is off. Reconnect on the start screen")
            return
        }
        // No window is ever closed automatically, so unsaved work isn't lost.
        if (!windowLifecycle.canOpen(windows.size)) {
            toast("Up to $MAX_WINDOWS windows can be open. Close one first")
            return
        }
        val window = AppWindow(app, app.landscape, shell)
        windows.add(window)
        buildWindow(window)
        arrange()
        window.panel.settle()
        // Keep the launcher visible; new windows open cleanly beside it on the Vision arc with zero overlap.
        host.openWindow(window)
    }

    /** Opens the app that was selected while waiting for the connection. */
    fun onShellReady() {
        val app = waiting ?: return
        waiting = null
        if (homeVisible) open(app)
    }

    /** Vision Pro spatial arc placement: keeps launcher, rail, and every open window non-overlapping. */
    private fun arrange() {
        val center = home.yaw
        val obstacles = ArrayList<WindowSlots.ArcObstacle>()
        if (homeVisible) {
            // Launcher card (~1.46m at 2.0m) + left tab rail.
            obstacles.add(WindowSlots.ArcObstacle(center, WindowSlots.angularHalfWidthDeg(1.50f, 2.0f)))
            obstacles.add(WindowSlots.ArcObstacle(tabs.yaw, WindowSlots.angularHalfWidthDeg(0.24f, 2.0f)))
        }
        fun yawOf(w: AppWindow) = deg(atan2(-(w.panel.targetPos[0] - eye[0]), -(w.panel.targetPos[2] - eye[2])))
        for (w in windows) {
            if ((w.movedByUser || w.pinned) && !w.hidden) {
                obstacles.add(WindowSlots.ArcObstacle(yawOf(w), WindowSlots.angularHalfWidthDeg(w.width * w.panel.targetScale, w.distance)))
            }
        }
        for (w in windows) {
            if (w.movedByUser || w.pinned) continue
            val halfW = WindowSlots.angularHalfWidthDeg(w.width, WindowSlots.ARC_DISTANCE_M)
            val yaw = WindowSlots.pickNonOverlappingArcYaw(center, halfW, obstacles)
            place(w, yaw, 0f, WindowSlots.ARC_DISTANCE_M)
            obstacles.add(WindowSlots.ArcObstacle(yaw, halfW))
        }
        focused = windows.lastOrNull()
    }

    private fun buildWindow(win: AppWindow): Unit = win.panel.rebuild {
        val p = win.panel
        val w = win.width
        val h = win.height
        p.add(Element(0f, -0.02f, w, h, Shaders.SHADOW).apply { radius = 0.06f; z = -0.02f; color = floatArrayOf(0f, 0f, 0f, 0.45f) })
        p.add(Element(0f, 0f, w, h, Shaders.GLASS).apply { radius = 0.055f; color = floatArrayOf(0f, 0f, 0f, 0f) })
        p.add(Element(0f, 0.04f, 0.22f, 0.22f, Shaders.IMAGE).apply { radius = 0.11f; tex = win.app.backTex; front = win.app.frontTex })
        label(p, win.app.label, 0f, -0.14f, 0.045f, 600, 12f)
        p.add(Element(0f, 0f, w, h, Shaders.IMAGE).apply { radius = 0.055f; tex = win.tex; window = win; alpha = 0f; z = 0.001f })

        val bar = WindowBar.computeLayout(w, h, win.distance, p.scale)
        val y = bar.barY
        val pillState = WindowBar.resolveState(
            pinned = win.pinned,
            dragging = isDown && pressed?.panel === p && pressed?.element?.grab == true,
            armed = isDown && pressed?.panel === p && pressed?.element?.grab == true,
            hovered = hit?.panel === p && hit?.element?.grab == true,
        )
        win.barState = pillState
        // Primary Vision Pro-style window bar: Close, Grab pill, More (...) only.
        button(p, Glyph.CLOSE, bar.closeX, y, bar.buttonSize, glass = true) { close(win) }
        p.add(Element(0f, y, bar.pillWidth, bar.pillHeight, Shaders.SOLID).apply {
            radius = bar.pillHeight / 2f
            color = WindowBar.pillColor(pillState, highContrast = prefs.highContrast)
            grab = true
            hitPad = bar.pillHitPad
            z = 0.005f
        })
        button(p, Glyph.MORE, bar.moreX, y, bar.buttonSize, selected = win.moreOpen, glass = !win.moreOpen) {
            win.moreOpen = !win.moreOpen
            buildWindow(win)
        }
        // Secondary controls live cleanly inside the More (...) popover so nothing upstream is lost.
        if (win.moreOpen) {
            val trayY = y - bar.buttonSize * 1.18f
            val items = listOf(
                Triple(Glyph.BACK, false) { back(win) },
                Triple(Glyph.APPS, false) { setHome(true) },
                Triple(Glyph.CINEMA, cinema === win) { toggleCinema(win) },
                Triple(Glyph.ROTATE, false) { if (win.flip(true)) buildWindow(win) },
                Triple(Glyph.MINUS, false) { resize(win, -0.12f) },
                Triple(Glyph.PLUS, false) { resize(win, 0.12f) },
                Triple(Glyph.NEAR, false) { push(win, 1 / 1.4f) },
                Triple(Glyph.FAR, false) { push(win, 1.4f) },
                Triple(Glyph.PIN, win.pinned) {
                    win.pinned = !win.pinned
                    toast(if (win.pinned) "Window pinned" else "Window unpinned")
                    buildWindow(win)
                },
                Triple(Glyph.HIDE, win.hidden) {
                    setWindowHidden(win, true)
                },
                Triple(Glyph.SUMMON, false) {
                    summonWindow(win)
                },
                Triple(Glyph.MAP, minimapVisible) {
                    toggleMinimap()
                },
                Triple(Glyph.KEYBOARD, keyboardVisible) {
                    toggleKeyboard()
                },
            )
            val bSize = 0.105f
            val step = 0.122f
            val trayW = items.size * step + 0.06f
            p.add(Element(0f, trayY, trayW, 0.145f, Shaders.GLASS).apply {
                radius = 0.0725f
                color = floatArrayOf(0f, 0f, 0f, 0.12f)
            })
            items.forEachIndexed { idx, (glyph, selected, action) ->
                val x = (idx - (items.size - 1) / 2f) * step
                button(p, glyph, x, trayY, bSize, selected = selected, glass = !selected, action = action)
            }
            // Grab options row: Axis lock, Angle snap, Tilt lock.
            val optY = trayY - 0.155f
            val opts = listOf(
                ("Axis: ${win.axisLock.name.take(4)}" to (win.axisLock != GrabController.AxisLock.FREE)) to {
                    win.axisLock = GrabController.nextAxisLock(win.axisLock)
                    toast("Axis lock: ${win.axisLock.name}")
                    buildWindow(win)
                },
                ("Snap: ${if (win.angleSnap == GrabController.AngleSnap.OFF) "OFF" else "${win.angleSnap.stepDeg.toInt()}°"}" to (win.angleSnap != GrabController.AngleSnap.OFF)) to {
                    win.angleSnap = GrabController.nextAngleSnap(win.angleSnap)
                    toast("Angle snap: ${win.angleSnap.name}")
                    buildWindow(win)
                },
                ("Tilt: ${if (win.tiltLock) "LOCK" else "FREE"}" to win.tiltLock) to {
                    win.tiltLock = !win.tiltLock
                    toast(if (win.tiltLock) "Tilt locked upright" else "Tilt unlocked")
                    buildWindow(win)
                },
            )
            val optW = 0.31f
            val optStep = 0.335f
            p.add(Element(0f, optY, opts.size * optStep + 0.05f, 0.105f, Shaders.GLASS).apply {
                radius = 0.0525f
                color = floatArrayOf(0f, 0f, 0f, 0.12f)
            })
            opts.forEachIndexed { idx, (labelPair, action) ->
                val x = (idx - (opts.size - 1) / 2f) * optStep
                p.add(Element(x, optY, optW, 0.082f, Shaders.SOLID).apply {
                    radius = 0.041f
                    color = floatArrayOf(1f, 1f, 1f, if (labelPair.second) 0.30f else 0.10f)
                    onClick = action
                })
                label(p, labelPair.first, x, optY, 0.032f, 600, 7.5f).z = 0.006f
            }
            // Browser window polish row (Back, Forward, Reload, Wide/Desk/Reader presets).
            if (BrowserPolish.isBrowserComponent(win.app.component)) {
                val brY = optY - 0.125f
                val navCount = BrowserPolish.NAV_KEYS.size + BrowserPolish.SIZE_PRESETS.size
                val bStep = 0.19f
                p.add(Element(0f, brY, navCount * bStep + 0.05f, 0.095f, Shaders.GLASS).apply {
                    radius = 0.0475f
                    color = floatArrayOf(0f, 0f, 0f, 0.12f)
                })
                var col = 0
                for ((sym, code) in BrowserPolish.NAV_KEYS) {
                    val x = (col++ - (navCount - 1) / 2f) * bStep
                    p.add(Element(x, brY, 0.165f, 0.075f, Shaders.SOLID).apply {
                        radius = 0.0375f
                        color = floatArrayOf(1f, 1f, 1f, 0.14f)
                        onClick = {
                            for (a in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
                                shell.call { it.key(win.displayId, a, code, 0) }
                            }
                        }
                    })
                    label(p, sym, x, brY, 0.034f, 650).z = 0.006f
                }
                for (preset in BrowserPolish.SIZE_PRESETS) {
                    val x = (col++ - (navCount - 1) / 2f) * bStep
                    val active = win.pixelW == preset.widthPx && win.pixelH == preset.heightPx
                    p.add(Element(x, brY, 0.165f, 0.075f, Shaders.SOLID).apply {
                        radius = 0.0375f
                        color = floatArrayOf(1f, 1f, 1f, if (active) 0.30f else 0.12f)
                        onClick = {
                            win.resizeTo(preset.widthPx * AppWindow.METERS_PER_PX * win.size, preset.heightPx * AppWindow.METERS_PER_PX * win.size)
                            buildWindow(win)
                        }
                    })
                    label(p, preset.label, x, brY, 0.028f, 600).z = 0.006f
                }
            }
        }
        // Bottom-right corner: grab and drag to change width and height independently.
        p.add(Element(w / 2 + 0.026f, -h / 2 - 0.027f, 0.1f, 0.1f, Shaders.IMAGE).apply {
            tex = text.glyph(Glyph.CORNER).id
            color = floatArrayOf(1f, 1f, 1f, 0.85f)
            corner = true
            hitPad = 0.015f
            z = 0.01f
        })
    }

    /** Places the window at the given distance along the gaze; snaps it to a scanned wall if one is in the way. */
    private fun place(win: AppWindow, yaw: Float, pitch: Float, distance: Float) {
        val p = win.panel
        val dir = FloatArray(3)
        Panel.direction(yaw, pitch, dir)
        var d = distance.coerceIn(0.6f, Room.MAX_DISTANCE)
        p.targetYaw = yaw
        p.targetPitch = pitch
        val wall = if (room.active) room.hit(eye, dir) else null
        if (wall != null && d > wall.distance - 0.35f) {
            d = (wall.distance - 0.05f).coerceAtLeast(0.5f)
            if (wall.vertical) {
                // Like a picture on the wall: parallel to the surface.
                p.targetYaw = deg(atan2(wall.normal[0], wall.normal[2]))
                p.targetPitch = 0f
            }
        }
        for (i in 0..2) p.targetPos[i] = eye[i] + dir[i] * d
        win.distance = d
        // A distant window grows like a giant screen, so text stays readable.
        p.targetScale = (d / 2f).pow(0.85f)
    }

    /** Cinema: the window becomes a giant screen ahead, the surroundings dim, other windows hide. */
    private fun toggleCinema(win: AppWindow) {
        if (cinema === win) {
            exitCinema(true)
            buildWindow(win)
            return
        }
        exitCinema(true)
        val p = win.panel
        cinemaBack = floatArrayOf(
            p.targetPos[0], p.targetPos[1], p.targetPos[2], p.targetYaw, p.targetPitch, p.targetScale, win.distance,
            if (win.movedByUser) 1f else 0f,
        )
        cinema = win
        focused = win
        place(win, deg(atan2(headNow[8], headNow[10])), 3f, 4.5f)
        // Make it span ~70 degrees (relative to the wall distance if snapped).
        p.targetScale = (1.4f * win.distance / win.width).coerceIn(1f, 9f)
        environment.dim = 1f
        buildWindow(win)
        toast("Cinema mode. Press the screen button to exit")
    }

    private fun exitCinema(restore: Boolean) {
        val win = cinema ?: return
        cinema = null
        environment.dim = 0f
        if (!restore || win.closed) return
        val p = win.panel
        val s = cinemaBack
        for (i in 0..2) p.targetPos[i] = s[i]
        p.targetYaw = s[3]
        p.targetPitch = s[4]
        p.targetScale = s[5]
        win.distance = s[6]
        win.movedByUser = s[7] > 0f
        buildWindow(win)
    }

    /** Lines up all unpinned windows on an arc in front of the gaze direction. */
    private fun gather() {
        exitCinema(false)
        if (windows.isEmpty()) return
        val yaw = deg(atan2(headNow[8], headNow[10]))
        for (p in listOf(home, status)) { p.yaw = yaw; p.targetYaw = yaw }
        tabs.yaw = yaw + a11y().tabPanelYawOffsetDeg(); tabs.targetYaw = tabs.yaw
        windows.forEach { if (!it.pinned) { it.movedByUser = false; if (it.hidden) setWindowHidden(it, false) } }
        arrange()
        setHome(false)
        toast("Windows gathered in front of you")
    }

    /** Brings [win] straight to the user's current head pose in under 1 second. */
    fun summonWindow(win: AppWindow) {
        if (win.closed) return
        if (win.hidden) setWindowHidden(win, false)
        val yaw = deg(atan2(headNow[8], headNow[10]))
        val pitch = deg(asin((-headNow[9]).coerceIn(-1f, 1f)))
        val pose = windowLifecycle.computeSummonPose(eye[0], eye[1], eye[2], yaw, pitch)
        win.panel.targetPos[0] = pose.x
        win.panel.targetPos[1] = pose.y
        win.panel.targetPos[2] = pose.z
        win.panel.targetYaw = pose.yawDeg
        win.panel.targetPitch = pose.pitchDeg
        win.panel.targetScale = pose.scale
        win.panel.settle()
        win.distance = pose.distanceM
        win.movedByUser = true
        win.worldLocked = true
        focused = win
        setHome(false)
        toast("Summoned ${win.app.label}")
    }

    /** Hides or shows a window while preserving its virtual display and app state. */
    fun setWindowHidden(win: AppWindow, hide: Boolean) {
        if (win.closed || win.hidden == hide) return
        win.hidden = hide
        if (hide) {
            if (pressed?.panel === win.panel) cancelInteraction("window_hidden")
            shell.call { it.setSurface(win.displayId, null) }
            if (focused === win) focused = windows.lastOrNull { !it.hidden && !it.closed }
            toast("Hidden ${win.app.label}. Use wrist menu or minimap to show")
        } else {
            shell.call { it.setSurface(win.displayId, win.surface) }
            focused = win
            setHome(false)
        }
    }

    fun reopenLastClosed() {
        val last = windowLifecycle.popLastClosed() ?: run {
            toast("No recently closed window")
            return
        }
        val entry = apps.firstOrNull { it.component == last.component } ?: run {
            toast("App not found: ${last.label}")
            return
        }
        open(entry)
    }

    fun cycleFocus(step: Int) {
        val visible = windows.filter { !it.hidden && !it.closed }
        if (visible.isEmpty()) return
        val cur = visible.indexOf(focused).takeIf { it >= 0 } ?: 0
        val next = visible[(cur + step + visible.size) % visible.size]
        focused = next
        setHome(false)
        toast("Focused: ${next.app.label}")
    }

    fun toggleMinimap() {
        minimapVisible = !minimapVisible
        if (minimapVisible) {
            val yaw = deg(atan2(headNow[8], headNow[10]))
            minimap.yaw = yaw + a11y().minimapYawOffsetDeg()
            minimap.targetYaw = minimap.yaw
            buildMinimap()
        }
        minimap.visible = minimapVisible
    }

    private fun buildMinimap(): Unit = minimap.rebuild {
        val r = WindowMinimap.MAP_RADIUS_M
        val d = r * 2f + 0.14f
        minimap.add(Element(0f, 0f, d, d + 0.11f, Shaders.GLASS).apply { radius = 0.08f; color = floatArrayOf(0f, 0f, 0f, 0.18f) })
        label(minimap, "Window map (tap=focus/summon)", 0f, r + 0.055f, 0.028f, 600, 18f).z = 0.005f
        // Circular radar guide and user position arrow at center.
        minimap.add(Element(0f, -0.02f, r * 2f, r * 2f, Shaders.SOLID).apply { radius = r; color = floatArrayOf(1f, 1f, 1f, 0.08f); blocks = false; z = 0.002f })
        minimap.add(Element(0f, -0.02f, 0.036f, 0.036f, Shaders.SOLID).apply { radius = 0.018f; color = floatArrayOf(0.45f, 0.80f, 1f, 0.95f); blocks = false; z = 0.006f })
        val headYaw = deg(atan2(headNow[8], headNow[10]))
        val entries = windows.mapIndexed { idx, w ->
            WindowMinimap.WindowEntry(
                id = idx.toString(),
                label = w.app.label,
                worldX = w.panel.targetPos[0],
                worldZ = w.panel.targetPos[2],
                focused = w === focused,
                hidden = w.hidden,
                pinned = w.pinned,
            )
        }
        val blips = WindowMinimap.project(eye[0], eye[2], headYaw, entries)
        blips.forEachIndexed { idx, b ->
            val win = windows[idx]
            val bx = b.localX
            val by = b.localY - 0.02f
            val dotColor = when {
                b.entry.hidden -> floatArrayOf(0.65f, 0.65f, 0.72f, 0.75f)
                b.entry.pinned -> floatArrayOf(1.0f, 0.76f, 0.25f, 0.98f)
                b.entry.focused -> floatArrayOf(0.35f, 0.90f, 0.56f, 0.98f)
                else -> floatArrayOf(1f, 1f, 1f, 0.88f)
            }
            minimap.add(Element(bx, by, 0.09f, 0.064f, Shaders.SOLID).apply {
                radius = 0.025f
                color = dotColor
                hitPad = 0.025f
                z = 0.01f
                onClick = {
                    if (win.hidden || focused === win) summonWindow(win)
                    else {
                        focused = win
                        setHome(false)
                        toast("Focused ${win.app.label}. Tap again to summon")
                    }
                    buildMinimap()
                }
            })
            label(minimap, win.app.label.take(4), bx, by, 0.024f, 650, 4.5f).z = 0.014f
        }
        button(minimap, Glyph.CLOSE, r + 0.01f, r + 0.055f, 0.075f, glass = true) {
            minimapVisible = false
            minimap.visible = false
        }
    }

    fun toggleKeyboard() {
        keyboardVisible = !keyboardVisible
        if (keyboardVisible) {
            val yaw = deg(atan2(headNow[8], headNow[10]))
            keyboardPanel.yaw = yaw
            keyboardPanel.targetYaw = yaw
            keyboardPanel.pitch = -22f
            keyboardPanel.targetPitch = -22f
            buildKeyboard()
        }
        keyboardPanel.visible = keyboardVisible
    }

    private fun buildKeyboard(): Unit = keyboardPanel.rebuild {
        keyboardKeyMap.clear()
        val rows = virtualKeyboard.rows()
        val unitW = 0.115f
        val keyH = 0.088f
        val gap = 0.012f
        val maxUnits = rows.maxOf { r -> r.sumOf { it.widthUnits.toDouble() }.toFloat() }
        val panelW = maxUnits * (unitW + gap) + 0.08f
        val panelH = rows.size * (keyH + gap) + 0.16f
        keyboardPanel.add(Element(0f, 0f, panelW, panelH, Shaders.GLASS).apply {
            radius = 0.06f
            color = floatArrayOf(0f, 0f, 0f, 0.24f)
        })
        val headerY = panelH / 2f - 0.055f
        val headerText = "${virtualKeyboard.language.name}  |  ${virtualKeyboard.preview.ifEmpty { "Tap keys (both hands)" }}"
        label(keyboardPanel, headerText, 0f, headerY, 0.032f, 550, 28f).z = 0.006f
        rows.forEachIndexed { rIdx, row ->
            val y = headerY - 0.085f - rIdx * (keyH + gap)
            val totalW = row.sumOf { (it.widthUnits * unitW + gap).toDouble() }.toFloat() - gap
            var cursor = -totalW / 2f
            for (key in row) {
                val kw = key.widthUnits * unitW
                val cx = cursor + kw / 2f
                cursor += kw + gap
                val el = keyboardPanel.add(Element(cx, y, kw, keyH, Shaders.SOLID).apply {
                    radius = 0.02f
                    color = if (key.action == VirtualKeyboard.KeyAction.TEXT) floatArrayOf(1f, 1f, 1f, 0.16f)
                    else floatArrayOf(0.45f, 0.72f, 1f, 0.24f)
                    hitPad = 0.008f
                    z = 0.006f
                    onClick = { handleVirtualKey(key, handIndex = 0) }
                })
                keyboardKeyMap[el] = key
                label(keyboardPanel, key.label, cx, y, 0.034f, 600, 6f).z = 0.01f
            }
        }
    }

    private fun handleVirtualKey(key: VirtualKeyboard.KeyDef, handIndex: Int) {
        if (!virtualKeyboard.allowHandTap(handIndex, SystemClock.uptimeMillis())) return
        val out = virtualKeyboard.press(key)
        val win = focused
        when (out) {
            is VirtualKeyboard.Output.Text -> {
                if (win != null && !win.closed) shell.call { it.text(win.displayId, out.value) }
                buildKeyboard()
            }
            VirtualKeyboard.Output.Space -> {
                if (win != null && !win.closed) {
                    shell.call { it.key(win.displayId, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SPACE, 0) }
                    shell.call { it.key(win.displayId, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SPACE, 0) }
                }
                buildKeyboard()
            }
            VirtualKeyboard.Output.Backspace -> {
                if (win != null && !win.closed) {
                    shell.call { it.key(win.displayId, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL, 0) }
                    shell.call { it.key(win.displayId, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL, 0) }
                }
                buildKeyboard()
            }
            VirtualKeyboard.Output.Enter -> {
                if (win != null && !win.closed) {
                    shell.call { it.key(win.displayId, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER, 0) }
                    shell.call { it.key(win.displayId, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER, 0) }
                }
                buildKeyboard()
            }
            VirtualKeyboard.Output.Close -> {
                keyboardVisible = false
                keyboardPanel.visible = false
            }
            VirtualKeyboard.Output.StateChanged -> buildKeyboard()
        }
    }

    private fun trySecondaryKeyboardTap() {
        if (!keyboardVisible || !keyboardPanel.visible || !hand2Seen) return
        val hx = (tips2[0] + tips2[2]) * 0.5f
        val hy = (tips2[1] + tips2[3]) * 0.5f
        toWorld(hx, hy, rayDirScratch)
        if (!keyboardPanel.intersect(eye, rayDirScratch, tmp)) return
        val x = tmp[0]; val y = tmp[1]
        for (i in keyboardPanel.elements.indices.reversed()) {
            val e = keyboardPanel.elements[i]
            if (!e.interactive) continue
            if (abs(x - e.x) <= e.w / 2f + e.hitPad && abs(y - e.y) <= e.h / 2f + e.hitPad) {
                keyboardKeyMap[e]?.let { key -> handleVirtualKey(key, handIndex = 1) }
                return
            }
        }
    }

    private fun openWrist() {
        // Slightly above the fingertips, in the direction of the hand.
        var x = 0f
        var top = -9f
        for (i in 0 until 10 step 2) { x += tipTarget[i] / 5; top = maxOf(top, tipTarget[i + 1]) }
        val dir = FloatArray(3)
        toWorld(x, top + 0.12f, dir)
        wrist.yaw = deg(atan2(-dir[0], -dir[2])); wrist.targetYaw = wrist.yaw
        wrist.pitch = deg(asin(dir[1].coerceIn(-1f, 1f))).coerceIn(-50f, 50f); wrist.targetPitch = wrist.pitch
        wrist.alpha = 0f
        wrist.visible = true
        wristUntil = SystemClock.uptimeMillis() + 6000
        buildWrist()
    }

    private fun buildWrist(): Unit = wrist.rebuild {
        val real = prefs.environment == Environment.CAMERA
        val items = buildList {
            add(Triple(Glyph.APPS, "Home") { if (windows.isNotEmpty()) setHome(!homeVisible) })
            if (windows.isNotEmpty()) add(Triple(Glyph.SUMMON, "Summon") {
                val target = focused ?: windows.lastOrNull()
                if (target != null) summonWindow(target)
            })
            if (windows.isNotEmpty()) add(Triple(Glyph.MAP, "Map") { toggleMinimap() })
            if (windows.isNotEmpty()) add(Triple(Glyph.KEYBOARD, "Keys") { toggleKeyboard() })
            add(Triple(Glyph.CINEMA, immersionMode.label.take(6)) {
                applyImmersionMode(ImmersionModes.nextMode(immersionMode))
            })
            add(Triple(Glyph.CORNER, "Shot") { host.captureScreenshot() })
            for (qk in listOf(HudWidgets.QuickKind.FILES, HudWidgets.QuickKind.BROWSER)) {
                HudWidgets.findQuickApp(apps, qk)?.let { entry ->
                    add(Triple(Glyph.APPS, qk.label) { open(entry) })
                }
            }
            if (windowLifecycle.peekClosed().isNotEmpty() && windows.size < MAX_WINDOWS) {
                add(Triple(Glyph.ROTATE, "Reopen") { reopenLastClosed() })
            }
            add(Triple(Glyph.ARRANGE, "Gather") { gather() })
            add(Triple(Glyph.RECENTER, "Recenter") { host.recenter() })
            if (real) add(Triple(Glyph.IMMERSE, "Immersion $immersion%") {
                setImmersion(if (immersion >= 100) 0 else if (immersion >= 50) 100 else 50)
                toast(if (immersion == 0) "Real world" else "Immersion $immersion%")
                if (tab == Tab.ENVIRONMENTS) buildHome()
            })
        }
        val step = 0.2f
        val w = items.size * step + 0.06f
        wrist.add(Element(0f, -0.02f, w, 0.27f, Shaders.GLASS).apply { radius = 0.08f; color = floatArrayOf(0f, 0f, 0f, 0.15f) })
        for ((i, item) in items.withIndex()) {
            val x = (i - (items.size - 1) / 2f) * step
            button(wrist, item.first, x, 0.025f, 0.13f, glass = true) {
                wrist.visible = false
                item.third()
            }
            label(wrist, item.second, x, -0.1f, 0.032f, 600, 6f).z = 0.006f
        }
    }

    private fun push(win: AppWindow, factor: Float) {
        val p = win.panel
        val to = FloatArray(3) { p.targetPos[it] - eye[it] }
        val d = hypot(hypot(to[0], to[1]), to[2]).coerceAtLeast(0.1f)
        win.movedByUser = true
        place(win, deg(atan2(-to[0], -to[2])), deg(asin(to[1] / d)), d * factor)
        showDistance(win)
    }

    private fun showDistance(win: AppWindow) {
        val text = String.format(Locale.getDefault(), "%.1f m", win.distance)
        if (text != toastText || !toast.visible) toast(text)
        toastUntil = SystemClock.uptimeMillis() + 1200
    }

    // ---------------------------------------------------------------- room scanning

    fun startScan() {
        scanning = true
        room.findPlanes(true)
        scanShown = -1
        environment.select(Environment.CAMERA)
        scan.yaw = rayYaw()
        scan.targetYaw = scan.yaw
    }

    /** The camera stopped (heat or error): don't get stuck on the scan screen. */
    fun cancelScan(message: String) {
        if (scanning) finishScan(message) else toast(message)
    }

    private fun finishScan(message: String) {
        scanning = false
        room.findPlanes(false)
        environment.select(prefs.environment)
        recentered()
        toast(message)
    }

    private fun updateScan() {
        // The text follows the gaze with a slight lag and holds still for small movements so its button can be aimed at.
        val headYaw = deg(atan2(headNow[8], headNow[10]))
        if (abs(angle(headYaw - scan.targetYaw)) > 22f) scan.targetYaw = headYaw
        val value = (room.progress * 100).toInt()
        val shown = if (room.tracked) value else -2
        if (shown != scanShown) {
            scanShown = shown
            scan.rebuild {
                scan.add(Element(0f, 0f, 1.06f, 0.40f, Shaders.GLASS).apply { radius = 0.08f; color = floatArrayOf(0f, 0f, 0f, 0.15f) })
                label(scan, "Scan your room", 0f, 0.13f, 0.056f, 700).z = 0.005f
                label(
                    scan, if (room.tracked) "Slowly look around, at the walls and the floor" else "Move a little side to side, finding position",
                    0f, 0.06f, 0.036f, 500,
                ).z = 0.005f
                scan.add(Element(0f, 0f, 0.8f, 0.022f, Shaders.SOLID).apply { radius = 0.011f; color = floatArrayOf(1f, 1f, 1f, 0.2f); z = 0.004f })
                val w = 0.8f * (value / 100f).coerceAtLeast(0.03f)
                scan.add(Element(-0.4f + w / 2, 0f, w, 0.022f, Shaders.SOLID).apply { radius = 0.011f; z = 0.006f })
                scan.add(Element(0f, -0.11f, 0.34f, 0.095f, Shaders.SOLID).apply {
                    radius = 0.0475f
                    color = floatArrayOf(1f, 1f, 1f, 0.22f)
                    onClick = { finishScan(if (room.walls.isEmpty()) "No surfaces found. You can rescan from Settings" else "Done. Grab a window by its bar to push it away") }
                })
                label(scan, if (value >= 35) "Enough" else "Skip", 0f, -0.11f, 0.042f, 600).z = 0.008f
            }
        }
        if (value >= 100) finishScan("Room ready. Grab a window by its bar to push it away")
    }

    private fun resize(win: AppWindow, delta: Float) {
        win.size = (win.size + delta).coerceIn(0.5f, 2.5f)
        buildWindow(win)
    }

    fun close(win: AppWindow) {
        if (!windows.remove(win)) return
        if (pressed?.panel === win.panel || pressed?.element?.window === win) {
            cancelInteraction("window_closed")
        } else {
            win.touchCancel()
        }
        if (cinema === win) exitCinema(false)
        windowLifecycle.recordClosed(
            WindowLifecycle.ClosedRecord(win.app.component, win.app.label, win.app.landscape, SystemClock.uptimeMillis()),
        )
        hit = null
        win.markClosed()
        host.closeWindow(win)
        win.releaseTexture()
        arrange()
        if (windows.isEmpty()) setHome(true)
    }

    fun closeAll() {
        cancelInteraction("service_disconnected")
        windows.toList().forEach(::close)
    }
    fun updateDiagnostics(lines: List<String>) {
        if (!prefs.devTools || !prefs.diagnostics || lines.isEmpty()) {
            debugOverlay.visible = false
            return
        }
        val compact = lines.take(2)
        val joined = compact.joinToString("\n")
        if (joined == debugOverlayText) return
        debugOverlayText = joined
        debugOverlay.rebuild {
            val h = 0.032f * compact.size + 0.032f
            debugOverlay.add(Element(0f, 0f, 0.64f, h, Shaders.GLASS).apply {
                radius = 0.028f
                color = floatArrayOf(0f, 0f, 0f, 0.38f)
                blocks = false
            })
            val startY = (compact.size - 1) * 0.028f / 2f
            compact.forEachIndexed { idx, line ->
                label(debugOverlay, line, 0f, startY - idx * 0.028f, 0.017f, 550, 34f).z = 0.006f
            }
        }
        debugOverlay.visible = true
    }

    fun openWindows(): List<AppWindow> = windows.toList()
    val windowCount: Int get() = windows.size
    val focusedWindow: AppWindow? get() = focused
    val isScanning: Boolean get() = scanning
    val isCinema: Boolean get() = cinema != null

    fun onDisplayRotated(displayId: Int) {
        val win = windows.firstOrNull { it.displayId == displayId } ?: return
        if (win.flip(false)) buildWindow(win)
    }

    private fun back(win: AppWindow) {
        for (action in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP))
            shell.call { it.key(win.displayId, action, KeyEvent.KEYCODE_BACK, 0) }
    }

    private fun setHome(visible: Boolean) {
        homeVisible = visible || windows.isEmpty()
        if (homeVisible) {
            exitCinema(true)
            // The home view opens in the current gaze direction.
            val yaw = rayYaw()
            if (abs(angle(yaw - home.yaw)) > 25f) {
                home.yaw = yaw; home.targetYaw = yaw
                tabs.yaw = yaw + a11y().tabPanelYawOffsetDeg(); tabs.targetYaw = tabs.yaw
                status.yaw = yaw; status.targetYaw = yaw
            }
            if (tab != Tab.APPS) show(Tab.APPS)
        }
    }

    /** Physical back key: back inside an app, exit on the home view. */
    fun onBack() {
        if (scanning) return finishScan("Scan skipped")
        val win = focused
        if (!homeVisible && win != null) back(win) else host.exit()
    }

    fun onHome() {
        if (scanning) return
        if (windows.isNotEmpty()) setHome(!homeVisible)
    }

    /** Bluetooth keyboard keys go to the focused app. */
    fun onKey(action: Int, code: Int, meta: Int): Boolean {
        val win = focused ?: return false
        if (homeVisible) return false
        shell.call { it.key(win.displayId, action, code, meta) }
        return true
    }

    fun onScroll(h: Float, v: Float) {
        val target = hit ?: return
        val win = target.element?.window
        if (win != null) win.scroll(target.x / win.width + 0.5f, 0.5f - target.y / win.height, h, v)
        else if (homeVisible && tab == Tab.APPS && v != 0f) goTo(page + if (v < 0) 1 else -1)
    }

    /** Gamepad D-pad / analog stick control: page flip on home, yaw/distance nudge on focused window. */
    fun onControllerNav(dir: AccessibilityAndController.ControllerAction) {
        if (homeVisible && tab == Tab.APPS) {
            when (dir) {
                AccessibilityAndController.ControllerAction.DPAD_LEFT -> goTo(page - 1)
                AccessibilityAndController.ControllerAction.DPAD_RIGHT -> goTo(page + 1)
                else -> Unit
            }
            return
        }
        val win = focused ?: return
        if (win.closed || win.pinned) return
        when (dir) {
            AccessibilityAndController.ControllerAction.DPAD_LEFT -> place(win, win.panel.targetYaw + 8f, win.panel.targetPitch, win.distance)
            AccessibilityAndController.ControllerAction.DPAD_RIGHT -> place(win, win.panel.targetYaw - 8f, win.panel.targetPitch, win.distance)
            AccessibilityAndController.ControllerAction.DPAD_UP -> push(win, 1.15f)
            AccessibilityAndController.ControllerAction.DPAD_DOWN -> push(win, 1f / 1.15f)
            else -> Unit
        }
    }

    fun summonFocused() {
        (focused ?: windows.lastOrNull())?.let(::summonWindow)
    }

    fun recentered() {
        // While the room is tracked the world is fixed; only the UI moves to the gaze direction.
        val yaw = if (room.active) deg(atan2(headNow[8], headNow[10])) else 0f
        for (p in listOf(home, status, debugOverlay)) { p.yaw = yaw; p.targetYaw = yaw }
        tabs.yaw = yaw + a11y().tabPanelYawOffsetDeg(); tabs.targetYaw = tabs.yaw
        if (!room.active) windows.forEach { it.movedByUser = false }
        arrange()
    }

    // ---------------------------------------------------------------- pointer

    private fun rayYaw() = deg(atan2(-ray[0], -ray[2]))
    private fun rayPitch() = deg(asin(ray[1].coerceIn(-1f, 1f)))

    /** If [active] is false (single-screen mode, not touching), no highlight is shown. */
    fun setRay(x: Float, y: Float, z: Float, active: Boolean) {
        pointerActive = active
        ray[0] = x; ray[1] = y; ray[2] = z
    }

    fun setHead(position: FloatArray) = position.copyInto(eye)

    /** Every frame after [setRay]: if a hand is visible, moves the pointer between the fingertips. */
    fun pointWithHand(head: FloatArray, dt: Float, stereo: Boolean, touching: Boolean) {
        lastStereo = stereo
        head.copyInto(headNow)
        if (!handSeen || touching || !inputArbiter.allowsHandRay()) return
        pointerActive = true
        if (handFresh) {
            tipTarget.copyInto(tips)
            handFresh = false
        }
        for (i in 0 until 10 step 2) {
            val dx = tipTarget[i] - tips[i]
            val dy = tipTarget[i + 1] - tips[i + 1]
            // Damp jitter when slow, don't lag when fast.
            val k = 1f - exp(-dt * (9f + 130f * hypot(dx, dy)))
            tips[i] += dx * k
            tips[i + 1] += dy * k
        }
        handNow[0] = oneEuroX.filter((tips[0] + tips[2]) / 2, dt)
        handNow[1] = oneEuroY.filter((tips[1] + tips[3]) / 2, dt)
        if (hasHandJoints) {
            val jk = 1f - exp(-dt * 18f)
            if (!hasSmoothJoints) {
                handJoints.copyInto(smoothJoints)
                hasSmoothJoints = true
            } else {
                for (j in smoothJoints.indices) smoothJoints[j] += (handJoints[j] - smoothJoints[j]) * jk
            }
        }
        val now = SystemClock.uptimeMillis()
        if (!handPressed) {
            if (closeness < 0.55f) {
                handNow.copyInto(aimAt)
                aimTime = now
            }
            val fade = exp(-dt * 8f)
            handShift[0] *= fade
            handShift[1] *= fade
        }
        headGaze = stereo && !prefs.handPointer
        aimHand()
    }

    private fun aimHand() {
        if (headGaze) {
            // Gaze selection: while pressed, the hand's motion moves the pointer, not the head.
            val start = gazeStart ?: return
            val yaw = rad(start[0] - (handNow[0] - handPressAt[0]) * 65f)
            val pitch = rad((start[1] + (handNow[1] - handPressAt[1]) * 65f).coerceIn(-85f, 85f))
            ray[0] = -sin(yaw) * cos(pitch); ray[1] = sin(pitch); ray[2] = -cos(yaw) * cos(pitch)
        } else toWorld(handNow[0] + handShift[0], handNow[1] + handShift[1], ray)
    }

    /** World direction from view-angle tangents; uses stable headNow unless ARCore capture pose is active. */
    private fun toWorld(x: Float, y: Float, out: FloatArray, basis: FloatArray = if (room.active && handCapturePoseValid) handCapturePose else headNow) {
        val n = hypot(hypot(x, y), 1f)
        for (i in 0..2) out[i] = (basis[i] * x + basis[4 + i] * y - basis[8 + i]) / n
    }

    fun setHandCapturePose(pose: FloatArray?, timeNs: Long, valid: Boolean) {
        handCaptureTimeNs = timeNs
        if (valid && pose != null && pose.size >= 16) {
            pose.copyInto(handCapturePose, 0, 0, 16)
            handCapturePoseValid = true
        } else {
            handCapturePoseValid = false
            capturePoseFallbacks++
        }
    }

    fun handAt(points: FloatArray, close: Float, depth: Float, palm: Float = 0f) {
        points.copyInto(tipTarget)
        closeness = close
        // If an open palm faces the user for a moment, the wrist menu opens.
        val now = SystemClock.uptimeMillis()
        if (prefs.wristMenu && !scanning && !isDown && palm > 0.5f && close < 0.35f) {
            if (palmSince == 0L) {
                palmSince = now
                palmSummonFired = false
            } else if (now - palmSince > 450 && !wrist.visible) {
                openWrist()
            } else if (now - palmSince > 1400 && !palmSummonFired && windows.isNotEmpty()) {
                palmSummonFired = true
                wrist.visible = false
                (focused ?: windows.lastOrNull())?.let(::summonWindow)
            }
            if (wrist.visible) wristUntil = maxOf(wristUntil, now + 2500)
        } else {
            palmSince = 0L
            palmSummonFired = false
        }
        if (!handSeen) {
            handSeen = true
            handFresh = true
            handDepth = depth
            handShift.fill(0f)
        }
        handDepth += (depth - handDepth) * 0.25f
    }

    fun setHandJoints(joints: FloatArray?) {
        if (HandSkeleton.hasValidLandmarks(joints)) {
            joints!!.copyInto(handJoints, 0, 0, HandSkeleton.LANDMARK_COUNT * 2)
            hasHandJoints = true
        } else {
            hasHandJoints = false
        }
    }

    fun handGone() {
        handSeen = false
        hasHandJoints = false
        hasSmoothJoints = false
        oneEuroX.reset()
        oneEuroY.reset()
        handCapturePoseValid = false
        closeness = 0f
        if (directTap.cancel() == HandInteraction.TapEvent.CANCEL) {
            cancelSource(InputArbiter.Source.HAND, "direct_tap_lost")
        }
        cancelTwoHandResize()
    }

    fun secondaryHandUpdate(tips: FloatArray?, close: Float, depth: Float, pinched: Boolean) {
        if (tips == null) {
            hand2Seen = false
            hand2Pinched = false
            hand2Closeness = 0f
            cancelTwoHandResize()
            return
        }
        tips.copyInto(tips2)
        hand2Seen = true
        hand2Closeness = close
        hand2Depth = depth
        val wasPinched = hand2Pinched
        hand2Pinched = pinched
        if (keyboardVisible && !wasPinched && pinched) {
            trySecondaryKeyboardTap()
            return
        }
        val win = focused
        if (win != null && !win.pinned && !homeVisible && !scanning && handSeen && handPressed && pinched && !twoHandResize.active) {
            val h2x = (tips2[0] + tips2[2]) * 0.5f
            val h2y = (tips2[1] + tips2[3]) * 0.5f
            val span = HandInteraction.TwoHandResizeController.span(handNow[0], handNow[1], h2x, h2y)
            if (twoHandResize.begin(span, win.width, win.height, win.clampMeters(0.4f), win.clampMeters(3.5f), win.clampMeters(0.4f), win.clampMeters(3.5f))) {
                twoHandTarget = win
                grabController.cancel()
            }
        } else if (twoHandResize.active && wasPinched && !pinched) {
            val target = twoHandTarget
            val h2x = (tips2[0] + tips2[2]) * 0.5f
            val h2y = (tips2[1] + tips2[3]) * 0.5f
            val span = HandInteraction.TwoHandResizeController.span(handNow[0], handNow[1], h2x, h2y)
            val result = twoHandResize.commit(span)
            twoHandTarget = null
            if (target != null && !target.closed && result != null) {
                target.preview = null
                target.resizeTo(result.first, result.second)
                buildWindow(target)
            }
        } else if (twoHandResize.active && (!handSeen || !handPressed)) {
            cancelTwoHandResize()
        }
    }

    private fun cancelTwoHandResize() {
        if (!twoHandResize.active) return
        twoHandResize.cancel()
        val target = twoHandTarget
        twoHandTarget = null
        if (target != null && !target.closed) {
            target.preview = null
            buildWindow(target)
        }
    }

    fun handPress() {
        if (HandGestureExtras.isInRestingZone(handNow[1])) return
        val source = InputArbiter.pinchSource(prefs.handPointer, lastStereo)
        if (inputArbiter.activeOwner != InputArbiter.Source.NONE) return
        activePinchSource = source
        handPressed = true
        handNow.copyInto(handPressAt)
        gazeStart = floatArrayOf(rayYaw(), rayPitch())
        // The cursor drifts while the fingers close; click where the user aimed just before.
        val sx = aimAt[0] - handNow[0]
        val sy = aimAt[1] - handNow[1]
        if (SystemClock.uptimeMillis() - aimTime < 600 && hypot(sx, sy) < 0.12f) {
            handShift[0] = sx
            handShift[1] = sy
        }
        aimHand()
        depthAtPress = handDepth
        press(source)
        if (inputArbiter.activeOwner != source) {
            handPressed = false
            gazeStart = null
        }
    }

    fun handCancel() {
        if (inputArbiter.cancel(activePinchSource, "hand_cancel")) {
            abortActivePress("hand_cancel")
        }
    }

    fun onPointerModeChanged() {
        val owner = inputArbiter.activeOwner
        if (owner == InputArbiter.Source.HAND || owner == InputArbiter.Source.GAZE_PINCH) {
            cancelInteraction("pointer_mode_changed")
        }
    }

    fun cancelSource(source: InputArbiter.Source, reason: String) {
        if (inputArbiter.cancel(source, reason)) abortActivePress(reason)
    }

    /**
     * Safely cancels any active press/drag/resize without emitting click, long-press, resize commit,
     * or Android ACTION_UP. Restores grabbed window pose on cancel.
     */
    fun cancelInteraction(reason: String = "") {
        inputArbiter.cancelAll(reason)
        abortActivePress(reason)
    }

    private fun abortActivePress(reason: String) {
        cancelTwoHandResize()
        directTap.cancel()
        val p = pressed
        val backup = grabBackup
        isDown = false
        pressed = null
        grabBackup = null
        handPressed = false
        gazeStart = null
        longFired = false
        swiped = false
        dwell = 0f
        dwellSpent = false
        val e = p?.element ?: return
        when {
            e.window != null -> e.window!!.touchCancel()
            e.corner -> windows.firstOrNull { it.panel === p.panel }?.let { w ->
                w.preview = null
                buildWindow(w)
            }
            e.grab && backup != null && !backup.window.closed -> {
                grabController.cancel()
                val panel = backup.window.panel
                backup.pos.copyInto(panel.pos)
                backup.targetPos.copyInto(panel.targetPos)
                panel.yaw = backup.yaw
                panel.targetYaw = backup.targetYaw
                panel.pitch = backup.pitch
                panel.targetPitch = backup.targetPitch
                panel.scale = backup.scale
                panel.targetScale = backup.targetScale
                backup.window.distance = backup.distance
                backup.window.movedByUser = backup.movedByUser
                backup.window.worldLocked = true
            }
        }
        if (reason.isNotEmpty()) android.util.Log.d("Pix", "cancelInteraction: $reason")
    }

    fun handRelease() {
        if (!handPressed) return
        val wasEmpty = lastReleaseWasEmptySpace
        val cleanClick = release(activePinchSource)
        handPressed = false
        gazeStart = null
        if (cleanClick && wasEmpty && doublePinch.onPinchClick(SystemClock.uptimeMillis()) && windows.isNotEmpty() && !homeVisible) {
            summonFocused()
        }
    }

    /** true if the press landed on something. */
    fun press(source: InputArbiter.Source = InputArbiter.Source.CONTROLLER): Boolean {
        if (!inputArbiter.acquireDown(source)) return isDown
        val h = pick()
        hit = h
        pressed = h
        isDown = true
        downAt = SystemClock.uptimeMillis()
        longFired = false
        swiped = false
        grabBackup = null
        // Pressing outside the wrist menu closes it.
        if (wrist.visible && h?.panel !== wrist) wrist.visible = false
        val e = h?.element
        if (e?.window != null) {
            focus(e.window!!)
            e.window!!.touchDown(h.x / e.w + 0.5f, 0.5f - h.y / e.h, handPressed)
        }
        pressYaw = rayYaw()
        pressPitch = rayPitch()
        grabYaw = rayYaw()
        grabPitch = rayPitch()
        if (e?.grab == true) {
            val w = windows.firstOrNull { it.panel === h.panel }
            if (w != null) {
                focus(w)
                if (w.pinned) {
                    toast("Window is pinned. Open … to unpin")
                } else {
                    grabBackup = GrabSnapshot(
                        window = w,
                        pos = w.panel.pos.copyOf(),
                        targetPos = w.panel.targetPos.copyOf(),
                        yaw = w.panel.yaw,
                        targetYaw = w.panel.targetYaw,
                        pitch = w.panel.pitch,
                        targetPitch = w.panel.targetPitch,
                        scale = w.panel.scale,
                        targetScale = w.panel.targetScale,
                        distance = w.distance,
                        movedByUser = w.movedByUser,
                    )
                    val to = FloatArray(3) { h.panel.pos[it] - eye[it] }
                    grabDistance = hypot(hypot(to[0], to[1]), to[2]).coerceAtLeast(0.3f)
                    val winYaw = deg(atan2(-to[0], -to[2]))
                    val winPitch = deg(asin((to[1] / grabDistance).coerceIn(-1f, 1f)))
                    grabYaw = angle(winYaw - grabYaw)
                    grabPitch = winPitch - grabPitch
                    grabController.begin(
                        GrabController.Pose(
                            x = w.panel.targetPos[0],
                            y = w.panel.targetPos[1],
                            z = w.panel.targetPos[2],
                            yawDeg = w.panel.targetYaw,
                            pitchDeg = w.panel.targetPitch,
                            distanceM = grabDistance,
                            scale = w.panel.targetScale,
                            worldLocked = w.worldLocked,
                        ),
                        rayYawDeg = rayYaw(),
                        rayPitchDeg = rayPitch(),
                        windowYawFromEyeDeg = winYaw,
                        windowPitchFromEyeDeg = winPitch,
                        handDepthM = if (handPressed) depthAtPress else 0f,
                    )
                }
            }
        }
        return e != null
    }

    private fun focus(win: AppWindow) {
        focused = win
    }

    private fun drag() {
        val p = pressed ?: return
        val e = p.element
        val win = e?.window
        when {
            win != null -> if (p.panel.intersect(eye, ray, tmp)) win.touchMove(tmp[0] / e.w + 0.5f, 0.5f - tmp[1] / e.h)
            e?.corner == true -> {
                val w = windows.firstOrNull { it.panel === p.panel } ?: return
                if (!p.panel.intersect(eye, ray, tmp)) return
                // Doubled around the center: the window grows equally on both sides and stays in place.
                val nw = w.clampMeters((tmp[0] - 0.026f) * 2)
                val nh = w.clampMeters((-tmp[1] - 0.027f) * 2)
                val old = w.preview
                if (old == null || abs(old[0] - nw) > 0.004f || abs(old[1] - nh) > 0.004f) {
                    w.preview = floatArrayOf(nw, nh)
                    buildWindow(w)
                }
            }
            e?.grab == true -> {
                val w = windows.firstOrNull { it.panel === p.panel } ?: return
                if (w.pinned || !grabController.active) return
                w.movedByUser = true
                val res = grabController.update(
                    eyeX = eye[0],
                    eyeY = eye[1],
                    eyeZ = eye[2],
                    rayYawDeg = rayYaw(),
                    rayPitchDeg = rayPitch(),
                    handDepthM = handDepth,
                    hasHandDepth = handPressed && depthAtPress > 0.05f,
                    axisLock = w.axisLock,
                    angleSnap = w.angleSnap,
                    tiltLock = w.tiltLock,
                ) ?: return
                w.panel.targetPos[0] = res.pose.x
                w.panel.targetPos[1] = res.pose.y
                w.panel.targetPos[2] = res.pose.z
                w.panel.targetYaw = res.pose.yawDeg
                w.panel.targetPitch = res.pose.pitchDeg
                w.panel.targetScale = res.pose.scale
                w.distance = res.pose.distanceM
                w.worldLocked = res.pose.worldLocked
                if (room.active || abs(res.pose.distanceM - grabDistance) > 0.08f) showDistance(w)
            }
            p.panel === home && tab == Tab.APPS -> {
                val moved = angle(rayYaw() - grabYaw)
                if (!swiped && !longFired && abs(moved) > if (handPressed) 10f else 6f) {
                    swiped = true
                    goTo(page + if (moved > 0) 1 else -1)
                }
            }
        }
        if (e?.onLong != null && !longFired && !swiped && !handPressed && SystemClock.uptimeMillis() - downAt > 800 && hit?.element === e) {
            longFired = true
            e.onLong?.invoke()
        }
    }

    fun release(source: InputArbiter.Source = InputArbiter.Source.CONTROLLER): Boolean {
        if (!inputArbiter.releaseUp(source)) return false
        if (!isDown) return true
        isDown = false
        val p = pressed
        pressed = null
        grabBackup = null
        val e = p?.element
        lastReleaseWasEmptySpace = e == null
        if (e == null) return true
        if (e.window != null) e.window!!.touchUp()
        else if (e.grab && grabController.active) {
            windows.firstOrNull { it.panel === p.panel }?.let { w ->
                val committed = grabController.commit(
                    GrabController.Pose(
                        w.panel.targetPos[0], w.panel.targetPos[1], w.panel.targetPos[2],
                        w.panel.targetYaw, w.panel.targetPitch, w.distance, w.panel.targetScale,
                    ),
                )
                w.worldLocked = committed.worldLocked
            }
        }
        else if (e.corner) windows.firstOrNull { it.panel === p.panel }?.let { w ->
            w.preview?.let { (pw, ph) -> w.preview = null; w.resizeTo(pw, ph) }
            buildWindow(w)
        }
        else if (!longFired && !swiped) {
            // Small slips during a hand press must not cancel the click.
            val steady = handPressed && hypot(angle(rayYaw() - pressYaw), rayPitch() - pressPitch) < 6f
            if (steady || hit?.element === e) e.onClick?.invoke()
        }
        return true
    }

    private fun panels(): List<Panel> = buildList {
        if (wrist.alpha > 0.01f) add(wrist)
        if (keyboardPanel.alpha > 0.01f) add(keyboardPanel)
        if (minimap.alpha > 0.01f) add(minimap)
        if (debugOverlay.alpha > 0.01f) add(debugOverlay)
        if (toast.alpha > 0.01f) add(toast)
        if (status.alpha > 0.01f) add(status)
        if (tabs.alpha > 0.01f) add(tabs)
        if (home.alpha > 0.01f) add(home)
        if (scan.alpha > 0.01f) add(scan)
        // Nearer windows cover farther ones.
        windows.sortedBy { w -> hypot(hypot(w.panel.pos[0] - eye[0], w.panel.pos[1] - eye[1]), w.panel.pos[2] - eye[2]) - if (w === focused) 0.3f else 0f }
            .forEach { add(it.panel) }
    }

    private fun pick(): Hit? {
        if (!pointerActive) return null
        for (panel in panels()) {
            if (!panel.visible || panel.alpha < 0.4f || !panel.intersect(eye, ray, tmp)) continue
            val (x, y, t) = tmp
            var blocked = false
            for (i in panel.elements.indices.reversed()) {
                val e = panel.elements[i]
                if (e.alpha < 0.4f || !(e.interactive || e.blocks)) continue
                if (abs(x - e.x) <= e.w / 2 + e.hitPad && abs(y - e.y) <= e.h / 2 + e.hitPad) {
                    if (e.interactive) return Hit(panel, e, x - e.x, y - e.y, t)
                    blocked = true
                }
            }
            if (blocked) return Hit(panel, null, x, y, t)
        }
        // Allow page swipes from empty space too.
        if (homeVisible && !scanning && home.intersect(eye, ray, tmp) && abs(tmp[0]) < 0.95f && abs(tmp[1]) < 0.75f) return Hit(home, null, tmp[0], tmp[1], tmp[2])
        return null
    }

    private fun updateDwell(dt: Float) {
        val e = hit?.element
        if (!prefs.dwell || !inputArbiter.canDwell(handSeen) || isDown || e == null || e.grab) {
            dwell = 0f
            dwellElement = e
            return
        }
        val still = ray[0] * dwellRay[0] + ray[1] * dwellRay[1] + ray[2] * dwellRay[2] > DWELL_COS
        if (e !== dwellElement || (e.window != null && !still)) {
            dwellElement = e
            ray.copyInto(dwellRay)
            dwell = 0f
            dwellSpent = false
        }
        if (dwellSpent) return
        dwell += dt / if (e.window != null) 1.5f else 1.1f
        if (dwell >= 1f) {
            dwell = 0f
            dwellSpent = true
            press(InputArbiter.Source.DWELL)
            release(InputArbiter.Source.DWELL)
            // If the button rebuilt the panel, the new element must not count as a "new gaze".
            hit = pick()
            dwellElement = hit?.element
        }
    }

    // ---------------------------------------------------------------- frame

    fun update(dt: Float) {
        val now = SystemClock.uptimeMillis()
        val ease = a11y().easeFactor(1f - exp(-dt * 9f))
        environment.update(dt)
        refreshStatus()
        if (toast.visible && now > toastUntil) toast.visible = false
        if (scanning) updateScan()
        scan.visible = scanning
        keyboardPanel.visible = keyboardVisible && !scanning
        minimap.visible = minimapVisible && !scanning && windows.isNotEmpty()
        if (minimap.visible && now - minimapTick > 400L) {
            minimapTick = now
            buildMinimap()
        }
        debugOverlay.visible = prefs.devTools && prefs.diagnostics && !scanning && debugOverlayText.isNotEmpty()
        for (win in windows) {
            val pill = win.panel.elements.firstOrNull { it.grab } ?: continue
            val nextState = WindowBar.resolveState(
                pinned = win.pinned,
                dragging = isDown && pressed?.panel === win.panel && pressed?.element?.grab == true,
                armed = isDown && pressed?.panel === win.panel && pressed?.element?.grab == true,
                hovered = hit?.panel === win.panel && hit?.element?.grab == true,
            )
            if (nextState != win.barState) {
                win.barState = nextState
                pill.color = WindowBar.pillColor(nextState, highContrast = prefs.highContrast)
            }
        }
        home.visible = homeVisible && !scanning
        tabs.visible = home.visible && !immersionMode.hideChrome
        status.visible = home.visible && !immersionMode.hideChrome
        val grabbing = isDown && pressed?.element?.grab == true
        // Room dot grid hidden by default (only visible in Developer Tools while room scanning is active).
        val wantWall = if (prefs.devTools && prefs.room && (scanning || grabbing)) 0.55f else 0f
        wallAlpha += (wantWall - wallAlpha) * ease
        pageAnim += (page - pageAnim) * ease
        if (wrist.visible) {
            if (hit?.panel === wrist) wristUntil = maxOf(wristUntil, now + 2000)
            if (now > wristUntil || scanning) wrist.visible = false
        }
        for (p in listOf(home, tabs, status, debugOverlay, minimap, keyboardPanel, toast, scan, wrist)) p.update(ease, eye)
        for (w in windows) {
            // Keep open windows visible right alongside the launcher on the Vision arc.
            w.panel.visible = !scanning && !w.hidden && (cinema == null || cinema === w)
            w.panel.update(if (isDown && pressed?.panel === w.panel) 1f - exp(-dt * 16f) else ease, eye)
            w.updateTexture()
            w.panel.elements.firstOrNull { it.window != null }?.let {
                it.alpha += ((if (w.hasFrame && w.hadContent) 1f else 0f) - it.alpha) * ease
            }
        }
        if (tab == Tab.APPS) layoutPages()

        hit = pick()
        val activeWin = pressed?.element?.window ?: pressed?.panel?.let { panel -> windows.firstOrNull { it.panel === panel } }
        if (isDown && activeWin != null && activeWin.closed) cancelInteraction("window_closed")
        if (twoHandResize.active) {
            val target = twoHandTarget
            if (target != null && !target.closed && handSeen && hand2Seen) {
                val h2x = (tips2[0] + tips2[2]) * 0.5f
                val h2y = (tips2[1] + tips2[3]) * 0.5f
                val span = HandInteraction.TwoHandResizeController.span(handNow[0], handNow[1], h2x, h2y)
                twoHandResize.update(span)?.let { (nw, nh) ->
                    target.preview = floatArrayOf(nw, nh)
                    buildWindow(target)
                }
            } else {
                cancelTwoHandResize()
            }
        } else if (handSeen && !handPressed && !headGaze && inputArbiter.allowsHandRay()) {
            when (directTap.update(handDepth, hit?.t ?: -1f, handPressed, now)) {
                HandInteraction.TapEvent.DOWN -> press(InputArbiter.Source.HAND)
                HandInteraction.TapEvent.UP -> release(InputArbiter.Source.HAND)
                HandInteraction.TapEvent.CANCEL -> cancelSource(InputArbiter.Source.HAND, "direct_tap_cancel")
                HandInteraction.TapEvent.NONE -> Unit
            }
        }
        if (isDown) drag()
        updateDwell(dt)
        val over = hit?.element
        for (p in panels()) for (e in p.elements) {
            val target = if (e === over && (e.onClick != null || e.grab)) 1f else 0f
            e.hover += (target - e.hover) * ease
            e.press += ((if (isDown && pressed?.element === e) 1f else 0f) - e.press) * ease
            if (e.grab) {
                val win = windows.firstOrNull { it.panel === p }
                if (win != null) {
                    val active = isDown && pressed?.element === e
                    val state = WindowBar.resolveState(win.pinned, active && !win.pinned, active, e === over)
                    if (state != win.barState) {
                        win.barState = state
                        e.color = WindowBar.pillColor(state, highContrast = prefs.highContrast)
                    }
                }
            }
        }
    }

    private fun layoutPages() {
        var index = 0
        // On opening, icons glide in from outside.
        val spread = 1f + (1f - home.alpha) * 0.35f
        var previous: Element? = null
        for (e in home.elements) {
            if (e.page < 0) continue
            val (gx, gy) = slot(index / 2 % PER_PAGE)
            val offset = e.page - pageAnim
            e.x = gx * spread + offset * 1.7f
            e.y = gy * spread + if (index % 2 == 0) 0.03f else -0.115f
            e.alpha = (1f - abs(offset) * 1.4f).coerceIn(0f, 1f)
            if (index % 2 == 1) previous?.let { e.z = it.hover * 0.02f }
            previous = e
            index++
        }
    }

    fun draw(head: FloatArray, viewProj: FloatArray, tan: FloatArray, sbsEye: Int = -1) {
        currentSbsEye = sbsEye
        environment.draw(head, tan, viewProj, eye)
        // Real 180° hemisphere / 360° equirectangular projection for MEDIA_180 / MEDIA_360 / MEDIA_SBS.
        val sphereProj = when (immersionMode) {
            ImmersionModes.Mode.MEDIA_180, ImmersionModes.Mode.MEDIA_SBS -> SphereRenderer.Projection.HALF_180
            ImmersionModes.Mode.MEDIA_360 -> SphereRenderer.Projection.FULL_360
            else -> null
        }
        if (sphereProj != null) {
            val activeWin = focused ?: windows.lastOrNull()
            val sbs = if (immersionMode == ImmersionModes.Mode.MEDIA_SBS) sbsEye else -1
            if (activeWin != null && activeWin.hasFrame) {
                sphereRenderer.draw(sphereProj, activeWin.tex, external = true, viewProj, eye, radiusM = 6.0f, sbsEye = sbs, alpha = 1f)
            } else if (environment.texture != 0) {
                sphereRenderer.draw(sphereProj, environment.texture, external = false, viewProj, eye, radiusM = 8.0f, sbsEye = sbs, alpha = 0.92f)
            }
        }
        Matrix.transposeM(headInv, 0, head, 0)
        glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ONE_MINUS_SRC_ALPHA)
        for (program in arrayOf(quad, quadExternal)) {
            program.use()
            glUniformMatrix4fv(program["uViewProj"], 1, false, viewProj, 0)
            glUniformMatrix4fv(program["uHeadInv"], 1, false, headInv, 0)
            glUniform3fv(program["uEye"], 1, eye, 0)
            glUniform1i(program["uTex"], 1)
            glUniform1i(program["uEnv"], 0)
            glUniform1i(program["uCamera"], if (environment.isCamera) 1 else 0)
            glUniform2f(program["uCamTan"], environment.camTanX, environment.camTanY)
            glUniform1f(program["uFade"], environment.fade)
        }
        if (wallAlpha > 0.02f) drawWalls(viewProj)
        Gl.bind(0, environment.texture)
        for (panel in panels().asReversed()) for (e in panel.elements) drawElement(panel, e)
        if (prefs.devTools && prefs.calibrationGrid) drawCalibrationGrid(viewProj, head)
        drawPointer(viewProj)
    }

    /** Subtle per-eye lens alignment grid (strictly Developer Tools only). */
    private fun drawCalibrationGrid(viewProj: FloatArray, head: FloatArray) {
        quad.use()
        glUniformMatrix4fv(quad["uViewProj"], 1, false, viewProj, 0)
        glUniform1i(quad["uMode"], Shaders.SOLID)
        glUniform1f(quad["uPad"], 0.002f)
        glUniform1f(quad["uHover"], 0f)
        glUniform1f(quad["uAlpha"], 0.45f)
        glUniform1f(quad["uRadius"], 0.003f)
        glUniform4f(quad["uColor"], 0.72f, 0.90f, 1.0f, 0.45f)
        val dist = 2.0f
        Matrix.setIdentityM(gridTmpM, 0)
        Matrix.translateM(gridTmpM, 0, eye[0], eye[1], eye[2])
        Matrix.multiplyMM(gridBaseM, 0, gridTmpM, 0, head, 0)
        Matrix.translateM(gridBaseM, 0, 0f, 0f, -dist)
        for (i in -3..3) {
            val offset = i * 0.28f
            val thick = if (i == 0) 0.012f else 0.006f
            // Vertical bar
            Matrix.translateM(model, 0, gridBaseM, 0, offset, 0f, 0f)
            glUniformMatrix4fv(quad["uModel"], 1, false, model, 0)
            glUniform2f(quad["uSize"], thick, 1.68f)
            drawUnit()
            // Horizontal bar
            Matrix.translateM(model, 0, gridBaseM, 0, 0f, offset, 0f)
            glUniformMatrix4fv(quad["uModel"], 1, false, model, 0)
            glUniform2f(quad["uSize"], 1.68f, thick)
            drawUnit()
        }
    }

    private fun drawWalls(viewProj: FloatArray) {
        wallProgram.use()
        glUniformMatrix4fv(wallProgram["uViewProj"], 1, false, viewProj, 0)
        glUniform1f(wallProgram["uAlpha"], wallAlpha)
        glBindBuffer(GL_ARRAY_BUFFER, 0)
        glEnableVertexAttribArray(0)
        glDisableVertexAttribArray(1)
        for (w in room.walls) {
            glUniformMatrix4fv(wallProgram["uModel"], 1, false, w.matrix, 0)
            glVertexAttribPointer(0, 2, GL_FLOAT, false, 0, w.buffer)
            glDrawArrays(GL_TRIANGLE_FAN, 0, w.polygon.size / 2)
        }
    }

    private fun drawElement(panel: Panel, e: Element) {
        val alpha = e.alpha * panel.alpha
        if (alpha < 0.01f) return
        val program = if (e.window != null) quadExternal else quad
        program.use()
        val scale = 1f - e.press * 0.05f
        place(panel.matrix, e.x, e.y, e.z + e.lift * e.hover * 0.6f, scale)
        glUniformMatrix4fv(program["uModel"], 1, false, model, 0)
        glUniform1i(program["uMode"], e.mode)
        glUniform2f(program["uSize"], e.w, e.h)
        glUniform1f(program["uPad"], if (e.mode == Shaders.SHADOW) 0.14f else 0.006f)
        glUniform1f(program["uRadius"], e.radius)
        glUniform1f(program["uAlpha"], alpha)
        glUniform1f(program["uHover"], e.hover)
        glUniform4fv(program["uColor"], 1, e.color, 0)
        val h = hit
        if (h != null && h.element === e) glUniform2f(program["uHit"], h.x, h.y)
        if (e.window != null) {
            glUniformMatrix4fv(program["uTexM"], 1, false, e.window!!.texMatrix, 0)
            Gl.bind(1, e.tex, GLES11Ext.GL_TEXTURE_EXTERNAL_OES)
        } else if (e.tex != 0) {
            Gl.bind(1, e.tex)
        }
        drawUnit()
        if (e.front != 0) {
            place(panel.matrix, e.x, e.y, e.z + 0.004f + e.lift * e.hover, scale * (1f + 0.05f * e.hover))
            glUniformMatrix4fv(program["uModel"], 1, false, model, 0)
            glUniform1f(program["uHover"], 0f)
            Gl.bind(1, e.front)
            drawUnit()
        }
    }

    private fun drawPointer(viewProj: FloatArray) {
        if (!pointerActive) return
        val t = (hit?.t ?: 2f) * 0.97f
        billboard(ray, t)
        quad.use()
        glUniformMatrix4fv(quad["uModel"], 1, false, model, 0)
        glUniform1f(quad["uPad"], 0.004f)
        glUniform1f(quad["uHover"], 0f)
        glUniform1f(quad["uAlpha"], 1f)
        glUniform4f(quad["uColor"], 1f, 1f, 1f, 0.85f)
        val size = t * if (isDown) 0.009f else 0.013f
        glUniform1i(quad["uMode"], Shaders.SOLID)
        glUniform2f(quad["uSize"], size, size)
        glUniform1f(quad["uRadius"], size / 2)
        drawUnit()
        val ring = if (handSeen) closeness.coerceAtLeast(0.01f) else if (dwell > 0.12f) dwell else 0f
        if (ring > 0f) {
            glUniform1i(quad["uMode"], Shaders.RING)
            glUniform2f(quad["uSize"], t * 0.042f, t * 0.042f)
            glUniform1f(quad["uParam"], ring)
            drawUnit()
        }
        if (handSeen && !headGaze && inputArbiter.allowsHandRay()) drawHandRay(t)
        if (handSeen && prefs.articulatedHand && hasSmoothJoints) {
            drawFullGlassHandMesh(viewProj, t, closeness)
        }
    }

    /**
     * Full seamless Vision Pro-style translucent hand silhouette (alpha ~0.10, single GL_TRIANGLES draw call).
     * Filled palm fan + 5 wide tapered fleshy finger ribbons — ZERO sticks, ZERO dots, ZERO flicker.
     */
    private fun drawFullGlassHandMesh(viewProj: FloatArray, depth: Float, close: Float) {
        val prog = handMeshProg ?: return
        val t = if (environment.realWorld) 20f else depth.coerceIn(0.45f, 2.2f)
        for (j in 0 until HandSkeleton.LANDMARK_COUNT) {
            toWorld(smoothJoints[j * 2], smoothJoints[j * 2 + 1], skelA)
            handJointPts[j * 3] = eye[0] + skelA[0] * t
            handJointPts[j * 3 + 1] = eye[1] + skelA[1] * t
            handJointPts[j * 3 + 2] = eye[2] + skelA[2] * t
        }
        var vc = 0
        fun tri(ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float, cx: Float, cy: Float, cz: Float) {
            if (vc + 9 > handMeshVerts.size) return
            handMeshVerts[vc++] = ax; handMeshVerts[vc++] = ay; handMeshVerts[vc++] = az
            handMeshVerts[vc++] = bx; handMeshVerts[vc++] = by; handMeshVerts[vc++] = bz
            handMeshVerts[vc++] = cx; handMeshVerts[vc++] = cy; handMeshVerts[vc++] = cz
        }
        fun jointTri(a: Int, b: Int, c: Int) = tri(
            handJointPts[a * 3], handJointPts[a * 3 + 1], handJointPts[a * 3 + 2],
            handJointPts[b * 3], handJointPts[b * 3 + 1], handJointPts[b * 3 + 2],
            handJointPts[c * 3], handJointPts[c * 3 + 1], handJointPts[c * 3 + 2],
        )
        // Filled palm polygon fan (wrist -> thumb base -> index -> middle -> ring -> pinky).
        jointTri(0, 1, 2)
        jointTri(0, 2, 5)
        jointTri(0, 5, 9)
        jointTri(0, 9, 13)
        jointTri(0, 13, 17)

        // Continuous tapered camera-facing ribbons per finger sharing joint miter edges (zero gaps, zero overlap seams).
        val fingers = arrayOf(
            intArrayOf(1, 2, 3, 4),
            intArrayOf(5, 6, 7, 8),
            intArrayOf(9, 10, 11, 12),
            intArrayOf(13, 14, 15, 16),
            intArrayOf(17, 18, 19, 20),
        )
        val widths = floatArrayOf(0.022f, 0.019f, 0.016f, 0.013f)
        val lx = FloatArray(4); val ly = FloatArray(4); val lz = FloatArray(4)
        val rxArr = FloatArray(4); val ryArr = FloatArray(4); val rzArr = FloatArray(4)
        for ((fIdx, f) in fingers.withIndex()) {
            val baseScale = if (fIdx == 0) 1.15f else if (fIdx == 4) 0.82f else 1.0f
            var lastUx = 0f; var lastUy = 1f; var lastUz = 0f
            for (k in 0 until 4) {
                val iCur = f[k]
                val cx = handJointPts[iCur * 3]; val cy = handJointPts[iCur * 3 + 1]; val cz = handJointPts[iCur * 3 + 2]
                val iPrev = f[(k - 1).coerceAtLeast(0)]
                val iNext = f[(k + 1).coerceAtMost(3)]
                var vx = handJointPts[iNext * 3] - handJointPts[iPrev * 3]
                var vy = handJointPts[iNext * 3 + 1] - handJointPts[iPrev * 3 + 1]
                var vz = handJointPts[iNext * 3 + 2] - handJointPts[iPrev * 3 + 2]
                val vn = kotlin.math.sqrt(vx * vx + vy * vy + vz * vz)
                if (vn > 1e-4f) {
                    vx /= vn; vy /= vn; vz /= vn
                    lastUx = vx; lastUy = vy; lastUz = vz
                } else {
                    vx = lastUx; vy = lastUy; vz = lastUz
                }
                val fx = eye[0] - cx; val fy = eye[1] - cy; val fz = eye[2] - cz
                var px = vy * fz - vz * fy; var py = vz * fx - vx * fz; var pz = vx * fy - vy * fx
                val pn = kotlin.math.sqrt(px * px + py * py + pz * pz)
                if (pn > 1e-5f) { px /= pn; py /= pn; pz /= pn } else { px = 1f; py = 0f; pz = 0f }
                val hw = t * widths[k] * baseScale
                lx[k] = cx - px * hw; ly[k] = cy - py * hw; lz[k] = cz - pz * hw
                rxArr[k] = cx + px * hw; ryArr[k] = cy + py * hw; rzArr[k] = cz + pz * hw
            }
            for (k in 0 until 3) {
                tri(lx[k], ly[k], lz[k], rxArr[k], ryArr[k], rzArr[k], lx[k + 1], ly[k + 1], lz[k + 1])
                tri(rxArr[k], ryArr[k], rzArr[k], rxArr[k + 1], ryArr[k + 1], rzArr[k + 1], lx[k + 1], ly[k + 1], lz[k + 1])
            }
            val tip = f[3]; val hwTip = t * widths[3] * baseScale * 0.85f
            val tx = handJointPts[tip * 3] + lastUx * hwTip
            val ty = handJointPts[tip * 3 + 1] + lastUy * hwTip
            val tz = handJointPts[tip * 3 + 2] + lastUz * hwTip
            tri(lx[3], ly[3], lz[3], rxArr[3], ryArr[3], rzArr[3], tx, ty, tz)
        }
        if (vc == 0) return

        prog.use()
        glUniformMatrix4fv(prog["uViewProj"], 1, false, viewProj, 0)
        // Exact soft translucent Vision Pro glass (~10% alpha; subtle lift to 17% when pinching).
        if (close > 0.72f) glUniform4f(prog["uColor"], 0.78f, 0.96f, 0.88f, 0.17f)
        else glUniform4f(prog["uColor"], 0.94f, 0.97f, 1.0f, 0.10f)

        handMeshBuf.position(0)
        handMeshBuf.put(handMeshVerts, 0, vc)
        handMeshBuf.position(0)
        glBindBuffer(GL_ARRAY_BUFFER, 0)
        glEnableVertexAttribArray(0)
        glDisableVertexAttribArray(1)
        glVertexAttribPointer(0, 3, GL_FLOAT, false, 0, handMeshBuf)
        glDrawArrays(GL_TRIANGLES, 0, vc / 3)
    }

    /** Camera-facing quad connecting A->B (never edge-on, zero flicker at any head/hand angle). */
    private fun drawBillboardSegment(ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float, width: Float) {
        val mx = (ax + bx) * 0.5f; val my = (ay + by) * 0.5f; val mz = (az + bz) * 0.5f
        val vx = bx - ax; val vy = by - ay; val vz = bz - az
        val len = kotlin.math.sqrt(vx * vx + vy * vy + vz * vz)
        if (len < 1e-4f) return
        val ux = vx / len; val uy = vy / len; val uz = vz / len
        // Forward from midpoint toward eye.
        val fx0 = eye[0] - mx; val fy0 = eye[1] - my; val fz0 = eye[2] - mz
        // Right = normalize(cross(up=u, fwd=f))
        var rx = uy * fz0 - uz * fy0
        var ry = uz * fx0 - ux * fz0
        var rz = ux * fy0 - uy * fx0
        val rn = kotlin.math.sqrt(rx * rx + ry * ry + rz * rz)
        if (rn < 1e-5f) return
        rx /= rn; ry /= rn; rz /= rn
        // Re-orthogonalize forward = cross(right, up)
        val fx = ry * uz - rz * uy
        val fy = rz * ux - rx * uz
        val fz = rx * uy - ry * ux
        model[0] = rx; model[1] = ry; model[2] = rz; model[3] = 0f
        model[4] = ux; model[5] = uy; model[6] = uz; model[7] = 0f
        model[8] = fx; model[9] = fy; model[10] = fz; model[11] = 0f
        model[12] = mx; model[13] = my; model[14] = mz; model[15] = 1f
        val capLen = len + width * 0.55f
        glUniformMatrix4fv(quad["uModel"], 1, false, model, 0)
        glUniform2f(quad["uSize"], width, capLen)
        glUniform1f(quad["uRadius"], width * 0.5f)
        drawUnit()
    }

    /** Vision-style subtle translucent billboarded ray from hand side toward cursor (zero flicker). */
    private fun drawHandRay(dist: Float) {
        val seg = HandInteraction.buildRaySegment(eye[0], eye[1], eye[2], ray[0], ray[1], ray[2], dist, leftHanded = prefs.leftHanded)
        val halfLen = seg.length * 0.5f
        val dirLen = kotlin.math.sqrt(ray[0] * ray[0] + ray[1] * ray[1] + ray[2] * ray[2]).coerceAtLeast(1e-4f)
        val ox = seg.midX - (ray[0] / dirLen) * halfLen
        val oy = seg.midY - (ray[1] / dirLen) * halfLen
        val oz = seg.midZ - (ray[2] / dirLen) * halfLen
        val ex = seg.midX + (ray[0] / dirLen) * halfLen
        val ey = seg.midY + (ray[1] / dirLen) * halfLen
        val ez = seg.midZ + (ray[2] / dirLen) * halfLen
        quad.use()
        glUniform1i(quad["uMode"], Shaders.SOLID)
        glUniform1f(quad["uPad"], 0.002f)
        glUniform1f(quad["uHover"], 0f)
        glUniform1f(quad["uAlpha"], 1f)
        val thick = if (isDown) 0.006f else 0.0038f
        if (isDown) glUniform4f(quad["uColor"], 0.55f, 0.95f, 0.72f, 0.55f)
        else if (hit?.element != null) glUniform4f(quad["uColor"], 0.90f, 0.96f, 1f, 0.42f)
        else glUniform4f(quad["uColor"], 1f, 1f, 1f, 0.22f)
        drawBillboardSegment(ox, oy, oz, ex, ey, ez, thick)
    }

    private fun billboard(dir: FloatArray, t: Float) {
        Matrix.setIdentityM(model, 0)
        Matrix.translateM(model, 0, eye[0] + dir[0] * t, eye[1] + dir[1] * t, eye[2] + dir[2] * t)
        Matrix.rotateM(model, 0, deg(atan2(-dir[0], -dir[2])), 0f, 1f, 0f)
        Matrix.rotateM(model, 0, deg(asin(dir[1].coerceIn(-1f, 1f))), 1f, 0f, 0f)
    }

    private fun place(panel: FloatArray, x: Float, y: Float, z: Float, scale: Float) {
        Matrix.translateM(model, 0, panel, 0, x, y, z)
        if (scale != 1f) Matrix.scaleM(model, 0, scale, scale, 1f)
    }

    private fun drawUnit() {
        glBindBuffer(GL_ARRAY_BUFFER, unit)
        glEnableVertexAttribArray(0)
        glDisableVertexAttribArray(1)
        glVertexAttribPointer(0, 2, GL_FLOAT, false, 0, 0)
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)
    }

    companion object {
        const val PER_PAGE = 13
        const val MAX_WINDOWS = 3
        private val DWELL_COS = cos(rad(1.3f))

        /** 4-5-4 honeycomb layout. */
        fun slot(i: Int): Pair<Float, Float> = when {
            i < 4 -> (i - 1.5f) * 0.32f to 0.345f
            i < 9 -> (i - 6f) * 0.32f to 0f
            else -> (i - 10.5f) * 0.32f to -0.345f
        }

        private fun deg(r: Float) = (r * 180.0 / PI).toFloat()
        private fun rad(d: Float) = (d * PI / 180.0).toFloat()
        private fun angle(d: Float) = ((d + 540f) % 360f + 360f) % 360f - 180f
    }
}
