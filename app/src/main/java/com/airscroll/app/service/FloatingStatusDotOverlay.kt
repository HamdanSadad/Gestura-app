package com.airscroll.app.service

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import com.airscroll.app.engine.TrackingPowerState

/**
 * Sleek Royal Violet & Soft Blue floating indicator pill/orb displayed outside the app
 * while Gestura is active. Compact, translucent, draggable, and never steals focus.
 *
 * Visual states:
 * - IDLE: Translucent dark violet capsule with soft blue dot (~50% opacity)
 * - ACTIVE (hand tracked): Vivid Royal Violet rim with luminous emerald-cyan dot (~92% opacity)
 * - THERMAL_LOW: Warm amber dot (~80% opacity)
 * - PAUSED: Dim muted slate (~30% opacity)
 * - Pulse: Crisp 1.35x scale animation + soft violet glow when a gesture dispatches
 */
class FloatingStatusDotOverlay(
    private val context: Context
) {
    private val appContext = context.applicationContext
    private val windowManager =
        appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var containerView: FrameLayout? = null
    private var badgeView: FrameLayout? = null
    private var badgeBackground: GradientDrawable? = null
    private var coreDotView: View? = null
    private var coreDotDrawable: GradientDrawable? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var isShowing = false
    private var currentPowerState: TrackingPowerState = TrackingPowerState.IDLE

    fun show() {
        runOnMainThread {
            if (isShowing) return@runOnMainThread
            if (!Settings.canDrawOverlays(appContext)) return@runOnMainThread

            val touchWidthPx = dpToPx(TOUCH_WIDTH_DP)
            val touchHeightPx = dpToPx(TOUCH_HEIGHT_DP)
            val badgeWidthPx = dpToPx(BADGE_WIDTH_DP)
            val badgeHeightPx = dpToPx(BADGE_HEIGHT_DP)
            val coreDotSizePx = dpToPx(CORE_DOT_DP)

            val outerDrawable = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = badgeHeightPx / 2f
                setColor(BADGE_BG_IDLE)
                setStroke(dpToPx(1), BADGE_STROKE_IDLE)
            }

            val innerDrawable = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(DOT_IDLE)
            }

            val innerDot = View(appContext).apply {
                background = innerDrawable
                layoutParams = FrameLayout.LayoutParams(
                    coreDotSizePx,
                    coreDotSizePx,
                    Gravity.CENTER
                )
            }

            val badge = FrameLayout(appContext).apply {
                background = outerDrawable
                alpha = ALPHA_IDLE
                layoutParams = FrameLayout.LayoutParams(
                    badgeWidthPx,
                    badgeHeightPx,
                    Gravity.CENTER
                )
                addView(innerDot)
            }

            val params = WindowManager.LayoutParams(
                touchWidthPx,
                touchHeightPx,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.END
                x = dpToPx(DEFAULT_MARGIN_END_DP)
                y = dpToPx(DEFAULT_MARGIN_TOP_DP)
            }

            val container = FrameLayout(appContext).apply {
                addView(badge)
                setOnTouchListener(createDragTouchListener(params))
            }

            runCatching {
                windowManager.addView(container, params)
                containerView = container
                badgeView = badge
                badgeBackground = outerDrawable
                coreDotView = innerDot
                coreDotDrawable = innerDrawable
                layoutParams = params
                isShowing = true
                applyPowerStateLocked(currentPowerState)
            }.onFailure { error ->
                Log.w(TAG, "Unable to attach FloatingStatusDotOverlay", error)
            }
        }
    }

    fun hide() {
        runOnMainThread {
            val view = containerView ?: return@runOnMainThread
            runCatching { windowManager.removeViewImmediate(view) }
                .onFailure { Log.w(TAG, "Error removing FloatingStatusDotOverlay", it) }
            containerView = null
            badgeView = null
            badgeBackground = null
            coreDotView = null
            coreDotDrawable = null
            layoutParams = null
            isShowing = false
        }
    }

    fun updatePowerState(state: TrackingPowerState) {
        runOnMainThread {
            currentPowerState = state
            if (isShowing) {
                applyPowerStateLocked(state)
            }
        }
    }

    fun pulse() {
        runOnMainThread {
            val badge = badgeView ?: return@runOnMainThread
            val bg = badgeBackground
            bg?.setStroke(dpToPx(2), BADGE_STROKE_PULSE)
            badge.animate().cancel()
            badge.animate()
                .scaleX(PULSE_SCALE)
                .scaleY(PULSE_SCALE)
                .alpha(1f)
                .setDuration(PULSE_UP_MS)
                .withEndAction {
                    badge.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .alpha(alphaForState(currentPowerState))
                        .setDuration(PULSE_DOWN_MS)
                        .withEndAction {
                            applyPowerStateLocked(currentPowerState)
                        }
                        .start()
                }
                .start()
        }
    }

    private fun applyPowerStateLocked(state: TrackingPowerState) {
        val badge = badgeView ?: return
        val bg = badgeBackground ?: return
        val dot = coreDotDrawable ?: return

        when (state) {
            TrackingPowerState.ACTIVE -> {
                bg.setColor(BADGE_BG_ACTIVE)
                bg.setStroke(dpToPx(1), BADGE_STROKE_ACTIVE)
                dot.setColor(DOT_ACTIVE)
            }

            TrackingPowerState.IDLE -> {
                bg.setColor(BADGE_BG_IDLE)
                bg.setStroke(dpToPx(1), BADGE_STROKE_IDLE)
                dot.setColor(DOT_IDLE)
            }

            TrackingPowerState.THERMAL_LOW -> {
                bg.setColor(BADGE_BG_IDLE)
                bg.setStroke(dpToPx(1), DOT_THERMAL_LOW)
                dot.setColor(DOT_THERMAL_LOW)
            }

            TrackingPowerState.PAUSED -> {
                bg.setColor(BADGE_BG_PAUSED)
                bg.setStroke(dpToPx(1), BADGE_STROKE_PAUSED)
                dot.setColor(DOT_PAUSED)
            }
        }
        badge.alpha = alphaForState(state)
    }

    private fun alphaForState(state: TrackingPowerState): Float = when (state) {
        TrackingPowerState.ACTIVE -> ALPHA_ACTIVE
        TrackingPowerState.IDLE -> ALPHA_IDLE
        TrackingPowerState.THERMAL_LOW -> ALPHA_THERMAL_LOW
        TrackingPowerState.PAUSED -> ALPHA_PAUSED
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun createDragTouchListener(params: WindowManager.LayoutParams): View.OnTouchListener {
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f

        return View.OnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = (initialTouchX - event.rawX).toInt()
                    val dy = (event.rawY - initialTouchY).toInt()
                    params.x = (initialX + dx).coerceAtLeast(0)
                    params.y = (initialY + dy).coerceAtLeast(0)
                    runCatching { windowManager.updateViewLayout(view, params) }
                    true
                }

                else -> false
            }
        }
    }

    private fun dpToPx(dp: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        dp.toFloat(),
        appContext.resources.displayMetrics
    ).toInt()

    private fun runOnMainThread(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    companion object {
        private const val TAG = "GesturaFloatingOrb"

        private const val TOUCH_WIDTH_DP = 32
        private const val TOUCH_HEIGHT_DP = 28
        private const val BADGE_WIDTH_DP = 22
        private const val BADGE_HEIGHT_DP = 14
        private const val CORE_DOT_DP = 7
        private const val DEFAULT_MARGIN_END_DP = 14
        private const val DEFAULT_MARGIN_TOP_DP = 44

        private const val PULSE_SCALE = 1.38f
        private const val PULSE_UP_MS = 100L
        private const val PULSE_DOWN_MS = 180L

        // Royal Violet & Soft Blue glass palette
        private val BADGE_BG_ACTIVE = Color.parseColor("#E62E1065")
        private val BADGE_STROKE_ACTIVE = Color.parseColor("#A78BFA")
        private val BADGE_STROKE_PULSE = Color.parseColor("#60A5FA")
        private val DOT_ACTIVE = Color.parseColor("#34D399")

        private val BADGE_BG_IDLE = Color.parseColor("#BF1E1B4B")
        private val BADGE_STROKE_IDLE = Color.parseColor("#818CF8")
        private val DOT_IDLE = Color.parseColor("#93C5FD")

        private val DOT_THERMAL_LOW = Color.parseColor("#FBBF24")

        private val BADGE_BG_PAUSED = Color.parseColor("#991F2937")
        private val BADGE_STROKE_PAUSED = Color.parseColor("#6B7280")
        private val DOT_PAUSED = Color.parseColor("#9CA3AF")

        private const val ALPHA_ACTIVE = 0.94f
        private const val ALPHA_IDLE = 0.52f
        private const val ALPHA_THERMAL_LOW = 0.82f
        private const val ALPHA_PAUSED = 0.30f
    }
}
