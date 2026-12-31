package dev.kurucan.vision

import android.graphics.SurfaceTexture
import android.os.SystemClock
import android.view.MotionEvent
import android.view.Surface
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.hypot

/** A virtual display plus its 3D window. Texture work happens on the GL thread. */
class AppWindow(val app: AppEntry, startWide: Boolean, private val shell: ShellClient) {
    val panel = Panel(dist = 2f, free = true)
    val tex = Gl.externalTexture()
    val texMatrix = FloatArray(16)
    private val texture = SurfaceTexture(tex)
    val surface = Surface(texture)
    private val frameReady = AtomicBoolean()

    @Volatile var displayId = -1
    @Volatile var closed = false
    val launchedAt = SystemClock.uptimeMillis()
    var hadContent = false
    var hasFrame = false
        private set
    var size = 1f
    var movedByUser = false
    var pinned = false
    var hidden = false
    var moreOpen = false
    var barState = WindowBar.State.IDLE
    var axisLock = GrabController.AxisLock.FREE
    var angleSnap = GrabController.AngleSnap.OFF
    var tiltLock = false
    var worldLocked = true
    /** Distance when placed (meters). */
    var distance = 2f
    private var lastFlip = 0L

    /** Pixel size of the virtual display; freely resizable from the corner. Default 960x600 per Wave A+ gate. */
    var pixelW = WindowSlots.initialSize(startWide).first
        private set
    var pixelH = WindowSlots.initialSize(startWide).second
        private set
    val wide get() = pixelW > pixelH
    /** Size shown while dragging the corner, until released (meters). */
    var preview: FloatArray? = null
    val width get() = preview?.get(0) ?: (pixelW * METERS_PER_PX * size)
    val height get() = preview?.get(1) ?: (pixelH * METERS_PER_PX * size)

    /** Converts the requested size in meters to pixels; the app re-lays out for the new size. */
    fun resizeTo(widthM: Float, heightM: Float) {
        val w = pixelsFor(widthM)
        val h = pixelsFor(heightM)
        if (w == pixelW && h == pixelH) return
        pixelW = w
        pixelH = h
        texture.setDefaultBufferSize(pixelW, pixelH)
        shell.call { it.resizeDisplay(displayId, pixelW, pixelH, DPI) }
    }

    /** Closest size within limits (meters). */
    fun clampMeters(m: Float) = pixelsFor(m) * METERS_PER_PX * size

    private fun pixelsFor(m: Float) = ((m / (METERS_PER_PX * size)).toInt().coerceIn(MIN_PX, MAX_PX) / 2) * 2

    private val touch = TouchForwarder { action, x, y, dt ->
        shell.call { it.touch(displayId, action, x.coerceIn(0f, pixelW - 1f), y.coerceIn(0f, pixelH - 1f), dt) }
    }

    init {
        texture.setDefaultBufferSize(pixelW, pixelH)
        texture.setOnFrameAvailableListener { frameReady.set(true) }
    }

    fun updateTexture() {
        if (frameReady.getAndSet(false)) {
            texture.updateTexImage()
            texture.getTransformMatrix(texMatrix)
            hasFrame = true
        }
    }

    /** The window follows the app's requested orientation; rate-limited so it doesn't flip back and forth. */
    fun flip(force: Boolean): Boolean {
        val now = SystemClock.uptimeMillis()
        if (!force && now - lastFlip < 1200) return false
        lastFlip = now
        pixelW = pixelH.also { pixelH = pixelW }
        texture.setDefaultBufferSize(pixelW, pixelH)
        shell.call { it.resizeDisplay(displayId, pixelW, pixelH, DPI) }
        return true
    }

    /** u,v: 0..1 inside the window, from the top-left corner. */
    fun touchDown(u: Float, v: Float, hand: Boolean) {
        if (closed) return
        touch.down(u * pixelW, v * pixelH, SystemClock.uptimeMillis(), if (hand) 44f else 26f)
    }

    fun touchMove(u: Float, v: Float) {
        if (closed) return
        touch.move(u * pixelW, v * pixelH)
    }

    fun touchUp() = touch.up()

    /** Cancels any active touch gesture with ACTION_CANCEL so the target app never registers a click. */
    fun touchCancel() = touch.cancel()

    /** Marks the window destroyed and cancels any in-flight touch. */
    fun markClosed() {
        closed = true
        touch.markClosed()
    }

    fun scroll(u: Float, v: Float, h: Float, amount: Float) {
        if (closed) return
        shell.call { it.scroll(displayId, u * pixelW, v * pixelH, h, amount) }
    }

    fun releaseTexture() {
        markClosed()
        surface.release()
        texture.release()
        Gl.delete(tex)
    }

    companion object {
        const val LONG = 1200
        const val SHORT = 720
        const val DPI = 270
        const val METERS_PER_PX = 0.00132f
        const val MIN_PX = 400
        const val MAX_PX = 2000
    }
}

/**
 * Pure Kotlin touch state machine so cancel/destruction guarantees are unit-testable on JVM.
 * Sends ACTION_CANCEL on cancel or close, never ACTION_UP, and ignores duplicate cancels/ups.
 */
class TouchForwarder(
    private val send: (action: Int, x: Float, y: Float, downTime: Long) -> Unit,
) {
    private var active = false
    private var closed = false
    private var downTime = 0L
    private var startX = 0f
    private var startY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var dragging = false
    private var deadZone = 26f

    val isActive: Boolean get() = active
    val isClosed: Boolean get() = closed

    fun down(x: Float, y: Float, nowMs: Long, deadZonePx: Float) {
        if (closed) return
        if (active) cancel()
        deadZone = deadZonePx
        downTime = nowMs
        startX = x
        startY = y
        lastX = x
        lastY = y
        dragging = false
        active = true
        send(MotionEvent.ACTION_DOWN, startX, startY, downTime)
    }

    fun move(x: Float, y: Float) {
        if (!active || closed) return
        // Natural head jitter must not turn a tap into a scroll.
        if (!dragging) {
            if (hypot(x - startX, y - startY) < deadZone) return
            dragging = true
        }
        lastX = x
        lastY = y
        send(MotionEvent.ACTION_MOVE, x, y, downTime)
    }

    fun up() {
        if (!active || closed) return
        active = false
        val x = if (dragging) lastX else startX
        val y = if (dragging) lastY else startY
        dragging = false
        send(MotionEvent.ACTION_UP, x, y, downTime)
    }

    fun cancel() {
        if (!active) return
        active = false
        val x = if (dragging) lastX else startX
        val y = if (dragging) lastY else startY
        dragging = false
        send(MotionEvent.ACTION_CANCEL, x, y, downTime)
    }

    fun markClosed() {
        if (active) cancel()
        closed = true
    }
}
