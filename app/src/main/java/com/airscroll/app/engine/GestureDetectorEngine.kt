package com.airscroll.app.engine

import com.airscroll.app.data.AirScrollSettings
import com.airscroll.app.data.GestureAction
import com.airscroll.app.data.GestureMappings
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark
import kotlin.math.abs
import kotlin.math.hypot

enum class HandGestureType(
    val title: String,
    val description: String
) {
    MOVE_UP("Tangan Bawah \u2192 Atas", "Ayunkan tangan dari bawah ke atas"),
    MOVE_DOWN("Tangan Atas \u2192 Bawah", "Ayunkan tangan dari atas ke bawah"),
    MOVE_RIGHT("Tangan Kiri \u2192 Kanan", "Geser tangan ke kanan"),
    MOVE_LEFT("Tangan Kanan \u2192 Kiri", "Geser tangan ke kiri"),
    INDEX_ONE("Angka 1 (Jari Telunjuk)", "Angkat 1 jari telunjuk tahan 0.3 detik")
}

data class DetectedGesture(
    val gesture: HandGestureType,
    val action: GestureAction
)

/**
 * High-consistency, anti-false-trigger gesture recognition engine with customizable action mappings.
 *
 * Key accuracy safeguards (eliminates misfires & inverted swipes):
 * 1. Hand-entry grace period (200ms): raising your hand into camera view never falsely triggers Swipe Up.
 * 2. Edge margin guard: ignores distorted landmarks clipped on the extreme frame borders.
 * 3. EMA smoothing (alpha = 0.55): suppresses raw landmark jitter without noticeable lag.
 * 4. Monotonic stroke tracking + minimum sample count (>= 3 frames / >= 65ms) + straightness ratio
 *    (>= 0.80) + strict 1.45x axis dominance: rejects shaky, diagonal, or accidental micro-movements.
 * 5. Opposite return-stroke guard: lowering hand after an upward swipe never misfires downward.
 */
