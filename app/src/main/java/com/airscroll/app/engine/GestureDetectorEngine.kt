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
    MOVE_UP("Jari Bawah \u2192 Atas", "Gerakkan 1 jari telunjuk ke atas (4 jari tutup)"),
    MOVE_DOWN("Jari Atas \u2192 Bawah", "Gerakkan 1 jari telunjuk ke bawah (4 jari tutup)"),
    MOVE_RIGHT("Jari Kiri \u2192 Kanan", "Gerakkan 1 jari telunjuk ke kanan (4 jari tutup)"),
    MOVE_LEFT("Jari Kanan \u2192 Kiri", "Gerakkan 1 jari telunjuk ke kiri (4 jari tutup)"),
    INDEX_ONE("Tahan 1 Jari Diam", "Tahan 1 jari telunjuk diam 0,45 detik")
}

data class DetectedGesture(
    val gesture: HandGestureType,
    val action: GestureAction
)

/**
 * High-precision 1-finger gesture recognition engine ("Gestur Jari").
 *
 * Strict activation gate:
 * - Responds ONLY when 1 finger (Index) is open/extended AND the other 4 fingers
 *   (Thumb, Middle, Ring, Pinky) are closed/curled.
 * - Tracks the Index Fingertip (Landmark 8) directly so the user scrolls using just their
 *   index finger rather than swinging their whole hand/arm.
 *
 * Accuracy safeguards:
 * 1. Open palms, peace signs, thumb-out "L" hands, and closed fists are ignored completely.
 * 2. Pose-entry grace (160ms) prevents opening the index finger from misfiring Swipe Up.
 * 3. EMA smoothing + monotonic stroke + straightness (>= 0.78) + strict 1.4x axis dominance.
 * 4. Opposite return-stroke guard prevents bringing the finger back from reversing scroll.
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

    // Smoothed fingertip anchor state (Landmark 8)
    private var hasSmoothedTip: Boolean = false
    private var smoothX: Float = 0f
    private var smoothY: Float = 0f
    private var prevSmoothX: Float = 0f
    private var prevSmoothY: Float = 0f
    private var prevTimeMs: Long = UNSET_TIME

    // 1-finger pose gating & entry grace state
    private var isPoseActive: Boolean = false
    private var poseEnteredAtMs: Long = UNSET_TIME
    private var lastValidPoseMs: Long = UNSET_TIME
    private var nonPoseSinceMs: Long = UNSET_TIME

    // Monotonic vertical stroke state
    private var strokeYDir: Int = 0 // -1 = bottom->top, +1 = top->bottom
    private var strokeYStartY: Float = 0f
    private var strokeYStartX: Float = 0f
    private var strokeYStartTimeMs: Long = UNSET_TIME
    private var strokeYSampleCount: Int = 0
    private var strokeYPathTravel: Float = 0f

    // Monotonic horizontal stroke state
    private var strokeXDir: Int = 0 // +1 = left->right (mirrored), -1 = right->left
    private var strokeXStartX: Float = 0f
    private var strokeXStartY: Float = 0f
    private var strokeXStartTimeMs: Long = UNSET_TIME
    private var strokeXSampleCount: Int = 0
    private var strokeXPathTravel: Float = 0f

    // Steady 1-finger hold ("Tahan 1 Jari Diam") state
    private var steadyHoldSinceMs: Long = UNSET_TIME
    private var awaitingHoldRelease: Boolean = false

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

    /**
     * Processes 21 upright selfie-mirrored hand landmarks from MediaPipe.
     * Tracks Index Fingertip (Landmark 8) ONLY when 1 finger is open and 4 fingers are closed.
     */
    fun processLandmarks(
        handLandmarks: List<NormalizedLandmark>?,
        timestampMs: Long
    ): DetectedGesture? {
        if (handLandmarks.isNullOrEmpty() || handLandmarks.size < REQUIRED_LANDMARK_COUNT) {
            return onHandLost(timestampMs)
        }

        val indexTip = handLandmarks[INDEX_TIP_INDEX]
        val isSingleFinger = isSingleIndexFingerPose(handLandmarks)

        return processFingerSample(
            tipX = indexTip.x(),
            tipY = indexTip.y(),
            isSingleFingerPose = isSingleFinger,
            timestampMs = timestampMs
        )
    }

    /**
     * Core finger-gesture state machine.
     * Only tracks & triggers when [isSingleFingerPose] is true (1 finger open, 4 closed).
     */
    fun processFingerSample(
        tipX: Float,
        tipY: Float,
        isSingleFingerPose: Boolean,
        timestampMs: Long
    ): DetectedGesture? = synchronized(lock) {
        if (!isSingleFingerPose) {
            handlePoseNotMatchedLocked(timestampMs)
            return null
        }

        // Valid 1-finger open + 4-fingers closed pose!
        nonPoseSinceMs = UNSET_TIME

        // Ignore fingertips clipped right against the extreme frame border
        if (tipX < EDGE_MARGIN || tipX > (1f - EDGE_MARGIN) ||
            tipY < EDGE_MARGIN || tipY > (1f - EDGE_MARGIN)
        ) {
            resetStrokeAxesOnlyLocked()
            return null
        }

        val isFreshPoseEntry = !isPoseActive ||
            lastValidPoseMs == UNSET_TIME ||
            (timestampMs - lastValidPoseMs) > POSE_REENTRY_RESET_MS
        isPoseActive = true
        lastValidPoseMs = timestampMs

        if (isFreshPoseEntry) {
            poseEnteredAtMs = timestampMs
            steadyHoldSinceMs = UNSET_TIME
            seedSmoothedTipLocked(tipX, tipY, timestampMs)
            resetStrokeAxesOnlyLocked()
            return null
        }

        // Update EMA-smoothed fingertip coordinates
        prevSmoothX = smoothX
        prevSmoothY = smoothY
        smoothX = if (hasSmoothedTip) {
            (EMA_ALPHA * tipX) + ((1f - EMA_ALPHA) * smoothX)
        } else {
            tipX
        }
        smoothY = if (hasSmoothedTip) {
            (EMA_ALPHA * tipY) + ((1f - EMA_ALPHA) * smoothY)
        } else {
            tipY
        }
        hasSmoothedTip = true

        // Global cooldown lock
        if (cooldownUntilMs != UNSET_TIME && timestampMs < cooldownUntilMs) {
            prevTimeMs = timestampMs
            steadyHoldSinceMs = UNSET_TIME
            resetStrokeAxesOnlyLocked()
            return null
        }

        // Pose-entry settling grace (160ms) so extending the index finger never misfires Swipe Up
        if (poseEnteredAtMs != UNSET_TIME && (timestampMs - poseEnteredAtMs) < POSE_ENTRY_GRACE_MS) {
            prevTimeMs = timestampMs
            resetStrokeAxesOnlyLocked()
            return null
        }

        val stepX = smoothX - prevSmoothX
        val stepY = smoothY - prevSmoothY

        // 1. Evaluate monotonic vertical finger stroke (Bawah -> Atas / Atas -> Bawah)
        val verticalGesture = evaluateVerticalStrokeLocked(stepY, timestampMs)
        if (verticalGesture != null) {
            val action = actionForLocked(verticalGesture)
            if (action != GestureAction.NONE) {
                prevTimeMs = timestampMs
                return triggerGestureLocked(verticalGesture, action, timestampMs)
            }
        }

        // 2. Evaluate monotonic horizontal finger stroke (Kiri -> Kanan / Kanan -> Kiri)
        val horizontalGesture = evaluateHorizontalStrokeLocked(stepX, timestampMs)
        if (horizontalGesture != null) {
            val action = actionForLocked(horizontalGesture)
            if (action != GestureAction.NONE) {
                prevTimeMs = timestampMs
                return triggerGestureLocked(horizontalGesture, action, timestampMs)
            }
        }

        // 3. Optional "Tahan 1 Jari Diam" hold if user assigned an action to it
        val holdAction = actionForLocked(HandGestureType.INDEX_ONE)
        val isVerySteady = abs(stepX) <= STEADY_HOLD_MAX_STEP && abs(stepY) <= STEADY_HOLD_MAX_STEP
        if (holdAction != GestureAction.NONE && isVerySteady) {
            if (!awaitingHoldRelease) {
                if (steadyHoldSinceMs == UNSET_TIME) {
                    steadyHoldSinceMs = timestampMs
                } else if (timestampMs - steadyHoldSinceMs >= STEADY_HOLD_DURATION_MS) {
                    awaitingHoldRelease = true
                    steadyHoldSinceMs = UNSET_TIME
                    prevTimeMs = timestampMs
                    return triggerGestureLocked(HandGestureType.INDEX_ONE, holdAction, timestampMs)
                }
            }
        } else {
            steadyHoldSinceMs = UNSET_TIME
        }

        prevTimeMs = timestampMs
        return null
    }

    fun onHandLost(timestampMs: Long): DetectedGesture? = synchronized(lock) {
        handlePoseNotMatchedLocked(timestampMs)
        return null
    }

    fun isInEntryGrace(timestampMs: Long): Boolean = synchronized(lock) {
        isPoseActive &&
            poseEnteredAtMs != UNSET_TIME &&
            (timestampMs - poseEnteredAtMs) < POSE_ENTRY_GRACE_MS
    }

    fun isInCooldown(timestampMs: Long): Boolean = synchronized(lock) {
        cooldownUntilMs != UNSET_TIME && timestampMs < cooldownUntilMs
    }

    fun reset() = synchronized(lock) {
        resetTrackingStateLocked()
        awaitingHoldRelease = false
        nonPoseSinceMs = UNSET_TIME
        cooldownUntilMs = UNSET_TIME
        blockedOppositeGesture = null
        oppositeBlockedUntilMs = UNSET_TIME
        lastValidPoseMs = UNSET_TIME
    }

    private fun handlePoseNotMatchedLocked(timestampMs: Long) {
        steadyHoldSinceMs = UNSET_TIME
        if (nonPoseSinceMs == UNSET_TIME) {
            nonPoseSinceMs = timestampMs
        }

        // Release steady-hold latch once 1-finger pose is lowered for >= 180ms
        if (awaitingHoldRelease && (timestampMs - nonPoseSinceMs) >= HOLD_RELEASE_MS) {
            awaitingHoldRelease = false
        }

        // Allow brief 90ms single-frame blur tolerance during an active swipe, otherwise reset cleanly
        val droppedTooLong = (timestampMs - nonPoseSinceMs) > POSE_DROP_TOLERANCE_MS
        if (droppedTooLong) {
            isPoseActive = false
            resetTrackingStateLocked()
        }
    }

    private fun evaluateVerticalStrokeLocked(stepY: Float, timestampMs: Long): HandGestureType? {
        if (abs(stepY) < STEP_NOISE_EPSILON) {
            if (strokeYStartTimeMs != UNSET_TIME &&
                (timestampMs - strokeYStartTimeMs) > MAX_STROKE_DURATION_MS
            ) {
                resetVerticalStrokeLocked()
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
        val deltaX = smoothX - strokeYStartX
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
                resetHorizontalStrokeLocked()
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

        // Upright selfie-mirrored coordinates: +x = RIGHT, -x = LEFT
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
            maxOf(cooldownMs, MIN_HOLD_COOLDOWN_MS)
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
        val extraGuardMs = (cooldownMs / 2L).coerceIn(180L, 350L)
        oppositeBlockedUntilMs = if (blockedOppositeGesture != null) {
            timestampMs + effectiveCooldown + extraGuardMs
        } else {
            UNSET_TIME
        }

        steadyHoldSinceMs = UNSET_TIME
        resetStrokeAxesOnlyLocked()
        return DetectedGesture(gesture = gesture, action = action)
    }

    private fun seedSmoothedTipLocked(x: Float, y: Float, timestampMs: Long) {
        hasSmoothedTip = true
        smoothX = x
        smoothY = y
        prevSmoothX = x
        prevSmoothY = y
        prevTimeMs = timestampMs
    }

    private fun resetTrackingStateLocked() {
        hasSmoothedTip = false
        prevTimeMs = UNSET_TIME
        poseEnteredAtMs = UNSET_TIME
        steadyHoldSinceMs = UNSET_TIME
        resetStrokeAxesOnlyLocked()
    }

    private fun resetStrokeAxesOnlyLocked() {
        resetVerticalStrokeLocked()
        resetHorizontalStrokeLocked()
    }

    private fun resetVerticalStrokeLocked() {
        strokeYDir = 0
        strokeYStartTimeMs = UNSET_TIME
        strokeYSampleCount = 0
        strokeYPathTravel = 0f
    }

    private fun resetHorizontalStrokeLocked() {
        strokeXDir = 0
        strokeXStartTimeMs = UNSET_TIME
        strokeXSampleCount = 0
        strokeXPathTravel = 0f
    }

    companion object {
        const val DEFAULT_MOVEMENT_THRESHOLD = 0.115f
        const val POSE_ENTRY_GRACE_MS = 160L
        const val POSE_DROP_TOLERANCE_MS = 90L
        const val POSE_REENTRY_RESET_MS = 260L
        const val MIN_STROKE_DURATION_MS = 55L
        const val MAX_STROKE_DURATION_MS = 380L
        const val STEADY_HOLD_DURATION_MS = 450L
        const val HOLD_RELEASE_MS = 180L

        private const val MIN_THRESHOLD = 0.06f
        private const val MAX_THRESHOLD = 0.30f
        private const val MIN_COOLDOWN_MS = 200L
        private const val MIN_HOLD_COOLDOWN_MS = 750L
        private const val EMA_ALPHA = 0.60f
        private const val EDGE_MARGIN = 0.03f
        private const val STEP_NOISE_EPSILON = 0.008f
        private const val MIN_STROKE_SAMPLES = 2
        private const val MIN_STRAIGHTNESS_RATIO = 0.78f
        private const val AXIS_DOMINANCE_RATIO = 1.40f
        private const val MIN_SWIPE_SPEED_PER_SEC = 0.35f
        private const val STEADY_HOLD_MAX_STEP = 0.025f

        private const val REQUIRED_LANDMARK_COUNT = 21
        private const val WRIST_INDEX = 0
        private const val THUMB_MCP_INDEX = 2
        private const val THUMB_TIP_INDEX = 4
        private const val INDEX_MCP_INDEX = 5
        private const val INDEX_PIP_INDEX = 6
        private const val INDEX_TIP_INDEX = 8
        private const val MIDDLE_MCP_INDEX = 9
        private const val MIDDLE_PIP_INDEX = 10
        private const val MIDDLE_TIP_INDEX = 12
        private const val RING_MCP_INDEX = 13
        private const val RING_PIP_INDEX = 14
        private const val RING_TIP_INDEX = 16
        private const val PINKY_MCP_INDEX = 17
        private const val PINKY_PIP_INDEX = 18
        private const val PINKY_TIP_INDEX = 20
        private const val UNSET_TIME = -1L

        /**
         * Scale-invariant & rotation-tolerant verification that:
         * - 1 finger is OPEN: Index finger cleanly extended
         * - 4 fingers are CLOSED: Thumb, Middle, Ring, and Pinky curled/folded into palm
         */
        fun isSingleIndexFingerPose(landmarks: List<NormalizedLandmark>): Boolean {
            if (landmarks.size < REQUIRED_LANDMARK_COUNT) return false

            val wrist = landmarks[WRIST_INDEX]
            val thumbMcp = landmarks[THUMB_MCP_INDEX]
            val thumbTip = landmarks[THUMB_TIP_INDEX]
            val indexMcp = landmarks[INDEX_MCP_INDEX]
            val indexPip = landmarks[INDEX_PIP_INDEX]
            val indexTip = landmarks[INDEX_TIP_INDEX]
            val middleMcp = landmarks[MIDDLE_MCP_INDEX]
            val middlePip = landmarks[MIDDLE_PIP_INDEX]
            val middleTip = landmarks[MIDDLE_TIP_INDEX]
            val ringMcp = landmarks[RING_MCP_INDEX]
            val ringPip = landmarks[RING_PIP_INDEX]
            val ringTip = landmarks[RING_TIP_INDEX]
            val pinkyMcp = landmarks[PINKY_MCP_INDEX]
            val pinkyPip = landmarks[PINKY_PIP_INDEX]
            val pinkyTip = landmarks[PINKY_TIP_INDEX]

            val palmSize = dist2D(wrist, middleMcp).coerceAtLeast(0.001f)

            // 1. Index finger MUST be clearly open / extended
            val indexTipToWrist = dist2D(wrist, indexTip)
            val indexPipToWrist = dist2D(wrist, indexPip)
            val indexTipToMcp = dist2D(indexMcp, indexTip)
            val indexPipToMcp = dist2D(indexMcp, indexPip)
            val indexOpen = indexTipToWrist > indexPipToWrist * 1.18f &&
                indexTipToMcp > indexPipToMcp * 1.32f &&
                indexTipToWrist > palmSize * 1.32f

            if (!indexOpen) return false

            // 2. Middle finger MUST be closed
            val middleTipToWrist = dist2D(wrist, middleTip)
            val middlePipToWrist = dist2D(wrist, middlePip)
            val middleClosed = (middleTipToWrist < middlePipToWrist * 1.08f ||
                dist2D(middleMcp, middleTip) < palmSize * 0.72f) &&
                indexTipToWrist > middleTipToWrist * 1.25f

            if (!middleClosed) return false

            // 3. Ring finger MUST be closed
            val ringClosed = dist2D(wrist, ringTip) < dist2D(wrist, ringPip) * 1.08f ||
                dist2D(ringMcp, ringTip) < palmSize * 0.72f

            if (!ringClosed) return false

            // 4. Pinky finger MUST be closed
            val pinkyClosed = dist2D(wrist, pinkyTip) < dist2D(wrist, pinkyPip) * 1.08f ||
                dist2D(pinkyMcp, pinkyTip) < palmSize * 0.72f

            if (!pinkyClosed) return false

            // 5. Thumb MUST be closed (folded inward toward palm/middle/index knuckle, not stuck out in "L" shape)
            val thumbTipToMiddleMcp = dist2D(thumbTip, middleMcp)
            val thumbTipToIndexMcp = dist2D(thumbTip, indexMcp)
            val thumbTipToPinkyMcp = dist2D(thumbTip, pinkyMcp)
            val thumbMcpToPinkyMcp = dist2D(thumbMcp, pinkyMcp)

            val thumbClosed = thumbTipToMiddleMcp <= palmSize * 0.84f ||
                thumbTipToIndexMcp <= palmSize * 0.62f ||
                thumbTipToPinkyMcp <= thumbMcpToPinkyMcp * 1.06f

            return thumbClosed
        }

        private fun dist2D(a: NormalizedLandmark, b: NormalizedLandmark): Float =
            hypot(a.x() - b.x(), a.y() - b.y())
    }
}
