package com.airscroll.app.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean

/**
 * AccessibilityService responsible for injecting smooth swipe gestures (Up, Down, Right)
 * and center-screen single taps (Pause / Play) into short-video feeds.
 */
class AirScrollAccessibilityService : AccessibilityService() {

    private var serviceScope: CoroutineScope? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val isDispatching = AtomicBoolean(false)
    private var curveFlip = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        instanceRef = WeakReference(this)
        ServiceBus.setAccessibilityConnected(true)

        serviceScope?.cancel()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        serviceScope = scope

        scope.launch {
            ServiceBus.actions.collect { action ->
                when (action) {
                    is AccessibilityAction.Swipe -> performSmoothSwipe(
                        direction = action.direction,
                        durationMs = action.durationMs
                    )

                    AccessibilityAction.TapCenter -> performCenterTap()
                }
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Privacy-first: AirScroll does not read or inspect screen content.
    }

    override fun onInterrupt() {
        isDispatching.set(false)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        tearDown()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        tearDown()
        super.onDestroy()
    }

    /**
     * Dispatches a smooth swipe gesture using AccessibilityService.dispatchGesture().
     *
     * @param direction [SwipeDirection.UP], [SwipeDirection.DOWN], or [SwipeDirection.RIGHT].
     * @param durationMs gesture duration clamped within [MIN_SWIPE_DURATION_MS]..[MAX_SWIPE_DURATION_MS].
     */
    fun performSmoothSwipe(
        direction: SwipeDirection,
        durationMs: Long = DEFAULT_SWIPE_DURATION_MS
    ) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { performSmoothSwipe(direction, durationMs) }
            return
        }

        if (!isDispatching.compareAndSet(false, true)) {
            return
        }

        val (screenWidth, screenHeight) = getCurrentScreenDimensions()
        if (screenWidth <= 0 || screenHeight <= 0) {
            isDispatching.set(false)
            return
        }

        curveFlip = !curveFlip
        val curveOffset = if (curveFlip) CURVE_OFFSET_PX else -CURVE_OFFSET_PX

        val swipePath = when (direction) {
            SwipeDirection.UP, SwipeDirection.DOWN -> {
                val anchorX = screenWidth * SAFE_ZONE_X_FRACTION
                val startY = if (direction == SwipeDirection.UP) {
                    screenHeight * SAFE_ZONE_BOTTOM_FRACTION
                } else {
                    screenHeight * SAFE_ZONE_TOP_FRACTION
                }
                val endY = if (direction == SwipeDirection.UP) {
                    screenHeight * SAFE_ZONE_TOP_FRACTION
                } else {
                    screenHeight * SAFE_ZONE_BOTTOM_FRACTION
                }
                val controlX = (anchorX + curveOffset).coerceIn(1f, screenWidth - 1f)
                val controlY = (startY + endY) * 0.5f

                Path().apply {
                    moveTo(anchorX, startY)
                    quadTo(controlX, controlY, anchorX, endY)
                }
            }

            SwipeDirection.RIGHT, SwipeDirection.LEFT -> {
                val anchorY = screenHeight * SAFE_ZONE_CENTER_Y_FRACTION
                val startX = if (direction == SwipeDirection.RIGHT) {
                    screenWidth * SAFE_ZONE_LEFT_FRACTION
                } else {
                    screenWidth * SAFE_ZONE_RIGHT_FRACTION
                }
                val endX = if (direction == SwipeDirection.RIGHT) {
                    screenWidth * SAFE_ZONE_RIGHT_FRACTION
                } else {
                    screenWidth * SAFE_ZONE_LEFT_FRACTION
                }
                val controlX = (startX + endX) * 0.5f
                val controlY = (anchorY + curveOffset).coerceIn(1f, screenHeight - 1f)

                Path().apply {
                    moveTo(startX, anchorY)
                    quadTo(controlX, controlY, endX, anchorY)
                }
            }
        }

        val clampedDuration = durationMs.coerceIn(MIN_SWIPE_DURATION_MS, MAX_SWIPE_DURATION_MS)
        dispatchPathGesture(swipePath, clampedDuration)
    }

    /**
     * Dispatches a single center-screen tap to pause or resume playback on TikTok / YouTube Shorts / Reels.
     */
    fun performCenterTap() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { performCenterTap() }
            return
        }

        if (!isDispatching.compareAndSet(false, true)) {
            return
        }

        val (screenWidth, screenHeight) = getCurrentScreenDimensions()
        if (screenWidth <= 0 || screenHeight <= 0) {
            isDispatching.set(false)
            return
        }

        // Slightly left of right-side action buttons, right in the safe playback center
        val tapX = screenWidth * SAFE_ZONE_X_FRACTION
        val tapY = screenHeight * SAFE_ZONE_CENTER_Y_FRACTION
        val tapPath = Path().apply {
            moveTo(tapX, tapY)
            lineTo(tapX + 1f, tapY + 1f)
        }

        dispatchPathGesture(tapPath, TAP_DURATION_MS)
    }

    private fun dispatchPathGesture(path: Path, durationMs: Long) {
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        val gesture = GestureDescription.Builder()
            .addStroke(stroke)
            .build()

        val callback = object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                isDispatching.set(false)
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                isDispatching.set(false)
            }
        }

        val dispatched = runCatching {
            dispatchGesture(gesture, callback, null)
        }.onFailure { error ->
            Log.e(TAG, "dispatchGesture failed", error)
            isDispatching.set(false)
        }.getOrDefault(false)

        if (!dispatched) {
            isDispatching.set(false)
        }
    }

    private fun getCurrentScreenDimensions(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val wm = getSystemService(WindowManager::class.java)
            val bounds = wm?.currentWindowMetrics?.bounds
            if (bounds != null && bounds.width() > 0 && bounds.height() > 0) {
                bounds.width() to bounds.height()
            } else {
                val dm = resources.displayMetrics
                dm.widthPixels to dm.heightPixels
            }
        } else {
            val dm = resources.displayMetrics
            dm.widthPixels to dm.heightPixels
        }
    }

    private fun tearDown() {
        serviceScope?.cancel()
        serviceScope = null
        isDispatching.set(false)
        ServiceBus.setAccessibilityConnected(false)
        if (instanceRef.get() === this) {
            instanceRef.clear()
        }
    }

    companion object {
        private const val TAG = "AirScrollA11yService"

        const val MIN_SWIPE_DURATION_MS = 150L
        const val DEFAULT_SWIPE_DURATION_MS = 220L
        const val MAX_SWIPE_DURATION_MS = 350L
        private const val TAP_DURATION_MS = 50L

        private const val SAFE_ZONE_X_FRACTION = 0.45f
        private const val SAFE_ZONE_TOP_FRACTION = 0.25f
        private const val SAFE_ZONE_BOTTOM_FRACTION = 0.75f
        private const val SAFE_ZONE_CENTER_Y_FRACTION = 0.50f
        private const val SAFE_ZONE_LEFT_FRACTION = 0.18f
        private const val SAFE_ZONE_RIGHT_FRACTION = 0.82f
        private const val CURVE_OFFSET_PX = 12f

        @Volatile
        private var instanceRef: WeakReference<AirScrollAccessibilityService> = WeakReference(null)

        fun performSwipeIfConnected(
            direction: SwipeDirection,
            durationMs: Long = DEFAULT_SWIPE_DURATION_MS
        ): Boolean {
            val service = instanceRef.get() ?: return false
            service.performSmoothSwipe(direction, durationMs)
            return true
        }
    }
}