class GestureDetectorEngine(
    initialThreshold: Float = DEFAULT_MOVEMENT_THRESHOLD,
    initialCooldownMs: Long = AirScrollSettings.DEFAULT_COOLDOWN_MS,
    initialMappings: GestureMappings = GestureMappings()
) {
    private val lock = Any()

    private var movementThreshold: Float = initialThreshold.coerceIn(MIN_THRESHOLD, MAX_THRESHOLD)
    private var cooldownMs: Long = initialCooldownMs.coerceAtLeast(MIN_COOLDOWN_MS)
    private var mappings: GestureMappings = initialMappings

    // Smoothed anchor state
    private var hasSmoothedAnchor: Boolean = false
    private var smoothX: Float = 0f
    private var smoothY: Float = 0f
    private var prevSmoothX: Float = 0f
    private var prevSmoothY: Float = 0f
    private var prevTimeMs: Long = UNSET_TIME

    // Entry settling window (prevents lifting hand into camera from triggering Swipe Up)
    private var handEnteredAtMs: Long = UNSET_TIME
    private var lastHandSeenMs: Long = UNSET_TIME

    // Monotonic vertical stroke state
    private var strokeYDir: Int = 0 // -1 = bottom->top, +1 = top->bottom
    private var strokeYStartY: Float = 0f
    private var strokeYStartX: Float = 0f
    private var strokeYStartTimeMs: Long = UNSET_TIME
    private var strokeYSampleCount: Int = 0
    private var strokeYPathTravel: Float = 0f

    // Monotonic horizontal stroke state
    private var strokeXDir: Int = 0 // -1 = user RIGHT (raw x decreases), +1 = user LEFT
    private var strokeXStartX: Float = 0f
    private var strokeXStartY: Float = 0f
    private var strokeXStartTimeMs: Long = UNSET_TIME
    private var strokeXSampleCount: Int = 0
    private var strokeXPathTravel: Float = 0f

    // "Angka 1" hold + release latch state
    private var indexOneSinceMs: Long = UNSET_TIME
    private var awaitingIndexOneRelease: Boolean = false
    private var nonIndexOneSinceMs: Long = UNSET_TIME

    // Cooldown & opposite return-stroke guard
    private var cooldownUntilMs: Long = UNSET_TIME
    private var blockedOppositeGesture: HandGestureType? = null
    private var oppositeBlockedUntilMs: Long = UNSET_TIME

    fun updateConfig(
        movementThreshold: Float,
        cooldownMs: Long,
        mappings: GestureMappings = this.mappings
    ) = synchronized(lock) {
        this.movementThreshold = movementThreshold.coerceIn(MIN_THRESHOLD, MAX_THRESHOLD)
        this.cooldownMs = cooldownMs.coerceAtLeast(MIN_COOLDOWN_MS)
        this.mappings = mappings
    }

    fun processLandmarks(
        handLandmarks: List<NormalizedLandmark>?,
        timestampMs: Long
    ): DetectedGesture? {
        if (handLandmarks.isNullOrEmpty() || handLandmarks.size < REQUIRED_LANDMARK_COUNT) {
            return onHandLost(timestampMs)
        }

        val wrist = handLandmarks[WRIST_INDEX]
        val middleMcp = handLandmarks[MIDDLE_MCP_INDEX]
        val anchorX = (wrist.x() + middleMcp.x()) * 0.5f
        val anchorY = (wrist.y() + middleMcp.y()) * 0.5f
        val isIndexOne = isIndexOnePose(handLandmarks)

        return processFrameSample(
            anchorX = anchorX,
            anchorY = anchorY,
            isIndexOnePose = isIndexOne,
            timestampMs = timestampMs
        )
    }

    fun processAnchorPoint(
        anchorX: Float,
        anchorY: Float,
        timestampMs: Long
    ): DetectedGesture? = processFrameSample(
        anchorX = anchorX,
        anchorY = anchorY,
        isIndexOnePose = false,
        timestampMs = timestampMs
    )

    fun processFrameSample(
        anchorX: Float,
        anchorY: Float,
        isIndexOnePose: Boolean,
        timestampMs: Long
    ): DetectedGesture? = synchronized(lock) {
        // Track release of "Angka 1" even during cooldown
        if (isIndexOnePose) {
            nonIndexOneSinceMs = UNSET_TIME
        } else {
            indexOneSinceMs = UNSET_TIME
            if (awaitingIndexOneRelease) {
                if (nonIndexOneSinceMs == UNSET_TIME) {
                    nonIndexOneSinceMs = timestampMs
                } else if (timestampMs - nonIndexOneSinceMs >= INDEX_ONE_RELEASE_MS) {
                    awaitingIndexOneRelease = false
                    nonIndexOneSinceMs = UNSET_TIME
                }
            }
        }

        // Ignore landmarks clipped right on the extreme border of the camera sensor
        if (anchorX < EDGE_MARGIN || anchorX > (1f - EDGE_MARGIN) ||
            anchorY < EDGE_MARGIN || anchorY > (1f - EDGE_MARGIN)
        ) {
            resetStrokeAxesOnlyLocked()
            return null
        }

        val isFreshHandEntry = lastHandSeenMs == UNSET_TIME ||
            (timestampMs - lastHandSeenMs) > HAND_ABSENT_RESET_MS
        lastHandSeenMs = timestampMs

        if (isFreshHandEntry) {
            handEnteredAtMs = timestampMs
            seedSmoothedAnchorLocked(anchorX, anchorY, timestampMs)
            resetStrokeAxesOnlyLocked()
            return null
        }

        // Update EMA smoothed coordinates
        prevSmoothX = smoothX
        prevSmoothY = smoothY
        smoothX = if (hasSmoothedAnchor) {
            (EMA_ALPHA * anchorX) + ((1f - EMA_ALPHA) * smoothX)
        } else {
            anchorX
        }
        smoothY = if (hasSmoothedAnchor) {
            (EMA_ALPHA * anchorY) + ((1f - EMA_ALPHA) * smoothY)
        } else {
            anchorY
        }
        hasSmoothedAnchor = true

        // Global cooldown lock
        if (cooldownUntilMs != UNSET_TIME && timestampMs < cooldownUntilMs) {
            prevTimeMs = timestampMs
            resetStrokeAxesOnlyLocked()
            return null
        }

        // Hand-entry settling grace period (200ms) -> prevents raising hand into view from misfiring Swipe Up!
        if (handEnteredAtMs != UNSET_TIME && (timestampMs - handEnteredAtMs) < HAND_ENTRY_GRACE_MS) {
            prevTimeMs = timestampMs
            resetStrokeAxesOnlyLocked()
            return null
        }

        val stepX = smoothX - prevSmoothX
        val stepY = smoothY - prevSmoothY
        val isSteady = abs(stepX) <= INDEX_ONE_MAX_STEP && abs(stepY) <= INDEX_ONE_MAX_STEP

        // 1. Check "Angka 1" pose if user mapped it to an active action
        val indexOneAction = actionForLocked(HandGestureType.INDEX_ONE)
        if (indexOneAction != GestureAction.NONE && isIndexOnePose && isSteady) {
            if (!awaitingIndexOneRelease) {
                if (indexOneSinceMs == UNSET_TIME) {
                    indexOneSinceMs = timestampMs
                } else if (timestampMs - indexOneSinceMs >= INDEX_ONE_HOLD_MS) {
                    awaitingIndexOneRelease = true
                    indexOneSinceMs = UNSET_TIME
                    prevTimeMs = timestampMs
                    return triggerGestureLocked(HandGestureType.INDEX_ONE, indexOneAction, timestampMs)
                }
            }
            prevTimeMs = timestampMs
            resetStrokeAxesOnlyLocked()
            return null
        } else {
            indexOneSinceMs = UNSET_TIME
        }

        // 2. Evaluate monotonic vertical stroke (Bawah -> Atas / Atas -> Bawah)
        val verticalGesture = evaluateVerticalStrokeLocked(stepY, timestampMs)
        if (verticalGesture != null) {
            val action = actionForLocked(verticalGesture)
            if (action != GestureAction.NONE) {
                prevTimeMs = timestampMs
                return triggerGestureLocked(verticalGesture, action, timestampMs)
            }
        }

        // 3. Evaluate monotonic horizontal stroke (Kiri -> Kanan / Kanan -> Kiri)
        val horizontalGesture = evaluateHorizontalStrokeLocked(stepX, timestampMs)
        if (horizontalGesture != null) {
            val action = actionForLocked(horizontalGesture)
            if (action != GestureAction.NONE) {
                prevTimeMs = timestampMs
                return triggerGestureLocked(horizontalGesture, action, timestampMs)
            }
        }

        prevTimeMs = timestampMs
        return null
    }

    fun onHandLost(timestampMs: Long): DetectedGesture? = synchronized(lock) {
        indexOneSinceMs = UNSET_TIME
        if (awaitingIndexOneRelease) {
            if (nonIndexOneSinceMs == UNSET_TIME) {
                nonIndexOneSinceMs = timestampMs
            } else if (timestampMs - nonIndexOneSinceMs >= INDEX_ONE_RELEASE_MS) {
                awaitingIndexOneRelease = false
                nonIndexOneSinceMs = UNSET_TIME
            }
        }
        if (lastHandSeenMs != UNSET_TIME && (timestampMs - lastHandSeenMs) > HAND_ABSENT_RESET_MS) {
            resetTrackingStateLocked()
        }
        return null
    }

    fun isInEntryGrace(timestampMs: Long): Boolean = synchronized(lock) {
        handEnteredAtMs != UNSET_TIME && (timestampMs - handEnteredAtMs) < HAND_ENTRY_GRACE_MS
    }

    fun isInCooldown(timestampMs: Long): Boolean = synchronized(lock) {
        cooldownUntilMs != UNSET_TIME && timestampMs < cooldownUntilMs
    }

    fun reset() = synchronized(lock) {
        resetTrackingStateLocked()
        indexOneSinceMs = UNSET_TIME
        awaitingIndexOneRelease = false
        nonIndexOneSinceMs = UNSET_TIME
        cooldownUntilMs = UNSET_TIME
        blockedOppositeGesture = null
        oppositeBlockedUntilMs = UNSET_TIME
        lastHandSeenMs = UNSET_TIME
    }

    private fun evaluateVerticalStrokeLocked(stepY: Float, timestampMs: Long): HandGestureType? {
        if (abs(stepY) < STEP_NOISE_EPSILON) {
            if (strokeYStartTimeMs != UNSET_TIME &&
                (timestampMs - strokeYStartTimeMs) > MAX_STROKE_DURATION_MS
            ) {
                strokeYDir = 0
                strokeYStartTimeMs = UNSET_TIME
                strokeYSampleCount = 0
                strokeYPathTravel = 0f
            }
            return null
        }

        val stepDir = if (stepY < 0f) -1 else +1
        val expired = strokeYStartTimeMs != UNSET_TIME &&
            (timestampMs - strokeYStartTimeMs) > MAX_STROKE_DURATION_MS

        if (strokeYDir != stepDir || expired) {
            strokeYDir = stepDir
            strokeYStartY = prevSmoothY
            strokeYStartX = prevSmoothX
            strokeYStartTimeMs = if (prevTimeMs != UNSET_TIME) prevTimeMs else timestampMs
            strokeYSampleCount = 1
            strokeYPathTravel = abs(stepY)
        } else {
            strokeYSampleCount++
            strokeYPathTravel += abs(stepY)
        }

        val candidate = if (strokeYDir < 0) HandGestureType.MOVE_UP else HandGestureType.MOVE_DOWN
        if (actionForLocked(candidate) == GestureAction.NONE) return null
        if (isBlockedOppositeLocked(candidate, timestampMs)) return null

        val elapsedMs = (timestampMs - strokeYStartTimeMs).coerceAtLeast(1L)
        if (strokeYSampleCount < MIN_STROKE_SAMPLES || elapsedMs < MIN_STROKE_DURATION_MS) {
            return null
        }

        val deltaY = smoothY - strokeYStartY
        val deltaX = smoothX - strokeXStartOrFallback(strokeYStartX)
        val absDeltaY = abs(deltaY)
        val absDeltaX = abs(deltaX)
        val straightness = if (strokeYPathTravel > 0f) absDeltaY / strokeYPathTravel else 0f
        val speedPerSec = absDeltaY / (elapsedMs / 1000f)

        val directionMatches = (strokeYDir < 0 && deltaY < 0f) || (strokeYDir > 0 && deltaY > 0f)
        if (directionMatches &&
            absDeltaY >= movementThreshold &&
            straightness >= MIN_STRAIGHTNESS_RATIO &&
            absDeltaY >= absDeltaX * AXIS_DOMINANCE_RATIO &&
            speedPerSec >= MIN_SWIPE_SPEED_PER_SEC
        ) {
            return candidate
        }
        return null
    }

    private fun evaluateHorizontalStrokeLocked(stepX: Float, timestampMs: Long): HandGestureType? {
        if (abs(stepX) < STEP_NOISE_EPSILON) {
            if (strokeXStartTimeMs != UNSET_TIME &&
                (timestampMs - strokeXStartTimeMs) > MAX_STROKE_DURATION_MS
            ) {
                strokeXDir = 0
                strokeXStartTimeMs = UNSET_TIME
                strokeXSampleCount = 0
                strokeXPathTravel = 0f
            }
            return null
        }

        val stepDir = if (stepX < 0f) -1 else +1
        val expired = strokeXStartTimeMs != UNSET_TIME &&
            (timestampMs - strokeXStartTimeMs) > MAX_STROKE_DURATION_MS

        if (strokeXDir != stepDir || expired) {
            strokeXDir = stepDir
            strokeXStartX = prevSmoothX
            strokeXStartY = prevSmoothY
            strokeXStartTimeMs = if (prevTimeMs != UNSET_TIME) prevTimeMs else timestampMs
            strokeXSampleCount = 1
            strokeXPathTravel = abs(stepX)
        } else {
            strokeXSampleCount++
            strokeXPathTravel += abs(stepX)
        }

        // Input bitmap is upright & selfie-mirrored (matching screen space 1:1):
        // x increasing (stepDir > 0) => user moves hand left -> right (MOVE_RIGHT)
        // x decreasing (stepDir < 0) => user moves hand right -> left (MOVE_LEFT)
        val candidate = if (strokeXDir > 0) HandGestureType.MOVE_RIGHT else HandGestureType.MOVE_LEFT
        if (actionForLocked(candidate) == GestureAction.NONE) return null
        if (isBlockedOppositeLocked(candidate, timestampMs)) return null

        val elapsedMs = (timestampMs - strokeXStartTimeMs).coerceAtLeast(1L)
        if (strokeXSampleCount < MIN_STROKE_SAMPLES || elapsedMs < MIN_STROKE_DURATION_MS) {
            return null
        }

        val deltaX = smoothX - strokeXStartX
        val deltaY = smoothY - strokeXStartY
        val absDeltaX = abs(deltaX)
        val absDeltaY = abs(deltaY)
        val straightness = if (strokeXPathTravel > 0f) absDeltaX / strokeXPathTravel else 0f
        val speedPerSec = absDeltaX / (elapsedMs / 1000f)

        val directionMatches = (strokeXDir < 0 && deltaX < 0f) || (strokeXDir > 0 && deltaX > 0f)
        if (directionMatches &&
            absDeltaX >= movementThreshold &&
            straightness >= MIN_STRAIGHTNESS_RATIO &&
            absDeltaX >= absDeltaY * AXIS_DOMINANCE_RATIO &&
            speedPerSec >= MIN_SWIPE_SPEED_PER_SEC
        ) {
            return candidate
        }
        return null
    }

    private fun strokeXStartOrFallback(value: Float): Float = value

    private fun actionForLocked(gesture: HandGestureType): GestureAction = when (gesture) {
        HandGestureType.MOVE_UP -> mappings.onMoveUp
        HandGestureType.MOVE_DOWN -> mappings.onMoveDown
        HandGestureType.MOVE_RIGHT -> mappings.onMoveRight
        HandGestureType.MOVE_LEFT -> mappings.onMoveLeft
        HandGestureType.INDEX_ONE -> mappings.onIndexOne
    }

    private fun isBlockedOppositeLocked(candidate: HandGestureType, timestampMs: Long): Boolean {
        return blockedOppositeGesture == candidate &&
            oppositeBlockedUntilMs != UNSET_TIME &&
            timestampMs < oppositeBlockedUntilMs
    }

    private fun triggerGestureLocked(
        gesture: HandGestureType,
        action: GestureAction,
        timestampMs: Long
    ): DetectedGesture {
        val effectiveCooldown = if (gesture == HandGestureType.INDEX_ONE) {
            maxOf(cooldownMs, MIN_INDEX_ONE_COOLDOWN_MS)
        } else {
            cooldownMs
        }
        cooldownUntilMs = timestampMs + effectiveCooldown

        blockedOppositeGesture = when (gesture) {
            HandGestureType.MOVE_UP -> HandGestureType.MOVE_DOWN
            HandGestureType.MOVE_DOWN -> HandGestureType.MOVE_UP
            HandGestureType.MOVE_RIGHT -> HandGestureType.MOVE_LEFT
            HandGestureType.MOVE_LEFT -> HandGestureType.MOVE_RIGHT
            HandGestureType.INDEX_ONE -> null
        }
        val extraGuardMs = (cooldownMs / 2L).coerceIn(180L, 380L)
        oppositeBlockedUntilMs = if (blockedOppositeGesture != null) {
            timestampMs + effectiveCooldown + extraGuardMs
        } else {
            UNSET_TIME
        }

        resetStrokeAxesOnlyLocked()
        return DetectedGesture(gesture = gesture, action = action)
    }

    private fun seedSmoothedAnchorLocked(x: Float, y: Float, timestampMs: Long) {
        hasSmoothedAnchor = true
        smoothX = x
        smoothY = y
        prevSmoothX = x
        prevSmoothY = y
        prevTimeMs = timestampMs
    }

    private fun resetTrackingStateLocked() {
        hasSmoothedAnchor = false
        prevTimeMs = UNSET_TIME
        handEnteredAtMs = UNSET_TIME
        resetStrokeAxesOnlyLocked()
    }

    private fun resetStrokeAxesOnlyLocked() {
        strokeYDir = 0
        strokeYStartTimeMs = UNSET_TIME
        strokeYSampleCount = 0
        strokeYPathTravel = 0f
        strokeXDir = 0
        strokeXStartTimeMs = UNSET_TIME
        strokeXSampleCount = 0
        strokeXPathTravel = 0f
    }

    companion object {
        const val DEFAULT_MOVEMENT_THRESHOLD = 0.145f
        const val HAND_ENTRY_GRACE_MS = 200L
        const val HAND_ABSENT_RESET_MS = 300L
        const val MIN_STROKE_DURATION_MS = 60L
        const val MAX_STROKE_DURATION_MS = 380L
        const val INDEX_ONE_HOLD_MS = 300L
        const val INDEX_ONE_RELEASE_MS = 200L

        private const val MIN_THRESHOLD = 0.08f
        private const val MAX_THRESHOLD = 0.35f
        private const val MIN_COOLDOWN_MS = 200L
        private const val MIN_INDEX_ONE_COOLDOWN_MS = 750L
        private const val EMA_ALPHA = 0.55f
        private const val EDGE_MARGIN = 0.035f
        private const val STEP_NOISE_EPSILON = 0.010f
        private const val MIN_STROKE_SAMPLES = 2
        private const val MIN_STRAIGHTNESS_RATIO = 0.80f
        private const val AXIS_DOMINANCE_RATIO = 1.40f
        private const val MIN_SWIPE_SPEED_PER_SEC = 0.42f
        private const val INDEX_ONE_MAX_STEP = 0.05f

        private const val REQUIRED_LANDMARK_COUNT = 21
        private const val WRIST_INDEX = 0
        private const val INDEX_PIP_INDEX = 6
        private const val INDEX_TIP_INDEX = 8
        private const val MIDDLE_MCP_INDEX = 9
        private const val MIDDLE_PIP_INDEX = 10
        private const val MIDDLE_TIP_INDEX = 12
        private const val RING_PIP_INDEX = 14
        private const val RING_TIP_INDEX = 16
        private const val PINKY_PIP_INDEX = 18
        private const val PINKY_TIP_INDEX = 20
        private const val UNSET_TIME = -1L

        fun isIndexOnePose(landmarks: List<NormalizedLandmark>): Boolean {
            if (landmarks.size < REQUIRED_LANDMARK_COUNT) return false

            val wrist = landmarks[WRIST_INDEX]
            val indexPip = landmarks[INDEX_PIP_INDEX]
            val indexTip = landmarks[INDEX_TIP_INDEX]
            val middlePip = landmarks[MIDDLE_PIP_INDEX]
            val middleTip = landmarks[MIDDLE_TIP_INDEX]
            val ringPip = landmarks[RING_PIP_INDEX]
            val ringTip = landmarks[RING_TIP_INDEX]
            val pinkyPip = landmarks[PINKY_PIP_INDEX]
            val pinkyTip = landmarks[PINKY_TIP_INDEX]

            val indexTipDist = dist2D(wrist, indexTip)
            val indexPipDist = dist2D(wrist, indexPip)
            val middleTipDist = dist2D(wrist, middleTip)
            val middlePipDist = dist2D(wrist, middlePip)
            val ringTipDist = dist2D(wrist, ringTip)
            val ringPipDist = dist2D(wrist, ringPip)
            val pinkyTipDist = dist2D(wrist, pinkyTip)
            val pinkyPipDist = dist2D(wrist, pinkyPip)

            val indexExtended = indexTipDist > indexPipDist * 1.22f &&
                indexTip.y() < indexPip.y() &&
                indexTipDist > middleTipDist * 1.28f

            val middleCurled = middleTipDist < middlePipDist * 1.12f || middleTip.y() > middlePip.y()
            val ringCurled = ringTipDist < ringPipDist * 1.12f || ringTip.y() > ringPip.y()
            val pinkyCurled = pinkyTipDist < pinkyPipDist * 1.12f || pinkyTip.y() > pinkyPip.y()

            return indexExtended && middleCurled && ringCurled && pinkyCurled
        }

        private fun dist2D(a: NormalizedLandmark, b: NormalizedLandmark): Float =
            hypot(a.x() - b.x(), a.y() - b.y())
    }
}
