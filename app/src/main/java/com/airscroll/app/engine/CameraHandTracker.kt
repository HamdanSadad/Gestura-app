package com.airscroll.app.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.util.Size
import androidx.camera.core.AspectRatio
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.UseCase
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.airscroll.app.data.AirScrollSettings
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.ByteBuffer
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

data class HandLandmarkPoint(
    val x: Float,
    val y: Float
)

data class HandTrackingOverlayFrame(
    val handDetected: Boolean = false,
    val isSingleFingerPose: Boolean = false,
    val landmarks: List<HandLandmarkPoint> = emptyList(),
    val tipX: Float = 0.5f,
    val tipY: Float = 0.5f,
    val imageWidth: Int = 240,
    val imageHeight: Int = 320,
    val isInEntryGrace: Boolean = false,
    val isInCooldown: Boolean = false
)

/**
 * Unified CameraX + MediaPipe HandLandmarker tracker used identically by both the
 * background foreground service and the in-app Live Camera Preview & Skeleton Tracking screen.
 *
 * Rotates and horizontally mirrors each low-res RGBA frame into an upright selfie-mirror Bitmap
 * before running MediaPipe so output landmarks are ALWAYS in upright screen-aligned [0..1]
 * coordinates in both Portrait and Landscape orientations (1:1 match with PreviewView).
 */
