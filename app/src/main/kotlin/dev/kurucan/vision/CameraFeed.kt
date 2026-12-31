package dev.kurucan.vision

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.os.SystemClock
import android.util.Log
import android.util.Size
import androidx.activity.ComponentActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * Rear camera: real-world passthrough and/or hand tracking. Frames are processed in memory only
 * and never leave the device (INTERNET is restricted strictly to loopback ADB pairing).
 */
class CameraFeed(
    private val activity: ComponentActivity,
    private val pinch: PinchDetector,
    private val onFrame: () -> Unit,
    private val onError: (String) -> Unit,
    private val onHandCapturePose: (pose: FloatArray?, timeNs: Long, valid: Boolean) -> Unit = { _, _, _ -> },
    private val lookupPoseAt: (captureTimeNs: Long, outPose: FloatArray) -> Boolean = { _, _ -> false },
    private val onSecondaryHand: (tips: FloatArray?, closeness: Float, depth: Float, pinched: Boolean) -> Unit = { _, _, _, _ -> },
    private val onHandJoints: (joints: FloatArray?) -> Unit = { },
) {
    /** While room scanning owns the camera, frames come from outside. */
    private val busy = AtomicBoolean()
    private val worker = Executors.newSingleThreadExecutor()
    private var provider: ProcessCameraProvider? = null
    @Volatile private var passthrough = false
    @Volatile private var hands = false
    @Volatile private var closed = false
    private var analysis: ImageAnalysis? = null

    val lock = Any()
    /** Read under [lock]. */
    var frame: Bitmap? = null
        private set

    // Worker thread only.
    private var landmarker: HandLandmarker? = null
    private var small: Bitmap? = null
    private var lastDetect = 0L
    @Volatile var cameraIntrinsics: DeviceProfile.CameraIntrinsics = DeviceProfile.fallbackIntrinsics()
    private var lastHand = 0L
    @Volatile private var handActiveMs = 30L
    @Volatile private var handIdleMs = 60L
    @Volatile private var handAbsentMs = 140L
    @Volatile private var passthroughTarget = Size(1280, 960)
    private var external: Bitmap? = null
    private var handsFailed = false
    private var statFrames = 0
    private var statHands = 0
    private var statInferMs = 0L
    private var statSince = 0L
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

    @Volatile var handStatus = Diagnostics.HandStatus.OFF
        private set
    @Volatile var cameraStatus = Diagnostics.CameraStatus.OFF
        private set
    @Volatile var allowTwoHands = true
    private var secondaryPinchDown = false
    private var secondaryClosedFrames = 0
    private var secondaryOpenFrames = 0
    private var secondaryMissingFrames = 0

    fun setThermalPaused(paused: Boolean) {
        if (paused) {
            handStatus = Diagnostics.HandStatus.THERMAL_PAUSED
            cameraStatus = Diagnostics.CameraStatus.THERMAL_PAUSED
        } else {
            if (handStatus == Diagnostics.HandStatus.THERMAL_PAUSED) handStatus = if (hands) Diagnostics.HandStatus.SEARCHING else Diagnostics.HandStatus.OFF
            if (cameraStatus == Diagnostics.CameraStatus.THERMAL_PAUSED) cameraStatus = if (passthrough) Diagnostics.CameraStatus.OPENING else Diagnostics.CameraStatus.OFF
        }
    }

    fun setPermissionDenied() {
        cameraStatus = Diagnostics.CameraStatus.NO_PERMISSION
        handStatus = Diagnostics.HandStatus.OFF
    }

    fun configure(passthrough: Boolean, hands: Boolean) {
        if (closed) return
        if (passthrough == this.passthrough && hands == this.hands) return
        this.passthrough = passthrough
        this.hands = hands
        if (!hands) handStatus = Diagnostics.HandStatus.OFF
        else if (!handsFailed && handStatus == Diagnostics.HandStatus.OFF) handStatus = Diagnostics.HandStatus.STARTING
        if (!passthrough && !hands) {
            if (cameraStatus != Diagnostics.CameraStatus.THERMAL_PAUSED && cameraStatus != Diagnostics.CameraStatus.NO_PERMISSION) {
                cameraStatus = Diagnostics.CameraStatus.OFF
            }
            provider?.unbindAll()
            runCatching { worker.execute { pinch.reset() } }
            return
        }
        cameraStatus = Diagnostics.CameraStatus.OPENING
        val future = ProcessCameraProvider.getInstance(activity)
        future.addListener({
            if (closed) return@addListener
            try {
                provider = future.get()
                if (!closed) bind()
            } catch (e: Exception) {
                Log.e("Pix", "camera", e)
                cameraStatus = Diagnostics.CameraStatus.ERROR
                onError("Couldn't open the camera")
            }
        }, activity.mainExecutor)
    }

    /** Keep the image upright if the display rotates to landscape later. */
    fun onRotation(rotation: Int) {
        analysis?.targetRotation = rotation
    }

    fun close() {
        if (closed) return
        closed = true
        provider?.unbindAll()
        runCatching {
            worker.execute {
                landmarker?.close()
                landmarker = null
            }
        }
        worker.shutdown()
    }

    fun applyThermalRung(rung: ThermalController.Rung) {
        handActiveMs = rung.handActiveMs
        handIdleMs = rung.handIdleMs
        handAbsentMs = rung.handAbsentMs
        val nextSize = Size(rung.passthroughW, rung.passthroughH)
        if (nextSize != passthroughTarget) {
            passthroughTarget = nextSize
            if (passthrough && provider != null && !closed) {
                activity.mainExecutor.execute { if (passthrough && !closed) runCatching { bind() } }
            }
        }
    }

    private fun bind() {
        val p = provider ?: return
        val passthrough = passthrough
        val hands = hands
        p.unbindAll()
        if (!passthrough && !hands) return
        val size = if (passthrough) passthroughTarget else Size(640, 480)
        val analysis = ImageAnalysis.Builder()
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                    .setResolutionStrategy(
                        ResolutionStrategy(size, ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER),
                    ).build(),
            )
            .setTargetRotation(runCatching { activity.display?.rotation ?: android.view.Surface.ROTATION_90 }.getOrDefault(android.view.Surface.ROTATION_90))
            .build()
        this.analysis = analysis
        analysis.setAnalyzer(worker) { image ->
            image.use {
                store(it)
                if (passthrough) {
                    cameraStatus = Diagnostics.CameraStatus.LIVE_CAMERAX
                    onFrame()
                }
                if (hands && due()) frame?.let { f ->
                    val captureNs = it.imageInfo.timestamp
                    val poseScratch = FloatArray(16)
                    val validPose = HeadPoseBuffer.isCompatibleClock(captureNs, SystemClock.elapsedRealtimeNanos()) &&
                        lookupPoseAt(captureNs, poseScratch)
                    activeCapturePose = if (validPose) poseScratch else null
                    activeCaptureValid = validPose
                    activeCaptureTimeNs = captureNs
                    val intr = cameraIntrinsics
                    detect(f) { x, y, out, i ->
                        out[i] = (x - intr.cxNorm) / intr.fxNorm
                        out[i + 1] = (intr.cyNorm - y) / intr.fyNorm
                    }
                }
            }
        }
        runCatching { p.bindToLifecycle(activity, CameraSelector.DEFAULT_BACK_CAMERA, analysis) }
            .onFailure {
                Log.e("Pix", "camera bind failed", it)
                cameraStatus = Diagnostics.CameraStatus.ERROR
            }
    }

    private fun store(image: ImageProxy) {
        val source = image.toBitmap()
        val rotation = image.imageInfo.rotationDegrees
        val sideways = rotation % 180 != 0
        val w = if (sideways) source.height else source.width
        val h = if (sideways) source.width else source.height
        synchronized(lock) {
            val target = frame?.takeIf { it.width == w && it.height == h }
                ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { frame = it }
            val m = Matrix().apply {
                postTranslate(-source.width / 2f, -source.height / 2f)
                postRotate(rotation.toFloat())
                postTranslate(w / 2f, h / 2f)
            }
            Canvas(target).drawBitmap(source, m, null)
        }
        source.recycle()
    }

    /** Check often while a hand is visible and rarely once it has been gone a while; scaled by thermal controller. */
    private fun due(): Boolean {
        val now = SystemClock.uptimeMillis()
        val idle = now - lastHand
        return now - lastDetect >= if (idle < 1500) handActiveMs else if (idle < 4000) handIdleMs else handAbsentMs
    }

    private var handPixels: java.nio.ByteBuffer? = null
    private var activeCapturePose: FloatArray? = null
    private var activeCaptureValid = false
    private var activeCaptureTimeNs = 0L

    /** Whether a new hand image should be requested (rate limit and idle worker). */
    fun wantsHands(): Boolean = due() && !busy.get()

    /** GL thread: buffer to fill if hands should be detected, otherwise null. */
    fun handBuffer(w: Int, h: Int): java.nio.ByteBuffer? {
        if (!due() || !busy.compareAndSet(false, true)) return null
        return handPixels?.takeIf { it.capacity() == w * h * 4 }
            ?: java.nio.ByteBuffer.allocateDirect(w * h * 4).also { handPixels = it }
    }

    /** [lens]: fx, fy, cx, cy relative to the texture (0..1). [flip]: the image was read rotated 180 degrees. */
    fun submitBuffer(
        w: Int,
        h: Int,
        lens: FloatArray,
        flip: Boolean,
        filled: Boolean,
        capturePose: FloatArray? = null,
        capturePoseValid: Boolean = false,
        captureTimeNs: Long = 0L,
    ) {
        if (!filled) return busy.set(false)
        val l = lens.copyOf()
        val poseCopy = if (capturePose != null && capturePoseValid) capturePose.copyOf() else null
        val ok = runCatching {
            worker.execute {
                try {
                    val bitmap = external?.takeIf { it.width == w && it.height == h }
                        ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { external = it }
                    handPixels!!.rewind()
                    bitmap.copyPixelsFromBuffer(handPixels!!)
                    activeCapturePose = poseCopy
                    activeCaptureValid = poseCopy != null
                    activeCaptureTimeNs = captureTimeNs
                    detect(bitmap) { x, y, out, i ->
                        val u = if (flip) 1 - x else x
                        val v = if (flip) 1 - y else y
                        val s = if (flip) -1f else 1f
                        out[i] = s * (u - l[2]) / l[0]
                        out[i + 1] = s * (l[3] - v) / l[1]
                    }
                } catch (e: Exception) {
                    Log.w("Pix", "hand image", e)
                } finally {
                    busy.set(false)
                }
            }
        }.isSuccess
        if (!ok) busy.set(false)
    }

    fun handsStopped() {
        runCatching { worker.execute { pinch.reset() } }
    }

    private fun detect(source: Bitmap, project: (Float, Float, FloatArray, Int) -> Unit) {
        val now = SystemClock.uptimeMillis()
        lastDetect = now
        if (handsFailed) return
        // An already small image is passed as is, keeping its aspect ratio.
        val target = if (source.width <= DETECT_W) source else
            (small ?: Bitmap.createBitmap(DETECT_W, DETECT_H, Bitmap.Config.ARGB_8888).also { small = it }).also {
                Canvas(it).drawBitmap(source, null, Rect(0, 0, DETECT_W, DETECT_H), paint)
            }
        try {
            val detector = landmarker ?: create().also { landmarker = it }
            val t0 = SystemClock.uptimeMillis()
            val result = detector.detectForVideo(BitmapImageBuilder(target).build(), now)
            statInferMs += SystemClock.uptimeMillis() - t0
            handle(result, project)
        } catch (e: Exception) {
            Log.e("Pix", "hand tracking", e)
            handsFailed = true
            handStatus = Diagnostics.HandStatus.ERROR
            onError("Couldn't start hand tracking")
        }
    }

    private var lastPalm = 0f
    private var missedHandFrames = 0

    private fun handle(result: HandLandmarkerResult, project: (Float, Float, FloatArray, Int) -> Unit) {
        statFrames++
        val hand = result.landmarks().firstOrNull()
        val world = result.worldLandmarks().firstOrNull()
        if (hand == null || world == null) {
            if (++missedHandFrames >= 3) handStatus = Diagnostics.HandStatus.SEARCHING
            if (missedHandFrames >= 5) onHandJoints(null)
            handleSecondaryHand(null, null, 0f, project)
            stats(null)
            return pinch.lost()
        }
        missedHandFrames = 0
        statHands++
        handStatus = Diagnostics.HandStatus.VISIBLE
        fun distance(a: Int, b: Int) = sqrt(
            (world[a].x() - world[b].x()).let { it * it } + (world[a].y() - world[b].y()).let { it * it } +
                (world[a].z() - world[b].z()).let { it * it },
        )
        val gap = distance(4, 8) / distance(0, 9).coerceAtLeast(0.01f)
        lastHand = SystemClock.uptimeMillis()
        val tips = FloatArray(10)
        for ((i, joint) in TIPS.withIndex()) project(hand[joint].x(), hand[joint].y(), tips, i * 2)
        // Distance = real size / angular size; several palm edges together so it stays stable as the hand turns.
        var real = 0f
        var seen = 0f
        val a = FloatArray(2)
        val b = FloatArray(2)
        for ((p, q) in PALM) {
            real += hypot(world[p].x() - world[q].x(), world[p].y() - world[q].y())
            project(hand[p].x(), hand[p].y(), a, 0)
            project(hand[q].x(), hand[q].y(), b, 0)
            seen += hypot(a[0] - b[0], a[1] - b[1])
        }
        // Palm facing: winding of wrist, index and pinky knuckles (clockwise) + which hand it is.
        // MediaPipe assumes a mirrored image; with the rear camera the right hand is reported as "Left".
        val w0 = FloatArray(2); project(hand[0].x(), hand[0].y(), w0, 0)
        project(hand[5].x(), hand[5].y(), a, 0)
        project(hand[17].x(), hand[17].y(), b, 0)
        val ax = a[0] - w0[0]; val ay = a[1] - w0[1]; val bx = b[0] - w0[0]; val by = b[1] - w0[1]
        val turn = (ax * by - ay * bx) / (hypot(ax, ay) * hypot(bx, by)).coerceAtLeast(1e-5f)
        val label = result.handedness().firstOrNull()?.firstOrNull()?.categoryName()
        // Never discard a tracked hand over noisy handedness score (caused SEARCHING/drops on A54);
        // use handedness confidence only to gate palm-facing wrist menu trigger.
        val handednessConf = result.handedness().firstOrNull()?.firstOrNull()?.score() ?: 0.5f
        val joints = if (hand.size >= HandSkeleton.LANDMARK_COUNT) {
            FloatArray(HandSkeleton.LANDMARK_COUNT * 2).also { out ->
                for (j in 0 until HandSkeleton.LANDMARK_COUNT) project(hand[j].x(), hand[j].y(), out, j * 2)
            }
        } else null
        onHandJoints(joints)
        val palm = if (handednessConf >= 0.45f) when (label) { "Left" -> turn; "Right" -> -turn; else -> 0f } else 0f
        lastPalm = palm
        stats(gap)
        onHandCapturePose(activeCapturePose?.copyOf(), activeCaptureTimeNs, activeCaptureValid)
        pinch.update(tips, gap, real / seen.coerceAtLeast(0.01f), palm, confidence = handednessConf.coerceAtLeast(0.55f))
        if (allowTwoHands && result.landmarks().size >= 2 && result.worldLandmarks().size >= 2) {
            val conf2 = result.handedness().getOrNull(1)?.firstOrNull()?.score() ?: 1f
            handleSecondaryHand(result.landmarks()[1], result.worldLandmarks()[1], conf2, project)
        } else {
            handleSecondaryHand(null, null, 0f, project)
        }
    }

    private fun handleSecondaryHand(
        hand: List<com.google.mediapipe.tasks.components.containers.NormalizedLandmark>?,
        world: List<com.google.mediapipe.tasks.components.containers.Landmark>?,
        confidence: Float,
        project: (Float, Float, FloatArray, Int) -> Unit,
    ) {
        if (hand == null || world == null || confidence < PinchDetector.MIN_CONFIDENCE) {
            if (++secondaryMissingFrames >= 4) {
                secondaryClosedFrames = 0
                secondaryOpenFrames = 0
                secondaryPinchDown = false
                onSecondaryHand(null, 0f, 0f, false)
            }
            return
        }
        secondaryMissingFrames = 0
        fun dist2(a: Int, b: Int) = sqrt(
            (world[a].x() - world[b].x()).let { it * it } + (world[a].y() - world[b].y()).let { it * it } +
                (world[a].z() - world[b].z()).let { it * it },
        )
        val gap = dist2(4, 8) / dist2(0, 9).coerceAtLeast(0.01f)
        val tips2 = FloatArray(10)
        for ((i, joint) in TIPS.withIndex()) project(hand[joint].x(), hand[joint].y(), tips2, i * 2)
        val close = ((PinchDetector.FAR - gap) / (PinchDetector.FAR - PinchDetector.CLOSE)).coerceIn(0f, 1f)
        if (!secondaryPinchDown) {
            secondaryClosedFrames = if (gap < PinchDetector.CLOSE) secondaryClosedFrames + 1 else 0
            if (secondaryClosedFrames >= 2) secondaryPinchDown = true
        } else {
            secondaryOpenFrames = if (gap > PinchDetector.OPEN) secondaryOpenFrames + 1 else 0
            if (secondaryOpenFrames >= 2) secondaryPinchDown = false
        }
        var real = 0f; var seen = 0f
        val a = FloatArray(2); val b = FloatArray(2)
        for ((p, q) in PALM) {
            real += hypot(world[p].x() - world[q].x(), world[p].y() - world[q].y())
            project(hand[p].x(), hand[p].y(), a, 0)
            project(hand[q].x(), hand[q].y(), b, 0)
            seen += hypot(a[0] - b[0], a[1] - b[1])
        }
        onSecondaryHand(tips2, close, real / seen.coerceAtLeast(0.01f), secondaryPinchDown)
    }

    /** Only numbers are logged, for tuning; images are never stored. */
    private fun stats(gap: Float?) {
        val now = SystemClock.uptimeMillis()
        if (now - statSince < 1000) return
        val avgMs = if (statFrames > 0) statInferMs / statFrames else 0L
        Log.i("Pix", "hand: frames=$statFrames seen=$statHands avgMs=$avgMs gap=${gap?.let { "%.2f".format(it) } ?: "-"} palm=${"%.2f".format(lastPalm)}")
        statSince = now
        statFrames = 0
        statHands = 0
        statInferMs = 0L
    }

    private fun create(): HandLandmarker {
        fun build(delegate: Delegate, maxHands: Int) = HandLandmarker.createFromOptions(
            activity.applicationContext,
            HandLandmarker.HandLandmarkerOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetPath("hand_landmarker.task").setDelegate(delegate).build())
                .setRunningMode(RunningMode.VIDEO)
                .setNumHands(maxHands)
                // Tuned lower for A54 rear camera at arm's length so hands don't stay stuck on SEARCHING.
                .setMinHandDetectionConfidence(0.28f)
                .setMinHandPresenceConfidence(0.25f)
                .setMinTrackingConfidence(0.25f)
                .build(),
        )
        // Run on CPU (XNNPACK SIMD) so MediaPipe NEVER stalls/preempts Mali-G68 VR rendering (eliminates p95 80ms spikes!).
        val maxHands = if (allowTwoHands) 2 else 1
        return try {
            build(Delegate.CPU, maxHands)
        } catch (e: Exception) {
            Log.w("Pix", "CPU hand delegate failed, trying GPU", e)
            build(Delegate.GPU, maxHands)
        }
    }

    private companion object {
        const val DETECT_W = 480
        const val DETECT_H = 360
        val TIPS = intArrayOf(4, 8, 12, 16, 20)
        val PALM = listOf(0 to 5, 0 to 17, 5 to 17, 0 to 9)
    }
}