class CameraHandTracker(
    private val context: Context,
    private val gestureDetector: GestureDetectorEngine = GestureDetectorEngine(),
    private val frameThrottler: FrameThrottler = FrameThrottler(),
    private val onGestureDetected: (DetectedGesture) -> Unit,
    private val onCameraInUse: () -> Unit = {},
    private val onError: (String) -> Unit = {}
) {
    private val appContext = context.applicationContext
    private val mainExecutor = ContextCompat.getMainExecutor(appContext)
    private val analyzerExecutor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "Gestura-HandTracker").apply {
            priority = Thread.NORM_PRIORITY
        }
    }

    private val isActive = AtomicBoolean(false)
    private val isReleased = AtomicBoolean(false)

    @Volatile
    private var handLandmarker: HandLandmarker? = null

    @Volatile
    private var cameraProvider: ProcessCameraProvider? = null

    @Volatile
    private var emitOverlayFrames: Boolean = false

    // Hot-path reusable buffers (accessed exclusively on analyzerExecutor)
    private var rawReusableBitmap: Bitmap? = null
    private var uprightReusableBitmap: Bitmap? = null
    private var uprightCanvas: Canvas? = null
    private val transformMatrix = Matrix()
    private var reusableRowPackedBuffer: ByteBuffer? = null
    private var lastInferenceTimestampMs: Long = 0L

    private val powerManager: PowerManager? =
        appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager

    private val thermalListener = PowerManager.OnThermalStatusChangedListener { status ->
        frameThrottler.updateThermalStatus(status)
    }
    private var isThermalListenerRegistered = false

    private val _trackingOverlay = MutableStateFlow(HandTrackingOverlayFrame())
    val trackingOverlay: StateFlow<HandTrackingOverlayFrame> = _trackingOverlay.asStateFlow()

    val powerState: StateFlow<TrackingPowerState> = frameThrottler.powerState

    fun updateSettings(settings: AirScrollSettings) {
        gestureDetector.updateConfig(
            movementThreshold = settings.movementThreshold,
            cooldownMs = settings.cooldownMs,
            mappings = settings.gestureMappings
        )
    }

    fun start(
        lifecycleOwner: LifecycleOwner,
        previewSurfaceProvider: Preview.SurfaceProvider? = null
    ) {
        if (isReleased.get()) return
        if (!isActive.compareAndSet(false, true)) return

        emitOverlayFrames = previewSurfaceProvider != null
        _trackingOverlay.value = HandTrackingOverlayFrame()
        frameThrottler.reset()
        gestureDetector.reset()
        registerThermalListener()

        analyzerExecutor.execute {
            val initialized = ensureHandLandmarkerInitialized()
            if (!initialized) {
                isActive.set(false)
                unregisterThermalListener()
                return@execute
            }

            mainExecutor.execute {
                if (isActive.get() && !isReleased.get()) {
                    bindCameraUseCases(lifecycleOwner, previewSurfaceProvider)
                }
            }
        }
    }

    fun pause() {
        frameThrottler.setPaused(true)
        gestureDetector.reset()
        _trackingOverlay.value = HandTrackingOverlayFrame()
        mainExecutor.execute {
            runCatching { cameraProvider?.unbindAll() }
                .onFailure { Log.w(TAG, "Error unbinding camera during pause", it) }
        }
    }

    fun resume(
        lifecycleOwner: LifecycleOwner,
        previewSurfaceProvider: Preview.SurfaceProvider? = null
    ) {
        if (isReleased.get() || !isActive.get()) return
        emitOverlayFrames = previewSurfaceProvider != null
        frameThrottler.setPaused(false)
        gestureDetector.reset()
        mainExecutor.execute {
            if (isActive.get() && !isReleased.get()) {
                bindCameraUseCases(lifecycleOwner, previewSurfaceProvider)
            }
        }
    }

    fun stop() {
        if (!isActive.compareAndSet(true, false)) {
            frameThrottler.setPaused(true)
            return
        }

        emitOverlayFrames = false
        _trackingOverlay.value = HandTrackingOverlayFrame()
        frameThrottler.setPaused(true)
        gestureDetector.reset()
        unregisterThermalListener()

        mainExecutor.execute {
            runCatching { cameraProvider?.unbindAll() }
                .onFailure { Log.w(TAG, "Error unbinding camera during stop", it) }
        }

        if (!analyzerExecutor.isShutdown) {
            analyzerExecutor.execute {
                closeHandLandmarkerLocked()
                releaseHotPathBuffersLocked()
            }
        }
    }

    fun release() {
        if (!isReleased.compareAndSet(false, true)) return
        stop()
        analyzerExecutor.shutdown()
    }

    private fun ensureHandLandmarkerInitialized(): Boolean {
        if (handLandmarker != null) return true

        val hasModelAsset = runCatching {
            appContext.assets.open(MODEL_ASSET_PATH).use { true }
        }.getOrDefault(false)

        if (!hasModelAsset) {
            val message = "Model $MODEL_ASSET_PATH tidak ditemukan di app/src/main/assets/"
            Log.e(TAG, message)
            onError(message)
            return false
        }

        val landmarker = createHandLandmarker(Delegate.GPU) ?: createHandLandmarker(Delegate.CPU)
        if (landmarker == null) {
            val message = "Gagal menginisialisasi MediaPipe HandLandmarker"
            Log.e(TAG, message)
            onError(message)
            return false
        }

        handLandmarker = landmarker
        return true
    }

    private fun createHandLandmarker(delegate: Delegate): HandLandmarker? {
        return runCatching {
            val baseOptions = BaseOptions.builder()
                .setModelAssetPath(MODEL_ASSET_PATH)
                .setDelegate(delegate)
                .build()

            val options = HandLandmarker.HandLandmarkerOptions.builder()
                .setBaseOptions(baseOptions)
                .setRunningMode(RunningMode.VIDEO)
                .setNumHands(MAX_NUM_HANDS)
                .setMinHandDetectionConfidence(MIN_DETECTION_CONFIDENCE)
                .setMinHandPresenceConfidence(MIN_PRESENCE_CONFIDENCE)
                .setMinTrackingConfidence(MIN_TRACKING_CONFIDENCE)
                .build()

            HandLandmarker.createFromOptions(appContext, options)
        }.onFailure { error ->
            Log.w(TAG, "Failed to initialize HandLandmarker with delegate=$delegate", error)
        }.getOrNull()
    }

    private fun bindCameraUseCases(
        lifecycleOwner: LifecycleOwner,
        previewSurfaceProvider: Preview.SurfaceProvider?
    ) {
        val providerFuture = ProcessCameraProvider.getInstance(appContext)
        providerFuture.addListener(
            {
                if (!isActive.get() || isReleased.get()) return@addListener

                val provider = runCatching { providerFuture.get() }
                    .onFailure { error ->
                        Log.e(TAG, "Failed to obtain ProcessCameraProvider", error)
                        onError("Gagal mengakses layanan kamera")
                    }
                    .getOrNull() ?: return@addListener

                cameraProvider = provider

                val cameraSelector = CameraSelector.DEFAULT_FRONT_CAMERA
                val hasFrontCamera = runCatching { provider.hasCamera(cameraSelector) }
                    .getOrDefault(false)

                if (!hasFrontCamera) {
                    onError("Kamera depan tidak tersedia pada perangkat ini")
                    stop()
                    return@addListener
                }

                val analysisResolutionSelector = ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            TARGET_ANALYSIS_RESOLUTION,
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER
                        )
                    )
                    .build()

                val imageAnalysis = ImageAnalysis.Builder()
                    .setResolutionSelector(analysisResolutionSelector)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .build()
                    .apply {
                        setAnalyzer(analyzerExecutor, ::analyzeFrame)
                    }

                val useCases = mutableListOf<UseCase>(imageAnalysis)
                if (previewSurfaceProvider != null) {
                    val previewSelector = ResolutionSelector.Builder()
                        .setAspectRatioStrategy(
                            AspectRatioStrategy(
                                AspectRatio.RATIO_4_3,
                                AspectRatioStrategy.FALLBACK_RULE_AUTO
                            )
                        )
                        .build()
                    val preview = Preview.Builder()
                        .setResolutionSelector(previewSelector)
                        .build()
                        .apply {
                            surfaceProvider = previewSurfaceProvider
                        }
                    useCases.add(preview)
                }

                runCatching {
                    provider.unbindAll()
                    val camera = provider.bindToLifecycle(
                        lifecycleOwner,
                        cameraSelector,
                        *useCases.toTypedArray()
                    )
                    observeCameraState(camera, lifecycleOwner)
                }.onFailure { error ->
                    Log.e(TAG, "Failed to bind CameraX use cases", error)
                    onError("Kamera sedang digunakan atau tidak dapat dibuka")
                    onCameraInUse()
                }
            },
            mainExecutor
        )
    }

    private fun observeCameraState(
        camera: androidx.camera.core.Camera,
        lifecycleOwner: LifecycleOwner
    ) {
        camera.cameraInfo.cameraState.observe(lifecycleOwner) { state ->
            val error = state.error ?: return@observe
            when (error.code) {
                CameraState.ERROR_CAMERA_IN_USE,
                CameraState.ERROR_MAX_CAMERAS_IN_USE -> {
                    Log.w(TAG, "Camera taken over by another app (code=${error.code})")
                    pause()
                    onCameraInUse()
                }

                CameraState.ERROR_CAMERA_DISABLED,
                CameraState.ERROR_CAMERA_FATAL_ERROR -> {
                    Log.e(TAG, "Camera fatal/disabled error (code=${error.code})")
                    pause()
                    onError("Kamera tidak dapat diakses (kode ${error.code})")
                }
            }
        }
    }

    private fun analyzeFrame(imageProxy: ImageProxy) {
        val nowMs = SystemClock.uptimeMillis()
        var uprightFrame: Bitmap? = null

        try {
            if (!isActive.get() || isReleased.get()) return
            if (!frameThrottler.shouldProcessFrame(nowMs)) return

            val rotationDegrees = normalizeRotation(imageProxy.imageInfo.rotationDegrees)
            val rawBitmap = copyRgbaImageToReusableBitmap(imageProxy)
            uprightFrame = rotateAndMirrorToUprightBitmap(rawBitmap, rotationDegrees)
        } catch (t: Throwable) {
            Log.e(TAG, "Error copying/rotating RGBA frame from ImageProxy", t)
            return
        } finally {
            // Guaranteed ImageProxy closure on every frame
            imageProxy.close()
        }

        val bitmap = uprightFrame ?: return
        runInferenceAndDetectGesture(bitmap, nowMs)
    }

    private fun copyRgbaImageToReusableBitmap(imageProxy: ImageProxy): Bitmap {
        val width = imageProxy.width
        val height = imageProxy.height
        val plane = imageProxy.planes[0]
        val sourceBuffer = plane.buffer
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        val expectedRowBytes = width * pixelStride

        val bitmap = obtainRawBitmap(width, height)
        sourceBuffer.rewind()

        if (rowStride == expectedRowBytes) {
            bitmap.copyPixelsFromBuffer(sourceBuffer)
        } else {
            val packedBuffer = obtainReusablePackedBuffer(expectedRowBytes * height)
            packedBuffer.clear()

            val originalLimit = sourceBuffer.limit()
            for (row in 0 until height) {
                val rowStart = row * rowStride
                sourceBuffer.position(rowStart)
                sourceBuffer.limit(rowStart + expectedRowBytes)
                packedBuffer.put(sourceBuffer)
            }
            sourceBuffer.limit(originalLimit)
            packedBuffer.flip()
            bitmap.copyPixelsFromBuffer(packedBuffer)
        }

        return bitmap
    }

    /**
     * Rotates the raw sensor frame into upright display orientation and mirrors horizontally
     * for the front camera (matching PreviewView 1:1 in both Portrait and Landscape).
     */
    private fun rotateAndMirrorToUprightBitmap(rawBitmap: Bitmap, rotationDegrees: Int): Bitmap {
        val rawW = rawBitmap.width
        val rawH = rawBitmap.height
        val swapAxes = rotationDegrees == 90 || rotationDegrees == 270
        val outW = if (swapAxes) rawH else rawW
        val outH = if (swapAxes) rawW else rawH

        val target = obtainUprightBitmap(outW, outH)
        val canvas = uprightCanvas ?: Canvas(target).also { uprightCanvas = it }

        transformMatrix.reset()
        transformMatrix.postTranslate(-rawW / 2f, -rawH / 2f)
        if (rotationDegrees != 0) {
            transformMatrix.postRotate(rotationDegrees.toFloat())
        }
        // Mirror horizontally for front camera selfie orientation
        transformMatrix.postScale(-1f, 1f)
        transformMatrix.postTranslate(outW / 2f, outH / 2f)

        canvas.drawBitmap(rawBitmap, transformMatrix, null)
        return target
    }

    private fun obtainRawBitmap(width: Int, height: Int): Bitmap {
        val existing = rawReusableBitmap
        if (existing != null && !existing.isRecycled &&
            existing.width == width && existing.height == height
        ) {
            return existing
        }
        existing?.recycle()
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
            rawReusableBitmap = it
        }
    }

    private fun obtainUprightBitmap(width: Int, height: Int): Bitmap {
        val existing = uprightReusableBitmap
        if (existing != null && !existing.isRecycled &&
            existing.width == width && existing.height == height
        ) {
            return existing
        }
        existing?.recycle()
        val created = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        uprightReusableBitmap = created
        uprightCanvas = Canvas(created)
        return created
    }

    private fun obtainReusablePackedBuffer(capacityBytes: Int): ByteBuffer {
        val existing = reusableRowPackedBuffer
        if (existing != null && existing.capacity() >= capacityBytes) {
            return existing
        }
        return ByteBuffer.allocateDirect(capacityBytes).also {
            reusableRowPackedBuffer = it
        }
    }

    private fun runInferenceAndDetectGesture(
        uprightBitmap: Bitmap,
        nowMs: Long
    ) {
        val landmarker = handLandmarker ?: return
        if (!isActive.get() || isReleased.get()) return

        val inferenceTimestampMs = if (nowMs > lastInferenceTimestampMs) {
            nowMs
        } else {
            lastInferenceTimestampMs + 1L
        }
        lastInferenceTimestampMs = inferenceTimestampMs

        // Input bitmap is already upright & mirrored, so MediaPipe outputs exact screen-aligned [0..1] landmarks!
        val mpImage = BitmapImageBuilder(uprightBitmap).build()
        val result = runCatching {
            landmarker.detectForVideo(mpImage, inferenceTimestampMs)
        }.onFailure { error ->
            Log.e(TAG, "MediaPipe HandLandmarker inference failed", error)
        }.getOrNull() ?: return

        val hands = result.landmarks()
        if (hands.isNotEmpty() && hands[0].size >= 21) {
            val hand = hands[0]
            frameThrottler.onHandDetected(nowMs)
            val isSingleFinger = GestureDetectorEngine.isSingleIndexFingerPose(hand)
            val detected = gestureDetector.processLandmarks(hand, nowMs)

            if (emitOverlayFrames) {
                val indexTip = hand[8]
                _trackingOverlay.value = HandTrackingOverlayFrame(
                    handDetected = true,
                    isSingleFingerPose = isSingleFinger,
                    landmarks = hand.map { HandLandmarkPoint(it.x(), it.y()) },
                    tipX = indexTip.x(),
                    tipY = indexTip.y(),
                    imageWidth = uprightBitmap.width,
                    imageHeight = uprightBitmap.height,
                    isInEntryGrace = gestureDetector.isInEntryGrace(nowMs),
                    isInCooldown = gestureDetector.isInCooldown(nowMs)
                )
            }

            if (detected != null) {
                onGestureDetected(detected)
            }
        } else {
            frameThrottler.onNoHandDetected(nowMs)
            gestureDetector.onHandLost(nowMs)
            if (emitOverlayFrames && _trackingOverlay.value.handDetected) {
                _trackingOverlay.value = HandTrackingOverlayFrame(
                    handDetected = false,
                    imageWidth = uprightBitmap.width,
                    imageHeight = uprightBitmap.height
                )
            }
        }
    }

    private fun registerThermalListener() {
        val pm = powerManager ?: return
        if (!isThermalListenerRegistered) {
            runCatching {
                frameThrottler.updateThermalStatus(pm.currentThermalStatus)
                pm.addThermalStatusListener(thermalListener)
                isThermalListenerRegistered = true
            }.onFailure { Log.w(TAG, "Unable to register thermal listener", it) }
        }
    }

    private fun unregisterThermalListener() {
        val pm = powerManager ?: return
        if (isThermalListenerRegistered) {
            runCatching {
                pm.removeThermalStatusListener(thermalListener)
            }.onFailure { Log.w(TAG, "Unable to unregister thermal listener", it) }
            isThermalListenerRegistered = false
        }
    }

    private fun closeHandLandmarkerLocked() {
        runCatching { handLandmarker?.close() }
            .onFailure { Log.w(TAG, "Error closing HandLandmarker", it) }
        handLandmarker = null
    }

    private fun releaseHotPathBuffersLocked() {
        rawReusableBitmap?.recycle()
        rawReusableBitmap = null
        uprightReusableBitmap?.recycle()
        uprightReusableBitmap = null
        uprightCanvas = null
        reusableRowPackedBuffer = null
    }

    private fun normalizeRotation(degrees: Int): Int = when (((degrees % 360) + 360) % 360) {
        90 -> 90
        180 -> 180
        270 -> 270
        else -> 0
    }

    companion object {
        private const val TAG = "CameraHandTracker"

        const val MODEL_ASSET_PATH = "hand_landmarker.task"
        private const val MAX_NUM_HANDS = 1
        private const val MIN_DETECTION_CONFIDENCE = 0.55f
        private const val MIN_PRESENCE_CONFIDENCE = 0.55f
        private const val MIN_TRACKING_CONFIDENCE = 0.55f

        private val TARGET_ANALYSIS_RESOLUTION = Size(320, 240)
    }
}
